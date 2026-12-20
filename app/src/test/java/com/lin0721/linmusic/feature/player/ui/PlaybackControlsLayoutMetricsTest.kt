package com.lin0721.linmusic.feature.player.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackControlsLayoutMetricsTest {

    @Test
    fun `常规手机宽度下播控行保持原尺寸与间距`() {
        val metrics = calculatePlaybackControlsMetrics(412.dp)
        assertEquals(1f, metrics.scale, 0.0001f)
        assertEquals(28f, metrics.transportGap.value, 0.01f)
        assertEquals(40f, metrics.slotSize.value, 0.01f)
        assertEquals(40f, metrics.transportButtonSize.value, 0.01f)
        assertEquals(46f, metrics.transportIconSize.value, 0.01f)
    }

    @Test
    fun `中等窄宽下优先收缩切歌间距且按钮总宽不溢出`() {
        val containerWidth = 300.dp
        val metrics = calculatePlaybackControlsMetrics(containerWidth)
        assertEquals(1f, metrics.scale, 0.0001f)
        assertTrue(metrics.transportGap < 28.dp)
        assertTrue(metrics.transportGap >= 8.dp)

        val innerWidth = containerWidth.value - 48f
        val requiredWidth = metrics.slotSize.value * 2 +
            metrics.transportButtonSize.value * 2 +
            72f * metrics.scale +
            metrics.transportGap.value * 2
        assertTrue(requiredWidth <= innerWidth + 0.01f)
    }

    @Test
    fun `极窄窗口下播控行等比缩放且五个按钮完整不溢出`() {
        val containerWidth = 240.dp
        val metrics = calculatePlaybackControlsMetrics(containerWidth)
        assertTrue(metrics.scale < 1f)
        assertTrue(metrics.scale >= 0.6f)

        val innerWidth = containerWidth.value - 48f
        val requiredWidth = metrics.slotSize.value * 2 +
            metrics.transportButtonSize.value * 2 +
            72f * metrics.scale +
            metrics.transportGap.value * 2
        assertTrue(requiredWidth <= innerWidth + 0.01f)
    }

    @Test
    fun `零宽度边界下播控行不产生负数或异常缩放`() {
        val metrics = calculatePlaybackControlsMetrics(0.dp)
        assertEquals(0.6f, metrics.scale, 0.0001f)
        assertTrue(metrics.transportGap.value > 0f)
        assertTrue(metrics.transportButtonSize.value > 0f)
    }

    @Test
    fun `车机与平板中等宽屏窗口下左栏留出完整播控宽度`() {
        val totalWidth = 840.dp
        val wide = calculateWideLayoutMetrics(totalWidth, requestedLeftFraction = null)
        val leftContentWidth = (totalWidth.value - wide.columnGap.value) * wide.leftFraction - wide.leftStartPadding.value
        assertTrue(leftContentWidth >= 335.9f)
        assertTrue(wide.leftFraction <= 0.48f)

        val controls = calculatePlaybackControlsMetrics(leftContentWidth.dp)
        assertEquals(1f, controls.scale, 0.0001f)
    }

    @Test
    fun `大平板横屏保持原有左右占比与边距`() {
        val wide = calculateWideLayoutMetrics(1200.dp, requestedLeftFraction = null)
        assertEquals(0.4f, wide.leftFraction, 0.0001f)
        assertEquals(48f, wide.leftStartPadding.value, 0.01f)
        assertEquals(56f, wide.columnGap.value, 0.01f)
    }

    @Test
    fun `插件自定义左栏比例被尊重且限制在安全区间`() {
        val normal = calculateWideLayoutMetrics(900.dp, requestedLeftFraction = 0.35f)
        assertEquals(0.35f, normal.leftFraction, 0.0001f)

        val clampedLow = calculateWideLayoutMetrics(900.dp, requestedLeftFraction = 0f)
        assertEquals(0.1f, clampedLow.leftFraction, 0.0001f)

        val clampedHigh = calculateWideLayoutMetrics(900.dp, requestedLeftFraction = 1.5f)
        assertEquals(0.9f, clampedHigh.leftFraction, 0.0001f)
    }
}
