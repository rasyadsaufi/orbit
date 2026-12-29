package com.squid.orbit.feature.ai.domain

import androidx.compose.runtime.Immutable

/**
 * Whether this phone can run a local model at all, decided before anything is
 * downloaded.
 *
 * ## Why this is a pure function
 *
 * Because the alternative is finding out at the end. A person on a 2 GB phone
 * who is allowed to download 1.2 GB and then watch the app get killed by the
 * out-of-memory reaper has been failed twice — once by the crash and once by the
 * gigabyte. Every input here is a fact that can be read in a millisecond, and
 * every one of them is passed in rather than read from `Build` or
 * `ActivityManager` inside this file, so the whole decision is testable off the
 * device.
 *
 * ## What this file deliberately does not decide
 *
 * It does not decide whether the *native runtime exists in this build*. That is
 * `nativeRuntimeAvailable`, passed in, because during Phase 1 it is simply
 * false everywhere — there is no native module yet — and the screens must be
 * honest about that rather than pretending a download would help.
 */

/** A reason the AI feature is not available, in the order worth telling someone. */
enum class AiBlocker {
    /** This build has no inference runtime compiled into it. Phase 1: always. */
    NoRuntime,

    /** No 64-bit ARM. A 32-bit phone cannot address the model. */
    UnsupportedCpu,

    /** Android too old for the runtime this build carries. */
    UnsupportedAndroidVersion,

    /** Not enough RAM to hold the weights plus the rest of the phone's life. */
    NotEnoughMemory,

    /** Not enough free storage for the file plus working room. */
    NotEnoughStorage,
}

/** The device facts the decision needs. Read once, passed in, never global. */
@Immutable
data class AiDeviceProfile(
    /** `Build.SUPPORTED_ABIS`, in the system's own order of preference. */
    val supportedAbis: List<String>,
    /** `Build.VERSION.SDK_INT`. */
    val sdkInt: Int,
    /** Total physical RAM, from `ActivityManager.MemoryInfo.totalMem`. */
    val totalRamBytes: Long,
    /** Usable bytes on the volume the model would be written to. */
    val usableStorageBytes: Long,
)

/** The answer. Sealed, so a screen handling it has no default branch to forget. */
sealed interface AiReadiness {
    /** Everything checks out. Nothing has been downloaded yet; this is permission, not readiness to generate. */
    data object Supported : AiReadiness

    /** At least one hard blocker. [reasons] is never empty and is in [AiBlocker] declaration order. */
    data class Unsupported(val reasons: List<AiBlocker>) : AiReadiness
}

object AiCapability {

    /**
     * The only CPU Orbit will run a model on.
     *
     * `armeabi-v7a` is 32-bit: the address space alone rules it out, and no
     * phone that is 32-bit-only has the memory either. `x86_64` builds fine and
     * is genuinely useful on an emulator, so it is allowed — a developer being
     * able to exercise this on a desktop is worth one line.
     */
    val SupportedAbis: List<String> = listOf("arm64-v8a", "x86_64")

    /**
     * The Android version floor for the AI feature specifically.
     *
     * **This is deliberately a separate number from Orbit's `minSdk`, and it is
     * deliberately equal to it.**
     *
     * The upstream llama.cpp Android binding ships with `minSdk = 33`, but that
     * number is a maintenance policy, not a technical requirement: its
     * `CMakeLists.txt` never sets `ANDROID_PLATFORM` (the toolchain derives it
     * from Gradle), its library manifest is empty, and nothing in its Kotlin or
     * its C++ touches an API newer than 26. So Orbit builds the runtime for its
     * own floor instead of raising the floor for the whole app — Money, Gym and
     * Notes keep working on Android 8.
     *
     * 26 is not arbitrary and not lower by accident: the binding annotates every
     * JNI method with `@FastNative`, which arrived in API 26. That is the real
     * floor.
     *
     * If the arm64 build ever turns out to need something newer, this constant
     * is the one line that changes, and the feature gates itself off below it
     * while the rest of Orbit is untouched. That is the whole reason it exists
     * as a constant rather than as a hard-coded `26` in an `if`.
     */
    const val MinimumSdkInt: Int = 26

    /**
     * Memory floor.
     *
     * A Q4_K_M 1.7B model is about 1.2 GB of weights, and llama.cpp memory-maps
     * them rather than reading them in — so the working set is real but the
     * pages are evictable. What kills the app is not the weights, it is the
     * weights plus the KV cache plus Compose plus whatever else Android is
     * holding. A 4 GB phone is the point below which that stops being
     * survivable with a browser open.
     *
     * Stated as total physical RAM rather than free RAM on purpose: free RAM on
     * Android is a number that means almost nothing, because the system fills
     * it with cache and gives it back on demand. Total RAM is a property of the
     * phone and is stable enough to decide with.
     *
     * ## Why this is 3.5 GiB and not 4
     *
     * Because `ActivityManager.MemoryInfo.totalMem` is not what the box says.
     * It reports the memory the kernel manages, after the bootloader, the
     * kernel image, the GPU carveout and the other reserved regions are taken
     * out — so a phone sold as "4 GB" reports somewhere around 3.6–3.8 GiB, and
     * a 4 GiB threshold would reject every single one of them.
     *
     * The honest floor is therefore expressed as what a 4 GB device actually
     * reports, with enough room underneath that a 3 GB device still fails.
     * The same arithmetic applies to an emulator: a 4096 MB AVD reports well
     * under 4 GiB.
     */
    const val MinimumRamBytes: Long = 3_500L * 1024 * 1024

    /**
     * Working room demanded on top of the model file itself.
     *
     * The download writes to a `.part` file and only then moves it into place,
     * so at no point are there two copies — but a phone whose storage is within
     * 300 MB of full is a phone where the download will fail near the end for
     * some other reason, and failing before starting is kinder.
     */
    const val StorageHeadroomBytes: Long = 300L * 1024 * 1024

    /** Total free space required before a download of [spec] should be offered. */
    fun storageRequiredFor(spec: AiModelSpec): Long = spec.sizeBytes + StorageHeadroomBytes

    /**
     * The decision.
     *
     * Every blocker is collected rather than returning at the first one, because
     * a person on an old phone with a full disk deserves to be told both things
     * at once instead of clearing 2 GB and then learning it was never going to
     * work.
     */
    fun evaluate(
        profile: AiDeviceProfile,
        spec: AiModelSpec,
        nativeRuntimeAvailable: Boolean,
    ): AiReadiness {
        val reasons = buildList {
            if (!nativeRuntimeAvailable) add(AiBlocker.NoRuntime)
            if (profile.supportedAbis.none { it in SupportedAbis }) add(AiBlocker.UnsupportedCpu)
            if (profile.sdkInt < MinimumSdkInt) add(AiBlocker.UnsupportedAndroidVersion)
            if (profile.totalRamBytes < MinimumRamBytes) add(AiBlocker.NotEnoughMemory)
            if (profile.usableStorageBytes < storageRequiredFor(spec)) add(AiBlocker.NotEnoughStorage)
        }
        return if (reasons.isEmpty()) AiReadiness.Supported else AiReadiness.Unsupported(reasons)
    }

    /**
     * Whether storage alone is sufficient, asked separately.
     *
     * A phone can be entirely capable and merely full this afternoon. That is a
     * different conversation from "this phone cannot do this", and the download
     * button needs to ask it again at the moment of the tap rather than trusting
     * a reading taken when the screen opened.
     */
    fun hasRoomFor(spec: AiModelSpec, usableStorageBytes: Long): Boolean =
        usableStorageBytes >= storageRequiredFor(spec)

    /** One sentence per blocker, in the person's language rather than the machine's. */
    fun explain(blocker: AiBlocker): String = when (blocker) {
        AiBlocker.NoRuntime ->
            "This build of Orbit doesn't include the on-device model runtime yet."
        AiBlocker.UnsupportedCpu ->
            "This phone's processor isn't 64-bit ARM, which the model runtime needs."
        AiBlocker.UnsupportedAndroidVersion ->
            "On-device AI needs Android 8.0 or newer."
        AiBlocker.NotEnoughMemory ->
            "This phone has less memory than the model needs to run without being closed."
        AiBlocker.NotEnoughStorage ->
            "There isn't enough free storage for the model file."
    }
}
