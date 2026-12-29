package dev.rattlecore;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lightweight, zero-dependency config loader for {@code config/rattlecore.properties}.
 * Allows toggling individual formally verified kernel hooks without touching other mods.
 */
public final class RattleConfig {
    private static final String DEFAULT_CONFIG = """
            # RattleCore Configuration (Minecraft 1.21.1)
            # The light layer hook automatically yields to compatible replacement engines.
            enabled=true
            enable_bit_storage_unpack=true
            enable_paletted_count=true
            enable_paletted_copy_from=true
            enable_data_layer_copy=true
            enable_heightmap_prime=true
            enable_wire_codec=true
            enable_debug_hud=true
            """;

    public final boolean enabled;
    public final boolean enableBitStorageUnpack;
    public final boolean enablePalettedCount;
    public final boolean enablePalettedCopyFrom;
    public final boolean enableDataLayerCopy;
    public final boolean enableHeightmapPrime;
    public final boolean enableWireCodec;
    public final boolean enableDebugHud;

    // Raw individual flag values preserved when master switch `enabled` is toggled off in UI
    public final boolean rawBitStorageUnpack;
    public final boolean rawPalettedCount;
    public final boolean rawPalettedCopyFrom;
    public final boolean rawDataLayerCopy;
    public final boolean rawHeightmapPrime;
    public final boolean rawWireCodec;

    private static final Path CONFIG_PATH = Paths.get("config", "rattlecore.properties");
    private static volatile RattleConfig instance;
    private static volatile RattleConfig bootInstance;

    private RattleConfig(Map<String, String> props) {
        this.enabled = parseBool(props, "enabled", true);
        this.rawBitStorageUnpack = parseBool(props, "enable_bit_storage_unpack", true);
        this.rawPalettedCount = parseBool(props, "enable_paletted_count", true);
        this.rawPalettedCopyFrom = parseBool(props, "enable_paletted_copy_from", true);
        this.rawDataLayerCopy = parseBool(props, "enable_data_layer_copy", true);
        this.rawHeightmapPrime = parseBool(props, "enable_heightmap_prime", true);
        this.rawWireCodec = parseBool(props, "enable_wire_codec", true);
        this.enableBitStorageUnpack = this.enabled && this.rawBitStorageUnpack;
        this.enablePalettedCount = this.enabled && this.rawPalettedCount;
        this.enablePalettedCopyFrom = this.enabled && this.rawPalettedCopyFrom;
        this.enableDataLayerCopy = this.enabled && this.rawDataLayerCopy;
        this.enableHeightmapPrime = this.enabled && this.rawHeightmapPrime;
        this.enableWireCodec = this.enabled && this.rawWireCodec;
        this.enableDebugHud = parseBool(props, "enable_debug_hud", true);
    }

    public static RattleConfig of(
            boolean enabled,
            boolean bitStorageUnpack,
            boolean palettedCount,
            boolean palettedCopyFrom,
            boolean dataLayerCopy,
            boolean heightmapPrime,
            boolean wireCodec,
            boolean debugHud) {
        Map<String, String> props = new LinkedHashMap<>();
        props.put("enabled", Boolean.toString(enabled));
        props.put("enable_bit_storage_unpack", Boolean.toString(bitStorageUnpack));
        props.put("enable_paletted_count", Boolean.toString(palettedCount));
        props.put("enable_paletted_copy_from", Boolean.toString(palettedCopyFrom));
        props.put("enable_data_layer_copy", Boolean.toString(dataLayerCopy));
        props.put("enable_heightmap_prime", Boolean.toString(heightmapPrime));
        props.put("enable_wire_codec", Boolean.toString(wireCodec));
        props.put("enable_debug_hud", Boolean.toString(debugHud));
        return new RattleConfig(props);
    }

    public static RattleConfig defaults() {
        return of(true, true, true, true, true, true, true, true);
    }

    public static RattleConfig get() {
        RattleConfig current = instance;
        if (current != null) {
            return current;
        }
        synchronized (RattleConfig.class) {
            if (instance == null) {
                RattleConfig loaded = load(CONFIG_PATH);
                instance = loaded;
                if (bootInstance == null) {
                    bootInstance = loaded;
                }
            }
            return instance;
        }
    }

    public static RattleConfig getBootConfig() {
        RattleConfig b = bootInstance;
        return b != null ? b : get();
    }

    public static boolean save(RattleConfig updated) {
        return saveTo(CONFIG_PATH, updated, true);
    }

    public static boolean saveTo(Path path, RattleConfig updated, boolean updateActive) {
        String text = updated.toPropertiesText();
        try {
            writeFileAtomically(path, text);
            if (updateActive) {
                instance = updated;
            }
            return true;
        } catch (IOException e) {
            RattleCore.LOGGER.warn("RattleCore failed to save config to {}: {}", path, e.getMessage());
            if (updateActive) {
                instance = updated;
            }
            return false;
        }
    }

    private static void writeFileAtomically(Path path, String text) throws IOException {
        Path absPath = path.toAbsolutePath();
        Path parent = absPath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path dir = parent != null ? parent : Paths.get(".").toAbsolutePath();
        String baseName = absPath.getFileName() != null ? absPath.getFileName().toString() : "rattlecore.properties";
        Path tmp = Files.createTempFile(dir, "." + baseName + ".", ".tmp");
        try {
            Files.writeString(tmp, text, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, absPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, absPath, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
            }
        }
    }

    public String toPropertiesText() {
        return "# RattleCore Configuration (Minecraft 1.21.1) — by 枫璇 (FengXuan) · License: MITNC-1.1 (LicenseRef-MITNC-1.1)\n"
                + "# Formally verified pure-integer SIMD acceleration (100% vanilla-exact).\n"
                + "# Press Alt+R in-game (or use Mods -> Config) to open the interactive dashboard.\n"
                + "enabled=" + this.enabled + "\n"
                + "enable_bit_storage_unpack=" + this.rawBitStorageUnpack + "\n"
                + "enable_paletted_count=" + this.rawPalettedCount + "\n"
                + "enable_paletted_copy_from=" + this.rawPalettedCopyFrom + "\n"
                + "enable_data_layer_copy=" + this.rawDataLayerCopy + "\n"
                + "enable_heightmap_prime=" + this.rawHeightmapPrime + "\n"
                + "enable_wire_codec=" + this.rawWireCodec + "\n"
                + "enable_debug_hud=" + this.enableDebugHud + "\n";
    }

    public static RattleConfig load(Path path) {
        Map<String, String> props = new LinkedHashMap<>();
        try {
            if (!Files.exists(path)) {
                writeFileAtomically(path, DEFAULT_CONFIG);
            }
            String content = Files.readString(path, StandardCharsets.UTF_8);
            parseProperties(content, props);
        } catch (IOException ignored) {
            // Fall back to safe defaults if config dir is read-only or unavailable in tests
            parseProperties(DEFAULT_CONFIG, props);
        }
        return new RattleConfig(props);
    }

    /**
     * Parses a Java .properties text block (comments, key=value / key:value) into {@code out}.
     */
    public static void parseProperties(String text, Map<String, String> out) {
        String[] lines = text.split("\\r?\\n");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) {
                continue;
            }
            int sep = -1;
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (c == '=' || c == ':') {
                    sep = i;
                    break;
                }
            }
            if (sep > 0) {
                String key = line.substring(0, sep).trim();
                String val = line.substring(sep + 1).trim();
                out.put(key, val);
            }
        }
    }

    private static boolean parseBool(Map<String, String> props, String key, boolean fallback) {
        String val = props.get(key);
        if (val == null) {
            return fallback;
        }
        if ("true".equalsIgnoreCase(val)) {
            return true;
        }
        if ("false".equalsIgnoreCase(val)) {
            return false;
        }
        return fallback;
    }
}
