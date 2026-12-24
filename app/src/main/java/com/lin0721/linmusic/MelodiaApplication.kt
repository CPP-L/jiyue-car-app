package com.lin0721.linmusic

import android.app.Application
import android.app.NotificationManager
import android.content.ComponentCallbacks2
import android.content.ComponentName
import android.content.res.Configuration
import android.service.quicksettings.TileService
import androidx.glance.appwidget.updateAll
import androidx.work.Configuration as WorkConfiguration
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.request.crossfade
import com.lin0721.linmusic.core.download.DownloadWorkerFactory
import com.lin0721.linmusic.core.AppEnvironment
import com.lin0721.linmusic.core.i18n.AppI18n
import com.lin0721.linmusic.core.i18n.AppLanguage
import com.lin0721.linmusic.core.auth.UserPreferences
import com.lin0721.linmusic.core.dislike.DislikeCache
import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.core.songquality.SongQualityCache
import com.lin0721.linmusic.core.vehicle.simo.SimoCompanionManager
import com.lin0721.linmusic.core.log.CrashHandler
import com.lin0721.linmusic.core.log.init
import com.lin0721.linmusic.core.lanlink.AndroidLanNetworkMonitor
import com.lin0721.linmusic.core.lanlink.LanLinkAndroidClient
import com.lin0721.linmusic.core.lanlink.LanLinkPreferences
import com.lin0721.linmusic.core.lanlink.LanLinkRemoteCoordinator
import com.lin0721.linmusic.core.player.LanLinkMediaRouteCoordinator
import com.lin0721.linmusic.core.player.MelodiaPlaybackService
import com.lin0721.linmusic.core.player.PlayerManager
import com.lin0721.linmusic.core.player.ffmpeg.FfmpegComponentManager
import com.lin0721.linmusic.core.preferences.SettingsPreferences
import com.lin0721.linmusic.core.ui.components.ToastManager
import com.lin0721.linmusic.core.update.UpdateChecker
import com.lin0721.linmusic.core.vehicle.LeapmotorMediaClaim
import com.lin0721.linmusic.core.vehicle.LeapmotorSteeringControl
import com.lin0721.linmusic.core.widget.DailyWidget
import com.lin0721.linmusic.core.widget.LyricWidget
import com.lin0721.linmusic.core.widget.PlaybackWidget
import com.lin0721.linmusic.core.widget.WidgetAvailabilityController
import com.lin0721.linmusic.core.widget.WidgetUpdateCoordinator
import com.lin0721.linmusic.di.widgetModule
import com.lin0721.linmusic.di.downloadModule
import com.lin0721.linmusic.di.kugouModule
import com.lin0721.linmusic.di.localModule
import com.lin0721.linmusic.di.localMusicModule
import com.lin0721.linmusic.di.lxPluginModule
import com.lin0721.linmusic.di.listenTogetherModule
import com.lin0721.linmusic.di.networkModule
import com.lin0721.linmusic.di.playerModule
import com.lin0721.linmusic.di.pluginModule
import com.lin0721.linmusic.di.recognitionModule
import com.lin0721.linmusic.di.repositoryModule
import com.lin0721.linmusic.di.sourceModule
import com.lin0721.linmusic.core.source.LxPluginManager
import com.lin0721.linmusic.core.plugin.PluginHostInfo
import com.lin0721.linmusic.core.plugin.PluginRepository
import com.lin0721.linmusic.di.updateModule
import com.lin0721.linmusic.di.viewModelModule
import com.lin0721.linmusic.feature.recognition.service.RecognitionTileService
import com.lin0721.linmusic.feature.source.plugin.LxPluginEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toOkioPath
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.android.ext.android.inject
import org.koin.core.context.startKoin
import org.koin.core.logger.Level
import java.io.File
import java.util.Locale

class MelodiaApplication : Application(), WorkConfiguration.Provider {

    override val workManagerConfiguration: WorkConfiguration
        get() = WorkConfiguration.Builder()
            .setWorkerFactory(downloadWorkerFactory)
            .build()

    private val updateChecker: UpdateChecker by inject()
    private val downloadWorkerFactory: DownloadWorkerFactory by inject()
    private val localPlayerManager = inject<PlayerManager>()
    private val settingsPreferences: SettingsPreferences by inject()
    private val lxPluginEngine: LxPluginEngine by inject()
    private val lanLinkAndroidClient: LanLinkAndroidClient by inject()
    private val lanLinkPreferences: LanLinkPreferences by inject()
    private val androidLanNetworkMonitor: AndroidLanNetworkMonitor by inject()
    private val remoteCoordinator: LanLinkRemoteCoordinator by inject()
    private val mediaRouteCoordinator: LanLinkMediaRouteCoordinator by inject()
    private val dlnaCastManager: com.lin0721.linmusic.core.dlna.DlnaCastManager by inject()
    private val widgetAvailabilityController: WidgetAvailabilityController by inject()
    private val widgetUpdateCoordinator: WidgetUpdateCoordinator by inject()
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var currentAppLanguage: AppLanguage = AppLanguage.SYSTEM

    override fun onCreate() {
        super.onCreate()
        // 尽早初始化，覆盖 Koin/Coil 启动阶段的崩溃与日志（非阻塞，稍后后台同步用户日志级别）
        AppEnvironment.isDebug = BuildConfig.DEBUG
        AppLogger.init(this)
        CrashHandler.init(this)
        com.lin0721.linmusic.core.log.CarDiagnostics.init(this)
        com.lin0721.linmusic.core.log.CarDiagnostics.markAppColdStart()
        androidx.media3.decoder.ffmpeg.FfmpegLibrary.setLibraryPath(
            FfmpegComponentManager.defaultLibraryFile(this).absolutePath
        )

        // 惰性构建 Coil ImageLoader，避免冷启动主线程同步构建；适配 8295 车机高内存提升缓存命中率
        SingletonImageLoader.setSafe { context ->
            ImageLoader.Builder(context)
                .memoryCache {
                    MemoryCache.Builder()
                        .maxSizePercent(context, 0.18)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(context.cacheDir.resolve("image_cache").toOkioPath())
                        .maxSizeBytes(256L * 1024 * 1024)
                        .build()
                }
                .decoderCoroutineContext(Dispatchers.IO.limitedParallelism(4))
                .fetcherCoroutineContext(Dispatchers.IO.limitedParallelism(8))
                .crossfade(180)
                .build()
        }

        PluginHostInfo.appVersion = BuildConfig.VERSION_NAME.takeUnless { BuildConfig.DEBUG }
        startKoin {
            androidLogger(if (BuildConfig.DEBUG) Level.DEBUG else Level.ERROR)
            androidContext(this@MelodiaApplication)
            modules(
                networkModule, localModule, repositoryModule, kugouModule, sourceModule, lxPluginModule, viewModelModule, playerModule,
                updateModule(BuildConfig.VERSION_CODE), downloadModule, localMusicModule, recognitionModule,
                pluginModule { File(androidContext().filesDir, "plugins") },
                listenTogetherModule(Dispatchers.Main), widgetModule
            )
        }

        val isJiyueCar = SimoCompanionManager.isJiyueOrHostEnvironment(this)

        // 小宇宙 Simo Companion SDK 1.2.1 进程级初始化（独立 HandlerThread 异步握手，尽早拉取外观策略）
        SimoCompanionManager.ensureStarted(this)

        // 零阻塞首屏语言初始化；已存偏好由下方 appScope 异步读取并即时刷新，避免冷启动主线程 runBlocking 掉帧
        currentAppLanguage = AppLanguage.SYSTEM
        AppI18n.update(currentAppLanguage, currentSystemLanguageTag())

        // 零跑车机方向盘：仅非极越环境注册，避免极越车机无效广播与媒体会话干扰
        if (!isJiyueCar) {
            val mediaClaim = LeapmotorMediaClaim(this, localPlayerManager, settingsPreferences)
            mediaClaim.start()
            LeapmotorSteeringControl(this, localPlayerManager, onKeyReceived = mediaClaim::publishNow).register()
        }

        // 后台预热：语言偏好立即读取，非首屏必需缓存延后 600ms 避免与冷启动首帧竞争 IO/CPU
        val userPreferences: UserPreferences by inject()
        val dislikeCache: DislikeCache by inject()
        val songQualityCache: SongQualityCache by inject()
        appScope.launch {
            launch {
                settingsPreferences.appLanguage.collect { language ->
                    currentAppLanguage = language
                    applyLanguageUpdate(language, currentSystemLanguageTag(), refreshSystemUi = true)
                }
            }
            com.lin0721.linmusic.core.log.CarDiagnostics.awaitFirstFrameOrTimeout(4_000L)
            delay(150)
            launch { runCatching { userPreferences.onboardingCompleted.first() } }
            launch { runCatching { SingletonImageLoader.get(this@MelodiaApplication).diskCache } }
            launch {
                runCatching {
                    val savedLevel = settingsPreferences.logLevel.first()
                    AppLogger.setLevel(AppLogger.LogLevel.valueOf(savedLevel))
                }
            }
            launch { runCatching { dislikeCache } }
            launch { runCatching { songQualityCache } }
        }

        // 首帧与首屏图片解码完成后再预热音源与扩展插件，避免冷启动掉帧
        val lxPluginManager: LxPluginManager by inject()
        val pluginRepository: PluginRepository by inject()
        appScope.launch {
            com.lin0721.linmusic.core.log.CarDiagnostics.awaitFirstFrameOrTimeout(4_000L)
            delay(600)
            launch { lxPluginManager.warmUp() }
            launch { pluginRepository.warmUp() }
        }

        // 延后启动局域网联动、DLNA 与更新提示监听（默认关闭时保持静默，不阻塞冷启动）
        appScope.launch {
            com.lin0721.linmusic.core.log.CarDiagnostics.awaitFirstFrameOrTimeout(4_000L)
            delay(1_400)
            lanLinkAndroidClient.start()
            androidLanNetworkMonitor.start()
            remoteCoordinator.start()
            mediaRouteCoordinator.start()
            launch { updateChecker.messages.collect(ToastManager::showToast) }
            launch { lanLinkAndroidClient.messages.collect(ToastManager::showToast) }
            launch { remoteCoordinator.messages.collect(ToastManager::showToast) }
            launch { dlnaCastManager.messages.collect(ToastManager::showToast) }
            launch {
                remoteCoordinator.activeTarget.collect { target ->
                    if (target is com.lin0721.linmusic.core.lanlink.PlaybackTarget.Remote &&
                        dlnaCastManager.target.value is com.lin0721.linmusic.core.dlna.DlnaCastManager.CastTarget.Dlna
                    ) {
                        dlnaCastManager.stopCasting()
                    }
                }
            }
            launch {
                combine(
                    settingsPreferences.lanLinkEnabled,
                    settingsPreferences.lanLinkBackgroundKeepalive,
                    lanLinkPreferences.pairedDevices
                ) { on, keepalive, paired ->
                    on && keepalive && paired.isNotEmpty()
                }.distinctUntilChanged().collect { shouldWake ->
                    if (shouldWake) {
                        MelodiaPlaybackService.wakeForLanLink(this@MelodiaApplication)
                    }
                }
            }
            launch {
                combine(
                    lanLinkAndroidClient.enabled,
                    settingsPreferences.lanLinkBackgroundKeepalive,
                    lanLinkAndroidClient.connectedDevice
                ) { enabled, keepalive, peer ->
                    enabled && keepalive && peer != null
                }.distinctUntilChanged().collect { connected ->
                    if (connected) {
                        MelodiaPlaybackService.startForLanLinkKeepalive(this@MelodiaApplication)
                    }
                }
            }
        }

        // 桌面小组件与旧通知渠道清理延后执行（WorkManager 已改为按需惰性初始化）
        appScope.launch {
            com.lin0721.linmusic.core.log.CarDiagnostics.awaitFirstFrameOrTimeout(4_000L)
            delay(1_400)
            runCatching { widgetAvailabilityController.start() }
            runCatching {
                getSystemService(NotificationManager::class.java)?.deleteNotificationChannel(LEGACY_UPDATE_CHANNEL_ID)
            }
        }
        com.lin0721.linmusic.core.log.CarDiagnostics.markMilestone("App.onCreate.end")
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val systemTag = newConfig.locales.get(0)?.toLanguageTag() ?: Locale.getDefault().toLanguageTag()
        applyLanguageUpdate(currentAppLanguage, systemTag, refreshSystemUi = true)
    }

    private fun currentSystemLanguageTag(): String =
        resources.configuration.locales.get(0)?.toLanguageTag() ?: Locale.getDefault().toLanguageTag()

    private fun applyLanguageUpdate(
        language: AppLanguage,
        systemLanguageTag: String,
        refreshSystemUi: Boolean
    ) {
        val previous = AppI18n.currentLanguage
        val resolved = AppI18n.update(language, systemLanguageTag)
        if (refreshSystemUi && resolved != previous) {
            widgetUpdateCoordinator.onWidgetsChanged()
            appScope.launch {
                runCatching { PlaybackWidget().updateAll(this@MelodiaApplication) }
                runCatching { LyricWidget().updateAll(this@MelodiaApplication) }
                runCatching { DailyWidget().updateAll(this@MelodiaApplication) }
            }
            runCatching {
                TileService.requestListeningState(
                    this,
                    ComponentName(this, RecognitionTileService::class.java)
                )
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // 切到导航等应用退后台时保留封面内存缓存，回切 Melodia 秒显；仅系统内存真正紧张时清理
        if (level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE ||
            (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW && level < ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        ) {
            runCatching { SingletonImageLoader.get(this).memoryCache?.clear() }
        }
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN || level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            runCatching { lxPluginEngine.trimIdleSandboxes() }
        }
    }

    private companion object {
        const val LEGACY_UPDATE_CHANNEL_ID = "app_update"
    }
}
