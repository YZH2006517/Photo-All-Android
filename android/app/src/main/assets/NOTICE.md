# Third-Party Open-Source Notices — Photo All (Android)

Photo All's own code and creative content are licensed under **CC BY-NC 4.0** (see `LICENSE`).
Third-party components retain their original licenses and are **not** subject to the NonCommercial restriction.

> **Important Compliance Note (Zero GPLv3 Compiled):**
> No GPLv3-licensed source code or shaders are compiled into Photo All APKs.
> - All `vkdt` filmsim and raw-denoise compute shaders/headers compiled into `libfilmjni.so` (`engine/shaders/vkdt/filmsim/*.comp`, `engine/shaders/denoise/*.comp`, `engine/src/vkdt/*.h`) are licensed under the **BSD 2-Clause License** (`engine/shaders/vkdt/LICENCE.bsd2`). The upstream `LICENCE.gpl3` file inside `engine/shaders/vkdt/` is not used by any compiled target.
> - `LibRaw` (`engine/libraw/`) is dual-licensed under LGPL 2.1 / CDDL 1.0 and is used unmodified under **CDDL 1.0** (`engine/libraw/LICENSE.CDDL`).

## Component Inventory

| Component | Source / Author | License | Notes |
| --- | --- | --- | --- |
| Film simulation & raw denoise shaders (`engine/shaders/vkdt/`, `engine/shaders/denoise/`) | [vkdt](https://github.com/hanatos/vkdt) (Johannes Hanika / hanatos) | BSD 2-Clause | Only BSD 2-Clause shaders and headers are compiled (`LICENCE.bsd2`). Zero GPLv3 code is used. |
| Camera RAW unpacking (`engine/libraw/`) | [LibRaw](https://www.libraw.org) 0.23 (LibRaw LLC; includes dcraw by Dave Coffin) | CDDL 1.0 | Unmodified source included (`LICENSE.CDDL`); used for non-DNG RAW unpacking only. |
| JPEG XL decoder (`third_party/libjxl`) | [libjxl](https://github.com/libjxl/libjxl) 0.11.1 (with Highway, Brotli, skcms) | BSD-3-Clause / Apache-2.0 / MIT | Decoder only (for DNG 1.7 JPEG XL tiles). |
| Film & paper spectral profiles (`assets/filmsim/filmsim.lut`) | [spektrafilm](https://github.com/andreavolpato/spektrafilm) (Andrea Volpato) | CC BY-SA 4.0 | Packaged unmodified via vkdt format. |
| Spectral upsampling table (`assets/filmsim/spectra-em.lut`) | Generated with vkdt `mkspectra` | BSD 2-Clause | Matches vkdt filmsim shader lookup table format. |
| Creative LUTs (`assets/luts/`) | [NatronGitHub/clut](https://github.com/NatronGitHub/clut) | CC BY-SA 4.0 | Converted to 33³ RGB8 (`assets/luts/CREDITS.md`). |
| CCD Digicam LUTs & filter logic (`assets/luts/digicam/`, `digicam.cpp`, `Digicam.kt`) | [Marcs Digicam Emulator](https://github.com/marc-gronenberg/marcs-digicam-emulator) (Marc Gronenberg) | MIT | License included in `assets/luts/digicam/LICENSE`. |
| Film / color-grading LUTs (`assets/luts/editorhub/`) | [Editor Hub](https://editor-hub.com/assets/luts) | CC0 | Converted to 33³. |
| Retro camera LUTs (`assets/luts/retro/`) | [ganjmeng/dazz-retro-camera](https://github.com/ganjmeng/dazz-retro-camera) | MIT | Converted to 33³. |
| 3D rendering (`assets/cartridge3d/three.min.js`) | [three.js](https://github.com/mrdoob/three.js) r155 | MIT | License in `assets/cartridge3d/THREE-LICENSE.txt`. |
| Camera back 3D model (`assets/cartridge3d/camera01/`) | [Poly Haven Camera_01](https://polyhaven.com/a/Camera_01) (Rajil Jose Macatangay) | CC0 | License in `assets/cartridge3d/camera01/LICENSE.txt`. |
| Film edge & editorial fonts (`assets/fonts/`) | TeX Gyre Heros (GUST), DejaVu Sans Mono, Source Han Serif, Google Fonts | GUST / DejaVu / SIL OFL 1.1 | See license files in `assets/fonts/`. |
| AndroidX / Kotlin / Material / CameraX / OkHttp / ZXing / Jakarta Inject | Respective upstream authors | Apache-2.0 | Standard Gradle dependencies. |

## Permissions & Diagnostics Clarifications
- **Foreground `mediaProjection` (`Reel$Service`)**: Used strictly for optional in-app screen/development recording features triggered by the user.
- **Trademarks**: Film stock, paper, and camera names are trademarks of their respective owners and are referenced solely for descriptive simulation compatibility.
