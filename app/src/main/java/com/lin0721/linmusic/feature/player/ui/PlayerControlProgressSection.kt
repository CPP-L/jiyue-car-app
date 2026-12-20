package com.lin0721.linmusic.feature.player.ui

import com.lin0721.linmusic.core.ui.theme.melodiaNumberStyle

import androidx.compose.ui.unit.Dp
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lin0721.linmusic.core.ui.theme.MelodiaColors
import com.lin0721.linmusic.core.ui.theme.MelodiaSpacing
import com.lin0721.linmusic.core.ui.theme.progressScaled
import com.lin0721.linmusic.core.ui.theme.uiTween
import kotlin.math.abs

// 副歌圆点的吸附半径
private val ChorusSnapRadius = 12.dp
private val ChorusDotSize = 6.dp
// 卡片态进度条保持紧凑视觉高度（在 1.24x 车机密度下约 40 raw dp），避免撑爆左侧播放卡导致底部操作行被裁切
private val ProgressTouchTargetHeight = 32.dp

// 进度条与两端时间：按下即接管手势并跟随手指，松手才真正 seek；
// 进度读取下沉至绘制阶段（drawBehind）与秒级派生时间文本，250ms/1000ms 刷新不触发父容器重组。
// 副歌圆点播放越过后隐藏，拖动或点按靠近时吸附并震动一次
@Composable
fun ProgressSection(
    currentPositionProvider: () -> Long,
    duration: Long,
    onSeek: (Long) -> Unit,
    chorusStartMs: Long? = null,
    showTime: Boolean = true,
    horizontalPadding: Dp = MelodiaSpacing.lg
) {
    var isSeeking by remember { mutableStateOf(false) }
    // 吸附后的拖动位置
    var seekPosition by remember { mutableFloatStateOf(0f) }
    var isSnappedToChorus by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val currentOnSeek by rememberUpdatedState(onSeek)
    val currentPositionProviderState by rememberUpdatedState(currentPositionProvider)

    val chorusFraction = remember(chorusStartMs, duration) {
        if (chorusStartMs != null && duration > 0L && chorusStartMs in 1 until duration) {
            chorusStartMs.toFloat() / duration
        } else null
    }

    val progressProvider: () -> Float = remember(duration) {
        {
            if (duration > 0L) {
                if (isSeeking) {
                    seekPosition
                } else {
                    (currentPositionProviderState().toFloat() / duration).coerceIn(0f, 1f)
                }
            } else {
                0f
            }
        }
    }

    val thumbSize by animateDpAsState(
        targetValue = if (isSeeking) 16.dp else 10.dp,
        animationSpec = uiTween(150),
        label = "thumb_size"
    )
    val trackHeight = progressScaled(4.dp)
    val trackCornerRadius = progressScaled(2.dp)
    val trackBgColor = MelodiaColors.SurfaceLight
    val trackActiveColor = MelodiaColors.TextPrimary

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .padding(top = MelodiaSpacing.xs)
    ) {
        var trackWidthPx by remember { mutableFloatStateOf(0f) }
        val density = LocalDensity.current
        val snapRadiusPx = with(density) { ChorusSnapRadius.toPx() }

        fun updateSeek(fraction: Float) {
            val raw = fraction.coerceIn(0f, 1f)
            val snapped = chorusFraction != null && trackWidthPx > 0f &&
                abs(raw - chorusFraction) * trackWidthPx <= snapRadiusPx
            if (snapped && !isSnappedToChorus) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            isSnappedToChorus = snapped
            seekPosition = if (snapped) chorusFraction else raw
        }

        fun endSeek(commit: Boolean) {
            isSeeking = false
            isSnappedToChorus = false
            if (commit) currentOnSeek((seekPosition * duration).toLong())
        }

        // 自定义全宽进度条（热区高度 56dp，两端 0 缩进，仅在绘制阶段读 progress）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(ProgressTouchTargetHeight)
                .onSizeChanged { trackWidthPx = it.width.toFloat() }
                .pointerInput(duration, chorusFraction) {
                    // 点按与拖动合成一套手势并消费全部事件，避免外层列表滚动和下拉关闭中途接手
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (trackWidthPx <= 0f || duration <= 0L) return@awaitEachGesture
                        down.consume()
                        isSeeking = true
                        updateSeek(down.position.x / trackWidthPx)
                        var released = false
                        try {
                            while (true) {
                                val change = awaitPointerEvent().changes
                                    .firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    change.consume()
                                    released = true
                                    break
                                }
                                if (change.positionChanged()) {
                                    updateSeek(change.position.x / trackWidthPx)
                                    change.consume()
                                }
                            }
                        } finally {
                            endSeek(commit = released)
                        }
                    }
                }
                .drawBehind {
                    val width = size.width
                    if (width <= 0f) return@drawBehind
                    val centerY = size.height / 2f
                    val barH = trackHeight.toPx()
                    val radius = trackCornerRadius.toPx()
                    val barTop = centerY - barH / 2f
                    val corner = CornerRadius(radius, radius)

                    // 背景轨道
                    drawRoundRect(
                        color = trackBgColor,
                        topLeft = Offset(0f, barTop),
                        size = Size(width, barH),
                        cornerRadius = corner
                    )

                    // 已播放进度轨道
                    val progress = progressProvider().coerceIn(0f, 1f)
                    val activeW = width * progress
                    if (activeW > 0f) {
                        drawRoundRect(
                            color = trackActiveColor,
                            topLeft = Offset(0f, barTop),
                            size = Size(activeW, barH),
                            cornerRadius = corner
                        )
                    }

                    // 副歌圆点（播放越过后隐藏）
                    if (chorusFraction != null && progress < chorusFraction) {
                        val dotRadius = ChorusDotSize.toPx() / 2f
                        val dotCenterX = (chorusFraction * width).coerceIn(dotRadius, (width - dotRadius).coerceAtLeast(dotRadius))
                        drawCircle(
                            color = trackActiveColor,
                            radius = dotRadius,
                            center = Offset(dotCenterX, centerY)
                        )
                    }

                    // 滑块圆点
                    val thumbRadius = thumbSize.toPx() / 2f
                    val thumbCenterX = (progress * width).coerceIn(thumbRadius, (width - thumbRadius).coerceAtLeast(thumbRadius))
                    drawCircle(
                        color = trackActiveColor,
                        radius = thumbRadius,
                        center = Offset(thumbCenterX, centerY)
                    )
                }
        )

        if (showTime) {
            ProgressTimeRow(
                currentPositionProvider = { currentPositionProviderState() },
                isSeeking = isSeeking,
                seekPosition = seekPosition,
                duration = duration
            )
        }
    }
}

@Composable
private fun ProgressTimeRow(
    currentPositionProvider: () -> Long,
    isSeeking: Boolean,
    seekPosition: Float,
    duration: Long
) {
    // 按秒取整派生，避免 250ms 歌词同步频率重复重组时间文本
    val displaySecond by remember(isSeeking, seekPosition, duration) {
        derivedStateOf {
            val ms = if (isSeeking) (seekPosition * duration).toLong() else currentPositionProvider()
            (ms.coerceAtLeast(0L) / 1000L)
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 0.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = formatTime(displaySecond * 1000L),
            color = MelodiaColors.TextSecondary,
            fontSize = 13.sp,
            style = melodiaNumberStyle()
        )
        Text(
            text = formatTime(duration),
            color = MelodiaColors.TextSecondary,
            fontSize = 13.sp,
            style = melodiaNumberStyle()
        )
    }
}
