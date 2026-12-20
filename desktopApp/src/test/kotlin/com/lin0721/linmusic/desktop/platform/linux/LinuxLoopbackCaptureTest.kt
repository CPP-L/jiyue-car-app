package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.feature.recognition.domain.RecognitionException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class LinuxLoopbackCaptureTest {

    @Test
    fun parseDefaultSinkMonitorAppendsSuffixAndRejectsInvalid() {
        assertNull(parseDefaultSinkMonitor(null))
        assertNull(parseDefaultSinkMonitor("   \n  "))
        assertNull(parseDefaultSinkMonitor("@DEFAULT_SINK@"))
        assertNull(parseDefaultSinkMonitor("invalid sink name"))
        assertEquals(
            "alsa_output.pci.monitor",
            parseDefaultSinkMonitor("alsa_output.pci\n")
        )
        assertEquals(
            "alsa_output.pci.monitor",
            parseDefaultSinkMonitor("alsa_output.pci.monitor")
        )
    }

    @Test
    fun candidateMonitorDevicesPrioritizesDefaultMonitor() {
        assertEquals(
            listOf(DEFAULT_MONITOR_DEVICE),
            candidateMonitorDevices(null)
        )
        assertEquals(
            listOf(DEFAULT_MONITOR_DEVICE, "sink_a.monitor"),
            candidateMonitorDevices("sink_a")
        )
        assertEquals(
            listOf(DEFAULT_MONITOR_DEVICE),
            candidateMonitorDevices("@DEFAULT_MONITOR@")
        )
    }

    @Test
    fun float32LeInterleavedToMonoDownmixesAndIgnoresTrailingBytes() {
        val samples = floatArrayOf(0.5f, -0.5f, 0.25f, 0.75f, -1.0f, 0.0f)
        val buffer = ByteBuffer.allocate(samples.size * 4 + 3).order(ByteOrder.LITTLE_ENDIAN)
        for (s in samples) buffer.putFloat(s)
        buffer.put(byteArrayOf(1, 2, 3))
        val mono = float32LeInterleavedToMono(buffer.array(), buffer.position(), channels = 2)
        assertEquals(3, mono.size)
        assertEquals(0.0f, mono[0], 0.0001f)
        assertEquals(0.5f, mono[1], 0.0001f)
        assertEquals(-0.5f, mono[2], 0.0001f)

        assertEquals(0, float32LeInterleavedToMono(ByteArray(0), 0, 2).size)
        assertEquals(0, float32LeInterleavedToMono(ByteArray(16), 16, 0).size)
    }

    @Test
    fun unavailableLibraryReportsUnsupportedAndFailsGracefully() = runBlocking {
        val service = LinuxPulseLoopbackCaptureService(libraryProvider = { null })
        assertFalse(service.isSupported)
        var playbackFailed = false
        try {
            service.playbackBlocks().first()
        } catch (_: PulseLoopbackException) {
            playbackFailed = true
        }
        assertTrue(playbackFailed)

        var recognitionFailed = false
        try {
            service.createRecognitionCapture().capture().first()
        } catch (_: RecognitionException) {
            recognitionFailed = true
        }
        assertTrue(recognitionFailed)
    }
}
