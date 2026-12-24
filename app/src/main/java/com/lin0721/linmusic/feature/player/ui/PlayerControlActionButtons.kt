package com.lin0721.linmusic.feature.player.ui

import android.media.AudioDeviceInfo
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lin0721.linmusic.core.i18n.S
import com.lin0721.linmusic.core.ui.components.MelodiaIconButton
import com.lin0721.linmusic.core.ui.interaction.pressable
import com.lin0721.linmusic.core.ui.theme.LocalUiMotion
import com.lin0721.linmusic.core.ui.theme.MelodiaColors
import com.lin0721.linmusic.core.ui.theme.MelodiaPress
import com.lin0721.linmusic.core.ui.theme.MelodiaSpacing

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.lin0721.linmusic.core.player.PodcastSpeedPolicy
import com.lin0721.linmusic.core.preferences.PlayerButtonLayout
import com.lin0721.linmusic.core.preferences.PlayerButtonLayoutConfig
import com.lin0721.linmusic.core.ui.icons.MelodiaIcons
import com.lin0721.linmusic.core.ui.icons.Queue
import com.lin0721.linmusic.core.ui.icons.Computer
import com.lin0721.linmusic.core.ui.icons.Devices
import com.lin0721.linmusic.core.ui.icons.Subtitles
import com.lin0721.linmusic.core.ui.icons.MoreVert
import com.lin0721.linmusic.core.ui.icons.Share
import com.lin0721.linmusic.core.ui.icons.Comment
import com.lin0721.linmusic.core.ui.icons.Moon
import com.lin0721.linmusic.core.ui.icons.Tune

// 插件布局用的操作行：按给定按钮与顺序排布
@Composable
fun PlayerActionRow(
    buttons: List<String>,
    onOutputDeviceClick: () -> Unit,
    onQueueClick: () -> Unit,
    onShareClick: () -> Unit,
    onMoreClick: () -> Unit,
    connectedDevice: AudioDeviceInfo?,
    qualityLabel: String?,
    modifier: Modifier = Modifier,
    remoteDeviceName: String? = null,
    onQualityClick: (() -> Unit)? = null,
    onSleepTimerClick: () -> Unit = {},
    sleepTimerActive: Boolean = false,
    onCommentsClick: () -> Unit = {},
    onLyricsClick: () -> Unit = {},
    onLyricsSettingsClick: () -> Unit = {},
    playerButtonLayout: PlayerButtonLayoutConfig = PlayerButtonLayout.DEFAULT,
    isPodcast: Boolean = false,
    playbackSpeed: Float = PodcastSpeedPolicy.DEFAULT_SPEED,
    onSpeedClick: (() -> Unit)? = null
) {
    val resolvedButtons = remember(buttons, playerButtonLayout) {
        PlayerButtonLayout.resolveActionButtons(buttons, playerButtonLayout)
    }
    val coreStrings = S.player.core
    val lyricsStrings = S.player.lyrics
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(MelodiaSpacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        resolvedButtons.forEach { button ->
            when (button) {
                "device" -> MelodiaIconButton(onClick = onOutputDeviceClick) {
                    Icon(
                        when {
                            remoteDeviceName != null -> MelodiaIcons.Computer
                            connectedDevice != null -> deviceIcon(connectedDevice.type)
                            else -> MelodiaIcons.Devices
                        },
                        contentDescription = coreStrings.connectDeviceDesc,
                        tint = MelodiaColors.TextSecondary,
                        modifier = Modifier.size(24.dp)
                    )
                }
                "queue" -> MelodiaIconButton(onClick = onQueueClick) {
                    Icon(MelodiaIcons.Queue, contentDescription = coreStrings.queueDesc, tint = MelodiaColors.TextSecondary, modifier = Modifier.size(24.dp))
                }
                "share" -> MelodiaIconButton(onClick = onShareClick) {
                    Icon(MelodiaIcons.Share, contentDescription = coreStrings.shareDesc, tint = MelodiaColors.TextSecondary, modifier = Modifier.size(24.dp))
                }
                "quality" -> if (isPodcast && onSpeedClick != null) {
                    PodcastSpeedChipButton(speed = playbackSpeed, onClick = onSpeedClick)
                } else {
                    QualityBadgeText(label = qualityLabel, onClick = onQualityClick)
                }
                "more" -> MelodiaIconButton(onClick = onMoreClick) {
                    Icon(MelodiaIcons.MoreVert, contentDescription = coreStrings.moreDesc, tint = MelodiaColors.TextSecondary, modifier = Modifier.size(24.dp))
                }
                "sleepTimer" -> MelodiaIconButton(onClick = onSleepTimerClick) {
                    Icon(
                        MelodiaIcons.Moon,
                        contentDescription = coreStrings.sleepTimerDesc,
                        tint = if (sleepTimerActive) MaterialTheme.colorScheme.primary else MelodiaColors.TextSecondary,
                        modifier = Modifier.size(24.dp)
                    )
                }
                "comments" -> MelodiaIconButton(onClick = onCommentsClick) {
                    Icon(MelodiaIcons.Comment, contentDescription = coreStrings.commentsDesc, tint = MelodiaColors.TextSecondary, modifier = Modifier.size(24.dp))
                }
                "lyrics" -> MelodiaIconButton(onClick = onLyricsClick) {
                    Icon(MelodiaIcons.Subtitles, contentDescription = coreStrings.fullscreenLyricsDesc, tint = MelodiaColors.TextSecondary, modifier = Modifier.size(24.dp))
                }
                "lyricsSettings" -> MelodiaIconButton(onClick = onLyricsSettingsClick) {
                    Icon(MelodiaIcons.Tune, contentDescription = lyricsStrings.lyricSettingsDesc, tint = MelodiaColors.TextSecondary, modifier = Modifier.size(24.dp))
                }
            }
        }
        if (isPodcast && onSpeedClick != null && "quality" !in resolvedButtons) {
            PodcastSpeedChipButton(speed = playbackSpeed, onClick = onSpeedClick)
        }
    }
}

// 音质短标签：手机维持紧凑文字；车机升级为显眼「音效 · 音质」药丸按钮（无音质标签时仍显示「音效」）
@Composable
internal fun QualityBadgeText(
    label: String?,
    onClick: (() -> Unit)?
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val isCarEnv = remember(context) {
        com.lin0721.linmusic.core.vehicle.simo.SimoCompanionManager.isJiyueOrHostEnvironment(context)
    }
    if (isCarEnv) {
        val pillText = if (!label.isNullOrBlank()) "音效 · $label" else "音效"
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                .border(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(14.dp)
                )
                .then(
                    if (onClick != null) {
                        Modifier.pressable(MelodiaPress.Pill, shape = RoundedCornerShape(14.dp), onClick = onClick)
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Icon(
                imageVector = MelodiaIcons.Tune,
                contentDescription = "JamesDSP 音效",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = pillText,
                color = MaterialTheme.colorScheme.primary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        return
    }
    val motion = LocalUiMotion.current
    AnimatedContent(
        targetState = label,
        transitionSpec = {
            motion.transform(
                ContentTransform(
                    targetContentEnter = fadeIn(tween(220, delayMillis = 60)),
                    initialContentExit = fadeOut(tween(160)),
                    sizeTransform = null
                )
            )
        },
        label = "playbackQualityBadge"
    ) { text ->
        if (text != null) {
            Text(
                text = text,
                color = MaterialTheme.colorScheme.primary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (onClick != null) {
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .pressable(MelodiaPress.Pill, onClick = onClick)
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                } else {
                    Modifier
                }
            )
        }
    }
}

// 控件区底部次级入口：严格按用户自定义顺序均匀分布，平板横屏下在末尾整合歌词控制（文A/音A切换、歌词设置）
// 输出设备统一仅展示对应类型图标并保持次要前景色（与其余图标一致），设备名在迷你播放栏与设备切换弹层查看
@Composable
fun ActionButtons(
    onOutputDeviceClick: () -> Unit,
    onQueueClick: () -> Unit,
    onShareClick: () -> Unit,
    connectedDevice: AudioDeviceInfo? = null,
    remoteDeviceName: String? = null,
    // 实际音质短标签，为空时不显示
    qualityLabel: String? = null,
    onQualityClick: (() -> Unit)? = null,
    showLyricsControls: Boolean = false,
    secondaryMode: String = "translation",
    hasTranslation: Boolean = false,
    hasRoma: Boolean = false,
    onToggleSecondaryMode: (() -> Unit)? = null,
    onLyricsSettingsClick: (() -> Unit)? = null,
    playerButtonLayout: PlayerButtonLayoutConfig = PlayerButtonLayout.DEFAULT,
    onMoreClick: () -> Unit = {},
    onSleepTimerClick: () -> Unit = {},
    sleepTimerActive: Boolean = false,
    onCommentsClick: () -> Unit = {},
    onLyricsClick: () -> Unit = {},
    isPodcast: Boolean = false,
    playbackSpeed: Float = PodcastSpeedPolicy.DEFAULT_SPEED,
    onSpeedClick: (() -> Unit)? = null
) {
    val resolvedActions = remember(playerButtonLayout) {
        PlayerButtonLayout.resolveActionButtons(emptyList(), playerButtonLayout)
    }
    val isDefaultActionLayout = remember(playerButtonLayout) {
        PlayerButtonLayout.normalize(playerButtonLayout).actionButtons == PlayerButtonLayout.DEFAULT_ACTIONS
    }
    val showPodcastSpeed = isPodcast && onSpeedClick != null
    val outputDeviceIcon = when {
        remoteDeviceName != null -> MelodiaIcons.Computer
        connectedDevice != null -> deviceIcon(connectedDevice.type)
        else -> MelodiaIcons.Devices
    }

    val coreStrings = S.player.core
    // 外层水平边距取 md (16dp)，配合 40dp 按钮内 24dp 图标自带的 8dp 留白，视觉边缘与上方 lg (24dp) 对齐且不破坏相邻间距
    val rowModifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = MelodiaSpacing.md)
        .padding(top = MelodiaSpacing.xs, bottom = MelodiaSpacing.sm)

    if (isDefaultActionLayout) {
        // 未自定义时维持经典三段式：左设备、中音质/倍速居中、右分享与队列靠右成组
        DefaultActionRowLayout(modifier = rowModifier) {
            MelodiaIconButton(onClick = onOutputDeviceClick, modifier = Modifier.size(40.dp)) {
                Icon(
                    outputDeviceIcon,
                    contentDescription = coreStrings.connectDeviceDesc,
                    tint = MelodiaColors.TextSecondary,
                    modifier = Modifier.size(24.dp)
                )
            }
            Box {
                if (showPodcastSpeed) {
                    PodcastSpeedChipButton(
                        speed = playbackSpeed,
                        onClick = onSpeedClick
                    )
                } else {
                    QualityBadgeText(label = qualityLabel, onClick = onQualityClick)
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MelodiaSpacing.xs)
            ) {
                if (showLyricsControls) {
                    WideLyricsControlButtons(
                        secondaryMode = secondaryMode,
                        hasTranslation = hasTranslation,
                        hasRoma = hasRoma,
                        onToggleSecondaryMode = onToggleSecondaryMode,
                        onLyricsSettingsClick = onLyricsSettingsClick
                    )
                }
                MelodiaIconButton(onClick = onShareClick, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = MelodiaIcons.Share,
                        contentDescription = coreStrings.shareDesc,
                        tint = MelodiaColors.TextSecondary,
                        modifier = Modifier.size(24.dp)
                    )
                }
                MelodiaIconButton(onClick = onQueueClick, modifier = Modifier.size(40.dp)) {
                    Icon(
                        MelodiaIcons.Queue,
                        contentDescription = coreStrings.queueDesc,
                        tint = MelodiaColors.TextSecondary,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
        return
    }

    ActionRowLayout(modifier = rowModifier) {
        resolvedActions.forEach { actionKey ->
            when (actionKey) {
                "device" -> MelodiaIconButton(onClick = onOutputDeviceClick) {
                    Icon(
                        outputDeviceIcon,
                        contentDescription = coreStrings.connectDeviceDesc,
                        tint = MelodiaColors.TextSecondary,
                        modifier = Modifier.size(24.dp)
                    )
                }
                "quality" -> if (showPodcastSpeed) {
                    PodcastSpeedChipButton(
                        speed = playbackSpeed,
                        onClick = onSpeedClick
                    )
                } else {
                    Box(modifier = Modifier.layoutId(ActionRowQualityId)) {
                        QualityBadgeText(label = qualityLabel, onClick = onQualityClick)
                    }
                }
                "share" -> MelodiaIconButton(onClick = onShareClick) {
                    Icon(
                        imageVector = MelodiaIcons.Share,
                        contentDescription = coreStrings.shareDesc,
                        tint = MelodiaColors.TextSecondary,
                        modifier = Modifier.size(24.dp)
                    )
                }
                "queue" -> MelodiaIconButton(onClick = onQueueClick) {
                    Icon(MelodiaIcons.Queue, contentDescription = coreStrings.queueDesc, tint = MelodiaColors.TextSecondary, modifier = Modifier.size(24.dp))
                }
                "more" -> MelodiaIconButton(onClick = onMoreClick) {
                    Icon(MelodiaIcons.MoreVert, contentDescription = coreStrings.moreDesc, tint = MelodiaColors.TextSecondary, modifier = Modifier.size(24.dp))
                }
                "sleepTimer" -> MelodiaIconButton(onClick = onSleepTimerClick) {
                    Icon(
                        MelodiaIcons.Moon,
                        contentDescription = coreStrings.sleepTimerDesc,
                        tint = if (sleepTimerActive) MaterialTheme.colorScheme.primary else MelodiaColors.TextSecondary,
                        modifier = Modifier.size(24.dp)
                    )
                }
                "comments" -> MelodiaIconButton(onClick = onCommentsClick) {
                    Icon(MelodiaIcons.Comment, contentDescription = coreStrings.commentsDesc, tint = MelodiaColors.TextSecondary, modifier = Modifier.size(24.dp))
                }
                "lyrics" -> MelodiaIconButton(onClick = onLyricsClick) {
                    Icon(MelodiaIcons.Subtitles, contentDescription = coreStrings.fullscreenLyricsDesc, tint = MelodiaColors.TextSecondary, modifier = Modifier.size(24.dp))
                }
            }
        }

        if (showPodcastSpeed && "quality" !in resolvedActions) {
            PodcastSpeedChipButton(
                speed = playbackSpeed,
                onClick = onSpeedClick
            )
        }

        if (showLyricsControls) {
            WideLyricsControlButtons(
                secondaryMode = secondaryMode,
                hasTranslation = hasTranslation,
                hasRoma = hasRoma,
                onToggleSecondaryMode = onToggleSecondaryMode,
                onLyricsSettingsClick = onLyricsSettingsClick
            )
        }
    }
}

// 平板横屏底部整合的歌词控制按钮（文A/音A 切换、歌词设置）
@Composable
private fun WideLyricsControlButtons(
    secondaryMode: String,
    hasTranslation: Boolean,
    hasRoma: Boolean,
    onToggleSecondaryMode: (() -> Unit)?,
    onLyricsSettingsClick: (() -> Unit)?
) {
    val lyricsStrings = S.player.lyrics
    val hasAnySecondary = hasTranslation || hasRoma
    val (badgeText, badgeSub) = when (secondaryMode) {
        "roma" -> lyricsStrings.badgeRomaPrimary to lyricsStrings.badgeSecondaryChar
        else -> lyricsStrings.badgeTranslationPrimary to lyricsStrings.badgeSecondaryChar
    }
    val badgeTint = when {
        !hasAnySecondary -> MelodiaColors.TextSecondary.copy(alpha = 0.35f)
        secondaryMode == "none" -> MelodiaColors.TextSecondary.copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.primary
    }
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .pressable(if (hasAnySecondary && onToggleSecondaryMode != null) MelodiaPress.Icon else MelodiaPress.None) {
                if (hasAnySecondary) onToggleSecondaryMode?.invoke()
            },
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = badgeText,
                color = badgeTint,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = badgeSub,
                color = badgeTint,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.padding(start = 1.dp, bottom = 1.dp)
            )
        }
    }

    if (onLyricsSettingsClick != null) {
        MelodiaIconButton(onClick = onLyricsSettingsClick) {
            Icon(
                imageVector = MelodiaIcons.Tune,
                contentDescription = lyricsStrings.lyricSettingsDesc,
                tint = MelodiaColors.TextSecondary,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

// 默认底部操作行：左设备、中音质/倍速尽量居中、右按钮靠右成组；空间不足时隐藏中间项避免重叠
@Composable
private fun DefaultActionRowLayout(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val gap = MelodiaSpacing.sm.roundToPx()
        val buttons = measurables[2].measure(loose)
        val buttonsX = (width - buttons.width).coerceAtLeast(0)
        val device = measurables[0].measure(loose.copy(maxWidth = buttonsX))
        val deviceRight = if (device.width > 0) device.width + gap else 0
        val centerMaxWidth = (buttonsX - gap - deviceRight).coerceAtLeast(0)
        val center = measurables[1].measure(loose.copy(maxWidth = centerMaxWidth))
        val idealCenterX = (width - center.width) / 2
        val centerX = idealCenterX.coerceIn(deviceRight, (buttonsX - gap - center.width).coerceAtLeast(deviceRight))
        val showCenter = centerMaxWidth >= MinQualityDisplayWidth.roundToPx() &&
            center.width > 0 &&
            centerX + center.width <= buttonsX - gap
        val height = maxOf(device.height, if (showCenter) center.height else 0, buttons.height)
        layout(width, height) {
            if (device.width > 0) device.placeRelative(0, (height - device.height) / 2)
            if (showCenter) center.placeRelative(centerX, (height - center.height) / 2)
            buttons.placeRelative(buttonsX, (height - buttons.height) / 2)
        }
    }
}

private const val ActionRowQualityId = "actionRowQuality"
private val MinQualityDisplayWidth = 36.dp

// 底部操作行：严格按子项顺序在整行内等距分布；跳过宽度为 0 的空项，空间不足时压缩或隐藏音质标签避免遮挡按钮
@Composable
private fun ActionRowLayout(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val minGap = MelodiaSpacing.xs.roundToPx()
        val minQualityWidth = MinQualityDisplayWidth.roundToPx()

        val qualityIdx = measurables.indexOfFirst { it.layoutId == ActionRowQualityId }
        val measured = arrayOfNulls<Placeable>(measurables.size)
        var fixedWidth = 0
        var fixedVisibleCount = 0

        measurables.forEachIndexed { index, measurable ->
            if (index == qualityIdx) return@forEachIndexed
            val placeable = measurable.measure(loose)
            if (placeable.width > 0) {
                measured[index] = placeable
                fixedWidth += placeable.width
                fixedVisibleCount++
            }
        }

        if (qualityIdx >= 0) {
            val availableForQuality = width - fixedWidth - minGap * fixedVisibleCount
            if (availableForQuality >= minQualityWidth) {
                val qualityPlaceable = measurables[qualityIdx].measure(
                    loose.copy(maxWidth = availableForQuality.coerceAtMost(width))
                )
                if (qualityPlaceable.width > 0) {
                    measured[qualityIdx] = qualityPlaceable
                }
            }
        }

        val visibleItems = measured.filterNotNull()
        val height = visibleItems.maxOfOrNull { it.height } ?: 0
        layout(width, height) {
            when (visibleItems.size) {
                0 -> Unit
                1 -> {
                    val item = visibleItems[0]
                    item.placeRelative(0, (height - item.height) / 2)
                }
                else -> {
                    val totalWidth = visibleItems.sumOf { it.width }
                    val remaining = width - totalWidth
                    val gaps = visibleItems.size - 1
                    var placedWidth = 0
                    visibleItems.forEachIndexed { index, item ->
                        val x = placedWidth + (remaining * index) / gaps
                        item.placeRelative(x, (height - item.height) / 2)
                        placedWidth += item.width
                    }
                }
            }
        }
    }
}
