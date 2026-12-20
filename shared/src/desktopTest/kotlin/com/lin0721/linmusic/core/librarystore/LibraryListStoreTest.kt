package com.lin0721.linmusic.core.librarystore

import com.lin0721.linmusic.core.auth.StoredAccount
import com.lin0721.linmusic.core.auth.UserPreferences
import com.lin0721.linmusic.core.cache.FakeOnlineState
import com.lin0721.linmusic.core.cache.testMetadataCache
import com.lin0721.linmusic.core.model.Album
import com.lin0721.linmusic.core.model.Artist
import com.lin0721.linmusic.core.model.ArtistInfo
import com.lin0721.linmusic.core.model.PlaylistCreator
import com.lin0721.linmusic.core.model.PlaylistDetail
import com.lin0721.linmusic.core.model.Track
import com.lin0721.linmusic.core.platform.AccountId
import com.lin0721.linmusic.core.platform.AlbumId
import com.lin0721.linmusic.core.platform.ArtistId
import com.lin0721.linmusic.core.platform.PlaylistId
import com.lin0721.linmusic.core.platform.UnifiedArtist
import com.lin0721.linmusic.core.platform.repository.UnifiedCollectedAlbum
import com.lin0721.linmusic.core.platform.repository.UnifiedUserPlaylist
import com.lin0721.linmusic.core.playlistexternal.PlaylistCoverMeta
import com.lin0721.linmusic.core.playlistexternal.PlaylistCoverResolver
import com.lin0721.linmusic.core.playlistexternal.PlaylistExternalTrackStore
import com.lin0721.linmusic.core.preferences.PreferencesStores
import com.lin0721.linmusic.core.source.MusicPlatform
import com.lin0721.linmusic.core.userartist.UserArtistRepository
import com.lin0721.linmusic.core.userplaylist.UserPlaylist
import com.lin0721.linmusic.core.userplaylist.UserPlaylistRepository
import com.lin0721.linmusic.feature.library.data.AlbumSubItem
import com.lin0721.linmusic.feature.library.data.LibraryRepository
import com.lin0721.linmusic.feature.library.data.UserRecordTrack
import com.lin0721.linmusic.feature.library.data.UserSubcountResponse
import com.lin0721.linmusic.feature.playlist.data.PlaylistRepository
import com.lin0721.linmusic.feature.playlist.domain.FakePlaylistRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LibraryListStoreTest {

    private lateinit var dir: File
    private lateinit var storeScope: CoroutineScope
    private var uid = 100L
    private var nowMs = 1_000_000L

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("melodia-library-list-store-test").toFile()
        storeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() {
        storeScope.cancel()
        dir.deleteRecursively()
    }

    private suspend fun <T> waitUntil(timeoutMs: Long = 3_000L, condition: () -> T?): T =
        withTimeout(timeoutMs) {
            while (true) {
                condition()?.let { return@withTimeout it }
                delay(10)
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }

    private class FakeUserPlaylistsRepo(
        var handler: suspend (Long) -> Result<List<UserPlaylist>>
    ) : UserPlaylistRepository {
        override fun getUserPlaylists(uid: Long, limit: Int): Flow<Result<List<UserPlaylist>>> = flow {
            emit(handler(uid))
        }

        override fun updatePlaylistOrder(playlistIds: List<Long>): Flow<Result<Unit>> =
            flowOf(Result.success(Unit))

        override fun setPlaylistTop(playlistId: Long, top: Boolean): Flow<Result<Unit>> =
            flowOf(Result.success(Unit))
    }

    private class FakeUserArtistsRepo(
        var handler: suspend () -> Result<List<ArtistInfo>> = { Result.success(emptyList()) }
    ) : UserArtistRepository {
        override fun getFavoriteArtists(): Flow<Result<List<ArtistInfo>>> = flow {
            emit(handler())
        }
    }

    private class FakeLibRepo(
        var albumsHandler: suspend () -> Result<List<AlbumSubItem>> = { Result.success(emptyList()) },
        var subcountHandler: suspend () -> Result<UserSubcountResponse> = { Result.success(UserSubcountResponse()) }
    ) : LibraryRepository {
        override fun getUserRecord(uid: Long, type: Int): Flow<Result<List<UserRecordTrack>>> =
            flowOf(Result.success(emptyList()))

        override fun getCollectedAlbums(limit: Int): Flow<Result<List<AlbumSubItem>>> = flow {
            emit(albumsHandler())
        }

        override fun getUserSubcount(): Flow<Result<UserSubcountResponse>> = flow {
            emit(subcountHandler())
        }
    }

    @Test
    fun `增量合并保留未变项引用并在变更时更新数据`() = runBlocking {
        var fetchCount = 0
        val playlistsRepo = FakeUserPlaylistsRepo {
            fetchCount++
            if (fetchCount == 1) {
                Result.success(
                    listOf(
                        UserPlaylist(id = 1L, name = "我喜欢的音乐", trackCount = 5, userId = 100L, specialType = UserPlaylist.SPECIAL_TYPE_LIKED),
                        UserPlaylist(id = 2L, name = "歌单2", trackCount = 10, userId = 100L)
                    )
                )
            } else {
                Result.success(
                    listOf(
                        UserPlaylist(id = 1L, name = "我喜欢的音乐", trackCount = 6, userId = 100L, specialType = UserPlaylist.SPECIAL_TYPE_LIKED),
                        UserPlaylist(id = 2L, name = "歌单2", trackCount = 10, userId = 100L),
                        UserPlaylist(id = 3L, name = "新歌单3", trackCount = 1, userId = 100L)
                    )
                )
            }
        }
        val store = LibraryListStore(
            userPlaylistRepository = playlistsRepo,
            userArtistRepository = FakeUserArtistsRepo(),
            libraryRepository = FakeLibRepo(),
            metadataCache = testMetadataCache(dir) { uid },
            onlineState = FakeOnlineState(true),
            ttlMs = 1_000L,
            diskWriteDebounceMs = 0L,
            nowMs = { nowMs },
            scope = storeScope
        )

        val accountId = AccountId.netease(100L)
        val flow = store.observeUserPlaylists(accountId)
        val first = waitUntil { flow.value.data?.takeIf { it.size == 2 } }
        val item2Ref = first[1]

        nowMs += 2_000L
        store.refreshUserPlaylists(accountId, force = false)
        val second = waitUntil { flow.value.data?.takeIf { it.size == 3 } }

        assertEquals(6, second[0].trackCount)
        assertSame(item2Ref, second[1])
        assertEquals("新歌单3", second[2].name)
    }

    @Test
    fun `取消收藏歌单专辑歌手乐观更新与失败回滚`() = runBlocking {
        val playlistsRepo = FakeUserPlaylistsRepo {
            Result.success(
                listOf(
                    UserPlaylist(id = 10L, name = "收藏歌单", userId = 999L, trackCount = 3)
                )
            )
        }
        val artistsRepo = FakeUserArtistsRepo {
            Result.success(listOf(ArtistInfo(id = 20L, name = "周杰伦", avatarUrl = "")))
        }
        val libRepo = FakeLibRepo(
            albumsHandler = { Result.success(listOf(AlbumSubItem(id = 30L, name = "范特西"))) },
            subcountHandler = { Result.success(UserSubcountResponse(artistCount = 1, createdPlaylistCount = 0, subPlaylistCount = 1)) }
        )
        val store = LibraryListStore(
            userPlaylistRepository = playlistsRepo,
            userArtistRepository = artistsRepo,
            libraryRepository = libRepo,
            metadataCache = testMetadataCache(dir) { uid },
            onlineState = FakeOnlineState(true),
            ttlMs = 60_000L,
            diskWriteDebounceMs = 0L,
            nowMs = { nowMs },
            scope = storeScope
        )
        val accountId = AccountId.netease(100L)
        val pFlow = store.observeUserPlaylists(accountId)
        val aFlow = store.observeCollectedAlbums(accountId)
        val arFlow = store.observeFavoriteArtists(accountId)
        waitUntil { pFlow.value.data?.takeIf { it.size == 1 } }
        waitUntil { aFlow.value.data?.takeIf { it.size == 1 } }
        waitUntil { arFlow.value.data?.takeIf { it.size == 1 } }

        val pRes = store.setPlaylistSubscribed(accountId, PlaylistId.netease(10L), subscribe = false) {
            assertTrue(pFlow.value.data.orEmpty().isEmpty())
            Result.failure(RuntimeException("network error"))
        }
        assertTrue(pRes.isFailure)
        assertEquals(1, pFlow.value.data?.size)

        val alRes = store.setAlbumSubscribed(accountId, AlbumId.netease(30L), subscribe = false) {
            assertTrue(aFlow.value.data.orEmpty().isEmpty())
            Result.failure(RuntimeException("album error"))
        }
        assertTrue(alRes.isFailure)
        assertEquals(1, aFlow.value.data?.size)

        val arRes = store.setArtistFollowed(accountId, ArtistId.netease(20L), follow = false) {
            assertTrue(arFlow.value.data.orEmpty().isEmpty())
            Result.success(Unit)
        }
        assertTrue(arRes.isSuccess)
        assertTrue(arFlow.value.data.orEmpty().isEmpty())
    }

    @Test
    fun `切换账号时 Coordinator 清空所有库列表缓存`() = runBlocking {
        val prefs = UserPreferences(PreferencesStores.get(File(dir, "prefs.preferences_pb")))
        prefs.upsertPlatformAccount(StoredAccount(uid = 100L, nickname = "A", platform = MusicPlatform.NETEASE))
        prefs.setCurrentPlatform(MusicPlatform.NETEASE)

        val coordinator = LibraryStoreCoordinator(prefs, storeScope)
        val store = LibraryListStore(
            userPlaylistRepository = FakeUserPlaylistsRepo {
                Result.success(listOf(UserPlaylist(id = 1L, name = "A的歌单", userId = it)))
            },
            userArtistRepository = FakeUserArtistsRepo(),
            libraryRepository = FakeLibRepo(),
            userPreferences = prefs,
            metadataCache = testMetadataCache(dir) { uid },
            onlineState = FakeOnlineState(true),
            ttlMs = 60_000L,
            diskWriteDebounceMs = 0L,
            nowMs = { nowMs },
            scope = storeScope,
            coordinator = coordinator
        )

        val accA = AccountId.netease(100L)
        val flowA = store.observeUserPlaylists(accA)
        waitUntil { flowA.value.data?.takeIf { it.isNotEmpty() } }

        uid = 200L
        prefs.upsertPlatformAccount(StoredAccount(uid = 200L, nickname = "B", platform = MusicPlatform.NETEASE))
        waitUntil { if (store.getCachedPlaylists(accA) == null) true else null }
        assertNull(store.getCachedPlaylists(accA))
    }

    @Test
    fun `PlaylistContentStore 加歌后联动更新库列表歌曲数与封面`() = runBlocking {
        val playlistsRepo = FakeUserPlaylistsRepo {
            Result.success(
                listOf(
                    UserPlaylist(id = 55L, name = "我的歌单", coverImgUrl = "https://old.jpg", trackCount = 1, userId = 100L)
                )
            )
        }
        val playlistContentRepo = object : PlaylistRepository by FakePlaylistRepository() {
            override fun getPlaylistDetail(id: Long): Flow<Result<PlaylistDetail>> = flowOf(
                Result.success(
                    PlaylistDetail(
                        id = id,
                        name = "我的歌单",
                        coverImgUrl = "https://old.jpg",
                        trackCount = 1,
                        creator = PlaylistCreator(userId = 100L, nickname = "me"),
                        tracks = listOf(Track(id = 1L, name = "Old", al = Album(id = 1L, name = "A", picUrl = "https://old.jpg")))
                    )
                )
            )
        }
        var libraryListStoreRef: LibraryListStore? = null
        val contentStore = PlaylistContentStore(
            playlistRepository = playlistContentRepo,
            metadataCache = testMetadataCache(dir) { uid },
            onlineState = FakeOnlineState(true),
            ttlMs = 60_000L,
            diskWriteDebounceMs = 0L,
            nowMs = { nowMs },
            scope = storeScope,
            libraryListStoreProvider = { libraryListStoreRef }
        )
        val libraryStore = LibraryListStore(
            userPlaylistRepository = playlistsRepo,
            userArtistRepository = FakeUserArtistsRepo(),
            libraryRepository = FakeLibRepo(),
            metadataCache = testMetadataCache(dir) { uid },
            onlineState = FakeOnlineState(true),
            ttlMs = 60_000L,
            diskWriteDebounceMs = 0L,
            nowMs = { nowMs },
            scope = storeScope
        )
        libraryListStoreRef = libraryStore

        val accountId = AccountId.netease(100L)
        val listFlow = libraryStore.observeUserPlaylists(accountId)
        val contentFlow = contentStore.observe(PlaylistContentKey.Playlist(PlaylistId.netease(55L)))
        waitUntil { listFlow.value.data?.takeIf { it.isNotEmpty() } }
        waitUntil { contentFlow.value.data }

        val addedTrack = Track(id = 2L, name = "New", al = Album(id = 2L, name = "B", picUrl = "https://new.jpg"))
        val addRes = contentStore.addNeteaseTracks(55L, listOf(addedTrack)) { Result.success(Unit) }
        assertTrue(addRes.isSuccess)

        val updatedPlaylist = listFlow.value.data!!.first { it.id == PlaylistId.netease(55L) }
        assertEquals(2, updatedPlaylist.trackCount)
        assertEquals("https://new.jpg", updatedPlaylist.coverUrl)
        assertFalse(listFlow.value.isRefreshing)
    }

    @Test
    fun `收藏专辑歌单与关注歌手传入乐观条目时立即插入缓存，失败时回滚`() = runBlocking {
        val playlistsRepo = FakeUserPlaylistsRepo {
            Result.success(
                listOf(
                    UserPlaylist(id = 1L, name = "我喜欢的音乐", userId = 100L, specialType = UserPlaylist.SPECIAL_TYPE_LIKED),
                    UserPlaylist(id = 2L, name = "旧收藏歌单", userId = 999L)
                )
            )
        }
        val artistsRepo = FakeUserArtistsRepo {
            Result.success(listOf(ArtistInfo(id = 20L, name = "旧歌手", avatarUrl = "")))
        }
        val libRepo = FakeLibRepo(
            albumsHandler = { Result.success(listOf(AlbumSubItem(id = 30L, name = "旧专辑", subTime = 1_000L))) },
            subcountHandler = { Result.success(UserSubcountResponse(artistCount = 1, createdPlaylistCount = 1, subPlaylistCount = 1)) }
        )
        val store = LibraryListStore(
            userPlaylistRepository = playlistsRepo,
            userArtistRepository = artistsRepo,
            libraryRepository = libRepo,
            metadataCache = testMetadataCache(dir) { uid },
            onlineState = FakeOnlineState(true),
            ttlMs = 60_000L,
            diskWriteDebounceMs = 0L,
            nowMs = { nowMs },
            scope = storeScope
        )
        val accountId = AccountId.netease(100L)
        val pFlow = store.observeUserPlaylists(accountId)
        val aFlow = store.observeCollectedAlbums(accountId)
        val arFlow = store.observeFavoriteArtists(accountId)
        val subFlow = store.observeUserSubcount(accountId)
        waitUntil { pFlow.value.data?.takeIf { it.size == 2 } }
        waitUntil { aFlow.value.data?.takeIf { it.size == 1 } }
        waitUntil { arFlow.value.data?.takeIf { it.size == 1 } }
        waitUntil { subFlow.value.data }

        // 收藏专辑：立即插到队首并补全 subTimeMs
        val newAlbum = UnifiedCollectedAlbum(id = AlbumId.netease(31L), name = "新专辑")
        val albumOk = store.setAlbumSubscribed(accountId, AlbumId.netease(31L), subscribe = true, optimisticItem = newAlbum) {
            assertEquals(listOf(AlbumId.netease(31L), AlbumId.netease(30L)), aFlow.value.data?.map { it.id })
            assertEquals(nowMs, aFlow.value.data?.first()?.subTimeMs)
            Result.success(Unit)
        }
        assertTrue(albumOk.isSuccess)
        assertEquals(listOf(AlbumId.netease(31L), AlbumId.netease(30L)), aFlow.value.data?.map { it.id })

        // 收藏专辑失败回滚
        val failAlbum = UnifiedCollectedAlbum(id = AlbumId.netease(32L), name = "失败专辑")
        val albumFail = store.setAlbumSubscribed(accountId, AlbumId.netease(32L), subscribe = true, optimisticItem = failAlbum) {
            assertEquals(3, aFlow.value.data?.size)
            Result.failure(RuntimeException("fail"))
        }
        assertTrue(albumFail.isFailure)
        assertEquals(listOf(AlbumId.netease(31L), AlbumId.netease(30L)), aFlow.value.data?.map { it.id })

        // 收藏歌单：插在收藏歌单区最前，不打乱「我喜欢的音乐」顺序，且 subPlaylistCount + 1
        val newPlaylist = UnifiedUserPlaylist(id = PlaylistId.netease(3L), name = "新收藏歌单", isCollected = true)
        val playlistOk = store.setPlaylistSubscribed(accountId, PlaylistId.netease(3L), subscribe = true, optimisticItem = newPlaylist) {
            assertEquals(
                listOf(PlaylistId.netease(1L), PlaylistId.netease(3L), PlaylistId.netease(2L)),
                pFlow.value.data?.map { it.id }
            )
            Result.success(Unit)
        }
        assertTrue(playlistOk.isSuccess)
        assertEquals(2, subFlow.value.data?.subPlaylistCount)

        // 关注歌手：立即插到队首，且 artistCount + 1
        val newArtist = UnifiedArtist(id = ArtistId.netease(21L), name = "新歌手")
        val artistOk = store.setArtistFollowed(accountId, ArtistId.netease(21L), follow = true, optimisticItem = newArtist) {
            assertEquals(listOf(ArtistId.netease(21L), ArtistId.netease(20L)), arFlow.value.data?.map { it.id })
            Result.success(Unit)
        }
        assertTrue(artistOk.isSuccess)
        assertEquals(2, subFlow.value.data?.artistCount)

        // 幂等校验：重复收藏/空取消不应重复增减 subcount
        store.setPlaylistSubscribed(accountId, PlaylistId.netease(3L), subscribe = true, optimisticItem = newPlaylist) {
            Result.success(Unit)
        }
        assertEquals(2, subFlow.value.data?.subPlaylistCount)
        store.setPlaylistSubscribed(accountId, PlaylistId.netease(9999L), subscribe = false) {
            Result.success(Unit)
        }
        assertEquals(2, subFlow.value.data?.subPlaylistCount)
        store.setArtistFollowed(accountId, ArtistId.netease(21L), follow = true, optimisticItem = newArtist) {
            Result.success(Unit)
        }
        assertEquals(2, subFlow.value.data?.artistCount)

        // onPlaylistCreated 补全 updateTimeMs 且重复调用不重复递增 createdPlaylistCount
        val created = UnifiedUserPlaylist(id = PlaylistId.netease(4L), name = "新建歌单")
        store.onPlaylistCreated(accountId, created)
        assertEquals(nowMs, pFlow.value.data?.first { it.id == PlaylistId.netease(4L) }?.updateTimeMs)
        assertEquals(2, subFlow.value.data?.createdPlaylistCount)
        store.onPlaylistCreated(accountId, created)
        assertEquals(2, subFlow.value.data?.createdPlaylistCount)
    }

    @Test
    fun `酷狗公开歌单 collection_gid 取消收藏能匹配库缓存的 listId 条目`() = runBlocking {
        val kugouAcc = AccountId.kugou("u1")
        val cachedPlaylist = UnifiedUserPlaylist(
            id = PlaylistId.kugou("12345"),
            name = "酷狗收藏歌单",
            isCollected = true,
            globalCollectionId = "collection_3_100_2_0"
        )
        val fakeKugouRepo = object : com.lin0721.linmusic.core.platform.repository.PlatformLibraryRepository {
            override fun getUserPlaylists(accountId: AccountId, limit: Int) = flowOf(Result.success(listOf(cachedPlaylist)))
            override fun getFavoriteArtists(platform: MusicPlatform) = flowOf(Result.success(emptyList<UnifiedArtist>()))
            override fun getCollectedAlbums(platform: MusicPlatform, limit: Int) = flowOf(Result.success(emptyList<UnifiedCollectedAlbum>()))
            override fun getUserSubcount(platform: MusicPlatform) = flowOf(Result.success(com.lin0721.linmusic.core.platform.repository.UnifiedUserSubcount()))
            override fun getUserRecord(accountId: AccountId, type: Int) = flowOf(Result.success(emptyList<com.lin0721.linmusic.core.platform.repository.UnifiedUserRecordTrack>()))
            override fun updatePlaylistOrder(platform: MusicPlatform, playlistIds: List<PlaylistId>) = flowOf(Result.success(Unit))
            override fun setPlaylistTop(playlistId: PlaylistId, top: Boolean) = flowOf(Result.success(Unit))
        }
        val router = com.lin0721.linmusic.core.platform.repository.PlatformLibraryRouter(
            netease = fakeKugouRepo,
            kugou = fakeKugouRepo
        )
        val store = LibraryListStore(
            userPlaylistRepository = FakeUserPlaylistsRepo { Result.success(emptyList()) },
            userArtistRepository = FakeUserArtistsRepo(),
            libraryRepository = FakeLibRepo(),
            platformLibraryRouter = router,
            metadataCache = testMetadataCache(dir) { uid },
            onlineState = FakeOnlineState(true),
            ttlMs = 60_000L,
            diskWriteDebounceMs = 0L,
            nowMs = { nowMs },
            scope = storeScope
        )
        val pFlow = store.observeUserPlaylists(kugouAcc)
        waitUntil { pFlow.value.data?.takeIf { it.size == 1 } }

        val publicPid = PlaylistId.kugou("collection_3_100_2_0")
        val colonPid = PlaylistId.kugou("collection:collection_3_100_2_0")
        assertTrue(store.containsCachedPlaylist(kugouAcc, publicPid))
        assertTrue(store.containsCachedPlaylist(kugouAcc, colonPid))
        val res = store.setPlaylistSubscribed(kugouAcc, publicPid, subscribe = false) { Result.success(Unit) }
        assertTrue(res.isSuccess)
        assertTrue(pFlow.value.data.orEmpty().isEmpty())
    }

    @Test
    fun `subcount 未入内存时收藏歌单会标脏 subcount 以便后续拉取最新统计`() = runBlocking {
        var subcountFetchCalls = 0
        val playlistsRepo = FakeUserPlaylistsRepo {
            Result.success(listOf(UserPlaylist(id = 1L, name = "我喜欢的音乐", userId = 100L, specialType = UserPlaylist.SPECIAL_TYPE_LIKED)))
        }
        val libRepo = FakeLibRepo(
            subcountHandler = {
                subcountFetchCalls++
                Result.success(UserSubcountResponse(createdPlaylistCount = 1, subPlaylistCount = subcountFetchCalls))
            }
        )
        val store = LibraryListStore(
            userPlaylistRepository = playlistsRepo,
            userArtistRepository = FakeUserArtistsRepo(),
            libraryRepository = libRepo,
            metadataCache = testMetadataCache(dir) { uid },
            onlineState = FakeOnlineState(true),
            ttlMs = 60_000L,
            diskWriteDebounceMs = 0L,
            nowMs = { nowMs },
            scope = storeScope
        )
        val accountId = AccountId.netease(100L)
        val pFlow = store.observeUserPlaylists(accountId)
        waitUntil { pFlow.value.data?.takeIf { it.size == 1 } }

        // 此时 subcountStore 尚未 observe（不在内存）
        val newPlaylist = UnifiedUserPlaylist(id = PlaylistId.netease(9L), name = "新收藏", isCollected = true)
        val res = store.setPlaylistSubscribed(accountId, PlaylistId.netease(9L), subscribe = true, optimisticItem = newPlaylist) {
            Result.success(Unit)
        }
        assertTrue(res.isSuccess)
        // 之后 observe subcountStore 应触发拉取（而非命中旧缓存）
        val subFlow = store.observeUserSubcount(accountId)
        waitUntil { subFlow.value.data }
        assertEquals(1, subcountFetchCalls)
    }

    @Test
    fun `网易云自定义封面歌单加删歌时列表与详情封面均不被首曲覆盖`() = runBlocking {
        val customCover = "https://p1.music.126.net/custom_cover_1001.jpg"
        val playlistsRepo = FakeUserPlaylistsRepo {
            Result.success(
                listOf(
                    UserPlaylist(id = 66L, name = "LM-日", coverImgUrl = customCover, trackCount = 2, userId = 100L)
                )
            )
        }
        val playlistContentRepo = object : PlaylistRepository by FakePlaylistRepository() {
            override fun getPlaylistDetail(id: Long): Flow<Result<PlaylistDetail>> = flowOf(
                Result.success(
                    PlaylistDetail(
                        id = id,
                        name = "LM-日",
                        coverImgUrl = customCover,
                        trackCount = 2,
                        creator = PlaylistCreator(userId = 100L, nickname = "me"),
                        tracks = listOf(
                            Track(id = 1L, name = "Track1", al = Album(id = 1L, name = "A1", picUrl = "https://p2.music.126.net/song1.jpg")),
                            Track(id = 2L, name = "Track2", al = Album(id = 2L, name = "A2", picUrl = "https://p2.music.126.net/song2.jpg"))
                        )
                    )
                )
            )
        }
        var libraryListStoreRef: LibraryListStore? = null
        val contentStore = PlaylistContentStore(
            playlistRepository = playlistContentRepo,
            metadataCache = testMetadataCache(dir) { uid },
            onlineState = FakeOnlineState(true),
            ttlMs = 60_000L,
            diskWriteDebounceMs = 0L,
            nowMs = { nowMs },
            scope = storeScope,
            libraryListStoreProvider = { libraryListStoreRef }
        )
        val libraryStore = LibraryListStore(
            userPlaylistRepository = playlistsRepo,
            userArtistRepository = FakeUserArtistsRepo(),
            libraryRepository = FakeLibRepo(),
            metadataCache = testMetadataCache(dir) { uid },
            onlineState = FakeOnlineState(true),
            ttlMs = 60_000L,
            diskWriteDebounceMs = 0L,
            nowMs = { nowMs },
            scope = storeScope
        )
        libraryListStoreRef = libraryStore

        val accountId = AccountId.netease(100L)
        val listFlow = libraryStore.observeUserPlaylists(accountId)
        val contentFlow = contentStore.observe(PlaylistContentKey.Playlist(PlaylistId.netease(66L)))
        waitUntil { listFlow.value.data?.takeIf { it.isNotEmpty() } }
        waitUntil { contentFlow.value.data }

        val addedTrack = Track(id = 3L, name = "絶縁", al = Album(id = 3L, name = "A3", picUrl = "https://p2.music.126.net/new_song.jpg"))
        assertTrue(contentStore.addNeteaseTracks(66L, listOf(addedTrack)) { Result.success(Unit) }.isSuccess)

        val afterAdd = listFlow.value.data!!.first { it.id == PlaylistId.netease(66L) }
        assertEquals(3, afterAdd.trackCount)
        assertEquals(customCover, afterAdd.coverUrl)
        assertEquals(customCover, contentFlow.value.data!!.detail.coverImgUrl)

        assertTrue(contentStore.removeNeteaseTracks(66L, setOf(3L)) { Result.success(Unit) }.isSuccess)

        val afterRemove = listFlow.value.data!!.first { it.id == PlaylistId.netease(66L) }
        assertEquals(2, afterRemove.trackCount)
        assertEquals(customCover, afterRemove.coverUrl)
        assertEquals(customCover, contentFlow.value.data!!.detail.coverImgUrl)
    }

    @Test
    fun `未打开详情页的非空网易云歌单无自动封面元数据时加歌保持原封面，有自动封面元数据时同步更新`() = runBlocking {
        val customCover = "https://p1.music.126.net/custom_uncached.jpg"
        val autoCover = "https://p1.music.126.net/auto_uncached.jpg"
        val playlistsRepo = FakeUserPlaylistsRepo {
            Result.success(
                listOf(
                    UserPlaylist(id = 71L, name = "未缓存自定义", coverImgUrl = customCover, trackCount = 5, userId = 100L),
                    UserPlaylist(id = 72L, name = "未缓存自动", coverImgUrl = autoCover, trackCount = 5, userId = 100L),
                    UserPlaylist(id = 73L, name = "空歌单", coverImgUrl = "https://p1.music.126.net/default_empty.jpg", trackCount = 0, userId = 100L)
                )
            )
        }
        val externalStore = PlaylistExternalTrackStore(PreferencesStores.get(File(dir, "ext_cover_meta.preferences_pb")))
        externalStore.saveCoverMeta(
            PlaylistId.netease(72L),
            PlaylistCoverMeta(
                isAutoCover = true,
                observedRemoteCover = PlaylistCoverResolver.normalizeCoverIdentity(autoCover),
                remoteTopTrackAt = 1000L,
                isLikedPlaylist = false
            )
        )
        var libraryListStoreRef: LibraryListStore? = null
        val contentStore = PlaylistContentStore(
            playlistRepository = FakePlaylistRepository(),
            metadataCache = testMetadataCache(dir) { uid },
            onlineState = FakeOnlineState(true),
            ttlMs = 60_000L,
            diskWriteDebounceMs = 0L,
            nowMs = { nowMs },
            scope = storeScope,
            libraryListStoreProvider = { libraryListStoreRef },
            externalTrackStore = externalStore
        )
        val libraryStore = LibraryListStore(
            userPlaylistRepository = playlistsRepo,
            userArtistRepository = FakeUserArtistsRepo(),
            libraryRepository = FakeLibRepo(),
            metadataCache = testMetadataCache(dir) { uid },
            onlineState = FakeOnlineState(true),
            ttlMs = 60_000L,
            diskWriteDebounceMs = 0L,
            nowMs = { nowMs },
            scope = storeScope
        )
        libraryListStoreRef = libraryStore

        val accountId = AccountId.netease(100L)
        val listFlow = libraryStore.observeUserPlaylists(accountId)
        waitUntil { listFlow.value.data?.takeIf { it.size == 3 } }

        val newTrack = Track(id = 9L, name = "NewSong", al = Album(id = 9L, name = "B", picUrl = "https://p2.music.126.net/new9.jpg"))
        assertTrue(contentStore.addNeteaseTracks(71L, listOf(newTrack)) { Result.success(Unit) }.isSuccess)
        assertTrue(contentStore.addNeteaseTracks(72L, listOf(newTrack)) { Result.success(Unit) }.isSuccess)
        assertTrue(contentStore.addNeteaseTracks(73L, listOf(newTrack)) { Result.success(Unit) }.isSuccess)

        val items = listFlow.value.data!!.associateBy { it.id }
        // 71 无详情缓存也无 coverMeta，保守保持原封面
        assertEquals(customCover, items[PlaylistId.netease(71L)]!!.coverUrl)
        assertEquals(6, items[PlaylistId.netease(71L)]!!.trackCount)
        // 72 命中 isAutoCover=true 且封面一致，同步更新为新首曲封面
        assertEquals("https://p2.music.126.net/new9.jpg", items[PlaylistId.netease(72L)]!!.coverUrl)
        // 73 原曲目数为 0，加首曲后同步更新封面
        assertEquals("https://p2.music.126.net/new9.jpg", items[PlaylistId.netease(73L)]!!.coverUrl)
    }

    @Test
    fun `网易云自动封面歌单连续两次加歌均能同步更新为最新首曲封面`() = runBlocking {
        val playlistsRepo = FakeUserPlaylistsRepo {
            Result.success(
                listOf(
                    UserPlaylist(id = 88L, name = "自动歌单", coverImgUrl = "https://p1.music.126.net/old.jpg", trackCount = 1, userId = 100L)
                )
            )
        }
        val playlistContentRepo = object : PlaylistRepository by FakePlaylistRepository() {
            override fun getPlaylistDetail(id: Long): Flow<Result<PlaylistDetail>> = flowOf(
                Result.success(
                    PlaylistDetail(
                        id = id,
                        name = "自动歌单",
                        coverImgUrl = "https://p2.music.126.net/old.jpg?param=200y200",
                        trackCount = 1,
                        creator = PlaylistCreator(userId = 100L, nickname = "me"),
                        tracks = listOf(Track(id = 1L, name = "Old", al = Album(id = 1L, name = "A", picUrl = "https://p1.music.126.net/old.jpg")))
                    )
                )
            )
        }
        var libraryListStoreRef: LibraryListStore? = null
        val contentStore = PlaylistContentStore(
            playlistRepository = playlistContentRepo,
            metadataCache = testMetadataCache(dir) { uid },
            onlineState = FakeOnlineState(true),
            ttlMs = 60_000L,
            diskWriteDebounceMs = 0L,
            nowMs = { nowMs },
            scope = storeScope,
            libraryListStoreProvider = { libraryListStoreRef }
        )
        val libraryStore = LibraryListStore(
            userPlaylistRepository = playlistsRepo,
            userArtistRepository = FakeUserArtistsRepo(),
            libraryRepository = FakeLibRepo(),
            metadataCache = testMetadataCache(dir) { uid },
            onlineState = FakeOnlineState(true),
            ttlMs = 60_000L,
            diskWriteDebounceMs = 0L,
            nowMs = { nowMs },
            scope = storeScope
        )
        libraryListStoreRef = libraryStore

        val accountId = AccountId.netease(100L)
        val listFlow = libraryStore.observeUserPlaylists(accountId)
        val contentFlow = contentStore.observe(PlaylistContentKey.Playlist(PlaylistId.netease(88L)))
        waitUntil { listFlow.value.data?.takeIf { it.isNotEmpty() } }
        waitUntil { contentFlow.value.data }

        val track2 = Track(id = 2L, name = "Second", al = Album(id = 2L, name = "B", picUrl = "https://p1.music.126.net/second.jpg"))
        assertTrue(contentStore.addNeteaseTracks(88L, listOf(track2)) { Result.success(Unit) }.isSuccess)
        assertEquals("https://p1.music.126.net/second.jpg", listFlow.value.data!!.first().coverUrl)

        val track3 = Track(id = 3L, name = "Third", al = Album(id = 3L, name = "C", picUrl = "https://p1.music.126.net/third.jpg"))
        assertTrue(contentStore.addNeteaseTracks(88L, listOf(track3)) { Result.success(Unit) }.isSuccess)
        assertEquals("https://p1.music.126.net/third.jpg", listFlow.value.data!!.first().coverUrl)
        assertEquals("https://p1.music.126.net/third.jpg", contentFlow.value.data!!.detail.coverImgUrl)
    }
}
