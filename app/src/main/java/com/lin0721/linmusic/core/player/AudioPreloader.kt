package com.lin0721.linmusic.core.player

import android.content.Context
import android.net.Uri
import android.os.Process
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import com.lin0721.linmusic.core.log.AppLogger
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

private const val TAG = "AudioPreloader"

/**
 * 下一首静默预加载器：
 * - 在低优先级后台单线程执行，避免影响当前曲目解码/网络缓冲与主线程流畅度；
 * - 底层使用可中断的 OkHttp Call：手动切歌或取消时立即调用 Call.cancel() 打断在途 socket read，
 *   无需等待 10s readTimeout，毫秒级退出 CacheWriter 并释放 SimpleCache span 写锁；
 * - 复用 AudioCacheManager 唯一 SimpleCache 单例及 streamCacheKey，确保 ExoPlayer 切歌直接命中磁盘缓存；
 * - 仅预取前段约 1.5MB（1–2MB 区间）。
 */
@UnstableApi
class AudioPreloader(
    context: Context,
    private val okHttpClient: OkHttpClient = defaultOkHttpClient()
) {
    companion object {
        const val PRELOAD_BYTES: Long = 1_536L * 1024L // 1.5 MB
        private const val CONNECT_TIMEOUT_MS = 8_000L
        private const val READ_TIMEOUT_MS = 10_000L

        internal fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
    }

    private val appContext = context.applicationContext

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread({
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
            runnable.run()
        }, "melodia-audio-preloader").apply { isDaemon = true }
    }

    private val generation = AtomicLong(0L)
    private val activeCall = AtomicReference<Call?>(null)

    @Volatile
    private var activeFuture: Future<*>? = null

    @Volatile
    private var activeWriter: CacheWriter? = null

    @Volatile
    private var activeSongId: Long = -1L

    fun preload(
        songId: Long,
        url: String,
        maxCacheSize: Long,
        bytesToPreload: Long = PRELOAD_BYTES
    ) {
        if (url.isBlank()) return
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return
        val cacheKey = streamCacheKey(songId, url) ?: return

        if (activeSongId == songId && activeFuture?.isDone == false) return
        cancel()

        val taskGen = generation.incrementAndGet()
        activeSongId = songId
        activeFuture = executor.submit {
            if (generation.get() != taskGen) return@submit
            try {
                if (AudioCacheManager.isPrefixCached(appContext, maxCacheSize, cacheKey, bytesToPreload)) {
                    AppLogger.d(TAG, "下一首前段已命中缓存，跳过预取 songId=$songId key=$cacheKey")
                    return@submit
                }
                val cache = AudioCacheManager.getCacheOrNull(appContext, maxCacheSize) ?: return@submit
                if (generation.get() != taskGen) return@submit

                val upstreamFactory = DataSource.Factory {
                    CancelableOkHttpDataSource(
                        client = okHttpClient,
                        activeCallRef = activeCall,
                        isCancelled = { generation.get() != taskGen }
                    )
                }
                val dataSource = CacheDataSource.Factory()
                    .setCache(cache)
                    .setUpstreamDataSourceFactory(upstreamFactory)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                    .createDataSource()
                val dataSpec = DataSpec.Builder()
                    .setUri(uri)
                    .setPosition(0L)
                    .setLength(bytesToPreload)
                    .setKey(cacheKey)
                    .build()
                val writer = CacheWriter(dataSource, dataSpec, null, null)
                activeWriter = writer
                if (generation.get() != taskGen) {
                    writer.cancel()
                    return@submit
                }
                AppLogger.d(TAG, "开始静默预取下一首前段 songId=$songId bytes=$bytesToPreload key=$cacheKey")
                writer.cache()
                if (generation.get() == taskGen) {
                    AppLogger.d(TAG, "完成静默预取下一首前段 songId=$songId key=$cacheKey")
                }
            } catch (e: Throwable) {
                if (generation.get() == taskGen && e !is InterruptedException && e !is InterruptedIOException) {
                    AppLogger.w(TAG, "静默预取下一首失败 songId=$songId: ${e.message}")
                }
            } finally {
                if (generation.get() == taskGen) {
                    activeCall.getAndSet(null)?.cancel()
                    activeWriter = null
                    activeSongId = -1L
                }
            }
        }
    }

    fun cancel() {
        generation.incrementAndGet()
        activeSongId = -1L
        runCatching { activeWriter?.cancel() }
        activeWriter = null
        // 关键：直接取消底层 OkHttp Call，立刻打断阻塞中的 socket/TLS read 并释放 SimpleCache 写锁
        runCatching { activeCall.getAndSet(null)?.cancel() }
        runCatching { activeFuture?.cancel(true) }
        activeFuture = null
    }

    fun release() {
        cancel()
        executor.shutdownNow()
    }
}

/**
 * 极简可中断 OkHttp DataSource，专供 AudioPreloader 配合 CacheWriter 使用：
 * - 完整透传 Range 请求头与响应头（含 Content-Range/Content-Length），保证 SimpleCache 记录准确总长度；
 * - 注册当前在途 Call 到外部 AtomicReference，并在发起前/返回后双检取消标记，消除并发取消竞态。
 */
@UnstableApi
internal class CancelableOkHttpDataSource(
    private val client: OkHttpClient,
    private val activeCallRef: AtomicReference<Call?>,
    private val isCancelled: () -> Boolean
) : DataSource {
    private var currentCall: Call? = null
    private var response: Response? = null
    private var responseStream: InputStream? = null
    private var currentUri: Uri? = null
    private var responseHeaders: Map<String, List<String>> = emptyMap()
    private var bytesRemaining: Long = C.LENGTH_UNSET.toLong()

    override fun addTransferListener(transferListener: TransferListener) = Unit

    override fun open(dataSpec: DataSpec): Long {
        currentUri = dataSpec.uri
        return openUrl(
            url = dataSpec.uri.toString(),
            position = dataSpec.position,
            length = dataSpec.length,
            httpHeaders = dataSpec.httpRequestHeaders,
            dataSpecForError = dataSpec
        )
    }

    internal fun openUrl(
        url: String,
        position: Long,
        length: Long,
        httpHeaders: Map<String, String> = emptyMap(),
        dataSpecForError: DataSpec? = null
    ): Long {
        if (isCancelled()) throw InterruptedIOException("preload cancelled before open")
        val reqBuilder = Request.Builder().url(url)
        val rangeHeader = buildRangeHeader(position, length)
        if (rangeHeader != null) {
            reqBuilder.header("Range", rangeHeader)
        }
        httpHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }

        val call = client.newCall(reqBuilder.build())
        currentCall = call
        activeCallRef.set(call)
        if (isCancelled()) {
            activeCallRef.compareAndSet(call, null)
            call.cancel()
            throw InterruptedIOException("preload cancelled before execute")
        }

        val resp = try {
            call.execute()
        } catch (e: IOException) {
            close()
            if (isCancelled()) throw InterruptedIOException("preload cancelled during execute")
            throw e
        }
        response = resp
        responseHeaders = resp.headers.toMultimap()
        val code = resp.code
        if (code !in 200..299) {
            val body = runCatching { resp.body?.bytes() }.getOrNull() ?: ByteArray(0)
            close()
            if (dataSpecForError != null) {
                throw HttpDataSource.InvalidResponseCodeException(
                    code,
                    resp.message,
                    null,
                    responseHeaders,
                    dataSpecForError,
                    body
                )
            }
            throw IOException("HTTP $code ${resp.message}")
        }
        val body = resp.body ?: run {
            close()
            throw IOException("empty response body")
        }
        responseStream = body.byteStream()
        val contentLength = body.contentLength()
        bytesRemaining = when {
            length != C.LENGTH_UNSET.toLong() && contentLength >= 0L -> minOf(length, contentLength)
            contentLength >= 0L -> contentLength
            else -> C.LENGTH_UNSET.toLong()
        }
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (isCancelled()) {
            activeCallRef.getAndSet(null)?.cancel()
            throw InterruptedIOException("preload cancelled during read")
        }
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val stream = responseStream ?: return C.RESULT_END_OF_INPUT
        val toRead = if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            minOf(length.toLong(), bytesRemaining).toInt()
        } else {
            length
        }
        val read = try {
            stream.read(buffer, offset, toRead)
        } catch (e: IOException) {
            if (isCancelled()) throw InterruptedIOException("preload cancelled during stream read")
            throw e
        }
        if (read == -1) return C.RESULT_END_OF_INPUT
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            bytesRemaining -= read.toLong()
        }
        return read
    }

    override fun getUri(): Uri? = response?.request?.url?.toString()?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: currentUri

    override fun getResponseHeaders(): Map<String, List<String>> = responseHeaders

    override fun close() {
        runCatching { responseStream?.close() }
        responseStream = null
        runCatching { response?.close() }
        response = null
        currentCall?.let { call ->
            activeCallRef.compareAndSet(call, null)
            if (isCancelled()) runCatching { call.cancel() }
        }
        currentCall = null
        responseHeaders = emptyMap()
        bytesRemaining = C.LENGTH_UNSET.toLong()
    }
}

internal fun buildRangeHeader(position: Long, length: Long): String? {
    if (position == 0L && length == C.LENGTH_UNSET.toLong()) return null
    val start = position.coerceAtLeast(0L)
    return if (length != C.LENGTH_UNSET.toLong() && length > 0L) {
        "bytes=$start-${start + length - 1L}"
    } else {
        "bytes=$start-"
    }
}
