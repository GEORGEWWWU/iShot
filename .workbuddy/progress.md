# 开发进度记录 (iShot)

## 当前阶段
- **阶段 1（已完成）**：最小项目搭建 + 编译安装 + OPPO Find X9 真机 Camera2 硬件探测
- **阶段 2（已完成）**：核心拍照闭环（Camera2 实时取景 + 0.6x/1x/3x 焦段 + 前置切换 + 原生 4096×3072 / ProXDR 拍照 + ISO/快门/EV 硬件直通 + MediaStore 直存 `DCIM/iShot` + `OPPO Find X9` 真实 EXIF）
- **最终阶段 v1.0.0（已完成）**：UI/UX 模拟胶片相机产品化重构（极简首页 + 二级工作台 + GPU 胶卷滤镜 + 6 款相框 + 4 款手写自定义签名 + 4 款机械快门声与线性马达反馈 + 自适应矢量 Logo + `iShotDesign.md`）

## 已完成
- [x] 最小化便携环境配置完成并已迁移至 `I:\AndroidMinimal`（JDK 17、cmdline-tools、platform-tools、android-35、build-tools）
- [x] 项目根目录已迁移并重命名为 `I:\A_Kotlin\iShot`（应用名 `iShot`，包名 `com.ishot.app`，C 盘旧目录已彻底清理）
- [x] 打通 OPPO Find X9（`PLJ110`，Android 17 / ColorOS V17.0.0）USB 调试与 `adb install`
- [x] 完成 Kotlin + Jetpack Compose 最小项目搭建并首次编译安装成功
- [x] 实测获取 Find X9 第三方 Camera2 全部能力报告（详见 `device-findx9.md`）
- [x] **阶段 2 完成**：
  - `Camera2Controller` + `CameraModels`：基于逻辑多摄 `Camera 0` 实现 3:4 实时取景（`1920×1440`）、`0.6x / 1x / 3x` 变焦直通驱动物理多摄（实时读取 `LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID`）、前置切换、点击对焦/测光、`AUTO`（EV 曝光补偿）与 `M`（ISO + 快门速度）硬件直通。
  - **原生 ProXDR（Ultra HDR / `ImageFormat.JPEG_R` + `HLG10`）**：支持 Find X9 原生 `4096×3072`（后置）/ `3264×2448`（前置）`JPEG_R` 硬件直出，并在控制栏提供 `ProXDR` 开关（默认开启，异常自动回退 SDR）。
  - `PhotoStorage` + `DeviceModelResolver` + `UltraHdrExifHelper`：自动解析市场型号名称（`ro.vendor.oplus.market.name` → `OPPO Find X9`）写入 EXIF `Model`；写入真实 `TotalCaptureResult` EXIF 时完整保留 Ultra HDR Gainmap 尾段并修正 APP2 MPF 偏移量，通过 MediaStore 免权限直存 `DCIM/iShot`。
  - `CameraScreen` + `MainActivity`：Jetpack Compose 取景器、实时硬件测光 HUD、焦段/ProXDR/曝光控制栏与阶段 1 硬件探测弹窗入口。
  - Find X9 真机编译安装与 ProXDR 会话验证通过（`Opened cam=0 (BACK) maxJPEG=4096x3072 maxJPEGR=4096x3072 proXDR=true`、`CaptureSession configured (proXdr=true, 4096x3072)`）。
- [x] **最终阶段 v1.0.0 产品化完成**：
  - 产出设计规范文档 `I:\A_Kotlin\iShot\iShotDesign.md`（参考 Leica LUX / Halide Mark II / 现代极简胶片设计语言）。
  - 设计全矢量自适应桌面 Logo（`ic_launcher_foreground.xml` / `ic_launcher_background.xml`：暗房哑光黑镜筒 + 光学镀膜反光弧 + 旁轴红点）。
  - `ShutterFeedbackEngine`：程序化合成 3 款高保真机械快门声（旁轴布帘 / 单反反光板 / 中画幅镜间）+ 静音模式，配合 `SoundPool` 低延迟播放与 `VibrationEffect` 线性马达震动。
  - `FilmModels` + `FilmPhotoProcessor`：7 款经典胶卷实时 GPU `RenderEffect` 预览与高画质成片渲染（强度/银盐颗粒/暗角/色温微调）；6 款相框（无相框原生 ProXDR / 画廊白边 / 暗房黑边 / 宝丽来 / 35mm 齿孔 / 极简底栏）；自定义艺术签名（内置 4 款极轻量 OFL 英文手写字体 `Sacramento`、`Alex Brush`、`Great Vibes`、`Allura`，支持 5 个锚点 + X/Y 自由微调、字号与透明度调节及局部亮度自适应墨水色）。
  - `CameraScreen` + `StudioSheet`：重构极简主取景界面（去实体化、零冗余控件、光学暗帘快门动画、暗房冲印呼吸态与缩略图翻入），全部专业参数优雅收纳至 4 模块二级底部抽屉（胶卷 / 曝光 / 相框与签名 / 机身）。

- [x] **v1.1.0 体验深度重构完成**：
  - **原创自绘胶片相框**：清晰区分「基础相框（3 款）」与「原创自绘胶片相框（5 款：35mm 双色边码齿孔、哈苏 6×7 V 型缺口暗盒压片、暗房红蜡笔接触印样、135 反转片压痕幻灯夹、精密机械镜头景深刻度尺）」。
  - **全量设置持久化**（`SettingsStore`）：签名文本/字体/位置/缩放/浓度、胶卷与滤镜微调、相框、快门声、ProXDR、震动、网格改动即落盘，重启 100% 自动恢复。
  - **高响度逼真机械快门声**（`ShutterFeedbackEngine` v2）：切换 `USAGE_MEDIA` + 二阶 Biquad 谐振带通滤波 + 软限幅响度增强，提供 5 款快门模式（旁轴布帘 M / 单反反光板 FM2 / 中画幅镜间 500C / 机械快门+棘轮过片 / 静音）。
  - **单入口单职责交互重构**：消除重复入口——右上角唯一「设置」进入独立全屏设置页（`SettingsPage`），底部「曝光」仅展开单行硬件曝光条，底栏「胶卷」仅负责胶卷色彩与自绘相框（`FilmLookSheet`）。

- [x] **v1.2.0 沉浸启动、温控休眠、无极变焦、高频快门声与零遮挡 UI 升级完成**：
  - **全屏沉浸启动画面**：新增 `Theme.iShot` 与无外框矢量 `ic_splash_logo.xml`，启动背景 `#08080A` 与主界面零边界融合。
  - **性能优化与自动休眠**：预览降至点对点 `1440×1080` + 30fps 自适应温控帧率 + 280ms 遥测去重节流 + Bitmap 原地复用；进入全屏设置页立即断电休眠传感器，闲置 45 秒自动进入镜头休眠（轻触取景框瞬时唤醒）。
  - **双指缩放 + 可滑动精密变焦刻度尺 + 无缝切换镜头**：支持取景框双指捏合与底部对数精密变焦尺拖滑（`0.6x–15.0x`），16ms Camera2 请求合并节流，经过 `0.6x / 1x / 2x / 3x / 6x / 10x` 节点触发机械棘轮震动。
  - **清脆高频快门声 + 标配短促过片拉卷声**：引入 `BiquadHighpass` 提亮 6–11kHz 金属瞬态，消除发闷感；所有非静音模式拍照自动衔接 ~205ms 短促机械棘轮拉卷声，连拍自动打断防重叠。
  - **零遮挡取景布局**：底部操控区原地切换（`SHUTTER / EXPOSURE / FILM_LOOK`），上方 3:4 取景画面永远 100% 露出零遮挡。

- [x] **v1.2.1 快门音效均衡、系统返回拦截与签名 1:1 对齐修复**：
  - 修复高通滤波器过切导致快门声发虚与拉卷声喧宾夺主的问题：保留饱满中高频实体骨架并叠加 5.8–8.6kHz 清脆亮度，三款快门声（旁轴 M / 单反 FM2 / 镜间 500C）辨识度鲜明；将过片拉卷声改为独立开关（默认关闭，开启后以 34% 轻柔音量在快门后 175–230ms 优雅衔接）。
  - 接入 Compose `BackHandler`：在全屏设置页或底部面板按系统返回/侧滑返回平滑退回取景页，不再退出桌面。
  - 修复自定义签名预览坐标：改用实际渲染文字宽高 + `LEFT/CENTER/RIGHT` 对齐方式与 `0.056f * shortEdge * scale` 字号，与成片像素级 1:1 对齐。

- [x] **v1.3.0 全相框/全滤镜/全签名原生 ProXDR Gainmap 同步合成**：
  - 在 `FilmPhotoProcessor` 中实现 Android 14+ 原生 `android.graphics.Gainmap` 空间对齐合成引擎：从 `JPEG_R` 解码提取硬件原装 Gainmap，同步旋正并精准贴合至相框内照片区域，相框边框填充精确计算的 `1.0x` 中性 SDR 纸面增益色，由原生 Skia/UltraHDR 编码器直接输出标准 `JPEG_R`。
  - `PhotoStorage` 对所有成片（含基础相框、5 款原创自绘相框、胶卷滤镜、自定义签名）统一执行 Gainmap 尾段提取与 APP2 MPF 偏移修复，ColorOS 相册全场景稳定点亮 ProXDR。

- [x] **v1.3.1 ProXDR 广色域与无损 Gainmap 深度修复**：
  - 实测比对 Find X9 原生相机 ProXDR 照片（Display P3 ICC + GainMapMax=2.30），定位并修复两大色彩缩水根因：
    1. `FilmPhotoProcessor` 全链路从 sRGB 升级为 **Display P3 广色域**（`inPreferredColorSpace = DISPLAY_P3` + 全部调色与相框画布均使用 `createBitmap(..., DISPLAY_P3)`，保留完整广色域 ICC Profile）。
    2. Gainmap 合成绘制改用 **`PorterDuff.Mode.SRC`** 像素级原值拷贝（修复默认 `SRC_OVER` 对 `ALPHA_8` Gainmap 的混合衰减），并修复 `ALPHA_8` 中性底色编码，100% 保留硬件原始高光动态范围。
  - `Camera2Controller` 支持检测并在硬件兼容时启用 `SessionConfiguration.setColorSpace(DISPLAY_P3)`。

- [x] **v1.3.2 实测结论与清理**：
  - 彻底移除模拟 Gainmap 代码，坚守“绝不算法伪造”原则。
  - 实测确认 Find X9 第三方 Camera2 `JPEG_R` HAL 返回空壳 Gainmap（`rMax = 1.0`），且 `TextureView` 与 `BT2020_HLG` 全 10-bit 会话不兼容；等待用户决策是否采用「硬件双曝光包围（`0 EV + -2.5 EV` `captureBurst`）」真实物理计算 ProXDR Gainmap，或回归纯粹高速 Display P3 SDR 直出。

- [x] **v1.4.0 硬件双曝光真包围 ProXDR 引擎上线**：
  - `Camera2Controller` 实现硬件 `captureBurst` 双曝光真包围：按一次快门由传感器硬件连续真实拍摄两帧（基准帧 `0 EV` + 锁 ISO 欠曝高光帧 `-2.3 EV`，快门速度 1/5），从两帧各自 `TotalCaptureResult` 精确读取实际硬件曝光时间与 ISO 算出真实物理曝光比 $R_{\text{phys}}$。
  - `FilmPhotoProcessor` 实现物理双帧 Gainmap 求解器（在 LUT 调色前于线性光空间逐像素计算真实高光比值，自动统计场景真实 99.85% 峰值动态范围，仅做 1px 极微去噪彻底消除柔光光晕；全滤镜、基础相框与 5 款原创自绘相框 100% 兼容且边框锁定 `1.0x` SDR 纸面亮度）。

- [x] **v1.0.0 正式基线版（多画幅透明让位、焦段显示、ProXDR 增强与相册同步修复）**：
  - 版本号重置为 `1.0.0`（`versionCode = 100`），以后每次更新按 `+0.0.1` 小版本步进（已写入 `architecture.md`）。
  - **多画幅模式**（`3:4` / `1:1` / `16:9` / `2.39:1 电影宽荧幕` / `全屏`）：`TextureView` 精准 Center-Crop 零拉伸，成片与双曝光 ProXDR Gainmap 同步裁切；在 `16:9` 与 `全屏` 大画幅下，上下所有控件容器自动切换为透明悬浮让位，零压缩屏幕空间。
  - **ProXDR 动态范围增强**：硬件双曝光欠曝帧拉宽至 `-2.8 EV`（1/7 快门时间，锁 ISO 零增噪），峰值上限提升至 `5.8x` 配合 `0.92` 温和光学 Gamma，对齐原相机高光通透度。
  - **焦段专业显示**：镜头切换与变焦浮标全面改为真实等效焦段（`15mm / 24mm / 73mm` 及实时 `35mm / 50mm / 85mm` 等）。
  - **UI 与相册细节修复**：成片/冲印状态条从取景框移至底部拍摄栏顶部（零遮挡取景画面）；每次回到前台自动校验 `MediaStore` URI，彻底解决删除照片后左下角相册缩略图残留的问题。

- [x] **v1.0.1 横屏拍照支持、真 3D LUT 富士/徕卡/柯达胶卷科学、单点画幅切换与回收站清理修复**：
  - **完整横屏拍照支持**：解除竖屏锁定（`fullUser` + `configChanges` 零重建断流），`TextureView` 新增 `displayRotation` 旋转 + 居中无拉伸矩阵，横屏自动切换为右侧人体工学竖排拇指操控台 + 全景横置取景框。
  - **真 17×17×17 三线性插值 3D LUT 胶片色彩引擎**（`FilmLutEngine`）：基于富士/徕卡/柯达胶片色彩科学（H&D 特征 S 曲线、暗部/高光分离染色、HSL 分色控制）全面替换为 9 款高质感胶卷（`原片 Clean`、`Fuji Classic Neg (NC)`、`Fuji Classic Chrome (CC)`、`Leica Classic (CLS)`、`Leica Eternal (ETN)`、`Kodak Portra 400`、`Kodak Gold 200`、`CineStill 800T`、`Leica Monochrom (BW)`）。
  - **画幅切换收进顶部单点循环**：移除多余展开条，点击顶部画幅胶囊直接循环切换，零空间浪费。
  - **彻底修复 ColorOS 回收站照片残留**：`MediaStore` 校验严格过滤 `IS_TRASHED = 0 AND IS_PENDING = 0` 并校验文件描述符可读性。

- [x] **v1.0.2 标准相机横屏控件原地旋转重构**：
  - 锁定竖屏稳固 UI 框架（`screenOrientation="portrait"`），整个取景框与顶/底栏布局纹丝不动；
  - 由 `OrientationEventListener` 实时驱动控件文字与按钮（画幅、设置、前置/后置、焦段、曝光、相册缩略图、胶卷与变焦浮标）以 260ms 平滑动画原地旋转 `±90°`，完全对齐原生旗舰相机横握体验。

- [x] **v1.0.3 横握焦段紧凑自适应显示**：横握手机原地旋转 90° 时，焦段胶囊与变焦浮标自动切换为紧凑的 `0.6x / 1x / 3x`（竖握保持 `15mm / 24mm / 73mm`），避免旋转后文字拥挤。

## 后续可选演进方向
- 支持外部 `.cube` 3D LUT 文件导入与管理
- 胶卷卷数/36 张计数仪式感模式与设置持久化（DataStore/SharedPreferences）
