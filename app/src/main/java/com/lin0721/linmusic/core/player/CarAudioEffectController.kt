package com.lin0721.linmusic.core.player

import android.media.audiofx.DynamicsProcessing
import android.os.Build
import com.lin0721.linmusic.core.log.AppLogger

private const val TAG = "CarAudioEffect"

/**
 * 纯逻辑会话绑定跟踪器：管理多实例（CrossfadePlayer 的 primary / secondary）的 audioSessionId，
 * 便于纯 JVM 单测校验 sessionId 变化、直通释放与服务销毁清理。
 */
internal class CarAudioSessionTracker(
    private val onBindSession: (slot: String, sessionId: Int, config: CarAudioEffectConfig) -> Unit,
    private val onUpdateSession: (slot: String, sessionId: Int, config: CarAudioEffectConfig) -> Unit,
    private val onReleaseSession: (slot: String, sessionId: Int) -> Unit
) {
    private val slotSessionIds = LinkedHashMap<String, Int>()
    private val boundSlots = HashSet<String>()
    private var currentConfig: CarAudioEffectConfig = CarAudioEffectConfig.DEFAULT
    private var released: Boolean = false

    fun updateSessionId(slot: String, newSessionId: Int) {
        if (released) return
        val oldSessionId = slotSessionIds[slot] ?: 0
        if (oldSessionId == newSessionId) return

        // 旧会话若已挂载音效，先安全释放
        if (boundSlots.remove(slot) && oldSessionId > 0) {
            onReleaseSession(slot, oldSessionId)
        }
        if (newSessionId > 0) {
            slotSessionIds[slot] = newSessionId
            if (currentConfig.isEffectActive) {
                onBindSession(slot, newSessionId, currentConfig)
                boundSlots.add(slot)
            }
        } else {
            slotSessionIds.remove(slot)
        }
    }

    fun applyConfig(config: CarAudioEffectConfig) {
        if (released) return
        currentConfig = config
        if (config.isBypass) {
            releaseAllBoundSlots()
            return
        }
        for ((slot, sessionId) in slotSessionIds) {
            if (sessionId <= 0) continue
            if (slot in boundSlots) {
                // 已挂载则原地更新参数，避免重建音效会话造成爆音/卡顿
                onUpdateSession(slot, sessionId, config)
            } else {
                onBindSession(slot, sessionId, config)
                boundSlots.add(slot)
            }
        }
    }

    fun release() {
        if (released) return
        released = true
        releaseAllBoundSlots()
        slotSessionIds.clear()
    }

    fun activeBoundCount(): Int = boundSlots.size

    fun trackedSessionId(slot: String): Int = slotSessionIds[slot] ?: 0

    private fun releaseAllBoundSlots() {
        val iterator = boundSlots.iterator()
        while (iterator.hasNext()) {
            val slot = iterator.next()
            val sessionId = slotSessionIds[slot] ?: 0
            iterator.remove()
            if (sessionId > 0) {
                onReleaseSession(slot, sessionId)
            }
        }
    }
}

/**
 * 车载音效控制器（基于 Android DynamicsProcessing API 28+）。
 *
 * 设计约束：
 * - 不触碰 AudioFocus，完全兼容小宇宙 Host 的 handleAudioFocus = false 约束；
 * - 默认 [CarAudioPreset.ORIGINAL] + loudnessEnabled = false 时彻底直通，不创建原生音效对象；
 * - 切换预设/响度均衡时优先原地更新 PreEq 与 Limiter 参数，无爆音、无卡顿；
 * - audioSessionId 变更、播放器重建或 Service.onDestroy() 时严格释放对应资源，防止原生泄漏。
 */
class CarAudioEffectController {
    private val supported = CarAudioEffectConfig.isSupportedForApi(Build.VERSION.SDK_INT)
    private val effects = HashMap<String, DynamicsProcessing>()

    private val tracker = CarAudioSessionTracker(
        onBindSession = { slot, sessionId, config ->
            if (supported) bindEffect(slot, sessionId, config)
        },
        onUpdateSession = { slot, sessionId, config ->
            if (supported) updateOrRebindEffect(slot, sessionId, config)
        },
        onReleaseSession = { slot, sessionId ->
            releaseEffect(slot, sessionId)
        }
    )

    fun onAudioSessionIdChanged(slot: String, sessionId: Int) {
        tracker.updateSessionId(slot, sessionId)
    }

    fun applyConfig(config: CarAudioEffectConfig) {
        tracker.applyConfig(config)
    }

    fun release() {
        tracker.release()
        // 兜底释放任何残留引用
        val keys = effects.keys.toList()
        for (key in keys) {
            releaseEffect(key, -1)
        }
    }

    private fun bindEffect(slot: String, sessionId: Int, config: CarAudioEffectConfig) {
        releaseEffect(slot, -1)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        try {
            val bandCount = CarAudioConfigBuilder.bandCount
            val dpConfig = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                /* channelCount = */ 2,
                /* preEqInUse = */ true,
                /* preEqBandCount = */ bandCount,
                /* mbcInUse = */ false,
                /* mbcBandCount = */ 0,
                /* postEqInUse = */ false,
                /* postEqBandCount = */ 0,
                /* limiterInUse = */ true
            ).build()

            val dp = DynamicsProcessing(0, sessionId, dpConfig)
            applyParameters(dp, config)
            dp.enabled = true
            effects[slot] = dp
            AppLogger.i(TAG, "Bound DynamicsProcessing slot=$slot sessionId=$sessionId preset=${config.preset.key} loudness=${config.loudnessEnabled}")
        } catch (t: Throwable) {
            AppLogger.w(TAG, "Failed to bind DynamicsProcessing slot=$slot sessionId=$sessionId: ${t.message}")
        }
    }

    private fun updateOrRebindEffect(slot: String, sessionId: Int, config: CarAudioEffectConfig) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val existing = effects[slot]
        if (existing == null) {
            bindEffect(slot, sessionId, config)
            return
        }
        try {
            applyParameters(existing, config)
            if (!existing.enabled) {
                existing.enabled = true
            }
        } catch (t: Throwable) {
            AppLogger.w(TAG, "Update failed for slot=$slot, rebinding: ${t.message}")
            bindEffect(slot, sessionId, config)
        }
    }

    private fun applyParameters(dp: DynamicsProcessing, config: CarAudioEffectConfig) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val bands = CarAudioEffectConfig.bandsFor(config.preset)
        val eq = DynamicsProcessing.Eq(true, true, bands.size)
        bands.forEachIndexed { index, band ->
            eq.setBand(index, DynamicsProcessing.EqBand(true, band.cutoffHz, band.gainDb))
        }
        dp.setPreEqAllChannelsTo(eq)
        dp.setInputGainAllChannelsTo(CarAudioEffectConfig.inputGainDbFor(config))

        // 响度均衡使用轻量 Limiter：启用时温和抬升后级并防止破音；关闭时仅做 0dB 安全限幅保护
        val limiter = if (config.loudnessEnabled) {
            DynamicsProcessing.Limiter(
                /* inUse = */ true,
                /* enabled = */ true,
                /* linkGroup = */ 0,
                /* attackTime = */ 4f,
                /* releaseTime = */ 120f,
                /* ratio = */ 4.0f,
                /* threshold = */ -6.0f,
                /* postGain = */ 3.5f
            )
        } else {
            DynamicsProcessing.Limiter(
                /* inUse = */ true,
                /* enabled = */ true,
                /* linkGroup = */ 0,
                /* attackTime = */ 2f,
                /* releaseTime = */ 80f,
                /* ratio = */ 10.0f,
                /* threshold = */ -0.5f,
                /* postGain = */ 0.0f
            )
        }
        dp.setLimiterAllChannelsTo(limiter)
    }

    private fun releaseEffect(slot: String, sessionId: Int) {
        val effect = effects.remove(slot) ?: return
        runCatching { effect.enabled = false }
        runCatching { effect.release() }
        AppLogger.i(TAG, "Released DynamicsProcessing slot=$slot sessionId=$sessionId")
    }

    private object CarAudioConfigBuilder {
        val bandCount: Int = CarAudioEffectConfig.BAND_CUTOFFS_HZ.size
    }
}
