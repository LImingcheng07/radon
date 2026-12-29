package dev.oxidecore.mixin;

import com.google.common.collect.Sets;
import dev.oxidecore.OxideConfig;
import dev.oxidecore.OxideExplosionSupport;
import dev.oxidecore.OxideLoaderHooks;
import dev.oxidecore.OxideNative;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.EntityBasedExplosionDamageCalculator;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Accelerates {@link Explosion#explode()} using OxideCore's native Rust raycast and batched
 * entity-exposure kernels while preserving 100.00% vanilla-exact RNG order, block destruction,
 * damage, knockback, and mod compatibility.
 */
@Mixin(Explosion.class)
public abstract class ExplosionMixin {
    @Shadow
    @Final
    private Level level;

    @Shadow
    @Final
    private double x;

    @Shadow
    @Final
    private double y;

    @Shadow
    @Final
    private double z;

    @Shadow
    @Final
    private Entity source;

    @Shadow
    @Final
    private float radius;

    @Shadow
    @Final
    private DamageSource damageSource;

    @Shadow
    @Final
    private ExplosionDamageCalculator damageCalculator;

    @Shadow
    @Final
    private ObjectArrayList<BlockPos> toBlow;

    @Shadow
    @Final
    private Map<Player, Vec3> hitPlayers;

    @Inject(method = "explode", at = @At("HEAD"), cancellable = true)
    private void oxidecore$explode(CallbackInfo ci) {
        if (!OxideConfig.get().enableExplosionAcceleration || !OxideNative.isV02Available()) {
            return;
        }
        if (!(this.radius > 0.0F && this.radius <= 12.0F && Float.isFinite(this.radius))) {
            return;
        }
        if (!Double.isFinite(this.x) || !Double.isFinite(this.y) || !Double.isFinite(this.z)) {
            return;
        }
        if (!(Math.abs(this.x) < 29_999_900.0 && Math.abs(this.z) < 29_999_900.0)) {
            return;
        }

        Class<?> dcClass = this.damageCalculator.getClass();
        if (dcClass == EntityBasedExplosionDamageCalculator.class) {
            Entity calcSource = ((EntityBasedExplosionDamageCalculatorAccessor) this.damageCalculator).oxidecore$getSource();
            if (calcSource == null || !OxideExplosionSupport.isDefaultExplosionEntity(calcSource.getClass())) {
                return;
            }
        } else if (dcClass != ExplosionDamageCalculator.class) {
            return;
        }

        int reach = (int) Math.ceil((this.radius * 1.3F / 0.22500001F) * 0.300000012F) + 2;
        int minBuildY = this.level.getMinBuildHeight();
        int maxBuildY = this.level.getMaxBuildHeight();
        int originX = Mth.floor(this.x) - reach;
        int originZ = Mth.floor(this.z) - reach;
        int sideX = reach * 2 + 1;
        int sideZ = reach * 2 + 1;
        int originY = Math.max(minBuildY, Mth.floor(this.y) - reach);
        int maxGridY = Math.min(maxBuildY - 1, Mth.floor(this.y) + reach);
        int sideY = maxGridY - originY + 1;
        if (sideY <= 0
                || sideX > OxideExplosionSupport.MAX_RAYCAST_SIDE
                || sideY > OxideExplosionSupport.MAX_RAYCAST_SIDE
                || sideZ > OxideExplosionSupport.MAX_RAYCAST_SIDE) {
            return;
        }

        OxideExplosionSupport.Scratch scratch = OxideExplosionSupport.tryAcquire();
        if (scratch == null) {
            return;
        }

        int maxUsedChunkSlots = 0;
        try {
            // Verify all touched chunks are loaded BEFORE emitting GameEvent so unloaded chunk
            // edges can fall back to vanilla cleanly with zero side effects.
            int minCx = SectionPos.blockToSectionCoord(originX);
            int maxCx = SectionPos.blockToSectionCoord(originX + sideX - 1);
            int minCz = SectionPos.blockToSectionCoord(originZ);
            int maxCz = SectionPos.blockToSectionCoord(originZ + sideZ - 1);
            int chunksX = maxCx - minCx + 1;
            int chunksZ = maxCz - minCz + 1;
            int chunkCount = chunksX * chunksZ;
            scratch.ensureChunkCacheCapacity(chunkCount);

            ChunkSource chunkSource = this.level.getChunkSource();
            int cIdx = 0;
            for (int cz = minCz; cz <= maxCz; cz++) {
                for (int cx = minCx; cx <= maxCx; cx++) {
                    LevelChunk chunk = chunkSource.getChunkNow(cx, cz);
                    if (chunk == null) {
                        maxUsedChunkSlots = cIdx;
                        return;
                    }
                    scratch.chunkCache[cIdx++] = chunk;
                }
            }
            maxUsedChunkSlots = cIdx;

            // ---- Point of no return: emit GameEvent in exact vanilla order ----
            Explosion self = (Explosion) (Object) this;
            Vec3 expCenter = new Vec3(this.x, this.y, this.z);
            this.level.gameEvent(this.source, GameEvent.EXPLODE, expCenter);

            // Populate resistance cube directly from LevelChunkSections (skipping air-only sections)
            int totalCells = sideX * sideY * sideZ;
            scratch.ensureRaycastCapacity(totalCells);
            float[] resistGrid = scratch.resistGrid;
            Arrays.fill(resistGrid, 0, totalCells, Float.NaN);

            int minSecY = SectionPos.blockToSectionCoord(originY);
            int maxSecY = SectionPos.blockToSectionCoord(maxGridY);
            int minSection = this.level.getMinSection();
            boolean customResistance = OxideLoaderHooks.hasCustomResistanceHook();
            BlockPos.MutableBlockPos mutablePos = scratch.mutablePos;

            cIdx = 0;
            for (int cz = minCz; cz <= maxCz; cz++) {
                int chunkMinZ = cz << 4;
                int zStart = Math.max(originZ, chunkMinZ);
                int zEnd = Math.min(originZ + sideZ - 1, chunkMinZ + 15);
                for (int cx = minCx; cx <= maxCx; cx++) {
                    LevelChunk chunk = scratch.chunkCache[cIdx++];
                    LevelChunkSection[] sections = chunk.getSections();
                    int chunkMinX = cx << 4;
                    int xStart = Math.max(originX, chunkMinX);
                    int xEnd = Math.min(originX + sideX - 1, chunkMinX + 15);

                    for (int sy = minSecY; sy <= maxSecY; sy++) {
                        int secArrayIdx = sy - minSection;
                        if (secArrayIdx < 0 || secArrayIdx >= sections.length) {
                            continue;
                        }
                        LevelChunkSection section = sections[secArrayIdx];
                        if (section == null || section.hasOnlyAir()) {
                            continue;
                        }
                        int secMinY = sy << 4;
                        int yStart = Math.max(originY, secMinY);
                        int yEnd = Math.min(maxGridY, secMinY + 15);

                        for (int wy = yStart; wy <= yEnd; wy++) {
                            int ly = wy & 15;
                            int dyOff = (wy - originY) * sideZ;
                            for (int wz = zStart; wz <= zEnd; wz++) {
                                int lz = wz & 15;
                                int rowOff = (dyOff + (wz - originZ)) * sideX - originX;
                                if (customResistance) {
                                    for (int wx = xStart; wx <= xEnd; wx++) {
                                        BlockState state = section.getBlockState(wx & 15, ly, lz);
                                        FluidState fluid = state.getFluidState();
                                        if (state.isAir() && fluid.isEmpty()) {
                                            continue;
                                        }
                                        mutablePos.set(wx, wy, wz);
                                        float res = OxideLoaderHooks.getResistance(
                                                this.level, mutablePos, state, fluid, self);
                                        // Non-air NaN resistance is present (Optional.of(NaN)): vanilla
                                        // terminates the ray immediately without breaking the block; map
                                        // to +Inf so NaN remains reserved strictly for Optional.empty().
                                        resistGrid[rowOff + wx] = Float.isNaN(res) ? Float.POSITIVE_INFINITY : res;
                                    }
                                } else {
                                    for (int wx = xStart; wx <= xEnd; wx++) {
                                        BlockState state = section.getBlockState(wx & 15, ly, lz);
                                        FluidState fluid = state.getFluidState();
                                        if (state.isAir() && fluid.isEmpty()) {
                                            continue;
                                        }
                                        float res = Math.max(
                                                state.getBlock().getExplosionResistance(),
                                                fluid.getExplosionResistance());
                                        resistGrid[rowOff + wx] = Float.isNaN(res) ? Float.POSITIVE_INFINITY : res;
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Consume level.random.nextFloat() exactly 1,352 times in exact vanilla (ix, iy, iz) order
            float[] rayStrengths = scratch.rayStrengths;
            int rIdx = 0;
            for (int ix = 0; ix < 16; ix++) {
                for (int iy = 0; iy < 16; iy++) {
                    for (int iz = 0; iz < 16; iz++) {
                        if (ix == 0 || ix == 15 || iy == 0 || iy == 15 || iz == 0 || iz == 15) {
                            rayStrengths[rIdx++] = this.radius * (0.7F + this.level.random.nextFloat() * 0.6F);
                        }
                    }
                }
            }

            int[] packedOffsets = scratch.packedOffsets;
            int written = OxideNative.explosionRaycast(
                    resistGrid,
                    originX, originY, originZ,
                    sideX, sideY, sideZ,
                    minBuildY, maxBuildY,
                    this.x, this.y, this.z,
                    rayStrengths,
                    packedOffsets);

            if (written >= 0) {
                // Insert into default Sets.newHashSet() in exact first-hit order so toBlow.addAll(set)
                // preserves 100% identical vanilla HashSet iteration order prior to Util.shuffle().
                Set<BlockPos> set = Sets.newHashSet();
                for (int i = 0; i < written; i++) {
                    int packed = packedOffsets[i];
                    int dx = (packed >>> 20) & 0x3FF;
                    int dy = (packed >>> 10) & 0x3FF;
                    int dz = packed & 0x3FF;
                    set.add(new BlockPos(originX + dx, originY + dy, originZ + dz));
                }
                this.toBlow.addAll(set);
            } else {
                // Native error fallback using already-generated rayStrengths (never double-consumes RNG)
                oxidecore$vanillaRaycastWithPrecomputedStrengths(rayStrengths);
            }

            // ---- Entity damage & knockback loop ----
            float f2 = this.radius * 2.0F;
            int k1 = Mth.floor(this.x - (double) f2 - 1.0);
            int l1 = Mth.floor(this.x + (double) f2 + 1.0);
            int i2 = Mth.floor(this.y - (double) f2 - 1.0);
            int i1 = Mth.floor(this.y + (double) f2 + 1.0);
            int j2 = Mth.floor(this.z - (double) f2 - 1.0);
            int j1 = Mth.floor(this.z + (double) f2 + 1.0);
            List<Entity> entities = this.level.getEntities(
                    this.source, new AABB((double) k1, (double) i2, (double) j2, (double) l1, (double) i1, (double) j1));
            OxideLoaderHooks.onExplosionDetonate(this.level, self, entities, f2);

            if (!entities.isEmpty()) {
                int entityCount = entities.size();
                boolean hasKnockbackHook = OxideLoaderHooks.hasCustomKnockbackHook();
                scratch.candidates.clear();
                scratch.ensureEntityMappingCapacity(entityCount);
                int[] entityToBatchSlot = scratch.entityToBatchSlot;
                int candCount = 0;
                // Only pre-batch exposures when no external knockback event hook can mutate blocks
                // between entities, and NEVER invoke entity.ignoreExplosion(self) before the live loop.
                if (entityCount >= 2 && !hasKnockbackHook) {
                    double maxDistSq = (double) f2 * (double) f2;
                    for (int idx = 0; idx < entityCount; idx++) {
                        Entity entity = entities.get(idx);
                        entityToBatchSlot[idx] = -1;
                        double rx = entity.getX() - this.x;
                        double ry = entity.getY() - this.y;
                        double rz = entity.getZ() - this.z;
                        if (rx * rx + ry * ry + rz * rz > maxDistSq) {
                            continue;
                        }
                        entityToBatchSlot[idx] = candCount++;
                        scratch.candidates.add(entity);
                    }
                } else {
                    Arrays.fill(entityToBatchSlot, 0, entityCount, -1);
                }

                boolean batchedExposuresValid = false;
                if (candCount >= 2) {
                    scratch.ensureBatchCapacity(candCount);
                    int usedForExposure = oxidecore$computeBatchedExposures(
                            scratch, candCount, minBuildY, maxBuildY, minSection, chunkSource);
                    if (usedForExposure > maxUsedChunkSlots) {
                        maxUsedChunkSlots = usedForExposure;
                    }
                    batchedExposuresValid = usedForExposure >= 0;
                    if (usedForExposure < 0) {
                        // -1 - slotsUsed encodes how many slots were written before aborting
                        int slots = -(usedForExposure + 1);
                        if (slots > maxUsedChunkSlots) {
                            maxUsedChunkSlots = slots;
                        }
                    }
                }

                boolean worldOrEntitiesMutated = false;
                for (int idx = 0; idx < entityCount; idx++) {
                    Entity entity = entities.get(idx);
                    if (entity.ignoreExplosion(self)) {
                        continue;
                    }
                    double d11 = Math.sqrt(entity.distanceToSqr(expCenter)) / (double) f2;
                    if (d11 > 1.0) {
                        continue;
                    }
                    double d5 = entity.getX() - this.x;
                    double d7 = (entity instanceof PrimedTnt ? entity.getY() : entity.getEyeY()) - this.y;
                    double d9 = entity.getZ() - this.z;
                    double d12 = Math.sqrt(d5 * d5 + d7 * d7 + d9 * d9);
                    if (d12 == 0.0) {
                        continue;
                    }
                    d5 /= d12;
                    d7 /= d12;
                    d9 /= d12;

                    AABB beforeBox = entity.getBoundingBox();
                    int slot = (batchedExposuresValid && !worldOrEntitiesMutated) ? entityToBatchSlot[idx] : -1;
                    boolean canUseBatch = slot >= 0
                            && scratch.entityExposures[slot] >= 0.0F
                            && oxidecore$matchesSnapshotBox(beforeBox, scratch.entityAabbs, slot * 6);

                    float seen;
                    if (canUseBatch) {
                        seen = scratch.entityExposures[slot];
                        OxideNative.STAT_EXPLOSION_EXPOSURES_ACCEL.incrementAndGet();
                    } else {
                        seen = Explosion.getSeenPercent(expCenter, entity);
                    }

                    // Only vanilla PrimedTnt / ExperienceOrb are guaranteed side-effect-free against
                    // world blocks and other entities during hurt() / onExplosionHit().
                    Class<?> entityClass = entity.getClass();
                    boolean passiveEntity = (entityClass == PrimedTnt.class || entityClass == ExperienceOrb.class);

                    if (this.damageCalculator.shouldDamageEntity(self, entity)) {
                        double d1 = (1.0 - d11) * (double) seen;
                        float damage = (float) ((d1 * d1 + d1) / 2.0 * 7.0 * (double) f2 + 1.0);
                        entity.hurt(this.damageSource, damage);
                        if (!passiveEntity) {
                            worldOrEntitiesMutated = true;
                        }
                    }

                    // Reuse precomputed exposure ONLY when neither world state nor this entity's AABB changed
                    float seenForKnockback = (!worldOrEntitiesMutated && entity.getBoundingBox().equals(beforeBox))
                            ? seen
                            : Explosion.getSeenPercent(expCenter, entity);

                    double d13 = (1.0 - d11) * (double) seenForKnockback * (double) this.damageCalculator.getKnockbackMultiplier(entity);
                    double d10;
                    if (entity instanceof LivingEntity livingEntity) {
                        d10 = d13 * (1.0 - livingEntity.getAttributeValue(Attributes.EXPLOSION_KNOCKBACK_RESISTANCE));
                    } else {
                        d10 = d13;
                    }

                    d5 *= d10;
                    d7 *= d10;
                    d9 *= d10;
                    Vec3 initialKnockback = new Vec3(d5, d7, d9);
                    Vec3 knockbackVec = OxideLoaderHooks.getExplosionKnockback(this.level, self, entity, initialKnockback);
                    if (hasKnockbackHook) {
                        // A NeoForge ExplosionKnockbackEvent listener may mutate blocks even if returning the same vector.
                        worldOrEntitiesMutated = true;
                    }
                    entity.setDeltaMovement(entity.getDeltaMovement().add(knockbackVec));
                    if (entity instanceof Player player) {
                        if (!player.isSpectator() && (!player.isCreative() || !player.getAbilities().flying)) {
                            this.hitPlayers.put(player, knockbackVec);
                        }
                    }

                    entity.onExplosionHit(this.source);
                    if (!passiveEntity) {
                        worldOrEntitiesMutated = true;
                    }
                }
            }

            OxideNative.STAT_EXPLOSIONS_ACCEL.incrementAndGet();
            ci.cancel();
        } finally {
            scratch.release(maxUsedChunkSlots);
        }
    }

    /**
     * Populates a compact 3-state collision cell grid covering the explosion center and all
     * candidate entity AABBs, then runs {@link OxideNative#explosionEntityExposureBatch}.
     *
     * @return non-negative count of chunk cache slots written on success; {@code -(slotsUsed + 1)}
     *         if the box exceeded limits, touched an unloaded chunk, or native call failed.
     */
    @Unique
    private int oxidecore$computeBatchedExposures(
            OxideExplosionSupport.Scratch scratch,
            int candCount,
            int minBuildY,
            int maxBuildY,
            int minSection,
            ChunkSource chunkSource) {
        int minBx = Mth.floor(this.x);
        int maxBx = minBx;
        int minBy = Mth.floor(this.y);
        int maxBy = minBy;
        int minBz = Mth.floor(this.z);
        int maxBz = minBz;

        double[] aabbs = scratch.entityAabbs;
        for (int i = 0; i < candCount; i++) {
            AABB box = scratch.candidates.get(i).getBoundingBox();
            int base = i * 6;
            aabbs[base] = box.minX;
            aabbs[base + 1] = box.minY;
            aabbs[base + 2] = box.minZ;
            aabbs[base + 3] = box.maxX;
            aabbs[base + 4] = box.maxY;
            aabbs[base + 5] = box.maxZ;

            minBx = Math.min(minBx, Mth.floor(box.minX));
            maxBx = Math.max(maxBx, Mth.floor(box.maxX));
            minBy = Math.min(minBy, Mth.floor(box.minY));
            maxBy = Math.max(maxBy, Mth.floor(box.maxY));
            minBz = Math.min(minBz, Mth.floor(box.minZ));
            maxBz = Math.max(maxBz, Mth.floor(box.maxZ));
        }

        // 1-block padding around the union bounds covers boundary rounding & getSeenPercent offsets
        int eOriginX = minBx - 1;
        int eOriginY = minBy - 1;
        int eOriginZ = minBz - 1;
        int eSideX = (maxBx + 1) - eOriginX + 1;
        int eSideY = (maxBy + 1) - eOriginY + 1;
        int eSideZ = (maxBz + 1) - eOriginZ + 1;
        if (eSideX <= 0 || eSideY <= 0 || eSideZ <= 0
                || eSideX > OxideExplosionSupport.MAX_EXPOSURE_SIDE
                || eSideY > OxideExplosionSupport.MAX_EXPOSURE_SIDE
                || eSideZ > OxideExplosionSupport.MAX_EXPOSURE_SIDE) {
            return -1;
        }

        int minCx = SectionPos.blockToSectionCoord(eOriginX);
        int maxCx = SectionPos.blockToSectionCoord(eOriginX + eSideX - 1);
        int minCz = SectionPos.blockToSectionCoord(eOriginZ);
        int maxCz = SectionPos.blockToSectionCoord(eOriginZ + eSideZ - 1);
        int chunkCount = (maxCx - minCx + 1) * (maxCz - minCz + 1);
        scratch.ensureChunkCacheCapacity(chunkCount);

        int cIdx = 0;
        for (int cz = minCz; cz <= maxCz; cz++) {
            for (int cx = minCx; cx <= maxCx; cx++) {
                LevelChunk chunk = chunkSource.getChunkNow(cx, cz);
                if (chunk == null) {
                    return -(cIdx + 1);
                }
                scratch.chunkCache[cIdx++] = chunk;
            }
        }

        int totalCells = eSideX * eSideY * eSideZ;
        scratch.ensureExposureGridCapacity(totalCells);
        byte[] cellKindGrid = scratch.cellKindGrid;
        Arrays.fill(cellKindGrid, 0, totalCells, (byte) 0);

        int clampedMinY = Math.max(minBuildY, eOriginY);
        int clampedMaxY = Math.min(maxBuildY - 1, eOriginY + eSideY - 1);
        if (clampedMinY <= clampedMaxY) {
            int minSecY = SectionPos.blockToSectionCoord(clampedMinY);
            int maxSecY = SectionPos.blockToSectionCoord(clampedMaxY);

            int idx = 0;
            for (int cz = minCz; cz <= maxCz; cz++) {
                int chunkMinZ = cz << 4;
                int zStart = Math.max(eOriginZ, chunkMinZ);
                int zEnd = Math.min(eOriginZ + eSideZ - 1, chunkMinZ + 15);
                for (int cx = minCx; cx <= maxCx; cx++) {
                    LevelChunk chunk = scratch.chunkCache[idx++];
                    LevelChunkSection[] sections = chunk.getSections();
                    int chunkMinX = cx << 4;
                    int xStart = Math.max(eOriginX, chunkMinX);
                    int xEnd = Math.min(eOriginX + eSideX - 1, chunkMinX + 15);

                    for (int sy = minSecY; sy <= maxSecY; sy++) {
                        int secArrayIdx = sy - minSection;
                        if (secArrayIdx < 0 || secArrayIdx >= sections.length) {
                            continue;
                        }
                        LevelChunkSection section = sections[secArrayIdx];
                        if (section == null || section.hasOnlyAir()) {
                            continue;
                        }
                        int secMinY = sy << 4;
                        int yStart = Math.max(clampedMinY, secMinY);
                        int yEnd = Math.min(clampedMaxY, secMinY + 15);

                        for (int wy = yStart; wy <= yEnd; wy++) {
                            int ly = wy & 15;
                            int dyOff = (wy - eOriginY) * eSideZ;
                            for (int wz = zStart; wz <= zEnd; wz++) {
                                int lz = wz & 15;
                                int rowOff = (dyOff + (wz - eOriginZ)) * eSideX - eOriginX;
                                for (int wx = xStart; wx <= xEnd; wx++) {
                                    BlockState state = section.getBlockState(wx & 15, ly, lz);
                                    if (state.isAir()) {
                                        continue;
                                    }
                                    if (!state.getBlock().hasDynamicShape()
                                            && state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) == Shapes.block()) {
                                        cellKindGrid[rowOff + wx] = 1;
                                    } else {
                                        cellKindGrid[rowOff + wx] = 2;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        int rc = OxideNative.explosionEntityExposureBatch(
                cellKindGrid,
                eOriginX, eOriginY, eOriginZ,
                eSideX, eSideY, eSideZ,
                this.x, this.y, this.z,
                aabbs, candCount,
                scratch.entityExposures);
        return rc >= 0 ? cIdx : -(cIdx + 1);
    }

    @Unique
    private static boolean oxidecore$matchesSnapshotBox(AABB box, double[] aabbs, int base) {
        return Double.doubleToRawLongBits(box.minX) == Double.doubleToRawLongBits(aabbs[base])
                && Double.doubleToRawLongBits(box.minY) == Double.doubleToRawLongBits(aabbs[base + 1])
                && Double.doubleToRawLongBits(box.minZ) == Double.doubleToRawLongBits(aabbs[base + 2])
                && Double.doubleToRawLongBits(box.maxX) == Double.doubleToRawLongBits(aabbs[base + 3])
                && Double.doubleToRawLongBits(box.maxY) == Double.doubleToRawLongBits(aabbs[base + 4])
                && Double.doubleToRawLongBits(box.maxZ) == Double.doubleToRawLongBits(aabbs[base + 5]);
    }

    @Unique
    private void oxidecore$vanillaRaycastWithPrecomputedStrengths(float[] rayStrengths) {
        Explosion self = (Explosion) (Object) this;
        Set<BlockPos> set = Sets.newHashSet();
        int rIdx = 0;
        for (int j = 0; j < 16; j++) {
            for (int k = 0; k < 16; k++) {
                for (int l = 0; l < 16; l++) {
                    if (j == 0 || j == 15 || k == 0 || k == 15 || l == 0 || l == 15) {
                        double d0 = (double) ((float) j / 15.0F * 2.0F - 1.0F);
                        double d1 = (double) ((float) k / 15.0F * 2.0F - 1.0F);
                        double d2 = (double) ((float) l / 15.0F * 2.0F - 1.0F);
                        double d3 = Math.sqrt(d0 * d0 + d1 * d1 + d2 * d2);
                        d0 /= d3;
                        d1 /= d3;
                        d2 /= d3;
                        float f = rayStrengths[rIdx++];
                        double d4 = this.x;
                        double d6 = this.y;
                        double d8 = this.z;

                        for (; f > 0.0F; f -= 0.22500001F) {
                            BlockPos blockpos = BlockPos.containing(d4, d6, d8);
                            BlockState blockstate = this.level.getBlockState(blockpos);
                            FluidState fluidstate = this.level.getFluidState(blockpos);
                            if (!this.level.isInWorldBounds(blockpos)) {
                                break;
                            }
                            Optional<Float> optional = this.damageCalculator.getBlockExplosionResistance(
                                    self, this.level, blockpos, blockstate, fluidstate);
                            if (optional.isPresent()) {
                                f -= (optional.get() + 0.3F) * 0.3F;
                            }
                            if (f > 0.0F && this.damageCalculator.shouldBlockExplode(self, this.level, blockpos, blockstate, f)) {
                                set.add(blockpos);
                            }
                            d4 += d0 * 0.3F;
                            d6 += d1 * 0.3F;
                            d8 += d2 * 0.3F;
                        }
                    }
                }
            }
        }
        this.toBlow.addAll(set);
    }
}
