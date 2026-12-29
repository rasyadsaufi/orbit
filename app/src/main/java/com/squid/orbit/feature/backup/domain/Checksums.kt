package com.squid.orbit.feature.backup.domain

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * SHA-256, computed while bytes are already moving.
 *
 * ## Why streaming is not an optimisation here
 *
 * A Money database with years of transactions, plus a Notes folder with a few
 * hundred photos and a couple of videos, is comfortably larger than the heap
 * Android will hand an app. `File.readBytes().sha256()` works beautifully on a
 * test fixture and throws `OutOfMemoryError` on the one phone that actually
 * needed the backup. So nothing here ever holds a whole file: the digest is fed
 * in [BufferSize] chunks, and where possible it is fed by the same pass that is
 * already writing or reading the bytes, so a backup is not read twice.
 *
 * ## What a checksum is for, and what it is not
 *
 * It answers "did these bytes survive the trip" — truncated uploads, a Drive
 * sync that stopped halfway, a file copied off a dying SD card. It is not a
 * signature: it proves nothing about *who* wrote the file, because the manifest
 * carrying the checksums is inside the same archive and anyone who can change
 * one can change the other. Orbit does not pretend otherwise. Backups are
 * trusted because they came from the person's own Drive, not because the hash
 * matched.
 */
object Checksums {

    const val Algorithm = "SHA-256"

    /** 64 KiB: big enough that the syscall overhead vanishes, small enough to ignore. */
    const val BufferSize = 64 * 1024

    /** The hex length of a SHA-256, and the only length a manifest will accept. */
    const val HexLength = 64

    /** Reads [input] to the end and returns its digest. Does not close the stream. */
    fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance(Algorithm)
        val buffer = ByteArray(BufferSize)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) digest.update(buffer, 0, read)
        }
        return digest.digest().toHex()
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance(Algorithm).digest(bytes).toHex()

    /** The digest of nothing — worth naming, because an empty file is a real case. */
    val EmptyDigest: String by lazy { sha256(ByteArray(0)) }

    /** Whether a manifest's recorded digest matches one just computed. */
    fun matches(expected: String, actual: String): Boolean =
        expected.length == HexLength && expected == actual

}

private const val HexDigits = "0123456789abcdef"

/** Lower-case hex, because the manifest format says lower-case hex. */
internal fun ByteArray.toHex(): String {
    val out = CharArray(size * 2)
    for (i in indices) {
        val b = this[i].toInt() and 0xFF
        out[i * 2] = HexDigits[b ushr 4]
        out[i * 2 + 1] = HexDigits[b and 0x0F]
    }
    return String(out)
}

/**
 * An [OutputStream] that digests and counts everything passing through it.
 *
 * This is how the archiver fills in a manifest entry: it copies the database
 * into the zip once, and asks this afterwards what it just wrote. The
 * alternative — write the file, then read it back to hash it — doubles the I/O
 * of a backup and, worse, hashes a *different read* of the file than the one
 * that was written, so a bit that flipped in between goes unnoticed and gets
 * recorded as correct.
 */
class DigestingOutputStream(private val sink: OutputStream) : OutputStream() {

    private val digest = MessageDigest.getInstance(Checksums.Algorithm)

    /** How many bytes have gone through — the manifest's `sizeBytes`. */
    var bytesWritten: Long = 0L
        private set

    override fun write(b: Int) {
        sink.write(b)
        digest.update(b.toByte())
        bytesWritten++
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        sink.write(b, off, len)
        digest.update(b, off, len)
        bytesWritten += len
    }

    override fun flush() = sink.flush()

    /**
     * The digest of everything written so far.
     *
     * Deliberately does not close [sink]: this stream usually wraps a single
     * entry inside a zip that has more entries to come, and closing the
     * underlying stream there would end the whole archive.
     */
    fun digestHex(): String = (digest.clone() as MessageDigest).digest().toHex()
}

/**
 * An [InputStream] that digests and counts everything read through it.
 *
 * Restore reads each archive entry exactly once — `ZipInputStream` cannot seek
 * back — so verification has to happen on the way past. The extractor writes the
 * entry out through this and then asks whether what it just wrote matches the
 * manifest. If it does not, the file it wrote is discarded; see the rollback in
 * the restorer.
 */
class DigestingInputStream(private val source: InputStream) : InputStream() {

    private val digest = MessageDigest.getInstance(Checksums.Algorithm)

    var bytesRead: Long = 0L
        private set

    override fun read(): Int {
        val value = source.read()
        if (value >= 0) {
            digest.update(value.toByte())
            bytesRead++
        }
        return value
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val count = source.read(b, off, len)
        if (count > 0) {
            digest.update(b, off, count)
            bytesRead += count
        }
        return count
    }

    override fun available(): Int = source.available()

    fun digestHex(): String = (digest.clone() as MessageDigest).digest().toHex()
}
