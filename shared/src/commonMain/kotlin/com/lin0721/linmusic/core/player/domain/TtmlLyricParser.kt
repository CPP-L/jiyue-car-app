package com.lin0721.linmusic.core.player.domain

/** Parses AMLL TTML into Melodia's native lyric model. */
object TtmlLyricParser {
    const val MAX_LENGTH = 2 * 1024 * 1024
    private const val TTML = "http://www.w3.org/ns/ttml"
    private const val MAX_TIME_MS = 604_800_000L

    private data class LocalizedTranslation(val text: String, val priority: Int)
    private data class TimedRuby(val text: String, val begin: Long, val end: Long)
    private data class TimedWord(
        val text: String,
        val begin: Long,
        val end: Long,
        val ruby: List<TimedRuby> = emptyList()
    )
    private data class RubyContainerResult(
        val text: String,
        val word: TimedWord?,
        val valid: Boolean
    )

    private val doctypeOrEntity = Regex("<!\\s*(DOCTYPE|ENTITY)", RegexOption.IGNORE_CASE)

    fun parse(xml: String): List<LyricLine> {
        if (xml.isBlank() || xml.length > MAX_LENGTH || doctypeOrEntity.containsMatchIn(xml)) return emptyList()
        return try {
            val root = XmlReader.parse(xml) ?: return emptyList()
            if (root.localName != "tt" || root.namespaceUri != TTML) return emptyList()
            val alignments = parseAgentAlignments(root)
            val translations = parseExternalTranslations(root)
            val romanizations = parseExternalAnnotations(root, "transliteration")
            val lines = mutableListOf<LyricLine>()
            fun visit(node: XmlElement, depth: Int) {
                require(depth <= 64) { "TTML nesting is too deep" }
                if (node.localName == "p" && (node.namespaceUri == TTML || node.namespaceUri.isNullOrEmpty())) {
                    parseLine(node, alignments, translations, romanizations)?.let(lines::add)
                } else node.childElements().forEach { visit(it, depth + 1) }
            }
            root.childElements().filter { it.localName == "body" }.forEach { visit(it, 0) }
            lines.sortedBy { it.timeMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseLine(
        p: XmlElement,
        alignments: Map<String, LyricAlignment>,
        translations: Map<String, LocalizedTranslation>,
        romanizations: Map<String, String>
    ): LyricLine? {
        val start = time(p.attribute("begin"))
        val end = time(p.attribute("end"))
        val key = p.attribute("key")
        val alignment = alignments[p.attribute("agent")] ?: LyricAlignment.START
        val background = p.childElements().firstOrNull { it.role() == "x-bg" }
            ?.let { parseBackground(it, alignment) }
        return parseTrack(
            element = p,
            start = start,
            end = end,
            alignment = alignment,
            translation = listOfNotNull(p.directTranslation(), translations[key])
                .minByOrNull { it.priority }?.text,
            romanization = p.directAnnotation("x-roman") ?: romanizations[key],
            backgroundLine = background
        )
    }

    private fun parseBackground(element: XmlElement, alignment: LyricAlignment): LyricLine? {
        return parseTrack(
            element = element,
            start = time(element.attribute("begin")),
            end = time(element.attribute("end")),
            alignment = alignment,
            translation = element.directTranslation()?.text,
            romanization = element.directAnnotation("x-roman"),
            stripBrackets = true
        )
    }

    private fun parseTrack(
        element: XmlElement,
        start: Long?,
        end: Long?,
        alignment: LyricAlignment,
        translation: String?,
        romanization: String?,
        backgroundLine: LyricLine? = null,
        stripBrackets: Boolean = false
    ): LyricLine? {
        if (start != null && end != null && end <= start) return null
        val parts = mutableListOf<TimedWord>()
        val text = StringBuilder()
        var validWords = true
        var previousStart = 0L
        fun walk(node: XmlNode, depth: Int) {
            require(depth <= 64) { "TTML nesting is too deep" }
            when (node) {
                is XmlText -> text.append(normalizeText(node.value, stripBrackets))

                is XmlElement -> {
                    if (node.role() in setOf("x-translation", "x-roman", "x-bg")) return
                    val rubyRole = node.attribute("ruby")
                    if (rubyRole == "textContainer" || rubyRole == "text") return
                    if (node.localName == "span" && rubyRole == "container") {
                        val result = parseRubyContainer(node, stripBrackets, depth)
                        text.append(result.text)
                        if (!result.valid) {
                            validWords = false
                        } else if (result.word != null) {
                            if (result.word.begin < previousStart) validWords = false
                            parts += result.word
                            previousStart = result.word.begin
                        }
                        return
                    }
                    if (node.localName == "br") {
                        text.append(' ')
                        validWords = false
                        return
                    }
                    val timed = node.localName == "span" && node.hasTimeAttributes()
                    if (timed) {
                        val before = text.length
                        node.children.forEach { walk(it, depth + 1) }
                        val wordText = text.substring(before)
                        val begin = time(node.attribute("begin"))
                        val finish = time(node.attribute("end"))
                        if (begin == null || finish == null || finish < begin) validWords = false
                        else if (wordText.isNotBlank()) {
                            if (begin < previousStart) validWords = false
                            parts += TimedWord(wordText, begin, finish)
                            previousStart = begin
                        }
                        return
                    }
                    node.children.forEach { walk(it, depth + 1) }
                }
            }
        }
        element.children.forEach { walk(it, 0) }
        val content = text.toString().trim()
        if (content.isEmpty()) return null
        // 仅使用有效词时间补全或扩展父行范围，保持词的绝对时间不变。
        // 翻译/罗马音不参与推导；背景和声使用自身已解析的有效范围。
        // 零时长词可能是编辑器未填写的 0 → 0 占位，不能用于推导父行范围。
        val timedParts = parts.filter { it.end > it.begin }
        val resolvedStart = listOfNotNull(start, timedParts.minOfOrNull { it.begin }, backgroundLine?.timeMs)
            .minOrNull() ?: return null
        val resolvedEnd = listOfNotNull(end, timedParts.maxOfOrNull { it.end },
            backgroundLine?.let { it.timeMs + it.durationMs }).maxOrNull() ?: return null
        if (resolvedEnd <= resolvedStart) return null
        val words = if (validWords && timedParts.isNotEmpty() &&
            parts.all { it.begin >= resolvedStart && it.end <= resolvedEnd } &&
            parts.joinToString("") { it.text }.filterNot(Char::isWhitespace) == content.filterNot(Char::isWhitespace)) {
            attachInterstitialSpaces(content, parts.map { part ->
                WordInfo(
                    text = part.text,
                    startOffsetMs = part.begin - resolvedStart,
                    durationMs = part.end - part.begin,
                    ruby = part.ruby.map { seg ->
                        RubySegment(
                            text = seg.text,
                            startOffsetMs = seg.begin - resolvedStart,
                            durationMs = seg.end - seg.begin
                        )
                    }
                )
            })
        } else emptyList()
        return LyricLine(
            timeMs = resolvedStart,
            durationMs = resolvedEnd - resolvedStart,
            text = content,
            translation = translation?.trim()?.takeIf { it.isNotEmpty() },
            roma = romanization?.trim()?.takeIf { it.isNotEmpty() },
            words = words,
            alignment = alignment,
            backgroundLine = backgroundLine
        )
    }

    // AMLL 背景和声括号（含裸露在时间标签外的半角/全角圆括号）在采集阶段剥离，
    // 确保去括号后 words 仍与行正文一致；换行缩进空白一并跳过。
    private fun normalizeText(raw: String, stripBrackets: Boolean): String {
        val cleaned = if (stripBrackets) {
            raw.filterNot { it == '(' || it == ')' || it == '（' || it == '）' }
        } else raw
        return if (cleaned.isBlank() && (cleaned.contains('\n') || cleaned.contains('\r'))) "" else cleaned
    }

    private fun parseRubyContainer(
        container: XmlElement,
        stripBrackets: Boolean,
        baseDepth: Int
    ): RubyContainerResult {
        val wordText = StringBuilder()
        val baseElements = mutableListOf<XmlElement>()
        val rubyTextElements = mutableListOf<XmlElement>()
        var hasBr = false

        fun collect(node: XmlNode, depth: Int) {
            require(depth <= 64) { "TTML nesting is too deep" }
            when (node) {
                is XmlText -> wordText.append(normalizeText(node.value, stripBrackets))
                is XmlElement -> {
                    if (node.role() in setOf("x-translation", "x-roman", "x-bg")) return
                    when (node.attribute("ruby")) {
                        "textContainer" -> {
                            val nodes = collectRubyTextNodes(node, depth + 1)
                            if (nodes.isNotEmpty()) rubyTextElements += nodes
                            else if (node.textContent.isNotBlank()) rubyTextElements += node
                            return
                        }
                        "text" -> {
                            rubyTextElements += node
                            return
                        }
                        "base" -> {
                            if (node.hasTimeAttributes()) baseElements += node
                            node.children.forEach { collect(it, depth + 1) }
                            return
                        }
                    }
                    if (node.localName == "br") {
                        wordText.append(' ')
                        hasBr = true
                        return
                    }
                    node.children.forEach { collect(it, depth + 1) }
                }
            }
        }
        container.children.forEach { collect(it, baseDepth + 1) }

        val extracted = wordText.toString()
        if (hasBr) return RubyContainerResult(extracted, null, valid = false)
        if (extracted.isBlank()) return RubyContainerResult(extracted, null, valid = true)

        val rubyNodes = rubyTextElements.filter { it.textContent.isNotBlank() }
        val timedWord = resolveRubyTimedWord(extracted, container, baseElements, rubyNodes)
        return RubyContainerResult(extracted, timedWord, valid = timedWord != null)
    }

    private fun collectRubyTextNodes(textContainer: XmlElement, depth: Int): List<XmlElement> {
        require(depth <= 64) { "TTML nesting is too deep" }
        val result = mutableListOf<XmlElement>()
        for (child in textContainer.childElements()) {
            if (child.attribute("ruby") == "text") result += child
            else result += collectRubyTextNodes(child, depth + 1)
        }
        return result
    }

    private fun resolveRubyTimedWord(
        wordText: String,
        container: XmlElement,
        baseElements: List<XmlElement>,
        rubyNodes: List<XmlElement>
    ): TimedWord? {
        if (rubyNodes.any { it.hasTimeAttributes() }) {
            val segments = rubyNodes.map { node ->
                val (begin, end) = parseTimeRange(node) ?: return null
                TimedRuby(node.textContent, begin, end)
            }
            return TimedWord(
                text = wordText,
                begin = segments.minOf { it.begin },
                end = segments.maxOf { it.end },
                ruby = segments
            )
        }
        val containerRange = if (container.hasTimeAttributes()) {
            parseTimeRange(container) ?: return null
        } else null
        val baseRange = if (baseElements.isNotEmpty()) {
            val ranges = baseElements.map { parseTimeRange(it) ?: return null }
            ranges.minOf { it.first } to ranges.maxOf { it.second }
        } else null
        val (wordBegin, wordEnd) = containerRange ?: baseRange ?: return null
        return TimedWord(
            text = wordText,
            begin = wordBegin,
            end = wordEnd,
            ruby = distributeRubySegments(rubyNodes, wordBegin, wordEnd)
        )
    }

    private fun distributeRubySegments(
        rubyNodes: List<XmlElement>,
        begin: Long,
        end: Long
    ): List<TimedRuby> {
        if (rubyNodes.isEmpty()) return emptyList()
        val texts = rubyNodes.map { it.textContent }
        val totalLength = texts.sumOf { it.length }
        if (totalLength <= 0) return emptyList()
        val totalDuration = end - begin
        var accLength = 0
        var cursor = begin
        return texts.mapIndexed { index, segText ->
            accLength += segText.length
            val segEnd = if (index == texts.lastIndex) end else begin + (totalDuration * accLength) / totalLength
            TimedRuby(segText, cursor, segEnd).also { cursor = segEnd }
        }
    }

    private fun XmlElement.hasTimeAttributes(): Boolean =
        hasAttribute("begin") || hasAttribute("end")

    private fun parseTimeRange(element: XmlElement): Pair<Long, Long>? {
        val begin = time(element.attribute("begin")) ?: return null
        val end = time(element.attribute("end")) ?: return null
        if (end < begin) return null
        return begin to end
    }

    private fun attachInterstitialSpaces(content: String, parts: List<WordInfo>): List<WordInfo> {
        var cursor = 0
        return parts.mapIndexed { index, word ->
            val token = word.text.trim()
            val at = content.indexOf(token, cursor).coerceAtLeast(cursor)
            val next = if (index == parts.lastIndex) content.length else
                content.indexOf(parts[index + 1].text.trim(), at + token.length)
                    .takeIf { it >= 0 } ?: (at + token.length)
            cursor = next
            word.copy(text = content.substring(at, next))
        }
    }

    private fun parseAgentAlignments(root: XmlElement): Map<String, LyricAlignment> {
        return buildMap {
            for (agent in root.findDescendants("agent")) {
                val id = agent.attribute("id") ?: continue
                put(id, if (isEmpty()) LyricAlignment.START else LyricAlignment.END)
            }
        }
    }

    private fun parseExternalTranslations(root: XmlElement): Map<String, LocalizedTranslation> {
        val result = mutableMapOf<String, LocalizedTranslation>()
        for (container in root.findDescendants("translation")) {
            container.childElements().filter { it.localName == "text" }.forEach { text ->
                val key = text.attribute("for") ?: return@forEach
                val value = text.textContent.trim().takeIf(String::isNotEmpty) ?: return@forEach
                val language = text.attribute("lang") ?: container.attribute("lang")
                val candidate = LocalizedTranslation(value, translationPriority(language))
                if (candidate.priority < (result[key]?.priority ?: Int.MAX_VALUE)) result[key] = candidate
            }
        }
        return result
    }

    private fun parseExternalAnnotations(root: XmlElement, containerName: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        for (container in root.findDescendants(containerName)) {
            container.childElements().filter { it.localName == "text" }.forEach { text ->
                val key = text.attribute("for")
                val value = text.textContent.trim()
                if (key != null && value.isNotEmpty()) result[key] = value
            }
        }
        return result
    }

    private fun XmlElement.directAnnotation(role: String): String? = childElements()
        .firstOrNull { it.role() == role }?.textContent?.trim()?.takeIf { it.isNotEmpty() }

    private fun XmlElement.directTranslation(): LocalizedTranslation? = childElements()
        .filter { it.role() == "x-translation" }
        .mapNotNull { span ->
            span.textContent.trim().takeIf(String::isNotEmpty)?.let {
                LocalizedTranslation(it, translationPriority(span.attribute("lang")))
            }
        }
        .minByOrNull { it.priority }

    private fun translationPriority(language: String?): Int {
        val tag = language?.lowercase()?.replace('_', '-') ?: return 3
        return when {
            tag.startsWith("zh-hans") || tag == "zh-cn" || tag == "zh-sg" || tag == "zh-my" -> 0
            tag == "zh" -> 1
            tag.startsWith("zh-") -> 2
            else -> 4
        }
    }

    private fun XmlElement.role(): String? = attribute("role")

    internal fun time(value: String?): Long? {
        val v = value?.trim().orEmpty()
        if (v.isEmpty()) return null
        val millis = when {
            v.matches(Regex("\\d+(\\.\\d+)?ms")) -> decimalToMillis(v.dropLast(2), fromSeconds = false)
            v.matches(Regex("\\d+(\\.\\d+)?s")) -> decimalToMillis(v.dropLast(1), fromSeconds = true)
            // AMLL also uses TTML's bare offset time, where the value is seconds.
            v.matches(Regex("\\d+(\\.\\d+)?")) -> decimalToMillis(v, fromSeconds = true)
            v.matches(Regex("(?:\\d+:)?\\d{1,2}:\\d{2}(\\.\\d+)?")) -> clockToMillis(v)
            else -> null
        } ?: return null
        return millis.takeIf { it in 0..MAX_TIME_MS }
    }

    /**
     * 十进制秒/毫秒文本转毫秒整数。截断而非四舍五入，与原先 `BigDecimal.movePointRight(3).toLong()` 行为一致；
     * 用整数运算替换 BigDecimal，是因为 `java.math` 在 KMP 的 commonMain 不可用。
     * 整数部分超过 12 位直接判非法——任何合法值都远小于 7 天上限。
     */
    private fun decimalToMillis(text: String, fromSeconds: Boolean): Long? {
        val dot = text.indexOf('.')
        val intText = if (dot >= 0) text.substring(0, dot) else text
        val fracText = if (dot >= 0) text.substring(dot + 1) else ""
        if (intText.isEmpty() || intText.length > 12) return null
        if (intText.any { !it.isDigit() } || fracText.any { !it.isDigit() }) return null
        val whole = intText.toLongOrNull() ?: return null
        if (!fromSeconds) return whole
        val fraction = fracText.take(3).padEnd(3, '0').toLongOrNull() ?: 0L
        return whole * 1000 + fraction
    }

    /** `[hh:]mm:ss[.fff]`。末段（秒）≥ 60 判非法；三段式时中间段（分）≥ 60 也判非法。 */
    private fun clockToMillis(value: String): Long? {
        val fields = value.split(':')
        if (fields.size !in 1..3) return null
        if (fields.any { it.isEmpty() || it.length > 12 }) return null
        for (i in 0 until fields.lastIndex) if (fields[i].any { !it.isDigit() }) return null

        val last = fields[fields.lastIndex]
        val dot = last.indexOf('.')
        val lastWholeText = if (dot >= 0) last.substring(0, dot) else last
        val fracText = if (dot >= 0) last.substring(dot + 1) else ""
        if (lastWholeText.isEmpty() || fracText.any { !it.isDigit() }) return null
        val lastWhole = lastWholeText.toLongOrNull() ?: return null
        if (lastWhole >= 60) return null
        if (fields.size == 3 && (fields[1].toLongOrNull() ?: return null) >= 60) return null

        var totalSeconds = lastWhole
        var multiplier = 60L
        for (i in fields.lastIndex - 1 downTo 0) {
            val field = fields[i].toLongOrNull() ?: return null
            totalSeconds += field * multiplier
            multiplier *= 60
        }
        val fraction = fracText.take(3).padEnd(3, '0').toLongOrNull() ?: 0L
        return totalSeconds * 1000 + fraction
    }
}
