package com.squid.orbit.feature.gym.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The geometry behind the progress chart, including the tap rule. */
class GymChartMathTest {

    private val width = 300f

    @Test
    fun `a single point sits in the middle`() {
        assertEquals(0f, chartStepX(width, 1))
        assertEquals(150f, chartX(0, width, 1))
    }

    @Test
    fun `points span the full width`() {
        assertEquals(0f, chartX(0, width, 4))
        assertEquals(width, chartX(3, width, 4))
    }

    @Test
    fun `a flat series is drawn down the middle rather than pinned to an edge`() {
        assertEquals(50f, chartY(value = 10f, min = 10f, max = 10f, height = 100f))
    }

    @Test
    fun `y is inverted because canvas y grows downward`() {
        assertEquals("the maximum is at the top", 0f, chartY(100f, 0f, 100f, 100f))
        assertEquals("the minimum is at the bottom", 100f, chartY(0f, 0f, 100f, 100f))
    }

    @Test
    fun `values outside the range are clamped rather than drawn off-plot`() {
        assertEquals(0f, chartY(500f, 0f, 100f, 100f))
        assertEquals(100f, chartY(-50f, 0f, 100f, 100f))
    }

    @Test
    fun `each point owns half a step either side of itself`() {
        // Four points, step 100. A tap at 49 is still the first point; at 51 the second.
        assertEquals(0, nearestChartIndex(49f, width, 4))
        assertEquals(1, nearestChartIndex(51f, width, 4))
    }

    @Test
    fun `the last point is reachable without hitting its exact pixel`() {
        assertEquals(3, nearestChartIndex(280f, width, 4))
        assertEquals(3, nearestChartIndex(400f, width, 4))
    }

    @Test
    fun `an empty series selects nothing`() {
        assertTrue(nearestChartIndex(10f, width, 0) < 0)
    }

    @Test
    fun `a zero-width plot does not divide by zero`() {
        assertEquals(0, nearestChartIndex(0f, 0f, 5))
    }
}
