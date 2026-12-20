package com.lin0721.linmusic.core.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.lin0721.linmusic.core.ui.icons.AddToQueue
import com.lin0721.linmusic.core.ui.icons.MelodiaIcons
import com.lin0721.linmusic.core.ui.theme.MelodiaColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val SwipeTriggerThreshold = 64.dp
private val SwipeMaxOffset = 96.dp
private val EdgeBackGuardWidth = 24.dp

// 右滑快速加入播放队列容器：自定义水平向右拖拽 + 橡皮筋阻尼 + 弹簧回弹
@Composable
fun SwipeToQueueContainer(
    enabled: Boolean,
    onSwipeToQueue: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val currentOnSwipeToQueue by rememberUpdatedState(onSwipeToQueue)

    val thresholdPx = with(density) { SwipeTriggerThreshold.toPx() }
    val maxOffsetPx = with(density) { SwipeMaxOffset.toPx() }
    val edgeGuardPx = with(density) { EdgeBackGuardWidth.toPx() }
    val offsetAnimatable = remember { Animatable(0f) }
    var isDragging by remember { mutableStateOf(false) }
    var liveOffsetX by remember { mutableFloatStateOf(0f) }
    var resetJob by remember { mutableStateOf<Job?>(null) }

    val resetSpringSpec = remember {
        spring<Float>(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        )
    }

    LaunchedEffect(enabled) {
        if (!enabled) {
            resetJob?.cancel()
            resetJob = null
            isDragging = false
            liveOffsetX = 0f
            offsetAnimatable.snapTo(0f)
        }
    }

    // 保持 Box 节点树稳定，避免 enabled 切换时销毁重建 content 内部状态与协程
    val gestureModifier = if (enabled) {
        Modifier.pointerInput(thresholdPx, maxOffsetPx, edgeGuardPx) {
            val touchSlop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                // 避让屏幕左侧系统边缘返回热区
                if (down.position.x < edgeGuardPx) return@awaitEachGesture

                var pointerId = down.id
                var totalDx = 0f
                var totalDy = 0f
                var dragStarted = false

                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == pointerId }
                        ?: event.changes.firstOrNull { it.pressed }?.also { pointerId = it.id }
                        ?: break
                    if (!change.pressed || change.isConsumed) break

                    val delta = change.positionChange()
                    totalDx += delta.x
                    totalDy += delta.y

                    val absDx = abs(totalDx)
                    val absDy = abs(totalDy)
                    // 明显偏纵向或向左滑动时直接放行给外层列表/分页容器
                    if (absDy > touchSlop && absDy >= absDx) break
                    if (totalDx < -touchSlop && absDx > absDy) break

                    if (totalDx > touchSlop && totalDx > absDy * 1.25f) {
                        change.consume()
                        dragStarted = true
                        break
                    }
                }

                if (!dragStarted) return@awaitEachGesture

                resetJob?.cancel()
                resetJob = null
                var currentOffset = if (isDragging) liveOffsetX else offsetAnimatable.value
                liveOffsetX = currentOffset
                isDragging = true
                scope.launch { offsetAnimatable.stop() }

                var wasPastThreshold = currentOffset >= thresholdPx
                var cancelled = false
                val initialStep = (totalDx - touchSlop).coerceAtLeast(0f)
                if (initialStep > 0f) {
                    currentOffset = applyRubberBand(currentOffset, initialStep, thresholdPx, maxOffsetPx)
                    liveOffsetX = currentOffset
                    val past = currentOffset >= thresholdPx
                    if (past && !wasPastThreshold) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                    wasPastThreshold = past
                }

                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                        if (!change.pressed) {
                            if (change.isConsumed) cancelled = true
                            break
                        }
                        if (change.isConsumed) {
                            cancelled = true
                            break
                        }
                        val dx = change.positionChange().x
                        if (dx != 0f) {
                            change.consume()
                            currentOffset = applyRubberBand(currentOffset, dx, thresholdPx, maxOffsetPx)
                            liveOffsetX = currentOffset
                            val past = currentOffset >= thresholdPx
                            if (past && !wasPastThreshold) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                            wasPastThreshold = past
                        }
                    }
                } catch (e: CancellationException) {
                    cancelled = true
                    throw e
                } finally {
                    val releaseOffset = currentOffset
                    if (!cancelled && releaseOffset >= thresholdPx) {
                        currentOnSwipeToQueue()
                    }
                    resetJob?.cancel()
                    resetJob = scope.launch {
                        offsetAnimatable.snapTo(releaseOffset)
                        isDragging = false
                        offsetAnimatable.animateTo(0f, resetSpringSpec)
                    }
                }
            }
        }
    } else {
        Modifier
    }

    Box(modifier = modifier.then(gestureModifier)) {
        val offsetX = if (enabled) {
            if (isDragging) liveOffsetX else offsetAnimatable.value
        } else {
            0f
        }
        // 仅在发生右滑位移时绘制底层，防止带背景图皮肤下底色透出
        if (offsetX > 0.5f) {
            val progress = (offsetX / thresholdPx).coerceIn(0f, 1f)
            val reached = offsetX >= thresholdPx
            val bgColor = MelodiaColors.Accent.copy(alpha = 0.25f + 0.75f * progress)
            val iconScale by animateFloatAsState(
                targetValue = if (reached) 1.18f else 1f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMedium
                ),
                label = "swipe_queue_icon_scale"
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawWithContent {
                        clipRect(right = offsetX.coerceAtMost(size.width)) {
                            this@drawWithContent.drawContent()
                        }
                    }
                    .drawBehind {
                        drawRect(
                            color = bgColor,
                            size = Size(offsetX.coerceAtMost(size.width), size.height)
                        )
                    }
                    .padding(start = 20.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Icon(
                    imageVector = MelodiaIcons.AddToQueue,
                    contentDescription = null,
                    tint = MelodiaColors.OnAccent,
                    modifier = Modifier
                        .size(22.dp)
                        .graphicsLayer {
                            scaleX = iconScale
                            scaleY = iconScale
                            alpha = (progress * 1.4f).coerceIn(0.25f, 1f)
                        }
                )
            }
        }

        Box(modifier = Modifier.offset { IntOffset(offsetX.roundToInt(), 0) }) {
            content()
        }
    }
}

// 阈值内 1:1 跟手，超过阈值后按剩余行程施加平滑橡皮筋阻尼
private fun applyRubberBand(
    current: Float,
    delta: Float,
    threshold: Float,
    maxOffset: Float
): Float {
    if (delta <= 0f) return (current + delta).coerceAtLeast(0f)
    val headroom = (maxOffset - threshold).coerceAtLeast(1f)
    if (current >= threshold) {
        val factor = ((maxOffset - current) / headroom).coerceIn(0f, 1f)
        return (current + delta * factor).coerceAtMost(maxOffset)
    }
    val rawNext = current + delta
    if (rawNext <= threshold) return rawNext
    val overflow = rawNext - threshold
    return (threshold + headroom * (overflow / (overflow + headroom))).coerceAtMost(maxOffset)
}
