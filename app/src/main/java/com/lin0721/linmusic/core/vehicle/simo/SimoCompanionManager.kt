package com.lin0721.linmusic.core.vehicle.simo

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import com.lin0721.linmusic.MainActivity
import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.core.model.Track
import com.lin0721.linmusic.core.player.CurrentTrackLike
import com.lin0721.linmusic.core.player.PlayMode
import com.lin0721.linmusic.core.player.PlayerManager
import com.lin0721.linmusic.core.player.QueueItem
import com.lin0721.linmusic.core.player.data.PlaybackRepository
import com.lin0721.linmusic.core.player.domain.LyricLine
import com.lin0721.linmusic.feature.playlist.data.PlaylistRepository
import com.lin0721.linmusic.feature.search.data.SearchRepository
import com.lin0721.linmusic.feature.search.domain.SearchResultItem
import com.lin0721.linmusic.feature.search.domain.SearchType
import kmp.buquee.simo.companion.sdk.AdapterClient
import kmp.buquee.simo.companion.sdk.AppearancePolicy
import kmp.buquee.simo.companion.sdk.DiagnosticsLog
import kmp.buquee.simo.companion.sdk.ExtensionsClient
import kmp.buquee.simo.companion.sdk.PlayPermit
import kmp.buquee.simo.companion.sdk.PlaybackClient
import kmp.buquee.simo.companion.sdk.PlaybackFacts
import kmp.buquee.simo.companion.sdk.SdkLog
import kmp.buquee.simo.companion.sdk.TimedTextTrack
import kmp.buquee.simo.companion.sdk.Wire
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext

private const val TAG = "SimoCompanion"

/**
 * 严格遵循小宇宙 Simo Companion SDK 1.2.1 官方接入规范的进程级管理器：
 * - 严格按 CompanionIntegration.java 使用唯一 PlayPermit 状态机门控本地出声，无前台自动抢占。
 * - 所有 Binder、缓存、请求在串行 HandlerThread worker 执行；播放器与 UI 操作回主线程。
 * - invalidated() 仅同步关本地许可，不做 IO/Binder；disconnected/revoked/focus<0 立即真实停声并上报。
 */
object SimoCompanionManager {

    const val ADAPTER_CAPS =
        Wire.AdapterCaps.ADAPT_CHROME or
            Wire.AdapterCaps.ADAPT_THEME or
            Wire.AdapterCaps.ADAPT_BACKGROUND or
            Wire.AdapterCaps.ADAPT_WINDOW_OPACITY or
            Wire.AdapterCaps.SUPPORTS_DIAGNOSTICS or
            Wire.AdapterCaps.ADAPT_FULLSCREEN

    const val PLAYBACK_CAPS =
        Wire.PlaybackCaps.PLAY_PAUSE or
            Wire.PlaybackCaps.SKIP or
            Wire.PlaybackCaps.SEEK or
            Wire.PlaybackCaps.STOP or
            Wire.PlaybackCaps.LYRICS or
            Wire.PlaybackCaps.FAVORITE or
            Wire.PlaybackCaps.SEARCH or
            Wire.PlaybackCaps.REPEAT or
            Wire.PlaybackCaps.SHUFFLE or
            Wire.PlaybackCaps.ART or
            Wire.PlaybackCaps.QUEUE or
            Wire.PlaybackCaps.LIBRARY_UI or
            Wire.PlaybackCaps.FAVORITES_PLAY or
            Wire.PlaybackCaps.SEARCH_PLAY

    const val SUPPORTED_PLAY_MODES =
        Wire.PlayMode.MASK_SINGLE_LOOP or
            Wire.PlayMode.MASK_SHUFFLE or
            Wire.PlayMode.MASK_LIST_LOOP

    private data class PendingSeatRequest(
        val title: String,
        val artist: String,
        val artUri: String,
        val durationMs: Long
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val coroutineErrorHandler = CoroutineExceptionHandler { _, throwable ->
        AppLogger.w(TAG, "SimoCompanion 协程异常已拦截", throwable)
    }
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + coroutineErrorHandler)

    private inline fun postWorkerSafely(crossinline block: () -> Unit) {
        workerHandler?.post {
            runCatching { block() }.onFailure { AppLogger.w(TAG, "SimoWorker 异常已拦截", it) }
        }
    }

    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null

    private var appContext: Context? = null
    private var adapterClient: AdapterClient? = null
    private var playbackClient: PlaybackClient? = null
    private var extensionsClient: ExtensionsClient? = null
    private var diagnosticsLog: DiagnosticsLog? = null
    private val permit = PlayPermit()
    private val focusCooldown = SimoCooldownGuard(cooldownMs = FOCUS_LOSS_COOLDOWN_MS)

    private val _appearancePolicy = MutableStateFlow<AppearancePolicy?>(null)
    val appearancePolicy: StateFlow<AppearancePolicy?> = _appearancePolicy.asStateFlow()

    private val _hostActive = MutableStateFlow(false)
    val hostActive: StateFlow<Boolean> = _hostActive.asStateFlow()

    private val _openLibraryRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val openLibraryRequests: SharedFlow<Unit> = _openLibraryRequests.asSharedFlow()

    private val _openSearchRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val openSearchRequests: SharedFlow<Unit> = _openSearchRequests.asSharedFlow()

    @Volatile
    private var pendingSeatRequest: PendingSeatRequest? = null

    @Volatile
    private var activePendingRequestId: String? = null

    @Volatile
    private var isStarted = false

    @Volatile
    private var isHostInstalled = false

    @Volatile
    private var onGrantPlayCallback: (() -> Unit)? = null

    @Volatile
    private var onForcePauseCallback: (() -> Unit)? = null

    @Volatile
    private var onDuckChangedCallback: ((Boolean) -> Unit)? = null

    @Volatile
    private var lastReportedMediaId: String = ""

    @Volatile
    private var lastReportedTitle: String = ""

    @Volatile
    private var lastReportedArtist: String = ""

    @Volatile
    private var lastReportedAlbum: String = ""

    @Volatile
    private var lastReportedArtUri: String = ""

    @Volatile
    private var lastLrcMediaId: String = ""

    @Volatile
    private var lastLrcText: String = ""

    @Volatile
    private var timedTextRevision: Long = 0L

    @Volatile
    private var lastTimedTextTrack: TimedTextTrack? = null

    @Volatile
    private var lyricBarEnabled: Boolean = true

    private var observationJob: Job? = null
    private var heartbeatJob: Job? = null
    private var fullscreenHandler: ((Boolean, (Int, String?) -> Unit) -> Unit)? = null

    fun isHostInstalledNow(context: Context): Boolean {
        if (isHostInstalled) return true
        val installed = isHostPackageInstalled(context.applicationContext)
        if (installed) isHostInstalled = true
        return installed
    }

    const val FOCUS_LOSS_COOLDOWN_MS = 5_000L

    /**
     * 只读许可检查：非小宇宙环境直接允许自动续播；小宇宙 Host 已安装时，
     * 仅在当前仍持有有效 PlayPermit 且不在 revoked/AUDIOFOCUS_LOSS 5 秒冷却期内时才允许自动续播，
     * 严禁绕过许可或主动抢焦点。
     */
    fun canAutoResumePlayback(): Boolean = !isHostInstalled || (permit.allowed() && !focusCooldown.isInCooldown())

    fun isJiyueOrHostEnvironment(context: Context): Boolean {
        if (isHostInstalled) return true
        val brand = "${Build.BRAND} ${Build.MANUFACTURER} ${Build.MODEL} ${Build.PRODUCT} ${Build.DEVICE}".lowercase()
        return brand.contains("jidu") || brand.contains("jiyue") || brand.contains("roboy") ||
            brand.contains("venus") || isHostPackageInstalled(context)
    }

    private fun isHostPackageInstalled(context: Context): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    Wire.CompanionProtocol.HOST_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(Wire.CompanionProtocol.HOST_PACKAGE, 0)
            }
            true
        }.getOrDefault(false)
    }

    fun registerFullscreenHandler(handler: ((Boolean, (Int, String?) -> Unit) -> Unit)?) {
        fullscreenHandler = handler
    }

    fun registerLocalPlayerControl(onGrantPlay: (() -> Unit)?, onForcePause: (() -> Unit)?) {
        onGrantPlayCallback = onGrantPlay
        onForcePauseCallback = onForcePause
    }

    fun registerDuckControl(onDuckChanged: ((Boolean) -> Unit)?) {
        onDuckChangedCallback = onDuckChanged
    }

    /**
     * 严格对齐 CompanionIntegration.beforeNativePlay：
     * - 未安装小宇宙 Host：直接放行。
     * - 已持有有效 PlayPermit：直接放行。
     * - 未持有许可：先拦截本地出声，由 PlayPermit.beforePlay + beginRequest 发起会话申请，
     *   待 Host 回调 granted() 后在主线程触发重放，超时则 reject + cancelRequest。
     */
    fun allowLocalPlaybackOrRequestSession(
        mediaId: String,
        title: String,
        artist: String,
        album: String,
        artUri: String,
        durationMs: Long
    ): Boolean {
        if (!isHostInstalled) return true
        if (permit.allowed()) return true

        val replayAction = Runnable {
            mainHandler.post {
                if (permit.allowed()) {
                    onGrantPlayCallback?.invoke()
                }
            }
        }
        if (permit.beforePlay(replayAction)) return true

        dispatchSessionRequest(title = title, artist = artist, artUri = artUri, durationMs = durationMs)
        return false
    }

    /**
     * 方案 B（前台接管）：仅在用户主动将 Melodia 切回前台（MainActivity.onResume）时调用。
     * - 未安装小宇宙 Host、已持有有效许可、已有在途请求、处于 revoked/AUDIOFOCUS_LOSS 5s 冷却期或无当前曲目时直接跳过；
     * - 仅向小宇宙申请会话以接管 Dock、方向盘滚轮与语音播控权，回调不自动出声（保持当前暂停态，等用户点击播放或按滚轮/语音播放）。
     */
    fun reclaimSessionOnForeground() {
        if (!isHostInstalled) return
        if (permit.allowed() || permit.hasPending() || focusCooldown.isInCooldown()) return
        val pm = resolvePlayerManager() ?: return
        val track = pm.currentTrack.value ?: return
        val title = track.mediaMetadata.title?.toString().orEmpty()
        val artist = track.mediaMetadata.artist?.toString().orEmpty()
        val artUri = track.mediaMetadata.artworkUri?.toString().orEmpty()
        val durationMs = pm.duration.value.coerceAtLeast(0L)

        // 传入空动作：只接管会话、更新 Dock 与语音/滚轮路由，不擅自自动出声
        val noAutoPlayAction = Runnable {
            AppLogger.i(TAG, "前台接管小宇宙会话成功（保持暂停态，待用户/滚轮/语音触发播放）")
        }
        if (permit.beforePlay(noAutoPlayAction)) return
        dispatchSessionRequest(title = title, artist = artist, artUri = artUri, durationMs = durationMs)
    }

    private fun dispatchSessionRequest(
        title: String,
        artist: String,
        artUri: String,
        durationMs: Long
    ) {
        val pm = resolvePlayerManager()
        val pmTrack = pm?.currentTrack?.value
        val resolved = PendingSeatRequest(
            title = title.ifBlank { pmTrack?.mediaMetadata?.title?.toString().orEmpty() }.ifBlank { "Melodia" },
            artist = artist.ifBlank { pmTrack?.mediaMetadata?.artist?.toString().orEmpty() },
            artUri = filterHttpArtUri(artUri.ifBlank { pmTrack?.mediaMetadata?.artworkUri?.toString().orEmpty() }),
            durationMs = durationMs.takeIf { it > 0L } ?: (pm?.duration?.value ?: 0L).coerceAtLeast(0L)
        )
        val resolvedPlayMode = pm?.playMode?.value ?: PlayMode.LIST_LOOP

        postWorkerSafely {
            val client = playbackClient ?: run {
                pendingSeatRequest = resolved
                return@postWorkerSafely
            }
            if (!client.isConnected) {
                pendingSeatRequest = resolved
                client.connect()
                AppLogger.i(TAG, "小宇宙通道尚未连接，已暂存会话申请 title=${resolved.title}")
                return@postWorkerSafely
            }
            pendingSeatRequest = null
            sendSeatRequestOnWorker(client, resolved, resolvedPlayMode)
        }
    }

    private fun sendSeatRequestOnWorker(
        client: PlaybackClient,
        req: PendingSeatRequest,
        playMode: PlayMode
    ) {
        val reqId = permit.beginRequest() ?: return
        activePendingRequestId = reqId
        val extras = Bundle().apply {
            putString(Wire.PlaybackProtocol.EXTRA_STARTED_BY, "COMPANION_UI")
            putString(Wire.PlaybackProtocol.EXTRA_PRIMARY_KIND, "audio")
            if (req.artUri.isNotBlank()) {
                putString(Wire.PlaybackProtocol.EXTRA_ART_URI, req.artUri)
            }
            putInt(Wire.PlaybackProtocol.EXTRA_PLAY_MODE, mapPlayModeToWire(playMode))
            putInt(Wire.PlaybackProtocol.EXTRA_SUPPORTED_PLAY_MODES, SUPPORTED_PLAY_MODES)
        }
        val result = client.request(
            reqId,
            req.title,
            req.artist,
            req.durationMs,
            PLAYBACK_CAPS,
            Wire.MediaKind.AUDIO,
            0,
            extras
        )
        AppLogger.i(TAG, "发起小宇宙会话申请 reqId=$reqId result=$result")
        if (result != Wire.ResultCode.OK && result != Wire.ResultCode.NOOP) {
            if (activePendingRequestId == reqId) activePendingRequestId = null
            permit.reject(reqId)
            return
        }
        val timeoutMs = Wire.Timing.acquireDeadline + Wire.Timing.silenceConfirmDeadline
        workerHandler?.postDelayed({
            runCatching {
                if (permit.reject(reqId)) {
                    if (activePendingRequestId == reqId) activePendingRequestId = null
                    client.cancelRequest(reqId)
                }
            }
        }, timeoutMs)
    }

    /**
     * 严格对齐 CompanionIntegration.cancelPlayIntent：
     * 用户显式暂停或停止时取消等待中的播放许可，防止晚到的 granted() 自动起播。
     */
    fun cancelPlayIntent() {
        pendingSeatRequest = null
        val staleReqId = activePendingRequestId
        activePendingRequestId = null
        if (permit.hasPending()) {
            permit.cancelPending()
        }
        if (!staleReqId.isNullOrBlank()) {
            postWorkerSafely {
                runCatching { playbackClient?.cancelRequest(staleReqId) }
            }
        }
    }

    @Synchronized
    fun ensureStarted(context: Context) {
        if (isStarted) return
        val app = context.applicationContext
        appContext = app
        isHostInstalled = isHostPackageInstalled(app)
        isStarted = true
        com.lin0721.linmusic.core.log.CarDiagnostics.record("SIMO", "Host检测 installed=$isHostInstalled")

        if (!isHostInstalled) {
            AppLogger.i(TAG, "未检测到小宇宙 Host (${Wire.CompanionProtocol.HOST_PACKAGE})，保持普通模式")
            return
        }

        val thread = HandlerThread("SimoCompanionWorker").apply { start() }
        val worker = Handler(thread.looper)
        workerThread = thread
        workerHandler = worker

        worker.post {
            initClientsOnWorker(app, worker)
        }
        startObservingPlayer()
    }

    private fun initClientsOnWorker(app: Context, worker: Handler) {
        runCatching {
            val log = DiagnosticsLog(app)
            diagnosticsLog = log
            SdkLog.install(log)

            val adapter = AdapterClient(
                app,
                worker,
                Wire.CompanionProtocol.HOST_PACKAGE,
                ADAPTER_CAPS,
                "melodia_simo_policy_v1",
                object : AdapterClient.Listener {
                    override fun policy(value: Bundle, cached: Boolean) {
                        val parsed = AppearancePolicy(value)
                        _hostActive.value = true
                        _appearancePolicy.value = parsed
                        ensureExtensionsConnectedOnWorker()
                        if (!cached) {
                            reportPolicyAppliedOnWorker(parsed)
                        }
                    }

                    override fun diagnostics(value: Bundle, cached: Boolean) {
                        log.policy(value)
                    }

                    override fun lifecycle(id: String, command: String, args: Bundle) {
                        adapterClient?.acknowledge(id, Wire.ResultCode.DENIED, reasonBundle("unsupported_command"))
                    }

                    override fun windowFullscreen(id: String, enabled: Boolean) {
                        val epoch = adapterClient?.callbackEpoch() ?: return
                        mainHandler.post {
                            if (epoch != adapterClient?.callbackEpoch()) return@post
                            val handler = fullscreenHandler
                            if (handler != null) {
                                handler(enabled) { code, why ->
                                    worker.post {
                                        if (epoch != adapterClient?.callbackEpoch()) return@post
                                        val detail = reasonBundle(why).apply { putString("phase", "completed") }
                                        adapterClient?.acknowledge(id, code, detail)
                                    }
                                }
                            } else {
                                worker.post {
                                    if (epoch != adapterClient?.callbackEpoch()) return@post
                                    val detail = reasonBundle("no_foreground_window").apply {
                                        putString("phase", "completed")
                                    }
                                    adapterClient?.acknowledge(id, Wire.ResultCode.DENIED, detail)
                                }
                            }
                        }
                    }

                    override fun failure(reason: String) {
                        AppLogger.w(TAG, "AdapterClient failure: $reason")
                    }
                }
            )
            adapterClient = adapter

            val playback = PlaybackClient(
                app,
                worker,
                Wire.CompanionProtocol.HOST_PACKAGE,
                object : PlaybackClient.Listener {
                    override fun connected() {
                        AppLogger.i(TAG, "小宇宙 PlaybackClient 已连接")
                        com.lin0721.linmusic.core.log.CarDiagnostics.record("SIMO", "PlaybackClient 已连接")
                        setLaunchComponent(app)
                        val queued = pendingSeatRequest
                        if (queued != null && !permit.allowed()) {
                            pendingSeatRequest = null
                            val mode = resolvePlayerManager()?.playMode?.value ?: PlayMode.LIST_LOOP
                            playbackClient?.let { sendSeatRequestOnWorker(it, queued, mode) }
                        }
                    }

                    override fun invalidated() {
                        // 严格对齐官方规范：invalidated() 可能在 Binder/主线程触发，仅同步关许可，不做 IO/Binder
                        permit.invalidate()
                    }

                    override fun disconnected() {
                        com.lin0721.linmusic.core.log.CarDiagnostics.record("SIMO", "PlaybackClient 已断开")
                        permit.invalidate()
                        stopHeartbeat()
                        forcePauseOnMain()
                    }

                    override fun granted(request: String, session: String) {
                        AppLogger.i(TAG, "小宇宙播放会话已授权: session=$session")
                        com.lin0721.linmusic.core.log.CarDiagnostics.record("SIMO", "PlayPermit 已授权")
                        com.lin0721.linmusic.core.log.CarDiagnostics.releaseStartupWait()
                        if (activePendingRequestId == request) activePendingRequestId = null
                        val action = permit.grant(request, session)
                        if (action != null) {
                            setLaunchComponent(app)
                            startHeartbeat()
                            action.run()
                            mainScope.launch {
                                if (permit.allowed()) {
                                    reportCurrentSnapshotOnMain(session, forceMetadata = true)
                                }
                            }
                            pushCachedLrcOnWorker(session)
                            pushCachedTimedTextOnWorker(session)
                        } else {
                            // 快速切歌时可能已有更新的会话申请在途或已授权：绝不误停新歌或误释放新会话
                            if (permit.allowed() || permit.hasPending()) {
                                AppLogger.i(TAG, "忽略过期会话授权（已有新请求或有效会话）: req=$request session=$session")
                                return
                            }
                            // 播放意图已取消：确保停声、上报 PAUSED 并释放会话
                            mainScope.launch {
                                if (permit.allowed() || permit.hasPending()) return@launch
                                onForcePauseCallback?.invoke()
                                resolvePlayerManager()?.pause()
                                reportFactsForSessionOnMain(session, Wire.ReportedState.PAUSED)
                                postWorkerSafely {
                                    if (!permit.allowed() && !permit.hasPending()) {
                                        playbackClient?.release("cancelled_intent")
                                    }
                                }
                            }
                        }
                    }

                    override fun rejected(request: String, code: Int, message: String?) {
                        AppLogger.w(TAG, "小宇宙播放会话被拒绝: code=$code msg=$message")
                        com.lin0721.linmusic.core.log.CarDiagnostics.record("SIMO", "PlayPermit 拒绝 code=$code msg=${message.orEmpty()}")
                        permit.reject(request)
                        forcePauseOnMain()
                    }

                    override fun revoked(session: String, reason: Int, message: String?) {
                        AppLogger.i(TAG, "小宇宙播放会话被回收: reason=$reason msg=$message")
                        com.lin0721.linmusic.core.log.CarDiagnostics.record("SIMO", "PlayPermit 回收 reason=$reason")
                        permit.dropSession()
                        focusCooldown.trigger()
                        stopHeartbeat()
                        mainScope.launch {
                            onDuckChangedCallback?.invoke(false)
                            onForcePauseCallback?.invoke()
                            resolvePlayerManager()?.pause()
                            reportFactsForSessionOnMain(session, Wire.ReportedState.PAUSED)
                        }
                    }

                    override fun command(session: String, id: String, command: String, args: Bundle?) {
                        AppLogger.i(TAG, "收到小宇宙指令: cmd=$command")
                        val pm = resolvePlayerManager()
                        val isToggle = command == Wire.CompanionCommand.PLAY_PAUSE
                        // StateFlow.value 线程安全，绝不直接跨线程访问 ExoPlayer
                        val currentlyPlaying = pm?.isPlaying?.value == true || pm?.playWhenReady?.value == true
                        val startsOutput = command == Wire.CompanionCommand.PLAY ||
                            command == Wire.CompanionCommand.REPLAY ||
                            (isToggle && !currentlyPlaying)
                        val isStopOrPause = command == Wire.CompanionCommand.PAUSE ||
                            command == Wire.CompanionCommand.STOP ||
                            (isToggle && currentlyPlaying)

                        // 严格对齐悦听 & 官方 CompanionIntegration：过期 session 播放命令返回 STALE
                        if (startsOutput && !permit.allowCommandPlay(session)) {
                            AppLogger.w(TAG, "拒绝过期会话播放指令: cmd=$command")
                            val stale = reasonBundle("stale_session").apply { putString("phase", "completed") }
                            playbackClient?.acknowledge(id, Wire.ResultCode.STALE, stale)
                            return
                        }

                        if (isStopOrPause) {
                            cancelPlayIntent()
                        } else if (!session.isNullOrBlank()) {
                            if (!permit.allowed()) permit.authorizeAction(session)
                            playbackClient?.adoptActionSession(session)
                            startHeartbeat()
                        }

                        val received = reasonBundle(null).apply { putString("phase", "received") }
                        playbackClient?.acknowledge(id, Wire.ResultCode.OK, received)

                        handleHostCommand(session, id, command, args)
                    }

                    override fun focus(session: String, change: Int) {
                        AppLogger.i(TAG, "收到小宇宙音频焦点变更: change=$change")
                        com.lin0721.linmusic.core.log.CarDiagnostics.record("SIMO", "focus change=$change")
                        if (change > 0) {
                            mainScope.launch { onDuckChangedCallback?.invoke(false) }
                            return
                        }
                        if (change < 0) {
                            val permanentLoss = change == AudioManager.AUDIOFOCUS_LOSS
                            if (permanentLoss) {
                                permit.dropSession()
                                focusCooldown.trigger()
                                stopHeartbeat()
                            } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                                permit.invalidate()
                            } else {
                                // AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK：不中断播放，平滑降音让导航播报更清晰
                                mainScope.launch { onDuckChangedCallback?.invoke(true) }
                                return
                            }
                            mainScope.launch {
                                onDuckChangedCallback?.invoke(false)
                                onForcePauseCallback?.invoke()
                                resolvePlayerManager()?.pause()
                                reportFactsForSessionOnMain(session, Wire.ReportedState.PAUSED)
                                if (permanentLoss) {
                                    postWorkerSafely {
                                        playbackClient?.release("focus_loss")
                                    }
                                }
                            }
                        }
                    }
                }
            )
            playbackClient = playback

            val extensions = ExtensionsClient(
                worker,
                object : ExtensionsClient.Listener {
                    override fun capabilities(caps: Bundle) {
                        _appearancePolicy.value?.let { reportPolicyAppliedOnWorker(it) }
                        val session = playbackClient?.session()
                        if (permit.allowed() && !session.isNullOrBlank()) {
                            pushCachedTimedTextOnWorker(session)
                        }
                    }

                    override fun unavailable(reason: String) {
                        AppLogger.i(TAG, "小宇宙扩展通道不可用: $reason")
                    }

                    override fun requestState(requestId: String, args: Bundle) {}

                    override fun prepare(ticket: ExtensionsClient.Ticket, action: String, args: Bundle) {
                        ticket.report("completed", Wire.ResultCode.DENIED, reasonBundle("unsupported_action"))
                    }

                    override fun execute(ticket: ExtensionsClient.Ticket, session: String, action: String, args: Bundle) {
                        ticket.report("completed", Wire.ResultCode.DENIED, reasonBundle("unsupported_action"))
                    }

                    override fun cancel(requestId: String, reason: String) {}
                }
            )
            extensionsClient = extensions

            adapter.connect()
            playback.connect()
            setLaunchComponent(app)
            AppLogger.i(TAG, "小宇宙 AdapterClient / PlaybackClient 已发起连接")
        }.onFailure { e ->
            AppLogger.w(TAG, "初始化小宇宙客户端失败", e)
        }
    }

    private fun forcePauseOnMain() {
        mainScope.launch {
            onForcePauseCallback?.invoke()
            resolvePlayerManager()?.pause()
        }
    }

    private fun setLaunchComponent(app: Context) {
        runCatching {
            val component = ComponentName(app, MainActivity::class.java).flattenToString()
            playbackClient?.transact { peer ->
                peer.setLaunchComponent(component)
            }
        }.onFailure { AppLogger.w(TAG, "setLaunchComponent 异常", it) }
    }

    private fun handleHostCommand(session: String, commandId: String, command: String, args: Bundle?) {
        mainScope.launch {
            val pm = resolvePlayerManager()
            if (pm == null) {
                ackCompleted(commandId, Wire.ResultCode.ERROR, "player_unavailable")
                return@launch
            }
            runCatching { pm.initController() }

            val resultCode = runCatching {
                when (command) {
                    Wire.CompanionCommand.PLAY -> {
                        if (pm.currentTrack.value != null) {
                            pm.resume()
                        } else {
                            pm.resumeLastSession()
                        }
                        Wire.ResultCode.OK
                    }
                    Wire.CompanionCommand.PAUSE -> {
                        if (permit.hasPending()) permit.cancelPending()
                        pm.pause()
                        Wire.ResultCode.OK
                    }
                    Wire.CompanionCommand.PLAY_PAUSE -> {
                        if (pm.isPlaying.value || pm.playWhenReady.value) {
                            permit.cancelPending()
                            pm.pause()
                        } else if (pm.currentTrack.value != null) {
                            pm.resume()
                        } else {
                            pm.resumeLastSession()
                        }
                        Wire.ResultCode.OK
                    }
                    Wire.CompanionCommand.STOP -> {
                        if (permit.hasPending()) permit.cancelPending()
                        pm.pause()
                        Wire.ResultCode.OK
                    }
                    Wire.CompanionCommand.NEXT -> {
                        pm.playNext()
                        Wire.ResultCode.OK
                    }
                    Wire.CompanionCommand.PREVIOUS -> {
                        pm.skipToPrevious()
                        Wire.ResultCode.OK
                    }
                    Wire.CompanionCommand.SEEK_TO -> {
                        val posMs = args?.getLong("positionMs", -1L)
                            ?.takeIf { it >= 0L }
                            ?: args?.getLong("position", -1L)
                            ?: -1L
                        if (posMs >= 0L) {
                            pm.seekTo(posMs)
                            Wire.ResultCode.OK
                        } else {
                            Wire.ResultCode.BAD_ARGS
                        }
                    }
                    Wire.CompanionCommand.SEEK_BY -> {
                        val deltaMs = args?.getLong("deltaMs", 0L)
                            ?: args?.getLong("offsetMs", 0L)
                            ?: 0L
                        val target = (pm.currentPositionNow() + deltaMs).coerceAtLeast(0L)
                        pm.seekTo(target)
                        Wire.ResultCode.OK
                    }
                    Wire.CompanionCommand.REPLAY -> {
                        pm.seekTo(0L)
                        pm.resume()
                        Wire.ResultCode.OK
                    }
                    Wire.CompanionCommand.SET_PLAY_MODE -> {
                        val modeInt = args?.getInt(Wire.PlaybackProtocol.EXTRA_PLAY_MODE, -1)
                            ?.takeIf { it >= 0 }
                            ?: args?.getInt("playMode", -1)
                            ?: -1
                        applyPlayMode(pm, modeInt)
                        Wire.ResultCode.OK
                    }
                    Wire.CompanionCommand.FAVORITE,
                    Wire.CompanionCommand.UNFAVORITE -> {
                        val songId = pm.currentTrack.value?.mediaId?.toLongOrNull() ?: -1L
                        val trackLike = resolveCurrentTrackLike()
                        if (songId != -1L && trackLike != null) {
                            val targetLiked = command == Wire.CompanionCommand.FAVORITE
                            val res = trackLike.setLiked(songId, targetLiked)
                            if (res.isSuccess) Wire.ResultCode.OK else Wire.ResultCode.ERROR
                        } else {
                            Wire.ResultCode.NOOP
                        }
                    }
                    Wire.CompanionCommand.PLAY_FAVORITES -> executePlayFavorites(pm)
                    Wire.CompanionCommand.SEARCH -> {
                        bringUiToFront()
                        _openSearchRequests.tryEmit(Unit)
                        Wire.ResultCode.OK
                    }
                    Wire.CompanionCommand.SEARCH_AND_PLAY -> executeSearchAndPlay(pm, args)
                    Wire.CompanionCommand.OPEN_LIBRARY -> {
                        bringUiToFront()
                        _openLibraryRequests.tryEmit(Unit)
                        Wire.ResultCode.OK
                    }
                    Wire.CompanionCommand.OPEN_UI -> {
                        bringUiToFront()
                        Wire.ResultCode.OK
                    }
                    Wire.CompanionCommand.LYRIC_REFRESH -> {
                        postWorkerSafely {
                            val activeSession = playbackClient?.session()
                            if (permit.allowed() && !activeSession.isNullOrBlank()) {
                                pushCachedLrcOnWorker(activeSession)
                                pushCachedTimedTextOnWorker(activeSession)
                            }
                        }
                        Wire.ResultCode.OK
                    }
                    Wire.CompanionCommand.LYRIC_BAR_ON -> {
                        lyricBarEnabled = true
                        Wire.ResultCode.OK
                    }
                    Wire.CompanionCommand.LYRIC_BAR_OFF -> {
                        lyricBarEnabled = false
                        Wire.ResultCode.OK
                    }
                    Wire.CompanionCommand.DUCK -> {
                        com.lin0721.linmusic.core.log.CarDiagnostics.record("SIMO", "指令 DUCK")
                        onDuckChangedCallback?.invoke(true)
                        Wire.ResultCode.OK
                    }
                    Wire.CompanionCommand.UNDUCK -> {
                        com.lin0721.linmusic.core.log.CarDiagnostics.record("SIMO", "指令 UNDUCK")
                        onDuckChangedCallback?.invoke(false)
                        Wire.ResultCode.OK
                    }
                    else -> Wire.ResultCode.DENIED
                }
            }.getOrElse { e ->
                AppLogger.w(TAG, "执行小宇宙指令 $command 异常", e)
                Wire.ResultCode.ERROR
            }

            if (session.isNotBlank()) {
                reportCurrentSnapshotOnMain(session, forceMetadata = false)
            }
            ackCompleted(commandId, resultCode, if (resultCode == Wire.ResultCode.OK) null else "exec_failed")
        }
    }

    private fun applyPlayMode(pm: PlayerManager, modeInt: Int) {
        val target = when (modeInt) {
            Wire.PlayMode.SINGLE_LOOP -> PlayMode.SINGLE_LOOP
            Wire.PlayMode.SHUFFLE -> PlayMode.SHUFFLE
            Wire.PlayMode.LIST_LOOP, Wire.PlayMode.SEQUENTIAL -> PlayMode.LIST_LOOP
            else -> null
        } ?: return
        pm.setPlayMode(target)
    }

    private fun startObservingPlayer() {
        observationJob?.cancel()
        observationJob = mainScope.launch {
            // 避免在 Application.onCreate() 后抢在 Activity.onCreate() 前主线程同步构造整个 PlayerManager 依赖图
            com.lin0721.linmusic.core.log.CarDiagnostics.awaitFirstFrameOrTimeout(2_500L)
            var pm: PlayerManager? = null
            repeat(20) {
                pm = resolvePlayerManager()
                if (pm != null) return@repeat
                delay(200)
            }
            val playerManager = pm ?: return@launch

            launch {
                combine(
                    playerManager.currentTrack,
                    playerManager.isPlaying,
                    playerManager.playWhenReady,
                    playerManager.playMode
                ) { track, playing, playWhenReady, playMode ->
                    PlayerSnapshot(
                        mediaId = track?.mediaId.orEmpty(),
                        title = track?.mediaMetadata?.title?.toString().orEmpty(),
                        artist = track?.mediaMetadata?.artist?.toString().orEmpty(),
                        album = track?.mediaMetadata?.albumTitle?.toString().orEmpty(),
                        artUri = track?.mediaMetadata?.artworkUri?.toString().orEmpty(),
                        isPlaying = playing,
                        playWhenReady = playWhenReady,
                        playMode = playMode
                    )
                }.collect {
                    val session = playbackClient?.session()
                    if (permit.allowed() && !session.isNullOrBlank()) {
                        reportCurrentSnapshotOnMain(session, forceMetadata = false)
                    }
                }
            }

            // 歌词条开启时 250ms 高频同步降低延迟，关闭时降频至 1000ms 减少 IPC；无有效许可且出声则强制停声
            launch {
                while (isActive) {
                    delay(if (lyricBarEnabled) 250L else 1000L)
                    val session = playbackClient?.session()
                    val hasActivePermit = permit.allowed() && !session.isNullOrBlank()
                    val locallyPlaying = playerManager.isPlaying.value || playerManager.playWhenReady.value
                    if (hasActivePermit && locallyPlaying) {
                        reportCurrentSnapshotOnMain(session!!, forceMetadata = false)
                    } else if (isHostInstalled && !hasActivePermit && !permit.hasPending() && playerManager.isPlaying.value) {
                        AppLogger.w(TAG, "检测到无有效许可仍处于播放状态，强制暂停")
                        onForcePauseCallback?.invoke()
                        playerManager.pause()
                    }
                }
            }
        }
    }

    private data class PlayerSnapshot(
        val mediaId: String,
        val title: String,
        val artist: String,
        val album: String,
        val artUri: String,
        val isPlaying: Boolean,
        val playWhenReady: Boolean,
        val playMode: PlayMode
    )

    private fun reportCurrentSnapshotOnMain(session: String, forceMetadata: Boolean) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { reportCurrentSnapshotOnMain(session, forceMetadata) }
            return
        }
        val pm = resolvePlayerManager() ?: return
        val track = pm.currentTrack.value
        val mediaId = track?.mediaId.orEmpty()
        val title = track?.mediaMetadata?.title?.toString().orEmpty()
        val artist = track?.mediaMetadata?.artist?.toString().orEmpty()
        val album = track?.mediaMetadata?.albumTitle?.toString().orEmpty()
        val artUri = filterHttpArtUri(track?.mediaMetadata?.artworkUri?.toString().orEmpty())
        val rawPosMs = pm.currentPositionExact().coerceAtLeast(0L)
        val durMs = pm.duration.value.coerceAtLeast(0L)
        val queueSize = pm.queue.value.size
        val queueIndex = pm.currentIndex.value.coerceAtLeast(0)
        val state = when {
            pm.isPlaying.value -> Wire.ReportedState.PLAYING
            pm.playWhenReady.value -> Wire.ReportedState.BUFFERING
            track != null -> Wire.ReportedState.PAUSED
            else -> Wire.ReportedState.IDLE
        }
        val playbackRate = pm.playbackSpeed.value.takeIf { it.isFinite() && it > 0f } ?: 1.0f
        // 补偿主线程→工作线程→Binder→小宇宙歌词条渲染链路延迟（约 120ms）
        val posMs = if (state == Wire.ReportedState.PLAYING) {
            val lead = rawPosMs + 120L
            if (durMs > 0L) lead.coerceAtMost(durMs) else lead
        } else {
            rawPosMs
        }
        val playModeWire = mapPlayModeToWire(pm.playMode.value)
        val trackChanged = mediaId.isNotBlank() && mediaId != lastReportedMediaId
        val metadataChanged = forceMetadata ||
            mediaId != lastReportedMediaId ||
            title != lastReportedTitle ||
            artist != lastReportedArtist ||
            album != lastReportedAlbum ||
            artUri != lastReportedArtUri

        if (metadataChanged) {
            lastReportedMediaId = mediaId
            lastReportedTitle = title
            lastReportedArtist = artist
            lastReportedAlbum = album
            lastReportedArtUri = artUri
        }
        if (shouldClearLyricsOnTrackChange(mediaId, lastLrcMediaId) && trackChanged) {
            lastLrcMediaId = mediaId
            lastLrcText = ""
            lastTimedTextTrack = TimedTextTrack(
                TimedTextTrack.Kind.LYRICS,
                mediaId.take(Wire.TimedTextProtocol.MAX_MEDIA_ID_CHARS),
                ++timedTextRevision,
                emptyList()
            )
        }

        val client = playbackClient ?: return
        postWorkerSafely {
            if (!client.isConnected) return@postWorkerSafely
            val extras = Bundle().apply {
                putInt("capabilities", PLAYBACK_CAPS)
                putInt(Wire.PlaybackProtocol.EXTRA_PLAY_MODE, playModeWire)
                putInt(Wire.PlaybackProtocol.EXTRA_SUPPORTED_PLAY_MODES, SUPPORTED_PLAY_MODES)
                putString("contentType", "music")
                putFloat("playbackRate", playbackRate)
                if (album.isNotBlank()) {
                    putString("subtitle", album)
                }
                if (queueSize > 0) {
                    putInt(Wire.PlaybackProtocol.EXTRA_QUEUE_INDEX, queueIndex)
                    putInt(Wire.PlaybackProtocol.EXTRA_QUEUE_SIZE, queueSize)
                }
                if (artUri.isNotBlank()) {
                    putString(Wire.PlaybackProtocol.EXTRA_ART_URI, artUri)
                }
            }
            if (metadataChanged && title.isNotBlank()) {
                val safeMediaId = mediaId.ifBlank { "$title|$artist" }.take(Wire.TimedTextProtocol.MAX_MEDIA_ID_CHARS)
                client.transact { peer ->
                    peer.reportMetadata(
                        session,
                        title,
                        artist,
                        safeMediaId,
                        Wire.ContentKind.AUDIO,
                        Bundle(extras)
                    )
                }
            }
            if (trackChanged) {
                pushCachedLrcOnWorker(session)
                pushCachedTimedTextOnWorker(session)
            }
            val flags = Wire.PlaybackFlags.HAS_NEXT or Wire.PlaybackFlags.HAS_PREV
            PlaybackFacts(state, posMs, durMs, Wire.ContentKind.AUDIO, flags, extras)
                .report(client, session)
        }
    }

    private fun reportFactsForSessionOnMain(session: String, forcedState: Int) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { reportFactsForSessionOnMain(session, forcedState) }
            return
        }
        val pm = resolvePlayerManager()
        val posMs = pm?.currentPositionNow()?.coerceAtLeast(0L) ?: 0L
        val durMs = pm?.duration?.value?.coerceAtLeast(0L) ?: 0L
        val client = playbackClient ?: return
        postWorkerSafely {
            if (!client.isConnected) return@postWorkerSafely
            PlaybackFacts(forcedState, posMs, durMs, Wire.ContentKind.AUDIO, 0, Bundle())
                .report(client, session)
        }
    }

    private fun ensureExtensionsConnectedOnWorker() {
        val ext = extensionsClient ?: return
        if (ext.isConnected) return
        val peer = adapterClient?.peer() ?: return
        val features = Bundle().apply {
            putInt(Wire.CompanionExtensionFeatures.TIMED_TEXT, Wire.TimedTextProtocol.SCHEMA_VERSION)
            putInt(Wire.CompanionExtensionFeatures.TIMED_LYRICS, Wire.TimedTextProtocol.SCHEMA_VERSION)
            putInt(Wire.CompanionExtensionFeatures.POLICY_ACK, 1)
        }
        runCatching {
            ext.connect(peer, features)
        }.onFailure { e ->
            AppLogger.w(TAG, "连接小宇宙 ExtensionsClient 失败", e)
        }
    }

    private fun pushCachedTimedTextOnWorker(session: String) {
        val track = lastTimedTextTrack ?: return
        val ext = extensionsClient ?: return
        if (!ext.isConnected) {
            ensureExtensionsConnectedOnWorker()
        }
        if (!ext.isConnected) return
        if (!ext.supports(Wire.CompanionExtensionFeatures.TIMED_TEXT, 1) &&
            !ext.supports(Wire.CompanionExtensionFeatures.TIMED_LYRICS, 1)
        ) {
            return
        }
        runCatching {
            ext.reportTimedText(session, track)
        }.onFailure { e ->
            AppLogger.w(TAG, "推送小宇宙 TimedTextTrack 异常", e)
        }
    }

    fun pushTimedLyrics(mediaId: String, lines: List<LyricLine>, songDurationMs: Long) {
        if (!isHostInstalled) return
        runCatching {
            val safeMediaId = mediaId.trim().take(Wire.TimedTextProtocol.MAX_MEDIA_ID_CHARS)
            lastLrcMediaId = safeMediaId
            lastLrcText = formatLinesToLrc(lines)

            val track = runCatching {
                buildSanitizedTimedTextTrack(
                    mediaId = safeMediaId,
                    lines = lines,
                    songDurationMs = songDurationMs,
                    revision = ++timedTextRevision
                )
            }.getOrNull()

            lastTimedTextTrack = track

            val client = playbackClient ?: return
            postWorkerSafely {
                val session = client.session()
                if (!client.isConnected || !permit.allowed() || session.isNullOrBlank()) return@postWorkerSafely
                pushCachedLrcOnWorker(session)
                pushCachedTimedTextOnWorker(session)
            }
        }.onFailure { e ->
            AppLogger.w(TAG, "pushTimedLyrics 异常已拦截", e)
        }
    }

    private fun formatLinesToLrc(lines: List<LyricLine>): String {
        if (lines.isEmpty()) return ""
        val sb = StringBuilder(lines.size * 24)
        for (line in lines) {
            val text = line.text.trim()
            if (text.isEmpty()) continue
            val t = line.timeMs.coerceAtLeast(0L)
            val min = t / 60_000L
            val sec = (t % 60_000L) / 1_000L
            val cs = (t % 1_000L) / 10L
            sb.append('[')
            if (min < 10L) sb.append('0')
            sb.append(min).append(':')
            if (sec < 10L) sb.append('0')
            sb.append(sec).append('.')
            if (cs < 10L) sb.append('0')
            sb.append(cs).append(']')
            sb.append(text).append('\n')
        }
        return sb.toString()
    }

    private fun pushCachedLrcOnWorker(session: String) {
        runCatching {
            val client = playbackClient ?: return
            if (!client.isConnected) return
            val lrc = lastLrcText
            val mediaId = lastLrcMediaId
            client.transact { peer ->
                peer.reportLyrics(session, lrc, mediaId)
            }
        }.onFailure { AppLogger.w(TAG, "推送小宇宙 LRC 异常", it) }
    }

    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = mainScope.launch {
            while (isActive) {
                delay(Wire.Timing.heartbeatInterval)
                val client = playbackClient ?: continue
                val session = client.session() ?: continue
                if (!permit.allowed()) continue
                postWorkerSafely {
                    if (client.isConnected) {
                        client.transact { peer -> peer.ping(session) }
                    }
                }
            }
        }
    }

    private fun stopHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    private fun ackCompleted(commandId: String, code: Int, reason: String?) {
        postWorkerSafely {
            val detail = reasonBundle(reason).apply { putString("phase", "completed") }
            playbackClient?.acknowledge(commandId, code, detail)
        }
    }

    private fun mapPlayModeToWire(mode: PlayMode): Int = when (mode) {
        PlayMode.SINGLE_LOOP -> Wire.PlayMode.SINGLE_LOOP
        PlayMode.SHUFFLE -> Wire.PlayMode.SHUFFLE
        PlayMode.LIST_LOOP -> Wire.PlayMode.LIST_LOOP
    }

    private fun reportPolicyAppliedOnWorker(policy: AppearancePolicy) {
        val ext = extensionsClient ?: return
        val rev = policy.revision?.takeIf { it.isNotBlank() } ?: return
        if (!ext.isConnected) return
        if (!ext.supports(Wire.CompanionExtensionFeatures.POLICY_ACK, 1)) return
        runCatching {
            val detail = Bundle().apply {
                putBoolean("transparentWindow", policy.transparentWindow)
                putInt("backgroundOpacityPercent", policy.backgroundOpacityPercent)
                putInt("surfaceOpacityPercent", policy.surfaceOpacityPercent)
            }
            ext.reportPolicyApplied(rev, Wire.ResultCode.OK, detail)
        }.onFailure { e ->
            AppLogger.w(TAG, "上报小宇宙外观策略回执异常", e)
        }
    }

    private fun bringUiToFront() {
        appContext?.let { ctx ->
            val intent = Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            }
            ctx.startActivity(intent)
        }
    }

    private suspend fun executePlayFavorites(pm: PlayerManager): Int {
        val playbackRepo = resolvePlaybackRepository()
        val playlistRepo = resolvePlaylistRepository()
        if (playbackRepo == null || playlistRepo == null) {
            return if (pm.resumeLastSession()) Wire.ResultCode.OK else Wire.ResultCode.ERROR
        }
        val tracks = withContext(Dispatchers.IO) {
            val likedId = playbackRepo.getLikedPlaylistId().getOrNull() ?: return@withContext emptyList<Track>()
            playlistRepo.getPlaylistDetail(likedId).first().getOrNull()?.tracks.orEmpty()
        }
        if (tracks.isEmpty()) {
            return if (pm.resumeLastSession()) Wire.ResultCode.OK else Wire.ResultCode.NOOP
        }
        val items = tracks.map { it.toSimoQueueItem() }
        pm.playQueue(items, 0)
        return Wire.ResultCode.OK
    }

    private suspend fun executeSearchAndPlay(pm: PlayerManager, args: Bundle?): Int {
        val rawQuery = extractSearchQuery(args)
        if (rawQuery.isBlank()) return Wire.ResultCode.BAD_ARGS
        val searchRepo = resolveSearchRepository() ?: return Wire.ResultCode.ERROR
        val tracks = withContext(Dispatchers.IO) {
            searchRepo.search(rawQuery, SearchType.SONG, offset = 0, limit = 20)
                .first()
                .getOrNull()
                ?.items
                ?.filterIsInstance<SearchResultItem.SongItem>()
                ?.map { it.track }
                .orEmpty()
        }
        if (tracks.isEmpty()) return Wire.ResultCode.NOOP
        val items = tracks.map { it.toSimoQueueItem() }
        pm.playQueue(items, 0)
        return Wire.ResultCode.OK
    }

    private fun extractSearchQuery(args: Bundle?): String {
        if (args == null) return ""
        val direct = listOf("query", "keyword", "text", "searchQuery")
            .firstNotNullOfOrNull { key -> args.getString(key)?.trim()?.takeIf { it.isNotBlank() } }
        if (!direct.isNullOrBlank()) return direct
        val artist = listOf("artist", "artistName", "singer")
            .firstNotNullOfOrNull { key -> args.getString(key)?.trim()?.takeIf { it.isNotBlank() } }
            .orEmpty()
        val title = listOf("title", "song", "songName", "track")
            .firstNotNullOfOrNull { key -> args.getString(key)?.trim()?.takeIf { it.isNotBlank() } }
            .orEmpty()
        return listOf(artist, title).filter { it.isNotBlank() }.joinToString(" ").trim()
    }

    private fun Track.toSimoQueueItem(): QueueItem = QueueItem(
        songId = id,
        title = name,
        artist = ar.joinToString("/") { it.name },
        coverUrl = al.picUrl
    )

    private fun resolvePlayerManager(): PlayerManager? =
        runCatching { GlobalContext.getOrNull()?.get<PlayerManager>() }.getOrNull()

    private fun resolveCurrentTrackLike(): CurrentTrackLike? =
        runCatching { GlobalContext.getOrNull()?.get<CurrentTrackLike>() }.getOrNull()

    private fun resolvePlaybackRepository(): PlaybackRepository? =
        runCatching { GlobalContext.getOrNull()?.get<PlaybackRepository>() }.getOrNull()

    private fun resolvePlaylistRepository(): PlaylistRepository? =
        runCatching { GlobalContext.getOrNull()?.get<PlaylistRepository>() }.getOrNull()

    private fun resolveSearchRepository(): SearchRepository? =
        runCatching { GlobalContext.getOrNull()?.get<SearchRepository>() }.getOrNull()

    private fun reasonBundle(value: String?): Bundle = Bundle().apply {
        if (value != null) putString("reason", value)
    }
}

/**
 * revoked / AUDIOFOCUS_LOSS 后的冷却守卫（默认 5 秒），阻止期间自动抢回焦点。
 */
internal class SimoCooldownGuard(
    private val cooldownMs: Long = SimoCompanionManager.FOCUS_LOSS_COOLDOWN_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    @Volatile
    private var cooldownUntilMs: Long = 0L

    fun trigger() {
        cooldownUntilMs = clockMs() + cooldownMs
    }

    fun isInCooldown(): Boolean = clockMs() < cooldownUntilMs

    fun reset() {
        cooldownUntilMs = 0L
    }
}

/** 仅允许 http/https 封面 URI 上报小宇宙（对齐悦听）。 */
internal fun filterHttpArtUri(raw: String): String {
    val trimmed = raw.trim()
    return if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
    ) {
        trimmed
    } else {
        ""
    }
}

/** 切歌判定：mediaId 非空且与上次歌词归属曲目不同时应立即清空旧歌词 */
internal fun shouldClearLyricsOnTrackChange(mediaId: String, lastMediaId: String): Boolean =
    mediaId.isNotBlank() && mediaId != lastMediaId

/**
 * 构建经严格清洗的小宇宙 TimedTextTrack：
 * - 过滤空白行/空白词；
 * - 强制行级 startMs 严格递增、endMs > startMs；
 * - 强制词级 wStart >= prevWordEnd、wEnd > wStart 且不超过行尾；
 * - 严格满足 SDK `text.indexOf(word.text, cursor) >= 0` 与行+词总字符上限校验，防止 Invalid cue text 崩溃。
 */
internal fun buildSanitizedTimedTextTrack(
    mediaId: String,
    lines: List<LyricLine>,
    songDurationMs: Long,
    revision: Long
): TimedTextTrack {
    val safeMediaId = mediaId.trim().take(Wire.TimedTextProtocol.MAX_MEDIA_ID_CHARS)
    val maxTime = Wire.TimedTextProtocol.MAX_TIME_MS.toLong()
    val timedLines = ArrayList<TimedTextTrack.Line>(minOf(lines.size, Wire.TimedTextProtocol.MAX_LINES))
    var totalWords = 0
    var totalChars = 0
    var prevLineStartMs = -1L

    for (i in lines.indices) {
        if (timedLines.size >= Wire.TimedTextProtocol.MAX_LINES) break
        val line = lines[i]
        val lineText = line.text.take(minOf(Wire.TimedTextProtocol.MAX_LINE_CHARS, 4096))
        if (lineText.trim().isEmpty()) continue
        if (totalChars + lineText.length > Wire.TimedTextProtocol.MAX_TEXT_CHARS) break

        val rawStart = line.timeMs.coerceIn(0L, maxTime - 1L)
        val startMs = if (rawStart <= prevLineStartMs) (prevLineStartMs + 1L).coerceAtMost(maxTime - 1L) else rawStart
        if (startMs <= prevLineStartMs) continue
        val nextStart = lines.getOrNull(i + 1)?.timeMs?.takeIf { it > startMs }
        val rawEnd = when {
            line.durationMs > 0L -> startMs + line.durationMs
            nextStart != null -> nextStart
            songDurationMs > startMs -> songDurationMs
            else -> startMs + 4_000L
        }
        val endMs = rawEnd.coerceIn(startMs + 1L, maxTime)
        if (endMs <= startMs) continue

        val timedWords = ArrayList<TimedTextTrack.Word>()
        var lineWordChars = 0
        if (line.words.isNotEmpty()) {
            var prevWordEnd = startMs
            var cursor = 0
            for (w in line.words) {
                if (timedWords.size >= Wire.TimedTextProtocol.MAX_WORDS_PER_LINE) break
                if (totalWords >= Wire.TimedTextProtocol.MAX_WORDS) break
                if (prevWordEnd >= endMs) break
                val safeWord = w.text.take(4096)
                if (safeWord.trim().isEmpty()) continue
                if (totalChars + lineText.length + lineWordChars + safeWord.length > Wire.TimedTextProtocol.MAX_TEXT_CHARS) break
                val idx = lineText.indexOf(safeWord, cursor)
                if (idx < 0) continue
                val wStart = (startMs + w.startOffsetMs).coerceIn(prevWordEnd, endMs - 1L)
                val wEnd = (wStart + w.durationMs.coerceAtLeast(1L)).coerceIn(wStart + 1L, endMs)
                if (wEnd <= wStart || wStart < prevWordEnd) continue
                timedWords.add(TimedTextTrack.Word(wStart, wEnd, safeWord))
                prevWordEnd = wEnd
                cursor = idx + safeWord.length
                lineWordChars += safeWord.length
                totalWords++
            }
        }
        timedLines.add(TimedTextTrack.Line(startMs, endMs, lineText, timedWords))
        prevLineStartMs = startMs
        totalChars += lineText.length + lineWordChars
    }

    return TimedTextTrack(TimedTextTrack.Kind.LYRICS, safeMediaId, revision, timedLines)
}
