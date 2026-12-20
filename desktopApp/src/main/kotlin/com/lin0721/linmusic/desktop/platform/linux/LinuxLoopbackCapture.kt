package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.core.i18n.AppI18n
import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.desktop.platform.LoopbackBlock
import com.lin0721.linmusic.desktop.platform.LoopbackCaptureService
import com.lin0721.linmusic.feature.recognition.domain.RecognitionException
import com.lin0721.linmusic.feature.recognition.domain.RecognitionFailure
import com.lin0721.linmusic.feature.recognition.engine.AudioCapture
import com.lin0721.linmusic.feature.recognition.engine.Downsampler
import com.lin0721.linmusic.feature.recognition.engine.RECOGNITION_SAMPLE_RATE
import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val TAG = "LinuxLoopback"
private const val PACTL_TIMEOUT_SECONDS = 2L

internal const val DEFAULT_MONITOR_DEVICE = "@DEFAULT_MONITOR@"
internal const val LOOPBACK_SAMPLE_RATE = 48_000
internal const val LOOPBACK_CHANNELS = 2
internal const val LOOPBACK_BLOCK_FRAMES = 960
internal const val FLOAT32_BYTES = 4

internal class PulseLoopbackException(message: String, cause: Throwable? = null) : Exception(message, cause)

// Linux 回环采集服务：经 libpulse-simple 录制默认输出设备 monitor（兼容 pipewire-pulse）
internal class LinuxPulseLoopbackCaptureService(
    private val libraryProvider: () -> LibPulseSimple? = LibPulseSimple::loadOrNull,
    private val defaultSinkReader: () -> String? = ::readDefaultSinkViaPactl
) : LoopbackCaptureService {

    override val isSupported: Boolean
        get() = libraryProvider() != null

    override fun createRecognitionCapture(): AudioCapture = AudioCapture {
        flow {
            if (!isSupported) {
                throw RecognitionException(
                    RecognitionFailure.RECORDER_UNAVAILABLE,
                    AppI18n.current.desktop.recognitionCaptureUnsupported
                )
            }
            var downsampler: Downsampler? = null
            try {
                playbackBlocks().collect { block ->
                    val converter = downsampler
                        ?: Downsampler(block.sampleRate, RECOGNITION_SAMPLE_RATE).also { downsampler = it }
                    val output = converter.process(block.samples)
                    if (output.isNotEmpty()) emit(output)
                }
            } catch (e: PulseLoopbackException) {
                throw RecognitionException(RecognitionFailure.RECORDER_UNAVAILABLE, e.message.orEmpty(), e)
            }
        }
    }

    override fun playbackBlocks(): Flow<LoopbackBlock> = flow {
        val lib = libraryProvider()
            ?: throw PulseLoopbackException(AppI18n.current.desktop.spectrumUnsupported)
        val dispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "pulse-loopback").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        try {
            emitAll(
                flow {
                    var stream: Pointer? = null
                    try {
                        val opened = openMonitorStream(lib, defaultSinkReader)
                        stream = opened.stream
                        AppLogger.d(TAG, "回环采集已启动 device=${opened.device}")
                        val blockBytes = LOOPBACK_BLOCK_FRAMES * LOOPBACK_CHANNELS * FLOAT32_BYTES
                        val buffer = Memory(blockBytes.toLong())
                        val raw = ByteArray(blockBytes)
                        val errorRef = IntByReference()
                        // pa_simple_read 阻塞且不响应取消；输出设备挂起时 monitor 无数据，线程要等下次出声才退出
                        while (currentCoroutineContext().isActive) {
                            val rc = lib.pa_simple_read(opened.stream, buffer, blockBytes.toLong(), errorRef)
                            if (rc < 0) {
                                throw PulseLoopbackException("读取回环音频失败 code=${errorRef.value}")
                            }
                            buffer.read(0L, raw, 0, blockBytes)
                            val mono = float32LeInterleavedToMono(raw, blockBytes, LOOPBACK_CHANNELS)
                            if (mono.isNotEmpty()) {
                                emit(LoopbackBlock(mono, LOOPBACK_SAMPLE_RATE))
                            }
                        }
                    } finally {
                        if (stream != null) {
                            runCatching { lib.pa_simple_free(stream) }
                        }
                    }
                }.flowOn(dispatcher)
            )
        } finally {
            dispatcher.close()
        }
    }
}

private data class OpenedPulseStream(val stream: Pointer, val device: String)

private fun openMonitorStream(
    lib: LibPulseSimple,
    defaultSinkReader: () -> String?
): OpenedPulseStream {
    val spec = PaSampleSpec(
        format = PA_SAMPLE_FLOAT32LE,
        rate = LOOPBACK_SAMPLE_RATE,
        channels = LOOPBACK_CHANNELS.toByte()
    )
    val blockBytes = LOOPBACK_BLOCK_FRAMES * LOOPBACK_CHANNELS * FLOAT32_BYTES
    val attr = PaBufferAttr(fragsize = blockBytes)
    val errorRef = IntByReference()
    var firstError: Int? = null
    // 默认 monitor 打不开时才调用 pactl 求回退设备
    val devices = sequenceOf(DEFAULT_MONITOR_DEVICE) +
        sequence { yieldAll(candidateMonitorDevices(defaultSinkReader()).drop(1)) }
    for (device in devices) {
        val stream = lib.pa_simple_new(
            server = null,
            name = "Melodia",
            dir = PA_STREAM_RECORD,
            dev = device,
            streamName = "Melodia Loopback",
            ss = spec,
            map = null,
            attr = attr,
            error = errorRef
        )
        if (stream != null) return OpenedPulseStream(stream, device)
        if (firstError == null) firstError = errorRef.value
    }
    throw PulseLoopbackException("打开回环采集流失败 firstError=$firstError lastError=${errorRef.value}")
}

private fun readDefaultSinkViaPactl(): String? = runCatching {
    val process = ProcessBuilder("pactl", "get-default-sink")
        .redirectErrorStream(true)
        .start()
    if (!process.waitFor(PACTL_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        return@runCatching null
    }
    if (process.exitValue() != 0) return@runCatching null
    process.inputStream.bufferedReader().use { it.readText() }
}.getOrNull()

// 解析 pactl get-default-sink 输出并拼接 .monitor 后缀
internal fun parseDefaultSinkMonitor(pactlOutput: String?): String? {
    val sink = pactlOutput
        ?.lineSequence()
        ?.map { it.trim() }
        ?.firstOrNull { it.isNotEmpty() }
        ?: return null
    if (sink.any { it.isWhitespace() } || sink.startsWith("@")) return null
    return if (sink.endsWith(".monitor")) sink else "$sink.monitor"
}

// 生成按优先级排列的回环设备候选列表
internal fun candidateMonitorDevices(fallbackSinkOutput: String?): List<String> {
    val fallback = parseDefaultSinkMonitor(fallbackSinkOutput)
    return if (fallback == null || fallback == DEFAULT_MONITOR_DEVICE) {
        listOf(DEFAULT_MONITOR_DEVICE)
    } else {
        listOf(DEFAULT_MONITOR_DEVICE, fallback)
    }
}

// 将交错的小端 float32 多声道字节混音为单声道 float32
internal fun float32LeInterleavedToMono(
    bytes: ByteArray,
    length: Int = bytes.size,
    channels: Int = LOOPBACK_CHANNELS
): FloatArray {
    if (length <= 0 || channels <= 0) return FloatArray(0)
    val safeLength = length.coerceAtMost(bytes.size)
    val frameBytes = channels * FLOAT32_BYTES
    val frames = safeLength / frameBytes
    if (frames <= 0) return FloatArray(0)
    val buffer = ByteBuffer.wrap(bytes, 0, frames * frameBytes).order(ByteOrder.LITTLE_ENDIAN)
    val mono = FloatArray(frames)
    for (frame in 0 until frames) {
        var sum = 0f
        for (ch in 0 until channels) {
            sum += buffer.float
        }
        mono[frame] = sum / channels
    }
    return mono
}
