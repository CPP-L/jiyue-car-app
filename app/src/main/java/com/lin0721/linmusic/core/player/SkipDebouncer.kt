package com.lin0721.linmusic.core.player

/**
 * 切歌连点轻量合并器（纯逻辑，便于单测）：
 * - 首次切歌或距上次切歌超过 [windowMs] 时立即执行；
 * - [windowMs] 内的连续快切合并为净步数 [delta]，待静默后一次性提交，
 *   避免弱网环境下狂点“下一首”引发大量无效 URL 解析与 PlayPermit 申请。
 */
class SkipDebouncer(
    private val windowMs: Long = DEFAULT_WINDOW_MS,
) {
    private var lastImmediateAtMs: Long = Long.MIN_VALUE / 2
    private var pendingDelta: Int = 0
    private var hasPending: Boolean = false

    sealed interface Action {
        data class ExecuteNow(val delta: Int) : Action
        data class Schedule(val delayMs: Long, val pendingDelta: Int) : Action
        data object CancelPending : Action
    }

    fun onSkip(step: Int, nowMs: Long): Action {
        if (step == 0) return Action.CancelPending
        val elapsed = nowMs - lastImmediateAtMs
        if (!hasPending && elapsed >= windowMs) {
            lastImmediateAtMs = nowMs
            return Action.ExecuteNow(step)
        }
        pendingDelta += step
        if (pendingDelta == 0) {
            hasPending = false
            return Action.CancelPending
        }
        hasPending = true
        return Action.Schedule(delayMs = windowMs, pendingDelta = pendingDelta)
    }

    fun consumePending(nowMs: Long): Int {
        if (!hasPending) return 0
        val delta = pendingDelta
        pendingDelta = 0
        hasPending = false
        lastImmediateAtMs = nowMs
        return delta
    }

    fun reset() {
        pendingDelta = 0
        hasPending = false
    }

    companion object {
        const val DEFAULT_WINDOW_MS = 180L
    }
}
