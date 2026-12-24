package com.lin0721.linmusic.core.player

import androidx.compose.runtime.Immutable

/**
 * RootlessJamesDSP / libjamesdsp 车载音效预设。
 * 与原 4 段 Biquad 不同，本配置直接驱动进程内 C/C++ `libjamesdsp` DSP 引擎：
 * 无需 Root / Shizuku / ADB / 录屏权限，零捕获延迟，零回声环路。
 */
enum class JamesDspPreset(
    val key: String,
    val displayName: String,
    val description: String,
    val bassBoostDb: Float,
    val tubeLevel: Float,
    val stereoWidth: Float,
    val crossfeedMode: Int,
    val reverbPreset: Int,
    val companderEnabled: Boolean,
    val postGainDb: Float,
    val eqGains: List<Float>,
) {
    FLAT(
        key = "flat",
        displayName = "原声直通",
        description = "零染色保持原始母带",
        bassBoostDb = 0f,
        tubeLevel = 0f,
        stereoWidth = 0f,
        crossfeedMode = -1,
        reverbPreset = -1,
        companderEnabled = false,
        postGainDb = 0f,
        eqGains = List(15) { 0f },
    ),
    CAR_BASS(
        key = "car_bass",
        displayName = "澎湃低频",
        description = "车厢低频下潜 + 柔和电子管",
        bassBoostDb = 6.5f,
        tubeLevel = 18f,
        stereoWidth = 22f,
        crossfeedMode = -1,
        reverbPreset = -1,
        companderEnabled = true,
        postGainDb = -1.5f,
        eqGains = listOf(3.5f, 3.0f, 2.5f, 1.5f, 0.5f, 0f, -0.5f, 0f, 0.5f, 1.0f, 1.2f, 1.5f, 1.8f, 1.5f, 1.0f),
    ),
    CLEAR_VOCAL(
        key = "clear_vocal",
        displayName = "通透人声",
        description = "人声靠前、胎噪频段收敛",
        bassBoostDb = 0f,
        tubeLevel = 15f,
        stereoWidth = 18f,
        crossfeedMode = 0,
        reverbPreset = -1,
        companderEnabled = false,
        postGainDb = -1.0f,
        eqGains = listOf(-1.5f, -1.0f, -0.5f, 0f, 0.5f, 1.0f, 1.8f, 2.4f, 3.0f, 2.8f, 2.2f, 1.5f, 0.8f, 0.5f, 0f),
    ),
    WIDE_HALL(
        key = "wide_hall",
        displayName = "宽阔剧院",
        description = "声场展宽 + 轻度大厅混响",
        bassBoostDb = 3.0f,
        tubeLevel = 22f,
        stereoWidth = 55f,
        crossfeedMode = 1,
        reverbPreset = 2,
        companderEnabled = false,
        postGainDb = -2.0f,
        eqGains = listOf(2.0f, 1.8f, 1.2f, 0.5f, 0f, -0.5f, -0.5f, 0f, 0.5f, 1.2f, 2.0f, 2.6f, 3.0f, 2.8f, 2.2f),
    ),
    WARM_TUBE(
        key = "warm_tube",
        displayName = "胆机暖声",
        description = "模拟真空管偶次谐波润色",
        bassBoostDb = 2.5f,
        tubeLevel = 42f,
        stereoWidth = 15f,
        crossfeedMode = 0,
        reverbPreset = -1,
        companderEnabled = false,
        postGainDb = -1.0f,
        eqGains = listOf(1.5f, 1.5f, 1.0f, 0.8f, 0.5f, 0.2f, 0f, 0.3f, 0.5f, 0.2f, -0.2f, -0.5f, -0.8f, -1.0f, -1.2f),
    ),
    POP_LIVE(
        key = "pop_live",
        displayName = "流行现场",
        description = "动感微笑曲线 + 轻微环绕",
        bassBoostDb = 4.0f,
        tubeLevel = 12f,
        stereoWidth = 38f,
        crossfeedMode = -1,
        reverbPreset = 0,
        companderEnabled = true,
        postGainDb = -1.5f,
        eqGains = listOf(2.2f, 2.0f, 1.5f, 0.8f, 0f, -0.5f, -0.5f, 0f, 1.0f, 1.8f, 2.2f, 2.0f, 1.8f, 1.5f, 1.2f),
    );

    companion object {
        fun fromKey(key: String?): JamesDspPreset =
            entries.firstOrNull { it.key == key } ?: FLAT
    }
}

enum class JamesDspCrossfeedOption(val mode: Int, val displayName: String) {
    OFF(-1, "关闭"),
    CMOY(0, "柔和 (Cmoy)"),
    JMEIER(1, "均衡 (JMeier)"),
    WIDE(2, "自然声场");

    companion object {
        fun fromMode(mode: Int): JamesDspCrossfeedOption =
            entries.firstOrNull { it.mode == mode } ?: OFF
    }
}

enum class JamesDspReverbOption(val preset: Int, val displayName: String) {
    OFF(-1, "关闭"),
    SMALL_ROOM(0, "小房间"),
    MEDIUM_ROOM(1, "中房间"),
    LARGE_HALL(2, "大厅"),
    CONCERT_HALL(3, "音乐厅"),
    CATHEDRAL(4, "教堂");

    companion object {
        fun fromPreset(preset: Int): JamesDspReverbOption =
            entries.firstOrNull { it.preset == preset } ?: OFF
    }
}

@Immutable
data class JamesDspConfig(
    val enabled: Boolean = false,
    val presetKey: String = JamesDspPreset.FLAT.key,
    val bassBoostDb: Float = 0f,       // 0..15 dB
    val tubeLevel: Float = 0f,         // 0..100 %
    val stereoWidth: Float = 0f,       // 0..100 %
    val crossfeedMode: Int = -1,       // -1 off, 0..5
    val reverbPreset: Int = -1,        // -1 off, 0..12
    val companderEnabled: Boolean = false,
    val eqEnabled: Boolean = false,
    val eqGains: List<Float> = List(BAND_COUNT) { 0f }, // -12..+12 dB
    val limiterThresholdDb: Float = -0.5f, // -12..0 dB
    val postGainDb: Float = 0f,        // -15..+6 dB
    val lowPowerEqOnly: Boolean = false,
) {
    val activePreset: JamesDspPreset
        get() = JamesDspPreset.fromKey(presetKey)

    fun sanitized(): JamesDspConfig = copy(
        bassBoostDb = bassBoostDb.finiteOr(0f).coerceIn(0f, 15f),
        tubeLevel = tubeLevel.finiteOr(0f).coerceIn(0f, 100f),
        stereoWidth = stereoWidth.finiteOr(0f).coerceIn(0f, 100f),
        crossfeedMode = crossfeedMode.coerceIn(-1, 5),
        reverbPreset = reverbPreset.coerceIn(-1, 12),
        eqGains = normalizeEqGains(eqGains),
        limiterThresholdDb = limiterThresholdDb.finiteOr(-0.5f).coerceIn(-12f, 0f),
        postGainDb = postGainDb.finiteOr(0f).coerceIn(-15f, 6f),
    )

    private fun Float.finiteOr(fallback: Float): Float = if (isFinite()) this else fallback

    fun buildMultiEqArray(): DoubleArray {
        val out = DoubleArray(BAND_COUNT * 2)
        val safeGains = normalizeEqGains(eqGains)
        for (i in 0 until BAND_COUNT) {
            out[i] = EQ_FREQUENCIES_HZ[i]
            out[BAND_COUNT + i] = safeGains[i].toDouble()
        }
        return out
    }

    fun buildCompanderArray(): DoubleArray = doubleArrayOf(
        95.0, 200.0, 400.0, 800.0, 1600.0, 3400.0, 7500.0,
        0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
    )

    companion object {
        const val BAND_COUNT = 15

        val EQ_FREQUENCIES_HZ = doubleArrayOf(
            25.0, 40.0, 63.0, 100.0, 160.0,
            250.0, 400.0, 630.0, 1000.0, 1600.0,
            2500.0, 4000.0, 6300.0, 10000.0, 16000.0,
        )

        val EQ_LABELS = listOf(
            "25", "40", "63", "100", "160",
            "250", "400", "630", "1k", "1.6k",
            "2.5k", "4k", "6.3k", "10k", "16k",
        )

        val DEFAULT = JamesDspConfig()

        fun fromPreset(preset: JamesDspPreset, enabled: Boolean = true): JamesDspConfig {
            val hasEq = preset.eqGains.any { it != 0f }
            return JamesDspConfig(
                enabled = enabled && preset != JamesDspPreset.FLAT,
                presetKey = preset.key,
                bassBoostDb = preset.bassBoostDb,
                tubeLevel = preset.tubeLevel,
                stereoWidth = preset.stereoWidth,
                crossfeedMode = preset.crossfeedMode,
                reverbPreset = preset.reverbPreset,
                companderEnabled = preset.companderEnabled,
                eqEnabled = hasEq,
                eqGains = normalizeEqGains(preset.eqGains),
                limiterThresholdDb = -0.5f,
                postGainDb = preset.postGainDb,
            )
        }

        fun normalizeEqGains(raw: List<Float>): List<Float> =
            List(BAND_COUNT) { idx -> raw.getOrElse(idx) { 0f }.takeIf { it.isFinite() }?.coerceIn(-12f, 12f) ?: 0f }

        fun serializeEqGains(gains: List<Float>): String =
            normalizeEqGains(gains).joinToString(",") { ((it * 10f).toInt() / 10f).toString() }

        fun parseEqGains(raw: String?): List<Float> {
            if (raw.isNullOrBlank()) return List(BAND_COUNT) { 0f }
            val parts = raw.split(',').mapNotNull { it.trim().toFloatOrNull() }
            return normalizeEqGains(parts)
        }
    }
}

/**
 * 用户自定义 JamesDSP 预设（最多保留 6 套，轻量纯文本序列化，无反射/JSON 依赖）。
 */
@Immutable
data class JamesDspCustomPreset(
    val id: String,
    val name: String,
    val config: JamesDspConfig,
) {
    fun sanitized(): JamesDspCustomPreset {
        val cleanName = name.replace('\n', ' ').replace('|', '/').replace(';', ' ').trim().take(16)
            .ifEmpty { "自定义预设" }
        val cleanId = id.replace('\n', '_').replace('|', '_').replace(';', '_').trim().take(40)
            .ifEmpty { "custom_${cleanName.hashCode()}" }
        return copy(id = cleanId, name = cleanName, config = config.sanitized().copy(enabled = true, presetKey = "custom:$cleanId"))
    }

    companion object {
        const val MAX_COUNT = 6

        private const val RECORD_SEP = "\n"
        private const val FIELD_SEP = "|"

        fun serializeList(presets: List<JamesDspCustomPreset>): String =
            presets.take(MAX_COUNT).map { it.sanitized() }.joinToString(RECORD_SEP) { preset ->
                val c = preset.config
                listOf(
                    preset.id,
                    preset.name,
                    c.bassBoostDb.toString(),
                    c.tubeLevel.toString(),
                    c.stereoWidth.toString(),
                    c.crossfeedMode.toString(),
                    c.reverbPreset.toString(),
                    if (c.companderEnabled) "1" else "0",
                    if (c.eqEnabled) "1" else "0",
                    JamesDspConfig.serializeEqGains(c.eqGains),
                    c.limiterThresholdDb.toString(),
                    c.postGainDb.toString(),
                ).joinToString(FIELD_SEP)
            }

        fun parseList(raw: String?): List<JamesDspCustomPreset> {
            if (raw.isNullOrBlank()) return emptyList()
            return raw.split(RECORD_SEP)
                .mapNotNull { line ->
                    if (line.isBlank()) return@mapNotNull null
                    val f = line.split(FIELD_SEP)
                    if (f.size < 12) return@mapNotNull null
                    val id = f[0].trim()
                    val name = f[1].trim()
                    if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
                    JamesDspCustomPreset(
                        id = id,
                        name = name,
                        config = JamesDspConfig(
                            enabled = true,
                            presetKey = "custom:$id",
                            bassBoostDb = f[2].toFloatOrNull() ?: 0f,
                            tubeLevel = f[3].toFloatOrNull() ?: 0f,
                            stereoWidth = f[4].toFloatOrNull() ?: 0f,
                            crossfeedMode = f[5].toIntOrNull() ?: -1,
                            reverbPreset = f[6].toIntOrNull() ?: -1,
                            companderEnabled = f[7] == "1",
                            eqEnabled = f[8] == "1",
                            eqGains = JamesDspConfig.parseEqGains(f[9]),
                            limiterThresholdDb = f[10].toFloatOrNull() ?: -0.5f,
                            postGainDb = f[11].toFloatOrNull() ?: 0f,
                        )
                    ).sanitized()
                }
                .distinctBy { it.id }
                .take(MAX_COUNT)
        }
    }
}

