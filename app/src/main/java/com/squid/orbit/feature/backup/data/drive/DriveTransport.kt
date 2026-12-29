package com.squid.orbit.feature.backup.data.drive

import com.squid.orbit.feature.backup.domain.BackupProgress
import java.io.File

/**
 * The HTTP the Drive client needs, and nothing else.
 *
 * ## Why this exists rather than calls to a library
 *
 * Two reasons, and the second is the important one.
 *
 * The first: Orbit needs exactly five things from Drive — find a folder, make a
 * folder, list files in it, put a file in, take a file out, throw a file away.
 * The official client library brings a transitive dependency tree, a JSON
 * stack and an auth stack to do that, none of which this app has any other use
 * for.
 *
 * The second: with a seam here, [DriveApi] — the part that decides *what* to
 * ask Drive and *how to read the answer* — is plain Kotlin with no Android and
 * no network in it, so it can run against a fake in unit tests. A loopback
 * server exercises the transport with real sockets and interrupted requests.
 *
 * Everything here is blocking, for the same reason [com.squid.orbit.feature
 * .backup.domain.CloudStore] is: it is I/O all the way down, and the dispatch
 * belongs in the repository where it is visible.
 */
interface DriveTransport {

    /** A request with a JSON or empty body, answered with text. */
    fun call(request: DriveRequest): DriveResponse

    /**
     * Streams a byte range from [file] as the request body.
     *
     * Used for the upload's second leg, once a resumable session has been
     * opened by an ordinary [call].
     */
    fun sendFile(
        request: DriveRequest,
        file: File,
        offset: Long,
        length: Long,
        isCancelled: () -> Boolean,
    ): DriveResponse

    /**
     * Streams the response body straight to [target] rather than into memory.
     *
     * Returns the response so a failure can be read like any other. On anything
     * but success [target] is left untouched — a partial download must never be
     * mistaken for a backup.
     */
    fun receiveFile(
        request: DriveRequest,
        target: File,
        expectedBytes: Long,
        progress: BackupProgress,
        isCancelled: () -> Boolean,
    ): DriveResponse
}

data class DriveRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    /** A JSON body, or null for requests that have none. */
    val body: String? = null,
)

/**
 * What came back.
 *
 * [body] is read as text because every JSON response Drive sends here is a
 * handful of fields; file contents never travel this way — they go through
 * [DriveTransport.receiveFile].
 */
data class DriveResponse(
    val code: Int,
    val body: String,
    val headers: Map<String, String> = emptyMap(),
) {
    val isSuccess: Boolean get() = code in 200..299

    /** Header lookup that does not care about case, because HTTP does not. */
    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}
