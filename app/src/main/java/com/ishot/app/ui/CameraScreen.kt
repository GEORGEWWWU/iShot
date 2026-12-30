package com.ishot.app.ui

import android.content.Intent
import android.graphics.ColorMatrixColorFilter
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

    var activeSurfaceTexture by remember { mutableStateOf<SurfaceTexture?>(null) }
    var focusTapOffset by remember { mutableStateOf<Offset?>(null) }
    var previewBoxSize by remember { mutableStateOf(IntSize.Zero) }
    var sigTextSize by remember { mutableStateOf(IntSize.Zero) }
    var showShutterBlink by remember { mutableStateOf(false) }
    var shutterPressedAnim by remember { mutableStateOf(false) }

    // Zero-occlusion bottom dock state + dedicated full-screen settings page
    var dockMode by remember { mutableStateOf(BottomDockMode.SHUTTER) }
    var exposureSubTab by remember { mutableStateOf(ExposureSubTab.ISO) }
    var showSettingsPage by remember { mutableStateOf(false) }

    // Smooth zoom ruler & transient zoom HUD
    var showZoomRuler by remember { mutableStateOf(false) }
    var lastZoomInteractionMs by remember { mutableLongStateOf(0L) }
    var lastZoomHapticNotch by remember { mutableStateOf(-1) }

    // Auto-sleep idle tracker
    var lastUserActivityMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    var showProbeDialog by remember { mutableStateOf(false) }
    var probeReport by remember { mutableStateOf("") }
    var showSavedToast by remember { mutableStateOf(false) }

    val latestZoom by rememberUpdatedState(settings.zoomRatio)
    val latestCaps by rememberUpdatedState(capabilities)
    val latestHaptics by rememberUpdatedState(studio.hapticsEnabled)

    // System back gesture/button handling: navigate back inside app instead of exiting to launcher
    BackHandler(enabled = showSettingsPage) {
        showSettingsPage = false
    }
    BackHandler(enabled = !showSettingsPage && dockMode != BottomDockMode.SHUTTER) {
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

        // Subtle mechanical detent haptic when crossing optical lens switch boundaries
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

    // Bind Camera2 lifecycle
    LaunchedEffect(isActive, activeSurfaceTexture) {
        val st = activeSurfaceTexture
        if (isActive && st != null && !showSettingsPage) {
            controller.start(st)
        } else if (!isActive) {
            controller.stop()
        }
    }

    // Immediately power down camera sensor when entering full-screen SettingsPage, wake on return
    LaunchedEffect(showSettingsPage, isActive) {
        if (!isActive) return@LaunchedEffect
        if (showSettingsPage) {
            controller.sleepCamera()
        } else {
            lastUserActivityMs = System.currentTimeMillis()
            controller.wakeCamera()
        }
    }

    // Thermal-saving idle auto-sleep after 45 seconds of inactivity
    LaunchedEffect(lastUserActivityMs, showSettingsPage, isActive, isCapturing, isDeveloping) {
        if (!isActive || showSettingsPage || isCapturing || isDeveloping) return@LaunchedEffect
        delay(IDLE_SLEEP_TIMEOUT_MS)
        if (!showSettingsPage && !isCapturing && !isDeveloping) {
            controller.sleepCamera()
        }
    }

    // Auto-collapse expanded zoom ruler 1.5s after last drag/pinch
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
        if (lastSavedPhoto != null) {
            showSavedToast = true
            delay(2600)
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
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // 1. Minimalist Top Bar (Pure status + sole Settings entry)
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
                        color = iShotColors.SecondaryAsh,
                        fontSize = 11.sp
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (capabilities?.supportsUltraHdr == true && settings.proXdrEnabled && studio.frame == FrameStyle.NONE) {
                        Text(
                            text = "ProXDR",
                            color = iShotColors.FilmAmber,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (settings.exposureMode == ExposureMode.MANUAL) {
                        Text(
                            text = "M",
                            color = iShotColors.ShutterCrimson,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Surface(
                        color = iShotColors.ElevatedCard,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(0.5.dp, iShotColors.HairlineBorder),
                        modifier = Modifier.clickable {
                            touchActivity()
                            feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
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

            // 2. Hero 3:4 Optical Viewfinder — NEVER OCCLUDED by any control panel!
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(3f / 4f)
                    .clip(RoundedCornerShape(4.dp))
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
                                    activeSurfaceTexture = surface
                                }

                                override fun onSurfaceTextureSizeChanged(
                                    surface: SurfaceTexture,
                                    width: Int,
                                    height: Int
                                ) = Unit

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

                // Live signature placement guide — matches FilmPhotoProcessor.drawSignature 1:1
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

                // Transient optical zoom badge while zooming (shows live eq35mm + seamless physical lens)
                androidx.compose.animation.AnimatedVisibility(
                    visible = showZoomRuler && !isSleeping,
                    enter = fadeIn(tween(120)),
                    exit = fadeOut(tween(260)),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                ) {
                    val eqDisplay = (24f * settings.zoomRatio).roundToInt()
                    Surface(
                        color = iShotColors.ObsidianBlack.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(0.5.dp, iShotColors.HairlineBorder)
                    ) {
                        Text(
                            text = "${"%.1f".format(settings.zoomRatio)}x · ${eqDisplay}mm",
                            color = iShotColors.FilmAmber,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 4.dp)
                        )
                    }
                }

                // Shutter curtain blackout blink
                androidx.compose.animation.AnimatedVisibility(
                    visible = showShutterBlink,
                    enter = fadeIn(tween(40)),
                    exit = fadeOut(tween(115)),
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.88f)))
                }

                // Auto-sleep thermal-saving curtain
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
                            Text(
                                text = "镜头已自动休眠降温",
                                color = iShotColors.SilverCream,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "轻触取景框瞬间唤醒",
                                color = iShotColors.SecondaryAsh,
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                // Developing / newly saved transient pill
                val overlayPill = when {
                    isDeveloping -> "暗房冲印中…"
                    showSavedToast && lastSavedPhoto != null -> lastSavedPhoto?.exifSummary
                    statusMessage != null && !statusMessage!!.startsWith("已保存") -> statusMessage
                    else -> null
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = !overlayPill.isNullOrBlank() && !isSleeping,
                    enter = fadeIn(tween(160)),
                    exit = fadeOut(tween(320)),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp, start = 16.dp, end = 16.dp)
                ) {
                    Surface(
                        color = iShotColors.ObsidianBlack.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(0.5.dp, iShotColors.HairlineBorder)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            if (isDeveloping) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(iShotColors.FilmAmber)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text(
                                text = overlayPill.orEmpty(),
                                color = iShotColors.SilverCream,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // 3. Dedicated Below-Viewfinder Control Dock (Zero Occlusion: morphs in place!)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                AnimatedContent(
                    targetState = dockMode,
                    transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
                    label = "dockModeMorph"
                ) { mode ->
                    when (mode) {
                        BottomDockMode.SHUTTER -> {
                            ShutterMainDock(
                                capabilities = capabilities,
                                settings = settings,
                                studio = studio,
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
                                    controller.takePhoto()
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
        }

        // Dedicated Full-Screen Settings Page (Body, Sound, Signature, ProXDR, Grid, Hardware)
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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Row A: Flip | Slideable Zoom Bar / Expanded Ruler | Sole Exposure Trigger
        if (showZoomRuler && capabilities?.facing == LensFacingMode.BACK) {
            PrecisionZoomRuler(
                zoomRatio = settings.zoomRatio,
                minZoom = capabilities.zoomRange.lower,
                maxZoom = capabilities.zoomRange.upper.coerceAtMost(15.0f),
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
                    color = iShotColors.SecondaryAsh,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable(enabled = !isCapturing) { onSwitchCamera() }
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                )

                val presets = capabilities?.zoomPresets.orEmpty()
                if (presets.isNotEmpty()) {
                    // Supports both direct tap on 0.6x/1x/3x AND horizontal drag to slide zoom seamlessly!
                    Surface(
                        color = iShotColors.DarkroomSurface,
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
                                    "${"%.1f".format(settings.zoomRatio)}x"
                                } else {
                                    preset.label
                                }
                                Surface(
                                    color = if (selected) iShotColors.ElevatedCard else Color.Transparent,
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
                                        color = if (selected) iShotColors.FilmAmber else iShotColors.SecondaryAsh,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Text(
                        text = "${capabilities?.defaultLensSpec?.eq35mm ?: 21}mm",
                        color = iShotColors.SecondaryAsh,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Text(
                    text = if (settings.exposureMode == ExposureMode.MANUAL) "M 曝光" else "曝光",
                    color = if (settings.exposureMode == ExposureMode.MANUAL) iShotColors.FilmAmber else iShotColors.SecondaryAsh,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clickable { onOpenExposure() }
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Row B: Thumbnail | Mechanical Shutter | Film & Frame Trigger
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
                    .background(iShotColors.DarkroomSurface)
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
                        color = iShotColors.SecondaryAsh,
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
                    .size(76.dp)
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
                color = iShotColors.DarkroomSurface,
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

/**
 * Logarithmic precision horizontal zoom wheel ruler (0.6x ~ 15.0x) with optical lens notch ticks.
 */
@Composable
private fun PrecisionZoomRuler(
    zoomRatio: Float,
    minZoom: Float,
    maxZoom: Float,
    onZoomChange: (Float) -> Unit
) {
    val latestZoom by rememberUpdatedState(zoomRatio)
    val logMin = ln(minZoom)
    val logMax = ln(maxZoom)
    val progress = ((ln(zoomRatio.coerceIn(minZoom, maxZoom)) - logMin) / (logMax - logMin)).coerceIn(0f, 1f)

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .clip(RoundedCornerShape(17.dp))
                .background(iShotColors.DarkroomSurface)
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

                // Highlight optical lens switch markers (0.6x, 1x, 3x)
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

                // Active amber thumb needle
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
}

/**
 * Compact in-place Exposure Dock that sits strictly below the viewfinder (zero occlusion).
 */
@Composable
private fun InlineExposureDock(
    caps: CameraCapabilities,
    settings: CaptureSettings,
    subTab: ExposureSubTab,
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
                MiniChip("AUTO", settings.exposureMode == ExposureMode.AUTO) { onModeChange(ExposureMode.AUTO) }
                if (caps.supportsManualSensor) {
                    MiniChip("M 手动", settings.exposureMode == ExposureMode.MANUAL) { onModeChange(ExposureMode.MANUAL) }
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

        Spacer(modifier = Modifier.height(12.dp))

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
                MiniChip("ISO ${settings.manualIso}", subTab == ExposureSubTab.ISO) {
                    onSubTabChange(ExposureSubTab.ISO)
                }
                MiniChip("S ${ExposureScales.formatShutter(settings.manualExposureNs)}", subTab == ExposureSubTab.SHUTTER) {
                    onSubTabChange(ExposureSubTab.SHUTTER)
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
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
                        MiniChip(iso.toString(), iso == settings.manualIso) { onIsoSelect(iso) }
                    }
                } else {
                    shutters.forEach { ns ->
                        MiniChip(ExposureScales.formatShutter(ns), ns == settings.manualExposureNs) {
                            onShutterSelect(ns)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) iShotColors.FilmAmber.copy(alpha = 0.22f) else iShotColors.DarkroomSurface,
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
