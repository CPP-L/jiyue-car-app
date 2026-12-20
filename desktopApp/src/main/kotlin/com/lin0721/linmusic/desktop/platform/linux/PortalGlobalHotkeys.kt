package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.desktop.app.DesktopPaths
import com.lin0721.linmusic.desktop.platform.GlobalHotkeyService
import com.lin0721.linmusic.desktop.platform.HotkeyAction
import com.lin0721.linmusic.desktop.platform.HotkeyCombo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.UInt64
import org.freedesktop.dbus.types.Variant
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities

private const val TAG = "PortalGlobalHotkeys"
private const val PORTAL_GLOBAL_SHORTCUTS_IFACE = "org.freedesktop.portal.GlobalShortcuts"
private const val PORTAL_CREATE_TIMEOUT_SECONDS = 5L
private const val PORTAL_BIND_TIMEOUT_SECONDS = 60L
// AppImage/AUR 用 melodia.desktop，jpackage deb 安装为 melodia-Melodia.desktop
private val PORTAL_APP_IDS = listOf("melodia", "melodia-Melodia")

internal class PortalShortcutEntry(
    @field:Position(0) val id: String,
    @field:Position(1) val options: Map<String, Variant<*>>
) : Struct()

@DBusInterfaceName("org.freedesktop.portal.GlobalShortcuts")
internal interface PortalGlobalShortcutsInterface : DBusInterface {
    fun CreateSession(options: Map<String, Variant<*>>): DBusPath
    fun BindShortcuts(
        sessionHandle: DBusPath,
        shortcuts: List<PortalShortcutEntry>,
        parentWindow: String,
        options: Map<String, Variant<*>>
    ): DBusPath

    class Activated(
        path: String,
        val sessionHandle: DBusPath,
        val shortcutId: String,
        val timestamp: UInt64,
        val options: Map<String, Variant<*>>
    ) : DBusSignal(path, sessionHandle, shortcutId, timestamp, options)
}

@DBusInterfaceName("org.freedesktop.host.portal.Registry")
internal interface HostPortalRegistryInterface : DBusInterface {
    fun Register(appId: String, options: Map<String, Variant<*>>)
}

@DBusInterfaceName("org.freedesktop.portal.Request")
internal interface PortalRequestInterface : DBusInterface {
    class Response(
        path: String,
        val response: UInt32,
        val results: Map<String, Variant<*>>
    ) : DBusSignal(path, response, results)
}

// Wayland 会话通过 org.freedesktop.portal.GlobalShortcuts 注册与监听全局快捷键
// Portal 会话随连接结束，绑定过一次后每次启动需自动重新注册
internal class PortalGlobalHotkeys(
    private val boundMarker: File = File(DesktopPaths.configDir, "portal_shortcuts_bound")
) : GlobalHotkeyService {

    override val isSupported: Boolean
        get() = sessionHandle != null

    override val usesSystemConfiguration: Boolean = true

    @Volatile override var onAction: ((HotkeyAction) -> Unit)? = null

    private val _failed = MutableStateFlow<Set<HotkeyAction>>(emptySet())
    override val failed: StateFlow<Set<HotkeyAction>> = _failed.asStateFlow()

    @Volatile private var customConfig: Map<HotkeyAction, HotkeyCombo?> = HotkeyCombo.defaults
    private val paused = AtomicBoolean(false)
    private val tokenCounter = AtomicInteger(1)
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "linux-portal-hotkeys").apply { isDaemon = true }
    }

    @Volatile private var connection: DBusConnection? = null
    @Volatile private var sessionHandle: DBusPath? = null
    private var activatedHandler: DBusSigHandler<PortalGlobalShortcutsInterface.Activated>? = null

    // 尝试建立 Portal 会话；Portal 不可用或桌面环境未实现 GlobalShortcuts 时返回 false
    fun startSession(): Boolean {
        if (sessionHandle != null) return true
        val conn = runCatching { DBusConnectionBuilder.forSessionBus().build() }.getOrNull() ?: return false
        if (!hasSessionBusName(conn, PORTAL_BUS_NAME) || !hasGlobalShortcutsInterface(conn)) {
            runCatching { conn.close() }
            return false
        }
        val portal = runCatching {
            conn.getRemoteObject(PORTAL_BUS_NAME, PORTAL_OBJECT_PATH, PortalGlobalShortcutsInterface::class.java)
        }.getOrNull() ?: run {
            runCatching { conn.close() }
            return false
        }

        registerHostAppId(conn)
        val handleToken = nextToken("create")
        val sessionToken = nextToken("session")
        val response = awaitPortalRequest(conn, handleToken, PORTAL_CREATE_TIMEOUT_SECONDS) {
            portal.CreateSession(
                mapOf(
                    "handle_token" to Variant(handleToken),
                    "session_handle_token" to Variant(sessionToken)
                )
            )
        }
        if (response == null || response.response.toInt() != 0) {
            AppLogger.w(TAG, "Portal CreateSession 失败: code=${response?.response}")
            runCatching { conn.close() }
            return false
        }
        val handle = extractSessionHandle(response.results) ?: run {
            AppLogger.w(TAG, "Portal CreateSession 未返回 session_handle")
            runCatching { conn.close() }
            return false
        }

        val handler = DBusSigHandler<PortalGlobalShortcutsInterface.Activated> { signal ->
            if (paused.get() || signal.sessionHandle.path != handle.path) return@DBusSigHandler
            val action = portalActionFromId(signal.shortcutId) ?: return@DBusSigHandler
            SwingUtilities.invokeLater { onAction?.invoke(action) }
        }
        val subscribed = runCatching {
            conn.addSigHandler(PortalGlobalShortcutsInterface.Activated::class.java, handler)
        }.isSuccess
        if (!subscribed) {
            runCatching { conn.close() }
            return false
        }

        connection = conn
        sessionHandle = handle
        activatedHandler = handler
        return true
    }

    override fun start() {
        if (startSession()) rebindIfPreviouslyBound()
    }

    fun rebindIfPreviouslyBound() {
        if (boundMarker.exists()) bindShortcuts()
    }

    override fun stop() {
        val conn = connection
        val handler = activatedHandler
        connection = null
        sessionHandle = null
        activatedHandler = null
        if (conn != null && handler != null) {
            runCatching { conn.removeSigHandler(PortalGlobalShortcutsInterface.Activated::class.java, handler) }
        }
        if (conn != null) {
            runCatching { conn.close() }
        }
        executor.shutdownNow()
    }

    override fun apply(custom: Map<HotkeyAction, HotkeyCombo?>, mediaKeys: Boolean) {
        customConfig = custom
    }

    override fun pause() {
        paused.set(true)
    }

    override fun resume() {
        paused.set(false)
    }

    override fun openSystemConfiguration() = bindShortcuts()

    private fun bindShortcuts() {
        val conn = connection ?: return
        val handle = sessionHandle ?: return
        if (executor.isShutdown) return
        executor.execute {
            val portal = runCatching {
                conn.getRemoteObject(PORTAL_BUS_NAME, PORTAL_OBJECT_PATH, PortalGlobalShortcutsInterface::class.java)
            }.getOrNull() ?: return@execute
            val entries = HotkeyAction.entries.map { action ->
                val options = buildMap<String, Variant<*>> {
                    put("description", Variant(action.localizedLabel()))
                    val trigger = customConfig[action]?.let(::buildPortalPreferredTrigger)
                    if (trigger != null) put("preferred_trigger", Variant(trigger))
                }
                PortalShortcutEntry(toPortalShortcutId(action), options)
            }
            val token = nextToken("bind")
            val response = awaitPortalRequest(conn, token, PORTAL_BIND_TIMEOUT_SECONDS) {
                portal.BindShortcuts(handle, entries, "", mapOf("handle_token" to Variant(token)))
            }
            if (response != null && response.response.toInt() == 0) {
                runCatching { boundMarker.createNewFile() }
            } else {
                AppLogger.w(TAG, "Portal BindShortcuts 未完成: code=${response?.response}")
            }
        }
    }

    // 非沙盒应用须先在同一连接上登记 app id，否则 Portal 拒绝请求；旧版 Portal 无此接口时忽略
    private fun registerHostAppId(conn: DBusConnection) {
        val registry = runCatching {
            conn.getRemoteObject(PORTAL_BUS_NAME, PORTAL_OBJECT_PATH, HostPortalRegistryInterface::class.java)
        }.getOrNull() ?: return
        for (appId in PORTAL_APP_IDS) {
            if (runCatching { registry.Register(appId, emptyMap()) }.isSuccess) return
        }
        AppLogger.d(TAG, "未找到已安装的 desktop 文件，无法登记 Portal app id")
    }

    private fun hasGlobalShortcutsInterface(conn: DBusConnection): Boolean = runCatching {
        val props = conn.getRemoteObject(PORTAL_BUS_NAME, PORTAL_OBJECT_PATH, Properties::class.java)
        val version = props.Get<Any>(PORTAL_GLOBAL_SHORTCUTS_IFACE, "version")
        unwrapVariant(version) != null
    }.getOrDefault(false)

    // 先按预生成 handle_token 订阅 Request::Response 再发起调用，防止信号先到丢失
    private fun awaitPortalRequest(
        conn: DBusConnection,
        handleToken: String,
        timeoutSeconds: Long,
        invoke: () -> DBusPath
    ): PortalRequestInterface.Response? {
        val expectedPath = buildPortalRequestPath(conn.uniqueName, handleToken)
        val latch = CountDownLatch(1)
        val result = AtomicReference<PortalRequestInterface.Response?>(null)
        val handler = DBusSigHandler<PortalRequestInterface.Response> { signal ->
            if (signal.path == expectedPath) {
                result.set(signal)
                latch.countDown()
            }
        }
        val subscribed = runCatching {
            conn.addSigHandler(PortalRequestInterface.Response::class.java, handler)
        }.isSuccess
        if (!subscribed) return null
        return try {
            invoke()
            if (latch.await(timeoutSeconds, TimeUnit.SECONDS)) result.get() else null
        } catch (e: Exception) {
            AppLogger.w(TAG, "Portal 请求失败", e)
            null
        } finally {
            runCatching { conn.removeSigHandler(PortalRequestInterface.Response::class.java, handler) }
        }
    }

    private fun extractSessionHandle(results: Map<String, Variant<*>>): DBusPath? {
        val raw = unwrapVariant(results["session_handle"]) ?: return null
        return when (raw) {
            is DBusPath -> raw
            is String -> raw.takeIf { it.startsWith("/") }?.let(::DBusPath)
            else -> null
        }
    }

    private fun nextToken(prefix: String): String =
        "melodia_${prefix}_${tokenCounter.getAndIncrement()}"
}
