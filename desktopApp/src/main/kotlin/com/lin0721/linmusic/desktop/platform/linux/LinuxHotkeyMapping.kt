package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.desktop.platform.HotkeyAction
import com.lin0721.linmusic.desktop.platform.HotkeyCombo

internal const val XF86_AUDIO_PLAY = 0x1008FF14L
internal const val XF86_AUDIO_PREV = 0x1008FF16L
internal const val XF86_AUDIO_NEXT = 0x1008FF17L

private const val VK_SPACE = 0x20
private const val VK_PRIOR = 0x21
private const val VK_NEXT = 0x22
private const val VK_END = 0x23
private const val VK_HOME = 0x24
private const val VK_LEFT = 0x25
private const val VK_UP = 0x26
private const val VK_RIGHT = 0x27
private const val VK_DOWN = 0x28
private const val VK_INSERT = 0x2D
private const val VK_DELETE = 0x2E
private const val VK_F1 = 0x70
private const val VK_F12 = 0x7B

internal fun isWaylandSession(env: (String) -> String? = System::getenv): Boolean =
    !env("WAYLAND_DISPLAY").isNullOrBlank()

internal fun toX11Modifiers(modifiers: Int): Int {
    var mask = 0
    if (modifiers and HotkeyCombo.MOD_CTRL != 0) mask = mask or X11Constants.CONTROL_MASK
    if (modifiers and HotkeyCombo.MOD_ALT != 0) mask = mask or X11Constants.MOD1_MASK
    if (modifiers and HotkeyCombo.MOD_SHIFT != 0) mask = mask or X11Constants.SHIFT_MASK
    return mask
}

// 展开 NumLock 与 CapsLock 组合，避免锁定键开启时热键失效
internal fun expandLockModifierMasks(baseMask: Int): IntArray = intArrayOf(
    baseMask,
    baseMask or X11Constants.LOCK_MASK,
    baseMask or X11Constants.MOD2_MASK,
    baseMask or X11Constants.LOCK_MASK or X11Constants.MOD2_MASK
)

internal fun normalizeX11EventModifiers(state: Int): Int =
    state and (X11Constants.CONTROL_MASK or X11Constants.MOD1_MASK or X11Constants.SHIFT_MASK)

internal fun vkToX11KeySym(vk: Int): Long? = when (vk) {
    in 'A'.code..'Z'.code -> (vk - 'A'.code + 'a'.code).toLong()
    in '0'.code..'9'.code -> vk.toLong()
    in VK_F1..VK_F12 -> 0xFFBEL + (vk - VK_F1)
    VK_SPACE -> 0x0020L
    VK_PRIOR -> 0xFF55L
    VK_NEXT -> 0xFF56L
    VK_END -> 0xFF57L
    VK_HOME -> 0xFF50L
    VK_LEFT -> 0xFF51L
    VK_UP -> 0xFF52L
    VK_RIGHT -> 0xFF53L
    VK_DOWN -> 0xFF54L
    VK_INSERT -> 0xFF63L
    VK_DELETE -> 0xFFFFL
    else -> null
}

private fun vkToPortalKeyName(vk: Int): String? = when (vk) {
    in 'A'.code..'Z'.code -> (vk - 'A'.code + 'a'.code).toChar().toString()
    in '0'.code..'9'.code -> vk.toChar().toString()
    in VK_F1..VK_F12 -> "F${vk - VK_F1 + 1}"
    VK_SPACE -> "space"
    VK_PRIOR -> "Prior"
    VK_NEXT -> "Next"
    VK_END -> "End"
    VK_HOME -> "Home"
    VK_LEFT -> "Left"
    VK_UP -> "Up"
    VK_RIGHT -> "Right"
    VK_DOWN -> "Down"
    VK_INSERT -> "Insert"
    VK_DELETE -> "Delete"
    else -> null
}

// 生成 XDG shortcuts 规范的 preferred_trigger 字符串，例如 CTRL+ALT+p
internal fun buildPortalPreferredTrigger(combo: HotkeyCombo): String? {
    val key = vkToPortalKeyName(combo.vk) ?: return null
    val parts = buildList {
        if (combo.modifiers and HotkeyCombo.MOD_CTRL != 0) add("CTRL")
        if (combo.modifiers and HotkeyCombo.MOD_ALT != 0) add("ALT")
        if (combo.modifiers and HotkeyCombo.MOD_SHIFT != 0) add("SHIFT")
        add(key)
    }
    return parts.joinToString("+")
}

internal fun toPortalShortcutId(action: HotkeyAction): String = when (action) {
    HotkeyAction.PlayPause -> "melodia-play-pause"
    HotkeyAction.Previous -> "melodia-previous"
    HotkeyAction.Next -> "melodia-next"
    HotkeyAction.VolumeUp -> "melodia-volume-up"
    HotkeyAction.VolumeDown -> "melodia-volume-down"
    HotkeyAction.ToggleDesktopLyric -> "melodia-toggle-desktop-lyric"
    HotkeyAction.ToggleDesktopLyricLock -> "melodia-toggle-desktop-lyric-lock"
}

internal fun portalActionFromId(id: String): HotkeyAction? =
    HotkeyAction.entries.firstOrNull { toPortalShortcutId(it) == id }

internal fun buildPortalRequestPath(uniqueName: String, token: String): String {
    val sender = uniqueName.removePrefix(":").replace('.', '_')
    return "/org/freedesktop/portal/desktop/request/$sender/$token"
}
