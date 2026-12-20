package com.lin0721.linmusic.desktop.platform.linux

import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.NativeLongByReference

internal object X11Constants {
    const val CLIENT_MESSAGE = 33
    const val CURRENT_TIME = 0L
    const val NONE = 0L
    const val SUBSTRUCTURE_NOTIFY_MASK = 1L shl 19
    const val SUBSTRUCTURE_REDIRECT_MASK = 1L shl 20

    const val NET_WM_MOVERESIZE_SIZE_TOPLEFT = 0L
    const val NET_WM_MOVERESIZE_SIZE_TOP = 1L
    const val NET_WM_MOVERESIZE_SIZE_TOPRIGHT = 2L
    const val NET_WM_MOVERESIZE_SIZE_RIGHT = 3L
    const val NET_WM_MOVERESIZE_SIZE_BOTTOMRIGHT = 4L
    const val NET_WM_MOVERESIZE_SIZE_BOTTOM = 5L
    const val NET_WM_MOVERESIZE_SIZE_BOTTOMLEFT = 6L
    const val NET_WM_MOVERESIZE_SIZE_LEFT = 7L
    const val NET_WM_MOVERESIZE_MOVE = 8L

    const val SHAPE_SET = 0
    const val SHAPE_INPUT = 2
    const val UNSORTED = 0

    const val KEY_PRESS = 2
    const val GRAB_MODE_ASYNC = 1
    const val BAD_ACCESS = 10

    const val SHIFT_MASK = 1 shl 0
    const val LOCK_MASK = 1 shl 1
    const val CONTROL_MASK = 1 shl 2
    const val MOD1_MASK = 1 shl 3
    const val MOD2_MASK = 1 shl 4
    const val IGNORE_LOCK_MASK = LOCK_MASK or MOD2_MASK
}

@Structure.FieldOrder(
    "type",
    "serial",
    "send_event",
    "display",
    "window",
    "message_type",
    "format",
    "data0",
    "data1",
    "data2",
    "data3",
    "data4",
    "pad"
)
internal class XClientMessageEvent : Structure() {
    @JvmField var type: Int = 0
    @JvmField var serial: NativeLong = NativeLong(0)
    @JvmField var send_event: Int = 0
    @JvmField var display: Pointer? = null
    @JvmField var window: NativeLong = NativeLong(0)
    @JvmField var message_type: NativeLong = NativeLong(0)
    @JvmField var format: Int = 0
    @JvmField var data0: NativeLong = NativeLong(0)
    @JvmField var data1: NativeLong = NativeLong(0)
    @JvmField var data2: NativeLong = NativeLong(0)
    @JvmField var data3: NativeLong = NativeLong(0)
    @JvmField var data4: NativeLong = NativeLong(0)
    // 补齐到 XEvent 联合体大小（LP64 下 192 字节）
    @JvmField var pad: LongArray = LongArray(12)
}

@Structure.FieldOrder(
    "type",
    "serial",
    "send_event",
    "display",
    "window",
    "root",
    "subwindow",
    "time",
    "x",
    "y",
    "x_root",
    "y_root",
    "state",
    "keycode",
    "same_screen",
    "pad"
)
internal class XKeyEvent : Structure() {
    @JvmField var type: Int = 0
    @JvmField var serial: NativeLong = NativeLong(0)
    @JvmField var send_event: Int = 0
    @JvmField var display: Pointer? = null
    @JvmField var window: NativeLong = NativeLong(0)
    @JvmField var root: NativeLong = NativeLong(0)
    @JvmField var subwindow: NativeLong = NativeLong(0)
    @JvmField var time: NativeLong = NativeLong(0)
    @JvmField var x: Int = 0
    @JvmField var y: Int = 0
    @JvmField var x_root: Int = 0
    @JvmField var y_root: Int = 0
    @JvmField var state: Int = 0
    @JvmField var keycode: Int = 0
    @JvmField var same_screen: Int = 0
    @JvmField var pad: LongArray = LongArray(12)
}

@Structure.FieldOrder(
    "type",
    "display",
    "resourceid",
    "serial",
    "error_code",
    "request_code",
    "minor_code"
)
internal class XErrorEvent : Structure() {
    @JvmField var type: Int = 0
    @JvmField var display: Pointer? = null
    @JvmField var resourceid: NativeLong = NativeLong(0)
    @JvmField var serial: NativeLong = NativeLong(0)
    @JvmField var error_code: Byte = 0
    @JvmField var request_code: Byte = 0
    @JvmField var minor_code: Byte = 0
}

internal interface XErrorHandler : Callback {
    fun apply(display: Pointer?, errorEvent: XErrorEvent?): Int
}

internal interface LibX11 : Library {
    fun XOpenDisplay(displayName: String?): Pointer?
    fun XCloseDisplay(display: Pointer): Int
    fun XDefaultRootWindow(display: Pointer): NativeLong
    fun XInternAtom(display: Pointer, atomName: String, onlyIfExists: Boolean): NativeLong
    fun XUngrabPointer(display: Pointer, time: NativeLong): Int
    fun XSendEvent(
        display: Pointer,
        w: NativeLong,
        propagate: Boolean,
        eventMask: NativeLong,
        eventSend: XClientMessageEvent
    ): Int
    fun XFlush(display: Pointer): Int
    fun XSync(display: Pointer, discard: Boolean): Int
    fun XPending(display: Pointer): Int
    fun XNextEvent(display: Pointer, eventReturn: XKeyEvent): Int
    fun XKeysymToKeycode(display: Pointer, keysym: NativeLong): Byte
    fun XGrabKey(
        display: Pointer,
        keycode: Int,
        modifiers: Int,
        grabWindow: NativeLong,
        ownerEvents: Boolean,
        pointerMode: Int,
        keyboardMode: Int
    ): Int
    fun XUngrabKey(
        display: Pointer,
        keycode: Int,
        modifiers: Int,
        grabWindow: NativeLong
    ): Int
    fun XSetErrorHandler(handler: XErrorHandler?): Pointer?
    fun XSetErrorHandler(handler: Pointer?): Pointer?
    fun XQueryPointer(
        display: Pointer,
        w: NativeLong,
        rootReturn: NativeLongByReference,
        childReturn: NativeLongByReference,
        rootXReturn: IntByReference,
        rootYReturn: IntByReference,
        winXReturn: IntByReference,
        winYReturn: IntByReference,
        maskReturn: IntByReference
    ): Boolean

    companion object {
        fun loadOrNull(): LibX11? = try {
            Native.load("X11", LibX11::class.java)
        } catch (_: LinkageError) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }
}

internal interface LibXext : Library {
    fun XShapeQueryExtension(
        display: Pointer,
        eventBaseReturn: IntByReference,
        errorBaseReturn: IntByReference
    ): Boolean

    fun XShapeCombineRectangles(
        display: Pointer,
        dest: NativeLong,
        destKind: Int,
        xOff: Int,
        yOff: Int,
        rectangles: Pointer?,
        nRects: Int,
        op: Int,
        ordering: Int
    )

    fun XShapeCombineMask(
        display: Pointer,
        dest: NativeLong,
        destKind: Int,
        xOff: Int,
        yOff: Int,
        src: NativeLong,
        op: Int
    )

    companion object {
        fun loadOrNull(): LibXext? = try {
            Native.load("Xext", LibXext::class.java)
        } catch (_: LinkageError) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }
}
