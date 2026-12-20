package com.lin0721.linmusic.desktop.player

import com.lin0721.linmusic.core.i18n.AppI18n
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// mpv 的“跟随系统默认设备”取值
const val AUTO_AUDIO_DEVICE = "auto"

enum class AudioDeviceKind { SYSTEM_DEFAULT, SPEAKER, HEADPHONES, DISPLAY }

// mpv 只给设备名与描述；描述形如“扬声器 (Realtek High Definition Audio)”，括号内作副标题
data class AudioDevice(val name: String, val description: String, val kind: AudioDeviceKind) {
    val isSystemDefault: Boolean get() = name == AUTO_AUDIO_DEVICE

    val title: String
        get() = if (isSystemDefault) AppI18n.current.desktop.audioDeviceSystemDefault else splitDescription().first

    val subtitle: String?
        get() = if (isSystemDefault) null else splitDescription().second

    private fun splitDescription(): Pair<String, String?> {
        val open = description.indexOf(" (")
        if (open <= 0 || !description.endsWith(")")) return description to null
        val detail = description.substring(open + 2, description.length - 1).trim()
        return description.substring(0, open).trim() to detail.ifEmpty { null }
    }
}

// 桌面端音频输出设备的读取与切换，由 mpv 控制器实现
interface AudioOutputControl {
    val audioDevices: StateFlow<List<AudioDevice>>
    val audioDevice: StateFlow<String>
    fun refreshAudioDevices()
    fun setAudioDevice(name: String)
}

private const val WASAPI_PREFIX = "wasapi/"
private val LINUX_BACKEND_PREFIXES = listOf("pipewire/", "pulse/", "alsa/")

private val HEADPHONE_KEYWORDS = listOf("耳机", "头戴", "headphone", "headset", "airpods", "buds", "bluetooth", "蓝牙")
private val DISPLAY_KEYWORDS = listOf("hdmi", "displayport", "显示器", "monitor", "display audio", "nvidia high definition", "amd high definition")

internal fun classifyAudioDevice(name: String, description: String): AudioDeviceKind {
    if (name == AUTO_AUDIO_DEVICE) return AudioDeviceKind.SYSTEM_DEFAULT
    val text = description.lowercase()
    return when {
        HEADPHONE_KEYWORDS.any { it in text } -> AudioDeviceKind.HEADPHONES
        DISPLAY_KEYWORDS.any { it in text } -> AudioDeviceKind.DISPLAY
        else -> AudioDeviceKind.SPEAKER
    }
}

internal fun filterAudioDevicesByOs(
    devices: List<AudioDevice>,
    osName: String = System.getProperty("os.name").orEmpty()
): List<AudioDevice> {
    if (osName.startsWith("Windows", ignoreCase = true)) {
        val wasapi = devices.filter { it.isSystemDefault || it.name.startsWith(WASAPI_PREFIX) }
        return if (wasapi.any { !it.isSystemDefault }) wasapi else devices
    }
    if (osName.startsWith("Linux", ignoreCase = true)) {
        // Linux 混有多个音频后端的重复条目，按优先级只保留首个有真实设备的后端
        for (prefix in LINUX_BACKEND_PREFIXES) {
            val matched = devices.filter { it.isSystemDefault || it.name.startsWith(prefix) }
            if (matched.any { !it.isSystemDefault }) return matched
        }
    }
    return devices
}

// 解析 mpv 的 audio-device-list（JSON 数组）；格式不符或缺少 name 的条目跳过，系统默认置顶
internal fun parseAudioDevices(
    json: String,
    osName: String = System.getProperty("os.name").orEmpty()
): List<AudioDevice> {
    val array = runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonArray ?: return emptyList()
    val devices = array.mapNotNull { element ->
        val entry = element as? JsonObject ?: return@mapNotNull null
        val name = (entry["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val description = (entry["description"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: name
        AudioDevice(name, description, classifyAudioDevice(name, description))
    }.distinctBy { it.name }
    return filterAudioDevicesByOs(devices, osName).sortedByDescending { it.isSystemDefault }
}
