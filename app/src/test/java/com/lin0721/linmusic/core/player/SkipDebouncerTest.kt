package com.lin0721.linmusic.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipDebouncerTest {

    @Test
    fun firstSkipExecutesImmediately() {
        val debouncer = SkipDebouncer(windowMs = 180L)
        val action = debouncer.onSkip(1, nowMs = 1_000L)
        assertEquals(SkipDebouncer.Action.ExecuteNow(1), action)
    }

    @Test
    fun rapidConsecutiveSkipsCoalesceIntoSinglePendingDelta() {
        val debouncer = SkipDebouncer(windowMs = 180L)
        assertEquals(SkipDebouncer.Action.ExecuteNow(1), debouncer.onSkip(1, nowMs = 1_000L))
        assertEquals(SkipDebouncer.Action.Schedule(180L, 1), debouncer.onSkip(1, nowMs = 1_060L))
        assertEquals(SkipDebouncer.Action.Schedule(180L, 2), debouncer.onSkip(1, nowMs = 1_120L))
        assertEquals(2, debouncer.consumePending(nowMs = 1_300L))
        assertEquals(0, debouncer.consumePending(nowMs = 1_350L))
    }

    @Test
    fun oppositeRapidSkipsCancelOut() {
        val debouncer = SkipDebouncer(windowMs = 180L)
        assertEquals(SkipDebouncer.Action.ExecuteNow(1), debouncer.onSkip(1, nowMs = 1_000L))
        assertEquals(SkipDebouncer.Action.Schedule(180L, 1), debouncer.onSkip(1, nowMs = 1_050L))
        assertEquals(SkipDebouncer.Action.CancelPending, debouncer.onSkip(-1, nowMs = 1_100L))
        assertEquals(0, debouncer.consumePending(nowMs = 1_400L))
    }

    @Test
    fun skipAfterWindowExecutesImmediatelyAgain() {
        val debouncer = SkipDebouncer(windowMs = 180L)
        assertEquals(SkipDebouncer.Action.ExecuteNow(1), debouncer.onSkip(1, nowMs = 1_000L))
        val action = debouncer.onSkip(-1, nowMs = 1_200L)
        assertEquals(SkipDebouncer.Action.ExecuteNow(-1), action)
    }

    @Test
    fun playbackQueueIndexByDeltaWrapsBothDirections() {
        val queue = PlaybackQueue()
        val items = (0 until 5).map { idx ->
            QueueItem(
                songId = idx.toLong(),
                title = "Song $idx",
                artist = "Artist",
                coverUrl = "",
            )
        }
        queue.replaceAll(items, startIndex = 1)
        assertEquals(3, queue.indexByDelta(2))
        assertEquals(0, queue.indexByDelta(4))
        assertEquals(4, queue.indexByDelta(-2))
        assertEquals(1, queue.indexByDelta(5))
        assertTrue(queue.indexByDelta(-10) == 1)
    }
}
