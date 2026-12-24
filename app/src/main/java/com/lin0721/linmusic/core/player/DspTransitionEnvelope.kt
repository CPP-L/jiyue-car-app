package com.lin0721.linmusic.core.player

/**
 * JamesDSP 参数/开关切换的平滑包络状态（纯 Kotlin，可直接在 JVM 单元测试）。
 *
 * 设计要点：
 * - 采用三次 Smoothstep S 曲线 `t*t*(3 - 2*t)`，消除线性斜坡两端拐点的高频咔哒声；
 * - 切参/切干湿态只允许在块边界且增益已完全归零（[isReadyToSwapAtBlockStart]）时执行，
 *   绝不在块内中途切换导致前后半块波形相位突变爆音。
 */
internal class DspTransitionEnvelope(private val fadeMs: Float = 20f) {

    enum class PendingAction {
        NONE,
        ENABLE_DSP,
        DISABLE_BYPASS,
        APPLY_CONFIG,
    }

    var pendingAction: PendingAction = PendingAction.NONE
        private set

    private var rampPos: Float = 1f
    private var rampDir: Int = 0 // -1 fade out, 0 hold, +1 fade in
    private var stepPerFrame: Float = 1f / 960f

    fun configureSampleRate(sampleRateHz: Float) {
        val frames = (sampleRateHz * fadeMs / 1000f).coerceAtLeast(512f)
        stepPerFrame = 1f / frames
    }

    fun resetToUnity() {
        pendingAction = PendingAction.NONE
        rampPos = 1f
        rampDir = 0
    }

    fun resetToFadeInFromZero() {
        pendingAction = PendingAction.NONE
        rampPos = 0f
        rampDir = +1
    }

    fun scheduleFadeOut(action: PendingAction) {
        pendingAction = action
        if (rampPos <= 0f) {
            rampPos = 0f
            rampDir = 0
        } else {
            rampDir = -1
        }
    }

    fun beginFadeIn() {
        pendingAction = PendingAction.NONE
        rampDir = if (rampPos >= 1f) 0 else +1
    }

    fun consumeReadyBlockStartAction(): PendingAction {
        if (pendingAction == PendingAction.NONE || rampPos > 0f) return PendingAction.NONE
        val action = pendingAction
        pendingAction = PendingAction.NONE
        return action
    }

    val isFullyOpen: Boolean
        get() = rampPos >= 1f && rampDir == 0 && pendingAction == PendingAction.NONE

    val isSilentHold: Boolean
        get() = rampPos <= 0f && rampDir <= 0

    /** 推进一帧并返回 S 曲线平滑增益 `[0f, 1f]`。 */
    fun nextGain(): Float {
        val t = rampPos
        val gain = t * t * (3f - 2f * t)
        if (rampDir > 0) {
            val next = t + stepPerFrame
            if (next >= 1f) {
                rampPos = 1f
                rampDir = 0
            } else {
                rampPos = next
            }
        } else if (rampDir < 0) {
            val next = t - stepPerFrame
            if (next <= 0f) {
                rampPos = 0f
                rampDir = 0
            } else {
                rampPos = next
            }
        }
        return gain
    }
}
