package com.lin0721.linmusic.desktop.platform.linux

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LinuxAutoStartTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("melodia-autostart-test").toFile()
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    @Test
    fun resolvesAutostartFileFromXdgConfigHomeOrHomeFallback() {
        val xdgFile = resolveAutostartDesktopFile(
            env = { key -> if (key == "XDG_CONFIG_HOME") "/custom/config" else null },
            userHome = "/home/tester"
        )
        assertEquals(File("/custom/config/autostart/melodia.desktop"), xdgFile)

        val fallbackFile = resolveAutostartDesktopFile(
            env = { null },
            userHome = "/home/tester"
        )
        assertEquals(File("/home/tester/.config/autostart/melodia.desktop"), fallbackFile)
    }

    @Test
    fun prefersAppImageOverJpackagePath() {
        val appImage = resolveAutostartExecPath(
            env = { key -> if (key == "APPIMAGE") "/opt/Melodia.AppImage" else null },
            getProperty = { key -> if (key == "jpackage.app-path") "/usr/bin/melodia" else null }
        )
        assertEquals("/opt/Melodia.AppImage", appImage)

        val jpackage = resolveAutostartExecPath(
            env = { null },
            getProperty = { key -> if (key == "jpackage.app-path") "/usr/bin/melodia" else null }
        )
        assertEquals("/usr/bin/melodia", jpackage)

        assertNull(resolveAutostartExecPath(env = { null }, getProperty = { null }))
    }

    @Test
    fun formatsDesktopEntryAndEscapesSpaces() {
        val content = buildAutostartDesktopEntry("/opt/My Apps/Melodia.AppImage")
        assertTrue(content.contains("[Desktop Entry]"))
        assertTrue(content.contains("Type=Application"))
        assertTrue(content.contains("Name=Melodia"))
        assertTrue(content.contains("Exec=\"/opt/My Apps/Melodia.AppImage\""))
        assertTrue(content.contains("Terminal=false"))
        assertTrue(content.contains("X-GNOME-Autostart-enabled=true"))
    }

    @Test
    fun togglesDesktopFileOnDisk() {
        val file = File(tempDir, "autostart/melodia.desktop")
        val service = LinuxAutoStart(desktopFile = file, execPath = "/usr/bin/melodia")
        assertNull(service.unavailableReason)
        assertFalse(service.isEnabled())

        assertTrue(service.setEnabled(true))
        assertTrue(file.isFile)
        assertTrue(service.isEnabled())

        assertTrue(service.setEnabled(false))
        assertFalse(file.exists())
        assertFalse(service.isEnabled())
    }

    @Test
    fun unavailableWhenNoExecPath() {
        val file = File(tempDir, "autostart/melodia.desktop")
        val service = LinuxAutoStart(desktopFile = file, execPath = null)
        assertNotNull(service.unavailableReason)
        assertFalse(service.isEnabled())
        assertFalse(service.setEnabled(true))
    }
}
