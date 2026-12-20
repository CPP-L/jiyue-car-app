package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.desktop.ui.tray.TrayMenuEntry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage

class LinuxTrayModelTest {

    @Test
    fun buildLinuxMenuNodesMatchesTrayEntries() {
        var clicked = 0
        var toggledTo: Boolean? = null
        val nodes = buildLinuxMenuNodes(
            header = "正在播放：歌名",
            entries = listOf(
                TrayMenuEntry.Action("显示主窗口") { clicked++ },
                TrayMenuEntry.Divider,
                TrayMenuEntry.Toggle("桌面歌词", checked = true) { toggledTo = it }
            )
        )

        assertEquals(5, nodes.size)
        assertEquals("正在播放：歌名", nodes[0].properties["label"]?.value)
        assertFalse(nodes[0].properties["enabled"]?.value as Boolean)
        assertEquals("separator", nodes[1].properties["type"]?.value)
        assertEquals("显示主窗口", nodes[2].properties["label"]?.value)
        nodes[2].onClick?.invoke()
        assertEquals(1, clicked)
        assertEquals("separator", nodes[3].properties["type"]?.value)
        assertEquals("checkmark", nodes[4].properties["toggle-type"]?.value)
        assertEquals(1, nodes[4].properties["toggle-state"]?.value)
        nodes[4].onClick?.invoke()
        assertEquals(false, toggledTo)
        assertTrue(nodes.map { it.id }.distinct().size == nodes.size)
    }

    @Test
    fun imageToArgb32BytesEncodesBigEndianArgb() {
        val image = BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, 0x11223344)
        image.setRGB(1, 0, 0xAABBCCDD.toInt())
        val bytes = imageToArgb32Bytes(image)
        assertArrayEquals(
            byteArrayOf(0x11, 0x22, 0x33, 0x44, 0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte()),
            bytes
        )
    }
}
