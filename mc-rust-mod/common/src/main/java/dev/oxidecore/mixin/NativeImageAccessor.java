package dev.oxidecore.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes the off-heap STB pixel buffer pointer of {@link NativeImage} for zero-copy
 * native mipmap generation without requiring an access widener or access transformer.
 */
@Mixin(NativeImage.class)
public interface NativeImageAccessor {
    @Accessor("pixels")
    long oxidecore$getPixels();
}
