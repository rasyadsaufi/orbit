package com.squid.orbit.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The status is the one thing every AI screen renders, so what it must be is
 * *one* thing — the same one, every time, for the same phone.
 */
class AiStatusTest {

    private val ok: AiReadiness = AiReadiness.Supported

    private fun blocked(vararg reasons: AiBlocker): AiReadiness =
        AiReadiness.Unsupported(reasons.toList())

    private val plenty = AiStorage(availableBytes = 8_000_000_000L, requiredBytes = 1_600_000_000L)
    private val cramped = AiStorage(availableBytes = 900_000_000L, requiredBytes = 1_600_000_000L)

    private fun status(
        readiness: AiReadiness? = ok,
        presence: AiModelPresence = AiModelPresence.Absent,
        room: Boolean = true,
    ) = resolveAiStatus(readiness, presence, if (room) plenty else cramped)

    // ------------------------------------------------------------ the order

    @Test
    fun `unread device facts are checking, not a blocker`() {
        assertEquals(AiStatus.Checking, status(readiness = null))
    }

    @Test
    fun `a build with no runtime says so and nothing else`() {
        assertEquals(AiStatus.RuntimeUnavailable, status(readiness = blocked(AiBlocker.NoRuntime)))
    }

    @Test
    fun `only the most fundamental blocker is reported`() {
        // A phone with every problem at once gets one sentence, and it is the
        // one that makes the others moot.
        val everything = blocked(
            AiBlocker.NoRuntime,
            AiBlocker.UnsupportedCpu,
            AiBlocker.UnsupportedAndroidVersion,
            AiBlocker.NotEnoughMemory,
            AiBlocker.NotEnoughStorage,
        )
        assertEquals(AiStatus.RuntimeUnavailable, status(readiness = everything))
    }

    @Test
    fun `the cpu comes before the android version`() {
        assertEquals(
            AiStatus.UnsupportedCpu,
            status(readiness = blocked(AiBlocker.UnsupportedCpu, AiBlocker.UnsupportedAndroidVersion)),
        )
    }

    @Test
    fun `the android version comes before memory`() {
        assertEquals(
            AiStatus.UnsupportedAndroidVersion,
            status(readiness = blocked(AiBlocker.UnsupportedAndroidVersion, AiBlocker.NotEnoughMemory)),
        )
    }

    @Test
    fun `memory comes before anything about the model`() {
        assertEquals(
            AiStatus.NotEnoughMemory,
            status(readiness = blocked(AiBlocker.NotEnoughMemory), presence = AiModelPresence.Ready),
        )
    }

    // ----------------------------------------------------------- the model

    @Test
    fun `a capable phone with no model says the model is not downloaded`() {
        assertEquals(AiStatus.ModelNotDownloaded, status())
    }

    @Test
    fun `a downloaded model is ready`() {
        assertEquals(AiStatus.ModelReady, status(presence = AiModelPresence.Ready))
    }

    @Test
    fun `a download in progress carries its figures`() {
        val result = status(presence = AiModelPresence.Downloading(500, 1_000))
        assertEquals(AiStatus.ModelDownloading(500, 1_000), result)
    }

    @Test
    fun `a stopped download says it is unfinished`() {
        assertEquals(
            AiStatus.ModelPartlyDownloaded(400, 1_000),
            status(presence = AiModelPresence.Partial(400, 1_000)),
        )
    }

    @Test
    fun `a failure carries its reason through unchanged`() {
        assertEquals(
            AiStatus.ModelFailed("the server refused"),
            status(presence = AiModelPresence.Failed("the server refused")),
        )
    }

    // ----------------------------------------------------------- storage

    @Test
    fun `a full phone with no model cannot download`() {
        assertEquals(
            AiStatus.NotEnoughStorage(900_000_000L, 1_600_000_000L),
            status(room = false),
        )
    }

    @Test
    fun `not enough storage says how much more is needed`() {
        // "Free some space" is not an instruction anybody can follow. Both
        // numbers are known at the moment this is decided.
        val short = AiStatus.NotEnoughStorage(availableBytes = 900_000_000L, requiredBytes = 1_600_000_000L)
        assertEquals(700_000_000L, short.shortfallBytes)

        val detail = short.detail()
        assertTrue(detail, detail.contains("1.60 GB"))
        assertTrue(detail, detail.contains("900 MB"))
        assertTrue(detail, detail.contains("700 MB"))
    }

    @Test
    fun `a shortfall is never negative`() {
        val plentyLeft = AiStatus.NotEnoughStorage(availableBytes = 9_000_000_000L, requiredBytes = 1_600_000_000L)
        assertEquals(0L, plentyLeft.shortfallBytes)
    }

    @Test
    fun `storage knows whether there is room`() {
        assertTrue(AiStorage(1_600_000_000L, 1_600_000_000L).hasRoom)
        assertTrue(AiStorage(1_600_000_001L, 1_600_000_000L).hasRoom)
        assertFalse(AiStorage(1_599_999_999L, 1_600_000_000L).hasRoom)
    }

    @Test
    fun `a full phone that already has the model is ready`() {
        // The whole reason storage is ordered after the model: refusing to run
        // a model that is already on disk, citing space to download it, is the
        // most annoying kind of wrong.
        assertEquals(
            AiStatus.ModelReady,
            status(presence = AiModelPresence.Ready, room = false),
        )
    }

    @Test
    fun `a full phone cannot resume a partial download either`() {
        assertEquals(
            AiStatus.NotEnoughStorage(900_000_000L, 1_600_000_000L),
            status(presence = AiModelPresence.Partial(400, 1_000), room = false),
        )
    }

    @Test
    fun `a download already running is not interrupted by a storage reading`() {
        assertEquals(
            AiStatus.ModelDownloading(10, 1_000),
            status(presence = AiModelPresence.Downloading(10, 1_000), room = false),
        )
    }

    // ------------------------------------------------------------ helpers

    @Test
    fun `only ready can run`() {
        assertTrue(AiStatus.ModelReady.canRun)
        for (other in listOf(
            AiStatus.Checking,
            AiStatus.RuntimeUnavailable,
            AiStatus.UnsupportedCpu,
            AiStatus.UnsupportedAndroidVersion,
            AiStatus.NotEnoughMemory,
            AiStatus.NotEnoughStorage(1, 2),
            AiStatus.ModelNotDownloaded,
            AiStatus.ModelPartlyDownloaded(1, 2),
            AiStatus.ModelDownloading(1, 2),
            AiStatus.ModelFailed("x"),
        )) {
            assertFalse(other.toString(), other.canRun)
        }
    }

    @Test
    fun `hard blockers are the ones a download would not fix`() {
        assertTrue(AiStatus.RuntimeUnavailable.isHardBlocker)
        assertTrue(AiStatus.UnsupportedCpu.isHardBlocker)
        assertTrue(AiStatus.UnsupportedAndroidVersion.isHardBlocker)
        assertTrue(AiStatus.NotEnoughMemory.isHardBlocker)

        assertFalse(AiStatus.NotEnoughStorage(1, 2).isHardBlocker)
        assertFalse(AiStatus.ModelNotDownloaded.isHardBlocker)
        assertFalse(AiStatus.ModelReady.isHardBlocker)
        assertFalse(AiStatus.Checking.isHardBlocker)
    }

    // ------------------------------------------------------------- wording

    @Test
    fun `every status has a headline and a sentence`() {
        val all = listOf(
            AiStatus.Checking,
            AiStatus.RuntimeUnavailable,
            AiStatus.UnsupportedCpu,
            AiStatus.UnsupportedAndroidVersion,
            AiStatus.NotEnoughMemory,
            AiStatus.NotEnoughStorage(1, 2),
            AiStatus.ModelNotDownloaded,
            AiStatus.ModelPartlyDownloaded(1, 2),
            AiStatus.ModelDownloading(1, 2),
            AiStatus.ModelFailed("the server refused"),
            AiStatus.ModelReady,
        )
        for (status in all) {
            assertTrue(status.toString(), status.headline().isNotBlank())
            assertTrue(status.toString(), status.detail().isNotBlank())
            // No jargon in a status line.
            for (word in listOf("null", "minSdk", "ABI", "JNI", "gguf", "SDK_INT")) {
                assertFalse("$status mentions $word", status.headline().contains(word))
            }
        }
    }

    @Test
    fun `a failure shows the reason it was given rather than a generic line`() {
        assertEquals("the server refused", AiStatus.ModelFailed("the server refused").detail())
    }

    @Test
    fun `the runtime explanation names what is actually missing`() {
        assertTrue(AiStatus.RuntimeUnavailable.detail().contains("llama.cpp"))
    }
}
