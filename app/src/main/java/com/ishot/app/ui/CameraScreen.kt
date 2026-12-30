package com.ishot.app.ui

import android.content.Intent
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.SurfaceTexture
import android.os.Build
import android.view.TextureView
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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class ExposureSubTab { ISO, SHUTTER }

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
    val lastSavedPhoto by controller.lastSavedPhoto.collectAsState()
    val statusMessage by controller.statusMessage.collectAsState()

    var activeSurfaceTexture by remember { mutableStateOf<SurfaceTexture?>(null) }
    var focusTapOffset by remember { mutableStateOf<Offset?>(null) }
    var previewBoxSize by remember { mutableStateOf(IntSize.Zero) }
    var showShutterBlink by remember { mutableStateOf(false) }
    var shutterPressedAnim by remember { mutableStateOf(false) }

    // Three strictly separate, non-overlapping UI layers:
    // 1) showSettingsPage -> full-screen body/signature/sound settings
    // 2) showFilmLookSheet -> visual film stocks & hand-drawn frames sheet
    // 3) showExposureBar -> compact inline hardware exposure strip (EV / ISO / Shutter)
    var showSettingsPage by remember { mutableStateOf(false) }
    var showFilmLookSheet by remember { mutableStateOf(false) }
    var showExposureBar by remember { mutableStateOf(false) }
    var exposureSubTab by remember { mutableStateOf(ExposureSubTab.ISO) }

    var showProbeDialog by remember { mutableStateOf(false) }
    var probeReport by remember { mutableStateOf("") }
    var showSavedToast by remember { mutableStateOf(false) }

    // Camera lifecycle binding
    LaunchedEffect(isActive, activeSurfaceTexture) {
        val st = activeSurfaceTexture
        if (isActive && st != null) {
            controller.start(st)
        } else {
            controller.stop()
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
            delay(2800)
            showSavedToast = false
        }
    }

    LaunchedEffect(shutterPressedAnim) {
        if (shutterPressedAnim) {
            showShutterBlink = true
            delay(105)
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
            // 1. Pure Minimalist Top Bar (Left: passive brand/stock indicator | Right: sole Settings page entry)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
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
                    // Sole entry to full-screen Settings Page
                    Surface(
                        color = iShotColors.ElevatedCard,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(0.5.dp, iShotColors.HairlineBorder),
                        modifier = Modifier.clickable {
                            feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                            showFilmLookSheet = false
                            showExposureBar = false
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

            // 2. Hero 3:4 Optical Viewfinder
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(3f / 4f)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black)
                        .onSizeChanged { previewBoxSize = it }
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                if (previewBoxSize.width > 0 && previewBoxSize.height > 0) {
                                    focusTapOffset = offset
                                    feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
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

                    // Live signature placement guide when enabled
                    if (studio.signature.enabled && studio.signature.text.isNotBlank() && previewBoxSize.width > 0) {
                        val sig = studio.signature
                        val tf = remember(sig.font) { FilmPhotoProcessor.loadSignatureTypeface(context, sig.font) }
                        val normX = (sig.anchor.baseX + sig.offsetX).coerceIn(0.08f, 0.92f)
                        val normY = (sig.anchor.baseY + sig.offsetY).coerceIn(0.08f, 0.92f)
                        Box(modifier = Modifier.fillMaxSize().padding(10.dp)) {
                            Text(
                                text = sig.text,
                                style = TextStyle(
                                    fontFamily = FontFamily(tf),
                                    fontSize = (18f * sig.scale).sp,
                                    color = iShotColors.SilverCream.copy(alpha = (sig.alpha * 0.78f).coerceIn(0.25f, 0.85f))
                                ),
                                modifier = Modifier.offset {
                                    IntOffset(
                                        x = ((previewBoxSize.width * normX) - previewBoxSize.width * 0.14f)
                                            .roundToInt()
                                            .coerceIn(0, (previewBoxSize.width - 140).coerceAtLeast(0)),
                                        y = ((previewBoxSize.height * normY) - 42)
                                            .roundToInt()
                                            .coerceIn(0, (previewBoxSize.height - 64).coerceAtLeast(0))
                                    )
                                }
                            )
                        }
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

                    // Optical shutter blackout blink
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showShutterBlink,
                        enter = fadeIn(tween(45)),
                        exit = fadeOut(tween(120)),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.88f)))
                    }

                    // Developing / freshly saved pill
                    val overlayPill = when {
                        isDeveloping -> "暗房冲印中…"
                        showSavedToast && lastSavedPhoto != null -> lastSavedPhoto?.exifSummary
                        statusMessage != null && !statusMessage!!.startsWith("已保存") -> statusMessage
                        else -> null
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !overlayPill.isNullOrBlank() && !showExposureBar,
                        enter = fadeIn(tween(180)),
                        exit = fadeOut(tween(350)),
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

                    // Compact inline Hardware Exposure Strip (toggled solely by "曝光")
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showExposureBar && capabilities != null,
                        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(tween(150)),
                        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(tween(120)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        capabilities?.let { caps ->
                            CompactExposureStrip(
                                caps = caps,
                                settings = settings,
                                subTab = exposureSubTab,
                                onSubTabChange = {
                                    feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                                    exposureSubTab = it
                                },
                                onModeChange = {
                                    feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                                    controller.setExposureMode(it)
                                },
                                onEvChange = { controller.setEvSteps(it) },
                                onIsoSelect = {
                                    feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                                    controller.setManualIso(it)
                                },
                                onShutterSelect = {
                                    feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                                    controller.setManualExposureNs(it)
                                }
                            )
                        }
                    }
                }
            }

            // 3. Minimalist Bottom Control Deck (Every control has a single distinct role)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Row A: Flip Lens | Compact Zoom | Sole Exposure Strip Toggle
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
                            .clickable(enabled = !isCapturing) {
                                feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                                controller.switchCamera()
                            }
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                    )

                    val presets = capabilities?.zoomPresets.orEmpty()
                    if (presets.isNotEmpty()) {
                        Surface(
                            color = iShotColors.DarkroomSurface,
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(0.5.dp, iShotColors.HairlineBorder)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                presets.forEach { preset ->
                                    val selected = abs(settings.zoomRatio - preset.ratio) < 0.15f
                                    Surface(
                                        color = if (selected) iShotColors.ElevatedCard else Color.Transparent,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.clickable {
                                            feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                                            controller.setZoomRatio(preset.ratio)
                                        }
                                    ) {
                                        Text(
                                            text = preset.label,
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

                    // Sole Exposure Strip toggle
                    Text(
                        text = if (settings.exposureMode == ExposureMode.MANUAL) "M 曝光" else "曝光",
                        color = if (showExposureBar || settings.exposureMode == ExposureMode.MANUAL) {
                            iShotColors.FilmAmber
                        } else {
                            iShotColors.SecondaryAsh
                        },
                        fontSize = 12.sp,
                        fontWeight = if (showExposureBar) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier
                            .clickable {
                                feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                                showFilmLookSheet = false
                                showExposureBar = !showExposureBar
                            }
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Row B: Gallery Thumbnail | Mechanical Shutter | Sole Film & Frame Sheet Entry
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
                    val latest = lastSavedPhoto
                    val thumbBorderColor = when {
                        isDeveloping -> iShotColors.FilmAmber.copy(alpha = pulseAlpha)
                        latest != null -> iShotColors.HairlineBorder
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
                            .clickable(enabled = latest != null) {
                                latest?.let { saved ->
                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(saved.uri, "image/jpeg")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    runCatching { context.startActivity(intent) }
                                }
                            }
                    ) {
                        val bmp = latest?.thumbnail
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
                        animationSpec = tween(90),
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
                                if (isCapturing) iShotColors.SilverCream.copy(alpha = 0.55f)
                                else iShotColors.SilverCream
                            )
                            .clickable(enabled = !isCapturing) {
                                shutterPressedAnim = true
                                feedbackEngine.playShutter(studio.shutterSound, studio.hapticsEnabled)
                                controller.takePhoto()
                            }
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

                    // Sole entry for Film Stock & Hand-drawn Frames sheet
                    Surface(
                        color = iShotColors.DarkroomSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            0.8.dp,
                            if (studio.frame != FrameStyle.NONE) iShotColors.FilmAmber else iShotColors.HairlineBorder
                        ),
                        modifier = Modifier
                            .size(50.dp)
                            .clickable {
                                feedbackEngine.triggerTickHaptic(studio.hapticsEnabled)
                                showExposureBar = false
                                showFilmLookSheet = true
                            }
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

        // Layer 2: Film & Frame Sheet (strictly visual craft)
        if (showFilmLookSheet) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.35f))
                    .clickable { showFilmLookSheet = false }
            )
        }
        AnimatedVisibility(
            visible = showFilmLookSheet,
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(tween(180)),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            FilmLookSheet(
                studio = studio,
                onUpdateStudio = { controller.updateStudioConfig(it) },
                onTickHaptic = { feedbackEngine.triggerTickHaptic(studio.hapticsEnabled) },
                onDismiss = { showFilmLookSheet = false }
            )
        }

        // Layer 3: Dedicated Full-Screen Settings Page (Sound, Signature, ProXDR, Grid, Hardware)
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
                    feedbackEngine.playShutter(style, studio.hapticsEnabled)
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
private fun CompactExposureStrip(
    caps: CameraCapabilities,
    settings: CaptureSettings,
    subTab: ExposureSubTab,
    onSubTabChange: (ExposureSubTab) -> Unit,
    onModeChange: (ExposureMode) -> Unit,
    onEvChange: (Int) -> Unit,
    onIsoSelect: (Int) -> Unit,
    onShutterSelect: (Long) -> Unit
) {
    Surface(
        color = iShotColors.ObsidianBlack.copy(alpha = 0.84f),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(0.6.dp, iShotColors.HairlineBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MiniChip("AUTO", settings.exposureMode == ExposureMode.AUTO) { onModeChange(ExposureMode.AUTO) }
                    if (caps.supportsManualSensor) {
                        MiniChip("M 手动", settings.exposureMode == ExposureMode.MANUAL) { onModeChange(ExposureMode.MANUAL) }
                    }
                }
                if (settings.exposureMode == ExposureMode.MANUAL) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MiniChip("ISO ${settings.manualIso}", subTab == ExposureSubTab.ISO) {
                            onSubTabChange(ExposureSubTab.ISO)
                        }
                        MiniChip(ExposureScales.formatShutter(settings.manualExposureNs), subTab == ExposureSubTab.SHUTTER) {
                            onSubTabChange(ExposureSubTab.SHUTTER)
                        }
                    }
                } else {
                    Text(
                        text = ExposureScales.formatEv(settings.evSteps, caps.evStep),
                        color = if (settings.evSteps == 0) iShotColors.SilverCream else iShotColors.FilmAmber,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.clickable { onEvChange(0) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            if (settings.exposureMode == ExposureMode.AUTO) {
                Slider(
                    value = settings.evSteps.toFloat(),
                    onValueChange = { onEvChange(it.roundToInt()) },
                    valueRange = caps.evRange.lower.toFloat()..caps.evRange.upper.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = iShotColors.SilverCream,
                        activeTrackColor = iShotColors.FilmAmber,
                        inactiveTrackColor = iShotColors.HairlineBorder
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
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
}

@Composable
private fun MiniChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) iShotColors.FilmAmber.copy(alpha = 0.22f) else iShotColors.ElevatedCard,
        shape = RoundedCornerShape(7.dp),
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
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
        )
    }
}
