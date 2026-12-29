package com.squid.orbit.feature.money.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Chart touch geometry.
 *
 * The behaviour these lock down is the part a screenshot cannot show: that a tap
 * lands on the point a person meant, and that the tooltip stays inside the card
 * at either edge.
 */
class ChartMathTest {

    private val width = 300f
    private val height = 150f

    // ------------------------------------------------------- nearest point

    @Test
    fun `a tap on a point picks that point`() {
        // Four points across 300px: 0, 100, 200, 300.
        assertEquals(0, nearestChartIndex(0f, 4, width))
        assertEquals(1, nearestChartIndex(100f, 4, width))
        assertEquals(2, nearestChartIndex(200f, 4, width))
        assertEquals(3, nearestChartIndex(300f, 4, width))
    }

    @Test
    fun `a tap near a point still picks it`() {
        // The reported case: four weekly points, a tap close to the third.
        assertEquals(2, nearestChartIndex(186f, 4, width))
        assertEquals(2, nearestChartIndex(214f, 4, width))
        assertEquals(2, nearestChartIndex(151f, 4, width))
        assertEquals(2, nearestChartIndex(249f, 4, width))
    }

    @Test
    fun `each point owns half a step either side`() {
        // 49px belongs to point 0, 51px to point 1 — the midpoint is the border.
        assertEquals(0, nearestChartIndex(49f, 4, width))
        assertEquals(1, nearestChartIndex(51f, 4, width))
    }

    @Test
    fun `the selectable region is far wider than the dot drawn on the line`() {
        // A 4dp dot is ~12px at xxhdpi; a quarter of the plot is the target here.
        val step = chartStepX(4, width)
        assertTrue("half a step is a forgiving target", step / 2f > 12f)
    }

    @Test
    fun `a tap outside the plot clamps to the end points`() {
        assertEquals(0, nearestChartIndex(-40f, 4, width))
        assertEquals(3, nearestChartIndex(9_000f, 4, width))
    }

    @Test
    fun `a dense series still resolves to the right point`() {
        // 45 points is what the series downsampler caps at.
        val count = 45
        val step = chartStepX(count, width)
        (0 until count).forEach { i ->
            assertEquals(i, nearestChartIndex(i * step, count, width))
            assertEquals(i, nearestChartIndex(i * step + step * 0.4f, count, width))
        }
    }

    @Test
    fun `a single point or a zero-width plot never throws`() {
        assertEquals(0, nearestChartIndex(123f, 1, width))
        assertEquals(0, nearestChartIndex(123f, 0, width))
        assertEquals(0, nearestChartIndex(123f, 4, 0f))
    }

    // --------------------------------------------------------- value to pixel

    @Test
    fun `the highest value sits at the top and the lowest at the bottom`() {
        assertEquals(0f, chartY(100L, 0L, 100L, height))
        assertEquals(height, chartY(0L, 0L, 100L, height))
        assertEquals(height / 2f, chartY(50L, 0L, 100L, height))
    }

    @Test
    fun `a flat series does not divide by zero`() {
        assertEquals(height, chartY(500L, 500L, 0L, height))
    }

    @Test
    fun `x positions span the full plot width`() {
        assertEquals(0f, chartX(0, 4, width))
        assertEquals(width, chartX(3, 4, width))
    }

    // ----------------------------------------------------- tooltip clamping

    @Test
    fun `a tooltip in the middle is centred on the point`() {
        assertEquals(150f - 40f, tooltipX(anchorX = 150f, tipWidth = 80, plotWidth = 300))
    }

    @Test
    fun `a tooltip at the left edge slides right instead of clipping`() {
        assertEquals(0f, tooltipX(anchorX = 0f, tipWidth = 80, plotWidth = 300))
        assertEquals(0f, tooltipX(anchorX = 10f, tipWidth = 80, plotWidth = 300))
    }

    @Test
    fun `a tooltip at the right edge slides left instead of clipping`() {
        assertEquals(220f, tooltipX(anchorX = 300f, tipWidth = 80, plotWidth = 300))
        assertEquals(220f, tooltipX(anchorX = 295f, tipWidth = 80, plotWidth = 300))
    }

    @Test
    fun `a tooltip wider than the plot is pinned rather than pushed off`() {
        assertEquals(0f, tooltipX(anchorX = 150f, tipWidth = 400, plotWidth = 300))
    }

    @Test
    fun `a tooltip sits above its point when there is room`() {
        assertEquals(
            100f - 12f - 44f,
            tooltipY(anchorY = 100f, tipHeight = 44, plotHeight = 150, gapPx = 12f),
        )
    }

    @Test
    fun `a tooltip flips below when the point is near the top`() {
        val y = tooltipY(anchorY = 10f, tipHeight = 44, plotHeight = 150, gapPx = 12f)
        assertEquals(22f, y)
        assertTrue("stays inside the plot", y >= 0f && y + 44 <= 150f)
    }

    @Test
    fun `a tooltip never leaves the plot vertically`() {
        listOf(0f, 1f, 75f, 149f, 150f).forEach { anchorY ->
            val y = tooltipY(anchorY = anchorY, tipHeight = 44, plotHeight = 150, gapPx = 12f)
            assertTrue("anchor $anchorY -> $y", y >= 0f && y + 44 <= 150f)
        }
    }
}
