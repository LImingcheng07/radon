package dev.oxidecore.mixin;

import dev.oxidecore.OxideConfig;
import dev.oxidecore.OxideNative;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.CompressionEncoder;
import net.minecraft.network.VarInt;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.ByteBuffer;

/**
 * Accelerates Minecraft network packet zlib compression via OxideCore's native Rust engine
 * with zero-copy direct/heap ByteBuf paths and automatic vanilla fallback.
 */
@Mixin(CompressionEncoder.class)
public abstract class CompressionEncoderMixin {
    @Unique
    private static final int OXIDECORE$MAX_UNCOMPRESSED_LENGTH = 8388608;

    @Shadow
    private int threshold;

    @Inject(
            method = "encode(Lio/netty/channel/ChannelHandlerContext;Lio/netty/buffer/ByteBuf;Lio/netty/buffer/ByteBuf;)V",
            at = @At("HEAD"),
            cancellable = true
    )
    private void oxidecore$encode(ChannelHandlerContext ctx, ByteBuf in, ByteBuf out, CallbackInfo ci) {
        if (!OxideConfig.get().enableNetworkCompression || !OxideNative.isAvailable()) {
            return;
        }

        int len = in.readableBytes();
        if (len > OXIDECORE$MAX_UNCOMPRESSED_LENGTH) {
            throw new IllegalArgumentException(
                    "Packet too big (is " + len + ", should be less than " + OXIDECORE$MAX_UNCOMPRESSED_LENGTH + ")");
        }

        if (len < this.threshold) {
            VarInt.write(out, 0);
            out.writeBytes(in);
            ci.cancel();
            return;
        }

        int bound = OxideNative.zlibCompressBound(len);
        if (bound <= 0) {
            return;
        }

        int varIntSize = VarInt.getByteSize(len);
        if (out.maxWritableBytes() < (long) varIntSize + bound) {
            // Fixed-capacity buffer smaller than worst-case bound: let vanilla stream in 8 KiB chunks.
            return;
        }

        int startOutWriterIndex = out.writerIndex();
        try {
            out.ensureWritable(varIntSize + bound);
        } catch (IndexOutOfBoundsException e) {
            out.writerIndex(startOutWriterIndex);
            return;
        }
        VarInt.write(out, len);
        int dataOutIndex = out.writerIndex();
        int level = OxideConfig.get().compressionLevel;

        int written;
        boolean advanceWriterIndex = true;

        if (out.nioBufferCount() == 1 && out.isDirect()) {
            ByteBuffer dstNio = out.internalNioBuffer(dataOutIndex, bound);
            if (in.nioBufferCount() == 1 && in.isDirect()) {
                ByteBuffer srcNio = in.nioBuffer();
                written = OxideNative.zlibDeflateDirect(
                        srcNio, srcNio.position(), len,
                        dstNio, dstNio.position(), bound, level);
            } else {
                ByteBuf tmpIn = ctx.alloc().directBuffer(len);
                try {
                    tmpIn.writeBytes(in, in.readerIndex(), len);
                    ByteBuffer srcNio = tmpIn.internalNioBuffer(0, len);
                    written = OxideNative.zlibDeflateDirect(
                            srcNio, srcNio.position(), len,
                            dstNio, dstNio.position(), bound, level);
                } finally {
                    tmpIn.release();
                }
            }
        } else if (out.hasArray()) {
            if (in.hasArray()) {
                written = OxideNative.zlibDeflateArray(
                        in.array(), in.arrayOffset() + in.readerIndex(), len,
                        out.array(), out.arrayOffset() + dataOutIndex, bound, level);
            } else {
                byte[] tmpIn = new byte[len];
                in.getBytes(in.readerIndex(), tmpIn);
                written = OxideNative.zlibDeflateArray(
                        tmpIn, 0, len,
                        out.array(), out.arrayOffset() + dataOutIndex, bound, level);
            }
        } else {
            byte[] tmpIn;
            int tmpInOff;
            if (in.hasArray()) {
                tmpIn = in.array();
                tmpInOff = in.arrayOffset() + in.readerIndex();
            } else {
                tmpIn = new byte[len];
                in.getBytes(in.readerIndex(), tmpIn);
                tmpInOff = 0;
            }
            byte[] tmpOut = new byte[bound];
            written = OxideNative.zlibDeflateArray(tmpIn, tmpInOff, len, tmpOut, 0, bound, level);
            if (written >= 0) {
                out.writeBytes(tmpOut, 0, written);
                advanceWriterIndex = false;
            }
        }

        if (written >= 0) {
            if (advanceWriterIndex) {
                out.writerIndex(dataOutIndex + written);
            }
            in.skipBytes(len);
            OxideNative.STAT_ZLIB_DEFLATE_CALLS.incrementAndGet();
            ci.cancel();
        } else {
            out.writerIndex(startOutWriterIndex);
        }
    }
}
