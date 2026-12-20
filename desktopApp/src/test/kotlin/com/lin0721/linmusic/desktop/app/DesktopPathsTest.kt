package com.lin0721.linmusic.desktop.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class DesktopPathsTest {

    @Test
    fun cacheRootDefaultsWhenNothingSelected() {
        assertEquals(DesktopPaths.defaultCacheRoot, DesktopPaths.cacheRootFor(null))
    }

    @Test
    fun selectedFolderGetsADedicatedSubfolder() {
        val selected = File("D:/Music")

        assertEquals(File(selected, "MelodiaCache"), DesktopPaths.cacheRootFor(selected))
    }

    @Test
    fun downloadTempStaysInDefaultLocation() {
        assertEquals(DesktopPaths.defaultCacheRoot, DesktopPaths.downloadTempDir.parentFile)
    }

    @Test
    fun linuxUsesXdgDefaultsAndWritableRuntimeDir() {
        val runtime = File("/run/user/1000")
        val resolved = resolveDesktopPaths(
            osName = "Linux",
            env = { key -> if (key == "XDG_RUNTIME_DIR") runtime.path else null },
            userHome = "/home/alice",
            isWritableDir = { it == runtime }
        )

        assertEquals(File("/home/alice/.local/share/melodia"), resolved.dataDir)
        assertEquals(File("/home/alice/.config/melodia"), resolved.configDir)
        assertEquals(File("/home/alice/.cache/melodia"), resolved.cacheRoot)
        assertEquals(File(runtime, "melodia"), resolved.runtimeDir)
    }

    @Test
    fun linuxRespectsCustomXdgEnvAndFallsBackWhenRuntimeUnwritable() {
        val env = mapOf(
            "XDG_DATA_HOME" to "/custom/data",
            "XDG_CONFIG_HOME" to "/custom/config",
            "XDG_CACHE_HOME" to "/custom/cache",
            "XDG_RUNTIME_DIR" to "/readonly/runtime"
        )
        val resolved = resolveDesktopPaths(
            osName = "Linux",
            env = env::get,
            userHome = "/home/alice",
            isWritableDir = { false }
        )

        assertEquals(File("/custom/data/melodia"), resolved.dataDir)
        assertEquals(File("/custom/config/melodia"), resolved.configDir)
        assertEquals(File("/custom/cache/melodia"), resolved.cacheRoot)
        assertEquals(resolved.dataDir, resolved.runtimeDir)
    }

    @Test
    fun linuxFallsBackToDataDirWhenRuntimeMissing() {
        val resolved = resolveDesktopPaths(
            osName = "Linux",
            env = { null },
            userHome = "/home/alice"
        )

        assertEquals(resolved.dataDir, resolved.runtimeDir)
    }

    @Test
    fun windowsKeepsAppDataPathsAndRuntimeInDataDir() {
        val env = mapOf(
            "APPDATA" to "C:\\Users\\Alice\\AppData\\Roaming",
            "LOCALAPPDATA" to "C:\\Users\\Alice\\AppData\\Local"
        )
        val resolved = resolveDesktopPaths(
            osName = "Windows 11",
            env = env::get,
            userHome = "C:\\Users\\Alice"
        )

        assertEquals(File("C:\\Users\\Alice\\AppData\\Roaming", "Melodia"), resolved.dataDir)
        assertEquals(resolved.dataDir, resolved.configDir)
        assertEquals(File(File("C:\\Users\\Alice\\AppData\\Local", "Melodia"), "cache"), resolved.cacheRoot)
        assertEquals(resolved.dataDir, resolved.runtimeDir)
    }
}
