package com.squid.orbit.feature.backup.data.drive

import com.squid.orbit.feature.backup.data.archiveBreakdown
import com.squid.orbit.feature.backup.domain.BackupProgress
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DriveLargeUploadTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `a short download preserves the old file and a complete download replaces it`() {
        val archive = temp.newFile("old.zip")
        ZipOutputStream(archive.outputStream()).use { output ->
            zipEntry(output, "databases/orbit-money.db", 256, 1)
        }
        val bytes = archive.readBytes()
        val target = temp.newFile("restore.zip").apply { writeText("old download") }
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val serverThread = kotlin.concurrent.thread(isDaemon = true, name = "Drive download fixture") {
            server.accept().use { Exchange(it).reply(200, bytes.copyOf(16), bytes.size) }
            server.accept().use { Exchange(it).reply(200, bytes) }
        }
        try {
            val transport = OkHttpDriveTransport()
            val request = DriveRequest("GET", "http://127.0.0.1:${server.localPort}/file")
            val error = runCatching {
                transport.receiveFile(request, target, bytes.size.toLong(), BackupProgress.Ignore) { false }
            }.exceptionOrNull()
            assertTrue(error is IOException)
            assertEquals("old download", target.readText())
            assertTrue(!File(target.parentFile, "restore.zip.part").exists())

            val finished = transport.receiveFile(request, target, bytes.size.toLong(), BackupProgress.Ignore) { false }
            assertTrue(finished.isSuccess)
            assertArrayEquals(bytes, target.readBytes())
        } finally {
            server.close()
            serverThread.join(5_000)
        }
    }

    @Test
    fun `streams an 800 MB ZIP and resumes after a partial transfer and lost final response`() {
        val zip = temp.newFile("backup.zip")
        ZipOutputStream(zip.outputStream().buffered()).use { output ->
            zipEntry(output, "databases/orbit-money.db", 4_096, 1)
            zipEntry(output, "databases/orbit-gym.db", 8_192, 2)
            zipEntry(output, "databases/orbit-notes.db", 16_384, 3)
            zipEntry(output, "media/notes/images/fixture.jpg", 1_000_000, 4)
            zipEntry(output, "media/notes/thumbs/fixture.jpg", 8_192, 5)
            zipEntry(output, "media/notes/pdf/fixture.pdf", 100_000, 6)
            zipEntry(output, "media/notes/pdf_assets/fixture.png", 10_000, 7)
            zipEntry(output, "media/notes/videos/fixture.mp4", 798_800_000, 8)
        }
        println("ZIP ${zip.length()} bytes: ${archiveBreakdown(zip)}")

        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val failure = AtomicReference<Throwable>()
        val drive = UploadFixture(zip.length())
        val serverThread = kotlin.concurrent.thread(isDaemon = true, name = "Drive upload fixture") {
            try {
                while (!server.isClosed) server.accept().use { drive.handle(Exchange(it)) }
            } catch (e: Throwable) {
                if (e !is SocketException || !server.isClosed) failure.set(e)
            }
        }
        try {
            val transport = object : DriveTransport {
                private val http = OkHttpDriveTransport()
                private fun local(request: DriveRequest): DriveRequest {
                    val target = URI.create(request.url)
                    val query = target.rawQuery?.let { "?$it" }.orEmpty()
                    return request.copy(url = "http://127.0.0.1:${server.localPort}${target.rawPath}$query")
                }
                override fun call(request: DriveRequest) = http.call(local(request))
                override fun sendFile(request: DriveRequest, file: File, offset: Long, length: Long, isCancelled: () -> Boolean) =
                    http.sendFile(local(request), file, offset, length, isCancelled)

                override fun receiveFile(
                    request: DriveRequest, target: File, expectedBytes: Long,
                    progress: BackupProgress, isCancelled: () -> Boolean,
                ) = http.receiveFile(local(request), target, expectedBytes, progress, isCancelled)
            }
            val tokens = object : DriveTokenSource {
                override fun accessToken(forceFresh: Boolean) = "test-only"
                override fun invalidate() = Unit
            }
            val logs = mutableListOf<String>()
            val progress = mutableListOf<Long>()
            val result = DriveApi(transport, tokens, sleep = {}, diagnostic = logs::add)
                .upload("folder", "backup.zip", zip, { done, total ->
                    assertEquals(zip.length(), total)
                    progress += done
                }) { false }

            failure.get()?.let { throw AssertionError("Drive fixture failed", it) }
            assertEquals("backup-id", result.id)
            assertEquals(zip.length(), result.sizeBytes)
            assertEquals(1, drive.sessions)
            assertEquals(2, drive.probes)
            assertTrue(drive.resumedAtPartialByte)
            assertTrue(progress.zipWithNext().all { (a, b) -> a < b })
            assertEquals(zip.length(), progress.last())
            assertArrayEquals(digest(zip), drive.digest.digest())
            logs.forEach(::println)
        } finally {
            server.close()
            serverThread.join(5_000)
        }
    }

    private class UploadFixture(private val total: Long) {
        val digest = MessageDigest.getInstance("SHA-256")
        var sessions = 0
        var probes = 0
        var resumedAtPartialByte = false
        private var received = 0L
        private val chunk = 8L * 1024 * 1024
        private val partial = 256L * 1024
        private var interrupted = false
        private val metadata get() = """{"id":"backup-id","name":"backup.zip","size":"$total"}"""

        fun handle(exchange: Exchange) {
            when (exchange.path) {
                "/drive/v3/files/generateIds" -> exchange.reply(200, """{"ids":["backup-id"]}""")
                "/upload/drive/v3/files" -> {
                    sessions++
                    assertTrue(exchange.input.readNBytes(exchange.headers.getValue("content-length").toInt()).decodeToString().contains("backup-id"))
                    exchange.responseHeaders["Location"] = "https://www.googleapis.com/session"
                    exchange.reply(200)
                }
                "/session" -> transfer(exchange)
                else -> error("Unexpected request: ${exchange.path}")
            }
        }

        private fun transfer(exchange: Exchange) {
            val range = exchange.headers.getValue("content-range")
            if (range == "bytes */$total") {
                probes++
                if (received == total) exchange.reply(200, metadata) else incomplete(exchange)
                return
            }
            val match = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)").matchEntire(range)
                ?: error("Invalid content range: $range")
            val (start, end, size) = match.destructured
            assertEquals(received, start.toLong())
            assertEquals(total, size.toLong())
            val length = end.toLong() - received + 1
            assertTrue(length in 1..chunk)
            assertEquals(length, exchange.headers.getValue("content-length").toLong())
            if (received == chunk + partial) resumedAtPartialByte = true
            if (received == chunk && !interrupted) {
                interrupted = true
                accept(exchange, partial)
                exchange.abort()
                return
            }
            accept(exchange, length)
            if (received == total) {
                // The file committed but the client never got the final response.
                exchange.abort()
            } else {
                incomplete(exchange)
            }
        }

        private fun accept(exchange: Exchange, length: Long) {
            val buffer = ByteArray(64 * 1024)
            var left = length
            while (left > 0) {
                val count = exchange.input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
                check(count > 0) { "Archive body ended early" }
                digest.update(buffer, 0, count)
                received += count
                left -= count
            }
        }

        private fun incomplete(exchange: Exchange) {
            exchange.responseHeaders["Range"] = "bytes=0-${received - 1}"
            exchange.reply(308)
        }
    }

    // Tiny HTTP/1.1 fixture that reads ranges incrementally and can drop the socket.
    private class Exchange(private val socket: Socket) {
        val input = socket.getInputStream().buffered()
        val path = URI.create(line().split(' ')[1]).path
        val headers = generateSequence(::line).takeWhile { it.isNotEmpty() }.associate {
            it.substringBefore(':').lowercase() to it.substringAfter(':').trim()
        }
        val responseHeaders = mutableMapOf<String, String>()

        private fun line(): String = buildString {
            while (true) {
                val byte = input.read()
                check(byte >= 0) { "HTTP request ended before the headers" }
                if (byte == 10) break
                if (byte != 13) append(byte.toChar())
            }
        }

        fun reply(code: Int, body: String = "") = reply(code, body.encodeToByteArray())

        fun reply(code: Int, bytes: ByteArray, declaredLength: Int = bytes.size) {
            val head = buildString {
                append("HTTP/1.1 $code Test\r\nContent-Length: $declaredLength\r\nConnection: close\r\n")
                responseHeaders.forEach { (name, value) -> append("$name: $value\r\n") }
                append("\r\n")
            }
            socket.getOutputStream().apply {
                write(head.encodeToByteArray())
                write(bytes)
                flush()
            }
        }

        fun abort() {
            socket.setSoLinger(true, 0)
            socket.close()
        }
    }

    private companion object {
        fun zipEntry(zip: ZipOutputStream, path: String, size: Int, value: Byte) {
            val buffer = ByteArray(64 * 1024) { value }
            val crc = CRC32()
            var left = size
            while (left > 0) {
                val count = minOf(left, buffer.size)
                crc.update(buffer, 0, count)
                left -= count
            }
            zip.putNextEntry(ZipEntry(path).apply {
                method = ZipEntry.STORED
                this.size = size.toLong()
                this.crc = crc.value
            })
            left = size
            while (left > 0) {
                val count = minOf(left, buffer.size)
                zip.write(buffer, 0, count)
                left -= count
            }
            zip.closeEntry()
        }

        fun digest(file: File): ByteArray {
            val hash = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    hash.update(buffer, 0, count)
                }
            }
            return hash.digest()
        }
    }
}
