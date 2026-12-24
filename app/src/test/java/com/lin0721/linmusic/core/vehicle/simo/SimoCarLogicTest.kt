package com.lin0721.linmusic.core.vehicle.simo

import com.lin0721.linmusic.core.player.domain.LyricLine
import com.lin0721.linmusic.core.player.domain.WordInfo
import kmp.buquee.simo.companion.sdk.PlayPermit
import kmp.buquee.simo.companion.sdk.TimedTextTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class SimoCarLogicTest {

    @Test
    fun `PlayPermit 无 session 时拦截出声并在 requestSession-granted 后触发起播`() {
        val permit = PlayPermit()
        val replayed = AtomicBoolean(false)

        assertFalse(permit.allowed())
        // 首次播放没有许可：拦截并记录待重放动作
        val allowedImmediately = permit.beforePlay(Runnable { replayed.set(true) })
        assertFalse(allowedImmediately)
        assertTrue(permit.hasPending())
        assertFalse(replayed.get())

        // 发起会话请求
        val reqId = permit.beginRequest()
        assertNotNull(reqId)

        // 收到 granted 回调后：返回待重放动作且许可变为 allowed
        val action = permit.grant(reqId!!, "session-001")
        assertNotNull(action)
        assertTrue(permit.allowed())
        action!!.run()
        assertTrue(replayed.get())

        // 已有有效许可时再次起播直接放行
        assertTrue(permit.beforePlay(Runnable { }))
    }

    @Test
    fun `revoked 或 AUDIOFOCUS_LOSS 后立即失活并触发 5 秒冷却不自动抢回`() {
        var nowMs = 10_000L
        val cooldown = SimoCooldownGuard(cooldownMs = SimoCompanionManager.FOCUS_LOSS_COOLDOWN_MS) { nowMs }
        val permit = PlayPermit()
        assertFalse(permit.beforePlay(Runnable { }))
        val reqId = permit.beginRequest()!!
        permit.grant(reqId, "session-abc")
        assertTrue(permit.allowed())
        assertFalse(cooldown.isInCooldown())

        // 模拟 revoked / AUDIOFOCUS_LOSS：丢弃会话并进入 5s 冷却
        permit.dropSession()
        cooldown.trigger()
        assertFalse(permit.allowed())
        assertTrue(cooldown.isInCooldown())

        // 4.9s 内仍在冷却期，禁止自动抢回
        nowMs += 4_999L
        assertTrue(cooldown.isInCooldown())

        // 满 5s 后冷却结束
        nowMs += 1L
        assertFalse(cooldown.isInCooldown())
    }

    @Test
    fun `显式暂停取消等待中意图后晚到 granted 不再自动起播`() {
        val permit = PlayPermit()
        val replayed = AtomicBoolean(false)

        assertFalse(permit.beforePlay(Runnable { replayed.set(true) }))
        val reqId = permit.beginRequest()!!
        permit.cancelPending()
        assertFalse(permit.hasPending())

        val action = permit.grant(reqId, "session-late")
        assertNull(action)
        assertFalse(replayed.get())
    }

    @Test
    fun `TimedTextTrack 过滤空白行与空白词并修正乱序与重叠时间戳`() {
        val lines = listOf(
            LyricLine(timeMs = 0L, text = "   "),
            LyricLine(timeMs = 1000L, text = "", words = listOf(WordInfo("空", 0L, 100L))),
            LyricLine(
                timeMs = 5000L,
                durationMs = 2000L,
                text = "你好世界",
                words = listOf(
                    WordInfo("   ", 0L, 100L),
                    WordInfo("你好", 0L, 1200L),
                    // 重叠起点（600 < 1200），必须被顺延到 >= prevWordEnd 且 wEnd > wStart
                    WordInfo("世界", 600L, 500L)
                )
            ),
            // 乱序/倒退时间戳：必须修正为严格递增
            LyricLine(timeMs = 3000L, durationMs = 1000L, text = "下一句"),
            // 重复时间戳：必须修正为严格递增
            LyricLine(timeMs = 3000L, durationMs = 0L, text = "再下一句")
        )

        val track = buildSanitizedTimedTextTrack(
            mediaId = "123456",
            lines = lines,
            songDurationMs = 180_000L,
            revision = 7L
        )

        assertEquals(TimedTextTrack.Kind.LYRICS, track.kind)
        assertEquals("123456", track.mediaId)
        assertEquals(7L, track.revision)
        assertEquals(3, track.lines.size)

        // 校验行级 startMs 严格递增、endMs > startMs
        var prevStart = -1L
        for (line in track.lines) {
            assertTrue("行文本不应为空白", line.text.trim().isNotEmpty())
            assertTrue("行 startMs=${line.startMs} 必须 > prevStart=$prevStart", line.startMs > prevStart)
            assertTrue("行 endMs=${line.endMs} 必须 > startMs=${line.startMs}", line.endMs > line.startMs)
            prevStart = line.startMs
        }

        // 校验词级过滤与防重叠
        val firstWords = track.lines[0].words
        assertEquals(2, firstWords.size)
        assertEquals("你好", firstWords[0].text)
        assertEquals("世界", firstWords[1].text)
        assertTrue(firstWords[0].endMs > firstWords[0].startMs)
        assertTrue(firstWords[1].startMs >= firstWords[0].endMs)
        assertTrue(firstWords[1].endMs > firstWords[1].startMs)
    }

    @Test
    fun `切歌时触发旧歌词清空判定`() {
        assertTrue(shouldClearLyricsOnTrackChange(mediaId = "2002", lastMediaId = "1001"))
        assertFalse(shouldClearLyricsOnTrackChange(mediaId = "1001", lastMediaId = "1001"))
        assertFalse(shouldClearLyricsOnTrackChange(mediaId = "", lastMediaId = "1001"))
    }

    @Test
    fun `对齐悦听 PLAYBACK_CAPS 含 SEARCH=128 且过滤非 http 封面`() {
        assertEquals(90047, SimoCompanionManager.PLAYBACK_CAPS)
        assertEquals("https://p1.music.126.net/a.jpg", filterHttpArtUri(" https://p1.music.126.net/a.jpg "))
        assertEquals("http://example.com/a.png", filterHttpArtUri("http://example.com/a.png"))
        assertEquals("", filterHttpArtUri("content://media/external/audio/1"))
        assertEquals("", filterHttpArtUri("file:///sdcard/cover.jpg"))
    }

    @Test
    fun `PlayPermit 严格拒绝过期 session 播放命令并过滤不在行文本内的词`() {
        val permit = PlayPermit()
        permit.beforePlay(Runnable { })
        val reqId = permit.beginRequest()!!
        permit.grant(reqId, "session-new")
        assertTrue(permit.allowCommandPlay("session-new"))
        assertFalse(permit.allowCommandPlay("session-old"))

        val track = buildSanitizedTimedTextTrack(
            mediaId = "99",
            lines = listOf(
                LyricLine(
                    timeMs = 1000L,
                    durationMs = 2000L,
                    text = "你好世界",
                    words = listOf(
                        WordInfo("你好", 0L, 500L),
                        WordInfo("幽灵词", 500L, 300L),
                        WordInfo("世界", 800L, 500L)
                    )
                )
            ),
            songDurationMs = 120_000L,
            revision = 1L
        )
        assertEquals(2, track.lines[0].words.size)
        assertEquals("你好", track.lines[0].words[0].text)
        assertEquals("世界", track.lines[0].words[1].text)
    }
}
