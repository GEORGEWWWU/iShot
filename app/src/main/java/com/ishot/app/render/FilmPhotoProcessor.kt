package com.ishot.app.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.ColorSpace
import android.graphics.Gainmap
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

data class FrameExifInfo(
    val modelName: String,
    val eq35mm: Int,
    val aperture: Float,
    val shutterText: String,
    val isoText: String,
    val filmLabel: String,
    val captureDate: Date
)

object FilmPhotoProcessor {

    private val fontCache = HashMap<SignatureFont, Typeface>()
    private var cachedGrainTile: Bitmap? = null

    fun loadSignatureTypeface(context: Context, font: SignatureFont): Typeface {
        return fontCache.getOrPut(font) {
            runCatching {
                Typeface.createFromAsset(context.assets, font.assetPath)
            }.getOrDefault(Typeface.SERIF)
        }
    }

    fun needsPixelProcessing(studio: StudioConfig): Boolean {
        return !studio.filter.isIdentity ||
            studio.frame != FrameStyle.NONE ||
            studio.aspectRatio != AspectRatioMode.RATIO_3_4 ||
            (studio.signature.enabled && studio.signature.text.isNotBlank())
    }

    private data class FramedBitmapResult(
        val bitmap: Bitmap,
        val photoPlacement: RectF
    )

    private const val TAG = "iShotProcessor"

    private fun wideColorSpace(preferred: ColorSpace? = null): ColorSpace {
        if (preferred != null && preferred.isWideGamut) return preferred
        return ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
    }

    private fun createWideBitmap(width: Int, height: Int, cs: ColorSpace): Bitmap {
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888, true, cs)
    }

    /**
     * Applies film color grading, grain, vignette, selected frame, and custom signature.
     * Operates end-to-end in Display P3 wide color gamut and preserves Android 14+ Ultra HDR /
     * ColorOS ProXDR Gainmap with exact pixel-for-pixel SRC copy (zero alpha-blend attenuation).
     */
    fun processJpeg(
        context: Context,
        rawJpegBytes: ByteArray,
        studio: StudioConfig,
        exifInfo: FrameExifInfo,
        proXdrEnabled: Boolean,
        underExposedBytes: ByteArray? = null,
        physicalExposureRatio: Float = 1.0f,
        screenPortraitAspect: Float = 9f / 19.8f
    ): ByteArray {
        val orientation = readExifOrientation(rawJpegBytes)
        val targetCs = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        val opts = BitmapFactory.Options().apply {
            inMutable = true
            inPreferredColorSpace = targetCs
        }
        val decoded = BitmapFactory.decodeByteArray(rawJpegBytes, 0, rawJpegBytes.size, opts)
            ?: return rawJpegBytes

        val workingCs = wideColorSpace(decoded.colorSpace)

        val uprightFull = applyOrientation(decoded, orientation, workingCs)
        if (uprightFull !== decoded) {
            decoded.recycle()
        }

        // Compute true physical HDR Gainmap on full sensor frame BEFORE cropping/grading
        var dualGainData: DualGainResult? = null
        if (proXdrEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            underExposedBytes != null &&
            physicalExposureRatio > 1.35f
        ) {
            runCatching {
                dualGainData = solvePhysicalDualExposureGain(
                    baseUpright = uprightFull,
                    underExposedBytes = underExposedBytes,
                    orientation = orientation,
                    physicalExposureRatio = physicalExposureRatio
                )
            }.onFailure { e ->
                Log.w(TAG, "Dual-exposure physical gain solve failed: ${e.message}")
            }
        }

        // Center-crop to selected AspectRatioMode (and crop physical Gainmap in lockstep!)
        val cropRect = computeAspectCropRect(
            width = uprightFull.width,
            height = uprightFull.height,
            mode = studio.aspectRatio,
            screenPortraitAspect = screenPortraitAspect
        )
        val upright = if (cropRect.left > 0 || cropRect.top > 0 ||
            cropRect.width() < uprightFull.width || cropRect.height() < uprightFull.height
        ) {
            val cropped = Bitmap.createBitmap(
                uprightFull,
                cropRect.left,
                cropRect.top,
                cropRect.width(),
                cropRect.height()
            )
            // Keep Display P3 color space intact on cropped bitmap
            val croppedWide = if (cropped.colorSpace == workingCs) {
                cropped
            } else {
                val wBmp = createWideBitmap(cropped.width, cropped.height, workingCs)
                Canvas(wBmp).drawBitmap(cropped, 0f, 0f, null)
                cropped.recycle()
                wBmp
            }
            // Crop physical Gainmap using exact same normalized rect
            dualGainData = dualGainData?.let { gm ->
                val gx = (cropRect.left.toFloat() / uprightFull.width * gm.photoGainBitmap.width).roundToInt()
                    .coerceIn(0, gm.photoGainBitmap.width - 1)
                val gy = (cropRect.top.toFloat() / uprightFull.height * gm.photoGainBitmap.height).roundToInt()
                    .coerceIn(0, gm.photoGainBitmap.height - 1)
                val gw = (cropRect.width().toFloat() / uprightFull.width * gm.photoGainBitmap.width).roundToInt()
                    .coerceIn(1, gm.photoGainBitmap.width - gx)
                val gh = (cropRect.height().toFloat() / uprightFull.height * gm.photoGainBitmap.height).roundToInt()
                    .coerceIn(1, gm.photoGainBitmap.height - gy)
                val croppedGm = Bitmap.createBitmap(gm.photoGainBitmap, gx, gy, gw, gh)
                gm.photoGainBitmap.recycle()
                gm.copy(photoGainBitmap = croppedGm)
            }
            uprightFull.recycle()
            croppedWide
        } else {
            uprightFull
        }

        // Step 1: Apply film color matrix, grain, and vignette in full Display P3 wide gamut
        val graded = if (!studio.filter.isIdentity) {
            val target = createWideBitmap(upright.width, upright.height, workingCs)
            val c = Canvas(target)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(FilmColorScience.buildColorMatrix(studio.filter))
            }
            c.drawBitmap(upright, 0f, 0f, paint)
            upright.recycle()
            target
        } else if (upright.isMutable && upright.colorSpace == workingCs) {
            upright
        } else {
            val target = createWideBitmap(upright.width, upright.height, workingCs)
            Canvas(target).drawBitmap(upright, 0f, 0f, null)
            upright.recycle()
            target
        }
        val photoCanvas = Canvas(graded)

        if (studio.filter.grain > 0.01f) {
            drawFilmGrain(photoCanvas, graded.width, graded.height, studio.filter.grain)
        }
        if (studio.filter.vignette > 0.01f) {
            drawVignette(photoCanvas, graded.width, graded.height, studio.filter.vignette)
        }

        // Step 2: Compose frame in Display P3 wide color space (recording exact photo rect for 1:1 Gainmap registration)
        val framedResult = if (studio.frame == FrameStyle.NONE) {
            FramedBitmapResult(
                bitmap = graded,
                photoPlacement = RectF(0f, 0f, graded.width.toFloat(), graded.height.toFloat())
            )
        } else {
            val framed = composeFrame(graded, studio.frame, exifInfo, workingCs)
            graded.recycle()
            framed
        }
        val finalBitmap = framedResult.bitmap

        // Step 3: Overlay custom signature at user-configured position
        if (studio.signature.enabled && studio.signature.text.isNotBlank()) {
            drawSignature(
                context = context,
                bitmap = finalBitmap,
                config = studio.signature,
                frameStyle = studio.frame
            )
        }

        // Step 4: Mount the real physical dual-exposure Gainmap onto the final framed/graded bitmap
        var finalGainmapBitmap: Bitmap? = null
        val solved = dualGainData
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && solved != null) {
            try {
                val (gainmap, gmBmp) = mountPhysicalGainmapOnFrame(
                    solved = solved,
                    finalWidth = finalBitmap.width,
                    finalHeight = finalBitmap.height,
                    photoPlacement = framedResult.photoPlacement
                )
                finalGainmapBitmap = gmBmp
                finalBitmap.gainmap = gainmap
                Log.i(
                    TAG,
                    "Encoded REAL Dual-Exposure ProXDR: cs=${finalBitmap.colorSpace?.name} " +
                        "physRatio=${"%.2f".format(physicalExposureRatio)}x scenePeak=${"%.2f".format(solved.peakRatio)}x " +
                        "gm=${gmBmp.width}x${gmBmp.height} frame=${studio.frame}"
                )
            } catch (e: Exception) {
                Log.w(TAG, "Failed to mount dual-exposure Gainmap: ${e.message}")
            } finally {
                solved.photoGainBitmap.recycle()
            }
        }

        val out = ByteArrayOutputStream()
        finalBitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
        finalBitmap.recycle()
        finalGainmapBitmap?.recycle()
        return out.toByteArray()
    }

    private data class DualGainResult(
        val photoGainBitmap: Bitmap,
        val peakRatio: Float
    )

    private val invGamma22Lut: FloatArray by lazy {
        FloatArray(256) { i -> (i / 255.0).pow(2.2).toFloat() }
    }

    /**
     * Solves true physical HDR gain per pixel from two real sensor exposures:
     *   L_real_hdr = L_under * physicalExposureRatio
     *   Gain       = (L_real_hdr + eps) / (L_sdr + eps)
     * Uses crisp 1/4-res sensor sampling with only a tiny 1px de-speckle pass so highlight edges
     * stay razor-sharp with ZERO artificial bloom/halo.
     */
    private fun solvePhysicalDualExposureGain(
        baseUpright: Bitmap,
        underExposedBytes: ByteArray,
        orientation: Int,
        physicalExposureRatio: Float
    ): DualGainResult? {
        val targetW = (baseUpright.width / 4).coerceIn(256, 1024)
        val targetH = (baseUpright.height / 4).coerceIn(256, 1024)

        // Decode underexposed frame directly at 1/4 resolution for speed & low memory
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = 4 }
        val underRaw = BitmapFactory.decodeByteArray(underExposedBytes, 0, underExposedBytes.size, decodeOpts)
            ?: return null
        val underOriented = applyOrientationRaw(underRaw, orientation)
        if (underOriented !== underRaw) underRaw.recycle()

        val baseSmall = Bitmap.createScaledBitmap(baseUpright, targetW, targetH, true)
        val underSmall = if (underOriented.width == targetW && underOriented.height == targetH) {
            underOriented
        } else {
            val scaled = Bitmap.createScaledBitmap(underOriented, targetW, targetH, true)
            underOriented.recycle()
            scaled
        }

        val count = targetW * targetH
        val basePx = IntArray(count)
        val underPx = IntArray(count)
        baseSmall.getPixels(basePx, 0, targetW, 0, 0, targetW, targetH)
        underSmall.getPixels(underPx, 0, targetW, 0, 0, targetW, targetH)
        baseSmall.recycle()
        underSmall.recycle()

        val lut = invGamma22Lut
        val maxAllowedRatio = physicalExposureRatio.coerceIn(1.6f, 5.8f)
        val gains = FloatArray(count)
        val hist = IntArray(256)

        for (i in 0 until count) {
            val b0 = basePx[i]
            val u0 = underPx[i]

            val r0 = lut[(b0 ushr 16) and 0xFF]
            val g0 = lut[(b0 ushr 8) and 0xFF]
            val bl0 = lut[b0 and 0xFF]
            val lSdr = 0.2126f * r0 + 0.7152f * g0 + 0.0722f * bl0

            // Shadows & low-mids stay strictly 1.0x (prevents underexposed sensor noise in shadows)
            if (lSdr < 0.12f) {
                gains[i] = 1.0f
                continue
            }

            val r1 = lut[(u0 ushr 16) and 0xFF]
            val g1 = lut[(u0 ushr 8) and 0xFF]
            val bl1 = lut[u0 and 0xFF]
            val lUnder = 0.2126f * r1 + 0.7152f * g1 + 0.0722f * bl1

            val lRealHdr = lUnder * physicalExposureRatio
            val rawRatio = ((lRealHdr + 0.008f) / (lSdr + 0.008f)).coerceIn(1.0f, maxAllowedRatio)

            // Smooth confidence ramp between lSdr 0.12..0.34 so midtone transition is seamless
            val weight = ((lSdr - 0.12f) / 0.22f).coerceIn(0f, 1f)
            val smoothW = weight * weight * (3f - 2f * weight)
            val finalRatio = 1.0f + (rawRatio - 1.0f) * smoothW

            gains[i] = finalRatio
            if (finalRatio > 1.01f) {
                val bin = (((finalRatio - 1.0f) / (maxAllowedRatio - 1.0f)) * 255f).roundToInt().coerceIn(0, 255)
                hist[bin]++
            }
        }

        // Determine true scene peak ratio (99.85th percentile of boosted pixels)
        val totalBoosted = hist.sum()
        if (totalBoosted < (count * 0.0005f).toInt()) {
            // Flat SDR scene with no real highlights above 1.0x: keep modest natural headroom
            Log.i(TAG, "Dual-Exposure scene has no clipped highlights; skipping artificial HDR boost")
            return null
        }

        var acc = 0
        val cutoff = (totalBoosted * 0.9985f).roundToInt()
        var peakBin = 255
        for (b in 0..255) {
            acc += hist[b]
            if (acc >= cutoff) {
                peakBin = b
                break
            }
        }
        val scenePeak = (1.0f + (peakBin / 255f) * (maxAllowedRatio - 1.0f)).coerceIn(1.25f, maxAllowedRatio)
        val logPeak = ln(scenePeak.toDouble()).coerceAtLeast(0.05)

        // Encode log-domain gainmap bytes [0..255]
        val rawBytes = IntArray(count) { i ->
            val g = gains[i].coerceIn(1.0f, scenePeak)
            if (g <= 1.001f) 0 else ((ln(g.toDouble()) / logPeak) * 255.0).roundToInt().coerceIn(0, 255)
        }

        // Minimal 1px 3x3 smoothing strictly for micro sensor noise (ZERO visible bloom/halo!)
        val cleanBytes = IntArray(count)
        for (y in 0 until targetH) {
            val y0 = (y - 1).coerceAtLeast(0)
            val y1 = y
            val y2 = (y + 1).coerceAtMost(targetH - 1)
            for (x in 0 until targetW) {
                val x0 = (x - 1).coerceAtLeast(0)
                val x1 = x
                val x2 = (x + 1).coerceAtMost(targetW - 1)
                val sum = rawBytes[y0 * targetW + x1] +
                    rawBytes[y1 * targetW + x0] + rawBytes[y1 * targetW + x1] * 4 + rawBytes[y1 * targetW + x2] +
                    rawBytes[y2 * targetW + x1]
                cleanBytes[y * targetW + x] = (sum / 8).coerceIn(0, 255)
            }
        }

        val gmColors = IntArray(count) { idx -> (cleanBytes[idx] and 0xFF) shl 24 }
        val gmBitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ALPHA_8)
        gmBitmap.setPixels(gmColors, 0, targetW, 0, 0, targetW, targetH)
        return DualGainResult(gmBitmap, scenePeak)
    }

    private fun mountPhysicalGainmapOnFrame(
        solved: DualGainResult,
        finalWidth: Int,
        finalHeight: Int,
        photoPlacement: RectF
    ): Pair<Gainmap, Bitmap> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            throw UnsupportedOperationException("Gainmap requires API 34+")
        }
        val photoGm = solved.photoGainBitmap
        val photoW = photoPlacement.width().coerceAtLeast(1f)
        val photoH = photoPlacement.height().coerceAtLeast(1f)
        val scaleX = photoGm.width.toFloat() / photoW
        val scaleY = photoGm.height.toFloat() / photoH

        val outGmW = (finalWidth * scaleX).roundToInt().coerceAtLeast(64)
        val outGmH = (finalHeight * scaleY).roundToInt().coerceAtLeast(64)

        val outGmBitmap = Bitmap.createBitmap(outGmW, outGmH, Bitmap.Config.ALPHA_8)
        val c = Canvas(outGmBitmap)
        // Frame borders stay strictly 0 (1.0x SDR paper luminance)
        c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.SRC)

        val dstRect = RectF(
            photoPlacement.left * scaleX,
            photoPlacement.top * scaleY,
            photoPlacement.right * scaleX,
            photoPlacement.bottom * scaleY
        )
        val copyPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
        }
        c.drawBitmap(photoGm, Rect(0, 0, photoGm.width, photoGm.height), dstRect, copyPaint)

        val peak = solved.peakRatio
        val gainmap = Gainmap(outGmBitmap).apply {
            setRatioMin(1.0f, 1.0f, 1.0f)
            setRatioMax(peak, peak, peak)
            // Gentle 0.92 optical gamma lifts bright highlight brilliance closer to native camera tuning
            setGamma(0.92f, 0.92f, 0.92f)
            setEpsilonSdr(0.0f, 0.0f, 0.0f)
            setEpsilonHdr(0.0f, 0.0f, 0.0f)
            minDisplayRatioForHdrTransition = 1.0f
            displayRatioForFullHdr = peak
        }
        return gainmap to outGmBitmap
    }

    private fun computeAspectCropRect(
        width: Int,
        height: Int,
        mode: AspectRatioMode,
        screenPortraitAspect: Float
    ): Rect {
        val isLandscapePhoto = width > height
        val targetRatio = when (mode) {
            AspectRatioMode.RATIO_3_4 -> if (isLandscapePhoto) 4f / 3f else 3f / 4f
            AspectRatioMode.RATIO_1_1 -> 1f
            AspectRatioMode.RATIO_16_9 -> if (isLandscapePhoto) 16f / 9f else 9f / 16f
            AspectRatioMode.RATIO_FULL -> if (isLandscapePhoto) 1f / screenPortraitAspect else screenPortraitAspect
            AspectRatioMode.RATIO_CINEMA -> 2.39f
        }
        val currentRatio = width.toFloat() / height.toFloat()
        if (kotlin.math.abs(currentRatio - targetRatio) < 0.015f) {
            return Rect(0, 0, width, height)
        }
        return if (currentRatio > targetRatio) {
            // Crop horizontally
            val newW = (height * targetRatio).roundToInt().coerceIn(1, width)
            val left = (width - newW) / 2
            Rect(left, 0, left + newW, height)
        } else {
            // Crop vertically
            val newH = (width / targetRatio).roundToInt().coerceIn(1, height)
            val top = (height - newH) / 2
            Rect(0, top, width, top + newH)
        }
    }

    /**
     * Builds a new Gainmap spatially aligned to [finalWidth]x[finalHeight].
     * Uses PorterDuff.Mode.SRC so hardware gainmap values are copied 100% losslessly
     * without alpha-blending attenuation, while borders stay at exact 1.0x SDR neutral gain.
     */
    private fun buildAlignedGainmap(
        srcGainmap: Gainmap,
        orientation: Int,
        finalWidth: Int,
        finalHeight: Int,
        photoPlacement: RectF
    ): Pair<Gainmap, Bitmap> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            throw UnsupportedOperationException("Gainmap requires API 34+")
        }
        val rawContents = srcGainmap.gainmapContents
        val isAlpha8 = rawContents.config == Bitmap.Config.ALPHA_8
        val uprightGm = applyOrientationRaw(rawContents, orientation)

        val photoW = photoPlacement.width().coerceAtLeast(1f)
        val photoH = photoPlacement.height().coerceAtLeast(1f)
        val scaleX = uprightGm.width.toFloat() / photoW
        val scaleY = uprightGm.height.toFloat() / photoH

        val outGmW = (finalWidth * scaleX).roundToInt().coerceAtLeast(64)
        val outGmH = (finalHeight * scaleY).roundToInt().coerceAtLeast(64)

        val neutralColor = computeNeutralGainColor(srcGainmap, isAlpha8)
        val outGmBitmap = Bitmap.createBitmap(
            outGmW,
            outGmH,
            if (isAlpha8) Bitmap.Config.ALPHA_8 else Bitmap.Config.ARGB_8888
        )
        val c = Canvas(outGmBitmap)
        // Fill frame border region with exact 1.0x neutral gain using SRC mode
        c.drawColor(neutralColor, PorterDuff.Mode.SRC)

        val dstRect = RectF(
            photoPlacement.left * scaleX,
            photoPlacement.top * scaleY,
            photoPlacement.right * scaleX,
            photoPlacement.bottom * scaleY
        )
        // Critical: PorterDuff.Mode.SRC preserves exact hardware Gainmap pixel values without blending!
        val copyPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
        }
        c.drawBitmap(uprightGm, Rect(0, 0, uprightGm.width, uprightGm.height), dstRect, copyPaint)
        if (uprightGm !== rawContents) {
            uprightGm.recycle()
        }

        val newGainmap = Gainmap(outGmBitmap).apply {
            val rMin = srcGainmap.ratioMin
            val rMax = srcGainmap.ratioMax
            val gam = srcGainmap.gamma
            val epsSdr = srcGainmap.epsilonSdr
            val epsHdr = srcGainmap.epsilonHdr
            setRatioMin(rMin[0], rMin[1], rMin[2])
            setRatioMax(rMax[0], rMax[1], rMax[2])
            setGamma(gam[0], gam[1], gam[2])
            setEpsilonSdr(epsSdr[0], epsSdr[1], epsSdr[2])
            setEpsilonHdr(epsHdr[0], epsHdr[1], epsHdr[2])
            displayRatioForFullHdr = srcGainmap.displayRatioForFullHdr
            minDisplayRatioForHdrTransition = srcGainmap.minDisplayRatioForHdrTransition
        }
        return newGainmap to outGmBitmap
    }

    private fun computeNeutralGainColor(srcGainmap: Gainmap, isAlpha8: Boolean): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return Color.BLACK
        val rMin = srcGainmap.ratioMin
        val rMax = srcGainmap.ratioMax
        val gam = srcGainmap.gamma
        fun channelByte(idx: Int): Int {
            val minLog = ln(rMin[idx].coerceAtLeast(0.0001f).toDouble())
            val maxLog = ln(rMax[idx].coerceAtLeast(rMin[idx] + 0.0001f).toDouble())
            val linear = ((0.0 - minLog) / (maxLog - minLog)).coerceIn(0.0, 1.0)
            val encoded = linear.pow(gam[idx].toDouble().coerceAtLeast(0.01))
            return (encoded * 255.0).roundToInt().coerceIn(0, 255)
        }
        val r = channelByte(0)
        val g = channelByte(1)
        val b = channelByte(2)
        return if (isAlpha8) Color.argb(r, 0, 0, 0) else Color.argb(255, r, g, b)
    }

    private fun drawFilmGrain(canvas: Canvas, width: Int, height: Int, amount: Float) {
        val tile = getOrCreateGrainTile()
        val shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        val matrix = Matrix().apply {
            val scale = (minOf(width, height) / 1400f).coerceAtLeast(1.2f)
            setScale(scale, scale)
        }
        shader.setLocalMatrix(matrix)
        val grainPaint = Paint().apply {
            this.shader = shader
            alpha = (amount.coerceIn(0f, 1f) * 68f).roundToInt()
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), grainPaint)
    }

    private fun getOrCreateGrainTile(): Bitmap {
        cachedGrainTile?.let { return it }
        val size = 256
        val pixels = IntArray(size * size)
        val rng = Random(2026)
        for (i in pixels.indices) {
            val v = rng.nextInt(256)
            // Subtle monochromatic film silver halide grain
            val a = if (v > 128) (v - 128) * 2 else (128 - v) * 2
            val tone = if (v > 128) 245 else 16
            pixels[i] = Color.argb((a * 0.55f).roundToInt().coerceIn(0, 255), tone, tone, tone)
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).also {
            cachedGrainTile = it
        }
    }

    private fun drawVignette(canvas: Canvas, width: Int, height: Int, amount: Float) {
        val cx = width / 2f
        val cy = height / 2f
        val radius = hypot(cx.toDouble(), cy.toDouble()).toFloat()
        val edgeAlpha = (amount.coerceIn(0f, 1f) * 185f).roundToInt()
        val gradient = RadialGradient(
            cx,
            cy,
            radius,
            intArrayOf(
                Color.TRANSPARENT,
                Color.TRANSPARENT,
                Color.argb(edgeAlpha, 0, 0, 0)
            ),
            floatArrayOf(0f, 0.54f, 1f),
            Shader.TileMode.CLAMP
        )
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = gradient }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
    }

    private fun composeFrame(
        photo: Bitmap,
        style: FrameStyle,
        info: FrameExifInfo,
        cs: ColorSpace
    ): FramedBitmapResult {
        val pw = photo.width
        val ph = photo.height
        val shortEdge = minOf(pw, ph)

        return when (style) {
            FrameStyle.NONE -> FramedBitmapResult(photo, RectF(0f, 0f, pw.toFloat(), ph.toFloat()))

            FrameStyle.GALLERY_WHITE -> {
                val side = (shortEdge * 0.055f).roundToInt()
                val top = side
                val bottom = (shortEdge * 0.165f).roundToInt()
                val out = createWideBitmap(pw + side * 2, ph + top + bottom, cs)
                val c = Canvas(out)
                c.drawColor(Color.parseColor("#FAF8F4"))
                c.drawBitmap(photo, side.toFloat(), top.toFloat(), null)
                drawFooterMeta(
                    canvas = c,
                    area = RectF(side.toFloat(), (top + ph).toFloat(), (side + pw).toFloat(), out.height.toFloat()),
                    info = info,
                    primaryColor = Color.parseColor("#18181B"),
                    secondaryColor = Color.parseColor("#6E6E76"),
                    accentColor = Color.parseColor("#C87D28")
                )
                FramedBitmapResult(out, RectF(side.toFloat(), top.toFloat(), (side + pw).toFloat(), (top + ph).toFloat()))
            }

            FrameStyle.DARKROOM_BLACK -> {
                val side = (shortEdge * 0.055f).roundToInt()
                val top = side
                val bottom = (shortEdge * 0.165f).roundToInt()
                val out = createWideBitmap(pw + side * 2, ph + top + bottom, cs)
                val c = Canvas(out)
                c.drawColor(Color.parseColor("#0D0D10"))
                c.drawBitmap(photo, side.toFloat(), top.toFloat(), null)
                val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#2A2A32")
                    this.style = Paint.Style.STROKE
                    strokeWidth = (shortEdge * 0.0015f).coerceAtLeast(2f)
                }
                c.drawRect(side.toFloat(), top.toFloat(), (side + pw).toFloat(), (top + ph).toFloat(), linePaint)
                drawFooterMeta(
                    canvas = c,
                    area = RectF(side.toFloat(), (top + ph).toFloat(), (side + pw).toFloat(), out.height.toFloat()),
                    info = info,
                    primaryColor = Color.parseColor("#F0EBE1"),
                    secondaryColor = Color.parseColor("#8A8A94"),
                    accentColor = Color.parseColor("#E69B3A")
                )
                FramedBitmapResult(out, RectF(side.toFloat(), top.toFloat(), (side + pw).toFloat(), (top + ph).toFloat()))
            }

            FrameStyle.FILM_35MM -> drawFilm35mmFrame(photo, info, cs)
            FrameStyle.MEDIUM_FORMAT_67 -> drawMediumFormat67Frame(photo, info, cs)
            FrameStyle.CONTACT_SHEET -> drawContactSheetFrame(photo, info, cs)
            FrameStyle.REVERSAL_SLIDE -> drawReversalSlideFrame(photo, info, cs)
            FrameStyle.OPTICAL_SCALE -> drawOpticalScaleFrame(photo, info, cs)
        }
    }

    private fun drawFilm35mmFrame(photo: Bitmap, info: FrameExifInfo, cs: ColorSpace): FramedBitmapResult {
        val pw = photo.width
        val ph = photo.height
        val shortEdge = minOf(pw, ph)
        val sprocketBand = (shortEdge * 0.105f).roundToInt()
        val sidePad = (shortEdge * 0.032f).roundToInt()
        val out = createWideBitmap(pw + sidePad * 2, ph + sprocketBand * 2, cs)
        val c = Canvas(out)
        c.drawColor(Color.parseColor("#0B0B0D"))
        c.drawBitmap(photo, sidePad.toFloat(), sprocketBand.toFloat(), null)

        // Subtle film rebate inner edge
        val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E1E24")
            style = Paint.Style.STROKE
            strokeWidth = (shortEdge * 0.0018f).coerceAtLeast(2f)
        }
        c.drawRect(sidePad.toFloat(), sprocketBand.toFloat(), (sidePad + pw).toFloat(), (sprocketBand + ph).toFloat(), edgePaint)

        // Sprocket holes with subtle inner bevel highlight
        val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2A2A31") }
        val holeHighlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#44444E")
            style = Paint.Style.STROKE
            strokeWidth = (shortEdge * 0.0012f).coerceAtLeast(1.5f)
        }
        val holeW = shortEdge * 0.036f
        val holeH = sprocketBand * 0.34f
        val holeR = holeH * 0.24f
        val step = holeW * 1.92f
        var x = sidePad + holeW * 0.45f
        while (x + holeW < out.width - sidePad) {
            val topRect = RectF(x, sprocketBand * 0.18f, x + holeW, sprocketBand * 0.18f + holeH)
            val botRect = RectF(x, out.height - sprocketBand * 0.18f - holeH, x + holeW, out.height - sprocketBand * 0.18f)
            c.drawRoundRect(topRect, holeR, holeR, holePaint)
            c.drawRoundRect(topRect, holeR, holeR, holeHighlight)
            c.drawRoundRect(botRect, holeR, holeR, holePaint)
            c.drawRoundRect(botRect, holeR, holeR, holeHighlight)
            x += step
        }

        // Dual-tone Kodak/Fuji style edge code imprints
        val amberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E89D3C")
            typeface = Typeface.MONOSPACE
            textSize = sprocketBand * 0.21f
            letterSpacing = 0.09f
        }
        val dimPaint = Paint(amberPaint).apply {
            color = Color.parseColor("#A08C68")
            textAlign = Paint.Align.RIGHT
        }
        val dateStr = SimpleDateFormat("yyyy · MM · dd", Locale.US).format(info.captureDate)
        c.drawText("▶ 36A   iSHOT ${info.filmLabel.uppercase(Locale.US)}   SAFETY FILM", sidePad.toFloat(), sprocketBand * 0.84f, amberPaint)
        c.drawText("DX 400-36", (sidePad + pw).toFloat(), sprocketBand * 0.84f, dimPaint)

        val botY = sprocketBand + ph + sprocketBand * 0.33f
        c.drawText("${info.modelName.uppercase(Locale.US)}  ·  ${info.eq35mm}MM  f/${"%.1f".format(info.aperture)}  ${info.shutterText}  ISO ${info.isoText}", sidePad.toFloat(), botY, amberPaint)
        c.drawText(dateStr, (sidePad + pw).toFloat(), botY, dimPaint)
        return FramedBitmapResult(out, RectF(sidePad.toFloat(), sprocketBand.toFloat(), (sidePad + pw).toFloat(), (sprocketBand + ph).toFloat()))
    }

    /**
     * Hand-drawn Medium Format 6x7 film gate rebate frame with iconic Hasselblad V-notches
     * and warm silver-gelatin cotton paper mount.
     */
    private fun drawMediumFormat67Frame(photo: Bitmap, info: FrameExifInfo, cs: ColorSpace): FramedBitmapResult {
        val pw = photo.width
        val ph = photo.height
        val shortEdge = minOf(pw, ph)
        val paperSide = (shortEdge * 0.075f).roundToInt()
        val paperTop = (shortEdge * 0.075f).roundToInt()
        val paperBottom = (shortEdge * 0.19f).roundToInt()
        val rebate = (shortEdge * 0.022f).roundToInt()

        val out = createWideBitmap(
            pw + (paperSide + rebate) * 2,
            ph + paperTop + paperBottom + rebate * 2,
            cs
        )
        val c = Canvas(out)
        // Warm museum cotton rag paper
        c.drawColor(Color.parseColor("#F3EFE7"))

        // Draw darkroom black film gate rebate around photo
        val gateLeft = paperSide.toFloat()
        val gateTop = paperTop.toFloat()
        val gateRight = (paperSide + rebate * 2 + pw).toFloat()
        val gateBottom = (paperTop + rebate * 2 + ph).toFloat()
        val gatePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0D0D10") }
        c.drawRect(gateLeft, gateTop, gateRight, gateBottom, gatePaint)

        // Draw photo inside rebate
        val photoLeft = (paperSide + rebate).toFloat()
        val photoTop = (paperTop + rebate).toFloat()
        c.drawBitmap(photo, photoLeft, photoTop, null)

        // Hand-draw iconic medium-format dual V-notches cutting slightly into left edge of image
        val notchSize = shortEdge * 0.014f
        val notchPath = android.graphics.Path().apply {
            val y1 = photoTop + ph * 0.14f
            moveTo(photoLeft - 2f, y1 - notchSize * 0.7f)
            lineTo(photoLeft + notchSize, y1)
            lineTo(photoLeft - 2f, y1 + notchSize * 0.7f)
            close()

            val y2 = photoTop + ph * 0.19f
            moveTo(photoLeft - 2f, y2 - notchSize * 0.7f)
            lineTo(photoLeft + notchSize, y2)
            lineTo(photoLeft - 2f, y2 + notchSize * 0.7f)
            close()
        }
        c.drawPath(notchPath, gatePaint)

        // Subtle organic deckled darkroom edge marks along rebate
        val rng = Random(67)
        val dustPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2A2A30") }
        for (k in 0..24) {
            val mx = gateLeft + rng.nextFloat() * (gateRight - gateLeft)
            c.drawCircle(mx, gateTop + rebate * 0.45f, shortEdge * 0.0012f, dustPaint)
            c.drawCircle(mx, gateBottom - rebate * 0.45f, shortEdge * 0.0012f, dustPaint)
        }

        // Fine Swiss-grid museum typography below gate
        val footerTop = gateBottom + paperBottom * 0.24f
        val rulePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CFC8BC")
            strokeWidth = (shortEdge * 0.0014f).coerceAtLeast(1.5f)
        }
        c.drawLine(gateLeft, footerTop, gateRight, footerTop, rulePaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#18181B")
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textSize = paperBottom * 0.20f
            letterSpacing = 0.06f
        }
        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#6B665D")
            typeface = Typeface.MONOSPACE
            textSize = paperBottom * 0.135f
            letterSpacing = 0.04f
        }
        val rightMeta = Paint(metaPaint).apply { textAlign = Paint.Align.RIGHT }

        val row1Y = footerTop + paperBottom * 0.30f
        val row2Y = footerTop + paperBottom * 0.54f
        c.drawText(info.modelName.uppercase(Locale.US), gateLeft, row1Y, titlePaint)
        c.drawText("120 FORMAT · ${info.filmLabel.uppercase(Locale.US)}", gateLeft, row2Y, metaPaint)

        val specs = "${info.eq35mm}MM  ·  f/${"%.1f".format(info.aperture)}  ·  ${info.shutterText}  ·  ISO ${info.isoText}"
        val dateStr = SimpleDateFormat("yyyy / MM / dd", Locale.US).format(info.captureDate)
        c.drawText(specs, gateRight, row1Y, rightMeta)
        c.drawText("EDITION iSHOT  //  $dateStr", gateRight, row2Y, rightMeta)
        return FramedBitmapResult(out, RectF(photoLeft, photoTop, photoLeft + pw, photoTop + ph))
    }

    /**
     * Hand-drawn Darkroom Contact Sheet frame with red grease-pencil crop marks & lab codes.
     */
    private fun drawContactSheetFrame(photo: Bitmap, info: FrameExifInfo, cs: ColorSpace): FramedBitmapResult {
        val pw = photo.width
        val ph = photo.height
        val shortEdge = minOf(pw, ph)
        val side = (shortEdge * 0.085f).roundToInt()
        val top = (shortEdge * 0.105f).roundToInt()
        val bottom = (shortEdge * 0.165f).roundToInt()

        val out = createWideBitmap(pw + side * 2, ph + top + bottom, cs)
        val c = Canvas(out)
        c.drawColor(Color.parseColor("#111114"))
        drawFilmGrain(c, out.width, out.height, 0.25f)

        c.drawBitmap(photo, side.toFloat(), top.toFloat(), null)

        // Side vertical micro-sprockets
        val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#24242A") }
        val hW = side * 0.34f
        val hH = shortEdge * 0.032f
        var y = top.toFloat()
        while (y + hH < top + ph) {
            c.drawRoundRect(RectF(side * 0.26f, y, side * 0.26f + hW, y + hH), 6f, 6f, holePaint)
            c.drawRoundRect(RectF(out.width - side * 0.26f - hW, y, out.width - side * 0.26f, y + hH), 6f, 6f, holePaint)
            y += hH * 1.85f
        }

        // Hand-drawn red grease-pencil selection corner brackets (iconic darkroom proof mark)
        val crayonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D94436")
            style = Paint.Style.STROKE
            strokeWidth = (shortEdge * 0.0045f).coerceAtLeast(4f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val arm = shortEdge * 0.048f
        val pad = shortEdge * 0.012f
        val l = side - pad
        val t = top - pad
        val r = side + pw + pad
        val b = top + ph + pad
        // Top-left & bottom-right bold grease pencil marks
        c.drawLine(l, t + arm, l, t, crayonPaint)
        c.drawLine(l, t, l + arm, t, crayonPaint)
        c.drawLine(r - arm, t, r, t, crayonPaint)
        c.drawLine(r, t, r, t + arm, crayonPaint)
        c.drawLine(l, b - arm, l, b, crayonPaint)
        c.drawLine(l, b, l + arm, b, crayonPaint)
        c.drawLine(r - arm, b, r, b, crayonPaint)
        c.drawLine(r, b, r, b - arm, crayonPaint)

        // Top & bottom contact sheet lab stamps
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#A1A1AA")
            typeface = Typeface.MONOSPACE
            textSize = top * 0.23f
            letterSpacing = 0.08f
        }
        val redStamp = Paint(labelPaint).apply {
            color = Color.parseColor("#E05446")
            textAlign = Paint.Align.RIGHT
        }
        c.drawText("CONTACT PROOF  //  ${info.filmLabel.uppercase(Locale.US)}", side.toFloat(), top * 0.62f, labelPaint)
        c.drawText("SELECT ★ 14A", (side + pw).toFloat(), top * 0.62f, redStamp)

        val botTitle = Paint(labelPaint).apply {
            color = Color.parseColor("#F4EFE6")
            textSize = bottom * 0.19f
        }
        val botSub = Paint(labelPaint).apply {
            color = Color.parseColor("#8A8A94")
            textSize = bottom * 0.145f
        }
        val botY1 = top + ph + bottom * 0.44f
        val botY2 = top + ph + bottom * 0.72f
        c.drawText("${info.modelName}  ·  ${info.eq35mm}mm  f/${"%.1f".format(info.aperture)}", side.toFloat(), botY1, botTitle)
        c.drawText("EXP ${info.shutterText}  /  ISO ${info.isoText}  /  ${SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.US).format(info.captureDate)}", side.toFloat(), botY2, botSub)
        return FramedBitmapResult(out, RectF(side.toFloat(), top.toFloat(), (side + pw).toFloat(), (top + ph).toFloat()))
    }

    /**
     * Hand-drawn 135 Color Reversal Slide Mount (Kodachrome/Fujichrome cardboard mount).
     */
    private fun drawReversalSlideFrame(photo: Bitmap, info: FrameExifInfo, cs: ColorSpace): FramedBitmapResult {
        val pw = photo.width
        val ph = photo.height
        val shortEdge = minOf(pw, ph)
        val side = (shortEdge * 0.10f).roundToInt()
        val top = (shortEdge * 0.14f).roundToInt()
        val bottom = (shortEdge * 0.16f).roundToInt()

        val out = createWideBitmap(pw + side * 2, ph + top + bottom, cs)
        val c = Canvas(out)
        // Vintage warm archival cardboard tone
        c.drawColor(Color.parseColor("#EAE4D7"))
        drawFilmGrain(c, out.width, out.height, 0.18f)

        // Outer subtle double-embossed card border
        val embossLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FAF6EE")
            style = Paint.Style.STROKE
            strokeWidth = (shortEdge * 0.002f).coerceAtLeast(2f)
        }
        val embossDark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#C7BFB0")
            style = Paint.Style.STROKE
            strokeWidth = (shortEdge * 0.0025f).coerceAtLeast(2.5f)
        }
        val cardInset = shortEdge * 0.018f
        c.drawRoundRect(
            RectF(cardInset, cardInset, out.width - cardInset, out.height - cardInset),
            shortEdge * 0.02f, shortEdge * 0.02f, embossDark
        )

        // Recessed bevel window for the slide transparency
        val winRadius = shortEdge * 0.022f
        val winRect = RectF(side.toFloat(), top.toFloat(), (side + pw).toFloat(), (top + ph).toFloat())
        val shadowRect = RectF(winRect.left - 4f, winRect.top - 4f, winRect.right + 4f, winRect.bottom + 4f)
        c.drawRoundRect(shadowRect, winRadius, winRadius, embossDark)

        // Clip photo slightly with rounded slide corners
        val saveCount = c.save()
        val clipPath = android.graphics.Path().apply {
            addRoundRect(winRect, winRadius, winRadius, android.graphics.Path.Direction.CW)
        }
        c.clipPath(clipPath)
        c.drawBitmap(photo, side.toFloat(), top.toFloat(), null)
        c.restoreToCount(saveCount)
        c.drawRoundRect(winRect, winRadius, winRadius, embossLight)

        // Top classic red/gold reversal slide typography + decorative stripes
        val stripePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B83A2D")
            strokeWidth = (shortEdge * 0.004f).coerceAtLeast(3f)
        }
        c.drawLine(side.toFloat(), top * 0.34f, (side + pw * 0.24f), top * 0.34f, stripePaint)
        c.drawLine((side + pw * 0.76f), top * 0.34f, (side + pw).toFloat(), top * 0.34f, stripePaint)

        val topBrand = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B83A2D")
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = top * 0.21f
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.14f
        }
        val topSub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#787165")
            typeface = Typeface.MONOSPACE
            textSize = top * 0.135f
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.08f
        }
        c.drawText("COLOR REVERSAL SLIDE", out.width / 2f, top * 0.42f, topBrand)
        c.drawText("iSHOT LAB · ${info.filmLabel.uppercase(Locale.US)}", out.width / 2f, top * 0.70f, topSub)

        // Bottom stamped lab date + optical specs
        val stampPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2E3A59") // classic blue-black rubber stamp ink
            typeface = Typeface.MONOSPACE
            textSize = bottom * 0.165f
            letterSpacing = 0.05f
        }
        val stampRight = Paint(stampPaint).apply {
            color = Color.parseColor("#4A463E")
            textAlign = Paint.Align.RIGHT
        }
        val botY = top + ph + bottom * 0.56f
        val dateStamp = SimpleDateFormat("MMM dd ''yy", Locale.US).format(info.captureDate).uppercase(Locale.US)
        c.drawText("${info.modelName.uppercase(Locale.US)}  ·  $dateStamp", side.toFloat(), botY, stampPaint)
        c.drawText("${info.eq35mm}mm  f/${"%.1f".format(info.aperture)}  ${info.shutterText}  ISO ${info.isoText}", (side + pw).toFloat(), botY, stampRight)
        return FramedBitmapResult(out, RectF(side.toFloat(), top.toFloat(), (side + pw).toFloat(), (top + ph).toFloat()))
    }

    /**
     * Hand-drawn Optical Depth-of-Field Scale frame inspired by precision Leica/Zeiss lens barrels.
     */
    private fun drawOpticalScaleFrame(photo: Bitmap, info: FrameExifInfo, cs: ColorSpace): FramedBitmapResult {
        val pw = photo.width
        val ph = photo.height
        val shortEdge = minOf(pw, ph)
        val side = (shortEdge * 0.048f).roundToInt()
        val top = (shortEdge * 0.048f).roundToInt()
        val bottom = (shortEdge * 0.195f).roundToInt()

        val out = createWideBitmap(pw + side * 2, ph + top + bottom, cs)
        val c = Canvas(out)
        c.drawColor(Color.parseColor("#FBF9F5"))
        c.drawBitmap(photo, side.toFloat(), top.toFloat(), null)

        // Draw precision engraved focus / depth-of-field tick ruler directly under the photo
        val rulerY = top + ph + bottom * 0.30f
        val rulerLeft = side + pw * 0.10f
        val rulerRight = side + pw * 0.90f
        val rulerMid = (rulerLeft + rulerRight) / 2f

        val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B5AFA4")
            strokeWidth = (shortEdge * 0.0014f).coerceAtLeast(1.5f)
        }
        val majorTickPaint = Paint(tickPaint).apply {
            color = Color.parseColor("#2A2A2E")
            strokeWidth = (shortEdge * 0.002f).coerceAtLeast(2f)
        }
        c.drawLine(rulerLeft, rulerY, rulerRight, rulerY, tickPaint)

        val totalTicks = 40
        for (i in 0..totalTicks) {
            val tx = rulerLeft + (rulerRight - rulerLeft) * (i.toFloat() / totalTicks)
            val isCenter = i == totalTicks / 2
            val isMajor = i % 5 == 0
            val tickH = when {
                isCenter -> bottom * 0.14f
                isMajor -> bottom * 0.095f
                else -> bottom * 0.052f
            }
            val p = when {
                isCenter -> Paint(majorTickPaint).apply { color = Color.parseColor("#D94436") }
                isMajor -> majorTickPaint
                else -> tickPaint
            }
            c.drawLine(tx, rulerY - tickH * 0.5f, tx, rulerY + tickH * 0.5f, p)
        }

        // Center crimson index dot above scale
        val redDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#D94436") }
        c.drawCircle(rulerMid, rulerY - bottom * 0.13f, bottom * 0.028f, redDot)

        // Engraved aperture / model / specs below the ruler
        val footerArea = RectF(
            side.toFloat(),
            top + ph + bottom * 0.42f,
            (side + pw).toFloat(),
            out.height - bottom * 0.06f
        )
        drawFooterMeta(
            canvas = c,
            area = footerArea,
            info = info,
            primaryColor = Color.parseColor("#141417"),
            secondaryColor = Color.parseColor("#737069"),
            accentColor = Color.parseColor("#D94436")
        )
        return FramedBitmapResult(out, RectF(side.toFloat(), top.toFloat(), (side + pw).toFloat(), (top + ph).toFloat()))
    }

    private fun drawFooterMeta(
        canvas: Canvas,
        area: RectF,
        info: FrameExifInfo,
        primaryColor: Int,
        secondaryColor: Int,
        accentColor: Int
    ) {
        val h = area.height()
        val cy = area.centerY()

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryColor
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = h * 0.23f
            letterSpacing = 0.04f
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = secondaryColor
            typeface = Typeface.MONOSPACE
            textSize = h * 0.165f
            letterSpacing = 0.03f
        }

        // Left: Device Market Name + Film stock badge
        val leftX = area.left
        canvas.drawText(info.modelName, leftX, cy - h * 0.05f, titlePaint)

        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
        val dotR = h * 0.045f
        val subY = cy + h * 0.21f
        canvas.drawCircle(leftX + dotR, subY - dotR * 1.1f, dotR, dotPaint)
        canvas.drawText("iShot · ${info.filmLabel}", leftX + dotR * 3.2f, subY, subPaint)

        // Right: Optical specs + date
        val specsText = "${info.eq35mm}mm  f/${"%.1f".format(info.aperture)}  ${info.shutterText}  ISO ${info.isoText}"
        val dateText = SimpleDateFormat("yyyy.MM.dd  HH:mm", Locale.US).format(info.captureDate)

        val rightTitlePaint = Paint(titlePaint).apply {
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.MONOSPACE
            textSize = h * 0.185f
        }
        val rightSubPaint = Paint(subPaint).apply {
            textAlign = Paint.Align.RIGHT
            textSize = h * 0.155f
        }
        canvas.drawText(specsText, area.right, cy - h * 0.05f, rightTitlePaint)
        canvas.drawText(dateText, area.right, subY, rightSubPaint)
    }

    private fun drawPolaroidFooter(canvas: Canvas, area: RectF, info: FrameExifInfo) {
        val h = area.height()
        val cy = area.centerY()
        val mainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2A2A2E")
            typeface = Typeface.MONOSPACE
            textSize = h * 0.125f
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.06f
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#7D7B74")
            typeface = Typeface.MONOSPACE
            textSize = h * 0.095f
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.05f
        }
        val line1 = "${info.modelName}  ·  ${info.filmLabel}"
        val line2 = "${info.eq35mm}mm  f/${"%.1f".format(info.aperture)}  ${info.shutterText}  ISO ${info.isoText}  ·  ${
            SimpleDateFormat("yyyy.MM.dd", Locale.US).format(info.captureDate)
        }"
        canvas.drawText(line1, area.centerX(), cy - h * 0.04f, mainPaint)
        canvas.drawText(line2, area.centerX(), cy + h * 0.15f, subPaint)
    }

    private fun drawSignature(
        context: Context,
        bitmap: Bitmap,
        config: SignatureConfig,
        frameStyle: FrameStyle
    ) {
        val canvas = Canvas(bitmap)
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val shortEdge = minOf(w, h)

        val typeface = loadSignatureTypeface(context, config.font)
        val normX = (config.anchor.baseX + config.offsetX).coerceIn(0.06f, 0.94f)
        val normY = (config.anchor.baseY + config.offsetY).coerceIn(0.06f, 0.95f)
        val posX = w * normX
        val posY = h * normY

        // Sample local background luminance around signature position so ink color always stays legible
        val isBrightBg = sampleIsBrightBackground(bitmap, posX.roundToInt(), posY.roundToInt(), frameStyle)
        val inkColor = if (isBrightBg) Color.parseColor("#1A1A1E") else Color.parseColor("#FAF6EE")
        val shadowColor = if (isBrightBg) Color.argb(30, 0, 0, 0) else Color.argb(115, 0, 0, 0)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface
            textSize = shortEdge * 0.056f * config.scale.coerceIn(0.6f, 1.8f)
            color = inkColor
            alpha = (config.alpha.coerceIn(0.3f, 1f) * 255f).roundToInt()
            textAlign = when (config.anchor) {
                SignatureAnchor.BOTTOM_LEFT, SignatureAnchor.TOP_LEFT -> Paint.Align.LEFT
                SignatureAnchor.BOTTOM_RIGHT, SignatureAnchor.TOP_RIGHT -> Paint.Align.RIGHT
                SignatureAnchor.BOTTOM_CENTER -> Paint.Align.CENTER
            }
            setShadowLayer(shortEdge * 0.004f, 0f, shortEdge * 0.002f, shadowColor)
        }

        // Clamp horizontal draw coordinate so signature never clips off edges
        val textWidth = textPaint.measureText(config.text)
        val margin = w * 0.04f
        val safeX = when (textPaint.textAlign) {
            Paint.Align.LEFT -> posX.coerceIn(margin, (w - margin - textWidth).coerceAtLeast(margin))
            Paint.Align.RIGHT -> posX.coerceIn((margin + textWidth).coerceAtMost(w - margin), w - margin)
            Paint.Align.CENTER -> posX.coerceIn(margin + textWidth / 2f, (w - margin - textWidth / 2f).coerceAtLeast(margin))
        }
        val safeY = posY.coerceIn(textPaint.textSize * 1.1f, h - margin * 0.6f)
        canvas.drawText(config.text, safeX, safeY, textPaint)
    }

    private fun sampleIsBrightBackground(bitmap: Bitmap, cx: Int, cy: Int, frameStyle: FrameStyle): Boolean {
        val sx = cx.coerceIn(0, bitmap.width - 1)
        val sy = cy.coerceIn(0, bitmap.height - 1)
        var lumSum = 0.0
        var count = 0
        for (dx in -20..20 step 10) {
            for (dy in -20..20 step 10) {
                val px = (sx + dx).coerceIn(0, bitmap.width - 1)
                val py = (sy + dy).coerceIn(0, bitmap.height - 1)
                val c = bitmap.getPixel(px, py)
                val lum = 0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)
                lumSum += lum
                count++
            }
        }
        val avgLum = if (count > 0) lumSum / count else if (frameStyle == FrameStyle.GALLERY_WHITE) 240.0 else 40.0
        return avgLum > 165.0
    }

    private fun readExifOrientation(jpegBytes: ByteArray): Int {
        return runCatching {
            ExifInterface(ByteArrayInputStream(jpegBytes)).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }

    private fun applyOrientation(bitmap: Bitmap, orientation: Int, cs: ColorSpace): Bitmap {
        if (orientation == ExifInterface.ORIENTATION_NORMAL || orientation == ExifInterface.ORIENTATION_UNDEFINED) {
            return bitmap
        }
        val matrix = orientationMatrix(orientation) ?: return bitmap
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated.colorSpace == cs) return rotated
        val wide = createWideBitmap(rotated.width, rotated.height, cs)
        Canvas(wide).drawBitmap(rotated, 0f, 0f, null)
        rotated.recycle()
        return wide
    }

    private fun applyOrientationRaw(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = orientationMatrix(orientation) ?: return bitmap
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun orientationMatrix(orientation: Int): Matrix? {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return null
        }
        return matrix
    }
}
