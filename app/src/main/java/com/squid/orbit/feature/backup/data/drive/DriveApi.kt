package com.squid.orbit.feature.backup.data.drive

import com.squid.orbit.core.json.JsonException
import com.squid.orbit.core.json.JsonValue
import com.squid.orbit.core.json.asArray
import com.squid.orbit.core.json.asObject
import com.squid.orbit.core.json.jsonArray
import com.squid.orbit.core.json.jsonObject
import com.squid.orbit.core.json.jsonOf
import com.squid.orbit.core.json.parseJson
import com.squid.orbit.core.json.string
import com.squid.orbit.core.json.stringOr
import com.squid.orbit.core.json.writeJson
import com.squid.orbit.feature.backup.domain.BackupCancelledException
import com.squid.orbit.feature.backup.domain.BackupFormat
import com.squid.orbit.feature.backup.domain.BackupProgress
import com.squid.orbit.feature.backup.domain.CalendarStamp
import com.squid.orbit.feature.backup.domain.CloudBackupMissingException
import com.squid.orbit.feature.backup.domain.CloudException
import com.squid.orbit.feature.backup.domain.CloudFolderMissingException
import com.squid.orbit.feature.backup.domain.CloudOutOfSpaceException
import com.squid.orbit.feature.backup.domain.CloudSignInRequiredException
import com.squid.orbit.feature.backup.domain.CloudUnavailableException
import com.squid.orbit.feature.backup.domain.StoredBackup
import java.io.File
import java.io.IOException

/**
 * Google Drive, as five operations.
 *
 * Find or make the `Orbit Backups` folder, list what is in it, put a ZIP
 * in, take a ZIP out, delete one. That is the entire relationship: Drive is a
 * place to keep a file. It is never asked what is inside a backup, never asked
 * to reconcile anything, and never told about Money, Gym or Notes.
 *
 * ## `drive.file`, and what it means for the folder
 *
 * Orbit requests only `drive.file`, which grants access to files **this app
 * created** and nothing else. Orbit cannot see the person's documents, photos,
 * or another app's files — it could not list them if it tried.
 *
 * The consequence worth knowing: [findOrCreateFolder] searches for the folder
 * among files this app created, which is why a reinstall on a new phone finds
 * the same folder and the same backups. If Drive access were revoked and
 * re-granted, the old folder could become invisible to the app and a new one
 * would be made beside it — the old backups would still be in the person's
 * Drive, still openable by them, just no longer listed here. That is the price
 * of the narrow scope, and it is the right trade: the alternative is asking for
 * the run of somebody's entire Drive to back up a 40MB zip.
 *
 * ## No parsing of anything but Drive's own answers
 *
 * Responses go through the same strict [parseJson] the manifest uses. A reply
 * that is not the shape Drive documents is an error, not something to guess at.
 */
class DriveApi(
    private val transport: DriveTransport,
    private val tokens: DriveTokenSource,
    private val diagnostic: (String) -> Unit = {},
    /** Injected so tests do not spend real seconds waiting out a backoff. */
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
) {

    /**
     * The id of the backups folder, creating it if this app has not made one.
     *
     * Deliberately searches before creating. Running twice must not leave two
     * folders, and after a reinstall the search is what reconnects the new
     * install to the existing backups.
     */
    fun findOrCreateFolder(): String {
        val query = listOf(
            "name = '${BackupFormat.DriveFolderName.replace("'", "\\'")}'",
            "mimeType = '$FolderMimeType'",
            "trashed = false",
        ).joinToString(" and ")

        val found = json(
            DriveRequest(
                method = "GET",
                url = "$FilesUrl?q=${encode(query)}&fields=${encode("files(id,name)")}" +
                    "&spaces=drive&pageSize=10",
            ),
        ).asObject()

        (found["files"]?.asArray() ?: emptyList())
            .firstOrNull()
            ?.let { return it.asObject().string("id") }

        val created = json(
            DriveRequest(
                method = "POST",
                url = "$FilesUrl?fields=${encode("id")}",
                headers = mapOf("Content-Type" to "application/json; charset=UTF-8"),
                body = writeJson(
                    jsonObject(
                        "name" to jsonOf(BackupFormat.DriveFolderName),
                        "mimeType" to jsonOf(FolderMimeType),
                        // "root" is My Drive. A backup folder buried somewhere
                        // the person will not stumble across is a backup folder
                        // they will not think to look in.
                        "parents" to jsonArray(listOf(jsonOf("root"))),
                    ),
                ),
            ),
        ).asObject()

        return created.string("id")
    }

    /** Everything in the folder, newest first. */
    fun list(folderId: String): List<StoredBackup> {
        val backups = mutableListOf<StoredBackup>()
        var pageToken: String? = null

        do {
            val query = "'$folderId' in parents and trashed = false"
            val url = buildString {
                append(FilesUrl)
                append("?q=").append(encode(query))
                append("&fields=").append(
                    encode("nextPageToken,files(id,name,size,createdTime,modifiedTime)"),
                )
                append("&orderBy=").append(encode("createdTime desc"))
                append("&spaces=drive&pageSize=200")
                if (pageToken != null) append("&pageToken=").append(encode(pageToken!!))
            }

            val page = json(DriveRequest(method = "GET", url = url)).asObject()
            (page["files"]?.asArray() ?: emptyList()).forEach { item ->
                val fields = item.asObject()
                val name = fields.string("name")
                backups += StoredBackup(
                    id = fields.string("id"),
                    name = name,
                    // Drive reports size as a string, because JSON numbers are
                    // doubles and a file can be bigger than one holds exactly.
                    sizeBytes = fields.stringOr("size", "0").toLongOrNull() ?: 0L,
                    createdAt = createdAtOf(name, fields.stringOr("createdTime", "")),
                )
            }
            pageToken = page["nextPageToken"]?.let { value ->
                (value as? JsonValue.Str)?.value
            }
        } while (pageToken != null)

        return backups.sortedByDescending { it.createdAt }
    }

    /** One generated file ID is reused if the session expires or a response is lost. */
    fun upload(
        folderId: String,
        name: String,
        file: File,
        progress: BackupProgress,
        isCancelled: () -> Boolean,
    ): StoredBackup {
        val total = file.length()
        if (total <= 0) throw CloudException("There is no archive to upload")
        val started = System.nanoTime()
        fun checkActive() {
            if (isCancelled()) throw BackupCancelledException()
            if (System.nanoTime() - started >= UploadBudgetNanos) {
                // The last request may already have committed. Avoid starting a new
                // archive through WorkManager when the outcome is unknown.
                throw CloudException("The Drive upload exceeded its time limit. Check Drive before retrying.")
            }
        }

        checkActive()
        progress.onProgress(0, total)
        diagnostic("reserving Drive file ID (total=$total)")
        val generated = uploadControl(::checkActive) {
            json(DriveRequest("GET", "$FilesUrl/generateIds?count=1&space=drive")).asObject()
        }
        val fileId = (generated["ids"]?.asArray()?.singleOrNull() as? JsonValue.Str)?.value
            ?: throw CloudException("Drive did not reserve a backup ID")

        fun completed(response: DriveResponse): StoredBackup {
            val fields = parseJson(response.body).asObject()
            val uploadedName = fields.stringOr("name", name)
            if (fields.string("id") != fileId || fields.stringOr("size", "").toLongOrNull() != total) {
                throw CloudException("Drive returned unexpected backup metadata. Check Drive before retrying.")
            }
            diagnostic("Drive confirmed $total bytes")
            progress.onProgress(total, total)
            return StoredBackup(fileId, uploadedName, total, createdAtOf(uploadedName, fields.stringOr("createdTime", "")))
        }

        fun existing(): StoredBackup? = try {
            uploadControl(::checkActive) {
                val response = request(
                    DriveRequest("GET", "$FilesUrl/${encode(fileId)}?fields=${encode(UploadFields)}"),
                    allowMissing = true,
                )
                if (response.code == 404) null else completed(response)
            }
        } catch (e: CloudUnavailableException) {
            throw CloudException("Drive could not verify this backup. Check Drive before retrying.", e)
        }

        val open = DriveRequest(
            method = "POST",
            url = "$UploadUrl?uploadType=resumable&fields=${encode(UploadFields)}",
            headers = mapOf(
                "Content-Type" to "application/json; charset=UTF-8",
                "X-Upload-Content-Type" to BackupFormat.MimeType,
                "X-Upload-Content-Length" to total.toString(),
            ),
            body = writeJson(
                jsonObject(
                    "id" to jsonOf(fileId),
                    "name" to jsonOf(name),
                    "mimeType" to jsonOf(BackupFormat.MimeType),
                    "parents" to jsonArray(listOf(jsonOf(folderId))),
                ),
            ),
        )
        var restarts = 0
        while (true) {
            diagnostic("opening upload session (restart=$restarts)")
            val opened = try {
                uploadControl(::checkActive) {
                    request(open, folderMissingOn404 = restarts == 0, allowConflict = true)
                }
            } catch (e: CloudUnavailableException) {
                if (restarts == 0) throw e
                throw CloudException("The Drive upload could not reopen its session. Check Drive before retrying.", e)
            }
            if (opened.code == 409) {
                return existing() ?: throw CloudException("Drive reserved this backup but did not confirm it")
            }
            val session = opened.header("Location")
                ?.takeIf { it.startsWith("https://", ignoreCase = true) }
                ?: throw CloudException("Drive did not open an upload session")
            diagnostic("session opened (restart=$restarts, total=$total)")
            var offset = 0L
            var retries = 0
            var probe = false
            while (true) {
                checkActive()
                val count = minOf(UploadChunkBytes, total - offset)
                val response = try {
                    if (probe || count == 0L) {
                        transport.call(
                            DriveRequest("PUT", session, mapOf("Content-Range" to "bytes */$total"), body = ""),
                        )
                    } else {
                        transport.sendFile(
                            DriveRequest(
                                "PUT", session,
                                mapOf(
                                    "Content-Type" to BackupFormat.MimeType,
                                    "Content-Range" to "bytes $offset-${offset + count - 1}/$total",
                                ),
                            ),
                            file, offset, count, isCancelled,
                        )
                    }
                } catch (e: BackupCancelledException) {
                    throw e
                } catch (e: IOException) {
                    diagnostic("upload transfer interrupted at confirmed byte $offset (${e.javaClass.simpleName})")
                    null
                }
                when {
                    response?.isSuccess == true -> return completed(response)
                    response?.code == 409 -> return existing()
                        ?: throw CloudException("Drive did not confirm the conflicting backup")
                    response?.code == 404 || response?.code == 410 -> {
                        diagnostic("upload session expired at confirmed byte $offset")
                        existing()?.let { return it }
                        if (restarts >= MaxSessionRestarts) {
                            throw CloudException("Drive repeatedly expired the upload session")
                        }
                        restarts++
                        backoff(restarts, response, ::checkActive)
                        progress.onProgress(0, total)
                        break
                    }
                    response?.code == 308 -> {
                        val next = confirmedOffset(response, total)
                        if (next < offset || (!probe && next > offset + count)) {
                            throw CloudException("Drive returned an inconsistent upload range")
                        }
                        if (next > offset) {
                            offset = next
                            if (offset < total) progress.onProgress(offset, total)
                            retries = 0
                        } else if (probe && offset < total) {
                            // The probe confirms we can resend the uncommitted range.
                        } else {
                            retries++
                            if (retries > MaxUploadRetries) {
                                return existing() ?: throw CloudException("Drive stopped confirming upload progress")
                            }
                            backoff(retries, response, ::checkActive)
                        }
                        probe = false
                    }
                    response == null || response.isUploadTemporary() -> {
                        retries++
                        if (retries > MaxUploadRetries) {
                            return existing() ?: throw CloudException(
                                "Drive could not confirm the upload after retries. Check Drive before retrying.",
                            )
                        }
                        diagnostic("upload recovery $retries at confirmed byte $offset (HTTP ${response?.code ?: 0})")
                        backoff(retries, response, ::checkActive)
                        probe = true
                    }
                    else -> throw errorFor(response)
                }
            }
        }
    }

    private fun confirmedOffset(response: DriveResponse, total: Long): Long {
        val range = response.header("Range") ?: return 0
        val last = UploadRange.matchEntire(range.trim())?.groupValues?.get(1)?.toLongOrNull()
            ?: throw CloudException("Drive returned an invalid upload range")
        if (last !in 0 until total) throw CloudException("Drive confirmed bytes outside the archive")
        return last + 1
    }

    private fun <T> uploadControl(checkActive: () -> Unit, block: () -> T): T {
        for (retry in 0..MaxUploadRetries) {
            checkActive()
            try {
                return block()
            } catch (e: CloudUnavailableException) {
                if (retry == MaxUploadRetries) throw e
                backoff(retry + 1, null, checkActive)
            }
        }
        error("Unreachable retry state")
    }

    private fun backoff(retry: Int, response: DriveResponse?, checkActive: () -> Unit) {
        val requested = response?.header("Retry-After")?.toLongOrNull()?.coerceIn(0, 60)
        var remaining = maxOf(FirstBackoffMillis shl (retry - 1), (requested ?: 0) * 1_000)
        while (remaining > 0) {
            checkActive()
            val step = minOf(remaining, 1_000)
            sleep(step)
            remaining -= step
        }
    }

    private fun DriveResponse.isUploadTemporary(): Boolean =
        code == 408 || isTemporary() ||
            (code == 403 && reasonIn(body).contains("rateLimit", ignoreCase = true))

    fun download(
        fileId: String,
        target: File,
        expectedBytes: Long,
        progress: BackupProgress,
        isCancelled: () -> Boolean,
    ) {
        val plain = DriveRequest(method = "GET", url = "$FilesUrl/${encode(fileId)}?alt=media")

        var response = fetch(plain, target, expectedBytes, progress, isCancelled, forceFresh = false)
        if (response.code == 401) {
            tokens.invalidate()
            response = fetch(plain, target, expectedBytes, progress, isCancelled, forceFresh = true)
        }
        if (!response.isSuccess) throw errorFor(response)
    }

    private fun fetch(
        request: DriveRequest,
        target: File,
        expectedBytes: Long,
        progress: BackupProgress,
        isCancelled: () -> Boolean,
        forceFresh: Boolean,
    ): DriveResponse = try {
        transport.receiveFile(
            request = authorised(request, forceFresh),
            target = target,
            expectedBytes = expectedBytes,
            progress = progress,
            isCancelled = isCancelled,
        )
    } catch (e: BackupCancelledException) {
        throw e
    } catch (e: CloudException) {
        throw e
    } catch (e: IOException) {
        throw CloudUnavailableException("Google Drive could not be reached", e)
    }

    /**
     * Deletes a backup permanently.
     *
     * `files.delete` rather than moving to the trash: a person who asked to
     * delete a backup, having been told it may be the only copy, has not asked
     * for it to sit in their Drive's bin for thirty days taking up the quota
     * the next backup needs.
     *
     * A file that is already gone is a success — two devices pruning at once is
     * ordinary.
     */
    fun delete(fileId: String) {
        val response = request(
            DriveRequest(method = "DELETE", url = "$FilesUrl/${encode(fileId)}"),
            allowMissing = true,
        )
        if (!response.isSuccess && response.code != 404) throw errorFor(response)
    }

    // ----------------------------------------------------------------- plumbing

    private fun json(request: DriveRequest): JsonValue {
        val response = request(request)
        return try {
            parseJson(response.body)
        } catch (e: JsonException) {
            throw CloudException("Drive sent a reply this app could not read", e)
        }
    }

    /**
     * Sends a request, retrying once with a fresh token on a 401.
     *
     * Access tokens are short-lived by design, so an expired one is an ordinary
     * event rather than a failure — but only once. A second 401 after a genuine
     * refresh means the grant is gone, and the honest response is to ask the
     * person to sign in rather than loop.
     */
    private fun request(
        request: DriveRequest,
        allowMissing: Boolean = false,
        folderMissingOn404: Boolean = false,
        allowConflict: Boolean = false,
    ): DriveResponse {
        var response = attempt(request)
        if (response.code == 401) {
            tokens.invalidate()
            response = attempt(request, forceFresh = true)
        }
        if (response.isSuccess) return response
        if (allowMissing && response.code == 404) return response
        if (allowConflict && response.code == 409) return response
        if (allowConflict && response.isUploadTemporary()) {
            throw CloudUnavailableException("Google Drive could not open the upload session")
        }

        // A 404 on the request that creates the upload session means the parent
        // is gone, not that some file is. The store knows how to recover from
        // that; it cannot recover from a generic "not found".
        if (folderMissingOn404 && response.code == 404) {
            throw CloudFolderMissingException()
        }
        throw errorFor(response)
    }

    /**
     * One request, retried while Drive is *temporarily* unable to answer.
     *
     * Only safe requests are retried — a GET asked twice returns the same
     * answer, while a POST asked twice can create a second folder, which is
     * exactly the duplicate this feature must never produce. So a create, an
     * upload or a delete gets one attempt and an honest error.
     */
    private fun attempt(request: DriveRequest, forceFresh: Boolean = false): DriveResponse {
        val retryable = request.method == "GET"
        var response = send(request, forceFresh)
        var wait = FirstBackoffMillis
        var tries = 0

        while (retryable && tries < MaxRetries && response.isTemporary()) {
            sleep(wait)
            wait *= 2
            tries++
            response = send(request, forceFresh)
        }
        return response
    }

    /** Busy, rate-limited, or having a bad afternoon — all worth asking again. */
    private fun DriveResponse.isTemporary(): Boolean =
        code == 429 || code in 500..599

    private fun send(request: DriveRequest, forceFresh: Boolean): DriveResponse = try {
        transport.call(authorised(request, forceFresh))
    } catch (e: BackupCancelledException) {
        throw e
    } catch (e: CloudException) {
        throw e
    } catch (e: IOException) {
        // A socket that never connected is not a Drive error; it is a train
        // tunnel. Saying so is the difference between "try again later" and
        // "something is wrong with your account".
        throw CloudUnavailableException("Google Drive could not be reached", e)
    }

    private fun authorised(request: DriveRequest, forceFresh: Boolean = false): DriveRequest =
        request.copy(headers = request.headers + ("Authorization" to "Bearer ${tokens.accessToken(forceFresh)}"))

    /**
     * Turns an HTTP failure into something the screen can act on.
     *
     * The distinctions that matter: sign in again, free up space, that backup
     * is gone, or try later. Everything else collapses into one honest "Drive
     * refused this" rather than a status code nobody can do anything with.
     */
    private fun errorFor(response: DriveResponse): CloudException {
        val detail = reasonIn(response.body)
        return when {
            response.code == 401 || (response.code == 403 && detail.contains("authError")) ->
                CloudSignInRequiredException("Google needs you to sign in again")

            response.code == 403 && detail.contains("storageQuotaExceeded") ->
                CloudOutOfSpaceException("There is no room left in that Google Drive")

            response.code == 403 && (detail.contains("rateLimit") || detail.contains("userRateLimit")) ->
                CloudUnavailableException("Google Drive is busy — try again in a moment")

            response.code == 404 ->
                CloudBackupMissingException("unknown")

            response.code in 500..599 ->
                CloudUnavailableException("Google Drive is having trouble — try again later")

            else -> CloudException(messageIn(response.body) ?: "Google Drive refused that request")
        }
    }

    /** Drive's error replies carry `error.errors[].reason`; missing is fine. */
    private fun reasonIn(body: String): String = runCatching {
        parseJson(body).asObject()["error"]?.asObject()
            ?.get("errors")?.asArray()
            ?.joinToString(",") { it.asObject().stringOr("reason", "") }
            .orEmpty()
    }.getOrDefault("")

    private fun messageIn(body: String): String? = runCatching {
        parseJson(body).asObject()["error"]?.asObject()?.stringOr("message", "")
            ?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /**
     * When a backup was taken.
     *
     * The file name wins, because Orbit wrote it and it carries the device's own
     * clock. Drive's `createdTime` is the fallback, and it is only ever a few
     * seconds later than the truth.
     */
    private fun createdAtOf(name: String, createdTime: String): Long =
        BackupFormat.parseBackupFileName(name)?.toEpochMillis()
            ?: parseRfc3339(createdTime)
            ?: 0L

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private companion object {
        const val FilesUrl = "https://www.googleapis.com/drive/v3/files"
        const val UploadUrl = "https://www.googleapis.com/upload/drive/v3/files"
        const val UploadFields = "id,name,size,createdTime"
        const val UploadChunkBytes = 8L * 1024 * 1024
        const val MaxUploadRetries = 4
        const val MaxSessionRestarts = 2
        val UploadBudgetNanos = java.util.concurrent.TimeUnit.MINUTES.toNanos(45)
        val UploadRange = Regex("bytes=0-([0-9]+)", RegexOption.IGNORE_CASE)
        const val FolderMimeType = "application/vnd.google-apps.folder"

        /** Two extra tries, 1s then 2s. Enough for a blip, short enough to fail fast. */
        const val MaxRetries = 2
        const val FirstBackoffMillis = 1_000L
    }
}

/**
 * Where the bearer token comes from.
 *
 * Deliberately one method and no storage. Orbit never holds a token: it asks
 * for one when it is about to make a request, and the platform's own credential
 * machinery decides whether that means handing back a cached one or going to
 * Google for a new one. There is nowhere in this app a token could leak from,
 * because there is nowhere it is kept — not in Room, not in a file, and
 * certainly not in a backup archive.
 */
interface DriveTokenSource {
    /** A valid OAuth access token for the `drive.file` scope. */
    fun accessToken(forceFresh: Boolean = false): String

    /** Told that the last token was rejected, so it is not handed out again. */
    fun invalidate()
}

/**
 * `2026-09-25T12:35:00.000Z` to epoch millis.
 *
 * Written out rather than reached for, because `java.time` parsing of the exact
 * variants Drive emits is one of those things that works on every device except
 * somebody's, and because this way it is covered by the same test run as
 * everything else here. Only the UTC form Drive actually sends is accepted;
 * anything else returns null and the caller falls back to the file name.
 */
fun parseRfc3339(value: String): Long? {
    if (value.length < 20) return null
    if (value[4] != '-' || value[7] != '-' || value[10] != 'T') return null
    if (value[13] != ':' || value[16] != ':') return null
    if (!value.endsWith("Z")) return null

    val stamp = runCatching {
        CalendarStamp(
            year = value.substring(0, 4).toInt(),
            month = value.substring(5, 7).toInt(),
            day = value.substring(8, 10).toInt(),
            hour = value.substring(11, 13).toInt(),
            minute = value.substring(14, 16).toInt(),
            second = value.substring(17, 19).toInt(),
        )
    }.getOrNull() ?: return null

    return stamp.takeIf { it.isPlausible }?.toEpochMillis()
}
