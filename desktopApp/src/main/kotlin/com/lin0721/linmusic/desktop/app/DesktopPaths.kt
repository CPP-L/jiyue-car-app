package com.lin0721.linmusic.desktop.app

import java.io.File

internal data class ResolvedDesktopPaths(
    val dataDir: File,
    val configDir: File,
    val cacheRoot: File,
    val runtimeDir: File
)

// 按平台解析目录：Windows 沿用 %APPDATA%/%LOCALAPPDATA%，Linux 遵循 XDG 规范
internal fun resolveDesktopPaths(
    osName: String = System.getProperty("os.name").orEmpty(),
    env: (String) -> String? = System::getenv,
    userHome: String = System.getProperty("user.home"),
    isWritableDir: (File) -> Boolean = { it.isDirectory && it.canWrite() }
): ResolvedDesktopPaths = when {
    osName.startsWith("Windows", ignoreCase = true) -> {
        val base = env("APPDATA")?.takeIf { it.isNotBlank() } ?: userHome
        val dataDir = File(base, "Melodia")
        val localBase = env("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
        val cacheRoot = if (localBase != null) File(File(localBase, "Melodia"), "cache") else File(dataDir, "cache")
        ResolvedDesktopPaths(dataDir = dataDir, configDir = dataDir, cacheRoot = cacheRoot, runtimeDir = dataDir)
    }
    osName.startsWith("Linux", ignoreCase = true) -> {
        val xdgData = env("XDG_DATA_HOME")?.takeIf { it.isNotBlank() } ?: File(userHome, ".local/share").path
        val xdgConfig = env("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() } ?: File(userHome, ".config").path
        val xdgCache = env("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() } ?: File(userHome, ".cache").path
        val dataDir = File(xdgData, "melodia")
        val configDir = File(xdgConfig, "melodia")
        val cacheRoot = File(xdgCache, "melodia")
        val runtimeBase = env("XDG_RUNTIME_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
        val runtimeDir = if (runtimeBase != null && isWritableDir(runtimeBase)) {
            File(runtimeBase, "melodia")
        } else {
            dataDir
        }
        ResolvedDesktopPaths(dataDir = dataDir, configDir = configDir, cacheRoot = cacheRoot, runtimeDir = runtimeDir)
    }
    else -> {
        val dataDir = File(userHome, "Melodia")
        ResolvedDesktopPaths(dataDir = dataDir, configDir = dataDir, cacheRoot = File(dataDir, "cache"), runtimeDir = dataDir)
    }
}

// 用户数据目录：Windows 取 %APPDATA%\Melodia，Linux 取 XDG 目录，其他平台回退到用户主目录
object DesktopPaths {
    const val CACHE_SUBDIR = "MelodiaCache"
    const val AUDIO_CACHE_NAME = "audio_cache"
    const val METADATA_CACHE_NAME = "meta_cache"
    const val IMAGE_CACHE_NAME = "image_cache"
    const val LYRICS_CACHE_NAME = "lyrics"
    const val LOCAL_COVER_CACHE_NAME = "local_covers"

    private val resolved: ResolvedDesktopPaths by lazy { resolveDesktopPaths() }

    val dataDir: File by lazy { resolved.dataDir.apply { mkdirs() } }

    val configDir: File by lazy { resolved.configDir.apply { mkdirs() } }

    val runtimeDir: File by lazy { resolved.runtimeDir.apply { mkdirs() } }

    val logDir: File by lazy { File(dataDir, "logs") }

    // 默认缓存根目录：Windows 放 %LOCALAPPDATA%，Linux 放 $XDG_CACHE_HOME/melodia
    val defaultCacheRoot: File by lazy { resolved.cacheRoot }

    @Volatile
    private var customCacheRoot: File? = null

    // 缓存只放进所选目录下的专用子文件夹；未指定时用默认位置
    fun cacheRootFor(selected: File?): File = selected?.let { File(it, CACHE_SUBDIR) } ?: defaultCacheRoot

    // 须在任何缓存目录被读取之前调用
    fun configureCacheRoot(selected: File?) {
        customCacheRoot = selected?.let { cacheRootFor(it) }
    }

    val localCacheDir: File get() = customCacheRoot ?: defaultCacheRoot

    val imageCacheDir: File get() = File(localCacheDir, IMAGE_CACHE_NAME)
    val audioCacheDir: File get() = File(localCacheDir, AUDIO_CACHE_NAME)
    val metadataCacheDir: File get() = File(localCacheDir, METADATA_CACHE_NAME)

    val lyricsCacheDir: File get() = File(localCacheDir, LYRICS_CACHE_NAME)

    val localCoverDir: File get() = File(localCacheDir, LOCAL_COVER_CACHE_NAME)

    val localLibraryFile: File by lazy { File(dataDir, "local_library.json") }

    // 下载中间文件不算缓存，不跟随所选缓存目录
    val downloadTempDir: File by lazy { File(defaultCacheRoot, "download_tmp") }

    val defaultDownloadDir: File by lazy { File(File(System.getProperty("user.home"), "Music"), "Melodia") }

    fun preferencesFile(name: String): File = File(File(dataDir, "datastore").apply { mkdirs() }, "$name.preferences_pb")
}
