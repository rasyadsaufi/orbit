package com.squid.orbit.feature.ai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiCapabilityTest {

    private val spec = AiModels.Default

    private fun phone(
        abis: List<String> = listOf("arm64-v8a", "armeabi-v7a"),
        sdk: Int = 34,
        ram: Long = 8L * 1024 * 1024 * 1024,
        storage: Long = 20L * 1024 * 1024 * 1024,
    ) = AiDeviceProfile(abis, sdk, ram, storage)

    private fun reasons(readiness: AiReadiness): List<AiBlocker> = when (readiness) {
        AiReadiness.Supported -> emptyList()
        is AiReadiness.Unsupported -> readiness.reasons
    }

    @Test
    fun `a capable phone with a runtime is supported`() {
        assertEquals(AiReadiness.Supported, AiCapability.evaluate(phone(), spec, true))
    }

    @Test
    fun `phase 1 has no runtime so every phone is blocked`() {
        val result = AiCapability.evaluate(phone(), spec, false)
        assertEquals(listOf(AiBlocker.NoRuntime), reasons(result))
    }

    @Test
    fun `a 32 bit phone is blocked on its processor`() {
        val result = AiCapability.evaluate(phone(abis = listOf("armeabi-v7a")), spec, true)
        assertEquals(listOf(AiBlocker.UnsupportedCpu), reasons(result))
    }

    @Test
    fun `an emulator on x86_64 is allowed`() {
        val result = AiCapability.evaluate(phone(abis = listOf("x86_64")), spec, true)
        assertEquals(AiReadiness.Supported, result)
    }

    @Test
    fun `the android floor is orbit's own floor and not the upstream binding's`() {
        // The whole minSdk investigation in one assertion: Orbit does not raise
        // its floor to 33 to gain this feature.
        assertEquals(26, AiCapability.MinimumSdkInt)
        assertEquals(AiReadiness.Supported, AiCapability.evaluate(phone(sdk = 26), spec, true))
    }

    @Test
    fun `android 7 is below the floor`() {
        val result = AiCapability.evaluate(phone(sdk = 25), spec, true)
        assertEquals(listOf(AiBlocker.UnsupportedAndroidVersion), reasons(result))
    }

    @Test
    fun `a phone with 3 gigabytes of memory is blocked`() {
        val result = AiCapability.evaluate(phone(ram = 3L * 1024 * 1024 * 1024), spec, true)
        assertEquals(listOf(AiBlocker.NotEnoughMemory), reasons(result))
    }

    @Test
    fun `a real 4 gigabyte phone is not rejected by arithmetic`() {
        // totalMem reports what the kernel manages, not what the box says: a
        // 4 GB phone reads around 3.6-3.8 GiB once the bootloader, kernel and
        // GPU carveout are taken out. A 4 GiB threshold would reject all of
        // them, and this is exactly the kind of off-by-a-reserved-region that
        // nobody notices until it is somebody's phone.
        val realFourGigabyteReadings = listOf(
            3_600L * 1024 * 1024,
            3_700L * 1024 * 1024,
            3_800L * 1024 * 1024,
        )
        for (ram in realFourGigabyteReadings) {
            assertEquals(
                "a 4 GB phone reporting $ram bytes was rejected",
                AiReadiness.Supported,
                AiCapability.evaluate(phone(ram = ram), spec, true),
            )
        }
    }

    @Test
    fun `a 3 gigabyte phone is still blocked after the adjustment`() {
        // The floor moved to admit real 4 GB phones; it must not have moved so
        // far that a 3 GB phone gets through.
        for (ram in listOf(2_700L * 1024 * 1024, 3_000L * 1024 * 1024, 3_400L * 1024 * 1024)) {
            val result = AiCapability.evaluate(phone(ram = ram), spec, true)
            assertEquals("$ram bytes was allowed", listOf(AiBlocker.NotEnoughMemory), reasons(result))
        }
    }

    @Test
    fun `storage must hold the model and some headroom`() {
        val exactly = spec.sizeBytes + AiCapability.StorageHeadroomBytes
        assertTrue(AiCapability.hasRoomFor(spec, exactly))
        assertFalse(AiCapability.hasRoomFor(spec, exactly - 1))
        assertFalse(AiCapability.hasRoomFor(spec, spec.sizeBytes))
    }

    @Test
    fun `a phone that is wrong in several ways is told all of them at once`() {
        val result = AiCapability.evaluate(
            phone(abis = listOf("armeabi-v7a"), sdk = 21, ram = 2L * 1024 * 1024 * 1024, storage = 0),
            spec,
            nativeRuntimeAvailable = false,
        )
        assertEquals(
            listOf(
                AiBlocker.NoRuntime,
                AiBlocker.UnsupportedCpu,
                AiBlocker.UnsupportedAndroidVersion,
                AiBlocker.NotEnoughMemory,
                AiBlocker.NotEnoughStorage,
            ),
            reasons(result),
        )
    }

    @Test
    fun `blockers are reported in a fixed order`() {
        // Order matters: the screen shows them as a list and a list that
        // reshuffles between two readings of the same phone looks like a bug.
        val result = AiCapability.evaluate(
            phone(ram = 1L, storage = 1L),
            spec,
            nativeRuntimeAvailable = true,
        )
        assertEquals(listOf(AiBlocker.NotEnoughMemory, AiBlocker.NotEnoughStorage), reasons(result))
    }

    @Test
    fun `every blocker has an explanation with no jargon in it`() {
        for (blocker in AiBlocker.entries) {
            val text = AiCapability.explain(blocker)
            assertTrue(blocker.name, text.isNotBlank())
            assertTrue(blocker.name, text.endsWith("."))
            for (jargon in listOf("ABI", "minSdk", "SDK_INT", "gguf", "JNI", "null")) {
                assertFalse("$blocker mentions $jargon", text.contains(jargon))
            }
        }
    }

    @Test
    fun `required storage is the file plus the headroom`() {
        assertEquals(
            spec.sizeBytes + AiCapability.StorageHeadroomBytes,
            AiCapability.storageRequiredFor(spec),
        )
    }
}
