package dev.rattlecore.mixin;

import net.minecraft.world.level.chunk.PalettedContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Clean read-only Mixin accessor for {@link PalettedContainer#data}.
 */
@Mixin(PalettedContainer.class)
public interface PalettedContainerAccessor<T> {
    @Accessor("data")
    PalettedContainer.Data<T> rattlecore$getData();
}
