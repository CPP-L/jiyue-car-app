package com.lin0721.linmusic.core.player

import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class PlaybackRecoveryPolicyTest {

    // 纯 JVM 单测下 android.net.Uri.parse 默认返回 null，这里仅在测试中构造占位的 DataSpec 实例
    private fun httpException(code: Int): HttpDataSource.InvalidResponseCodeException {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val field = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = field.get(null)
        val allocate = unsafeClass.getMethod("allocateInstance", Class::class.java)
        val spec = allocate.invoke(unsafe, DataSpec::class.java) as DataSpec
        return HttpDataSource.InvalidResponseCodeException(
            code,
            "HTTP $code",
            IOException("bad status"),
            emptyMap(),
            spec,
            ByteArray(0)
        )
    }

    @Test
    fun `提取 HTTP 403 与 410 状态码并判定为外链过期`() {
        val err403 = PlaybackException(
            "forbidden",
            httpException(403),
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        )
        val err410 = PlaybackException(
            "gone",
            httpException(410),
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        )

        assertEquals(403, extractHttpResponseCode(err403))
        assertTrue(isExpiredUrlError(err403.errorCode, extractHttpResponseCode(err403)))
        assertFalse(isNetworkErrorForRecovery(err403.errorCode, extractHttpResponseCode(err403)))

        assertEquals(410, extractHttpResponseCode(err410))
        assertTrue(isExpiredUrlError(err410.errorCode, extractHttpResponseCode(err410)))
        assertFalse(isNetworkErrorForRecovery(err410.errorCode, extractHttpResponseCode(err410)))
    }

    @Test
    fun `HTTP 404 或 500 不误判为外链过期`() {
        assertFalse(isExpiredUrlError(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 404))
        assertFalse(isExpiredUrlError(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 500))
        assertNull(extractHttpResponseCode(IOException("plain io")))
    }

    @Test
    fun `网络断开与超时判定为可恢复网络错误`() {
        assertTrue(isNetworkErrorForRecovery(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, null))
        assertTrue(isNetworkErrorForRecovery(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, null))
        assertTrue(isNetworkErrorForRecovery(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, null))
        assertFalse(isNetworkErrorForRecovery(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, null))
    }

    @Test
    fun `断网恢复自动续播严格受 PlayPermit 与状态门控`() {
        assertTrue(
            shouldAutoResumeOnNetworkRecovery(
                hasPendingError = true,
                pendingSongId = 1001L,
                currentSongId = 1001L,
                pendingIndex = 2,
                currentIndex = 2,
                isCurrentlyPlaying = false,
                canAutoResumeByPermit = true
            )
        )
        // 未持有 PlayPermit 时严禁自动续播
        assertFalse(
            shouldAutoResumeOnNetworkRecovery(
                hasPendingError = true,
                pendingSongId = 1001L,
                currentSongId = 1001L,
                pendingIndex = 2,
                currentIndex = 2,
                isCurrentlyPlaying = false,
                canAutoResumeByPermit = false
            )
        )
        // 用户已切歌或已在播放时禁止自动续播
        assertFalse(
            shouldAutoResumeOnNetworkRecovery(
                hasPendingError = true,
                pendingSongId = 1001L,
                currentSongId = 2002L,
                pendingIndex = 2,
                currentIndex = 3,
                isCurrentlyPlaying = false,
                canAutoResumeByPermit = true
            )
        )
        assertFalse(
            shouldAutoResumeOnNetworkRecovery(
                hasPendingError = true,
                pendingSongId = 1001L,
                currentSongId = 1001L,
                pendingIndex = 2,
                currentIndex = 2,
                isCurrentlyPlaying = true,
                canAutoResumeByPermit = true
            )
        )
        assertFalse(
            shouldAutoResumeOnNetworkRecovery(
                hasPendingError = false,
                pendingSongId = 1001L,
                currentSongId = 1001L,
                pendingIndex = 2,
                currentIndex = 2,
                isCurrentlyPlaying = false,
                canAutoResumeByPermit = true
            )
        )
    }

    @Test
    fun `错误态控制器返回 0ms 时回退到真实播放进度而非回到开头`() {
        assertEquals(95_420L, resolveRecoveryPositionMs(controllerPositionMs = 0L, trackedPositionMs = 95_420L))
        assertEquals(95_420L, resolveRecoveryPositionMs(controllerPositionMs = null, trackedPositionMs = 95_420L))
        assertEquals(123_000L, resolveRecoveryPositionMs(controllerPositionMs = 123_000L, trackedPositionMs = 95_420L))
        assertEquals(0L, resolveRecoveryPositionMs(controllerPositionMs = -5L, trackedPositionMs = -1L))
    }

    @Test
    fun `Range 请求头生成准确且覆盖前 1_5MB 场景`() {
        assertEquals("bytes=0-1572863", buildRangeHeader(0L, AudioPreloader.PRELOAD_BYTES))
        assertEquals("bytes=1024-2047", buildRangeHeader(1024L, 1024L))
        assertEquals("bytes=2048-", buildRangeHeader(2048L, -1L))
        assertNull(buildRangeHeader(0L, -1L))
    }

    @Test
    fun `取消预取可立刻打断阻塞中的 OkHttp Call 而不等待 10s readTimeout`() {
        val server = MockWebServer()
        // 响应头延迟 10s 模拟弱网阻塞
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeadersDelay(10, TimeUnit.SECONDS)
                .setHeader("Content-Range", "bytes 0-1572863/10000000")
                .setBody("x")
        )
        server.start()
        try {
            val client = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
            val activeCallRef = AtomicReference<Call?>()
            val cancelled = AtomicBoolean(false)
            val started = CountDownLatch(1)
            val finished = CountDownLatch(1)
            val threwCancel = AtomicBoolean(false)

            val urlStr = server.url("/track.flac").toString()
            val dataSource = CancelableOkHttpDataSource(client, activeCallRef) { cancelled.get() }
            val thread = Thread {
                try {
                    started.countDown()
                    dataSource.openUrl(urlStr, position = 0L, length = AudioPreloader.PRELOAD_BYTES)
                } catch (_: InterruptedIOException) {
                    threwCancel.set(true)
                } catch (_: IOException) {
                    if (cancelled.get()) threwCancel.set(true)
                } finally {
                    dataSource.close()
                    finished.countDown()
                }
            }
            val startNs = System.nanoTime()
            thread.start()
            assertTrue(started.await(1, TimeUnit.SECONDS))
            // 等待 Call 真正进入阻塞
            var waited = 0
            while (activeCallRef.get() == null && waited < 50) {
                Thread.sleep(10)
                waited++
            }
            cancelled.set(true)
            activeCallRef.getAndSet(null)?.cancel()
            assertTrue("取消后应在 2s 内立即结束", finished.await(2, TimeUnit.SECONDS))
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)
            assertTrue("实际耗时 ${elapsedMs}ms 应远低于 10s readTimeout", elapsedMs < 2_500L)
            assertTrue("取消应触发 InterruptedIO/IO 终止", threwCancel.get())
        } finally {
            server.shutdown()
        }
    }
}
