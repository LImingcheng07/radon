# Third-Party Notices & Attributions

The original source code, Minecraft mods (`RattleCore` and `OxideCore`), native C/Rust JNI engines, Rattle formal verification libraries (`verification/rattle-*`), artwork, and documentation in this repository are:

**Copyright (c) 2026 枫璇 (FengXuan)** — Licensed under the **MIT Non-Commercial License (`MIT-NC`)** (see [LICENSE](LICENSE)).

This project builds upon and links with the following open-source third-party libraries and toolchains, each retaining its respective upstream license:

## Rust Native Crates (`mods/oxidecore/oxide-native`)
- **`aes`** (RustCrypto) — Dual-licensed under Apache-2.0 / MIT.
- **`flate2`** — Dual-licensed under Apache-2.0 / MIT.
- **`zlib-rs`** (Trifecta Tech Foundation) — Licensed under the Zlib License.
- **`jni`** (jni-rs) — Dual-licensed under Apache-2.0 / MIT.
- **`zeroize`** (RustCrypto) — Dual-licensed under Apache-2.0 / MIT.

## Formal Verification Toolchain (`verification/`)
- **Anthropic Rattle & `rattle-litewait`** — Used as the formal verification compiler and theorem checker for the clean-room Rattle kernel libraries under `verification/rattle-*`.
- Several clean-room kernel API specifications under `verification/` (such as nibble/pack/unpack/light/properties benchmarks) were inspired by public data-structure interfaces from the open-source Minecraft ecosystem; all Rattle implementations (`.rt`), specifications (`.antt`), and proofs in `verification/` are original clean-room works written for this repository.

## Minecraft Modding Toolchains (Build-Time Only, Not Redistributed)
- **Fabric Loader & Fabric Loom** — Apache-2.0.
- **NeoForge & ModDevGradle** — LGPL-2.1 (toolchain / API used at compile time).
- **SpongePowered Mixin** — MIT.
- **Mod Menu API** — Compile-only stub interface (`modmenu-stub`) used strictly for optional Fabric client integration; zero Mod Menu classes are bundled in distributed JARs.
- **Minecraft** is a trademark of Mojang Synergies AB. This project is an independent community modification and is not affiliated with or endorsed by Mojang AB or Microsoft.
