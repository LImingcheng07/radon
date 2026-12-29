package dev.rattlecore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class RattleCore {
    public static final String MOD_ID = "rattlecore";
    public static final String MOD_NAME = "RattleCore";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_NAME);

    private static volatile boolean initialized = false;

    private RattleCore() {
    }

    public static void init(String loaderName) {
        if (initialized) {
            return;
        }
        initialized = true;
        LOGGER.info("{} initializing on {} (Minecraft 1.21.1)",
                MOD_NAME, loaderName);
        RattleNative.ensureLoaded();
        Runtime.getRuntime().addShutdownHook(new Thread(() ->
                LOGGER.info("{} stats on exit [{}]: unpack={}, count={}, copyFrom={}, dlCompact={}, hm={}, wire={}",
                        MOD_NAME,
                        RattleNative.getStatusSummary(),
                        RattleNative.STAT_UNPACK_CALLS.get(),
                        RattleNative.STAT_HISTOGRAM_CALLS.get(),
                        RattleNative.STAT_COPYFROM_CALLS.get(),
                        RattleNative.STAT_DATALAYER_COMPACT_CALLS.get(),
                        RattleNative.STAT_HEIGHTMAP_SECTIONS.get(),
                        RattleNative.STAT_WIRE_OPS.get()),
                "RattleCore-ShutdownStats"));
    }
}
