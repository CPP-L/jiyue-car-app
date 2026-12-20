package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.core.log.AppLogger
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

private const val TAG = "LinuxPortalSettings"

internal const val PORTAL_BUS_NAME = "org.freedesktop.portal.Desktop"
internal const val PORTAL_OBJECT_PATH = "/org/freedesktop/portal/desktop"
internal const val PORTAL_APPEARANCE_NAMESPACE = "org.freedesktop.appearance"
internal const val PORTAL_KEY_COLOR_SCHEME = "color-scheme"
internal const val PORTAL_KEY_ACCENT_COLOR = "accent-color"

@DBusInterfaceName("org.freedesktop.portal.Settings")
internal interface PortalSettingsInterface : DBusInterface {
    fun Read(namespace: String, key: String): Variant<*>
    fun ReadOne(namespace: String, key: String): Variant<*>

    class SettingChanged(
        path: String,
        val namespace: String,
        val key: String,
        val value: Variant<*>
    ) : DBusSignal(path, namespace, key, value)
}

// 解析 xdg-desktop-portal 的 color-scheme：0 无偏好 / 2 浅色 -> true；1 深色 -> false
internal fun parsePortalColorScheme(raw: Any?): Boolean? {
    val value = unwrapVariant(raw) ?: return null
    val code = when (value) {
        is UInt32 -> value.toInt()
        is Int -> value
        is Long -> value.toInt()
        is Short -> value.toInt()
        is Byte -> value.toInt()
        is UInt -> value.toInt()
        is Number -> value.toInt()
        else -> return null
    }
    return when (code) {
        0, 2 -> true
        1 -> false
        else -> null
    }
}

// 解析 xdg-desktop-portal 的 accent-color：(ddd) 0.0..1.0 RGB 三元组 -> 0xRRGGBB
internal fun parsePortalAccentColor(raw: Any?): Int? {
    val value = unwrapVariant(raw) ?: return null
    val components = when (value) {
        is Array<*> -> value.toList()
        is List<*> -> value
        is DoubleArray -> value.toList()
        else -> extractStructFields(value)
    } ?: return null
    if (components.size < 3) return null
    val r = (components[0] as? Number)?.toDouble() ?: return null
    val g = (components[1] as? Number)?.toDouble() ?: return null
    val b = (components[2] as? Number)?.toDouble() ?: return null
    if (!isUnitChannel(r) || !isUnitChannel(g) || !isUnitChannel(b)) return null
    val ri = (r * 255.0).roundToInt().coerceIn(0, 255)
    val gi = (g * 255.0).roundToInt().coerceIn(0, 255)
    val bi = (b * 255.0).roundToInt().coerceIn(0, 255)
    return (ri shl 16) or (gi shl 8) or bi
}

private fun isUnitChannel(value: Double): Boolean =
    !value.isNaN() && !value.isInfinite() && value in 0.0..1.0

private fun extractStructFields(value: Any): List<Any?>? {
    val fields = value.javaClass.declaredFields
        .filter { !it.isSynthetic && (Number::class.java.isAssignableFrom(it.type) || it.type == Double::class.javaPrimitiveType) }
    if (fields.size < 3) return null
    return runCatching {
        fields.map {
            it.isAccessible = true
            it.get(value)
        }
    }.getOrNull()
}

// 通过 org.freedesktop.portal.Settings 读取与监听系统外观设置
internal class LinuxPortalSettings {

    fun appsUseLightTheme(): Boolean {
        val raw = readAppearanceKey(PORTAL_KEY_COLOR_SCHEME) ?: return true
        return parsePortalColorScheme(raw) ?: true
    }

    fun accentRgb(): Int? {
        val raw = readAppearanceKey(PORTAL_KEY_ACCENT_COLOR) ?: return null
        return parsePortalAccentColor(raw)
    }

    fun observe(onChanged: () -> Unit): () -> Unit {
        val conn = openPortalConnection() ?: return {}
        val handler = DBusSigHandler<PortalSettingsInterface.SettingChanged> { signal ->
            if (signal.namespace == PORTAL_APPEARANCE_NAMESPACE &&
                (signal.key == PORTAL_KEY_COLOR_SCHEME || signal.key == PORTAL_KEY_ACCENT_COLOR)
            ) {
                runCatching { onChanged() }
            }
        }
        val registered = runCatching {
            conn.addSigHandler(PortalSettingsInterface.SettingChanged::class.java, handler)
        }.onFailure {
            AppLogger.w(TAG, "订阅 Portal SettingChanged 失败", it)
        }.isSuccess
        if (!registered) {
            runCatching { conn.close() }
            return {}
        }
        val closed = AtomicBoolean(false)
        return {
            if (closed.compareAndSet(false, true)) {
                runCatching {
                    conn.removeSigHandler(PortalSettingsInterface.SettingChanged::class.java, handler)
                }
                runCatching { conn.close() }
            }
        }
    }

    private fun readAppearanceKey(key: String): Variant<*>? {
        val conn = openPortalConnection() ?: return null
        return try {
            val portal = conn.getRemoteObject(
                PORTAL_BUS_NAME,
                PORTAL_OBJECT_PATH,
                PortalSettingsInterface::class.java
            )
            // 新版 portal 提供 ReadOne（单层 Variant），旧版只有 Read（双层 Variant）
            runCatching { portal.ReadOne(PORTAL_APPEARANCE_NAMESPACE, key) }
                .recoverCatching { portal.Read(PORTAL_APPEARANCE_NAMESPACE, key) }
                .getOrNull()
        } catch (_: Exception) {
            null
        } finally {
            runCatching { conn.close() }
        }
    }

    private fun openPortalConnection(): DBusConnection? {
        val conn = runCatching { DBusConnectionBuilder.forSessionBus().build() }.getOrNull() ?: return null
        if (!hasSessionBusName(conn, PORTAL_BUS_NAME)) {
            runCatching { conn.close() }
            return null
        }
        return conn
    }
}
