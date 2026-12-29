package com.squid.orbit.feature.notes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Finding addresses in a note.
 *
 * The bias is deliberate: miss a borderline case rather than underline something
 * that is not a link. A false positive is text that changes colour and does
 * something surprising when touched; a false negative is text the user copies
 * instead, which is merely mildly annoying.
 */
class LinkSpansTest {

    @Test
    fun `an https address is found`() {
        val link = findLinks("see https://example.com/docs for the spec").single()
        assertEquals("https://example.com/docs", link.text)
        assertEquals("https://example.com/docs", link.url)
    }

    @Test
    fun `a bare www address gets a scheme for the browser`() {
        val link = findLinks("try www.example.com today").single()
        assertEquals("www.example.com", link.text)
        assertEquals("https://www.example.com", link.url)
    }

    @Test
    fun `the span points at the right characters`() {
        val body = "go to https://example.com now"
        val link = findLinks(body).single()
        assertEquals(link.text, body.substring(link.start, link.endExclusive))
    }

    @Test
    fun `a trailing full stop is not part of the address`() {
        val link = findLinks("read https://example.com/page.").single()
        assertEquals("https://example.com/page", link.text)
    }

    @Test
    fun `a bracketed address leaves the bracket behind`() {
        val link = findLinks("(see https://example.com/a)").single()
        assertEquals("https://example.com/a", link.text)
    }

    @Test
    fun `several addresses in one note are all found, in order`() {
        val links = findLinks("https://one.example.com and https://two.example.com")
        assertEquals(2, links.size)
        assertTrue(links[0].start < links[1].start)
    }

    @Test
    fun `ordinary writing is left alone`() {
        assertTrue(findLinks("see note 3.2 and section 4.1").isEmpty())
        assertTrue(findLinks("costs about 12.50 per month").isEmpty())
        assertFalse(hasLinks("nothing to see here"))
    }

    @Test
    fun `a bare domain without a scheme is not treated as a link`() {
        // "example.com" alone is ambiguous with ordinary punctuation, so it is
        // deliberately not matched.
        assertTrue(findLinks("email me at example.com").isEmpty())
    }

    @Test
    fun `case in the scheme does not matter`() {
        assertEquals(1, findLinks("HTTPS://EXAMPLE.COM/x").size)
    }

    @Test
    fun `empty text has no links`() {
        assertTrue(findLinks("").isEmpty())
    }
}
