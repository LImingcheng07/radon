package dev.oxidecore;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Loader-specific hooks for explosion events and context-aware block/fluid resistance.
 *
 * <p>On Fabric, defaults are zero-overhead vanilla no-ops. On NeoForge, {@code OxideCoreNeoForge}
 * wires {@code EventHooks#onExplosionDetonate}, {@code EventHooks#getExplosionKnockback}, and
 * {@code BlockState/FluidState#getExplosionResistance(BlockGetter, BlockPos, Explosion)}.
 */
public final class OxideLoaderHooks {
    @FunctionalInterface
    public interface DetonateHook {
        void onExplosionDetonate(Level level, Explosion explosion, List<Entity> entities, double diameter);
    }

    @FunctionalInterface
    public interface KnockbackHook {
        Vec3 getExplosionKnockback(Level level, Explosion explosion, Entity entity, Vec3 initialVelocity);
    }

    @FunctionalInterface
    public interface ResistanceHook {
        float getResistance(Level level, BlockPos pos, BlockState state, FluidState fluid, Explosion explosion);
    }

    private static final DetonateHook DEFAULT_DETONATE_HOOK = (level, explosion, entities, diameter) -> {};
    private static final KnockbackHook DEFAULT_KNOCKBACK_HOOK = (level, explosion, entity, initialVelocity) -> initialVelocity;

    private static volatile DetonateHook detonateHook = DEFAULT_DETONATE_HOOK;
    private static volatile KnockbackHook knockbackHook = DEFAULT_KNOCKBACK_HOOK;
    private static volatile ResistanceHook resistanceHook = null;

    private OxideLoaderHooks() {
    }

    public static void registerNeoForgeHooks(
            DetonateHook detonate,
            KnockbackHook knockback,
            ResistanceHook resistance) {
        detonateHook = detonate;
        knockbackHook = knockback;
        resistanceHook = resistance;
    }

    public static boolean hasCustomResistanceHook() {
        return resistanceHook != null;
    }

    public static boolean hasCustomKnockbackHook() {
        return knockbackHook != DEFAULT_KNOCKBACK_HOOK;
    }

    public static float getResistance(
            Level level, BlockPos pos, BlockState state, FluidState fluid, Explosion explosion) {
        ResistanceHook hook = resistanceHook;
        if (hook != null) {
            return hook.getResistance(level, pos, state, fluid, explosion);
        }
        return Math.max(state.getBlock().getExplosionResistance(), fluid.getExplosionResistance());
    }

    public static void onExplosionDetonate(Level level, Explosion explosion, List<Entity> entities, double diameter) {
        detonateHook.onExplosionDetonate(level, explosion, entities, diameter);
    }

    public static Vec3 getExplosionKnockback(Level level, Explosion explosion, Entity entity, Vec3 initialVelocity) {
        return knockbackHook.getExplosionKnockback(level, explosion, entity, initialVelocity);
    }
}
