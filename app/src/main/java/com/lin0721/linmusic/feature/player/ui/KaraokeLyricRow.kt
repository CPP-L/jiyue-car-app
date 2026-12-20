package com.lin0721.linmusic.feature.player.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lin0721.linmusic.core.log.AppLogger
import com.lin0721.linmusic.core.player.domain.LyricLine
import com.lin0721.linmusic.core.ui.font.LocalMelodiaFonts
import com.lin0721.linmusic.feature.player.presentation.karaokeFeatherHalfWidth
import kotlin.math.ceil

private const val TAG = "KaraokeLyricRow"

// 扫色分界处的羽化带总宽度：过大像光晕、过小退化成硬竖线，16.dp 约一个字宽，观感最轻微
private val KaraokeEdgeFeather: Dp = 16.dp
private val RubyGap: Dp = 1.dp

// 逐字词的物理渲染坐标缓存，避免每帧重复调用 getBoundingBox 的 JNI 开销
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
): List<PlayedSpan> {
    return info.lineLayouts.mapIndexed { lineIndex, lineLayout ->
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
                        // 在当前唱到的字词内进行线性像素高亮插值
                        val ratio = if (word.endMs > word.startMs) {
                            (relativeProgress - word.startMs).toFloat() / (word.endMs - word.startMs)
                        } else {
                            1f
                        }
                        val edge = word.left + (word.right - word.left) * ratio
                        maxRight = maxRight.coerceAtLeast(edge)
                        hasActiveWord = true
                    }
                }
            }
            if (hasActiveWord) {
                // 已唱完的字形可能比当前字词的插值边缘更靠右（例如重叠的标点时间戳）。
                // 羽化始终跟随真正的高亮右缘，避免渐变之后残留一条实色竖线。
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

// ────────────────────────────────────────────────────────────────────────────
// 逐字高亮（卡拉OK式）歌词行
// ────────────────────────────────────────────────────────────────────────────
@Composable
fun KaraokeLyricRow(
    line: LyricLine,
    currentPositionProvider: () -> Long,
    inactiveColor: Color,
    activeColor: Color,
    fontSize: TextUnit = 22.sp,
    // 行高必须大于字形实际纵向跨度（升部+降部），让相邻视觉行的行盒互不重叠：
    // 裁剪矩形与羽化带都是按行盒高度作用的，一旦行盒重叠，已播行白字会染到未播行升部、
    // 羽化带会擦掉已播行降部，且矩形裁剪无法在重叠像素上同时满足两行，只能从源头避开
    lineHeight: TextUnit = (fontSize.value * 1.35f).sp,
    textAlign: TextAlign = TextAlign.Start,
    // 关闭流光只移除柔边羽化，仍按逐字时间裁剪并逐帧推进。
    advancedEffect: Boolean = true,
    // 每帧在绘制阶段读播放器时钟；暂停和缓冲时由播放器本身冻结进度。
    isPlaying: Boolean = true,
    fontWeight: FontWeight = FontWeight.ExtraBold,
    isActive: Boolean = true,
    featherWidth: Dp = KaraokeEdgeFeather,
    // 只加在底层未播文字上，已播层裁剪覆盖在其上，阴影不会叠两遍
    shadow: Shadow? = null
) {
    val hasRuby = remember(line) { line.words.any { it.ruby.isNotEmpty() } }
    if (hasRuby) {
        RubyKaraokeLyricRow(
            line = line,
            currentPositionProvider = currentPositionProvider,
            inactiveColor = inactiveColor,
            activeColor = activeColor,
            fontSize = fontSize,
            lineHeight = lineHeight,
            textAlign = textAlign,
            advancedEffect = advancedEffect,
            isPlaying = isPlaying,
            fontWeight = fontWeight,
            isActive = isActive,
            featherWidth = featherWidth,
            shadow = shadow
        )
    } else {
        NormalKaraokeLyricRow(
            line = line,
            currentPositionProvider = currentPositionProvider,
            inactiveColor = inactiveColor,
            activeColor = activeColor,
            fontSize = fontSize,
            lineHeight = lineHeight,
            textAlign = textAlign,
            advancedEffect = advancedEffect,
            isPlaying = isPlaying,
            fontWeight = fontWeight,
            isActive = isActive,
            featherWidth = featherWidth,
            shadow = shadow
        )
    }
}

@Composable
private fun NormalKaraokeLyricRow(
    line: LyricLine,
    currentPositionProvider: () -> Long,
    inactiveColor: Color,
    activeColor: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    textAlign: TextAlign,
    advancedEffect: Boolean,
    isPlaying: Boolean,
    fontWeight: FontWeight,
    isActive: Boolean,
    featherWidth: Dp,
    shadow: Shadow?
) {
    var textLayoutResult by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
    val currentPositionProviderState = rememberUpdatedState(currentPositionProvider)
    // 裁剪路径复用：裁剪矩形每帧都要重建，Path 背后是原生对象且带 finalizer，
    // 每帧新建会持续制造 GC 压力，在满帧率下尤其容易造成掉帧毛刺
    val reusableClipPath = remember { Path() }
    // 逐帧心跳：写一个每帧都不同的帧时间戳，供绘制阶段读取以换取每帧重绘。
    // 没有它的话，重绘只能被 50ms 一次的播放器进度轮询触发，逐字扫色会掉到 20Hz。
    var frameTick by remember(line) { mutableLongStateOf(0L) }

    LaunchedEffect(isPlaying, line, isActive, advancedEffect) {
        if (isPlaying && isActive) {
            // 用 while(true) 而非 kotlinx.coroutines.isActive：后者会被同名参数 isActive 遮蔽。
            // withFrameNanos 在协程取消时会抛出 CancellationException，循环自然退出。
            while (true) {
                withFrameNanos { frameNano -> frameTick = frameNano }
            }
        }
    }

    // 在排版结果解析后，仅计算并缓存一次每个字词与行的物理渲染坐标，彻底避免每帧重复调用 getBoundingBox 的 JNI 开销
    val lyricLayoutInfo = remember(line, textLayoutResult) {
        val layout = textLayoutResult
        if (layout == null) null else {
            val textLength = line.text.length
            var currentSearchIndex = 0
            val wordRanges = line.words.map { word ->
                val startIndex = line.text.indexOf(word.text, currentSearchIndex)
                if (startIndex != -1) {
                    currentSearchIndex = startIndex + word.text.length
                    startIndex until currentSearchIndex
                } else {
                    val start = currentSearchIndex
                    currentSearchIndex = (currentSearchIndex + word.text.length).coerceAtMost(textLength)
                    start until currentSearchIndex
                }
            }

            val lineLayouts = (0 until layout.lineCount).map { lineIndex ->
                LineLayout(
                    left = layout.getLineLeft(lineIndex),
                    right = layout.getLineRight(lineIndex),
                    top = layout.getLineTop(lineIndex),
                    bottom = layout.getLineBottom(lineIndex)
                )
            }

            val wordLayouts = line.words.flatMapIndexed { i, word ->
                val characterBoxes = wordRanges[i].mapNotNull { offset ->
                    val character = line.text[offset]
                    if (character.isWhitespace() ||
                        (Character.isLowSurrogate(character) && offset > 0 && Character.isHighSurrogate(line.text[offset - 1]))) {
                        null
                    } else {
                        val visualLine = layout.getLineForOffset(offset)
                        try {
                            val bounds = layout.getBoundingBox(offset)
                            KaraokeCharacterBox(visualLine, bounds.left, bounds.right)
                        } catch (e: Exception) {
                            AppLogger.d(TAG, "歌词字符定位 getBoundingBox 失败，回退 getHorizontalPosition", e)
                            KaraokeCharacterBox(
                                visualLine,
                                layout.getHorizontalPosition(offset, true),
                                layout.getHorizontalPosition(offset + 1, true)
                            )
                        }
                    }
                }
                splitTimedWordAcrossLines(word.startOffsetMs, word.durationMs, characterBoxes).map { segment ->
                    val visualLine = lineLayouts[segment.lineIndex]
                    WordLayout(
                        startMs = segment.startMs,
                        endMs = segment.endMs,
                        left = segment.left.coerceIn(visualLine.left, visualLine.right),
                        right = segment.right.coerceIn(visualLine.left, visualLine.right),
                        top = visualLine.top,
                        bottom = visualLine.bottom,
                        lineIndex = segment.lineIndex
                    )
                }
            }

            LyricLayoutInfo(wordLayouts, lineLayouts)
        }
    }

    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (textAlign == TextAlign.End) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        // 底层灰色（未激活）歌词
        Text(
            text = line.text,
            fontSize = fontSize,
            lineHeight = lineHeight,
            fontWeight = fontWeight,
            fontFamily = LocalMelodiaFonts.current.lyrics,
            color = inactiveColor,
            textAlign = textAlign,
            style = LocalTextStyle.current.copy(shadow = shadow),
            onTextLayout = { textLayoutResult = it },
            modifier = Modifier.fillMaxWidth()
        )

        // 顶层高亮（已激活）歌词：
        // ·实色部分沿用 Path 硬裁剪（GPU clip，不重绘文本），仅当前演唱行的裁剪右缘外扩半个羽化带
        // ·柔边用 DstIn 横向渐变把羽化带压成 1→0 透明，消除已播/未播之间的硬竖线
        // 进度只在绘制阶段读取，不触发重组；裁剪与羽化共用同一次区间推导。
        // 通过 Path 对每一行分别建立独立的裁剪矩形，防止单行歌词折行时产生漏光和干扰
        Text(
            text = line.text,
            fontSize = fontSize,
            lineHeight = lineHeight,
            fontWeight = fontWeight,
            fontFamily = LocalMelodiaFonts.current.lyrics,
            color = activeColor,
            textAlign = textAlign,
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val ready = lyricLayoutInfo != null && isActive
                    // 走逐字裁剪时，排版结果出来之前先不显示，避免闪一帧整行高亮
                    alpha = if (ready) 1f else 0f
                    // 仅在激活且启用 DstIn 柔边遮罩时开启离屏合成，避免非激活行或纯硬裁剪分配离屏层
                    compositingStrategy = if (ready && advancedEffect && featherWidth > 0.dp) {
                        CompositingStrategy.Offscreen
                    } else {
                        CompositingStrategy.Auto
                    }
                }
                .drawWithContent {
                    val info = lyricLayoutInfo
                    if (info != null && isActive) {
                        // 读取逐帧心跳：这一步是本行能按屏幕刷新率重绘的唯一依据。
                        // 不读它，绘制阶段只会在 50ms 一次的播放器进度变化时失效，逐字扫色看起来就是掉帧。
                        @Suppress("UNUSED_VARIABLE")
                        val frameTickRead = frameTick
                        val featherHalfPx = if (advancedEffect && featherWidth > 0.dp) (featherWidth / 2).toPx() else 0f
                        val relativeProgress = currentPositionProviderState.value() - line.timeMs
                        val spans = computePlayedSpans(info, relativeProgress, featherHalfPx)
                        drawClippedSlotLayer(
                            clipPath = reusableClipPath,
                            lineLayouts = info.lineLayouts,
                            spans = spans,
                            featherHalfPx = featherHalfPx
                        ) {
                            this@drawWithContent.drawContent()
                        }
                    }
                }
        )
    }
}

@Composable
private fun RubyKaraokeLyricRow(
    line: LyricLine,
    currentPositionProvider: () -> Long,
    inactiveColor: Color,
    activeColor: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    textAlign: TextAlign,
    advancedEffect: Boolean,
    isPlaying: Boolean,
    fontWeight: FontWeight,
    isActive: Boolean,
    featherWidth: Dp,
    shadow: Shadow?
) {
    val positionState = rememberUpdatedState(currentPositionProvider)
    var frameTick by remember(line) { mutableLongStateOf(0L) }
    LaunchedEffect(isPlaying, isActive, line) {
        if (isPlaying && isActive) {
            while (true) {
                withFrameNanos { frameNano -> frameTick = frameNano }
            }
        }
    }

    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val lyricFont = LocalMelodiaFonts.current.lyrics
    val baseTextStyle = LocalTextStyle.current.copy(
        fontSize = fontSize,
        lineHeight = lineHeight,
        fontWeight = fontWeight,
        fontFamily = lyricFont,
        shadow = null
    )
    val rubyFontSize = (fontSize.value * 0.48f).coerceAtLeast(8f).sp
    val rubyTextStyle = LocalTextStyle.current.copy(
        fontSize = rubyFontSize,
        lineHeight = TextUnit.Unspecified,
        fontWeight = FontWeight.Medium,
        fontFamily = lyricFont,
        shadow = null
    )
    val rubyGapPx = with(density) { RubyGap.toPx() }
    val fallbackSpaceWidthPx = with(density) { (fontSize.toPx() * 0.28f).coerceAtLeast(1f) }
    val horizontalAlign = when (textAlign) {
        TextAlign.Center -> RubyHorizontalAlign.Center
        TextAlign.End, TextAlign.Right -> RubyHorizontalAlign.End
        else -> RubyHorizontalAlign.Start
    }

    val measuredModel = remember(line, baseTextStyle, rubyTextStyle, textMeasurer, fallbackSpaceWidthPx) {
        buildRubyMeasuredModel(line, baseTextStyle, rubyTextStyle, textMeasurer, fallbackSpaceWidthPx)
    }
    val layoutCache = remember(measuredModel, baseTextStyle, textMeasurer, rubyGapPx, fallbackSpaceWidthPx, horizontalAlign) {
        RubyLayoutCache(measuredModel, baseTextStyle, textMeasurer, rubyGapPx, fallbackSpaceWidthPx)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val maxWidthPx = if (constraints.hasBoundedWidth) {
                    constraints.maxWidth.toFloat()
                } else {
                    Float.POSITIVE_INFINITY
                }
                val layout = layoutCache.getOrCompute(maxWidthPx, horizontalAlign)
                val width = if (constraints.hasBoundedWidth) {
                    constraints.maxWidth
                } else {
                    constraints.constrainWidth(ceil(layout.maxLineWidth).toInt())
                }
                val height = constraints.constrainHeight(ceil(layout.totalHeight).toInt())
                val placeable = measurable.measure(Constraints.fixed(width, height))
                layout(width, height) {
                    placeable.placeRelative(0, 0)
                }
            }
    ) {
        Spacer(
            Modifier
                .matchParentSize()
                .drawBehind {
                    val layout = layoutCache.currentLayout ?: return@drawBehind
                    layout.lines.forEach { visualLine ->
                        visualLine.bases.forEach { base ->
                            if (!base.isWhitespace) {
                                drawText(
                                    textLayoutResult = layoutCache.getBaseLayout(base.id),
                                    color = inactiveColor,
                                    topLeft = Offset(base.left, base.top),
                                    shadow = shadow
                                )
                            }
                        }
                        visualLine.rubies.forEach { ruby ->
                            drawText(
                                textLayoutResult = measuredModel.rubyLayouts[ruby.id],
                                color = inactiveColor,
                                topLeft = Offset(ruby.left, ruby.top)
                            )
                        }
                    }
                }
        )
        if (isActive) {
            val baseClipPath = remember { Path() }
            val rubyClipPath = remember { Path() }
            val useFeather = advancedEffect && featherWidth > 0.dp
            Spacer(
                Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        compositingStrategy = if (useFeather) {
                            CompositingStrategy.Offscreen
                        } else {
                            CompositingStrategy.Auto
                        }
                    }
                    .drawBehind {
                        val layout = layoutCache.currentLayout ?: return@drawBehind
                        @Suppress("UNUSED_VARIABLE")
                        val frameTickRead = frameTick
                        val featherHalfPx = if (useFeather) (featherWidth / 2).toPx() else 0f
                        val relativeProgress = positionState.value() - line.timeMs

                        val baseSpans = computePlayedSpans(layout.baseLayoutInfo, relativeProgress, featherHalfPx)
                        drawClippedSlotLayer(
                            clipPath = baseClipPath,
                            lineLayouts = layout.baseLayoutInfo.lineLayouts,
                            spans = baseSpans,
                            featherHalfPx = featherHalfPx
                        ) {
                            layout.lines.forEachIndexed { lineIndex, visualLine ->
                                val span = baseSpans[lineIndex]
                                val lineBox = layout.baseLayoutInfo.lineLayouts[lineIndex]
                                if (span.clipRight > lineBox.left) {
                                    visualLine.bases.forEach { base ->
                                        if (!base.isWhitespace && base.left < span.clipRight) {
                                            drawText(
                                                textLayoutResult = layoutCache.getBaseLayout(base.id),
                                                color = activeColor,
                                                topLeft = Offset(base.left, base.top)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (layout.rubyLayoutInfo.wordLayouts.isNotEmpty()) {
                            val rubySpans = computePlayedSpans(layout.rubyLayoutInfo, relativeProgress, featherHalfPx)
                            drawClippedSlotLayer(
                                clipPath = rubyClipPath,
                                lineLayouts = layout.rubyLayoutInfo.lineLayouts,
                                spans = rubySpans,
                                featherHalfPx = featherHalfPx
                            ) {
                                layout.lines.forEachIndexed { lineIndex, visualLine ->
                                    val span = rubySpans[lineIndex]
                                    val lineBox = layout.rubyLayoutInfo.lineLayouts[lineIndex]
                                    if (span.clipRight > lineBox.left) {
                                        visualLine.rubies.forEach { ruby ->
                                            if (ruby.left < span.clipRight) {
                                                drawText(
                                                    textLayoutResult = measuredModel.rubyLayouts[ruby.id],
                                                    color = activeColor,
                                                    topLeft = Offset(ruby.left, ruby.top)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
            )
        }
    }
}

private inline fun DrawScope.drawClippedSlotLayer(
    clipPath: Path,
    lineLayouts: List<LineLayout>,
    spans: List<PlayedSpan>,
    featherHalfPx: Float,
    drawContentInClip: DrawScope.() -> Unit
) {
    clipPath.rewind()
    var hasAnyClip = false
    lineLayouts.forEachIndexed { lineIndex, lineLayout ->
        val clipRight = spans[lineIndex].clipRight
        if (clipRight > lineLayout.left) {
            hasAnyClip = true
            clipPath.addRect(
                Rect(
                    left = lineLayout.left,
                    top = lineLayout.top,
                    right = clipRight.coerceIn(lineLayout.left, lineLayout.right),
                    bottom = lineLayout.bottom
                )
            )
        }
    }
    if (!hasAnyClip) return
    clipPath(clipPath) {
        drawContentInClip()
        if (featherHalfPx > 0f) {
            spans.forEachIndexed { lineIndex, span ->
                val centerX = span.featherCenterX ?: return@forEachIndexed
                val lineLayout = lineLayouts[lineIndex]
                val left = (centerX - span.featherHalfPx).coerceAtLeast(lineLayout.left)
                val right = span.clipRight
                // 遮罩横向覆盖整行：渐变右侧必须透明，窄矩形 DstIn 会让未覆盖的裁剪区域残留白色细线；
                // 纵向严格限制在当前槽位内
                if (right > left) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to Color.Black,
                            1f to Color.Transparent,
                            startX = left,
                            endX = right
                        ),
                        topLeft = Offset(lineLayout.left, lineLayout.top),
                        size = Size(lineLayout.right - lineLayout.left, lineLayout.bottom - lineLayout.top),
                        blendMode = BlendMode.DstIn
                    )
                }
            }
        }
    }
}

private class RubyMeasuredModel(
    val units: List<MeasuredRubyUnit>,
    val baseLayouts: List<TextLayoutResult>,
    val rubyLayouts: List<TextLayoutResult>
)

private class MeasuredPiece(
    val layout: TextLayoutResult,
    val width: Float,
    val height: Float,
    val baseline: Float
)

private class RubyLayoutCache(
    private val model: RubyMeasuredModel,
    private val baseStyle: TextStyle,
    private val textMeasurer: TextMeasurer,
    private val rubyGapPx: Float,
    private val fallbackSpaceWidthPx: Float
) {
    private var cachedMaxWidth = Float.NaN
    private var cachedAlign: RubyHorizontalAlign? = null
    private var nextExtraId = -1
    private val extraBaseLayouts = HashMap<Int, TextLayoutResult>()
    var currentLayout: RubyLyricLayout? = null
        private set

    fun getBaseLayout(id: Int): TextLayoutResult =
        if (id >= 0) model.baseLayouts[id] else extraBaseLayouts.getValue(id)

    fun getOrCompute(maxWidthPx: Float, align: RubyHorizontalAlign): RubyLyricLayout {
        val existing = currentLayout
        if (existing != null && cachedMaxWidth == maxWidthPx && cachedAlign == align) {
            return existing
        }
        extraBaseLayouts.clear()
        nextExtraId = -1
        val computed = layoutRubyUnits(
            units = model.units,
            maxWidth = maxWidthPx,
            rubyGap = rubyGapPx,
            textAlign = align,
            splitOversized = { unit, _ -> splitOversizedUnit(unit) }
        )
        cachedMaxWidth = maxWidthPx
        cachedAlign = align
        currentLayout = computed
        return computed
    }

    private fun splitOversizedUnit(unit: MeasuredRubyUnit): List<MeasuredRubyUnit> {
        val pieces = mutableListOf<String>()
        var index = 0
        while (index < unit.text.length) {
            val cp = Character.codePointAt(unit.text, index)
            val count = Character.charCount(cp)
            pieces.add(unit.text.substring(index, index + count))
            index += count
        }
        if (pieces.size <= 1) return listOf(unit)
        val measurements = pieces.map { piece ->
            measurePiece(piece, baseStyle, isWhitespace = false, textMeasurer, fallbackSpaceWidthPx)
        }
        val timings = distributeWordTimings(
            startMs = unit.startMs,
            durationMs = (unit.endMs - unit.startMs).coerceAtLeast(0L),
            widths = measurements.map { it.width }
        )
        return measurements.mapIndexed { idx, measured ->
            val id = nextExtraId--
            extraBaseLayouts[id] = measured.layout
            val (startMs, endMs) = timings[idx]
            MeasuredRubyUnit(
                id = id,
                text = pieces[idx],
                width = measured.width,
                height = measured.height,
                baseline = measured.baseline,
                startMs = startMs,
                endMs = endMs,
                isWhitespace = false,
                canSplitByChar = false
            )
        }
    }
}

private fun buildRubyMeasuredModel(
    line: LyricLine,
    baseStyle: TextStyle,
    rubyStyle: TextStyle,
    textMeasurer: TextMeasurer,
    fallbackSpaceWidthPx: Float
): RubyMeasuredModel {
    val units = mutableListOf<MeasuredRubyUnit>()
    val baseLayouts = mutableListOf<TextLayoutResult>()
    val rubyLayouts = mutableListOf<TextLayoutResult>()

    fun addBaseUnit(
        text: String,
        startMs: Long,
        endMs: Long,
        isWhitespace: Boolean,
        canSplitByChar: Boolean,
        rubySegments: List<MeasuredRubySegment> = emptyList()
    ) {
        val measured = measurePiece(text, baseStyle, isWhitespace, textMeasurer, fallbackSpaceWidthPx)
        val id = baseLayouts.size
        baseLayouts.add(measured.layout)
        units.add(
            MeasuredRubyUnit(
                id = id,
                text = text,
                width = measured.width,
                height = measured.height,
                baseline = measured.baseline,
                startMs = startMs,
                endMs = maxOf(startMs, endMs),
                isWhitespace = isWhitespace,
                canSplitByChar = canSplitByChar,
                rubySegments = rubySegments
            )
        )
    }

    line.words.forEach { word ->
        val wordStart = word.startOffsetMs
        val wordDuration = word.durationMs.coerceAtLeast(0L)
        val wordEnd = wordStart + wordDuration

        if (word.ruby.isNotEmpty()) {
            val (leadingWs, coreText, trailingWs) = splitLeadingTrailingWhitespace(word.text)
            if (leadingWs.isNotEmpty()) {
                addBaseUnit(leadingWs, wordStart, wordStart, isWhitespace = true, canSplitByChar = false)
            }
            if (coreText.isNotEmpty()) {
                val measuredRubies = word.ruby.mapNotNull { seg ->
                    if (seg.text.isEmpty()) return@mapNotNull null
                    val measured = measurePiece(seg.text, rubyStyle, isWhitespace = false, textMeasurer, fallbackSpaceWidthPx)
                    val segId = rubyLayouts.size
                    rubyLayouts.add(measured.layout)
                    val segStart = seg.startOffsetMs
                    val segEnd = segStart + seg.durationMs.coerceAtLeast(0L)
                    MeasuredRubySegment(
                        id = segId,
                        text = seg.text,
                        width = measured.width,
                        height = measured.height,
                        baseline = measured.baseline,
                        startMs = segStart,
                        endMs = segEnd
                    )
                }
                addBaseUnit(
                    text = coreText,
                    startMs = wordStart,
                    endMs = wordEnd,
                    isWhitespace = false,
                    canSplitByChar = false,
                    rubySegments = measuredRubies
                )
            }
            if (trailingWs.isNotEmpty()) {
                addBaseUnit(trailingWs, wordEnd, wordEnd, isWhitespace = true, canSplitByChar = false)
            }
        } else {
            val tokens = tokenizePlainWord(word.text)
            val tokenMeasurements = tokens.map { token ->
                token to measurePiece(token.text, baseStyle, token.isWhitespace, textMeasurer, fallbackSpaceWidthPx)
            }
            val visibleWidths = tokenMeasurements
                .filter { !it.first.isWhitespace }
                .map { it.second.width }
            val timings = distributeWordTimings(wordStart, wordDuration, visibleWidths)
            var visibleIdx = 0
            tokenMeasurements.forEach { (token, measured) ->
                val id = baseLayouts.size
                baseLayouts.add(measured.layout)
                val (startMs, endMs) = if (token.isWhitespace) {
                    wordEnd to wordEnd
                } else {
                    timings[visibleIdx++]
                }
                units.add(
                    MeasuredRubyUnit(
                        id = id,
                        text = token.text,
                        width = measured.width,
                        height = measured.height,
                        baseline = measured.baseline,
                        startMs = startMs,
                        endMs = endMs,
                        isWhitespace = token.isWhitespace,
                        canSplitByChar = token.canSplitByChar
                    )
                )
            }
        }
    }

    return RubyMeasuredModel(units, baseLayouts, rubyLayouts)
}

private fun measurePiece(
    text: String,
    style: TextStyle,
    isWhitespace: Boolean,
    textMeasurer: TextMeasurer,
    fallbackSpaceWidthPx: Float
): MeasuredPiece {
    val layout = textMeasurer.measure(
        text = text,
        style = style,
        softWrap = false,
        maxLines = 1
    )
    val width = if (isWhitespace) {
        layout.multiParagraph.maxIntrinsicWidth
            .takeIf { it > 0f }
            ?: layout.getHorizontalPosition(text.length, true).takeIf { it > 0f }
            ?: (fallbackSpaceWidthPx * text.length)
    } else {
        (layout.getLineRight(0) - layout.getLineLeft(0))
            .takeIf { it > 0f }
            ?: layout.multiParagraph.maxIntrinsicWidth
    }
    val height = maxOf(
        layout.size.height.toFloat(),
        layout.getLineBottom(0) - layout.getLineTop(0)
    )
    val baseline = layout.firstBaseline.coerceIn(0f, height)
    return MeasuredPiece(layout, width, height, baseline)
}
