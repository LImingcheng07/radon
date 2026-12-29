package dev.rattlecore;

import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.chunk.GlobalPalette;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;

import java.util.Arrays;

/** Bulk operations used by the count and resize hooks. False leaves vanilla free to run. */
public final class PaletteOperations {
    private record CopyScratch(int[] unpacked, int[] remap) {}

    // A null slot means a callback on this thread is still using the shared arrays.
    private static final ThreadLocal<int[]> BINS = ThreadLocal.withInitial(() -> new int[256]);
    private static final ThreadLocal<CopyScratch> COPY = ThreadLocal.withInitial(
            () -> new CopyScratch(new int[4096], new int[256]));

    private PaletteOperations() {}

    public static <T> boolean count(Palette<T> palette, SimpleBitStorage storage,
                                    PalettedContainer.CountConsumer<T> consumer) {
        if (!RattleConfig.get().enablePalettedCount) return false;
        int bits = storage.getBits();
        int size = storage.getSize();
        if (bits < 1 || bits > 8 || size < 64) return false;
        int numBins = 1 << bits;
        int[] cached = BINS.get();
        if (cached != null) BINS.set(null);
        try {
            int[] bins = cached != null ? cached : new int[numBins];
            if (!RattleNative.histogramBitStorage(storage.getRaw(), bits, 64 / bits, size, bins)) return false;
            // Higher bins may still contain counts from a wider section.
            for (int id = 0; id < numBins; id++) {
                int count = bins[id];
                if (count != 0) consumer.accept(palette.valueFor(id), count);
            }
            return true;
        } finally {
            if (cached != null) BINS.set(cached);
        }
    }

    public static <T> boolean copyFrom(Palette<T> oldPalette, SimpleBitStorage source,
                                       Palette<T> palette, SimpleBitStorage dest) {
        if (!RattleConfig.get().enablePalettedCopyFrom) return false;
        int size = source.getSize();
        int oldBits = source.getBits();
        int newBits = dest.getBits();
        if (size < 64 || size != dest.getSize() || oldBits < 1 || oldBits > 8
                || newBits < oldBits || newBits > 32 || !RattleNative.isAvailable()) return false;

        int capacity = 1 << oldBits;
        int oldSize = oldPalette.getSize();
        if (oldSize <= 0 || oldSize > capacity) return false;
        // Resize builds fresh Data. A GlobalPalette reads registry IDs and is never empty.
        if (!(palette instanceof GlobalPalette<?>) && palette.getSize() != 0) return false;

        CopyScratch cached = size <= 4096 ? COPY.get() : null;
        if (cached != null) COPY.set(null);
        try {
            int[] unpacked = cached != null ? cached.unpacked : new int[size];
            int[] remap = cached != null ? cached.remap : new int[capacity];
            if (!RattleNative.unpackBitStorage(source.getRaw(), oldBits, 64 / oldBits, unpacked, size)) return false;
            for (int i = 0; i < size; i++) {
                int oldId = unpacked[i];
                if (oldId < 0 || oldId >= oldSize || oldId >= remap.length) return false;
            }

            // From the first idFor onward never restart copyFrom against a mutated palette.
            Arrays.fill(remap, 0, oldSize, -1);
            long maxNewId = (1L << newBits) - 1;
            for (int i = 0; i < size; i++) {
                int oldId = unpacked[i];
                int mapped = remap[oldId];
                if (mapped < 0) {
                    mapped = palette.idFor(oldPalette.valueFor(oldId));
                    if (mapped < 0 || Integer.toUnsignedLong(mapped) > maxNewId) {
                        // Restore the prefix, then let vanilla set() reject this exact ID.
                        for (int j = 0; j < i; j++) dest.set(j, unpacked[j]);
                        dest.set(i, mapped);
                        // A modded set() may accept it. Continue without repeating idFor.
                        for (int j = i + 1; j < size; j++) {
                            dest.set(j, palette.idFor(oldPalette.valueFor(unpacked[j])));
                        }
                        return true;
                    }
                    remap[oldId] = mapped;
                }
                unpacked[i] = mapped;
            }
            if (RattleNative.packGeneric(unpacked, size, newBits, 64 / newBits, dest.getRaw()) != 0) {
                for (int i = 0; i < size; i++) dest.set(i, unpacked[i]);
            } else {
                RattleNative.STAT_COPYFROM_CALLS.incrementAndGet();
            }
            return true;
        } finally {
            if (cached != null) COPY.set(cached);
        }
    }
}
