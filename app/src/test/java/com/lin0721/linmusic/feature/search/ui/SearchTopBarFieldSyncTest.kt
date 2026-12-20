package com.lin0721.linmusic.feature.search.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTopBarFieldSyncTest {

    @Test
    fun `外部 query 与当前文本一致时保留本地选区与中间光标`() {
        val text = "这是一段超过十八个字的长搜索关键词用于测试选区保持"
        val state = TextFieldState(
            initialText = text,
            initialSelection = TextRange(4, 9)
        )

        reconcileExternalQuery(
            state = state,
            externalQuery = text,
            pendingLocalQueries = ArrayDeque()
        )

        assertEquals(text, state.text.toString())
        assertEquals(TextRange(4, 9), state.selection)
    }

    @Test
    fun `快速连续输入期间收到旧回传时不回滚本地最新文本与中间光标`() {
        val state = TextFieldState(
            initialText = "ab",
            initialSelection = TextRange(1)
        )
        val pending = ArrayDeque(listOf("a", "ab"))

        reconcileExternalQuery(
            state = state,
            externalQuery = "a",
            pendingLocalQueries = pending
        )

        assertEquals("ab", state.text.toString())
        assertEquals(TextRange(1), state.selection)
        assertEquals(listOf("ab"), pending.toList())
    }

    @Test
    fun `外部主动填充或清空关键词时同步文本并将光标置尾`() {
        val state = TextFieldState(
            initialText = "旧的搜索词",
            initialSelection = TextRange(1, 3)
        )
        val pending = ArrayDeque(listOf("待丢弃"))

        reconcileExternalQuery(
            state = state,
            externalQuery = "联想填充的新关键词",
            pendingLocalQueries = pending
        )
        assertEquals("联想填充的新关键词", state.text.toString())
        assertEquals(TextRange("联想填充的新关键词".length), state.selection)
        assertTrue(pending.isEmpty())

        reconcileExternalQuery(
            state = state,
            externalQuery = "",
            pendingLocalQueries = pending
        )
        assertEquals("", state.text.toString())
        assertEquals(TextRange.Zero, state.selection)
    }
}
