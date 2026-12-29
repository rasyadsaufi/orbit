package com.squid.orbit.feature.gym.domain

import com.squid.orbit.feature.gym.data.GymSettings
import com.squid.orbit.feature.gym.data.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BMI: the arithmetic, the bands, and the cases where there is no answer.
 *
 * The most important assertions here are the negative ones. A missing height must
 * produce *no BMI*, not a BMI of zero — a screen cannot accidentally render
 * `BMI 0` if there is no zero in the model to render.
 */
class BodyMetricsTest {

    private val tolerance = 0.01

    @Test
    fun `bodyweight drafts reject invalid numbers and preserve canonical conversion`() {
        listOf("", ".", "-70", "0", "Infinity", "NaN", "1e300").forEach {
            assertNull(parseBodyweightInput(it, WeightUnit.KG))
        }
        assertEquals(72_500L, parseBodyweightInput("72,5", WeightUnit.KG))
        assertEquals(unitToGrams(160.0, WeightUnit.LB), parseBodyweightInput("160", WeightUnit.LB))
    }

    @Test
    fun `seventy kilos at one seventy-five is twenty-two point eight six`() {
        val bmi = bmiOf(bodyweightGrams = 70_000L, heightCm = 175)
        assertNotNull(bmi)
        assertEquals(22.86, bmi!!, tolerance)
    }

    @Test
    fun `the worked example from the spec`() {
        val bmi = bmiOf(bodyweightGrams = 72_500L, heightCm = 175)!!
        assertEquals(23.7, bmi, 0.05)
        assertEquals("23.7", formatBmi(bmi))
    }

    @Test
    fun `a missing height gives no BMI`() {
        assertNull(bmiOf(bodyweightGrams = 70_000L, heightCm = 0))
    }

    @Test
    fun `a missing weight gives no BMI`() {
        assertNull(bmiOf(bodyweightGrams = 0L, heightCm = 175))
    }

    @Test
    fun `a negative weight gives no BMI`() {
        assertNull(bmiOf(bodyweightGrams = -1_000L, heightCm = 175))
    }

    @Test
    fun `a negative or absurd height gives no BMI`() {
        assertNull(bmiOf(bodyweightGrams = 70_000L, heightCm = -175))
        // Three metres is not a person; it is a millimetre figure typed by mistake.
        assertNull(bmiOf(bodyweightGrams = 70_000L, heightCm = 1_750))
    }

    @Test
    fun `nothing recorded yields no BMI and a prompt, never a zero`() {
        val metrics = bodyMetricsOf(GymSettings())
        assertNull(metrics.bmi)
        assertNull(metrics.band)
        assertFalse(metrics.isComplete)
        assertEquals("Add your weight and height to calculate BMI", metrics.missingLabel)
    }

    @Test
    fun `the prompt names what is actually missing`() {
        val noHeight = bodyMetricsOf(GymSettings(bodyweightGrams = 70_000L))
        assertEquals("Add your height to calculate BMI", noHeight.missingLabel)

        val noWeight = bodyMetricsOf(GymSettings(heightCm = 175))
        assertEquals("Add your weight to calculate BMI", noWeight.missingLabel)
    }

    @Test
    fun `a complete profile has no prompt`() {
        val metrics = bodyMetricsOf(GymSettings(bodyweightGrams = 70_000L, heightCm = 175))
        assertTrue(metrics.isComplete)
        assertNull(metrics.missingLabel)
    }

    // ------------------------------------------------------ unit independence

    @Test
    fun `switching the display unit does not change the BMI`() {
        val kg = GymSettings(unit = WeightUnit.KG, bodyweightGrams = 70_000L, heightCm = 175)
        val lb = kg.copy(unit = WeightUnit.LB)
        // Same stored grams, so the same ratio — the unit is display only.
        assertEquals(bodyMetricsOf(kg).bmi!!, bodyMetricsOf(lb).bmi!!, 0.0)
    }

    @Test
    fun `a weight typed in pounds produces the same BMI as its metric equal`() {
        // 154.324 lb is 70 kg.
        val fromPounds = parseWeightInput("154.3235", WeightUnit.LB)!!
        assertEquals(22.86, bmiOf(fromPounds, 175)!!, tolerance)
    }

    @Test
    fun `height never depends on the weight unit`() {
        val lbUser = GymSettings(unit = WeightUnit.LB, bodyweightGrams = 70_000L, heightCm = 175)
        assertEquals(175, lbUser.heightCm)
        assertEquals("175 cm", formatHeight(lbUser.heightCm))
    }

    // ---------------------------------------------------------- the bands

    @Test
    fun `the thresholds are the standard adult ones`() {
        assertEquals(BmiBand.UNDERWEIGHT, bandFor(18.49))
        assertEquals(BmiBand.HEALTHY, bandFor(18.5))
        assertEquals(BmiBand.HEALTHY, bandFor(24.99))
        assertEquals(BmiBand.OVERWEIGHT, bandFor(25.0))
        assertEquals(BmiBand.OVERWEIGHT, bandFor(29.99))
        assertEquals(BmiBand.OBESITY, bandFor(30.0))
        assertEquals(BmiBand.OBESITY, bandFor(45.0))
    }

    @Test
    fun `a healthy figure is banded as healthy`() {
        val metrics = bodyMetricsOf(GymSettings(bodyweightGrams = 70_000L, heightCm = 175))
        assertEquals(BmiBand.HEALTHY, metrics.band)
        assertEquals("Healthy range", metrics.band!!.label())
    }

    @Test
    fun `the labels name a range, not a person`() {
        assertEquals("Underweight", BmiBand.UNDERWEIGHT.label())
        assertEquals("Healthy range", BmiBand.HEALTHY.label())
        assertEquals("Overweight", BmiBand.OVERWEIGHT.label())
        assertEquals("Obesity range", BmiBand.OBESITY.label())
        BmiBand.entries.forEach { band ->
            assertFalse(band.label().contains("Extremely"))
            assertFalse(band.label() == band.label().uppercase())
        }
    }

    @Test
    fun `the bands tile the gauge with no gap and no overlap`() {
        val ordered = BmiBand.entries.map { it.range() }
        assertEquals(BmiGaugeMin, ordered.first().start, 0.0)
        assertEquals(BmiGaugeMax, ordered.last().endInclusive, 0.0)
        ordered.zipWithNext { a, b ->
            assertEquals(a.endInclusive, b.start, 0.0)
        }
    }

    // ---------------------------------------------------------- the gauge

    @Test
    fun `the needle position is clamped to the arc`() {
        assertEquals(0f, bmiGaugeFraction(5.0), 0.0001f)
        assertEquals(1f, bmiGaugeFraction(80.0), 0.0001f)
        assertEquals(0.5f, bmiGaugeFraction((BmiGaugeMin + BmiGaugeMax) / 2), 0.0001f)
    }

    @Test
    fun `the needle moves monotonically with the figure`() {
        val low = bmiGaugeFraction(18.0)
        val middle = bmiGaugeFraction(23.0)
        val high = bmiGaugeFraction(32.0)
        assertTrue(low < middle)
        assertTrue(middle < high)
    }

    // -------------------------------------------------------------- input

    @Test
    fun `a height field accepts centimetres and rejects nonsense`() {
        assertEquals(175, parseHeightInput("175"))
        assertEquals(175, parseHeightInput(" 175 "))
        assertEquals(176, parseHeightInput("175.6"))
        assertEquals(175, parseHeightInput("175,4"))
        assertNull(parseHeightInput(""))
        assertNull(parseHeightInput("   "))
        assertNull(parseHeightInput("tall"))
        assertNull(parseHeightInput("0"))
        assertNull(parseHeightInput("-175"))
    }

    @Test
    fun `a blank height field is not a height of zero`() {
        assertNull(parseHeightInput(""))
        assertEquals("", heightFieldText(0))
        assertEquals("175", heightFieldText(175))
    }

    @Test
    fun `an unrecorded height reads as a dash, not as zero`() {
        assertEquals("—", formatHeight(0))
    }

    @Test
    fun `usable ranges are generous about what a body can be`() {
        assertTrue(isUsableHeightCm(120))
        assertTrue(isUsableHeightCm(210))
        assertTrue(isUsableBodyweightGrams(35_000L))
        assertTrue(isUsableBodyweightGrams(200_000L))
        assertFalse(isUsableHeightCm(0))
        assertFalse(isUsableBodyweightGrams(0L))
    }
}
