package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.core.i18n.AppI18n
import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.desktop.platform.AutoStartService
import java.io.File

private const val TAG = "LinuxAutoStart"
private const val DESKTOP_FILE_NAME = "melodia.desktop"

// 按 XDG 规范解析自启文件路径
internal fun resolveAutostartDesktopFile(
    env: (String) -> String? = System::getenv,
    userHome: String = System.getProperty("user.home")
): File {
    val configHome = env("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() } ?: File(userHome, ".config").path
    return File(File(configHome, "autostart"), DESKTOP_FILE_NAME)
}

// 优先取 AppImage 路径，其次取 jpackage 启动器路径
internal fun resolveAutostartExecPath(
    env: (String) -> String? = System::getenv,
    getProperty: (String) -> String? = System::getProperty
): String? = env("APPIMAGE")?.takeIf { it.isNotBlank() }
    ?: getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() }

// Desktop Entry 规范的 Exec 值转义：包含空白或保留字符时用双引号包裹
internal fun formatDesktopExec(execPath: String): String {
    val needsQuoting = execPath.any { it.isWhitespace() || it in "\"'`\\><~|&;$*?#()" }
    if (!needsQuoting) return execPath
    val escaped = buildString(execPath.length + 4) {
        for (ch in execPath) {
            when (ch) {
                '\\', '"', '`', '$' -> {
                    append('\\')
                    append(ch)
                }
                else -> append(ch)
            }
        }
    }
    return "\"$escaped\""
}

internal fun buildAutostartDesktopEntry(execPath: String): String = buildString {
    appendLine("[Desktop Entry]")
    appendLine("Type=Application")
    appendLine("Name=Melodia")
    appendLine("Exec=${formatDesktopExec(execPath)}")
    appendLine("Icon=melodia")
    appendLine("Terminal=false")
    appendLine("X-GNOME-Autostart-enabled=true")
}

// 开机自启通过 XDG autostart 的 .desktop 文件管理
internal class LinuxAutoStart(
    private val desktopFile: File = resolveAutostartDesktopFile(),
    private val execPath: String? = resolveAutostartExecPath()
) : AutoStartService {

    override val unavailableReason: String?
        get() = if (execPath == null) AppI18n.current.desktop.autoStartInstallerOnly else null

    override fun isEnabled(): Boolean {
        val path = execPath ?: return false
        if (!desktopFile.isFile) return false
        val expectedExec = "Exec=${formatDesktopExec(path)}"
        return try {
            desktopFile.readLines().any { it.trim() == expectedExec }
        } catch (e: Exception) {
            AppLogger.w(TAG, "读取自启配置失败", e)
            false
        }
    }

    override fun setEnabled(enabled: Boolean): Boolean {
        val path = execPath ?: return false
        return try {
            if (enabled) {
                desktopFile.parentFile?.mkdirs()
                desktopFile.writeText(buildAutostartDesktopEntry(path), Charsets.UTF_8)
                true
            } else {
                !desktopFile.exists() || desktopFile.delete()
            }
        } catch (e: Exception) {
            AppLogger.w(TAG, "更新自启配置失败", e)
            false
        }
    }
}
