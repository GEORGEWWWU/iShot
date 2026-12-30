package com.ishot.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ishot.app.render.FilmPreset
import com.ishot.app.render.FrameCategory
import com.ishot.app.render.FrameStyle
import com.ishot.app.render.StudioConfig
import kotlin.math.roundToInt

private enum class LookTab(val label: String) {
    FILM("胶卷色彩"),
    FRAME("自绘相框")
}

private enum class FilterAdjustParam(val label: String) {
    INTENSITY("强度"),
    GRAIN("颗粒"),
    VIGNETTE("暗角"),
    WARMTH("色温")
}

/**
 * Ultra-compact in-place bottom dock panel for Film LUTs and Hand-drawn Frames.
 * Lives strictly inside the bottom control area (~195dp) so the 3:4 viewfinder above
 * is NEVER occluded by even 1 pixel.
 */
@Composable
fun InlineFilmLookDock(
    studio: StudioConfig,
    isTransparent: Boolean = false,
    onUpdateStudio: ((StudioConfig) -> StudioConfig) -> Unit,
    onTickHaptic: () -> Unit,
    onDone: () -> Unit
) {
    var activeTab by remember { mutableStateOf(LookTab.FILM) }
    var activeParam by remember { mutableStateOf(FilterAdjustParam.INTENSITY) }
    var activeFrameCat by remember { mutableStateOf(FrameCategory.ARTISAN) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        // Compact header row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LookTab.entries.forEach { tab ->
                    val selected = tab == activeTab
                    Surface(
                        color = if (selected) iShotColors.SilverCream else Color.Transparent,
                        shape = RoundedCornerShape(14.dp),
                        border = if (selected) null else BorderStroke(0.5.dp, iShotColors.HairlineBorder),
                        modifier = Modifier.clickable {
                            onTickHaptic()
                            activeTab = tab
                        }
                    ) {
                        Text(
                            text = tab.label,
                            color = if (selected) iShotColors.ObsidianBlack else iShotColors.SecondaryAsh,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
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

        if (activeTab == LookTab.FILM) {
            val filter = studio.filter
            // Compact horizontal film stock cards
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilmPreset.entries.forEach { preset ->
                    val selected = filter.preset == preset
                    val itemBg = if (isTransparent) {
                        if (selected) Color.Black.copy(alpha = 0.62f) else Color.Black.copy(alpha = 0.36f)
                    } else {
                        if (selected) iShotColors.ElevatedCard else iShotColors.DarkroomSurface
                    }
                    Surface(
                        color = itemBg,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(
                            if (selected) 1.2.dp else 0.6.dp,
                            if (selected) iShotColors.FilmAmber else iShotColors.HairlineBorder
                        ),
                        modifier = Modifier
                            .width(88.dp)
                            .clickable {
                                onTickHaptic()
                                onUpdateStudio { s -> s.copy(filter = s.filter.copy(preset = preset)) }
                            }
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(Color(preset.accentHex))
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = preset.shortName,
                                    color = if (selected) iShotColors.FilmAmber else iShotColors.SecondaryAsh,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = preset.displayName,
                                color = iShotColors.SilverCream,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 4 parameter chips + 1 shared precision slider (saves 130dp vertical space!)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterAdjustParam.entries.forEach { param ->
                        val selected = param == activeParam
                        Surface(
                            color = if (selected) iShotColors.FilmAmber.copy(alpha = 0.2f) else iShotColors.DarkroomSurface,
                            shape = RoundedCornerShape(7.dp),
                            border = BorderStroke(
                                if (selected) 1.dp else 0.5.dp,
                                if (selected) iShotColors.FilmAmber else iShotColors.HairlineBorder
                            ),
                            modifier = Modifier.clickable {
                                onTickHaptic()
                                activeParam = param
                            }
                        ) {
                            Text(
                                text = param.label,
                                color = if (selected) iShotColors.FilmAmber else iShotColors.SecondaryAsh,
                                fontSize = 10.sp,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                val valLabel = when (activeParam) {
                    FilterAdjustParam.INTENSITY -> "${(filter.intensity * 100).roundToInt()}%"
                    FilterAdjustParam.GRAIN -> "${(filter.grain * 100).roundToInt()}%"
                    FilterAdjustParam.VIGNETTE -> "${(filter.vignette * 100).roundToInt()}%"
                    FilterAdjustParam.WARMTH -> when {
                        filter.warmth > 0.03f -> "+${(filter.warmth * 100).roundToInt()}"
                        filter.warmth < -0.03f -> "${(filter.warmth * 100).roundToInt()}"
                        else -> "0"
                    }
                }
                Text(
                    text = valLabel,
                    color = iShotColors.SilverCream,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            val currentVal = when (activeParam) {
                FilterAdjustParam.INTENSITY -> filter.intensity
                FilterAdjustParam.GRAIN -> filter.grain
                FilterAdjustParam.VIGNETTE -> filter.vignette
                FilterAdjustParam.WARMTH -> filter.warmth
            }
            val range = if (activeParam == FilterAdjustParam.WARMTH) -1f..1f else 0f..1f

            Slider(
                value = currentVal,
                onValueChange = { v ->
                    onUpdateStudio { s ->
                        val updated = when (activeParam) {
                            FilterAdjustParam.INTENSITY -> s.filter.copy(intensity = v)
                            FilterAdjustParam.GRAIN -> s.filter.copy(grain = v)
                            FilterAdjustParam.VIGNETTE -> s.filter.copy(vignette = v)
                            FilterAdjustParam.WARMTH -> s.filter.copy(warmth = v)
                        }
                        s.copy(filter = updated)
                    }
                },
                valueRange = range,
                colors = SliderDefaults.colors(
                    thumbColor = iShotColors.SilverCream,
                    activeTrackColor = iShotColors.FilmAmber,
                    inactiveTrackColor = iShotColors.HairlineBorder
                ),
                modifier = Modifier.fillMaxWidth().height(36.dp)
            )
        } else {
            // Hand-drawn Artisan vs Basic category toggle
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FrameCategory.entries.forEach { cat ->
                    val selected = activeFrameCat == cat
                    Text(
                        text = if (cat == FrameCategory.ARTISAN) "原创自绘 (5)" else "基础相框 (3)",
                        color = if (selected) iShotColors.FilmAmber else iShotColors.SecondaryAsh,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier
                            .clickable {
                                onTickHaptic()
                                activeFrameCat = cat
                            }
                            .padding(vertical = 2.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            val frames = remember(activeFrameCat) {
                FrameStyle.entries.filter { it.category == activeFrameCat }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                frames.forEach { style ->
                    val selected = studio.frame == style
                    val itemBg = if (isTransparent) {
                        if (selected) Color.Black.copy(alpha = 0.62f) else Color.Black.copy(alpha = 0.36f)
                    } else {
                        if (selected) iShotColors.ElevatedCard else iShotColors.DarkroomSurface
                    }
                    Surface(
                        color = itemBg,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(
                            if (selected) 1.2.dp else 0.6.dp,
                            if (selected) iShotColors.FilmAmber else iShotColors.HairlineBorder
                        ),
                        modifier = Modifier
                            .width(124.dp)
                            .clickable {
                                onTickHaptic()
                                onUpdateStudio { it.copy(frame = style) }
                            }
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 11.dp, vertical = 10.dp)) {
                            Text(
                                text = style.displayName,
                                color = if (selected) iShotColors.FilmAmber else iShotColors.SilverCream,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = style.subtitle,
                                color = iShotColors.SecondaryAsh,
                                fontSize = 9.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}
