# Horizon × Rattle & Minecraft 1.21.1 双引擎性能优化模组套件

本项目包含两部分成果：
1. **形式化验证算子库（7 个纯 Rattle 库 / 45 个 `#[total]` 内核，全部 `PROVED` · `Axioms: none`）**：基于 Rust 版 Minecraft 重写项目 [**Horizon**](https://github.com/horizon-rust/horizon) 及 Minecraft 1.21.1 区块存储/光照/网络线协议原语，使用 Anthropic 开源的依赖类型形式化验证语言 [**Rattle**](https://github.com/anthropics/rattle)（`rattle-litewait v0.2.0`）重写并数学证明；
2. **两款可直接安装到原版 Minecraft 1.21.1（Fabric / NeoForge 双加载器）的零冲突互补性能优化模组**：
   - **`RattleCore v0.4.0`**（[mc-rattle-mod/](mc-rattle-mod/README.md)）— 专注 **Rattle 擅长** 的纯整数位打包、调色板计数/扩容、光照层均匀压缩、区块高度图扫描（`Heightmap.primeHeightmaps`）、批量网络 `LongArray`/`VarIntArray` 编解码与 `SimpleBitStorage.getAll`（Linux x86-64 加载全部 **6 个** Rattle `PROVED` `-O3` `.so`；Windows x86-64 加载逐位对拍验证的 AVX2/BMI2 DLL），内置零依赖 3 标签**实时监控 / 热切换配置 / 本机跑分与形式化证明矩阵**面板（`Alt+R`）；
   - **`OxideCore v0.3.0`**（[mc-rust-mod/](mc-rust-mod/README.md)）— 专注 **Rust 擅长** 的多端联机网络 `zlib-rs` SIMD 压缩/解压、AES-NI `AES-128-CFB8` 加解密、Anvil `.mca` 区块压缩、离堆 `NativeImage` Mipmap、**爆炸射线与批量实体暴露度**（实测 29,512 颗 TNT 零报错）、**世界生成 3D 噪声 AVX2 0-ULP 批处理**（`PerlinNoise`/`NormalNoise`/`BlendedNoise`）与 **Gzip NBT 文件 I/O**（单套纯 Rust 源码交叉编译出 Windows `.dll` + Linux `.so`，含全部 22 个 JNI 导出），内置零依赖 3 标签**实时监控 / 热切换配置与压缩等级滑条 / 7 项 Rust 对比跑分实验室**面板（`Alt+O`）。

两款模组**零 Mixin 重叠、零 `@Overwrite`、零额外前置（无需 Fabric API / Cloth Config / YACL）、零自定义协议/方块/渲染侵入**，可同时放入 `.minecraft/mods/`，**100% 支持进入任意原版/Paper/Fabric/NeoForge 服务器、完美兼容 Fabric/NeoForge 模组、197-mod Create 整合包、Sodium + Iris/Oculus 光影与高清材质包**，玩法、世界种子与画面体验与原版一致。

---

## 直接安装：Minecraft 1.21.1 成品模组（Java 21）

| 目标加载器 | Rattle 形式化验证模组（`RattleCore 0.4.0`） | Rust 原生加速模组（`OxideCore 0.3.0`） | 兼容生态 |
| :--- | :--- | :--- | :--- |
| **Fabric 1.21.1**（`fabricloader >= 0.16.9`，**无需 Fabric API**） | [rattlecore-fabric-1.21.1-0.4.0.jar](mc-rattle-mod/dist/rattlecore-fabric-1.21.1-0.4.0.jar) | [oxidecore-fabric-1.21.1-0.3.0.jar](mc-rust-mod/dist/oxidecore-fabric-1.21.1-0.3.0.jar) | Mod Menu 配置入口、Sodium + Iris 光影、Lithium（含 0.13.1/0.15.4 爆炸与高度图自动让位）、Krypton、Starlight/ScalableLux/Moonrise、C2ME/Noisium、任意材质包与联机服 |
| **NeoForge 1.21.1**（`neoforge >= 21.1.80`） | [rattlecore-neoforge-1.21.1-0.4.0.jar](mc-rattle-mod/dist/rattlecore-neoforge-1.21.1-0.4.0.jar) | [oxidecore-neoforge-1.21.1-0.3.0.jar](mc-rust-mod/dist/oxidecore-neoforge-1.21.1-0.3.0.jar) | 原生 `Mods → Config` 按钮、Embeddium/Sodium + Oculus/Iris 光影、Krypton FNP（`one/pkg/kfnp/*`）自动避让、完整触发 NeoForge `ExplosionEvent.Detonate` / `ExplosionKnockbackEvent`、197-mod Create 整合包、任意材质包与联机服 |

* **可视化交互仪表盘与设置入口（零额外前置、中英双语自适应）**：
  * **全局快捷键**：主菜单 / 暂停界面 / 游戏内随时按 **`Alt + R`** 呼出 RattleCore 面板，按 **`Alt + O`** 呼出 OxideCore 面板，顶部支持 **`[⇄ OxideCore]` / `[⇄ RattleCore]`** 一键无栈互切与 **`[中文/EN]`** 实时切换；
  * **标准模组入口**：Fabric 端自动接入 **Mod Menu** 配置按钮（编译期纯 stub，不打包第三方类、未安装 Mod Menu 时零影响）；NeoForge 端自动接入 **`Mods → Config`**（客户端隔离加载，独立服务端零客户端类引用）；
  * **三大核心标签页**：① **总览与监控**（CPU ISA 徽章、6 项实时 `/s` 加速计数卡片、60 采样吞吐波形、智能生态共存状态条）；② **模块配置**（每项独立开关 + 悬停说明 + OxideCore `1..9` 压缩等级滑条，热写入 `config/*.properties`）；③ **跑分与证明实验室**（后台线程本机实时对拍 Vanilla Java vs Rattle/Rust SIMD，逐位 / `0-ULP` 实时校验 + 1 万颗 TNT 耗时换算 + 7 个 Rattle Crate `45 #[total] · PROVED · Axioms: none` 证明矩阵）。
* **SHA-256 校验**：见 [mc-rattle-mod/dist/SHA256SUMS.txt](mc-rattle-mod/dist/SHA256SUMS.txt) 与 [mc-rust-mod/dist/SHA256SUMS.txt](mc-rust-mod/dist/SHA256SUMS.txt)。
* **双模组实机与跨平台验证**：
  * **Windows Fabric 1.21.1 实服（`0.4.0` + `0.3.0`，种子 `12345` + RCON 3 颗实时 TNT）**：零客户端类泄漏、零 Mixin/运行报错，实测命中 `RattleCore: unpack=35,116, copyFrom=1,550, hm=726`、`OxideCore: region=1,028, exp=2/0, noise=821,004, nbt=72`；
  * **Windows NeoForge 1.21.1 实服（`0.4.0` + `0.3.0`，种子 `12345` + RCON 3 颗实时 TNT）**：零客户端类泄漏、零 Mixin/运行报错，实测命中 `RattleCore: unpack=35,724, copyFrom=1,553, hm=712`、`OxideCore: region=1,044, exp=2/0, noise=821,004, nbt=78`；
  * **实机极限压测**：原版 Fabric 1.21.1 客户端实爆 **29,512 颗 TNT** 零崩溃零报错、1 秒完成区块保存；197-mod NeoForge 1.21.1 Create 整合包（含 Create 6.0.10、Sodium 0.8.13、Iris 1.8.14、Lithium 0.15.4、C2ME 0.4.0、Krypton FNP 0.2.28.1）正常启动零 Mixin 冲突；
  * **Linux x86-64（Java 21）**：同 JVM 加载全部 **6 个** Rattle `PROVED` `.so`（含 `unpack` 高度图与 `mc_wire` 线协议）+ Rust `liboxidecore_native.so`（v0.2 全部 22 JNI 导出）实测通过；
  * **全量单元测试**：RattleCore Java **28 / 28**、OxideCore Java **28 / 28** + Rust **29 / 29** 全绿。

### 两模组职责拆分与实测性能

| 模组 | 加速热路径（零重叠） | 实测性能（含 JNI 开销 / 吞吐） | 自动兼容护栏 |
| :--- | :--- | :--- | :--- |
| **`RattleCore 0.4.0`**（Rattle `PROVED`） | `SimpleBitStorage.unpack`/`getAll` (1–8b)、`PalettedContainer.count`/`Data.copyFrom`、`DataLayer.copy` 均匀压缩、`Heightmap.primeHeightmaps`、`FriendlyByteBuf` 批量 `LongArray`/`VarIntArray` + `Alt+R` 仪表盘与跑分器 | Win64 AVX2 vs Java：`unpack 4/5/6/8b` **5.26×–12.84×**；`histogram 4/8b` **3.40×–3.82×**；`bytes_all_eq` **6.54×**；`heightmap scanU4` **3.96×**；`bswap 4096L` **5.39×–8.82×**；`VarInt 4096i` **1.76×–4.31×** | 自动避让 Starlight / Moonrise / ScalableLux（光照）与 Lithium / C2ME（高度图）；AVX+AVX2+BMI1+BMI2 全量门控；只读直存 `ByteBuffer` 拦截与原地切片别名安全；服务端零客户端类引用 |
| **`OxideCore 0.3.0`**（纯 Rust） | 联机网络 `zlib-rs` & AES-NI `AES-128-CFB8`、Anvil `.mca` 存档压缩、离堆 `MipmapGenerator`、**爆炸 1,352 射线 + 批量实体暴露度**（含 `VoxelShape.clip` 逐位一致）、**世界生成 0-ULP AVX2 噪声批处理**（`Noise`/`ShiftedNoise`/`RangeChoice` 纯叶/`BlendedNoise`）、**`NbtIo` Gzip NBT I/O** + `Alt+O` 仪表盘与跑分实验室 | Win64 JNI vs Java：TNT 射线 **3.13×**（10k TNT `567 ms → 181 ms`，`18.1 µs/TNT`）；实体暴露度 `84.1 ns/ray`；`NormalNoise` 4096 点 **2.51×**；`BlendedNoise` 1024 点 **1.81×**；Gzip NBT 64 KiB 压缩 **1.90×** / 解压 **3.07×**；`zlib-rs` 解压 **368.1 MiB/s** / AES-NI 解密 **136.2 MiB/s** | 自动避让 Krypton / **Krypton FNP** / Velocity-Native（网络）、Sodium（Mipmap）、Lithium 0.13.1/0.15.4 全路径（爆炸）、C2ME / Noisium（噪声）；NeoForge 完整触发 `EventHooks`；流溢出失败不重试且不关闭底层流；服务端零客户端类引用 |

---

## 仓库结构

```text
.
├── mc-rattle-mod/                   # Minecraft 1.21.1 Fabric + NeoForge 模组 RattleCore 0.4.0（含仪表盘 UI 与 dist/ 成品 JAR）
├── mc-rust-mod/                     # Minecraft 1.21.1 Fabric + NeoForge 模组 OxideCore 0.3.0（含仪表盘 UI、oxide-native/ 与 dist/ 成品 JAR）
├── rattle-mc-storage/               # RattleCore 专用 6 个 MC 存储/光照内核（histogram_u4/u8, bytes_all_zero/eq, 1..16b pack/unpack）
├── rattle-mc-wire/                  # RattleCore 专用 5 个 MC 线协议内核（bswap_u64_slice, VarInt 批量编解码, BlockPos 批量打包/解包）
├── rattle-nibble/                   # horizon-simd::nibble 6 个光照内核（64-bit SWAR 优化 + 零拷贝安全 bridge.rs）
├── rattle-pack/                     # horizon-simd::pack 6 个内核（覆盖 7 个 PalettedContainer 打包/重映射/计数入口）
├── rattle-unpack/                   # horizon-simd::unpack 8 个内核（PalettedContainer 解包、映射与区块高度扫描）
├── rattle-light-closest/            # horizon-simd::{closest,light} 6 个内核（生物群系最近点与天空光照扫描）
├── rattle-java-properties/          # horizon-java-properties 8 个内核（JDK 历法、UTF-8/Latin-1 解码与 Properties 解析转义）
├── horizon-simd/                    # 独立化的 Horizon `crates/horizon-simd`（`--features rattle-all-verified`）
├── horizon-java-properties/         # 独立化的 Horizon `crates/horizon-java-properties`（`--features rattle-verified`）
├── reports/                         # 全部 7 份 `rattle-litewait report` 独立 HTML 证明报告
└── .gitattributes                   # 锁定 `*.antt` / `*.rt` / `*.conf` / `*.sh` 为 LF，防止 Windows 检出 CRLF 破坏证明器
```

## 7 个已证明 Rattle 库总览（共 45 个内核 · 全部 `PROVED` · `Axioms: none`）

所有 45 个导出内核均以 `#[total]` 在 AnTT 中完成形式化证明：**必终止、无 panic、无算术溢出、无移位 UB、无数组越界**，且返回值与 `specs/Lib.antt` 中的逐位/逐字符数学规格严格等价。

| Rattle Crate | 对应目标模块 | 已证明内核（数量） | `rattle-litewait verify` | `rattle-litewait doubt` 变异审计 | 证明报告 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **`rattle-mc-storage`** | `RattleCore` (`SimpleBitStorage` / `DataLayer`) | `histogram_u4`, `histogram_u8`, `bytes_all_zero`, `bytes_all_eq`, `unpack_bits_to_u32`, `pack_u32_to_bits` (**6**) | `PROVED` · `Axioms: none` | `bytes_all_eq`：**16 / 16** 全拒（100%，0 漏检） | [rattle-mc-storage-report.html](reports/rattle-mc-storage-report.html) |
| **`rattle-mc-wire`** | `RattleCore` (`FriendlyByteBuf` / `BlockPos`) | `bswap_u64_slice`, `encode_varint_slice`, `decode_varint_slice`, `pack_block_pos_batch`, `unpack_block_pos_batch` (**5** + 2 定理) | `PROVED` · `Axioms: none` | `bswap_u64_slice`：**11 / 11** 全拒（100%，0 漏检） | [rattle-mc-wire-report.html](reports/rattle-mc-wire-report.html) |
| **`rattle-nibble`** | `horizon-simd::nibble` | `pack_nibbles_from_u8_rows`, `pack_both_nibbles_from_u8_rows`, `classify_and_pack_strided_section`, `unpack_nibble_rows_to_u8`, `merge_nibble_layers`, `merge_nibble_rows` (**6**) | `PROVED` · `Axioms: none` | `merge_nibble_layers`：**26 / 26** 语义变异全拒（100%，0 漏检） | [rattle-proof-report.html](reports/rattle-proof-report.html) |
| **`rattle-pack`** | `horizon-simd::pack` | `pack_u32_to_u4`, `pack_u32_to_u8`, `pack_u16_to_u4`, `pack_u16_to_u8`, `remap_u4_words`（兼 `in_place`）, `count_u4_mask` (**6 内核 / 7 入口**) | `PROVED` · `Axioms: none` | `remap_u4_words`：**4 / 4** 有效变异全拒（100%，0 漏检） | [rattle-pack-report.html](reports/rattle-pack-report.html) |
| **`rattle-unpack`** | `horizon-simd::unpack` | `unpack_u4_to_u16`, `unpack_u4_to_u32`, `unpack_u8_to_u16`, `unpack_u8_to_u32`, `unpack_u4_mapped_u16`, `unpack_u4_mapped_u32`, `scan_u4_plane_hits`, `scan_u4_section_heights` (**8**) | `PROVED` · `Axioms: none` | `unpack_u4_mapped_u32`：**18 / 18** 全拒（100%，0 漏检） | [rattle-unpack-report.html](reports/rattle-unpack-report.html) |
| **`rattle-light-closest`** | `horizon-simd::{closest,light}` | `horizontal_sq_12_i32`, `closest4_12_i32`, `or_byte_slice`, `or_chunk_layers_16x16`, `scatter_narrow_section_u32_to_u16`, `scan_sky_chunk_16x16` (**6**) | `PROVED` · `Axioms: none` | `or_byte_slice`：**12 / 12** 全拒（100%，0 漏检） | [rattle-light-closest-report.html](reports/rattle-light-closest-report.html) |
| **`rattle-java-properties`** | `horizon-java-properties` | `civil_from_days`, `days_from_civil`, `date_string`, `decode_file_utf8_or_latin1`, `load_convert`, `save_convert`, `parse_properties_chars`, `parse_properties_entries` (**8**) | `PROVED` · `Axioms: none` | `days_from_civil`：**73 / 73** 计分（81 / 81 总计）全拒（100%，0 漏检） | [rattle-java-props-report.html](reports/rattle-java-props-report.html) |

## 统一验证与回归测试结果（Ubuntu 24.04 x86-64 / Xeon Gold 6152 AVX2 + BMI1/BMI2）

1. **全仓 5-Crate 独立复验**：在 `master` 上串联执行 `rattle-litewait verify`（耗时 5m48s），全部 5 个 crate 均输出 `PROVED` 与 `Axioms: none`。
2. **`horizon-simd`（`cargo test`）**：
   - 基线（无 Rattle feature）：**45 passed, 0 failed**（1 个原版 doctest ignored）；
   - 总开关 `--features rattle-all-verified`（debug & release）：**90 passed, 0 failed**（45 单元测试 + 13 `rattle_parity` + 10 `rattle_pack_parity` + 10 `rattle_unpack_parity` + 12 `rattle_light_closest_parity`），0 warning；
   - 环境变量回退 `HORIZON_SIMD=scalar --features rattle-all-verified`：**90 passed, 0 failed**；
   - `cargo test --features rattle-all-verified --example rattle_nibble_bench`：**1 passed**（`unpack_across_sections`）；`cargo check --features rattle-all-verified --examples` 0 warning。
3. **`horizon-java-properties`（`cargo test`）**：
   - 基线（零外部依赖断言通过）：**7 passed, 0 failed**（6 单元测试 + 1 `round_trip`）；
   - `--features rattle-verified`（debug & release）：**15 passed, 0 failed**（6 单元测试 + 8 `rattle_parity` + 1 `round_trip`），0 warning。
4. **合计**：**106 / 106 项测试全绿，0 失败、0 警告**。

## 性能基准对拍

### 1. `rattle-nibble` 64-bit SWAR + 零拷贝安全 FFI 优化前后对比（4,096 blocks，独立热跑 `rattle_nibble_bench`）

通过将 `rattle-nibble` 内部循环改写为 64-bit SWAR 并引入零拷贝单次调用安全桥接（`rattle-nibble/bridge.rs`，同时保留未改动的自动生成 Rust API 与 `horizon-simd/src/nibble.rs` 的 `#![forbid(unsafe_code)]`），6 个内核实现 **2.45×–7.18×** 加速，其中 **3 个已超越 Horizon 原生 Scalar**：

| 内核（4,096 blocks） | Phase 1 Rattle（含 256B 重试+Vec 拷贝） | 优化后 Rattle `-O3` Verified（独立热跑） | 相对 Phase 1 加速 | Horizon Scalar（同次对拍） | Horizon AVX2（同次对拍） |
| :--- | ---: | ---: | ---: | ---: | ---: |
| `merge_nibble_layers` | 3,891.9 MiB/s | **9,539.1 MiB/s**（409.5 ns） | **2.45×** | 3,444.2 MiB/s（**Rattle 超 2.77×**） | 18,275.1 MiB/s |
| `pack_nibbles_from_u8_rows` | 1,118.2 MiB/s | **2,903.9 MiB/s**（1,345.2 ns） | **2.60×** | 2,250.3 MiB/s（**Rattle 超 1.29×**） | 27,682.3 MiB/s |
| `pack_both_nibbles_from_u8_rows` | 374.8 MiB/s | **1,553.8 MiB/s**（2,514.0 ns） | **4.15×** | 1,115.0 MiB/s（**Rattle 超 1.39×**） | 17,058.2 MiB/s |
| `classify_and_pack_strided_section` | 361.0 MiB/s | **1,258.0 MiB/s**（3,105.0 ns） | **3.48×** | 1,307.9 MiB/s | 11,993.9 MiB/s |
| `unpack_nibble_rows_to_u8` | 286.3 MiB/s | **2,057.0 MiB/s**（1,899.0 ns） | **7.18×** | 2,941.0 MiB/s | 26,825.1 MiB/s |
| `merge_nibble_rows` | 245.6 MiB/s | **1,722.8 MiB/s**（2,267.4 ns） | **7.01×** | 3,109.8 MiB/s | 17,619.8 MiB/s |

### 2. 全仓 `--features rattle-all-verified` 同机统一基准（`racknerd` 2 vCPU 共享宿主机）

*注：以下 `rattle-pack`、`rattle-unpack`、`rattle-light-closest` 仍使用 `rattle-litewait export` 默认生成的 `Vec` 拷贝 + 256B 重试 FFI 包装（未套用 `rattle-nibble` 同款零拷贝 bridge），因此包含额外分配/拷贝开销；其中 `pack_u32_to_u4` 仍超越 Horizon Scalar。*

| 套件 / 内核 | Horizon Scalar | Horizon AVX2 | Rattle `-O3` Verified |
| :--- | ---: | ---: | ---: |
| `pack_u32_to_u4`（4,096 项） | 3,351.3 ns（4,662.3 MiB/s） | 650.7 ns（24,013.8 MiB/s） | **2,927.0 ns（5,338.2 MiB/s，超 Scalar 1.14×）** |
| `pack_u32_to_u8`（4,096 项） | 3,321.6 ns（4,704.1 MiB/s） | 666.8 ns（23,432.6 MiB/s） | 7,128.5 ns（2,191.9 MiB/s） |
| `pack_u16_to_u4`（4,096 项） | 5,264.7 ns（1,483.9 MiB/s） | 554.6 ns（14,085.8 MiB/s） | 6,945.1 ns（1,124.9 MiB/s） |
| `pack_u16_to_u8`（4,096 项） | 6,640.8 ns（1,176.4 MiB/s） | 417.6 ns（18,706.5 MiB/s） | 9,555.0 ns（817.6 MiB/s） |
| `remap_u4_words`（4,096 项） | 3,950.4 ns（494.4 MiB/s） | 287.4 ns（6,794.7 MiB/s） | 3,963.9 ns（492.7 MiB/s） |
| `remap_u4_words_in_place`（4,096 项） | 2,281.3 ns（856.1 MiB/s） | 177.4 ns（11,010.1 MiB/s） | 2,605.2 ns（749.7 MiB/s） |
| `count_u4_mask`（4,096 项） | 1,809.3 ns（1,079.5 MiB/s） | 153.6 ns（12,715.3 MiB/s） | 3,775.4 ns（517.3 MiB/s） |
| `unpack_u4_to_u16` / `u4_to_u32` | 6,057.1 / 3,221.7 ns | 410.4 / 731.4 ns | 12,766.4 / 20,911.5 ns |
| `unpack_u8_to_u16` / `u8_to_u32` | 5,986.2 / 3,206.1 ns | 373.5 / 673.8 ns | 15,149.5 / 20,544.1 ns |
| `unpack_u4_mapped_u16` / `u32` | 8,297.7 / 6,759.4 ns | 776.5 / 1,966.5 ns | 35,277.9 / 43,424.7 ns |
| `scan_u4_plane_hits` / `section_heights` | 702.3 / 19,848.7 ns | 49.5 / 10,819.1 ns | 1,213.6 / 160,219.4 ns |
| `horizontal_sq_12_i32` / `closest4_12_i32` | 18.5 / 46.8 ns | 19.0 / 29.0 ns | 207.3 / 113.0 ns |
| `or_byte_slice` / `or_chunk_layers_16x16` | 220.8 / 673.1 ns | 144.3 / 204.3 ns | 871.7 / 72,978.7 ns |
| `scatter_narrow_section_u32_to_u16` / `scan_sky_chunk_16x16` | 4,653.3 / 11,823.4 ns | 1,194.6 / 4,897.4 ns | 123,031.0 / 178,510.0 ns |

## 信任边界、平台约束与跨仓审计说明

* **形式化定理已覆盖**：全部 7 个 `rattle-*` crate 的 `.rt` 源码、AnTT 数学契约（`specs/Lib.antt`）、手写证明（`proofs/*.antt`）以及 `export/wrapper/` 自动生成的 C 边界包装层源码（全部 `Axioms: none`）。
* **位于形式化定理之外的信任边界**：
  1. `rattle-litewait v0.2.0` 预打包的标准库证明缓存与编译器/后端生成的 x86-64 机器码（`.so`）；
  2. `export/rust/src/lib.rs`（`rattle-litewait export` 生成的 `memfd_create`/`dlopen` 胶水，其中 `dlerror` 判空与失败路径 fd 清理为上游生成模板行为，未手工修改以保持产物哈希一致；同时上游生成的 `export/manifest.json` 中 `configuration` 字段为空哈希，实际 `rattle-litewait.conf` 仅含 crate 名称）；
  3. `rattle-nibble/bridge.rs` 与 Horizon Rust 适配层（已通过 Codex `gpt-6.3-astra xhigh` 逐行 ABI/生命周期/契约只读审计与 106 项差分测试覆盖）。
* **平台与 CPU 要求**：
  * Rattle 导出库仅面向 **Linux x86-64 glibc (≥ 2.34) LP64**（两仓全部 70 处 `cfg` 与 `Cargo.toml` 均严格限定 `all(target_os = "linux", target_arch = "x86_64", target_env = "gnu", target_pointer_width = "64")`）；
  * `-O3` 产物包含 **AVX、AVX2、BMI1、BMI2** 指令（如 `MULX`/`SHRX`），不含内部 CPUID 检测；全部 Horizon 适配层与 `rattle-nibble/bridge.rs` 均在运行时检测全部四项特征并在不支持的 CPU 或设置 `HORIZON_SIMD=scalar/sse2/sse41` 时自动安全回退到 Horizon 原生实现。
