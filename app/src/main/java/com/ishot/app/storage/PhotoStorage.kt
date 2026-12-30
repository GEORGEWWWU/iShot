package com.ishot.app.storage

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import com.ishot.app.camera.CameraCapabilities
import com.ishot.app.camera.CaptureSettings
import com.ishot.app.camera.ExposureScales
import com.ishot.app.camera.PhysicalLensSpec
import com.ishot.app.camera.SavedPhotoResult
import com.ishot.app.render.FilmPhotoProcessor
import com.ishot.app.render.FrameExifInfo
import com.ishot.app.render.FrameStyle
import com.ishot.app.render.StudioConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

object PhotoStorage {
    private const val TAG = "iShotStorage"
    private const val RELATIVE_DIR = "DCIM/iShot"

    fun saveJpegWithExif(
        context: Context,
        jpegBytes: ByteArray,
        captureResult: TotalCaptureResult?,
        underExposedBytes: ByteArray? = null,
        underExposedResult: TotalCaptureResult? = null,
        capabilities: CameraCapabilities,
        settings: CaptureSettings,
        studio: StudioConfig,
        screenPortraitAspect: Float = 9f / 19.8f
    ): SavedPhotoResult {
        val now = Date()
        val fileName = "ISHOT_${SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(now)}.jpg"
        val tempFile = File(context.cacheDir, "tmp_$fileName")

        try {
            val activePhysicalId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                captureResult?.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)
            } else {
                null
            }
            val lensSpec: PhysicalLensSpec = activePhysicalId
                ?.let { capabilities.physicalLenses[it] }
                ?: capabilities.defaultLensSpec

            val actualIso = captureResult?.get(CaptureResult.SENSOR_SENSITIVITY)
            val actualExposureNs = captureResult?.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            val actualAperture = captureResult?.get(CaptureResult.LENS_APERTURE) ?: lensSpec.aperture
            val actualFocalMm = captureResult?.get(CaptureResult.LENS_FOCAL_LENGTH) ?: lensSpec.focalLengthMm
            val eq35mm = lensSpec.eq35mm
            val marketModel = DeviceModelResolver.getMarketModel()

            // Compute exact physical exposure ratio between base frame and hardware underexposed frame
            val underIso = underExposedResult?.get(CaptureResult.SENSOR_SENSITIVITY)
            val underExpNs = underExposedResult?.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            val physicalExposureRatio = if (
                underExposedBytes != null &&
                actualIso != null && actualExposureNs != null &&
                underIso != null && underExpNs != null &&
                underIso > 0 && underExpNs > 0L
            ) {
                ((actualExposureNs.toDouble() * actualIso.toDouble()) /
                    (underExpNs.toDouble() * underIso.toDouble())).toFloat()
            } else if (underExposedBytes != null) {
                5.0f
            } else {
                1.0f
            }

            val hasDualBracket = settings.proXdrEnabled && underExposedBytes != null && physicalExposureRatio > 1.35f
            val needsProcess = FilmPhotoProcessor.needsPixelProcessing(studio) || hasDualBracket

            val finalBytes = if (needsProcess) {
                val frameInfo = FrameExifInfo(
                    modelName = marketModel,
                    eq35mm = eq35mm,
                    aperture = actualAperture,
                    shutterText = ExposureScales.formatShutter(actualExposureNs),
                    isoText = actualIso?.toString() ?: "--",
                    filmLabel = studio.filter.preset.displayName,
                    captureDate = now
                )
                FilmPhotoProcessor.processJpeg(
                    context = context,
                    rawJpegBytes = jpegBytes,
                    studio = studio,
                    exifInfo = frameInfo,
                    proXdrEnabled = settings.proXdrEnabled,
                    underExposedBytes = underExposedBytes,
                    physicalExposureRatio = physicalExposureRatio,
                    screenPortraitAspect = screenPortraitAspect
                )
            } else {
                jpegBytes
            }

            // Extract Ultra HDR / ProXDR Gainmap tail from finalBytes (works for BOTH raw passthrough AND framed/filtered outputs!)
            val hdrSplit = UltraHdrExifHelper.extractGainmapTail(finalBytes)
            tempFile.writeBytes(finalBytes)

            // Write verified hardware EXIF metadata from TotalCaptureResult
            val exif = ExifInterface(tempFile.absolutePath)
            val dateTimeStr = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(now)
            val subSecStr = SimpleDateFormat("SSS", Locale.US).format(now)

            exif.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
            exif.setAttribute(ExifInterface.TAG_MODEL, marketModel)
            exif.setAttribute(ExifInterface.TAG_SOFTWARE, "iShot")
            exif.setAttribute(ExifInterface.TAG_DATETIME, dateTimeStr)
            exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, dateTimeStr)
            exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, dateTimeStr)
            exif.setAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, subSecStr)

            if (needsProcess) {
                // Pixel-processed output is already upright
                exif.setAttribute(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL.toString()
                )
            }

            if (actualIso != null && actualIso > 0) {
                exif.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, actualIso.toString())
            }
            if (actualExposureNs != null && actualExposureNs > 0L) {
                val exposureSec = actualExposureNs / 1_000_000_000.0
                exif.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, String.format(Locale.US, "%.8f", exposureSec))
            }
            if (actualAperture > 0f) {
                exif.setAttribute(ExifInterface.TAG_F_NUMBER, String.format(Locale.US, "%.2f", actualAperture))
            }
            if (actualFocalMm > 0f) {
                val focalNum = (actualFocalMm * 100f).roundToInt()
                exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH, "$focalNum/100")
            }
            if (eq35mm > 0) {
                exif.setAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM, eq35mm.toString())
            }

            val comment = buildString {
                append("iShot|film=").append(studio.filter.preset.shortName)
                append("|frame=").append(studio.frame.name)
                if (!activePhysicalId.isNullOrEmpty()) append("|phys=").append(activePhysicalId)
                append("|zoom=").append(String.format(Locale.US, "%.2fx", settings.zoomRatio))
                append("|mode=").append(settings.exposureMode.label)
            }
            exif.setAttribute(ExifInterface.TAG_USER_COMMENT, comment)
            exif.saveAttributes()

            // Preserve native Ultra HDR / ProXDR Gainmap across ALL frames, filters, and signatures
            val hasProXdr = if (hdrSplit.gainmapTail != null) {
                UltraHdrExifHelper.restoreGainmapAndFixMpf(tempFile, hdrSplit.gainmapTail)
            } else {
                false
            }

            // Read actual decoded bounds and build compact thumbnail for viewfinder dock
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tempFile.absolutePath, bounds)
            val imgWidth = bounds.outWidth
            val imgHeight = bounds.outHeight
            val thumb = decodeThumbnail(tempFile.absolutePath, imgWidth, imgHeight)

            // Save to MediaStore DCIM/iShot without requiring storage permissions
            val resolver = context.contentResolver
            val contentValues = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, RELATIVE_DIR)
                put(MediaStore.Images.Media.DATE_TAKEN, now.time)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }

            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
                ?: throw IllegalStateException("MediaStore insert returned null")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    tempFile.inputStream().use { input ->
                        input.copyTo(out)
                    }
                } ?: throw IllegalStateException("Failed to open MediaStore output stream")

                val doneValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }

            val summary = buildString {
                if (hasProXdr) append("ProXDR · ")
                append(studio.filter.preset.displayName)
                append(" · ${eq35mm}mm")
                append(" · f/${"%.1f".format(actualAperture)}")
                append(" · ${ExposureScales.formatShutter(actualExposureNs)}")
                append(" · ISO ${actualIso ?: "--"}")
            }

            Log.i(TAG, "Saved $fileName model=$marketModel proXdr=$hasProXdr frame=${studio.frame} ($summary)")
            return SavedPhotoResult(
                uri = uri,
                displayName = fileName,
                width = imgWidth,
                height = imgHeight,
                exifSummary = summary,
                isProXdr = hasProXdr,
                thumbnail = thumb
            )
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    private fun decodeThumbnail(path: String, w: Int, h: Int): Bitmap? {
        return runCatching {
            val target = 180
            var sample = 1
            while ((w / sample) > target * 2 && (h / sample) > target * 2) {
                sample *= 2
            }
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
    }
}
