# iShot

> 适用于 **OPPO Find X9 (ColorOS)** 的新极简模拟胶片相机 —— 原生 Camera2 硬件直通、原生 **ProXDR (Ultra HDR)**、实时胶片色彩、原创自绘胶片相框、高响度机械快门声与自定义艺术手写签名。

---

## 核心特性

- **原生最高分辨率 + 硬件参数真直通（Camera2）**
  - 基于后置逻辑多摄 `Camera 0` 无缝切换 `0.6x (15mm)` / `1x (24mm)` / `3x (73mm)` 三颗物理镜头（及前置 `21mm`）。
  - 后置原生 `4096×3072`、前置 `3264×2448` 高画质直出。
  - `AUTO` 曝光补偿（EV）与 `M` 手动模式（ISO / 快门速度）全部直通传感器硬件。
- **原生 ProXDR（Ultra HDR / `ImageFormat.JPEG_R` + `HLG10`）**
  - 调用硬件 `JPEG_R` + `HLG10` 通道直出带 Gainmap 的高动态照片。
  - 自研 `UltraHdrExifHelper`，在写入真实 EXIF 后无损保留尾部 Gainmap 并精确同步 APP2 MPF 偏移量，ColorOS 相册正常点亮 ProXDR。
- **真实 EXIF 与市场机型识别**
  - 自动解析系统市场名称（如 `OPPO Find X9` 而非入网代号 `PLJ110`），从 `TotalCaptureResult` 读取实际光圈、快门、ISO、真实物理焦距与活跃物理镜头 ID 完整写入 EXIF。
  - 通过 Android MediaStore 免权限直存至 `DCIM/iShot`。
- **新极简胶片 UI/UX（详见 [iShotDesign.md](iShotDesign.md)）**
  - 首页极简克制，单入口单职责：顶部唯一「设置」独立页、底部「曝光」单行浮动条、底栏「胶卷」创作抽屉。
  - **7 款实时胶片预设**：`原片 Clean`、`Portra 400`、`Gold 200`、`Classic Chrome`、`Superia 400`、`CineStill 800T`、`Ilford HP5`，支持 GPU 实时预览与强度/银盐颗粒/镜头暗角/色温微调。
  - **5 款原创自绘胶片相框**（35mm 双色边码齿孔、哈苏 6×7 V 型缺口暗盒压片、暗房红蜡笔接触印样、135 反转片压痕幻灯夹、精密机械镜头景深刻度尺）+ **3 款基础相框**。
  - **5 款高响度机械快门声**：旁轴布帘 · M、单反反光板 · FM2、中画幅镜间 · 500C、机械快门 + 棘轮过片、静音，配合 `SoundPool` 与线性马达触感反馈。
  - **自定义艺术手写签名**：内置 4 款轻量化 OFL 英文手写字体（`Sacramento`、`Alex Brush`、`Great Vibes`、`Allura`），支持自定义位置、X/Y 微调、字号/透明度调节与局部亮度自适应墨水色。
  - **全量设置项自动持久化记忆**。

---

## 技术栈

- **语言**：Kotlin
- **UI**：Jetpack Compose (Material 3)
- **相机引擎**：Android Camera2 API (`ImageFormat.JPEG_R` / `DynamicRangeProfiles.HLG10`)
- **音频与触感**：`SoundPool` + Biquad 声学建模 + `VibrationEffect`
- **最低系统要求**：Android 10 (API 29) 及以上；原生 ProXDR 需 Android 14 (API 34) 及硬件支持

---

## 构建方式

1. 在项目根目录配置 `local.properties` 指向本地 Android SDK：
   ```properties
   sdk.dir=YOUR_ANDROID_SDK_PATH
   ```
2. 使用 Gradle Wrapper 编译 Debug APK：
   ```bash
   ./gradlew assembleDebug
   ```
