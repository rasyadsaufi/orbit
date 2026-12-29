package com.squid.orbit.feature.backup.domain

import com.squid.orbit.core.json.JsonException
import com.squid.orbit.core.json.JsonValue
import com.squid.orbit.core.json.asArray
import com.squid.orbit.core.json.asLong
import com.squid.orbit.core.json.asObject
import com.squid.orbit.core.json.int
import com.squid.orbit.core.json.intOr
import com.squid.orbit.core.json.jsonArray
import com.squid.orbit.core.json.jsonObject
import com.squid.orbit.core.json.jsonOf
import com.squid.orbit.core.json.long
import com.squid.orbit.core.json.parseJson
import com.squid.orbit.core.json.required
import com.squid.orbit.core.json.string
import com.squid.orbit.core.json.stringOr
import com.squid.orbit.core.json.writeJson

/**
 * The manifest: what an archive claims to contain, and how to tell whether it
 * still does.
 *
 * It is written first into the archive and read before anything is unpacked,
 * because every question a restore has to answer — is this even an Orbit
 * backup, was it made by a newer version, which modules are in it, is the money
 * database intact, how many photos should there be — is answerable from this
 * file alone, without trusting a single byte of the rest.
 *
 * Nothing sensitive lives here. No note text, no transaction rows, no tokens, no
 * account names; only file paths, sizes, checksums and counts, plus the two
 * labels that say where a backup came from — the device's model and the display
 * name its owner chose. A manifest is the one part of a backup a person might
 * reasonably open in Drive to see what they have, so it is written to be
 * readable and built to say nothing they would mind reading over someone's
 * shoulder.
 */
data class BackupManifest(
    val formatVersion: Int,
    val createdAt: Long,
    val createdAtOffsetMinutes: Int,
    val app: AppStamp,
    val device: DeviceStamp,
    val modules: List<ModuleEntry>,
    val media: List<MediaEntry>,
    /**
     * The name the owner configured, or null if they never did.
     *
     * Carried so that restoring onto a new phone brings back the greeting along
     * with the data — the alternative is an app that has all your transactions
     * and still calls you "Owner". Optional on purpose: an archive written
     * before this field existed simply has no opinion, and one written after it
     * is still readable by a build that ignores it.
     */
    val displayName: String? = null,
) {
    /** Total size of everything the manifest accounts for. */
    val totalBytes: Long get() = modules.sumOf { it.sizeBytes } + media.sumOf { it.sizeBytes }

    /** Modules this build recognises, in a fixed order so the UI never shuffles. */
    val knownModules: List<BackupModule>
        get() = BackupModule.entries.filter { known -> modules.any { it.key == known.key } }

    /** Module keys in the file that this build has never heard of. */
    val unknownModuleKeys: List<String>
        get() = modules.map { it.key }.filter { BackupModule.fromKey(it) == null }

    fun entryFor(module: BackupModule): ModuleEntry? = modules.firstOrNull { it.key == module.key }

    /** When the backup was taken, as the clock read on the device that took it. */
    val stamp: CalendarStamp get() = CalendarStamp.of(createdAt, createdAtOffsetMinutes)
}

/**
 * Which Orbit wrote this.
 *
 * Recorded so a restore can say "this was made by version 0.3.0" rather than
 * leaving a person to guess why a file will not open.
 */
data class AppStamp(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
)

/**
 * Which device wrote this.
 *
 * [installId] is a random identifier this app generates for itself on first run
 * and keeps in its own database. It is not the IMEI, not the Android ID, not the
 * advertising ID and not anything tied to the hardware or the person — it exists
 * only so the sync engine can tell "this phone" from "some other phone", and it
 * dies when the app is uninstalled, which is exactly the lifetime that question
 * has.
 *
 * [label] is the device model as Android reports it, so a restore screen can say
 * "taken on Pixel 7" instead of a hex string.
 */
data class DeviceStamp(
    val installId: String,
    val label: String,
)

/**
 * One module's database inside the archive.
 *
 * [counts] is a small map of table name to row count — `{"accounts": 4,
 * "transactions": 812}`. It is not used to verify anything (the checksum does
 * that); it is there so the restore screen can tell a person what they are about
 * to overwrite, in the only terms that mean anything: "812 transactions".
 */
data class ModuleEntry(
    val key: String,
    val schemaVersion: Int,
    val path: String,
    val sizeBytes: Long,
    val sha256: String,
    val counts: Map<String, Long> = emptyMap(),
) {
    val module: BackupModule? get() = BackupModule.fromKey(key)
}

/** One media file inside the archive, keyed by its path relative to the archive root. */
data class MediaEntry(
    val path: String,
    val sizeBytes: Long,
    val sha256: String,
)

// ----------------------------------------------------------------- writing

fun BackupManifest.toJson(): JsonValue.Obj = jsonObject(
    "formatVersion" to jsonOf(formatVersion),
    "createdAt" to jsonOf(createdAt),
    "createdAtOffsetMinutes" to jsonOf(createdAtOffsetMinutes),
    "app" to jsonObject(
        "packageName" to jsonOf(app.packageName),
        "versionCode" to jsonOf(app.versionCode),
        "versionName" to jsonOf(app.versionName),
    ),
    "device" to jsonObject(
        "installId" to jsonOf(device.installId),
        "label" to jsonOf(device.label),
    ),
    "profile" to jsonObject(
        "displayName" to jsonOf(displayName.orEmpty()),
    ),
    "modules" to jsonArray(
        modules.map { entry ->
            jsonObject(
                "key" to jsonOf(entry.key),
                "schemaVersion" to jsonOf(entry.schemaVersion),
                "path" to jsonOf(entry.path),
                "sizeBytes" to jsonOf(entry.sizeBytes),
                "sha256" to jsonOf(entry.sha256),
                "counts" to JsonValue.Obj(
                    entry.counts.entries
                        .sortedBy { it.key }
                        .associateTo(LinkedHashMap()) { it.key to jsonOf(it.value) },
                ),
            )
        },
    ),
    "media" to jsonArray(
        media.map { entry ->
            jsonObject(
                "path" to jsonOf(entry.path),
                "sizeBytes" to jsonOf(entry.sizeBytes),
                "sha256" to jsonOf(entry.sha256),
            )
        },
    ),
)

fun BackupManifest.encode(): String = writeJson(toJson())

// ----------------------------------------------------------------- reading

/**
 * Reads a manifest, or throws [JsonException] saying which field was wrong.
 *
 * Validation here is not politeness, it is the gate: a manifest that passes this
 * is allowed to describe a restore over somebody's real data, so anything that
 * could not have been written by [encode] is rejected rather than repaired.
 * Unsafe archive paths, checksums that are not 64 hex characters, negative
 * sizes, repeated modules and repeated media paths all fail here, where the cost
 * is an error message, rather than later, where the cost is a file written
 * somewhere it should not be.
 *
 * The one thing it is *not* strict about is an unrecognised module key, which is
 * kept as-is. That is a newer Orbit's module, not damage, and the restore screen
 * can say so.
 */
fun parseBackupManifest(text: String): BackupManifest {
    val root = parseJson(text).asObject()

    val formatVersion = root.int("formatVersion")
    if (formatVersion < 1) throw JsonException("formatVersion must be at least 1")

    val createdAt = root.long("createdAt")
    if (createdAt <= 0L) throw JsonException("createdAt must be a positive timestamp")

    val offset = root.intOr("createdAtOffsetMinutes", 0)
    // Real UTC offsets run from -12:00 to +14:00; anything outside that is a
    // corrupted field, and a bad offset silently shifts every date on screen.
    if (offset !in -14 * 60..14 * 60) throw JsonException("createdAtOffsetMinutes out of range")

    val app = root.required("app").asObject().let {
        AppStamp(
            packageName = it.string("packageName"),
            versionCode = it.long("versionCode"),
            versionName = it.string("versionName"),
        )
    }

    val device = root.required("device").asObject().let {
        DeviceStamp(
            installId = it.string("installId"),
            label = it.stringOr("label", ""),
        )
    }

    // Absent in every archive written before this field existed, and blank when
    // the owner never set a name — both mean "no opinion", so both read as null
    // rather than as an empty greeting.
    val displayName = root["profile"]
        ?.takeIf { it != JsonValue.Null }
        ?.asObject()
        ?.stringOr("displayName", "")
        ?.takeIf { it.isNotBlank() }

    val modules = root.required("modules").asArray().map { item ->
        val fields = item.asObject()
        val key = fields.string("key")
        if (key.isBlank()) throw JsonException("a module has a blank key")
        ModuleEntry(
            key = key,
            schemaVersion = fields.int("schemaVersion").also {
                if (it < 1) throw JsonException("module '$key' has schemaVersion $it")
            },
            path = fields.string("path").requireSafePath("module '$key'"),
            sizeBytes = fields.long("sizeBytes").requireNotNegative("module '$key' size"),
            sha256 = fields.string("sha256").requireSha256("module '$key'"),
            counts = fields["counts"]?.takeIf { it != JsonValue.Null }?.asObject()
                ?.mapValues { (name, value) ->
                    value.asLong().requireNotNegative("count '$name'")
                }
                ?: emptyMap(),
        )
    }
    modules.duplicateOf { it.key }?.let { throw JsonException("module '$it' listed twice") }

    val media = root.required("media").asArray().map { item ->
        val fields = item.asObject()
        val path = fields.string("path").requireSafePath("media entry")
        MediaEntry(
            path = path,
            sizeBytes = fields.long("sizeBytes").requireNotNegative("media '$path' size"),
            sha256 = fields.string("sha256").requireSha256("media '$path'"),
        )
    }
    media.duplicateOf { it.path }?.let { throw JsonException("media path '$it' listed twice") }

    return BackupManifest(
        formatVersion = formatVersion,
        createdAt = createdAt,
        createdAtOffsetMinutes = offset,
        app = app,
        device = device,
        modules = modules,
        media = media,
        displayName = displayName,
    )
}

private fun String.requireSafePath(what: String): String {
    if (!BackupFormat.isSafeArchivePath(this)) {
        throw JsonException("$what has an unsafe path '$this'")
    }
    return this
}

private fun String.requireSha256(what: String): String {
    if (length != 64 || any { it !in '0'..'9' && it !in 'a'..'f' }) {
        throw JsonException("$what has a malformed sha256")
    }
    return this
}

private fun Long.requireNotNegative(what: String): Long {
    if (this < 0) throw JsonException("$what is negative")
    return this
}

private fun <T, K> List<T>.duplicateOf(selector: (T) -> K): K? {
    val seen = HashSet<K>()
    for (item in this) {
        val key = selector(item)
        if (!seen.add(key)) return key
    }
    return null
}
