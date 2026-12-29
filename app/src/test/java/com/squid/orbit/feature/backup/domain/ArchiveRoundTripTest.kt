package com.squid.orbit.feature.backup.domain

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The archiver, the reader and the restorer, against real files on a real disk.
 *
 * None of these use a mock. A backup that works against an in-memory fake and
 * fails on a filesystem is not a backup, and the interesting failures in this
 * feature — a stale write-ahead log, a half-finished swap, a photo deleted
 * mid-run — are all filesystem failures. So: real temporary directories, real
 * zip files, real bytes compared afterwards.
 */
class ArchiveRoundTripTest {

    private val root: File = Files.createTempDirectory("orbit-backup-test").toFile()
    private val source = File(root, "source").apply { mkdirs() }
    private val device = File(root, "device").apply { mkdirs() }
    private val work = File(root, "work").apply { mkdirs() }
    private val mediaRoot = File(device, "notes_media").apply { mkdirs() }

    private val app = AppStamp("com.squid.orbit", 1L, "0.3.0")
    private val stamp = DeviceStamp("install-aaa", "Pixel 7")

    // ------------------------------------------------------------- fixtures

    private fun write(file: File, bytes: ByteArray): File {
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
        return file
    }

    private fun payload(seed: Int, size: Int): ByteArray =
        ByteArray(size) { ((it * 31 + seed) % 251).toByte() }

    private fun moduleSource(module: BackupModule, size: Int = 4_096) = ModuleSource(
        module = module,
        file = write(File(source, module.databaseName), payload(module.ordinal + 1, size)),
        schemaVersion = module.currentSchemaVersion,
        counts = mapOf("rows" to 12L),
    )

    private fun mediaSource(relative: String, size: Int = 1_024) = MediaSource(
        relativePath = relative,
        file = write(File(source, relative), payload(relative.length, size)),
    )

    private fun request(
        modules: List<ModuleSource> = BackupModule.entries.map { moduleSource(it) },
        media: List<MediaSource> = listOf(
            mediaSource("images/one.jpg"),
            mediaSource("images/two.jpg"),
            mediaSource("thumbs/one.jpg", size = 128),
        ),
    ) = BackupRequest(
        modules = modules,
        media = media,
        app = app,
        device = stamp,
        createdAt = 1_758_800_000_000L,
        offsetMinutes = 480,
    )

    private fun archive(request: BackupRequest = request(), name: String = "backup.zip"): File {
        val file = File(root, name)
        file.outputStream().use { BackupArchiver.write(request, it) }
        return file
    }

    private val destination = object : RestoreDestination {
        override fun databaseFile(module: BackupModule) = File(device, module.databaseName)
        override val notesMediaRoot: File get() = mediaRoot
    }

    // ------------------------------------------------------------ archiving

    @Test
    fun `the manifest describes what was actually written`() {
        val request = request()
        val file = File(root, "b.zip")
        val manifest = file.outputStream().use { BackupArchiver.write(request, it) }

        assertEquals(BackupFormat.FormatVersion, manifest.formatVersion)
        assertEquals(3, manifest.modules.size)
        assertEquals(3, manifest.media.size)

        request.modules.forEach { module ->
            val entry = manifest.entryFor(module.module)!!
            assertEquals(module.file.length(), entry.sizeBytes)
            assertEquals(Checksums.sha256(module.file.readBytes()), entry.sha256)
            assertEquals(mapOf("rows" to 12L), entry.counts)
        }
    }

    @Test
    fun `media keeps the relative path the notes already store`() {
        val manifest = BackupReader.readManifest(archive())
        assertEquals(
            listOf(
                "media/notes/images/one.jpg",
                "media/notes/images/two.jpg",
                "media/notes/thumbs/one.jpg",
            ),
            manifest.media.map { it.path },
        )
    }

    @Test
    fun `the manifest is in the archive and parses on its own`() {
        val file = archive()
        ZipFile(file).use { zip ->
            assertNotNull(zip.getEntry(BackupFormat.ManifestFileName))
        }
        assertEquals(1_758_800_000_000L, BackupReader.readManifest(file).createdAt)
    }

    @Test
    fun `a photo deleted while the backup runs is left out, not fatal`() {
        // The phone is a phone. Things move while you are reading them.
        val media = listOf(mediaSource("images/one.jpg"), mediaSource("images/gone.jpg"))
        media[1].file.delete()

        val manifest = File(root, "b.zip").outputStream().use {
            BackupArchiver.write(request(media = media), it)
        }
        assertEquals(listOf("media/notes/images/one.jpg"), manifest.media.map { it.path })
    }

    @Test
    fun `a missing database is fatal, because it is the thing being backed up`() {
        val modules = listOf(moduleSource(BackupModule.MONEY))
        modules[0].file.delete()

        val failed = try {
            File(root, "b.zip").outputStream().use {
                BackupArchiver.write(request(modules = modules, media = emptyList()), it)
            }
            null
        } catch (e: Exception) {
            e
        }
        assertNotNull(failed)
        assertTrue(failed!!.message!!.contains("Money"))
    }

    @Test
    fun `cancelling stops the archive`() {
        var calls = 0
        val failed = try {
            File(root, "b.zip").outputStream().use {
                BackupArchiver.write(request(), it, BackupProgress.Ignore) { calls++ > 2 }
            }
            null
        } catch (e: Exception) {
            e
        }
        assertTrue(failed is BackupCancelledException)
    }

    @Test
    fun `progress ends at the total it promised`() {
        var last = 0L to 0L
        File(root, "b.zip").outputStream().use {
            BackupArchiver.write(request(), it, { done, total -> last = done to total })
        }
        assertEquals(last.second, last.first)
        assertTrue(last.second > 0L)
    }

    // -------------------------------------------------------------- reading

    @Test
    fun `an intact archive measures as intact`() {
        val file = archive()
        val open = BackupReader.open(file)
        val plan = buildRestorePlan(open.manifest, open.inventory)

        assertEquals(RestoreReadiness.READY, plan.readiness)
        assertTrue(plan.media.isComplete)
        assertTrue(open.inventory.unlistedPaths(open.manifest).isEmpty())
    }

    @Test
    fun `a file that is not a zip is refused politely`() {
        val notAZip = write(File(root, "notes.txt"), "hello".toByteArray())
        val failed = try {
            BackupReader.readManifest(notAZip); null
        } catch (e: Exception) {
            e
        }
        assertTrue(failed is BackupUnreadableException)
    }

    @Test
    fun `a zip that is not one of ours is refused`() {
        val stranger = File(root, "stranger.zip")
        ZipOutputStream(stranger.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("readme.txt"))
            zip.write("not an orbit backup".toByteArray())
            zip.closeEntry()
        }
        val failed = try {
            BackupReader.readManifest(stranger); null
        } catch (e: Exception) {
            e
        }
        assertTrue(failed is BackupUnreadableException)
        assertTrue(failed!!.message!!.contains("not an Orbit backup"))
    }

    @Test
    fun `a damaged database is found before anything is written`() {
        val tampered = tamper(archive(), "databases/orbit-money.db", payload(9, 4_096))
        val open = BackupReader.open(tampered)
        val plan = buildRestorePlan(open.manifest, open.inventory)

        assertEquals(
            ModuleProblem.Corrupt("databases/orbit-money.db"),
            plan.modules.first { it.module == BackupModule.MONEY }.problem,
        )
        assertEquals(RestoreReadiness.PARTIAL, plan.readiness)
    }

    @Test
    fun `a truncated entry shows up as the wrong size`() {
        val tampered = tamper(archive(), "media/notes/images/one.jpg", payload(0, 100))
        val open = BackupReader.open(tampered)
        val plan = buildRestorePlan(open.manifest, open.inventory)
        assertEquals(1, plan.media.damaged.size)
    }

    @Test
    fun `a stowaway entry is named but never unpacked`() {
        val withExtra = tamper(archive(), null, null) { zip ->
            zip.putNextEntry(ZipEntry("../../shared_prefs/auth.xml"))
            zip.write("stolen".toByteArray())
            zip.closeEntry()
        }
        val open = BackupReader.open(withExtra)
        assertEquals(
            listOf("../../shared_prefs/auth.xml"),
            open.inventory.unlistedPaths(open.manifest),
        )

        val plan = buildRestorePlan(open.manifest, open.inventory)
        BackupRestorer.restore(withExtra, plan, destination, work)

        assertFalse(File(root, "shared_prefs/auth.xml").exists())
        assertFalse(File(device, "shared_prefs").exists())
    }

    // ------------------------------------------------------------ restoring

    @Test
    fun `what went in comes back out, byte for byte`() {
        val request = request()
        val file = archive(request)
        val open = BackupReader.open(file)
        val result = BackupRestorer.restore(file, buildRestorePlan(open.manifest, open.inventory), destination, work)

        assertEquals(BackupModule.entries, result.restored)
        request.modules.forEach { source ->
            val restored = destination.databaseFile(source.module)
            assertTrue(restored.isFile)
            assertTrue(source.file.readBytes().contentEquals(restored.readBytes()))
        }
        request.media.forEach { source ->
            val restored = File(mediaRoot, source.relativePath)
            assertTrue(source.relativePath, restored.isFile)
            assertTrue(source.file.readBytes().contentEquals(restored.readBytes()))
        }
        assertEquals(3, result.mediaWritten)
        assertEquals(0, result.mediaLost)
    }

    @Test
    fun `the stale write-ahead log goes with the database it belonged to`() {
        // The bug this prevents: a restore that appears to work, then shows the
        // data from before the restore, because SQLite replayed the old WAL.
        val file = archive()
        val live = destination.databaseFile(BackupModule.MONEY)
        write(live, "old database".toByteArray())
        val wal = write(File(device, "${live.name}-wal"), "old commits".toByteArray())
        val shm = write(File(device, "${live.name}-shm"), "old index".toByteArray())

        val open = BackupReader.open(file)
        BackupRestorer.restore(file, buildRestorePlan(open.manifest, open.inventory), destination, work)

        assertFalse(wal.exists())
        assertFalse(shm.exists())
        assertTrue(live.readBytes().contentEquals(payload(BackupModule.MONEY.ordinal + 1, 4_096)))
    }

    @Test
    fun `only the selected modules are touched`() {
        val file = archive()
        val gym = destination.databaseFile(BackupModule.GYM)
        write(gym, "my training log".toByteArray())

        val open = BackupReader.open(file)
        val plan = buildRestorePlan(open.manifest, open.inventory, selection = setOf(BackupModule.MONEY))
        val result = BackupRestorer.restore(file, plan, destination, work)

        assertEquals(listOf(BackupModule.MONEY), result.restored)
        assertEquals("my training log", gym.readText())
        // Notes was not restored, so its photos were not written either.
        assertEquals(0, result.mediaWritten)
        assertFalse(File(mediaRoot, "images/one.jpg").exists())
    }

    @Test
    fun `an attachment already on the device is left alone`() {
        val file = archive()
        val existing = write(File(mediaRoot, "images/one.jpg"), "already here".toByteArray())

        val open = BackupReader.open(file)
        val result = BackupRestorer.restore(file, buildRestorePlan(open.manifest, open.inventory), destination, work)

        assertEquals("already here", existing.readText())
        assertEquals(2, result.mediaWritten)
        assertEquals(1, result.mediaAlreadyPresent)
    }

    @Test
    fun `a backup missing some photos still restores the notes`() {
        val file = tamper(archive(), "media/notes/images/two.jpg", ByteArray(0))
        val open = BackupReader.open(file)
        val plan = buildRestorePlan(open.manifest, open.inventory)

        assertEquals(RestoreReadiness.PARTIAL, plan.readiness)
        val result = BackupRestorer.restore(file, plan, destination, work)

        assertTrue(result.restored.contains(BackupModule.NOTES))
        assertEquals(1, result.mediaLost)
        assertTrue(File(mediaRoot, "images/one.jpg").exists())
        assertFalse(File(mediaRoot, "images/two.jpg").exists())
    }

    @Test
    fun `a corrupt module is simply not restored, and the rest is`() {
        val file = tamper(archive(), "databases/orbit-money.db", payload(9, 4_096))
        val money = write(destination.databaseFile(BackupModule.MONEY), "keep me".toByteArray())

        val open = BackupReader.open(file)
        val plan = buildRestorePlan(open.manifest, open.inventory)
        val result = BackupRestorer.restore(file, plan, destination, work)

        assertEquals(listOf(BackupModule.GYM, BackupModule.NOTES), result.restored)
        assertEquals("keep me", money.readText())
    }

    @Test
    fun `nothing at all happens when the plan is blocked`() {
        val file = archive()
        val money = write(destination.databaseFile(BackupModule.MONEY), "untouched".toByteArray())

        val open = BackupReader.open(file)
        val blocked = buildRestorePlan(open.manifest, open.inventory, selection = emptySet())
        val failed = try {
            BackupRestorer.restore(file, blocked, destination, work); null
        } catch (e: RestoreFailedException) {
            e
        }

        assertNotNull(failed)
        assertFalse(failed!!.rolledBack)
        assertEquals("untouched", money.readText())
    }

    @Test
    fun `a restore that fails half way puts everything back`() {
        // Money swaps in, then Gym cannot be written because something is in
        // the way. The device must end up exactly as it started.
        val file = archive()
        val money = write(destination.databaseFile(BackupModule.MONEY), "my ledger".toByteArray())
        val gymBlocked = File(device, "blocked")
        write(gymBlocked, "in the way".toByteArray())

        val awkward = object : RestoreDestination {
            override fun databaseFile(module: BackupModule): File = when (module) {
                BackupModule.GYM -> File(gymBlocked, "orbit-gym.db")
                else -> File(device, module.databaseName)
            }

            override val notesMediaRoot: File get() = mediaRoot
        }

        val open = BackupReader.open(file)
        val plan = buildRestorePlan(open.manifest, open.inventory)
        val failed = try {
            BackupRestorer.restore(file, plan, awkward, work); null
        } catch (e: RestoreFailedException) {
            e
        }

        assertNotNull(failed)
        assertTrue(failed!!.rolledBack)
        assertEquals("my ledger", money.readText())
        assertTrue(failed.message!!.contains("put back"))
    }

    @Test
    fun `the scratch folders do not survive a successful restore`() {
        val file = archive()
        val open = BackupReader.open(file)
        BackupRestorer.restore(file, buildRestorePlan(open.manifest, open.inventory), destination, work)

        assertFalse(File(work, "staging").exists())
        assertFalse(File(work, "rollback").exists())
    }

    @Test
    fun `a backup can be restored, changed, backed up and restored again`() {
        // The loop the feature actually lives in.
        val first = archive(request(), name = "first.zip")
        val open = BackupReader.open(first)
        BackupRestorer.restore(first, buildRestorePlan(open.manifest, open.inventory), destination, work)

        write(destination.databaseFile(BackupModule.MONEY), "later data".toByteArray())

        val second = File(root, "second.zip")
        second.outputStream().use {
            BackupArchiver.write(
                request(
                    modules = BackupModule.entries.map {
                        ModuleSource(it, destination.databaseFile(it), it.currentSchemaVersion)
                    },
                    media = emptyList(),
                ),
                it,
            )
        }

        write(destination.databaseFile(BackupModule.MONEY), "scribbled over".toByteArray())

        val reopened = BackupReader.open(second)
        BackupRestorer.restore(second, buildRestorePlan(reopened.manifest, reopened.inventory), destination, work)
        assertEquals("later data", destination.databaseFile(BackupModule.MONEY).readText())
    }

    // --------------------------------------------------------------- helpers

    /**
     * Rewrites an archive, optionally replacing one entry's bytes and adding
     * whatever [extra] writes. The manifest is copied across untouched, which is
     * exactly what a damaged or meddled-with backup looks like.
     */
    private fun tamper(
        file: File,
        path: String?,
        replacement: ByteArray?,
        extra: (ZipOutputStream) -> Unit = {},
    ): File {
        val out = File(root, "tampered-${file.name}")
        ZipFile(file).use { zip ->
            ZipOutputStream(out.outputStream()).use { writer ->
                zip.entries().asSequence().forEach { entry ->
                    writer.putNextEntry(ZipEntry(entry.name))
                    if (entry.name == path && replacement != null) {
                        writer.write(replacement)
                    } else {
                        zip.getInputStream(entry).use { it.copyTo(writer) }
                    }
                    writer.closeEntry()
                }
                extra(writer)
            }
        }
        return out
    }
}
