package com.ishot.app.ui

import android.content.Intent
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.RenderEffect
import android.graphics.SurfaceTexture
import android.os.Build
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.ishot.app.Camera2Probe
import com.ishot.app.audio.ShutterFeedbackEngine
import com.ishot.app.camera.Camera2Controller
import com.ishot.app.camera.CameraCapabilities
import com.ishot.app.camera.CaptureSettings
import com.ishot.app.camera.ExposureMode
import com.ishot.app.camera.ExposureScales
import com.ishot.app.camera.LensFacingMode
import com.ishot.app.render.AspectRatioMode
import com.ishot.app.render.FilmColorScience
import com.ishot.app.render.FilmPhotoProcessor
import com.ishot.app.render.FrameStyle
import com.ishot.app.render.SignatureAnchor
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

private enum class BottomDockMode { SHUTTER, EXPOSURE, FILM_LOOK }
private enum class ExposureSubTab { ISO, SHUTTER }

private const val IDLE_SLEEP_TIMEOUT_MS = 45_000L

/**
 * Formats camera zoom ratio into authentic 35mm equivalent focal length (e.g. 15mm, 24mm, 50mm, 73mm).
 */
private fun formatFocalMm(zoomRatio: Float, baseEq35mm: Int = 24): String {
    val mm = when {
        abs(zoomRatio - 0.6f) < 0.04f -> 15
        abs(zoomRatio - 1.0f) < 0.04f -> baseEq35mm
        abs(zoomRatio - 3.0f) < 0.08f -> 73
        else -> (baseEq35mm * zoomRatio).roundToInt().coerceAtLeast(12)
    }
    return "${mm}mm"
}

/**
 * Applies a lossless center-crop transform matrix to TextureView so the 3:4 camera buffer
 * fills any AspectRatioMode (1:1, 3:4, 16:9, Full, 2.39:1) without stretching or distortion.
 */
private fun applyCenterCropTransform(
    textureView: TextureView,
    viewWidth: Int,
    viewHeight: Int,
    bufferPortraitRatio: Float = 3f / 4f
) {
    if (viewWidth <= 0 || viewHeight <= 0) return
    val viewRatio = viewWidth.toFloat() / viewHeight.toFloat()
    val scaleX: Float
    val scaleY: Float
    if (viewRatio > bufferPortraitRatio) {
        // Container is wider than 3:4 (e.g. 1:1 or 2.39:1) -> match width, expand height
        scaleX = 1f
        scaleY = viewRatio / bufferPortraitRatio
    } else {
        // Container is taller than 3:4 (e.g. 16:9 or Full) -> match height, expand width
        scaleX = bufferPortraitRatio / viewRatio
        scaleY = 1f
    }
    val matrix = Matrix().apply {
        setScale(scaleX, scaleY, viewWidth / 2f, viewHeight / 2f)
    }
    textureView.setTransform(matrix)
}

@Composable
fun CameraScreen(
    controller: Camera2Controller,
    feedbackEngine: ShutterFeedbackEngine,
    isActive: Boolean
) {
    val context = LocalContext.current
    val capabilities by controller.capabilities.collectAsState()
    val settings by controller.settings.collectAsState()
    val telemetry by controller.telemetry.collectAsState()
    val studio by controller.studioConfig.collectAsState()
    val isCapturing by controller.isCapturing.collectAsState()
    val isDeveloping by controller.isDeveloping.collectAsState()
    val isSleeping by controller.isSleeping.collectAsState()
    val lastSavedPhoto by controller.lastSavedPhoto.collectAsState()
    val statusMessage by controller.statusMessage.collectAsState()

    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    var activeSurfaceTexture by remember { mutableStateOf<SurfaceTexture?>(null) }
    var focusTapOffset by remember { mutableStateOf<Offset?>(null) }
    var previewBoxSize by remember { mutableStateOf(IntSize.Zero) }
    var sigTextSize by remember { mutableStateOf(IntSize.Zero) }
    var showShutterBlink by remember { mutableStateOf(false) }
    var shutterPressedAnim by remember { mutableStateOf(false) }

    var dockMode by remember { mutableStateOf(BottomDockMode.SHUTTER) }
    var exposureSubTab by remember { mutableStateOf(ExposureSubTab.ISO) }
    var showSettingsPage by remember { mutableStateOf(false) }
    var showAspectBar by remember { mutableStateOf(false) }

    var showZoomRuler by remember { mutableStateOf(false) }
    var lastZoomInteractionMs by remember { mutableLongStateOf(0L) }
    var lastZoomHapticNotch by remember { mutableStateOf(-1) }
    var lastUserActivityMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    var showProbeDialog by remember { mutableStateOf(false) }
    var probeReport by remember { mutableStateOf("") }
    var showSavedToast by remember { mutableStateOf(false) }

    val latestZoom by rememberUpdatedState(settings.zoomRatio)
    val latestCaps by rememberUpdatedState(capabilities)
    val latestHaptics by rememberUpdatedState(studio.hapticsEnabled)

    val screenPortraitAspect = if (rootSize.width > 0 && rootSize.height > 0) {
        rootSize.width.toFloat() / rootSize.height.toFloat()
    } else {
        9f / 19.8f
    }

    // Transparent overlay chrome when aspect ratio expands into full/16:9 screen space
    val isTransparentChrome = studio.aspectRatio.isExpanded

    // System back navigation
    BackHandler(enabled = showSettingsPage) {
        showSettingsPage = false
    }
    BackHandler(enabled = !showSettingsPage && showAspectBar) {
        showAspectBar = false
    }
    BackHandler(enabled = !showSettingsPage && !showAspectBar && dockMode != BottomDockMode.SHUTTER) {
        dockMode = BottomDockMode.SHUTTER
    }

    fun touchActivity() {
        lastUserActivityMs = System.currentTimeMillis()
        if (isSleeping && !showSettingsPage) {
            controller.wakeCamera()
        }
    }

    fun applyZoomWithNotchHaptic(targetRatio: Float) {
        val caps = latestCaps ?: return
        val maxZoom = caps.zoomRange.upper.coerceAtMost(15.0f)
        val clamped = targetRatio.coerceIn(caps.zoomRange.lower, maxZoom)
        controller.setZoomRatio(clamped)

        val notches = floatArrayOf(0.6f, 1.0f, 2.0f, 3.0f, 6.0f, 10.0f)
        val hitIdx = notches.indexOfFirst { abs(clamped - it) < 0.045f }
        if (hitIdx != -1 && hitIdx != lastZoomHapticNotch) {
            lastZoomHapticNotch = hitIdx
            feedbackEngine.triggerTickHaptic(latestHaptics)
        } else if (hitIdx == -1) {
            lastZoomHapticNotch = -1
        }
        lastZoomInteractionMs = System.currentTimeMillis()
        touchActivity()
    }

    LaunchedEffect(isActive, activeSurfaceTexture) {
        val st = activeSurfaceTexture
        if (isActive && st != null && !showSettingsPage) {
            controller.start(st)
        } else if (!isActive) {
            controller.stop()
        }
    }

    LaunchedEffect(showSettingsPage, isActive) {
        if (!isActive) return@LaunchedEffect
        if (showSettingsPage) {
            controller.sleepCamera()
        } else {
            lastUserActivityMs = System.currentTimeMillis()
            controller.wakeCamera()
        }
    }

    LaunchedEffect(lastUserActivityMs, showSettingsPage, isActive, isCapturing, isDeveloping) {
        if (!isActive || showSettingsPage || isCapturing || isDeveloping) return@LaunchedEffect
        delay(IDLE_SLEEP_TIMEOUT_MS)
        if (!showSettingsPage && !isCapturing && !isDeveloping) {
            controller.sleepCamera()
        }
    }

    LaunchedEffect(lastZoomInteractionMs, showZoomRuler) {
        if (showZoomRuler && lastZoomInteractionMs > 0L) {
            delay(1500)
            if (System.currentTimeMillis() - lastZoomInteractionMs >= 1450) {
                showZoomRuler = false
            }
        }
    }

    LaunchedEffect(focusTapOffset) {
        if (focusTapOffset != null) {
            delay(1100)
            focusTapOffset = null
        }
    }

    LaunchedEffect(lastSavedPhoto?.savedAtMs) {
        if (lastSavedPhoto != null && lastSavedPhoto?.exifSummary?.isNotBlank() == true) {
            showSavedToast = true
            delay(3200)
            showSavedToast = false
        }
    }

    LaunchedEffect(shutterPressedAnim) {
        if (shutterPressedAnim) {
            showShutterBlink = true
            delay(100)
            showShutterBlink = false
            delay(65)
            shutterPressedAnim = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(iShotColors.ObsidianBlack)
            .onSizeChanged { rootSize = it }
    ) {
        // =========================================================================
        // LAYER 0: Adaptive Multi-Aspect Optical Viewfinder
        // - For 3:4 / 1:1 / 2.39:1: sits cleanly between top bar and bottom dock
        // - For 16:9 / Full: expands behind transparent top & bottom controls!
        // =========================================================================
        val viewfinderContainerMod = when (studio.aspectRatio) {
            AspectRatioMode.RATIO_FULL -> Modifier.fillMaxSize()
            AspectRatioMode.RATIO_16_9 -> Modifier
                .fillMaxWidth()
                .aspectRatio(9f / 16f)
                .align(Alignment.Center)
            AspectRatioMode.RATIO_3_4 -> Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = 52.dp)
                .aspectRatio(3f / 4f)
                .align(Alignment.TopCenter)
            AspectRatioMode.RATIO_1_1 -> Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = 74.dp)
                .aspectRatio(1f)
                .align(Alignment.TopCenter)
            AspectRatioMode.RATIO_CINEMA -> Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = 156.dp)
                .aspectRatio(2.39f)
                .align(Alignment.TopCenter)
        }

        Box(
            modifier = viewfinderContainerMod
                .clip(if (studio.aspectRatio == AspectRatioMode.RATIO_FULL) RoundedCornerShape(0.dp) else RoundedCornerShape(3.dp))
                .background(Color.Black)
                .onSizeChanged { previewBoxSize = it }
                .pointerInput(Unit) {
                    detectTransformGestures { _, _, zoom, _ ->
                        if (abs(zoom - 1f) > 0.002f && latestCaps?.facing == LensFacingMode.BACK) {
                            showZoomRuler = true
                            applyZoomWithNotchHaptic(latestZoom * zoom)
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        touchActivity()
                        showAspectBar = false
                        if (isSleeping) return@detectTapGestures
                        if (previewBoxSize.width > 0 && previewBoxSize.height > 0) {
                            focusTapOffset = offset
                            feedbackEngine.triggerTickHaptic(latestHaptics)
                            val nx = offset.x / previewBoxSize.width.toFloat()
                            val ny = offset.y / previewBoxSize.height.toFloat()
                            controller.tapToFocus(nx, ny)
                        }
                    }
                }
        ) {
            val colorMatrix = remember(studio.filter) {
                FilmColorScience.buildColorMatrix(studio.filter)
            }

            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    TextureView(ctx).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(
                                surface: SurfaceTexture,
                                width: Int,
                                height: Int
                            ) {
                                applyCenterCropTransform(this@apply, width, height)
                                activeSurfaceTexture = surface
                            }

                            override fun onSurfaceTextureSizeChanged(
                                surface: SurfaceTexture,
                                width: Int,
                                height: Int
                            ) {
                                applyCenterCropTransform(this@apply, width, height)
                            }

                            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                activeSurfaceTexture = null
                                controller.stop()
                                return true
                            }

                            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                        }
                    }
                },
                update = { view ->
                    applyCenterCropTransform(view, view.width, view.height)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        if (studio.filter.isIdentity) {
                            view.setRenderEffect(null)
                        } else {
                            view.setRenderEffect(
                                RenderEffect.createColorFilterEffect(
                                    ColorMatrixColorFilter(colorMatrix)
                                )
                            )
                        }
                    }
                }
            )

            // Vignette & rule-of-thirds grid overlay
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (studio.filter.vignette > 0.02f) {
                    val radius = size.maxDimension * 0.78f
                    drawRect(
                        brush = Brush.radialGradient(
                            0.52f to Color.Transparent,
                            1.0f to Color.Black.copy(alpha = (studio.filter.vignette * 0.65f).coerceIn(0f, 0.72f)),
                            center = center,
                            radius = radius
                        )
                    )
                }
                if (studio.showGrid) {
                    val gridColor = Color.White.copy(alpha = 0.22f)
                    val w = size.width
                    val h = size.height
                    drawLine(gridColor, Offset(w / 3f, 0f), Offset(w / 3f, h), strokeWidth = 1f)
                    drawLine(gridColor, Offset(w * 2f / 3f, 0f), Offset(w * 2f / 3f, h), strokeWidth = 1f)
                    drawLine(gridColor, Offset(0f, h / 3f), Offset(w, h / 3f), strokeWidth = 1f)
                    drawLine(gridColor, Offset(0f, h * 2f / 3f), Offset(w, h * 2f / 3f), strokeWidth = 1f)
                }
            }

            // 1:1 exact live signature placement guide
            if (studio.signature.enabled && studio.signature.text.isNotBlank() && previewBoxSize.width > 0) {
                val sig = studio.signature
                val tf = remember(sig.font) { FilmPhotoProcessor.loadSignatureTypeface(context, sig.font) }
                val w = previewBoxSize.width.toFloat()
                val h = previewBoxSize.height.toFloat()
                val shortEdge = minOf(w, h)
                val densityLocal = LocalDensity.current
                val scaledSp = with(densityLocal) {
                    (shortEdge * 0.056f * sig.scale.coerceIn(0.6f, 1.8f)).toSp()
                }
                val normX = (sig.anchor.baseX + sig.offsetX).coerceIn(0.06f, 0.94f)
                val normY = (sig.anchor.baseY + sig.offsetY).coerceIn(0.06f, 0.95f)
                val margin = w * 0.04f
                val tw = sigTextSize.width.toFloat()
                val th = sigTextSize.height.toFloat()
                val anchorPx = w * normX
                val drawX = when (sig.anchor) {
                    SignatureAnchor.BOTTOM_LEFT, SignatureAnchor.TOP_LEFT ->
                        anchorPx.coerceIn(margin, (w - margin - tw).coerceAtLeast(margin))
                    SignatureAnchor.BOTTOM_RIGHT, SignatureAnchor.TOP_RIGHT ->
                        (anchorPx - tw).coerceIn(margin, (w - margin - tw).coerceAtLeast(margin))
                    SignatureAnchor.BOTTOM_CENTER ->
                        (anchorPx - tw / 2f).coerceIn(margin, (w - margin - tw).coerceAtLeast(margin))
                }
                val drawY = (h * normY - th * 0.80f)
                    .coerceIn(margin * 0.5f, (h - th - margin * 0.5f).coerceAtLeast(0f))

                Text(
                    text = sig.text,
                    maxLines = 1,
                    style = TextStyle(
                        fontFamily = FontFamily(tf),
                        fontSize = scaledSp,
                        color = iShotColors.SilverCream.copy(alpha = (sig.alpha * 0.88f).coerceIn(0.30f, 0.95f))
                    ),
                    modifier = Modifier
                        .onSizeChanged { sigTextSize = it }
                        .offset { IntOffset(drawX.roundToInt(), drawY.roundToInt()) }
                )
            }

            // Corner-bracket focus reticle
            val density = LocalDensity.current
            val tap = focusTapOffset
            if (tap != null) {
                val boxPx = with(density) { 64.dp.toPx() }
                Canvas(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                (tap.x - boxPx / 2f).roundToInt(),
                                (tap.y - boxPx / 2f).roundToInt()
                            )
                        }
                        .size(64.dp)
                ) {
                    val arm = 14.dp.toPx()
                    val stroke = 1.6.dp.toPx()
                    val c = iShotColors.FilmAmber
                    drawLine(c, Offset(0f, 0f), Offset(arm, 0f), stroke)
                    drawLine(c, Offset(0f, 0f), Offset(0f, arm), stroke)
                    drawLine(c, Offset(size.width - arm, 0f), Offset(size.width, 0f), stroke)
                    drawLine(c, Offset(size.width, 0f), Offset(size.width, arm), stroke)
                    drawLine(c, Offset(0f, size.height - arm), Offset(0f, size.height), stroke)
                    drawLine(c, Offset(0f, size.height), Offset(arm, size.height), stroke)
                    drawLine(c, Offset(size.width - arm, size.height), Offset(size.width, size.height), stroke)
                    drawLine(c, Offset(size.width, size.height - arm), Offset(size.width, size.height), stroke)
                }
            }

            // Transient focal-length badge while zooming (pure focal length e.g. "50mm")
            androidx.compose.animation.AnimatedVisibility(
                visible = showZoomRuler && !isSleeping,
                enter = fadeIn(tween(120)),
                exit = fadeOut(tween(260)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = if (studio.aspectRatio == AspectRatioMode.RATIO_FULL) 92.dp else 12.dp)
            ) {
                Surface(
                    color = iShotColors.ObsidianBlack.copy(alpha = 0.68f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(0.5.dp, iShotColors.HairlineBorder)
                ) {
                    Text(
                        text = formatFocalMm(settings.zoomRatio, capabilities?.defaultLensSpec?.eq35mm ?: 24),
                        color = iShotColors.FilmAmber,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
            }

            // Optical shutter blackout blink
            androidx.compose.animation.AnimatedVisibility(
                visible = showShutterBlink,
                enter = fadeIn(tween(40)),
                exit = fadeOut(tween(115)),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.88f)))
            }

            // Thermal-saving auto-sleep curtain
            androidx.compose.animation.AnimatedVisibility(
                visible = isSleeping && !showSettingsPage,
                enter = fadeIn(tween(280)),
                exit = fadeOut(tween(180)),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(iShotColors.ObsidianBlack.copy(alpha = 0.90f))
                        .clickable { touchActivity() }
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(iShotColors.FilmAmber.copy(alpha = 0.7f))
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("镜头已自动休眠降温", color = iShotColors.SilverCream, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("轻触取景框瞬间唤醒", color = iShotColors.SecondaryAsh, fontSize = 11.sp)
                    }
                }
            }
        }

        // =========================================================================
        // LAYER 1: Top Chrome (Becomes fully transparent over 16:9 & Full viewfinders!)
        // =========================================================================
        val topBgModifier = if (isTransparentChrome) {
            Modifier.background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.45f),
                    1f to Color.Transparent
                )
            )
        } else {
            Modifier.background(Color.Transparent)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .then(topBgModifier)
                .statusBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(iShotColors.ShutterCrimson)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "iShot",
                        color = iShotColors.SilverCream,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = studio.filter.preset.displayName,
                        color = if (isTransparentChrome) iShotColors.SilverCream.copy(alpha = 0.78f) else iShotColors.SecondaryAsh,
                        fontSize = 11.sp
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (capabilities?.supportsUltraHdr == true && settings.proXdrEnabled) {
                        Text(
                            text = "ProXDR",
                            color = iShotColors.FilmAmber,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    // Aspect ratio selector pill (3:4 / 1:1 / 16:9 / 2.39:1 / 全屏)
                    Surface(
                        color = if (isTransparentChrome) Color.Black.copy(alpha = 0.42f) else iShotColors.ElevatedCard,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(
                            0.5.dp,
                            if (showAspectBar) iShotColors.FilmAmber else iShotColors.HairlineBorder
                        ),
                        modifier = Modifier.clickable {
                            touchActivity()
                            feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                            showAspectBar = !showAspectBar
                        }
                    ) {
                        Text(
                            text = studio.aspectRatio.shortLabel,
                            color = if (showAspectBar) iShotColors.FilmAmber else iShotColors.SilverCream,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }

                    // Sole Settings page trigger
                    Surface(
                        color = if (isTransparentChrome) Color.Black.copy(alpha = 0.42f) else iShotColors.ElevatedCard,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(0.5.dp, iShotColors.HairlineBorder),
                        modifier = Modifier.clickable {
                            touchActivity()
                            feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                            showAspectBar = false
                            dockMode = BottomDockMode.SHUTTER
                            showSettingsPage = true
                        }
                    ) {
                        Text(
                            text = "设置",
                            color = iShotColors.SilverCream,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            // Transient compact aspect-ratio picker strip directly under top bar
            AnimatedVisibility(
                visible = showAspectBar,
                enter = fadeIn(tween(140)),
                exit = fadeOut(tween(120))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AspectRatioMode.entries.forEach { mode ->
                        val selected = studio.aspectRatio == mode
                        Surface(
                            color = if (selected) iShotColors.FilmAmber else Color.Black.copy(alpha = 0.62f),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(
                                0.6.dp,
                                if (selected) iShotColors.FilmAmber else iShotColors.HairlineBorder
                            ),
                            modifier = Modifier.clickable {
                                touchActivity()
                                feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                                controller.updateStudioConfig { it.copy(aspectRatio = mode) }
                                showAspectBar = false
                            }
                        ) {
                            Text(
                                text = mode.displayName,
                                color = if (selected) iShotColors.ObsidianBlack else iShotColors.SilverCream,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }

        // =========================================================================
        // LAYER 2: Bottom Control Deck
        // - Houses the embedded status/EXIF strip at its top (never occluding viewfinder!)
        // - Becomes completely transparent over 16:9 & Full viewfinders!
        // =========================================================================
        val bottomBgModifier = if (isTransparentChrome) {
            Modifier.background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.35f to Color.Black.copy(alpha = 0.32f),
                    1f to Color.Black.copy(alpha = 0.56f)
                )
            )
        } else {
            Modifier.background(Color.Transparent)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .then(bottomBgModifier)
                .navigationBarsPadding()
        ) {
            // Embedded top-of-dock status line (replaces floating viewfinder pill — zero image occlusion!)
            val dockStatusText = when {
                isDeveloping -> "● 暗房冲印中…"
                showSavedToast && !lastSavedPhoto?.exifSummary.isNullOrBlank() -> lastSavedPhoto?.exifSummary.orEmpty()
                statusMessage != null && !statusMessage!!.startsWith("已保存") -> statusMessage.orEmpty()
                else -> ""
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp)
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center
            ) {
                if (dockStatusText.isNotEmpty()) {
                    Text(
                        text = dockStatusText,
                        color = if (isDeveloping) iShotColors.FilmAmber else iShotColors.SilverCream.copy(alpha = 0.80f),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }

            AnimatedContent(
                targetState = dockMode,
                transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(110)) },
                label = "dockModeMorph"
            ) { mode ->
                when (mode) {
                    BottomDockMode.SHUTTER -> {
                        ShutterMainDock(
                            capabilities = capabilities,
                            settings = settings,
                            studio = studio,
                            isTransparent = isTransparentChrome,
                            isCapturing = isCapturing,
                            isDeveloping = isDeveloping,
                            isSleeping = isSleeping,
                            lastSavedPhoto = lastSavedPhoto,
                            shutterPressedAnim = shutterPressedAnim,
                            showZoomRuler = showZoomRuler,
                            onToggleZoomRuler = {
                                touchActivity()
                                showZoomRuler = !showZoomRuler
                                lastZoomInteractionMs = System.currentTimeMillis()
                            },
                            onZoomRatioChange = { ratio -> applyZoomWithNotchHaptic(ratio) },
                            onSwitchCamera = {
                                touchActivity()
                                feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                                controller.switchCamera()
                            },
                            onOpenExposure = {
                                touchActivity()
                                feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                                dockMode = BottomDockMode.EXPOSURE
                            },
                            onOpenFilmLook = {
                                touchActivity()
                                feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                                dockMode = BottomDockMode.FILM_LOOK
                            },
                            onShutterClick = {
                                touchActivity()
                                if (isSleeping) return@ShutterMainDock
                                shutterPressedAnim = true
                                feedbackEngine.playShutter(
                                    style = studio.shutterSound,
                                    hapticsEnabled = studio.hapticsEnabled,
                                    includeFilmWind = studio.filmWindSoundEnabled
                                )
                                controller.takePhoto(screenPortraitAspect)
                            },
                            onOpenGallery = { uri ->
                                touchActivity()
                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, "image/jpeg")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                runCatching { context.startActivity(intent) }
                            }
                        )
                    }

                    BottomDockMode.EXPOSURE -> {
                        capabilities?.let { caps ->
                            InlineExposureDock(
                                caps = caps,
                                settings = settings,
                                subTab = exposureSubTab,
                                isTransparent = isTransparentChrome,
                                onSubTabChange = {
                                    touchActivity()
                                    feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                                    exposureSubTab = it
                                },
                                onModeChange = {
                                    touchActivity()
                                    feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                                    controller.setExposureMode(it)
                                },
                                onEvChange = {
                                    touchActivity()
                                    controller.setEvSteps(it)
                                },
                                onIsoSelect = {
                                    touchActivity()
                                    feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                                    controller.setManualIso(it)
                                },
                                onShutterSelect = {
                                    touchActivity()
                                    feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                                    controller.setManualExposureNs(it)
                                },
                                onDone = {
                                    touchActivity()
                                    dockMode = BottomDockMode.SHUTTER
                                }
                            )
                        }
                    }

                    BottomDockMode.FILM_LOOK -> {
                        InlineFilmLookDock(
                            studio = studio,
                            isTransparent = isTransparentChrome,
                            onUpdateStudio = {
                                touchActivity()
                                controller.updateStudioConfig(it)
                            },
                            onTickHaptic = {
                                touchActivity()
                                feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                            },
                            onDone = {
                                touchActivity()
                                dockMode = BottomDockMode.SHUTTER
                            }
                        )
                    }
                }
            }
        }

        // Dedicated Full-Screen Settings Page
        AnimatedVisibility(
            visible = showSettingsPage,
            enter = slideInHorizontally(initialOffsetX = { it }) + fadeIn(tween(180)),
            exit = slideOutHorizontally(targetOffsetX = { it }) + fadeOut(tween(150)),
            modifier = Modifier.fillMaxSize()
        ) {
            SettingsPage(
                capabilities = capabilities,
                settings = settings,
                studio = studio,
                onUpdateStudio = { controller.updateStudioConfig(it) },
                onProXdrToggle = { controller.setProXdrEnabled(it) },
                onPreviewShutterSound = { style ->
                    feedbackEngine.playShutter(
                        style = style,
                        hapticsEnabled = studio.hapticsEnabled,
                        includeFilmWind = false
                    )
                },
                onTickHaptic = { feedbackEngine.triggerTickHaptic(studio.hapticsEnabled) },
                onOpenHardwareProbe = {
                    probeReport = Camera2Probe.runProbe(context)
                    showProbeDialog = true
                },
                onBack = { showSettingsPage = false }
            )
        }
    }

    if (showProbeDialog) {
        AlertDialog(
            onDismissRequest = { showProbeDialog = false },
            containerColor = iShotColors.DarkroomSurface,
            title = {
                Text(
                    "Camera2 硬件探测报告",
                    color = iShotColors.SilverCream,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = probeReport,
                    color = Color(0xFFD4D4D8),
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 14.sp,
                    modifier = Modifier
                        .height(420.dp)
                        .verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = { showProbeDialog = false }) {
                    Text("关闭", color = iShotColors.FilmAmber)
                }
            }
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            controller.stop()
        }
    }
}

@Composable
private fun ShutterMainDock(
    capabilities: CameraCapabilities?,
    settings: CaptureSettings,
    studio: com.ishot.app.render.StudioConfig,
    isTransparent: Boolean,
    isCapturing: Boolean,
    isDeveloping: Boolean,
    isSleeping: Boolean,
    lastSavedPhoto: com.ishot.app.camera.SavedPhotoResult?,
    shutterPressedAnim: Boolean,
    showZoomRuler: Boolean,
    onToggleZoomRuler: () -> Unit,
    onZoomRatioChange: (Float) -> Unit,
    onSwitchCamera: () -> Unit,
    onOpenExposure: () -> Unit,
    onOpenFilmLook: () -> Unit,
    onShutterClick: () -> Unit,
    onOpenGallery: (android.net.Uri) -> Unit
) {
    val latestZoom by rememberUpdatedState(settings.zoomRatio)
    val latestCaps by rememberUpdatedState(capabilities)
    val baseEq = capabilities?.defaultLensSpec?.eq35mm ?: 24
    val pillBg = if (isTransparent) Color.Black.copy(alpha = 0.38f) else iShotColors.DarkroomSurface
    val activePillBg = if (isTransparent) Color.Black.copy(alpha = 0.65f) else iShotColors.ElevatedCard
    val labelIdleColor = if (isTransparent) iShotColors.SilverCream.copy(alpha = 0.85f) else iShotColors.SecondaryAsh

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Row A: Flip | Slideable Focal-Length Selector (15mm / 24mm / 73mm) | Exposure
        if (showZoomRuler && capabilities?.facing == LensFacingMode.BACK) {
            PrecisionZoomRuler(
                zoomRatio = settings.zoomRatio,
                minZoom = capabilities.zoomRange.lower,
                maxZoom = capabilities.zoomRange.upper.coerceAtMost(15.0f),
                isTransparent = isTransparent,
                onZoomChange = onZoomRatioChange
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (capabilities?.facing == LensFacingMode.FRONT) "后置" else "前置",
                    color = labelIdleColor,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable(enabled = !isCapturing) { onSwitchCamera() }
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                )

                val presets = capabilities?.zoomPresets.orEmpty()
                if (presets.isNotEmpty()) {
                    Surface(
                        color = pillBg,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(0.5.dp, iShotColors.HairlineBorder),
                        modifier = Modifier.pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragStart = { onToggleZoomRuler() },
                                onHorizontalDrag = { _, dragAmount ->
                                    val caps = latestCaps ?: return@detectHorizontalDragGestures
                                    val minZ = caps.zoomRange.lower
                                    val maxZ = caps.zoomRange.upper.coerceAtMost(15.0f)
                                    val logCur = ln(latestZoom.coerceIn(minZ, maxZ))
                                    val next = exp(logCur + dragAmount * 0.0055f)
                                    onZoomRatioChange(next)
                                }
                            )
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            val closestIdx = presets.indices.minByOrNull { idx ->
                                abs(settings.zoomRatio - presets[idx].ratio)
                            } ?: 1

                            presets.forEachIndexed { idx, preset ->
                                val selected = idx == closestIdx
                                val label = if (selected && abs(settings.zoomRatio - preset.ratio) >= 0.08f) {
                                    formatFocalMm(settings.zoomRatio, baseEq)
                                } else {
                                    preset.label
                                }
                                Surface(
                                    color = if (selected) activePillBg else Color.Transparent,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.clickable {
                                        if (selected) {
                                            onToggleZoomRuler()
                                        } else {
                                            onZoomRatioChange(preset.ratio)
                                        }
                                    }
                                ) {
                                    Text(
                                        text = label,
                                        color = if (selected) iShotColors.FilmAmber else labelIdleColor,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = "${capabilities?.defaultLensSpec?.eq35mm ?: 21}mm",
                        color = labelIdleColor,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Text(
                    text = if (settings.exposureMode == ExposureMode.MANUAL) "M 曝光" else "曝光",
                    color = if (settings.exposureMode == ExposureMode.MANUAL) iShotColors.FilmAmber else labelIdleColor,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable { onOpenExposure() }
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Row B: Validated Gallery Thumbnail | Mechanical Shutter | Film & Frame
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val pulseTransition = rememberInfiniteTransition(label = "devPulse")
            val pulseAlpha by pulseTransition.animateFloat(
                initialValue = 0.25f,
                targetValue = 1.0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(650, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "pulseAlpha"
            )
            val thumbBorderColor = when {
                isDeveloping -> iShotColors.FilmAmber.copy(alpha = pulseAlpha)
                lastSavedPhoto != null -> iShotColors.HairlineBorder
                else -> iShotColors.HairlineBorder.copy(alpha = 0.6f)
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(pillBg)
                    .border(
                        width = if (isDeveloping) 1.5.dp else 0.8.dp,
                        color = thumbBorderColor,
                        shape = RoundedCornerShape(10.dp)
                    )
                    .clickable(enabled = lastSavedPhoto != null) {
                        lastSavedPhoto?.uri?.let(onOpenGallery)
                    }
            ) {
                val bmp = lastSavedPhoto?.thumbnail
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "最近成片",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = if (isDeveloping) "···" else "相册",
                        color = labelIdleColor,
                        fontSize = 10.sp
                    )
                }
            }

            val shutterScale by animateFloatAsState(
                targetValue = if (shutterPressedAnim) 0.91f else 1.0f,
                animationSpec = tween(85),
                label = "shutterScale"
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(74.dp)
                    .scale(shutterScale)
                    .clip(CircleShape)
                    .border(2.5.dp, iShotColors.SilverCream, CircleShape)
                    .padding(6.dp)
                    .clip(CircleShape)
                    .background(
                        if (isCapturing || isSleeping) iShotColors.SilverCream.copy(alpha = 0.45f)
                        else iShotColors.SilverCream
                    )
                    .clickable(enabled = !isCapturing) { onShutterClick() }
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(
                            if (settings.exposureMode == ExposureMode.MANUAL) {
                                iShotColors.ShutterCrimson
                            } else {
                                iShotColors.ObsidianBlack.copy(alpha = 0.16f)
                            }
                        )
                )
            }

            Surface(
                color = pillBg,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(
                    0.8.dp,
                    if (studio.frame != FrameStyle.NONE) iShotColors.FilmAmber else iShotColors.HairlineBorder
                ),
                modifier = Modifier
                    .size(50.dp)
                    .clickable { onOpenFilmLook() }
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "胶卷",
                        color = iShotColors.SilverCream,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = studio.filter.preset.shortName,
                        color = iShotColors.FilmAmber,
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}

@Composable
private fun PrecisionZoomRuler(
    zoomRatio: Float,
    minZoom: Float,
    maxZoom: Float,
    isTransparent: Boolean,
    onZoomChange: (Float) -> Unit
) {
    val latestZoom by rememberUpdatedState(zoomRatio)
    val logMin = ln(minZoom)
    val logMax = ln(maxZoom)
    val progress = ((ln(zoomRatio.coerceIn(minZoom, maxZoom)) - logMin) / (logMax - logMin)).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(34.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(if (isTransparent) Color.Black.copy(alpha = 0.45f) else iShotColors.DarkroomSurface)
            .border(0.5.dp, iShotColors.HairlineBorder, RoundedCornerShape(17.dp))
            .pointerInput(minZoom, maxZoom) {
                detectHorizontalDragGestures { _, dragAmount ->
                    val logCur = ln(latestZoom.coerceIn(minZoom, maxZoom))
                    val deltaLog = (dragAmount / size.width.toFloat()) * (logMax - logMin) * 1.15f
                    onZoomChange(exp(logCur + deltaLog))
                }
            }
            .pointerInput(minZoom, maxZoom) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    onZoomChange(exp(logMin + frac * (logMax - logMin)))
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            val totalTicks = 36
            for (i in 0..totalTicks) {
                val frac = i.toFloat() / totalTicks
                val x = size.width * frac
                val isMajor = i % 6 == 0
                val tickH = if (isMajor) size.height * 0.46f else size.height * 0.24f
                val topY = (size.height - tickH) / 2f
                drawLine(
                    color = if (isMajor) iShotColors.SilverCream.copy(alpha = 0.55f) else iShotColors.HairlineBorder,
                    start = Offset(x, topY),
                    end = Offset(x, topY + tickH),
                    strokeWidth = if (isMajor) 2f else 1.2f
                )
            }
            val opticalMarks = floatArrayOf(0.6f, 1.0f, 3.0f)
            opticalMarks.forEach { m ->
                if (m in minZoom..maxZoom) {
                    val mx = size.width * ((ln(m) - logMin) / (logMax - logMin))
                    drawCircle(
                        color = iShotColors.SilverCream.copy(alpha = 0.8f),
                        radius = 3.2f,
                        center = Offset(mx, size.height * 0.82f)
                    )
                }
            }
            val activeX = size.width * progress
            drawLine(
                color = iShotColors.FilmAmber,
                start = Offset(activeX, size.height * 0.12f),
                end = Offset(activeX, size.height * 0.88f),
                strokeWidth = 4.5f
            )
        }
    }
}

@Composable
private fun InlineExposureDock(
    caps: CameraCapabilities,
    settings: CaptureSettings,
    subTab: ExposureSubTab,
    isTransparent: Boolean,
    onSubTabChange: (ExposureSubTab) -> Unit,
    onModeChange: (ExposureMode) -> Unit,
    onEvChange: (Int) -> Unit,
    onIsoSelect: (Int) -> Unit,
    onShutterSelect: (Long) -> Unit,
    onDone: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MiniChip("AUTO", settings.exposureMode == ExposureMode.AUTO, isTransparent) { onModeChange(ExposureMode.AUTO) }
                if (caps.supportsManualSensor) {
                    MiniChip("M 手动", settings.exposureMode == ExposureMode.MANUAL, isTransparent) { onModeChange(ExposureMode.MANUAL) }
                }
            }

            Text(
                text = "完成",
                color = iShotColors.FilmAmber,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clickable { onDone() }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (settings.exposureMode == ExposureMode.AUTO) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = ExposureScales.formatEv(settings.evSteps, caps.evStep),
                    color = if (settings.evSteps == 0) iShotColors.SilverCream else iShotColors.FilmAmber,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .width(68.dp)
                        .clickable { onEvChange(0) }
                )
                Slider(
                    value = settings.evSteps.toFloat(),
                    onValueChange = { onEvChange(it.roundToInt()) },
                    valueRange = caps.evRange.lower.toFloat()..caps.evRange.upper.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = iShotColors.SilverCream,
                        activeTrackColor = iShotColors.FilmAmber,
                        inactiveTrackColor = iShotColors.HairlineBorder
                    ),
                    modifier = Modifier.weight(1f)
                )
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MiniChip("ISO ${settings.manualIso}", subTab == ExposureSubTab.ISO, isTransparent) {
                    onSubTabChange(ExposureSubTab.ISO)
                }
                MiniChip("S ${ExposureScales.formatShutter(settings.manualExposureNs)}", subTab == ExposureSubTab.SHUTTER, isTransparent) {
                    onSubTabChange(ExposureSubTab.SHUTTER)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            val isos = remember(caps.isoRange) { ExposureScales.availableIsos(caps.isoRange) }
            val shutters = remember(caps.exposureTimeRangeNs) {
                ExposureScales.availableShutters(caps.exposureTimeRangeNs)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (subTab == ExposureSubTab.ISO) {
                    isos.forEach { iso ->
                        MiniChip(iso.toString(), iso == settings.manualIso, isTransparent) { onIsoSelect(iso) }
                    }
                } else {
                    shutters.forEach { ns ->
                        MiniChip(ExposureScales.formatShutter(ns), ns == settings.manualExposureNs, isTransparent) {
                            onShutterSelect(ns)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniChip(text: String, selected: Boolean, isTransparent: Boolean, onClick: () -> Unit) {
    val bg = when {
        selected -> iShotColors.FilmAmber.copy(alpha = 0.24f)
        isTransparent -> Color.Black.copy(alpha = 0.42f)
        else -> iShotColors.DarkroomSurface
    }
    Surface(
        color = bg,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(
            if (selected) 1.dp else 0.5.dp,
            if (selected) iShotColors.FilmAmber else iShotColors.HairlineBorder
        ),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = text,
            color = if (selected) iShotColors.FilmAmber else iShotColors.SilverCream,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}
