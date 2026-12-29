package com.squid.orbit.feature.backup.data.drive

import com.squid.orbit.feature.backup.domain.BackupProgress
import com.squid.orbit.feature.backup.domain.CloudAccount
import com.squid.orbit.feature.backup.domain.CloudFolderMissingException
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The store, over the real [DriveApi], over a fake transport.
 *
 * Deliberately not over a fake `DriveApi`: the behaviour under test is the
 * conversation between the two, so stubbing the half in the middle would leave
 * the interesting part untested and would mean making production classes `open`
 * for no reason but the test.
 *
 * Two rules are pinned here, and both guard the same failure — ending up with
 * two `Orbit Backups` folders and half the person's backups in each:
 *
 * 1. The folder is resolved **once** and reused for everything after.
 * 2. A recovery always **searches before it creates**.
 */
class DriveCloudStoreTest {

    private class FakeTransport : DriveTransport {
        val requests = mutableListOf<DriveRequest>()
        private val responses = ArrayDeque<DriveResponse>()

        fun queue(code: Int, body: String = "{}", headers: Map<String, String> = emptyMap()) {
            responses.addLast(DriveResponse(code, body, headers))
        }

        private fun next(request: DriveRequest): DriveResponse {
            requests += request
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
        ) = next(request)

        override fun receiveFile(
            request: DriveRequest,
            target: File,
            expectedBytes: Long,
            progress: BackupProgress,
            isCancelled: () -> Boolean,
        ) = next(request)
    }

    private val transport = FakeTransport()
    private val tokens = object : DriveTokenSource {
        override fun accessToken(forceFresh: Boolean) = "token"
        override fun invalidate() = Unit
    }
    private val store = DriveCloudStore(
        api = DriveApi(transport, tokens, sleep = {}),
        identity = CloudAccount("acct", "squid@example.com"),
    )

    private val temp: File = Files.createTempDirectory("orbit-store").toFile()
    private fun file() = File(temp, "b.zip").apply { writeBytes(ByteArray(16)) }

    /** The folder search, answered with an existing folder. */
    private fun queueFolderFound(id: String) {
        transport.queue(200, """{"files":[{"id":"$id","name":"Orbit Backups"}]}""")
    }

    /** The folder search finding nothing, followed by a create. */
    private fun queueFolderCreated(id: String) {
        transport.queue(200, """{"files":[]}""")
        transport.queue(200, """{"id":"$id"}""")
    }

    private fun queueUploadSucceeds(backupId: String) {
        transport.queue(200, """{"ids":["$backupId"]}""")
        transport.queue(200, "", mapOf("Location" to "https://upload.example/s"))
        transport.queue(200, """{"id":"$backupId","name":"n.zip","size":"16"}""")
    }

    private fun creates() = transport.requests.count {
        it.method == "POST" && it.body.orEmpty().contains("vnd.google-apps.folder")
    }

    private fun searches() = transport.requests.count {
        it.method == "GET" && it.url.contains("vnd.google-apps.folder")
    }

    // ------------------------------------------------------------- the basics

    @Test
    fun `an existing folder is found and never re-created`() {
        queueFolderFound("folder-1")
        transport.queue(200, """{"files":[]}""")

        store.list()

        assertEquals(1, searches())
        assertEquals(0, creates())
    }

    @Test
    fun `a first run with no folder creates exactly one`() {
        queueFolderCreated("folder-new")
        transport.queue(200, """{"files":[]}""")

        store.list()

        assertEquals(1, searches())
        assertEquals(1, creates())
    }

    @Test
    fun `the folder is resolved once and reused for everything after`() {
        queueFolderFound("folder-1")
        transport.queue(200, """{"files":[]}""")
        transport.queue(200, """{"files":[]}""")
        queueUploadSucceeds("backup-1")

        store.list()
        store.list()
        store.upload("OrbitBackup_2026-09-26_011500.zip", file(), BackupProgress.Ignore) { false }

        assertEquals(1, searches())
        assertEquals(0, creates())
    }

    // -------------------------------------------------------------- recovery

    @Test
    fun `an upload into a folder that has gone finds it again and succeeds`() {
        queueFolderFound("folder-1")
        // The upload session refuses: the parent is not there any more.
        transport.queue(200, """{"ids":["fixed"]}""")
        transport.queue(404, """{"error":{"code":404,"message":"File not found: folder-1"}}""")
        // Second time round it really is gone, so one is made.
        queueFolderCreated("folder-2")
        queueUploadSucceeds("backup-1")

        val stored = store.upload("n.zip", file(), BackupProgress.Ignore) { false }

        assertEquals("backup-1", stored.id)
        assertEquals(2, searches())
        assertEquals(1, creates())
    }

    @Test
    fun `a folder that was only moved is found again, not duplicated`() {
        // The whole reason recovery searches first.
        queueFolderFound("folder-1")
        transport.queue(200, """{"ids":["fixed"]}""")
        transport.queue(404, """{"error":{"code":404}}""")
        queueFolderFound("folder-1")
        queueUploadSucceeds("backup-1")

        store.upload("n.zip", file(), BackupProgress.Ignore) { false }

        assertEquals(2, searches())
        assertEquals(0, creates())
    }

    @Test
    fun `it retries the folder once, not forever`() {
        // A folder that keeps vanishing is a real problem, and looping over it
        // would turn one bad state into an unbounded number of new folders.
        queueFolderFound("folder-1")
        transport.queue(200, """{"ids":["fixed"]}""")
        transport.queue(404, """{"error":{"code":404}}""")
        queueFolderCreated("folder-2")
        transport.queue(200, """{"ids":["fixed"]}""")
        transport.queue(404, """{"error":{"code":404}}""")

        val failed = runCatching {
            store.upload("n.zip", file(), BackupProgress.Ignore) { false }
        }.exceptionOrNull()

        assertTrue(failed is CloudFolderMissingException)
        assertEquals(1, creates())
    }

    @Test
    fun `a failure that is not about the folder is passed straight through`() {
        queueFolderFound("folder-1")
        transport.queue(200, """{"ids":["fixed"]}""")
        transport.queue(
            403,
            """{"error":{"errors":[{"reason":"storageQuotaExceeded"}]}}""",
        )

        val failed = runCatching {
            store.upload("n.zip", file(), BackupProgress.Ignore) { false }
        }.exceptionOrNull()

        assertTrue(failed is com.squid.orbit.feature.backup.domain.CloudOutOfSpaceException)
        // No second look at the folder: nothing suggested it had moved.
        assertEquals(1, searches())
    }

    @Test
    fun `the account is reported as given`() {
        assertEquals("squid@example.com", store.account().email)
        assertEquals("acct", store.account().id)
    }
}
