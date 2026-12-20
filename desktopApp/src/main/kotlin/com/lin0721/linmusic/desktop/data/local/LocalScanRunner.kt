package com.lin0721.linmusic.desktop.data.local

import com.lin0721.linmusic.core.log.AppLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

private const val TAG = "LocalScanRunner"
private const val DEFAULT_CONCURRENCY = 4
private const val DEFAULT_TIMEOUT_MS = 10_000L
private const val SLOW_LOG_MS = 3_000L

data class ScanItem(val path: String, val previous: LocalTrack?)

data class ScanResult(val tracks: List<LocalTrack>, val timeoutCount: Int)

// 并发执行阻塞式标签解析，超时即释放并发名额
class LocalScanRunner(
    private val refresh: (path: String, previous: LocalTrack?) -> LocalTrack?,
    private val concurrency: Int = DEFAULT_CONCURRENCY,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS
) {
    private val threadCounter = AtomicInteger(0)

    // 卡死的阻塞读取无法中断，只能丢弃该线程，由 cached 池补充
    private val executor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "melodia-local-scan-${threadCounter.incrementAndGet()}").apply { isDaemon = true }
    }

    // 小写路径 → 超时时的修改时间
    private val timedOutFiles = ConcurrentHashMap<String, Long>()

    suspend fun scan(
        items: List<ScanItem>,
        onCompleted: suspend (done: Int, total: Int, track: LocalTrack?) -> Unit = { _, _, _ -> }
    ): ScanResult {
        val startedAt = System.currentTimeMillis()
        val semaphore = Semaphore(concurrency)
        val callbackMutex = Mutex()
        val results = arrayOfNulls<LocalTrack>(items.size)
        var done = 0
        var timeouts = 0

        coroutineScope {
            items.forEachIndexed { index, item ->
                launch {
                    val result = semaphore.withPermit { scanOne(item) }
                    callbackMutex.withLock {
                        results[index] = result.track
                        if (result.timedOut) timeouts++
                        onCompleted(++done, items.size, result.track)
                    }
                }
            }
        }

        val tracks = results.filterNotNull()
        AppLogger.i(TAG, "扫描完成：总数=${items.size}，有效=${tracks.size}，超时=$timeouts，耗时=${System.currentTimeMillis() - startedAt}ms")
        return ScanResult(tracks, timeouts)
    }

    private suspend fun scanOne(item: ScanItem): ItemResult {
        val (path, previous) = item
        val key = path.lowercase()
        val stat = AtomicReference(FileStat(0L, 0L))
        val outcome = CompletableDeferred<Result<ItemResult>>()
        val startedAt = System.currentTimeMillis()
        // 取文件属性同样可能阻塞，和解析一起放进工作线程
        executor.execute {
            // 畸形文件可能让标签库抛 Error，runCatching 一并兜住
            outcome.complete(runCatching {
                val file = File(path)
                val current = FileStat(file.length(), file.lastModified())
                stat.set(current)
                if (timedOutFiles[key] == current.modified) {
                    ItemResult(fallbackTrack(path, previous, current), timedOut = true)
                } else {
                    ItemResult(refresh(path, previous), timedOut = false)
                }
            })
        }

        val finished = withTimeoutOrNull(timeoutMs) { outcome.await() }
        if (finished == null) {
            val known = stat.get()
            timedOutFiles[key] = known.modified
            AppLogger.w(TAG, "扫描文件超时（${timeoutMs}ms）: $path")
            return ItemResult(fallbackTrack(path, previous, known), timedOut = true)
        }
        val elapsedMs = System.currentTimeMillis() - startedAt
        if (elapsedMs >= SLOW_LOG_MS) AppLogger.w(TAG, "扫描文件耗时较长（${elapsedMs}ms）: $path")
        // 放在调用侧清除，避免超时后才返回的工作线程抹掉记录
        finished.onSuccess { if (!it.timedOut) timedOutFiles.remove(key) }
        return finished.getOrElse {
            AppLogger.w(TAG, "扫描文件失败: $path", it)
            ItemResult(fallbackTrack(path, previous, stat.get()), timedOut = false)
        }
    }

    // 音质留空，下次启动会重读
    private fun fallbackTrack(path: String, previous: LocalTrack?, stat: FileStat): LocalTrack {
        if (previous != null) return previous
        val (guessedArtist, guessedTitle) = LocalTagIo.guessFromFileName(File(path))
        return LocalTrack(
            path = path,
            title = guessedTitle,
            artist = guessedArtist ?: UNKNOWN_ARTIST,
            size = stat.size,
            lastModified = stat.modified,
            quality = null
        )
    }

    private data class FileStat(val size: Long, val modified: Long)
    private data class ItemResult(val track: LocalTrack?, val timedOut: Boolean)
}
