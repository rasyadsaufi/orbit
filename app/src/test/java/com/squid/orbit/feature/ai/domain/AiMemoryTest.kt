package com.squid.orbit.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reading a memory snapshot.
 *
 * No megabyte threshold from any device is asserted here. What is asserted is
 * that the four places memory can be stay separable, and that "the runtime
 * still owns a model" is read from the runtime's own words rather than guessed
 * at from a total.
 */
class AiMemoryTest {

    private val afterLoad = AiMemorySnapshot(
        totalPssKb = 1_903_000,
        nativePssKb = 1_760_000,
        dalvikPssKb = 60_000,
        otherPssKb = 83_000,
        nativeOwnership = "model=yes context=yes sampler=yes batch=yes templates=yes " +
            "systemTokens=618 modelBytes=1282439584 ctx=4096",
    )

    private val afterRelease = afterLoad.copy(
        totalPssKb = 1_883_000,
        nativeOwnership = "model=no context=no sampler=no batch=no templates=no systemTokens=0",
    )

    @Test
    fun `ownership is read from the runtime's own words`() {
        assertTrue(afterLoad.ownsModel)
        assertTrue(afterLoad.ownsContext)
        assertFalse(afterRelease.ownsModel)
        assertFalse(afterRelease.ownsContext)
    }

    @Test
    fun `a model still owned is called a leak and not an allocator`() {
        // The distinction the whole breakdown exists for. A total of 1,883 MB
        // says nothing; "model=yes" says everything.
        assertTrue(afterLoad.diagnose().contains("leak"))
    }

    @Test
    fun `native memory with nothing owned points at retained pages`() {
        val verdict = afterRelease.diagnose()
        assertFalse(verdict.contains("leak"))
        assertTrue(verdict.contains("retained") || verdict.contains("allocator"))
    }

    @Test
    fun `memory that is not the runtime's is not blamed on it`() {
        val javaHeavy = AiMemorySnapshot(
            totalPssKb = 300_000,
            nativePssKb = 90_000,
            dalvikPssKb = 150_000,
            otherPssKb = 60_000,
            nativeOwnership = "model=no context=no",
        )
        assertTrue(javaHeavy.diagnose().contains("not llama's"))
    }

    @Test
    fun `the description keeps the four places apart`() {
        val text = afterLoad.describe()
        for (place in listOf("total", "native", "java", "other")) {
            assertTrue("no $place in the breakdown", text.contains(place))
        }
        assertTrue("the runtime's own words are missing", text.contains("model=yes"))
    }

    @Test
    fun `a platform that will not say is not reported as zero`() {
        val unknown = AiMemorySnapshot()
        assertEquals("-", unknown.totalPssKb.asMegabytes())
        assertTrue(unknown.describe().contains("-"))
        assertFalse(unknown.ownsModel)
    }

    @Test
    fun `kilobytes read as megabytes`() {
        assertEquals("1 MB", 1_024.asMegabytes())
        assertEquals("1883 MB", 1_928_192.asMegabytes())
    }

    @Test
    fun `an empty ownership line never claims a model`() {
        // No runtime in this build: the honest answer is "owns nothing", not a
        // string match that happens to fail.
        val none = AiMemorySnapshot(totalPssKb = 126_000, nativeOwnership = "")
        assertFalse(none.ownsModel)
        assertFalse(none.ownsContext)
    }
}
