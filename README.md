# Horizon × Rattle：渐进式形式化验证重写 Minecraft 核心内核

本项目基于 Rust 版 Minecraft: Java Edition 26.4.1 重写项目 [**Horizon**](https://github.com/horizon-rust/horizon) 的零依赖底层算子库（`crates/horizon-simd`）与 JDK 兼容属性解析/历法库（`crates/horizon-java-properties`），使用 Anthropic 开源的依赖类型形式化验证语言 [**Rattle**](https://github.com/anthropics/rattle)（通过预编译轻量工具链 `rattle-litewait v0.2.0`）渐进式重写并形式化证明了 **5 个 Rattle 验证库、共 34 个总函数（`#[total]`）核心内核（覆盖 35 个 Horizon API 入口）**，并通过 Cargo 可选 feature 无缝集成回 Horizon，保持默认零依赖、原生 ISA 回退及逐位一致。

## 仓库结构

```text
.
├── rattle-nibble/                   # horizon-simd::nibble 6 个光照内核（64-bit SWAR 优化 + 零拷贝安全 bridge.rs）
├── rattle-pack/                     # horizon-simd::pack 6 个内核（覆盖 7 个 PalettedContainer 打包/重映射/计数入口）
├── rattle-unpack/                   # horizon-simd::unpack 8 个内核（PalettedContainer 解包、映射与区块高度扫描）
├── rattle-light-closest/            # horizon-simd::{closest,light} 6 个内核（生物群系最近点与天空光照扫描）
├── rattle-java-properties/          # horizon-java-properties 8 个内核（JDK 历法、UTF-8/Latin-1 解码与 Properties 解析转义）
├── horizon-simd/                    # 独立化的 Horizon `crates/horizon-simd`（LGPL-3.0-or-later）
│   ├── Cargo.toml                   # 可选 feature：`rattle-verified` / `rattle-pack-verified` / `rattle-unpack-verified` / `rattle-light-closest-verified` / 总开关 `rattle-all-verified`
│   ├── src/rattle_*.rs              # 安全适配层（AVX+AVX2+BMI1+BMI2 运行时门控、`HORIZON_SIMD` 环境变量尊重、精确 panic 对齐）
│   ├── tests/rattle_*parity.rs      # 45 项跨 ISA 差分、边界溢出与拒绝测试（含 >4096 跨段尾部）
│   └── examples/rattle_*_bench.rs   # 4 套 Scalar / AVX2 / Rattle -O3 基准测试
├── horizon-java-properties/         # 独立化的 Horizon `crates/horizon-java-properties`（默认保持零外部依赖）
│   ├── Cargo.toml                   # 可选 feature：`rattle-verified`
│   ├── src/rattle_backend.rs        # AVX+AVX2+BMI1+BMI2 运行时门控适配层
│   └── tests/rattle_parity.rs       # 8 项极端历法、代理对、编码回退与错误行号差分测试
├── reports/                         # 全部 5 份 `rattle-litewait report` 独立 HTML 证明报告
│   ├── rattle-proof-report.html
│   ├── rattle-pack-report.html
│   ├── rattle-unpack-report.html
│   ├── rattle-light-closest-report.html
│   └── rattle-java-props-report.html
└── .gitattributes                   # 锁定 `*.antt` / `*.rt` / `*.conf` / `*.sh` 为 LF，防止 Windows 检出 CRLF 破坏证明器
```

## 5 个已证明 Rattle 库总览（全部 `PROVED` · `Axioms: none`）

所有 34 个导出内核均以 `#[total]` 在 AnTT 中完成形式化证明：**必终止、无 panic、无算术溢出、无移位 UB、无数组越界**，且返回值与 `specs/Lib.antt` 中的逐位/逐字符数学规格严格等价。

| Rattle Crate | 对应 Horizon 模块 | 已证明内核（数量） | `rattle-litewait verify` | `rattle-litewait doubt` 变异审计 | 证明报告 |
| :--- | :--- | :--- | :--- | :--- | :--- |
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

* **形式化定理已覆盖**：5 个 `rattle-*` crate 的全部 `.rt` 源码、AnTT 数学契约（`specs/Lib.antt`）、手写证明（`proofs/*.antt`）以及 `export/wrapper/` 自动生成的 C 边界包装层源码（全部 `Axioms: none`）。
* **位于形式化定理之外的信任边界**：
  1. `rattle-litewait v0.2.0` 预打包的标准库证明缓存与编译器/后端生成的 x86-64 机器码（`.so`）；
  2. `export/rust/src/lib.rs`（`rattle-litewait export` 生成的 `memfd_create`/`dlopen` 胶水，其中 `dlerror` 判空与失败路径 fd 清理为上游生成模板行为，未手工修改以保持产物哈希一致；同时上游生成的 `export/manifest.json` 中 `configuration` 字段为空哈希，实际 `rattle-litewait.conf` 仅含 crate 名称）；
  3. `rattle-nibble/bridge.rs` 与 Horizon Rust 适配层（已通过 Codex `gpt-6.3-astra xhigh` 逐行 ABI/生命周期/契约只读审计与 106 项差分测试覆盖）。
* **平台与 CPU 要求**：
  * Rattle 导出库仅面向 **Linux x86-64 glibc (≥ 2.34) LP64**（两仓全部 70 处 `cfg` 与 `Cargo.toml` 均严格限定 `all(target_os = "linux", target_arch = "x86_64", target_env = "gnu", target_pointer_width = "64")`）；
  * `-O3` 产物包含 **AVX、AVX2、BMI1、BMI2** 指令（如 `MULX`/`SHRX`），不含内部 CPUID 检测；全部 Horizon 适配层与 `rattle-nibble/bridge.rs` 均在运行时检测全部四项特征并在不支持的 CPU 或设置 `HORIZON_SIMD=scalar/sse2/sse41` 时自动安全回退到 Horizon 原生实现。
