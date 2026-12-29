# Third-Party Notices & Redistribution Licenses

The original source code, Minecraft mods (`RattleCore` and `OxideCore`), native C/Rust JNI wrappers, Rattle formal verification libraries (`verification/rattle-*`), artwork, and documentation in this repository are:

**Copyright (c) 2026 枫璇 (FengXuan)** — Licensed under the **MIT Non-Commercial License (`MIT-NC`)** (see [LICENSE](LICENSE)).

The compiled native binaries distributed in `OxideCore` (`oxidecore_native.dll` and `liboxidecore_native.so`) statically link the following upstream open-source Rust crates, each retaining its original license terms (MIT, Apache-2.0, or Zlib). Full redistribution license texts are reproduced below and bundled inside every distributed JAR.

---

## 1. Statically Linked Rust Crates (`mods/oxidecore/oxide-native`, from `Cargo.lock`)

| Crate | Version | Upstream License |
| :--- | :--- | :--- |
| `aes` | 0.8.4 | MIT OR Apache-2.0 |
| `bytes` | 1.12.2 | MIT |
| `cesu8` | 1.1.0 | Apache-2.0 OR MIT |
| `cfg-if` | 1.0.5 | MIT OR Apache-2.0 |
| `cipher` | 0.4.4 | MIT OR Apache-2.0 |
| `combine` | 4.6.10 | MIT |
| `cpufeatures` | 0.2.17 | MIT OR Apache-2.0 |
| `crypto-common` | 0.1.7 | MIT OR Apache-2.0 |
| `flate2` | 1.1.11 | MIT OR Apache-2.0 |
| `generic-array` | 0.14.7 | MIT |
| `inout` | 0.1.4 | MIT OR Apache-2.0 |
| `jni` | 0.21.1 | MIT OR Apache-2.0 |
| `jni-sys` | 0.3.1 / 0.4.1 | MIT OR Apache-2.0 |
| `libc` | 0.2.192 | MIT OR Apache-2.0 |
| `log` | 0.4.35 | MIT OR Apache-2.0 |
| `memchr` | 2.8.4 | Unlicense OR MIT |
| `same-file` | 1.0.6 | Unlicense OR MIT |
| `thiserror` | 1.0.69 | MIT OR Apache-2.0 |
| `typenum` | 1.20.1 | MIT OR Apache-2.0 |
| `walkdir` | 2.5.1 | Unlicense OR MIT |
| `winapi-util` | 0.1.11 | Unlicense OR MIT |
| `windows-link` | 0.2.1 | MIT OR Apache-2.0 |
| `windows-sys` | 0.45.0 / 0.61.2 | MIT OR Apache-2.0 |
| `windows-targets` | 0.42.2 | MIT OR Apache-2.0 |
| `zeroize` | 1.9.2 | Apache-2.0 OR MIT |
| `zlib-rs` | 0.6.10 | Zlib |

*(Build/proc-macro crates used only at compile time: `jni-sys-macros` 0.4.1, `proc-macro2` 1.0.112, `quote` 1.0.47, `syn` 2.0.119, `thiserror-impl` 1.0.69, `unicode-ident` 1.0.27, `version_check` 0.9.5 — all MIT OR Apache-2.0.)*

---

## 2. Formal Verification & Modding Toolchains (Build-Time Only, Not Redistributed)

- **Anthropic Rattle & `rattle-litewait v0.2.0`** — Formal verification compiler and theorem checker used to prove and export the clean-room Rattle kernel libraries under `verification/rattle-*`.
- **Fabric Loader (`0.16.9`)** — Apache-2.0.
- **Fabric Loom (`1.9.2`)** — MIT.
- **NeoForge (`21.1.80`) & ModDevGradle** — LGPL-2.1 (compile-time API & build toolchain; not bundled in distributed JARs).
- **SpongePowered Mixin (`0.8.7`)** — MIT.
- **Mod Menu API** — Compile-only stub interface (`modmenu-stub`) used strictly for optional Fabric client integration; zero Mod Menu classes are bundled in distributed JARs.
- **Minecraft** is a trademark of Mojang Synergies AB. This project is an independent community modification and is not affiliated with or endorsed by Mojang AB or Microsoft.

---

## 3. Upstream Redistribution License Texts

### A. Zlib License (`zlib-rs` — Copyright (c) Trifecta Tech Foundation & contributors)

```text
This software is provided 'as-is', without any express or implied
warranty. In no event will the authors be held liable for any damages
arising from the use of this software.

Permission is granted to anyone to use this software for any purpose,
including commercial applications, and to alter it and redistribute it
freely, subject to the following restrictions:

1. The origin of this software must not be misrepresented; you must not
   claim that you wrote the original software. If you use this software
   in a product, an acknowledgment in the product documentation would be
   appreciated but is not required.
2. Altered source versions must be plainly marked as such, and must not be
   misrepresented as being the original software.
3. This notice may not be removed or altered from any source distribution.
```

### B. MIT License (RustCrypto / flate2 / jni-rs / bytes / combine / generic-array / memchr / walkdir / windows-rs / Fabric Loom & contributors)

```text
Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

### C. Apache License, Version 2.0 (Dual-licensed Rust crates & Fabric Loader)

```text
Licensed under the Apache License, Version 2.0 (the "License");
you may not use these components except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
```
