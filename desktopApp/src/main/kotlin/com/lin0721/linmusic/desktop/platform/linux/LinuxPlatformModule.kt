package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.desktop.platform.AutoStartService
import com.lin0721.linmusic.desktop.platform.BrowserLocator
import com.lin0721.linmusic.desktop.platform.GlobalHotkeyService
import com.lin0721.linmusic.desktop.platform.LoopbackCaptureService
import com.lin0721.linmusic.desktop.platform.MediaSessionService
import com.lin0721.linmusic.desktop.platform.TaskbarThumbnailService
import com.lin0721.linmusic.desktop.platform.WindowEffects
import com.lin0721.linmusic.desktop.platform.fallback.NoopTaskbarThumbnail
import org.koin.dsl.module

// 不用 includes 复用 fallback：被包含模块后加载，会覆盖这里的 Linux 实现
val linuxPlatformModule = module {
    single { MprisMediaSession() }
    single<MediaSessionService> { get<MprisMediaSession>() }
    single { LinuxPortalSettings() }
    single<WindowEffects> { LinuxWindowEffects(get()) }
    single<AutoStartService> { LinuxAutoStart() }
    single<BrowserLocator> { BrowserLocator { findLinuxChromiumBrowser() } }
    single<GlobalHotkeyService> { LinuxGlobalHotkeys() }
    single<TaskbarThumbnailService> { NoopTaskbarThumbnail() }
    single<LoopbackCaptureService> { LinuxPulseLoopbackCaptureService() }
}
