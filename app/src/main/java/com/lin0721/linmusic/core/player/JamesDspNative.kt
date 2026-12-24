package com.lin0721.linmusic.core.player

import com.lin0721.linmusic.core.log.AppLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * RootlessJamesDSP (`libjamesdsp` GPL-3.0) 进程内 JNI 绑定。
 * 如当前架构未打包原生库、加载失败或运行期异常，优雅降级为原声直通并在 UI 提示不可用。
 */
internal object JamesDspNative {
    private const val TAG = "JamesDspNative"

    val isAvailable: Boolean = runCatching {
        System.loadLibrary("jamesdsp")
        System.loadLibrary("melodia_jdsp")
        true
    }.onFailure { error ->
        AppLogger.w(TAG, "libjamesdsp 原生库加载失败，将自动回退直通", error)
        com.lin0721.linmusic.core.log.CarDiagnostics.recordDspError("loadLibrary: ${error.javaClass.simpleName}: ${error.message}")
    }.getOrDefault(false).also { loaded ->
        com.lin0721.linmusic.core.log.CarDiagnostics.setDspStatus(loaded = loaded, runtimeFailed = false)
    }

    private val _runtimeFailed = MutableStateFlow(false)
    val runtimeFailed: StateFlow<Boolean> = _runtimeFailed.asStateFlow()

    val isUsable: Boolean
        get() = isAvailable && !_runtimeFailed.value

    fun markRuntimeFailed(operation: String, error: Throwable) {
        if (_runtimeFailed.compareAndSet(false, true)) {
            com.lin0721.linmusic.core.log.CarDiagnostics.setDspStatus(loaded = isAvailable, runtimeFailed = true)
            AppLogger.e(TAG, "libjamesdsp 运行期异常 ($operation)，已自动降级为原声直通", error)
            com.lin0721.linmusic.core.log.CarDiagnostics.recordDspError("$operation: ${error.javaClass.simpleName}: ${error.message}")
        }
    }

    external fun nativeCreate(): Long
    external fun nativeDestroy(handle: Long)
    external fun nativeSetSampleRate(handle: Long, sampleRate: Float, forceRefresh: Boolean)
    external fun nativeResetState(handle: Long)
    external fun nativeProcessFloat(handle: Long, input: FloatArray, output: FloatArray, frames: Int)
    external fun nativeProcessInt16(handle: Long, input: ShortArray, output: ShortArray, frames: Int)
    external fun nativeSetLimiter(handle: Long, thresholdDb: Float, releaseMs: Float)
    external fun nativeSetPostGain(handle: Long, gainDb: Float)
    external fun nativeSetBassBoost(handle: Long, enable: Boolean, maxGainDb: Float)
    external fun nativeSetVacuumTube(handle: Long, enable: Boolean, levelPercent: Float)
    external fun nativeSetStereoEnhancement(handle: Long, enable: Boolean, levelPercent: Float)
    external fun nativeSetCrossfeed(handle: Long, enable: Boolean, mode: Int)
    external fun nativeSetReverb(handle: Long, enable: Boolean, preset: Int)
    external fun nativeSetCompander(
        handle: Long,
        enable: Boolean,
        timeConstant: Float,
        granularity: Int,
        tfResolution: Int,
        bands: DoubleArray,
    )
    external fun nativeSetMultiEqualizer(
        handle: Long,
        enable: Boolean,
        filterType: Int,
        interpolationMode: Int,
        bands: DoubleArray,
    )
}
