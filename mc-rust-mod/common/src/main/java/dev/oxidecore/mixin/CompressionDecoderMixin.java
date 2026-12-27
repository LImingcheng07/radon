package dev.oxidecore.mixin;

import dev.oxidecore.OxideNative;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.CompressionDecoder;
import net.minecraft.network.VarInt;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.ByteBuffer;
import java.util.List;

/**
 * Accelerates Minecraft network packet zlib decompression via OxideCore's native Rust engine
 * while preserving 100% vanilla-exact validation, exceptions, and ByteBuf reference counting.
 */
@Mixin(CompressionDecoder.class)
public abstract class CompressionDecoderMixin {
    @Unique
    private static final int OXIDECORE$MAX_UNCOMPRESSED_LENGTH = 8388608;

    @Shadow
    private int threshold;

    @Shadow
    private boolean validateDecompressed;

    @Inject(method = "decode", at = @At("HEAD"), cancellable = true)
    private void oxidecore$decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> outList, CallbackInfo ci) {
        if (!OxideNative.isAvailable()) {
            return;
        }
        if (in.readableBytes() == 0) {
            ci.cancel();
            return;
        }

        int uncompressedLen = VarInt.read(in);
        if (uncompressedLen == 0) {
            outList.add(in.readBytes(in.readableBytes()));
            ci.cancel();
            return;
        }

        if (this.validateDecompressed) {
            if (uncompressedLen < this.threshold) {
                throw new DecoderException(
                        "Badly compressed packet - size of " + uncompressedLen
                                + " is below server threshold of " + this.threshold);
            }
            if (uncompressedLen > OXIDECORE$MAX_UNCOMPRESSED_LENGTH) {
                throw new DecoderException(
                        "Badly compressed packet - size of " + uncompressedLen
                                + " is larger than protocol maximum of " + OXIDECORE$MAX_UNCOMPRESSED_LENGTH);
            }
        } else if (uncompressedLen < 0) {
            throw new DecoderException("Badly compressed packet - negative size " + uncompressedLen);
        }

        int compLen = in.readableBytes();

        if (in.nioBufferCount() == 1 && in.isDirect()) {
            ByteBuffer srcNio = in.nioBuffer();
            ByteBuf out = ctx.alloc().directBuffer(uncompressedLen);
            try {
                ByteBuffer dstNio = out.internalNioBuffer(0, uncompressedLen);
                int written = OxideNative.zlibInflateDirect(
                        srcNio, srcNio.position(), compLen,
                        dstNio, dstNio.position(), uncompressedLen);
                oxidecore$verifyInflatedLength(written, uncompressedLen);
                out.writerIndex(uncompressedLen);
                in.readerIndex(in.writerIndex());
                outList.add(out);
                OxideNative.STAT_ZLIB_INFLATE_CALLS.incrementAndGet();
                ci.cancel();
                return;
            } catch (Throwable t) {
                out.release();
                throw t;
            }
        }

        if (in.hasArray()) {
            ByteBuf out = ctx.alloc().heapBuffer(uncompressedLen);
            if (out.hasArray()) {
                try {
                    int written = OxideNative.zlibInflateArray(
                            in.array(), in.arrayOffset() + in.readerIndex(), compLen,
                            out.array(), out.arrayOffset(), uncompressedLen);
                    oxidecore$verifyInflatedLength(written, uncompressedLen);
                    out.writerIndex(uncompressedLen);
                    in.readerIndex(in.writerIndex());
                    outList.add(out);
                    OxideNative.STAT_ZLIB_INFLATE_CALLS.incrementAndGet();
                    ci.cancel();
                    return;
                } catch (Throwable t) {
                    out.release();
                    throw t;
                }
            }
            out.release();
        }

        ByteBuf tmpIn = ctx.alloc().directBuffer(compLen);
        ByteBuf out = null;
        try {
            tmpIn.writeBytes(in, in.readerIndex(), compLen);
            out = ctx.alloc().directBuffer(uncompressedLen);
            ByteBuffer srcNio = tmpIn.internalNioBuffer(0, compLen);
            ByteBuffer dstNio = out.internalNioBuffer(0, uncompressedLen);
            int written = OxideNative.zlibInflateDirect(
                    srcNio, srcNio.position(), compLen,
                    dstNio, dstNio.position(), uncompressedLen);
            oxidecore$verifyInflatedLength(written, uncompressedLen);
            out.writerIndex(uncompressedLen);
            in.readerIndex(in.writerIndex());
            outList.add(out);
            out = null;
            OxideNative.STAT_ZLIB_INFLATE_CALLS.incrementAndGet();
            ci.cancel();
        } finally {
            tmpIn.release();
            if (out != null) {
                out.release();
            }
        }
    }

    @Unique
    private static void oxidecore$verifyInflatedLength(int written, int expected) {
        if (written < 0) {
            throw new DecoderException(
                    "Badly compressed packet - native inflate failed (error " + written
                            + ", declared size " + expected + ")");
        }
        if (written != expected) {
            throw new DecoderException(
                    "Badly compressed packet - actual length of uncompressed payload " + written
                            + " is does not match declared size " + expected);
        }
    }
}
