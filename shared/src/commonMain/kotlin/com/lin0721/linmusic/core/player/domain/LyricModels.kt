package com.lin0721.linmusic.core.player.domain

import androidx.compose.runtime.Immutable

// 振假名/注音分段（相对整行歌词起始时间的偏移毫秒数）
@Immutable
data class RubySegment(
    val text: String,
    val startOffsetMs: Long,
    val durationMs: Long
)

// 单个字符/单词的耗时元数据
@Immutable
data class WordInfo(
    val text: String,
    val startOffsetMs: Long,  // 相对于整行歌词起始时间的偏移毫秒数
    val durationMs: Long,     // 该字/词的持续发音毫秒数
    val ruby: List<RubySegment> = emptyList()
)

// TTML/AMLL 对唱对齐：首位 agent 靠左，其余靠右
enum class LyricAlignment { START, END }

// 歌词行领域模型
@Immutable
data class LyricLine(
    val timeMs: Long,
    val durationMs: Long = 0, // 新增：整行歌词的持续发音时间
    val text: String,
    val translation: String? = null,
    val roma: String? = null,
    val words: List<WordInfo> = emptyList(), // 如果是普通LRC则此列表为空；YRC则填入单字列表
    // 以下两项来自 AMLL TTML：alignment 决定对唱行的左右对齐，backgroundLine 承载 x-bg 背景和声
    val alignment: LyricAlignment = LyricAlignment.START,
    val backgroundLine: LyricLine? = null
)

// 歌词行在 LazyColumn 里展示用的稳定 key：不能只用 timeMs，逐字歌词里作词/作曲等信息行经常共享同一个
// 时间戳（常见于都标在 0ms），必须叠加下标兜底，否则同名时间戳会撞出 Compose 的 key 重复崩溃
fun lyricLineKey(index: Int, line: LyricLine): String = "${line.timeMs}_$index"
