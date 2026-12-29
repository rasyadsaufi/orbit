package com.squid.orbit.feature.backup.data.drive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reading the account out of a Google ID token.
 *
 * Worth testing properly because it decides the key every backup setting is
 * filed under. Get it wrong and signing back in looks like a different account:
 * the settings are gone and the backup list is empty, over a token that parsed
 * slightly differently.
 */
class GoogleIdTokenTest {

    /** Builds a JWT-shaped string with [payload] as its middle segment. */
    private fun tokenOf(payload: String): String {
        val encoded = base64Url(payload)
        return "${base64Url("""{"alg":"RS256"}""")}.$encoded.c2lnbmF0dXJl"
    }

    private fun base64Url(text: String): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val bytes = text.toByteArray(Charsets.UTF_8)
        return buildString {
            var buffer = 0
            var bits = 0
            for (b in bytes) {
                buffer = (buffer shl 8) or (b.toInt() and 0xFF)
                bits += 8
                while (bits >= 6) {
                    bits -= 6
                    append(alphabet[(buffer shr bits) and 0x3F])
                }
            }
            if (bits > 0) append(alphabet[(buffer shl (6 - bits)) and 0x3F])
        }
    }

    @Test
    fun `the three fields Orbit needs come out`() {
        val token = tokenOf(
            """{"iss":"https://accounts.google.com","sub":"123456789012345678901",
               "email":"squid@example.com","name":"Squid","email_verified":true}""",
        )
        val identity = readGoogleIdToken(token)!!

        assertEquals("123456789012345678901", identity.subject)
        assertEquals("squid@example.com", identity.email)
        assertEquals("Squid", identity.displayName)
    }

    @Test
    fun `a token with only a subject is still usable`() {
        // The subject is the only thing that must be there — it is the key.
        val identity = readGoogleIdToken(tokenOf("""{"sub":"12345"}"""))!!
        assertEquals("12345", identity.subject)
        assertNull(identity.email)
        assertNull(identity.displayName)
    }

    @Test
    fun `a token with no subject is not usable`() {
        // Better to fall back to the email than to file settings under "".
        assertNull(readGoogleIdToken(tokenOf("""{"email":"a@b.com"}""")))
        assertNull(readGoogleIdToken(tokenOf("""{"sub":""}""")))
    }

    @Test
    fun `anything that is not a JWT reads as nothing`() {
        assertNull(readGoogleIdToken(""))
        assertNull(readGoogleIdToken("not.a.token.at.all.really"))
        assertNull(readGoogleIdToken("onlyonesegment"))
        assertNull(readGoogleIdToken("two.segments"))
        assertNull(readGoogleIdToken("aGVhZGVy.bm90IGpzb24=.c2ln"))
    }

    @Test
    fun `a payload that is not an object reads as nothing`() {
        assertNull(readGoogleIdToken("aGVhZGVy.${base64Url("[1,2,3]")}.c2ln"))
    }

    @Test
    fun `unicode in a name survives the decode`() {
        val identity = readGoogleIdToken(
            tokenOf("""{"sub":"1","name":"Alex Taylor Smith","email":"a@b.com"}"""),
        )!!
        assertEquals("Alex Taylor Smith", identity.displayName)
    }

    // ------------------------------------------------------------- base64url

    @Test
    fun `base64url decodes the JWT variant, padding or not`() {
        assertEquals("""{"sub":"1"}""", decodeBase64Url(base64Url("""{"sub":"1"}""")))
        assertEquals("a", decodeBase64Url(base64Url("a")))
        assertEquals("ab", decodeBase64Url(base64Url("ab")))
        assertEquals("abc", decodeBase64Url(base64Url("abc")))
    }

    @Test
    fun `the url alphabet is the one that is accepted`() {
        // "-" and "_" stand in for "+" and "/", which is the whole difference
        // and the thing a plain base64 decoder gets wrong.
        val payload = """{"sub":"a?b>c~d"}"""
        val encoded = base64Url(payload)
        assertTrue(encoded, !encoded.contains('+') && !encoded.contains('/'))
        assertEquals(payload, decodeBase64Url(encoded))
    }

    @Test
    fun `a character that is not base64 is refused rather than skipped`() {
        assertNull(decodeBase64Url("not valid!"))
        assertNull(decodeBase64Url(""))
    }

    @Test
    fun `trailing padding is ignored`() {
        assertEquals("abc", decodeBase64Url("YWJj=="))
    }
}
