package com.lin0721.linmusic.desktop.platform.linux

import com.lin0721.linmusic.core.player.PlayMode
import org.freedesktop.dbus.DBusPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MprisModelTest {

    @Test
    fun formatTrackIdHandlesSpecialCharsAndBlank() {
        assertEquals(MPRIS_NO_TRACK_PATH, formatMprisTrackId(null))
        assertEquals(MPRIS_NO_TRACK_PATH, formatMprisTrackId("   "))
        assertEquals("/org/melodia/track/12345", formatMprisTrackId("12345"))
        assertEquals("/org/melodia/track/_100", formatMprisTrackId("-100"))
        assertEquals("/org/melodia/track/a_b_c", formatMprisTrackId("a/b:c"))
    }

    @Test
    fun playbackStatusMapsCorrectly() {
        assertEquals("Stopped", mprisPlaybackStatus(hasTrack = false, playing = false))
        assertEquals("Stopped", mprisPlaybackStatus(hasTrack = false, playing = true))
        assertEquals("Playing", mprisPlaybackStatus(hasTrack = true, playing = true))
        assertEquals("Paused", mprisPlaybackStatus(hasTrack = true, playing = false))
    }

    @Test
    fun playModeMapsLoopAndShuffle() {
        assertEquals("Track", mprisLoopStatus(PlayMode.SINGLE_LOOP))
        assertEquals("Playlist", mprisLoopStatus(PlayMode.LIST_LOOP))
        assertEquals("Playlist", mprisLoopStatus(PlayMode.SHUFFLE))
        assertTrue(mprisShuffle(PlayMode.SHUFFLE))
        assertFalse(mprisShuffle(PlayMode.LIST_LOOP))
    }

    @Test
    fun volumeAndSeekConversionsClampProperly() {
        assertEquals(0.0, volumePercentToMpris(-10), 0.0001)
        assertEquals(0.5, volumePercentToMpris(50), 0.0001)
        assertEquals(1.0, volumePercentToMpris(120), 0.0001)
        assertEquals(0, mprisVolumeToPercent(Double.NaN))
        assertEquals(0, mprisVolumeToPercent(-0.5))
        assertEquals(75, mprisVolumeToPercent(0.75))
        assertEquals(100, mprisVolumeToPercent(2.0))
        assertEquals(0L, clampSeekTargetMs(-500L, 10_000L))
        assertEquals(10_000L, clampSeekTargetMs(20_000L, 10_000L))
        assertEquals(3_000L, clampSeekTargetMs(3_000L, 0L))
        assertEquals(123_000L, msToMicros(123L))
        assertEquals(123L, microsToMs(123_456L))
    }

    @Test
    fun buildMetadataPopulatesFieldsAndOmitsEmptyOptionalFields() {
        val empty = buildMprisMetadata(null)
        assertEquals(1, empty.size)
        assertEquals(DBusPath(MPRIS_NO_TRACK_PATH), empty["mpris:trackid"]?.value)

        val full = buildMprisMetadata(
            MprisMetadataSnapshot(
                trackId = "/org/melodia/track/42",
                title = "晴天",
                artist = "周杰伦",
                album = "叶惠美",
                artUrl = "https://example.com/cover.jpg",
                durationMs = 269_000L
            )
        )
        assertEquals(DBusPath("/org/melodia/track/42"), full["mpris:trackid"]?.value)
        assertEquals("晴天", full["xesam:title"]?.value)
        assertEquals(listOf("周杰伦"), full["xesam:artist"]?.value)
        assertEquals("叶惠美", full["xesam:album"]?.value)
        assertEquals("https://example.com/cover.jpg", full["mpris:artUrl"]?.value)
        assertEquals(269_000_000L, full["mpris:length"]?.value)

        val minimal = buildMprisMetadata(
            MprisMetadataSnapshot(
                trackId = "/org/melodia/track/1",
                title = "Track",
                artist = "",
                album = "",
                artUrl = "",
                durationMs = 0L
            )
        )
        assertEquals(emptyList<String>(), minimal["xesam:artist"]?.value)
        assertNull(minimal["mpris:artUrl"])
        assertNull(minimal["mpris:length"])
    }
}
