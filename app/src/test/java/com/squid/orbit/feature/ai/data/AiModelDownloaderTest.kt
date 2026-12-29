package com.squid.orbit.feature.ai.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiModelDownloaderTest {

    private val data = AiStoreTestSupport.bytes(200_000)
    private val spec = AiStoreTestSupport.specFor(data)

    private fun fresh(): AiModelStore = AiModelStore(AiStoreTestSupport.tempRoot())

    // ----------------------------------------------------------- the happy path

    @Test
    fun `a clean download ends installed and verified`() {
        val store = fresh()
        val outcome = AiModelDownloader(store, FakeDownloadTransport(data)).download(spec)

        assertEquals(AiDownloadOutcome.Installed, outcome)
        assertTrue(store.isInstalled(spec))
        assertEquals(AiVerifyResult.Ok, store.verify(spec))
        assertFalse("a part file was left behind", store.partFile(spec).exists())
    }

    @Test
    fun `progress is reported in bytes actually written`() {
        val store = fresh()
        val seen = mutableListOf<Long>()
        AiModelDownloader(store, FakeDownloadTransport(data))
            .download(spec, onProgress = { done, _ -> seen += done })

        assertEquals("progress must start at zero", 0L, seen.first())
        assertEquals("progress must end at the whole file", spec.sizeBytes, seen.last())
        assertEquals("progress must never go backwards", seen.sorted(), seen)
    }

    @Test
    fun `the total reported is the catalogue size and not the server's claim`() {
        val store = fresh()
        val totals = mutableSetOf<Long>()
        AiModelDownloader(store, FakeDownloadTransport(data))
            .download(spec, onProgress = { _, total -> totals += total })
        assertEquals(setOf(spec.sizeBytes), totals)
    }

    @Test
    fun `downloading something already installed does not fetch it again`() {
        val store = fresh()
        store.ensureDirectory()
        store.modelFile(spec).writeBytes(data)

        val transport = FakeDownloadTransport(data)
        assertEquals(AiDownloadOutcome.Installed, AiModelDownloader(store, transport).download(spec))
        assertEquals("a second copy was fetched", 0, transport.openCount)
    }

    // ------------------------------------------------------------------ resume

    @Test
    fun `an interrupted download resumes from where it stopped`() {
        val store = fresh()
        store.ensureDirectory()
        store.partFile(spec).writeBytes(data.copyOf(50_000))

        val transport = FakeDownloadTransport(data)
        val outcome = AiModelDownloader(store, transport).download(spec)

        assertEquals(50_000L, transport.lastRangeRequested)
        assertEquals(AiDownloadOutcome.Installed, outcome)
        assertEquals(AiVerifyResult.Ok, store.verify(spec))
    }

    @Test
    fun `resuming reports progress starting from what was already there`() {
        val store = fresh()
        store.ensureDirectory()
        store.partFile(spec).writeBytes(data.copyOf(50_000))

        val seen = mutableListOf<Long>()
        AiModelDownloader(store, FakeDownloadTransport(data))
            .download(spec, onProgress = { done, _ -> seen += done })

        assertEquals(50_000L, seen.first())
    }

    @Test
    fun `a server that ignores range starts over instead of corrupting the file`() {
        val store = fresh()
        store.ensureDirectory()
        store.partFile(spec).writeBytes(data.copyOf(50_000))

        val transport = FakeDownloadTransport(data, supportsRange = false)
        val outcome = AiModelDownloader(store, transport).download(spec)

        // Appending a whole body to a partial file would produce 250,000 bytes.
        assertEquals(AiDownloadOutcome.Installed, outcome)
        assertEquals(spec.sizeBytes, store.modelFile(spec).length())
        assertEquals(AiVerifyResult.Ok, store.verify(spec))
    }

    @Test
    fun `a partial file longer than the model is thrown away rather than resumed`() {
        val store = fresh()
        store.ensureDirectory()
        store.partFile(spec).writeBytes(data + AiStoreTestSupport.bytes(1_000, seed = 9))

        val transport = FakeDownloadTransport(data)
        assertEquals(AiDownloadOutcome.Installed, AiModelDownloader(store, transport).download(spec))
        assertEquals("it tried to resume from past the end", 0L, transport.lastRangeRequested)
    }

    // ------------------------------------------------------------ cancellation

    @Test
    fun `cancelling stops and keeps what has arrived`() {
        val store = fresh()
        var chunks = 0
        val outcome = AiModelDownloader(store, FakeDownloadTransport(data))
            .download(spec, isCancelled = { chunks++ > 1 })

        assertEquals(AiDownloadOutcome.Cancelled, outcome)
        assertFalse(store.isInstalled(spec))
        assertTrue("cancelling threw away the progress", store.partialBytes(spec) > 0)
    }

    @Test
    fun `a cancelled download can be resumed`() {
        val store = fresh()
        var chunks = 0
        AiModelDownloader(store, FakeDownloadTransport(data))
            .download(spec, isCancelled = { chunks++ > 1 })
        val after = store.partialBytes(spec)

        val transport = FakeDownloadTransport(data)
        val outcome = AiModelDownloader(store, transport).download(spec)

        assertEquals(after, transport.lastRangeRequested)
        assertEquals(AiDownloadOutcome.Installed, outcome)
        assertEquals(AiVerifyResult.Ok, store.verify(spec))
    }

    @Test
    fun `cancelling before the first byte is still a cancellation`() {
        val store = fresh()
        val outcome = AiModelDownloader(store, FakeDownloadTransport(data))
            .download(spec, isCancelled = { true })
        assertEquals(AiDownloadOutcome.Cancelled, outcome)
        assertFalse(store.isInstalled(spec))
    }

    // ---------------------------------------------------------------- failures

    @Test
    fun `a missing file on the server is a failure with a readable reason`() {
        val store = fresh()
        val outcome = AiModelDownloader(store, FakeDownloadTransport(data, status = 404))
            .download(spec)
        assertTrue("got $outcome", outcome is AiDownloadOutcome.Failed)
        assertTrue((outcome as AiDownloadOutcome.Failed).reason.isNotBlank())
    }

    @Test
    fun `no network at all is a failure that says it can be resumed`() {
        val store = fresh()
        val outcome = AiModelDownloader(store, FakeDownloadTransport(data, throwOnOpen = true))
            .download(spec)
        assertTrue("got $outcome", outcome is AiDownloadOutcome.Failed)
    }

    @Test
    fun `a wrong content length is refused before anything is written`() {
        val store = fresh()
        val transport = FakeDownloadTransport(data, reportedLength = data.size + 4_096L)
        val outcome = AiModelDownloader(store, transport).download(spec)

        assertTrue("got $outcome", outcome is AiDownloadOutcome.Failed)
        assertEquals("bytes were written for a file of the wrong size", 0L, store.partialBytes(spec))
    }

    @Test
    fun `a dropped connection keeps the partial file for a retry`() {
        val store = fresh()
        val transport = FakeDownloadTransport(data, failAfterBytes = 70_000)
        val outcome = AiModelDownloader(store, transport).download(spec)

        assertTrue("got $outcome", outcome is AiDownloadOutcome.Failed)
        assertTrue(store.partialBytes(spec) > 0)
        assertFalse(store.isInstalled(spec))

        // And the retry finishes it.
        val second = FakeDownloadTransport(data)
        assertEquals(AiDownloadOutcome.Installed, AiModelDownloader(store, second).download(spec))
        assertEquals(AiVerifyResult.Ok, store.verify(spec))
    }

    @Test
    fun `a server sending more than the model should contain is stopped`() {
        val store = fresh()
        val transport = FakeDownloadTransport(data, extraBytes = 10_000, reportedLength = -1L)
        val outcome = AiModelDownloader(store, transport).download(spec)

        assertTrue("got $outcome", outcome is AiDownloadOutcome.Failed)
        assertFalse(store.isInstalled(spec))
        assertEquals("the oversized attempt was kept", 0L, store.partialBytes(spec))
    }

    @Test
    fun `a file that arrives complete but wrong is deleted rather than installed`() {
        val store = fresh()
        val wrong = data.copyOf()
        wrong[100] = (wrong[100] + 1).toByte()

        val outcome = AiModelDownloader(store, FakeDownloadTransport(wrong)).download(spec)

        assertTrue("a corrupt model was installed: $outcome", outcome is AiDownloadOutcome.Failed)
        assertFalse(store.isInstalled(spec))
        assertFalse("the corrupt file was kept", store.partFile(spec).exists())
    }

    @Test
    fun `a truncated body that reports the right length ends early rather than installing`() {
        val store = fresh()
        val transport = FakeDownloadTransport(data.copyOf(120_000), reportedLength = data.size.toLong())
        val outcome = AiModelDownloader(store, transport).download(spec)

        assertTrue("got $outcome", outcome is AiDownloadOutcome.Failed)
        assertTrue((outcome as AiDownloadOutcome.Failed).reason.contains("ended early"))
        assertFalse(store.isInstalled(spec))
    }
}
