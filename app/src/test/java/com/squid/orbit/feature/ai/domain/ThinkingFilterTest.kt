package com.squid.orbit.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The filter's whole job is to be correct when tags arrive in pieces, so most
 * of these feed it one character at a time — which is the worst case and also
 * roughly what a tokeniser actually does with `<`, `/`, `think`, `>`.
 */
class ThinkingFilterTest {

    /** Feeds [tokens] in order and returns everything that was visible. */
    private fun run(vararg tokens: String): String {
        val filter = ThinkingFilter()
        val out = StringBuilder()
        for (t in tokens) out.append(filter.accept(t))
        out.append(filter.flush())
        return out.toString()
    }

    /** Feeds the whole string one character at a time. */
    private fun runByChar(text: String): String =
        run(*text.map { it.toString() }.toTypedArray())

    // -------------------------------------------------------- the easy cases

    @Test
    fun `ordinary text passes straight through`() {
        assertEquals("hello there", run("hello ", "there"))
    }

    @Test
    fun `an empty think block disappears`() {
        assertEquals(
            "{\"action\":\"none\"}",
            run("<think>", "\n\n", "</think>", "{\"action\":\"none\"}"),
        )
    }

    @Test
    fun `a full think block disappears`() {
        val visible = run(
            "<think>",
            "The user said makan, which means food. ",
            "So this is an expense.",
            "</think>",
            "{\"action\":\"add_expense\"}",
        )
        assertEquals("{\"action\":\"add_expense\"}", visible)
    }

    // ------------------------------------------------- tags split by tokens

    @Test
    fun `an opening tag split across tokens is still removed`() {
        assertEquals("answer", run("<", "th", "ink", ">", "hidden", "</think>", "answer"))
    }

    @Test
    fun `a closing tag split across tokens is still removed`() {
        assertEquals("answer", run("<think>", "hidden", "<", "/th", "ink", ">", "answer"))
    }

    @Test
    fun `character by character is the same as all at once`() {
        val text = "<think>reasoning here</think>the answer"
        assertEquals("the answer", runByChar(text))
        assertEquals("the answer", run(text))
    }

    @Test
    fun `a tag glued to the first word of the answer is handled`() {
        assertEquals("Hello", run("<think>x</think>Hello"))
    }

    // ------------------------------------------- held-back text is released

    @Test
    fun `a lone angle bracket is eventually shown`() {
        // It could have been the start of <think>. It was not.
        assertEquals("a < b", run("a ", "<", " b"))
    }

    @Test
    fun `a partial tag at the very end is flushed rather than lost`() {
        assertEquals("done<", run("done", "<"))
    }

    @Test
    fun `text that merely looks like the start of a tag survives`() {
        assertEquals("<thing>", run("<thin", "g>"))
        assertEquals("<thi", run("<thi"))
    }

    @Test
    fun `nothing is held back once the tail cannot be a tag`() {
        val filter = ThinkingFilter()
        assertEquals("plain text ", filter.accept("plain text "))
    }

    // ------------------------------------------------------------ the state

    @Test
    fun `it knows when the model is mid-thought`() {
        val filter = ThinkingFilter()
        assertFalse(filter.isThinking)
        filter.accept("<think>")
        assertTrue(filter.isThinking)
        filter.accept("mulling")
        assertTrue(filter.isThinking)
        filter.accept("</think>")
        assertFalse(filter.isThinking)
    }

    @Test
    fun `it counts what it swallowed`() {
        val filter = ThinkingFilter()
        filter.accept("<think>")
        filter.accept("123456789")
        filter.accept("</think>")
        filter.accept("visible")
        assertEquals(9, filter.suppressedChars)
    }

    @Test
    fun `nothing suppressed means nothing to report`() {
        val filter = ThinkingFilter()
        filter.accept("just an answer")
        filter.flush()
        assertEquals(0, filter.suppressedChars)
    }

    // ------------------------------------------------------- the ugly cases

    @Test
    fun `an unterminated think block never leaks`() {
        // The model started reasoning and the token budget ran out. Its
        // half-finished deliberation is not the answer and must not be shown as
        // one.
        assertEquals("", run("<think>", "I should probably start by"))
    }

    @Test
    fun `two think blocks both disappear`() {
        assertEquals(
            "a b",
            run("<think>one</think>", "a ", "<think>two</think>", "b"),
        )
    }

    @Test
    fun `braces inside the reasoning never reach the screen`() {
        val visible = run("<think>maybe {\"action\":\"add_income\"}?</think>{\"action\":\"add_expense\"}")
        assertEquals("{\"action\":\"add_expense\"}", visible)
    }

    @Test
    fun `flushing twice does not repeat anything`() {
        val filter = ThinkingFilter()
        // "tail" is released immediately; the "<" is held back in case it turns
        // out to be the start of a tag.
        assertEquals("tail", filter.accept("tail<"))
        assertEquals("<", filter.flush())
        assertEquals("", filter.flush())
    }

    @Test
    fun `an empty token changes nothing`() {
        val filter = ThinkingFilter()
        assertEquals("", filter.accept(""))
        assertEquals("abc", filter.accept("abc"))
    }
}
