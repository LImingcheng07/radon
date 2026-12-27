package dev.oxidecore.mixin;

import dev.oxidecore.OxideConfig;
import dev.oxidecore.OxideNative;
import dev.oxidecore.OxideZlibStreams;
import net.minecraft.world.level.chunk.storage.RegionFileVersion;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Accelerates Anvil region chunk zlib decompression and compression ({@code VERSION_DEFLATE}, id == 2)
 * using OxideCore's native zlib engine with transparent Java fallback.
 */
@Mixin(RegionFileVersion.class)
public abstract class RegionFileVersionMixin {
    @Shadow
    @Final
    private int id;

    @Inject(method = "wrap(Ljava/io/InputStream;)Ljava/io/InputStream;", at = @At("HEAD"), cancellable = true)
    private void oxidecore$wrapInput(InputStream in, CallbackInfoReturnable<InputStream> cir) throws IOException {
        if (this.id == 2 && OxideConfig.get().enableRegionCompression && OxideNative.isAvailable()) {
            cir.setReturnValue(OxideZlibStreams.wrapInput(in));
        }
    }

    @Inject(method = "wrap(Ljava/io/OutputStream;)Ljava/io/OutputStream;", at = @At("HEAD"), cancellable = true)
    private void oxidecore$wrapOutput(OutputStream out, CallbackInfoReturnable<OutputStream> cir) {
        OxideConfig cfg = OxideConfig.get();
        if (this.id == 2 && cfg.enableRegionCompression && OxideNative.isAvailable()) {
            cir.setReturnValue(OxideZlibStreams.wrapOutput(out, cfg.compressionLevel));
        }
    }
}
