package com.squid.orbit.feature.backup.data

import com.squid.orbit.feature.backup.domain.BackupCancelledException
import com.squid.orbit.feature.backup.domain.BackupFormat
import com.squid.orbit.feature.backup.domain.BackupRetention
import com.squid.orbit.feature.backup.domain.CalendarStamp
import com.squid.orbit.feature.backup.domain.CloudBackupMissingException
import com.squid.orbit.feature.backup.domain.CloudException
import com.squid.orbit.feature.backup.domain.planRetention
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The folder-backed store.
 *
 * It is the implementation every layer above gets tested against, so it is worth
 * being sure it behaves like a store and not like a pile of files: ids are
 * stable, a listing is ordered, an interrupted upload leaves nothing that looks
 * finished, and an id from somewhere else cannot reach outside the folder.
 */
class LocalFolderCloudStoreTest {

    private val root: File = Files.createTempDirectory("orbit-store-test").toFile()
    private val cloud = File(root, "cloud").apply { mkdirs() }
    private val store = LocalFolderCloudStore(cloud)

    private fun payload(size: Int, seed: Int = 1) =
        ByteArray(size) { ((it * 17 + seed) % 251).toByte() }

    private fun localFile(name: String, bytes: ByteArray = payload(4_096)): File =
        File(root, name).apply { parentFile?.mkdirs(); writeBytes(bytes) }

    private fun name(at: Long) = BackupFormat.backupFileName(at)

    private val base = 1_758_800_000_000L
    private val day = 86_400_000L

    // ---------------------------------------------------------------- basics

    @Test
    fun `an empty folder lists nothing rather than failing`() {
        assertTrue(store.list().isEmpty())
        assertTrue(LocalFolderCloudStore(File(root, "never-created")).list().isEmpty())
    }

    @Test
    fun `an upload comes back in the listing`() {
        val stored = store.upload(name(base), localFile("b.zip"))
        assertEquals(listOf(stored.id), store.list().map { it.id })
        assertEquals(4_096L, store.list().single().sizeBytes)
    }

    @Test
    fun `the id survives a round trip through the listing`() {
        val stored = store.upload(name(base), localFile("b.zip"))
        val listed = store.list().single()
        assertEquals(stored.id, listed.id)
        assertEquals(stored.name, listed.name)
        assertEquals(stored.createdAt, listed.createdAt)
    }

    @Test
    fun `the listing is newest first`() {
        store.upload(name(base - 2 * day), localFile("a.zip"))
        store.upload(name(base), localFile("b.zip"))
        store.upload(name(base - day), localFile("c.zip"))

        val times = store.list().map { it.createdAt }
        assertEquals(times.sortedDescending(), times)
    }

    @Test
    fun `the time comes from the name, not from the file's timestamp`() {
        // A sync client touching a file must not make an old backup look new.
        val stored = store.upload(name(base), localFile("b.zip"))
        File(cloud, stored.id).setLastModified(1_000_000L)
        assertEquals(base, store.list().single().createdAt)
    }

    @Test
    fun `a file with an unfamiliar name still lists, dated by the filesystem`() {
        // The store lists what is in the folder; deciding what is Orbit's to
        // delete is retention's job, not the store's.
        File(cloud, "somebody-elses.zip").writeBytes(payload(10))
        val listed = store.list().single()
        assertEquals("somebody-elses.zip", listed.name)
        assertTrue(listed.createdAt > 0L)
    }

    @Test
    fun `what was uploaded is what comes back down`() {
        val bytes = payload(70_000, seed = 9)
        val stored = store.upload(name(base), localFile("b.zip", bytes))

        val target = File(root, "downloaded.zip")
        store.download(stored.id, target)
        assertTrue(bytes.contentEquals(target.readBytes()))
    }

    @Test
    fun `an upload replaces one of the same name rather than doubling it`() {
        store.upload(name(base), localFile("a.zip", payload(100)))
        store.upload(name(base), localFile("b.zip", payload(200, seed = 3)))

        assertEquals(1, store.list().size)
        assertEquals(200L, store.list().single().sizeBytes)
    }

    @Test
    fun `deleting removes it from the listing`() {
        val stored = store.upload(name(base), localFile("b.zip"))
        store.delete(stored.id)
        assertTrue(store.list().isEmpty())
        assertFalse(File(cloud, stored.id).exists())
    }

    // ------------------------------------------------------- partial uploads

    @Test
    fun `an interrupted upload leaves nothing that looks like a backup`() {
        // The worst artefact available: a half-written file that lists as the
        // newest backup and lets retention delete a good older one.
        store.upload(name(base), localFile("good.zip", payload(300_000)))

        var chunks = 0
        val interrupted = try {
            store.upload(
                name = name(base - day),
                source = localFile("half.zip", payload(300_000)),
                isCancelled = { chunks++ > 0 },
            )
            null
        } catch (e: Exception) {
            e
        }

        assertTrue(interrupted is BackupCancelledException)
        assertEquals(1, store.list().size)
        assertTrue(cloud.listFiles()!!.none { it.name.endsWith(".part") })
    }

    @Test
    fun `a cancelled download leaves no half file behind`() {
        val stored = store.upload(name(base), localFile("b.zip", payload(300_000)))
        val target = File(root, "out.zip")
        var chunks = 0

        val failed = try {
            store.download(stored.id, target, isCancelled = { chunks++ > 0 })
            null
        } catch (e: Exception) {
            e
        }

        assertTrue(failed is BackupCancelledException)
        assertFalse(target.exists())
        assertFalse(File(root, "out.zip.part").exists())
    }

    @Test
    fun `a part file is never listed as a backup`() {
        File(cloud, name(base) + ".part").writeBytes(payload(10))
        assertTrue(store.list().isEmpty())
    }

    // ------------------------------------------------------------- bad input

    @Test
    fun `an unknown id is a missing backup, not a crash`() {
        val failed = try {
            store.download("nope.zip", File(root, "x.zip")); null
        } catch (e: Exception) {
            e
        }
        assertTrue(failed is CloudBackupMissingException)
    }

    @Test
    fun `an id cannot reach outside the folder`() {
        // Ids come back from a listing, but nothing guarantees that the one
        // handed in came from this listing.
        listOf("../secrets", "/etc/passwd", "..", "sub/dir.zip", "").forEach { id ->
            val failed = try {
                store.download(id, File(root, "x.zip")); null
            } catch (e: Exception) {
                e
            }
            assertTrue(id, failed is CloudBackupMissingException)
        }
    }

    @Test
    fun `a name with a path separator in it is refused`() {
        val failed = try {
            store.upload("../escape.zip", localFile("b.zip")); null
        } catch (e: Exception) {
            e
        }
        assertNotNull(failed)
        assertFalse(File(root, "escape.zip").exists())
    }

    @Test
    fun `uploading something that is not there fails without creating anything`() {
        val failed = try {
            store.upload(name(base), File(root, "missing.zip")); null
        } catch (e: Exception) {
            e
        }
        assertTrue(failed is CloudException)
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun `deleting something already gone is not an error`() {
        // Two devices running retention at once is an ordinary Tuesday.
        store.delete("OrbitBackup_2025-01-01_000000.zip")
    }

    // ---------------------------------------------------------- the account

    @Test
    fun `the account is stable, so sync state keys to it`() {
        assertEquals(store.account(), store.account())
        assertEquals(store.account(), LocalFolderCloudStore(cloud).account())
        assertFalse(store.account() == LocalFolderCloudStore(File(root, "other")).account())
        assertNull(store.account().email)
    }

    // -------------------------------------------- with the layers above it

    @Test
    fun `retention over a real folder deletes the real files`() {
        val uploaded = (0..5).map { store.upload(name(base - it * day), localFile("b$it.zip")) }
        val plan = planRetention(store.list(), BackupRetention.KEEP_3)

        assertEquals(3, plan.delete.size)
        plan.delete.forEach { store.delete(it.id) }

        assertEquals(3, store.list().size)
        assertEquals(
            uploaded.take(3).map { it.id }.toSet(),
            store.list().map { it.id }.toSet(),
        )
    }

    @Test
    fun `retention leaves other people's files in the folder alone`() {
        (0..4).forEach { store.upload(name(base - it * day), localFile("b$it.zip")) }
        File(cloud, "holiday.zip").writeBytes(payload(10))

        val plan = planRetention(store.list(), BackupRetention.KEEP_1)
        plan.delete.forEach { store.delete(it.id) }

        assertTrue(File(cloud, "holiday.zip").exists())
        assertEquals(2, store.list().size)
    }

    @Test
    fun `a name round-trips through the store's own dating`() {
        val stamp = CalendarStamp.of(base)
        assertEquals(base, stamp.toEpochMillis())
        assertEquals(base, BackupFormat.parseBackupFileName(name(base))!!.toEpochMillis())
    }

    @Test
    fun `progress is reported and finishes at the total`() {
        var last = 0L to 0L
        store.upload(
            name = name(base),
            source = localFile("b.zip", payload(200_000)),
            progress = { done, total -> last = done to total },
        )
        assertEquals(200_000L, last.second)
        assertEquals(last.second, last.first)
    }
}
