package dev.rattlecore.mixin;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.function.Predicate;

/**
 * Clean Mixin accessor/invoker for {@link Heightmap} internals, avoiding access widener /
 * access transformer drift across Fabric and NeoForge.
 */
@Mixin(Heightmap.class)
public interface HeightmapAccessor {
    @Accessor("isOpaque")
    Predicate<BlockState> rattlecore$getIsOpaque();

    @Invoker("setHeight")
    void rattlecore$invokeSetHeight(int x, int z, int y);
}
