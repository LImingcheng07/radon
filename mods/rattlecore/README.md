# RattleCore 1.0.0

> **作者**：枫璇 (FengXuan) · **协议**：[MITNC-1.1](../../LICENSE) · **支持版本**：Minecraft 1.21.1 (Fabric & NeoForge · Java 21)

RattleCore accelerates packed block and biome storage, chunk heightmap priming, bulk `FriendlyByteBuf` array codecs, and uniform light layer copies in Minecraft Java Edition 1.21.1. The mod adds no network messages or registry entries, requires zero extra runtime dependencies, and ships with a built-in interactive 3-tab Dashboard, Settings & Live Benchmark UI (`Alt + R`).

## Install

Use Java 21. Put one JAR from [dist](dist/) in the client or dedicated server's `mods` directory. Remove older copies first. Check the download against [SHA256SUMS.txt](dist/SHA256SUMS.txt).

| Loader | Release |
| --- | --- |
| Fabric Loader 0.16.9 or newer | [rattlecore-fabric-1.21.1-1.0.0.jar](dist/rattlecore-fabric-1.21.1-1.0.0.jar) |
| NeoForge 21.1.80 or newer | [rattlecore-neoforge-1.21.1-1.0.0.jar](dist/rattlecore-neoforge-1.21.1-1.0.0.jar) |

Fabric API is optional. On clients, open the dashboard via **`Alt + R`** (from title screen, pause menu, or in-game), **Mod Menu** on Fabric, or **`Mods → Config`** on NeoForge, or press F3 to see the selected backend and live counters (`[Alt+R]`). Shutdown logs include the same statistics.

## Changes in 1.0.0

- Public release under the **MITNC-1.1** (`MIT + No Capture License`) by **枫璇 (FengXuan)** with branded dashboard icons, Mod Menu / NeoForge `Mods → Config` metadata & links, and F3 `[枫璇]` attribution.
- Added responsive small-GUI layout (`320×180` to `854×480+`) with always-visible status/footer strips, scrollable Settings (`▲`/`▼` + mouse wheel), scissored Overview/Benchmark viewports, atomic config replacement (never truncating existing configs on write failure), and shared Save/Reset feedback.

## Changes in 0.4.0

- Added a zero-dependency, bilingual (`中文` / `EN`) 3-tab Dashboard & Settings screen (`RattleCoreScreen`):
  - **Overview**: CPU ISA / backend badges, 6 live `/s` acceleration telemetry cards, a 60-sample activity sparkline, and real-time coexistence pills (lighting / heightmap / `OxideCore` partner).
  - **Settings**: Hover-tooltip toggles for all 8 config options with instant hot-save to `config/rattlecore.properties` (loaded Mixins toggle live without restarting; newly enabled Mixins prompt for restart).
  - **Benchmark & Proofs**: Asynchronous background head-to-head Vanilla Java vs Native SIMD benchmark across 6 workloads with bit-exact verification, plus the complete 7-crate (`45 #[total]` · `PROVED` · `Axioms: none`) Anthropic Rattle formal proof matrix.
- Added global zero-conflict `Alt + R` hotkey (`KeyboardHandlerMixin`, client-only), top-bar `[⇄ OxideCore]` switcher with parent-screen unwrapping, compile-only Fabric Mod Menu integration (zero leaked stub classes), client-isolated NeoForge `IConfigScreenFactory` (100% dedicated-server safe), and a custom 128×128 icon (`assets/rattlecore/icon.png`).

## Changes in 0.3.0

- `Heightmap.primeHeightmaps` scans non-air chunk sections top-down with a per-section opaque-mask LUT, using the Rattle PROVED `horizon_rattle_unpack_scan_u4_section_heights` kernel on Linux x86-64 and an AVX2 `vpshufb` + zero-plane fast-skip parity kernel on Windows/fallback (plus 1–8-bit generic native scan and zero-bit single-value fast path). Automatically yields to Lithium and C2ME heightmap mixins.
- `FriendlyByteBuf` bulk `writeLongArray`, `readLongArray`, `writeVarIntArray`, and `readVarIntArray` (length >= 16) use native AVX2 `vpshufb` 64-bit byte-swapping and bulk Minecraft VarInt codecs across heap, direct `ByteBuffer`, and composite buffers, dispatching to the bundled Rattle PROVED `libhorizon_rattle_mc_wire.so` on Linux x86-64. Read-only direct buffers are rejected before JNI, aliasing in-place calls bypass Rust/Rattle slice-overlap paths safely, and all limit, overflow, and truncation paths preserve `readerIndex` and fall back to vanilla for exact exception parity.
- `SimpleBitStorage.getAll(IntConsumer)` unpacks 1–8-bit storages (`size >= 64`) into a re-entrant-safe per-thread scratch buffer; nested `getAll` calls safely yield to vanilla without clobbering outer state.

## Changes in 0.2.0

- `SimpleBitStorage.unpack` handles 1–8 bits per entry for storages with at least 64 entries. The C backend uses AVX2 shifts for narrow IDs and skips the padding at the end of each word.
- `PalettedContainer.count` reuses a per-thread 256-bin histogram. `Data.copyFrom` reuses a 4,096-entry unpack buffer and a 256-entry ID map. Nested calls receive separate scratch arrays, and larger copies use temporary arrays.
- During a resize, RattleCore checks the old palette size and all stored IDs before inserting anything into the new palette. Over-capacity palettes stay on the vanilla path. For eligible copies, IDs are assigned in first-seen order. If a mapped ID is out of range, vanilla `SimpleBitStorage.set` applies its normal validation without restarting the copy.
- `DataLayer.copy` compacts a materialized layer only when both nibbles of every byte have the same value. The copy stores that value until its data is needed. Mixed light levels and already compact layers keep vanilla copy behavior. The hook disables itself when it detects the Starlight or Moonrise `StarLightEngine` class, including ScalableLux builds that provide either class.
- The bundled Linux nibble library uses SWAR, which processes several nibbles in one machine word.

## Configuration

The mod creates `config/rattlecore.properties` on first launch. Existing files keep their settings and default new flags to `true` if missing. Restart after editing.

```properties
enabled=true
enable_bit_storage_unpack=true
enable_paletted_count=true
enable_paletted_copy_from=true
enable_data_layer_copy=true
enable_heightmap_prime=true
enable_wire_codec=true
enable_debug_hud=true
```

`enabled=false` disables all acceleration hooks. The debug HUD has a separate switch.

## Native backends

Both JARs contain the Windows x86-64 DLL and Linux x86-64 JNI library. The SIMD paths require AVX, AVX2, BMI1, BMI2, OSXSAVE and enabled XMM/YMM state. The Linux shim checks these before loading any Rattle libraries. A VM masking either BMI extension uses scalar C. If JNI cannot load, the hooks use their Java or vanilla paths.

On Linux, the shim checks the exported `*_is_proved()` flag for each Rattle library. All six proved libraries are bundled under `common/src/main/resources/natives/linux-x86_64/`: `libhorizon_rattle_nibble.so`, `libhorizon_rattle_pack.so`, `libhorizon_rattle_unpack.so` (including `scan_u4_section_heights`), `libhorizon_rattle_light_closest.so`, `libhorizon_rattle_mc_storage.so`, and `libhorizon_rattle_mc_wire.so`. Proofs apply to the Rattle sources and generated C wrappers (`Axioms: none`). The JNI shim, C fallback implementations and Java integration are tested separately.

## Build and test

The checked-in native binaries allow a Java-only rebuild. To refresh them first, run `.\native-win\build-win64.ps1` on Windows with MinGW-w64 and the JDK 21 paths in the script. On Linux, set `JAVA_HOME` to a JDK 21 installation and run `bash native-linux/build-linux.sh` with GCC. Both scripts write to `common/src/main/resources/natives/`.

From this directory on Windows, run

```powershell
.\gradlew.bat :common:test :fabric:build :neoforge:build
```

On Linux use `./gradlew` with the same tasks. The Gradle daemon uses Java 21's `COMPAT` encoding so the worker classpath also works on Windows hosts with GBK and Chinese checkout paths. Java sources are compiled as UTF-8.

Take the release JARs from `fabric/build/libs/` and `neoforge/build/libs/`.

## Windows microbenchmarks

Sampled with JDK 21 and the Windows AVX2 DLL (median of 7 batches of 10,000 calls after warm-up; Java baseline is `RattleKernels`; JNI timings include the Java wrapper):

| Operation | Java ns/call | JNI ns/call | Speedup |
| --- | ---: | ---: | ---: |
| Unpack 4-bit (4,096 entries) | 1,373.2 | 211.8 | 6.48× |
| Unpack 5-bit (4,096 entries) | 1,471.2 | 411.7 | 3.57× |
| Unpack 6-bit (4,096 entries) | 1,547.5 | 344.7 | 4.49× |
| Unpack 8-bit (4,096 entries) | 1,880.8 | 141.5 | 13.29× |
| Histogram 4-bit (4,096 entries) | 1,712.5 | 876.8 | 1.95× |
| Histogram 8-bit (4,096 entries) | 2,040.7 | 821.9 | 2.48× |
| All bytes equal, 2,048 B | 224.6 | 48.4 | 4.64× |
| Heightmap `scanU4` (4 maps, 4,096 blocks) | 2,830.9 | 879.7 | 3.22× |
| Bulk `bswapLongsToBytes` (4,096 longs / 32 KB) | 5,875.3 | 518.7 | 11.33× |
| Bulk `bswapBytesToLongs` (4,096 longs / 32 KB) | 5,459.7 | 519.9 | 10.50× |
| Bulk `encodeVarInt` (4,096 ints, small) | 702.2 | 415.9 | 1.69× |
| Bulk `decodeVarInt` (4,096 ints, small) | 867.9 | 244.9 | 3.54× |
| Bulk `encodeVarInt` (4,096 ints, mixed) | 5,739.6 | 3,742.4 | 1.53× |
| Bulk `decodeVarInt` (4,096 ints, mixed) | 11,628.6 | 4,544.0 | 2.56× |

These kernel timings vary with CPU scheduling and load. Measure actual frame or tick times with your own world and mod set.
