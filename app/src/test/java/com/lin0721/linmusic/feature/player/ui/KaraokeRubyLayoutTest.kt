package com.lin0721.linmusic.feature.player.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KaraokeRubyLayoutTest {

    private fun rubySeg(
        id: Int,
        text: String,
        width: Float,
        startMs: Long,
        endMs: Long,
        height: Float = 14f,
        baseline: Float = 11f
    ) = MeasuredRubySegment(id, text, width, height, baseline, startMs, endMs)

    private fun rubyUnit(
        id: Int,
        text: String,
        width: Float,
        startMs: Long,
        endMs: Long,
        rubies: List<MeasuredRubySegment> = emptyList(),
        isWhitespace: Boolean = false,
        canSplitByChar: Boolean = false,
        height: Float = 36f,
        baseline: Float = 28f
    ) = MeasuredRubyUnit(
        id = id,
        text = text,
        width = width,
        height = height,
        baseline = baseline,
        startMs = startMs,
        endMs = endMs,
        isWhitespace = isWhitespace,
        canSplitByChar = canSplitByChar,
        rubySegments = rubies
    )

    @Test
    fun `Ruby 单元不可拆分且按 base 与 ruby 较大宽度居中与换行`() {
        val units = listOf(
            rubyUnit(
                id = 0, text = "夢", width = 30f, startMs = 0L, endMs = 1000L,
                rubies = listOf(
                    rubySeg(0, "ゆ", width = 30f, startMs = 0L, endMs = 400L),
                    rubySeg(1, "め", width = 30f, startMs = 400L, endMs = 1000L)
                )
            ),
            rubyUnit(
                id = 1, text = "見", width = 40f, startMs = 1000L, endMs = 1600L,
                rubies = listOf(rubySeg(2, "み", width = 20f, startMs = 1000L, endMs = 1600L))
            ),
            rubyUnit(id = 2, text = "る", width = 40f, startMs = 1600L, endMs = 2000L)
        )
        val layout = layoutRubyUnits(units, maxWidth = 80f, rubyGap = 2f, textAlign = RubyHorizontalAlign.Start)

        assertEquals(2, layout.lines.size)
        val line0 = layout.lines[0]
        assertEquals(1, line0.bases.size)
        assertEquals(2, line0.rubies.size)
        assertEquals(15f, line0.bases[0].left, 0.001f)
        assertEquals(45f, line0.bases[0].right, 0.001f)
        assertEquals(0f, line0.rubies[0].left, 0.001f)
        assertEquals(30f, line0.rubies[0].right, 0.001f)
        assertEquals(30f, line0.rubies[1].left, 0.001f)
        assertEquals(60f, line0.rubies[1].right, 0.001f)

        val line1 = layout.lines[1]
        assertEquals(2, line1.bases.size)
        assertEquals(1, line1.rubies.size)
        assertEquals(0f, line1.bases[0].left, 0.001f)
        assertEquals(40f, line1.bases[0].right, 0.001f)
        assertEquals(10f, line1.rubies[0].left, 0.001f)
        assertEquals(30f, line1.rubies[0].right, 0.001f)
        assertEquals(40f, line1.bases[1].left, 0.001f)
        assertEquals(80f, line1.bases[1].right, 0.001f)
    }

    @Test
    fun `Ruby 水平对齐支持 Start、Center 与 End`() {
        val units = listOf(
            rubyUnit(
                id = 0, text = "愛", width = 40f, startMs = 0L, endMs = 500L,
                rubies = listOf(rubySeg(0, "あい", width = 30f, startMs = 0L, endMs = 500L))
            ),
            rubyUnit(id = 1, text = " ", width = 10f, startMs = 500L, endMs = 500L, isWhitespace = true),
            rubyUnit(id = 2, text = "you", width = 50f, startMs = 500L, endMs = 1000L)
        )
        val startLayout = layoutRubyUnits(units, maxWidth = 200f, rubyGap = 2f, textAlign = RubyHorizontalAlign.Start)
        val centerLayout = layoutRubyUnits(units, maxWidth = 200f, rubyGap = 2f, textAlign = RubyHorizontalAlign.Center)
        val endLayout = layoutRubyUnits(units, maxWidth = 200f, rubyGap = 2f, textAlign = RubyHorizontalAlign.End)

        assertEquals(0f, startLayout.lines[0].bases[0].left, 0.001f)
        assertEquals(5f, startLayout.lines[0].rubies[0].left, 0.001f)

        assertEquals(50f, centerLayout.lines[0].bases[0].left, 0.001f)
        assertEquals(55f, centerLayout.lines[0].rubies[0].left, 0.001f)
        assertEquals(150f, centerLayout.lines[0].bases[2].right, 0.001f)

        assertEquals(100f, endLayout.lines[0].bases[0].left, 0.001f)
        assertEquals(105f, endLayout.lines[0].rubies[0].left, 0.001f)
        assertEquals(200f, endLayout.lines[0].bases[2].right, 0.001f)
    }

    @Test
    fun `Ruby 槽位与 Base 槽位及相邻视觉行纵向互不重叠`() {
        val units = listOf(
            rubyUnit(
                id = 0, text = "星", width = 50f, startMs = 0L, endMs = 500L,
                height = 36f, baseline = 28f,
                rubies = listOf(rubySeg(0, "ほし", width = 40f, startMs = 0L, endMs = 500L, height = 14f, baseline = 11f))
            ),
            rubyUnit(id = 1, text = "A", width = 40f, startMs = 500L, endMs = 900L, height = 32f, baseline = 25f),
            rubyUnit(id = 2, text = "B", width = 60f, startMs = 900L, endMs = 1500L, height = 36f, baseline = 28f)
        )
        val layout = layoutRubyUnits(units, maxWidth = 100f, rubyGap = 3f, textAlign = RubyHorizontalAlign.Start)

        assertEquals(2, layout.lines.size)
        val l0 = layout.lines[0]
        val l1 = layout.lines[1]

        assertTrue(l0.hasRuby)
        assertEquals(0f, l0.rubySlotTop, 0.001f)
        assertEquals(14f, l0.rubySlotBottom, 0.001f)
        assertEquals(17f, l0.baseSlotTop, 0.001f)
        assertEquals(53f, l0.baseSlotBottom, 0.001f)
        assertTrue(l0.rubySlotBottom + 3f <= l0.baseSlotTop + 0.001f)
        l0.bases.forEach { b ->
            assertTrue(b.top >= l0.baseSlotTop - 0.001f)
            assertTrue(b.bottom <= l0.baseSlotBottom + 0.001f)
        }
        assertEquals(17f, l0.bases[0].top, 0.001f)
        assertEquals(20f, l0.bases[1].top, 0.001f)

        assertFalse(l1.hasRuby)
        assertEquals(l0.bottom, l1.top, 0.001f)
        assertEquals(l1.rubySlotTop, l1.rubySlotBottom, 0.001f)
        assertEquals(53f, l1.baseSlotTop, 0.001f)
        assertEquals(89f, l1.baseSlotBottom, 0.001f)
        assertEquals(89f, layout.totalHeight, 0.001f)
    }

    @Test
    fun `普通词拆分、首尾空白拆离与超宽词折分`() {
        val tokens = tokenizePlainWord("Hello 世界 ")
        assertEquals(
            listOf(
                SplitTextToken("Hello", isWhitespace = false, canSplitByChar = true),
                SplitTextToken(" ", isWhitespace = true, canSplitByChar = false),
                SplitTextToken("世", isWhitespace = false, canSplitByChar = false),
                SplitTextToken("界", isWhitespace = false, canSplitByChar = false),
                SplitTextToken(" ", isWhitespace = true, canSplitByChar = false)
            ),
            tokens
        )

        assertEquals(Triple(" ", "夢", "  "), splitLeadingTrailingWhitespace(" 夢  "))
        assertEquals(Triple("  ", "", ""), splitLeadingTrailingWhitespace("  "))

        val timings = distributeWordTimings(startMs = 100L, durationMs = 1000L, widths = listOf(20f, 80f))
        assertEquals(listOf(100L to 300L, 300L to 1100L), timings)

        val units = listOf(
            rubyUnit(id = 0, text = "Hello", width = 60f, startMs = 0L, endMs = 600L, canSplitByChar = true),
            rubyUnit(id = 1, text = " ", width = 10f, startMs = 600L, endMs = 600L, isWhitespace = true),
            rubyUnit(id = 2, text = "LongWord", width = 120f, startMs = 600L, endMs = 1800L, canSplitByChar = true)
        )
        val layout = layoutRubyUnits(
            units = units,
            maxWidth = 80f,
            rubyGap = 2f,
            textAlign = RubyHorizontalAlign.End,
            splitOversized = { _, _ ->
                listOf(
                    rubyUnit(id = 10, text = "Long", width = 60f, startMs = 600L, endMs = 1200L),
                    rubyUnit(id = 11, text = "Word", width = 60f, startMs = 1200L, endMs = 1800L)
                )
            }
        )

        assertEquals(3, layout.lines.size)
        assertEquals(1, layout.lines[0].bases.size)
        assertEquals(20f, layout.lines[0].bases[0].left, 0.001f)
        assertEquals(80f, layout.lines[0].bases[0].right, 0.001f)
        assertEquals(20f, layout.lines[1].bases[0].left, 0.001f)
        assertEquals(20f, layout.lines[2].bases[0].left, 0.001f)
    }

    @Test
    fun `Base 与 Ruby 分别按词与分段时间戳同步计算 PlayedSpan`() {
        val units = listOf(
            rubyUnit(
                id = 0, text = "愛", width = 40f, startMs = 0L, endMs = 800L,
                rubies = listOf(
                    rubySeg(0, "あ", width = 20f, startMs = 0L, endMs = 300L),
                    rubySeg(1, "い", width = 20f, startMs = 400L, endMs = 800L)
                )
            ),
            rubyUnit(
                id = 1, text = "夢", width = 40f, startMs = 800L, endMs = 1600L,
                rubies = listOf(rubySeg(2, "ゆめ", width = 40f, startMs = 800L, endMs = 1600L))
            )
        )
        val layout = layoutRubyUnits(units, maxWidth = 50f, rubyGap = 2f, textAlign = RubyHorizontalAlign.Start)
        assertEquals(2, layout.lines.size)

        val base150 = computePlayedSpans(layout.baseLayoutInfo, relativeProgress = 150L, featherHalfPx = 0f)
        val ruby150 = computePlayedSpans(layout.rubyLayoutInfo, relativeProgress = 150L, featherHalfPx = 0f)
        assertEquals(7.5f, base150[0].clipRight, 0.001f)
        assertEquals(10f, ruby150[0].clipRight, 0.001f)
        assertEquals(0f, base150[1].clipRight, 0.001f)

        val base350 = computePlayedSpans(layout.baseLayoutInfo, relativeProgress = 350L, featherHalfPx = 4f)
        val ruby350 = computePlayedSpans(layout.rubyLayoutInfo, relativeProgress = 350L, featherHalfPx = 4f)
        assertEquals(17.5f, base350[0].featherCenterX!!, 0.001f)
        assertEquals(20f, ruby350[0].clipRight, 0.001f)
        assertNull(ruby350[0].featherCenterX)

        val base1200 = computePlayedSpans(layout.baseLayoutInfo, relativeProgress = 1200L, featherHalfPx = 0f)
        val ruby1200 = computePlayedSpans(layout.rubyLayoutInfo, relativeProgress = 1200L, featherHalfPx = 0f)
        assertEquals(40f, base1200[0].clipRight, 0.001f)
        assertEquals(40f, ruby1200[0].clipRight, 0.001f)
        assertEquals(20f, base1200[1].clipRight, 0.001f)
        assertEquals(20f, ruby1200[1].clipRight, 0.001f)
    }
}
