package com.lin0721.linmusic.feature.player.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FullPlayerCoverFitTest {

    @Test
    fun `portrait phone with tall viewport keeps zero initial inset`() {
        val inset = estimateInitialCoverInsetPx(
            columnWidthPx = 400f,
            viewportHeightPx = 860f,
            defaultPaddingPx = 24f,
            minEdgePx = 120f,
            estimatedChromePx = 388f
        )
        assertEquals(0f, inset, 0.01f)
    }

    @Test
    fun `short landscape car panel pre-shrinks cover on frame 1 within bounds`() {
        val columnWidth = 435f
        val defaultPadding = 12f
        val minEdge = 156f
        val inset = estimateInitialCoverInsetPx(
            columnWidthPx = columnWidth,
            viewportHeightPx = 560f,
            defaultPaddingPx = defaultPadding,
            minEdgePx = minEdge,
            estimatedChromePx = 388f
        )
        val resultingCoverEdge = columnWidth - 2f * (defaultPadding + inset)
        assertEquals(172f, resultingCoverEdge, 0.5f)
        assertTrue(inset > 100f)
        assertTrue(resultingCoverEdge >= minEdge)
    }

    @Test
    fun `ultra short viewport clamps cover to minEdge without negative sizes`() {
        val columnWidth = 400f
        val defaultPadding = 12f
        val minEdge = 156f
        val inset = estimateInitialCoverInsetPx(
            columnWidthPx = columnWidth,
            viewportHeightPx = 420f,
            defaultPaddingPx = defaultPadding,
            minEdgePx = minEdge,
            estimatedChromePx = 388f
        )
        val resultingCoverEdge = columnWidth - 2f * (defaultPadding + inset)
        assertEquals(minEdge, resultingCoverEdge, 0.01f)
    }
}
