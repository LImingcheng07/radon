package dev.rattlecore;

import dev.rattlecore.mixin.HeightmapAccessor;
import dev.rattlecore.mixin.PalettedContainerAccessor;
import net.minecraft.util.BitStorage;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.Arrays;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Vanilla-exact bulk heightmap priming backed by Rattle PROVED
 * {@code horizon_rattle_unpack_scan_u4_section_heights} on Linux and AVX2/scalar parity kernels.
 */
public final class HeightmapOperations {
    private static final int MAX_HEIGHTMAPS = 7;
    private static final int MAX_WORLD_HEIGHT = 65500;
    private static final int MAX_BASE = 65520;

    private static final class Scratch {
        final byte[] rem = new byte[256];
        final short[] heights = new short[1792];
        final short[] left = new short[7];
        final byte[] lut16 = new byte[16];
        final byte[] lut256 = new byte[256];
        final Heightmap[] maps = new Heightmap[MAX_HEIGHTMAPS];
        @SuppressWarnings("unchecked")
        final Predicate<BlockState>[] predicates = new Predicate[MAX_HEIGHTMAPS];
    }

    // A null slot means this thread is re-entering priming; allocate an isolated scratch.
    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private HeightmapOperations() {
    }

    public static boolean primeHeightmaps(ChunkAccess chunk, Set<Heightmap.Types> types) {
        if (!RattleConfig.get().enableHeightmapPrime
                || !RattleNative.isAvailable() || chunk == null || types == null
                || types.isEmpty() || types.size() > MAX_HEIGHTMAPS) {
            return false;
        }
        if (chunk instanceof EmptyLevelChunk) {
            return false;
        }
        if (chunk instanceof LevelChunk lc && lc.getLevel() != null && lc.getLevel().isDebug()) {
            return false;
        }
        int minBuildHeight = chunk.getMinBuildHeight();
        int chunkHeight = chunk.getHeight();
        if (chunkHeight <= 0 || chunkHeight > MAX_WORLD_HEIGHT) {
            return false;
        }
        LevelChunkSection[] sections = chunk.getSections();
        if (sections == null || sections.length == 0) {
            return false;
        }

        int highestSectionIndex = chunk.getHighestFilledSectionIndex();
        if (highestSectionIndex >= sections.length) {
            return false;
        }

        Scratch cached = SCRATCH.get();
        if (cached != null) {
            SCRATCH.set(null);
        }
        try {
            Scratch s = cached != null ? cached : new Scratch();
            int count = 0;
            for (Heightmap.Types type : types) {
                if (type == null || count >= MAX_HEIGHTMAPS) {
                    return false;
                }
                Heightmap hm = chunk.getOrCreateHeightmapUnprimed(type);
                if (hm == null) {
                    return false;
                }
                s.maps[count] = hm;
                s.predicates[count] = ((HeightmapAccessor) hm).rattlecore$getIsOpaque();
                count++;
            }
            if (count == 0 || highestSectionIndex < 0) {
                return true;
            }

            byte initMask = (byte) ((1 << count) - 1);
            Arrays.fill(s.rem, initMask);
            Arrays.fill(s.heights, 0, count * 256, (short) 0);
            for (int m = 0; m < count; m++) {
                s.left[m] = 256;
            }
            for (int m = count; m < MAX_HEIGHTMAPS; m++) {
                s.left[m] = 0;
            }

            for (int sIdx = highestSectionIndex; sIdx >= 0; sIdx--) {
                if (allResolved(s.left, count)) {
                    break;
                }
                LevelChunkSection section = sections[sIdx];
                if (section == null || section.hasOnlyAir()) {
                    continue;
                }
                int sectionBottomY = chunk.getSectionYFromSectionIndex(sIdx) << 4;
                int base = (sectionBottomY - minBuildHeight) + 1;
                if (base < 1 || base > MAX_BASE) {
                    return false;
                }

                PalettedContainer<BlockState> states = section.getStates();
                @SuppressWarnings("unchecked")
                PalettedContainer.Data<BlockState> data =
                        ((PalettedContainerAccessor<BlockState>) (Object) states).rattlecore$getData();
                scanSectionData(data, section, base, count, s.predicates,
                        s.rem, s.heights, s.left, s.lut16, s.lut256);
                RattleNative.STAT_HEIGHTMAP_SECTIONS.incrementAndGet();
            }

            for (int m = 0; m < count; m++) {
                HeightmapAccessor hm = (HeightmapAccessor) s.maps[m];
                int offset = m * 256;
                for (int col = 0; col < 256; col++) {
                    int h = s.heights[offset + col] & 0xFFFF;
                    if (h != 0) {
                        hm.rattlecore$invokeSetHeight(col & 15, col >>> 4, h + minBuildHeight);
                    }
                }
            }
            return true;
        } finally {
            if (cached != null) {
                Arrays.fill(cached.maps, null);
                Arrays.fill(cached.predicates, null);
                SCRATCH.set(cached);
            }
        }
    }

    /**
     * Scans a single non-air chunk section top-down (Y=15..0) into {@code rem}/{@code heights}/{@code left}.
     * Package-private so unit tests can verify every storage path directly.
     */
    static void scanSectionData(
            PalettedContainer.Data<BlockState> data,
            LevelChunkSection section,
            int base,
            int count,
            Predicate<BlockState>[] predicates,
            byte[] rem,
            short[] heights,
            short[] left,
            byte[] lut16,
            byte[] lut256) {
        BitStorage storage = data.storage();
        Palette<BlockState> palette = data.palette();
        int bits = storage.getBits();

        // Case A: SingleValuePalette / ZeroBitStorage
        if (bits == 0) {
            BlockState single = palette.valueFor(0);
            if (single != null && !single.is(Blocks.AIR)) {
                int hitMask = computeOpaqueMask(single, predicates, count);
                if (hitMask != 0) {
                    short hVal = (short) (base + 15);
                    for (int col = 0; col < 256; col++) {
                        int r = rem[col] & 0xFF;
                        int hit = r & hitMask;
                        if (hit != 0) {
                            rem[col] = (byte) (r ^ hit);
                            int bitsLeft = hit;
                            while (bitsLeft != 0) {
                                int m = Integer.numberOfTrailingZeros(bitsLeft);
                                bitsLeft &= bitsLeft - 1;
                                heights[m * 256 + col] = hVal;
                                left[m] = (short) ((left[m] & 0xFFFF) - 1);
                            }
                        }
                    }
                }
            }
            return;
        }

        // Case B: 4-bit SimpleBitStorage -> Rattle PROVED scan_u4_section_heights / AVX2
        if (bits == 4 && storage instanceof SimpleBitStorage sbs
                && sbs.getSize() == 4096) {
            long[] raw = sbs.getRaw();
            int pSize = palette.getSize();
            if (raw.length == 256 && pSize >= 0 && pSize <= 16) {
                for (int p = 0; p < pSize; p++) {
                    BlockState st = palette.valueFor(p);
                    lut16[p] = (st != null && !st.is(Blocks.AIR))
                            ? (byte) computeOpaqueMask(st, predicates, count)
                            : 0;
                }
                for (int p = pSize; p < 16; p++) {
                    lut16[p] = 0;
                }
                if (RattleNative.scanU4SectionHeights(raw, lut16, base, count, rem, heights, left) == 0) {
                    return;
                }
            }
        }

        // Case C: 1..8-bit (non-4) SimpleBitStorage -> native unpack + top-down plane scan
        if (bits >= 1 && bits <= 8 && bits != 4 && storage instanceof SimpleBitStorage sbs
                && sbs.getSize() == 4096) {
            int vpl = 64 / bits;
            int expectedWords = (4096 + vpl - 1) / vpl;
            int lutLen = 1 << bits;
            long[] raw = sbs.getRaw();
            int pSize = palette.getSize();
            if (raw.length >= expectedWords && pSize >= 0 && pSize <= lutLen) {
                for (int p = 0; p < pSize; p++) {
                    BlockState st = palette.valueFor(p);
                    lut256[p] = (st != null && !st.is(Blocks.AIR))
                            ? (byte) computeOpaqueMask(st, predicates, count)
                            : 0;
                }
                for (int p = pSize; p < lutLen; p++) {
                    lut256[p] = 0;
                }
                if (RattleNative.scanBitsSectionHeights(raw, bits, vpl, lut256, lutLen,
                        base, count, rem, heights, left) == 0) {
                    return;
                }
            }
        }

        // Case D: bits > 8 (GlobalPalette) or non-SimpleBitStorage fallback
        for (int ly = 15; ly >= 0; ly--) {
            short hVal = (short) (base + ly);
            boolean any = false;
            for (int z = 0; z < 16; z++) {
                int zOff = z << 4;
                for (int x = 0; x < 16; x++) {
                    int col = zOff | x;
                    int r = rem[col] & 0xFF;
                    if (r == 0) {
                        continue;
                    }
                    BlockState st = section.getBlockState(x, ly, z);
                    if (st.is(Blocks.AIR)) {
                        continue;
                    }
                    int hit = r & computeOpaqueMask(st, predicates, count);
                    if (hit != 0) {
                        any = true;
                        rem[col] = (byte) (r ^ hit);
                        int bitsLeft = hit;
                        while (bitsLeft != 0) {
                            int m = Integer.numberOfTrailingZeros(bitsLeft);
                            bitsLeft &= bitsLeft - 1;
                            heights[m * 256 + col] = hVal;
                            left[m] = (short) ((left[m] & 0xFFFF) - 1);
                        }
                    }
                }
            }
            if (any && allResolved(left, count)) {
                break;
            }
        }
    }

    private static int computeOpaqueMask(BlockState state, Predicate<BlockState>[] predicates, int count) {
        int mask = 0;
        for (int m = 0; m < count; m++) {
            if (predicates[m].test(state)) {
                mask |= (1 << m);
            }
        }
        return mask;
    }

    private static boolean allResolved(short[] left, int count) {
        for (int m = 0; m < count; m++) {
            if (left[m] != 0) {
                return false;
            }
        }
        return true;
    }
}
