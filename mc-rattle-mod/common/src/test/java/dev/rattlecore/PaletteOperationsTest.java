package dev.rattlecore;

import net.minecraft.core.IdMapper;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.chunk.HashMapPalette;
import net.minecraft.world.level.chunk.Palette;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PaletteOperationsTest {
    private static Palette<String> palette(String... values) {
        return new HashMapPalette<>(new IdMapper<>(), 8, null, List.of(values));
    }

    @Test
    void countsSurviveNestedCallbacksAndNarrowerReuse() {
        Palette<String> palette = palette("a", "b", "c");
        SimpleBitStorage outer = new SimpleBitStorage(8, 4096);
        SimpleBitStorage inner = new SimpleBitStorage(1, 64);
        outer.set(0, 1);
        outer.set(1, 2);
        inner.set(0, 1);
        inner.set(1, 1);
        List<String> result = new ArrayList<>();
        assertTrue(PaletteOperations.count(palette, outer, (value, count) -> {
            result.add(value + count);
            if (value.equals("a")) {
                assertTrue(PaletteOperations.count(palette, inner, (v, n) -> result.add(v + n)));
            }
        }));
        assertEquals(List.of("a4094", "a62", "b2", "b1", "c1"), result);
        result.clear();
        assertTrue(PaletteOperations.count(palette, inner, (v, n) -> result.add(v + n)));
        assertEquals(List.of("a62", "b2"), result);
    }

    @Test
    void nestedCopyKeepsOuterRemapAndFirstSeenOrder() {
        Palette<String> sourcePalette = palette("a", "b", "c");
        SimpleBitStorage source = new SimpleBitStorage(4, 4096);
        source.set(0, 2);
        source.set(1, 1);
        source.set(4095, 2);
        SimpleBitStorage destination = new SimpleBitStorage(5, 4096);
        Palette<String> destPalette = new HashMapPalette<>(new IdMapper<>(), 5, null) {
            @Override
            public int idFor(String value) {
                if (value.equals("b")) {
                    SimpleBitStorage nested = new SimpleBitStorage(2, 64);
                    assertTrue(PaletteOperations.copyFrom(sourcePalette, nested, palette(), new SimpleBitStorage(3, 64)));
                }
                return super.idFor(value);
            }
        };
        assertTrue(PaletteOperations.copyFrom(sourcePalette, source, destPalette, destination));
        assertEquals(3, destPalette.getSize());
        assertEquals("c", destPalette.valueFor(0));
        assertEquals("b", destPalette.valueFor(1));
        assertEquals("a", destPalette.valueFor(2));
        for (int i = 0; i < 4096; i++) {
            assertEquals(sourcePalette.valueFor(source.get(i)), destPalette.valueFor(destination.get(i)));
        }
    }

    @Test
    void rejectsOversizedPalettesAndInvalidLateIdsBeforeMutation() {
        SimpleBitStorage dest = new SimpleBitStorage(5, 64);
        Palette<String> destPalette = palette();
        assertFalse(PaletteOperations.copyFrom(palette("a", "b", "c"), new SimpleBitStorage(1, 64), destPalette, dest));
        SimpleBitStorage source = new SimpleBitStorage(4, 64);
        source.set(63, 2);
        assertFalse(PaletteOperations.copyFrom(palette("a", "b"), source, destPalette, dest));
        assertEquals(0, destPalette.getSize());
        assertArrayEquals(new long[dest.getRaw().length], dest.getRaw());
    }

    @Test
    void invalidMappedIdUsesVanillaRangeCheckWithoutReplayingIdFor() {
        for (int invalid : new int[] { -1, 32 }) {
            List<String> calls = new ArrayList<>();
            Palette<String> destPalette = new HashMapPalette<>(new IdMapper<>(), 5, null) {
                @Override
                public int idFor(String value) {
                    calls.add(value);
                    return value.equals("a") ? 7 : invalid;
                }
            };
            SimpleBitStorage source = new SimpleBitStorage(4, 64);
            source.set(1, 1);
            SimpleBitStorage dest = new SimpleBitStorage(5, 64);
            var expected = assertThrows(IllegalArgumentException.class, () -> dest.set(1, invalid));
            var actual = assertThrows(IllegalArgumentException.class,
                    () -> PaletteOperations.copyFrom(palette("a", "b"), source, destPalette, dest));
            assertEquals(expected.getMessage(), actual.getMessage());
            assertEquals(List.of("a", "b"), calls);
            assertEquals(7, dest.get(0));
            assertEquals(0, dest.get(1));
        }
    }
}
