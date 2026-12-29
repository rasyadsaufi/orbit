package com.squid.orbit.feature.backup.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The manifest.
 *
 * Two jobs, tested separately: it must round-trip without losing anything a
 * restore depends on, and it must refuse anything this app could not have
 * written. The second half of this file is almost all refusals, which is the
 * right proportion — the manifest is the only thing standing between a corrupt
 * or crafted archive and somebody's financial history.
 */
class BackupManifestTest {

    // ------------------------------------------------------------ round trip

    @Test
    fun `a manifest survives being written and read`() {
        val original = sampleManifest()
        assertEquals(original, parseBackupManifest(original.encode()))
    }

    @Test
    fun `nothing a restore needs is lost on the way`() {
        val restored = parseBackupManifest(sampleManifest().encode())

        assertEquals(BackupFormat.FormatVersion, restored.formatVersion)
        assertEquals(1_758_800_000_000L, restored.createdAt)
        assertEquals(480, restored.createdAtOffsetMinutes)
        assertEquals("com.squid.orbit", restored.app.packageName)
        assertEquals(1L, restored.app.versionCode)
        assertEquals("0.3.0", restored.app.versionName)
        assertEquals("9c1f4b2e6a734d18", restored.device.installId)
        assertEquals("Pixel 7", restored.device.label)

        val money = restored.entryFor(BackupModule.MONEY)!!
        assertEquals(4, money.schemaVersion)
        assertEquals("databases/orbit-money.db", money.path)
        assertEquals(204_800L, money.sizeBytes)
        assertEquals(sha('a'), money.sha256)
        assertEquals(mapOf("accounts" to 4L, "transactions" to 812L), money.counts)

        assertEquals(2, restored.media.size)
        assertEquals("media/notes/images/7f2a.jpg", restored.media[0].path)
        assertEquals(512_000L, restored.media[0].sizeBytes)
    }

    @Test
    fun `a manifest with no media at all is still a manifest`() {
        // A phone whose notes have no photos is not a broken backup.
        val original = sampleManifest(media = emptyList())
        val restored = parseBackupManifest(original.encode())
        assertEquals(original, restored)
        assertTrue(restored.media.isEmpty())
    }

    @Test
    fun `a single-module backup round-trips`() {
        // What "back up Money only" produces.
        val only = sampleManifest().modules.first { it.key == "money" }
        val original = sampleManifest(modules = listOf(only), media = emptyList())
        val restored = parseBackupManifest(original.encode())
        assertEquals(listOf(BackupModule.MONEY), restored.knownModules)
        assertNull(restored.entryFor(BackupModule.GYM))
    }

    @Test
    fun `an empty counts map is not a missing counts map`() {
        val original = sampleManifest()
        val restored = parseBackupManifest(original.encode())
        assertEquals(emptyMap<String, Long>(), restored.entryFor(BackupModule.GYM)!!.counts)
    }

    @Test
    fun `counts written by an older build that omitted them read as empty`() {
        val text = """
            {
              "formatVersion": 1,
              "createdAt": 1758800000000,
              "app": { "packageName": "com.squid.orbit", "versionCode": 1, "versionName": "0.2.0" },
              "device": { "installId": "abc" },
              "modules": [
                { "key": "notes", "schemaVersion": 1, "path": "databases/orbit-notes.db",
                  "sizeBytes": 10, "sha256": "${sha('c')}" }
              ],
              "media": []
            }
        """.trimIndent()
        val manifest = parseBackupManifest(text)
        assertEquals(emptyMap<String, Long>(), manifest.modules.single().counts)
        assertEquals(0, manifest.createdAtOffsetMinutes)
        assertEquals("", manifest.device.label)
    }

    // ------------------------------------------------------------- what it says

    @Test
    fun `it can add up what it is carrying`() {
        val manifest = sampleManifest()
        assertEquals(204_800L + 98_304L + 40_960L + 512_000L + 8_192L, manifest.totalBytes)
    }

    @Test
    fun `known modules come back in a fixed order, whatever order the file lists them`() {
        // So the restore screen never reshuffles between two backups.
        val shuffled = sampleManifest().let { it.copy(modules = it.modules.reversed()) }
        assertEquals(
            listOf(BackupModule.MONEY, BackupModule.GYM, BackupModule.NOTES),
            shuffled.knownModules,
        )
    }

    @Test
    fun `a module from a newer Orbit is carried, not discarded`() {
        val manifest = sampleManifest(
            modules = sampleManifest().modules + ModuleEntry(
                key = "habits",
                schemaVersion = 1,
                path = "databases/orbit-habits.db",
                sizeBytes = 1_024,
                sha256 = sha('f'),
            ),
        )
        val restored = parseBackupManifest(manifest.encode())
        assertEquals(listOf("habits"), restored.unknownModuleKeys)
        assertEquals(3, restored.knownModules.size)
        assertNull(restored.modules.first { it.key == "habits" }.module)
    }

    @Test
    fun `it reports the moment it was taken in the maker's own clock`() {
        assertEquals(CalendarStamp(2025, 9, 25, 19, 33, 20), sampleManifest().stamp)
    }

    @Test
    fun `the manifest holds nothing anyone would mind reading`() {
        // Paths, sizes, checksums and counts — no note text, no account names,
        // no amounts, and above all no tokens.
        val text = sampleManifest().encode().lowercase()
        listOf("token", "password", "secret", "refresh", "access_token", "email", "@")
            .forEach { assertTrue(it, !text.contains(it)) }
    }

    // ---------------------------------------------------------- the profile

    @Test
    fun `the display name survives the round trip`() {
        val named = sampleManifest().copy(displayName = "Taylor")
        assertEquals("Taylor", parseBackupManifest(named.encode()).displayName)
    }

    @Test
    fun `an archive with no name configured reads as no name`() {
        // Written by this build, by somebody who never set one.
        val anonymous = sampleManifest().copy(displayName = null)
        assertNull(parseBackupManifest(anonymous.encode()).displayName)
    }

    @Test
    fun `an archive written before the profile existed still parses`() {
        // The compatibility that matters: every backup taken so far has no
        // profile section at all, and must keep restoring. Written out by hand
        // rather than by deleting lines from a current manifest, because the
        // point is the shape the old build actually wrote.
        val beforeProfile = """
            {
              "formatVersion": 1,
              "createdAt": 1758800000000,
              "app": { "packageName": "com.squid.orbit", "versionCode": 1, "versionName": "0.3.0" },
              "device": { "installId": "abc", "label": "Pixel 7" },
              "modules": [],
              "media": []
            }
        """.trimIndent()
        val parsed = parseBackupManifest(beforeProfile)
        assertNull(parsed.displayName)
        assertEquals("Pixel 7", parsed.device.label)
    }

    @Test
    fun `a blank name in the file reads as none, not as an empty greeting`() {
        val text = sampleManifest().copy(displayName = null).encode()
        assertTrue(text.contains("\"profile\""))
        assertNull(parseBackupManifest(text).displayName)
    }

    @Test
    fun `the manifest still holds nothing anyone would mind reading`() {
        // A chosen display name sits beside the device model, and nothing else
        // personal joins it.
        val text = sampleManifest().copy(displayName = "Taylor").encode().lowercase()
        listOf("token", "password", "secret", "refresh", "access_token", "email", "@")
            .forEach { assertTrue(it, !text.contains(it)) }
    }

    // -------------------------------------------------------------- refusals

    private fun manifestWith(vararg replace: Pair<String, String>): String {
        var text = sampleManifest().encode()
        replace.forEach { (from, to) ->
            if (!text.contains(from)) throw AssertionError("test setup: '$from' not in the manifest")
            text = text.replace(from, to)
        }
        return text
    }

    @Test
    fun `a file that is not JSON at all is refused`() {
        rejected { parseBackupManifest("") }
        rejected { parseBackupManifest("not a backup") }
        rejected { parseBackupManifest("PK\u0003\u0004") }
    }

    @Test
    fun `a JSON document that is not an object is refused`() {
        rejectedBecause("expected an object") { parseBackupManifest("[]") }
        rejectedBecause("expected an object") { parseBackupManifest("\"orbit\"") }
    }

    @Test
    fun `a missing required section names itself`() {
        rejectedBecause("missing field 'modules'") {
            parseBackupManifest(manifestWith("\"modules\"" to "\"parts\""))
        }
        rejectedBecause("missing field 'app'") {
            parseBackupManifest(manifestWith("\"app\"" to "\"application\""))
        }
        rejectedBecause("missing field 'createdAt'") {
            parseBackupManifest(manifestWith("\"createdAt\":" to "\"takenAt\":"))
        }
        rejectedBecause("missing field 'installId'") {
            parseBackupManifest(manifestWith("\"installId\"" to "\"deviceId\""))
        }
    }

    @Test
    fun `a malformed checksum is refused`() {
        // Truncated, upper-case, non-hex and empty all mean the same thing:
        // this was not written by the code that writes checksums.
        rejectedBecause("malformed sha256") {
            parseBackupManifest(manifestWith(sha('a') to "abc123"))
        }
        rejectedBecause("malformed sha256") {
            parseBackupManifest(manifestWith(sha('a') to sha('A')))
        }
        rejectedBecause("malformed sha256") {
            parseBackupManifest(manifestWith(sha('a') to "z".repeat(64)))
        }
        rejectedBecause("malformed sha256") {
            parseBackupManifest(manifestWith(sha('d') to ""))
        }
    }

    @Test
    fun `the failing entry is named, not just the failure`() {
        rejectedBecause("module 'money'") {
            parseBackupManifest(manifestWith(sha('a') to "abc123"))
        }
        rejectedBecause("media 'media/notes/images/7f2a.jpg'") {
            parseBackupManifest(manifestWith(sha('d') to "abc123"))
        }
    }

    @Test
    fun `an unsafe path anywhere in the manifest is refused`() {
        rejectedBecause("unsafe path") {
            parseBackupManifest(
                manifestWith("databases/orbit-money.db" to "../../shared_prefs/auth.xml"),
            )
        }
        rejectedBecause("unsafe path") {
            parseBackupManifest(
                manifestWith("media/notes/images/7f2a.jpg" to "/sdcard/evil.jpg"),
            )
        }
    }

    @Test
    fun `a negative size is refused`() {
        rejectedBecause("is negative") {
            parseBackupManifest(manifestWith("\"sizeBytes\": 204800" to "\"sizeBytes\": -1"))
        }
    }

    @Test
    fun `a negative count is refused`() {
        rejectedBecause("is negative") {
            parseBackupManifest(manifestWith("\"transactions\": 812" to "\"transactions\": -812"))
        }
    }

    @Test
    fun `a nonsense timestamp is refused`() {
        rejectedBecause("positive timestamp") {
            parseBackupManifest(manifestWith("\"createdAt\": 1758800000000" to "\"createdAt\": 0"))
        }
        rejectedBecause("positive timestamp") {
            parseBackupManifest(manifestWith("\"createdAt\": 1758800000000" to "\"createdAt\": -5"))
        }
    }

    @Test
    fun `an impossible UTC offset is refused`() {
        // A bad offset does not corrupt data, it quietly moves every date on
        // screen — which is worse, because nobody notices.
        rejectedBecause("out of range") {
            parseBackupManifest(
                manifestWith("\"createdAtOffsetMinutes\": 480" to "\"createdAtOffsetMinutes\": 5000"),
            )
        }
        rejectedBecause("out of range") {
            parseBackupManifest(
                manifestWith("\"createdAtOffsetMinutes\": 480" to "\"createdAtOffsetMinutes\": -900"),
            )
        }
    }

    @Test
    fun `a format version below one is refused`() {
        rejectedBecause("formatVersion") {
            parseBackupManifest(manifestWith("\"formatVersion\": 1" to "\"formatVersion\": 0"))
        }
    }

    @Test
    fun `a schema version below one is refused`() {
        rejectedBecause("schemaVersion") {
            parseBackupManifest(manifestWith("\"schemaVersion\": 4" to "\"schemaVersion\": 0"))
        }
    }

    @Test
    fun `a module listed twice is refused`() {
        // Two answers to "which file is Money's database" is one answer too many.
        rejectedBecause("module 'gym' listed twice") {
            parseBackupManifest(manifestWith("\"key\": \"notes\"" to "\"key\": \"gym\""))
        }
    }

    @Test
    fun `a media path listed twice is refused`() {
        rejectedBecause("listed twice") {
            parseBackupManifest(
                manifestWith("media/notes/thumbs/7f2a.jpg" to "media/notes/images/7f2a.jpg"),
            )
        }
    }

    @Test
    fun `a blank module key is refused`() {
        rejectedBecause("blank key") {
            parseBackupManifest(manifestWith("\"key\": \"money\"" to "\"key\": \"  \""))
        }
    }

    @Test
    fun `a field of the wrong type is refused`() {
        rejectedBecause("expected a number") {
            parseBackupManifest(
                manifestWith("\"createdAt\": 1758800000000" to "\"createdAt\": \"yesterday\""),
            )
        }
        rejectedBecause("expected a string") {
            parseBackupManifest(manifestWith("\"versionName\": \"0.3.0\"" to "\"versionName\": 3"))
        }
        val mediaIsAString = sampleManifest(media = emptyList()).encode()
            .replace("\"media\": []", "\"media\": \"none\"")
        rejectedBecause("expected an array") { parseBackupManifest(mediaIsAString) }
    }

    @Test
    fun `a truncated manifest is refused`() {
        // Exactly what a half-finished upload leaves behind.
        val full = sampleManifest().encode()
        rejected { parseBackupManifest(full.substring(0, full.length / 2)) }
        rejected { parseBackupManifest(full.dropLast(1)) }
    }
}
