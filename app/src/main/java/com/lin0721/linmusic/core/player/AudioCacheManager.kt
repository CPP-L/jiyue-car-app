package com.lin0721.linmusic.core.player

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.core.preferences.SettingsPreferences
import java.io.File

private const val TAG = "AudioCacheManager"
private const val AUDIO_CACHE_DIR_NAME = "audio_cache"

@UnstableApi
object AudioCacheManager {
    const val DEFAULT_MAX_CACHE_SIZE: Long = SettingsPreferences.AUDIO_CACHE_DEFAULT_MAX_SIZE

    @Volatile
    private var cache: SimpleCache? = null

    @Volatile
    private var databaseProvider: StandaloneDatabaseProvider? = null

    @Volatile
    private var cacheInitFailedLogged = false

    private fun resolveCacheDir(context: Context): File =
        File(context.applicationContext.cacheDir, AUDIO_CACHE_DIR_NAME)

    @Synchronized
    fun getCache(
        context: Context,
        maxSize: Long = DEFAULT_MAX_CACHE_SIZE
    ): SimpleCache {
        cache?.let { return it }
        val appContext = context.applicationContext
        val cacheDir = resolveCacheDir(appContext)
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        val safeMaxSize = maxSize.coerceAtLeast(16L * 1024L * 1024L)
        val dbProvider = databaseProvider ?: StandaloneDatabaseProvider(appContext).also {
            databaseProvider = it
        }
        val evictor = LeastRecentlyUsedCacheEvictor(safeMaxSize)
        val created = SimpleCache(cacheDir, evictor, dbProvider)
        cache = created
        cacheInitFailedLogged = false
        return created
    }

    /**
     * 安全获取 SimpleCache 单例；若目录锁冲突或底层异常导致初始化失败，记录日志并返回 null，
     * 由上层无缝回退直连 HTTP 流，避免影响播放稳定性。
     */
    @Synchronized
    fun getCacheOrNull(
        context: Context,
        maxSize: Long = DEFAULT_MAX_CACHE_SIZE
    ): SimpleCache? {
        cache?.let { return it }
        return try {
            getCache(context, maxSize)
        } catch (e: Throwable) {
            if (!cacheInitFailedLogged) {
                cacheInitFailedLogged = true
                AppLogger.e(TAG, "音频磁盘缓存初始化失败，降级为直连播放", e)
            }
            null
        }
    }

    @Synchronized
    fun recreateCache(context: Context, newMaxSize: Long) {
        try {
            cache?.release()
            cache = null
            val newCache = getCache(context, newMaxSize)
            trimToSize(newCache, newMaxSize)
        } catch (e: Exception) {
            AppLogger.e(TAG, "音质切换缓存重建失败", e)
        }
    }

    // 上限下调后主动淘汰超出部分，不必等下次播放时才被 LRU 逐步驱逐
    private fun trimToSize(cache: SimpleCache, maxSize: Long) {
        if (cache.cacheSpace <= maxSize) return
        val spans = cache.keys.flatMap { key -> cache.getCachedSpans(key) }
            .sortedBy { it.lastTouchTimestamp }
        for (span in spans) {
            if (cache.cacheSpace <= maxSize) break
            runCatching { cache.removeSpan(span) }
        }
    }

    @Synchronized
    fun clearCache(context: Context) {
        try {
            cache?.release()
            cache = null
            val cacheDir = resolveCacheDir(context)
            if (cacheDir.exists()) {
                cacheDir.deleteRecursively()
            }
        } catch (e: Exception) {
            AppLogger.e(TAG, "清除音频缓存失败", e)
        }
    }

    /**
     * 判断指定 cacheKey 前段 [0, minBytes) 是否已在磁盘缓存中就绪。
     */
    fun isPrefixCached(
        context: Context,
        maxSize: Long,
        cacheKey: String,
        minBytes: Long
    ): Boolean {
        if (minBytes <= 0L) return true
        return runCatching {
            val c = getCacheOrNull(context, maxSize) ?: return false
            val totalLength = ContentMetadata.getContentLength(c.getContentMetadata(cacheKey))
            val checkLength = if (totalLength > 0L) minOf(minBytes, totalLength) else minBytes
            c.isCached(cacheKey, 0L, checkLength)
        }.getOrDefault(false)
    }

    // 在指定歌曲中找出播放缓存里已完整缓存的，返回 songId 到缓存 key 的映射；key 形如 songId/文件名
    fun findCompleteKeys(context: Context, maxSize: Long, songIds: Set<Long>): Map<Long, String> {
        if (songIds.isEmpty()) return emptyMap()
        return try {
            val cache = getCacheOrNull(context, maxSize) ?: return emptyMap()
            val result = HashMap<Long, String>()
            for (key in cache.keys) {
                val songId = key.substringBefore('/', "").toLongOrNull() ?: continue
                if (songId !in songIds || songId in result) continue
                val length = ContentMetadata.getContentLength(cache.getContentMetadata(key))
                if (length > 0 && cache.isCached(key, 0, length)) result[songId] = key
            }
            result
        } catch (e: Exception) {
            AppLogger.e(TAG, "查询已缓存歌曲失败", e)
            emptyMap()
        }
    }

    // 供储存空间页展示占用大小，直接读磁盘目录
    fun getCacheDirSize(context: Context): Long {
        val cacheDir = resolveCacheDir(context)
        return if (cacheDir.exists()) {
            cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        } else {
            0L
        }
    }
}
