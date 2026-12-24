package com.lin0721.linmusic

import com.lin0721.linmusic.feature.settings.ui.PluginConfirmDialog
import com.lin0721.linmusic.core.plugin.LocalPluginCommands
import com.lin0721.linmusic.core.plugin.PluginCommands
import com.lin0721.linmusic.core.source.MusicPlatform
import com.lin0721.linmusic.core.ui.components.LocalCurrentAccountPlatform
import com.lin0721.linmusic.core.ui.components.ToastManager
import com.lin0721.linmusic.feature.settings.ui.AndroidPluginPageUi
import com.lin0721.linmusic.core.plugin.PluginPageHost
import com.lin0721.linmusic.core.plugin.PluginCardContext
import com.lin0721.linmusic.core.plugin.PlayerCardSource
import com.lin0721.linmusic.core.plugin.LocalPluginCards
import com.lin0721.linmusic.core.plugin.PluginRepository
import com.lin0721.linmusic.core.plugin.LocalPlayerLayouts
import android.Manifest
import android.app.UiModeManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.service.quicksettings.TileService
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalUriHandler
import com.lin0721.linmusic.core.preferences.ThemeMode
import com.lin0721.linmusic.core.preferences.ThemeSettings
import com.lin0721.linmusic.core.ui.skin.SkinImageCodec
import com.lin0721.linmusic.core.i18n.AppI18n
import com.lin0721.linmusic.core.i18n.AppLanguage
import com.lin0721.linmusic.core.i18n.LocalStrings
import com.lin0721.linmusic.core.ui.font.FontRepository
import com.lin0721.linmusic.core.ui.font.FontRole
import java.util.Locale
import com.lin0721.linmusic.core.ui.skin.SkinRepository
import com.lin0721.linmusic.core.ui.skin.ActiveSkin
import com.lin0721.linmusic.core.ui.skin.withBackdrop
import com.lin0721.linmusic.core.ui.theme.LocalSkinBackdrop
import com.lin0721.linmusic.core.ui.theme.LocalMelodiaPalette
import com.lin0721.linmusic.core.ui.theme.ThemeRevealHost
import com.lin0721.linmusic.feature.recognition.service.ACTION_OPEN_RECOGNITION_RESULT
import com.lin0721.linmusic.feature.recognition.service.PlaybackRecognitionState
import com.lin0721.linmusic.feature.recognition.service.RecognitionTileService
import com.lin0721.linmusic.core.deeplink.NeteaseLink
import com.lin0721.linmusic.core.deeplink.ClipboardLink
import com.lin0721.linmusic.core.deeplink.SongLinkRequests
import android.content.ClipboardManager
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.ui.unit.dp
import com.lin0721.linmusic.core.player.PlayerManager
import com.lin0721.linmusic.core.ui.theme.LocalMelodiaNavigationBarConsumed
import com.lin0721.linmusic.core.ui.theme.LocalMelodiaStatusBarConsumed
import com.lin0721.linmusic.core.vehicle.simo.SimoCompanionManager
import kmp.buquee.simo.companion.sdk.FullscreenController
import kmp.buquee.simo.companion.sdk.Wire
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import com.lin0721.linmusic.core.ui.theme.PaneBackdrop
import com.lin0721.linmusic.core.auth.UserPreferences
import com.lin0721.linmusic.feature.onboarding.OnboardingScreen
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.lin0721.linmusic.core.player.ACTION_OPEN_PLAYER_PAGE
import com.lin0721.linmusic.core.player.ACTION_OPEN_SLEEP_TIMER_FROM_NOTIFICATION
import com.lin0721.linmusic.core.player.PlayerPageRequests
import com.lin0721.linmusic.core.player.FloatingLyricService
import com.lin0721.linmusic.core.player.SleepTimerRequests
import com.lin0721.linmusic.core.player.floatinglyric.ACTION_OPEN_LYRIC_SETTINGS
import com.lin0721.linmusic.core.player.floatinglyric.FloatingLyricRequests
import com.lin0721.linmusic.core.preferences.SettingsPreferences
import com.lin0721.linmusic.core.preferences.UiScale
import com.lin0721.linmusic.core.ui.back.LocalPredictiveBackEnabled
import com.lin0721.linmusic.core.ui.theme.LocalUiMotion
import com.lin0721.linmusic.core.ui.theme.MelodiaTheme
import com.lin0721.linmusic.core.ui.theme.UiMotion
import com.lin0721.linmusic.core.ui.theme.scaledBy
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.koin.android.ext.android.inject
import org.koin.core.context.GlobalContext

class MainActivity : ComponentActivity() {

    private val settingsPreferences: SettingsPreferences by inject()
    private val skinRepository: SkinRepository by inject()
    private val fontRepository: FontRepository by inject()
    private val pluginRepository: PluginRepository by inject()
    private val playerCardSource: PlayerCardSource by inject()
    private val pluginPageHost: PluginPageHost by inject()
    private val pluginCommands: PluginCommands by inject()
    private val skinImageCodec: SkinImageCodec by inject()
    private val playbackRecognitionState: PlaybackRecognitionState by inject()
    private val floatingLyricRequests: FloatingLyricRequests by inject()
    private val sleepTimerRequests: SleepTimerRequests by inject()
    private val playerPageRequests: PlayerPageRequests by inject()
    private val songLinkRequests: SongLinkRequests by inject()
    private val userPreferences: UserPreferences by inject()
    private val playerManager: PlayerManager by inject()
    private var simoFullscreenController: FullscreenController? = null
    private var frameMetricsThread: android.os.HandlerThread? = null
    private var frameMetricsListener: android.view.Window.OnFrameMetricsAvailableListener? = null
    private var useChoreographerFallback = false
    private var choreographerRunning = false
    private var lastChoreographerFrameNs = 0L
    private val choreographerCallback = object : android.view.Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!choreographerRunning) return
            val prev = lastChoreographerFrameNs
            lastChoreographerFrameNs = frameTimeNanos
            if (prev > 0L && frameTimeNanos > prev) {
                val deltaNs = frameTimeNanos - prev
                // 过滤挂起/息屏等异常长间隔（>250ms 不计为单帧掉帧）
                if (deltaNs < 250_000_000L) {
                    com.lin0721.linmusic.core.log.CarDiagnostics.recordFrameDurationNs(deltaNs)
                }
            }
            android.view.Choreographer.getInstance().postFrameCallback(this)
        }
    }
    private var isActivityForeground = false

    // 仅在 onStart 后重新获得窗口焦点时查剪贴板，避免弹窗/输入法关闭反复读取
    private var checkClipboardOnNextFocus = false

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // 本次创建时已应用的缩放百分比；偏好里的值与它不一致就重建界面
    private var appliedUiScalePercent = UiScale.DEFAULT_PERCENT

    override fun attachBaseContext(newBase: Context) {
        com.lin0721.linmusic.core.log.CarDiagnostics.markUiLaunch()
        super.attachBaseContext(newBase)
        // Activity 创建时 Koin 已由 Application 启动；车机保持原始 100% 避免覆盖配置触发 onConfigurationChanged 循环 recreate
        appliedUiScalePercent = if (SimoCompanionManager.isJiyueOrHostEnvironment(newBase)) {
            UiScale.DEFAULT_PERCENT
        } else {
            runCatching {
                runBlocking { GlobalContext.get().get<SettingsPreferences>().uiScalePercent.first() }
            }.getOrDefault(UiScale.DEFAULT_PERCENT)
        }
        val factor = UiScale.toFactor(appliedUiScalePercent)
        if (factor != 1f) applyOverrideConfiguration(newBase.resources.configuration.scaledBy(factor))
    }

    // 覆盖配置里的 dp 尺寸是创建时的快照，旋转等配置变化后会过期；车机端禁止因硬件键/模式变更触发 recreate 死循环
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val systemTag = newConfig.locales.get(0)?.toLanguageTag() ?: Locale.getDefault().toLanguageTag()
        lifecycleScope.launch {
            val language = runCatching { settingsPreferences.appLanguage.first() }.getOrDefault(AppLanguage.SYSTEM)
            AppI18n.update(language, systemTag)
        }
        if (appliedUiScalePercent != UiScale.DEFAULT_PERCENT && !SimoCompanionManager.isJiyueOrHostEnvironment(this)) {
            recreate()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        com.lin0721.linmusic.core.log.CarDiagnostics.markMilestone("Activity.onCreate")
        super.onCreate(savedInstanceState)
        com.lin0721.linmusic.core.log.CarDiagnostics.markMilestone("Activity.superOnCreate.end")
        val isJiyueEnvOnCreate = SimoCompanionManager.isJiyueOrHostEnvironment(this)
        // 手机端开启宽色域提升渐变位深；极越 6K 透明窗口保持标准色域以降低显存带宽与冷启动掉帧
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isJiyueEnvOnCreate) {
            window.colorMode = ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
        }
        if (isJiyueEnvOnCreate) {
            window.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
            window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { setTranslucent(true) }
            }
        }
        applySystemBarStyle(isDark = true)
        requestNotificationPermissionIfNeeded()
        handleLaunchIntent(intent)
        val lastCrashReport = com.lin0721.linmusic.core.log.CrashHandler.readAndClearLastCrash(this)
        if (!lastCrashReport.isNullOrBlank()) {
            val tv = android.widget.TextView(this).apply {
                text = lastCrashReport
                textSize = 13f
                setTextColor(android.graphics.Color.WHITE)
                setBackgroundColor(0xFF14161A.toInt())
                setPadding(36, 36, 36, 36)
                setTextIsSelectable(true)
            }
            val scroll = android.widget.ScrollView(this).apply { addView(tv) }
            val btn = android.widget.Button(this).apply {
                text = "已拍照记录，继续进入 Melodia"
                setOnClickListener { recreate() }
            }
            val root = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setBackgroundColor(0xFF14161A.toInt())
                setPadding(48, 84, 48, 120)
                addView(btn, android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ))
                addView(scroll, android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                ))
            }
            setContentView(root)
            return
        }
        SimoCompanionManager.ensureStarted(this)
        if (SimoCompanionManager.isJiyueOrHostEnvironment(this)) {
            val controller = FullscreenController(this, true).apply { start() }
            simoFullscreenController = controller
            SimoCompanionManager.registerFullscreenHandler { enabled, completed ->
                if (!isActivityForeground || isFinishing || isDestroyed || !window.decorView.isAttachedToWindow) {
                    completed(Wire.ResultCode.DENIED, "no_foreground_window")
                    return@registerFullscreenHandler
                }
                try {
                    controller.setFullscreen(enabled)
                    completed(Wire.ResultCode.OK, null)
                } catch (e: IllegalStateException) {
                    completed(Wire.ResultCode.ERROR, "window_unavailable")
                } catch (e: Throwable) {
                    completed(Wire.ResultCode.ERROR, e.message ?: "window_error")
                }
            }
        }

        // 监听悬浮歌词开关
        lifecycleScope.launch {
            settingsPreferences.showDesktopLrc.collectLatest { enabled ->
                if (enabled) {
                    startFloatingLyricOrRequestPermission()
                } else {
                    stopService(Intent(this@MainActivity, FloatingLyricService::class.java))
                }
            }
        }

        // 设置页松手后写入新缩放，重建界面让它落到 Activity 配置上
        lifecycleScope.launch {
            settingsPreferences.uiScalePercent.collect { percent ->
                if (percent != appliedUiScalePercent) recreate()
            }
        }

        // 应用内深浅模式同步给系统，冷启动时系统启动页据此取 values / values-night
        lifecycleScope.launch {
            settingsPreferences.themeSettings.map { it.mode }.distinctUntilChanged().collect(::syncSystemNightMode)
        }

        // 零阻塞首屏启动：主题、皮肤与引导态全部走异步 Flow/collectAsState，避免主线程 runBlocking 磁盘 IO 导致冷热启动掉帧
        val initialSystemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        skinRepository.updateSystemDark(initialSystemDark)
        val initialThemeSettings = ThemeSettings()
        val initialOnboardingCompleted: Boolean? = null

        com.lin0721.linmusic.core.log.CarDiagnostics.markMilestone("setContent")
        setContent {
            val currentStrings by AppI18n.stringsFlow.collectAsState()
            val themeSettings by settingsPreferences.themeSettings.collectAsState(initial = initialThemeSettings)
            val onboardingCompleted by remember {
                userPreferences.onboardingCompleted.map<Boolean, Boolean?> { it }
            }.collectAsState(initial = initialOnboardingCompleted)
            val systemDark = isSystemInDarkTheme()
            LaunchedEffect(systemDark) { skinRepository.updateSystemDark(systemDark) }
            val activeSkinFlow = remember { skinRepository.activeSkin.withBackdrop(skinImageCodec) }
            val activeSkin by activeSkinFlow.collectAsState(initial = ActiveSkin(null, null))
            val uiAnimationsEnabled by settingsPreferences.uiAnimationsEnabled.collectAsState(initial = true)
            val predictiveBackEnabled by settingsPreferences.predictiveBackEnabled.collectAsState(initial = false)
            val isPredictiveBackEnabled = predictiveBackEnabled && uiAnimationsEnabled && Build.VERSION.SDK_INT >= 34
            val uiMotion = remember { UiMotion() }
            LaunchedEffect(uiAnimationsEnabled) { uiMotion.enabled = uiAnimationsEnabled }
            val currentAccountPlatform by userPreferences.currentPlatform.collectAsState(initial = MusicPlatform.NETEASE)
            val pluginLayouts by pluginRepository.layouts.collectAsState()
            val resolvedFonts by fontRepository.resolvedFonts.collectAsState()
            val pluginCards = remember { PluginCardContext(playerCardSource, pluginPageHost, AndroidPluginPageUi) }
            LaunchedEffect(Unit) { pluginCommands.notices.messages.collect(ToastManager::showToast) }
            LaunchedEffect(Unit) {
                fontRepository.fallbackEvents.collect { event ->
                    val strings = AppI18n.current
                    val roleLabel = when (event.role) {
                        FontRole.GLOBAL -> strings.settings.fontRoleGlobal
                        FontRole.TITLE -> strings.settings.fontRoleTitle
                        FontRole.LYRICS -> strings.settings.fontRoleLyrics
                        FontRole.NUMBERS -> strings.settings.fontRoleNumbers
                    }
                    ToastManager.showToast(
                        strings.common.fontFallbackToast(roleLabel, event.fontName ?: event.fontId, event.reason)
                    )
                }
            }
            val uriHandler = LocalUriHandler.current
            LaunchedEffect(Unit) {
                pluginCommands.links.opens.collect { url ->
                    runCatching { uriHandler.openUri(url) }.onFailure {
                        ToastManager.showToast(AppI18n.current.common.cannotOpenBrowser)
                    }
                }
            }
            CompositionLocalProvider(
                LocalStrings provides currentStrings,
                LocalCurrentAccountPlatform provides currentAccountPlatform,
                LocalUiMotion provides uiMotion,
                LocalPredictiveBackEnabled provides isPredictiveBackEnabled,
                LocalPlayerLayouts provides pluginLayouts.specs,
                LocalPluginCards provides pluginCards,
                LocalPluginCommands provides pluginCommands
            ) {
                val simoPolicy by SimoCompanionManager.appearancePolicy.collectAsState()
                val simoHostActive by SimoCompanionManager.hostActive.collectAsState()
                val isJiyueCar = remember { SimoCompanionManager.isJiyueOrHostEnvironment(this@MainActivity) }
                val effectiveThemeSettings = remember(themeSettings, simoPolicy, simoHostActive) {
                    val scheme = simoPolicy?.contentScheme?.takeIf { it.isNotBlank() }?.lowercase()
                        ?: simoPolicy?.themeScheme?.takeIf { it.isNotBlank() }?.lowercase()
                    when {
                        simoHostActive && scheme == "dark" -> themeSettings.copy(mode = ThemeMode.DARK)
                        simoHostActive && scheme == "light" -> themeSettings.copy(mode = ThemeMode.LIGHT)
                        else -> themeSettings
                    }
                }
                MelodiaTheme(effectiveThemeSettings, activeSkin.skin, activeSkin.backdrop, resolvedFonts) {
                    val basePalette = LocalMelodiaPalette.current
                    val applyCarSafeArea = simoHostActive || isJiyueCar
                    val bgModeSolid = simoPolicy?.backgroundMode?.equals("solid", ignoreCase = true) == true
                    val useTransparentWindow = applyCarSafeArea && !bgModeSolid && (simoPolicy?.transparentWindow ?: true)
                    val surfaceOpacityPct = simoPolicy?.surfaceOpacityPercent ?: 52
                    val bgOpacityPct = simoPolicy?.backgroundOpacityPercent ?: 12
                    val currentTrack by playerManager.currentTrack.collectAsState()
                    val currentCoverUri = currentTrack?.mediaMetadata?.artworkUri
                    // 极越车机全沉浸模式（严格遵循小宇宙 companion-car-ui-guidelines §6.2 视觉语义）：
                    // transparentWindow 控制是否透出 3D 车模桌面；surfaceOpacityPercent(0..100) 控制组件底板透明度且保持文字图标不透明
                    val palette = remember(basePalette, applyCarSafeArea, useTransparentWindow, surfaceOpacityPct, activeSkin.backdrop) {
                        if (applyCarSafeArea && activeSkin.backdrop == null) {
                            val policySurface = (surfaceOpacityPct / 100f).coerceIn(0f, 1f)
                            val glassOpacity = if (useTransparentWindow) {
                                if (basePalette.isDark) (policySurface * 0.85f).coerceIn(0f, 1f) else policySurface
                            } else {
                                policySurface.coerceAtLeast(if (basePalette.isDark) 0.24f else 0.52f)
                            }
                            basePalette.copy(
                                backdrop = PaneBackdrop(
                                    dim = 0.16f,
                                    paneOpacity = glassOpacity,
                                    playerDim = 0.16f
                                )
                            )
                        } else {
                            basePalette
                        }
                    }
                    // 系统栏图标与透明窗口状态随主题与小宇宙策略实时切换
                    LaunchedEffect(palette.isDark, palette.pane, useTransparentWindow) {
                        applySystemBarStyle(palette.isDark)
                        val winColor = if (useTransparentWindow) {
                            android.graphics.Color.TRANSPARENT
                        } else {
                            palette.pane.toArgb()
                        }
                        window.setBackgroundDrawable(ColorDrawable(winColor))
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            runCatching { setTranslucent(useTransparentWindow) }
                        }
                    }
                    // 严格遵循小宇宙 UI 指南 §1：上下使用 Host 最终策略（允许小于系统栏），左右独立使用 contentLeft/RightPaddingDp（绝不叠加 left/rightInsetDp）
                    val safeTopDp = if (applyCarSafeArea) (simoPolicy?.topInsetDp ?: 64).coerceAtLeast(0).dp else 0.dp
                    val safeBottomDp = if (applyCarSafeArea) (simoPolicy?.bottomInsetDp ?: 104).coerceAtLeast(0).dp else 0.dp
                    val safeStartDp = if (applyCarSafeArea) (simoPolicy?.contentLeftPaddingDp ?: 0).coerceAtLeast(0).dp else 0.dp
                    val safeEndDp = if (applyCarSafeArea) (simoPolicy?.contentRightPaddingDp ?: 0).coerceAtLeast(0).dp else 0.dp

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                if (useTransparentWindow) {
                                    val bgAlpha = (bgOpacityPct / 100f).coerceIn(0f, 1f)
                                    val veil = if (palette.isDark) Color.Black else Color.White
                                    veil.copy(alpha = bgAlpha)
                                } else {
                                    palette.pane
                                }
                            )
                    ) {
                        // 全屏沉浸氛围层：延伸至顶部状态栏与底部 Dock 后方，彻底消除死板灰框
                        if (applyCarSafeArea && !useTransparentWindow && currentCoverUri != null) {
                            val blurCoverRequest = remember(currentCoverUri) {
                                coil3.request.ImageRequest.Builder(this@MainActivity)
                                    .data(currentCoverUri)
                                    .size(128, 128)
                                    .build()
                            }
                            AsyncImage(
                                model = blurCoverRequest,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .blur(if (isJiyueCar) 40.dp else 68.dp)
                            )
                            val veilBase = if (palette.isDark) Color.Black else Color.White
                            val topScrim = if (palette.isDark) 0.40f else 0.50f
                            val midScrim = if (palette.isDark) 0.44f else 0.42f
                            val botScrim = if (palette.isDark) 0.52f else 0.50f
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            colorStops = arrayOf(
                                                0.0f to veilBase.copy(alpha = topScrim),
                                                0.50f to veilBase.copy(alpha = midScrim),
                                                1.0f to veilBase.copy(alpha = botScrim)
                                            )
                                        )
                                    )
                            )
                        }

                        val baseDensity = androidx.compose.ui.platform.LocalDensity.current
                        val safeTopPx = with(baseDensity) { safeTopDp.roundToPx() }
                        val safeBottomPx = with(baseDensity) { safeBottomDp.roundToPx() }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (applyCarSafeArea) {
                                        Modifier
                                            .padding(
                                                top = safeTopDp,
                                                bottom = safeBottomDp,
                                                start = safeStartDp,
                                                end = safeEndDp
                                            )
                                            .consumeWindowInsets(WindowInsets.statusBars.union(WindowInsets.navigationBars))
                                    } else {
                                        Modifier
                                    }
                                )
                        ) {
                            CompositionLocalProvider(
                                LocalMelodiaPalette provides palette,
                                LocalMelodiaStatusBarConsumed provides applyCarSafeArea,
                                LocalMelodiaNavigationBarConsumed provides applyCarSafeArea,
                                com.lin0721.linmusic.core.ui.theme.LocalCarSafeTopPx provides safeTopPx,
                                com.lin0721.linmusic.core.ui.theme.LocalCarSafeBottomPx provides safeBottomPx
                            ) {
                                ThemeRevealHost(themeKey = palette to LocalSkinBackdrop.current, enabled = uiMotion.enabled) {
                                    // 首次启动页走完前不进主界面；偏好未读出时先铺主题底色
                                    when (onboardingCompleted) {
                                        true -> MelodiaApp()
                                        false -> OnboardingScreen()
                                        null -> Box(modifier = Modifier.fillMaxSize().background(palette.pane))
                                    }
                                }
                            }
                        }
                    }
                    PluginConfirmDialog(pluginCommands.confirmations)
                }
            }
        }
    }

    private fun applySystemBarStyle(isDark: Boolean) {
        val transparent = android.graphics.Color.TRANSPARENT
        val style = if (isDark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }

    private fun startChoreographerFallback() {
        if (choreographerRunning || isFinishing || isDestroyed) return
        useChoreographerFallback = true
        choreographerRunning = true
        lastChoreographerFrameNs = 0L
        android.view.Choreographer.getInstance().postFrameCallback(choreographerCallback)
        com.lin0721.linmusic.core.log.CarDiagnostics.setPerfStatus("Choreographer 兜底")
    }

    private fun stopChoreographerFallback() {
        if (!choreographerRunning) return
        choreographerRunning = false
        lastChoreographerFrameNs = 0L
        runCatching { android.view.Choreographer.getInstance().removeFrameCallback(choreographerCallback) }
    }

    override fun onStart() {
        super.onStart()
        checkClipboardOnNextFocus = true
        val isCarEnv = SimoCompanionManager.isJiyueOrHostEnvironment(this)
        if (!isCarEnv) return
        val refreshHz = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display?.refreshRate ?: 0f
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay?.refreshRate ?: 0f
            }
        }.getOrDefault(0f)
        com.lin0721.linmusic.core.log.CarDiagnostics.setDisplayRefreshRate(refreshHz)
        if (useChoreographerFallback) {
            startChoreographerFallback()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && frameMetricsListener == null) {
            window.decorView.post {
                if (isFinishing || isDestroyed) return@post
                com.lin0721.linmusic.core.log.CarDiagnostics.markFirstFrame()
                if (frameMetricsListener != null) return@post
                runCatching {
                    val ht = android.os.HandlerThread("car-frame-metrics").apply { start() }
                    val handler = android.os.Handler(ht.looper)
                    val listener = android.view.Window.OnFrameMetricsAvailableListener { _, metrics, dropCount ->
                        val totalNs = metrics.getMetric(android.view.FrameMetrics.TOTAL_DURATION)
                        if (totalNs > 0L) {
                            com.lin0721.linmusic.core.log.CarDiagnostics.recordFrameDurationNs(totalNs)
                        } else if (dropCount > 0) {
                            com.lin0721.linmusic.core.log.CarDiagnostics.recordFrameDurationNs(dropCount * 16_666_667L)
                        }
                    }
                    window.addOnFrameMetricsAvailableListener(listener, handler)
                    frameMetricsThread = ht
                    frameMetricsListener = listener
                    com.lin0721.linmusic.core.log.CarDiagnostics.setPerfStatus("FrameMetrics 已挂载")
                    // 极越定制 ROM 透明窗口可能屏蔽 FrameMetrics：2 秒后仍为 0 帧则自动切换 Choreographer
                    window.decorView.postDelayed({
                        if (!isFinishing && !isDestroyed && isActivityForeground &&
                            com.lin0721.linmusic.core.log.CarDiagnostics.totalFrameCount() == 0L
                        ) {
                            startChoreographerFallback()
                        }
                    }, 2_000L)
                }.onFailure { err ->
                    com.lin0721.linmusic.core.log.CarDiagnostics.setPerfStatus("FrameMetrics 失败(${err.javaClass.simpleName})，切 Choreographer")
                    startChoreographerFallback()
                }
            }
        }
    }

    override fun onStop() {
        stopChoreographerFallback()
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleLaunchIntent(intent)
    }

    // 识曲结果通知、快捷设置磁贴长按、悬浮歌词设置、通知栏定时关闭按钮与桌面小组件拉起：交给界面层打开对应页面
    private fun handleLaunchIntent(intent: Intent?) {
        when (intent?.action) {
            ACTION_OPEN_RECOGNITION_RESULT -> playbackRecognitionState.requestOpenResult()
            TileService.ACTION_QS_TILE_PREFERENCES -> handleTilePreferencesIntent(intent)
            ACTION_OPEN_LYRIC_SETTINGS -> floatingLyricRequests.requestOpenSettings()
            ACTION_OPEN_SLEEP_TIMER_FROM_NOTIFICATION -> sleepTimerRequests.requestOpenTimer()
            ACTION_OPEN_PLAYER_PAGE -> playerPageRequests.requestOpenPlayer()
            Intent.ACTION_VIEW, Intent.ACTION_SEND -> handleSongLink(intent)
        }
    }

    private fun handleTilePreferencesIntent(intent: Intent) {
        val component = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_COMPONENT_NAME)
        }
        val matchesTile = component == null ||
            (component.packageName == packageName && component.className == RecognitionTileService::class.java.name)
        if (matchesTile) {
            playbackRecognitionState.requestOpenPage()
        }
    }

    // 浏览器点开网易云链接、或别的应用把分享文案发进来：认出目标交给界面层
    private fun handleSongLink(intent: Intent) {
        val text = if (intent.action == Intent.ACTION_SEND) {
            intent.getStringExtra(Intent.EXTRA_TEXT)
        } else {
            intent.dataString
        }
        NeteaseLink.target(text)?.let { target ->
            if (!text.isNullOrBlank()) {
                songLinkRequests.markSelfHandled(text)
                lifecycleScope.launch { settingsPreferences.setLastHandledClipboardLink(text) }
            }
            songLinkRequests.request(target)
            return
        }
        val shortLink = NeteaseLink.shortLink(text)
        if (shortLink == null) {
            ToastManager.showToast(AppI18n.current.common.unsupportedOrExpiredLink)
            return
        }
        lifecycleScope.launch {
            val target = NeteaseLink.resolve(shortLink)
            if (target != null) {
                if (!text.isNullOrBlank()) {
                    songLinkRequests.markSelfHandled(text)
                    settingsPreferences.setLastHandledClipboardLink(text)
                }
                songLinkRequests.request(target)
            } else {
                ToastManager.showToast(AppI18n.current.common.unsupportedOrExpiredLink)
            }
        }
    }

    // 复制链接再点图标进来时系统不会给 Intent，只能读剪贴板兜一次
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android 10 起剪贴板只对有焦点的应用开放，仅在切回前台后拿回焦点时读取一次
        if (hasFocus && checkClipboardOnNextFocus) {
            checkClipboardOnNextFocus = false
            promptClipboardLink()
        }
    }

    private fun promptClipboardLink() {
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        if (!clipboard.hasPrimaryClip()) return
        val description = clipboard.primaryClipDescription
        if (description != null && !description.hasMimeType("text/*")) return

        lifecycleScope.launch {
            if (!settingsPreferences.clipboardLinkEnabled.first()) return@launch
            val text = clipboard.primaryClip
                ?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)
                ?.coerceToText(this@MainActivity)
                ?.toString()
                ?.takeIf { it.isNotBlank() }
                ?: return@launch

            if (songLinkRequests.isRecentlyHandled(text) ||
                text == settingsPreferences.lastHandledClipboardLink.first()
            ) {
                return@launch
            }

            val direct = NeteaseLink.target(text)
            val shortLink = if (direct == null) NeteaseLink.shortLink(text) else null
            if (direct == null && shortLink == null) return@launch

            if (direct != null) {
                songLinkRequests.offerClipboard(ClipboardLink(direct, text))
                settingsPreferences.setLastHandledClipboardLink(text)
                return@launch
            }

            // 短链解析成功后再标记为已处理，避免弱网/断网失败被永久跳过
            val target = NeteaseLink.resolve(shortLink!!) ?: return@launch
            songLinkRequests.offerClipboard(ClipboardLink(target, text))
            settingsPreferences.setLastHandledClipboardLink(text)
        }
    }

    override fun onPause() {
        isActivityForeground = false
        super.onPause()
    }

    override fun onDestroy() {
        stopChoreographerFallback()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            frameMetricsListener?.let { listener ->
                runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
            }
            frameMetricsListener = null
        }
        frameMetricsThread?.quitSafely()
        frameMetricsThread = null
        SimoCompanionManager.registerFullscreenHandler(null)
        runCatching { simoFullscreenController?.close() }
        simoFullscreenController = null
        super.onDestroy()
    }


    override fun onResume() {
        super.onResume()
        isActivityForeground = true
        lifecycleScope.launch {
            val enabled = settingsPreferences.showDesktopLrc.first()
            if (enabled && android.provider.Settings.canDrawOverlays(this@MainActivity)) {
                startService(Intent(this@MainActivity, FloatingLyricService::class.java))
            }
        }
    }

    // 应用级夜间模式 API 31 起才有，更低版本启动页只能跟随系统
    private fun syncSystemNightMode(mode: ThemeMode) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val uiModeManager = getSystemService(UiModeManager::class.java) ?: return
        val nightMode = when (mode) {
            ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
            ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
            ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
        }
        runCatching { uiModeManager.setApplicationNightMode(nightMode) }
    }

    // Android 13+ 需要运行时授权才能显示系统通知
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // 有悬浮窗权限则直接启动桌面歌词，否则需要前往系统设置授权
    private fun startFloatingLyricOrRequestPermission() {
        if (android.provider.Settings.canDrawOverlays(this)) {
            startService(Intent(this, FloatingLyricService::class.java))
            return
        }
        android.widget.Toast.makeText(
            this,
            AppI18n.current.common.overlayPermissionRequiredForDesktopLyric,
            android.widget.Toast.LENGTH_LONG
        ).show()
        startActivity(
            Intent(
                android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:$packageName")
            )
        )
    }
}

