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

    @Override
    public void onLoad(String mixinPackage) {
        this.config = RattleConfig.get();
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (config == null) {
            return true;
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
        if (mixinClassName.endsWith("DebugScreenOverlayMixin")) {
            return config.enableDebugHud;
        }
        return config.enabled;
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
