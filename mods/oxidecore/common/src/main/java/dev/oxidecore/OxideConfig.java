package dev.oxidecore;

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

    // Raw individual flag values preserved when master switch `enabled` is toggled off in UI
    public final boolean rawNetworkCompression;
    public final boolean rawNetworkEncryption;
    public final boolean rawRegionCompression;
    public final boolean rawMipmapAcceleration;
    public final boolean rawExplosionAcceleration;
    public final boolean rawNoiseAcceleration;
    public final boolean rawNbtGzipAcceleration;

    private static final Path CONFIG_PATH = Paths.get("config", "oxidecore.properties");
    private static volatile OxideConfig instance;
    private static volatile OxideConfig bootInstance;

    private OxideConfig(Map<String, String> props) {
        this.enabled = parseBool(props, "enabled", true);
        this.rawNetworkCompression = parseBool(props, "enable_network_compression", true);
        this.rawNetworkEncryption = parseBool(props, "enable_network_encryption", true);
        this.rawRegionCompression = parseBool(props, "enable_region_compression", true);
        this.rawMipmapAcceleration = parseBool(props, "enable_mipmap_acceleration", true);
        this.rawExplosionAcceleration = parseBool(props, "enable_explosion_acceleration", true);
        this.rawNoiseAcceleration = parseBool(props, "enable_noise_acceleration", true);
        this.rawNbtGzipAcceleration = parseBool(props, "enable_nbt_gzip_acceleration", true);
        this.enableNetworkCompression = this.enabled && this.rawNetworkCompression;
        this.enableNetworkEncryption = this.enabled && this.rawNetworkEncryption;
        this.enableRegionCompression = this.enabled && this.rawRegionCompression;
        this.enableMipmapAcceleration = this.enabled && this.rawMipmapAcceleration;
        this.enableExplosionAcceleration = this.enabled && this.rawExplosionAcceleration;
        this.enableNoiseAcceleration = this.enabled && this.rawNoiseAcceleration;
        this.enableNbtGzipAcceleration = this.enabled && this.rawNbtGzipAcceleration;
        this.enableDebugHud = parseBool(props, "enable_debug_hud", true);
        this.compressionLevel = parseClampedInt(
                props, "compression_level", DEFAULT_COMPRESSION_LEVEL, MIN_COMPRESSION_LEVEL, MAX_COMPRESSION_LEVEL);
    }

    public static OxideConfig of(
            boolean enabled,
            boolean networkCompression,
            boolean networkEncryption,
            boolean regionCompression,
            boolean mipmapAcceleration,
            boolean explosionAcceleration,
            boolean noiseAcceleration,
            boolean nbtGzipAcceleration,
            boolean debugHud,
            int compressionLevel) {
        Map<String, String> props = new LinkedHashMap<>();
        props.put("enabled", Boolean.toString(enabled));
        props.put("enable_network_compression", Boolean.toString(networkCompression));
        props.put("enable_network_encryption", Boolean.toString(networkEncryption));
        props.put("enable_region_compression", Boolean.toString(regionCompression));
        props.put("enable_mipmap_acceleration", Boolean.toString(mipmapAcceleration));
        props.put("enable_explosion_acceleration", Boolean.toString(explosionAcceleration));
        props.put("enable_noise_acceleration", Boolean.toString(noiseAcceleration));
        props.put("enable_nbt_gzip_acceleration", Boolean.toString(nbtGzipAcceleration));
        props.put("enable_debug_hud", Boolean.toString(debugHud));
        props.put("compression_level", Integer.toString(compressionLevel));
        return new OxideConfig(props);
    }

    public static OxideConfig defaults() {
        return of(true, true, true, true, true, true, true, true, true, DEFAULT_COMPRESSION_LEVEL);
    }

    public static OxideConfig get() {
        OxideConfig current = instance;
        if (current != null) {
            return current;
        }
        synchronized (OxideConfig.class) {
            if (instance == null) {
                OxideConfig loaded = load(CONFIG_PATH);
                instance = loaded;
                if (bootInstance == null) {
                    bootInstance = loaded;
                }
            }
            return instance;
        }
    }

    public static OxideConfig getBootConfig() {
        OxideConfig b = bootInstance;
        return b != null ? b : get();
    }

    public static boolean save(OxideConfig updated) {
        return saveTo(CONFIG_PATH, updated, true);
    }

    public static boolean saveTo(Path path, OxideConfig updated, boolean updateActive) {
        String text = updated.toPropertiesText();
        try {
            writeFileAtomically(path, text);
            if (updateActive) {
                instance = updated;
            }
            return true;
        } catch (IOException e) {
            OxideCore.LOGGER.warn("OxideCore failed to save config to {}: {}", path, e.getMessage());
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
        String baseName = absPath.getFileName() != null ? absPath.getFileName().toString() : "oxidecore.properties";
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
        return "# OxideCore Configuration (Minecraft 1.21.1) — by 枫璇 (FengXuan) · License: MITNC-1.1 (LicenseRef-MITNC-1.1)\n"
                + "# Native Rust SIMD acceleration (100% vanilla-exact).\n"
                + "# Press Alt+O in-game (or use Mods -> Config) to open the interactive dashboard.\n"
                + "enabled=" + this.enabled + "\n"
                + "enable_network_compression=" + this.rawNetworkCompression + "\n"
                + "enable_network_encryption=" + this.rawNetworkEncryption + "\n"
                + "enable_region_compression=" + this.rawRegionCompression + "\n"
                + "enable_mipmap_acceleration=" + this.rawMipmapAcceleration + "\n"
                + "enable_explosion_acceleration=" + this.rawExplosionAcceleration + "\n"
                + "enable_noise_acceleration=" + this.rawNoiseAcceleration + "\n"
                + "enable_nbt_gzip_acceleration=" + this.rawNbtGzipAcceleration + "\n"
                + "enable_debug_hud=" + this.enableDebugHud + "\n"
                + "compression_level=" + this.compressionLevel + "\n";
    }

    public static OxideConfig load(Path path) {
        Map<String, String> props = new LinkedHashMap<>();
        try {
            if (!Files.exists(path)) {
                writeFileAtomically(path, DEFAULT_CONFIG);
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
