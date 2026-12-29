package com.squid.orbit.feature.ai.domain

/**
 * One sentence about why the AI feature is or is not usable right now.
 *
 * ## Exactly one
 *
 * `AiCapability.evaluate` returns *every* blocker, which is the right answer
 * for a phone somebody is about to spend a gigabyte on: clear 2 GB and discover
 * the CPU was never going to work is a bad afternoon.
 *
 * It is the wrong answer for a status line. A card that lists "no runtime in
 * this build" and "not enough storage" together is asking the reader to work
 * out which one actually matters, and on a build with no runtime the storage
 * line is noise — it is a reason the feature *would* fail, not the reason it
 * *is* failing.
 *
 * So this resolves to one value, deterministically, by a fixed order. Same
 * inputs, same answer, every time, and the answer is the thing that is actually
 * standing in the way.
 *
 * ## The order, and why storage is where it is
 *
 * Runtime, then CPU, then Android version, then memory: hard facts about the
 * build and the phone, in the order in which one makes the next irrelevant.
 *
 * Then the model. And note that **storage comes after "the model is already
 * here"** — a phone that is full but has already downloaded the model is a
 * phone that can run it. Putting storage earlier would produce the most
 * annoying kind of wrong: a feature refusing to work, citing a resource it no
 * longer needs.
 */
sealed interface AiStatus {

    /** Device facts have not been read yet. A blank moment, not a failure. */
    data object Checking : AiStatus

    /** This build has no inference runtime compiled into it. */
    data object RuntimeUnavailable : AiStatus

    /** Not 64-bit ARM (or x86_64). */
    data object UnsupportedCpu : AiStatus

    /** Android older than the runtime this build carries. */
    data object UnsupportedAndroidVersion : AiStatus

    /** Not enough physical memory to run the model beside everything else. */
    data object NotEnoughMemory : AiStatus

    /** Everything is fine; the model file just is not here. */
    data object ModelNotDownloaded : AiStatus

    /** A download was started and stopped. [downloadedBytes] survives for a resume. */
    data class ModelPartlyDownloaded(
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : AiStatus

    /** A download is running right now. */
    data class ModelDownloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : AiStatus

    /** The last download attempt failed. [reason] is shown as written. */
    data class ModelFailed(val reason: String) : AiStatus

    /**
     * Not enough free storage to fetch the model, and it is not here yet.
     *
     * Carries the figures rather than just the fact. "Free some space" is not
     * an instruction anybody can follow — free how much? — and the numbers are
     * already in hand at the moment this is decided, so withholding them is a
     * choice rather than a limitation.
     */
    data class NotEnoughStorage(
        val availableBytes: Long,
        val requiredBytes: Long,
    ) : AiStatus {
        val shortfallBytes: Long get() = (requiredBytes - availableBytes).coerceAtLeast(0L)
    }

    /** Downloaded, verified, and ready to load. */
    data object ModelReady : AiStatus
}

/** Whether the person can actually run a prompt in this state. */
val AiStatus.canRun: Boolean get() = this == AiStatus.ModelReady

/**
 * Whether this state is about the phone or the build rather than the model.
 *
 * The distinction the screen cares about: a hard blocker means hiding the
 * download button, because downloading would not help.
 */
val AiStatus.isHardBlocker: Boolean
    get() = this == AiStatus.RuntimeUnavailable ||
        this == AiStatus.UnsupportedCpu ||
        this == AiStatus.UnsupportedAndroidVersion ||
        this == AiStatus.NotEnoughMemory

/**
 * What the model file is doing, as the domain sees it.
 *
 * A small mirror of the data layer's `AiModelState`, so that [resolveAiStatus]
 * stays in the domain and stays testable without a filesystem. The mapping is
 * one line in the view model.
 */
sealed interface AiModelPresence {
    data object Absent : AiModelPresence
    data class Partial(val downloadedBytes: Long, val totalBytes: Long) : AiModelPresence
    data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : AiModelPresence
    data class Failed(val reason: String) : AiModelPresence
    data object Ready : AiModelPresence
}

/**
 * Free space, and how much is needed.
 *
 * A pair rather than a boolean so the answer can say *how short* it is. Both
 * numbers are known wherever this is constructed; collapsing them to yes/no
 * throws away the only part a person can act on.
 */
data class AiStorage(
    val availableBytes: Long,
    val requiredBytes: Long,
) {
    val hasRoom: Boolean get() = availableBytes >= requiredBytes
}

/**
 * The single status.
 *
 * @param readiness null while device facts are still being read.
 * @param presence what is on disk.
 * @param storage free space against what a download needs. Passed separately
 *   from [readiness] so the "already downloaded" case can overrule it — see the
 *   file header.
 */
fun resolveAiStatus(
    readiness: AiReadiness?,
    presence: AiModelPresence,
    storage: AiStorage,
): AiStatus {
    if (readiness == null) return AiStatus.Checking

    val blockers = (readiness as? AiReadiness.Unsupported)?.reasons.orEmpty()

    // Hard facts first, most fundamental first. Each one makes the rest moot.
    if (AiBlocker.NoRuntime in blockers) return AiStatus.RuntimeUnavailable
    if (AiBlocker.UnsupportedCpu in blockers) return AiStatus.UnsupportedCpu
    if (AiBlocker.UnsupportedAndroidVersion in blockers) return AiStatus.UnsupportedAndroidVersion
    if (AiBlocker.NotEnoughMemory in blockers) return AiStatus.NotEnoughMemory

    // Then the model. "It is already here" wins over "there is no room for it".
    return when (presence) {
        AiModelPresence.Ready -> AiStatus.ModelReady
        is AiModelPresence.Downloading ->
            AiStatus.ModelDownloading(presence.downloadedBytes, presence.totalBytes)
        is AiModelPresence.Failed -> AiStatus.ModelFailed(presence.reason)
        is AiModelPresence.Partial ->
            if (storage.hasRoom) {
                AiStatus.ModelPartlyDownloaded(presence.downloadedBytes, presence.totalBytes)
            } else {
                AiStatus.NotEnoughStorage(storage.availableBytes, storage.requiredBytes)
            }
        AiModelPresence.Absent ->
            if (storage.hasRoom) {
                AiStatus.ModelNotDownloaded
            } else {
                AiStatus.NotEnoughStorage(storage.availableBytes, storage.requiredBytes)
            }
    }
}

/** The one line the status card shows. */
fun AiStatus.headline(): String = when (this) {
    AiStatus.Checking -> "Checking this phone…"
    AiStatus.RuntimeUnavailable -> "No model runtime in this build"
    AiStatus.UnsupportedCpu -> "This phone's processor isn't supported"
    AiStatus.UnsupportedAndroidVersion -> "Android is too old for the model runtime"
    AiStatus.NotEnoughMemory -> "This phone doesn't have enough memory"
    is AiStatus.NotEnoughStorage -> "Not enough free storage"
    AiStatus.ModelNotDownloaded -> "Model not downloaded"
    is AiStatus.ModelPartlyDownloaded -> "Download unfinished"
    is AiStatus.ModelDownloading -> "Downloading the model"
    is AiStatus.ModelFailed -> "The last attempt failed"
    AiStatus.ModelReady -> "Ready"
}

/** The sentence under the headline. Says what to do, where there is anything to do. */
fun AiStatus.detail(): String = when (this) {
    AiStatus.Checking ->
        "Reading this phone's processor, memory and free space."
    AiStatus.RuntimeUnavailable ->
        "The llama.cpp runtime was not compiled into this build, so there is " +
            "nothing here to run a model with."
    AiStatus.UnsupportedCpu ->
        "Orbit builds the model runtime for 64-bit ARM only."
    AiStatus.UnsupportedAndroidVersion ->
        "The runtime in this build needs a newer Android than this phone has."
    AiStatus.NotEnoughMemory ->
        "The model needs more memory than this phone has to run without being closed."
    is AiStatus.NotEnoughStorage ->
        "The model needs ${requiredBytes.asFileSize()} free and there is " +
            "${availableBytes.asFileSize()}. Free about ${shortfallBytes.asFileSize()} more " +
            "and this screen will offer the download again."
    AiStatus.ModelNotDownloaded ->
        "Everything else checks out. The model file has not been fetched yet."
    is AiStatus.ModelPartlyDownloaded ->
        "Part of the model is on this phone. Resuming continues from where it stopped."
    is AiStatus.ModelDownloading ->
        "This can be stopped and resumed at any time."
    is AiStatus.ModelFailed -> reason
    AiStatus.ModelReady ->
        "The model is downloaded, its checksum matched, and it runs entirely on this phone."
}
