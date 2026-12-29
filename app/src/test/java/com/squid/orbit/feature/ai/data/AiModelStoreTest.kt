package com.squid.orbit.feature.ai.data

import com.squid.orbit.feature.ai.domain.AiModels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AiModelStoreTest {

    private val data = AiStoreTestSupport.bytes(4_096)
    private val spec = AiStoreTestSupport.specFor(data)

    private fun store(): Pair<AiModelStore, File> {
        val root = AiStoreTestSupport.tempRoot()
        return AiModelStore(root) to root
    }

    // ------------------------------------------------------------ the layout

    @Test
    fun `a partial download is a different file from a finished one`() {
        val (store, _) = store()
        assertEquals("test-model.gguf", store.modelFile(spec).name)
        assertEquals("test-model.gguf.part", store.partFile(spec).name)
    }

    @Test
    fun `the directory is created on demand and creating it twice is fine`() {
        val root = File(AiStoreTestSupport.tempRoot(), "nested/ai-models")
        val store = AiModelStore(root)
        assertTrue(store.ensureDirectory())
        assertTrue(store.ensureDirectory())
        assertTrue(root.isDirectory)
    }

    @Test
    fun `a file name that could escape the directory is refused`() {
        val (store, _) = store()
        val hostile = spec.copy(fileName = "../../../etc/passwd")
        val threw = runCatching { store.modelFile(hostile) }.isFailure
        assertTrue("the store accepted a traversing file name", threw)
    }

    // -------------------------------------------------------- what is installed

    @Test
    fun `nothing is installed to begin with`() {
        val (store, _) = store()
        assertFalse(store.isInstalled(spec))
        assertNull(store.installedPath(spec))
        assertEquals(0L, store.partialBytes(spec))
        assertEquals(0L, store.bytesOnDisk(spec))
    }

    @Test
    fun `a part file is never counted as installed`() {
        val (store, _) = store()
        store.ensureDirectory()
        store.partFile(spec).writeBytes(data)
        assertFalse("a partial file was treated as a model", store.isInstalled(spec))
        assertNull(store.installedPath(spec))
        assertEquals(data.size.toLong(), store.partialBytes(spec))
    }

    @Test
    fun `a file of the wrong length is not installed`() {
        val (store, _) = store()
        store.ensureDirectory()
        store.modelFile(spec).writeBytes(data.copyOf(data.size - 1))
        assertFalse(store.isInstalled(spec))
    }

    // ------------------------------------------------------------ verification

    @Test
    fun `verifying the right bytes succeeds`() {
        val (store, _) = store()
        store.ensureDirectory()
        store.modelFile(spec).writeBytes(data)
        assertEquals(AiVerifyResult.Ok, store.verify(spec))
    }

    @Test
    fun `a missing file is reported as missing`() {
        val (store, _) = store()
        assertEquals(AiVerifyResult.Missing, store.verify(spec))
    }

    @Test
    fun `a short file is reported with both lengths`() {
        val (store, _) = store()
        store.ensureDirectory()
        store.modelFile(spec).writeBytes(data.copyOf(100))
        val result = store.verify(spec)
        assertTrue("got $result", result is AiVerifyResult.WrongSize)
        result as AiVerifyResult.WrongSize
        assertEquals(spec.sizeBytes, result.expected)
        assertEquals(100L, result.actual)
    }

    @Test
    fun `a file of the right length with the wrong contents is caught by the hash`() {
        val (store, _) = store()
        store.ensureDirectory()
        val tampered = data.copyOf()
        tampered[2_000] = (tampered[2_000] + 1).toByte()
        store.modelFile(spec).writeBytes(tampered)

        val result = store.verify(spec)
        assertTrue("a single flipped byte was not caught: $result", result is AiVerifyResult.WrongHash)
        assertEquals(spec.sha256, (result as AiVerifyResult.WrongHash).expected)
    }

    @Test
    fun `verification reports progress as it goes`() {
        val (store, _) = store()
        store.ensureDirectory()
        store.modelFile(spec).writeBytes(data)
        val seen = mutableListOf<Long>()
        store.verify(spec, onProgress = { seen += it })
        assertTrue(seen.isNotEmpty())
        assertEquals(spec.sizeBytes, seen.last())
    }

    // -------------------------------------------------------------- promotion

    @Test
    fun `promotion moves a verified part file into place`() {
        val (store, _) = store()
        store.ensureDirectory()
        store.partFile(spec).writeBytes(data)

        assertEquals(AiVerifyResult.Ok, store.promote(spec))
        assertTrue(store.isInstalled(spec))
        assertFalse("the part file survived promotion", store.partFile(spec).exists())
        assertEquals(store.modelFile(spec).absolutePath, store.installedPath(spec))
    }

    @Test
    fun `promotion refuses a corrupt part file and deletes it`() {
        val (store, _) = store()
        store.ensureDirectory()
        val tampered = data.copyOf()
        tampered[0] = (tampered[0] + 1).toByte()
        store.partFile(spec).writeBytes(tampered)

        val result = store.promote(spec)
        assertTrue("got $result", result is AiVerifyResult.WrongHash)
        assertFalse("a failed download was kept", store.partFile(spec).exists())
        assertFalse(store.isInstalled(spec))
    }

    @Test
    fun `promotion refuses a short part file and deletes it`() {
        val (store, _) = store()
        store.ensureDirectory()
        store.partFile(spec).writeBytes(data.copyOf(10))
        assertTrue(store.promote(spec) is AiVerifyResult.WrongSize)
        assertFalse(store.partFile(spec).exists())
    }

    @Test
    fun `promoting over an existing model replaces it`() {
        val (store, _) = store()
        store.ensureDirectory()
        store.modelFile(spec).writeBytes(ByteArray(5))
        store.partFile(spec).writeBytes(data)

        assertEquals(AiVerifyResult.Ok, store.promote(spec))
        assertTrue(store.isInstalled(spec))
        assertEquals(AiVerifyResult.Ok, store.verify(spec))
    }

    // --------------------------------------------------------------- deletion

    @Test
    fun `deleting removes the model and anything half-downloaded`() {
        val (store, _) = store()
        store.ensureDirectory()
        store.modelFile(spec).writeBytes(data)
        store.partFile(spec).writeBytes(ByteArray(64))

        assertTrue(store.delete(spec))
        assertFalse(store.modelFile(spec).exists())
        assertFalse(store.partFile(spec).exists())
        assertEquals(0L, store.bytesOnDisk(spec))
    }

    @Test
    fun `deleting nothing succeeds`() {
        val (store, _) = store()
        assertTrue(store.delete(spec))
    }

    @Test
    fun `discarding a partial leaves an installed model alone`() {
        val (store, _) = store()
        store.ensureDirectory()
        store.modelFile(spec).writeBytes(data)
        store.partFile(spec).writeBytes(ByteArray(64))

        store.discardPartial(spec)
        assertTrue(store.isInstalled(spec))
        assertEquals(0L, store.partialBytes(spec))
    }

    @Test
    fun `bytes on disk counts both files`() {
        val (store, _) = store()
        store.ensureDirectory()
        store.modelFile(spec).writeBytes(data)
        store.partFile(spec).writeBytes(ByteArray(100))
        assertEquals(spec.sizeBytes + 100L, store.bytesOnDisk(spec))
    }

    @Test
    fun `the real catalogue entry names a file the store will accept`() {
        val (store, _) = store()
        val file = store.modelFile(AiModels.Default)
        assertEquals(AiModels.Default.fileName, file.name)
    }
}
