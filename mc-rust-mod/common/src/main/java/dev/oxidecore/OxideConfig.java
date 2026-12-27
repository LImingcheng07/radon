package dev.oxidecore;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lightweight, zero-dependency config loader for {@code config/oxidecore.properties}.
 * Allows toggling every native hook individually without affecting other mods.
 */
public final class OxideConfig {
    public static final int DEFAULT_COMPRESSION_LEVEL = 6;
    public static final int MIN_COMPRESSION_LEVEL = 1;
    public static final int MAX_COMPRESSION_LEVEL = 9;

    private static final String DEFAULT_CONFIG = """
            # OxideCore Configuration (Minecraft 1.21.1)
            # Native Rust SIMD acceleration (100% vanilla-exact).
            # Coexists cleanly with RattleCore, Sodium, Iris/Oculus, Lithium, and Krypton.
            enabled=true
            enable_network_compression=true
            enable_network_encryption=true
            enable_region_compression=true
            enable_mipmap_acceleration=true
            enable_explosion_acceleration=true
            enable_noise_acceleration=true
            enable_nbt_gzip_acceleration=true
            enable_debug_hud=true
            compression_level=6
            """;

    public final boolean enabled;
    public final boolean enableNetworkCompression;
    public final boolean enableNetworkEncryption;
    public final boolean enableRegionCompression;
    public final boolean enableMipmapAcceleration;
    public final boolean enableExplosionAcceleration;
    public final boolean enableNoiseAcceleration;
    public final boolean enableNbtGzipAcceleration;
    public final boolean enableDebugHud;
    public final int compressionLevel;

    private static volatile OxideConfig instance;

    private OxideConfig(Map<String, String> props) {
        this.enabled = parseBool(props, "enabled", true);
        this.enableNetworkCompression = this.enabled && parseBool(props, "enable_network_compression", true);
        this.enableNetworkEncryption = this.enabled && parseBool(props, "enable_network_encryption", true);
        this.enableRegionCompression = this.enabled && parseBool(props, "enable_region_compression", true);
        this.enableMipmapAcceleration = this.enabled && parseBool(props, "enable_mipmap_acceleration", true);
        this.enableExplosionAcceleration = this.enabled && parseBool(props, "enable_explosion_acceleration", true);
        this.enableNoiseAcceleration = this.enabled && parseBool(props, "enable_noise_acceleration", true);
        this.enableNbtGzipAcceleration = this.enabled && parseBool(props, "enable_nbt_gzip_acceleration", true);
        this.enableDebugHud = parseBool(props, "enable_debug_hud", true);
        this.compressionLevel = parseClampedInt(
                props, "compression_level", DEFAULT_COMPRESSION_LEVEL, MIN_COMPRESSION_LEVEL, MAX_COMPRESSION_LEVEL);
    }

    public static OxideConfig get() {
        OxideConfig current = instance;
        if (current != null) {
            return current;
        }
        synchronized (OxideConfig.class) {
            if (instance == null) {
                instance = load(Paths.get("config", "oxidecore.properties"));
            }
            return instance;
        }
    }

    public static OxideConfig load(Path path) {
        Map<String, String> props = new LinkedHashMap<>();
        try {
            if (!Files.exists(path)) {
                Path parent = path.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Files.writeString(path, DEFAULT_CONFIG, StandardCharsets.UTF_8);
            }
            String content = Files.readString(path, StandardCharsets.UTF_8);
            parseProperties(content, props);
        } catch (IOException ignored) {
            parseProperties(DEFAULT_CONFIG, props);
        }
        return new OxideConfig(props);
    }

    public static OxideConfig fromPropertiesText(String text) {
        Map<String, String> props = new LinkedHashMap<>();
        parseProperties(text, props);
        return new OxideConfig(props);
    }

    /**
     * Parses a Java .properties text block (comments, key=value / key:value) into {@code out}.
     */
    public static void parseProperties(String text, Map<String, String> out) {
        if (text == null) {
            return;
        }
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

    private static int parseClampedInt(Map<String, String> props, String key, int fallback, int min, int max) {
        String val = props.get(key);
        if (val == null) {
            return fallback;
        }
        try {
            int parsed = Integer.parseInt(val);
            if (parsed < min) {
                return min;
            }
            if (parsed > max) {
                return max;
            }
            return parsed;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
