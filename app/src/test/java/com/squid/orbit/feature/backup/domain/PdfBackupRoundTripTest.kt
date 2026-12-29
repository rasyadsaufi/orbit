package com.squid.orbit.feature.backup.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

/**
 * The PDF workspace through a backup and back.
 *
 * ## What this covers that the other round-trip tests do not
 *
 * `ArchiveRoundTripTest` exercises the archive *mechanics* — checksums, the
 * write-ahead log, rollback, selection — with two photos and a thumbnail. Every
 * one of those tests would still pass if the PDF workspace's files were silently
 * left out of a backup, because none of them has ever seen a `pdf/` path.
 *
 * So this file uses the shape a real annotated document has on disk:
 *
 * ```
 * notes_media/pdf/<uuid>.pdf          the imported document, immutable
 * notes_media/pdf_assets/<uuid>.jpg   an image placed onto a page
 * notes_media/images/<uuid>.jpg       an ordinary note photo
 * notes_media/videos/<uuid>.mp4       an ordinary note video
 * notes_media/thumbs/<uuid>.jpg       a derived thumbnail
 * databases/orbit-notes.db            notes, attachments, annotations, doc state
 * ```
 *
 * ## What is *not* asserted here, and why
 *
 * That an annotation row survives. Annotations, their rotation, z-order, text
 * and the document's last page all live inside `orbit-notes.db`, which travels
 * as one file and is verified byte for byte — so a test asserting "the rotation
 * came back" would be asserting that a byte-identical copy of a file is
 * byte-identical. The row-level guarantee belongs to the migration checker,
 * which replays every migration against real SQLite and reads the rows back.
 *
 * What *can* break, and therefore what is tested here, is the file side: a
 * media path that stops being collected, a prefix that stops mapping back, a
 * selective restore that brings the database without the document it refers to.
 */
class PdfBackupRoundTripTest {

    private val root: File = Files.createTempDirectory("orbit-pdf-backup").toFile()

    private val source = File(root, "source").apply { mkdirs() }
    private val device = File(root, "device").apply { mkdirs() }
    private val work = File(root, "work").apply { mkdirs() }
    private val mediaRoot = File(device, "notes_media").apply { mkdirs() }

    private fun write(file: File, bytes: ByteArray): File {
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
        return file
    }

    private fun payload(seed: Int, size: Int): ByteArray =
        ByteArray(size) { ((it * 37 + seed) % 251).toByte() }

    private fun moduleSource(module: BackupModule) = ModuleSource(
        module = module,
        file = write(File(source, module.databaseName), payload(module.ordinal + 9, 8_192)),
        schemaVersion = module.currentSchemaVersion,
    )

    private fun mediaSource(relative: String, size: Int = 2_048) = MediaSource(
        relativePath = relative,
        file = write(File(source, relative), payload(relative.length, size)),
    )

    /** The five kinds of file an annotated note owns. */
    private val DocumentPath = "pdf/8f21c0de-4b11.pdf"
    private val AssetPath = "pdf_assets/2a7bd914-9c03.jpg"
    private val ImagePath = "images/5c10aa7e-33bd.jpg"
    private val VideoPath = "videos/91ff20ab-7e44.mp4"
    private val ThumbPath = "thumbs/5c10aa7e-33bd.jpg"

    private fun workspaceMedia() = listOf(
        mediaSource(DocumentPath, size = 64_000),
        mediaSource(AssetPath, size = 9_000),
        mediaSource(ImagePath, size = 7_000),
        mediaSource(VideoPath, size = 32_000),
        mediaSource(ThumbPath, size = 900),
    )

    private fun request(
        modules: List<ModuleSource> = BackupModule.entries.map { moduleSource(it) },
        media: List<MediaSource> = workspaceMedia(),
    ) = BackupRequest(
        modules = modules,
        media = media,
        app = AppStamp("com.squid.orbit", 1L, "0.3.0"),
        device = DeviceStamp("install-pdf", "Pixel 8"),
        createdAt = 1_760_000_000_000L,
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

    private fun restore(file: File, selection: Set<BackupModule> = BackupModule.entries.toSet()) =
        BackupReader.open(file).let { open ->
            BackupRestorer.restore(
                file,
                buildRestorePlan(open.manifest, open.inventory, selection = selection),
                destination,
                work,
            )
        }

    // ------------------------------------------------------------- the round trip

    @Test
    fun `every file an annotated document owns comes back byte for byte`() {
        val request = request()
        val result = restore(archive(request))

        assertEquals(BackupModule.entries, result.restored)
        assertEquals(0, result.mediaLost)
        assertEquals(5, result.mediaWritten)

        for (source in request.media) {
            val restored = File(mediaRoot, source.relativePath)
            assertTrue("${source.relativePath} did not come back", restored.isFile)
            assertTrue(
                "${source.relativePath} came back changed",
                source.file.readBytes().contentEquals(restored.readBytes()),
            )
        }
    }

    @Test
    fun `the document and its inserted image are both in the archive, under notes media`() {
        // The two files that are new since the PDF workspace, and the two that
        // nothing else in this suite would notice the loss of.
        val entries = ZipFile(archive()).use { zip -> zip.entries().toList().map { it.name } }

        assertTrue(entries.toString(), entries.contains("media/notes/$DocumentPath"))
        assertTrue(entries.toString(), entries.contains("media/notes/$AssetPath"))
        assertTrue(entries.contains("databases/orbit-notes.db"))
    }

    @Test
    fun `the manifest names and checksums every one of them`() {
        val manifest = BackupReader.open(archive()).manifest
        val paths = manifest.media.map { it.path }.toSet()

        assertEquals(5, manifest.media.size)
        for (relative in listOf(DocumentPath, AssetPath, ImagePath, VideoPath, ThumbPath)) {
            assertTrue(relative, paths.contains("media/notes/$relative"))
        }
        // A manifest entry with no checksum would make the damage checks below
        // vacuous, so the entries are confirmed to carry one.
        assertTrue(manifest.media.all { it.sha256.length == 64 })
    }

    @Test
    fun `the archive holds nothing but databases, notes media and the manifest`() {
        /*
         * The exclusion test. The model file is over a gigabyte and lives in
         * `filesDir/ai-models`; the local backup folder holds previous archives.
         * Either one being swept up would be found here rather than by a user
         * wondering why their backup is 1.3 GB.
         */
        val entries = ZipFile(archive()).use { zip -> zip.entries().toList().map { it.name } }
        val unexpected = entries.filterNot {
            it == BackupFormat.ManifestFileName ||
                it.startsWith("${BackupFormat.DatabaseDirectory}/") ||
                it.startsWith("${BackupFormat.NotesMediaDirectory}/")
        }
        assertTrue("unexpected archive members: $unexpected", unexpected.isEmpty())
    }

    // ------------------------------------------------------------ selective restore

    @Test
    fun `restoring Money alone leaves the document untouched`() {
        // The grouping question the audit asks: notes media must travel with the
        // Notes database and with nothing else. Restoring Money must not drop a
        // PDF next to a notes database that knows nothing about it.
        val result = restore(archive(), selection = setOf(BackupModule.MONEY))

        assertEquals(listOf(BackupModule.MONEY), result.restored)
        assertEquals(0, result.mediaWritten)
        assertFalse(File(mediaRoot, DocumentPath).exists())
        assertFalse(File(mediaRoot, AssetPath).exists())
        assertFalse(destination.databaseFile(BackupModule.NOTES).exists())
    }

    @Test
    fun `restoring Notes brings the database and every file it refers to`() {
        val result = restore(archive(), selection = setOf(BackupModule.NOTES))

        assertEquals(listOf(BackupModule.NOTES), result.restored)
        assertEquals(5, result.mediaWritten)
        assertTrue(File(mediaRoot, DocumentPath).isFile)
        assertTrue(File(mediaRoot, AssetPath).isFile)
        assertFalse(destination.databaseFile(BackupModule.MONEY).exists())
    }

    // ------------------------------------------------------------------- damage

    @Test
    fun `a damaged inserted image does not cost the document or the notes`() {
        /*
         * One corrupt asset must not take the whole restore with it. The note,
         * the document and every intact mark are worth more than the one image
         * that did not survive the trip, and the count is reported so the screen
         * can say so.
         */
        val file = archive()
        val open = BackupReader.open(file)
        val damaged = open.inventory.rewritten("media/notes/$AssetPath")

        val plan = buildRestorePlan(open.manifest, damaged)
        val result = BackupRestorer.restore(file, plan, destination, work)

        assertEquals(1, result.mediaLost)
        assertEquals(4, result.mediaWritten)
        assertTrue("the document was lost with the asset", File(mediaRoot, DocumentPath).isFile)
        assertTrue(destination.databaseFile(BackupModule.NOTES).isFile)
        assertFalse("a damaged asset was written anyway", File(mediaRoot, AssetPath).exists())
    }

    @Test
    fun `a missing source PDF leaves the note and its annotations restorable`() {
        // The attachment row survives and points at a file that is not there.
        // That is a document Orbit reports as unreadable when opened, which is
        // a far better outcome than refusing to restore the notes at all.
        val file = archive()
        val open = BackupReader.open(file)
        val plan = buildRestorePlan(open.manifest, open.inventory.without("media/notes/$DocumentPath"))
        val result = BackupRestorer.restore(file, plan, destination, work)

        assertEquals(1, result.mediaLost)
        assertTrue(destination.databaseFile(BackupModule.NOTES).isFile)
        assertTrue(File(mediaRoot, AssetPath).isFile)
        assertFalse(File(mediaRoot, DocumentPath).exists())
    }

    @Test
    fun `a corrupt notes database is refused without touching the media`() {
        val file = archive()
        val open = BackupReader.open(file)
        val plan = buildRestorePlan(
            open.manifest,
            open.inventory.rewritten("databases/orbit-notes.db"),
        )
        val notes = plan.modules.first { it.module == BackupModule.NOTES }
        assertFalse(notes.restorable)
        assertTrue(notes.problem is ModuleProblem.Corrupt)

        val result = BackupRestorer.restore(file, plan, destination, work)
        assertFalse(result.restored.contains(BackupModule.NOTES))
        // Media rides with the Notes module, so it stays behind with it rather
        // than landing beside a database that was never replaced.
        assertFalse(File(mediaRoot, DocumentPath).exists())
    }

    // ------------------------------------------------------------------ versions

    @Test
    fun `the notes schema recorded is the one the PDF workspace needs`() {
        // Pins the pairing that the rotation migration moved. A backup written
        // claiming an older number would be restored and then migrated forward,
        // which is fine; one claiming a newer number must be refused.
        val manifest = BackupReader.open(archive()).manifest
        val notes = manifest.entryFor(BackupModule.NOTES)!!
        assertEquals(BackupModule.NOTES.currentSchemaVersion, notes.schemaVersion)
    }

    @Test
    fun `a notes database from a newer Orbit is refused rather than half-read`() {
        val newer = request(
            modules = listOf(
                moduleSource(BackupModule.NOTES).copy(
                    schemaVersion = BackupModule.NOTES.currentSchemaVersion + 1,
                ),
            ),
        )
        val file = archive(newer, name = "newer.zip")
        val open = BackupReader.open(file)
        val plan = buildRestorePlan(open.manifest, open.inventory)
        val notes = plan.modules.first { it.module == BackupModule.NOTES }

        assertFalse(notes.restorable)
        assertEquals(
            ModuleProblem.NewerSchema(
                found = BackupModule.NOTES.currentSchemaVersion + 1,
                supported = BackupModule.NOTES.currentSchemaVersion,
            ),
            notes.problem,
        )
    }

    @Test
    fun `an older notes database restores, because migrations run forward`() {
        val older = request(
            modules = listOf(moduleSource(BackupModule.NOTES).copy(schemaVersion = 2)),
        )
        val file = archive(older, name = "older.zip")
        val open = BackupReader.open(file)
        val plan = buildRestorePlan(open.manifest, open.inventory)
        val notes = plan.modules.first { it.module == BackupModule.NOTES }

        assertTrue(notes.restorable)
        assertNull(notes.problem)
    }

    // ---------------------------------------------------------------- paths back

    @Test
    fun `every workspace path maps back to exactly where the note expects it`() {
        // `Attachment.relativePath` and `PdfAnnotation.imagePath` are both stored
        // relative to notes_media, so the archive prefix has to come off cleanly
        // or a restored note points at nothing.
        for (relative in listOf(DocumentPath, AssetPath, ImagePath, VideoPath, ThumbPath)) {
            val archived = BackupFormat.notesMediaPath(relative)
            assertTrue(archived, BackupFormat.isSafeArchivePath(archived))
            assertEquals(relative, BackupFormat.notesMediaRelativePath(archived))
        }
    }

    // ----------------------------------------------- the editor's own settings

    @Test
    fun `restoring Notes brings the editor's settings back with it`() {
        /*
         * `pdf_tool_settings` is a table inside `orbit-notes.db`, so this is the
         * claim: nothing extra was added to the archive for it, and it travels
         * because the database travels. The database is verified byte for byte,
         * so a settings row inside it cannot arrive different from how it left.
         *
         * Written as its own test rather than left implicit because the brief
         * asks for it, and because "the preferences are covered" is a sentence
         * someone should be able to find a test for.
         */
        val request = request()
        val notesDb = request.modules.first { it.module == BackupModule.NOTES }
        val result = restore(archive(request), selection = setOf(BackupModule.NOTES))

        assertEquals(listOf(BackupModule.NOTES), result.restored)
        val restored = destination.databaseFile(BackupModule.NOTES)
        assertTrue(
            "the notes database — and so the settings row in it — came back changed",
            notesDb.file.readBytes().contentEquals(restored.readBytes()),
        )
        // And no second settings file was smuggled into the archive for them.
        val entries = ZipFile(archive(request, name = "again.zip")).use { zip ->
            zip.entries().toList().map { it.name }
        }
        assertEquals(
            "a settings file was added to the archive; it belongs in the notes database",
            emptyList<String>(),
            entries.filter { it.contains("settings", ignoreCase = true) },
        )
    }

    @Test
    fun `restoring Money alone leaves the editor's settings exactly as they were`() {
        // Preferences live in the Notes database, so a Money-only restore must
        // not touch them — the user's pen does not change because they rolled
        // back their accounts.
        val existing = write(
            destination.databaseFile(BackupModule.NOTES),
            "the notes database, settings and all".toByteArray(),
        )
        val before = existing.readBytes()

        restore(archive(), selection = setOf(BackupModule.MONEY))

        assertTrue(
            "a Money-only restore rewrote the notes database",
            before.contentEquals(existing.readBytes()),
        )
    }

    @Test
    fun `a document already on the device is left where it is`() {
        // Imported PDFs are named with generated ids, so a file of the same name
        // is the same file. Rewriting 60MB of document to produce an identical
        // 60MB of document is a slower restore for no gain.
        val existing = write(File(mediaRoot, DocumentPath), "already here".toByteArray())
        val result = restore(archive())

        assertEquals(4, result.mediaWritten)
        assertEquals(1, result.mediaAlreadyPresent)
        assertEquals("already here", existing.readText())
    }
}
