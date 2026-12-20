package com.lin0721.linmusic.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarAudioEffectConfigTest {

    @Test
    fun `默认配置为原声直通且响度均衡严格为false`() {
        val config = CarAudioEffectConfig.DEFAULT
        assertEquals(CarAudioPreset.ORIGINAL, config.preset)
        assertFalse(config.loudnessEnabled)
        assertTrue(config.isBypass)
        assertFalse(config.isEffectActive)
        assertEquals(0f, CarAudioEffectConfig.inputGainDbFor(config), 0.0001f)
    }

    @Test
    fun `非法持久化键值回退至原声`() {
        assertEquals(CarAudioPreset.ORIGINAL, CarAudioPreset.fromKey(null))
        assertEquals(CarAudioPreset.ORIGINAL, CarAudioPreset.fromKey(""))
        assertEquals(CarAudioPreset.ORIGINAL, CarAudioPreset.fromKey("unknown_preset"))
        assertEquals(CarAudioPreset.BASS_BOOST, CarAudioPreset.fromKey("bass_boost"))
        assertEquals(CarAudioPreset.CLEAR_VOCAL, CarAudioPreset.fromKey("clear_vocal"))
        assertEquals(CarAudioPreset.WIDE_STAGE, CarAudioPreset.fromKey("wide_stage"))
    }

    @Test
    fun `四个预设均衡曲线符合声学方向且原声全零`() {
        val original = CarAudioEffectConfig.bandsFor(CarAudioPreset.ORIGINAL)
        assertEquals(6, original.size)
        assertTrue(original.all { it.gainDb == 0f })

        val bass = CarAudioEffectConfig.bandsFor(CarAudioPreset.BASS_BOOST)
        assertTrue(bass.first().gainDb > 3f)
        assertTrue(bass[1].gainDb > 1.5f)

        val vocal = CarAudioEffectConfig.bandsFor(CarAudioPreset.CLEAR_VOCAL)
        assertTrue(vocal[3].gainDb > vocal[0].gainDb)
        assertTrue(vocal[4].gainDb > vocal[0].gainDb)

        val wide = CarAudioEffectConfig.bandsFor(CarAudioPreset.WIDE_STAGE)
        assertTrue(wide.last().gainDb > wide[2].gainDb)
        assertTrue(wide.first().gainDb > wide[2].gainDb)
    }

    @Test
    fun `API 28及以上才启用DynamicsProcessing`() {
        assertFalse(CarAudioEffectConfig.isSupportedForApi(26))
        assertFalse(CarAudioEffectConfig.isSupportedForApi(27))
        assertTrue(CarAudioEffectConfig.isSupportedForApi(28))
        assertTrue(CarAudioEffectConfig.isSupportedForApi(32))
    }

    @Test
    fun `会话跟踪器在原声直通时不挂载音效并正确处理sessionId变更与销毁`() {
        val events = mutableListOf<String>()
        val tracker = CarAudioSessionTracker(
            onBindSession = { slot, sid, cfg -> events.add("bind:$slot:$sid:${cfg.preset.key}:${cfg.loudnessEnabled}") },
            onUpdateSession = { slot, sid, cfg -> events.add("update:$slot:$sid:${cfg.preset.key}:${cfg.loudnessEnabled}") },
            onReleaseSession = { slot, sid -> events.add("release:$slot:$sid") }
        )

        // 无效 sessionId 忽略
        tracker.updateSessionId("primary", 0)
        tracker.updateSessionId("primary", -1)
        assertEquals(0, tracker.activeBoundCount())
        assertTrue(events.isEmpty())

        // 默认原声直通：记录 sessionId 但绝不挂载
        tracker.updateSessionId("primary", 101)
        tracker.updateSessionId("secondary", 102)
        assertEquals(101, tracker.trackedSessionId("primary"))
        assertEquals(102, tracker.trackedSessionId("secondary"))
        assertEquals(0, tracker.activeBoundCount())
        assertTrue(events.isEmpty())

        // 切换到低频增强：同时绑定两个活跃会话
        tracker.applyConfig(CarAudioEffectConfig(CarAudioPreset.BASS_BOOST, loudnessEnabled = false))
        assertEquals(2, tracker.activeBoundCount())
        assertEquals(
            listOf("bind:primary:101:bass_boost:false", "bind:secondary:102:bass_boost:false"),
            events
        )
        events.clear()

        // 切换至清晰人声并开响度均衡：原地更新参数，不销毁重建会话
        tracker.applyConfig(CarAudioEffectConfig(CarAudioPreset.CLEAR_VOCAL, loudnessEnabled = true))
        assertEquals(2, tracker.activeBoundCount())
        assertEquals(
            listOf("update:primary:101:clear_vocal:true", "update:secondary:102:clear_vocal:true"),
            events
        )
        events.clear()

        // primary audioSessionId 变化：先释放旧会话再绑定新会话
        tracker.updateSessionId("primary", 201)
        assertEquals(2, tracker.activeBoundCount())
        assertEquals(
            listOf("release:primary:101", "bind:primary:201:clear_vocal:true"),
            events
        )
        events.clear()

        // 切回原声直通且关闭响度均衡：释放所有已挂载音效
        tracker.applyConfig(CarAudioEffectConfig.DEFAULT)
        assertEquals(0, tracker.activeBoundCount())
        assertTrue(events.contains("release:primary:201"))
        assertTrue(events.contains("release:secondary:102"))
        events.clear()

        // 再次开启后服务销毁：确保资源彻底释放，且销毁后不再响应更新
        tracker.applyConfig(CarAudioEffectConfig(CarAudioPreset.WIDE_STAGE, loudnessEnabled = false))
        assertEquals(2, tracker.activeBoundCount())
        events.clear()
        tracker.release()
        assertEquals(0, tracker.activeBoundCount())
        assertTrue(events.contains("release:primary:201"))
        assertTrue(events.contains("release:secondary:102"))
        events.clear()
        tracker.updateSessionId("primary", 301)
        tracker.applyConfig(CarAudioEffectConfig(CarAudioPreset.BASS_BOOST, loudnessEnabled = true))
        assertTrue(events.isEmpty())
    }

    @Test
    fun `Biquad 系数在四个预设下有限且原声严格为单位直通`() {
        val id = BiquadCoeffs.IDENTITY
        val lowZero = BiquadCoeffs.lowShelf(48_000f, 110f, 0f)
        assertEquals(id, lowZero)
        val highZero = BiquadCoeffs.highShelf(48_000f, 9500f, 0f)
        assertEquals(id, highZero)
        val peakZero = BiquadCoeffs.peaking(48_000f, 1000f, 0f)
        assertEquals(id, peakZero)

        val coeffs = listOf(
            BiquadCoeffs.lowShelf(48_000f, 110f, 4.2f),
            BiquadCoeffs.peaking(48_000f, 950f, 2.2f),
            BiquadCoeffs.peaking(48_000f, 3400f, 3.0f),
            BiquadCoeffs.highShelf(48_000f, 9500f, 3.4f)
        )
        for (c in coeffs) {
            assertTrue(c.b0.isFinite() && c.b1.isFinite() && c.b2.isFinite())
            assertTrue(c.a1.isFinite() && c.a2.isFinite())
        }
    }
}
