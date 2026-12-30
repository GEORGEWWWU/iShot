package com.ishot.app.camera

import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageFormat
import android.provider.MediaStore
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.DynamicRangeProfiles
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Rational
import android.util.Size
import android.view.Surface
import com.ishot.app.render.StudioConfig
import com.ishot.app.storage.PhotoStorage
import com.ishot.app.storage.SettingsStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

class Camera2Controller(private val context: Context) {

    companion object {
        private const val TAG = "iShotCamera2"
        private const val TELEMETRY_INTERVAL_MS = 280L
        private const val ZOOM_COALESCE_MS = 16L
    }

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val settingsStore = SettingsStore(context)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewSurfaceTexture: SurfaceTexture? = null
    private var previewSurface: Surface? = null
    private var activeArraySize: Rect? = null

    private var currentFacing: LensFacingMode = LensFacingMode.BACK
    private var lastTelemetryUptimeMs: Long = 0L
    private var isOpeningCamera: Boolean = false
    private var openedCameraId: String? = null
    private var sessionUsingProXdr: Boolean = false
    private var optimalPreviewFpsRange: Range<Int>? = null
    private val zoomUpdateScheduled = AtomicBoolean(false)

    private val _isSleeping = MutableStateFlow(false)
    val isSleeping: StateFlow<Boolean> = _isSleeping.asStateFlow()

    private val _deviceOrientationDeg = MutableStateFlow(0)
    val deviceOrientationDeg: StateFlow<Int> = _deviceOrientationDeg.asStateFlow()

    private var pendingImageChannel: Channel<ByteArray>? = null
    private var resetFocusRunnable: Runnable? = null
    private var activeAfRegion: MeteringRectangle? = null

    private val _capabilities = MutableStateFlow<CameraCapabilities?>(null)
    val capabilities: StateFlow<CameraCapabilities?> = _capabilities.asStateFlow()

    private val _settings = MutableStateFlow(
        CaptureSettings(proXdrEnabled = settingsStore.loadProXdrEnabled())
    )
    val settings: StateFlow<CaptureSettings> = _settings.asStateFlow()

    private val _telemetry = MutableStateFlow(LiveTelemetry())
    val telemetry: StateFlow<LiveTelemetry> = _telemetry.asStateFlow()

    private val _isCapturing = MutableStateFlow(false)
    val isCapturing: StateFlow<Boolean> = _isCapturing.asStateFlow()

    private val _isDeveloping = MutableStateFlow(false)
    val isDeveloping: StateFlow<Boolean> = _isDeveloping.asStateFlow()

    private val _studioConfig = MutableStateFlow(settingsStore.loadStudioConfig())
    val studioConfig: StateFlow<StudioConfig> = _studioConfig.asStateFlow()

    private val _lastSavedPhoto = MutableStateFlow<SavedPhotoResult?>(null)
    val lastSavedPhoto: StateFlow<SavedPhotoResult?> = _lastSavedPhoto.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    fun updateStudioConfig(transform: (StudioConfig) -> StudioConfig) {
        val updated = transform(_studioConfig.value)
        _studioConfig.value = updated
        settingsStore.saveStudioConfig(updated)
    }

    /**
     * Checks whether the cached thumbnail's MediaStore URI still exists and is NOT trashed/deleted.
     * ColorOS moves deleted photos to recycle bin (IS_TRASHED=1), so we strictly filter IS_TRASHED=0.
     */
    fun validateLastSavedPhoto() {
        ioScope.launch {
            val current = _lastSavedPhoto.value
            val resolver = context.contentResolver
            if (current != null) {
                val stillValid = runCatching {
                    val cols = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        arrayOf(
                            MediaStore.Images.Media._ID,
                            MediaStore.MediaColumns.IS_TRASHED,
                            MediaStore.MediaColumns.IS_PENDING
                        )
                    } else {
                        arrayOf(MediaStore.Images.Media._ID, MediaStore.MediaColumns.IS_PENDING)
                    }
                    val activeInStore = resolver.query(current.uri, cols, null, null, null)?.use { c ->
                        if (!c.moveToFirst()) {
                            false
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            c.getInt(1) == 0 && c.getInt(2) == 0
                        } else {
                            c.getInt(1) == 0
                        }
                    } ?: false
                    if (!activeInStore) {
                        false
                    } else {
                        // Also verify underlying file descriptor is actually readable
                        resolver.openFileDescriptor(current.uri, "r")?.use { true } ?: false
                    }
                }.getOrDefault(false)
                if (stillValid) return@launch
            }

            // Current photo was deleted/trashed (or not yet loaded); query newest active image in DCIM/iShot
            val latest = runCatching {
                val projection = arrayOf(
                    MediaStore.Images.Media._ID,
                    MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.Images.Media.WIDTH,
                    MediaStore.Images.Media.HEIGHT
                )
                val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.IS_TRASHED} = 0 AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
                } else {
                    "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
                }
                val args = arrayOf("%DCIM/iShot%")
                val sort = "${MediaStore.Images.Media.DATE_ADDED} DESC"
                resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, selection, args, sort)?.use { cursor ->
                    while (cursor.moveToFirst() || cursor.moveToNext()) {
                        val id = cursor.getLong(0)
                        val name = cursor.getString(1) ?: "iShot.jpg"
                        val w = cursor.getInt(2)
                        val h = cursor.getInt(3)
                        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                        val thumb = runCatching {
                            resolver.openInputStream(uri)?.use { stream ->
                                val opts = BitmapFactory.Options().apply { inSampleSize = 16 }
                                BitmapFactory.decodeStream(stream, null, opts)
                            }
                        }.getOrNull()
                        if (thumb != null) {
                            return@use SavedPhotoResult(
                                uri = uri,
                                displayName = name,
                                width = w,
                                height = h,
                                exifSummary = "",
                                thumbnail = thumb
                            )
                        }
                        if (!cursor.moveToNext()) break
                    }
                    null
                }
            }.getOrNull()

            _lastSavedPhoto.value = latest
        }
    }

    fun updateDeviceOrientation(orientationDegrees: Int) {
        if (orientationDegrees == -1) return
        // Use hysteresis (55 deg threshold) for instant, jitter-free rotation detection
        val current = _deviceOrientationDeg.value
        val diff = kotlin.math.abs(orientationDegrees - current).let { if (it > 180) 360 - it else it }
        if (diff >= 55) {
            val snapped = ((orientationDegrees + 45) / 90 * 90) % 360
            if (current != snapped) {
                _deviceOrientationDeg.value = snapped
            }
        }
    }

    fun start(surfaceTexture: SurfaceTexture) {
        ensureBackgroundThread()
        cameraHandler?.post {
            _isSleeping.value = false
            if (previewSurfaceTexture === surfaceTexture && (cameraDevice != null || isOpeningCamera)) {
                return@post
            }
            closeCameraInternal()
            previewSurfaceTexture = surfaceTexture
            openSelectedCamera()
        }
    }

    /**
     * Powers down the camera sensor & ISP to prevent heating while idle or on Settings screen,
     * keeping the TextureView SurfaceTexture reference ready for instant wake.
     */
    fun sleepCamera() {
        cameraHandler?.post {
            if (_isSleeping.value && cameraDevice == null) return@post
            _isSleeping.value = true
            closeCameraInternal()
            Log.i(TAG, "Camera entered power-saving sleep mode")
        }
    }

    fun wakeCamera() {
        ensureBackgroundThread()
        cameraHandler?.post {
            if (!_isSleeping.value && (cameraDevice != null || isOpeningCamera)) return@post
            _isSleeping.value = false
            if (previewSurfaceTexture != null) {
                closeCameraInternal()
                openSelectedCamera()
                Log.i(TAG, "Camera woke up from sleep mode")
            }
        }
    }

    fun stop() {
        cameraHandler?.post {
            _isSleeping.value = false
            previewSurfaceTexture = null
            closeCameraInternal()
        }
    }

    fun release() {
        val handler = cameraHandler
        if (handler != null) {
            handler.post {
                previewSurfaceTexture = null
                closeCameraInternal()
                stopBackgroundThread()
            }
        } else {
            stopBackgroundThread()
        }
        ioScope.cancel()
    }

    fun switchCamera() {
        cameraHandler?.post {
            currentFacing = if (currentFacing == LensFacingMode.BACK) {
                LensFacingMode.FRONT
            } else {
                LensFacingMode.BACK
            }
            activeAfRegion = null
            _settings.value = _settings.value.copy(
                exposureMode = ExposureMode.AUTO,
                evSteps = 0,
                zoomRatio = 1.0f
            )
            closeCameraInternal()
            openSelectedCamera()
        }
    }

    fun setZoomRatio(ratio: Float) {
        val caps = _capabilities.value ?: return
        val maxUsableZoom = caps.zoomRange.upper.coerceAtMost(15.0f)
        val clamped = ratio.coerceIn(caps.zoomRange.lower, maxUsableZoom)
        if (abs(_settings.value.zoomRatio - clamped) < 0.005f) return
        _settings.value = _settings.value.copy(zoomRatio = clamped)
        if (zoomUpdateScheduled.compareAndSet(false, true)) {
            cameraHandler?.postDelayed({
                zoomUpdateScheduled.set(false)
                updateRepeatingPreview()
            }, ZOOM_COALESCE_MS)
        }
    }

    fun setProXdrEnabled(enabled: Boolean) {
        if (_settings.value.proXdrEnabled == enabled) return
        _settings.value = _settings.value.copy(proXdrEnabled = enabled)
        settingsStore.saveProXdrEnabled(enabled)
    }

    fun setExposureMode(mode: ExposureMode) {
        val caps = _capabilities.value ?: return
        if (mode == ExposureMode.MANUAL && !caps.supportsManualSensor) {
            _statusMessage.value = "当前镜头不支持手动曝光"
            return
        }
        val current = _settings.value
        val updated = if (mode == ExposureMode.MANUAL) {
            // Seed manual ISO & shutter from live auto-exposure telemetry to avoid exposure jump
            val live = _telemetry.value
            val isoOptions = ExposureScales.availableIsos(caps.isoRange)
            val shutterOptions = ExposureScales.availableShutters(caps.exposureTimeRangeNs)
            val seedIso = live.iso?.let { ExposureScales.nearestIso(it, isoOptions) }
                ?: ExposureScales.nearestIso(current.manualIso, isoOptions)
            val seedShutter = live.exposureTimeNs?.let { ExposureScales.nearestShutter(it, shutterOptions) }
                ?: ExposureScales.nearestShutter(current.manualExposureNs, shutterOptions)
            current.copy(
                exposureMode = ExposureMode.MANUAL,
                manualIso = seedIso,
                manualExposureNs = seedShutter
            )
        } else {
            current.copy(exposureMode = ExposureMode.AUTO)
        }
        _settings.value = updated
        cameraHandler?.post { updateRepeatingPreview() }
    }

    fun setEvSteps(steps: Int) {
        val caps = _capabilities.value ?: return
        val clamped = steps.coerceIn(caps.evRange.lower, caps.evRange.upper)
        _settings.value = _settings.value.copy(
            exposureMode = ExposureMode.AUTO,
            evSteps = clamped
        )
        cameraHandler?.post { updateRepeatingPreview() }
    }

    fun setManualIso(iso: Int) {
        val caps = _capabilities.value ?: return
        val clamped = iso.coerceIn(caps.isoRange.lower, caps.isoRange.upper)
        _settings.value = _settings.value.copy(
            exposureMode = ExposureMode.MANUAL,
            manualIso = clamped
        )
        cameraHandler?.post { updateRepeatingPreview() }
    }

    fun setManualExposureNs(exposureNs: Long) {
        val caps = _capabilities.value ?: return
        val clamped = exposureNs.coerceIn(caps.exposureTimeRangeNs.lower, caps.exposureTimeRangeNs.upper)
        _settings.value = _settings.value.copy(
            exposureMode = ExposureMode.MANUAL,
            manualExposureNs = clamped
        )
        cameraHandler?.post { updateRepeatingPreview() }
    }

    fun tapToFocus(normalizedX: Float, normalizedY: Float) {
        cameraHandler?.post {
            val session = captureSession ?: return@post
            val device = cameraDevice ?: return@post
            val surface = previewSurface ?: return@post
            val caps = _capabilities.value ?: return@post
            val sensorRect = activeArraySize ?: return@post

            val meteringRect = mapTouchToSensorRect(
                nx = normalizedX.coerceIn(0f, 1f),
                ny = normalizedY.coerceIn(0f, 1f),
                sensorRect = sensorRect,
                sensorOrientation = caps.sensorOrientation,
                isFront = caps.facing == LensFacingMode.FRONT
            )
            activeAfRegion = meteringRect

            try {
                // Trigger one-shot AF/AE lock on tapped region
                val triggerBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                    addTarget(surface)
                    applyCommonControls(this, caps, _settings.value)
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                    set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(meteringRect))
                    set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(meteringRect))
                    set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
                }
                session.capture(triggerBuilder.build(), previewCaptureCallback, cameraHandler)

                // Keep region active on repeating preview
                updateRepeatingPreview()

                // Restore continuous AF after 3 seconds
                resetFocusRunnable?.let { cameraHandler?.removeCallbacks(it) }
                val resetTask = Runnable {
                    activeAfRegion = null
                    updateRepeatingPreview()
                }
                resetFocusRunnable = resetTask
                cameraHandler?.postDelayed(resetTask, 3000L)
            } catch (e: Exception) {
                Log.w(TAG, "tapToFocus failed: ${e.message}")
            }
        }
    }

    fun takePhoto(screenPortraitAspect: Float = 9f / 19.8f) {
        if (_isCapturing.value) return
        cameraHandler?.post {
            val device = cameraDevice ?: return@post
            val session = captureSession ?: return@post
            val reader = imageReader ?: return@post
            val caps = _capabilities.value ?: return@post
            val captureSettings = _settings.value
            val captureStudio = _studioConfig.value
            val live = _telemetry.value

            _isCapturing.value = true
            _isDeveloping.value = true
            _statusMessage.value = null

            // Determine whether we can execute true hardware dual-exposure bracketing (0 EV + -2.3 EV)
            val baseIso = if (captureSettings.exposureMode == ExposureMode.MANUAL) {
                captureSettings.manualIso
            } else {
                live.iso
            }
            val baseExpNs = if (captureSettings.exposureMode == ExposureMode.MANUAL) {
                captureSettings.manualExposureNs
            } else {
                live.exposureTimeNs
            }
            val canDualBracket = captureSettings.proXdrEnabled &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                caps.supportsManualSensor &&
                baseIso != null &&
                baseExpNs != null &&
                baseExpNs >= caps.exposureTimeRangeNs.lower * 3L

            val expectedFrames = if (canDualBracket) 2 else 1
            val imageChannel = Channel<ByteArray>(capacity = expectedFrames + 2)
            val resultChannel = Channel<TotalCaptureResult>(capacity = expectedFrames + 2)
            pendingImageChannel = imageChannel

            try {
                val jpegOrientation = computeJpegOrientation(caps)
                val requests = if (canDualBracket && baseIso != null && baseExpNs != null) {
                    val clampedIso = baseIso.coerceIn(caps.isoRange.lower, caps.isoRange.upper)
                    val clampedBaseExp = baseExpNs.coerceIn(caps.exposureTimeRangeNs.lower, caps.exposureTimeRangeNs.upper)
                    // Hardware underexposure frame: ~2.8 stops faster shutter (7.0x less light) at identical ISO
                    val underExpNs = (clampedBaseExp / 7L).coerceIn(caps.exposureTimeRangeNs.lower, clampedBaseExp)

                    val baseReq = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                        addTarget(reader.surface)
                        applyCommonControls(this, caps, captureSettings)
                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                        set(CaptureRequest.SENSOR_SENSITIVITY, clampedIso)
                        set(CaptureRequest.SENSOR_EXPOSURE_TIME, clampedBaseExp)
                        set(CaptureRequest.JPEG_QUALITY, 96.toByte())
                        set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation)
                    }.build()

                    val underReq = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                        addTarget(reader.surface)
                        applyCommonControls(this, caps, captureSettings)
                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                        set(CaptureRequest.SENSOR_SENSITIVITY, clampedIso)
                        set(CaptureRequest.SENSOR_EXPOSURE_TIME, underExpNs)
                        set(CaptureRequest.JPEG_QUALITY, 92.toByte())
                        set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation)
                    }.build()

                    Log.i(
                        TAG,
                        "Hardware Dual-Exposure ProXDR burst: ISO=$clampedIso " +
                            "base=${ExposureScales.formatShutter(clampedBaseExp)} " +
                            "under=${ExposureScales.formatShutter(underExpNs)}"
                    )
                    listOf(baseReq, underReq)
                } else {
                    val singleReq = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                        addTarget(reader.surface)
                        applyCommonControls(this, caps, captureSettings)
                        set(CaptureRequest.JPEG_QUALITY, 96.toByte())
                        set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation)
                    }.build()
                    listOf(singleReq)
                }

                val callback = object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult
                    ) {
                        resultChannel.trySend(result)
                    }

                    override fun onCaptureFailed(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        failure: CaptureFailure
                    ) {
                        Log.e(TAG, "Still capture failed: reason=${failure.reason}")
                        resultChannel.close()
                        imageChannel.close()
                        _isCapturing.value = false
                        _isDeveloping.value = false
                        _statusMessage.value = "拍照失败 (code ${failure.reason})"
                    }
                }

                if (requests.size > 1) {
                    session.captureBurst(requests, callback, cameraHandler)
                } else {
                    session.capture(requests.first(), callback, cameraHandler)
                }

                val timeoutMs = if (captureSettings.exposureMode == ExposureMode.MANUAL) {
                    (captureSettings.manualExposureNs / 1_000_000L * 2L + 7000L).coerceAtLeast(9000L)
                } else {
                    9000L
                }

                ioScope.launch {
                    try {
                        val baseBytes = withTimeoutOrNull(timeoutMs) { imageChannel.receiveCatching().getOrNull() }
                        val baseResult = withTimeoutOrNull(timeoutMs) { resultChannel.receiveCatching().getOrNull() }

                        var underBytes: ByteArray? = null
                        var underResult: TotalCaptureResult? = null
                        if (expectedFrames == 2 && baseBytes != null) {
                            underBytes = withTimeoutOrNull(timeoutMs) { imageChannel.receiveCatching().getOrNull() }
                            underResult = withTimeoutOrNull(timeoutMs) { resultChannel.receiveCatching().getOrNull() }
                        }

                        if (baseBytes == null) {
                            _statusMessage.value = "拍照超时，未获取到图像数据"
                            return@launch
                        }

                        // Hardware burst capture finished; release shutter button and enter darkroom developing
                        _isCapturing.value = false

                        val saved = PhotoStorage.saveJpegWithExif(
                            context = context,
                            jpegBytes = baseBytes,
                            captureResult = baseResult,
                            underExposedBytes = underBytes,
                            underExposedResult = underResult,
                            capabilities = caps,
                            settings = captureSettings,
                            studio = captureStudio,
                            screenPortraitAspect = screenPortraitAspect
                        )
                        _lastSavedPhoto.value = saved
                        _statusMessage.value = "已保存至 DCIM/iShot"
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to save photo", e)
                        _statusMessage.value = "保存失败: ${e.message}"
                    } finally {
                        imageChannel.close()
                        resultChannel.close()
                        if (pendingImageChannel === imageChannel) pendingImageChannel = null
                        _isCapturing.value = false
                        _isDeveloping.value = false
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "takePhoto error", e)
                imageChannel.close()
                resultChannel.close()
                pendingImageChannel = null
                _isCapturing.value = false
                _isDeveloping.value = false
                _statusMessage.value = "拍照异常: ${e.message}"
            }
        }
    }

    private fun ensureBackgroundThread() {
        if (cameraThread == null) {
            cameraThread = HandlerThread("iShotCameraThread").also { it.start() }
            cameraHandler = Handler(cameraThread!!.looper)
        }
    }

    private fun stopBackgroundThread() {
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
    }

    @SuppressLint("MissingPermission")
    private fun openSelectedCamera() {
        val surfaceTexture = previewSurfaceTexture ?: return
        val cameraId = selectCameraId(currentFacing)
        if (cameraId == null) {
            _statusMessage.value = "未找到可用摄像头"
            return
        }

        val caps = readCapabilities(cameraId, currentFacing)
        _capabilities.value = caps

        // Keep zoom within new camera bounds
        val currentSettings = _settings.value
        _settings.value = currentSettings.copy(
            zoomRatio = currentSettings.zoomRatio.coerceIn(caps.zoomRange.lower, caps.zoomRange.upper),
            evSteps = currentSettings.evSteps.coerceIn(caps.evRange.lower, caps.evRange.upper)
        )

        surfaceTexture.setDefaultBufferSize(caps.previewSize.width, caps.previewSize.height)
        isOpeningCamera = true
        openedCameraId = cameraId

        try {
            cameraManager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        isOpeningCamera = false
                        if (previewSurfaceTexture == null || openedCameraId != camera.id) {
                            camera.close()
                            return
                        }
                        cameraDevice = camera
                        createCaptureSession(camera, caps)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        isOpeningCamera = false
                        camera.close()
                        if (cameraDevice == camera) cameraDevice = null
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        isOpeningCamera = false
                        Log.e(TAG, "CameraDevice error=$error")
                        camera.close()
                        if (cameraDevice == camera) cameraDevice = null
                        _statusMessage.value = "摄像头打开失败 (err=$error)"
                    }
                },
                cameraHandler
            )
        } catch (e: Exception) {
            isOpeningCamera = false
            Log.e(TAG, "openCamera failed", e)
            _statusMessage.value = "无法打开摄像头: ${e.message}"
        }
    }

    private fun createCaptureSession(
        device: CameraDevice,
        caps: CameraCapabilities,
        forceSdrFallback: Boolean = false
    ) {
        val surfaceTexture = previewSurfaceTexture ?: return
        previewSurface?.release()
        val pSurface = Surface(surfaceTexture)
        previewSurface = pSurface

        // Use native full-resolution JPEG (4096x3072) with maxImages=4 for fast hardware dual-exposure burst
        val captureSize = caps.maxJpegSize
        sessionUsingProXdr = caps.supportsManualSensor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

        imageReader?.close()
        val reader = ImageReader.newInstance(
            captureSize.width,
            captureSize.height,
            ImageFormat.JPEG,
            4
        ).apply {
            setOnImageAvailableListener({ r ->
                val image = r.acquireNextImage() ?: return@setOnImageAvailableListener
                try {
                    val buffer = image.planes[0].buffer
                    val bytes = ByteArray(buffer.remaining())
                    buffer.get(bytes)
                    pendingImageChannel?.trySend(bytes)
                } finally {
                    image.close()
                }
            }, cameraHandler)
        }
        imageReader = reader

        val stateCallback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (cameraDevice == null) return
                captureSession = session
                Log.i(TAG, "CaptureSession configured (dualBracketProXdr=$sessionUsingProXdr, ${captureSize.width}x${captureSize.height})")
                updateRepeatingPreview()
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                Log.e(TAG, "CaptureSession configure failed")
                _statusMessage.value = "相机会话配置失败"
            }
        }

        try {
            val previewConfig = OutputConfiguration(pSurface).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    dynamicRangeProfile = DynamicRangeProfiles.STANDARD
                    streamUseCase = CameraMetadata.SCALER_AVAILABLE_STREAM_USE_CASES_PREVIEW.toLong()
                }
            }
            val captureConfig = OutputConfiguration(reader.surface).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    dynamicRangeProfile = DynamicRangeProfiles.STANDARD
                    streamUseCase = CameraMetadata.SCALER_AVAILABLE_STREAM_USE_CASES_STILL_CAPTURE.toLong()
                }
            }
            val outputs = listOf(previewConfig, captureConfig)
            val sessionConfig = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                outputs,
                { command -> cameraHandler?.post(command) },
                stateCallback
            )
            device.createCaptureSession(sessionConfig)
        } catch (e: Exception) {
            Log.e(TAG, "createCaptureSession failed", e)
            _statusMessage.value = "创建预览会话失败: ${e.message}"
        }
    }

    private fun updateRepeatingPreview() {
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val surface = previewSurface ?: return
        val caps = _capabilities.value ?: return

        try {
            val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                applyCommonControls(this, caps, _settings.value)
                optimalPreviewFpsRange?.let { fps ->
                    set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps)
                }
                val region = activeAfRegion
                if (region != null) {
                    set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(region))
                    set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(region))
                }
            }
            session.setRepeatingRequest(builder.build(), previewCaptureCallback, cameraHandler)
        } catch (e: Exception) {
            Log.w(TAG, "updateRepeatingPreview error: ${e.message}")
        }
    }

    private fun applyCommonControls(
        builder: CaptureRequest.Builder,
        caps: CameraCapabilities,
        settings: CaptureSettings
    ) {
        builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
        builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
        builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)

        if (settings.exposureMode == ExposureMode.MANUAL && caps.supportsManualSensor) {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            builder.set(
                CaptureRequest.SENSOR_SENSITIVITY,
                settings.manualIso.coerceIn(caps.isoRange.lower, caps.isoRange.upper)
            )
            builder.set(
                CaptureRequest.SENSOR_EXPOSURE_TIME,
                settings.manualExposureNs.coerceIn(caps.exposureTimeRangeNs.lower, caps.exposureTimeRangeNs.upper)
            )
        } else {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            builder.set(
                CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                settings.evSteps.coerceIn(caps.evRange.lower, caps.evRange.upper)
            )
        }

        val clampedZoom = settings.zoomRatio.coerceIn(caps.zoomRange.lower, caps.zoomRange.upper)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, clampedZoom)
        } else if (clampedZoom > 1.0f) {
            activeArraySize?.let { active ->
                val cropW = (active.width() / clampedZoom).roundToInt()
                val cropH = (active.height() / clampedZoom).roundToInt()
                val left = (active.width() - cropW) / 2
                val top = (active.height() - cropH) / 2
                builder.set(CaptureRequest.SCALER_CROP_REGION, Rect(left, top, left + cropW, top + cropH))
            }
        }
    }

    private val previewCaptureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            val now = SystemClock.uptimeMillis()
            if (now - lastTelemetryUptimeMs < TELEMETRY_INTERVAL_MS) return
            lastTelemetryUptimeMs = now

            val caps = _capabilities.value ?: return
            val activePhysId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)
            } else {
                null
            }
            val lensSpec = activePhysId?.let { caps.physicalLenses[it] } ?: caps.defaultLensSpec
            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
            val expNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            val focal = result.get(CaptureResult.LENS_FOCAL_LENGTH) ?: lensSpec.focalLengthMm
            val aperture = result.get(CaptureResult.LENS_APERTURE) ?: lensSpec.aperture

            val newTelemetry = LiveTelemetry(
                activePhysicalId = activePhysId,
                iso = iso,
                exposureTimeNs = expNs,
                focalLengthMm = focal,
                eq35mm = lensSpec.eq35mm,
                aperture = aperture
            )
            if (_telemetry.value != newTelemetry) {
                _telemetry.value = newTelemetry
            }
        }
    }

    private fun closeCameraInternal() {
        isOpeningCamera = false
        openedCameraId = null
        resetFocusRunnable?.let { cameraHandler?.removeCallbacks(it) }
        resetFocusRunnable = null
        try {
            captureSession?.close()
        } catch (_: Exception) {
        }
        captureSession = null
        try {
            cameraDevice?.close()
        } catch (_: Exception) {
        }
        cameraDevice = null
        try {
            imageReader?.close()
        } catch (_: Exception) {
        }
        imageReader = null
        try {
            previewSurface?.release()
        } catch (_: Exception) {
        }
        previewSurface = null
    }

    private fun selectCameraId(facing: LensFacingMode): String? {
        val targetFacing = if (facing == LensFacingMode.BACK) {
            CameraCharacteristics.LENS_FACING_BACK
        } else {
            CameraCharacteristics.LENS_FACING_FRONT
        }

        val matchingIds = cameraManager.cameraIdList.filter { id ->
            runCatching {
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING) == targetFacing
            }.getOrDefault(false)
        }
        if (matchingIds.isEmpty()) return null

        if (facing == LensFacingMode.BACK) {
            // Prefer logical multi-camera (e.g. Find X9 Camera 0) for full 0.6x~3x + 4096x3072 max JPEG
            val logicalMulti = matchingIds.firstOrNull { id ->
                runCatching {
                    cameraManager.getCameraCharacteristics(id).physicalCameraIds.size > 1
                }.getOrDefault(false)
            }
            if (logicalMulti != null) return logicalMulti
        }
        return matchingIds.first()
    }

    private fun readCapabilities(cameraId: String, facing: LensFacingMode): CameraCapabilities {
        val c = cameraManager.getCameraCharacteristics(cameraId)
        activeArraySize = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)

        val sensorOrientation = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val jpegSizes = map?.getOutputSizes(ImageFormat.JPEG)?.toList() ?: listOf(Size(4096, 3072))
        val maxJpegSize = jpegSizes.maxByOrNull { it.width.toLong() * it.height.toLong() } ?: Size(4096, 3072)

        val targetRatio = maxJpegSize.width.toDouble() / maxJpegSize.height.toDouble()
        val previewSizes = map?.getOutputSizes(SurfaceTexture::class.java)?.toList() ?: listOf(Size(1440, 1080))
        // Pick 1440x1080 (exact 1:1 for 1080p phone width) to slash GPU/ISP heat & power by ~44%
        val previewSize = previewSizes
            .filter { it.width <= 1440 && it.height <= 1080 }
            .filter { abs((it.width.toDouble() / it.height.toDouble()) - targetRatio) < 0.03 }
            .maxByOrNull { it.width.toLong() * it.height.toLong() }
            ?: previewSizes
                .filter { it.width <= 1920 && it.height <= 1440 }
                .filter { abs((it.width.toDouble() / it.height.toDouble()) - targetRatio) < 0.03 }
                .maxByOrNull { it.width.toLong() * it.height.toLong() }
            ?: previewSizes.firstOrNull { it.width <= 1440 }
            ?: Size(1440, 1080)

        // Cap preview FPS to 30fps adaptive range to prevent thermal throttling
        val fpsRanges = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList().orEmpty()
        optimalPreviewFpsRange = fpsRanges
            .filter { it.upper == 30 }
            .minByOrNull { it.lower }
            ?: fpsRanges.firstOrNull { it.upper <= 30 }

        val isoRange = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: Range(100, 3200)
        val expRange = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            ?: Range(125_000L, 1_000_000_000L)
        val evRange = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: Range(-12, 12)
        val evStep = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP) ?: Rational(1, 6)
        val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) ?: Range(1.0f, 1.0f)
        } else {
            val maxDigital = c.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1.0f
            Range(1.0f, maxDigital.coerceAtLeast(1.0f))
        }

        val capsSet = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toSet() ?: emptySet()
        val supportsManualSensor = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in capsSet

        var supportsUltraHdr = false
        var maxJpegRSize: Size? = null
        var recommendedHdrProfile = 1L // DynamicRangeProfiles.STANDARD
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val jpegRSizes = map?.getOutputSizes(ImageFormat.JPEG_R)?.toList().orEmpty()
            val profiles = c.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES)
            if (jpegRSizes.isNotEmpty() && profiles != null) {
                val supported = profiles.supportedProfiles
                val candidateProfile = when {
                    DynamicRangeProfiles.HLG10 in supported -> DynamicRangeProfiles.HLG10
                    DynamicRangeProfiles.HDR10 in supported -> DynamicRangeProfiles.HDR10
                    else -> null
                }
                if (candidateProfile != null &&
                    DynamicRangeProfiles.STANDARD in profiles.getProfileCaptureRequestConstraints(candidateProfile)
                ) {
                    supportsUltraHdr = true
                    recommendedHdrProfile = candidateProfile
                    maxJpegRSize = jpegRSizes.maxByOrNull { it.width.toLong() * it.height.toLong() }
                }
            }
        }

        val defaultLensSpec = extractLensSpec(cameraId, c)
        val physicalMap = LinkedHashMap<String, PhysicalLensSpec>()
        for (pid in c.physicalCameraIds) {
            runCatching {
                val pc = cameraManager.getCameraCharacteristics(pid)
                physicalMap[pid] = extractLensSpec(pid, pc)
            }
        }

        val zoomPresets = if (facing == LensFacingMode.BACK) {
            val mainEq = defaultLensSpec.eq35mm.takeIf { it > 0 } ?: 24
            val uwEq = physicalMap.values.minByOrNull { it.eq35mm }?.eq35mm?.takeIf { it in 10 until mainEq } ?: 15
            val teleEq = physicalMap.values.maxByOrNull { it.eq35mm }?.eq35mm?.takeIf { it > mainEq + 10 } ?: 73
            buildList {
                if (zoomRange.lower <= 0.65f) add(ZoomPreset(0.6f, "${uwEq}mm"))
                add(ZoomPreset(1.0f, "${mainEq}mm"))
                if (zoomRange.upper >= 3.0f) add(ZoomPreset(3.0f, "${teleEq}mm"))
            }
        } else {
            emptyList()
        }

        Log.i(
            TAG,
            "Opened cam=$cameraId ($facing) maxJPEG=${maxJpegSize.width}x${maxJpegSize.height} " +
                "maxJPEGR=${maxJpegRSize?.let { "${it.width}x${it.height}" } ?: "none"} " +
                "proXDR=$supportsUltraHdr preview=${previewSize.width}x${previewSize.height} " +
                "zoom=$zoomRange phys=${physicalMap.keys}"
        )

        return CameraCapabilities(
            cameraId = cameraId,
            facing = facing,
            sensorOrientation = sensorOrientation,
            maxJpegSize = maxJpegSize,
            previewSize = previewSize,
            isoRange = isoRange,
            exposureTimeRangeNs = expRange,
            evRange = evRange,
            evStep = evStep,
            zoomRange = zoomRange,
            supportsManualSensor = supportsManualSensor,
            supportsUltraHdr = supportsUltraHdr,
            maxJpegRSize = maxJpegRSize,
            recommendedHdrProfile = recommendedHdrProfile,
            physicalLenses = physicalMap,
            defaultLensSpec = defaultLensSpec,
            zoomPresets = zoomPresets
        )
    }

    private fun extractLensSpec(id: String, c: CameraCharacteristics): PhysicalLensSpec {
        val focal = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f
        val aperture = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull() ?: 0f
        val sensorSize = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val eq35 = if (sensorSize != null && focal > 0f && sensorSize.width > 0f && sensorSize.height > 0f) {
            val diag = hypot(sensorSize.width.toDouble(), sensorSize.height.toDouble())
            (focal * (43.2666 / diag)).roundToInt()
        } else {
            0
        }
        return PhysicalLensSpec(
            id = id,
            focalLengthMm = focal,
            eq35mm = eq35,
            aperture = aperture
        )
    }

    private fun computeJpegOrientation(caps: CameraCapabilities): Int {
        val deg = _deviceOrientationDeg.value
        return if (caps.facing == LensFacingMode.FRONT) {
            (caps.sensorOrientation - deg + 360) % 360
        } else {
            (caps.sensorOrientation + deg) % 360
        }
    }

    private fun mapTouchToSensorRect(
        nx: Float,
        ny: Float,
        sensorRect: Rect,
        sensorOrientation: Int,
        isFront: Boolean
    ): MeteringRectangle {
        val adjX = if (isFront) 1f - nx else nx
        val sensorX: Float
        val sensorY: Float
        when (sensorOrientation) {
            90 -> {
                sensorX = ny
                sensorY = 1f - adjX
            }
            270 -> {
                sensorX = 1f - ny
                sensorY = adjX
            }
            180 -> {
                sensorX = 1f - adjX
                sensorY = 1f - ny
            }
            else -> {
                sensorX = adjX
                sensorY = ny
            }
        }
        val cx = (sensorRect.left + sensorX * sensorRect.width()).roundToInt()
        val cy = (sensorRect.top + sensorY * sensorRect.height()).roundToInt()
        val halfW = (sensorRect.width() * 0.08f).roundToInt().coerceAtLeast(100)
        val halfH = (sensorRect.height() * 0.08f).roundToInt().coerceAtLeast(100)
        val left = (cx - halfW).coerceIn(sensorRect.left, sensorRect.right - 1)
        val top = (cy - halfH).coerceIn(sensorRect.top, sensorRect.bottom - 1)
        val right = (cx + halfW).coerceIn(left + 1, sensorRect.right)
        val bottom = (cy + halfH).coerceIn(top + 1, sensorRect.bottom)
        return MeteringRectangle(left, top, right - left, bottom - top, MeteringRectangle.METERING_WEIGHT_MAX)
    }
}
