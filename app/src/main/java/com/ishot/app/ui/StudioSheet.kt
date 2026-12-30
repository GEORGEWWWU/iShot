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
import androidx.compose.foundation.layout.navigationBarsPadding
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

/**
 * Focused bottom sheet strictly for visual film craft: Film Stock LUTs & Hand-drawn Film Frames.
 * Exposure controls and body/signature settings are intentionally separated from here.
 */
@Composable
fun FilmLookSheet(
    studio: StudioConfig,
    onUpdateStudio: ((StudioConfig) -> StudioConfig) -> Unit,
    onTickHaptic: () -> Unit,
    onDismiss: () -> Unit
) {
    var activeTab by remember { mutableStateOf(LookTab.FILM) }

    Surface(
        color = iShotColors.DarkroomSurface,
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        border = BorderStroke(0.5.dp, iShotColors.HairlineBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(top = 10.dp, bottom = 16.dp, start = 16.dp, end = 16.dp)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(iShotColors.HairlineBorder)
            )
            Spacer(modifier = Modifier.height(10.dp))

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
                            shape = RoundedCornerShape(16.dp),
                            border = if (selected) null else BorderStroke(0.5.dp, iShotColors.HairlineBorder),
                            modifier = Modifier.clickable {
                                onTickHaptic()
                                activeTab = tab
                            }
                        ) {
                            Text(
                                text = tab.label,
                                color = if (selected) iShotColors.ObsidianBlack else iShotColors.SecondaryAsh,
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                Text(
                    text = "收起",
                    color = iShotColors.FilmAmber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clickable { onDismiss() }
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (activeTab == LookTab.FILM) {
                FilmStockSelector(studio = studio, onUpdateStudio = onUpdateStudio, onTickHaptic = onTickHaptic)
            } else {
                FrameStyleSelector(studio = studio, onUpdateStudio = onUpdateStudio, onTickHaptic = onTickHaptic)
            }
        }
    }
}

@Composable
private fun FilmStockSelector(
    studio: StudioConfig,
    onUpdateStudio: ((StudioConfig) -> StudioConfig) -> Unit,
    onTickHaptic: () -> Unit
) {
    val filter = studio.filter
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilmPreset.entries.forEach { preset ->
            val selected = filter.preset == preset
            Surface(
                color = if (selected) iShotColors.ElevatedCard else iShotColors.ObsidianBlack,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(
                    if (selected) 1.2.dp else 0.6.dp,
                    if (selected) iShotColors.FilmAmber else iShotColors.HairlineBorder
                ),
                modifier = Modifier
                    .width(98.dp)
                    .clickable {
                        onTickHaptic()
                        onUpdateStudio { s -> s.copy(filter = s.filter.copy(preset = preset)) }
                    }
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(Color(preset.accentHex))
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = preset.shortName,
                            color = if (selected) iShotColors.FilmAmber else iShotColors.SecondaryAsh,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = preset.displayName,
                        color = iShotColors.SilverCream,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                    Text(
                        text = preset.tagLine,
                        color = iShotColors.SecondaryAsh,
                        fontSize = 9.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(12.dp))

    LookSliderRow("胶卷强度", "${(filter.intensity * 100).roundToInt()}%", filter.intensity, 0f..1f) { v ->
        onUpdateStudio { it.copy(filter = it.filter.copy(intensity = v)) }
    }
    LookSliderRow("银盐颗粒", "${(filter.grain * 100).roundToInt()}%", filter.grain, 0f..1f) { v ->
        onUpdateStudio { it.copy(filter = it.filter.copy(grain = v)) }
    }
    LookSliderRow("镜头暗角", "${(filter.vignette * 100).roundToInt()}%", filter.vignette, 0f..1f) { v ->
        onUpdateStudio { it.copy(filter = it.filter.copy(vignette = v)) }
    }
    LookSliderRow(
        label = "色温微调",
        valueText = when {
            filter.warmth > 0.03f -> "+${(filter.warmth * 100).roundToInt()}"
            filter.warmth < -0.03f -> "${(filter.warmth * 100).roundToInt()}"
            else -> "0"
        },
        value = filter.warmth,
        range = -1f..1f
    ) { v ->
        onUpdateStudio { it.copy(filter = it.filter.copy(warmth = v)) }
    }
}

@Composable
private fun FrameStyleSelector(
    studio: StudioConfig,
    onUpdateStudio: ((StudioConfig) -> StudioConfig) -> Unit,
    onTickHaptic: () -> Unit
) {
    val artisanFrames = remember { FrameStyle.entries.filter { it.category == FrameCategory.ARTISAN } }
    val basicFrames = remember { FrameStyle.entries.filter { it.category == FrameCategory.BASIC } }

    Text(
        text = "原创自绘胶片相框",
        color = iShotColors.FilmAmber,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium
    )
    Spacer(modifier = Modifier.height(8.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        artisanFrames.forEach { style ->
            FrameCard(
                style = style,
                selected = studio.frame == style,
                onClick = {
                    onTickHaptic()
                    onUpdateStudio { it.copy(frame = style) }
                }
            )
        }
    }

    Spacer(modifier = Modifier.height(14.dp))
    Text(
        text = "基础相框",
        color = iShotColors.SecondaryAsh,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium
    )
    Spacer(modifier = Modifier.height(8.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        basicFrames.forEach { style ->
            FrameCard(
                style = style,
                selected = studio.frame == style,
                onClick = {
                    onTickHaptic()
                    onUpdateStudio { it.copy(frame = style) }
                }
            )
        }
    }
}

@Composable
private fun FrameCard(
    style: FrameStyle,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        color = if (selected) iShotColors.ElevatedCard else iShotColors.ObsidianBlack,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            if (selected) 1.2.dp else 0.6.dp,
            if (selected) iShotColors.FilmAmber else iShotColors.HairlineBorder
        ),
        modifier = Modifier
            .width(124.dp)
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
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

@Composable
private fun LookSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = iShotColors.SecondaryAsh, fontSize = 11.sp, modifier = Modifier.width(56.dp))
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = iShotColors.SilverCream,
                activeTrackColor = iShotColors.FilmAmber,
                inactiveTrackColor = iShotColors.HairlineBorder
            ),
            modifier = Modifier.weight(1f)
        )
        Text(
            text = valueText,
            color = iShotColors.SilverCream,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(44.dp)
        )
    }
}
