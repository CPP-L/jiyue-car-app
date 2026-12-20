package com.lin0721.linmusic.core.platform.repository

import com.lin0721.linmusic.core.kugou.runCatchingCancellable
import com.lin0721.linmusic.core.platform.ArtistId
import com.lin0721.linmusic.core.source.MusicPlatform
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ArtistAvatarKey(
    val id: Long,
    val entityId: String? = null
) {
    fun toArtistId(): ArtistId? {
        val rawEntityId = entityId?.trim()?.takeIf { it.isNotEmpty() }
        if (rawEntityId != null) {
            val parsed = ArtistId.parseOrNull(rawEntityId) ?: return null
            if (parsed.platform == MusicPlatform.NETEASE && (parsed.neteaseIdOrNull() ?: 0L) <= 0L) {
                return null
            }
            return parsed
        }
        return if (id > 0L) ArtistId.netease(id) else null
    }

    fun stableKey(): String = toArtistId()?.canonical ?: id.toString()
}

// 歌手头像解析与内存缓存器：跨平台并发补全缺失头像，按 LRU 上限淘汰
class ArtistAvatarResolver(
    private val platformArtistRepository: PlatformArtistRepository,
    private val maxCacheEntries: Int = 500
) {
    private val cacheMutex = Mutex()
    private val cache = LinkedHashMap<String, String>()

    suspend fun resolveAvatars(keys: List<ArtistAvatarKey>): Map<String, String> {
        if (keys.isEmpty()) return emptyMap()
        val targets = LinkedHashMap<String, ArtistId>(keys.size)
        for (key in keys) {
            val artistId = key.toArtistId() ?: continue
            val canonical = artistId.canonical
            if (!targets.containsKey(canonical)) {
                targets[canonical] = artistId
            }
        }
        if (targets.isEmpty()) return emptyMap()

        val resolved = LinkedHashMap<String, String>(targets.size)
        val missing = ArrayList<Pair<String, ArtistId>>()
        cacheMutex.withLock {
            for ((canonicalKey, artistId) in targets) {
                val cached = cache.remove(canonicalKey)
                if (cached != null) {
                    // 命中时移到末尾，配合尾部淘汰实现 LRU
                    cache[canonicalKey] = cached
                    resolved[canonicalKey] = cached
                } else {
                    missing.add(canonicalKey to artistId)
                }
            }
        }
        if (missing.isEmpty()) return resolved

        val fetched = coroutineScope {
            missing.map { (canonicalKey, artistId) ->
                async {
                    val avatar = runCatchingCancellable {
                        platformArtistRepository.getArtistDetail(artistId)
                            .firstOrNull()
                            ?.getOrNull()
                            ?.let { detail ->
                                detail.avatarUrl.ifBlank { detail.coverUrl }.takeIf { it.isNotBlank() }
                            }
                    }.getOrNull()
                    canonicalKey to avatar
                }
            }.awaitAll()
        }

        val freshEntries = LinkedHashMap<String, String>()
        for ((canonicalKey, avatar) in fetched) {
            if (!avatar.isNullOrBlank()) {
                freshEntries[canonicalKey] = avatar
                resolved[canonicalKey] = avatar
            }
        }

        if (freshEntries.isNotEmpty() && maxCacheEntries > 0) {
            cacheMutex.withLock {
                for ((canonicalKey, avatar) in freshEntries) {
                    cache.remove(canonicalKey)
                    cache[canonicalKey] = avatar
                }
                while (cache.size > maxCacheEntries) {
                    val oldestKey = cache.entries.firstOrNull()?.key ?: break
                    cache.remove(oldestKey)
                }
            }
        }
        return resolved
    }
}
