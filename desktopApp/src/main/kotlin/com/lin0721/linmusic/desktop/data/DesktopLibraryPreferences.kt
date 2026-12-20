package com.lin0721.linmusic.desktop.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.feature.library.data.LibraryPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.util.prefs.Preferences as JavaPreferences

private const val TAG = "DesktopLibraryPrefs"
private const val LEGACY_NODE_PATH = "melodia/library"

// 音乐库偏好持久化在 DataStore；首次启动将旧 java.util.prefs 节点一次性迁移后删除
class DesktopLibraryPreferences(
    private val dataStore: DataStore<Preferences>,
    private val legacyPrefsProvider: () -> JavaPreferences? = ::defaultLegacyNode
) : LibraryPreferences {

    @Volatile
    private var snapshot: Preferences? = null

    private fun current(): Preferences {
        snapshot?.let { return it }
        synchronized(this) {
            snapshot?.let { return it }
            val loaded = loadAndMigrate()
            snapshot = loaded
            return loaded
        }
    }

    private fun loadAndMigrate(): Preferences {
        var prefs = runCatching { runBlocking { dataStore.data.first() } }
            .onFailure { AppLogger.w(TAG, "读取音乐库偏好失败，使用默认值", it) }
            .getOrDefault(emptyPreferences())
        if (prefs[KEY_MIGRATED] == true) return prefs
        prefs = migrateFromLegacyPrefs(prefs)
        return prefs
    }

    private fun migrateFromLegacyPrefs(current: Preferences): Preferences = try {
        // 没有旧节点也记下已迁移，避免每次启动都探测 java.util.prefs
        val node = legacyPrefsProvider()
            ?: return runBlocking { dataStore.edit { it[KEY_MIGRATED] = true } }
        val keys = runCatching { node.keys() }
            .onFailure { AppLogger.w(TAG, "读取旧音乐库偏好键失败", it) }
            .getOrNull()
        val entries = mutableListOf<Pair<String, String>>()
        if (keys != null) {
            for (key in keys) {
                val value = node.get(key, null) ?: continue
                entries += key to value
            }
        }
        val updated = runBlocking {
            dataStore.edit { mutable ->
                for ((key, value) in entries) {
                    when (key) {
                        KEY_GRID_VIEW_NAME -> mutable[KEY_GRID_VIEW] = value.toBooleanStrictOrNull() ?: false
                        else -> mutable[stringPreferencesKey(key)] = value
                    }
                }
                mutable[KEY_MIGRATED] = true
            }
        }
        // 仅在旧节点确有数据或存在时尝试删除；removeNode 后不能再访问 node.parent()
        if (entries.isNotEmpty() || nodeExists(node)) {
            runCatching {
                val parent = node.parent()
                node.removeNode()
                parent?.flush()
            }.onFailure { AppLogger.w(TAG, "删除旧音乐库偏好节点失败", it) }
        }
        updated
    } catch (e: Exception) {
        AppLogger.w(TAG, "迁移旧音乐库偏好失败，继续启动", e)
        current
    }

    override fun pinnedIds(uid: Long): Set<String> {
        val key = accountKey(KEY_PINNED_IDS, uid)
        if (current()[key] == null) claimLegacy(uid)
        return splitList(current()[key].orEmpty()).toSet()
    }

    override fun setPinnedIds(uid: Long, ids: Set<String>) =
        putString(accountKey(KEY_PINNED_IDS, uid), ids.joinToString(SEPARATOR))

    override fun customPlaylistOrder(uid: Long): List<String> {
        val key = accountKey(KEY_CUSTOM_ORDER, uid)
        if (current()[key] == null) claimLegacy(uid)
        return splitList(current()[key].orEmpty())
    }

    override fun setCustomPlaylistOrder(uid: Long, order: List<String>) =
        putString(accountKey(KEY_CUSTOM_ORDER, uid), order.joinToString(SEPARATOR))

    override fun sortOrderName(): String? = current()[KEY_SORT_ORDER_KEY]

    override fun setSortOrderName(name: String) = putString(KEY_SORT_ORDER_KEY, name)

    override fun isGridView(): Boolean = current()[KEY_GRID_VIEW] ?: false

    override fun setGridView(isGrid: Boolean) {
        update { mutable -> mutable[KEY_GRID_VIEW] = isGrid }
    }

    // 旧版全局置顶与顺序归首个读取的账户，领取后删除旧键
    @Synchronized
    private fun claimLegacy(uid: Long) {
        val prefs = current()
        val legacyPinned = prefs[KEY_LEGACY_PINNED_IDS]
        val legacyOrder = prefs[KEY_LEGACY_CUSTOM_ORDER]
        if (legacyPinned == null && legacyOrder == null) return
        update { mutable ->
            legacyPinned?.let { mutable[accountKey(KEY_PINNED_IDS, uid)] = it }
            legacyOrder?.let { mutable[accountKey(KEY_CUSTOM_ORDER, uid)] = it }
            mutable.remove(KEY_LEGACY_PINNED_IDS)
            mutable.remove(KEY_LEGACY_CUSTOM_ORDER)
        }
    }

    private fun accountKey(base: String, uid: Long): Preferences.Key<String> =
        stringPreferencesKey("${base}_$uid")

    private fun putString(key: Preferences.Key<String>, value: String) {
        update { mutable -> mutable[key] = value }
    }

    private fun update(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        synchronized(this) {
            current()
            val updated = runCatching {
                runBlocking { dataStore.edit(block) }
            }.onFailure { AppLogger.w(TAG, "音乐库偏好落盘失败", it) }.getOrNull()
            if (updated != null) snapshot = updated
        }
    }

    private fun splitList(raw: String): List<String> =
        if (raw.isBlank()) emptyList() else raw.split(SEPARATOR).filter { it.isNotBlank() }

    companion object {
        const val STORE_NAME = "library_prefs"

        private const val SEPARATOR = ","
        private const val KEY_PINNED_IDS = "pinned_ids"
        private const val KEY_CUSTOM_ORDER = "custom_playlist_order"
        private const val KEY_SORT_ORDER = "sort_order"
        private const val KEY_GRID_VIEW_NAME = "is_grid_view"

        private val KEY_LEGACY_PINNED_IDS = stringPreferencesKey(KEY_PINNED_IDS)
        private val KEY_LEGACY_CUSTOM_ORDER = stringPreferencesKey(KEY_CUSTOM_ORDER)
        private val KEY_SORT_ORDER_KEY = stringPreferencesKey(KEY_SORT_ORDER)
        private val KEY_GRID_VIEW = booleanPreferencesKey(KEY_GRID_VIEW_NAME)
        private val KEY_MIGRATED = booleanPreferencesKey("migrated_from_java_prefs")

        private fun defaultLegacyNode(): JavaPreferences? = runCatching {
            val root = JavaPreferences.userRoot()
            if (root.nodeExists(LEGACY_NODE_PATH)) root.node(LEGACY_NODE_PATH) else null
        }.getOrNull()

        private fun nodeExists(node: JavaPreferences): Boolean = runCatching {
            node.parent()?.nodeExists(node.name()) == true
        }.getOrDefault(false)
    }
}
