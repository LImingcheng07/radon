package dev.oxidecore;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Guards every OxideCore Mixin via {@link OxideConfig} and automatically disables
 * network compression & encryption Mixins when Krypton or Velocity-Native is present.
 */
public final class OxideMixinPlugin implements IMixinConfigPlugin {
    private OxideConfig config;
    private boolean kryptonOrVelocityDetected;

    @Override
    public void onLoad(String mixinPackage) {
        this.config = OxideConfig.get();
        this.kryptonOrVelocityDetected = detectKryptonOrVelocityNative();
        if (this.kryptonOrVelocityDetected) {
            OxideCore.LOGGER.info(
                    "OxideCore detected Krypton / Velocity-Native; automatically disabling network "
                            + "compression and encryption Mixins for zero-conflict coexistence "
                            + "(region compression and mipmap acceleration remain active).");
        }
    }

    static boolean detectKryptonOrVelocityNative() {
        ClassLoader cl = OxideMixinPlugin.class.getClassLoader();
        if (cl == null) {
            cl = Thread.currentThread().getContextClassLoader();
        }
        if (cl == null) {
            return false;
        }
        return cl.getResource("me/steinborn/krypton/mod/Krypton.class") != null
                || cl.getResource("com/velocitypowered/natives/compression/VelocityCompressor.class") != null;
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (this.config == null) {
            return true;
        }
        if (mixinClassName.endsWith("CompressionDecoderMixin")
                || mixinClassName.endsWith("CompressionEncoderMixin")) {
            return !this.kryptonOrVelocityDetected && this.config.enableNetworkCompression;
        }
        if (mixinClassName.endsWith("CryptMixin")
                || mixinClassName.endsWith("CipherBaseMixin")) {
            return !this.kryptonOrVelocityDetected && this.config.enableNetworkEncryption;
        }
        if (mixinClassName.endsWith("RegionFileVersionMixin")) {
            return this.config.enableRegionCompression;
        }
        if (mixinClassName.endsWith("NativeImageAccessor")
                || mixinClassName.endsWith("MipmapGeneratorMixin")) {
            return this.config.enableMipmapAcceleration;
        }
        if (mixinClassName.endsWith("DebugScreenOverlayMixin")) {
            return this.config.enableDebugHud;
        }
        return this.config.enabled;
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
