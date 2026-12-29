package com.squid.orbit.feature.notes.ui.share

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.squid.orbit.feature.notes.data.Attachment
import com.squid.orbit.feature.notes.domain.BringList
import com.squid.orbit.feature.notes.domain.NoteBlockType
import com.squid.orbit.feature.notes.domain.NoteSegment
import com.squid.orbit.feature.notes.domain.parseNoteContent
import com.squid.orbit.feature.notes.ui.components.NotesOptionRow
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class NotesExport(
    val name: String,
    val mime: String,
    val label: String = name,
    val write: suspend (File) -> Unit,
)

internal data class NotesShareSelection(
    val title: String,
    val text: String = "",
    val files: List<NotesExport> = emptyList(),
)

internal fun originalExport(attachment: Attachment, file: File?): NotesExport {
    val extension = file?.extension.orEmpty()
    val fallback = if (extension.isEmpty()) "attachment" else "attachment.$extension"
    val name = attachment.displayName.trim().ifBlank { fallback }
    val mime = if (attachment.isPdf) "application/pdf" else {
        attachment.mimeType.ifBlank {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.lowercase())
                ?: if (attachment.isVideo) "video/*" else "image/*"
        }
    }
    return NotesExport(name, mime) { output ->
        check(file?.isFile == true) { "The original file is missing." }
        file.inputStream().use { input ->
            output.outputStream().use { copyExport(input, it) }
        }
    }
}

internal fun noteShareText(body: String): String = parseNoteContent(body).joinToString("\n") { segment ->
    when (segment) {
        is NoteSegment.Bring -> bringShareText(segment.list)
        is NoteSegment.Lines -> segment.blocks.joinToString("\n") { block ->
            when (block.type) {
                NoteBlockType.PLAIN -> block.text
                NoteBlockType.BULLET -> "• ${block.text}"
                NoteBlockType.NUMBERED -> "${block.number}. ${block.text}"
                NoteBlockType.CHECKLIST -> checkedLine(block.checked, block.text)
            }
        }
    }
}.trim()

internal fun bringShareText(list: BringList): String =
    (listOf(list.displayTitle) + list.items.map { checkedLine(it.checked, it.text) }).joinToString("\n")

private fun checkedLine(checked: Boolean, text: String) = if (checked) "[x] $text" else "[ ] $text"

private suspend fun copyExport(input: InputStream, output: OutputStream) {
    val buffer = ByteArray(128 * 1024)
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = input.read(buffer)
        if (count < 0) return
        output.write(buffer, 0, count)
    }
}

internal fun exportName(name: String): String {
    val clean = name.substringAfterLast('/').substringAfterLast('\\')
        .filterNot { it.isISOControl() }.trim().trimStart('.').ifBlank { "attachment" }
    if (clean.length <= 70) return clean
    val suffix = clean.substringAfterLast('.', "").takeIf { it.length in 1..10 }
    return if (suffix == null) clean.take(70) else clean.take(69 - suffix.length) + ".$suffix"
}

private fun exportRoot(context: Context) = File(context.cacheDir, "notes-share")

private suspend fun stage(context: Context, export: NotesExport): File {
    val root = exportRoot(context)
    val expiry = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
    root.listFiles()?.filter { it.lastModified() < expiry }?.forEach { it.deleteRecursively() }
    val folder = File(root, UUID.randomUUID().toString())
    check(folder.mkdirs()) { "Couldn't prepare the export folder." }
    val output = File(folder, exportName(export.name))
    try {
        export.write(output)
        currentCoroutineContext().ensureActive()
        check(output.isFile && output.length() > 0) { "The exported file is empty." }
        return output
    } catch (failure: Throwable) {
        folder.deleteRecursively()
        throw failure
    }
}

@Composable
internal fun NotesShareHost(
    selection: NotesShareSelection?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var chosen by remember(selection) { mutableStateOf<NotesExport?>(null) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val path = pending
        pending = null
        val destination = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && path != null && destination != null) {
            job = scope.launch {
                status = "Saving file…"
                try {
                    withContext(Dispatchers.IO) {
                        val file = File(path).canonicalFile
                        check(file.parentFile?.parentFile == exportRoot(context).canonicalFile)
                        file.inputStream().use { input ->
                            val output = context.contentResolver.openOutputStream(destination)
                                ?: error("Couldn't open the chosen location.")
                            output.use { copyExport(input, it) }
                        }
                    }
                    Toast.makeText(context, "File saved", Toast.LENGTH_SHORT).show()
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    error = failure.message ?: "Couldn't save the file."
                } finally {
                    status = null
                }
            }
        }
    }
    fun perform(export: NotesExport, saveToDevice: Boolean, caption: String) {
        onDismiss()
        job = scope.launch {
            status = "Preparing file…"
            try {
                val file = withContext(Dispatchers.IO) { stage(context, export) }
                if (saveToDevice) {
                    pending = file.absolutePath
                    save.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        type = export.mime.takeUnless { it.endsWith("/*") } ?: "application/octet-stream"
                        addCategory(Intent.CATEGORY_OPENABLE)
                        putExtra(Intent.EXTRA_TITLE, file.name)
                    })
                } else {
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.notes-share", file)
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = export.mime
                        putExtra(Intent.EXTRA_STREAM, uri)
                        if (caption.isNotBlank()) putExtra(Intent.EXTRA_TEXT, caption)
                        clipData = ClipData.newUri(context.contentResolver, file.name, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, null))
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                pending = null
                error = failure.message ?: "Couldn't export the file."
            } finally {
                status = null
            }
        }
    }
    if (selection != null) {
        val file = chosen ?: selection.files.singleOrNull()?.takeIf { selection.text.isBlank() }
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(file?.label ?: selection.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (file != null) {
                        NotesOptionRow(Icons.Rounded.Share, "Share file", onClick = {
                            perform(file, false, selection.text)
                        })
                        NotesOptionRow(Icons.Rounded.Download, "Save to device", onClick = {
                            perform(file, true, "")
                        })
                    } else {
                        if (selection.text.isNotBlank()) {
                            NotesOptionRow(Icons.Rounded.Download, "Save text to device", onClick = {
                                val textFile = NotesExport("Orbit note.txt", "text/plain") {
                                    it.writeText(selection.text)
                                }
                                perform(textFile, true, "")
                            })
                            NotesOptionRow(Icons.Rounded.Share, "Share text", onClick = {
                                onDismiss()
                                try {
                                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, selection.text)
                                    }, null))
                                } catch (failure: Exception) {
                                    error = failure.message ?: "Couldn't share the text."
                                }
                            })
                        }
                        for (option in selection.files) {
                            NotesOptionRow(Icons.Rounded.Share, option.label, onClick = { chosen = option })
                        }
                    }
                    Text("The receiving app controls how shared content is stored.")
                }
            },
            confirmButton = {
                TextButton(onClick = { if (chosen != null) chosen = null else onDismiss() }) {
                    Text(if (chosen != null) "Back" else "Close")
                }
            },
        )
    }
    status?.let { message ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(message) },
            text = { CircularProgressIndicator() },
            confirmButton = {
                if (message != "Saving file…") {
                    TextButton(onClick = { job?.cancel() }) { Text("Cancel") }
                }
            },
        )
    }
    error?.let { message ->
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text("Export unavailable") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { error = null }) { Text("Close") } },
        )
    }
}






