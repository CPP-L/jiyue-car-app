package com.lin0721.linmusic.desktop.platform.linux

import java.io.File

internal val CHROMIUM_BROWSER_CANDIDATES = listOf(
    "chromium",
    "chromium-browser",
    "google-chrome",
    "google-chrome-stable",
    "brave",
    "brave-browser",
    "microsoft-edge",
    "microsoft-edge-stable"
)

// 按候选优先级在 PATH 中查找第一个可执行的 Chromium 系浏览器
internal fun findLinuxChromiumBrowser(
    pathEnv: String? = System.getenv("PATH"),
    candidates: List<String> = CHROMIUM_BROWSER_CANDIDATES,
    pathSeparator: String = File.pathSeparator,
    isExecutable: (File) -> Boolean = { it.isFile && it.canExecute() }
): File? {
    val dirs = pathEnv.orEmpty()
        .split(pathSeparator)
        .filter { it.isNotBlank() }
        .map(::File)
    if (dirs.isEmpty()) return null
    for (name in candidates) {
        for (dir in dirs) {
            val candidate = File(dir, name)
            if (isExecutable(candidate)) return candidate
        }
    }
    return null
}
