package com.lin0721.linmusic.desktop.platform.linux

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.ptr.IntByReference

internal const val PA_STREAM_RECORD = 2
internal const val PA_SAMPLE_FLOAT32LE = 5

@Structure.FieldOrder("format", "rate", "channels")
internal class PaSampleSpec(
    @JvmField var format: Int = PA_SAMPLE_FLOAT32LE,
    @JvmField var rate: Int = LOOPBACK_SAMPLE_RATE,
    @JvmField var channels: Byte = LOOPBACK_CHANNELS.toByte()
) : Structure()

@Structure.FieldOrder("maxlength", "tlength", "prebuf", "minreq", "fragsize")
internal class PaBufferAttr(
    @JvmField var maxlength: Int = -1,
    @JvmField var tlength: Int = -1,
    @JvmField var prebuf: Int = -1,
    @JvmField var minreq: Int = -1,
    @JvmField var fragsize: Int = -1
) : Structure()

@Suppress("FunctionName")
internal interface LibPulseSimple : Library {
    fun pa_simple_new(
        server: String?,
        name: String,
        dir: Int,
        dev: String?,
        streamName: String,
        ss: PaSampleSpec,
        map: Pointer?,
        attr: PaBufferAttr?,
        error: IntByReference?
    ): Pointer?

    fun pa_simple_read(
        s: Pointer,
        data: Pointer,
        bytes: Long,
        error: IntByReference?
    ): Int

    fun pa_simple_free(s: Pointer)

    companion object {
        private val cached: LibPulseSimple? by lazy {
            runCatching { Native.load("pulse-simple", LibPulseSimple::class.java) }.getOrNull()
        }

        fun loadOrNull(): LibPulseSimple? = cached
    }
}
