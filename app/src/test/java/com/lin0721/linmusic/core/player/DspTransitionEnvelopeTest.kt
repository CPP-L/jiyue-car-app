package com.lin0721.linmusic.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DspTransitionEnvelopeTest {

    @Test
    fun `smoothstep fade out reaches zero and holds swap action until consumed`() {
        val env = DspTransitionEnvelope(fadeMs = 20f)
        env.configureSampleRate(48_000f)
        env.scheduleFadeOut(DspTransitionEnvelope.PendingAction.APPLY_CONFIG)

        // 中途未到零前绝不允许执行块边界切换
        var prevGain = 1f
        for (i in 0 until 400) {
            val g = env.nextGain()
            assertTrue("gain must be non-increasing during fade-out", g <= prevGain + 1e-6f)
            prevGain = g
        }
        assertEquals(DspTransitionEnvelope.PendingAction.NONE, env.consumeReadyBlockStartAction())

        // 继续推进直到完全归零
        repeat(700) { env.nextGain() }
        assertTrue(env.isSilentHold)
        assertEquals(0f, env.nextGain(), 0.0001f)

        // 归零后块边界才消费一次挂起动作
        assertEquals(DspTransitionEnvelope.PendingAction.APPLY_CONFIG, env.consumeReadyBlockStartAction())
        assertEquals(DspTransitionEnvelope.PendingAction.NONE, env.consumeReadyBlockStartAction())
    }

    @Test
    fun `fade in after swap starts strictly at zero and ramps monotonically to unity`() {
        val env = DspTransitionEnvelope(fadeMs = 20f)
        env.configureSampleRate(48_000f)
        env.resetToFadeInFromZero()

        val firstGain = env.nextGain()
        assertEquals(0f, firstGain, 0.0001f)

        var prevGain = firstGain
        repeat(1000) {
            val g = env.nextGain()
            assertTrue("gain must be non-decreasing during fade-in", g >= prevGain - 1e-6f)
            assertTrue("gain must stay in [0, 1]", g in 0f..1f)
            prevGain = g
        }
        assertEquals(1f, prevGain, 0.0001f)
        assertTrue(env.isFullyOpen)
    }

    @Test
    fun `smoothstep curve has soft slope at endpoints`() {
        val env = DspTransitionEnvelope(fadeMs = 20f)
        env.configureSampleRate(48_000f)
        env.resetToFadeInFromZero()

        val g0 = env.nextGain()
        val g1 = env.nextGain()
        repeat(478) { env.nextGain() }
        val gMid0 = env.nextGain()
        val gMid1 = env.nextGain()

        val startSlope = g1 - g0
        val midSlope = gMid1 - gMid0
        assertTrue("start slope ($startSlope) should be much gentler than midpoint slope ($midSlope)", startSlope < midSlope * 0.1f)
        assertFalse(env.isFullyOpen)
    }
}
