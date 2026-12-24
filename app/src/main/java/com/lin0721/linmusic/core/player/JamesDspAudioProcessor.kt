package com.lin0721.linmusic.core.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.min

/**
 * 基于 RootlessJamesDSP / `libjamesdsp` 的进程内 Media3 [BaseAudioProcessor]：
 * - 无需 Root、Shizuku、ADB 或录屏权限，零捕获延迟，零回声环路；
 * - 总开关关闭（默认）或非立体声输入时字节直通，零额外 CPU 开销；
 * - 所有 `nativeSet*` 与 `nativeProcess*` 仅在解码/音频输出线程串行调用，无锁无死锁、切预设不 flush 不爆音。
 */
@UnstableApi
class JamesDspAudioProcessor : BaseAudioProcessor() {

    private companion object {
        const val DEFAULT_BLOCK_FRAMES = 1024
        const val HIRES_BLOCK_FRAMES = 2048
        const val MAX_BLOCK_FRAMES = HIRES_BLOCK_FRAMES
        const val TIMING_SAMPLE_INTERVAL = 8
        const val SWITCH_FADE_MS = 20f
        const val LIMITER_RELEASE_MS = 60f
        const val COMPANDER_TIME_CONST = 0.22f
        const val COMPANDER_GRANULARITY = 2
        const val COMPANDER_TF_RESOLUTION = 0
        const val EQ_FILTER_FIR_MINPHASE = 0
        const val EQ_INTERP_PCHIP = 0
    }

    @Volatile
    private var targetConfig: JamesDspConfig = JamesDspConfig.DEFAULT

    @Volatile
    private var configVersion: Int = 0

    private var appliedVersion: Int = -1
    private var appliedSampleRate: Float = 0f
    private var appliedEnabled: Boolean = false
    private var hasOutputAnyFrame: Boolean = false
    private var dspHandle: Long = 0L

    private var sampleRateHz: Float = 48_000f
    private var channelCount: Int = 2
    private var encoding: Int = C.ENCODING_INVALID
    private var blockCounter: Int = 0

    // S 曲线平滑包络：切参/切开关仅在“淡出归零 -> 块边界”执行，杜绝块内跳变爆音
    private val envelope = DspTransitionEnvelope(SWITCH_FADE_MS)

    // 定长块累加缓冲：解决 ExoPlayer 传入 chunk=128 碎片导致的 8x JNI 调用与峰值毛刺
    private val floatIn = FloatArray(MAX_BLOCK_FRAMES * 2)
    private val floatOut = FloatArray(MAX_BLOCK_FRAMES * 2)
    private val shortIn = ShortArray(MAX_BLOCK_FRAMES * 2)
    private val shortOut = ShortArray(MAX_BLOCK_FRAMES * 2)
    private var accumFrames: Int = 0
    private var outFramesAvailable: Int = 0
    private var outFramesRead: Int = 0

    private fun activeBlockFrames(): Int =
        if (sampleRateHz > 48_000f) HIRES_BLOCK_FRAMES else DEFAULT_BLOCK_FRAMES

    private fun resetBuffers() {
        accumFrames = 0
        outFramesAvailable = 0
        outFramesRead = 0
    }

    fun applyConfig(config: JamesDspConfig) {
        val clean = config.sanitized()
        com.lin0721.linmusic.core.log.CarDiagnostics.setDspEnabled(clean.enabled)
        if (clean != targetConfig) {
            targetConfig = clean
            configVersion++
        }
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) {
            encoding = C.ENCODING_INVALID
            channelCount = 0
            return AudioFormat.NOT_SET
        }
        val ch = inputAudioFormat.channelCount
        if (ch <= 0 || ch > 8) {
            encoding = C.ENCODING_INVALID
            channelCount = 0
            return AudioFormat.NOT_SET
        }
        sampleRateHz = inputAudioFormat.sampleRate.toFloat().coerceAtLeast(8_000f)
        channelCount = ch
        encoding = enc
        appliedVersion = -1
        hasOutputAnyFrame = false
        envelope.configureSampleRate(sampleRateHz)
        envelope.resetToUnity()
        resetBuffers()
        return inputAudioFormat
    }

    override fun isActive(): Boolean =
        JamesDspNative.isUsable &&
            channelCount == 2 &&
            (encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT)

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val cfg = targetConfig

        // 未开启且已完成淡出收尾、缓冲已排空时：零开销字节直通
        if ((!cfg.enabled && !appliedEnabled && envelope.pendingAction == DspTransitionEnvelope.PendingAction.NONE &&
                accumFrames == 0 && outFramesAvailable == 0) ||
            !JamesDspNative.isUsable ||
            channelCount != 2
        ) {
            val outBuffer = replaceOutputBuffer(remaining)
            if (!envelope.isFullyOpen && channelCount == 2 &&
                (encoding == C.ENCODING_PCM_FLOAT || encoding == C.ENCODING_PCM_16BIT)
            ) {
                passThroughWithRamp(inputBuffer, outBuffer, remaining)
            } else {
                outBuffer.put(inputBuffer)
            }
            outBuffer.flip()
            hasOutputAnyFrame = true
            return
        }

        val handle = ensureHandle()
        if (handle == 0L) {
            val outBuffer = replaceOutputBuffer(remaining)
            outBuffer.put(inputBuffer)
            outBuffer.flip()
            hasOutputAnyFrame = true
            return
        }

        val startPos = inputBuffer.position()
        val blockSize = activeBlockFrames()
        val bytesPerFrame = if (encoding == C.ENCODING_PCM_FLOAT) 8 else 4
        val incomingFrames = remaining / bytesPerFrame
        val tailBytes = remaining - incomingFrames * bytesPerFrame

        // 若采样率变化：立即重置块缓冲并标记刷新
        if (appliedSampleRate != sampleRateHz) {
            val okSr = runCatching {
                JamesDspNative.nativeSetSampleRate(handle, sampleRateHz, true)
                appliedSampleRate = sampleRateHz
                appliedVersion = -1
                envelope.configureSampleRate(sampleRateHz)
                resetBuffers()
                com.lin0721.linmusic.core.log.CarDiagnostics.record("DSP", "采样率=${sampleRateHz.toInt()}Hz fixedBlock=$blockSize")
            }.onFailure { err ->
                JamesDspNative.markRuntimeFailed("nativeSetSampleRate", err)
                releaseHandle()
            }.isSuccess
            if (!okSr) {
                val outBuffer = replaceOutputBuffer(remaining)
                outBuffer.put(inputBuffer)
                outBuffer.flip()
                hasOutputAnyFrame = true
                return
            }
        }

        // 检测开关或参数变更：
        // - 尚未输出过帧（起播首块）：直接同步参数并从 0 淡入，零多余淡出；
        // - 播放中任何切换（开->关 / 关->开 / 改参数）：先 S 曲线淡出到 0，再到下一个块边界安全切换。
        if (!cfg.enabled && appliedEnabled) {
            if (envelope.pendingAction != DspTransitionEnvelope.PendingAction.DISABLE_BYPASS) {
                envelope.scheduleFadeOut(DspTransitionEnvelope.PendingAction.DISABLE_BYPASS)
            }
        } else if (cfg.enabled && !appliedEnabled) {
            if (!hasOutputAnyFrame) {
                appliedEnabled = true
                val okSync = applyLatestConfigSafely(handle, "syncInitialEnable")
                if (!okSync) {
                    val outBuffer = replaceOutputBuffer(remaining)
                    outBuffer.put(inputBuffer)
                    outBuffer.flip()
                    hasOutputAnyFrame = true
                    return
                }
                envelope.resetToFadeInFromZero()
            } else if (envelope.pendingAction != DspTransitionEnvelope.PendingAction.ENABLE_DSP) {
                envelope.scheduleFadeOut(DspTransitionEnvelope.PendingAction.ENABLE_DSP)
            }
        } else if (cfg.enabled && appliedVersion != configVersion) {
            if (appliedVersion < 0 || !hasOutputAnyFrame) {
                if (applyLatestConfigSafely(handle, "syncInitial")) {
                    envelope.resetToFadeInFromZero()
                }
            } else if (envelope.pendingAction != DspTransitionEnvelope.PendingAction.APPLY_CONFIG) {
                envelope.scheduleFadeOut(DspTransitionEnvelope.PendingAction.APPLY_CONFIG)
            }
        }

        val maxOutputBlocks = (accumFrames + incomingFrames) / blockSize
        val maxOutFrames = (outFramesAvailable - outFramesRead) + maxOutputBlocks * blockSize
        if (maxOutFrames <= 0 && tailBytes == 0) {
            appendToAccum(inputBuffer, incomingFrames)
            return
        }

        val outBuffer = replaceOutputBuffer(maxOf(0, maxOutFrames) * bytesPerFrame + tailBytes)
        val ok = runCatching {
            drainProcessedOutput(outBuffer)

            var framesLeft = incomingFrames
            while (framesLeft > 0) {
                val space = blockSize - accumFrames
                val take = min(framesLeft, space)
                appendToAccum(inputBuffer, take)
                framesLeft -= take
                if (accumFrames == blockSize) {
                    applyPendingActionAtBlockBoundary(handle)
                    processFullBlock(handle, blockSize)
                    accumFrames = 0
                    outFramesAvailable = blockSize
                    outFramesRead = 0
                    drainProcessedOutput(outBuffer)
                }
            }

            if (tailBytes > 0 && inputBuffer.hasRemaining()) {
                outBuffer.put(inputBuffer)
            }
        }.onFailure { error ->
            JamesDspNative.markRuntimeFailed("queueInput", error)
            releaseHandle()
            resetBuffers()
            envelope.resetToUnity()
            inputBuffer.position(startPos)
            outBuffer.clear()
            outBuffer.put(inputBuffer)
        }.isSuccess

        if (ok) {
            inputBuffer.position(inputBuffer.limit())
        }
        if (outBuffer.position() > 0) {
            hasOutputAnyFrame = true
        }
        outBuffer.flip()
    }

    override fun onQueueEndOfStream() {
        if (accumFrames <= 0 || channelCount != 2 || (encoding != C.ENCODING_PCM_FLOAT && encoding != C.ENCODING_PCM_16BIT)) {
            return
        }
        val validFrames = accumFrames
        val blockSize = activeBlockFrames()
        val bytesPerFrame = if (encoding == C.ENCODING_PCM_FLOAT) 8 else 4
        val outBuffer = replaceOutputBuffer(validFrames * bytesPerFrame)
        val h = dspHandle
        if (h != 0L && appliedEnabled && JamesDspNative.isUsable) {
            runCatching {
                applyPendingActionAtBlockBoundary(h)
                if (encoding == C.ENCODING_PCM_FLOAT) {
                    java.util.Arrays.fill(floatIn, validFrames * 2, blockSize * 2, 0f)
                } else {
                    java.util.Arrays.fill(shortIn, validFrames * 2, blockSize * 2, 0.toShort())
                }
                processFullBlock(h, blockSize)
                accumFrames = 0
                outFramesAvailable = validFrames
                outFramesRead = 0
                drainProcessedOutput(outBuffer)
            }.onFailure {
                JamesDspNative.markRuntimeFailed("onQueueEndOfStream", it)
                releaseHandle()
                accumFrames = 0
                outFramesAvailable = 0
                outFramesRead = 0
                outBuffer.clear()
                writeDryFrames(outBuffer, validFrames)
            }
        } else {
            accumFrames = 0
            outFramesAvailable = 0
            outFramesRead = 0
            writeDryFrames(outBuffer, validFrames)
        }
        if (outBuffer.position() > 0) {
            hasOutputAnyFrame = true
        }
        outBuffer.flip()
    }

    private fun applyLatestConfigSafely(handle: Long, tag: String): Boolean {
        // 先读 configVersion 再读 targetConfig，匹配 applyConfig 的写入顺序，防止丢掉最新调整
        val latestVersion = configVersion
        val latestCfg = targetConfig
        return runCatching {
            syncConfigToNative(handle, latestCfg)
            appliedVersion = latestVersion
        }.onFailure { err ->
            JamesDspNative.markRuntimeFailed(tag, err)
            releaseHandle()
        }.isSuccess
    }

    private fun applyPendingActionAtBlockBoundary(handle: Long) {
        val action = envelope.consumeReadyBlockStartAction()
        if (action == DspTransitionEnvelope.PendingAction.NONE) return

        when (action) {
            DspTransitionEnvelope.PendingAction.DISABLE_BYPASS -> {
                appliedEnabled = false
                runCatching { JamesDspNative.nativeResetState(handle) }
                    .onFailure { JamesDspNative.markRuntimeFailed("resetDisable", it) }
                com.lin0721.linmusic.core.log.CarDiagnostics.record("DSP", "切换为原声直通")
                envelope.beginFadeIn()
            }
            DspTransitionEnvelope.PendingAction.ENABLE_DSP -> {
                if (applyLatestConfigSafely(handle, "syncPendingEnable")) {
                    appliedEnabled = true
                    runCatching { JamesDspNative.nativeResetState(handle) }
                        .onFailure { JamesDspNative.markRuntimeFailed("resetEnable", it) }
                }
                envelope.beginFadeIn()
            }
            DspTransitionEnvelope.PendingAction.APPLY_CONFIG -> {
                if (applyLatestConfigSafely(handle, "syncPendingConfig")) {
                    runCatching { JamesDspNative.nativeResetState(handle) }
                        .onFailure { JamesDspNative.markRuntimeFailed("resetConfig", it) }
                }
                envelope.beginFadeIn()
            }
            DspTransitionEnvelope.PendingAction.NONE -> Unit
        }
    }

    private fun writeDryFrames(outBuffer: ByteBuffer, frames: Int) {
        if (encoding == C.ENCODING_PCM_FLOAT) {
            for (i in 0 until frames) {
                val g = envelope.nextGain()
                outBuffer.putFloat((floatIn[i * 2] * g).coerceIn(-1f, 1f))
                outBuffer.putFloat((floatIn[i * 2 + 1] * g).coerceIn(-1f, 1f))
            }
        } else {
            for (i in 0 until frames) {
                val g = envelope.nextGain()
                val l = (shortIn[i * 2] * g).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                val r = (shortIn[i * 2 + 1] * g).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                outBuffer.putShort(l.toShort())
                outBuffer.putShort(r.toShort())
            }
        }
    }

    private fun appendToAccum(inputBuffer: ByteBuffer, frames: Int) {
        val base = accumFrames * 2
        val samples = frames * 2
        if (encoding == C.ENCODING_PCM_FLOAT) {
            for (i in 0 until samples) {
                val v = inputBuffer.getFloat()
                floatIn[base + i] = if (v.isFinite()) v else 0f
            }
        } else {
            for (i in 0 until samples) {
                shortIn[base + i] = inputBuffer.getShort()
            }
        }
        accumFrames += frames
    }

    private fun processFullBlock(handle: Long, blockSize: Int) {
        if (!appliedEnabled) {
            // 干声淡出等待开启 DSP 或淡出后回到原声直通：直接拷贝输入，零 JNI 开销
            if (encoding == C.ENCODING_PCM_FLOAT) {
                System.arraycopy(floatIn, 0, floatOut, 0, blockSize * 2)
            } else {
                System.arraycopy(shortIn, 0, shortOut, 0, blockSize * 2)
            }
            return
        }
        val measure = (blockCounter++ and (TIMING_SAMPLE_INTERVAL - 1)) == 0
        val t0 = if (measure) System.nanoTime() else 0L
        if (encoding == C.ENCODING_PCM_FLOAT) {
            JamesDspNative.nativeProcessFloat(handle, floatIn, floatOut, blockSize)
        } else {
            JamesDspNative.nativeProcessInt16(handle, shortIn, shortOut, blockSize)
        }
        if (measure) {
            com.lin0721.linmusic.core.log.CarDiagnostics.recordDspTimingUs(
                (System.nanoTime() - t0) / 1_000L,
                sampleRateHz.toInt(),
                blockSize
            )
        }
    }

    private fun drainProcessedOutput(outBuffer: ByteBuffer) {
        val useDry = !appliedEnabled
        while (outFramesRead < outFramesAvailable) {
            val idx = outFramesRead++
            val g = envelope.nextGain()
            if (encoding == C.ENCODING_PCM_FLOAT) {
                val src = if (useDry) floatIn else floatOut
                val l = src[idx * 2]
                val r = src[idx * 2 + 1]
                outBuffer.putFloat(if (l.isFinite()) (l * g).coerceIn(-1f, 1f) else 0f)
                outBuffer.putFloat(if (r.isFinite()) (r * g).coerceIn(-1f, 1f) else 0f)
            } else {
                val src = if (useDry) shortIn else shortOut
                val l = (src[idx * 2] * g).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                val r = (src[idx * 2 + 1] * g).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                outBuffer.putShort(l.toShort())
                outBuffer.putShort(r.toShort())
            }
        }
        if (outFramesRead >= outFramesAvailable) {
            outFramesAvailable = 0
            outFramesRead = 0
        }
    }

    private fun passThroughWithRamp(inputBuffer: ByteBuffer, outBuffer: ByteBuffer, remaining: Int) {
        if (encoding == C.ENCODING_PCM_FLOAT) {
            val frames = remaining / 8
            for (i in 0 until frames) {
                val g = envelope.nextGain()
                outBuffer.putFloat(inputBuffer.getFloat() * g)
                outBuffer.putFloat(inputBuffer.getFloat() * g)
            }
        } else {
            val frames = remaining / 4
            for (i in 0 until frames) {
                val g = envelope.nextGain()
                outBuffer.putShort((inputBuffer.getShort() * g).toInt().toShort())
                outBuffer.putShort((inputBuffer.getShort() * g).toInt().toShort())
            }
        }
        if (inputBuffer.hasRemaining()) {
            outBuffer.put(inputBuffer)
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onFlush() {
        resetBuffers()
        val h = dspHandle
        if (h != 0L && JamesDspNative.isUsable) {
            runCatching { JamesDspNative.nativeResetState(h) }
                .onFailure { JamesDspNative.markRuntimeFailed("onFlush", it) }
        }
        when (envelope.pendingAction) {
            DspTransitionEnvelope.PendingAction.DISABLE_BYPASS -> appliedEnabled = false
            DspTransitionEnvelope.PendingAction.ENABLE_DSP -> appliedEnabled = targetConfig.enabled
            else -> Unit
        }
        hasOutputAnyFrame = false
        envelope.resetToUnity()
    }

    override fun onReset() {
        resetBuffers()
        releaseHandle()
        encoding = C.ENCODING_INVALID
        channelCount = 0
        appliedVersion = -1
        appliedSampleRate = 0f
        appliedEnabled = false
        hasOutputAnyFrame = false
        envelope.resetToUnity()
    }

    private fun ensureHandle(): Long {
        if (dspHandle != 0L) return dspHandle
        if (!JamesDspNative.isUsable) return 0L
        dspHandle = runCatching { JamesDspNative.nativeCreate() }
            .onFailure { JamesDspNative.markRuntimeFailed("nativeCreate", it) }
            .getOrDefault(0L)
        appliedSampleRate = 0f
        appliedVersion = -1
        return dspHandle
    }

    private fun releaseHandle() {
        val h = dspHandle
        if (h != 0L) {
            dspHandle = 0L
            runCatching { JamesDspNative.nativeDestroy(h) }
                .onFailure { JamesDspNative.markRuntimeFailed("nativeDestroy", it) }
        }
    }

    private fun syncConfigToNative(handle: Long, cfg: JamesDspConfig) {
        // 先设置防削波限幅器与后级余量，再开启各效果模块，避免切换瞬间无余量爆音
        JamesDspNative.nativeSetLimiter(handle, cfg.limiterThresholdDb, LIMITER_RELEASE_MS)
        JamesDspNative.nativeSetPostGain(handle, cfg.postGainDb)
        if (cfg.lowPowerEqOnly) {
            // 纯 15 段 EQ 节能模式：关闭高算力动态/谐波/混响模块
            JamesDspNative.nativeSetBassBoost(handle, false, 0f)
            JamesDspNative.nativeSetVacuumTube(handle, false, 0f)
            JamesDspNative.nativeSetStereoEnhancement(handle, false, 0f)
            JamesDspNative.nativeSetCrossfeed(handle, false, 0)
            JamesDspNative.nativeSetReverb(handle, false, 0)
            JamesDspNative.nativeSetCompander(handle, false, COMPANDER_TIME_CONST, COMPANDER_GRANULARITY, COMPANDER_TF_RESOLUTION, cfg.buildCompanderArray())
        } else {
            JamesDspNative.nativeSetBassBoost(handle, cfg.bassBoostDb > 0.05f, cfg.bassBoostDb)
            JamesDspNative.nativeSetVacuumTube(handle, cfg.tubeLevel > 0.5f, cfg.tubeLevel)
            JamesDspNative.nativeSetStereoEnhancement(handle, cfg.stereoWidth > 0.5f, cfg.stereoWidth)
            JamesDspNative.nativeSetCrossfeed(handle, cfg.crossfeedMode >= 0, cfg.crossfeedMode.coerceAtLeast(0))
            JamesDspNative.nativeSetReverb(handle, cfg.reverbPreset >= 0, cfg.reverbPreset.coerceAtLeast(0))
            JamesDspNative.nativeSetCompander(
                handle,
                cfg.companderEnabled,
                COMPANDER_TIME_CONST,
                COMPANDER_GRANULARITY,
                COMPANDER_TF_RESOLUTION,
                cfg.buildCompanderArray(),
            )
        }
        JamesDspNative.nativeSetMultiEqualizer(
            handle,
            cfg.eqEnabled && cfg.eqGains.any { kotlin.math.abs(it) > 0.05f },
            EQ_FILTER_FIR_MINPHASE,
            EQ_INTERP_PCHIP,
            cfg.buildMultiEqArray(),
        )
    }
}
