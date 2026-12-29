package com.squid.orbit.feature.backup.data.drive

import com.squid.orbit.feature.backup.domain.BackupCancelledException
import com.squid.orbit.feature.backup.domain.BackupProgress
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink

/** Streams archive bodies and bounds each control request and upload chunk. */
class OkHttpDriveTransport : DriveTransport {
    private val transferClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    private val requestClient = transferClient.newBuilder()
        .callTimeout(3, TimeUnit.MINUTES)
        .build()

    override fun call(request: DriveRequest): DriveResponse =
        requestClient.newCall(request.toHttpRequest()).execute().use { it.metadata() }

    override fun sendFile(
        request: DriveRequest,
        file: File,
        offset: Long,
        length: Long,
        isCancelled: () -> Boolean,
    ): DriveResponse {
        val body = object : RequestBody() {
            override fun contentType() = request.headers["Content-Type"]?.toMediaTypeOrNull()
            override fun contentLength() = length
            override fun isOneShot() = true

            override fun writeTo(sink: BufferedSink) {
                RandomAccessFile(file, "r").use { source ->
                    source.seek(offset)
                    val buffer = ByteArray(BufferSize)
                    var remaining = length
                    while (remaining > 0) {
                        if (isCancelled()) throw BackupCancelledException()
                        val count = minOf(remaining, buffer.size.toLong()).toInt()
                        source.readFully(buffer, 0, count)
                        sink.write(buffer, 0, count)
                        remaining -= count
                    }
                }
            }
        }
        return requestClient.newCall(request.toHttpRequest(body)).execute().use { it.metadata() }
    }

    override fun receiveFile(
        request: DriveRequest,
        target: File,
        expectedBytes: Long,
        progress: BackupProgress,
        isCancelled: () -> Boolean,
    ): DriveResponse = transferClient.newCall(request.toHttpRequest()).execute().use { response ->
        if (!response.isSuccessful) return@use response.metadata()

        val body = response.body ?: throw IOException("Drive did not return a download")
        val total = body.contentLength().takeIf { it > 0 } ?: expectedBytes
        target.parentFile?.mkdirs()
        val partial = File(target.parentFile, target.name + ".part")
        try {
            body.byteStream().use { input ->
                partial.outputStream().buffered().use { output ->
                    val buffer = ByteArray(BufferSize)
                    var received = 0L
                    while (true) {
                        if (isCancelled()) throw BackupCancelledException()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        received += count
                        progress.onProgress(received, total)
                    }
                    if (total > 0 && received != total) throw IOException("Drive download was incomplete")
                }
            }
            // Android and the JVM both support replacing a sibling file with this move.
            java.nio.file.Files.move(
                partial.toPath(), target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        } finally {
            partial.delete()
        }
        DriveResponse(response.code, "")
    }

    private fun DriveRequest.toHttpRequest(body: RequestBody? = null): Request {
        val mediaType = headers["Content-Type"]?.toMediaTypeOrNull()
        return Request.Builder().url(url)
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .method(method, body ?: this.body?.toRequestBody(mediaType))
            .build()
    }

    private fun Response.metadata(): DriveResponse {
        val source = body?.source()
        source?.request(MetadataLimit + 1)
        if (source != null && source.buffer.size > MetadataLimit) {
            throw IOException("Drive returned an oversized metadata response")
        }
        return DriveResponse(code, source?.readUtf8().orEmpty(), headers.toMultimap().mapValues { it.value.first() })
    }

    private companion object {
        const val BufferSize = 64 * 1024
        const val MetadataLimit = 2L * 1024 * 1024
    }
}
