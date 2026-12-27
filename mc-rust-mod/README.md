# OxideCore (Minecraft 1.21.1 — Fabric & NeoForge)

**OxideCore** (`mod_id = oxidecore`, `v0.2.0`) is a dual-loader Minecraft 1.21.1 performance mod providing native Rust SIMD acceleration with **100% vanilla-exact behavior** and automatic Java fallback.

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
| Debug Telemetry (Client) | `DebugScreenOverlay` | Single concise F3 status line (`OxideCore: ...`) |

## Architecture & Safety

- **Zero `@Overwrite` Mixins**: All hooks use non-invasive `@Inject` and `@Accessor`, preserving compatibility with other mods.
- **Zero Overlap with `RattleCore`**: Pairs seamlessly alongside `RattleCore` (which targets bit-packed storage / paletted containers / `DataLayer`) with zero overlapping Mixin targets.
- **Automatic Mod Coexistence**: `OxideMixinPlugin` automatically detects and yields conflicting hooks when **Krypton / Velocity-Native** (network compression/encryption), **Sodium** (mipmap blending), **Lithium** (all 0.13.1/0.15.4 & legacy `ExplosionMixin` paths), or **C2ME / Noisium** (worldgen noise) are present.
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
cd mc-rust-mod
.\gradlew.bat :common:test :fabric:build :neoforge:build
```

To run the full native parity test suite against a local native library:

```powershell
.\gradlew.bat :common:test -Doxidecore.native.path=C:\path\to\oxidecore_native.dll
```

Built JARs are emitted to:
- `fabric/build/libs/oxidecore-fabric-1.21.1-0.2.0.jar`
- `neoforge/build/libs/oxidecore-neoforge-1.21.1-0.2.0.jar`
