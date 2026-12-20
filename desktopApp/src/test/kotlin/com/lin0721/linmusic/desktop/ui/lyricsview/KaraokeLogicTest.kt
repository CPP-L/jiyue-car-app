package com.lin0721.linmusic.desktop.ui.lyricsview

import com.lin0721.linmusic.feature.player.presentation.isEndAligned
import com.lin0721.linmusic.core.player.domain.LyricAlignment
import com.lin0721.linmusic.core.player.domain.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KaraokeLogicTest {

    private fun box(line: Int, left: Float, right: Float) = KaraokeCharacterBox(line, left, right)

    // 单行布局：行宽 0..200，两个词各占一半，各 1000ms
    private fun singleLineInfo() = LyricLayoutInfo(
        wordLayouts = listOf(
            WordLayout(startMs = 0, endMs = 1000, left = 0f, right = 100f, top = 0f, bottom = 40f, lineIndex = 0),
            WordLayout(startMs = 1000, endMs = 2000, left = 100f, right = 200f, top = 0f, bottom = 40f, lineIndex = 0)
        ),
        lineLayouts = listOf(LineLayout(left = 0f, right = 200f, top = 0f, bottom = 40f))
    )

    @Test
    fun `词不跨行时整词一段，时间不变`() {
        val segments = splitTimedWordAcrossLines(500, 1000, listOf(box(0, 0f, 10f), box(0, 10f, 20f)))
        assertEquals(1, segments.size)
        assertEquals(KaraokeWordSegment(0, 0f, 20f, 500, 1500), segments.single())
    }

    @Test
    fun `词跨行时按各行字形宽度分配时间，首尾衔接`() {
        // 第一行宽 30，第二行宽 10：1000ms 按 3:1 分
        val segments = splitTimedWordAcrossLines(
            0, 1000,
            listOf(box(0, 0f, 15f), box(0, 15f, 30f), box(1, 0f, 10f))
        )
        assertEquals(2, segments.size)
        assertEquals(0L, segments[0].startMs)
        assertEquals(750L, segments[0].endMs)
        assertEquals(750L, segments[1].startMs)
        assertEquals(1000L, segments[1].endMs)
        assertEquals(1, segments[1].lineIndex)
    }

    @Test
    fun `没有字符时没有分段`() {
        assertEquals(emptyList<KaraokeWordSegment>(), splitTimedWordAcrossLines(0, 1000, emptyList()))
    }

    @Test
    fun `开唱前没有高亮，词内按比例插值并带羽化中心`() {
        val info = singleLineInfo()
        val before = computePlayedSpans(info, relativeProgress = -100, featherHalfPx = 8f).single()
        assertEquals(0f, before.clipRight, 0.001f)
        assertNull(before.featherCenterX)

        val mid = computePlayedSpans(info, relativeProgress = 500, featherHalfPx = 8f).single()
        assertEquals(50f, mid.featherCenterX!!, 0.001f)
        assertEquals(58f, mid.clipRight, 0.001f)
    }

    @Test
    fun `已唱完的词保持高亮，唱到下一个词时从其起点继续`() {
        val info = singleLineInfo()
        val second = computePlayedSpans(info, relativeProgress = 1500, featherHalfPx = 8f).single()
        assertEquals(150f, second.featherCenterX!!, 0.001f)
    }

    @Test
    fun `整行唱完后拉满且不再羽化`() {
        val done = computePlayedSpans(singleLineInfo(), relativeProgress = 2500, featherHalfPx = 8f).single()
        assertEquals(200f, done.clipRight, 0.001f)
        assertNull(done.featherCenterX)
    }

    @Test
    fun `羽化外扩不超过行右缘`() {
        val nearEnd = computePlayedSpans(singleLineInfo(), relativeProgress = 1990, featherHalfPx = 30f).single()
        assertEquals(200f, nearEnd.clipRight, 0.001f)
    }

    @Test
    fun `feather converges to the last glyph before the line finishes`() {
        val info = singleLineInfo()
        val middle = computePlayedSpans(info, relativeProgress = 1500, featherHalfPx = 8f).single()
        assertEquals(8f, middle.featherHalfPx, 0.001f)

        val nearEnd = computePlayedSpans(info, relativeProgress = 1990, featherHalfPx = 8f).single()
        assertEquals(199f, nearEnd.featherCenterX!!, 0.001f)
        assertEquals(1f, nearEnd.featherHalfPx, 0.001f)
        assertEquals(200f, nearEnd.clipRight, 0.001f)

        val lastFrame = computePlayedSpans(info, relativeProgress = 1999, featherHalfPx = 8f).single()
        assertEquals(0.1f, lastFrame.featherHalfPx, 0.001f)
        assertEquals(200f, lastFrame.clipRight, 0.001f)

        val done = computePlayedSpans(info, relativeProgress = 2000, featherHalfPx = 8f).single()
        assertEquals(200f, done.clipRight, 0.001f)
        assertEquals(0f, done.featherHalfPx, 0.001f)
        assertNull(done.featherCenterX)

        val hardEdge = computePlayedSpans(info, relativeProgress = 1990, featherHalfPx = 0f).single()
        assertEquals(199f, hardEdge.clipRight, 0.001f)
        assertNull(hardEdge.featherCenterX)
    }

    @Test
    fun `feather tapers at each visual line ending`() {
        val info = LyricLayoutInfo(
            wordLayouts = listOf(
                WordLayout(0, 1000, 10f, 110f, 0f, 40f, lineIndex = 0),
                WordLayout(1000, 2000, 20f, 80f, 40f, 80f, lineIndex = 1)
            ),
            lineLayouts = listOf(LineLayout(10f, 110f, 0f, 40f), LineLayout(20f, 80f, 40f, 80f))
        )
        val first = computePlayedSpans(info, relativeProgress = 990, featherHalfPx = 8f)
        assertEquals(1f, first[0].featherHalfPx, 0.001f)
        assertEquals(110f, first[0].clipRight, 0.001f)
        assertEquals(20f, first[1].clipRight, 0.001f)
        val second = computePlayedSpans(info, relativeProgress = 1990, featherHalfPx = 8f)
        assertNull(second[0].featherCenterX)
        assertEquals(0.6f, second[1].featherHalfPx, 0.001f)
        assertEquals(80f, second[1].clipRight, 0.001f)
    }

    @Test
    fun `折行的词各行独立计算已播范围`() {
        val info = LyricLayoutInfo(
            wordLayouts = listOf(
                WordLayout(0, 1000, 0f, 100f, 0f, 40f, lineIndex = 0),
                WordLayout(1000, 2000, 0f, 60f, 40f, 80f, lineIndex = 1)
            ),
            lineLayouts = listOf(LineLayout(0f, 100f, 0f, 40f), LineLayout(0f, 60f, 40f, 80f))
        )
        val spans = computePlayedSpans(info, relativeProgress = 1500, featherHalfPx = 0f)
        assertEquals(100f, spans[0].clipRight, 0.001f)
        assertNull(spans[0].featherCenterX)
        assertEquals(30f, spans[1].clipRight, 0.001f)
    }

    @Test
    fun `外推位置：播放中随时间前进并有上限，暂停时停在锚点`() {
        assertEquals(1100L, extrapolatedPosition(1000, 0, 100_000_000L, playing = true))
        assertEquals(1250L, extrapolatedPosition(1000, 0, 5_000_000_000L, playing = true))
        assertEquals(1000L, extrapolatedPosition(1000, 0, 100_000_000L, playing = false))
        assertEquals(1000L, extrapolatedPosition(1000, 500, 100, playing = true))
    }

    @Test
    fun `对唱行靠右，其余靠左`() {
        assertTrue(isEndAligned(LyricLine(timeMs = 0, text = "词", alignment = LyricAlignment.END)))
        assertFalse(isEndAligned(LyricLine(timeMs = 0, text = "词", alignment = LyricAlignment.START)))
    }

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
        // 单元 0：ruby 宽 60 > base 宽 30；单元 1：base 宽 40 > ruby 宽 20；单元 2：普通词宽 40
        // maxWidth = 80：单元 0(60) 放第 0 行，单元 1(40) 超宽整体折到第 1 行，单元 2(40) 放第 1 行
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
        // 第 0 行只有单元 0，base 居中在 [15, 45]，两段 ruby 紧排在 [0, 30] 与 [30, 60]
        val line0 = layout.lines[0]
        assertEquals(1, line0.bases.size)
        assertEquals(2, line0.rubies.size)
        assertEquals(15f, line0.bases[0].left, 0.001f)
        assertEquals(45f, line0.bases[0].right, 0.001f)
        assertEquals(0f, line0.rubies[0].left, 0.001f)
        assertEquals(30f, line0.rubies[0].right, 0.001f)
        assertEquals(30f, line0.rubies[1].left, 0.001f)
        assertEquals(60f, line0.rubies[1].right, 0.001f)

        // 第 1 行包含单元 1 与单元 2，单元 1 的 ruby 居中在 [10, 30]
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
        // 行总宽 100，容器宽 200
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
        // 第 0 行含 ruby（星+A=90），第 1 行不含 ruby（B=60）
        val layout = layoutRubyUnits(units, maxWidth = 100f, rubyGap = 3f, textAlign = RubyHorizontalAlign.Start)

        assertEquals(2, layout.lines.size)
        val l0 = layout.lines[0]
        val l1 = layout.lines[1]

        // 第 0 行：ruby [0, 14]，gap 3，base [17, 53]
        assertTrue(l0.hasRuby)
        assertEquals(0f, l0.rubySlotTop, 0.001f)
        assertEquals(14f, l0.rubySlotBottom, 0.001f)
        assertEquals(17f, l0.baseSlotTop, 0.001f)
        assertEquals(53f, l0.baseSlotBottom, 0.001f)
        assertTrue(l0.rubySlotBottom + 3f <= l0.baseSlotTop + 0.001f)
        // 不同基线高度的 base 对齐到同一基线且不出 baseSlot
        l0.bases.forEach { b ->
            assertTrue(b.top >= l0.baseSlotTop - 0.001f)
            assertTrue(b.bottom <= l0.baseSlotBottom + 0.001f)
        }
        assertEquals(17f, l0.bases[0].top, 0.001f)
        assertEquals(20f, l0.bases[1].top, 0.001f) // 20 + 25 == 17 + 28 == 45 同一基线

        // 第 1 行无 ruby，紧接第 0 行底部且不预留 ruby 槽位
        assertFalse(l1.hasRuby)
        assertEquals(l0.bottom, l1.top, 0.001f)
        assertEquals(l1.rubySlotTop, l1.rubySlotBottom, 0.001f)
        assertEquals(53f, l1.baseSlotTop, 0.001f)
        assertEquals(89f, l1.baseSlotBottom, 0.001f)
        assertEquals(89f, layout.totalHeight, 0.001f)
    }

    @Test
    fun `普通词拆分、超宽词折分与换行尾部空白处理`() {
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
            splitOversized = { unit, _ ->
                listOf(
                    rubyUnit(id = 10, text = "Long", width = 60f, startMs = 600L, endMs = 1200L),
                    rubyUnit(id = 11, text = "Word", width = 60f, startMs = 1200L, endMs = 1800L)
                )
            }
        )

        // 第 0 行尾部空格被裁掉，不占宽度且不顶到第 1 行开头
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
        // maxWidth = 50 折成两行
        val layout = layoutRubyUnits(units, maxWidth = 50f, rubyGap = 2f, textAlign = RubyHorizontalAlign.Start)
        assertEquals(2, layout.lines.size)

        // 150ms：第 0 行 base 在 7.5px，ruby 在 "あ" 中点 10px
        val base150 = computePlayedSpans(layout.baseLayoutInfo, relativeProgress = 150L, featherHalfPx = 0f)
        val ruby150 = computePlayedSpans(layout.rubyLayoutInfo, relativeProgress = 150L, featherHalfPx = 0f)
        assertEquals(7.5f, base150[0].clipRight, 0.001f)
        assertEquals(10f, ruby150[0].clipRight, 0.001f)
        assertEquals(0f, base150[1].clipRight, 0.001f)

        // 350ms（"あ" 与 "い" 之间的停顿）：base 继续走到 17.5px，ruby 停在 "あ" 右缘 20px 且无羽化
        val base350 = computePlayedSpans(layout.baseLayoutInfo, relativeProgress = 350L, featherHalfPx = 4f)
        val ruby350 = computePlayedSpans(layout.rubyLayoutInfo, relativeProgress = 350L, featherHalfPx = 4f)
        assertEquals(17.5f, base350[0].featherCenterX!!, 0.001f)
        assertEquals(20f, ruby350[0].clipRight, 0.001f)
        assertNull(ruby350[0].featherCenterX)

        // 1200ms：第 0 行均满 40px，第 1 行 base 与 ruby 各自推到 20px
        val base1200 = computePlayedSpans(layout.baseLayoutInfo, relativeProgress = 1200L, featherHalfPx = 0f)
        val ruby1200 = computePlayedSpans(layout.rubyLayoutInfo, relativeProgress = 1200L, featherHalfPx = 0f)
        assertEquals(40f, base1200[0].clipRight, 0.001f)
        assertEquals(40f, ruby1200[0].clipRight, 0.001f)
        assertEquals(20f, base1200[1].clipRight, 0.001f)
        assertEquals(20f, ruby1200[1].clipRight, 0.001f)
    }
}
