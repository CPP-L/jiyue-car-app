package com.lin0721.linmusic.desktop.platform.linux

import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinuxPortalSettingsTest {

    @Test
    fun parseColorSchemeSupportsNestedVariantsAndUInt32() {
        assertTrue(parsePortalColorScheme(UInt32(0)) == true)
        assertFalse(parsePortalColorScheme(UInt32(1)) == true)
        assertTrue(parsePortalColorScheme(UInt32(2)) == true)
        assertTrue(parsePortalColorScheme(Variant(Variant(UInt32(2)))) == true)
        assertFalse(parsePortalColorScheme(Variant(Variant(1))) == true)
        assertNull(parsePortalColorScheme(UInt32(99)))
        assertNull(parsePortalColorScheme("dark"))
        assertNull(parsePortalColorScheme(null))
    }

    @Test
    fun parseAccentColorValidatesRangeAndConvertsToRgb() {
        assertEquals(0xFF8000, parsePortalAccentColor(arrayOf(1.0, 0.5, 0.0)))
        assertEquals(0x336699, parsePortalAccentColor(Variant(listOf(0.2, 0.4, 0.6), "ad")))
        assertEquals(0xFFFFFF, parsePortalAccentColor(doubleArrayOf(1.0, 1.0, 1.0)))
        assertNull(parsePortalAccentColor(arrayOf(-0.1, 0.5, 0.5)))
        assertNull(parsePortalAccentColor(arrayOf(1.1, 0.5, 0.5)))
        assertNull(parsePortalAccentColor(arrayOf(Double.NaN, 0.5, 0.5)))
        assertNull(parsePortalAccentColor(arrayOf(0.5, 0.5)))
        assertNull(parsePortalAccentColor(null))
    }
}
