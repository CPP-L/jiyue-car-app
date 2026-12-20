package com.lin0721.linmusic.desktop.data.local

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem

class LocalScanRunnerTest {

    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("melodia-scan-runner").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun touch(name: String, content: ByteArray = ByteArray(16) { it.toByte() }): File =
        File(dir, name).apply {
            parentFile.mkdirs()
            writeBytes(content)
        }

    private fun silentWav(name: String): File {
        val file = File(dir, name)
        file.parentFile.mkdirs()
        val format = AudioFormat(8000f, 16, 1, true, false)
        val frames = 8000L * 2
        AudioInputStream(ByteArrayInputStream(ByteArray((frames * 2).toInt())), format, frames).use {
            AudioSystem.write(it, AudioFileFormat.Type.WAVE, file)
        }
        return file
    }

    @Test
    fun timeoutFallsBackToFileNameOrPreviousRecord() = runBlocking {
        val release = CountDownLatch(1)
        try {
            val newFile = touch("周杰伦 - 晴天.mp3")
            val oldFile = touch("旧歌.mp3")
            val noArtistFile = touch("纯音乐.mp3")
            val prev = LocalTrack(
                path = oldFile.path,
                title = "原标题",
                artist = "原歌手",
                durationMs = 123_000L,
                size = oldFile.length(),
                lastModified = oldFile.lastModified(),
                hasCover = true,
                songId = 99L,
                matchState = LocalMatchState.MANUAL,
                quality = "lossless"
            )
            val runner = LocalScanRunner(
                refresh = { _, _ ->
                    release.await()
                    null
                },
                concurrency = 2,
                timeoutMs = 150L
            )

            val result = runner.scan(
                listOf(
                    ScanItem(newFile.path, null),
                    ScanItem(oldFile.path, prev),
                    ScanItem(noArtistFile.path, null)
                )
            )

            assertEquals(3, result.timeoutCount)
            assertEquals(3, result.tracks.size)

            val fallbackNew = result.tracks[0]
            assertEquals("晴天", fallbackNew.title)
            assertEquals("周杰伦", fallbackNew.artist)
            assertEquals(0L, fallbackNew.durationMs)
            assertEquals(false, fallbackNew.hasCover)
            assertNull(fallbackNew.quality)
            assertEquals(LocalMatchState.PENDING, fallbackNew.matchState)

            assertSame(prev, result.tracks[1])

            val fallbackNoArtist = result.tracks[2]
            assertEquals("纯音乐", fallbackNoArtist.title)
            assertEquals(UNKNOWN_ARTIST, fallbackNoArtist.artist)
            assertNull(fallbackNoArtist.quality)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun timedOutFileIsSkippedOnSubsequentRunWithSameModifiedTime() = runBlocking {
        val release = CountDownLatch(1)
        val calls = AtomicInteger(0)
        try {
            val file = touch("卡住.mp3")
            val runner = LocalScanRunner(
                refresh = { _, _ ->
                    calls.incrementAndGet()
                    release.await()
                    null
                },
                timeoutMs = 120L
            )

            val first = runner.scan(listOf(ScanItem(file.path, null)))
            val second = runner.scan(listOf(ScanItem(file.path, null)))

            assertEquals(1, first.timeoutCount)
            assertEquals(1, second.timeoutCount)
            assertEquals(1, calls.get())
        } finally {
            release.countDown()
        }
    }

    @Test
    fun successfulParseClearsTimeoutRecord() = runBlocking {
        val release = CountDownLatch(1)
        val calls = AtomicInteger(0)
        try {
            val file = touch("恢复.mp3")
            val original = file.lastModified()
            val runner = LocalScanRunner(
                refresh = { path, _ ->
                    if (calls.incrementAndGet() == 1) release.await()
                    LocalTrack(path = path, title = "t", artist = "A", quality = "mp3")
                },
                timeoutMs = 120L
            )
            val items = listOf(ScanItem(file.path, null))

            runner.scan(items)
            file.setLastModified(original + 10_000L)
            runner.scan(items)
            file.setLastModified(original)
            val third = runner.scan(items)

            assertEquals(0, third.timeoutCount)
            assertEquals(3, calls.get())
        } finally {
            release.countDown()
        }
    }

    @Test
    fun timeoutReleasesSlotSoOtherFilesContinue() = runBlocking {
        val release = CountDownLatch(1)
        try {
            val stuck = touch("stuck.mp3")
            val ok1 = touch("ok1.mp3")
            val ok2 = touch("ok2.mp3")
            val runner = LocalScanRunner(
                refresh = { path, _ ->
                    if (path == stuck.path) {
                        release.await()
                        null
                    } else {
                        LocalTrack(path = path, title = File(path).nameWithoutExtension, artist = "A", quality = "mp3")
                    }
                },
                concurrency = 1,
                timeoutMs = 150L
            )

            val result = runner.scan(listOf(ScanItem(stuck.path, null), ScanItem(ok1.path, null), ScanItem(ok2.path, null)))

            assertEquals(1, result.timeoutCount)
            assertEquals(listOf("stuck", "ok1", "ok2"), result.tracks.map { it.title })
            assertEquals(listOf(null, "mp3", "mp3"), result.tracks.map { it.quality })
        } finally {
            release.countDown()
        }
    }

    @Test
    fun preservesInputOrderRegardlessOfCompletionOrder() = runBlocking {
        val items = (0 until 6).map { i -> ScanItem(touch("track_$i.mp3").path, null) }
        val runner = LocalScanRunner(
            refresh = { path, _ ->
                val index = File(path).nameWithoutExtension.substringAfter('_').toInt()
                Thread.sleep(((6 - index) * 20).toLong())
                LocalTrack(path = path, title = "T$index", artist = "A", quality = "mp3")
            },
            concurrency = 4,
            timeoutMs = 2_000L
        )

        val result = runner.scan(items)
        assertEquals((0 until 6).map { "T$it" }, result.tracks.map { it.title })
        assertEquals(0, result.timeoutCount)
    }

    @Test
    fun exceptionAndErrorFallBackWhileMissingFileIsDropped() = runBlocking {
        val errFile = touch("错误 - 文件.mp3")
        val oomFile = touch("崩了 - 文件.mp3")
        val missingFile = File(dir, "missing.mp3")

        val runner = LocalScanRunner(
            refresh = { path, _ ->
                when (path) {
                    errFile.path -> throw IllegalStateException("bad tag")
                    oomFile.path -> throw AssertionError("fatal parser error")
                    else -> null
                }
            },
            timeoutMs = 2_000L
        )

        val result = runner.scan(
            listOf(
                ScanItem(errFile.path, null),
                ScanItem(missingFile.path, null),
                ScanItem(oomFile.path, null)
            )
        )

        assertEquals(2, result.tracks.size)
        assertEquals("文件", result.tracks[0].title)
        assertEquals("错误", result.tracks[0].artist)
        assertNull(result.tracks[0].quality)
        assertEquals("文件", result.tracks[1].title)
        assertEquals("崩了", result.tracks[1].artist)
        assertNull(result.tracks[1].quality)
    }

    @Test
    fun parallelParsingMatchesSerialParsing() = runBlocking {
        val scanner = LocalScanner { File(dir, "covers") }
        val files = (0 until 12).map { i -> silentWav("歌手$i - 曲目$i.wav") }
        val serial = files.mapNotNull { scanner.refresh(normalizePath(it.path), null) }

        val runner = LocalScanRunner(scanner::refresh, concurrency = 4, timeoutMs = 5_000L)
        val parallel = runner.scan(files.map { ScanItem(normalizePath(it.path), null) })

        assertEquals(0, parallel.timeoutCount)
        assertEquals(serial, parallel.tracks)
    }

    @Test
    fun cancellationPropagatesImmediately() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        var cancelled: CancellationException? = null
        try {
            val runner = LocalScanRunner(
                refresh = { _, _ ->
                    started.countDown()
                    release.await()
                    null
                },
                timeoutMs = 10_000L
            )
            val job = launch(Dispatchers.Default) {
                try {
                    runner.scan(listOf(ScanItem(touch("wait.mp3").path, null)))
                } catch (e: CancellationException) {
                    cancelled = e
                    throw e
                }
            }
            started.await()
            job.cancel()
            job.join()
            assertNotNull(cancelled)
        } finally {
            release.countDown()
        }
    }
}
