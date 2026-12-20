package com.lin0721.linmusic.core.platform.repository

import com.lin0721.linmusic.core.platform.ArtistId
import com.lin0721.linmusic.core.platform.UnifiedArtist
import com.lin0721.linmusic.core.platform.UnifiedTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtistAvatarResolverTest {

    private class FakePlatformArtistRepository(
        private val handler: suspend (ArtistId) -> Result<UnifiedArtistDetail>
    ) : PlatformArtistRepository {
        val requestedIds = mutableListOf<ArtistId>()

        override fun getArtistDetail(artistId: ArtistId): Flow<Result<UnifiedArtistDetail>> = flow {
            requestedIds.add(artistId)
            emit(handler(artistId))
        }

        override fun getArtistTopSongs(artistId: ArtistId): Flow<Result<List<UnifiedTrack>>> =
            flowOf(Result.success(emptyList()))

        override fun getArtistAllSongs(
            artistId: ArtistId,
            offset: Int,
            limit: Int,
            order: String
        ): Flow<Result<UnifiedArtistSongsPage>> =
            flowOf(Result.success(UnifiedArtistSongsPage(emptyList(), false)))

        override fun getArtistAlbums(
            artistId: ArtistId,
            offset: Int,
            limit: Int,
            order: String
        ): Flow<Result<UnifiedArtistAlbumsPage>> =
            flowOf(Result.success(UnifiedArtistAlbumsPage(emptyList(), false)))

        override fun subscribeArtist(artistId: ArtistId, subscribe: Boolean): Flow<Result<Unit>> =
            flowOf(Result.success(Unit))

        override fun checkArtistFollowed(artistId: ArtistId): Flow<Result<Boolean>> =
            flowOf(Result.success(false))

        override fun getArtistFansCount(artistId: ArtistId): Flow<Result<Long>> =
            flowOf(Result.success(0L))

        override fun getSimilarArtists(artistId: ArtistId): Flow<Result<List<UnifiedArtist>>> =
            flowOf(Result.success(emptyList()))
    }

    @Test
    fun resolveAvatars_concurrentNeteaseAndKugou_resolvesAndDeduplicates() = runTest {
        val neteaseStarted = CompletableDeferred<Unit>()
        val kugouStarted = CompletableDeferred<Unit>()
        val releaseBoth = CompletableDeferred<Unit>()

        val repo = FakePlatformArtistRepository { artistId ->
            when (artistId.canonical) {
                "netease:101" -> {
                    neteaseStarted.complete(Unit)
                    releaseBoth.await()
                    Result.success(UnifiedArtistDetail(id = artistId, name = "周杰伦", avatarUrl = "https://img/101.jpg"))
                }
                "kugou:kg_202" -> {
                    kugouStarted.complete(Unit)
                    releaseBoth.await()
                    Result.success(UnifiedArtistDetail(id = artistId, name = "林俊杰", avatarUrl = "https://img/202.jpg"))
                }
                else -> Result.failure(IllegalArgumentException("unexpected $artistId"))
            }
        }
        val resolver = ArtistAvatarResolver(repo)

        val deferred = async {
            resolver.resolveAvatars(
                listOf(
                    ArtistAvatarKey(id = 101L),
                    ArtistAvatarKey(id = 0L, entityId = "kugou:kg_202"),
                    ArtistAvatarKey(id = 101L, entityId = "netease:101")
                )
            )
        }
        // 两个平台请求必须同时处于飞行中，证明确实并发而非串行
        neteaseStarted.await()
        kugouStarted.await()
        releaseBoth.complete(Unit)

        val result = deferred.await()
        assertEquals(
            mapOf(
                "netease:101" to "https://img/101.jpg",
                "kugou:kg_202" to "https://img/202.jpg"
            ),
            result
        )
        assertEquals(2, repo.requestedIds.size)
    }

    @Test
    fun resolveAvatars_hitsMemoryCache_doesNotRefetch() = runTest {
        val repo = FakePlatformArtistRepository { artistId ->
            Result.success(UnifiedArtistDetail(id = artistId, name = "歌手", avatarUrl = "https://img/${artistId.rawId}.jpg"))
        }
        val resolver = ArtistAvatarResolver(repo)

        val keys = listOf(
            ArtistAvatarKey(id = 6452L),
            ArtistAvatarKey(id = -12L, entityId = "kugou:888")
        )
        val first = resolver.resolveAvatars(keys)
        val second = resolver.resolveAvatars(keys)

        assertEquals(first, second)
        assertEquals(2, repo.requestedIds.size)
    }

    @Test
    fun resolveAvatars_blankAvatarFallsBackToCoverUrl() = runTest {
        val repo = FakePlatformArtistRepository { artistId ->
            Result.success(
                UnifiedArtistDetail(
                    id = artistId,
                    name = "歌手",
                    avatarUrl = "  ",
                    coverUrl = "https://img/cover_fallback.jpg"
                )
            )
        }
        val resolver = ArtistAvatarResolver(repo)

        val result = resolver.resolveAvatars(listOf(ArtistAvatarKey(id = 55L)))
        assertEquals(mapOf("netease:55" to "https://img/cover_fallback.jpg"), result)
    }

    @Test
    fun resolveAvatars_singleFailureDoesNotAffectOthers_andFailureIsNotCached() = runTest {
        var shouldFailSecond = true
        val repo = FakePlatformArtistRepository { artistId ->
            when (artistId.canonical) {
                "netease:1" -> Result.success(UnifiedArtistDetail(id = artistId, name = "A", avatarUrl = "https://img/1.jpg"))
                "netease:2" -> if (shouldFailSecond) {
                    throw RuntimeException("network error")
                } else {
                    Result.success(UnifiedArtistDetail(id = artistId, name = "B", avatarUrl = "https://img/2.jpg"))
                }
                "kugou:3" -> Result.success(UnifiedArtistDetail(id = artistId, name = "C", avatarUrl = "", coverUrl = ""))
                else -> Result.failure(IllegalStateException("unknown"))
            }
        }
        val resolver = ArtistAvatarResolver(repo)

        val first = resolver.resolveAvatars(
            listOf(
                ArtistAvatarKey(id = 1L),
                ArtistAvatarKey(id = 2L),
                ArtistAvatarKey(id = 0L, entityId = "kugou:3")
            )
        )
        assertEquals(mapOf("netease:1" to "https://img/1.jpg"), first)

        shouldFailSecond = false
        val second = resolver.resolveAvatars(
            listOf(
                ArtistAvatarKey(id = 1L),
                ArtistAvatarKey(id = 2L)
            )
        )
        assertEquals(
            mapOf(
                "netease:1" to "https://img/1.jpg",
                "netease:2" to "https://img/2.jpg"
            ),
            second
        )
        // netease:1 命中缓存不再请求，netease:2 失败未缓存所以重试成功
        assertEquals(listOf("netease:1", "netease:2", "kugou:3", "netease:2").sorted(), repo.requestedIds.map { it.canonical }.sorted())
    }

    @Test
    fun resolveAvatars_skipsInvalidIdsSafely() = runTest {
        val repo = FakePlatformArtistRepository { artistId ->
            Result.success(UnifiedArtistDetail(id = artistId, name = "valid", avatarUrl = "https://img/ok.jpg"))
        }
        val resolver = ArtistAvatarResolver(repo)

        val result = resolver.resolveAvatars(
            listOf(
                ArtistAvatarKey(id = 0L, entityId = null),
                ArtistAvatarKey(id = -5L, entityId = null),
                ArtistAvatarKey(id = 0L, entityId = "   "),
                ArtistAvatarKey(id = 0L, entityId = "not_an_id"),
                ArtistAvatarKey(id = 0L, entityId = "netease:0"),
                ArtistAvatarKey(id = 9L, entityId = null)
            )
        )
        assertEquals(mapOf("netease:9" to "https://img/ok.jpg"), result)
        assertEquals(listOf("netease:9"), repo.requestedIds.map { it.canonical })
        assertTrue(resolver.resolveAvatars(emptyList()).isEmpty())
    }

    @Test
    fun resolveAvatars_evictsOldestEntryWhenExceedingMaxCacheEntries() = runTest {
        val repo = FakePlatformArtistRepository { artistId ->
            Result.success(UnifiedArtistDetail(id = artistId, name = artistId.rawId, avatarUrl = "https://img/${artistId.rawId}.jpg"))
        }
        val resolver = ArtistAvatarResolver(repo, maxCacheEntries = 2)

        resolver.resolveAvatars(listOf(ArtistAvatarKey(1L), ArtistAvatarKey(2L)))
        assertEquals(2, repo.requestedIds.size)

        // 命中 1，使 2 成为最久未使用条目
        resolver.resolveAvatars(listOf(ArtistAvatarKey(1L)))
        assertEquals(2, repo.requestedIds.size)

        // 写入 3，应淘汰 2
        resolver.resolveAvatars(listOf(ArtistAvatarKey(3L)))
        assertEquals(3, repo.requestedIds.size)

        // 再查 1 和 3 均命中缓存；查 2 会重新触发请求
        resolver.resolveAvatars(listOf(ArtistAvatarKey(1L), ArtistAvatarKey(3L)))
        assertEquals(3, repo.requestedIds.size)

        resolver.resolveAvatars(listOf(ArtistAvatarKey(2L)))
        assertEquals(4, repo.requestedIds.size)
        assertEquals("netease:2", repo.requestedIds.last().canonical)
    }

    @Test
    fun resolveAvatars_rethrowsCancellationException() = runTest {
        val repo = FakePlatformArtistRepository {
            throw CancellationException("job cancelled")
        }
        val resolver = ArtistAvatarResolver(repo)

        var caught = false
        try {
            resolver.resolveAvatars(listOf(ArtistAvatarKey(1L)))
        } catch (_: CancellationException) {
            caught = true
        }
        assertTrue(caught)
    }
}
