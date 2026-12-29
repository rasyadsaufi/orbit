package com.squid.orbit.feature.gym.domain

import androidx.compose.runtime.Immutable
import com.squid.orbit.feature.gym.data.GymSettings
import com.squid.orbit.feature.gym.data.WeightUnit
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The body profile: a weight, a height, and the one number derived from them.
 *
 * ## One calculation, one place
 *
 * `BMI = kg / m²`, computed here and nowhere else. The gauge, the figure beside
 * it and the classification underneath all read the same [BodyMetrics], so the
 * needle cannot point at one range while the caption names another.
 *
 * ## Storage
 *
 * Bodyweight is grams, like every other weight in the module — [GymSettings.unit]
 * decides how it is *read*, never what is stored, so switching kg → lb leaves BMI
 * identical to the last decimal. Height is centimetres and is deliberately not
 * governed by that setting: it is a body measurement, not a bar weight, and in
 * Malaysia it is metric regardless.
 *
 * ## What this is not
 *
 * BMI is a population screening ratio. It knows nothing about muscle, frame or
 * distribution, and this file deliberately offers no advice, no target, and no
 * "ideal weight" — only the number and the band it falls in. The finer obesity
 * classes exist in [BmiBand] because the thresholds are standard, but the UI
 * shows one restrained label.
 */

/** The standard adult bands. Boundaries are lower-inclusive. */
enum class BmiBand { UNDERWEIGHT, HEALTHY, OVERWEIGHT, OBESITY }

const val BmiUnderweightCeiling = 18.5
const val BmiHealthyCeiling = 25.0
const val BmiOverweightCeiling = 30.0

/** The span the gauge draws. Below 12 and above 40 nothing useful changes visually. */
const val BmiGaugeMin = 12.0
const val BmiGaugeMax = 40.0

/**
 * A body profile that may be incomplete.
 *
 * [bmi] is null whenever it cannot be computed honestly — no weight, no height,
 * or a value that is not a real measurement. Null rather than zero, so a screen
 * physically cannot render `BMI 0`: there is no zero to render.
 */
@Immutable
data class BodyMetrics(
    val bodyweightGrams: Long,
    val heightCm: Int,
    val bmi: Double?,
) {
    val hasWeight: Boolean get() = bodyweightGrams > 0L
    val hasHeight: Boolean get() = heightCm > 0
    val isComplete: Boolean get() = bmi != null

    /** The band, or null when there is no BMI to band. */
    val band: BmiBand? get() = bmi?.let { bandFor(it) }

    /** What is missing, for the prompt on an empty gauge. */
    val missingLabel: String?
        get() = when {
            isComplete -> null
            !hasWeight && !hasHeight -> "Add your weight and height to calculate BMI"
            !hasWeight -> "Add your weight to calculate BMI"
            !hasHeight -> "Add your height to calculate BMI"
            else -> "Add your weight and height to calculate BMI"
        }
}

/**
 * Whether a stored measurement is usable.
 *
 * Deliberately generous. The only things rejected are values that cannot describe
 * a person at all — a non-positive weight, a non-positive height, and heights
 * beyond three metres, which is not a person but a typo of a millimetre figure.
 * There is no lower bound on weight and no opinion about what is plausible:
 * narrowing this would mean the app refusing somebody's real body, which is a far
 * worse failure than accepting an odd number.
 */
fun isUsableHeightCm(heightCm: Int): Boolean = heightCm in 1..300

fun isUsableBodyweightGrams(grams: Long): Boolean = grams > 0L

/**
 * `BMI = kg / m²`, or null when either measurement is missing or unusable.
 *
 * Never returns zero for missing data — see [BodyMetrics].
 */
fun bmiOf(bodyweightGrams: Long, heightCm: Int): Double? {
    if (!isUsableBodyweightGrams(bodyweightGrams)) return null
    if (!isUsableHeightCm(heightCm)) return null
    val kg = bodyweightGrams.toDouble() / GramsPerKg
    val metres = heightCm.toDouble() / 100.0
    val value = kg / (metres * metres)
    if (value.isNaN() || value.isInfinite() || value <= 0.0) return null
    return value
}

fun bodyMetricsOf(settings: GymSettings): BodyMetrics = BodyMetrics(
    bodyweightGrams = settings.bodyweightGrams,
    heightCm = settings.heightCm,
    bmi = bmiOf(settings.bodyweightGrams, settings.heightCm),
)

fun bandFor(bmi: Double): BmiBand = when {
    bmi < BmiUnderweightCeiling -> BmiBand.UNDERWEIGHT
    bmi < BmiHealthyCeiling -> BmiBand.HEALTHY
    bmi < BmiOverweightCeiling -> BmiBand.OVERWEIGHT
    else -> BmiBand.OBESITY
}

/**
 * The label under the number.
 *
 * "Healthy range" rather than "Normal", and "Obesity" rather than "Obese" or
 * anything louder: the first names a range, which is what BMI describes, while
 * the second would name the person.
 */
fun BmiBand.label(): String = when (this) {
    BmiBand.UNDERWEIGHT -> "Underweight"
    BmiBand.HEALTHY -> "Healthy range"
    BmiBand.OVERWEIGHT -> "Overweight"
    BmiBand.OBESITY -> "Obesity range"
}

/** The band's span, for drawing the arc. The last one is clipped to the gauge. */
fun BmiBand.range(): ClosedFloatingPointRange<Double> = when (this) {
    BmiBand.UNDERWEIGHT -> BmiGaugeMin..BmiUnderweightCeiling
    BmiBand.HEALTHY -> BmiUnderweightCeiling..BmiHealthyCeiling
    BmiBand.OVERWEIGHT -> BmiHealthyCeiling..BmiOverweightCeiling
    BmiBand.OBESITY -> BmiOverweightCeiling..BmiGaugeMax
}

/** Where a BMI sits along the gauge, 0f at [BmiGaugeMin] and 1f at [BmiGaugeMax]. */
fun bmiGaugeFraction(bmi: Double): Float =
    (((bmi - BmiGaugeMin) / (BmiGaugeMax - BmiGaugeMin)).toFloat()).coerceIn(0f, 1f)

/** `23.7` — one decimal, which is all the precision the inputs support. */
fun formatBmi(bmi: Double): String = String.format(Locale.US, "%.1f", bmi)

/** `175 cm`, or an em dash when nothing is recorded. */
fun formatHeight(heightCm: Int): String = if (heightCm <= 0) "—" else "$heightCm cm"

/** What a height field should be pre-filled with: bare, no unit, blank for unset. */
fun heightFieldText(heightCm: Int): String = if (heightCm <= 0) "" else heightCm.toString()

/**
 * Parses a typed height in centimetres.
 *
 * Returns null for anything that is not a usable measurement — and for a blank
 * field, which means "nothing entered", not "zero". The caller decides what an
 * empty field means; here it means the profile stays incomplete.
 */
fun parseHeightInput(text: String): Int? {
    val cleaned = text.trim().replace(',', '.')
    if (cleaned.isEmpty()) return null
    val value = cleaned.toDoubleOrNull() ?: return null
    if (value.isNaN() || value.isInfinite() || value <= 0.0) return null
    val cm = value.roundToInt()
    return if (isUsableHeightCm(cm)) cm else null
}

fun parseBodyweightInput(text: String, unit: WeightUnit): Long? =
    parseWeightInput(text, unit)?.takeIf { isUsableBodyweightGrams(it) && it < Long.MAX_VALUE }
