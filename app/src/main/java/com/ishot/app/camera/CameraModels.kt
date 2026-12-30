package com.ishot.app.camera

import android.graphics.Bitmap
import android.net.Uri
import android.util.Range
import android.util.Rational
import android.util.Size
import kotlin.math.abs
import kotlin.math.roundToInt

enum class ExposureMode(val label: String) {
    AUTO("AUTO"),
    MANUAL("M")
}

enum class LensFacingMode(val label: String) {
    BACK("后置"),
    FRONT("前置")
}

data class ZoomPreset(
    val ratio: Float,
    val label: String
)

data class PhysicalLensSpec(
    val id: String,
    val focalLengthMm: Float,
    val eq35mm: Int,
    val aperture: Float
)

data class CameraCapabilities(
    val cameraId: String,
    val facing: LensFacingMode,
    val sensorOrientation: Int,
    val maxJpegSize: Size,
    val previewSize: Size,
    val isoRange: Range<Int>,
    val exposureTimeRangeNs: Range<Long>,
    val evRange: Range<Int>,
    val evStep: Rational,
    val zoomRange: Range<Float>,
    val supportsManualSensor: Boolean,
    val supportsUltraHdr: Boolean,
    val maxJpegRSize: Size?,
    val recommendedHdrProfile: Long,
    val physicalLenses: Map<String, PhysicalLensSpec>,
    val defaultLensSpec: PhysicalLensSpec,
    val zoomPresets: List<ZoomPreset>
)

data class CaptureSettings(
    val exposureMode: ExposureMode = ExposureMode.AUTO,
    val evSteps: Int = 0,
    val manualIso: Int = 200,
    val manualExposureNs: Long = 10_000_000L, // 1/100s
    val zoomRatio: Float = 1.0f,
    val proXdrEnabled: Boolean = true
)

data class LiveTelemetry(
    val activePhysicalId: String? = null,
    val iso: Int? = null,
    val exposureTimeNs: Long? = null,
    val focalLengthMm: Float? = null,
    val eq35mm: Int? = null,
    val aperture: Float? = null
)

data class SavedPhotoResult(
    val uri: Uri,
    val displayName: String,
    val width: Int,
    val height: Int,
    val exifSummary: String,
    val isProXdr: Boolean = false,
    val thumbnail: Bitmap? = null,
    val savedAtMs: Long = System.currentTimeMillis()
)

object ExposureScales {
    val standardIsos: List<Int> = listOf(
        50, 100, 125, 160, 200, 250, 320, 400, 500, 640,
        800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400,
        8000, 10000, 12800, 16000, 19200
    )

    // Standard shutter speeds in nanoseconds (from 1/8000s to 8s)
    val standardShutterNs: List<Long> = listOf(
        125_000L,         // 1/8000s
        250_000L,         // 1/4000s
        500_000L,         // 1/2000s
        1_000_000L,       // 1/1000s
        2_000_000L,       // 1/500s
        4_000_000L,       // 1/250s
        8_000_000L,       // 1/125s
        16_666_667L,      // 1/60s
        33_333_333L,      // 1/30s
        66_666_667L,      // 1/15s
        125_000_000L,     // 1/8s
        250_000_000L,     // 1/4s
        500_000_000L,     // 1/2s
        1_000_000_000L,   // 1s
        2_000_000_000L,   // 2s
        4_000_000_000L,   // 4s
        8_000_000_000L    // 8s
    )

    fun availableIsos(range: Range<Int>): List<Int> {
        val filtered = standardIsos.filter { it in range.lower..range.upper }
        return if (filtered.isNotEmpty()) filtered else listOf(range.lower, range.upper).distinct()
    }

    fun availableShutters(range: Range<Long>): List<Long> {
        val filtered = standardShutterNs.filter { it in range.lower..range.upper }
        return if (filtered.isNotEmpty()) filtered else listOf(range.lower, range.upper).distinct()
    }

    fun nearestIso(target: Int, options: List<Int>): Int {
        return options.minByOrNull { abs(it - target) } ?: target
    }

    fun nearestShutter(targetNs: Long, options: List<Long>): Long {
        return options.minByOrNull { abs(it - targetNs) } ?: targetNs
    }

    fun formatShutter(exposureNs: Long?): String {
        if (exposureNs == null || exposureNs <= 0L) return "--"
        val sec = exposureNs / 1_000_000_000.0
        return if (sec >= 0.95) {
            if (sec >= 10.0) "${sec.roundToInt()}s" else "${"%.1f".format(sec)}s"
        } else {
            val denom = (1.0 / sec).roundToInt().coerceAtLeast(1)
            "1/${denom}s"
        }
    }

    fun formatEv(steps: Int, step: Rational): String {
        val value = steps * step.toFloat()
        return when {
            abs(value) < 0.05f -> "0.0 EV"
            value > 0f -> "+${"%.1f".format(value)} EV"
            else -> "${"%.1f".format(value)} EV"
        }
    }
}
