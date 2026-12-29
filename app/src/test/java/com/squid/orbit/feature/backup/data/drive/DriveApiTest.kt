package com.squid.orbit.feature.backup.data.drive

import com.squid.orbit.feature.backup.domain.BackupFormat
import com.squid.orbit.feature.backup.domain.BackupProgress
import com.squid.orbit.feature.backup.domain.CloudBackupMissingException
import com.squid.orbit.feature.backup.domain.CloudException
import com.squid.orbit.feature.backup.domain.CloudFolderMissingException
import com.squid.orbit.feature.backup.domain.CloudOutOfSpaceException
import com.squid.orbit.feature.backup.domain.CloudSignInRequiredException
import com.squid.orbit.feature.backup.domain.CloudUnavailableException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Drive client, against a fake transport.
 *
 * The seam between [DriveApi] and the socket exists so this file can exist. Every
 * decision the Drive integration makes — which URL, which query, how to read the
 * answer, which failures mean "sign in again" and which mean "try later", when
 * to retry with a fresh token — is exercised here, on a laptop, with no network
 * and no Google account.
 *
 * [DriveLargeUploadTest] exercises the streaming transport over a real socket.
 */
class DriveApiTest {

    // ---------------------------------------------------------------- fakes

    private class FakeTransport : DriveTransport {
        val requests = mutableListOf<DriveRequest>()
        val responses = ArrayDeque<DriveResponse>()
        var uploadedFrom: File? = null
        var downloadedTo: File? = null
        var throwOnCall: Throwable? = null

        fun queue(code: Int, body: String = "{}", headers: Map<String, String> = emptyMap()) {
            responses.addLast(DriveResponse(code, body, headers))
        }

        private fun next(request: DriveRequest): DriveResponse {
            requests += request
            throwOnCall?.let { throwOnCall = null; throw it }
            return responses.removeFirstOrNull()
                ?: throw AssertionError("no queued response for ${request.method} ${request.url}")
        }

        override fun call(request: DriveRequest) = next(request)

        override fun sendFile(
            request: DriveRequest,
            file: File,
            offset: Long,
            length: Long,
            isCancelled: () -> Boolean,
        ): DriveResponse {
            uploadedFrom = file
            return next(request)
        }

        override fun receiveFile(
            request: DriveRequest,
            target: File,
            expectedBytes: Long,
            progress: BackupProgress,
            isCancelled: () -> Boolean,
        ): DriveResponse {
            val response = next(request)
            if (response.isSuccess) {
                downloadedTo = target
                target.parentFile?.mkdirs()
                target.writeBytes(ByteArray(8) { 1 })
            }
            return response
        }
    }

    private class FakeTokens : DriveTokenSource {
        var issued = 0
        var invalidated = 0
        override fun accessToken(forceFresh: Boolean): String {
            issued++
            return if (forceFresh) "fresh-token" else "cached-token"
        }

        override fun invalidate() {
            invalidated++
        }
    }

    private val transport = FakeTransport()
    private val tokens = FakeTokens()

    /** Every backoff this test would have waited out, in order. */
    private val waits = mutableListOf<Long>()
    private val api = DriveApi(transport, tokens) { waits += it }
    private val temp: File = Files.createTempDirectory("orbit-drive-test").toFile()

    private fun localFile(name: String, size: Int = 32): File =
        File(temp, name).apply { writeBytes(ByteArray(size) { it.toByte() }) }

    private fun lastRequest() = transport.requests.last()

    // --------------------------------------------------------------- folder

    @Test
    fun `an existing folder is reused rather than duplicated`() {
        transport.queue(200, """{"files":[{"id":"folder-1","name":"Orbit Backups"}]}""")

        assertEquals("folder-1", api.findOrCreateFolder())
        // One call: it found it and stopped. A second POST here would leave the
        // person with two folders and half their backups in each.
        assertEquals(1, transport.requests.size)
        assertEquals("GET", lastRequest().method)
    }

    @Test
    fun `the search asks for the folder by name, type and not-trashed`() {
        transport.queue(200, """{"files":[{"id":"f","name":"x"}]}""")
        api.findOrCreateFolder()

        val url = lastRequest().url
        // Percent-encoded inside the `q` parameter, which is the form that has
        // to be right — a raw space there would be a malformed query.
        assertTrue(url, url.contains("Orbit%20Backups"))
        assertTrue(url, url.contains("application%2Fvnd.google-apps.folder"))
        assertTrue(url, url.contains("trashed"))
    }

    @Test
    fun `no folder means one is created at the top of My Drive`() {
        transport.queue(200, """{"files":[]}""")
        transport.queue(200, """{"id":"folder-new"}""")

        assertEquals("folder-new", api.findOrCreateFolder())

        val create = lastRequest()
        assertEquals("POST", create.method)
        val body = create.body.orEmpty()
        assertTrue(body, body.contains("Orbit Backups"))
        assertTrue(body, body.contains("vnd.google-apps.folder"))
        // "root" is My Drive. A backup folder nobody stumbles across is a
        // backup folder nobody thinks to look in.
        assertTrue(body, body.contains("root"))
    }

    // ----------------------------------------------------------------- list

    @Test
    fun `a listing becomes backups, newest first`() {
        transport.queue(
            200,
            """
            {"files":[
              {"id":"a","name":"OrbitBackup_2026-09-25_203500.zip","size":"1048576",
               "createdTime":"2026-09-25T12:35:00.000Z"},
              {"id":"b","name":"OrbitBackup_2026-10-01_180000.zip","size":"2097152",
               "createdTime":"2026-10-01T10:00:00.000Z"}
            ]}
            """.trimIndent(),
        )

        val backups = api.list("folder-1")
        assertEquals(listOf("b", "a"), backups.map { it.id })
        assertEquals(1_048_576L, backups.last().sizeBytes)
    }

    @Test
    fun `a size Drive sends as a string is still a number`() {
        // Drive reports size as a string because JSON numbers are doubles and a
        // file can be bigger than one holds exactly.
        transport.queue(200, """{"files":[{"id":"a","name":"x.zip","size":"5000000000"}]}""")
        assertEquals(5_000_000_000L, api.list("f").single().sizeBytes)
    }

    @Test
    fun `a file with no size reported does not break the listing`() {
        transport.queue(200, """{"files":[{"id":"a","name":"x.zip"}]}""")
        assertEquals(0L, api.list("f").single().sizeBytes)
    }

    @Test
    fun `the time comes from the name when the name is ours`() {
        transport.queue(
            200,
            """{"files":[{"id":"a","name":"OrbitBackup_2026-09-25_203500.zip",
               "createdTime":"2026-09-25T12:35:09.000Z"}]}""",
        )
        val expected = BackupFormat.parseBackupFileName("OrbitBackup_2026-09-25_203500.zip")!!
            .toEpochMillis()
        assertEquals(expected, api.list("f").single().createdAt)
    }

    @Test
    fun `the time falls back to Drive's own when the name is not ours`() {
        transport.queue(
            200,
            """{"files":[{"id":"a","name":"holiday.zip","createdTime":"2026-09-25T12:35:09.000Z"}]}""",
        )
        assertEquals(parseRfc3339("2026-09-25T12:35:09.000Z"), api.list("f").single().createdAt)
    }

    @Test
    fun `an empty folder lists nothing rather than failing`() {
        transport.queue(200, """{"files":[]}""")
        assertTrue(api.list("f").isEmpty())
    }

    @Test
    fun `a paged listing is followed to the end`() {
        transport.queue(200, """{"nextPageToken":"p2","files":[{"id":"a","name":"a.zip"}]}""")
        transport.queue(200, """{"files":[{"id":"b","name":"b.zip"}]}""")

        assertEquals(2, api.list("f").size)
        assertTrue(transport.requests[1].url.contains("pageToken=p2"))
    }

    // --------------------------------------------------------------- upload

    @Test
    fun `an upload opens a session and then sends the bytes`() {
        val file = localFile("backup.zip", size = 1024)
        transport.queue(200, """{"ids":["new-1"]}""")
        transport.queue(200, "", mapOf("Location" to "https://upload.example/session-1"))
        transport.queue(
            200,
            """{"id":"new-1","name":"OrbitBackup_2026-09-25_203500.zip","size":"1024"}""",
        )

        val stored = api.upload("folder-1", "OrbitBackup_2026-09-25_203500.zip", file, BackupProgress.Ignore) { false }

        assertEquals("new-1", stored.id)
        assertEquals(1024L, stored.sizeBytes)
        assertEquals(file, transport.uploadedFrom)

        val start = transport.requests.first { it.method == "POST" }
        assertTrue(start.url, start.url.contains("uploadType=resumable"))
        assertEquals("1024", start.headers["X-Upload-Content-Length"])
        assertEquals(BackupFormat.MimeType, start.headers["X-Upload-Content-Type"])
        assertTrue(start.body.orEmpty().contains("folder-1"))

        assertEquals("PUT", lastRequest().method)
        assertEquals("https://upload.example/session-1", lastRequest().url)
    }

    @Test
    fun `a session Drive never opened is an error, not a silent no-op`() {
        transport.queue(200, """{"ids":["id"]}""")
        transport.queue(200, "", emptyMap())
        val failed = runCatching {
            api.upload("f", "n.zip", localFile("n.zip"), BackupProgress.Ignore) { false }
        }.exceptionOrNull()

        assertTrue(failed is CloudException)
        assertTrue(failed!!.message!!.contains("upload session"))
    }

    @Test
    fun `the location header is found whatever case Drive sends it in`() {
        val file = localFile("b.zip", size = 32)
        transport.queue(200, """{"ids":["x"]}""")
        transport.queue(200, "", mapOf("location" to "https://upload.example/s"))
        transport.queue(200, """{"id":"x","name":"b.zip","size":"32"}""")

        assertEquals("x", api.upload("f", "b.zip", file, BackupProgress.Ignore) { false }.id)
    }

    @Test
    fun `progress is reported during an upload`() {
        val file = localFile("b.zip", size = 4096)
        transport.queue(200, """{"ids":["x"]}""")
        transport.queue(200, "", mapOf("Location" to "https://upload.example/s"))
        transport.queue(200, """{"id":"x","name":"b.zip","size":"4096"}""")

        var last = 0L to 0L
        api.upload("f", "b.zip", file, { done, total -> last = done to total }) { false }
        assertEquals(4096L to 4096L, last)
    }

    @Test
    fun `an expired session is reopened with the same ID and a conflict verifies the original file`() {
        transport.queue(200, """{"ids":["fixed"]}""")
        transport.queue(200, "", mapOf("Location" to "https://upload.example/session"))
        transport.queue(503)
        transport.queue(404)
        transport.queue(404)
        transport.queue(409)
        transport.queue(200, """{"id":"fixed","name":"b.zip","size":"32"}""")

        val backup = api.upload("f", "b.zip", localFile("b.zip"), BackupProgress.Ignore) { false }

        assertEquals("fixed", backup.id)
        val sessionRequests = transport.requests.filter { it.method == "POST" }
        assertEquals(2, sessionRequests.size)
        assertEquals(sessionRequests.first().body, sessionRequests.last().body)
        assertEquals("bytes */32", transport.requests.first { it.body == "" }.headers["Content-Range"])
        assertEquals(1, transport.requests.count { it.headers["Content-Range"] == "bytes 0-31/32" })
    }

    // ------------------------------------------------------------- download

    @Test
    fun `a download asks for the bytes and writes them`() {
        transport.queue(200, "")
        val target = File(temp, "out.zip")

        api.download("file-1", target, expectedBytes = 8L, progress = BackupProgress.Ignore) { false }

        assertTrue(lastRequest().url.contains("alt=media"))
        assertTrue(lastRequest().url.contains("file-1"))
        assertEquals(target, transport.downloadedTo)
        assertTrue(target.isFile)
    }

    @Test
    fun `a download of something that is gone says so`() {
        transport.queue(404, """{"error":{"code":404,"message":"File not found"}}""")
        val failed = runCatching {
            api.download("gone", File(temp, "x.zip"), 0L, BackupProgress.Ignore) { false }
        }.exceptionOrNull()
        assertTrue(failed is CloudBackupMissingException)
    }

    // --------------------------------------------------------------- delete

    @Test
    fun `delete removes it permanently rather than trashing it`() {
        transport.queue(204, "")
        api.delete("file-1")

        assertEquals("DELETE", lastRequest().method)
        // Not a PATCH setting trashed=true: a person who asked to delete a
        // backup has not asked for it to sit in their bin for thirty days
        // using the quota the next backup needs.
        assertTrue(lastRequest().url.contains("file-1"))
    }

    @Test
    fun `deleting something already gone is a success`() {
        // Two devices pruning within a minute of each other is ordinary.
        transport.queue(404, """{"error":{"code":404}}""")
        api.delete("already-gone")
    }

    // ---------------------------------------------------------------- auth

    @Test
    fun `every request carries a bearer token`() {
        transport.queue(200, """{"files":[]}""")
        api.list("f")
        assertEquals("Bearer cached-token", lastRequest().headers["Authorization"])
    }

    @Test
    fun `an expired token is refreshed once, and only once`() {
        transport.queue(401, """{"error":{"code":401}}""")
        transport.queue(200, """{"files":[]}""")

        api.list("f")

        assertEquals(1, tokens.invalidated)
        assertEquals(2, transport.requests.size)
        assertEquals("Bearer fresh-token", lastRequest().headers["Authorization"])
    }

    @Test
    fun `a second refusal means sign in again, not a loop`() {
        transport.queue(401, """{"error":{"code":401}}""")
        transport.queue(401, """{"error":{"code":401}}""")

        val failed = runCatching { api.list("f") }.exceptionOrNull()
        assertTrue(failed is CloudSignInRequiredException)
        assertEquals(2, transport.requests.size)
    }

    // ------------------------------------------------------- folder recovery

    @Test
    fun `an upload into a folder that is gone says so, specifically`() {
        // Not "that backup is missing" — the parent is. The store recovers
        // from one and cannot from the other, so they must not be the same
        // exception.
        transport.queue(200, """{"ids":["id"]}""")
        transport.queue(404, """{"error":{"code":404,"message":"File not found: folder-1"}}""")

        val failed = runCatching {
            api.upload("folder-1", "n.zip", localFile("n.zip"), BackupProgress.Ignore) { false }
        }.exceptionOrNull()

        assertTrue(failed is CloudFolderMissingException)
    }

    @Test
    fun `a 404 anywhere else is still an ordinary missing file`() {
        transport.queue(404, """{"error":{"code":404}}""")
        assertTrue(runCatching { api.list("f") }.exceptionOrNull() is CloudBackupMissingException)
    }

    // ----------------------------------------------------------- retrying

    @Test
    fun `a busy Drive is asked again, with a growing gap`() {
        transport.queue(503, """{"error":{"code":503}}""")
        transport.queue(503, """{"error":{"code":503}}""")
        transport.queue(200, """{"files":[]}""")

        assertTrue(api.list("f").isEmpty())
        assertEquals(3, transport.requests.size)
        assertEquals(listOf(1_000L, 2_000L), waits)
    }

    @Test
    fun `rate limiting is retried too`() {
        transport.queue(429, """{"error":{"code":429}}""")
        transport.queue(200, """{"files":[]}""")

        api.list("f")
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun `retrying gives up rather than hammering`() {
        repeat(3) { transport.queue(503, """{"error":{"code":503}}""") }

        assertTrue(runCatching { api.list("f") }.exceptionOrNull() is CloudUnavailableException)
        assertEquals(3, transport.requests.size)
    }

    @Test
    fun `a create is never retried, because a second one would be a second folder`() {
        // The duplicate-folder rule lives here. A POST that may have succeeded
        // before the connection dropped must not be sent again.
        transport.queue(200, """{"files":[]}""")
        transport.queue(503, """{"error":{"code":503}}""")

        assertTrue(runCatching { api.findOrCreateFolder() }.exceptionOrNull() is CloudUnavailableException)
        assertEquals(2, transport.requests.size)
        assertTrue(waits.isEmpty())
    }

    @Test
    fun `session creation retries with the same reserved ID and stays bounded`() {
        transport.queue(200, """{"ids":["fixed"]}""")
        repeat(5) { transport.queue(503) }
        val failed = runCatching {
            api.upload("f", "n.zip", localFile("n.zip"), BackupProgress.Ignore) { false }
        }.exceptionOrNull()
        assertTrue(failed is CloudUnavailableException)
        val posts = transport.requests.filter { it.method == "POST" }
        assertEquals(5, posts.size)
        assertEquals(1, posts.map { it.body }.distinct().size)
        assertTrue(posts.first().body.orEmpty().contains("fixed"))
        assertEquals(15_000L, waits.sum())
    }

    @Test
    fun `a delete is never retried`() {
        transport.queue(503, """{"error":{"code":503}}""")
        assertTrue(runCatching { api.delete("x") }.exceptionOrNull() is CloudUnavailableException)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun `a successful request waits for nothing`() {
        transport.queue(200, """{"files":[]}""")
        api.list("f")
        assertTrue(waits.isEmpty())
    }

    // -------------------------------------------------------------- errors

    @Test
    fun `a full Drive is a full Drive, not a mystery`() {
        transport.queue(
            403,
            """{"error":{"code":403,"errors":[{"reason":"storageQuotaExceeded"}],
               "message":"The user's Drive storage quota has been exceeded."}}""",
        )
        val failed = runCatching { api.list("f") }.exceptionOrNull()
        assertTrue(failed is CloudOutOfSpaceException)
    }

    @Test
    fun `rate limiting is worth retrying, so it is reported as temporary`() {
        transport.queue(403, """{"error":{"errors":[{"reason":"userRateLimitExceeded"}]}}""")
        assertTrue(runCatching { api.list("f") }.exceptionOrNull() is CloudUnavailableException)
    }

    @Test
    fun `a server error is Drive's problem, not the person's`() {
        // Three, because a GET is retried twice before it gives up.
        repeat(3) { transport.queue(503, """{"error":{"code":503}}""") }
        assertTrue(runCatching { api.list("f") }.exceptionOrNull() is CloudUnavailableException)
    }

    @Test
    fun `a socket that never connected is a network problem`() {
        // A train tunnel is not an account problem, and telling somebody to
        // sign in again because their train went underground is how trust goes.
        transport.throwOnCall = IOException("failed to connect")
        val failed = runCatching { api.list("f") }.exceptionOrNull()
        assertTrue(failed is CloudUnavailableException)
    }

    @Test
    fun `an unrecognised refusal still carries Drive's own words`() {
        transport.queue(400, """{"error":{"code":400,"message":"Invalid query"}}""")
        val failed = runCatching { api.list("f") }.exceptionOrNull()
        assertNotNull(failed)
        assertTrue(failed!!.message!!.contains("Invalid query"))
    }

    @Test
    fun `a reply that is not JSON is refused rather than guessed at`() {
        transport.queue(200, "<html>sign in</html>")
        val failed = runCatching { api.list("f") }.exceptionOrNull()
        assertTrue(failed is CloudException)
        assertTrue(failed!!.message!!.contains("could not read"))
    }

    // ------------------------------------------------------------- rfc3339

    @Test
    fun `Drive timestamps parse`() {
        assertEquals(1_758_800_000_000L, parseRfc3339("2025-09-25T11:33:20.000Z"))
        assertEquals(946_684_800_000L, parseRfc3339("2000-01-01T00:00:00.000Z"))
        // Fractional seconds are ignored: Drive sends them, nothing here needs
        // finer than a second, and a backup list does not sort by milliseconds.
        assertEquals(parseRfc3339("2026-03-01T00:00:00Z"), parseRfc3339("2026-03-01T00:00:00.123Z"))
    }

    @Test
    fun `anything else parses to nothing rather than to zero o'clock`() {
        listOf(
            "",
            "not a time",
            "2026-03-01",
            // Drive always sends UTC. An offset form is not something this has
            // been taught to read, and guessing at it would put a backup an
            // hour out on a list sorted by time.
            "2026-03-01T00:00:00+08:00",
            "2026-13-01T00:00:00Z",
            // Before Drive existed, so it is corruption rather than a date.
            "1970-01-01T00:00:00.000Z",
        ).forEach { assertEquals(it, null, parseRfc3339(it)) }
    }
}
