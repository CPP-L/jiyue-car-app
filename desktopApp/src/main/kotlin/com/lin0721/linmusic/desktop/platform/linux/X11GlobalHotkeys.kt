package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.desktop.platform.GlobalHotkeyService
import com.lin0721.linmusic.desktop.platform.HotkeyAction
import com.lin0721.linmusic.desktop.platform.HotkeyCombo
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.SwingUtilities

private const val TAG = "X11GlobalHotkeys"
private const val POLL_INTERVAL_MS = 25L

private data class X11GrabBinding(
    val keycode: Int,
    val modifiers: Int,
    val action: HotkeyAction,
    val custom: Boolean
)

private data class X11MediaKey(val keysym: Long, val action: HotkeyAction)

private val x11MediaKeys = listOf(
    X11MediaKey(XF86_AUDIO_PLAY, HotkeyAction.PlayPause),
    X11MediaKey(XF86_AUDIO_NEXT, HotkeyAction.Next),
    X11MediaKey(XF86_AUDIO_PREV, HotkeyAction.Previous)
)

// 独立 Display + 独立线程执行 XGrabKey 并读取 KeyPress 事件
internal class X11GlobalHotkeys : GlobalHotkeyService {

    private val x11: LibX11? by lazy { LibX11.loadOrNull() }

    override val isSupported: Boolean
        get() = probeDisplayAvailable()

    @Volatile override var onAction: ((HotkeyAction) -> Unit)? = null

    private val _failed = MutableStateFlow<Set<HotkeyAction>>(emptySet())
    override val failed: StateFlow<Set<HotkeyAction>> = _failed.asStateFlow()

    @Volatile private var customConfig: Map<HotkeyAction, HotkeyCombo?> = HotkeyCombo.defaults
    @Volatile private var mediaKeysEnabled = true

    private val running = AtomicBoolean(false)
    private val reloadRequested = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)

    private var thread: Thread? = null

    @Volatile private var lastGrabErrorCode = 0
    @Volatile private var grabDisplay: Pointer? = null

    // 必须保持强引用，避免 GC 回收原生回调
    private val errorHandler = object : XErrorHandler {
        override fun apply(display: Pointer?, errorEvent: XErrorEvent?): Int {
            val code = errorEvent?.error_code?.toInt()?.and(0xFF) ?: 0
            if (display == grabDisplay && code == X11Constants.BAD_ACCESS) {
                lastGrabErrorCode = code
            }
            return 0
        }
    }

    override fun start() {
        if (!running.compareAndSet(false, true)) return
        val ready = CountDownLatch(1)
        thread = Thread({ runLoop(ready) }, "linux-x11-hotkeys").apply {
            isDaemon = true
            start()
        }
        ready.await()
    }

    override fun stop() {
        if (!running.compareAndSet(true, false)) return
        thread?.join(1000)
        thread = null
        _failed.value = emptySet()
    }

    override fun apply(custom: Map<HotkeyAction, HotkeyCombo?>, mediaKeys: Boolean) {
        customConfig = custom
        mediaKeysEnabled = mediaKeys
        reloadRequested.set(true)
    }

    override fun pause() {
        paused.set(true)
        reloadRequested.set(true)
    }

    override fun resume() {
        if (paused.compareAndSet(true, false)) {
            reloadRequested.set(true)
        }
    }

    private fun probeDisplayAvailable(): Boolean {
        val lib = x11 ?: return false
        return try {
            val dpy = lib.XOpenDisplay(null) ?: return false
            lib.XCloseDisplay(dpy)
            true
        } catch (_: LinkageError) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun runLoop(ready: CountDownLatch) {
        val lib = x11
        val dpy = try {
            lib?.XOpenDisplay(null)
        } catch (e: LinkageError) {
            AppLogger.w(TAG, "打开 X11 Display 失败，全局热键不可用", e)
            null
        } catch (e: RuntimeException) {
            AppLogger.w(TAG, "打开 X11 Display 失败，全局热键不可用", e)
            null
        }
        if (lib == null || dpy == null) {
            running.set(false)
            ready.countDown()
            return
        }

        val root = lib.XDefaultRootWindow(dpy)
        var grabbed = if (paused.get()) emptyList() else grabAll(lib, dpy, root)
        val event = XKeyEvent()
        ready.countDown()

        try {
            while (running.get()) {
                if (reloadRequested.compareAndSet(true, false)) {
                    ungrabAll(lib, dpy, root, grabbed)
                    grabbed = if (paused.get()) emptyList() else grabAll(lib, dpy, root)
                }
                while (running.get() && lib.XPending(dpy) > 0) {
                    lib.XNextEvent(dpy, event)
                    if (event.type != X11Constants.KEY_PRESS || paused.get()) continue
                    val normalizedState = normalizeX11EventModifiers(event.state)
                    val binding = grabbed.firstOrNull {
                        it.keycode == event.keycode && it.modifiers == normalizedState
                    } ?: continue
                    val action = binding.action
                    SwingUtilities.invokeLater { onAction?.invoke(action) }
                }
                if (running.get()) {
                    try {
                        Thread.sleep(POLL_INTERVAL_MS)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }
        } catch (e: LinkageError) {
            AppLogger.w(TAG, "X11 全局热键事件循环异常退出", e)
        } catch (e: RuntimeException) {
            AppLogger.w(TAG, "X11 全局热键事件循环异常退出", e)
        } finally {
            runCatching { ungrabAll(lib, dpy, root, grabbed) }
            runCatching { lib.XCloseDisplay(dpy) }
            running.set(false)
        }
    }

    // XSetErrorHandler 是进程级全局回调，只在抓键同步窗口内临时替换，避免吞掉 AWT 自身的 X 错误
    private fun grabAll(lib: LibX11, dpy: Pointer, root: NativeLong): List<X11GrabBinding> {
        lib.XSync(dpy, false)
        grabDisplay = dpy
        val previousHandler = lib.XSetErrorHandler(errorHandler)
        try {
            return grabAllLocked(lib, dpy, root)
        } finally {
            lib.XSync(dpy, false)
            lib.XSetErrorHandler(previousHandler)
            grabDisplay = null
        }
    }

    private fun grabAllLocked(lib: LibX11, dpy: Pointer, root: NativeLong): List<X11GrabBinding> {
        val result = mutableListOf<X11GrabBinding>()
        val failedActions = mutableSetOf<HotkeyAction>()

        if (mediaKeysEnabled) {
            for (media in x11MediaKeys) {
                val keycode = lib.XKeysymToKeycode(dpy, NativeLong(media.keysym)).toInt() and 0xFF
                if (keycode == 0) continue
                if (grabKeyWithLocks(lib, dpy, root, keycode, 0)) {
                    result += X11GrabBinding(keycode, 0, media.action, custom = false)
                }
            }
        }

        for ((action, combo) in customConfig) {
            if (combo == null) continue
            val keysym = vkToX11KeySym(combo.vk) ?: run {
                failedActions += action
                continue
            }
            val keycode = lib.XKeysymToKeycode(dpy, NativeLong(keysym)).toInt() and 0xFF
            if (keycode == 0) {
                failedActions += action
                continue
            }
            val modifiers = toX11Modifiers(combo.modifiers)
            if (grabKeyWithLocks(lib, dpy, root, keycode, modifiers)) {
                result += X11GrabBinding(keycode, modifiers, action, custom = true)
            } else {
                AppLogger.w(TAG, "X11 热键已被占用：${action.label}")
                failedActions += action
            }
        }

        _failed.value = failedActions
        return result
    }

    private fun grabKeyWithLocks(
        lib: LibX11,
        dpy: Pointer,
        root: NativeLong,
        keycode: Int,
        baseModifiers: Int
    ): Boolean {
        val masks = expandLockModifierMasks(baseModifiers)
        val grabbedMasks = mutableListOf<Int>()
        for (mask in masks) {
            lastGrabErrorCode = 0
            lib.XGrabKey(
                dpy,
                keycode,
                mask,
                root,
                false,
                X11Constants.GRAB_MODE_ASYNC,
                X11Constants.GRAB_MODE_ASYNC
            )
            // XGrabKey 错误通过异步 XError 上报，需 XSync 后检查
            lib.XSync(dpy, false)
            if (lastGrabErrorCode != 0) {
                grabbedMasks.forEach { lib.XUngrabKey(dpy, keycode, it, root) }
                lib.XSync(dpy, false)
                return false
            }
            grabbedMasks += mask
        }
        return true
    }

    private fun ungrabAll(lib: LibX11, dpy: Pointer, root: NativeLong, bindings: List<X11GrabBinding>) {
        for (binding in bindings) {
            for (mask in expandLockModifierMasks(binding.modifiers)) {
                lib.XUngrabKey(dpy, binding.keycode, mask, root)
            }
        }
        lib.XFlush(dpy)
    }
}
