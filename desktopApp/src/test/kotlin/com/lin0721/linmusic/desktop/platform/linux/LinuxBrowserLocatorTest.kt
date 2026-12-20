package com.lin0721.linmusic.desktop.platform.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class LinuxBrowserLocatorTest {

    @Test
    fun followsCandidatePriorityAcrossPath() {
        val available = setOf(
            File("/usr/bin/google-chrome"),
            File("/usr/local/bin/chromium")
        )
        val found = findLinuxChromiumBrowser(
            pathEnv = "/usr/bin:/usr/local/bin",
            pathSeparator = ":",
            isExecutable = { it in available }
        )
        assertEquals(File("/usr/local/bin/chromium"), found)
    }

    @Test
    fun fallsBackToEdgeWhenEarlierBrowsersMissing() {
        val available = setOf(File("/opt/microsoft/msedge/microsoft-edge-stable"))
        val found = findLinuxChromiumBrowser(
            pathEnv = "/usr/bin:/opt/microsoft/msedge",
            pathSeparator = ":",
            isExecutable = { it in available }
        )
        assertEquals(File("/opt/microsoft/msedge/microsoft-edge-stable"), found)
    }

    @Test
    fun returnsNullWhenPathEmptyOrNoExecutableFound() {
        assertNull(findLinuxChromiumBrowser(pathEnv = "", pathSeparator = ":", isExecutable = { true }))
        assertNull(findLinuxChromiumBrowser(pathEnv = "/usr/bin", pathSeparator = ":", isExecutable = { false }))
    }

    @Test
    fun checksAllExpectedCandidatesInOrder() {
        assertEquals(
            listOf(
                "chromium",
                "chromium-browser",
                "google-chrome",
                "google-chrome-stable",
                "brave",
                "brave-browser",
                "microsoft-edge",
                "microsoft-edge-stable"
            ),
            CHROMIUM_BROWSER_CANDIDATES
        )
    }
}
