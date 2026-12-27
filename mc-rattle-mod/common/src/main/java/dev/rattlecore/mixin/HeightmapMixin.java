package dev.rattlecore.mixin;

import dev.rattlecore.HeightmapOperations;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

/**
 * Accelerates {@link Heightmap#primeHeightmaps(ChunkAccess, Set)} using section-level
 * top-down palette LUT scans backed by Rattle PROVED {@code scan_u4_section_heights} / AVX2.
 */
@Mixin(Heightmap.class)
public abstract class HeightmapMixin {
    @Inject(method = "primeHeightmaps", at = @At("HEAD"), cancellable = true)
    private static void rattlecore$primeHeightmapsFast(ChunkAccess chunk, Set<Heightmap.Types> types, CallbackInfo ci) {
        if (HeightmapOperations.primeHeightmaps(chunk, types)) {
            ci.cancel();
        }
    }
}
