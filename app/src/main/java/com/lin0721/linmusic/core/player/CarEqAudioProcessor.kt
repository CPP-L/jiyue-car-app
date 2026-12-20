package com.lin0721.linmusic.core.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 轻量化 RBJ 二阶 Biquad 滤波器系数（Direct Form II Transposed）。
 */
internal data class BiquadCoeffs(
    val b0: Float = 1f,
    val b1: Float = 0f,
    val b2: Float = 0f,
    val a1: Float = 0f,
    val a2: Float = 0f
) {
    companion object {
        val IDENTITY = BiquadCoeffs()

        fun lowShelf(sampleRate: Float, freqHz: Float, gainDb: Float, slope: Float = 0.9f): BiquadCoeffs {
            if (abs(gainDb) < 0.01f || sampleRate <= 0f) return IDENTITY
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * freqHz.coerceIn(20f, sampleRate * 0.45f) / sampleRate
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 / 2.0 * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

            val b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)
            val b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
            val b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)
            val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
            val a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
            val a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha

            return BiquadCoeffs(
                b0 = (b0 / a0).toFloat(),
                b1 = (b1 / a0).toFloat(),
                b2 = (b2 / a0).toFloat(),
                a1 = (a1 / a0).toFloat(),
                a2 = (a2 / a0).toFloat()
            )
        }

        fun highShelf(sampleRate: Float, freqHz: Float, gainDb: Float, slope: Float = 0.9f): BiquadCoeffs {
            if (abs(gainDb) < 0.01f || sampleRate <= 0f) return IDENTITY
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * freqHz.coerceIn(20f, sampleRate * 0.45f) / sampleRate
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 / 2.0 * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

            val b0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)
            val b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)
            val b2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)
            val a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
            val a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0)
            val a2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha

            return BiquadCoeffs(
                b0 = (b0 / a0).toFloat(),
                b1 = (b1 / a0).toFloat(),
                b2 = (b2 / a0).toFloat(),
                a1 = (a1 / a0).toFloat(),
                a2 = (a2 / a0).toFloat()
            )
        }

        fun peaking(sampleRate: Float, freqHz: Float, gainDb: Float, q: Float = 1.0f): BiquadCoeffs {
            if (abs(gainDb) < 0.01f || sampleRate <= 0f) return IDENTITY
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * freqHz.coerceIn(20f, sampleRate * 0.45f) / sampleRate
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 / (2.0 * q)

            val b0 = 1.0 + alpha * a
            val b1 = -2.0 * cosW0
            val b2 = 1.0 - alpha * a
            val a0 = 1.0 + alpha / a
            val a1 = -2.0 * cosW0
            val a2 = 1.0 - alpha / a

            return BiquadCoeffs(
                b0 = (b0 / a0).toFloat(),
                b1 = (b1 / a0).toFloat(),
                b2 = (b2 / a0).toFloat(),
                a1 = (a1 / a0).toFloat(),
                a2 = (a2 / a0).toFloat()
            )
        }
    }
}

/**
 * 纯进程内 4 段 Biquad 软 EQ + 轻柔响度限幅器（用于替代极越 SA8295P 上严重卡顿的系统 DynamicsProcessing）：
 * - 不挂载 Android AudioEffect，不走 AudioFlinger 混音器线程，无 Binder IPC，零额外缓冲延迟；
 * - 原声直通且响度均衡关闭时直接透传字节流（zero processing）；
 * - 支持 PCM_16BIT 与 PCM_FLOAT，内置每采样平滑过渡与软限幅（tanh），切换无爆音、无卡顿。
 */
@UnstableApi
class CarEqAudioProcessor : BaseAudioProcessor() {

    @Volatile
    private var targetConfig: CarAudioEffectConfig = CarAudioEffectConfig.DEFAULT

    @Volatile
    private var configVersion: Int = 0

    private var appliedVersion: Int = -1
    private var sampleRateHz: Float = 48_000f
    private var channelCount: Int = 2
    private var encoding: Int = C.ENCODING_INVALID

    private var inputGainLinear: Float = 1f
    private var targetInputGainLinear: Float = 1f
    private var loudnessActive: Boolean = false
    private var isIdentityPreset: Boolean = true
    private var wetMix: Float = 0f
    private var targetWetMix: Float = 0f

    // 4 段：LowShelf 110Hz / Peaking 950Hz / Peaking 3.4kHz / HighShelf 9.5kHz
    private val bandCoeffs = Array(4) { BiquadCoeffs.IDENTITY }
    private var stateZ1 = FloatArray(4 * 8)
    private var stateZ2 = FloatArray(4 * 8)

    fun applyConfig(config: CarAudioEffectConfig) {
        if (config != targetConfig) {
            targetConfig = config
            configVersion++
        }
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) {
            return AudioFormat.NOT_SET
        }
        val ch = inputAudioFormat.channelCount
        if (ch <= 0 || ch > 8) {
            return AudioFormat.NOT_SET
        }
        sampleRateHz = inputAudioFormat.sampleRate.toFloat().coerceAtLeast(8_000f)
        channelCount = ch
        encoding = enc
        ensureFilterStateSize(ch)
        recomputeCoefficients(targetConfig)
        appliedVersion = configVersion
        return inputAudioFormat
    }

    override fun isActive(): Boolean =
        encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        // 参数变化时仅在解码线程内更新系数，不 flush、不重建输出流
        if (appliedVersion != configVersion) {
            recomputeCoefficients(targetConfig)
            appliedVersion = configVersion
        }

        val outBuffer = replaceOutputBuffer(remaining)

        // 纯直通且淡出完成时整块拷贝，零浮点运算开销
        if (isIdentityPreset && !loudnessActive && wetMix <= 0.0005f && abs(inputGainLinear - 1f) <= 0.0005f) {
            outBuffer.put(inputBuffer)
            outBuffer.flip()
            return
        }

        val rampStep = 1f / (sampleRateHz * 0.012f).coerceAtLeast(64f)
        val chCount = channelCount

        if (encoding == C.ENCODING_PCM_FLOAT) {
            val frames = remaining / (4 * chCount)
            for (f in 0 until frames) {
                stepSmoothing(rampStep)
                for (ch in 0 until chCount) {
                    val dry = inputBuffer.getFloat()
                    val wet = processSample(dry, ch)
                    val out = (dry + (wet - dry) * wetMix).coerceIn(-1f, 1f)
                    outBuffer.putFloat(out)
                }
            }
        } else {
            val frames = remaining / (2 * chCount)
            for (f in 0 until frames) {
                stepSmoothing(rampStep)
                for (ch in 0 until chCount) {
                    val dry = inputBuffer.getShort() / 32768f
                    val wet = processSample(dry, ch)
                    val out = (dry + (wet - dry) * wetMix).coerceIn(-1f, 1f)
                    outBuffer.putShort((out * 32767f).toInt().coerceIn(-32768, 32767).toShort())
                }
            }
        }

        inputBuffer.position(inputBuffer.limit())
        outBuffer.flip()
    }

    override fun onFlush() {
        stateZ1.fill(0f)
        stateZ2.fill(0f)
    }

    override fun onReset() {
        stateZ1.fill(0f)
        stateZ2.fill(0f)
        encoding = C.ENCODING_INVALID
        wetMix = 0f
        inputGainLinear = 1f
        appliedVersion = -1
    }

    private fun ensureFilterStateSize(channels: Int) {
        val needed = 4 * max(channels, 2)
        if (stateZ1.size < needed) {
            stateZ1 = FloatArray(needed)
            stateZ2 = FloatArray(needed)
        }
    }

    private fun stepSmoothing(step: Float) {
        val mixDiff = targetWetMix - wetMix
        wetMix = if (abs(mixDiff) <= step) targetWetMix else wetMix + (if (mixDiff > 0f) step else -step)
        val gainDiff = targetInputGainLinear - inputGainLinear
        inputGainLinear = if (abs(gainDiff) <= step) targetInputGainLinear else inputGainLinear + (if (gainDiff > 0f) step else -step)
    }

    private fun processSample(dry: Float, channel: Int): Float {
        var x = dry * inputGainLinear
        val chBase = channel * 4
        for (band in 0 until 4) {
            val c = bandCoeffs[band]
            val idx = chBase + band
            val z1 = stateZ1[idx]
            val z2 = stateZ2[idx]
            val y = c.b0 * x + z1
            stateZ1[idx] = c.b1 * x - c.a1 * y + z2
            stateZ2[idx] = c.b2 * x - c.a2 * y
            x = y
        }
        return if (loudnessActive) {
            // 轻量软膝限幅抬升响度且杜绝硬削波
            softLimit(x * 1.38f)
        } else {
            softLimit(x)
        }
    }

    private fun recomputeCoefficients(config: CarAudioEffectConfig) {
        isIdentityPreset = config.preset == CarAudioPreset.ORIGINAL
        loudnessActive = config.loudnessEnabled
        targetWetMix = if (config.isBypass) 0f else 1f
        val gainDb = CarAudioEffectConfig.inputGainDbFor(config)
        targetInputGainLinear = 10.0.pow(gainDb / 20.0).toFloat()

        val (gLow, gMid, gPresence, gHigh) = when (config.preset) {
            CarAudioPreset.ORIGINAL -> floatArrayOf(0f, 0f, 0f, 0f)
            CarAudioPreset.BASS_BOOST -> floatArrayOf(4.2f, -0.4f, 0.5f, 1.2f)
            CarAudioPreset.CLEAR_VOCAL -> floatArrayOf(-1.2f, 2.2f, 3.0f, 0.8f)
            CarAudioPreset.WIDE_STAGE -> floatArrayOf(2.4f, -0.8f, 1.6f, 3.4f)
        }
        bandCoeffs[0] = BiquadCoeffs.lowShelf(sampleRateHz, 110f, gLow)
        bandCoeffs[1] = BiquadCoeffs.peaking(sampleRateHz, 950f, gMid, q = 1.0f)
        bandCoeffs[2] = BiquadCoeffs.peaking(sampleRateHz, 3400f, gPresence, q = 1.1f)
        bandCoeffs[3] = BiquadCoeffs.highShelf(sampleRateHz, 9500f, gHigh)
    }

    private fun softLimit(x: Float): Float {
        if (x in -0.85f..0.85f) return x
        return tanh(x.toDouble()).toFloat()
    }
}
