package com.squid.orbit.feature.ai.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * The real transport: one HTTPS GET, and nothing else.
 *
 * Platform `HttpURLConnection` rather than a client library, matching the
 * backup module's `HttpUrlDriveTransport`. One GET does not justify a
 * dependency, and a dependency here would be a second piece of code capable of
 * making network calls inside a feature whose entire claim is that it does not
 * make network calls once the file has arrived.
 *
 * ## The refusals in here are the feature's promise, written down
 *
 * - **HTTPS only.** A plain `http://` URL is refused before a socket opens,
 *   even though the catalogue cannot contain one — because the value of that
 *   check is that it is unconditional.
 * - **Redirects are followed only to HTTPS.** Hugging Face redirects model
 *   downloads to a CDN, so following them is necessary; following one to
 *   `http://` would quietly undo the line above, and the platform's automatic
 *   handling will not do that but also will not tell you it refused. Redirects
 *   are therefore followed by hand, with the scheme checked each time.
 * - **Nothing is sent.** No prompt, no identifier, no cookie, no body. A GET
 *   with a `Range` header and an `Accept` header.
 */
class HttpUrlAiDownloadTransport(
    private val connectTimeoutMs: Int = 30_000,
    private val readTimeoutMs: Int = 60_000,
) : AiDownloadTransport {

    override fun open(url: String, fromByte: Long): AiDownloadResponse {
        var target = url
        var hops = 0

        while (true) {
            if (!target.startsWith("https://")) {
                throw IOException("refusing to download a model over anything but HTTPS")
            }

            val connection = (URL(target).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                // Handled by hand below, so that every hop's scheme is checked.
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/octet-stream")
                if (fromByte > 0L) setRequestProperty("Range", "bytes=$fromByte-")
            }

            if (connection !is HttpsURLConnection) {
                connection.disconnect()
                throw IOException("refusing to download a model over anything but HTTPS")
            }

            val status = connection.responseCode

            if (status in REDIRECTS) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("the server redirected without saying where")
                }
                if (++hops > MaxRedirects) {
                    throw IOException("the server redirected too many times")
                }
                target = URL(URL(target), location).toString()
                continue
            }

            if (status !in 200..299) {
                val message = describe(status)
                connection.errorStream?.close()
                connection.disconnect()
                return AiDownloadResponse(
                    statusCode = status,
                    stream = null,
                    contentLength = -1L,
                    isPartial = false,
                    error = message,
                )
            }

            return AiDownloadResponse(
                statusCode = status,
                stream = connection.inputStream,
                // `contentLengthLong` is the one to use: the int version
                // overflows above 2 GB and returns -1 on some platforms for
                // files this size.
                contentLength = connection.contentLengthLong,
                isPartial = status == HttpURLConnection.HTTP_PARTIAL,
            )
        }
    }

    /** Server answers in words the person can act on. */
    private fun describe(status: Int): String = when (status) {
        HttpURLConnection.HTTP_NOT_FOUND ->
            "The model is no longer at the address this version of Orbit knows."
        HttpURLConnection.HTTP_FORBIDDEN, HttpURLConnection.HTTP_UNAUTHORIZED ->
            "The server refused the download."
        HttpURLConnection.HTTP_UNAVAILABLE, HttpURLConnection.HTTP_BAD_GATEWAY ->
            "The server is busy. It can be tried again later."
        416 -> // Requested Range Not Satisfiable
            "The partial download no longer matches the file on the server."
        else -> "The server answered with $status."
    }

    private companion object {
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
        const val MaxRedirects = 5
    }
}
