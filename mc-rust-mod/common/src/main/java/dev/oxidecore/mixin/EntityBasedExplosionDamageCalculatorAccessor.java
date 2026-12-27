package dev.oxidecore.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.EntityBasedExplosionDamageCalculator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes {@code EntityBasedExplosionDamageCalculator.source} so {@link ExplosionMixin}
 * can verify that the calculator's backing entity does not override vanilla explosion hooks.
 */
@Mixin(EntityBasedExplosionDamageCalculator.class)
public interface EntityBasedExplosionDamageCalculatorAccessor {
    @Accessor("source")
    Entity oxidecore$getSource();
}
