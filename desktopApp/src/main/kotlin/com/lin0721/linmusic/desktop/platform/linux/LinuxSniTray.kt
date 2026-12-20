package com.lin0721.linmusic.desktop.platform.linux

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.desktop.ui.tray.TrayMenuEntry
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.Tuple
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.awt.image.BufferedImage
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

private const val TAG = "LinuxSniTray"
private const val SNI_WATCHER_BUS_NAME = "org.kde.StatusNotifierWatcher"
private const val SNI_WATCHER_OBJECT_PATH = "/StatusNotifierWatcher"
private const val SNI_ITEM_INTERFACE = "org.kde.StatusNotifierItem"
private const val SNI_ITEM_OBJECT_PATH = "/StatusNotifierItem"
private const val DBUS_MENU_INTERFACE = "com.canonical.dbusmenu"
private const val DBUS_MENU_OBJECT_PATH = "/MenuBar"
private const val WATCHER_CACHE_MS = 3_000L

@DBusInterfaceName("org.kde.StatusNotifierWatcher")
internal interface StatusNotifierWatcherInterface : DBusInterface {
    fun RegisterStatusNotifierItem(service: String)
}

internal class SniIconPixmap(
    @field:Position(0) val width: Int,
    @field:Position(1) val height: Int,
    @field:Position(2) val bytes: ByteArray
) : Struct()

internal class SniToolTip(
    @field:Position(0) val iconName: String,
    @field:Position(1) val iconPixmap: List<SniIconPixmap>,
    @field:Position(2) val title: String,
    @field:Position(3) val description: String
) : Struct()

@DBusInterfaceName("org.kde.StatusNotifierItem")
internal interface StatusNotifierItemInterface : DBusInterface {
    fun ContextMenu(x: Int, y: Int)
    fun Activate(x: Int, y: Int)
    fun SecondaryActivate(x: Int, y: Int)
    fun Scroll(delta: Int, orientation: String)

    class NewTitle(path: String) : DBusSignal(path)
    class NewIcon(path: String) : DBusSignal(path)
    class NewToolTip(path: String) : DBusSignal(path)
    class NewStatus(path: String, val status: String) : DBusSignal(path, status)
}

internal class DbusMenuLayoutItem(
    @field:Position(0) val id: Int,
    @field:Position(1) val properties: Map<String, Variant<*>>,
    @field:Position(2) val children: List<Variant<*>>
) : Struct()

internal class DbusMenuGroupProperty(
    @field:Position(0) val id: Int,
    @field:Position(1) val properties: Map<String, Variant<*>>
) : Struct()

internal class DbusMenuEvent(
    @field:Position(0) val id: Int,
    @field:Position(1) val eventId: String,
    @field:Position(2) val data: Variant<*>,
    @field:Position(3) val timestamp: UInt32
) : Struct()

// dbus-java 只从返回类型的泛型参数推导 Tuple 签名，非泛型 Tuple 会丢失字段泛型导致导出失败
internal class DbusTuple2<A, B>(
    @field:Position(0) val first: A,
    @field:Position(1) val second: B
) : Tuple()

@DBusInterfaceName("com.canonical.dbusmenu")
internal interface DbusMenuInterface : DBusInterface {
    fun GetLayout(parentId: Int, recursionDepth: Int, propertyNames: List<String>): DbusTuple2<UInt32, DbusMenuLayoutItem>
    fun GetGroupProperties(ids: List<Int>, propertyNames: List<String>): List<DbusMenuGroupProperty>
    fun GetProperty(id: Int, name: String): Variant<*>
    fun Event(id: Int, eventId: String, data: Variant<*>, timestamp: UInt32)
    fun EventGroup(events: List<DbusMenuEvent>): List<Int>
    fun AboutToShow(id: Int): Boolean
    fun AboutToShowGroup(ids: List<Int>): DbusTuple2<List<Int>, List<Int>>

    class LayoutUpdated(path: String, val revision: UInt32, val parent: Int) : DBusSignal(path, revision, parent)
}

private val lastWatcherCheckAt = AtomicLong(0L)
@Volatile private var lastWatcherAvailable = false

// 检查会话总线上是否存在 StatusNotifierWatcher，结果短时缓存避免频繁 D-Bus 调用
internal fun isLinuxSniTrayAvailable(forceRefresh: Boolean = false): Boolean {
    val now = System.currentTimeMillis()
    val last = lastWatcherCheckAt.get()
    if (!forceRefresh && last > 0L && now - last < WATCHER_CACHE_MS) {
        return lastWatcherAvailable
    }
    val available = runCatching {
        DBusConnectionBuilder.forSessionBus().build().use { conn ->
            hasSessionBusName(conn, SNI_WATCHER_BUS_NAME)
        }
    }.getOrDefault(false)
    lastWatcherAvailable = available
    lastWatcherCheckAt.set(now)
    return available
}

private class LinuxSniTrayController(
    private val onActivate: () -> Unit
) {
    private var connection: DBusConnection? = null
    private var executor: ExecutorService? = null
    private val iconPixmaps: List<SniIconPixmap> = loadIconPixmaps()

    @Volatile private var tooltipText = "Melodia"
    private val menuNodes = AtomicReference<List<LinuxMenuNode>>(emptyList())
    private val menuRevision = AtomicLong(1L)

    fun start(): Boolean {
        val conn = try {
            DBusConnectionBuilder.forSessionBus().build()
        } catch (e: Exception) {
            AppLogger.w(TAG, "无法连接 D-Bus 会话总线，Linux 托盘不可用", e)
            return false
        }
        if (!hasSessionBusName(conn, SNI_WATCHER_BUS_NAME)) {
            runCatching { conn.close() }
            return false
        }
        val ok = try {
            conn.exportObject(SNI_ITEM_OBJECT_PATH, SniItemObject())
            conn.exportObject(DBUS_MENU_OBJECT_PATH, DbusMenuObject())
            val watcher = conn.getRemoteObject(
                SNI_WATCHER_BUS_NAME,
                SNI_WATCHER_OBJECT_PATH,
                StatusNotifierWatcherInterface::class.java
            )
            watcher.RegisterStatusNotifierItem(conn.uniqueName)
            true
        } catch (e: Exception) {
            AppLogger.w(TAG, "注册 StatusNotifierItem 失败", e)
            runCatching { conn.unExportObject(SNI_ITEM_OBJECT_PATH) }
            runCatching { conn.unExportObject(DBUS_MENU_OBJECT_PATH) }
            runCatching { conn.close() }
            false
        }
        if (!ok) return false
        connection = conn
        executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "sni-tray").apply { isDaemon = true }
        }
        return true
    }

    fun updateTooltip(text: String) {
        if (tooltipText == text) return
        tooltipText = text
        sendSignal { it.sendMessage(StatusNotifierItemInterface.NewToolTip(SNI_ITEM_OBJECT_PATH)) }
    }

    fun updateMenu(header: String?, entries: List<TrayMenuEntry>) {
        menuNodes.set(buildLinuxMenuNodes(header, entries))
        val rev = UInt32(menuRevision.incrementAndGet())
        sendSignal { it.sendMessage(DbusMenuInterface.LayoutUpdated(DBUS_MENU_OBJECT_PATH, rev, 0)) }
    }

    fun stop() {
        val conn = connection ?: return
        val worker = executor
        connection = null
        executor = null
        runCatching { conn.unExportObject(SNI_ITEM_OBJECT_PATH) }
        runCatching { conn.unExportObject(DBUS_MENU_OBJECT_PATH) }
        runCatching { conn.close() }
        worker?.shutdown()
        runCatching { worker?.awaitTermination(1, TimeUnit.SECONDS) }
    }

    private fun sendSignal(block: (DBusConnection) -> Unit) {
        val conn = connection ?: return
        val worker = executor ?: return
        runCatching {
            worker.execute {
                runCatching { block(conn) }
            }
        }
    }

    private inner class SniItemObject : StatusNotifierItemInterface, Properties {
        override fun getObjectPath(): String = SNI_ITEM_OBJECT_PATH
        override fun isRemote(): Boolean = false

        override fun ContextMenu(x: Int, y: Int) = Unit
        override fun Activate(x: Int, y: Int) = SwingUtilities.invokeLater { onActivate() }
        override fun SecondaryActivate(x: Int, y: Int) = Unit
        override fun Scroll(delta: Int, orientation: String) = Unit

        @Suppress("UNCHECKED_CAST")
        override fun <A : Any?> Get(interfaceName: String, propertyName: String): A {
            val props = GetAll(interfaceName)
            val variant = props[propertyName]
                ?: throw IllegalArgumentException("未知属性: $interfaceName.$propertyName")
            // 原样返回带签名的 Variant，拆包后集合类型无法推导签名
            return variant as A
        }

        override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A) = Unit

        override fun GetAll(interfaceName: String): Map<String, Variant<*>> {
            if (interfaceName != SNI_ITEM_INTERFACE) return emptyMap()
            return mapOf(
                "Category" to Variant("ApplicationStatus"),
                "Id" to Variant("melodia"),
                "Title" to Variant("Melodia"),
                "Status" to Variant("Active"),
                "WindowId" to Variant(UInt32(0)),
                "IconName" to Variant(""),
                "IconPixmap" to Variant(iconPixmaps, "a(iiay)"),
                "OverlayIconName" to Variant(""),
                "OverlayIconPixmap" to Variant(emptyList<SniIconPixmap>(), "a(iiay)"),
                "AttentionIconName" to Variant(""),
                "AttentionIconPixmap" to Variant(emptyList<SniIconPixmap>(), "a(iiay)"),
                "AttentionMovieName" to Variant(""),
                "ToolTip" to Variant(SniToolTip("", iconPixmaps, tooltipText, ""), "(sa(iiay)ss)"),
                "ItemIsMenu" to Variant(false),
                "Menu" to Variant(DBusPath(DBUS_MENU_OBJECT_PATH))
            )
        }
    }

    private inner class DbusMenuObject : DbusMenuInterface, Properties {
        override fun getObjectPath(): String = DBUS_MENU_OBJECT_PATH
        override fun isRemote(): Boolean = false

        override fun GetLayout(
            parentId: Int,
            recursionDepth: Int,
            propertyNames: List<String>
        ): DbusTuple2<UInt32, DbusMenuLayoutItem> {
            val rev = UInt32(menuRevision.get())
            if (parentId != 0) {
                val node = menuNodes.get().firstOrNull { it.id == parentId }
                val props = filterProps(node?.properties.orEmpty(), propertyNames)
                return DbusTuple2(rev, DbusMenuLayoutItem(parentId, props, emptyList()))
            }
            val children = if (recursionDepth == 0) {
                emptyList()
            } else {
                menuNodes.get().map { node ->
                    Variant(
                        DbusMenuLayoutItem(node.id, filterProps(node.properties, propertyNames), emptyList()),
                        "(ia{sv}av)"
                    )
                }
            }
            val rootProps = mapOf<String, Variant<*>>("children-display" to Variant("submenu"))
            return DbusTuple2(rev, DbusMenuLayoutItem(0, rootProps, children))
        }

        override fun GetGroupProperties(ids: List<Int>, propertyNames: List<String>): List<DbusMenuGroupProperty> {
            val nodesById = menuNodes.get().associateBy { it.id }
            return ids.mapNotNull { id ->
                nodesById[id]?.let { DbusMenuGroupProperty(id, filterProps(it.properties, propertyNames)) }
            }
        }

        override fun GetProperty(id: Int, name: String): Variant<*> {
            val node = menuNodes.get().firstOrNull { it.id == id }
            return node?.properties?.get(name) ?: Variant("")
        }

        override fun Event(id: Int, eventId: String, data: Variant<*>, timestamp: UInt32) {
            if (eventId != "clicked") return
            val node = menuNodes.get().firstOrNull { it.id == id } ?: return
            node.onClick?.let { SwingUtilities.invokeLater(it) }
        }

        override fun EventGroup(events: List<DbusMenuEvent>): List<Int> {
            val errors = ArrayList<Int>()
            for (event in events) {
                val node = menuNodes.get().firstOrNull { it.id == event.id }
                if (node == null) {
                    errors.add(event.id)
                } else if (event.eventId == "clicked") {
                    node.onClick?.let { SwingUtilities.invokeLater(it) }
                }
            }
            return errors
        }

        override fun AboutToShow(id: Int): Boolean = false

        override fun AboutToShowGroup(ids: List<Int>): DbusTuple2<List<Int>, List<Int>> =
            DbusTuple2(emptyList(), emptyList())

        @Suppress("UNCHECKED_CAST")
        override fun <A : Any?> Get(interfaceName: String, propertyName: String): A {
            val props = GetAll(interfaceName)
            val variant = props[propertyName]
                ?: throw IllegalArgumentException("未知属性: $interfaceName.$propertyName")
            // 原样返回带签名的 Variant，拆包后集合类型无法推导签名
            return variant as A
        }

        override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A) = Unit

        override fun GetAll(interfaceName: String): Map<String, Variant<*>> {
            if (interfaceName != DBUS_MENU_INTERFACE) return emptyMap()
            return mapOf(
                "Version" to Variant(UInt32(3)),
                "TextDirection" to Variant("ltr"),
                "Status" to Variant("normal"),
                "IconThemePath" to Variant(emptyList<String>(), "as")
            )
        }

        private fun filterProps(
            props: Map<String, Variant<*>>,
            names: List<String>
        ): Map<String, Variant<*>> =
            if (names.isEmpty()) props else props.filterKeys { it in names }
    }
}

private fun loadIconPixmaps(): List<SniIconPixmap> {
    val stream = Thread.currentThread().contextClassLoader?.getResourceAsStream("melodia.png")
    val raw = stream?.use { runCatching { ImageIO.read(it) }.getOrNull() }
        ?: BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB)
    val scaled = if (raw.width == 32 && raw.height == 32) {
        raw
    } else {
        BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB).also { target ->
            val g = target.createGraphics()
            g.drawImage(raw, 0, 0, 32, 32, null)
            g.dispose()
        }
    }
    return listOf(SniIconPixmap(scaled.width, scaled.height, imageToArgb32Bytes(scaled)))
}

@Composable
internal fun LinuxSniTrayHost(
    tooltip: String,
    header: String?,
    entries: List<TrayMenuEntry>,
    onOpenMain: () -> Unit
) {
    val openMain by rememberUpdatedState(onOpenMain)
    val controller = remember { LinuxSniTrayController { openMain() } }
    DisposableEffect(Unit) {
        val started = controller.start()
        onDispose { if (started) controller.stop() }
    }
    LaunchedEffect(tooltip) {
        controller.updateTooltip(tooltip)
    }
    LaunchedEffect(header, entries) {
        controller.updateMenu(header, entries)
    }
}
