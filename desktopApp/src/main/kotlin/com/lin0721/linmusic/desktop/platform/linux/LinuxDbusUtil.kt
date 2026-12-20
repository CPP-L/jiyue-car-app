package com.lin0721.linmusic.desktop.platform.linux

import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.types.Variant

internal const val DBUS_SERVICE_NAME = "org.freedesktop.DBus"
internal const val DBUS_OBJECT_PATH = "/org/freedesktop/DBus"

internal fun unwrapVariant(raw: Any?): Any? {
    var current = raw
    repeat(4) {
        if (current is Variant<*>) {
            current = current.value
        } else {
            return current
        }
    }
    return current
}

internal fun hasSessionBusName(connection: DBusConnection, name: String): Boolean =
    runCatching {
        val bus = connection.getRemoteObject(DBUS_SERVICE_NAME, DBUS_OBJECT_PATH, DBus::class.java)
        bus.NameHasOwner(name)
    }.getOrDefault(false)
