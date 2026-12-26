# Horizon × Rattle: 形式化验证重写 Minecraft 光照 Nibble 内核

本项目基于 Rust 版 Minecraft 重写项目 [**Horizon**](https://github.com/horizon-rust/horizon) 的零依赖底层算子库 `crates/horizon-simd`，使用 Anthropic 开源的依赖类型形式化验证语言 [**Rattle**](https://github.com/anthropics/rattle)（通过社区预编译轻量工具链 `rattle-litewait v0.2.0`）完整重写并形式化证明了 `horizon-simd::nibble` 的全部 6 个 Minecraft 区块 4-bit 光照核心函数，并以 Cargo optional feature (`rattle-verified`) 无缝渐进集成回 `horizon-simd`。

## 仓库结构

```text
.
├── rattle-nibble/                    # 纯 Rattle 实现与 AnTT 形式化证明（无 #![dialect(Rust)]）
│   ├── rattle-litewait.conf          # crate 名称：horizon_rattle_nibble
│   ├── src/lib.rt                    # 6 个导出主函数 + 13 个辅助函数 + 单元测试
│   ├── specs/Lib.antt                # 逐位等价的 AnTT 数学功能规格
│   ├── proofs/Invariants.antt        # 全部循环不变量与终止测度
│   ├── proofs/Lib.antt               # 位运算律、长度引理、非线性步长边界引理与显式证明
│   └── export/                       # `rattle-litewait export --lang rust --release` 导出产物
│       ├── rust/                     # 可直接作为 Cargo 依赖引入的 Rust 包装与 204 KB `-O3` `.so`
│       └── wrapper/                  # 二次证明过的 C ABI 包装层源码与证明
├── horizon-simd/                     # 独立化的 Horizon `crates/horizon-simd`（LGPL-3.0-or-later）
│   ├── Cargo.toml                    # 新增可选 feature `rattle-verified`
│   ├── rattle-export/Cargo.toml      # 指向 `../rattle-nibble/export/rust/src/lib.rs` 的可选路径依赖
│   ├── src/nibble.rs                 # 默认入口按 feature 路由到 Rattle；保留全部 `*_with_isa`
│   ├── src/rattle_nibble.rs          # 适配层（含 `Avx2Token` 运行时门控与精确 panic 语义对齐）
│   ├── tests/rattle_parity.rs        # 12 组跨 ISA 差分与极端边界测试
│   └── examples/rattle_nibble_bench.rs # Rattle vs Horizon Scalar/AVX2 吞吐基准
└── reports/
    └── rattle-proof-report.html      # `rattle-litewait report` 生成的证明报告
```

## 已重写并形式化证明的 6 个核心函数

全部函数均以 `#[total]` 证明**必终止、无 panic、无算术溢出、无移位 UB、无数组越界**，并证明返回值与 `specs/Lib.antt` 中的逐位数学规格严格等价（`Axioms: none`）：

1. `pack_nibbles_from_u8_rows(light, shift)` — 将 4,096 字节区块光照按位移 `shift < 8` 打包为 256 行 `u64`
2. `pack_both_nibbles_from_u8_rows(light)` — 单趟融合打包天空光（高 4 位）与方块光（低 4 位）
3. `classify_and_pack_strided_section(light, base, y_stride, z_stride, valid_y, fill_byte)` — 三维跨步光照缓冲防溢出边界验证、变化分类（`first` / `sky_varies` / `block_varies`）与打包
4. `unpack_nibble_rows_to_u8(rows, init, shift, rest, or)` — 4-bit 行解包（含 `shift` 截断、掩码 `rest` 与可选按位或 `or`）
5. `merge_nibble_layers(sky, block)` — 合并两块 2,048 字节 `DataLayer` 为 4,096 字节打包光照
6. `merge_nibble_rows(sky, block, out_len)` — 合并成对 `u64` 光照行到任意长度（含非 16 对齐尾部）

## 验证、测试与基准结果（Ubuntu 24.04 x86-64 / Xeon Gold 6152 AVX2）

### 1. Rattle 形式化证明与变异审计
* `rattle-litewait verify`：**`PROVED`**（`Axioms: none`，耗时 46.6 秒）
* `rattle-litewait export --lang rust --release`：**`EXPORTED` / `PROVED`**（源码与 C 边界包装层双层证明，`-O3` 编译，耗时 1 分 26 秒）
* `rattle-litewait doubt --function merge_nibble_layers`：**`No change slipped through`**（26/26 语义变异全部被证明拒绝；仅 2 个 `Vec::with_capacity` 容量提示变异无语义差异）

### 2. Horizon 测试套（全部通过）
* 基线 `cargo test`（不启用 `rattle-verified`）：**45 passed, 0 failed**
* 验证版 `cargo test --features rattle-verified`：**57 passed, 0 failed**（45 项原版跨 ISA 单元测试 + 12 项 `rattle_parity.rs` 差分与极端溢出/拒绝测试）

### 3. 性能对拍（`cargo run --release --features rattle-verified --example rattle_nibble_bench`）

| 内核（4,096 blocks） | Horizon Scalar | Horizon AVX2 | Rattle `-O3` Verified（含 FFI+拷贝） |
| :--- | ---: | ---: | ---: |
| `merge_nibble_layers` | 3,020.6 MiB/s | 16,953.2 MiB/s | **3,891.9 MiB/s**（Rattle `-O3` 自动 AVX2 向量化，超 Scalar 1.29×） |
| `pack_nibbles_from_u8_rows` | 2,168.0 MiB/s | 27,624.5 MiB/s | 1,118.2 MiB/s |
| `pack_both_nibbles_from_u8_rows` | 1,404.0 MiB/s | 18,170.3 MiB/s | 374.8 MiB/s |
| `classify_and_pack_strided_section` | 1,452.8 MiB/s | 12,508.0 MiB/s | 361.0 MiB/s |
| `unpack_nibble_rows_to_u8` | 2,323.5 MiB/s | 21,483.4 MiB/s | 286.3 MiB/s |
| `merge_nibble_rows` | 2,556.8 MiB/s | 16,478.8 MiB/s | 245.6 MiB/s |

## 信任边界与已知说明
* **已证明**：`rattle-nibble` 的 `.rt` 源码、AnTT 数学契约及自动生成的 C 边界包装层源码（`Axioms: none`）。
* **未纳入端到端定理**：`rattle-litewait` 打包的预证明标准库缓存、`export/rust/src/lib.rs` 的 `memfd_create`/`dlopen` 胶水代码以及 Rust 侧适配层（后者经 57 项差分测试验证）。
* **平台要求**：Rattle 导出库仅支持 **x86-64 Linux (glibc)** 且 `-O3` 产物含 AVX2 指令；`horizon-simd/src/rattle_nibble.rs` 已通过 `Avx2Token::try_new()` 门控，在无 AVX2 的 CPU 上自动回退至 Horizon 原生实现。
