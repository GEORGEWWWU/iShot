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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ishot.app.audio.ShutterSoundStyle
import com.ishot.app.camera.CameraCapabilities
import com.ishot.app.camera.CaptureSettings
import com.ishot.app.render.FilmPhotoProcessor
import com.ishot.app.render.SignatureAnchor
import com.ishot.app.render.SignatureFont
import com.ishot.app.render.StudioConfig
import com.ishot.app.storage.DeviceModelResolver
import kotlin.math.roundToInt

/**
 * Dedicated full-screen secondary settings page.
 * Strictly owns body/personalization preferences: Shutter Sound, Custom Signature, ProXDR, Grid, Hardware Info.
 */
@Composable
fun SettingsPage(
    capabilities: CameraCapabilities?,
    settings: CaptureSettings,
    studio: StudioConfig,
    onUpdateStudio: ((StudioConfig) -> StudioConfig) -> Unit,
    onProXdrToggle: (Boolean) -> Unit,
    onPreviewShutterSound: (ShutterSoundStyle) -> Unit,
    onTickHaptic: () -> Unit,
    onOpenHardwareProbe: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(iShotColors.ObsidianBlack)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top navigation bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "← 返回取景",
                color = iShotColors.FilmAmber,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clickable { onBack() }
                    .padding(vertical = 4.dp)
            )
            Text(
                text = "机身与个性化设置",
                color = iShotColors.SilverCream,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.width(64.dp))
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 6.dp)
        ) {
            // Section 1: Mechanical Shutter Sound & Haptics
            SectionHeader("机械快门声（点击试听）")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ShutterSoundStyle.entries.forEach { style ->
                    val selected = studio.shutterSound == style
                    Surface(
                        color = if (selected) iShotColors.ElevatedCard else iShotColors.DarkroomSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            if (selected) 1.2.dp else 0.6.dp,
                            if (selected) iShotColors.FilmAmber else iShotColors.HairlineBorder
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onUpdateStudio { it.copy(shutterSound = style) }
                                onPreviewShutterSound(style)
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = style.displayName,
                                    color = if (selected) iShotColors.FilmAmber else iShotColors.SilverCream,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(text = style.subtitle, color = iShotColors.SecondaryAsh, fontSize = 11.sp)
                            }
                            if (selected) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(iShotColors.FilmAmber)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            SettingsToggleCard(
                title = "胶片过片拉卷声",
                subtitle = "快门结束后轻柔衔接短促机械拉卷尾音",
                checked = studio.filmWindSoundEnabled,
                onCheckedChange = { enabled ->
                    onTickHaptic()
                    onUpdateStudio { it.copy(filmWindSoundEnabled = enabled) }
                }
            )

            Spacer(modifier = Modifier.height(8.dp))
            SettingsToggleCard(
                title = "线性马达触感反馈",
                subtitle = "快门机械冲击、焦段切换与拨盘阻尼震动",
                checked = studio.hapticsEnabled,
                onCheckedChange = { enabled ->
                    onUpdateStudio { it.copy(hapticsEnabled = enabled) }
                }
            )

            Spacer(modifier = Modifier.height(22.dp))

            // Section 2: Custom Handwritten Signature (fully persisted)
            SectionHeader("自定义艺术签名（自动记忆保存）")
            val sig = studio.signature
            SettingsToggleCard(
                title = "开启成片手写签名",
                subtitle = "支持 4 款极轻量英文手写体与自由坐标定位",
                checked = sig.enabled,
                onCheckedChange = { enabled ->
                    onTickHaptic()
                    onUpdateStudio { it.copy(signature = it.signature.copy(enabled = enabled)) }
                }
            )

            if (sig.enabled) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    color = iShotColors.DarkroomSurface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(0.6.dp, iShotColors.HairlineBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        OutlinedTextField(
                            value = sig.text,
                            onValueChange = { txt ->
                                if (txt.length <= 36) {
                                    onUpdateStudio { it.copy(signature = it.signature.copy(text = txt)) }
                                }
                            },
                            label = { Text("签名文字（英文手写效果最佳）", fontSize = 11.sp) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = iShotColors.FilmAmber,
                                unfocusedBorderColor = iShotColors.HairlineBorder,
                                focusedTextColor = iShotColors.SilverCream,
                                unfocusedTextColor = iShotColors.SilverCream,
                                focusedLabelColor = iShotColors.FilmAmber,
                                unfocusedLabelColor = iShotColors.SecondaryAsh
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(12.dp))
                        Text("艺术手写字体", color = iShotColors.SecondaryAsh, fontSize = 11.sp)
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SignatureFont.entries.forEach { font ->
                                val selected = sig.font == font
                                val tf = remember(font) { FilmPhotoProcessor.loadSignatureTypeface(context, font) }
                                Surface(
                                    color = if (selected) iShotColors.ElevatedCard else iShotColors.ObsidianBlack,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(
                                        if (selected) 1.2.dp else 0.6.dp,
                                        if (selected) iShotColors.FilmAmber else iShotColors.HairlineBorder
                                    ),
                                    modifier = Modifier.clickable {
                                        onTickHaptic()
                                        onUpdateStudio { it.copy(signature = it.signature.copy(font = font)) }
                                    }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = sig.text.ifBlank { "iShot" }.take(14),
                                            style = TextStyle(
                                                fontFamily = FontFamily(tf),
                                                fontSize = 22.sp,
                                                color = if (selected) iShotColors.FilmAmber else iShotColors.SilverCream
                                            )
                                        )
                                        Text(font.displayName, color = iShotColors.SecondaryAsh, fontSize = 9.sp)
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("签名位置", color = iShotColors.SecondaryAsh, fontSize = 11.sp)
                            Text(
                                text = "重置偏移",
                                color = iShotColors.FilmAmber,
                                fontSize = 11.sp,
                                modifier = Modifier.clickable {
                                    onTickHaptic()
                                    onUpdateStudio { it.copy(signature = it.signature.copy(offsetX = 0f, offsetY = 0f)) }
                                }
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            SignatureAnchor.entries.forEach { anchor ->
                                val selected = sig.anchor == anchor
                                Surface(
                                    color = if (selected) iShotColors.FilmAmber.copy(alpha = 0.18f) else iShotColors.ObsidianBlack,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(
                                        if (selected) 1.dp else 0.6.dp,
                                        if (selected) iShotColors.FilmAmber else iShotColors.HairlineBorder
                                    ),
                                    modifier = Modifier.clickable {
                                        onTickHaptic()
                                        onUpdateStudio {
                                            it.copy(signature = it.signature.copy(anchor = anchor, offsetX = 0f, offsetY = 0f))
                                        }
                                    }
                                ) {
                                    Text(
                                        text = anchor.displayName,
                                        color = if (selected) iShotColors.FilmAmber else iShotColors.SilverCream,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        SettingsSliderRow("水平微调", "${(sig.offsetX * 100).roundToInt()}%", sig.offsetX, -0.35f..0.35f) { v ->
                            onUpdateStudio { it.copy(signature = it.signature.copy(offsetX = v)) }
                        }
                        SettingsSliderRow("垂直微调", "${(sig.offsetY * 100).roundToInt()}%", sig.offsetY, -0.35f..0.35f) { v ->
                            onUpdateStudio { it.copy(signature = it.signature.copy(offsetY = v)) }
                        }
                        SettingsSliderRow("字号缩放", "${"%.1f".format(sig.scale)}x", sig.scale, 0.6f..1.8f) { v ->
                            onUpdateStudio { it.copy(signature = it.signature.copy(scale = v)) }
                        }
                        SettingsSliderRow("墨水浓度", "${(sig.alpha * 100).roundToInt()}%", sig.alpha, 0.35f..1.0f) { v ->
                            onUpdateStudio { it.copy(signature = it.signature.copy(alpha = v)) }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            // Section 3: Imaging & Camera Body
            SectionHeader("画质与机身")
            if (capabilities?.supportsUltraHdr == true) {
                SettingsToggleCard(
                    title = "硬件双曝光 ProXDR (Ultra HDR)",
                    subtitle = "传感器硬件 0 EV + -2.3 EV 双帧真包围，真实物理高光融合（全滤镜与全相框支持）",
                    checked = settings.proXdrEnabled,
                    onCheckedChange = {
                        onTickHaptic()
                        onProXdrToggle(it)
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            SettingsToggleCard(
                title = "取景三分线网格",
                subtitle = "极细低干扰构图参考线",
                checked = studio.showGrid,
                onCheckedChange = {
                    onTickHaptic()
                    onUpdateStudio { s -> s.copy(showGrid = it) }
                }
            )

            Spacer(modifier = Modifier.height(10.dp))

            Surface(
                color = iShotColors.DarkroomSurface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(0.6.dp, iShotColors.HairlineBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenHardwareProbe() }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Camera2 硬件探测报告", color = iShotColors.SilverCream, fontSize = 13.sp)
                        Text(
                            text = "当前设备：${DeviceModelResolver.getMarketModel()}",
                            color = iShotColors.SecondaryAsh,
                            fontSize = 11.sp
                        )
                    }
                    Text("查看 →", color = iShotColors.FilmAmber, fontSize = 12.sp)
                }
            }

            Spacer(modifier = Modifier.height(28.dp))
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        color = iShotColors.SecondaryAsh,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.6.sp,
        modifier = Modifier.padding(start = 2.dp, bottom = 8.dp)
    )
}

@Composable
private fun SettingsToggleCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        color = iShotColors.DarkroomSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(0.6.dp, iShotColors.HairlineBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(title, color = iShotColors.SilverCream, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Spacer(modifier = Modifier.height(2.dp))
                Text(subtitle, color = iShotColors.SecondaryAsh, fontSize = 11.sp)
            }
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = iShotColors.ObsidianBlack,
                    checkedTrackColor = iShotColors.FilmAmber,
                    uncheckedThumbColor = iShotColors.SecondaryAsh,
                    uncheckedTrackColor = iShotColors.ObsidianBlack
                )
            )
        }
    }
}

@Composable
private fun SettingsSliderRow(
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
            modifier = Modifier.width(48.dp)
        )
    }
}
