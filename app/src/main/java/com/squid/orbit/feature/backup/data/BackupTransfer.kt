package com.squid.orbit.feature.backup.data

import com.squid.orbit.feature.backup.domain.BackupModule
import java.io.File
import java.util.zip.ZipFile

enum class BackupStage(val label: String) {
    CONNECTING("Connecting to Drive"),
    SNAPSHOT("Taking database snapshots"),
    ARCHIVING("Building ZIP"),
    UPLOADING("Uploading to Drive"),
    FINALIZING("Recording backup"),
}

data class BackupTransfer(
    val stage: BackupStage,
    val transferredBytes: Long = 0,
    val totalBytes: Long = 0,
)

/** Log category totals only. Entry names can contain private information. */
internal fun archiveBreakdown(archive: File): String = ZipFile(archive).use { zip ->
    val databases = BackupModule.entries.associateBy { "databases/${it.databaseName}" }
    val categories = setOf("images", "videos", "thumbs", "pdf", "pdf_assets")
    val entries = zip.entries().asSequence().filterNot { it.isDirectory }.groupBy {
        val path = it.name
        when {
            path in databases -> databases.getValue(path).name
            path.startsWith("media/notes/") -> path.removePrefix("media/notes/")
                .substringBefore('/').takeIf { it in categories } ?: "other-media"
            else -> "metadata"
        }
    }
    entries.toSortedMap().entries.joinToString(", ") { (category, files) ->
        "$category=${files.sumOf { it.compressedSize }} compressed bytes" +
            " (${files.sumOf { it.size }} original; ${files.size} entries)"
    }
}
