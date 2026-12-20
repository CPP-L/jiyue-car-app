package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.desktop.platform.HotkeyAction
import com.lin0721.linmusic.desktop.platform.HotkeyCombo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinuxHotkeyMappingTest {

    @Test
    fun detectsWaylandSessionFromEnv() {
        assertTrue(isWaylandSession { if (it == "WAYLAND_DISPLAY") "wayland-0" else null })
        assertFalse(isWaylandSession { if (it == "WAYLAND_DISPLAY") "" else null })
        assertFalse(isWaylandSession { null })
    }

    @Test
    fun mapsModifiersAndExpandsLockMasks() {
        val base = toX11Modifiers(HotkeyCombo.MOD_CTRL or HotkeyCombo.MOD_ALT or HotkeyCombo.MOD_SHIFT)
        assertEquals(
            X11Constants.CONTROL_MASK or X11Constants.MOD1_MASK or X11Constants.SHIFT_MASK,
            base
        )
        assertArrayEquals(
            intArrayOf(
                base,
                base or X11Constants.LOCK_MASK,
                base or X11Constants.MOD2_MASK,
                base or X11Constants.LOCK_MASK or X11Constants.MOD2_MASK
            ),
            expandLockModifierMasks(base)
        )
        assertEquals(
            X11Constants.CONTROL_MASK or X11Constants.MOD1_MASK,
            normalizeX11EventModifiers(
                X11Constants.CONTROL_MASK or X11Constants.MOD1_MASK or X11Constants.LOCK_MASK or X11Constants.MOD2_MASK
            )
        )
    }

    @Test
    fun mapsVirtualKeysToX11KeySyms() {
        assertEquals('p'.code.toLong(), vkToX11KeySym('P'.code))
        assertEquals('5'.code.toLong(), vkToX11KeySym('5'.code))
        assertEquals(0xFFBEL, vkToX11KeySym(0x70)) // F1
        assertEquals(0xFFC9L, vkToX11KeySym(0x7B)) // F12
        assertEquals(0x0020L, vkToX11KeySym(0x20)) // Space
        assertEquals(0xFF51L, vkToX11KeySym(0x25)) // Left
        assertEquals(0xFFFFL, vkToX11KeySym(0x2E)) // Delete
        assertNull(vkToX11KeySym(0x01))
    }

    @Test
    fun buildsPortalPreferredTriggerAndRequestPath() {
        assertEquals(
            "CTRL+ALT+p",
            buildPortalPreferredTrigger(HotkeyCombo(HotkeyCombo.MOD_CTRL or HotkeyCombo.MOD_ALT, 'P'.code))
        )
        assertEquals(
            "CTRL+SHIFT+Left",
            buildPortalPreferredTrigger(HotkeyCombo(HotkeyCombo.MOD_CTRL or HotkeyCombo.MOD_SHIFT, 0x25))
        )
        assertEquals(
            "ALT+F5",
            buildPortalPreferredTrigger(HotkeyCombo(HotkeyCombo.MOD_ALT, 0x74))
        )
        assertEquals(
            "/org/freedesktop/portal/desktop/request/1_42/melodia_create_1",
            buildPortalRequestPath(":1.42", "melodia_create_1")
        )
    }

    @Test
    fun roundTripsPortalShortcutIds() {
        for (action in HotkeyAction.entries) {
            val id = toPortalShortcutId(action)
            assertEquals(action, portalActionFromId(id))
        }
        assertNull(portalActionFromId("unknown-id"))
    }
}
