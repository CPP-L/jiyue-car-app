package com.lin0721.linmusic.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JamesDspConfigTest {

    @Test
    fun `default config is disabled flat bypass`() {
        val cfg = JamesDspConfig.DEFAULT
        assertFalse(cfg.enabled)
        assertFalse(cfg.eqEnabled)
        assertFalse(cfg.companderEnabled)
        assertEquals(0f, cfg.bassBoostDb, 0.001f)
        assertEquals(0f, cfg.tubeLevel, 0.001f)
        assertEquals(0f, cfg.stereoWidth, 0.001f)
        assertEquals(-1, cfg.crossfeedMode)
        assertEquals(-1, cfg.reverbPreset)
        assertEquals(15, cfg.eqGains.size)
    }

    @Test
    fun `sanitized clamps out of range and NaN values`() {
        val dirty = JamesDspConfig(
            enabled = true,
            bassBoostDb = 99f,
            tubeLevel = -10f,
            stereoWidth = 250f,
            crossfeedMode = 99,
            reverbPreset = -5,
            eqGains = listOf(Float.NaN, 20f, -20f),
            limiterThresholdDb = 5f,
            postGainDb = -30f,
        ).sanitized()

        assertEquals(15f, dirty.bassBoostDb, 0.001f)
        assertEquals(0f, dirty.tubeLevel, 0.001f)
        assertEquals(100f, dirty.stereoWidth, 0.001f)
        assertEquals(5, dirty.crossfeedMode)
        assertEquals(-1, dirty.reverbPreset)
        assertEquals(15, dirty.eqGains.size)
        assertEquals(0f, dirty.eqGains[0], 0.001f)
        assertEquals(12f, dirty.eqGains[1], 0.001f)
        assertEquals(-12f, dirty.eqGains[2], 0.001f)
        assertEquals(0f, dirty.limiterThresholdDb, 0.001f)
        assertEquals(-15f, dirty.postGainDb, 0.001f)
    }

    @Test
    fun `fromPreset activates non-flat presets and builds valid native arrays`() {
        val flat = JamesDspConfig.fromPreset(JamesDspPreset.FLAT)
        assertFalse(flat.enabled)

        val bass = JamesDspConfig.fromPreset(JamesDspPreset.CAR_BASS)
        assertTrue(bass.enabled)
        assertTrue(bass.eqEnabled)
        assertTrue(bass.bassBoostDb > 0f)
        assertEquals(30, bass.buildMultiEqArray().size)
        assertEquals(14, bass.buildCompanderArray().size)
    }

    @Test
    fun `serializeEqGains and parseEqGains round-trip cleanly`() {
        val original = List(15) { i -> (i - 7) * 0.5f }
        val encoded = JamesDspConfig.serializeEqGains(original)
        val decoded = JamesDspConfig.parseEqGains(encoded)
        assertEquals(15, decoded.size)
        for (i in 0 until 15) {
            assertEquals(original[i], decoded[i], 0.11f)
        }
    }

    @Test
    fun `sanitized replaces NaN and Infinity scalar fields with safe defaults`() {
        val raw = JamesDspConfig(
            enabled = true,
            bassBoostDb = Float.NaN,
            tubeLevel = Float.POSITIVE_INFINITY,
            stereoWidth = Float.NEGATIVE_INFINITY,
            limiterThresholdDb = Float.NaN,
            postGainDb = Float.POSITIVE_INFINITY,
        ).sanitized()

        assertEquals(0f, raw.bassBoostDb, 0.001f)
        assertEquals(0f, raw.tubeLevel, 0.001f)
        assertEquals(0f, raw.stereoWidth, 0.001f)
        assertEquals(-0.5f, raw.limiterThresholdDb, 0.001f)
        assertEquals(0f, raw.postGainDb, 0.001f)
    }

    @Test
    fun `custom preset list serializes, sanitizes delimiters, and enforces max count`() {
        val presets = (1..8).map { i ->
            JamesDspCustomPreset(
                id = "id_$i",
                name = "预设|$i\n名",
                config = JamesDspConfig.fromPreset(JamesDspPreset.CAR_BASS).copy(bassBoostDb = i.toFloat()),
            )
        }
        val encoded = JamesDspCustomPreset.serializeList(presets)
        val parsed = JamesDspCustomPreset.parseList(encoded)
        assertEquals(JamesDspCustomPreset.MAX_COUNT, parsed.size)
        assertEquals("id_1", parsed[0].id)
        assertEquals("预设/1 名", parsed[0].name)
        assertTrue(parsed[0].config.enabled)
        assertEquals(1f, parsed[0].config.bassBoostDb, 0.01f)
        assertEquals("custom:id_1", parsed[0].config.presetKey)
    }

    @Test
    fun `custom preset parser skips malformed lines safely`() {
        val parsed = JamesDspCustomPreset.parseList("broken|line\n\nvalid|ok|NaN|50|20|1|2|1|1|0,1,2|99|-50")
        assertEquals(1, parsed.size)
        assertEquals("valid", parsed[0].id)
        assertEquals("ok", parsed[0].name)
        assertEquals(0f, parsed[0].config.bassBoostDb, 0.001f)
        assertEquals(50f, parsed[0].config.tubeLevel, 0.001f)
        assertEquals(0f, parsed[0].config.limiterThresholdDb, 0.001f)
        assertEquals(-15f, parsed[0].config.postGainDb, 0.001f)
    }

    @Test
    fun `lowPowerEqOnly defaults to false and survives sanitized copy`() {
        assertFalse(JamesDspConfig.DEFAULT.lowPowerEqOnly)
        val eqOnly = JamesDspConfig.fromPreset(JamesDspPreset.CAR_BASS).copy(lowPowerEqOnly = true).sanitized()
        assertTrue(eqOnly.enabled)
        assertTrue(eqOnly.lowPowerEqOnly)
    }
}
