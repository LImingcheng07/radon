package dev.oxidecore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Shared entrypoint for OxideCore across Fabric and NeoForge.
 */
public final class OxideCore {
    public static final String MOD_ID = "oxidecore";
    public static final String MOD_NAME = "OxideCore";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_NAME);

    private static volatile boolean initialized = false;

    private OxideCore() {
    }

    public static void init(String loaderName) {
        if (initialized) {
            return;
        }
        initialized = true;
        OxideConfig config = OxideConfig.get();
        LOGGER.info("{} initializing on {} (Minecraft 1.21.1, enabled={}, compressionLevel={})",
                MOD_NAME, loaderName, config.enabled, config.compressionLevel);
        if (config.enabled) {
            OxideNative.ensureLoaded();
        } else {
            LOGGER.info("{} is disabled via config/oxidecore.properties; using vanilla Java paths.", MOD_NAME);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() ->
                LOGGER.info("{} stats on exit [{}]: zlib={}/{}, aes={}KB, region={}/{}, mip={}, exp={}/{}, noise={}, nbt={}",
                        MOD_NAME,
                        OxideNative.getStatusSummary(),
                        OxideNative.STAT_ZLIB_INFLATE_CALLS.get(),
                        OxideNative.STAT_ZLIB_DEFLATE_CALLS.get(),
                        OxideNative.STAT_AES_BYTES.get() / 1024L,
                        OxideNative.STAT_REGION_INFLATE_CALLS.get(),
                        OxideNative.STAT_REGION_DEFLATE_CALLS.get(),
                        OxideNative.STAT_MIPMAP_LEVELS.get(),
                        OxideNative.STAT_EXPLOSIONS_ACCEL.get(),
                        OxideNative.STAT_EXPLOSION_EXPOSURES_ACCEL.get(),
                        OxideNative.STAT_NOISE_BATCH_POINTS.get(),
                        OxideNative.STAT_NBT_GZIP_OPS.get()),
                "OxideCore-ShutdownStats"));
    }
}
