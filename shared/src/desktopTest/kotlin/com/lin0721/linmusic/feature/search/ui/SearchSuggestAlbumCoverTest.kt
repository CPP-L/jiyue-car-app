package com.lin0721.linmusic.feature.search.ui

import com.lin0721.linmusic.core.auth.FakeAuthRepository
import com.lin0721.linmusic.core.auth.StoredAccount
import com.lin0721.linmusic.core.auth.SyncProfileAfterLoginUseCase
import com.lin0721.linmusic.core.auth.UserPreferences
import com.lin0721.linmusic.core.cache.testOfflineFallback
import com.lin0721.linmusic.core.contentfilter.ContentFilter
import com.lin0721.linmusic.core.kugou.KugouClientMode
import com.lin0721.linmusic.core.kugou.KugouConfig
import com.lin0721.linmusic.core.kugou.KugouDeviceStore
import com.lin0721.linmusic.core.kugou.KugouGatewayClient
import com.lin0721.linmusic.core.kugou.KugouSearchService
import com.lin0721.linmusic.core.model.EmptyBody
import com.lin0721.linmusic.core.platform.AlbumId
import com.lin0721.linmusic.core.platform.UnifiedTrack
import com.lin0721.linmusic.core.platform.repository.KugouPlatformSearchRepository
import com.lin0721.linmusic.core.platform.repository.NeteasePlatformSearchRepository
import com.lin0721.linmusic.core.platform.repository.PlatformAlbumRepository
import com.lin0721.linmusic.core.platform.repository.PlatformSearchRepository
import com.lin0721.linmusic.core.platform.repository.PlatformSearchRouter
import com.lin0721.linmusic.core.platform.repository.UnifiedAlbumDetail
import com.lin0721.linmusic.core.platform.repository.UnifiedHotSearch
import com.lin0721.linmusic.core.platform.repository.UnifiedSearchPageResult
import com.lin0721.linmusic.core.platform.repository.UnifiedSearchSuggestion
import com.lin0721.linmusic.core.platform.repository.UnifiedSearchType
import com.lin0721.linmusic.core.platform.toDeterministicLegacyId
import com.lin0721.linmusic.core.playlistexternal.ExternalSongLikes
import com.lin0721.linmusic.core.playlistexternal.PlaylistExternalTrackStore
import com.lin0721.linmusic.core.playlistmutation.PlaylistMutationBus
import com.lin0721.linmusic.core.preferences.SettingsPreferences
import com.lin0721.linmusic.core.songlike.LoadLikedSongIdsUseCase
import com.lin0721.linmusic.core.source.MusicPlatform
import com.lin0721.linmusic.feature.playlist.domain.CreatePlaylistAndAddSongUseCase
import com.lin0721.linmusic.feature.playlist.domain.FakeCreateRepository
import com.lin0721.linmusic.feature.playlist.domain.FakePlaylistRepository
import com.lin0721.linmusic.feature.playlist.domain.FakeSongLikeRepository
import com.lin0721.linmusic.feature.playlist.domain.FakeUserPlaylistRepository
import com.lin0721.linmusic.feature.playlist.domain.SongCollectDelegate
import com.lin0721.linmusic.feature.podcast.ui.FakePlaybackController
import com.lin0721.linmusic.feature.podcast.ui.InMemoryPreferencesStore
import com.lin0721.linmusic.feature.podcast.ui.testResourceProvider
import com.lin0721.linmusic.feature.search.data.SearchApi
import com.lin0721.linmusic.feature.search.data.SearchHistoryPreferences
import com.lin0721.linmusic.feature.search.data.SearchRepository
import com.lin0721.linmusic.feature.search.data.SearchRepositoryImpl
import com.lin0721.linmusic.feature.search.data.dto.CloudSearchRequest
import com.lin0721.linmusic.feature.search.data.dto.CloudSearchResponse
import com.lin0721.linmusic.feature.search.data.dto.HighQualityPlaylistRequest
import com.lin0721.linmusic.feature.search.data.dto.HighQualityPlaylistResponse
import com.lin0721.linmusic.feature.search.data.dto.HighQualityTagsResponse
import com.lin0721.linmusic.feature.search.data.dto.HotSearchDetailResponse
import com.lin0721.linmusic.feature.search.data.dto.LyricSearchRequest
import com.lin0721.linmusic.feature.search.data.dto.LyricSearchResponse
import com.lin0721.linmusic.feature.search.data.dto.SearchDefaultResponse
import com.lin0721.linmusic.feature.search.data.dto.SearchSuggestMobileRequest
import com.lin0721.linmusic.feature.search.data.dto.SearchSuggestMobileResponse
import com.lin0721.linmusic.feature.search.data.dto.SearchSuggestRequest
import com.lin0721.linmusic.feature.search.data.dto.SearchSuggestResponse
import com.lin0721.linmusic.feature.search.data.dto.SearchSuggestWebResponse
import com.lin0721.linmusic.feature.search.data.dto.SearchSuggestWebResult
import com.lin0721.linmusic.feature.search.data.dto.SuggestAlbum
import com.lin0721.linmusic.feature.search.data.dto.SuggestArtist
import com.lin0721.linmusic.feature.search.data.dto.VoiceSearchRequest
import com.lin0721.linmusic.feature.search.data.dto.VoiceSearchResponse
import com.lin0721.linmusic.feature.search.domain.HotSearch
import com.lin0721.linmusic.feature.search.domain.PlaylistCategoryPage
import com.lin0721.linmusic.feature.search.domain.PlaylistTag
import com.lin0721.linmusic.feature.search.domain.SearchPageResult
import com.lin0721.linmusic.feature.search.domain.SearchSuggestion
import com.lin0721.linmusic.feature.search.domain.SearchType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.security.KeyPairGenerator
import java.util.Base64

@OptIn(ExperimentalCoroutinesApi::class)
class SearchSuggestAlbumCoverTest {

    private val scheduler = TestCoroutineScheduler()

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher(scheduler))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(
        repository: SearchRepository = AlbumCoverStubSearchRepository(),
        userPreferences: UserPreferences = UserPreferences(InMemoryPreferencesStore()),
        platformSearchRouter: PlatformSearchRouter? = null,
        platformAlbumRepository: PlatformAlbumRepository? = null
    ): SearchViewModel {
        val store = InMemoryPreferencesStore()
        val likes = FakeSongLikeRepository()
        val playlistRepository = FakePlaylistRepository()
        val externalStore = PlaylistExternalTrackStore(store)
        return SearchViewModel(
            repository = repository,
            historyPreferences = SearchHistoryPreferences(store),
            playerManager = FakePlaybackController(),
            userPreferences = userPreferences,
            resourceProvider = testResourceProvider,
            songCollectDelegate = SongCollectDelegate(
                userPlaylistRepository = FakeUserPlaylistRepository(),
                playlistRepository = playlistRepository,
                songLikeRepository = likes,
                createPlaylistAndAddSongUseCase = CreatePlaylistAndAddSongUseCase(
                    FakeCreateRepository(), playlistRepository, PlaylistMutationBus()
                ),
                userPreferences = userPreferences,
                resourceProvider = testResourceProvider,
                externalStore = externalStore,
                externalSongLikes = ExternalSongLikes(externalStore, userPreferences) { emptyList() }
            ),
            loadLikedSongIdsUseCase = LoadLikedSongIdsUseCase(userPreferences, likes),
            songLikeRepository = likes,
            syncProfileAfterLoginUseCase = SyncProfileAfterLoginUseCase(userPreferences, FakeAuthRepository()),
            settingsPreferences = SettingsPreferences(store),
            platformSearchRouter = platformSearchRouter,
            platformAlbumRepository = platformAlbumRepository
        )
    }

    @Test
    fun `酷狗联想专辑 coverUrl 在仓储层与 SearchViewModel 直接透传`() = runTest(scheduler) {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "status": 1,
                      "error_code": 0,
                      "data": {
                        "AlbumTip": [
                          {
                            "albumid": "8801",
                            "albumname": "七里香",
                            "singername": "周杰伦",
                            "img": "http://imge.kugou.com/stdmusic/{size}/20240101/album8801.jpg",
                            "HintInfo": "七里香"
                          }
                        ]
                      }
                    }
                    """.trimIndent()
                )
            )
            val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()
            val publicKeyPem = "-----BEGIN PUBLIC KEY-----\n" +
                Base64.getEncoder().encodeToString(keyPair.public.encoded) +
                "\n-----END PUBLIC KEY-----"
            val baseUrl = server.url("/").toString().trimEnd('/')
            val store = InMemoryPreferencesStore()
            val prefs = UserPreferences(store)
            prefs.upsertPlatformAccount(
                StoredAccount(uid = 9L, platform = MusicPlatform.KUGOU, platformUid = "9", credentials = mapOf("token" to "t")),
                activate = true
            )
            prefs.setCurrentPlatform(MusicPlatform.KUGOU)
            val deviceStore = KugouDeviceStore(store).apply {
                getOrCreateDeviceIdentity()
                updateDfid("dfid_test")
            }
            val config = KugouConfig(
                initialMode = KugouClientMode.LITE,
                gatewayBaseUrl = baseUrl,
                baseUrlRewriter = { baseUrl },
                overridePublicKeyPem = publicKeyPem
            )
            val kugouRepo = KugouPlatformSearchRepository(
                KugouSearchService(config, KugouGatewayClient(config, deviceStore, prefs))
            )
            val expectedCover = "https://imge.kugou.com/stdmusic/400/20240101/album8801.jpg"
            val unifiedList = kugouRepo.getSuggestions(MusicPlatform.KUGOU, "七里香").first().getOrThrow()
            val unifiedAlbum = unifiedList.filterIsInstance<UnifiedSearchSuggestion.AlbumMatch>().single()
            assertEquals(expectedCover, unifiedAlbum.coverUrl)

            val fakeKugouRepo = object : PlatformSearchRepository {
                override fun search(platform: MusicPlatform, keyword: String, type: UnifiedSearchType, offset: Int, limit: Int) =
                    flowOf(Result.success(UnifiedSearchPageResult(platform, emptyList(), 0, false, 0)))
                override fun getHotSearches(platform: MusicPlatform) = flowOf(Result.success(emptyList<UnifiedHotSearch>()))
                override fun getDefaultSearchKeyword(platform: MusicPlatform) = flowOf(Result.success(""))
                override fun getSuggestions(platform: MusicPlatform, keyword: String) = flowOf(Result.success(unifiedList))
            }
            val albumRepo = AlbumCoverRecordingAlbumRepo()
            val vm = createViewModel(
                userPreferences = prefs,
                platformSearchRouter = PlatformSearchRouter(AlbumCoverStubPlatformSearchRepo(), fakeKugouRepo),
                platformAlbumRepository = albumRepo
            )
            advanceUntilIdle()

            vm.activateSearch()
            vm.updateQuery("七里香")
            advanceUntilIdle()

            val albumSuggestion = vm.inputState.value.currentSuggestions.filterIsInstance<SearchSuggestion.AlbumMatch>().single()
            assertEquals(AlbumId.kugou("8801").toDeterministicLegacyId(), albumSuggestion.id)
            assertEquals(expectedCover, albumSuggestion.coverUrl)
            assertTrue(albumRepo.requestedIds.isEmpty())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `网易云联想专辑如果接口返回 picUrl 或 blurPicUrl 直接透传`() = runTest {
        val prefs = UserPreferences(InMemoryPreferencesStore())
        val api = object : SearchApi {
            override suspend fun getSearchDefaultKeyword(body: EmptyBody) = error("unused")
            override suspend fun getHotSearchDetail(body: EmptyBody) = error("unused")
            override suspend fun cloudSearch(body: CloudSearchRequest): CloudSearchResponse = error("unused")
            override suspend fun searchVoices(body: VoiceSearchRequest): VoiceSearchResponse = error("unused")
            override suspend fun getHighQualityTags(body: EmptyBody): HighQualityTagsResponse = error("unused")
            override suspend fun getHighQualityPlaylists(body: HighQualityPlaylistRequest): HighQualityPlaylistResponse = error("unused")
            override suspend fun getSearchSuggest(body: SearchSuggestRequest) = SearchSuggestResponse(200, null)
            override suspend fun getSearchSuggestMobile(body: SearchSuggestMobileRequest) = SearchSuggestMobileResponse(200, null)
            override suspend fun searchLyrics(body: LyricSearchRequest): LyricSearchResponse = error("unused")
            override suspend fun getSearchSuggestWeb(body: SearchSuggestRequest) = SearchSuggestWebResponse(
                code = 200,
                result = SearchSuggestWebResult(
                    albums = listOf(
                        SuggestAlbum(id = 1L, name = "专辑A", artist = SuggestArtist(10L, "歌手A"), picUrl = "https://img/a.jpg"),
                        SuggestAlbum(id = 2L, name = "专辑B", artist = SuggestArtist(11L, "歌手B"), picUrl = " ", blurPicUrl = "https://img/b.jpg")
                    )
                )
            )
        }
        val repo = SearchRepositoryImpl(api, ContentFilter(prefs), testOfflineFallback())
        val neteaseRepo = NeteasePlatformSearchRepository(repo)

        val suggestions = repo.getSuggestions("专辑").first().getOrThrow()
            .filterIsInstance<SearchSuggestion.AlbumMatch>()
        assertEquals(listOf("https://img/a.jpg", "https://img/b.jpg"), suggestions.map { it.coverUrl })

        val unified = neteaseRepo.getSuggestions(MusicPlatform.NETEASE, "专辑").first().getOrThrow()
            .filterIsInstance<UnifiedSearchSuggestion.AlbumMatch>()
        assertEquals(listOf("https://img/a.jpg", "https://img/b.jpg"), unified.map { it.coverUrl })
    }

    @Test
    fun `网易云联想专辑封面为空时先立即产出联想列表，再异步补全封面并写入缓存`() = runTest(scheduler) {
        val searchRepo = AlbumCoverStubSearchRepository { keyword ->
            when (keyword) {
                "周" -> listOf(
                    SearchSuggestion.AlbumMatch(id = 101L, text = "叶惠美", artistName = "周杰伦"),
                    SearchSuggestion.AlbumMatch(id = 102L, text = "范特西", artistName = "周杰伦")
                )
                "周杰伦" -> listOf(
                    SearchSuggestion.AlbumMatch(id = 101L, text = "叶惠美", artistName = "周杰伦"),
                    SearchSuggestion.AlbumMatch(id = 102L, text = "范特西", artistName = "周杰伦")
                )
                else -> emptyList()
            }
        }
        val gate101 = CompletableDeferred<Result<UnifiedAlbumDetail>>()
        val gate102 = CompletableDeferred<Result<UnifiedAlbumDetail>>()
        val albumRepo = AlbumCoverRecordingAlbumRepo { albumId ->
            when (albumId.rawId) {
                "101" -> gate101.await()
                "102" -> gate102.await()
                else -> Result.failure(IllegalStateException("unexpected"))
            }
        }
        val vm = createViewModel(repository = searchRepo, platformAlbumRepository = albumRepo)
        advanceUntilIdle()

        vm.activateSearch()
        vm.updateQuery("周")
        advanceTimeBy(301)
        runCurrent()

        // 先不阻塞立即展示联想结果，封面暂为空
        val initialAlbums = vm.inputState.value.currentSuggestions.filterIsInstance<SearchSuggestion.AlbumMatch>()
        assertEquals(2, initialAlbums.size)
        assertEquals(listOf("", ""), initialAlbums.map { it.coverUrl })

        // 101 成功，102 失败，互不影响且失败不缓存
        gate101.complete(Result.success(UnifiedAlbumDetail(AlbumId.netease(101L), "叶惠美", coverUrl = "https://cover/101.jpg")))
        gate102.complete(Result.failure(RuntimeException("network error")))
        advanceUntilIdle()

        val enrichedAlbums = vm.inputState.value.currentSuggestions.filterIsInstance<SearchSuggestion.AlbumMatch>()
        assertEquals("https://cover/101.jpg", enrichedAlbums.first { it.id == 101L }.coverUrl)
        assertEquals("", enrichedAlbums.first { it.id == 102L }.coverUrl)
        assertEquals(1, albumRepo.countFor("101"))
        assertEquals(1, albumRepo.countFor("102"))

        // 再次联想同一专辑：101 命中缓存不重复请求；102 失败未缓存会重新请求
        val retry102 = CompletableDeferred<Result<UnifiedAlbumDetail>>()
        albumRepo.responder = { albumId ->
            when (albumId.rawId) {
                "102" -> retry102.await()
                else -> Result.failure(IllegalStateException("should hit cache for ${albumId.rawId}"))
            }
        }
        vm.updateQuery("周杰伦")
        advanceTimeBy(301)
        runCurrent()

        val cachedImmediately = vm.inputState.value.currentSuggestions.filterIsInstance<SearchSuggestion.AlbumMatch>()
        assertEquals("https://cover/101.jpg", cachedImmediately.first { it.id == 101L }.coverUrl)
        assertEquals("", cachedImmediately.first { it.id == 102L }.coverUrl)
        assertEquals(1, albumRepo.countFor("101"))

        retry102.complete(Result.success(UnifiedAlbumDetail(AlbumId.netease(102L), "范特西", coverUrl = "https://cover/102.jpg")))
        advanceUntilIdle()

        val afterRetry = vm.inputState.value.currentSuggestions.filterIsInstance<SearchSuggestion.AlbumMatch>()
        assertEquals("https://cover/102.jpg", afterRetry.first { it.id == 102L }.coverUrl)
        assertEquals(1, albumRepo.countFor("101"))
        assertEquals(2, albumRepo.countFor("102"))
    }

    @Test
    fun `查询变更时旧的封面补全结果被取消且不会污染新查询`() = runTest(scheduler) {
        val searchRepo = AlbumCoverStubSearchRepository { keyword ->
            when (keyword) {
                "旧" -> listOf(SearchSuggestion.AlbumMatch(id = 201L, text = "旧专辑", artistName = "歌手A"))
                "新" -> listOf(SearchSuggestion.AlbumMatch(id = 202L, text = "新专辑", artistName = "歌手B"))
                else -> emptyList()
            }
        }
        val oldGate = CompletableDeferred<Result<UnifiedAlbumDetail>>()
        val newGate = CompletableDeferred<Result<UnifiedAlbumDetail>>()
        val albumRepo = AlbumCoverRecordingAlbumRepo { albumId ->
            when (albumId.rawId) {
                "201" -> oldGate.await()
                "202" -> newGate.await()
                else -> Result.failure(IllegalStateException("unexpected"))
            }
        }
        val vm = createViewModel(repository = searchRepo, platformAlbumRepository = albumRepo)
        advanceUntilIdle()

        vm.activateSearch()
        vm.updateQuery("旧")
        advanceTimeBy(301)
        runCurrent()
        assertEquals(1, albumRepo.countFor("201"))

        // 在旧封面请求挂起期间切换到新查询
        vm.updateQuery("新")
        oldGate.complete(Result.success(UnifiedAlbumDetail(AlbumId.netease(201L), "旧专辑", coverUrl = "https://cover/201.jpg")))
        advanceTimeBy(301)
        runCurrent()

        val newInitial = vm.inputState.value.currentSuggestions.filterIsInstance<SearchSuggestion.AlbumMatch>()
        assertEquals(listOf(202L), newInitial.map { it.id })
        assertEquals(listOf(""), newInitial.map { it.coverUrl })

        newGate.complete(Result.success(UnifiedAlbumDetail(AlbumId.netease(202L), "新专辑", coverUrl = "https://cover/202.jpg")))
        advanceUntilIdle()

        val newFinal = vm.inputState.value.currentSuggestions.filterIsInstance<SearchSuggestion.AlbumMatch>()
        assertEquals(listOf(202L), newFinal.map { it.id })
        assertEquals(listOf("https://cover/202.jpg"), newFinal.map { it.coverUrl })
        assertEquals("新", vm.inputState.value.suggestionQuery)
    }
}

private class AlbumCoverStubSearchRepository(
    private val suggestionsProvider: (String) -> List<SearchSuggestion> = { emptyList() }
) : SearchRepository {
    override fun getDefaultSearchKeyword(): Flow<Result<String>> = flowOf(Result.success(""))
    override fun search(keyword: String, type: SearchType, offset: Int, limit: Int): Flow<Result<SearchPageResult>> =
        flowOf(Result.success(SearchPageResult(emptyList(), 0, false, 0)))
    override fun getHotSearches(): Flow<Result<List<HotSearch>>> = flowOf(Result.success(emptyList()))
    override fun getPlaylistTags(): Flow<Result<List<PlaylistTag>>> = flowOf(Result.success(emptyList()))
    override fun getSuggestions(keyword: String): Flow<Result<List<SearchSuggestion>>> =
        flowOf(Result.success(suggestionsProvider(keyword)))
    override fun getPlaylistsByCategory(category: String, cursor: Long, limit: Int): Flow<Result<PlaylistCategoryPage>> =
        flowOf(Result.failure(UnsupportedOperationException()))
}

private class AlbumCoverStubPlatformSearchRepo : PlatformSearchRepository {
    override fun search(platform: MusicPlatform, keyword: String, type: UnifiedSearchType, offset: Int, limit: Int) =
        flowOf(Result.success(UnifiedSearchPageResult(platform, emptyList(), 0, false, 0)))
    override fun getHotSearches(platform: MusicPlatform) = flowOf(Result.success(emptyList<UnifiedHotSearch>()))
    override fun getSuggestions(platform: MusicPlatform, keyword: String) =
        flowOf(Result.success(emptyList<UnifiedSearchSuggestion>()))
    override fun getDefaultSearchKeyword(platform: MusicPlatform) = flowOf(Result.success(""))
}

private class AlbumCoverRecordingAlbumRepo(
    var responder: suspend (AlbumId) -> Result<UnifiedAlbumDetail> = {
        Result.failure(UnsupportedOperationException())
    }
) : PlatformAlbumRepository {
    val requestedIds = mutableListOf<AlbumId>()

    fun countFor(rawId: String): Int = requestedIds.count { it.rawId == rawId }

    override fun getAlbumDetail(albumId: AlbumId): Flow<Result<UnifiedAlbumDetail>> = flow {
        requestedIds += albumId
        emit(responder(albumId))
    }

    override fun getAlbumSongs(albumId: AlbumId, offset: Int, limit: Int): Flow<Result<List<UnifiedTrack>>> =
        flowOf(Result.success(emptyList()))

    override fun subscribeAlbum(albumId: AlbumId, subscribe: Boolean): Flow<Result<Unit>> =
        flowOf(Result.success(Unit))
}
