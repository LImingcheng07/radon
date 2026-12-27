# OxideCore (Minecraft 1.21.1 — Fabric & NeoForge)

**OxideCore** (`mod_id = oxidecore`, `v0.1.0`) is a dual-loader Minecraft 1.21.1 performance mod providing native Rust SIMD acceleration with **100% vanilla-exact behavior** and automatic Java fallback.

## Accelerated Subsystems

| Subsystem | Target Classes | Acceleration |
|---|---|---|
| Network Compression | `CompressionDecoder`, `CompressionEncoder` | Native SIMD zlib inflate/deflate on zero-copy Netty direct/heap `ByteBuf`s |
| Network Encryption | `Crypt`, `CipherBase` | Native AES-128-CFB8 (AES-NI) with `Cleaner`-managed handles and weak `Cipher` registry |
| Anvil Region I/O | `RegionFileVersion` (`id == 2`, `VERSION_DEFLATE`) | Single-shot native zlib chunk inflate/deflate with transparent Java stream fallback |
| Texture Mipmaps (Client) | `MipmapGenerator`, `NativeImage` (`@Accessor`) | Direct off-heap RGBA mipmap alpha scan and gamma-correct downsampling |
| Debug Telemetry (Client) | `DebugScreenOverlay` | Single concise F3 status line (`OxideCore: ...`) |

## Architecture & Safety

- **Zero `@Overwrite` Mixins**: All hooks use non-invasive `@Inject` (and one `@Accessor` on `NativeImage.pixels`), preserving compatibility with other mods.
- **Zero Overlap with `RattleCore`**: Pairs seamlessly alongside `RattleCore` (which targets bit-packed storage / paletted containers / `DataLayer`) with zero overlapping Mixin targets.
- **Automatic Krypton / Velocity-Native & Sodium Coexistence**: `OxideMixinPlugin` inspects the classloader for `Krypton` / `VelocityCompressor` (automatically yielding network compression & encryption Mixins) and `Sodium` (automatically yielding `MipmapGeneratorMixin` to preserve Sodium's improved cutout mipmap blending).
- **Safe Region & Stream Semantics**: `OxideZlibStreams` uses bounded 16 MiB buffering (spilling seamlessly to streaming deflate/inflate for jumbo modded chunks) and never closes `RegionFile.ChunkBuffer` on compression error so broken chunks cannot be committed to disk. `CipherBaseMixin` never falls back to a stale JCE cipher after native CFB8 has advanced its stream state.
- **Zero-UB Native Memory Safety**: All writes into potentially uninitialized `NativeImage` (`nmemAlloc`) or Netty direct buffers operate strictly through Rust `&mut [MaybeUninit<...>]` (`flate2` `*_uninit` & `MaybeUninit::write`).
- **Graceful Fallback**: Supports Windows x86-64 (`/natives/windows-x86_64/oxidecore_native.dll`) and Linux x86-64 (`/natives/linux-x86_64/liboxidecore_native.so`), plus `-Doxidecore.native.path=/abs/path` for local testing. On unsupported platforms or if the native binary is absent, OxideCore logs cleanly and falls back to 100% vanilla Java with zero crashes.
- **Zero Extra Dependencies**: Fabric requires only `fabricloader >= 0.16.9` (no Fabric API required); NeoForge requires `neoforge >= 21.1.80`.

## Configuration (`config/oxidecore.properties`)

Generated automatically on first launch:

```properties
enabled=true
enable_network_compression=true
enable_network_encryption=true
enable_region_compression=true
enable_mipmap_acceleration=true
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
- `fabric/build/libs/oxidecore-fabric-1.21.1-0.1.0.jar`
- `neoforge/build/libs/oxidecore-neoforge-1.21.1-0.1.0.jar`
