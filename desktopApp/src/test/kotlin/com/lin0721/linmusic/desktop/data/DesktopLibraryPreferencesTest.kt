package com.lin0721.linmusic.desktop.data

import com.lin0721.linmusic.core.preferences.PreferencesStores
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.prefs.Preferences

class DesktopLibraryPreferencesTest {

    private val dir: File = Files.createTempDirectory("library-prefs-test").toFile()

    @After
    fun cleanup() {
        dir.deleteRecursively()
    }

    private fun store(name: String = "library_${UUID.randomUUID()}.preferences_pb") =
        PreferencesStores.get(File(dir, name))

    @Test
    fun readsAndWritesValuesInDataStore() {
        val fileName = "rw_${UUID.randomUUID()}.preferences_pb"
        val prefs = DesktopLibraryPreferences(store(fileName), legacyPrefsProvider = { null })

        prefs.setPinnedIds(42L, setOf("p1", "p2"))
        prefs.setCustomPlaylistOrder(42L, listOf("p2", "p1"))
        prefs.setSortOrderName("RECENT")
        prefs.setGridView(true)

        val reloaded = DesktopLibraryPreferences(store(fileName), legacyPrefsProvider = { null })
        assertEquals(setOf("p1", "p2"), reloaded.pinnedIds(42L))
        assertEquals(listOf("p2", "p1"), reloaded.customPlaylistOrder(42L))
        assertEquals("RECENT", reloaded.sortOrderName())
        assertTrue(reloaded.isGridView())
    }

    @Test
    fun migratesLegacyJavaPrefsOnceAndRemovesNode() {
        val nodePath = "melodia/test_${UUID.randomUUID()}"
        val root = Preferences.userRoot()
        val legacy = root.node(nodePath)
        legacy.put("pinned_ids_7", "a,b")
        legacy.put("custom_playlist_order_7", "b,a")
        legacy.put("sort_order", "NAME")
        legacy.putBoolean("is_grid_view", true)
        legacy.flush()

        try {
            val prefs = DesktopLibraryPreferences(store(), legacyPrefsProvider = { legacy })
            assertEquals(setOf("a", "b"), prefs.pinnedIds(7L))
            assertEquals(listOf("b", "a"), prefs.customPlaylistOrder(7L))
            assertEquals("NAME", prefs.sortOrderName())
            assertTrue(prefs.isGridView())
            assertFalse(root.nodeExists(nodePath))
        } finally {
            runCatching {
                if (root.nodeExists(nodePath)) {
                    root.node(nodePath).removeNode()
                    root.flush()
                }
            }
        }
    }

    @Test
    fun withoutLegacyNodeChecksOnlyOnce() {
        val fileName = "once_${UUID.randomUUID()}.preferences_pb"
        var probes = 0
        DesktopLibraryPreferences(store(fileName), legacyPrefsProvider = { probes++; null }).sortOrderName()
        DesktopLibraryPreferences(store(fileName), legacyPrefsProvider = { probes++; null }).sortOrderName()
        assertEquals(1, probes)
    }

    @Test
    fun migrationFailureDoesNotCrash() {
        val prefs = DesktopLibraryPreferences(store(), legacyPrefsProvider = { error("prefs unavailable") })

        assertTrue(prefs.pinnedIds(1L).isEmpty())
        assertFalse(prefs.isGridView())
    }
}
