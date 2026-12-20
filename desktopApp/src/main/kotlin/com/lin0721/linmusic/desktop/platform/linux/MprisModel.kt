package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.core.player.PlayMode
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.types.Variant
import kotlin.math.roundToInt

internal const val MPRIS_BUS_NAME = "org.mpris.MediaPlayer2.melodia"
internal const val MPRIS_OBJECT_PATH = "/org/mpris/MediaPlayer2"
internal const val MPRIS_ROOT_INTERFACE = "org.mpris.MediaPlayer2"
internal const val MPRIS_PLAYER_INTERFACE = "org.mpris.MediaPlayer2.Player"
internal const val MPRIS_NO_TRACK_PATH = "/org/mpris/MediaPlayer2/TrackList/NoTrack"
internal const val MPRIS_TRACK_ID_PREFIX = "/org/melodia/track/"

private val INVALID_PATH_CHAR = Regex("[^A-Za-z0-9_]")

internal data class MprisMetadataSnapshot(
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String,
    val artUrl: String,
    val durationMs: Long
)

internal fun formatMprisTrackId(mediaId: String?): String {
    if (mediaId.isNullOrBlank()) return MPRIS_NO_TRACK_PATH
    val sanitized = mediaId.replace(INVALID_PATH_CHAR, "_")
    return if (sanitized.isBlank()) MPRIS_NO_TRACK_PATH else "$MPRIS_TRACK_ID_PREFIX$sanitized"
}

internal fun mprisPlaybackStatus(hasTrack: Boolean, playing: Boolean): String = when {
    !hasTrack -> "Stopped"
    playing -> "Playing"
    else -> "Paused"
}

internal fun mprisLoopStatus(mode: PlayMode): String =
    if (mode == PlayMode.SINGLE_LOOP) "Track" else "Playlist"

internal fun mprisShuffle(mode: PlayMode): Boolean = mode == PlayMode.SHUFFLE

internal fun msToMicros(ms: Long): Long =
    if (ms <= 0L) 0L else ms.coerceAtMost(Long.MAX_VALUE / 1_000L) * 1_000L

internal fun microsToMs(us: Long): Long = us / 1_000L

internal fun volumePercentToMpris(percent: Int): Double =
    percent.coerceIn(0, 100) / 100.0

internal fun mprisVolumeToPercent(volume: Double): Int {
    if (volume.isNaN()) return 0
    return (volume.coerceIn(0.0, 1.0) * 100.0).roundToInt()
}

internal fun clampSeekTargetMs(targetMs: Long, durationMs: Long): Long =
    if (durationMs > 0L) targetMs.coerceIn(0L, durationMs) else targetMs.coerceAtLeast(0L)

internal fun buildMprisMetadata(snapshot: MprisMetadataSnapshot?): Map<String, Variant<*>> {
    if (snapshot == null) {
        return mapOf("mpris:trackid" to Variant(DBusPath(MPRIS_NO_TRACK_PATH)))
    }
    val map = LinkedHashMap<String, Variant<*>>()
    map["mpris:trackid"] = Variant(DBusPath(snapshot.trackId))
    map["xesam:title"] = Variant(snapshot.title)
    if (snapshot.artist.isNotBlank()) {
        map["xesam:artist"] = Variant(listOf(snapshot.artist), "as")
    } else {
        map["xesam:artist"] = Variant(emptyList<String>(), "as")
    }
    map["xesam:album"] = Variant(snapshot.album)
    if (snapshot.artUrl.isNotBlank()) {
        map["mpris:artUrl"] = Variant(snapshot.artUrl)
    }
    if (snapshot.durationMs > 0L) {
        map["mpris:length"] = Variant(msToMicros(snapshot.durationMs))
    }
    return map
}
