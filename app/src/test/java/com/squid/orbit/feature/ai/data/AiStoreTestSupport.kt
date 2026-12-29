package com.squid.orbit.feature.ai.data

import com.squid.orbit.feature.ai.domain.AiModelSpec
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * Fixtures for the store and downloader tests.
 *
 * The real catalogue entry is 1.2 GB, which is not a thing to put in a unit
 * test. These build a tiny model file with a *real* SHA-256 of its own
 * contents, so every rule being tested — size check, hash check, promotion,
 * resume — is the same code path the real file takes, just over a few hundred
 * bytes.
 */
object AiStoreTestSupport {

    /** Deterministic pseudo-random bytes, so a failure is reproducible. */
    fun bytes(size: Int, seed: Int = 7): ByteArray {
        val out = ByteArray(size)
        var state = seed
        for (i in out.indices) {
            state = state * 1_103_515_245 + 12_345
            out[i] = ((state ushr 16) and 0xFF).toByte()
        }
        return out
    }

    fun sha256(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        val hex = "0123456789abcdef"
        val out = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            out.append(hex[v ushr 4]).append(hex[v and 0x0F])
        }
        return out.toString()
    }

    /** A catalogue entry describing [data] exactly. */
    fun specFor(data: ByteArray, fileName: String = "test-model.gguf"): AiModelSpec = AiModelSpec(
        id = "test-model",
        displayName = "Test",
        parameters = "0.0B",
        quantisation = "Q4_K_M",
        fileName = fileName,
        downloadUrl = "https://example.invalid/$fileName",
        sizeBytes = data.size.toLong(),
        sha256 = sha256(data),
        contextTokens = 128,
        publisher = "test",
        licence = "test",
    )

    /** A directory that cleans itself up when the JVM exits. */
    fun tempRoot(): File {
        val dir = File.createTempFile("orbit-ai-", "-test")
        dir.delete()
        dir.mkdirs()
        dir.deleteOnExit()
        return dir
    }
}

/**
 * A server that behaves however a test needs it to.
 *
 * Every knob here corresponds to something a real CDN does: honouring Range or
 * not, reporting a length or not, cutting a connection off part way.
 */
class FakeDownloadTransport(
    private val body: ByteArray,
    /** False makes it answer 200 with the whole file even when Range was asked for. */
    private val supportsRange: Boolean = true,
    private val status: Int = 200,
    /** Overrides the reported Content-Length. Null means report it honestly. */
    private val reportedLength: Long? = null,
    /** Throws after this many bytes, simulating a dropped connection. */
    private val failAfterBytes: Int? = null,
    /** Throws instead of connecting at all. */
    private val throwOnOpen: Boolean = false,
    /** Sends this many extra bytes beyond the real body. */
    private val extraBytes: Int = 0,
) : AiDownloadTransport {

    var lastRangeRequested: Long = -1
        private set

    var openCount: Int = 0
        private set

    override fun open(url: String, fromByte: Long): AiDownloadResponse {
        openCount++
        lastRangeRequested = fromByte
        if (throwOnOpen) throw IOException("no route to host")

        if (status !in 200..299) {
            return AiDownloadResponse(status, null, -1L, false, "the server said $status")
        }

        val honoured = supportsRange && fromByte > 0
        val slice = if (honoured) body.copyOfRange(fromByte.toInt(), body.size) else body
        val payload = if (extraBytes > 0) slice + ByteArray(extraBytes) else slice

        val stream: InputStream = if (failAfterBytes != null) {
            TruncatingStream(payload, failAfterBytes)
        } else {
            ByteArrayInputStream(payload)
        }

        return AiDownloadResponse(
            statusCode = if (honoured) 206 else 200,
            stream = stream,
            contentLength = reportedLength ?: payload.size.toLong(),
            isPartial = honoured,
        )
    }
}

/** Delivers [limit] bytes and then behaves like a cut cable. */
private class TruncatingStream(data: ByteArray, private val limit: Int) : InputStream() {
    private val inner = ByteArrayInputStream(data)
    private var delivered = 0

    override fun read(): Int {
        if (delivered >= limit) throw IOException("connection reset")
        delivered++
        return inner.read()
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (delivered >= limit) throw IOException("connection reset")
        val allowed = minOf(len, limit - delivered)
        val read = inner.read(b, off, allowed)
        if (read > 0) delivered += read
        return read
    }
}
