package com.ishot.app

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Log
import android.util.Size
import kotlin.math.hypot
import kotlin.math.roundToInt

object Camera2Probe {
    const val TAG = "iShotProbe"

    fun runProbe(context: Context): String {
        val sb = StringBuilder()
        sb.appendLine("=== iShot Camera2 Hardware Probe ===")
        sb.appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (SDK ${Build.VERSION.SDK_INT}, Android ${Build.VERSION.RELEASE})")

        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val topLevelIds = manager.cameraIdList.toList()
        sb.appendLine("Top-level Camera IDs (${topLevelIds.size}): $topLevelIds")

        val inspectedIds = LinkedHashSet<String>()
        val physicalOnlyIds = LinkedHashSet<String>()

        for (id in topLevelIds) {
            inspectedIds.add(id)
            runCatching {
                val chars = manager.getCameraCharacteristics(id)
                chars.physicalCameraIds.forEach { pid ->
                    if (pid !in topLevelIds) physicalOnlyIds.add(pid)
                }
            }
        }
        sb.appendLine("Hidden/Physical-only IDs referenced by logical cameras: $physicalOnlyIds")
        sb.appendLine()

        val allIds = topLevelIds + physicalOnlyIds
        for (id in allIds) {
            val isTopLevel = id in topLevelIds
            sb.appendLine("----------------------------------------")
            sb.appendLine("Camera ID: $id (${if (isTopLevel) "Top-Level" else "Physical-Sub"})")
            try {
                val c = manager.getCameraCharacteristics(id)
                val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
                    CameraCharacteristics.LENS_FACING_BACK -> "BACK"
                    CameraCharacteristics.LENS_FACING_FRONT -> "FRONT"
                    CameraCharacteristics.LENS_FACING_EXTERNAL -> "EXTERNAL"
                    else -> "UNKNOWN"
                }
                val hwLevel = when (c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
                    CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
                    else -> "UNKNOWN"
                }
                sb.appendLine("  Facing: $facing | HW Level: $hwLevel")

                val focalLengths = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList() ?: emptyList()
                val apertures = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.toList() ?: emptyList()
                val sensorSize = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                val pixelArray = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)

                val eq35mm = if (sensorSize != null && focalLengths.isNotEmpty() && sensorSize.width > 0f && sensorSize.height > 0f) {
                    val diag = hypot(sensorSize.width.toDouble(), sensorSize.height.toDouble())
                    val cropFactor = 43.2666 / diag
                    focalLengths.map { "${(it * cropFactor).roundToInt()}mm" }
                } else emptyList()

                sb.appendLine("  Focal Lengths: ${focalLengths.joinToString { "${it}mm" }} (35mm eq: $eq35mm)")
                sb.appendLine("  Apertures: ${apertures.joinToString { "f/$it" }}")
                sb.appendLine("  Sensor Size: ${sensorSize?.let { "${"%.2f".format(it.width)}x${"%.2f".format(it.height)}mm" } ?: "N/A"} | Pixel Array: ${pixelArray?.let { "${it.width}x${it.height}" } ?: "N/A"}")

                val isoRange = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
                val expRange = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
                val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
                } else null
                sb.appendLine("  ISO Range: $isoRange | Exposure(ns): $expRange")
                sb.appendLine("  Zoom Ratio Range: $zoomRange")

                val physicalIds = c.physicalCameraIds
                if (physicalIds.isNotEmpty()) {
                    sb.appendLine("  Physical Camera IDs: $physicalIds")
                }

                val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toSet() ?: emptySet()
                val capNames = buildList {
                    if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in caps) add("MANUAL_SENSOR")
                    if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING in caps) add("MANUAL_POST")
                    if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW in caps) add("RAW")
                    if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA in caps) add("LOGICAL_MULTI")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR in caps
                    ) add("ULTRA_HIGH_RES")
                }
                sb.appendLine("  Key Capabilities: $capNames")

                val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val jpegSizes = map?.getOutputSizes(ImageFormat.JPEG)?.sortedByDescending { it.width * it.height } ?: emptyList()
                val rawSizes = map?.getOutputSizes(ImageFormat.RAW_SENSOR)?.sortedByDescending { it.width * it.height } ?: emptyList()
                sb.appendLine("  Std Max JPEG: ${formatTopSizes(jpegSizes)}")
                if (rawSizes.isNotEmpty()) {
                    sb.appendLine("  Std Max RAW: ${formatTopSizes(rawSizes)}")
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val maxMap = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
                    val maxJpeg = maxMap?.getOutputSizes(ImageFormat.JPEG)?.sortedByDescending { it.width * it.height } ?: emptyList()
                    val maxRaw = maxMap?.getOutputSizes(ImageFormat.RAW_SENSOR)?.sortedByDescending { it.width * it.height } ?: emptyList()
                    if (maxJpeg.isNotEmpty()) {
                        sb.appendLine("  MAX_RES JPEG: ${formatTopSizes(maxJpeg)}")
                    }
                    if (maxRaw.isNotEmpty()) {
                        sb.appendLine("  MAX_RES RAW: ${formatTopSizes(maxRaw)}")
                    }
                }
            } catch (e: Exception) {
                sb.appendLine("  ERROR reading characteristics: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        sb.appendLine("=== END PROBE ===")

        val report = sb.toString()
        report.lines().forEach { line -> Log.i(TAG, line) }
        return report
    }

    private fun formatTopSizes(sizes: List<Size>): String {
        if (sizes.isEmpty()) return "None"
        return sizes.take(3).joinToString(", ") {
            val mp = (it.width.toDouble() * it.height.toDouble()) / 1_000_000.0
            "${it.width}x${it.height}(${"%.1f".format(mp)}MP)"
        }
    }
}
