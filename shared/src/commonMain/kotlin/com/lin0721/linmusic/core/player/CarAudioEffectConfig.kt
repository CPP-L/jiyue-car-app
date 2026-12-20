package com.lin0721.linmusic.core.player

import androidx.compose.runtime.Immutable

/**
 * 车载音效预设（基于 Android DynamicsProcessing API 28+）。
 * 默认 [ORIGINAL] 且响度均衡关闭时保持纯直通（不启用/释放处理器，零介入）。
 */
enum class CarAudioPreset(
    val key: String,
    val displayName: String,
    val description: String
) {
    ORIGINAL(
        key = "original",
        displayName = "原声",
        description = "直通不介入处理"
    ),
    BASS_BOOST(
        key = "bass_boost",
        displayName = "车载低频",
        description = "低频下潜饱满"
    ),
    CLEAR_VOCAL(
        key = "clear_vocal",
        displayName = "清晰人声",
        description = "突出中高频人声"
    ),
    WIDE_STAGE(
        key = "wide_stage",
        displayName = "宽阔声场",
        description = "舒展通透环绕感"
    );

    companion object {
        fun fromKey(key: String?): CarAudioPreset =
            entries.firstOrNull { it.key == key } ?: ORIGINAL
    }
}

@Immutable
data class CarAudioEqBand(
    val cutoffHz: Float,
    val gainDb: Float
)

@Immutable
data class CarAudioEffectConfig(
    val preset: CarAudioPreset = CarAudioPreset.ORIGINAL,
    val loudnessEnabled: Boolean = false
) {
    /** 原声且未开启响度均衡时完全直通，不挂载/立即释放 DynamicsProcessing */
    val isBypass: Boolean
        get() = preset == CarAudioPreset.ORIGINAL && !loudnessEnabled

    val isEffectActive: Boolean
        get() = !isBypass

    companion object {
        val DEFAULT = CarAudioEffectConfig(
            preset = CarAudioPreset.ORIGINAL,
            loudnessEnabled = false
        )

        const val MIN_SUPPORTED_API = 28

        fun isSupportedForApi(sdkInt: Int): Boolean = sdkInt >= MIN_SUPPORTED_API

        /**
         * 6 段轻量均衡曲线（低延迟、留足余量防削波）。
         * 频点上界覆盖 60Hz ~ 16kHz，针对车厢胎噪与风噪优化。
         */
        val BAND_CUTOFFS_HZ = floatArrayOf(60f, 150f, 400f, 1000f, 3500f, 16000f)

        fun bandsFor(preset: CarAudioPreset): List<CarAudioEqBand> {
            val gains = when (preset) {
                CarAudioPreset.ORIGINAL -> floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f)
                CarAudioPreset.BASS_BOOST -> floatArrayOf(4.5f, 3.0f, 0.5f, -0.5f, 0.5f, 1.5f)
                CarAudioPreset.CLEAR_VOCAL -> floatArrayOf(-1.5f, -0.5f, 1.5f, 3.0f, 2.5f, 0.5f)
                CarAudioPreset.WIDE_STAGE -> floatArrayOf(2.5f, 1.0f, -1.0f, 0.0f, 2.0f, 3.5f)
            }
            return BAND_CUTOFFS_HZ.indices.map { i ->
                CarAudioEqBand(cutoffHz = BAND_CUTOFFS_HZ[i], gainDb = gains[i])
            }
        }

        /** 为防止低频/人声增益削波，按预设给出保守的前级输入余量（dB） */
        fun inputGainDbFor(config: CarAudioEffectConfig): Float {
            val presetHeadroom = when (config.preset) {
                CarAudioPreset.ORIGINAL -> 0f
                CarAudioPreset.BASS_BOOST -> -2.5f
                CarAudioPreset.CLEAR_VOCAL -> -1.5f
                CarAudioPreset.WIDE_STAGE -> -2.0f
            }
            return if (config.loudnessEnabled) presetHeadroom + 1.5f else presetHeadroom
        }
    }
}
