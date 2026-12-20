package com.lin0721.linmusic.desktop.di

import com.lin0721.linmusic.desktop.platform.AutoStartService
import com.lin0721.linmusic.desktop.platform.BrowserLocator
import com.lin0721.linmusic.desktop.platform.GlobalHotkeyService
import com.lin0721.linmusic.desktop.platform.LoopbackCaptureService
import com.lin0721.linmusic.desktop.platform.MediaSessionService
import com.lin0721.linmusic.desktop.platform.WindowEffects
import com.lin0721.linmusic.desktop.platform.fallback.fallbackPlatformModule
import com.lin0721.linmusic.desktop.platform.linux.LinuxAutoStart
import com.lin0721.linmusic.desktop.platform.linux.LinuxWindowEffects
import com.lin0721.linmusic.desktop.platform.linux.MprisMediaSession
import com.lin0721.linmusic.desktop.platform.linux.linuxPlatformModule
import com.lin0721.linmusic.desktop.platform.windows.windowsPlatformModule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.koin.dsl.koinApplication

class PlatformModuleTest {

    @Test
    fun selectsWindowsModuleOnWindows() {
        assertSame(windowsPlatformModule, platformModuleFor("Windows 11"))
        assertSame(windowsPlatformModule, platformModuleFor("windows 10"))
    }

    @Test
    fun selectsLinuxModuleOnLinux() {
        assertSame(linuxPlatformModule, platformModuleFor("Linux"))
        assertSame(linuxPlatformModule, platformModuleFor("linux"))
    }

    @Test
    fun fallsBackOnOtherSystems() {
        assertSame(fallbackPlatformModule, platformModuleFor("Mac OS X"))
        assertSame(fallbackPlatformModule, platformModuleFor(""))
    }

    // 三个模块都要能解析出全部平台服务，缺一个启动时才会暴露
    @Test
    fun allModulesProvideEveryService() {
        listOf(windowsPlatformModule, linuxPlatformModule, fallbackPlatformModule).forEach { module ->
            val koin = koinApplication { modules(module) }.koin
            assertNotNull(koin.get<MediaSessionService>())
            assertNotNull(koin.get<GlobalHotkeyService>())
            assertNotNull(koin.get<AutoStartService>())
            assertNotNull(koin.get<WindowEffects>())
            assertNotNull(koin.get<BrowserLocator>())
            assertNotNull(koin.get<LoopbackCaptureService>())
            koin.close()
        }
    }

    @Test
    fun linuxModuleResolvesNativeImplementations() {
        val koin = koinApplication { modules(linuxPlatformModule) }.koin
        assertTrue(koin.get<MediaSessionService>() is MprisMediaSession)
        assertTrue(koin.get<WindowEffects>() is LinuxWindowEffects)
        assertTrue(koin.get<AutoStartService>() is LinuxAutoStart)
        koin.close()
    }

    @Test
    fun fallbackDisablesEverything() {
        val koin = koinApplication { modules(fallbackPlatformModule) }.koin
        assertFalse(koin.get<MediaSessionService>().start())
        assertFalse(koin.get<GlobalHotkeyService>().isSupported)
        assertNotNull(koin.get<AutoStartService>().unavailableReason)
        assertFalse(koin.get<WindowEffects>().supportsClickThrough)
        assertFalse(koin.get<WindowEffects>().supportsBorderlessFullscreen)
        assertNull(koin.get<BrowserLocator>().findChromiumBrowser())
        assertFalse(koin.get<LoopbackCaptureService>().isSupported)
        koin.close()
    }
}
