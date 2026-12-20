package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.desktop.platform.GlobalHotkeyService
import com.lin0721.linmusic.desktop.platform.HotkeyAction
import com.lin0721.linmusic.desktop.platform.HotkeyCombo
import kotlinx.coroutines.flow.StateFlow

// Wayland 会话优先使用 Portal GlobalShortcuts，不可用时回退 X11 XGrabKey
internal class LinuxGlobalHotkeys(
    private val preferPortal: Boolean = isWaylandSession(),
    private val portal: PortalGlobalHotkeys = PortalGlobalHotkeys(),
    private val x11: X11GlobalHotkeys = X11GlobalHotkeys()
) : GlobalHotkeyService {

    @Volatile private var active: GlobalHotkeyService = if (preferPortal) portal else x11

    override val isSupported: Boolean
        get() = active.isSupported || x11.isSupported

    override val usesSystemConfiguration: Boolean
        get() = active.usesSystemConfiguration

    override var onAction: ((HotkeyAction) -> Unit)? = null
        set(value) {
            field = value
            portal.onAction = value
            x11.onAction = value
        }

    override val failed: StateFlow<Set<HotkeyAction>>
        get() = active.failed

    @Volatile private var customConfig: Map<HotkeyAction, HotkeyCombo?> = HotkeyCombo.defaults
    @Volatile private var mediaKeysEnabled = true

    override fun start() {
        if (preferPortal && portal.startSession()) {
            active = portal
            portal.apply(customConfig, mediaKeysEnabled)
            portal.rebindIfPreviouslyBound()
            return
        }
        active = x11
        x11.apply(customConfig, mediaKeysEnabled)
        x11.start()
    }

    override fun stop() {
        portal.stop()
        x11.stop()
    }

    override fun apply(custom: Map<HotkeyAction, HotkeyCombo?>, mediaKeys: Boolean) {
        customConfig = custom
        mediaKeysEnabled = mediaKeys
        active.apply(custom, mediaKeys)
    }

    override fun pause() = active.pause()

    override fun resume() = active.resume()

    override fun openSystemConfiguration() = active.openSystemConfiguration()
}
