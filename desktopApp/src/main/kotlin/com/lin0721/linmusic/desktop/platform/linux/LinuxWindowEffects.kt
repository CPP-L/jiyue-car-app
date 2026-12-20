package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.desktop.platform.BorderlessFullscreenRestore
import com.lin0721.linmusic.desktop.platform.WindowEdge
import com.lin0721.linmusic.desktop.platform.WindowEffects
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.NativeLongByReference
import java.awt.HeadlessException
import java.awt.Point
import java.awt.Window

private const val TAG = "LinuxWindowEffects"

// Linux X11 窗口能力：拖动/缩放协议、XShape 输入穿透与全局光标读取；深浅色取自 Portal
internal class LinuxWindowEffects(private val portal: LinuxPortalSettings) : WindowEffects {

    private val lock = Any()
    private val x11: LibX11? by lazy { LibX11.loadOrNull() }
    private val xext: LibXext? by lazy { LibXext.loadOrNull() }

    private var display: Pointer? = null
    private var displayAttempted = false
    private var moveResizeAtom: NativeLong = NativeLong(X11Constants.NONE)
    private var shapeSupported: Boolean? = null

    override val supportsClickThrough: Boolean
        get() = withDisplay { dpy ->
            val cached = shapeSupported
            if (cached != null) return@withDisplay cached
            val ext = xext ?: run {
                shapeSupported = false
                return@withDisplay false
            }
            val supported = try {
                ext.XShapeQueryExtension(dpy, IntByReference(), IntByReference())
            } catch (e: LinkageError) {
                AppLogger.w(TAG, "探测 XShape 扩展失败", e)
                false
            }
            shapeSupported = supported
            supported
        } ?: false

    override val supportsBorderlessFullscreen: Boolean = false

    override fun install(window: Window) = Unit

    override fun uninstall(window: Window) = Unit

    override fun applyFrame(window: Window, maximized: Boolean, borderRgb: Int) = Unit

    override fun systemBorderAccent(): Int? = portal.accentRgb()

    override fun systemAppsUseLightTheme(): Boolean = portal.appsUseLightTheme()

    override fun observeSystemTheme(onChanged: () -> Unit): () -> Unit = portal.observe(onChanged)

    override fun setClickThrough(window: Window, enabled: Boolean) {
        val xid = windowXid(window) ?: return
        val ext = xext ?: return
        withDisplay { dpy ->
            if (!isShapeSupported(dpy, ext)) return@withDisplay
            try {
                if (enabled) {
                    ext.XShapeCombineRectangles(
                        dpy,
                        NativeLong(xid),
                        X11Constants.SHAPE_INPUT,
                        0,
                        0,
                        null,
                        0,
                        X11Constants.SHAPE_SET,
                        X11Constants.UNSORTED
                    )
                } else {
                    // 传入 None 重置输入区域为整个窗口
                    ext.XShapeCombineMask(
                        dpy,
                        NativeLong(xid),
                        X11Constants.SHAPE_INPUT,
                        0,
                        0,
                        NativeLong(X11Constants.NONE),
                        X11Constants.SHAPE_SET
                    )
                }
                x11?.XFlush(dpy)
            } catch (e: LinkageError) {
                AppLogger.w(TAG, "设置鼠标穿透失败", e)
            } catch (e: RuntimeException) {
                AppLogger.w(TAG, "设置鼠标穿透失败", e)
            }
        }
    }

    override fun enterBorderlessFullscreen(window: Window): BorderlessFullscreenRestore? = null

    override fun exitBorderlessFullscreen(window: Window, restore: BorderlessFullscreenRestore) = Unit

    override fun beginSystemMove(window: Window): Boolean =
        sendMoveResize(window, X11Constants.NET_WM_MOVERESIZE_MOVE)

    override fun beginSystemResize(window: Window, edge: WindowEdge): Boolean =
        sendMoveResize(window, edge.toMoveResizeDirection())

    override fun cursorPhysicalPosition(): Point? = withDisplay { dpy ->
        val lib = x11 ?: return@withDisplay null
        queryPointer(lib, dpy)
    }

    private fun sendMoveResize(window: Window, direction: Long): Boolean {
        val xid = windowXid(window) ?: return false
        return withDisplay { dpy ->
            val lib = x11 ?: return@withDisplay false
            val atom = resolveMoveResizeAtom(lib, dpy) ?: return@withDisplay false
            val cursor = queryPointer(lib, dpy) ?: return@withDisplay false
            val root = lib.XDefaultRootWindow(dpy)
            val event = XClientMessageEvent().apply {
                type = X11Constants.CLIENT_MESSAGE
                this.display = dpy
                this.window = NativeLong(xid)
                message_type = atom
                format = 32
                data0 = NativeLong(cursor.x.toLong())
                data1 = NativeLong(cursor.y.toLong())
                data2 = NativeLong(direction)
                data3 = NativeLong(1L)
                data4 = NativeLong(1L)
            }
            try {
                // 先释放 AWT 的指针抓取，否则窗口管理器不会接管移动/缩放
                lib.XUngrabPointer(dpy, NativeLong(X11Constants.CURRENT_TIME))
                val mask = NativeLong(X11Constants.SUBSTRUCTURE_REDIRECT_MASK or X11Constants.SUBSTRUCTURE_NOTIFY_MASK)
                val sent = lib.XSendEvent(dpy, root, false, mask, event) != 0
                lib.XFlush(dpy)
                sent
            } catch (e: LinkageError) {
                AppLogger.w(TAG, "发送 _NET_WM_MOVERESIZE 失败", e)
                false
            } catch (e: RuntimeException) {
                AppLogger.w(TAG, "发送 _NET_WM_MOVERESIZE 失败", e)
                false
            }
        } ?: false
    }

    private fun queryPointer(lib: LibX11, dpy: Pointer): Point? = try {
        val root = lib.XDefaultRootWindow(dpy)
        val rootX = IntByReference()
        val rootY = IntByReference()
        val ok = lib.XQueryPointer(
            dpy,
            root,
            NativeLongByReference(),
            NativeLongByReference(),
            rootX,
            rootY,
            IntByReference(),
            IntByReference(),
            IntByReference()
        )
        if (ok) Point(rootX.value, rootY.value) else null
    } catch (e: LinkageError) {
        AppLogger.w(TAG, "读取光标位置失败", e)
        null
    } catch (e: RuntimeException) {
        AppLogger.w(TAG, "读取光标位置失败", e)
        null
    }

    private fun resolveMoveResizeAtom(lib: LibX11, dpy: Pointer): NativeLong? {
        if (moveResizeAtom.toLong() != X11Constants.NONE) return moveResizeAtom
        val atom = lib.XInternAtom(dpy, "_NET_WM_MOVERESIZE", false)
        if (atom.toLong() == X11Constants.NONE) return null
        moveResizeAtom = atom
        return atom
    }

    private fun isShapeSupported(dpy: Pointer, ext: LibXext): Boolean {
        shapeSupported?.let { return it }
        val supported = try {
            ext.XShapeQueryExtension(dpy, IntByReference(), IntByReference())
        } catch (e: LinkageError) {
            AppLogger.w(TAG, "探测 XShape 扩展失败", e)
            false
        }
        shapeSupported = supported
        return supported
    }

    private fun <T> withDisplay(block: (Pointer) -> T): T? = synchronized(lock) {
        val lib = x11 ?: return null
        if (!displayAttempted) {
            displayAttempted = true
            display = try {
                lib.XOpenDisplay(null)
            } catch (e: LinkageError) {
                AppLogger.w(TAG, "打开 X11 Display 失败", e)
                null
            } catch (e: RuntimeException) {
                AppLogger.w(TAG, "打开 X11 Display 失败", e)
                null
            }
            if (display == null) {
                AppLogger.w(TAG, "当前环境无可用 X11 Display，窗口原生增强已禁用")
            }
        }
        val dpy = display ?: return null
        block(dpy)
    }

    // 通过 JNA 内置 JAWT 获取 XID，无需开放 sun.awt.X11
    private fun windowXid(window: Window): Long? {
        if (!window.isDisplayable) return null
        return try {
            Native.getWindowID(window).takeIf { it != 0L }
        } catch (e: HeadlessException) {
            AppLogger.w(TAG, "获取窗口 XID 失败", e)
            null
        } catch (e: LinkageError) {
            AppLogger.w(TAG, "获取窗口 XID 失败", e)
            null
        } catch (e: RuntimeException) {
            AppLogger.w(TAG, "获取窗口 XID 失败", e)
            null
        }
    }

    private fun WindowEdge.toMoveResizeDirection(): Long = when (this) {
        WindowEdge.Left -> X11Constants.NET_WM_MOVERESIZE_SIZE_LEFT
        WindowEdge.Right -> X11Constants.NET_WM_MOVERESIZE_SIZE_RIGHT
        WindowEdge.Top -> X11Constants.NET_WM_MOVERESIZE_SIZE_TOP
        WindowEdge.Bottom -> X11Constants.NET_WM_MOVERESIZE_SIZE_BOTTOM
        WindowEdge.TopLeft -> X11Constants.NET_WM_MOVERESIZE_SIZE_TOPLEFT
        WindowEdge.TopRight -> X11Constants.NET_WM_MOVERESIZE_SIZE_TOPRIGHT
        WindowEdge.BottomLeft -> X11Constants.NET_WM_MOVERESIZE_SIZE_BOTTOMLEFT
        WindowEdge.BottomRight -> X11Constants.NET_WM_MOVERESIZE_SIZE_BOTTOMRIGHT
    }
}
