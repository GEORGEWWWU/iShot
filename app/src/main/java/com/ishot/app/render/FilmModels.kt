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
    PORTRA_400("P400", "Portra 400", "柔和暖肤 · 经典人像", 0xFFE5A96D),
    GOLD_200("G200", "Gold 200", "复古金黄 · 温暖日落", 0xFFE6B44C),
    CLASSIC_CHROME("CC", "Classic Chrome", "纪实沉稳 · 克制低饱", 0xFF7FA3B0),
    SUPERIA_400("S400", "Superia 400", "清透青绿 · 日系街拍", 0xFF6FB597),
    CINESTILL_800T("800T", "CineStill 800T", "冷青暗部 · 电影霓虹", 0xFF6C96C9),
    ILFORD_HP5("HP5", "Ilford HP5", "银盐黑白 · 细腻灰阶", 0xFFB0B0B6)
}

data class FilmFilterParams(
    val preset: FilmPreset = FilmPreset.PORTRA_400,
    val intensity: Float = 0.85f,
    val grain: Float = 0.18f,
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
     * Builds a 5x4 ColorMatrix matching the selected film stock, intensity, and warmth.
     * Used identically by both the real-time GPU preview RenderEffect and full-res still capture.
     */
    fun buildColorMatrix(params: FilmFilterParams): ColorMatrix {
        val base = presetMatrix(params.preset)
        val blended = lerpIdentity(base, params.intensity.coerceIn(0f, 1f))
        if (kotlin.math.abs(params.warmth) > 0.01f) {
            val w = params.warmth.coerceIn(-1f, 1f)
            val warmMatrix = ColorMatrix(
                floatArrayOf(
                    1f + w * 0.10f, 0f, 0f, 0f, w * 8f,
                    0f, 1f + w * 0.02f, 0f, 0f, w * 2f,
                    0f, 0f, 1f - w * 0.11f, 0f, -w * 8f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            blended.postConcat(warmMatrix)
        }
        return blended
    }

    private fun presetMatrix(preset: FilmPreset): ColorMatrix {
        return when (preset) {
            FilmPreset.CLEAN -> ColorMatrix()

            // Kodak Portra 400: warm golden-peach highlights, gentle contrast, soft lifted blacks
            FilmPreset.PORTRA_400 -> ColorMatrix(
                floatArrayOf(
                    1.06f, 0.04f, -0.02f, 0f, 6f,
                    0.02f, 1.03f, 0.00f, 0f, 3f,
                    -0.02f, 0.02f, 0.92f, 0f, 7f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            // Kodak Gold 200: nostalgic warm golden cast, rich reds/yellows, nostalgic shadows
            FilmPreset.GOLD_200 -> ColorMatrix(
                floatArrayOf(
                    1.12f, 0.06f, -0.04f, 0f, 8f,
                    0.02f, 1.05f, -0.02f, 0f, 4f,
                    -0.05f, 0.01f, 0.84f, 0f, 4f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            // Fuji Classic Chrome: muted documentary tones, slightly cool shadows, crisp contrast
            FilmPreset.CLASSIC_CHROME -> {
                val sat = ColorMatrix().apply { setSaturation(0.76f) }
                val tone = ColorMatrix(
                    floatArrayOf(
                        1.08f, 0.00f, 0.00f, 0f, -8f,
                        0.00f, 1.06f, 0.02f, 0f, -5f,
                        0.00f, 0.03f, 1.02f, 0f, 4f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                sat.postConcat(tone)
                sat
            }

            // Fuji Superia 400: crisp cyan-green shadows, airy Japanese street look
            FilmPreset.SUPERIA_400 -> ColorMatrix(
                floatArrayOf(
                    0.99f, 0.02f, -0.01f, 0f, 2f,
                    0.01f, 1.07f, 0.02f, 0f, 6f,
                    -0.01f, 0.04f, 1.04f, 0f, 5f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            // CineStill 800T: tungsten-balanced teal shadows with warm cinematic highlights
            FilmPreset.CINESTILL_800T -> ColorMatrix(
                floatArrayOf(
                    1.04f, 0.02f, -0.06f, 0f, -4f,
                    0.00f, 1.04f, 0.04f, 0f, 4f,
                    0.02f, 0.08f, 1.14f, 0f, 10f,
                    0f, 0f, 0f, 1f, 0f
                )
            )

            // Ilford HP5 Plus: classic high-latitude monochrome with subtle silver contrast
            FilmPreset.ILFORD_HP5 -> {
                val bw = ColorMatrix().apply { setSaturation(0f) }
                val contrast = ColorMatrix(
                    floatArrayOf(
                        1.14f, 0f, 0f, 0f, -10f,
                        0f, 1.14f, 0f, 0f, -10f,
                        0f, 0f, 1.14f, 0f, -10f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                bw.postConcat(contrast)
                bw
            }
        }
    }

    private fun lerpIdentity(target: ColorMatrix, t: Float): ColorMatrix {
        val id = floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
        val src = target.array
        val out = FloatArray(20) { idx ->
            id[idx] + (src[idx] - id[idx]) * t
        }
        return ColorMatrix(out)
    }
}
