package com.squid.orbit.core.profile

/**
 * The name the Home screen greets you by.
 *
 * One string, and still worth its own file, because every rule about it is a
 * rule about what a person is allowed to call themselves — and those are the
 * rules that get quietly wrong. Somebody types a trailing space and the
 * greeting reads "Hi, Taylor ". Somebody clears the field entirely and the app
 * says "Hi, ". Somebody pastes a newline out of a note and the heading grows a
 * second line. None of that should need a screenshot to find out about.
 *
 * ## Why it is not stored in a module database
 *
 * A display name belongs to the person, not to Money, Gym or Notes, so it has
 * no natural home in any of them. It lives on the backup settings row — the
 * only app-level settings Orbit has — and travels in the backup manifest, so a
 * restore onto a new phone still knows who you are.
 *
 * It sits in `core` rather than in the backup feature because Home needs it
 * too, and a feature reaching into another feature is the one structural rule
 * this project does keep.
 */
object DisplayName {

    /** What Orbit calls you until you say otherwise. */
    const val Default = "Owner"

    /**
     * Long enough for a full name, short enough that the Home heading stays a
     * heading. Display type at that size runs out of room well before this.
     */
    const val MaxLength = 32

    /**
     * Cleans up what was typed, without arguing with it.
     *
     * Outer whitespace goes, runs of inner whitespace collapse to one space,
     * and anything that would break a single-line heading — newlines, tabs,
     * control characters — is treated as whitespace rather than rejected. That
     * last part matters for pasting: text copied out of a note arrives with a
     * newline on the end more often than not, and refusing it would be
     * punishing somebody for how their keyboard works.
     */
    fun sanitise(raw: String): String = raw
        .map { if (it.isWhitespace() || it.isISOControl()) ' ' else it }
        .joinToString("")
        .trim()
        .replace(Regex(" {2,}"), " ")
        .take(MaxLength)

    /**
     * What to actually greet somebody with.
     *
     * An empty name is not an error and never blocks saving — it just means
     * "no preference", which is what [Default] is for. A greeting is the wrong
     * place to hold a line.
     */
    fun resolve(stored: String?): String = sanitise(stored.orEmpty()).ifEmpty { Default }

    /** `Hi, Taylor`. The whole greeting, so one place decides its shape. */
    fun greeting(stored: String?): String = "Hi, ${resolve(stored)}"

    /**
     * Whether a typed value is worth storing.
     *
     * False for anything that sanitises away to nothing — saving that would
     * write an empty string over a perfectly good name because somebody
     * fat-fingered the clear button.
     */
    fun isStorable(raw: String): Boolean = sanitise(raw).isNotEmpty()
}
