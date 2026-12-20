package com.lin0721.linmusic.core.player.domain

import org.junit.Assert.*
import org.junit.Test

class TtmlLyricParserTest {
    @Test fun inlineTranslationsPreferSimplifiedChineseOverFirstGermanEntry() {
        val line = parse("""<t:p begin="1s" end="2s"><t:span begin="1s" end="2s">Flare</t:span><t:span m:role="x-translation" xml:lang="de-DE">Deutsche Übersetzung</t:span><t:span m:role="x-translation" xml:lang="zh-TW">繁體翻譯</t:span><t:span m:role="x-translation" xml:lang="zh-CN">简体翻译</t:span></t:p>""").single()
        assertEquals("简体翻译", line.translation)
    }

    @Test fun externalSimplifiedTranslationWinsOverInlineGerman() {
        val xml = """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:m="http://www.w3.org/ns/ttml#metadata" xmlns:i="http://music.apple.com/lyric-ttml-internal"><head><metadata><i:translations><i:translation xml:lang="de-DE"><i:text for="L1">Deutsch</i:text></i:translation><i:translation xml:lang="zh-Hans"><i:text for="L1">简体中文</i:text></i:translation></i:translations></metadata></head><body><div><p begin="1s" end="2s" i:key="L1"><span begin="1s" end="2s">Flare</span><span m:role="x-translation" xml:lang="de-DE">Deutsch inline</span></p></div></body></tt>"""
        assertEquals("简体中文", TtmlLyricParser.parse(xml).single().translation)
    }

    @Test fun duetRomanizationBackgroundAndExternalAnnotations() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:m="http://www.w3.org/ns/ttml#metadata" xmlns:i="http://music.apple.com/lyric-ttml-internal">
              <head><metadata><m:agent xml:id="v1"/><m:agent xml:id="v2"/>
                <i:translations><i:translation><i:text for="L1">外部翻译</i:text></i:translation></i:translations>
                <i:transliterations><i:transliteration><i:text for="L1"><span>romaji </span><span>line</span></i:text></i:transliteration></i:transliterations>
              </metadata></head>
              <body><div>
                <p begin="1s" end="3s" m:agent="v2" i:key="L1"><span begin="1s" end="3s">main</span>
                  <span m:role="x-bg" begin="2500ms" end="4s"><span begin="2500ms" end="4s">(back)</span><span m:role="x-translation">背景翻译</span><span m:role="x-roman">background roman</span></span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val line = TtmlLyricParser.parse(xml).single()
        assertEquals(LyricAlignment.END, line.alignment)
        assertEquals("外部翻译", line.translation)
        assertEquals("romaji line", line.roma)
        val background = requireNotNull(line.backgroundLine)
        assertEquals(2500L, background.timeMs)
        assertEquals(1500L, background.durationMs)
        assertEquals("back", background.text)
        assertEquals("背景翻译", background.translation)
        assertEquals("background roman", background.roma)
        assertEquals(LyricAlignment.END, background.alignment)
        assertEquals(listOf(WordInfo("back", 0, 1500)), background.words)
    }

    @Test fun backgroundBracketsAreStrippedKeepingWordTiming() {
        // 裸露在时间标签外的半角括号去括号后仍应保留逐字 timing
        val outer = parse("""<t:p begin="1s" end="4s"><t:span begin="1s" end="2s">main</t:span><t:span m:role="x-bg" begin="2500ms" end="4s">(<t:span begin="2500ms" end="4s">back</t:span>)</t:span></t:p>""").single()
        val outerBg = requireNotNull(outer.backgroundLine)
        assertEquals("back", outerBg.text)
        assertEquals(listOf(WordInfo("back", 0, 1500)), outerBg.words)
        // 全角裸括号与多词混合场景同样去除并保留拼接一致性
        val fullWidth = parse("""<t:p begin="1s" end="4s"><t:span begin="1s" end="2s">main</t:span><t:span m:role="x-bg" begin="2500ms" end="4s">（<t:span begin="2500ms" end="3s">合</t:span><t:span begin="3s" end="4s">唱）</t:span></t:span></t:p>""").single()
        val fullBg = requireNotNull(fullWidth.backgroundLine)
        assertEquals("合唱", fullBg.text)
        assertEquals(listOf(WordInfo("合", 0, 500), WordInfo("唱", 500, 1000)), fullBg.words)
        assertEquals(fullBg.text, fullBg.words.joinToString("") { it.text })
        // 只剩括号的背景行直接丢弃
        val empty = parse("""<t:p begin="1s" end="4s"><t:span begin="1s" end="2s">main</t:span><t:span m:role="x-bg" begin="2500ms" end="4s">()</t:span></t:p>""").single()
        assertNull(empty.backgroundLine)
    }

    @Test fun rubyBackgroundHarmony722013PreservesBaseTextAndSegmentTimings() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml"
                xmlns:ttm="http://www.w3.org/ns/ttml#metadata"
                xmlns:tts="http://www.w3.org/ns/ttml#styling"
                xmlns:amll="http://www.example.com/ns/amll">
              <body><div>
                <p begin="2:28.000" end="2:35.000">
                  <span begin="2:28.000" end="2:28.700">main</span>
                  <span ttm:role="x-bg">
                    <span tts:ruby="container" amll:rubyPhraseStart="true">(<span tts:ruby="base">愛</span><span tts:ruby="textContainer"><span tts:ruby="text" begin="2:28.760" end="2:29.070">あ</span><span tts:ruby="text" begin="2:29.180" end="2:29.500">い</span></span></span>
                    <span tts:ruby="container" amll:rubyPhraseStart="true"><span tts:ruby="base">溢</span><span tts:ruby="textContainer"><span tts:ruby="text" begin="2:29.590" end="2:29.860">あ</span><span tts:ruby="text" begin="2:29.960" end="2:30.290">ふ</span></span></span>
                    <span begin="2:30.380" end="2:30.690">れ</span><span begin="2:30.720" end="2:30.980">て</span><span tts:ruby="container"><span tts:ruby="base">行</span><span tts:ruby="textContainer"><span tts:ruby="text" begin="2:31.020" end="2:31.340">い</span></span></span><span begin="2:31.380" end="2:31.650">く</span><span begin="2:31.680" end="2:31.950">わ</span> <span tts:ruby="container"><span tts:ruby="base">止</span><span tts:ruby="textContainer"><span tts:ruby="text" begin="2:32.020" end="2:32.350">と</span></span></span><span begin="2:32.380" end="2:32.640">め</span><span begin="2:32.680" end="2:32.920">る</span><span begin="2:32.960" end="2:33.210">こ</span><span begin="2:33.240" end="2:33.480">と</span><span begin="2:33.520" end="2:33.760">は</span><span begin="2:33.800" end="2:34.020">で</span><span begin="2:34.050" end="2:34.260">き</span><span begin="2:34.280" end="2:34.420">な</span><span begin="2:34.440" end="2:34.520">い</span><span begin="2:34.540" end="2:34.840">…)</span>
                  </span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val line = TtmlLyricParser.parse(xml).single()
        val bg = requireNotNull(line.backgroundLine)
        assertEquals("愛溢れて行くわ 止めることはできない…", bg.text)
        assertEquals(148_760L, bg.timeMs)
        assertEquals(6_080L, bg.durationMs)
        assertTrue(bg.words.isNotEmpty())
        assertEquals(bg.text, bg.words.joinToString("") { it.text })

        val ai = bg.words.first { it.text == "愛" }
        assertEquals(0L, ai.startOffsetMs)
        assertEquals(740L, ai.durationMs)
        assertEquals(listOf(RubySegment("あ", 0L, 310L), RubySegment("い", 420L, 320L)), ai.ruby)

        val afu = bg.words.first { it.text == "溢" }
        assertEquals(830L, afu.startOffsetMs)
        assertEquals(700L, afu.durationMs)
        assertEquals(listOf(RubySegment("あ", 830L, 270L), RubySegment("ふ", 1200L, 330L)), afu.ruby)

        val iku = bg.words.first { it.text == "行" }
        assertEquals(2_260L, iku.startOffsetMs)
        assertEquals(320L, iku.durationMs)
        assertEquals(listOf(RubySegment("い", 2_260L, 320L)), iku.ruby)

        val tomeru = bg.words.first { it.text == "止" }
        assertEquals(3_260L, tomeru.startOffsetMs)
        assertEquals(330L, tomeru.durationMs)
        assertEquals(listOf(RubySegment("と", 3_260L, 330L)), tomeru.ruby)
    }

    @Test fun rubyInMainLineExtractsBaseTextAndSegmentTimings() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:tts="http://www.w3.org/ns/ttml#styling">
              <body><div>
                <p begin="1s" end="4s">
                  <span tts:ruby="container"><span tts:ruby="base">夢</span><span tts:ruby="textContainer"><span tts:ruby="text" begin="1s" end="1.4s">ゆ</span><span tts:ruby="text" begin="1.4s" end="2s">め</span></span></span>
                  <span tts:ruby="container"><span tts:ruby="base">見</span><span tts:ruby="text" begin="2.5s" end="3s">み</span></span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val line = TtmlLyricParser.parse(xml).single()
        assertEquals("夢見", line.text)
        assertEquals(
            listOf(
                WordInfo("夢", 0L, 1000L, listOf(RubySegment("ゆ", 0L, 400L), RubySegment("め", 400L, 600L))),
                WordInfo("見", 1500L, 500L, listOf(RubySegment("み", 1500L, 500L)))
            ),
            line.words
        )
    }

    @Test fun rubyWithoutTextTimesDistributesContainerOrBaseWindowByCharLength() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:tts="http://www.w3.org/ns/ttml#styling">
              <body><div>
                <p begin="1s" end="4s">
                  <span tts:ruby="container" begin="1s" end="1.9s"><span tts:ruby="base">今日</span><span tts:ruby="textContainer"><span tts:ruby="text">き</span><span tts:ruby="text">ょう</span></span></span>
                  <span tts:ruby="container"><span tts:ruby="base" begin="2s" end="3s">明日</span><span tts:ruby="textContainer"><span tts:ruby="text">あ</span><span tts:ruby="text">した</span></span></span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val line = TtmlLyricParser.parse(xml).single()
        assertEquals("今日明日", line.text)
        assertEquals(
            listOf(
                WordInfo("今日", 0L, 900L, listOf(RubySegment("き", 0L, 300L), RubySegment("ょう", 300L, 600L))),
                WordInfo("明日", 1000L, 1000L, listOf(RubySegment("あ", 1000L, 333L), RubySegment("した", 1333L, 667L)))
            ),
            line.words
        )
    }

    @Test fun untimedRubyOutputsCleanBaseTextWithoutFurigana() {
        val xml = """
            <tt xmlns="http://www.w3.org/ns/ttml" xmlns:tts="http://www.w3.org/ns/ttml#styling">
              <body><div>
                <p begin="1s" end="3s">
                  <span tts:ruby="container"><span tts:ruby="base">桜</span><span tts:ruby="textContainer"><span tts:ruby="text">さく</span><span tts:ruby="text">ら</span></span></span>咲く
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val line = TtmlLyricParser.parse(xml).single()
        assertEquals("桜咲く", line.text)
        assertTrue(line.words.isEmpty())
    }

    @Test fun inlineRomanizationOverridesExternalRomanization() {
        val xml = """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:m="http://www.w3.org/ns/ttml#metadata" xmlns:i="http://music.apple.com/lyric-ttml-internal"><head><metadata><i:transliterations><i:transliteration><i:text for="L1">external</i:text></i:transliteration></i:transliterations></metadata></head><body><div><p begin="1s" end="2s" i:key="L1"><span begin="1s" end="2s">歌</span><span m:role="x-roman">uta</span></p></div></body></tt>"""
        assertEquals("uta", TtmlLyricParser.parse(xml).single().roma)
    }

    @Test fun amllExportsCanResetDefaultNamespaceInBody() {
        val xml = """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:m="http://www.w3.org/ns/ttml#metadata"><head><metadata xmlns=""><p begin="1s" end="2s">not lyrics</p></metadata></head><body><div xmlns=""><p begin="1s" end="2s"><span begin="1s" end="2s">hello</span><span m:role="x-translation">你好</span></p></div></body></tt>"""
        val line = TtmlLyricParser.parse(xml).single()
        assertEquals("hello", line.text)
        assertEquals("你好", line.translation)
        assertEquals(1, line.words.size)
    }

    private fun parse(body: String) = TtmlLyricParser.parse("""
        <t:tt xmlns:t="http://www.w3.org/ns/ttml" xmlns:m="http://www.w3.org/ns/ttml#metadata">
        <t:body><t:div>$body</t:div></t:body></t:tt>
    """.trimIndent())

    @Test fun wordsTranslationNamespacesAndEntities() {
        val line = parse("""<t:p begin="00:01.000" end="00:04.000"><t:span begin="1s" end="2s">You</t:span> <t:span begin="2500ms" end="4s">&amp; I</t:span><t:span m:role="x-translation">你&#x548c;我</t:span><t:span m:role="x-roman">ignored</t:span><t:span m:role="x-bg">background</t:span></t:p>""").single()
        assertEquals("You & I", line.text)
        assertEquals("你和我", line.translation)
        assertEquals(3000L, line.durationMs)
        assertEquals(listOf(WordInfo("You ", 0, 1000), WordInfo("& I", 1500, 1500)), line.words)
    }

    @Test fun plainLinesAndStableDuplicateTimes() {
        val lines = parse("""<t:p begin="2s" end="3s">third</t:p><t:p begin="1s" end="2s">first</t:p><t:p begin="1s" end="2s">second</t:p><t:p begin="1s" end="2s"> </t:p>""")
        assertEquals(listOf("first", "second", "third"), lines.map { it.text })
        assertTrue(lines.all { it.words.isEmpty() })
    }

    @Test fun invalidLinesAreSkipped() {
        assertTrue(parse("""<t:p end="2s">missing</t:p><t:p begin="3s" end="2s">reversed</t:p><t:p begin="1s" end="1s">zero</t:p>""").isEmpty())
    }

    @Test fun invalidWordTimingFallsBackWithoutLosingText() {
        for (attributes in listOf("begin=\"2s\" end=\"1s\"", "begin=\"1s\"", "begin=\"NaNs\" end=\"2s\"", "begin=\"-1s\" end=\"2s\"")) {
            val line = parse("""<t:p begin="1s" end="3s"><t:span $attributes>hello</t:span></t:p>""").single()
            assertEquals("hello", line.text)
            assertTrue(line.words.isEmpty())
        }
    }

    @Test fun punctuationOverrunExtendsLineWithoutShorteningWordTiming() {
        val line = parse("""<t:p begin="18.630" end="23.060"><t:span begin="18.630" end="19.000">Then</t:span> <t:span begin="19.000" end="19.420">what</t:span> <t:span begin="21.550" end="23.060">fate</t:span><t:span begin="23.060" end="23.065">?</t:span></t:p>""").single()
        assertEquals("Then what fate?", line.text)
        assertEquals(4, line.words.size)
        assertEquals(5L, line.words.last().durationMs)
        assertEquals(23065L, line.timeMs + line.durationMs)
        assertEquals(line.durationMs, line.words.last().startOffsetMs + line.words.last().durationMs)

        val excessive = parse("""<t:p begin="18.630" end="23.060"><t:span begin="18.630" end="23.060">fate</t:span><t:span begin="23.060" end="23.071">?</t:span></t:p>""").single()
        assertEquals(2, excessive.words.size)
        assertEquals(11L, excessive.words.last().durationMs)
        assertEquals(23071L, excessive.timeMs + excessive.durationMs)
    }

    @Test fun missingLineTimesAreInferredFromValidWords() {
        val line = parse("""<t:p><t:span begin="1s" end="2s">hello</t:span> <t:span begin="3s" end="4s">world</t:span></t:p>""").single()
        assertEquals(1000L, line.timeMs)
        assertEquals(3000L, line.durationMs)
        assertEquals(listOf(WordInfo("hello ", 0, 1000), WordInfo("world", 2000, 1000)), line.words)
    }

    @Test fun eitherMissingLineBoundaryIsFilledWithoutShrinkingTheOther() {
        val missingStart = parse("""<t:p end="5s"><t:span begin="2s" end="4s">hello</t:span></t:p>""").single()
        assertEquals(2000L, missingStart.timeMs)
        assertEquals(3000L, missingStart.durationMs)
        val missingEnd = parse("""<t:p begin="1s"><t:span begin="2s" end="4s">hello</t:span></t:p>""").single()
        assertEquals(1000L, missingEnd.timeMs)
        assertEquals(3000L, missingEnd.durationMs)
        assertEquals(listOf(WordInfo("hello", 1000, 2000)), missingEnd.words)
    }

    @Test fun wordsOutsideParentExpandBothBoundariesWithAbsoluteTimingIntact() {
        val line = parse("""<t:p begin="2s" end="3s"><t:span begin="1s" end="2.5s">hello</t:span> <t:span begin="2.5s" end="5s">world</t:span></t:p>""").single()
        assertEquals(1000L, line.timeMs)
        assertEquals(4000L, line.durationMs)
        assertEquals(listOf(WordInfo("hello ", 0, 1500), WordInfo("world", 1500, 2500)), line.words)
    }

    @Test fun backgroundWordsInferAndExpandTheirOwnRange() {
        for (attributes in listOf("", "begin=\"2s\" end=\"3s\"")) {
            val line = parse("""<t:p begin="2s" end="3s"><t:span begin="2s" end="3s">main</t:span><t:span m:role="x-bg" $attributes><t:span begin="1s" end="2s">(back</t:span> <t:span begin="3s" end="5s">voice)</t:span></t:span></t:p>""").single()
            val bg = requireNotNull(line.backgroundLine)
            assertEquals(1000L, bg.timeMs)
            assertEquals(4000L, bg.durationMs)
            assertEquals(listOf(WordInfo("back ", 0, 1000), WordInfo("voice", 2000, 2000)), bg.words)
            assertEquals(1000L, line.timeMs)
            assertEquals(4000L, line.durationMs)
            assertEquals(listOf(WordInfo("main", 1000, 1000)), line.words)
        }
    }

    @Test fun annotationsAndInvalidWordPairsCannotSupplyMissingTimes() {
        val lines = parse("""
            <t:p><t:span begin="5s" end="2s">reversed</t:span></t:p>
            <t:p><t:span begin="1s">partial</t:span></t:p>
            <t:p>main<t:span m:role="x-translation" begin="1s" end="4s">translation</t:span></t:p>
            <t:p>main<t:span m:role="x-roman" begin="1s" end="4s">roman</t:span></t:p>
        """)
        assertTrue(lines.isEmpty())
    }

    @Test fun inferredWordsKeepGapsAndSurviveTimelinePreparation() {
        val line = parse("""<t:p><t:span begin="10s" end="11s">hello</t:span> <t:span begin="12s" end="14s">world</t:span></t:p>""").single()
        val prepared = LyricTimeline.prepareLines(listOf(line)).single()
        assertEquals(listOf(10000L, 12000L), prepared.words.map { prepared.timeMs + it.startOffsetMs })
        assertEquals(listOf(1000L, 2000L), prepared.words.map { it.durationMs })
    }

    @Test fun aptZeroPlaceholderDoesNotMoveLateLineBeforeIntro() {
        val lines = parse("""
            <t:p begin="00:00.265" end="00:01.854"><t:span begin="00:00.265" end="00:01.854">intro</t:span></t:p>
            <t:p begin="02:33.146" end="02:35.143"><t:span begin="02:33.146" end="02:33.255">Just</t:span> <t:span begin="02:33.255" end="02:33.630">meet</t:span> <t:span begin="02:33.630" end="02:34.041">me</t:span> <t:span begin="02:34.041" end="02:34.487">at</t:span> <t:span begin="00:00.000" end="00:00.000">the</t:span><t:span m:role="x-bg" begin="02:33.263" end="02:34.895"><t:span begin="02:33.263" end="02:34.895">(Uh, uh huh uh uh)</t:span></t:span></t:p>
        """)
        assertEquals(listOf("intro", "Just meet me at the"), lines.map { it.text })
        assertEquals(153146L, lines.last().timeMs)
        assertTrue(lines.last().words.isEmpty())
        val prepared = LyricTimeline.prepareLines(lines)
        assertEquals("intro", prepared.first().text)
        assertTrue(prepared.last().timeMs > 150000L)
        assertTrue(requireNotNull(prepared.last().backgroundLine).timeMs > 150000L)
    }

    @Test fun zeroPlaceholderCannotInferMissingStartButRealZeroStartCan() {
        val placeholder = parse("""<t:p end="12s"><t:span begin="0s" end="0s">placeholder</t:span><t:span begin="10s" end="12s">word</t:span></t:p>""").single()
        assertEquals(10000L, placeholder.timeMs)
        assertTrue(placeholder.words.isEmpty())
        val realZero = parse("""<t:p><t:span begin="0s" end="1s">first</t:span></t:p>""").single()
        assertEquals(0L, realZero.timeMs)
        assertEquals(listOf(WordInfo("first", 0, 1000)), realZero.words)
        assertTrue(parse("""<t:p><t:span begin="0s" end="0s">placeholder</t:span></t:p>""").isEmpty())
    }

    @Test fun zeroDurationWordsAreSafeAndUntimedTextIsPreserved() {
        val line = parse("""<t:p begin="1s" end="3s"><t:span begin="1s" end="1s">a</t:span><t:span begin="1s" end="3s">b</t:span></t:p>""").single()
        assertEquals(0L, line.words.first().durationMs)
        val partial = parse("""<t:p begin="1s" end="3s">prefix<t:span begin="1s" end="3s">word</t:span></t:p>""").single()
        assertEquals("prefixword", partial.text)
        assertTrue(partial.words.isEmpty())
    }

    @Test fun malformedAndUntrustedXmlAreRejected() {
        for (xml in listOf("<tt>", "<html>error</html>",
            """<!DOCTYPE tt [<!ENTITY x SYSTEM "file:///etc/passwd">]><tt xmlns="http://www.w3.org/ns/ttml">&x;</tt>""",
            "x".repeat(TtmlLyricParser.MAX_LENGTH + 1))) assertTrue(TtmlLyricParser.parse(xml).isEmpty())
    }

    @Test fun timestamps() {
        assertEquals(3723456L, TtmlLyricParser.time("1:02:03.456"))
        assertEquals(1234L, TtmlLyricParser.time("1.234s"))
        assertEquals(1234L, TtmlLyricParser.time("1234ms"))
        assertEquals(3712L, TtmlLyricParser.time("3.712"))
        assertEquals(1001L, TtmlLyricParser.time("1.001s"))
        for (value in listOf("-1s", "NaNs", "1:60.0", "1:61:00", "", "99999999999999999s"))
            assertNull(TtmlLyricParser.time(value))
    }

    @Test fun mixedBareSecondsAndClockTimesKeepEarlyLyrics() {
        val lines = parse("""
            <t:p begin="3.712" end="11.037"><t:span begin="3.712" end="11.037">early</t:span></t:p>
            <t:p begin="59.917" end="1:01.280"><t:span begin="59.917" end="1:01.280">boundary</t:span></t:p>
            <t:p begin="1:02.962" end="1:05.656"><t:span begin="1:02.962" end="1:05.656">later</t:span></t:p>
        """)
        assertEquals(listOf(3712L, 59917L, 62962L), lines.map { it.timeMs })
        assertEquals(listOf("early", "boundary", "later"), lines.map { it.text })
        assertTrue(lines.all { it.words.isNotEmpty() })
    }
}
