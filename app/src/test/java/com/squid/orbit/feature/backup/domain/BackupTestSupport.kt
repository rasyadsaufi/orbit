package com.squid.orbit.feature.backup.domain

import com.squid.orbit.core.json.JsonException

/**
 * Shared scaffolding for the backup tests.
 *
 * The exception helper is written here rather than reached for from JUnit so
 * that every rejection test can also assert *what the message says*. A parser
 * that refuses a bad manifest with "error" is only half as useful as one that
 * refuses it with "module 'money' has a malformed sha256", and the second is the
 * one a person can act on — so the message is part of the behaviour under test.
 */
internal fun rejected(block: () -> Unit): JsonException {
    val thrown = try {
        block()
        null
    } catch (e: JsonException) {
        e
    }
    return thrown ?: throw AssertionError("expected this to be rejected, but it was accepted")
}

/** Asserts that a rejection explains itself in terms the caller can recognise. */
internal fun rejectedBecause(fragment: String, block: () -> Unit) {
    val message = rejected(block).message.orEmpty()
    if (!message.contains(fragment)) {
        throw AssertionError("expected the failure to mention '$fragment', but it said '$message'")
    }
}

/** A hex string of the right shape, so size tests are not checksum tests. */
internal fun sha(seed: Char): String = seed.toString().repeat(64)

internal fun sampleManifest(
    modules: List<ModuleEntry> = listOf(
        ModuleEntry(
            key = "money",
            schemaVersion = 4,
            path = "databases/orbit-money.db",
            sizeBytes = 204_800,
            sha256 = sha('a'),
            counts = mapOf("accounts" to 4L, "transactions" to 812L),
        ),
        ModuleEntry(
            key = "gym",
            schemaVersion = 3,
            path = "databases/orbit-gym.db",
            sizeBytes = 98_304,
            sha256 = sha('b'),
        ),
        ModuleEntry(
            key = "notes",
            schemaVersion = 1,
            path = "databases/orbit-notes.db",
            sizeBytes = 40_960,
            sha256 = sha('c'),
        ),
    ),
    media: List<MediaEntry> = listOf(
        MediaEntry("media/notes/images/7f2a.jpg", 512_000, sha('d')),
        MediaEntry("media/notes/thumbs/7f2a.jpg", 8_192, sha('e')),
    ),
): BackupManifest = BackupManifest(
    formatVersion = BackupFormat.FormatVersion,
    createdAt = 1_758_800_000_000L,
    createdAtOffsetMinutes = 480,
    app = AppStamp("com.squid.orbit", 1L, "0.3.0"),
    device = DeviceStamp(installId = "9c1f4b2e6a734d18", label = "Pixel 7"),
    modules = modules,
    media = media,
)

/** An archive that contains exactly what the manifest says, undamaged. */
internal fun intactInventory(manifest: BackupManifest): ArchiveInventory = ArchiveInventory.of(
    manifest.modules.map { ArchiveEntryInfo(it.path, it.sizeBytes, it.sha256) } +
        manifest.media.map { ArchiveEntryInfo(it.path, it.sizeBytes, it.sha256) },
)

/** The same archive, with one path altered — missing, resized or rewritten. */
internal fun ArchiveInventory.without(path: String): ArchiveInventory =
    ArchiveInventory(entries - path)

internal fun ArchiveInventory.resized(path: String, sizeBytes: Long): ArchiveInventory =
    ArchiveInventory(entries + (path to entries.getValue(path).copy(sizeBytes = sizeBytes)))

internal fun ArchiveInventory.rewritten(path: String): ArchiveInventory =
    ArchiveInventory(entries + (path to entries.getValue(path).copy(sha256 = sha('9'))))

internal fun ArchiveInventory.plus(path: String): ArchiveInventory =
    ArchiveInventory(entries + (path to ArchiveEntryInfo(path, 1L, sha('0'))))
