package com.lin0721.linmusic.feature.player.ui

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lin0721.linmusic.core.player.CarAudioEffectConfig
import com.lin0721.linmusic.core.player.CarAudioPreset
import com.lin0721.linmusic.core.preferences.SettingsPreferences
import com.lin0721.linmusic.core.ui.components.MelodiaSwitch
import com.lin0721.linmusic.core.ui.interaction.pressable
import com.lin0721.linmusic.core.ui.theme.MelodiaColors
import com.lin0721.linmusic.core.ui.theme.MelodiaPress
import com.lin0721.linmusic.core.ui.theme.MelodiaSpacing
import com.lin0721.linmusic.core.ui.theme.uiTween
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * 车载音效大触控调节面板（>= 56dp 触控热区）：
 * - 4 个预设：原声（默认直通）、车载低频、清晰人声、宽阔声场
 * - 独立“响度均衡”开关（默认严格为 false）
 * - 切换后经 DataStore 异步持久化并由 MelodiaPlaybackService 原地更新 DynamicsProcessing 参数
 */
@Composable
fun CarAudioEffectSection(
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
    settingsPreferences: SettingsPreferences = koinInject()
) {
    val config by settingsPreferences.carAudioEffectConfig.collectAsStateWithLifecycle(
        initialValue = CarAudioEffectConfig.DEFAULT
    )
    val scope = rememberCoroutineScope()
    val supported = true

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
                    text = "车载音效",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                val statusText = when {
                    config.isBypass -> "原声直通"
                    else -> "低延迟软 EQ 已启用"
                }
                Text(
                    text = statusText,
                    color = if (supported && config.isEffectActive) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        // 2x2 大触控预设网格（每项 >= 56dp）
        val presets = CarAudioPreset.entries
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            presets.chunked(2).forEach { rowPresets ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowPresets.forEach { preset ->
                        CarAudioPresetTile(
                            preset = preset,
                            selected = config.preset == preset,
                            enabled = supported,
                            onClick = {
                                if (config.preset != preset) {
                                    scope.launch {
                                        settingsPreferences.saveCarAudioPreset(preset)
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 独立“响度均衡”开关（默认严格 false，>= 56dp 触控行）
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
                        enabled = supported,
                        onClick = {
                            scope.launch {
                                settingsPreferences.saveCarAudioLoudness(!config.loudnessEnabled)
                            }
                        }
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
                        text = "响度均衡",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "轻柔动态限幅，减少不同曲目音量落差（默认关闭）",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                MelodiaSwitch(
                    checked = config.loudnessEnabled,
                    enabled = supported,
                    onCheckedChange = { checked ->
                        scope.launch {
                            settingsPreferences.saveCarAudioLoudness(checked)
                        }
                    }
                )
            }
            if (config.isEffectActive && supported) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = MelodiaSpacing.md),
                    color = MelodiaColors.Divider
                )
                Text(
                    text = "切换预设原地平滑更新参数，无爆音；开启时自动避开硬件音频卸载",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = MelodiaSpacing.md, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun CarAudioPresetTile(
    preset: CarAudioPreset,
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
                text = preset.displayName,
                color = titleColor,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = preset.description,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
