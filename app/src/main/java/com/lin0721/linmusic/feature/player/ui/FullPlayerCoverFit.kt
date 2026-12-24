package com.lin0721.linmusic.feature.player.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.lin0721.linmusic.core.ui.theme.MelodiaSpacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

// 首屏必须完整露出的最后一个条目，key 与 fullPlayerPlaybackSection 里的快捷操作行一致
private const val FIT_ANCHOR_KEY = "actions"
private val CoverMinEdge = 120.dp
private val CarCoverMinEdge = 156.dp

// 按视口尺寸缓存上次稳定校正结果，避免每次打开重算且不在窗口尺寸变化时串用旧值
private var lastSettledViewportKey = 0L
private var lastSettledInsetPx = 0f

// 首次冷启动校正用极短防抖（避免连续 3~4 轮 250ms 阶梯缩图）；稳定后改回 250ms 吸收歌词高度微抖
private const val INITIAL_SETTLE_DELAY_MS = 32L
private const val SETTLE_DELAY_MS = 250L

// 收缩时在操作行下方额外留出的余量，吸收单行歌词等条目的高度起伏
private val FitReserve = 12.dp

// 余量超过 FitReserve + FitHysteresis 才放大回去，两个方向之间留回差，避免在临界点来回伸缩
private val FitHysteresis = 24.dp

// 锚点条目还没被排进视口时，首轮快速逼近、稳态小步微调
private val InitialAnchorProbeStep = 140.dp
private val AnchorProbeStep = 48.dp

/**
 * 首帧同步几何估算封面内缩量（零磁盘 IO、零异步等待）：
 * - 手机竖屏高度充裕时返回 0f，不改变原有行为；
 * - 极越 01 等横向短屏左侧播放卡首帧即可直接落到目标尺寸附近，彻底消除冷启动“大图压出屏幕 -> 阶梯连缩 3 次”。
 */
internal fun estimateInitialCoverInsetPx(
    columnWidthPx: Float,
    viewportHeightPx: Float,
    defaultPaddingPx: Float,
    minEdgePx: Float,
    estimatedChromePx: Float
): Float {
    if (columnWidthPx <= 0f || viewportHeightPx <= 0f) return 0f
    val maxInsetPx = ((columnWidthPx - defaultPaddingPx * 2f - minEdgePx) / 2f).coerceAtLeast(0f)
    if (maxInsetPx <= 0f) return 0f
    val unshrunkEdgePx = (columnWidthPx - defaultPaddingPx * 2f).coerceAtLeast(minEdgePx)
    val availableCoverEdgePx = (viewportHeightPx - estimatedChromePx).coerceAtLeast(minEdgePx)
    return ((unshrunkEdgePx - availableCoverEdgePx) / 2f).coerceIn(0f, maxInsetPx)
}

// 按快捷操作行底部相对视口底边（再让出 bottomReservePx）的越界量反推封面额外内缩（内缩 1px，封面高度少 2px）。
// 只在列表停在顶部、且布局已稳定时校正，滚动中和动画中保持当前值
@Composable
fun rememberCoverFitInsetPx(
    listState: LazyListState,
    enabled: Boolean,
    bottomReservePx: Float = 0f,
    paused: Boolean = false,
    columnWidthPx: Float = 0f,
    viewportHeightPx: Float = 0f,
    showMiniLyric: Boolean = true
): Float {
    if (!enabled) return 0f

    val density = LocalDensity.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val isCarFit = remember(ctx) {
        com.lin0721.linmusic.core.vehicle.simo.SimoCompanionManager.isJiyueOrHostEnvironment(ctx)
    }
    val minEdgePx = with(density) { (if (isCarFit) CarCoverMinEdge else CoverMinEdge).toPx() }
    val defaultPaddingPx = with(density) { (if (isCarFit) 12.dp else MelodiaSpacing.lg).toPx() }
    val estimatedChromePx = with(density) {
        // 来源栏+44dp间距+上下边距(~108dp) + 歌名/小歌词/进度条/播控/操作栏(~276dp 或 240dp)
        (if (showMiniLyric) 388.dp else 352.dp).toPx()
    } + bottomReservePx.coerceAtLeast(0f)

    val viewportKey = (columnWidthPx.toInt().toLong() shl 32) or (viewportHeightPx.toInt().toLong() and 0xFFFF_FFFFL)
    val initialSeedPx = remember(viewportKey, minEdgePx, defaultPaddingPx, estimatedChromePx) {
        if (viewportKey != 0L && viewportKey == lastSettledViewportKey && lastSettledInsetPx > 0f) {
            lastSettledInsetPx
        } else {
            estimateInitialCoverInsetPx(
                columnWidthPx = columnWidthPx,
                viewportHeightPx = viewportHeightPx,
                defaultPaddingPx = defaultPaddingPx,
                minEdgePx = minEdgePx,
                estimatedChromePx = estimatedChromePx
            )
        }
    }

    var insetPx by remember(viewportKey) { mutableFloatStateOf(initialSeedPx) }
    if (paused) return insetPx

    LaunchedEffect(listState, density, bottomReservePx, isCarFit, viewportKey) {
        val reservePx = with(density) { (if (isCarFit) 4.dp else FitReserve).toPx() }
        val hysteresisPx = with(density) { FitHysteresis.toPx() }
        val initialProbeStepPx = with(density) { InitialAnchorProbeStep.toPx() }
        val probeStepPx = with(density) { AnchorProbeStep.toPx() }
        var settledOnce = (viewportKey != 0L && viewportKey == lastSettledViewportKey && lastSettledInsetPx > 0f)
        snapshotFlow { listState.layoutInfo }.collectLatest {
            delay(if (settledOnce) SETTLE_DELAY_MS else INITIAL_SETTLE_DELAY_MS)
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) return@collectLatest
            val info = listState.layoutInfo
            val items = info.visibleItemsInfo
            if (items.isEmpty()) return@collectLatest

            val anchor = items.firstOrNull { it.key == FIT_ANCHOR_KEY }
            val fitEndPx = info.viewportEndOffset - bottomReservePx.coerceAtLeast(0f)
            // 正值为需要多收的封面高度，负值为可以放回的高度
            val heightDeltaPx = if (anchor != null) {
                val overflowPx = anchor.offset + anchor.size - fitEndPx
                when {
                    overflowPx > 0f -> overflowPx + reservePx
                    -overflowPx > reservePx + hysteresisPx -> overflowPx + reservePx
                    else -> 0f
                }
            } else {
                val last = items.last()
                val step = if (settledOnce) probeStepPx else initialProbeStepPx
                (last.offset + last.size - fitEndPx).coerceAtLeast(0f) + step
            }
            if (heightDeltaPx == 0f) {
                settledOnce = true
                if (viewportKey != 0L) {
                    lastSettledViewportKey = viewportKey
                    lastSettledInsetPx = insetPx
                }
                return@collectLatest
            }

            val effectiveWidthPx = if (columnWidthPx > 0f) columnWidthPx else info.viewportSize.width.toFloat()
            val maxInsetPx = ((effectiveWidthPx - defaultPaddingPx * 2f - minEdgePx) / 2f).coerceAtLeast(0f)
            val next = (insetPx + heightDeltaPx / 2f).coerceIn(0f, maxInsetPx)
            if (next != insetPx) {
                insetPx = next
                if (viewportKey != 0L) {
                    lastSettledViewportKey = viewportKey
                    lastSettledInsetPx = next
                }
            } else {
                settledOnce = true
            }
        }
    }
    return insetPx
}
