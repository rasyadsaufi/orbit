package com.squid.orbit.feature.ai.data

import com.squid.orbit.feature.ai.domain.AiModelSpec
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Where the model file lives, and the rules about when it counts as real.
 *
 * ## The two-file dance
 *
 * A download in progress writes to `<name>.gguf.part`. Only when the bytes are
 * all there **and** the SHA-256 matches does that file get renamed to
 * `<name>.gguf`. Nothing else ever creates the final name.
 *
 * This is what makes the whole thing safe to interrupt. A phone that ran out of
 * battery at 80%, a process the system killed, a cable pulled out — all of them
 * leave a `.part` file, and a `.part` file is never loaded, never counted as
 * installed, and can be resumed from or thrown away. The alternative, writing
 * straight to the final name, means a half-file that looks exactly like a whole
 * one and gets handed to the inference runtime.
 *
 * ## Verification is not optional and not a warning
 *
 * A file whose length is wrong or whose hash is wrong is **deleted**, not kept
 * with a note. There is no "continue anyway". What is being checked is whether
 * 1.2 GB of numbers that are about to be executed as a program are the 1.2 GB
 * the catalogue names, and the only two answers worth having are yes and gone.
 *
 * ## This directory is Orbit's own
 *
 * `filesDir/ai-models`, which is private app storage: no other app can read or
 * write it, it does not need a permission, it does not appear in the gallery or
 * the Files app, and it is removed when Orbit is uninstalled. It is also not in
 * any backup — see `AiEntities` for why that is structural.
 *
 * Constructed with a plain [File] rather than a `Context` so every rule in here
 * is exercised off the device against a temporary directory.
 */
class AiModelStore(private val root: File) {

    /** The finished file. Only ever created by [promote]. */
    fun modelFile(spec: AiModelSpec): File = File(root, safeName(spec))

    /** The file a download writes into. */
    fun partFile(spec: AiModelSpec): File = File(root, safeName(spec) + PartSuffix)

    /**
     * Guards against a catalogue entry that could write outside [root].
     *
     * `AiModelSpec.isWellFormed` already rejects separators, and the catalogue
     * is a compile-time constant that nobody can edit at runtime. This is the
     * belt to that pair of braces: the check costs nothing and it is the
     * difference between a typo being a failed download and a typo being an
     * arbitrary file write.
     */
    private fun safeName(spec: AiModelSpec): String {
        val name = spec.fileName
        require(name.isNotBlank() && !name.contains('/') && !name.contains('\\') && name != "..") {
            "refusing to use a model file name that could leave its directory: $name"
        }
        return name
    }

    /** Creates the directory if it is not there. Safe to call repeatedly. */
    fun ensureDirectory(): Boolean = root.isDirectory || root.mkdirs()

    /**
     * How much of a resumable download is already on disk.
     *
     * Zero when there is nothing, which is also the correct starting offset, so
     * callers never need a null check.
     */
    fun partialBytes(spec: AiModelSpec): Long {
        val part = partFile(spec)
        return if (part.isFile) part.length() else 0L
    }

    /**
     * Whether a usable model is present.
     *
     * Length only. Hashing 1.2 GB takes seconds and this is asked every time a
     * screen opens — the hash is checked once, at [promote], which is the moment
     * the bytes arrived from outside. A file that has been corrupted in place
     * afterwards will fail at load time, which is where that failure belongs.
     */
    fun isInstalled(spec: AiModelSpec): Boolean {
        val file = modelFile(spec)
        return file.isFile && file.length() == spec.sizeBytes
    }

    /** The installed file's path, or null when there is not one. */
    fun installedPath(spec: AiModelSpec): String? =
        if (isInstalled(spec)) modelFile(spec).absolutePath else null

    /**
     * Hashes what is on disk and compares it to the catalogue.
     *
     * Reads in chunks, so peak memory is the buffer and not the file — a 1.2 GB
     * `readBytes()` on a phone is an out-of-memory kill, not a slow operation.
     *
     * @param file which file to check; the caller passes the `.part` before
     *   promoting it and the final file when re-checking an install.
     * @param onProgress called with bytes hashed so far, so a screen can show
     *   that something is happening during the several seconds this takes.
     */
    fun verify(
        spec: AiModelSpec,
        file: File = modelFile(spec),
        onProgress: (Long) -> Unit = {},
    ): AiVerifyResult {
        if (!file.isFile) return AiVerifyResult.Missing

        val actualSize = file.length()
        if (actualSize != spec.sizeBytes) {
            return AiVerifyResult.WrongSize(expected = spec.sizeBytes, actual = actualSize)
        }

        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BufferBytes)
        var hashed = 0L
        try {
            file.inputStream().use { stream ->
                while (true) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                    hashed += read
                    onProgress(hashed)
                }
            }
        } catch (e: IOException) {
            return AiVerifyResult.Unreadable(e.message ?: "could not read the model file")
        }

        val actual = digest.digest().toHexString()
        return if (actual == spec.sha256) {
            AiVerifyResult.Ok
        } else {
            AiVerifyResult.WrongHash(expected = spec.sha256, actual = actual)
        }
    }

    /**
     * Verifies the `.part` file and, only if it is right, makes it the model.
     *
     * On failure the `.part` file is deleted. Keeping a file that failed
     * verification serves nobody: it cannot be used, it cannot be resumed from
     * (the bytes already on disk are wrong), and it is a gigabyte.
     *
     * The rename itself is atomic within a filesystem, so there is no instant at
     * which the final name exists holding something unverified.
     */
    fun promote(spec: AiModelSpec, onProgress: (Long) -> Unit = {}): AiVerifyResult {
        val part = partFile(spec)
        val result = verify(spec, part, onProgress)
        if (result != AiVerifyResult.Ok) {
            part.delete()
            return result
        }

        val target = modelFile(spec)
        target.delete()
        return if (part.renameTo(target)) {
            AiVerifyResult.Ok
        } else {
            part.delete()
            AiVerifyResult.Unreadable("the verified file could not be moved into place")
        }
    }

    /** Throws away a partial download. */
    fun discardPartial(spec: AiModelSpec): Boolean = partFile(spec).delete()

    /**
     * Removes the model and anything half-downloaded.
     *
     * Returns true when nothing belonging to [spec] is left, including the case
     * where there was nothing to begin with — "is it gone" is the question worth
     * answering, not "did I delete something".
     */
    fun delete(spec: AiModelSpec): Boolean {
        modelFile(spec).delete()
        partFile(spec).delete()
        return !modelFile(spec).exists() && !partFile(spec).exists()
    }

    /** Every byte this module is using, for the settings screen. */
    fun bytesOnDisk(spec: AiModelSpec): Long {
        val model = modelFile(spec).let { if (it.isFile) it.length() else 0L }
        return model + partialBytes(spec)
    }

    companion object {
        const val PartSuffix: String = ".part"

        /** The subdirectory of `filesDir` this module owns. */
        const val DirectoryName: String = "ai-models"

        /** 1 MB. Large enough that hashing is I/O-bound, small enough to be invisible. */
        private const val BufferBytes: Int = 1 shl 20
    }
}

/** The outcome of checking a file against its catalogue entry. */
sealed interface AiVerifyResult {
    data object Ok : AiVerifyResult
    data object Missing : AiVerifyResult
    data class WrongSize(val expected: Long, val actual: Long) : AiVerifyResult
    data class WrongHash(val expected: String, val actual: String) : AiVerifyResult
    data class Unreadable(val message: String) : AiVerifyResult
}

/**
 * Why a file was rejected, in words.
 *
 * Deliberately not reassuring. A hash mismatch means the file on the other end
 * is not the file this build was written against, and that is worth saying
 * plainly rather than smoothing into "please try again".
 */
fun AiVerifyResult.explain(): String = when (this) {
    AiVerifyResult.Ok -> "The model file checks out."
    AiVerifyResult.Missing -> "There is no model file to check."
    is AiVerifyResult.WrongSize ->
        "The file is $actual bytes; it should be $expected. It was not complete."
    is AiVerifyResult.WrongHash ->
        "The file downloaded, but it is not the file Orbit expects. It has been deleted."
    is AiVerifyResult.Unreadable -> message
}

/** Lowercase hex, which is the form every published checksum uses. */
private fun ByteArray.toHexString(): String {
    val digits = "0123456789abcdef"
    val out = StringBuilder(size * 2)
    for (b in this) {
        val v = b.toInt() and 0xFF
        out.append(digits[v ushr 4]).append(digits[v and 0x0F])
    }
    return out.toString()
}
