package com.squid.orbit.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The catalogue is a set of constants, so these tests guard against a typo
 * rather than against a bug in logic. That is worth doing: a wrong digit in a
 * SHA-256 is invisible to review and surfaces as a download that always fails,
 * on someone else's phone, after a gigabyte.
 */
class AiModelTest {

    @Test
    fun `every catalogue entry is well formed`() {
        for (spec in AiModels.all) {
            assertTrue("${spec.id} is malformed", spec.isWellFormed)
        }
    }

    @Test
    fun `the default model is in the catalogue`() {
        assertTrue(AiModels.Default in AiModels.all)
    }

    @Test
    fun `ids are unique`() {
        val ids = AiModels.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `the pinned Qwen3 file is the one that was probed`() {
        val spec = AiModels.Qwen3_1_7B_Q4_K_M
        assertEquals("Qwen_Qwen3-1.7B-Q4_K_M.gguf", spec.fileName)
        assertEquals(1_282_439_584L, spec.sizeBytes)
        assertEquals(
            "72c5c3cb38fa32d5256e2fe30d03e7a64c6c79e668ad84057e3bd66e250b24fb",
            spec.sha256,
        )
    }

    @Test
    fun `the download address is https and names the same file`() {
        val spec = AiModels.Qwen3_1_7B_Q4_K_M
        assertTrue(spec.downloadUrl.startsWith("https://"))
        assertTrue(spec.downloadUrl.endsWith(spec.fileName))
    }

    @Test
    fun `an unknown id is null rather than a default`() {
        assertNull(AiModels.byId("some-model-a-future-release-removed"))
        assertNotNull(AiModels.byId(AiModels.Default.id))
    }

    @Test
    fun `a file name that could escape its directory is not well formed`() {
        val bad = AiModels.Default.copy(fileName = "../../etc/passwd.gguf")
        assertFalse(bad.isWellFormed)
    }

    @Test
    fun `a plain http address is not well formed`() {
        val bad = AiModels.Default.copy(downloadUrl = "http://example.com/model.gguf")
        assertFalse(bad.isWellFormed)
    }

    @Test
    fun `a hash of the wrong length is not well formed`() {
        assertFalse(AiModels.Default.copy(sha256 = "abc123").isWellFormed)
    }

    @Test
    fun `an uppercase hash is not well formed`() {
        val upper = AiModels.Default.sha256.uppercase()
        assertFalse(AiModels.Default.copy(sha256 = upper).isWellFormed)
    }

    @Test
    fun `the label names the model and its quantisation`() {
        assertEquals("Qwen3 1.7B · Q4_K_M", AiModels.Qwen3_1_7B_Q4_K_M.label)
    }
}
