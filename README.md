# Photo All · 胶片摄影与暗房（Android）

一款集**物理光谱胶片拍摄、16-bit 修图、节点式 LUT 编辑、3D 实体照片书、照片边框、拼图、暗房志与 USB-C 相机联机**于一体的全流程 Android 摄影应用。取景时实时预览胶片效果；按下快门后，照片（默认 RAW）交给手机 GPU 上的**光谱胶片模拟引擎**冲洗：先曝光到胶片、显影，再印放到相纸，最后可叠加创意 LUT。

胶片模拟基于 [spektrafilm](https://github.com/andreavolpato/spektrafilm) 在 [vkdt](https://github.com/hanatos/vkdt) 中的 GPU 实现（filmsim 模块），移植为独立的 C++ / Vulkan 计算引擎直接运行在手机本地。

> 当前版本 0.5.0。第一次打开会有手把手的新手引导，完整说明在应用内「暗房志 → 04 指南」。

## 下载

点下面的链接直接下载安装包，装上即可（需要允许安装未知来源应用）。

| 版本 | 适合 | 下载 |
|---|---|---|
| **正式版 0.5.0** | 日常使用，推荐 | [下载 APK](https://github.com/YZH2006517/Photo-All-Android/releases/download/v0.5.0/PhotoAll-0.5.0.apk) |

历史版本见 [Releases](../../releases)。

- Android 10（API 29）及以上，64 位 ARM（arm64-v8a）
- GPU 需支持 Vulkan 1.1
- 从旧版更新请直接覆盖安装，不要先卸载：照片、收藏、预设和导入的 LUT 都会保留

遇到问题：应用意外退出后，下次打开会弹出问题报告；没有崩溃但不正常时，在「设置 → 日志」复制诊断信息，发到 [Issues](../../issues)，报告不含照片。

## 0.5.0 更新

**从旧版更新**
- **直接覆盖安装，不要先卸载。** 照片、收藏、预设、导入的 LUT、边框、拍摄档案、观片台的摆放与自选都会保留
- 更新后默认换成新的经典外观，圣诞期间先显示圣诞主题，可在相机的「外观与主题」里换回

**圣诞限时**
- 首页、拍摄页、相册与观片台换上雪夜配色，桌面图标也换成圣诞版
- 看完更新介绍，胶卷会拉出片条，绕成一棵亮灯的圣诞树，带配乐，可跳过
- 12 月 31 日后自动换回经典，不用手动改

**全新首页**
- 液态玻璃风格，常用入口长按就能拖动排序、替换
- 底部上拉打开「暗房工作台」，所有功能都在里面
- 可在「主页设置」里改成打开就进相机

**修图与 LUT 编辑器**
- 打开修图先选自己的照片；修图、LUT、拼图和边框都用软件自己的选图页，可按相簿找
- 修图：光线、曲线、HSL、色轮、颗粒，加上能实时预览范围的线性蒙版
- LUT 编辑器：节点式调色，带波形、矢量、RGB 分量示波器，可按参考图拟合颜色，导出 `.cube`

**照片书、边框与拼图**
- 照片书：44 套版式，像真书一样翻页，可导出 `.photobook` 工程文件分享
- 照片书、边框、拼图共用一套文字编辑器：96 套版式、288 种样式，字体离线可用

**相机联机**
- USB-C 连接微单或单反，拍完就冲；也能直接导入 RAW
- 每张单独调曝光，换胶片和 LUT，最后按画幅批量导出

**暗房志与双卷对比台**
- 暗房志：传奇胶卷、卷库、课堂、指南四章；11 卷传奇胶卷可一键装进相机
- 双卷对比台：同一张照片，左右对照两卷胶片、相纸或曝光

**胶片引擎与导出**
- 新增白位模式：「原始白位」保留相纸的白，「完整扩展」把高光推到纯白
- RAW 的锐度与降噪默认值重新校准，乳剂散射换了新刻度，旧设置和预设会自动换算
- 非 RAW 照片改为多帧合成，噪点更少
- 导入冲洗支持后台导出，可存 JPEG、PNG、16 位 TIFF，色彩空间可选 sRGB、Display P3、Adobe RGB

**预设与 LUT**
- 预设可生成 3D 二维码，对方扫一下就能套用
- LUT 可一次选多个 `.cube`，或直接导入 `.zip`；常用的可以收藏

**修复**
- 横竖屏切换后成片方向不对
- 超大照片导出模糊
- 切到后台再回来，编辑状态丢失
- 开场动画、相册滑动与设置展开时的卡顿

**说明**
- 测试版 0.3.1-beta9 里的 AI 相机、AI 修图和拼贴相机不在这一版

## 功能总览

**胶片冲洗与调参**
- 22 种内置胶片 + 暗房志 11 卷官方手册传奇配方（彩负、电影卷、反转片、黑白卷），配 9 种银盐相纸与电影正片
- 完整的物理光谱流程：DIR 耦合剂、光晕（Halation）、乳剂散射、物理银盐颗粒、预闪光、放大机滤色与「白位：原始白位 / 完整扩展」
- 三个阶段均可独立开关：关胶片（原片直出）、关相纸（直接扫描，反转片自动启用）、关 LUT
- 放大机滤色：默认「自动中性」（逐卷校白），可选「保留胶片本色」（固定 Portra 400 参考滤色）或「手动」调青/品/黄
- 内置 400+ 款创意 LUT，支持收藏、改名与 `.cube / .zip` 批量导入；CCD 数码相机风格同步模拟年代噪点、高光溢出与紫边
- 调参台支持原图与成片分屏实时对比（双指放大自动高分重冲），「标准」10 滑块 + 3 快捷卡，「Pro」开放全部 12 组底层物理参数
- 相机 RAW 解包支持手机 DNG、三星 Expert RAW 及微单/单反 RAW（NEF / CR2 / CR3 / ARW / RAF / ORF / RW2 等，LibRaw 解包）

**拍摄与取景**
- 一卡三页（胶卷 / 相纸 / LUT）：左右轻拨换页、长按取景框内滑选预览；LUT 页手指绕快门画圈实时调强度
- 主摄 1× 支持 12-bit RAW 冲洗（可选另存 DNG 原片），其余焦段自动多帧 YUV 对齐合成
- 四种闪光模式：关 / 闪光（RAW 下自动补拍环境光分区校白）/ 补光（常亮灯）/ 压光（RAW 环境光压暗 + 闪光分离重配比）
- 变焦尺随指拨动（可自定焦段）、AF-C / AF-L / MF 峰值对焦、曝光刻度与手动 ISO/快门、横屏拟真机身与自动转正、拍摄录屏
- 预设保存与长按「工具」滑选秒换，支持生成 3D 预设二维码分享与扫码一键导入

**后期、装帧、联机与选片**
- **修图**：16-bit 精度调色、曲线、HSL、色轮、颗粒质感、实时线性蒙版与高像素高清安全导出
- **LUT 编辑器**：节点式调色、实时波形/矢量/RGB 分量示波器、色彩管理、参考图拟合与 `.cube` 导出
- **3D 照片书 / 照片边框 / 拼图**：44 套书册模板与 3D 实体翻页、多种胶片/画廊边框与 EXIF 印字、多图拼图折页，共用同一套离线文字编辑器
- **导入冲洗 / 观片台 / 双卷对比台 / 胶片盲盒 / 相机联机**：从选片、对卷、联机拍冲到装帧出书全流程离线完成

**上手与文档**
- 首次启动播放开场更新讲解与 35mm 胶卷手把手引导（含主页 4 步引导与相机 7 步核心手势引导），可在「主页设置」随时重看
- 完整使用文档与引擎参数详解位于「设置 → 使用指南」及「暗房志 → 04 指南」

## 项目结构

```
engine/                 胶片引擎（C++17 + Vulkan 计算着色器，Android 与桌面通用）
  src/                  Vulkan 宿主、渲染图、DNG 解析、连拍对齐、参数
  shaders/vkdt/         从 vkdt 导入的 filmsim 着色器（tools/sync_vkdt.py 生成）
  shaders/own/          自己的着色器：RAW 去马赛克、HDR 合并、缩放、模糊、输出编码与 LUT
  desktop/              桌面命令行 filmsim_cli，用来在电脑上测试冲洗
android/                Android 应用（Kotlin + CameraX + JNI）
  app/src/main/cpp/     JNI 桥
  app/src/main/java/org/photoall/film/
    camera/             拍摄界面、取景器（OpenGL ES + 3D LUT）、测光与曝光
    gallery/            相册与查看器
    settings/           参数定义与参数面板
    engine/             引擎的 Kotlin 接口
  app/src/main/assets/  spektrafilm 光谱数据、LUT 数据
tools/                  导入与生成脚本（见下文）
```

## 从源码构建

需要：

- Android SDK（compileSdk 36）、NDK `28.2.13676358`、CMake `3.31.6`（都可以在 SDK Manager 里安装）
- JDK 17

```bash
cd android
./gradlew assembleDebug
```

APK 输出在 `android/app/build/outputs/apk/debug/app-debug.apk`。着色器在构建时用 NDK 自带的 `glslc` 编译，不需要另装 Vulkan SDK。

胶片数据和 LUT 已经放在仓库里，直接构建即可。只有更新上游数据时才需要下面的脚本：

| 脚本 | 作用 |
| --- | --- |
| `tools/sync_vkdt.py [vkdt 路径]` | 从 vkdt 导入 filmsim 着色器（加上移动端补丁：只写图像显式声明 rgba16f）、白平衡表和 spektrafilm 数据。默认读 `third_party/vkdt`（测试用的是 938adb0） |
| `tools/convert_clut.py [clut 路径]` | 把 [NatronGitHub/clut](https://github.com/NatronGitHub/clut) 的 HaldCLUT 转成 33³ RGB8 资源和 manifest。默认读 `third_party/clut`（af7b50d） |
| `tools/make_icon.py [预览.html]` | 生成应用图标（自适应图标的三个矢量图层），可以顺便输出一个预览页 |
| `tools/convert_digicam.py` | 把 Marcs Digicam Emulator 的相机 LUT 转成取景器用的 33³ sRGB 版 |
| `tools/convert_editorhub.py` | 把 Editor Hub 的电影 / 调色 LUT 转成 33³ |
| `tools/convert_dazzretro.py` | 把 dazz-retro-camera 的复古相机风格转成 33³ |

### 桌面测试工具

`engine/desktop/filmsim_cli` 在电脑上用同一个引擎冲洗图片（PPM / DNG），方便对比参数。Windows 上需要在 MSVC 环境（`vcvars64.bat`）里构建：

```bash
cmake -S engine -B build/desktop -G Ninja -DFILMENGINE_NDK=<NDK 路径>
cmake --build build/desktop
build/desktop/filmsim_cli --filmsim android/app/src/main/assets/filmsim/filmsim.lut \
    --spectra android/app/src/main/assets/filmsim/spectra-em.lut \
    --in in.ppm --out out.ppm --set film=4 --set "stage print=0"
```

`--list` 列出胶片和相纸编号，`--set` 接受 vkdt filmsim 的参数名，以及 `stage film` / `stage print`。

## 第三方代码与数据

> **合规核查说明（无 GPLv3 代码编入）**：本项目编译进 APK 的所有 `vkdt` filmsim 与 RAW 降噪着色器/头文件均采用 **BSD 2-Clause** 许可（见 `engine/shaders/vkdt/LICENCE.bsd2`，同目录的 `LICENCE.gpl3` 仅为上游随附的未使用文件，不参与构建）；相机 RAW 解包 `LibRaw 0.23` 按 **CDDL 1.0** 使用；完整第三方声明同步打包在 `NOTICE.md` 与 `android/app/src/main/assets/NOTICE.md`。

| 内容 | 来源 | 许可 |
| --- | --- | --- |
| filmsim 着色器、白平衡表 | [vkdt](https://github.com/hanatos/vkdt)，hanatos | BSD 2-Clause，见 `engine/shaders/vkdt/LICENCE.bsd2`（本项目取用的文件均为 BSD；同目录的 `LICENCE.gpl3` 是 vkdt 上游随附的，不适用于这些文件） |
| RAW 降噪着色器（`engine/shaders/denoise/`） | 改写自 vkdt 的 denoise 模块，hanatos | BSD 2-Clause，改动见该目录的 `README.md` |
| 胶片 / 相纸光谱数据（`assets/filmsim/filmsim.lut`） | [spektrafilm](https://github.com/andreavolpato/spektrafilm)，Andrea Volpato | CC BY-SA 4.0（经 vkdt 打包，未修改） |
| 光谱上采样表（`assets/filmsim/spectra-em.lut`） | 用 vkdt 的 mkspectra 生成 | 同 vkdt |
| JPEG XL 解码（DNG 1.7 的 JPEG XL 压缩，如三星 Expert RAW；构建时取 `third_party/libjxl`） | [libjxl](https://github.com/libjxl/libjxl) 0.11.1 及其依赖 Highway、Brotli、skcms | libjxl BSD-3-Clause；Highway Apache-2.0 / BSD-3；Brotli MIT；skcms BSD-3。只编入解码器 |
| 相机 RAW 解包（`engine/libraw/`：NEF、CR2/CR3、ARW、RAF、ORF、RW2 等非 DNG 格式） | [LibRaw](https://www.libraw.org) 0.23，LibRaw LLC（含 Dave Coffin 的 dcraw 代码） | 按 CDDL 1.0 使用（LibRaw 为 LGPL 2.1 / CDDL 1.0 双许可），文件原样未改，由 `tools/sync_libraw.py` 导入，见 `engine/libraw/README.md`、`LICENSE.CDDL`。只用到解包，去马赛克和之后的步骤都是本引擎自己的；DNG 不经过它 |
| 创意 LUT（`assets/luts/`） | [NatronGitHub/clut](https://github.com/NatronGitHub/clut)，Pat David、Juan Melara、Marc Roovers 等 | CC BY-SA 4.0，已从 HaldCLUT 8 级转换为 33³，见 `assets/luts/CREDITS.md` |
| CCD 数码相机（`assets/luts/digicam/`、`cpp/digicam.cpp`、`engine/Digicam.kt`） | [Marcs Digicam Emulator](https://github.com/marc-gronenberg/marcs-digicam-emulator)，Marc Gronenberg | MIT。原版 37³ 相机 LUT 随附；取景器用的 33³ sRGB 版由 `tools/convert_digicam.py` 转换；成片的噪点、溢出、紫边、降噪、锐化移植自其滤镜源码，见该目录的 `LICENSE` |
| 电影 / 调色 LUT（`assets/luts/editorhub/`） | [Editor Hub](https://editor-hub.com/assets/luts) 原创、电影风格与 FreshLUTs 社区精选 | CC0，由 `tools/convert_editorhub.py` 转换为 33³ |
| 复古相机 LUT（`assets/luts/retro/`） | [ganjmeng/dazz-retro-camera](https://github.com/ganjmeng/dazz-retro-camera) 的 CCD、胶片机、拍立得、黑白相机风格 | MIT，由 `tools/convert_dazzretro.py` 转换为 33³ |
| 3D 渲染（`assets/cartridge3d/three.min.js`） | [three.js](https://github.com/mrdoob/three.js) r155 | MIT，见 `assets/cartridge3d/THREE-LICENSE.txt`；暗盒与相纸盒的模型是本项目自己按实物尺寸建的 |
| 相机后盖场景的相机模型（`assets/cartridge3d/camera01.js`、`camera01/`） | [Poly Haven](https://polyhaven.com/a/Camera_01) 的 Camera_01，Rajil Jose Macatangay | CC0，见 `camera01/LICENSE.txt`；为后盖开合做了切分与转换 |
| 片边字体（`assets/fonts/edge/`） | TeX Gyre Heros（GUST）、DejaVu Sans Mono | GUST Font License、DejaVu 字体许可，见该目录的许可文件 |

胶片、相纸和 LUT 名称里出现的商标属于各自的所有者，只用来说明模拟的是哪种胶片，本项目与这些公司没有关联。

本项目自己的代码与内容以 [CC BY-NC 4.0](LICENSE)（署名—非商业性使用 4.0 国际）发布：可以使用、修改和分享，但须署名 YZH2006517 并注明出处，**未经作者书面许可不得用于任何商业用途**。上表中各第三方部分保留各自的许可（其中 CC BY-SA 4.0 的数据与 LUT 仍按 CC BY-SA 4.0）。

0.2.2 及更早的版本（至提交 800c692）以 GPL-3.0 发布，那些版本仍按 GPL-3.0 有效。
