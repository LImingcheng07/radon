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
import javax.crypto.ShortBufferException;
import java.nio.ByteBuffer;

/**
 * Accelerates Minecraft AES-128-CFB8 network encryption/decryption via OxideCore's native
 * AES-NI engine while preserving exact vanilla ByteBuf semantics and stream state integrity.
 */
@Mixin(CipherBase.class)
public abstract class CipherBaseMixin {
    @Unique
    private OxideAesCipher oxidecore$nativeCipher;

    @Unique
    private boolean oxidecore$streamStarted;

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
    private void oxidecore$decipher(ChannelHandlerContext ctx, ByteBuf in,
                                    CallbackInfoReturnable<ByteBuf> cir) throws ShortBufferException {
        OxideAesCipher nativeCipher = this.oxidecore$nativeCipher;
        if (nativeCipher == null) {
            return;
        }

        int len = in.readableBytes();
        if (len == 0) {
            cir.setReturnValue(ctx.alloc().buffer(0));
            return;
        }

        int rc;
        if (in.nioBufferCount() == 1 && in.isDirect()) {
            ByteBuf out = ctx.alloc().directBuffer(len);
            boolean transferred = false;
            try {
                ByteBuffer srcNio = in.nioBuffer();
                ByteBuffer dstNio = out.internalNioBuffer(0, len);
                rc = nativeCipher.processDirect(srcNio, srcNio.position(), dstNio, dstNio.position(), len);
                if (rc == 0) {
                    this.oxidecore$streamStarted = true;
                    in.skipBytes(len);
                    out.writerIndex(len);
                    OxideNative.STAT_AES_BYTES.addAndGet(len);
                    cir.setReturnValue(out);
                    transferred = true;
                    return;
                }
            } finally {
                if (!transferred) {
                    out.release();
                }
            }
            oxidecore$handleFailure(rc, "decipher-direct");
            return;
        }

        if (in.hasArray()) {
            ByteBuf out = ctx.alloc().heapBuffer(len);
            boolean transferred = false;
            try {
                if (out.hasArray()) {
                    rc = nativeCipher.processArray(
                            in.array(), in.arrayOffset() + in.readerIndex(),
                            out.array(), out.arrayOffset(), len);
                    if (rc == 0) {
                        this.oxidecore$streamStarted = true;
                        in.skipBytes(len);
                        out.writerIndex(len);
                        OxideNative.STAT_AES_BYTES.addAndGet(len);
                        cir.setReturnValue(out);
                        transferred = true;
                        return;
                    }
                    oxidecore$handleFailure(rc, "decipher-array");
                    return;
                }
            } finally {
                if (!transferred) {
                    out.release();
                }
            }
        }

        ByteBuf tmpIn = ctx.alloc().directBuffer(len);
        ByteBuf out = null;
        boolean transferred = false;
        try {
            out = ctx.alloc().directBuffer(len);
            tmpIn.writeBytes(in, in.readerIndex(), len);
            ByteBuffer srcNio = tmpIn.internalNioBuffer(0, len);
            ByteBuffer dstNio = out.internalNioBuffer(0, len);
            rc = nativeCipher.processDirect(srcNio, srcNio.position(), dstNio, dstNio.position(), len);
            if (rc == 0) {
                this.oxidecore$streamStarted = true;
                in.skipBytes(len);
                out.writerIndex(len);
                OxideNative.STAT_AES_BYTES.addAndGet(len);
                cir.setReturnValue(out);
                transferred = true;
                return;
            }
        } finally {
            tmpIn.release();
            if (!transferred && out != null) {
                out.release();
            }
        }
        oxidecore$handleFailure(rc, "decipher-composite");
    }

    @Inject(method = "encipher", at = @At("HEAD"), cancellable = true)
    private void oxidecore$encipher(ByteBuf in, ByteBuf out, CallbackInfo ci) throws ShortBufferException {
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
        int rc;

        if (in.nioBufferCount() == 1 && in.isDirect() && out.nioBufferCount() == 1 && out.isDirect()) {
            ByteBuffer srcNio = in.nioBuffer();
            ByteBuffer dstNio = out.internalNioBuffer(outWIdx, len);
            rc = nativeCipher.processDirect(srcNio, srcNio.position(), dstNio, dstNio.position(), len);
            if (rc == 0) {
                this.oxidecore$streamStarted = true;
                in.skipBytes(len);
                out.writerIndex(outWIdx + len);
                OxideNative.STAT_AES_BYTES.addAndGet(len);
                ci.cancel();
                return;
            }
            oxidecore$handleFailure(rc, "encipher-direct");
            return;
        }

        if (in.hasArray() && out.hasArray()) {
            rc = nativeCipher.processArray(
                    in.array(), in.arrayOffset() + in.readerIndex(),
                    out.array(), out.arrayOffset() + outWIdx, len);
            if (rc == 0) {
                this.oxidecore$streamStarted = true;
                in.skipBytes(len);
                out.writerIndex(outWIdx + len);
                OxideNative.STAT_AES_BYTES.addAndGet(len);
                ci.cancel();
                return;
            }
            oxidecore$handleFailure(rc, "encipher-array");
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
            rc = nativeCipher.processArray(tmpIn, tmpInOff, out.array(), out.arrayOffset() + outWIdx, len);
            if (rc == 0) {
                this.oxidecore$streamStarted = true;
                in.skipBytes(len);
                out.writerIndex(outWIdx + len);
                OxideNative.STAT_AES_BYTES.addAndGet(len);
                ci.cancel();
                return;
            }
            oxidecore$handleFailure(rc, "encipher-mixed-heap");
            return;
        }

        byte[] tmpOut = new byte[len];
        rc = nativeCipher.processArray(tmpIn, tmpInOff, tmpOut, 0, len);
        if (rc == 0) {
            this.oxidecore$streamStarted = true;
            in.skipBytes(len);
            out.writeBytes(tmpOut);
            OxideNative.STAT_AES_BYTES.addAndGet(len);
            ci.cancel();
            return;
        }
        oxidecore$handleFailure(rc, "encipher-mixed");
    }

    @Unique
    private void oxidecore$handleFailure(int rc, String stage) throws ShortBufferException {
        if (this.oxidecore$streamStarted) {
            // Never fall back to vanilla's stale javax.crypto.Cipher once the native CFB8 IV has advanced.
            throw new ShortBufferException("OxideCore native AES-CFB8 " + stage + " failed (rc=" + rc + ")");
        }
        // Stream never advanced in native; retire the broken handle and let vanilla CipherBase handle byte 0 onward.
        OxideAesCipher failed = this.oxidecore$nativeCipher;
        this.oxidecore$nativeCipher = null;
        if (failed != null) {
            failed.close();
        }
    }
}
