package com.squid.orbit.feature.gym.data

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * The nutrition half of the Gym module.
 *
 * These tables live in `orbit-gym.db` alongside the training log rather than in a
 * fourth database: what you ate and what you lifted are the same subject, they are
 * read together on the same screens, and a nutrition schema change has no business
 * being a separate migration story.
 *
 * ## Why these values are `Double` when money is `Long` and weights are `Long`
 *
 * The Money module stores cents and the training log stores grams, both as
 * integers, because both are *ledgers* — a balance and a personal best have to be
 * exact, and floating point loses cents.
 *
 * Nutrition is not a ledger. Every figure here is a measured estimate of a
 * biological sample: a published protein value carries a real uncertainty of
 * several percent, and the same plate of nasi goreng varies more between two
 * stalls than any rounding could. Float precision is orders of magnitude below
 * the measurement error, and labels are written in decimals (4.3 g), so storing
 * decimals is both simpler and more honest than pretending to integer precision
 * that the underlying data does not have.
 *
 * ## Why macros are nullable
 *
 * Because sources are incomplete, and a missing protein value is information. A
 * source that gives energy and carbohydrate but not fat must not be turned into a
 * fat figure by this app — see `NutritionCalc`, which sums what is known and
 * counts what is not rather than treating null as zero.
 */

/** Which of the day's four sections a logged food belongs to. */
enum class MealType { BREAKFAST, LUNCH, DINNER, SNACK }

fun MealType.label(): String = when (this) {
    MealType.BREAKFAST -> "Breakfast"
    MealType.LUNCH -> "Lunch"
    MealType.DINNER -> "Dinner"
    MealType.SNACK -> "Snack"
}

/** The order the four sections appear in a day. */
val MealOrder: List<MealType> =
    listOf(MealType.BREAKFAST, MealType.LUNCH, MealType.DINNER, MealType.SNACK)

/**
 * What the stored nutrition numbers are *per*.
 *
 * This is the single most important field on a food. "250 kcal" is meaningless
 * until you know whether that is a hundred grams, a hundred millilitres or one
 * packet, and every scaling bug in a food tracker comes from losing that.
 */
enum class NutritionBasis {
    /** Values describe 100 g of the food. */
    PER_100G,

    /** Values describe 100 ml — drinks, where volume is what people measure. */
    PER_100ML,

    /** Values describe one serving, whose name is in [Food.servingLabel]. */
    PER_SERVING,
}

/**
 * How much a figure can be trusted, and where it came from.
 *
 * Kept separate from `isCustom` on purpose: a user's own carefully weighed recipe
 * may be far more accurate than a generic estimate, so "who made it" and "how
 * reliable is it" are two different questions.
 */
enum class FoodSourceType {
    /**
     * A composition value from a published food-composition source, recorded in
     * [Food.sourceName] and [Food.sourceReference].
     */
    REFERENCE,

    /**
     * A typical published figure for a prepared dish that genuinely varies by
     * recipe, vendor and portion. Shown in the UI as *Reference estimate*, and
     * never presented as if every plate were identical.
     */
    ESTIMATE,

    /** Created by the user, for the user. */
    CUSTOM,
}

/**
 * The units a quantity can be entered in.
 *
 * Deliberately includes the units Malaysian portions are actually spoken in — a
 * bowl of rice, a packet of nasi lemak, a piece of roti canai — because forcing
 * everything into grams makes a food diary something you have to weigh rather
 * than something you can use.
 *
 * [grams] is the conversion to mass where one exists. A `piece` has no universal
 * weight, so it is null: foods measured in pieces carry their own per-serving
 * nutrition instead, or declare [Food.servingSize].
 */
enum class PortionUnit(val label: String, val plural: String, val grams: Double?) {
    GRAM("g", "g", 1.0),
    MILLILITRE("ml", "ml", null),
    PIECE("piece", "pieces", null),
    SERVING("serving", "servings", null),
    BOWL("bowl", "bowls", null),
    PLATE("plate", "plates", null),
    CUP("cup", "cups", null),
    PACKET("packet", "packets", null),
    SLICE("slice", "slices", null),
    TABLESPOON("tbsp", "tbsp", null),
    TEASPOON("tsp", "tsp", null),
    ;

    companion object {
        fun find(raw: String): PortionUnit? =
            entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
                ?: entries.firstOrNull { it.label.equals(raw.trim(), ignoreCase = true) }

        fun of(raw: String): PortionUnit = find(raw) ?: GRAM
    }
}

/**
 * One food, in the catalogue.
 *
 * ## Built-in versus custom
 *
 * A built-in food is upserted from the bundled catalogue file by [externalId] and
 * is **not directly editable** — reference data that anyone can overwrite in place
 * stops being reference data. Wanting a different version is normal and common,
 * so the answer is *Duplicate as custom*, which produces an ordinary editable food
 * of the user's own.
 *
 * ## Searching in two languages
 *
 * [searchIndex] is a lower-cased concatenation of the name, the Malay name, the
 * brand and every alias, maintained by the repository on every write. It exists so
 * one indexed `LIKE` answers "nasi", "rice", "prata" and "Abang Din" without four
 * different queries. It is **derived** — never edited by hand, and rebuilt from
 * the other fields whenever the food is saved.
 */
@Immutable
@Entity(
    tableName = "foods",
    indices = [Index("searchIndex"), Index("externalId", unique = true), Index("isCustom")],
)
data class Food(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** e.g. `Nasi goreng` for a food named `Fried rice`. Blank when there is none. */
    val malayName: String = "",
    val brand: String = "",
    /** Other names people search by — `roti prata` for `Roti canai`. */
    val aliases: List<String> = emptyList(),
    /** Derived. See the class note; rebuilt by the repository on every write. */
    val searchIndex: String = "",

    val sourceType: FoodSourceType = FoodSourceType.CUSTOM,
    /** e.g. `Malaysian Food Composition Database`. Shown behind the info icon. */
    val sourceName: String = "",
    /** A citation, URL or table reference — whatever makes the figure checkable. */
    val sourceReference: String = "",
    /** When the source was published or retrieved. Free text, so `2015` is fine. */
    val sourceDate: String = "",

    val isCustom: Boolean = true,
    val favourite: Boolean = false,

    val basis: NutritionBasis = NutritionBasis.PER_100G,
    /** 100 for the per-100 bases; the number of units in one serving otherwise. */
    val basisQuantity: Double = 100.0,
    /** Stored as [PortionUnit.name]. */
    val basisUnit: String = PortionUnit.GRAM.name,
    /** What one serving is called: `packet`, `piece`, `bowl`. Per-serving foods. */
    val servingLabel: String = "",
    /**
     * How big one named serving is, **expressed in this food's own basis unit**.
     *
     * For a per-100 g rice that comes in 180 g bowls this is `180.0`; for a
     * per-100 ml teh tarik served in 200 ml cups it is `200.0`. Generalising it
     * to "basis units per serving" rather than "grams" is what lets drinks and
     * solids share one scaling rule instead of two.
     *
     * Null when nobody knows — and then the app does not offer bowls, because the
     * only way to answer would be to invent a weight.
     */
    val servingSize: Double? = null,

    /** Energy for one [basisQuantity] of [basisUnit]. Never null: no energy, no food. */
    val caloriesKcal: Double = 0.0,
    /** Null means *not known*, which is not the same as zero. */
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val fibreG: Double? = null,

    /**
     * Stable id from the bundled catalogue, and the key the importer upserts on.
     *
     * **Null** for user-created foods, not empty string: the unique index has to
     * allow many custom foods at once, and SQLite permits repeated NULLs in a
     * unique index while repeating `''` would collide on the second custom food.
     */
    val externalId: String? = null,
    /** Bumped in the catalogue file when a built-in figure is corrected. */
    val catalogueRevision: Int = 0,
    /**
     * Position in the curated **Common foods** list; 0 means "not listed there".
     *
     * Curated rather than computed, for now, because a brand-new install has no
     * usage history to rank by and an empty Common tab is the worst first screen
     * a food tracker can show. Lower sorts first. `Recent` and `Frequent` are
     * derived from the diary and take over naturally as the diary fills.
     */
    val commonRank: Int = 0,

    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val isBuiltIn: Boolean get() = !isCustom

    /** Prepared dishes whose figures genuinely vary. Surfaced in the UI as such. */
    val isEstimate: Boolean get() = sourceType == FoodSourceType.ESTIMATE

    /** `Nasi goreng` shown under `Fried rice`, or the brand, or nothing. */
    val subtitle: String
        get() = listOf(brand, malayName).firstOrNull { it.isNotBlank() }.orEmpty()

    /** True when every macro is present — lets the UI stop promising what it lacks. */
    val hasCompleteMacros: Boolean
        get() = proteinG != null && carbsG != null && fatG != null
}

/**
 * One food, eaten, on one day.
 *
 * ## The snapshot, and why it is the per-basis figures rather than the total
 *
 * Every nutrition value the food had at the moment it was logged is copied onto
 * this row. Editing that food next month — or deleting it outright — cannot
 * change what this row says, which is the whole point: a diary that silently
 * rewrites last month is not a diary.
 *
 * What is copied is the food's **per-basis** figures, not the already-multiplied
 * total. That difference matters. Correcting "1 bowl" to "1.5 bowls" then rescales
 * from the snapshot, so the entry stays internally consistent and still owes
 * nothing to the live catalogue. The multiplied totals are derived on read by
 * `NutritionCalc` — there is no stored total anywhere, and therefore no second
 * number that can drift from the first.
 *
 * ## The date is stored, not computed
 *
 * [epochDay] is the local calendar day the food was logged on, resolved once at
 * log time. Deriving it from [loggedAt] on read would move a meal to a different
 * day the moment the user changed time zone — a supper eaten at 11pm in Kuala
 * Lumpur must not become the next day's breakfast because they flew to London.
 */
@Immutable
@Entity(
    tableName = "food_logs",
    indices = [Index("epochDay"), Index("foodId"), Index("mealType")],
)
data class FoodLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Null once the food has been deleted from the catalogue. The rest remains. */
    val foodId: Long?,
    /** Snapshot: what this was called when it was eaten. */
    val foodName: String,
    val brandName: String = "",

    val mealType: MealType,
    /** Local calendar day, as `LocalDate.toEpochDay()`. Fixed at log time. */
    val epochDay: Long,
    /** Wall-clock instant, for ordering within a meal. */
    val loggedAt: Long = System.currentTimeMillis(),

    /** How much was eaten, in [quantityUnit]. */
    val quantity: Double,
    /** Stored as [PortionUnit.name]. */
    val quantityUnit: String,

    // ---- snapshot of the food's nutrition, per its own basis, at log time ----
    val basis: NutritionBasis,
    val basisQuantity: Double,
    val basisUnit: String,
    val servingLabel: String = "",
    val servingSize: Double? = null,
    val caloriesKcal: Double,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val fibreG: Double? = null,
    /** Snapshot of how trustworthy the figure was, so history stays self-describing. */
    val sourceType: FoodSourceType = FoodSourceType.CUSTOM,
)

/**
 * The user's own daily targets.
 *
 * One row, id [RowId]. Every field is nullable and every field is optional: a
 * target the user has not set is absent, not zero, and totals work perfectly well
 * with no targets at all.
 *
 * **Nothing in this app suggests what these should be.** They are numbers the user
 * enters because they already know what they want them to be; deciding them on
 * someone's behalf would be dietary advice, which this is not.
 */
@Immutable
@Entity(tableName = "nutrition_goals")
data class NutritionGoal(
    @PrimaryKey val id: Long = RowId,
    val caloriesKcal: Double? = null,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val fibreG: Double? = null,
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val hasAnyTarget: Boolean
        get() = caloriesKcal != null || proteinG != null || carbsG != null ||
            fatG != null || fibreG != null

    companion object {
        const val RowId = 1L
    }
}

/**
 * A reusable set of foods — "usual breakfast".
 *
 * The tables and the repository operations exist; the editing UI does not yet.
 * That split is deliberate and was the stated priority: templates are worth having
 * modelled now so they need no migration later, and not worth delaying food
 * logging for.
 */
@Immutable
@Entity(tableName = "meal_templates")
data class MealTemplate(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** The meal this is usually for, or null for any. */
    val mealType: MealType? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

/**
 * One line of a template.
 *
 * Holds a live [foodId] rather than a snapshot: a template is a *plan*, and
 * applying it should use today's figures. The snapshot is taken when the template
 * is applied and a [FoodLog] is written.
 */
@Immutable
@Entity(
    tableName = "meal_template_items",
    indices = [Index("templateId"), Index("foodId")],
)
data class MealTemplateItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val templateId: Long,
    val foodId: Long?,
    /** Snapshot of the name only, so a deleted food still reads in the template. */
    val foodName: String,
    val quantity: Double,
    val quantityUnit: String,
    val position: Int = 0,
)
