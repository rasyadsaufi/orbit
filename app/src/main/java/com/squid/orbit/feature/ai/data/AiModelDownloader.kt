package com.squid.orbit.feature.ai.data

import com.squid.orbit.feature.ai.domain.AiModelSpec
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile

/**
 * Fetching 1.2 GB onto a phone without lying about it.
 *
 * ## What "real progress" means here
 *
 * The number reported is the number of bytes that have been **written to disk
 * and flushed**. Not an estimate, not a timer, not a bar that creeps to 90% and
 * waits. If the figure stops moving, the download has stopped moving, and that
 * is information the person is entitled to.
 *
 * There is exactly one place a percentage is computed — `formatDownloadProgress`
 * — and it floors rather than rounds, so nothing ever reads 100% while bytes
 * are still arriving.
 *
 * ## Never in memory
 *
 * The body is copied in 64 KB chunks straight into the `.part` file. At no
 * point does this class hold more than a buffer, which matters because the
 * naive version — read the response into a `ByteArray` — is an immediate
 * out-of-memory kill on any phone, and it is what most download code does.
 *
 * ## Resume
 *
 * A `.part` file that already has bytes is resumed with a `Range` header. If
 * the server ignores the header and sends the whole file anyway (a 200 rather
 * than a 206), the partial file is truncated and started again, because
 * appending a full body to a partial file produces a corrupt file of exactly
 * the wrong length — which the size check would catch, but only after a second
 * gigabyte of somebody's data.
 *
 * ## Blocking, with callbacks, on purpose
 *
 * No `Flow` and no coroutine in this file. The whole transfer policy — resume,
 * truncation, cancellation, size checking, verification, promotion — is
 * ordinary blocking code over an injected transport, which means every one of
 * those paths is exercised in unit tests against a fake server rather than
 * being discovered on a train. The repository wraps this in a flow and runs it
 * on the IO dispatcher.
 */
class AiModelDownloader(
    private val store: AiModelStore,
    private val transport: AiDownloadTransport,
) {

    /**
     * Downloads [spec] unless it is already installed.
     *
     * @param isCancelled polled between chunks. Cancelling **keeps** the `.part`
     *   file, because the next attempt should not start from zero — that is the
     *   entire reason resume exists.
     * @param onProgress bytes on disk, and the total expected.
     */
    fun download(
        spec: AiModelSpec,
        isCancelled: () -> Boolean = { false },
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ): AiDownloadOutcome {
        // Asked for something that is already here. Not an error, and not a
        // reason to spend a gigabyte confirming it.
        if (store.isInstalled(spec)) return AiDownloadOutcome.Installed

        if (!store.ensureDirectory()) {
            return AiDownloadOutcome.Failed("Orbit could not create a place to put the model.")
        }

        var offset = store.partialBytes(spec)
        if (offset > spec.sizeBytes) {
            // Longer than the file is supposed to be: this cannot be a prefix of
            // it, so it is not resumable.
            store.discardPartial(spec)
            offset = 0L
        }

        val response = try {
            transport.open(spec.downloadUrl, offset)
        } catch (e: IOException) {
            return AiDownloadOutcome.Failed(networkMessage(e))
        }

        val stream = response.stream
        if (!response.isSuccess || stream == null) {
            stream?.close()
            return AiDownloadOutcome.Failed(
                response.error ?: "The server answered with ${response.statusCode}.",
            )
        }

        return stream.use {
            // A server that ignored Range is sending the whole file. Start over
            // rather than appending it to what is already there.
            val startAt = if (offset > 0L && !response.isPartial) 0L else offset

            val expectedRemaining = spec.sizeBytes - startAt
            if (response.contentLength >= 0L && response.contentLength != expectedRemaining) {
                AiDownloadOutcome.Failed(
                    "The file on the server is not the size Orbit expects, so it was not downloaded.",
                )
            } else {
                copy(spec, it, startAt, isCancelled, onProgress)
            }
        }
    }

    private fun copy(
        spec: AiModelSpec,
        stream: InputStream,
        startAt: Long,
        isCancelled: () -> Boolean,
        onProgress: (Long, Long) -> Unit,
    ): AiDownloadOutcome {
        val part = store.partFile(spec)
        var written = startAt
        val buffer = ByteArray(BufferBytes)

        try {
            RandomAccessFile(part, "rw").use { file ->
                // Truncate rather than trust: a restart must not leave the tail
                // of a previous attempt beyond the new write position.
                file.setLength(startAt)
                file.seek(startAt)

                onProgress(written, spec.sizeBytes)

                while (true) {
                    if (isCancelled()) return AiDownloadOutcome.Cancelled

                    val read = stream.read(buffer)
                    if (read < 0) break
                    if (read == 0) continue

                    if (written + read > spec.sizeBytes) {
                        // More bytes than the catalogue says the file contains.
                        // Stop immediately; this is not the file.
                        store.discardPartial(spec)
                        return AiDownloadOutcome.Failed(
                            "The server sent more data than the model should contain.",
                        )
                    }

                    file.write(buffer, 0, read)
                    written += read
                    onProgress(written, spec.sizeBytes)
                }
            }
        } catch (e: IOException) {
            // The partial file is kept: an interrupted transfer is exactly what
            // resume is for, and a dropped connection is the common case.
            return AiDownloadOutcome.Failed(networkMessage(e))
        }

        if (written != spec.sizeBytes) {
            return AiDownloadOutcome.Failed(
                "The download ended early, at ${written} of ${spec.sizeBytes} bytes.",
            )
        }

        return when (val verified = store.promote(spec)) {
            AiVerifyResult.Ok -> AiDownloadOutcome.Installed
            else -> AiDownloadOutcome.Failed(verified.explain())
        }
    }

    /**
     * Network failures in words, without the stack trace.
     *
     * The exception's own message is usually a host name and a socket error,
     * which tells the person nothing they can act on and does tell them where
     * the file came from. The class name is kept because it is the one part
     * that distinguishes "no signal" from "the connection dropped".
     */
    private fun networkMessage(e: IOException): String =
        "The download could not finish (${e.javaClass.simpleName}). It can be resumed."

    companion object {
        /** 64 KB. Big enough that syscall overhead disappears, small enough to cancel promptly. */
        private const val BufferBytes: Int = 64 * 1024
    }
}

/** How a download ended. */
sealed interface AiDownloadOutcome {
    /** The file is verified and in place. */
    data object Installed : AiDownloadOutcome

    /** The person stopped it. The partial file is kept for next time. */
    data object Cancelled : AiDownloadOutcome

    /** [reason] is shown to the person as written. */
    data class Failed(val reason: String) : AiDownloadOutcome
}

/**
 * The one HTTP call this module makes.
 *
 * An interface for the same reason the backup module has `DriveTransport`: it
 * makes the transfer logic testable against a fake server, and it makes the
 * module's entire network surface one method that can be read in ten seconds.
 *
 * That second property matters here more than usual. The claim this feature
 * makes is that it is offline — so the complete list of things it can reach has
 * to be short enough to verify by eye. It is: one GET, to one address, that is
 * a compile-time constant in `AiModels`. Nothing in this module posts anything
 * anywhere, and nothing in it ever sends a prompt.
 */
interface AiDownloadTransport {
    /**
     * Opens a GET.
     *
     * @param fromByte where to resume from; a `Range: bytes=<fromByte>-` header
     *   when greater than zero, and no header at all when it is zero.
     */
    @Throws(IOException::class)
    fun open(url: String, fromByte: Long): AiDownloadResponse
}

/** What the server said. */
class AiDownloadResponse(
    val statusCode: Int,
    val stream: InputStream?,
    /** Bytes in *this response's body*, which for a resumed request is the remainder. -1 when unknown. */
    val contentLength: Long,
    /** True when the server honoured `Range` and answered 206. */
    val isPartial: Boolean,
    val error: String? = null,
) {
    val isSuccess: Boolean get() = statusCode in 200..299
}
