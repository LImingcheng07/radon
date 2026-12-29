# 技术架构、形式化证明矩阵与从源码构建指南

> **作者**：枫璇 (FengXuan) · **协议**：[MITNC-1.1](../LICENSE)（MIT + No Capture License，`LicenseRef-MITNC-1.1`，源代码可用协议）

本文档面向开发者、整合作者与形式化验证研究者，完整汇总 **RattleCore**（7 个 Anthropic Rattle 证明库 / 45 个 `#[total]` 内核）与 **OxideCore**（纯 Rust SIMD / AES-NI / `zlib-rs` 22 JNI 导出）的数学证明清单、微基准实测、信任边界及从源码构建步骤。

---

## 1. 7 个 Rattle 形式化验证库总览（45 个 `#[total]` 内核 · 全部 `PROVED` · `Axioms: none`）

所有 45 个导出内核均在 `rattle-litewait v0.2.0` + AnTT 依赖类型证明器中完成 `#[total]` 证明：**必终止、无 panic、无算术溢出、无移位 UB、无数组越界**，且输出与 `specs/Lib.antt` 中的逐位/逐字符规格严格等价。

| Rattle Crate | 目标核心能力 | 已证明内核（数量） | `verify` 结果 | `doubt` 变异审计 | 证明报告 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| [`rattle-mc-storage`](../verification/rattle-mc-storage/) | `SimpleBitStorage` / `DataLayer` | `histogram_u4`, `histogram_u8`, `bytes_all_zero`, `bytes_all_eq`, `unpack_bits_to_u32`, `pack_u32_to_bits` (**6**) | `PROVED` · `Axioms: none` | `bytes_all_eq`：**16 / 16**（100%） | [HTML 报告](../verification/reports/rattle-mc-storage-report.html) |
| [`rattle-mc-wire`](../verification/rattle-mc-wire/) | `FriendlyByteBuf` / `BlockPos` | `bswap_u64_slice`, `encode_varint_slice`, `decode_varint_slice`, `pack_block_pos_batch`, `unpack_block_pos_batch` (**5** + 2 定理) | `PROVED` · `Axioms: none` | `bswap_u64_slice`：**11 / 11**（100%） | [HTML 报告](../verification/reports/rattle-mc-wire-report.html) |
| [`rattle-unpack`](../verification/rattle-unpack/) | 调色板解包 & 高度图区段扫描 | `unpack_u4_to_u16`, `unpack_u4_to_u32`, `unpack_u8_to_u16`, `unpack_u8_to_u32`, `unpack_u4_mapped_u16`, `unpack_u4_mapped_u32`, `scan_u4_plane_hits`, `scan_u4_section_heights` (**8**) | `PROVED` · `Axioms: none` | `unpack_u4_mapped_u32`：**18 / 18**（100%） | [HTML 报告](../verification/reports/rattle-unpack-report.html) |
| [`rattle-pack`](../verification/rattle-pack/) | 调色板打包 / 重映射 / 计数 | `pack_u32_to_u4`, `pack_u32_to_u8`, `pack_u16_to_u4`, `pack_u16_to_u8`, `remap_u4_words`, `count_u4_mask` (**6**) | `PROVED` · `Axioms: none` | `remap_u4_words`：**4 / 4**（100%） | [HTML 报告](../verification/reports/rattle-pack-report.html) |
| [`rattle-nibble`](../verification/rattle-nibble/) | 64-bit SWAR 光照层批处理 | `pack_nibbles_from_u8_rows`, `pack_both_nibbles_from_u8_rows`, `classify_and_pack_strided_section`, `unpack_nibble_rows_to_u8`, `merge_nibble_layers`, `merge_nibble_rows` (**6**) | `PROVED` · `Axioms: none` | `merge_nibble_layers`：**26 / 26**（100%） | [HTML 报告](../verification/reports/rattle-proof-report.html) |
| [`rattle-light-closest`](../verification/rattle-light-closest/) | 生物群系最近点 & 天空光照 | `horizontal_sq_12_i32`, `closest4_12_i32`, `or_byte_slice`, `or_chunk_layers_16x16`, `scatter_narrow_section_u32_to_u16`, `scan_sky_chunk_16x16` (**6**) | `PROVED` · `Axioms: none` | `or_byte_slice`：**12 / 12**（100%） | [HTML 报告](../verification/reports/rattle-light-closest-report.html) |
| [`rattle-java-properties`](../verification/rattle-java-properties/) | JDK 历法 & Properties 编解码 | `civil_from_days`, `days_from_civil`, `date_string`, `decode_file_utf8_or_latin1`, `load_convert`, `save_convert`, `parse_properties_chars`, `parse_properties_entries` (**8**) | `PROVED` · `Axioms: none` | `days_from_civil`：**73 / 73**（100%） | [HTML 报告](../verification/reports/rattle-java-props-report.html) |

---

## 2. 信任边界与证明前提说明（诚实透明）

* **形式化证明已覆盖**：全部 7 个 `verification/rattle-*` crate 的 `.rt` 源码、AnTT 契约（`specs/Lib.antt`）、手写证明（`proofs/*.antt`）以及 `export/wrapper/` 自动生成的 C 边界包装层源码（各导出清单 `manifest.json` 均记录 `axioms: []`）。
* **形式化证明的隐含前提与未覆盖边界（由差分测试 + 实服测试 + 只读代码审计覆盖）**：
  1. **工具链与标准库前提**：形式化验证依赖 `rattle-litewait v0.2.0` 证明器内核及其预打包的标准库证明缓存（不随单次验证重证）；
  2. **清单元数据说明**：全部 7 份上游 `rattle-litewait v0.2.0` 导出的 `verification/*/export/manifest.json` 中 `configuration` 哈希字段为上游工具链固有空哈希（实际各 `rattle-litewait.conf` 文件仅包含 crate 名称，非篡改痕迹）；
  3. **编译后端与机器码**：`rattle-litewait` / LLVM 生成的 Linux x86-64 `.so` 机器码位于源码定理之外；
  4. **原生桥接与适配层**：Windows x86-64 AVX2/BMI2 C 加速核（`mods/rattlecore/native-win/`）、Linux C JNI 胶水层、OxideCore Rust 原生引擎（`mods/oxidecore/oxide-native/`，29 项 Rust 单测 + 28 项 Java JNI 逐位/0-ULP 差分测试）及 Java Mixin / UI 层均通过差分测试、双加载器实服与多轮 Codex (`gpt-6.3-astra xhigh`) 只读审计验证。

---

## 3. 硬件要求与运行时 CPU 门控

* **自动安全回退**：任何不支持 AVX2/BMI2/AES-NI 的 CPU、ARM 设备（如 Apple Silicon Mac）、或被虚拟机屏蔽某项指令集扩展的环境，两款模组都会在启动探测阶段**静默回退到标量原生路径或 100% 原版 Java 实现**，绝不触发 `SIGILL` 崩溃。
* **RattleCore 门控**：在调用任意 AVX2/BMI2 路径或加载 Linux Rattle `-O3` `.so` 之前，严格验证 `AVX + AVX2 + BMI1 + BMI2 + OSXSAVE + XMM/YMM`。
* **OxideCore 门控**：通过 Rust `is_x86_feature_detected!` 运行时分派 AVX2 / AES-NI / PCLMULQDQ，支持 Windows x86-64（`.dll`）与 Linux x86-64（`.so`）开箱即用。

---

## 4. 从源码构建（Java 21）

### 构建 RattleCore

```powershell
cd mods/rattlecore
.\gradlew.bat clean :common:test :fabric:build :neoforge:build
```

Linux/macOS 使用 `./gradlew clean :common:test :fabric:build :neoforge:build`。产物位于：
* `mods/rattlecore/fabric/build/libs/rattlecore-fabric-1.21.1-1.0.0.jar`
* `mods/rattlecore/neoforge/build/libs/rattlecore-neoforge-1.21.1-1.0.0.jar`

### 构建 OxideCore

```powershell
cd mods/oxidecore
.\gradlew.bat clean :common:test :fabric:build :neoforge:build
```

产物位于：
* `mods/oxidecore/fabric/build/libs/oxidecore-fabric-1.21.1-1.0.0.jar`
* `mods/oxidecore/neoforge/build/libs/oxidecore-neoforge-1.21.1-1.0.0.jar`

如需重新编译 Rust 原生动态库（`mods/oxidecore/oxide-native`）：

```bash
cd mods/oxidecore/oxide-native
cargo test --release
cargo build --release --target x86_64-pc-windows-gnu
cargo build --release --target x86_64-unknown-linux-gnu
```
