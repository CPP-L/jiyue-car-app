package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.desktop.ui.tray.TrayMenuEntry
import org.freedesktop.dbus.types.Variant
import java.awt.image.BufferedImage

internal data class LinuxMenuNode(
    val id: Int,
    val properties: Map<String, Variant<*>>,
    val onClick: (() -> Unit)? = null
)

// 将 TrayMenuEntry 与可选标题转为 dbusmenu 扁平节点列表
internal fun buildLinuxMenuNodes(
    header: String?,
    entries: List<TrayMenuEntry>
): List<LinuxMenuNode> {
    val result = ArrayList<LinuxMenuNode>(entries.size + 2)
    var nextId = 1
    if (!header.isNullOrBlank()) {
        result.add(
            LinuxMenuNode(
                id = nextId++,
                properties = mapOf(
                    "label" to Variant(header),
                    "enabled" to Variant(false),
                    "visible" to Variant(true)
                )
            )
        )
        result.add(
            LinuxMenuNode(
                id = nextId++,
                properties = mapOf(
                    "type" to Variant("separator"),
                    "visible" to Variant(true)
                )
            )
        )
    }
    for (entry in entries) {
        when (entry) {
            is TrayMenuEntry.Action -> result.add(
                LinuxMenuNode(
                    id = nextId++,
                    properties = mapOf(
                        "label" to Variant(entry.label),
                        "enabled" to Variant(true),
                        "visible" to Variant(true)
                    ),
                    onClick = entry.onClick
                )
            )
            is TrayMenuEntry.Toggle -> result.add(
                LinuxMenuNode(
                    id = nextId++,
                    properties = mapOf(
                        "label" to Variant(entry.label),
                        "enabled" to Variant(true),
                        "visible" to Variant(true),
                        "toggle-type" to Variant("checkmark"),
                        "toggle-state" to Variant(if (entry.checked) 1 else 0)
                    ),
                    onClick = { entry.onChange(!entry.checked) }
                )
            )
            TrayMenuEntry.Divider -> result.add(
                LinuxMenuNode(
                    id = nextId++,
                    properties = mapOf(
                        "type" to Variant("separator"),
                        "visible" to Variant(true)
                    )
                )
            )
        }
    }
    return result
}

// BufferedImage 转为 SNI IconPixmap 所需的 ARGB32 大端字节数组
internal fun imageToArgb32Bytes(image: BufferedImage): ByteArray {
    val width = image.width
    val height = image.height
    val out = ByteArray(width * height * 4)
    var offset = 0
    for (y in 0 until height) {
        for (x in 0 until width) {
            val argb = image.getRGB(x, y)
            out[offset++] = ((argb ushr 24) and 0xFF).toByte()
            out[offset++] = ((argb ushr 16) and 0xFF).toByte()
            out[offset++] = ((argb ushr 8) and 0xFF).toByte()
            out[offset++] = (argb and 0xFF).toByte()
        }
    }
    return out
}
