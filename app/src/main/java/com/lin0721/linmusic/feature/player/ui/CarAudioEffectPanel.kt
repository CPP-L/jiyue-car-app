package com.lin0721.linmusic.feature.player.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lin0721.linmusic.core.player.JamesDspConfig
import com.lin0721.linmusic.core.player.JamesDspCrossfeedOption
import com.lin0721.linmusic.core.player.JamesDspNative
import com.lin0721.linmusic.core.player.JamesDspPreset
import com.lin0721.linmusic.core.player.JamesDspReverbOption
import com.lin0721.linmusic.core.preferences.SettingsPreferences
import com.lin0721.linmusic.core.ui.components.MelodiaSwitch
import com.lin0721.linmusic.core.ui.interaction.pressable
import com.lin0721.linmusic.core.ui.theme.MelodiaColors
import com.lin0721.linmusic.core.ui.theme.MelodiaPress
import com.lin0721.linmusic.core.ui.theme.MelodiaSpacing
import com.lin0721.linmusic.core.ui.theme.uiTween
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * JamesDSP 车载音效控制台（大触控热区 >= 56dp，唯一音效引擎）：
 * - 基于 RootlessJamesDSP (`libjamesdsp` GPL-3.0) 进程内零延迟 DSP；
 * - 无需 Root / Shizuku / ADB / 录屏权限，零捕获延迟，零回声环路；
 * - 支持 6 个快捷预设、动态低音、电子管暖声、立体声展宽、BS2B 交叉馈送、混响、响度均衡、输出限幅/增益与 15 段 FIR EQ。
 */
@Composable
fun CarAudioEffectSection(
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
    settingsPreferences: SettingsPreferences = koinInject()
) {
    val jdspConfig by settingsPreferences.jamesDspConfig.collectAsStateWithLifecycle(
        initialValue = JamesDspConfig.DEFAULT
    )
    val customPresets by settingsPreferences.jamesDspCustomPresets.collectAsStateWithLifecycle(
        initialValue = emptyList()
    )
    val jdspRuntimeFailed by JamesDspNative.runtimeFailed.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val jdspAvailable = JamesDspNative.isAvailable && !jdspRuntimeFailed
    var showAdvanced by remember { mutableStateOf(false) }
    var showEq by remember { mutableStateOf(false) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var draftPresetName by remember { mutableStateOf("") }
    var draftConfig by remember { mutableStateOf<JamesDspConfig?>(null) }
    val displayConfig = draftConfig ?: jdspConfig

    fun updateJdsp(next: JamesDspConfig) {
        draftConfig = null
        scope.launch { settingsPreferences.saveJamesDspConfig(next) }
    }

    fun commitDraft(fallback: JamesDspConfig = displayConfig) {
        val toSave = draftConfig ?: fallback
        draftConfig = null
        scope.launch { settingsPreferences.saveJamesDspConfig(toSave) }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        if (showHeader) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = MelodiaSpacing.sm),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "JamesDSP 音效",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                val statusText = when {
                    jdspRuntimeFailed -> "引擎异常（已回退直通）"
                    !jdspAvailable -> "引擎不可用（直通）"
                    displayConfig.enabled -> "进程内 DSP 已启用"
                    else -> "原声直通"
                }
                Text(
                    text = statusText,
                    color = if (jdspAvailable && displayConfig.enabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // JamesDSP 总开关卡片
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MelodiaColors.Overlay.copy(alpha = 0.05f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp)
                    .pressable(
                        style = MelodiaPress.Row,
                        enabled = jdspAvailable,
                        onClick = { updateJdsp(displayConfig.copy(enabled = !displayConfig.enabled)) }
                    )
                    .padding(horizontal = MelodiaSpacing.md, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = MelodiaSpacing.md)
                ) {
                    Text(
                        text = "启用 JamesDSP 音效引擎",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = when {
                            jdspRuntimeFailed -> "libjamesdsp 运行异常，已自动降级为原声直通"
                            jdspAvailable -> "低音增强 · 胆机电子管 · 声场 · 混响 · 15 段 FIR EQ（免 Root）"
                            else -> "当前构建未加载 libjamesdsp 原生库，保持原声直通"
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                MelodiaSwitch(
                    checked = displayConfig.enabled && jdspAvailable,
                    enabled = jdspAvailable,
                    onCheckedChange = { checked ->
                        updateJdsp(displayConfig.copy(enabled = checked))
                    }
                )
            }
            if (jdspAvailable && displayConfig.enabled) {
                HorizontalDivider(color = MelodiaColors.Divider)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .pressable(
                            style = MelodiaPress.Row,
                            onClick = { updateJdsp(displayConfig.copy(lowPowerEqOnly = !displayConfig.lowPowerEqOnly)) }
                        )
                        .padding(horizontal = MelodiaSpacing.md, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = MelodiaSpacing.md)) {
                        Text(
                            text = "纯 15 段 EQ 节能模式",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "关闭低音/电子管/混响等高算力模块，高温/导航多任务更省电",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    MelodiaSwitch(
                        checked = displayConfig.lowPowerEqOnly,
                        onCheckedChange = { checked ->
                            updateJdsp(displayConfig.copy(lowPowerEqOnly = checked))
                        }
                    )
                }
            }
        }

        if (jdspAvailable) {
            Spacer(modifier = Modifier.height(12.dp))

            // 2 列大触控预设网格（6 个 JamesDSP 预设）
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                JamesDspPreset.entries.chunked(2).forEach { rowPresets ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowPresets.forEach { preset ->
                            val selected = if (preset == JamesDspPreset.FLAT) {
                                !displayConfig.enabled || displayConfig.presetKey == preset.key
                            } else {
                                displayConfig.enabled && displayConfig.presetKey == preset.key
                            }
                            AudioPresetTile(
                                title = preset.displayName,
                                description = preset.description,
                                selected = selected,
                                enabled = true,
                                onClick = {
                                    draftConfig = null
                                    scope.launch {
                                        settingsPreferences.applyJamesDspPreset(preset)
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 我的自定义预设（最多 6 套，支持保存/切换/删除）
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "我的预设（${customPresets.size}/${com.lin0721.linmusic.core.player.JamesDspCustomPreset.MAX_COUNT}）",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    AudioToggleChip(
                        label = "保存当前预设",
                        selected = false,
                        onClick = {
                            draftPresetName = ""
                            showSavePresetDialog = true
                        }
                    )
                }
                if (customPresets.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        customPresets.forEach { preset ->
                            val selected = displayConfig.enabled && displayConfig.presetKey == "custom:${preset.id}"
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                AudioToggleChip(
                                    label = preset.name,
                                    selected = selected,
                                    onClick = { updateJdsp(preset.config) }
                                )
                                Box(
                                    modifier = Modifier
                                        .heightIn(min = 56.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MelodiaColors.Overlay.copy(alpha = 0.05f))
                                        .pressable(style = MelodiaPress.Pill, onClick = {
                                            scope.launch { settingsPreferences.deleteJamesDspCustomPreset(preset.id) }
                                        })
                                        .padding(horizontal = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "删除",
                                        color = MaterialTheme.colorScheme.error,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (showSavePresetDialog) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { showSavePresetDialog = false },
                    title = { Text("保存自定义预设") },
                    text = {
                        androidx.compose.material3.OutlinedTextField(
                            value = draftPresetName,
                            onValueChange = { draftPresetName = it.take(16) },
                            label = { Text("预设名称（如：通勤人声）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(
                            modifier = Modifier.heightIn(min = 56.dp),
                            onClick = {
                                val name = draftPresetName.trim().ifEmpty { "自定义${customPresets.size + 1}" }
                                val toSave = displayConfig.copy(enabled = true)
                                showSavePresetDialog = false
                                scope.launch { settingsPreferences.saveJamesDspCustomPreset(name, toSave) }
                            }
                        ) { Text("保存") }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(
                            modifier = Modifier.heightIn(min = 56.dp),
                            onClick = { showSavePresetDialog = false }
                        ) { Text("取消") }
                    }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AudioToggleChip(
                    label = if (showAdvanced) "收起音效精调" else "音效精调（低音/电子管/声场）",
                    selected = showAdvanced,
                    onClick = { showAdvanced = !showAdvanced },
                    modifier = Modifier.weight(1f)
                )
                AudioToggleChip(
                    label = if (showEq) "收起 15 段 EQ" else "15 段 FIR EQ",
                    selected = showEq,
                    onClick = { showEq = !showEq },
                    modifier = Modifier.weight(0.75f)
                )
            }

            AnimatedVisibility(visible = showAdvanced) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MelodiaColors.Overlay.copy(alpha = 0.05f))
                        .padding(horizontal = MelodiaSpacing.md, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DspSliderRow(
                        label = "动态低音增强",
                        valueText = "${formatOneDecimal(displayConfig.bassBoostDb)} dB",
                        value = displayConfig.bassBoostDb,
                        valueRange = 0f..15f,
                        onValueChange = { v -> draftConfig = displayConfig.copy(enabled = true, bassBoostDb = v) },
                        onValueChangeFinished = { commitDraft() }
                    )
                    DspSliderRow(
                        label = "电子管暖声",
                        valueText = "${displayConfig.tubeLevel.roundToInt()}%",
                        value = displayConfig.tubeLevel,
                        valueRange = 0f..100f,
                        onValueChange = { v -> draftConfig = displayConfig.copy(enabled = true, tubeLevel = v) },
                        onValueChangeFinished = { commitDraft() }
                    )
                    DspSliderRow(
                        label = "立体声声场展宽",
                        valueText = "${displayConfig.stereoWidth.roundToInt()}%",
                        value = displayConfig.stereoWidth,
                        valueRange = 0f..100f,
                        onValueChange = { v -> draftConfig = displayConfig.copy(enabled = true, stereoWidth = v) },
                        onValueChangeFinished = { commitDraft() }
                    )
                    DspSliderRow(
                        label = "后级输出增益",
                        valueText = "${formatSignedOneDecimal(displayConfig.postGainDb)} dB",
                        value = displayConfig.postGainDb,
                        valueRange = -12f..6f,
                        onValueChange = { v -> draftConfig = displayConfig.copy(enabled = true, postGainDb = v) },
                        onValueChangeFinished = { commitDraft() }
                    )
                    DspSliderRow(
                        label = "防削波限幅阈值",
                        valueText = "${formatOneDecimal(displayConfig.limiterThresholdDb)} dB",
                        value = displayConfig.limiterThresholdDb,
                        valueRange = -12f..0f,
                        onValueChange = { v -> draftConfig = displayConfig.copy(enabled = true, limiterThresholdDb = v) },
                        onValueChangeFinished = { commitDraft() }
                    )

                    HorizontalDivider(color = MelodiaColors.Divider)

                    Text(
                        text = "BS2B 交叉馈送",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        JamesDspCrossfeedOption.entries.forEach { opt ->
                            AudioToggleChip(
                                label = opt.displayName,
                                selected = displayConfig.crossfeedMode == opt.mode,
                                onClick = { updateJdsp(displayConfig.copy(enabled = true, crossfeedMode = opt.mode)) }
                            )
                        }
                    }

                    Text(
                        text = "空间混响",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        JamesDspReverbOption.entries.forEach { opt ->
                            AudioToggleChip(
                                label = opt.displayName,
                                selected = displayConfig.reverbPreset == opt.preset,
                                onClick = { updateJdsp(displayConfig.copy(enabled = true, reverbPreset = opt.preset)) }
                            )
                        }
                    }

                    HorizontalDivider(color = MelodiaColors.Divider)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .pressable(
                                style = MelodiaPress.Row,
                                onClick = {
                                    updateJdsp(displayConfig.copy(enabled = true, companderEnabled = !displayConfig.companderEnabled))
                                }
                            ),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = MelodiaSpacing.md)) {
                            Text(
                                text = "动态响度均衡 (Compander)",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "轻柔压缩动态落差，适合高速胎噪环境",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.5.sp
                            )
                        }
                        MelodiaSwitch(
                            checked = displayConfig.companderEnabled,
                            onCheckedChange = { checked ->
                                updateJdsp(displayConfig.copy(enabled = true, companderEnabled = checked))
                            }
                        )
                    }
                }
            }

            AnimatedVisibility(visible = showEq) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MelodiaColors.Overlay.copy(alpha = 0.05f))
                        .padding(horizontal = MelodiaSpacing.md, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "15 段 FIR 线性相位均衡器",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 56.dp)
                                    .width(56.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .pressable(style = MelodiaPress.Pill, onClick = {
                                        updateJdsp(
                                            displayConfig.copy(
                                                eqEnabled = false,
                                                eqGains = List(JamesDspConfig.BAND_COUNT) { 0f }
                                            )
                                        )
                                    }),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "归零",
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            MelodiaSwitch(
                                checked = displayConfig.eqEnabled,
                                onCheckedChange = { checked ->
                                    updateJdsp(displayConfig.copy(enabled = if (checked) true else displayConfig.enabled, eqEnabled = checked))
                                }
                            )
                        }
                    }

                    val gains = JamesDspConfig.normalizeEqGains(displayConfig.eqGains)
                    for (idx in 0 until JamesDspConfig.BAND_COUNT) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${JamesDspConfig.EQ_LABELS[idx]}Hz",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp,
                                modifier = Modifier.width(46.dp),
                                maxLines = 1
                            )
                            Slider(
                                value = gains[idx],
                                onValueChange = { v ->
                                    val next = gains.toMutableList().apply { this[idx] = (v * 2f).roundToInt() / 2f }
                                    draftConfig = displayConfig.copy(
                                        enabled = true,
                                        eqEnabled = true,
                                        eqGains = next
                                    )
                                },
                                onValueChangeFinished = { commitDraft() },
                                valueRange = -12f..12f,
                                modifier = Modifier.weight(1f),
                                colors = SliderDefaults.colors(
                                    thumbColor = MaterialTheme.colorScheme.primary,
                                    activeTrackColor = MaterialTheme.colorScheme.primary
                                )
                            )
                            Text(
                                text = formatSignedOneDecimal(gains[idx]),
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 11.sp,
                                modifier = Modifier.width(40.dp),
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DspSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit = {}
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = valueText,
                color = MaterialTheme.colorScheme.primary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary
            )
        )
    }
}

@Composable
private fun AudioToggleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
        } else {
            MelodiaColors.Overlay.copy(alpha = 0.06f)
        },
        animationSpec = uiTween(140),
        label = "dsp_chip_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MelodiaColors.Divider,
        animationSpec = uiTween(140),
        label = "dsp_chip_border"
    )
    Box(
        modifier = modifier
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(width = if (selected) 1.5.dp else 1.dp, color = borderColor, shape = RoundedCornerShape(12.dp))
            .pressable(style = MelodiaPress.Pill, shape = RoundedCornerShape(12.dp), onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun AudioPresetTile(
    title: String,
    description: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
        } else {
            MelodiaColors.Overlay.copy(alpha = 0.05f)
        },
        animationSpec = uiTween(160),
        label = "car_audio_preset_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MelodiaColors.Divider
        },
        animationSpec = uiTween(160),
        label = "car_audio_preset_border"
    )
    val titleColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier = modifier
            .heightIn(min = 60.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor)
            .border(width = if (selected) 1.5.dp else 1.dp, color = borderColor, shape = RoundedCornerShape(14.dp))
            .pressable(
                style = MelodiaPress.Pill,
                shape = RoundedCornerShape(14.dp),
                enabled = enabled,
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = titleColor,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = description,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun formatOneDecimal(value: Float): String {
    val rounded = (value * 10f).roundToInt()
    val sign = if (rounded < 0) "-" else ""
    val absVal = kotlin.math.abs(rounded)
    return "$sign${absVal / 10}.${absVal % 10}"
}

private fun formatSignedOneDecimal(value: Float): String {
    val rounded = (value * 10f).roundToInt()
    val sign = when {
        rounded > 0 -> "+"
        rounded < 0 -> "-"
        else -> ""
    }
    val absVal = kotlin.math.abs(rounded)
    return "$sign${absVal / 10}.${absVal % 10}"
}
