# RattleCore 0.2.0

RattleCore accelerates packed block and biome storage in Minecraft Java Edition 1.21.1. It can also copy a uniformly lit section without cloning its 2,048-byte light array. The mod adds no network messages or registry entries.

## Install

Use Java 21. Put one JAR from [dist](dist/) in the client or dedicated server's `mods` directory. Remove older copies first. Check the download against [SHA256SUMS.txt](dist/SHA256SUMS.txt).

| Loader | Release |
| --- | --- |
| Fabric Loader 0.16.9 or newer | [rattlecore-fabric-1.21.1-0.2.0.jar](dist/rattlecore-fabric-1.21.1-0.2.0.jar) |
| NeoForge 21.1.80 or newer | [rattlecore-neoforge-1.21.1-0.2.0.jar](dist/rattlecore-neoforge-1.21.1-0.2.0.jar) |

Fabric API is optional. On clients, press F3 to see the selected backend and the `unpack`, `count`, `copy` and `dlCompact` counters. Shutdown logs include the same statistics.

## Changes in 0.2.0

- `SimpleBitStorage.unpack` handles 1–8 bits per entry for storages with at least 64 entries. The C backend uses AVX2 shifts for narrow IDs and skips the padding at the end of each word.
- `PalettedContainer.count` reuses a per-thread 256-bin histogram. `Data.copyFrom` reuses a 4,096-entry unpack buffer and a 256-entry ID map. Nested calls receive separate scratch arrays, and larger copies use temporary arrays.
- During a resize, RattleCore checks the old palette size and all stored IDs before inserting anything into the new palette. Over-capacity palettes stay on the vanilla path. For eligible copies, IDs are assigned in first-seen order. If a mapped ID is out of range, vanilla `SimpleBitStorage.set` applies its normal validation without restarting the copy.
- `DataLayer.copy` compacts a materialized layer only when both nibbles of every byte have the same value. The copy stores that value until its data is needed. Mixed light levels and already compact layers keep vanilla copy behavior. The hook disables itself when it detects the Starlight or Moonrise `StarLightEngine` class, including ScalableLux builds that provide either class.
- The bundled Linux nibble library uses SWAR, which processes several nibbles in one machine word.

## Configuration

The mod creates `config/rattlecore.properties` on first launch. Existing files keep their settings and default to `enable_data_layer_copy=true` if the key is missing. Restart after editing.

```properties
enabled=true
enable_bit_storage_unpack=true
enable_paletted_count=true
enable_paletted_copy_from=true
enable_data_layer_copy=true
enable_debug_hud=true
```

`enabled=false` disables the storage and light hooks. The debug HUD has a separate switch. To preserve vanilla's materialized light array representation for a mod that checks it directly, set `enable_data_layer_copy=false`.

## Native backends

Both JARs contain the Windows x86-64 DLL and Linux x86-64 JNI library. The SIMD paths require AVX, AVX2, BMI1, BMI2, OSXSAVE and enabled XMM/YMM state. The Linux shim checks these before loading any Rattle libraries. A VM masking either BMI extension uses scalar C. If JNI cannot load, the hooks use their Java or vanilla paths.

On Linux, the shim checks the exported `*_is_proved()` flag for each Rattle library. The bundled kernels cover nibble operations, packing, unpacking and light/closest calculations. Proofs apply to the Rattle sources. The JNI shim, C implementations and Java integration are tested separately.

The optional `libhorizon_rattle_mc_storage.so` can be bundled alongside the other Linux libraries under `common/src/main/resources/natives/linux-x86_64/` before building. The shim looks up 4- and 8-bit histograms, byte equality and zero checks, and 1–16-bit pack/unpack functions independently. Missing symbols or unsuccessful bulk results fall back to the existing kernels.

## Build and test

The checked-in native binaries allow a Java-only rebuild. To refresh them first, run `.\native-win\build-win64.ps1` on Windows with MinGW-w64 and the JDK 21 paths in the script. On Linux, set `JAVA_HOME` to a JDK 21 installation and run `bash native-linux/build-linux.sh` with GCC. Both scripts write to `common/src/main/resources/natives/`.

From this directory on Windows, run

```powershell
.\gradlew.bat :common:test :fabric:build :neoforge:build
```

On Linux use `./gradlew` with the same tasks. The Gradle daemon uses Java 21's `COMPAT` encoding so the worker classpath also works on Windows hosts with GBK and Chinese checkout paths. Java sources are compiled as UTF-8.

Take the release JARs from `fabric/build/libs/` and `neoforge/build/libs/`. The common suite checks native parity, nested palette operations, invalid IDs, the light copy callback, configuration defaults and both lighting-engine resource paths.

## Windows microbenchmarks

This sample used an Intel Core i9-13900K, Temurin 21.0.12.1 and the Windows AVX2 DLL. Each time is the median of seven batches of 10,000 calls after warm-up. The Java baseline is `RattleKernels`. The JNI measurements include the Java wrapper. Storage calls process 4,096 entries and the equality check scans a uniform layer.

| Operation | Java ns/call | JNI ns/call | Speedup |
| --- | ---: | ---: | ---: |
| Unpack 4-bit | 2,476.3 | 297.2 | 8.33× |
| Unpack 5-bit | 2,948.7 | 473.3 | 6.23× |
| Unpack 6-bit | 3,104.9 | 563.3 | 5.51× |
| Unpack 8-bit | 3,377.8 | 401.2 | 8.42× |
| Histogram 4-bit | 3,826.8 | 1,223.4 | 3.13× |
| Histogram 8-bit | 4,176.7 | 1,059.6 | 3.94× |
| All bytes equal, 2,048 B | 458.2 | 64.4 | 7.11× |

These kernel timings vary with CPU scheduling and load. Measure actual frame or tick times with your own world and mod set.
