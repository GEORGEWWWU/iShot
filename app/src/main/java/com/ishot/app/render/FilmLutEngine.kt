package com.ishot.app.render

import android.graphics.Bitmap
import android.graphics.ColorMatrix
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * True 17x17x17 trilinear 3D LUT film color science engine.
 * Models authentic film emulation traits beyond flat linear ColorMatrices:
 *   1. H&D S-curve (lifted matte blacks, midtone contrast punch, smooth pastel highlight roll-off)
 *   2. Luminance-dependent Split Toning (separate shadow & highlight chemical color casts)
 *   3. Selective HSL hue/saturation shifts (e.g., Fuji Classic Neg teal shadows & deep reds,
 *      Classic Chrome muted magenta, Leica Eternal deep contrast & rich separation)
 */
object FilmLutEngine {

    private const val LUT_SIZE = 17
    private val lutCache = HashMap<FilmPreset, FloatArray>()

    fun apply3DLut(bitmap: Bitmap, params: FilmFilterParams) {
        if (params.preset == FilmPreset.CLEAN && abs(params.warmth) <= 0.01f) return
        val intensity = params.intensity.coerceIn(0f, 1f)
        if (intensity <= 0.01f && abs(params.warmth) <= 0.01f) return

        val lut = getOrBuildLut(params.preset)
        val w = bitmap.width
        val h = bitmap.height
        val row = IntArray(w)

        val warmR = 1f + params.warmth * 0.09f
        val warmG = 1f + params.warmth * 0.015f
        val warmB = 1f - params.warmth * 0.10f
        val hasWarmth = abs(params.warmth) > 0.01f
        val maxIdx = LUT_SIZE - 1
        val scale = maxIdx / 255f
        val s2 = LUT_SIZE * LUT_SIZE

        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val c = row[x]
                val a = c and (0xFF shl 24)
                val rIn = (c ushr 16) and 0xFF
                val gIn = (c ushr 8) and 0xFF
                val bIn = c and 0xFF

                var outR: Float
                var outG: Float
                var outB: Float

                if (params.preset != FilmPreset.CLEAN && intensity > 0.01f) {
                    val rf = rIn * scale
                    val gf = gIn * scale
                    val bf = bIn * scale

                    val r0 = rf.toInt().coerceAtMost(maxIdx - 1)
                    val g0 = gf.toInt().coerceAtMost(maxIdx - 1)
                    val b0 = bf.toInt().coerceAtMost(maxIdx - 1)
                    val dr = rf - r0
                    val dg = gf - g0
                    val db = bf - b0

                    val idx000 = (b0 * s2 + g0 * LUT_SIZE + r0) * 3
                    val idx100 = idx000 + 3
                    val idx010 = idx000 + LUT_SIZE * 3
                    val idx110 = idx010 + 3
                    val idx001 = idx000 + s2 * 3
                    val idx101 = idx001 + 3
                    val idx011 = idx001 + LUT_SIZE * 3
                    val idx111 = idx011 + 3

                    // Trilinear interpolation across the 8 cube corners
                    val c00r = lut[idx000] + (lut[idx100] - lut[idx000]) * dr
                    val c10r = lut[idx010] + (lut[idx110] - lut[idx010]) * dr
                    val c01r = lut[idx001] + (lut[idx101] - lut[idx001]) * dr
                    val c11r = lut[idx011] + (lut[idx111] - lut[idx011]) * dr
                    val lutR = (c00r + (c10r - c00r) * dg) * (1f - db) + (c01r + (c11r - c01r) * dg) * db

                    val c00g = lut[idx000 + 1] + (lut[idx100 + 1] - lut[idx000 + 1]) * dr
                    val c10g = lut[idx010 + 1] + (lut[idx110 + 1] - lut[idx010 + 1]) * dr
                    val c01g = lut[idx001 + 1] + (lut[idx101 + 1] - lut[idx001 + 1]) * dr
                    val c11g = lut[idx011 + 1] + (lut[idx111 + 1] - lut[idx011 + 1]) * dr
                    val lutG = (c00g + (c10g - c00g) * dg) * (1f - db) + (c01g + (c11g - c01g) * dg) * db

                    val c00b = lut[idx000 + 2] + (lut[idx100 + 2] - lut[idx000 + 2]) * dr
                    val c10b = lut[idx010 + 2] + (lut[idx110 + 2] - lut[idx010 + 2]) * dr
                    val c01b = lut[idx001 + 2] + (lut[idx101 + 2] - lut[idx001 + 2]) * dr
                    val c11b = lut[idx011 + 2] + (lut[idx111 + 2] - lut[idx011 + 2]) * dr
                    val lutB = (c00b + (c10b - c00b) * dg) * (1f - db) + (c01b + (c11b - c01b) * dg) * db

                    val srcR = rIn / 255f
                    val srcG = gIn / 255f
                    val srcB = bIn / 255f
                    outR = srcR + (lutR - srcR) * intensity
                    outG = srcG + (lutG - srcG) * intensity
                    outB = srcB + (lutB - srcB) * intensity
                } else {
                    outR = rIn / 255f
                    outG = gIn / 255f
                    outB = bIn / 255f
                }

                if (hasWarmth) {
                    outR *= warmR
                    outG *= warmG
                    outB *= warmB
                }

                val ri = (outR * 255f).roundToInt().coerceIn(0, 255)
                val gi = (outG * 255f).roundToInt().coerceIn(0, 255)
                val bi = (outB * 255f).roundToInt().coerceIn(0, 255)
                row[x] = a or (ri shl 16) or (gi shl 8) or bi
            }
            bitmap.setPixels(row, 0, w, 0, y, w, 1)
        }
    }

    private fun getOrBuildLut(preset: FilmPreset): FloatArray {
        return lutCache.getOrPut(preset) { buildLutTable(preset) }
    }

    private fun buildLutTable(preset: FilmPreset): FloatArray {
        val data = FloatArray(LUT_SIZE * LUT_SIZE * LUT_SIZE * 3)
        val inv = 1f / (LUT_SIZE - 1)
        var ptr = 0
        for (bi in 0 until LUT_SIZE) {
            val b = bi * inv
            for (gi in 0 until LUT_SIZE) {
                val g = gi * inv
                for (ri in 0 until LUT_SIZE) {
                    val r = ri * inv
                    val (nr, ng, nb) = evaluateFilmStock(preset, r, g, b)
                    data[ptr++] = nr.coerceIn(0f, 1f)
                    data[ptr++] = ng.coerceIn(0f, 1f)
                    data[ptr++] = nb.coerceIn(0f, 1f)
                }
            }
        }
        return data
    }

    /**
     * Evaluates authentic film color science for a single RGB triplet [0..1].
     */
    private fun evaluateFilmStock(preset: FilmPreset, r0: Float, g0: Float, b0: Float): Triple<Float, Float, Float> {
        return when (preset) {
            FilmPreset.CLEAN -> Triple(r0, g0, b0)

            // Fujifilm Classic Negative (NC):
            // Steep contrast S-curve, iconic cyan-green shadow shift, warm amber-magenta highlights,
            // deepened rich reds, shifted olive-teal greens.
            FilmPreset.FUJI_CLASSIC_NEG -> {
                var r = filmSCurve(r0, contrast = 1.24f, lift = 0.015f, rolloff = 0.04f)
                var g = filmSCurve(g0, contrast = 1.20f, lift = 0.022f, rolloff = 0.045f)
                var b = filmSCurve(b0, contrast = 1.18f, lift = 0.028f, rolloff = 0.06f)

                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val shadowW = (1f - luma).pow(2.1f)
                val highW = luma.pow(1.9f)

                // Classic Neg signature split tone: teal-green shadows + warm amber-magenta highlights
                r += -0.055f * shadowW + 0.052f * highW
                g += 0.028f * shadowW + 0.008f * highW
                b += 0.036f * shadowW - 0.032f * highW

                // Deepen saturated reds and pull greens slightly toward cool pine-teal
                val redDom = (r - max(g, b)).coerceAtLeast(0f)
                val greenDom = (g - max(r, b)).coerceAtLeast(0f)
                r -= redDom * 0.06f
                g -= redDom * 0.05f
                r -= greenDom * 0.08f
                b += greenDom * 0.05f

                adjustSaturation(r, g, b, 1.06f)
            }

            // Fujifilm Classic Chrome (CC):
            // Editorial documentary restraint: muted saturation, held-back reds & magenta,
            // soft highlight roll-off, cool neutral-cyan shadows.
            FilmPreset.FUJI_CLASSIC_CHROME -> {
                var r = filmSCurve(r0, contrast = 1.12f, lift = 0.012f, rolloff = 0.075f)
                var g = filmSCurve(g0, contrast = 1.10f, lift = 0.018f, rolloff = 0.065f)
                var b = filmSCurve(b0, contrast = 1.08f, lift = 0.026f, rolloff = 0.06f)

                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val shadowW = (1f - luma).pow(2.0f)
                val highW = luma.pow(2.0f)

                // Cool slate-cyan shadows + subtle warm paper highlights
                r += -0.032f * shadowW + 0.024f * highW
                g += 0.008f * shadowW + 0.014f * highW
                b += 0.038f * shadowW - 0.022f * highW

                // Suppress magenta & shift loud reds into restrained documentary rust/amber
                val redDom = (r - max(g, b)).coerceAtLeast(0f)
                g += redDom * 0.06f
                b -= redDom * 0.04f

                adjustSaturation(r, g, b, 0.76f)
            }

            // Leica Classic (CLS):
            // Traditional German color negative aesthetic: organic S-curve, warm lifted blacks,
            // earthy rich midtones, gentle highlights.
            FilmPreset.LEICA_CLASSIC -> {
                var r = filmSCurve(r0, contrast = 1.16f, lift = 0.026f, rolloff = 0.06f)
                var g = filmSCurve(g0, contrast = 1.14f, lift = 0.022f, rolloff = 0.06f)
                var b = filmSCurve(b0, contrast = 1.12f, lift = 0.018f, rolloff = 0.075f)

                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val shadowW = (1f - luma).pow(2.2f)
                val highW = luma.pow(2.0f)

                // Warm amber-charcoal shadows + soft silver-cream highlights
                r += 0.022f * shadowW + 0.032f * highW
                g += 0.010f * shadowW + 0.020f * highW
                b += -0.018f * shadowW - 0.025f * highW

                adjustSaturation(r, g, b, 0.94f)
            }

            // Leica Eternal (ETN):
            // Bold modern cinematic Leica Look: deep anchored blacks, brisk crisp highlights,
            // high dimensional contrast, rich separation with subtle magenta-warm cast.
            FilmPreset.LEICA_ETERNAL -> {
                var r = filmSCurve(r0, contrast = 1.28f, lift = 0.002f, rolloff = 0.025f)
                var g = filmSCurve(g0, contrast = 1.26f, lift = 0.000f, rolloff = 0.03f)
                var b = filmSCurve(b0, contrast = 1.25f, lift = 0.006f, rolloff = 0.03f)

                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val shadowW = (1f - luma).pow(2.4f)
                val highW = luma.pow(1.8f)

                // Deep inky cool-slate shadows + punchy subtle warm-magenta mid/highlights
                r += -0.018f * shadowW + 0.042f * highW
                g += -0.022f * shadowW + 0.005f * highW
                b += 0.024f * shadowW + 0.018f * highW

                adjustSaturation(r, g, b, 1.14f)
            }

            // Kodak Portra 400:
            // Portrait gold standard: pastel highlight roll-off, forgiving warm peachy skin tones,
            // olive-shifted muted greens, subtle cyan shadow neutrality.
            FilmPreset.KODAK_PORTRA_400 -> {
                var r = filmSCurve(r0, contrast = 1.04f, lift = 0.016f, rolloff = 0.095f)
                var g = filmSCurve(g0, contrast = 1.03f, lift = 0.018f, rolloff = 0.095f)
                var b = filmSCurve(b0, contrast = 1.01f, lift = 0.022f, rolloff = 0.11f)

                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val shadowW = (1f - luma).pow(2.2f)
                val highW = luma.pow(1.8f)

                // Slight cool-neutral shadows + warm peachy-gold pastel highlights
                r += -0.012f * shadowW + 0.048f * highW
                g += 0.008f * shadowW + 0.026f * highW
                b += 0.016f * shadowW - 0.036f * highW

                // Shift bright greens subtly toward warm olive-yellow
                val greenDom = (g - max(r, b)).coerceAtLeast(0f)
                r += greenDom * 0.08f
                b -= greenDom * 0.06f

                adjustSaturation(r, g, b, 0.90f)
            }

            // Kodak Gold 200:
            // Nostalgic 90s sunlit negative: punchy golden-yellow highlights, warm brown shadows,
            // vibrant reds/yellows, cyan-shifted blue skies.
            FilmPreset.KODAK_GOLD_200 -> {
                var r = filmSCurve(r0, contrast = 1.15f, lift = 0.010f, rolloff = 0.045f)
                var g = filmSCurve(g0, contrast = 1.13f, lift = 0.008f, rolloff = 0.055f)
                var b = filmSCurve(b0, contrast = 1.10f, lift = 0.005f, rolloff = 0.095f)

                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val shadowW = (1f - luma).pow(2.0f)
                val highW = luma.pow(1.6f)

                // Warm amber-brown shadows + strong sunlit golden highlights
                r += 0.034f * shadowW + 0.068f * highW
                g += 0.016f * shadowW + 0.042f * highW
                b += -0.028f * shadowW - 0.065f * highW

                // Push blues gently toward retro cyan
                val blueDom = (b - max(r, g)).coerceAtLeast(0f)
                g += blueDom * 0.07f

                adjustSaturation(r, g, b, 1.12f)
            }

            // CineStill 800T:
            // Tungsten-balanced cinema stock: noticeably lifted matte teal/steel-blue blacks,
            // controlled soft highlights with warm amber-orange tungsten glow.
            FilmPreset.CINESTILL_800T -> {
                var r = filmSCurve(r0, contrast = 1.16f, lift = 0.032f, rolloff = 0.075f)
                var g = filmSCurve(g0, contrast = 1.15f, lift = 0.048f, rolloff = 0.065f)
                var b = filmSCurve(b0, contrast = 1.14f, lift = 0.064f, rolloff = 0.055f)

                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val shadowW = (1f - luma).pow(1.9f)
                val highW = luma.pow(2.0f)

                // Heavy tungsten teal/steel-blue shadows + warm orange-red specular glow
                r += -0.058f * shadowW + 0.062f * highW
                g += 0.018f * shadowW + 0.016f * highW
                b += 0.068f * shadowW - 0.032f * highW

                adjustSaturation(r, g, b, 0.96f)
            }

            // Leica Monochrom High Contrast (BW+HC):
            // Panchromatic silver-gelatin B&W: red-biased channel mix (darkens skies, glows skin),
            // dramatic deep blacks and crisp bright silver whites.
            FilmPreset.LEICA_MONOCHROM -> {
                val panLuma = (0.42f * r0 + 0.44f * g0 + 0.14f * b0).coerceIn(0f, 1f)
                val bw = filmSCurve(panLuma, contrast = 1.38f, lift = 0.008f, rolloff = 0.035f)
                // Ultra-subtle warm selenium-silver paper undertone
                Triple((bw * 1.01f).coerceIn(0f, 1f), bw, (bw * 0.985f).coerceIn(0f, 1f))
            }
        }
    }

    /**
     * Analog H&D characteristic curve with matte toe lift, midtone contrast slope, and smooth shoulder roll-off.
     */
    private fun filmSCurve(x: Float, contrast: Float, lift: Float, rolloff: Float): Float {
        val clamped = x.coerceIn(0f, 1f)
        // Smooth S-curve around 0.5 fulcrum
        val s = if (clamped < 0.5f) {
            0.5f * (2f * clamped).pow(contrast)
        } else {
            1f - 0.5f * (2f * (1f - clamped)).pow(contrast)
        }
        // Soft shoulder compression in top 25% highlights
        val shoulder = if (s > 0.72f) {
            val t = (s - 0.72f) / 0.28f
            s - rolloff * t * t
        } else {
            s
        }
        // Matte toe black-point lift
        return (lift + shoulder * (1f - lift)).coerceIn(0f, 1f)
    }

    private fun adjustSaturation(r: Float, g: Float, b: Float, sat: Float): Triple<Float, Float, Float> {
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        return Triple(
            (luma + (r - luma) * sat).coerceIn(0f, 1f),
            (luma + (g - luma) * sat).coerceIn(0f, 1f),
            (luma + (b - luma) * sat).coerceIn(0f, 1f)
        )
    }

    /**
     * Calibrated fast preview ColorMatrix approximating each 3D LUT for 60fps real-time TextureView RenderEffect.
     */
    fun buildPreviewColorMatrix(params: FilmFilterParams): ColorMatrix {
        val base = when (params.preset) {
            FilmPreset.CLEAN -> ColorMatrix()
            FilmPreset.FUJI_CLASSIC_NEG -> ColorMatrix(
                floatArrayOf(
                    1.14f, -0.04f, -0.03f, 0f, -6f,
                    0.02f, 1.08f, -0.02f, 0f, 5f,
                    -0.04f, 0.05f, 1.02f, 0f, 8f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            FilmPreset.FUJI_CLASSIC_CHROME -> {
                val sat = ColorMatrix().apply { setSaturation(0.76f) }
                sat.postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.06f, 0.02f, 0f, 0f, -5f,
                            0f, 1.05f, 0.02f, 0f, 1f,
                            0f, 0.03f, 1.03f, 0f, 6f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
                sat
            }
            FilmPreset.LEICA_CLASSIC -> ColorMatrix(
                floatArrayOf(
                    1.08f, 0.03f, -0.02f, 0f, 6f,
                    0.01f, 1.05f, 0f, 0f, 4f,
                    -0.02f, 0f, 0.94f, 0f, 1f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            FilmPreset.LEICA_ETERNAL -> {
                val sat = ColorMatrix().apply { setSaturation(1.14f) }
                sat.postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.18f, 0f, 0f, 0f, -14f,
                            0f, 1.13f, 0f, 0f, -15f,
                            0.02f, 0f, 1.16f, 0f, -8f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
                sat
            }
            FilmPreset.KODAK_PORTRA_400 -> {
                val sat = ColorMatrix().apply { setSaturation(0.90f) }
                sat.postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.05f, 0.04f, -0.01f, 0f, 5f,
                            0.01f, 1.02f, 0.01f, 0f, 4f,
                            -0.02f, 0.02f, 0.92f, 0f, 5f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
                sat
            }
            FilmPreset.KODAK_GOLD_200 -> {
                val sat = ColorMatrix().apply { setSaturation(1.12f) }
                sat.postConcat(
                    ColorMatrix(
                        floatArrayOf(
                            1.14f, 0.04f, -0.03f, 0f, 7f,
                            0.02f, 1.06f, 0.01f, 0f, 4f,
                            -0.05f, 0.02f, 0.84f, 0f, -4f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                )
                sat
            }
            FilmPreset.CINESTILL_800T -> ColorMatrix(
                floatArrayOf(
                    1.08f, 0.01f, -0.05f, 0f, -4f,
                    0f, 1.06f, 0.04f, 0f, 8f,
                    0.02f, 0.08f, 1.14f, 0f, 14f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            FilmPreset.LEICA_MONOCHROM -> ColorMatrix(
                floatArrayOf(
                    0.54f, 0.56f, 0.18f, 0f, -26f,
                    0.54f, 0.56f, 0.18f, 0f, -26f,
                    0.53f, 0.55f, 0.17f, 0f, -26f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        }

        val id = floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
        val t = params.intensity.coerceIn(0f, 1f)
        val src = base.array
        val blended = ColorMatrix(FloatArray(20) { i -> id[i] + (src[i] - id[i]) * t })
        if (abs(params.warmth) > 0.01f) {
            val w = params.warmth.coerceIn(-1f, 1f)
            blended.postConcat(
                ColorMatrix(
                    floatArrayOf(
                        1f + w * 0.09f, 0f, 0f, 0f, w * 7f,
                        0f, 1f + w * 0.015f, 0f, 0f, w * 1.5f,
                        0f, 0f, 1f - w * 0.10f, 0f, -w * 8f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }
        return blended
    }
}
