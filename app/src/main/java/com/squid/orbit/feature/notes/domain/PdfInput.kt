package com.squid.orbit.feature.notes.domain

import androidx.compose.runtime.Immutable
import kotlin.math.abs

/**
 * Who is allowed to draw, and what a two-finger tap means.
 *
 * ## Tool type, not pressure
 *
 * Whether a touch is a stylus or a finger is something Android reports.
 * `MotionEvent.getToolType` gives `TOOL_TYPE_STYLUS`, `TOOL_TYPE_ERASER`,
 * `TOOL_TYPE_FINGER` or `TOOL_TYPE_MOUSE`, and Compose surfaces the same thing
 * as `PointerType`. [PdfPointerKind] is that, named once so the rest of this
 * feature never touches an Android constant.
 *
 * Inferring it from pressure, which is the tempting shortcut, does not work: a
 * firm finger reports more pressure than a light stylus, many digitisers report
 * a constant 1.0 for touch, and the devices where it is least reliable are
 * exactly the cheap tablets where a stylus is most likely to be in use.
 * Pressure is used here for *one* thing — how wide a stylus stroke is — and
 * never to decide whether something may draw at all.
 *
 * ## What palm rejection honestly is
 *
 * With "Draw with finger" off, a finger or palm cannot make ink: ink needs a
 * stylus. That is a complete answer to resting a hand on the screen while
 * writing, and it is the strongest guarantee available from information every
 * Android device provides.
 *
 * It is not the same thing as hardware palm rejection. A device with a digitiser
 * that reports contact area, or one whose vendor ships a palm-detection service,
 * can suppress an accidental touch even while a finger is a legitimate drawing
 * tool. Android exposes none of that through a standard API, so Orbit does not
 * claim it. With "Draw with finger" **on**, a palm resting on the glass is a
 * finger as far as this code can tell, and it will draw — which is why the
 * setting exists and why its description says what it does.
 */

/** What is touching the screen, as Android reports it. */
enum class PdfPointerKind {
    Finger,
    Stylus,

    /** A stylus turned round, or one with its eraser button held. */
    Eraser,
    Mouse,

    /** Reported by the system as unknown. Treated as a finger. */
    Unknown,
    ;

    val isStylus: Boolean get() = this == Stylus || this == Eraser
}

/** Where a stylus is in its stroke — used for pressure and for buttons. */
@Immutable
data class PdfPointerSample(
    val position: PdfPoint,
    val kind: PdfPointerKind,
    /**
     * 0–1 where the device reports it, or null where it does not.
     *
     * Null rather than a default of 1, because "this device does not measure
     * pressure" and "the user is pressing as hard as they can" must not be the
     * same value — the first should give an even stroke and the second its
     * widest.
     */
    val pressure: Float? = null,
    val timeMillis: Long = 0L,
)

object PdfInput {

    /**
     * Whether this pointer may lay down ink.
     *
     * A stylus always may: that is what it is for, and a device with one is a
     * device where the finger is for scrolling. An eraser tip always may, since
     * erasing is a kind of marking even though it removes rather than adds.
     *
     * A finger may only when the user has said so. A mouse is treated as
     * deliberate — there is no other way to draw with one, and nobody rests a
     * mouse on the page by accident.
     *
     * Unknown is treated as a finger. Conservative in the direction that
     * matters: on a device that cannot say what is touching it, the setting the
     * user chose is respected rather than overridden by a guess.
     */
    fun canDraw(kind: PdfPointerKind, drawWithFinger: Boolean): Boolean = when (kind) {
        PdfPointerKind.Stylus, PdfPointerKind.Eraser, PdfPointerKind.Mouse -> true
        PdfPointerKind.Finger, PdfPointerKind.Unknown -> drawWithFinger
    }

    /**
     * Whether this pointer should pan and zoom instead.
     *
     * The exact complement of [canDraw] for a finger, which is the property that
     * makes the setting coherent: with it off every finger gesture navigates and
     * none of them mark; with it on a finger marks and navigation is what two
     * fingers are for. A stylus never navigates, so a stylus drag is always a
     * stroke even when a finger drag would have scrolled.
     */
    fun shouldNavigate(kind: PdfPointerKind, drawWithFinger: Boolean): Boolean =
        !canDraw(kind, drawWithFinger)

    /**
     * Stroke width for one sample, in page points.
     *
     * Pressure modulates between [MinPressureFactor] and 1 of the chosen width,
     * and only for a stylus that actually reported it. A finger stroke, or a
     * stylus on a device that reports nothing, draws at exactly the chosen
     * width — an even line, rather than one that varies with a number the device
     * made up.
     */
    fun strokeWidth(baseWidth: Float, sample: PdfPointerSample): Float {
        val pressure = sample.pressure
        if (!sample.kind.isStylus || pressure == null || !pressure.isFinite()) return baseWidth
        val factor = MinPressureFactor + (1f - MinPressureFactor) * pressure.coerceIn(0f, 1f)
        return baseWidth * factor
    }

    /** The lightest a pressure-sensitive stroke gets, as a fraction of its width. */
    const val MinPressureFactor = 0.45f
}

/**
 * Two fingers tapped briefly: undo.
 *
 * ## Why this needs a state machine rather than a gesture callback
 *
 * Because the thing it must never be confused with — a pinch — starts
 * identically. Two pointers go down; what separates a tap from a zoom is only
 * what happens next, and by the time a pinch is obvious a naive detector has
 * already fired an undo and taken back the user's last stroke.
 *
 * So the decision is made on release, against four conditions, all of which have
 * to hold:
 *
 * - exactly two pointers were down together, and never a third;
 * - the whole gesture took less than [MaxDurationMillis];
 * - neither pointer moved more than [MaxMovementPx];
 * - the distance between them changed by less than [MaxSpreadFraction].
 *
 * The last is the one that matters. A pinch is defined by the gap between the
 * fingers changing, so measuring that directly rules out a pinch that happened
 * to be quick and to move each finger only a little — which is precisely what a
 * small, fast zoom is, and precisely the gesture a movement-only test lets
 * through.
 *
 * Pure, and fed with positions and timestamps, so all four conditions are
 * testable without a touchscreen.
 */
@Immutable
data class PdfTwoFingerTap(
    val firstDownAtMillis: Long = 0L,
    val pointers: Map<Long, Track> = emptyMap(),
    /** Pointer count has reached two. */
    val sawTwo: Boolean = false,
    /** Something disqualified this gesture; it cannot recover until all pointers lift. */
    val disqualified: Boolean = false,
    /** Distance between the two pointers when the second went down. */
    val initialSpread: Float = 0f,
) {
    /** One pointer's travel. */
    @Immutable
    data class Track(
        val start: PdfPoint,
        val current: PdfPoint,
        val maxTravel: Float = 0f,
    )

    val activeCount: Int get() = pointers.size

    fun down(id: Long, at: PdfPoint, nowMillis: Long): PdfTwoFingerTap {
        val next = pointers + (id to Track(start = at, current = at))
        // A third finger is not this gesture.
        val tooMany = next.size > 2
        val spread = if (next.size == 2) {
            val two = next.values.toList()
            two[0].current.distanceTo(two[1].current)
        } else {
            initialSpread
        }
        return copy(
            firstDownAtMillis = if (pointers.isEmpty()) nowMillis else firstDownAtMillis,
            pointers = next,
            sawTwo = sawTwo || next.size == 2,
            disqualified = disqualified || tooMany,
            initialSpread = spread,
        )
    }

    fun move(id: Long, to: PdfPoint): PdfTwoFingerTap {
        val track = pointers[id] ?: return this
        val travel = maxOf(track.maxTravel, track.start.distanceTo(to))
        val next = pointers + (id to track.copy(current = to, maxTravel = travel))

        val spreadChanged = if (next.size == 2 && initialSpread > 1f) {
            val two = next.values.toList()
            val now = two[0].current.distanceTo(two[1].current)
            abs(now - initialSpread) / initialSpread > MaxSpreadFraction
        } else {
            false
        }

        return copy(
            pointers = next,
            disqualified = disqualified || travel > MaxMovementPx || spreadChanged,
        )
    }

    /**
     * One pointer lifted. True in the second slot means an undo has been earned.
     *
     * Reported on the lift of the *last* pointer, so a gesture is judged whole.
     */
    fun up(id: Long, nowMillis: Long): Pair<PdfTwoFingerTap, Boolean> {
        val next = pointers - id
        if (next.isNotEmpty()) return copy(pointers = next) to false

        /*
         * Movement is not re-checked here, and that is deliberate rather than an
         * omission: it was checked on every `move`, and [disqualified] carries
         * the verdict.
         *
         * Asking the tracks at this point would be wrong, which is worth
         * recording. By the time the last pointer lifts, the first one's track
         * has already been dropped by its own `up` — so a gesture where one
         * finger slid across the screen and the other stayed put would look
         * perfectly still, and undo something the user was trying to scroll.
         * State that survives the pointer is the only state safe to judge on.
         */
        val quick = nowMillis - firstDownAtMillis <= MaxDurationMillis
        val earned = sawTwo && !disqualified && quick

        // All fingers up: the next gesture starts from nothing.
        return PdfTwoFingerTap() to earned
    }

    /** Dropped, without judging it — used when the workspace loses the pointers. */
    fun cancelled(): PdfTwoFingerTap = PdfTwoFingerTap()

    companion object {
        /** A tap, not a hold. */
        const val MaxDurationMillis = 260L

        /**
         * How far a finger may travel and still be a tap, in pixels.
         *
         * Pixels rather than page points: this is about a hand holding still,
         * which is a property of the hand and the screen, not of the document.
         */
        const val MaxMovementPx = 22f

        /**
         * How much the gap between the fingers may change, as a fraction.
         *
         * The anti-pinch condition. 8 % of a typical two-finger span is a few
         * pixels — within hand tremor, and well under the smallest zoom anybody
         * performs deliberately.
         */
        const val MaxSpreadFraction = 0.08f
    }
}

/**
 * A button on a stylus, and what it does.
 *
 * ## Standard events only
 *
 * Android reports stylus buttons as `BUTTON_STYLUS_PRIMARY` and
 * `BUTTON_STYLUS_SECONDARY` in a motion event's button state, and reports a
 * flipped-round eraser tip as `TOOL_TYPE_ERASER`. Those are what this maps, and
 * they work on any device that implements them — which is every device with a
 * button on its pen.
 *
 * What is deliberately *not* here is any vendor SDK. Samsung's S Pen has air
 * actions, a remote shutter, gesture recognition and a BLE link, none of which
 * Android exposes and all of which would mean a dependency on one manufacturer's
 * library inside a Notes feature. Orbit does not take that dependency: see the
 * report for what it would buy and cost. A device whose extra buttons are not
 * surfaced as standard events simply has fewer shortcuts, and nothing is
 * advertised that the device cannot do.
 */
enum class PdfStylusButton { Primary, Secondary }

/** What a stylus button is wired to. */
enum class PdfStylusAction(val label: String) {
    None("Nothing"),
    Eraser("Eraser while held"),
    Undo("Undo"),
    TogglePenHighlighter("Switch pen / highlighter"),
    ;

    /** Whether the action lasts only while the button is down. */
    val isHeld: Boolean get() = this == Eraser
}

/**
 * Which action each button runs.
 *
 * The defaults are what the buttons do on a pen in another app, so a stylus that
 * already erases somewhere else erases here without the user finding a setting.
 */
@Immutable
data class PdfStylusShortcuts(
    val primary: PdfStylusAction = PdfStylusAction.Eraser,
    val secondary: PdfStylusAction = PdfStylusAction.Undo,
) {
    fun actionFor(button: PdfStylusButton): PdfStylusAction = when (button) {
        PdfStylusButton.Primary -> primary
        PdfStylusButton.Secondary -> secondary
    }

    fun with(button: PdfStylusButton, action: PdfStylusAction): PdfStylusShortcuts = when (button) {
        PdfStylusButton.Primary -> copy(primary = action)
        PdfStylusButton.Secondary -> copy(secondary = action)
    }
}

/**
 * Which barrel buttons are down, so that only *changes* are acted on.
 *
 * ## Why this is not just two booleans in the gesture tracker
 *
 * Android delivers button state on every pointer event, not as press and
 * release events of its own. Read naively, a stylus held down with its button
 * pressed reports "button down" on every one of the sixty-odd events a second
 * it generates — which for a mapped Undo would undo the document away. The
 * decision that matters is therefore the *edge*: down-since-last-time, or
 * up-since-last-time, and nothing when neither.
 *
 * That is a small state machine, and small state machines belong where they can
 * be tested. The tracker is a Compose file and no test in this project can
 * compile one, so it keeps the reading of Android's flags and this keeps the
 * judgement about them.
 *
 * ## The stylus condition
 *
 * [stylusPresent] is part of the input rather than assumed, because Android
 * reports a stylus's barrel buttons through the same bits a mouse uses for
 * right- and middle-click, deliberately, so that a stylus button works in apps
 * that know nothing about styluses. Without the tool-type test a connected
 * mouse would switch tools; with it, a device that reports no button state at
 * all simply never produces an edge.
 */
@Immutable
data class PdfButtonState(
    val primaryDown: Boolean = false,
    val secondaryDown: Boolean = false,
) {
    /**
     * The next state, and the transitions to act on.
     *
     * [primaryPressed] and [secondaryPressed] are the two compatibility bits as
     * the platform reports them; both are ignored unless [stylusPresent].
     */
    fun next(
        stylusPresent: Boolean,
        primaryPressed: Boolean,
        secondaryPressed: Boolean,
    ): Pair<PdfButtonState, List<PdfButtonEdge>> {
        val primary = stylusPresent && primaryPressed
        val secondary = stylusPresent && secondaryPressed

        val edges = buildList {
            if (primary != primaryDown) add(PdfButtonEdge(PdfStylusButton.Primary, primary))
            if (secondary != secondaryDown) {
                add(PdfButtonEdge(PdfStylusButton.Secondary, secondary))
            }
        }
        return PdfButtonState(primary, secondary) to edges
    }
}

/** One button changing state: down when [pressed], up otherwise. */
@Immutable
data class PdfButtonEdge(val button: PdfStylusButton, val pressed: Boolean)
