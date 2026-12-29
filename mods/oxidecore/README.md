# OxideCore 1.0.0 (Minecraft 1.21.1 — Fabric & NeoForge)

> **作者**：枫璇 (FengXuan) · **协议**：[MITNC-1.1](../../LICENSE) · **支持版本**：Minecraft 1.21.1 (Fabric & NeoForge · Java 21)

**OxideCore** (`mod_id = oxidecore`, `v1.0.0`) is a dual-loader Minecraft 1.21.1 performance mod by **枫璇 (FengXuan)** providing native Rust SIMD acceleration with **100% vanilla-exact behavior**, automatic Java fallback, and a built-in zero-dependency 3-tab Dashboard, Settings & Live Benchmark Lab UI (`Alt + O`).

## Interactive Dashboard & Settings UI (`v1.0.0`)

- **Multiple Zero-Dependency Entry Points**: Press **`Alt + O`** from the title screen, pause menu, or in-game; click the **Mod Menu** config button on Fabric (compile-only stub, zero bundled third-party classes); or click **`Mods → Config`** on NeoForge (client-isolated, 100% dedicated-server safe). Includes a top-bar **`[⇄ RattleCore]`** switcher and automatic **`[中文/EN]`** bilingual toggle.
- **Tab 1 — Overview**: Real-time Rust engine status (`AVX2+AES-NI+PCLMUL`), 6 live `/s` telemetry cards (Explosions/Exposure, Worldgen Noise, Region I/O, Gzip NBT, Net Zlib, AES-NI Traffic), 60-sample activity sparkline, and live coexistence badges (Sodium / Lithium / C2ME / Krypton & Krypton FNP / RattleCore).
- **Tab 2 — Settings**: Hover-tooltip toggles for all 9 switches plus a live **Compression Level (`1–9`)** slider that hot-saves to `config/oxidecore.properties`. Loaded stateless hooks and compression level update live; stateful AES-CFB8 and newly enabled Mixins prompt cleanly for a restart.
- **Tab 3 — Benchmark Lab**: Asynchronous background Rust vs Vanilla Java benchmark across 7 workloads (1,352-ray TNT explosion with 10,000-TNT extrapolation, 4,096-pt `NormalNoise` & 1,024-pt 40-octave `BlendedNoise` 0-ULP AVX2, 64 KiB Zlib deflate/inflate, 64 KiB Gzip NBT inflate, and 64 KiB AES-128-CFB8 AES-NI decrypt), verifying exact / 0-ULP parity live on the player's CPU.
- **Bespoke Mod Icon**: Includes custom 128×128 `assets/oxidecore/icon.png` wired into `fabric.mod.json` and `neoforge.mods.toml`.

## Accelerated Subsystems

| Subsystem | Target Classes | Acceleration |
|---|---|---|
| Network Compression | `CompressionDecoder`, `CompressionEncoder` | Native SIMD zlib inflate/deflate on zero-copy Netty direct/heap `ByteBuf`s |
| Network Encryption | `Crypt`, `CipherBase` | Native AES-128-CFB8 (AES-NI) with `Cleaner`-managed handles and weak `Cipher` registry |
| Anvil Region I/O | `RegionFileVersion` (`id == 2`, `VERSION_DEFLATE`) | Single-shot native zlib chunk inflate/deflate with transparent Java stream fallback |
| Texture Mipmaps (Client) | `MipmapGenerator`, `NativeImage` (`@Accessor`) | Direct off-heap RGBA mipmap alpha scan and gamma-correct downsampling |
| Explosions | `Explosion`, `EntityBasedExplosionDamageCalculator` (`@Accessor`) | Native 1,352-ray block resistance raycasting (preserving exact vanilla `HashSet` `toBlow` order & RNG), batched entity exposure with exact `VoxelShape.clip` parity, live mutation invalidation, and full NeoForge `EventHooks` / context-aware resistance support |
| Worldgen Noise | `DensityFunctions$Noise`, `DensityFunctions$ShiftedNoise`, `DensityFunctions$RangeChoice` (pure leaf), `NoiseChunk`, `BlendedNoise` | 0-ULP seed-identical runtime AVX2 4-wide `f64` SIMD batch evaluation for `PerlinNoise`, `NormalNoise`, and `BlendedNoise` with `Cleaner`-managed handles and zero `CacheOnce`/`Cache2D`/`interpolationCounter` divergence |
| Gzip NBT File I/O | `NbtIo` | Single-shot native Gzip inflate/deflate for `level.dat`, `playerdata/*.dat`, map & structure `.dat`/`.nbt` files with 16 MiB bounded buffering |
| Debug Telemetry & UI (Client) | `DebugScreenOverlay`, `KeyboardHandler` | Concise F3 status line (`OxideCore: ... [Alt+O]`) and `Alt + O` interactive dashboard hotkey |

## Architecture & Safety

- **Zero `@Overwrite` Mixins**: All hooks use non-invasive `@Inject` and `@Accessor`, preserving compatibility with other mods.
- **Zero Overlap with `RattleCore`**: Pairs seamlessly alongside `RattleCore` (which targets bit-packed storage / paletted containers / `DataLayer`) with zero overlapping Mixin targets.
- **Automatic Mod Coexistence**: `OxideMixinPlugin` automatically detects and yields conflicting hooks when **Krypton / Krypton FNP (`one/pkg/kfnp/*`) / Velocity-Native** (network compression/encryption), **Sodium** (mipmap blending), **Lithium** (all 0.13.1/0.15.4 & legacy `ExplosionMixin` paths), or **C2ME / Noisium** (worldgen noise) are present. Read-only noise `@Accessor` interfaces remain active so the Benchmark Lab works even in C2ME/Noisium modpacks.
- **Safe Region & NBT Stream Semantics**: `OxideZlibStreams` and `OxideGzipStreams` use bounded 16 MiB buffering (spilling seamlessly to streaming deflate/inflate for jumbo modded payloads), latch stream failure state so `close()` never retries or writes extra bytes after a mid-spill error, and never close the underlying output stream on compression/write failure so chunks, `level.dat`, and `playerdata/*.dat` cannot be truncated on disk. `CipherBaseMixin` never falls back to a stale JCE cipher after native CFB8 has advanced its stream state.
- **Zero-UB Native Memory Safety & Graceful Fallback**: Supports Windows x86-64 (`/natives/windows-x86_64/oxidecore_native.dll`) and Linux x86-64 (`/natives/linux-x86_64/liboxidecore_native.so`), plus `-Doxidecore.native.path=/abs/path` for local testing. Automatically probes v0.2 native symbols via `UnsatisfiedLinkError`-safe detection so even an older native binary or unsupported platform falls back cleanly to 100% vanilla Java with zero crashes.
- **Zero Extra Dependencies**: Fabric requires only `fabricloader >= 0.16.9` (no Fabric API required); NeoForge requires `neoforge >= 21.1.80`.

## Configuration (`config/oxidecore.properties`)

Generated automatically on first launch:

```properties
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
```

`compression_level` is clamped to `1..=9`.

## Building & Testing

Requires Java 21 (OpenJDK 21):

```powershell
cd mods/oxidecore
.\gradlew.bat :common:test :fabric:build :neoforge:build
```

To run the full native parity test suite against a local native library:

```powershell
.\gradlew.bat :common:test -Doxidecore.native.path=C:\path\to\oxidecore_native.dll
```

Built JARs are emitted to:
- `fabric/build/libs/oxidecore-fabric-1.21.1-1.0.0.jar`
- `neoforge/build/libs/oxidecore-neoforge-1.21.1-1.0.0.jar`
