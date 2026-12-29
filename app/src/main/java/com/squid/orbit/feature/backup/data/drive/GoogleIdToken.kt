package com.squid.orbit.feature.backup.data.drive

import com.squid.orbit.core.json.JsonException
import com.squid.orbit.core.json.asObject
import com.squid.orbit.core.json.parseJson
import com.squid.orbit.core.json.stringOr

/**
 * Reading the three fields Orbit needs out of a Google ID token.
 *
 * ## This does not verify anything, and does not need to
 *
 * A JWT is normally verified before it is believed. This one is not, and that
 * is deliberate rather than an oversight: the token did not arrive over a
 * network. It was handed over by the system's own credential machinery on this
 * device, moments ago, in response to the person picking their own account —
 * and the only thing Orbit takes from it is a stable local key to file backup
 * settings under, plus an address to print on the screen.
 *
 * Nothing is authorised on the strength of it. The *access* token that actually
 * opens the Drive is issued separately by Google Play services and is never
 * derived from anything read here. If this parser were fed a forged token, the
 * worst outcome is settings filed under the wrong local key and a wrong address
 * on one screen — not access to anything.
 *
 * Written by hand because pulling in a JOSE library to read three strings out
 * of base64 would be a dependency doing less than this file does.
 */
data class GoogleIdentity(
    /** The `sub` claim — Google's stable per-account id. Never changes. */
    val subject: String,
    val email: String?,
    val displayName: String?,
)

/**
 * Pulls [GoogleIdentity] out of a JWT, or returns null if it is not one.
 *
 * Null rather than an exception: a token this cannot read is a reason to fall
 * back to the email as a key, not a reason to fail a sign-in the person just
 * completed successfully.
 */
fun readGoogleIdToken(idToken: String): GoogleIdentity? {
    val parts = idToken.split('.')
    if (parts.size != 3) return null

    val payload = decodeBase64Url(parts[1]) ?: return null
    val claims = try {
        parseJson(payload).asObject()
    } catch (e: JsonException) {
        return null
    }

    val subject = claims.stringOr("sub", "")
    if (subject.isBlank()) return null

    return GoogleIdentity(
        subject = subject,
        email = claims.stringOr("email", "").takeIf { it.isNotBlank() },
        displayName = claims.stringOr("name", "").takeIf { it.isNotBlank() },
    )
}

/**
 * base64url, the JWT variant: `-` and `_` for `+` and `/`, and the padding left
 * off because it is redundant.
 *
 * Decoded here rather than with `android.util.Base64` so the whole of this file
 * runs in the same test pass as everything else in the feature.
 */
internal fun decodeBase64Url(value: String): String? {
    if (value.isEmpty()) return null

    var buffer = 0
    var bits = 0
    val out = ArrayList<Byte>(value.length * 3 / 4 + 3)

    for (c in value) {
        if (c == '=') break
        val index = Base64UrlAlphabet.indexOf(c)
        if (index < 0) return null
        buffer = (buffer shl 6) or index
        bits += 6
        if (bits >= 8) {
            bits -= 8
            out.add(((buffer shr bits) and 0xFF).toByte())
        }
    }

    return String(out.toByteArray(), Charsets.UTF_8)
}

private const val Base64UrlAlphabet =
    "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
