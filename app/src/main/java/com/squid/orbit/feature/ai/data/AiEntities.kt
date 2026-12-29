package com.squid.orbit.feature.ai.data

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.squid.orbit.feature.ai.domain.AiModelSpec
import com.squid.orbit.feature.ai.domain.AiModels

/**
 * `orbit-ai.db` — the fifth database, and the smallest by a long way.
 *
 * ## Why a fifth file rather than a table somewhere
 *
 * The same reason as the other four, plus one that belongs only to this module.
 *
 * The shared reason: a schema change in one module must never run a migration
 * across another module's data. Money holds financial history, Gym a training
 * log, Notes everything written down, Backup the bookkeeping about the other
 * three. This holds a switch and a record of a download.
 *
 * The reason specific to AI: **the model is not backed up, and this makes that
 * structurally true rather than carefully remembered.** A backup archive
 * contains Money, Gym and Notes. It does not contain this database and it does
 * not contain the `.gguf`, so there is no code path in the backup module that
 * would need to know to exclude them — there is nothing to exclude. A 1.2 GB
 * file that can be re-fetched in ten minutes has no business in somebody's
 * Drive quota, and a restore onto a new phone should ask that phone whether it
 * wants a model, not assume the old one's answer.
 *
 * ## Nothing here is a secret and nothing here is a prompt
 *
 * No prompt text, no model output, no history of what anyone asked. The
 * playground's transcript lives in memory for as long as the screen is open and
 * then is gone. What a person typed into a local model is not something this app
 * keeps, which is a stronger guarantee than a retention policy and takes less
 * code.
 */

/**
 * The module's settings and its record of the installed model. Exactly one row.
 *
 * Single-row table rather than DataStore, matching Money, Gym, Notes and
 * Backup: every setting in this project lives in Room and there is no second
 * persistence mechanism anywhere to reason about.
 */
@Immutable
@Entity(tableName = "ai_settings")
data class AiSettings(
    @PrimaryKey val id: Long = RowId,

    /**
     * Whether the person has turned on-device AI on.
     *
     * Off on a fresh install, and off after a restore. A feature that downloads
     * a gigabyte does not enable itself.
     */
    val enabled: Boolean = false,

    /**
     * Which catalogue entry this device has, or is getting.
     *
     * Stored as the spec's id rather than as a file name, so a release that
     * repoints a model at a new URL does not orphan the row. An id this build
     * no longer knows resolves to null and the screen offers the default.
     */
    val modelId: String = AiModels.Default.id,

    /**
     * When a verified model was put into place, or null if there is none.
     *
     * The *record* of an install, not the authority on it. The authority is the
     * file on disk, which `AiModelStore` checks — a row saying a model is
     * installed while the file has been cleared by the system is a row that
     * must lose the argument.
     */
    val modelInstalledAt: Long? = null,

    /** The last download or load failure, kept until the next success. */
    val lastFailureAt: Long? = null,
    val lastFailureMessage: String? = null,

    /**
     * Whether the playground opens in structured mode.
     *
     * A convenience, remembered because the person testing this will open the
     * screen forty times in a row and will want the same mode each time.
     */
    val structuredMode: Boolean = true,

    /** Whether the playground's diagnostics panel starts expanded. */
    val showDiagnostics: Boolean = false,
) {
    /** The catalogue entry, or the default when this build no longer knows the stored id. */
    val model: AiModelSpec get() = AiModels.byId(modelId) ?: AiModels.Default

    /** Whether a failure is worth showing. Cleared by the next success. */
    val hasFailure: Boolean get() = lastFailureMessage != null

    companion object {
        const val RowId = 1L
    }
}
