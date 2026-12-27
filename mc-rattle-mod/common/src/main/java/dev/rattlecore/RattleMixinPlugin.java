package dev.rattlecore;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Guards every RattleCore Mixin with config switches so users can disable any hook
 * immediately if another optimization mod modifies the exact same method.
 */
public final class RattleMixinPlugin implements IMixinConfigPlugin {
    private RattleConfig config;
    private static volatile boolean detectedLightingReplacement;
    private static volatile boolean detectedHeightmapReplacement;

    public static boolean isLightingReplacementDetected() {
        return detectedLightingReplacement
                || hasLightingReplacement(RattleMixinPlugin.class.getClassLoader())
                || hasLightingReplacement(Thread.currentThread().getContextClassLoader());
    }

    public static boolean isHeightmapReplacementDetected() {
        return detectedHeightmapReplacement
                || hasHeightmapReplacement(RattleMixinPlugin.class.getClassLoader())
                || hasHeightmapReplacement(Thread.currentThread().getContextClassLoader());
    }

    @Override
    public void onLoad(String mixinPackage) {
        this.config = RattleConfig.get();
        detectedLightingReplacement = hasLightingReplacement(RattleMixinPlugin.class.getClassLoader())
                || hasLightingReplacement(Thread.currentThread().getContextClassLoader());
        detectedHeightmapReplacement = hasHeightmapReplacement(RattleMixinPlugin.class.getClassLoader())
                || hasHeightmapReplacement(Thread.currentThread().getContextClassLoader());
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (config == null) config = RattleConfig.get();
        if (mixinClassName.endsWith("DataLayerMixin")) {
            // Probe resources without loading or transforming the lighting engine.
            return config.enableDataLayerCopy
                    && !hasLightingReplacement(RattleMixinPlugin.class.getClassLoader())
                    && !hasLightingReplacement(Thread.currentThread().getContextClassLoader());
        }
        if (mixinClassName.endsWith("SimpleBitStorageMixin")) {
            return config.enableBitStorageUnpack;
        }
        if (mixinClassName.endsWith("PalettedContainerMixin")) {
            return config.enablePalettedCount;
        }
        if (mixinClassName.endsWith("PalettedContainerDataMixin")) {
            return config.enablePalettedCopyFrom;
        }
        if (mixinClassName.endsWith("HeightmapMixin")) {
            return config.enableHeightmapPrime
                    && !hasHeightmapReplacement(RattleMixinPlugin.class.getClassLoader())
                    && !hasHeightmapReplacement(Thread.currentThread().getContextClassLoader());
        }
        if (mixinClassName.endsWith("HeightmapAccessor") || mixinClassName.endsWith("PalettedContainerAccessor")) {
            return config.enableHeightmapPrime;
        }
        if (mixinClassName.endsWith("FriendlyByteBufMixin")) {
            return config.enableWireCodec;
        }
        if (mixinClassName.endsWith("DebugScreenOverlayMixin")) {
            return config.enableDebugHud;
        }
        if (mixinClassName.endsWith("KeyboardHandlerMixin")) {
            return true;
        }
        return config.enabled;
    }

    private static boolean hasLightingReplacement(ClassLoader loader) {
        return loader != null && (loader.getResource("ca/spottedleaf/starlight/common/light/StarLightEngine.class") != null
                || loader.getResource("ca/spottedleaf/moonrise/patches/starlight/light/StarLightEngine.class") != null);
    }

    private static boolean hasHeightmapReplacement(ClassLoader loader) {
        if (loader == null) {
            return false;
        }
        return loader.getResource("net/caffeinemc/mods/lithium/mixin/world/chunk_heightmap/HeightmapMixin.class") != null
                || loader.getResource("me/jellysquid/mods/lithium/mixin/world/chunk_heightmap/HeightmapMixin.class") != null
                || loader.getResource("com/ishland/c2me/opts/worldgen/general/mixin/heightmap/MixinHeightmap.class") != null
                || loader.getResource("com/ishland/c2me/opts/chunk_access/mixin/heightmap/MixinHeightmap.class") != null;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
