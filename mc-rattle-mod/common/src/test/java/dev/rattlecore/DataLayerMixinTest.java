package dev.rattlecore;

import dev.rattlecore.mixin.DataLayerMixin;
import net.minecraft.world.level.chunk.DataLayer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class DataLayerMixinTest {
    @Test
    void copyCallbackOnlyCancelsForAUniformNibble() throws ReflectiveOperationException {
        // Exercise the actual injection with a standalone callback, without starting a game.
        Method copy = DataLayerMixin.class.getDeclaredMethod("rattlecore$copyUniformLayer", CallbackInfoReturnable.class);
        copy.setAccessible(true);
        class Layer extends DataLayerMixin {
            DataLayer tryCopy(byte[] bytes) throws ReflectiveOperationException {
                data = bytes;
                var callback = new CallbackInfoReturnable<DataLayer>("copy", true);
                copy.invoke(this, callback);
                assertEquals(callback.isCancelled(), callback.getReturnValue() != null);
                return callback.getReturnValue();
            }
        }
        Layer layer = new Layer();
        long before = RattleNative.STAT_DATALAYER_COMPACT_CALLS.get();
        assertNull(layer.tryCopy(null));
        assertNull(layer.tryCopy(new byte[2047]));
        byte[] bytes = new byte[2048];
        Arrays.fill(bytes, (byte) 0xF0);
        assertNull(layer.tryCopy(bytes));
        for (int nibble = 0; nibble < 16; nibble++) {
            Arrays.fill(bytes, (byte) (nibble * 0x11));
            DataLayer compact = layer.tryCopy(bytes);
            assertTrue(compact.isDefinitelyFilledWith(nibble));
            assertArrayEquals(bytes, compact.getData());
            bytes[2047] ^= 1;
            assertNull(layer.tryCopy(bytes));
            assertNotEquals(bytes[2047], compact.getData()[2047]);
        }
        assertEquals(before + 16, RattleNative.STAT_DATALAYER_COMPACT_CALLS.get());
    }

    @Test
    void lightingEngineResourcesDisableOnlyTheDataLayerHook(@TempDir Path dir) throws Exception {
        RattleMixinPlugin plugin = new RattleMixinPlugin();
        plugin.onLoad("dev.rattlecore.mixin");
        Thread thread = Thread.currentThread();
        ClassLoader original = thread.getContextClassLoader();
        for (String resource : new String[] {
                "ca/spottedleaf/starlight/common/light/StarLightEngine.class",
                "ca/spottedleaf/moonrise/patches/starlight/light/StarLightEngine.class" }) {
            Path root = Files.createTempDirectory(dir, "engine");
            Files.createDirectories(root.resolve(resource).getParent());
            Files.createFile(root.resolve(resource));
            try (URLClassLoader loader = new URLClassLoader(new URL[] {root.toUri().toURL()}, original)) {
                thread.setContextClassLoader(loader);
                assertFalse(plugin.shouldApplyMixin("DataLayer", "dev.rattlecore.mixin.DataLayerMixin"));
                assertTrue(plugin.shouldApplyMixin("SimpleBitStorage", "dev.rattlecore.mixin.SimpleBitStorageMixin"));
            } finally {
                thread.setContextClassLoader(original);
            }
        }
        assertTrue(plugin.shouldApplyMixin("DataLayer", "dev.rattlecore.mixin.DataLayerMixin"));
    }

    @Test
    void existingConfigsDefaultToCompactionAndRespectOptOut(@TempDir Path dir) throws Exception {
        Path config = dir.resolve("rattlecore.properties");
        assertTrue(RattleConfig.load(config).enableDataLayerCopy);
        assertTrue(Files.readString(config).contains("enable_data_layer_copy=true"));
        Files.writeString(config, "enabled=true\nenable_debug_hud=false\n");
        assertTrue(RattleConfig.load(config).enableDataLayerCopy);
        Files.writeString(config, "enable_data_layer_copy=false\n");
        assertFalse(RattleConfig.load(config).enableDataLayerCopy);
        Files.writeString(config, "enabled=false\nenable_data_layer_copy=true\n");
        assertFalse(RattleConfig.load(config).enableDataLayerCopy);
    }
}
