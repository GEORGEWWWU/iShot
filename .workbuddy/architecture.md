# 架构与技术决策 (iShot)

## 目标设备与系统
- 主力适配设备：OPPO Find X9（ColorOS 17，USB 调试设备 ID：`3B16A9012DQ00000`）

## 核心原则（不可妥协）
1. **原生最高分辨率直出**：直接调用 Camera2 硬件暴露的最高 JPEG 分辨率（优先探测并支持 `MAXIMUM_RESOLUTION` 全像素模式）。
2. **拍摄参数真直通系统摄像头**：ISO、快门、曝光补偿、对焦距离、物理镜头切换全部通过 `CaptureRequest` 直通硬件，非算法模拟或后期伪造。
3. **直存系统相册**：使用 Android MediaStore API 写入 `DCIM/iShot`，无需手动选目录，无需申请宽泛存储权限。
4. **真实 EXIF 元数据**：从 `TotalCaptureResult` 读取实际曝光时间、ISO、光圈、真实物理焦距、活跃物理镜头 ID 及拍摄时间，并在 LUT/相框合成后使用 `ExifInterface` 完整写回。

## 版本号规范
- 基准版本号为 `1.0.0`，以后每一次迭代更新严格按 `+0.0.1` 小版本步进（`1.0.1`、`1.0.2`……）。

## 技术栈
- **语言**：Kotlin
- **UI**：Jetpack Compose
- **相机引擎**：Android Camera2 API
- **渲染管线**：OpenGL ES 3.0（GLSL `sampler3D` 实时 3D LUT + EGL 离屏渲染）
- **音频与触感**：`SoundPool` + `VibrationEffect`
- **构建环境**：最小化便携配置 `I:\AndroidMinimal`（OpenJDK 17 + cmdline-tools + platform-tools + android-35 + build-tools 35.0.0），Gradle Wrapper 项目内托管，不安装 Android Studio。
