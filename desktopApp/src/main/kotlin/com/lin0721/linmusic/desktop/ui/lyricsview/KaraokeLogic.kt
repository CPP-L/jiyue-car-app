package com.lin0721.linmusic.desktop.ui.lyricsview

import com.lin0721.linmusic.feature.player.presentation.karaokeFeatherHalfWidth

// 逐字高亮的纯计算部分，移植自移动端 KaraokeLyricRow，与排版结果解耦以便单测

// 单个字词在某一视觉行内的物理坐标与演唱时间窗（相对整行起点）
internal class WordLayout(
    val startMs: Long,
    val endMs: Long,
    val left: Float,
    val right: Float,
    val top: Float,
    val bottom: Float,
    val lineIndex: Int
)

internal class LineLayout(
    val left: Float,
    val right: Float,
    val top: Float,
    val bottom: Float
)

internal class LyricLayoutInfo(
    val wordLayouts: List<WordLayout>,
    val lineLayouts: List<LineLayout>
)

internal data class KaraokeCharacterBox(val lineIndex: Int, val left: Float, val right: Float)

internal data class KaraokeWordSegment(
    val lineIndex: Int,
    val left: Float,
    val right: Float,
    val startMs: Long,
    val endMs: Long
)

// 每一视觉行的已播范围：clipRight 是实色裁剪右缘（当前演唱行已外扩半个羽化带），
// featherCenterX 非空表示该行是正在演唱的行，渐变中心应对齐到此处
internal data class PlayedSpan(
    val clipRight: Float,
    val featherCenterX: Float?,
    val featherHalfPx: Float = 0f
)

// 一个计时词可能横跨自动换行。按视觉行分段，时间按各段可见字形宽度分配；
// 空格由调用处过滤，避免换行空格的坐标被当成上一行的终点。
internal fun splitTimedWordAcrossLines(
    startMs: Long,
    durationMs: Long,
    characters: List<KaraokeCharacterBox>
): List<KaraokeWordSegment> {
    if (characters.isEmpty()) return emptyList()
    val groups = mutableListOf<MutableList<KaraokeCharacterBox>>()
    characters.forEach { character ->
        if (groups.lastOrNull()?.lastOrNull()?.lineIndex == character.lineIndex) {
            groups.last().add(character)
        } else {
            groups.add(mutableListOf(character))
        }
    }
    val widths = groups.map { group -> group.sumOf { (it.right - it.left).coerceAtLeast(1f).toDouble() } }
    val totalWidth = widths.sum()
    var elapsedWidth = 0.0
    return groups.mapIndexed { index, group ->
        val start = startMs + (durationMs * elapsedWidth / totalWidth).toLong()
        elapsedWidth += widths[index]
        val end = if (index == groups.lastIndex) {
            startMs + durationMs
        } else {
            startMs + (durationMs * elapsedWidth / totalWidth).toLong()
        }
        KaraokeWordSegment(
            lineIndex = group.first().lineIndex,
            left = group.minOf { it.left },
            right = group.maxOf { it.right },
            startMs = start,
            endMs = end
        )
    }
}

// 按播放进度推导每一视觉行的已播右缘与羽化中心。纯计算、无状态读取，可在绘制阶段每帧调用
internal fun computePlayedSpans(
    info: LyricLayoutInfo,
    relativeProgress: Long,
    featherHalfPx: Float
): List<PlayedSpan> = info.lineLayouts.mapIndexed { lineIndex, lineLayout ->
    val lastWordOnLine = info.wordLayouts.lastOrNull { it.lineIndex == lineIndex }
    if (lastWordOnLine != null && relativeProgress >= lastWordOnLine.endMs) {
        // 整行已唱完，直接拉满高亮，不需要羽化
        PlayedSpan(clipRight = lineLayout.right, featherCenterX = null)
    } else {
        var maxRight = lineLayout.left
        var hasActiveWord = false
        info.wordLayouts.forEach { word ->
            if (word.lineIndex == lineIndex) {
                if (relativeProgress >= word.endMs) {
                    maxRight = maxRight.coerceAtLeast(word.right)
                } else if (relativeProgress in word.startMs..word.endMs) {
                    // 在当前唱到的字词内做线性像素插值
                    val ratio = if (word.endMs > word.startMs) {
                        (relativeProgress - word.startMs).toFloat() / (word.endMs - word.startMs)
                    } else {
                        1f
                    }
                    maxRight = maxRight.coerceAtLeast(word.left + (word.right - word.left) * ratio)
                    hasActiveWord = true
                }
            }
        }
        if (hasActiveWord) {
            // 已唱完的字形可能比当前字词的插值边缘更靠右（如重叠的标点时间戳），
            // 羽化始终跟随真正的高亮右缘，避免渐变之后残留一条实色竖线
            val endX = lastWordOnLine?.right ?: lineLayout.right
            val halfWidth = karaokeFeatherHalfWidth(maxRight, endX, featherHalfPx)
            PlayedSpan(
                clipRight = (maxRight + halfWidth).coerceAtMost(lineLayout.right),
                featherCenterX = maxRight.takeIf { halfWidth > 0f },
                featherHalfPx = halfWidth
            )
        } else {
            PlayedSpan(clipRight = maxRight, featherCenterX = null)
        }
    }
}

internal enum class RubyHorizontalAlign { Start, Center, End }

internal data class SplitTextToken(
    val text: String,
    val isWhitespace: Boolean,
    val canSplitByChar: Boolean
)

internal data class MeasuredRubySegment(
    val id: Int,
    val text: String,
    val width: Float,
    val height: Float,
    val baseline: Float,
    val startMs: Long,
    val endMs: Long
)

internal data class MeasuredRubyUnit(
    val id: Int,
    val text: String,
    val width: Float,
    val height: Float,
    val baseline: Float,
    val startMs: Long,
    val endMs: Long,
    val isWhitespace: Boolean = false,
    val canSplitByChar: Boolean = false,
    val rubySegments: List<MeasuredRubySegment> = emptyList()
)

internal data class PlacedRubySegment(
    val id: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val startMs: Long,
    val endMs: Long
)

internal data class PlacedRubyBase(
    val id: Int,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val startMs: Long,
    val endMs: Long,
    val isWhitespace: Boolean
)

internal data class RubyVisualLineLayout(
    val lineIndex: Int,
    val top: Float,
    val bottom: Float,
    val rubySlotTop: Float,
    val rubySlotBottom: Float,
    val baseSlotTop: Float,
    val baseSlotBottom: Float,
    val hasRuby: Boolean,
    val bases: List<PlacedRubyBase>,
    val rubies: List<PlacedRubySegment>
)

internal data class RubyLyricLayout(
    val lines: List<RubyVisualLineLayout>,
    val baseLayoutInfo: LyricLayoutInfo,
    val rubyLayoutInfo: LyricLayoutInfo,
    val maxLineWidth: Float,
    val totalHeight: Float
)

// 将普通词按空白、CJK 单字与拉丁词切分，保证换行与代理对安全
internal fun tokenizePlainWord(text: String): List<SplitTextToken> {
    if (text.isEmpty()) return emptyList()
    val tokens = mutableListOf<SplitTextToken>()
    val latinBuffer = StringBuilder()
    var index = 0

    fun flushLatin() {
        if (latinBuffer.isNotEmpty()) {
            tokens.add(SplitTextToken(latinBuffer.toString(), isWhitespace = false, canSplitByChar = true))
            latinBuffer.clear()
        }
    }

    while (index < text.length) {
        val cp = Character.codePointAt(text, index)
        val charCount = Character.charCount(cp)
        val piece = text.substring(index, index + charCount)
        when {
            Character.isWhitespace(cp) -> {
                flushLatin()
                tokens.add(SplitTextToken(piece, isWhitespace = true, canSplitByChar = false))
            }
            isBreakableGlyph(cp) -> {
                flushLatin()
                tokens.add(SplitTextToken(piece, isWhitespace = false, canSplitByChar = false))
            }
            else -> latinBuffer.append(piece)
        }
        index += charCount
    }
    flushLatin()
    return tokens
}

private fun isBreakableGlyph(cp: Int): Boolean {
    if (Character.isIdeographic(cp)) return true
    return cp in 0x3000..0x30FF || // CJK 标点与平假名、片假名
        cp in 0x31F0..0x31FF ||    // 片假名扩展
        cp in 0xAC00..0xD7AF ||    // 韩文音节
        cp in 0xFF00..0xFFEF       // 全角字符与半角片假名
}

// 拆出 Ruby 词首尾空白，避免振假名偏离核心字形居中
internal fun splitLeadingTrailingWhitespace(text: String): Triple<String, String, String> {
    if (text.isEmpty()) return Triple("", "", "")
    var start = 0
    while (start < text.length && text[start].isWhitespace()) start++
    if (start == text.length) return Triple(text, "", "")
    var end = text.length
    while (end > start && text[end - 1].isWhitespace()) end--
    return Triple(text.substring(0, start), text.substring(start, end), text.substring(end))
}

// 按各分段宽度比例切分时间窗，首尾严格对齐原词起止时间
internal fun distributeWordTimings(
    startMs: Long,
    durationMs: Long,
    widths: List<Float>
): List<Pair<Long, Long>> {
    if (widths.isEmpty()) return emptyList()
    val safeDuration = durationMs.coerceAtLeast(0L)
    val safeWidths = widths.map { it.coerceAtLeast(1f).toDouble() }
    val totalWidth = safeWidths.sum()
    var elapsed = 0.0
    return safeWidths.mapIndexed { index, width ->
        val segStart = startMs + (safeDuration * elapsed / totalWidth).toLong()
        elapsed += width
        val segEnd = if (index == safeWidths.lastIndex) {
            startMs + safeDuration
        } else {
            startMs + (safeDuration * elapsed / totalWidth).toLong()
        }
        segStart to maxOf(segStart, segEnd)
    }
}

// 计算 Ruby 换行、水平对齐、互不重叠的 base/ruby 槽位及各自逐字布局信息
internal fun layoutRubyUnits(
    units: List<MeasuredRubyUnit>,
    maxWidth: Float,
    rubyGap: Float,
    textAlign: RubyHorizontalAlign,
    splitOversized: ((MeasuredRubyUnit, Float) -> List<MeasuredRubyUnit>)? = null
): RubyLyricLayout {
    if (units.isEmpty()) {
        return RubyLyricLayout(
            lines = emptyList(),
            baseLayoutInfo = LyricLayoutInfo(emptyList(), emptyList()),
            rubyLayoutInfo = LyricLayoutInfo(emptyList(), emptyList()),
            maxLineWidth = 0f,
            totalHeight = 0f
        )
    }

    val expanded = if (maxWidth.isFinite() && maxWidth > 0f && splitOversized != null) {
        units.flatMap { unit ->
            if (!unit.isWhitespace && unit.rubySegments.isEmpty() && unit.canSplitByChar && unit.width > maxWidth) {
                splitOversized(unit, maxWidth)
            } else {
                listOf(unit)
            }
        }
    } else {
        units
    }

    fun unitWidth(unit: MeasuredRubyUnit): Float {
        if (unit.rubySegments.isEmpty()) return unit.width
        val rubyTotal = unit.rubySegments.sumOf { it.width.toDouble() }.toFloat()
        return maxOf(unit.width, rubyTotal)
    }

    val wrappedLines = mutableListOf<List<MeasuredRubyUnit>>()
    val current = mutableListOf<MeasuredRubyUnit>()
    var currentWidth = 0f

    fun finalizeCurrent() {
        while (current.isNotEmpty() && current.last().isWhitespace) {
            current.removeAt(current.lastIndex)
        }
        if (current.isNotEmpty()) {
            wrappedLines.add(current.toList())
        }
        current.clear()
        currentWidth = 0f
    }

    expanded.forEach { unit ->
        val w = unitWidth(unit)
        if (unit.isWhitespace) {
            if (current.isNotEmpty()) {
                current.add(unit)
                currentWidth += w
            }
        } else {
            if (current.isNotEmpty() && maxWidth.isFinite() && currentWidth + w > maxWidth) {
                finalizeCurrent()
            }
            current.add(unit)
            currentWidth += w
        }
    }
    finalizeCurrent()

    if (wrappedLines.isEmpty()) {
        return RubyLyricLayout(
            lines = emptyList(),
            baseLayoutInfo = LyricLayoutInfo(emptyList(), emptyList()),
            rubyLayoutInfo = LyricLayoutInfo(emptyList(), emptyList()),
            maxLineWidth = 0f,
            totalHeight = 0f
        )
    }

    val lineWidths = wrappedLines.map { line ->
        line.sumOf { unitWidth(it).toDouble() }.toFloat()
    }
    val maxContentWidth = lineWidths.maxOrNull() ?: 0f
    val containerWidth = if (maxWidth.isFinite()) maxWidth else maxContentWidth
    val safeGap = rubyGap.coerceAtLeast(0f)

    var cursorY = 0f
    val placedLines = mutableListOf<RubyVisualLineLayout>()
    val baseWordLayouts = mutableListOf<WordLayout>()
    val baseLineLayouts = mutableListOf<LineLayout>()
    val rubyWordLayouts = mutableListOf<WordLayout>()
    val rubyLineLayouts = mutableListOf<LineLayout>()

    wrappedLines.forEachIndexed { lineIndex, lineUnits ->
        val hasRuby = lineUnits.any { it.rubySegments.isNotEmpty() }
        val maxBaseAscent = lineUnits.maxOf { it.baseline }
        val maxBaseDescent = lineUnits.maxOf { (it.height - it.baseline).coerceAtLeast(0f) }
        val baseRowHeight = (maxBaseAscent + maxBaseDescent).coerceAtLeast(0f)

        val rubySlotTop = cursorY
        val rubySlotBottom: Float
        val baseSlotTop: Float
        val maxRubyAscent: Float
        if (hasRuby) {
            val allRubies = lineUnits.flatMap { it.rubySegments }
            maxRubyAscent = allRubies.maxOf { it.baseline }
            val maxRubyDescent = allRubies.maxOf { (it.height - it.baseline).coerceAtLeast(0f) }
            val rubyRowHeight = (maxRubyAscent + maxRubyDescent).coerceAtLeast(0f)
            rubySlotBottom = rubySlotTop + rubyRowHeight
            baseSlotTop = rubySlotBottom + safeGap
        } else {
            maxRubyAscent = 0f
            rubySlotBottom = rubySlotTop
            baseSlotTop = rubySlotTop
        }
        val baseSlotBottom = baseSlotTop + baseRowHeight
        val lineTop = cursorY
        val lineBottom = baseSlotBottom
        cursorY = lineBottom

        val lineWidth = lineWidths[lineIndex]
        val lineStartX = when (textAlign) {
            RubyHorizontalAlign.Center -> (containerWidth - lineWidth) / 2f
            RubyHorizontalAlign.End -> containerWidth - lineWidth
            RubyHorizontalAlign.Start -> 0f
        }

        var cursorX = lineStartX
        val placedBases = mutableListOf<PlacedRubyBase>()
        val placedRubies = mutableListOf<PlacedRubySegment>()

        lineUnits.forEach { unit ->
            val uWidth = unitWidth(unit)
            val baseLeft = cursorX + (uWidth - unit.width) / 2f
            val baseRight = baseLeft + unit.width
            val baseTop = baseSlotTop + (maxBaseAscent - unit.baseline)
            val baseBottom = baseTop + unit.height
            val baseEndMs = maxOf(unit.startMs, unit.endMs)

            placedBases.add(
                PlacedRubyBase(
                    id = unit.id,
                    left = baseLeft,
                    top = baseTop,
                    right = baseRight,
                    bottom = baseBottom,
                    startMs = unit.startMs,
                    endMs = baseEndMs,
                    isWhitespace = unit.isWhitespace
                )
            )
            if (!unit.isWhitespace) {
                baseWordLayouts.add(
                    WordLayout(
                        startMs = unit.startMs,
                        endMs = baseEndMs,
                        left = baseLeft,
                        right = baseRight,
                        top = baseSlotTop,
                        bottom = baseSlotBottom,
                        lineIndex = lineIndex
                    )
                )
            }

            if (unit.rubySegments.isNotEmpty()) {
                val totalRubyWidth = unit.rubySegments.sumOf { it.width.toDouble() }.toFloat()
                var rubyCursorX = cursorX + (uWidth - totalRubyWidth) / 2f
                unit.rubySegments.forEach { seg ->
                    val segLeft = rubyCursorX
                    val segRight = segLeft + seg.width
                    val segTop = rubySlotTop + (maxRubyAscent - seg.baseline)
                    val segBottom = segTop + seg.height
                    val segEndMs = maxOf(seg.startMs, seg.endMs)
                    placedRubies.add(
                        PlacedRubySegment(
                            id = seg.id,
                            left = segLeft,
                            top = segTop,
                            right = segRight,
                            bottom = segBottom,
                            startMs = seg.startMs,
                            endMs = segEndMs
                        )
                    )
                    rubyWordLayouts.add(
                        WordLayout(
                            startMs = seg.startMs,
                            endMs = segEndMs,
                            left = segLeft,
                            right = segRight,
                            top = rubySlotTop,
                            bottom = rubySlotBottom,
                            lineIndex = lineIndex
                        )
                    )
                    rubyCursorX = segRight
                }
            }
            cursorX += uWidth
        }

        val visibleBases = placedBases.filterNot { it.isWhitespace }
        if (visibleBases.isNotEmpty()) {
            baseLineLayouts.add(
                LineLayout(
                    left = visibleBases.minOf { it.left },
                    right = visibleBases.maxOf { it.right },
                    top = baseSlotTop,
                    bottom = baseSlotBottom
                )
            )
        } else {
            baseLineLayouts.add(LineLayout(lineStartX, lineStartX, baseSlotTop, baseSlotBottom))
        }

        if (placedRubies.isNotEmpty()) {
            rubyLineLayouts.add(
                LineLayout(
                    left = placedRubies.minOf { it.left },
                    right = placedRubies.maxOf { it.right },
                    top = rubySlotTop,
                    bottom = rubySlotBottom
                )
            )
        } else {
            rubyLineLayouts.add(LineLayout(0f, 0f, rubySlotTop, rubySlotBottom))
        }

        placedLines.add(
            RubyVisualLineLayout(
                lineIndex = lineIndex,
                top = lineTop,
                bottom = lineBottom,
                rubySlotTop = rubySlotTop,
                rubySlotBottom = rubySlotBottom,
                baseSlotTop = baseSlotTop,
                baseSlotBottom = baseSlotBottom,
                hasRuby = hasRuby,
                bases = placedBases,
                rubies = placedRubies
            )
        )
    }

    return RubyLyricLayout(
        lines = placedLines,
        baseLayoutInfo = LyricLayoutInfo(baseWordLayouts, baseLineLayouts),
        rubyLayoutInfo = LyricLayoutInfo(rubyWordLayouts, rubyLineLayouts),
        maxLineWidth = maxContentWidth,
        totalHeight = cursorY
    )
}
