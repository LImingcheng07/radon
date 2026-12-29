package dev.oxidecore.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import dev.oxidecore.OxideConfig;
import dev.oxidecore.OxideNative;
import net.minecraft.client.renderer.texture.MipmapGenerator;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Accelerates resource pack / atlas mipmap downsampling directly on off-heap {@link NativeImage}
 * RGBA pixel buffers with exact vanilla gamma/alpha blending parity.
 */
@Mixin(MipmapGenerator.class)
public abstract class MipmapGeneratorMixin {
    @Shadow
    @Final
    private static float[] POW22;

    @Inject(method = "generateMipLevels", at = @At("HEAD"), cancellable = true)
    private static void oxidecore$generateMipLevels(NativeImage[] images, int mipLevels,
                                                    CallbackInfoReturnable<NativeImage[]> cir) {
        if (!OxideConfig.get().enableMipmapAcceleration || !OxideNative.isAvailable()) {
            return;
        }
        if (mipLevels + 1 <= images.length) {
            return;
        }
        if (images.length == 0 || images[0] == null || images[0].format() != NativeImage.Format.RGBA) {
            return;
        }

        NativeImage base = images[0];
        long basePtr = ((NativeImageAccessor) (Object) base).oxidecore$getPixels();
        if (basePtr == 0L) {
            return;
        }

        int transparentRc = OxideNative.mipmapHasTransparent(basePtr, base.getWidth(), base.getHeight());
        if (transparentRc < 0) {
            return;
        }
        boolean hasAlpha = transparentRc == 1;

        NativeImage[] result = new NativeImage[mipLevels + 1];
        result[0] = base;

        int allocatedCount = 0;
        NativeImage[] allocated = new NativeImage[mipLevels];
        boolean committed = false;

        try {
            for (int i = 1; i <= mipLevels; i++) {
                if (i < images.length) {
                    result[i] = images[i];
                    continue;
                }

                NativeImage prev = result[i - 1];
                if (prev == null || prev.format() != NativeImage.Format.RGBA) {
                    return;
                }

                int prevW = prev.getWidth();
                int prevH = prev.getHeight();
                int dstW = prevW >> 1;
                int dstH = prevH >> 1;
                if (dstW <= 0 || dstH <= 0) {
                    return;
                }

                long srcPtr = ((NativeImageAccessor) (Object) prev).oxidecore$getPixels();
                if (srcPtr == 0L) {
                    return;
                }

                NativeImage next = new NativeImage(dstW, dstH, false);
                allocated[allocatedCount++] = next;
                long dstPtr = ((NativeImageAccessor) (Object) next).oxidecore$getPixels();
                int rc = dstPtr != 0L
                        ? OxideNative.mipmapDownsample(srcPtr, prevW, prevH, dstPtr, dstW, dstH, hasAlpha, POW22)
                        : OxideNative.ERR_INVALID_ARGS;
                if (rc != 0) {
                    return;
                }

                result[i] = next;
                OxideNative.STAT_MIPMAP_LEVELS.incrementAndGet();
            }

            committed = true;
            cir.setReturnValue(result);
        } finally {
            if (!committed) {
                oxidecore$closeAllocated(allocated, allocatedCount);
            }
        }
    }

    @Unique
    private static void oxidecore$closeAllocated(NativeImage[] allocated, int count) {
        for (int i = 0; i < count; i++) {
            if (allocated[i] != null) {
                allocated[i].close();
            }
        }
    }
}
