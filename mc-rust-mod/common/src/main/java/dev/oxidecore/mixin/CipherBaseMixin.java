package dev.oxidecore.mixin;

import dev.oxidecore.OxideAesCipher;
import dev.oxidecore.OxideCipherRegistry;
import dev.oxidecore.OxideNative;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.CipherBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.crypto.Cipher;
import java.nio.ByteBuffer;

/**
 * Accelerates Minecraft AES-128-CFB8 network encryption/decryption via OxideCore's native
 * AES-NI engine while preserving exact vanilla ByteBuf semantics and transparent fallback.
 */
@Mixin(CipherBase.class)
public abstract class CipherBaseMixin {
    @Unique
    private OxideAesCipher oxidecore$nativeCipher;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void oxidecore$init(Cipher cipher, CallbackInfo ci) {
        if (OxideNative.isAvailable()) {
            OxideCipherRegistry.CipherKeyInfo info = OxideCipherRegistry.lookup(cipher);
            if (info != null) {
                this.oxidecore$nativeCipher = OxideNative.createAesCipher(info.key16(), info.encrypt());
            }
        }
    }

    @Inject(method = "decipher", at = @At("HEAD"), cancellable = true)
    private void oxidecore$decipher(ChannelHandlerContext ctx, ByteBuf in, CallbackInfoReturnable<ByteBuf> cir) {
        OxideAesCipher nativeCipher = this.oxidecore$nativeCipher;
        if (nativeCipher == null) {
            return;
        }

        int len = in.readableBytes();
        if (len == 0) {
            cir.setReturnValue(ctx.alloc().buffer(0));
            return;
        }

        if (in.nioBufferCount() == 1 && in.isDirect()) {
            ByteBuf out = ctx.alloc().directBuffer(len);
            ByteBuffer srcNio = in.nioBuffer();
            ByteBuffer dstNio = out.internalNioBuffer(0, len);
            int rc = nativeCipher.processDirect(srcNio, srcNio.position(), dstNio, dstNio.position(), len);
            if (rc == 0) {
                in.skipBytes(len);
                out.writerIndex(len);
                OxideNative.STAT_AES_BYTES.addAndGet(len);
                cir.setReturnValue(out);
                return;
            }
            out.release();
            return;
        }

        if (in.hasArray()) {
            ByteBuf out = ctx.alloc().heapBuffer(len);
            if (out.hasArray()) {
                int rc = nativeCipher.processArray(
                        in.array(), in.arrayOffset() + in.readerIndex(),
                        out.array(), out.arrayOffset(), len);
                if (rc == 0) {
                    in.skipBytes(len);
                    out.writerIndex(len);
                    OxideNative.STAT_AES_BYTES.addAndGet(len);
                    cir.setReturnValue(out);
                    return;
                }
                out.release();
                return;
            }
            out.release();
        }

        ByteBuf tmpIn = ctx.alloc().directBuffer(len);
        ByteBuf out = ctx.alloc().directBuffer(len);
        try {
            tmpIn.writeBytes(in, in.readerIndex(), len);
            ByteBuffer srcNio = tmpIn.internalNioBuffer(0, len);
            ByteBuffer dstNio = out.internalNioBuffer(0, len);
            int rc = nativeCipher.processDirect(srcNio, srcNio.position(), dstNio, dstNio.position(), len);
            if (rc == 0) {
                in.skipBytes(len);
                out.writerIndex(len);
                OxideNative.STAT_AES_BYTES.addAndGet(len);
                cir.setReturnValue(out);
                out = null;
            }
        } finally {
            tmpIn.release();
            if (out != null) {
                out.release();
            }
        }
    }

    @Inject(method = "encipher", at = @At("HEAD"), cancellable = true)
    private void oxidecore$encipher(ByteBuf in, ByteBuf out, CallbackInfo ci) {
        OxideAesCipher nativeCipher = this.oxidecore$nativeCipher;
        if (nativeCipher == null) {
            return;
        }

        int len = in.readableBytes();
        if (len == 0) {
            ci.cancel();
            return;
        }

        out.ensureWritable(len);
        int outWIdx = out.writerIndex();

        if (in.nioBufferCount() == 1 && in.isDirect() && out.nioBufferCount() == 1 && out.isDirect()) {
            ByteBuffer srcNio = in.nioBuffer();
            ByteBuffer dstNio = out.internalNioBuffer(outWIdx, len);
            int rc = nativeCipher.processDirect(srcNio, srcNio.position(), dstNio, dstNio.position(), len);
            if (rc == 0) {
                in.skipBytes(len);
                out.writerIndex(outWIdx + len);
                OxideNative.STAT_AES_BYTES.addAndGet(len);
                ci.cancel();
            }
            return;
        }

        if (in.hasArray() && out.hasArray()) {
            int rc = nativeCipher.processArray(
                    in.array(), in.arrayOffset() + in.readerIndex(),
                    out.array(), out.arrayOffset() + outWIdx, len);
            if (rc == 0) {
                in.skipBytes(len);
                out.writerIndex(outWIdx + len);
                OxideNative.STAT_AES_BYTES.addAndGet(len);
                ci.cancel();
            }
            return;
        }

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

        if (out.hasArray()) {
            int rc = nativeCipher.processArray(tmpIn, tmpInOff, out.array(), out.arrayOffset() + outWIdx, len);
            if (rc == 0) {
                in.skipBytes(len);
                out.writerIndex(outWIdx + len);
                OxideNative.STAT_AES_BYTES.addAndGet(len);
                ci.cancel();
            }
            return;
        }

        byte[] tmpOut = new byte[len];
        int rc = nativeCipher.processArray(tmpIn, tmpInOff, tmpOut, 0, len);
        if (rc == 0) {
            in.skipBytes(len);
            out.writeBytes(tmpOut);
            OxideNative.STAT_AES_BYTES.addAndGet(len);
            ci.cancel();
        }
    }
}
