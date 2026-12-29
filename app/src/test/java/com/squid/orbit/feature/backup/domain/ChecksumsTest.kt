package com.squid.orbit.feature.backup.domain

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SHA-256, and the two streams that compute it in passing.
 *
 * The published test vectors are here because a hash function you implemented
 * the plumbing around is worth pinning to a value somebody else calculated — if
 * the digest of `"abc"` is right, the wiring is right.
 */
class ChecksumsTest {

    /** NIST's published SHA-256 of the empty input. */
    private val emptyHash =
        "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

    /** …and of "abc". */
    private val abcHash =
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    @Test
    fun `it agrees with the published vectors`() {
        assertEquals(emptyHash, Checksums.sha256(ByteArray(0)))
        assertEquals(abcHash, Checksums.sha256("abc".toByteArray()))
        assertEquals(emptyHash, Checksums.EmptyDigest)
    }

    @Test
    fun `a stream hashes the same as the bytes it carries`() {
        val bytes = "abc".toByteArray()
        assertEquals(abcHash, Checksums.sha256(ByteArrayInputStream(bytes)))
    }

    @Test
    fun `a digest is lower-case hex of the right length`() {
        val hash = Checksums.sha256("orbit".toByteArray())
        assertEquals(Checksums.HexLength, hash.length)
        assertTrue(hash.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun `chunking does not change the answer`() {
        // The whole reason a backup can be hashed without loading it: the
        // digest of a file read in 64KiB pieces must equal the digest of the
        // file. This is several buffers' worth.
        val big = ByteArray(Checksums.BufferSize * 3 + 137) { (it * 31 % 251).toByte() }
        assertEquals(Checksums.sha256(big), Checksums.sha256(ByteArrayInputStream(big)))
    }

    @Test
    fun `one flipped bit changes the digest`() {
        val original = ByteArray(1024) { it.toByte() }
        val flipped = original.copyOf().also { it[500] = (it[500].toInt() xor 1).toByte() }
        assertFalse(Checksums.sha256(original) == Checksums.sha256(flipped))
    }

    @Test
    fun `a truncated file does not hash like the whole one`() {
        // The shape of a sync that stopped: same first bytes, fewer of them.
        val whole = ByteArray(5000) { it.toByte() }
        assertFalse(Checksums.sha256(whole) == Checksums.sha256(whole.copyOf(4999)))
    }

    // --------------------------------------------------------------- matching

    @Test
    fun `matching is exact`() {
        val hash = Checksums.sha256("orbit".toByteArray())
        assertTrue(Checksums.matches(hash, hash))
        assertFalse(Checksums.matches(hash, abcHash))
        assertFalse(Checksums.matches(hash.uppercase(), hash))
        assertFalse(Checksums.matches("", ""))
        assertFalse(Checksums.matches(hash.dropLast(1), hash.dropLast(1)))
    }

    // ---------------------------------------------------- the writing stream

    @Test
    fun `writing through the stream both writes and hashes`() {
        val sink = ByteArrayOutputStream()
        val stream = DigestingOutputStream(sink)
        stream.write("abc".toByteArray())
        stream.flush()

        assertEquals("abc", sink.toString("UTF-8"))
        assertEquals(abcHash, stream.digestHex())
        assertEquals(3L, stream.bytesWritten)
    }

    @Test
    fun `it does not matter how the bytes arrive`() {
        // Byte-at-a-time and block writes must agree, because a zip stream will
        // do both.
        val payload = ByteArray(2048) { (it % 97).toByte() }

        val oneByAtATime = ByteArrayOutputStream()
        val slow = DigestingOutputStream(oneByAtATime)
        payload.forEach { slow.write(it.toInt()) }

        val blocks = ByteArrayOutputStream()
        val fast = DigestingOutputStream(blocks)
        fast.write(payload, 0, 1000)
        fast.write(payload, 1000, payload.size - 1000)

        assertEquals(Checksums.sha256(payload), slow.digestHex())
        assertEquals(slow.digestHex(), fast.digestHex())
        assertEquals(slow.bytesWritten, fast.bytesWritten)
        assertEquals(payload.size.toLong(), fast.bytesWritten)
    }

    @Test
    fun `asking for the digest does not end the digest`() {
        // The archiver reads it mid-archive; a MessageDigest that reset itself
        // on digest() would silently hash only the tail of the next file.
        val stream = DigestingOutputStream(ByteArrayOutputStream())
        stream.write("a".toByteArray())
        val first = stream.digestHex()
        assertEquals(first, stream.digestHex())

        stream.write("bc".toByteArray())
        assertEquals(abcHash, stream.digestHex())
    }

    @Test
    fun `an empty entry hashes as empty rather than failing`() {
        val stream = DigestingOutputStream(ByteArrayOutputStream())
        assertEquals(emptyHash, stream.digestHex())
        assertEquals(0L, stream.bytesWritten)
    }

    @Test
    fun `the underlying sink is left open`() {
        // It is usually one entry inside a zip that has more entries to come.
        val sink = ByteArrayOutputStream()
        DigestingOutputStream(sink).use { it.write("x".toByteArray()) }
        sink.write("still open".toByteArray())
        assertEquals("xstill open", sink.toString("UTF-8"))
    }

    // ---------------------------------------------------- the reading stream

    @Test
    fun `reading through the stream both reads and hashes`() {
        val stream = DigestingInputStream(ByteArrayInputStream("abc".toByteArray()))
        val read = stream.readBytes()

        assertEquals("abc", String(read))
        assertEquals(abcHash, stream.digestHex())
        assertEquals(3L, stream.bytesRead)
    }

    @Test
    fun `a partial read hashes only what was read`() {
        // Which is the point of verifying on the way past: stop early and the
        // digest will not match, so a truncated extraction cannot pass.
        val payload = ByteArray(4096) { it.toByte() }
        val stream = DigestingInputStream(ByteArrayInputStream(payload))
        val buffer = ByteArray(100)
        stream.read(buffer, 0, 100)

        assertEquals(100L, stream.bytesRead)
        assertEquals(Checksums.sha256(payload.copyOf(100)), stream.digestHex())
    }

    @Test
    fun `byte-at-a-time reading agrees with block reading`() {
        val payload = ByteArray(1500) { (it % 61).toByte() }

        val slow = DigestingInputStream(ByteArrayInputStream(payload))
        while (slow.read() >= 0) Unit

        val fast = DigestingInputStream(ByteArrayInputStream(payload))
        fast.readBytes()

        assertEquals(Checksums.sha256(payload), slow.digestHex())
        assertEquals(slow.digestHex(), fast.digestHex())
        assertEquals(payload.size.toLong(), slow.bytesRead)
    }

    @Test
    fun `the end of a stream does not count as a byte`() {
        val stream = DigestingInputStream(ByteArrayInputStream(ByteArray(0)))
        assertEquals(-1, stream.read())
        assertEquals(-1, stream.read())
        assertEquals(0L, stream.bytesRead)
        assertEquals(emptyHash, stream.digestHex())
    }

    @Test
    fun `what one stream writes, the other verifies`() {
        // End to end, in miniature: archive an entry, then restore it.
        val payload = ByteArray(9_999) { (it * 7 % 199).toByte() }

        val archive = ByteArrayOutputStream()
        val writer = DigestingOutputStream(archive)
        writer.write(payload)

        val reader = DigestingInputStream(ByteArrayInputStream(archive.toByteArray()))
        reader.readBytes()

        assertTrue(Checksums.matches(writer.digestHex(), reader.digestHex()))
        assertEquals(writer.bytesWritten, reader.bytesRead)
    }
}
