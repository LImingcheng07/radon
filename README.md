<div align="center">

<img src="media/brand/repo-banner.png" alt="枫璇 (FengXuan) — RattleCore & OxideCore v1.0.0" width="100%" />

<br />

<img src="media/brand/fengxuan-logo.png" alt="枫璇 FengXuan 标识" width="72" />

# RattleCore & OxideCore `v1.0.0`

**由 枫璇 (FengXuan) 打造的 Minecraft 1.21.1 双引擎性能优化模组套件**  
*Anthropic Rattle 形式化验证整数内核 × 纯 Rust 原生 SIMD 引擎 · 零前置 · 100% 原版一致*

[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.1-52A535?style=for-the-badge&logo=minecraft&logoColor=white)](https://github.com/LImingcheng07/radon/releases/tag/v1.0.0)
[![Loaders](https://img.shields.io/badge/Loaders-Fabric%20%26%20NeoForge-38BDF8?style=for-the-badge)](https://github.com/LImingcheng07/radon/releases/tag/v1.0.0)
[![Java](https://img.shields.io/badge/Java-21-F97316?style=for-the-badge&logo=openjdk&logoColor=white)](https://github.com/LImingcheng07/radon/releases/tag/v1.0.0)
[![Zero Deps](https://img.shields.io/badge/Dependencies-Zero%20Required-10B981?style=for-the-badge)](#快速安装与上手)
[![License: MITNC-1.1](https://img.shields.io/badge/License-MITNC--1.1-EF4444?style=for-the-badge)](LICENSE)

[立即下载 v1.0.0](https://github.com/LImingcheng07/radon/releases/tag/v1.0.0) · [它是怎么运作的](#它是怎么运作的工作原理) · [实测演示视频 & 截图](#实测游戏画面截图与演示视频) · [竞品对比与共存](#竞品对比与共存矩阵) · [什么情况需要它](#什么情况最需要它) · [使用注意事项](#使用注意事项与常见问题) · [技术与证明文档](docs/TECHNICAL.md)

</div>

---

## 简介：两款天生互补的底层加速模组

很多性能模组为了提速会改写渲染管线、简化爆炸算法或改变游戏逻辑，容易导致光影异常、生电机器失效或与大型整合包冲突。**RattleCore** 与 **OxideCore** 走了一条完全不同的路——**把 Minecraft 原版最吃 CPU 的底层数学计算搬到原生硬件 SIMD 上，同时保证每一比特输出与原版 100% 一致**：

<table>
<tr>
<td width="50%" valign="top">

### <img src="media/brand/rattlecore-icon.png" width="26" align="absmiddle" /> RattleCore `v1.0.0`（青翠晶盾）
**纯整数与区块存储层 · Anthropic Rattle 形式化验证**

* 加速区块方块/生物群系位存储解包与遍历（`SimpleBitStorage` `1–8 bit`）
* 加速区块调色板统计与扩容重映射（`PalettedContainer`）
* 加速区块高度图自顶向下扫描（`Heightmap.primeHeightmaps`）
* 加速纯色光照层压缩（`DataLayer.copy`）
* 加速网络底层 `LongArray` 端序转换与批量 `VarInt` 编解码（`FriendlyByteBuf`）
* Linux 服务端直接加载 **6 个数学证明（`PROVED · Axioms: none`）** 的 Rattle `-O3` 原生库；Windows 加载逐位对拍验证的 AVX2/BMI2 原生库
* 游戏内随时按 **`Alt + R`** 打开可视化监控、热开关与本机跑分面板

</td>
<td width="50%" valign="top">

### <img src="media/brand/oxidecore-icon.png" width="26" align="absmiddle" /> OxideCore `v1.0.0`（熔岩齿轮）
**系统级重计算与 I/O 层 · 纯 Rust 原生 SIMD 引擎**

* **大规模爆炸减负**：Rust 加速 1,352 射线抗性追踪 + 批量实体暴露度（逐格顺序与原版 `VoxelShape` 100% 一致，实机同屏 1,000 颗 TNT 实爆 P95 MSPT 压低 39%，本机单核 1 万颗 TNT 射线基准线性外推 `842 → 176 ms`）
* **世界生成 0-ULP 加速**：AVX2 4 路 `f64` 批量计算地形噪声（`PerlinNoise` / `NormalNoise` / `BlendedNoise`，**逐比特 0-ULP，世界种子地形一模一样**）
* **存档与联机 I/O 加速**：`zlib-rs` 加速 Anvil `.mca` 区块存盘与联机发包压缩、Gzip NBT（`level.dat` / 玩家存档）读写加速、硬件 **AES-NI** 联机加密解密
* **高清材质离堆加速**：AVX2 离堆 `NativeImage` 透明扫描与 Mipmap 降采样
* 游戏内随时按 **`Alt + O`** 打开可视化监控、压缩等级滑条与 Rust 跑分实验室

</td>
</tr>
</table>

> **零重叠、零侵入、零前置**：两款模组**可以同时放入 `mods/` 目录**，也可以按需单装；**无需 Fabric API、无需 Cloth Config、无需 YACL**；**0 个 `@Overwrite`**，不添加任何方块/物品/网络包，**可安全加入任意原版 / Paper / Purpur / Fabric / NeoForge 联机服务器**，完美兼容 Sodium、Iris/Oculus 光影、高清材质包与 197-mod 机械动力（Create）大型整合包。

---

## 它是怎么运作的？（工作原理）

很多玩家会好奇：**“你们既没改渲染管线，也没简化爆炸和地形算法，为什么还能提速？”**

答案很简单：Minecraft 原版用纯 Java 循环逐个处理大量**纯数学与字节搬运**任务（例如一次解包 4,096 个区块方块索引、一条条发射 1,352 根 TNT 爆炸射线、逐点计算几十万次柏林噪声、逐字节压缩存档与加密网络包）。本套件采用 **「无侵入 Mixin 窄边界拦截 + JNI 硬件 SIMD 接管 + 自动避让与静默回退」** 架构，把这些与游戏逻辑解耦的纯算力热点直接交给原生机器码，用 CPU 硬件向量指令（**AVX2 / BMI2 / AES-NI**）一次并行处理 4～32 份数据，算完原位写回原数组，几乎零额外 GC 分配。

### 双引擎整体协作流程

```mermaid
flowchart TD
    MC["Minecraft 1.21.1 JVM（Fabric / NeoForge）"] --> PLUGIN["① 启动前 MixinPlugin 探测：读配置 + 识别 Sodium / Lithium / C2ME / Krypton / Starlight"]
    PLUGIN -->|"发现同类优化模组"| YIELD["自动跳过重叠 Mixin 注入（零冲突礼让）"]
    PLUGIN -->|"无冲突热点"| SPLIT["② 极窄边界无侵入 Mixin 拦截（0 个 @Overwrite）"]

    SPLIT --> RC["RattleCore（纯整数 / 区块存储 / 网络基础层）"]
    SPLIT --> OC["OxideCore（爆炸 / 浮点噪声 / 存档 I/O / 加密 / Mipmap）"]

    RC --> R_CPU["③ JNI + CPUID 门控（AVX2 + BMI1 + BMI2 + OSXSAVE）"]
    OC --> O_CPU["③ JNI + Rust 运行时特征探测（AVX2 / AES-NI / PCLMULQDQ）"]

    R_CPU -->|"Linux x86-64"| R_SO["6 个 Rattle 形式化证明导出的 -O3 原生库（源码 PROVED · Axioms: none）"]
    R_CPU -->|"Windows x86-64"| R_DLL["逐位对拍验证 AVX2 / BMI2 原生库（rattlecore_native.dll）"]
    O_CPU -->|"Windows / Linux x86-64"| O_NATIVE["纯 Rust SIMD 引擎（AVX2 4 路 f64 0-ULP / zlib-rs / AES-NI）"]

    R_CPU -->|"老旧 CPU / ARM / 热关闭 / 异常"| FALLBACK["④ 静默回退至标量原生或 100% 原版 Java（永不崩溃）"]
    O_CPU -->|"老旧 CPU / ARM / 模组子类 / 热关闭"| FALLBACK

    R_SO --> WB["原位写回数组或 DirectByteBuffer + 原子更新 F3 / Alt+R / Alt+O 计数"]
    R_DLL --> WB
    O_NATIVE --> WB
```

### 为什么拆成 Rattle 和 Rust 两个引擎？

两门语言各自负责最擅长的领域，边界零重叠：

| 维度 | **RattleCore（Anthropic Rattle 整数层）** | **OxideCore（纯 Rust 系统与 SIMD 层）** |
| :--- | :--- | :--- |
| **核心专长** | 纯整数位操作、边界严苛、**错 1 比特就会损坏区块或断线**的数据结构与编解码 | 高吞吐系统重计算、IEEE-754 双精度浮点向量化、流式压缩、硬件密码学与离堆像素操作 |
| **正确性保障** | 7 个原创库 / 45 个 `#[total]` 内核在编译前通过 AnTT 定理证明：**必停机、绝不越界、无溢出、逐位等价**（`Axioms: none`），并经 `doubt` 变异审计 | 29 项 Rust 单测 + 28 项 Java JNI 差分测试：世界生成噪声**逐比特 0-ULP**，爆炸方块收集顺序与原版 `VoxelShape` **完全一致**，存档/网络流带错误回滚与防溢出保护 |
| **接管的原版热点** | `SimpleBitStorage`（1–8 bit 位解包）· `PalettedContainer`（调色板计数与扩容拷贝）· `Heightmap`（高度图扫描）· `DataLayer`（纯色光照压缩）· `FriendlyByteBuf`（批量 LongArray / VarInt） | `Explosion`（1,352 射线抗性追踪 + 批量实体暴露度）· `Perlin/Normal/BlendedNoise`（世界生成噪声）· `RegionFile` / `CompressionEncoder & Decoder`（Zlib）· `NbtIo`（Gzip）· `CipherBase`（AES-128-CFB8）· `MipmapGenerator`（离堆透明扫描与降采样） |

### 一次加速调用的 4 步生命周期

1. **启动前智能避让（MixinPlugin）**：在 Minecraft 类加载之前，插件仅用轻量资源探针检查类路径中是否存在 Sodium、Lithium、C2ME、Noisium、Krypton / Krypton FNP 或 Starlight / ScalableLux；凡是同类模组已经接管的方法，本套件在启动阶段就直接跳过注入，从根源避免 Mixin 冲突。
2. **硬件自检与原生库加载（CPUID 门控）**：从 JAR 内嵌资源解压对应平台的 `.dll` / `.so` 至系统临时目录并加载，同时校验 CPU 指令集与操作系统状态保存（`AVX2 / BMI1 / BMI2 / OSXSAVE / AES-NI`）；在老旧 CPU、ARM（含 Apple Silicon Mac）或指令集受限的虚拟机中会自动降级为标量实现或原版 Java，绝不触发 `SIGILL` 崩溃。
3. **窄边界 JNI 接管与原位写回**：仅在批量计算规模值得跨过 JNI 边界的热点（如整段 4,096 方块解包、整次爆炸射线追踪、批量噪声采样、区块压缩与发包）才进入原生引擎；运算结果原位写回原有数组或 `DirectByteBuffer`，零协议改动，同时原子递增计数实时呈现在 `F3` 与 `Alt + R` / `Alt + O` 面板中。
4. **异常、第三方子类与热开关兜底**：遇到其他模组自定义的子类覆写（例如魔改噪声函数或 NeoForge 爆炸抗性事件）、非预期输入或玩家在面板中热关闭某项开关时，调用立即无感回退到原版 Java 路径，确保世界种子、红石生电逻辑与存档完整性 100% 与原版一致。

> 想深入了解 7 个 Rattle 形式化证明库的定理清单、变异审计报告与信任边界，请参阅 **[技术与证明文档（docs/TECHNICAL.md）](docs/TECHNICAL.md)**。

---

## 实测游戏画面截图与演示视频

> 测试环境：Minecraft `1.21.1` (Fabric `0.16.9`) · Java 21 · Intel Core i9-13900K · NVIDIA RTX 4090 · 1280×720 · 视距 12 · 种子 `12345`（无 Sodium / 无其他优化模组）。对照基线在完全相同的客户端中将双模组配置设为 `enabled=false`（关闭全部加速钩子，仅保留 F3 计数器显示 `0/0` 以直观证明未触发任何原生加速），与开启双模组（`enabled=true`）进行同种子同流程实机直录对比。

### 实机演示动画与高清视频

<div align="center">

<img src="media/demo-preview.gif" alt="RattleCore & OxideCore v1.0.0 实机演示（F3 FPS/TPS + 1,000 TNT 实爆 + 双面板跑分）" width="100%" />

**[点击下载 / 观看 720p H.264 完整高清实机演示视频（radon-v1.0.0-showcase.mp4，5.7 MB）](https://github.com/LImingcheng07/radon/releases/download/v1.0.0/radon-v1.0.0-showcase.mp4)**

</div>

---

### 同种子 `12345` · 同屏实爆 1,000 颗 TNT（`10×10×10`）实机 TPS / MSPT 对比

<div align="center">
<img src="media/screenshots/00-tnt-tps-comparison.png" alt="同种子 12345 同屏 1000 颗 TNT 对照基线 vs RattleCore+OxideCore 实机 TPS/MSPT 对比" width="100%" />
</div>

| 实机指标（以下均为截图中可见的 `/tick query` 100 刻实测采样） | 对照基线（同环境 `enabled=false`，全 0 命中） | 开启 RattleCore + OxideCore `v1.0.0` | 实测变化 |
| :--- | ---: | ---: | :--- |
| **高速飞图（视距 12，生成新区块，100 刻均值）** | 平均 14.5 ms · P50 7.1 ms | **473 FPS · 平均 11.3 ms · P50 6.7 ms**（目标速率 20.0 刻/秒） | 100 刻均值 **-22.1%** |
| **1,000 颗 TNT 连锁引爆 · 100 刻平均 MSPT** | 22.5 ms（F3 平滑 35.2 ms） | **18.4 ms**（F3 平滑 16.0 ms） | **-18.2%**（均值远低于 50 ms 目标线） |
| **1,000 颗 TNT 连锁引爆 · P95 尖峰 MSPT** | 85.9 ms（严重超 50 ms 目标线） | **52.1 ms**（逼近 50 ms / 20 TPS 目标线） | **-39.3%** 掉刻尖峰大幅削平 |
| **1,000 颗 TNT 连锁引爆 · P99 极限 MSPT** | 403.8 ms | **250.5 ms** | **-38.0%** 最重单刻卡顿大幅减轻 |

> 注：Minecraft `F3 + 2` 右下角图表中的 `20.0 TPS` 标线表示 **50 ms/刻的目标基准线**（实际刻耗时以柱状图高度与左侧 `/tick query` 100 刻统计为准）。

---

### 实机游戏画面（含 F3 FPS / TPS 双曲线 & 交互式控制面板）

<table>
<tr>
<td width="50%" align="center">
<img src="media/screenshots/01-f3-tps-fps-cruise.png" alt="实机飞图 F3 + F3+2 FPS/TPS 双图表" width="100%" /><br />
<sub><b>① 高速飞图实测</b>：473 FPS · F3 平滑 10.1 ms / 100 刻均值 11.3 ms（目标 20.0 刻/秒）· F3 右侧显示 <code>RattleCore [枫璇]</code> 与 <code>OxideCore [枫璇]</code> 实时命中数</sub>
</td>
<td width="50%" align="center">
<img src="media/screenshots/02-tnt-blast-tps-fps.png" alt="同屏 1,000 颗 TNT 实爆瞬间 FPS/TPS 双图表" width="100%" /><br />
<sub><b>② 1,000 颗 TNT 实爆瞬间</b>：左侧 <code>/tick query</code> 100 刻读数（均值 18.4 ms / P95 52.1 ms）+ 右下 MSPT/50ms 目标线图 + OxideCore 实时计数 <code>exp:1001/25.7k</code></sub>
</td>
</tr>
<tr>
<td width="50%" align="center">
<img src="media/screenshots/03-rattlecore-overview.png" alt="RattleCore v1.0.0 总览与监控面板" width="100%" /><br />
<sub><b>③ RattleCore 总览面板（<code>Alt + R</code>）</b>：实时加速卡片（262.7K 位解包）、60 采样吞吐波形、生态共存徽章与 枫璇 标识</sub>
</td>
<td width="50%" align="center">
<img src="media/screenshots/04-rattlecore-benchmark.png" alt="RattleCore v1.0.0 本机实测跑分与 7-Crate 形式化证明矩阵" width="100%" /><br />
<sub><b>④ RattleCore 实时跑分与证明矩阵</b>：本机微基准综合 <b>7.97×</b>（6/6 逐位一致 ✓）+ 7 Crates / 45 <code>#[total]</code> 证明总览</sub>
</td>
</tr>
<tr>
<td width="50%" align="center">
<img src="media/screenshots/05-oxidecore-overview.png" alt="OxideCore v1.0.0 总览与监控面板" width="100%" /><br />
<sub><b>⑤ OxideCore 总览面板（<code>Alt + O</code>）</b>：爆炸 <code>1001/25.7K</code>、世界生成噪声 <code>5.47M</code>、Anvil <code>1306</code>、<code>Mip:9504</code> 与一键互切</sub>
</td>
<td width="50%" align="center">
<img src="media/screenshots/06-oxidecore-settings.png" alt="OxideCore v1.0.0 模块配置与压缩等级滑条" width="100%" /><br />
<sub><b>⑥ OxideCore 配置界面</b>：全模块独立开关 + Zlib/Gzip 压缩等级滑条（1–9 实时生效）+ 原子写入绝不损坏旧配置</sub>
</td>
</tr>
<tr>
<td colspan="2" align="center">
<img src="media/screenshots/07-oxidecore-benchmark.png" alt="OxideCore v1.0.0 Rust 性能跑分实验室" width="76%" /><br />
<sub><b>⑦ OxideCore Rust 跑分实验室（本机微基准对拍）</b>：综合 <b>3.05×</b> · TNT 1,352 射线 <code>4.79× EXACT✓</code>（线性外推 1 万次射线开销 <code>842 → 176 ms</code>，不含实体/方块状态更新）· NormalNoise <code>3.55× (0-ULP✓)</code> · BlendedNoise <code>2.92× (0-ULP✓)</code> · Zlib 压缩 <code>1.79× (RT✓)</code> · Gzip NBT <code>3,265 MiB/s (2.75×)</code> · AES-128-CFB8 <code>538 MiB/s (6.76× EXACT✓)</code></sub>
</td>
</tr>
</table>

---

## 竞品对比与共存矩阵

本套件定位是 **「零冲突底层原生加速补全」**——无论你是裸装原版，还是已经装齐了主流优化全家桶，都可以放心直接叠加：

| 主流性能模组 | 核心优化方向 | 能否与本套件同装？ | 共存与互补机制说明 |
| :--- | :--- | :---: | :--- |
| **Sodium (钠) / Embeddium** | GPU 区块网格构建与渲染管线（大幅提 FPS） | **强烈推荐同装** | 完全互补！检测到 Sodium 时，`OxideCore` 自动避让 Mipmap 钩子保留 Sodium 混合算法，其余 12+ 项 CPU/I/O/爆炸/噪声加速全开 |
| **Iris / Oculus** | 光影着色器管线 | **完美兼容** | 本套件零渲染管线侵入，任意光影包（Complementary、BSL、SEUS 等）与 PBR 材质包零影响 |
| **Lithium (锂)** | 实体 AI、物理碰撞、方框查询、爆炸/高度图 | **完美共存** | 检测到 Lithium 时，`OxideCore` 自动礼让爆炸、`RattleCore` 自动礼让高度图；本套件继续提供 **0-ULP 世界生成噪声、Anvil/Gzip 存档 I/O、位存储解包、调色板扩容、网络压缩/AES-NI** 等 Lithium 不覆盖的原生加速 |
| **C2ME / Noisium** | 多线程区块生成与地形生成优化 | **完美共存** | 检测到 C2ME/Noisium 时，`OxideCore` 自动礼让噪声 Mixin、`RattleCore` 自动礼让高度图，其余爆炸、存档压缩、网络与位存储加速全部生效（且跑分实验室仍可完整体验！） |
| **Krypton / Krypton FNP** | Netty 联机网络压缩与加密 | **完美共存** | 自动识别 Fabric `Krypton`、NeoForge `Krypton FNP`（`one/pkg/kfnp/*`）及 `Velocity-Native` 并礼让网络钩子，绝不二次封装或损坏联机连接 |
| **Starlight / ScalableLux / Moonrise** | 重写光照引擎 | **完美共存** | 检测到 `StarLightEngine` 时，`RattleCore` 自动关闭光照层压缩钩子，零冲突 |
| **FerriteCore / ModernFix** | 内存占用压缩与启动加速 | **强烈推荐同装** | 零重叠、零冲突，已在 **197-mod NeoForge Create 机械动力整合包**（含 Sodium + Iris + Lithium + C2ME + Krypton FNP + ModernFix + FerriteCore）实机启动验证通过 |

> **一句话总结差异**：现有 Java 优化模组大多优化算法结构与多线程调度；**RattleCore + OxideCore** 直接用 **Rattle 形式化验证 + Rust 硬件 SIMD（AVX2 / BMI2 / AES-NI / `zlib-rs`）** 把底层字节、噪声、爆炸射线与加解密推到原生机器码级别，并自带实时可视化监控与本机跑分器，让你亲眼看见每一项优化是否真在干活。

---

## 什么情况最需要它？

### 最推荐安装的 4 类玩家 / 服主
1. **纯净生电 / 红石 / TNT 爆破玩家**：经常开轰炸机、炸空置域、刷大量实体或高频跑图建档，`OxideCore` 的原生爆炸射线/暴露度（实机 1,000 颗 TNT 实爆 P95 MSPT 压低 39%，单次 1,352 射线微基准 4.79×）与 `RattleCore` 的区块位存储加速能显著削平 MSPT 尖峰，且 100% 保持原版生电特性与世界种子。
2. **大型模组整合包玩家（Create / 科技 / 冒险包）**：即便整合包已内置 Sodium + Lithium + C2ME + Krypton FNP，本套件会自动礼让重叠项，把**区块 `.mca` 存盘压缩、Gzip NBT 存档读写、区块调色板扩容/解包与网络批量数组编解码**全部补齐，让大包切图、保存与加载更丝滑。
3. **自建多人服务器 / 联机服主**：服务端（尤其是 Linux x86-64 服务器）可直接放入两款 JAR，零客户端类依赖；服务端自动启用 6 个 Rattle 数学证明 `.so` + Rust `zlib-rs` / AES-NI / 爆炸 / 噪声全套加速，显著降低多人跑图与存盘 TPS 波动。
4. **想确认性能模组“到底有没有生效”的玩家**：按 `Alt + R` / `Alt + O` 即可实时查看每秒命中波形、与其他优化模组的避让状态，并一键在自己电脑上跑分验证真实加速倍率与逐位一致性。

### 什么情况不需要它（诚实说明）
* **如果你只追求显卡帧率（FPS）暴涨且没装 Sodium**：本套件专注 **CPU 逻辑、TPS/MSPT、存档/网络 I/O 与世界生成**，不会修改渲染器——请优先安装 **Sodium**，再搭配本套件获得 FPS + TPS 双重提升。
* **如果你的 Minecraft 版本不是 `1.21.1`**：当前公开发行版专为 **Minecraft 1.21.1（Java 21）** 构建。

---

## 快速安装与上手

### 1. 下载成品 JAR（Minecraft `1.21.1` · Java 21）

前往 [**GitHub Release v1.0.0**](https://github.com/LImingcheng07/radon/releases/tag/v1.0.0) 或直接获取仓库 `dist/` 产物：

| 加载器 | RattleCore `v1.0.0`（Rattle 整数层） | OxideCore `v1.0.0`（Rust SIMD 层） | 最低环境要求 |
| :--- | :--- | :--- | :--- |
| **Fabric 1.21.1** | [`rattlecore-fabric-1.21.1-1.0.0.jar`](mods/rattlecore/dist/rattlecore-fabric-1.21.1-1.0.0.jar) | [`oxidecore-fabric-1.21.1-1.0.0.jar`](mods/oxidecore/dist/oxidecore-fabric-1.21.1-1.0.0.jar) | Fabric Loader `>= 0.16.9`（**无需 Fabric API**） |
| **NeoForge 1.21.1** | [`rattlecore-neoforge-1.21.1-1.0.0.jar`](mods/rattlecore/dist/rattlecore-neoforge-1.21.1-1.0.0.jar) | [`oxidecore-neoforge-1.21.1-1.0.0.jar`](mods/oxidecore/dist/oxidecore-neoforge-1.21.1-1.0.0.jar) | NeoForge `>= 21.1.80` |

* SHA-256 完整性校验：[`mods/rattlecore/dist/SHA256SUMS.txt`](mods/rattlecore/dist/SHA256SUMS.txt) · [`mods/oxidecore/dist/SHA256SUMS.txt`](mods/oxidecore/dist/SHA256SUMS.txt)

### 2. 三步安装与打开面板
1. **放入模组**：将对应加载器的两个 `.jar` 放入 `.minecraft/mods/`（升级时请先删除旧版 `0.x` JAR）。
2. **启动游戏**：按 `F3` 即可在右侧看到 `RattleCore [枫璇]` 与 `OxideCore [枫璇]` 实时加速计数。
3. **呼出可视化控制台**（任选一种方式）：
   * **全局快捷键**：在主菜单、暂停界面或游戏内按 **`Alt + R`** 打开 RattleCore，按 **`Alt + O`** 打开 OxideCore（自动避开聊天框/铁砧/告示牌/命令方块；顶部支持 **`[⇄ OxideCore]` / `[⇄ RattleCore]`** 一键互切与 **`[中文/EN]`** 切换）；
   * **模组列表入口**：Fabric 支持 **Mod Menu** 配置按钮；NeoForge 支持原生 **`Mods → Config`** 按钮。

---

## 使用注意事项与常见问题

1. **老旧 CPU / macOS / ARM 设备能用吗？**
   可以安全启动，绝不崩溃。两款模组内置完整运行时 CPU 特征探测（AVX2 / BMI1 / BMI2 / AES-NI），在不支持的 CPU、虚拟机屏蔽指令集或 macOS / ARM 平台上会自动静默回退到标量原生或原版 Java 路径（完整原生 SIMD 加速支持 **Windows x86-64** 与 **Linux x86-64 glibc ≥ 2.34**）。
2. **哪些设置修改后立即生效？哪些需要重启？**
   * **即时生效**：关闭已加载的无状态模块、调整 OxideCore 压缩等级滑条（`1–9`，建议默认 `6`，高速跑图/大存档可调低至 `1–3` 换更高存盘速度）、开关 F3 调试行。
   * **需重启游戏**：首次开启启动时未注入的 Mixin 开关，以及切换 **联机 AES-NI 加密**（为避免破坏已建立连接的流密码状态，AES-CFB8 严格仅在重启时切换）。面板底栏会明确提示是否需要重启。
   * 所有配置均采用**原子临时文件替换写入**（`config/rattlecore.properties` / `config/oxidecore.properties`），即使遇磁盘只读或异常也绝不会截断损坏你的原有配置。
3. **加入公共服务器会被反作弊误封吗？**
   不会。两款模组**不修改任何玩家移动、发包频率、网络协议字段或客户端渲染透视**，对服务器完全透明，相当于安装了更快的原版压缩/存储库。
4. **如果同时装了 Lithium / C2ME / Sodium / Krypton，需要手动关开关吗？**
   不需要！启动时会自动检测并礼让冲突项，你也可以在总览面板底部的「共存」状态栏中实时确认每一项是 `ON` 还是 `已避让`。
5. **杀毒软件误报 `.dll` 怎么办？**
   两个 JAR 内嵌了编译自本仓公开源码的原生动态库（Windows `.dll` / Linux `.so`），运行前解压至系统临时目录加载。你可以核对官方 `SHA256SUMS.txt` 或按 [从源码构建指南](docs/TECHNICAL.md#4-从源码构建java-21) 自行编译验证。

---

## 仓库结构

```text
.
├── mods/
│   ├── rattlecore/              # RattleCore v1.0.0（Fabric & NeoForge 双端模组 + 原生库 + dist/）
│   └── oxidecore/               # OxideCore v1.0.0（Fabric & NeoForge 双端模组 + Rust 引擎 + dist/）
├── verification/                # 7 个原创 Anthropic Rattle 形式化证明库（45 #[total] · PROVED）与 HTML 报告
├── media/                       # 枫璇品牌视觉（GPT 制作）、实机 FPS/TPS 截图与 README 动态预览
├── docs/
│   └── TECHNICAL.md             # 形式化证明矩阵、信任边界说明与从源码构建指南
├── LICENSE                      # MITNC-1.1（MIT + No Capture License，源代码可用协议）
└── THIRD_PARTY_NOTICES.md       # 第三方开源组件与工具链声明
```

---

## 许可协议与版权说明（`MITNC-1.1`）

本项目全部原创源码、模组产物、形式化证明与品牌视觉由 **枫璇 (FengXuan)** 创作并采用 **[MIT + No Capture License (`MITNC-1.1` / `LicenseRef-MITNC-1.1`)](LICENSE)**（源自 [`the-shop/mitnc`](https://github.com/the-shop/mitnc)）发布：

> **注：`NC` 指 `No Capture`（反 AI 知识收割与不对称封锁），并非 `Non-Commercial`（非商用）。**

* ✅ **对普通个人、玩家、服主、开发者与企业完全自由（含商用）**：只要不属于协议第 2 条定义的排除主体（Excluded Party），均可按标准 MIT 方式免费使用、复制、修改、分发、纳入任意整合包/服务器乃至商业使用（需保留 **枫璇 (FengXuan)** 版权声明、完整 `LICENSE` 与 SPDX 标识）。
* ❌ **排除对象（No Capture Exclusion）**：利用公开第三方作品训练/后训练通用基础 AI 模型、却同时对公众实施「不对称研究限制」或「不对称 VIP 封锁」的受控集团及其关联爬虫、训练/评估管线与模型服务不获得本协议任何授权；本协议同时明确保留欧盟 `2019/790` 指令第 4(3) 条及全球等效文本与数据挖掘（TDM）权利（若相关方公开可验证地停止触发行为满 30 天可自动恢复前瞻授权）。
* ℹ️ **协议属性与 AI 工具使用**：因包含上述行为排除条款，`MITNC-1.1` 属于 **Source-Available（源代码可用）** 协议而非 OSI 开源协议；普通用户将代码贴给个人使用的 AI 工具进行临时会话推理不受限制（但该服务不得留存、训练、评测或蒸馏）。
* 第三方依赖许可说明见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md)。

<div align="center">
<sub>Made with formal verification & Rust SIMD by <b>枫璇 (FengXuan)</b> · Released under <code>MITNC-1.1</code></sub>
</div>
