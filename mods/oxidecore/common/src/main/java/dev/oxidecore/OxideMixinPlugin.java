package dev.oxidecore;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Guards every OxideCore Mixin via {@link OxideConfig} and automatically yields conflicting
 * hooks when Krypton/Velocity-Native, Sodium, Lithium (explosions), or C2ME/Noisium (worldgen
 * noise) are detected on the classpath.
 */
public final class OxideMixinPlugin implements IMixinConfigPlugin {
    private OxideConfig config;
    private boolean kryptonOrVelocityDetected;
    private boolean sodiumDetected;
    private boolean lithiumExplosionDetected;
    private boolean noiseConflictDetected;

    private static volatile boolean detectedKrypton;
    private static volatile boolean detectedSodium;
    private static volatile boolean detectedLithiumExplosion;
    private static volatile boolean detectedNoiseConflict;

    public static boolean isKryptonOrVelocityDetected() {
        return detectedKrypton || detectKryptonOrVelocityNative();
    }

    public static boolean isSodiumDetected() {
        return detectedSodium || detectSodium();
    }

    public static boolean isLithiumExplosionDetected() {
        return detectedLithiumExplosion || detectLithiumExplosion();
    }

    public static boolean isNoiseConflictDetected() {
        return detectedNoiseConflict || detectNoiseConflict();
    }

    @Override
    public void onLoad(String mixinPackage) {
        this.config = OxideConfig.get();
        this.kryptonOrVelocityDetected = detectKryptonOrVelocityNative();
        this.sodiumDetected = detectSodium();
        this.lithiumExplosionDetected = detectLithiumExplosion();
        this.noiseConflictDetected = detectNoiseConflict();
        detectedKrypton = this.kryptonOrVelocityDetected;
        detectedSodium = this.sodiumDetected;
        detectedLithiumExplosion = this.lithiumExplosionDetected;
        detectedNoiseConflict = this.noiseConflictDetected;
        if (this.kryptonOrVelocityDetected) {
            OxideCore.LOGGER.info(
                    "OxideCore detected Krypton / Velocity-Native; automatically disabling network "
                            + "compression and encryption Mixins for zero-conflict coexistence.");
        }
        if (this.sodiumDetected) {
            OxideCore.LOGGER.info(
                    "OxideCore detected Sodium; automatically yielding MipmapGeneratorMixin "
                            + "to preserve Sodium's mipmap blending.");
        }
        if (this.lithiumExplosionDetected) {
            OxideCore.LOGGER.info(
                    "OxideCore detected Lithium explosion Mixin; automatically yielding ExplosionMixin "
                            + "for zero-conflict coexistence.");
        }
        if (this.noiseConflictDetected) {
            OxideCore.LOGGER.info(
                    "OxideCore detected C2ME / Noisium worldgen noise optimization; automatically yielding "
                            + "worldgen noise Mixins for zero-conflict coexistence.");
        }
    }

    static boolean detectKryptonOrVelocityNative() {
        return detectKryptonOrVelocityNative(classLoader());
    }

    static boolean detectKryptonOrVelocityNative(ClassLoader cl) {
        if (cl == null) {
            return false;
        }
        return cl.getResource("me/steinborn/krypton/mod/Krypton.class") != null
                || cl.getResource("me/steinborn/krypton/Krypton.class") != null
                || cl.getResource("me/steinborn/krypton/mod/shared/network/compression/MinecraftCompressDecoder.class") != null
                || cl.getResource("one/pkg/kfnp/shared/ModSharedBootstrap.class") != null
                || cl.getResource("one/pkg/kfnp/shared/network/compression/MinecraftCompressDecoder.class") != null
                || cl.getResource("com/velocitypowered/natives/compression/VelocityCompressor.class") != null;
    }

    static boolean detectSodium() {
        ClassLoader cl = classLoader();
        if (cl == null) {
            return false;
        }
        return cl.getResource("net/caffeinemc/mods/sodium/client/SodiumClientMod.class") != null
                || cl.getResource("me/jellysquid/mods/sodium/client/SodiumClientMod.class") != null;
    }

    static boolean detectLithiumExplosion() {
        return detectLithiumExplosion(classLoader());
    }

    static boolean detectLithiumExplosion(ClassLoader cl) {
        if (cl == null) {
            return false;
        }
        return cl.getResource("net/caffeinemc/mods/lithium/mixin/world/explosions/ExplosionMixin.class") != null
                || cl.getResource("net/caffeinemc/mods/lithium/mixin/world/explosions/block_raycast/ExplosionMixin.class") != null
                || cl.getResource("net/caffeinemc/mods/lithium/mixin/world/explosions/cache_exposure/ExplosionMixin.class") != null
                || cl.getResource("me/jellysquid/mods/lithium/mixin/world/explosions/ExplosionMixin.class") != null
                || cl.getResource("me/jellysquid/mods/lithium/mixin/world/explosions/block_raycast/ExplosionMixin.class") != null
                || cl.getResource("me/jellysquid/mods/lithium/mixin/world/explosions/cache_exposure/ExplosionMixin.class") != null;
    }

    static boolean detectNoiseConflict() {
        ClassLoader cl = classLoader();
        if (cl == null) {
            return false;
        }
        return cl.getResource("com/ishland/c2me/opts/math/ModuleEntryPoint.class") != null
                || cl.getResource("com/ishland/c2me/opts/worldgen/vanilla/ModuleEntryPoint.class") != null
                || cl.getResource("io/github/steveplays28/noisium/Noisium.class") != null
                || cl.getResource("dev/uncandango/noisium/Noisium.class") != null;
    }

    private static ClassLoader classLoader() {
        ClassLoader cl = OxideMixinPlugin.class.getClassLoader();
        return cl != null ? cl : Thread.currentThread().getContextClassLoader();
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
            return !this.sodiumDetected && this.config.enableMipmapAcceleration;
        }
        if (mixinClassName.endsWith("ExplosionMixin")
                || mixinClassName.endsWith("EntityBasedExplosionDamageCalculatorAccessor")) {
            return !this.lithiumExplosionDetected && this.config.enableExplosionAcceleration;
        }
        if (mixinClassName.endsWith("ImprovedNoiseAccessor")
                || mixinClassName.endsWith("PerlinNoiseAccessor")
                || mixinClassName.endsWith("NormalNoiseAccessor")
                || mixinClassName.endsWith("BlendedNoiseAccessor")) {
            // Read-only @Accessor interfaces have zero behavior/conflict impact and keep the
            // interactive Benchmark Lab working even when C2ME/Noisium yields worldgen mixins.
            return true;
        }
        if (mixinClassName.endsWith("DensityFunctionsNoiseMixin")
                || mixinClassName.endsWith("DensityFunctionsRangeChoiceMixin")
                || mixinClassName.endsWith("DensityFunctionsShiftedNoiseMixin")
                || mixinClassName.endsWith("NoiseChunkMixin")
                || mixinClassName.endsWith("BlendedNoiseMixin")) {
            return !this.noiseConflictDetected && this.config.enableNoiseAcceleration;
        }
        if (mixinClassName.endsWith("NbtIoMixin")) {
            return this.config.enableNbtGzipAcceleration;
        }
        if (mixinClassName.endsWith("DebugScreenOverlayMixin")) {
            return this.config.enableDebugHud;
        }
        if (mixinClassName.endsWith("KeyboardHandlerMixin")) {
            return true;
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
