package com.lin0721.linmusic.desktop.ui.lyricsview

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
import kotlin.math.ceil

private const val TAG = "KaraokeText"

// 扫色分界处的羽化带总宽度：过大像光晕、过小退化成硬竖线，16dp 约一个字宽，观感最轻微
private val KaraokeEdgeFeather: Dp = 16.dp
private val RubyGap: Dp = 1.dp

// 逐字高亮（卡拉 OK 式）歌词行：灰色底层 + 白色上层，上层按已唱范围逐帧裁剪并在分界处羽化。
// 进度只在绘制阶段读取，不触发重组；每帧重绘由帧心跳驱动
@Composable
fun KaraokeText(
    line: LyricLine,
    positionProvider: () -> Long,
    inactiveColor: Color,
    activeColor: Color,
    fontSize: TextUnit,
    // 行高必须大于字形实际纵向跨度，让相邻视觉行的行盒互不重叠：裁剪矩形与羽化带都按行盒作用，
    // 行盒一旦重叠，已播行的白字会染到未播行的升部，且矩形裁剪无法在重叠像素上同时满足两行
    lineHeight: TextUnit,
    textAlign: TextAlign,
    isPlaying: Boolean,
    // 关闭流光只去掉柔边羽化，仍按逐字时间裁剪并逐帧推进
    advancedEffect: Boolean = true,
    fontWeight: FontWeight = FontWeight.ExtraBold,
    // 只加在底层未播文字上，已播层裁剪覆盖在其上，阴影不会叠两遍
    shadow: Shadow? = null,
    isActive: Boolean = true
) {
    val hasRuby = remember(line) { line.words.any { it.ruby.isNotEmpty() } }
    if (hasRuby) {
        RubyKaraokeText(
            line = line,
            positionProvider = positionProvider,
            inactiveColor = inactiveColor,
            activeColor = activeColor,
            fontSize = fontSize,
            lineHeight = lineHeight,
            textAlign = textAlign,
            isPlaying = isPlaying,
            advancedEffect = advancedEffect,
            fontWeight = fontWeight,
            shadow = shadow,
            isActive = isActive
        )
    } else {
        NormalKaraokeText(
            line = line,
            positionProvider = positionProvider,
            inactiveColor = inactiveColor,
            activeColor = activeColor,
            fontSize = fontSize,
            lineHeight = lineHeight,
            textAlign = textAlign,
            isPlaying = isPlaying,
            advancedEffect = advancedEffect,
            fontWeight = fontWeight,
            shadow = shadow,
            isActive = isActive
        )
    }
}

@Composable
private fun NormalKaraokeText(
    line: LyricLine,
    positionProvider: () -> Long,
    inactiveColor: Color,
    activeColor: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    textAlign: TextAlign,
    isPlaying: Boolean,
    advancedEffect: Boolean,
    fontWeight: FontWeight,
    shadow: Shadow?,
    isActive: Boolean
) {
    var textLayoutResult by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
    val positionState = rememberUpdatedState(positionProvider)
    // 裁剪路径复用：矩形每帧重建，Path 背后是原生对象，每帧新建会持续制造 GC 压力
    val clipPath = remember { Path() }
    // 逐帧心跳：写入每帧都不同的帧时间戳，供绘制阶段读取以换取每帧重绘
    var frameTick by remember(line) { mutableLongStateOf(0L) }

    LaunchedEffect(isPlaying, isActive, line) {
        if (isPlaying && isActive) {
            // withFrameNanos 在协程取消时抛出 CancellationException，循环自然退出
            while (true) {
                withFrameNanos { frameNano -> frameTick = frameNano }
            }
        }
    }

    // 排版结果出来后只算一次每个字词与行的物理坐标，避免每帧重复定位字符
    val layoutInfo = remember(line, textLayoutResult, isActive) {
        if (isActive) textLayoutResult?.let { buildLayoutInfo(line, it) } else null
    }

    val contentAlignment = when (textAlign) {
        TextAlign.End -> Alignment.CenterEnd
        TextAlign.Center -> Alignment.Center
        else -> Alignment.CenterStart
    }
    val lyricFont = LocalMelodiaFonts.current.lyrics
    Box(Modifier.fillMaxWidth(), contentAlignment = contentAlignment) {
        Text(
            line.text,
            fontSize = fontSize,
            lineHeight = lineHeight,
            fontWeight = fontWeight,
            fontFamily = lyricFont,
            color = inactiveColor,
            textAlign = textAlign,
            style = LocalTextStyle.current.copy(shadow = shadow),
            onTextLayout = { textLayoutResult = it },
            modifier = Modifier.fillMaxWidth()
        )
        if (isActive) {
            Text(
                line.text,
                fontSize = fontSize,
                lineHeight = lineHeight,
                fontWeight = fontWeight,
                fontFamily = lyricFont,
                color = activeColor,
                textAlign = textAlign,
                modifier = Modifier.fillMaxWidth()
                    .graphicsLayer {
                        // 排版结果出来之前先不显示，避免闪一帧整行高亮；
                        // 离屏合成让羽化的 DstIn 只作用于本层文字，不擦除底层灰字与背景
                        alpha = if (layoutInfo != null) 1f else 0f
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
                    .drawWithContent {
                        val info = layoutInfo
                        if (info == null) {
                            drawContent()
                            return@drawWithContent
                        }
                        // 读取帧心跳是本行按屏幕刷新率重绘的唯一依据
                        @Suppress("UNUSED_VARIABLE")
                        val frameTickRead = frameTick
                        val featherHalfPx = if (advancedEffect) (KaraokeEdgeFeather / 2).toPx() else 0f
                        val relativeProgress = positionState.value() - line.timeMs
                        val spans = computePlayedSpans(info, relativeProgress, featherHalfPx)
                        drawClippedSlotLayer(
                            clipPath = clipPath,
                            lineLayouts = info.lineLayouts,
                            spans = spans,
                            featherHalfPx = featherHalfPx
                        ) {
                            this@drawWithContent.drawContent()
                        }
                    }
            )
        }
    }
}

@Composable
private fun RubyKaraokeText(
    line: LyricLine,
    positionProvider: () -> Long,
    inactiveColor: Color,
    activeColor: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    textAlign: TextAlign,
    isPlaying: Boolean,
    advancedEffect: Boolean,
    fontWeight: FontWeight,
    shadow: Shadow?,
    isActive: Boolean
) {
    val positionState = rememberUpdatedState(positionProvider)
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
            Spacer(
                Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        compositingStrategy = if (advancedEffect) {
                            CompositingStrategy.Offscreen
                        } else {
                            CompositingStrategy.Auto
                        }
                    }
                    .drawBehind {
                        val layout = layoutCache.currentLayout ?: return@drawBehind
                        @Suppress("UNUSED_VARIABLE")
                        val frameTickRead = frameTick
                        val featherHalfPx = if (advancedEffect) (KaraokeEdgeFeather / 2).toPx() else 0f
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
                // 遮罩横向覆盖整行：渐变右侧必须透明，窄矩形的 DstIn 会让未覆盖的裁剪区域残留白色细线；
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

// 把每个计时词映射到文本偏移，再取各字符的包围盒；词文本在行内找不到时按顺序顺延，保证后续词不错位
private fun buildLayoutInfo(line: LyricLine, layout: TextLayoutResult): LyricLayoutInfo {
    val textLength = line.text.length
    var searchIndex = 0
    val wordRanges = line.words.map { word ->
        val startIndex = line.text.indexOf(word.text, searchIndex)
        if (startIndex != -1) {
            searchIndex = startIndex + word.text.length
            startIndex until searchIndex
        } else {
            val start = searchIndex
            searchIndex = (searchIndex + word.text.length).coerceAtMost(textLength)
            start until searchIndex
        }
    }
    val lineLayouts = (0 until layout.lineCount).map { index ->
        LineLayout(layout.getLineLeft(index), layout.getLineRight(index), layout.getLineTop(index), layout.getLineBottom(index))
    }
    val wordLayouts = line.words.flatMapIndexed { i, word ->
        val boxes = wordRanges[i].mapNotNull { offset ->
            val character = line.text[offset]
            val isTrailingSurrogate = Character.isLowSurrogate(character) && offset > 0 && Character.isHighSurrogate(line.text[offset - 1])
            if (character.isWhitespace() || isTrailingSurrogate) {
                null
            } else {
                val visualLine = layout.getLineForOffset(offset)
                try {
                    val bounds = layout.getBoundingBox(offset)
                    KaraokeCharacterBox(visualLine, bounds.left, bounds.right)
                } catch (e: Exception) {
                    AppLogger.d(TAG, "歌词字符定位失败，回退到水平位置", e)
                    KaraokeCharacterBox(
                        visualLine,
                        layout.getHorizontalPosition(offset, true),
                        layout.getHorizontalPosition(offset + 1, true)
                    )
                }
            }
        }
        splitTimedWordAcrossLines(word.startOffsetMs, word.durationMs, boxes).map { segment ->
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
    return LyricLayoutInfo(wordLayouts, lineLayouts)
}
