package com.ishot.app.render

import android.graphics.ColorMatrix
import com.ishot.app.audio.ShutterSoundStyle

enum class FilmPreset(
    val shortName: String,
    val displayName: String,
    val tagLine: String,
    val accentHex: Long
) {
    CLEAN("RAW", "原片 Clean", "忠实还原原生质感", 0xFFE6E1D6),
    FUJI_CLASSIC_NEG("NC", "Fuji Classic Neg", "青绿暗部 · 暖调负片", 0xFF5FA69B),
    FUJI_CLASSIC_CHROME("CC", "Fuji Classic Chrome", "纪实低饱 · 沉稳正片", 0xFF7FA3B0),
    LEICA_CLASSIC("CLS", "Leica Classic", "德味暖灰 · 经典负片", 0xFFD99A6C),
    LEICA_ETERNAL("ETN", "Leica Eternal", "深邃高反差 · 电影德味", 0xFFC76B78),
    KODAK_PORTRA_400("P400", "Kodak Portra 400", "柔润粉彩 · 人像金标", 0xFFE5A96D),
    KODAK_GOLD_200("G200", "Kodak Gold 200", "怀旧金黄 · 日光负片", 0xFFE6B44C),
    CINESTILL_800T("800T", "CineStill 800T", "钨丝冷青 · 霓虹夜拍", 0xFF6C96C9),
    LEICA_MONOCHROM("BW", "Leica Monochrom", "银盐高反差 · 全色黑白", 0xFFB8B8BE)
}

data class FilmFilterParams(
    val preset: FilmPreset = FilmPreset.FUJI_CLASSIC_NEG,
    val intensity: Float = 0.90f,
    val grain: Float = 0.20f,
    val vignette: Float = 0.22f,
    val warmth: Float = 0.0f // -1.0 (cool) to +1.0 (warm)
) {
    val isIdentity: Boolean
        get() = preset == FilmPreset.CLEAN &&
            grain <= 0.01f &&
            vignette <= 0.01f &&
            kotlin.math.abs(warmth) <= 0.01f
}

enum class FrameCategory(val label: String) {
    BASIC("基础"),
    ARTISAN("原创自绘")
}

enum class FrameStyle(
    val displayName: String,
    val subtitle: String,
    val category: FrameCategory
) {
    NONE("无相框", "纯片全画幅", FrameCategory.BASIC),
    GALLERY_WHITE("极简白边", "基础留白", FrameCategory.BASIC),
    DARKROOM_BLACK("暗房黑边", "基础暗框", FrameCategory.BASIC),
    FILM_35MM("35mm 齿孔", "自绘齿孔与双色边码", FrameCategory.ARTISAN),
    MEDIUM_FORMAT_67("6×7 暗盒压片", "自绘 V 型缺口压片框", FrameCategory.ARTISAN),
    CONTACT_SHEET("暗房印样", "自绘选片蜡笔角标", FrameCategory.ARTISAN),
    REVERSAL_SLIDE("反转片幻灯夹", "自绘压痕纸夹与印章", FrameCategory.ARTISAN),
    OPTICAL_SCALE("镜头景深标尺", "自绘机械对焦刻度尺", FrameCategory.ARTISAN)
}

enum class SignatureFont(val displayName: String, val assetPath: String) {
    SACRAMENTO("Sacramento", "fonts/Sacramento-Regular.ttf"),
    ALEX_BRUSH("Alex Brush", "fonts/AlexBrush-Regular.ttf"),
    GREAT_VIBES("Great Vibes", "fonts/GreatVibes-Regular.ttf"),
    ALLURA("Allura", "fonts/Allura-Regular.ttf")
}

enum class SignatureAnchor(val displayName: String, val baseX: Float, val baseY: Float) {
    BOTTOM_RIGHT("右下", 0.84f, 0.90f),
    BOTTOM_CENTER("底部居中", 0.50f, 0.92f),
    BOTTOM_LEFT("左下", 0.16f, 0.90f),
    TOP_LEFT("左上", 0.16f, 0.09f),
    TOP_RIGHT("右上", 0.84f, 0.09f)
}

data class SignatureConfig(
    val enabled: Boolean = false,
    val text: String = "Shot on iShot",
    val font: SignatureFont = SignatureFont.SACRAMENTO,
    val anchor: SignatureAnchor = SignatureAnchor.BOTTOM_RIGHT,
    val offsetX: Float = 0f, // -0.35f .. +0.35f fine tuning
    val offsetY: Float = 0f, // -0.35f .. +0.35f fine tuning
    val scale: Float = 1.0f, // 0.6f .. 1.8f
    val alpha: Float = 0.88f // 0.35f .. 1.0f
)

enum class AspectRatioMode(
    val shortLabel: String,
    val displayName: String,
    /** Target width/height ratio in portrait viewfinder; null means full-screen fill */
    val portraitRatio: Float?,
    /** True when the viewfinder expands into top/bottom chrome and controls should go transparent */
    val isExpanded: Boolean
) {
    RATIO_3_4("3:4", "3:4 标准", 3f / 4f, false),
    RATIO_1_1("1:1", "1:1 方画幅", 1f, false),
    RATIO_16_9("16:9", "16:9 宽幅", 9f / 16f, true),
    RATIO_FULL("全屏", "全屏沉浸", null, true),
    RATIO_CINEMA("2.39:1", "电影宽荧幕", 2.39f, false)
}

data class StudioConfig(
    val filter: FilmFilterParams = FilmFilterParams(),
    val frame: FrameStyle = FrameStyle.NONE,
    val aspectRatio: AspectRatioMode = AspectRatioMode.RATIO_3_4,
    val signature: SignatureConfig = SignatureConfig(),
    val shutterSound: ShutterSoundStyle = ShutterSoundStyle.LEICA_M,
    val filmWindSoundEnabled: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val showGrid: Boolean = false
)

object FilmColorScience {

    /**
     * Real-time GPU RenderEffect preview matrix calibrated to each 3D LUT film stock.
     */
    fun buildColorMatrix(params: FilmFilterParams): ColorMatrix {
        return FilmLutEngine.buildPreviewColorMatrix(params)
    }
}
