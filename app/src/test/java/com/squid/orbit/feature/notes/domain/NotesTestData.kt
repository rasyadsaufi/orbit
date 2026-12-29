package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.notes.data.Attachment
import com.squid.orbit.feature.notes.data.AttachmentType
import com.squid.orbit.feature.notes.data.Channel
import com.squid.orbit.feature.notes.data.Note

/**
 * Builders for the Notes domain tests.
 *
 * Channels are built with explicit ids so a test can state a hierarchy in the
 * shape it is actually testing — `Work → Projects → NAS` reads as three lines,
 * not as a setup block.
 */
internal object Tree {

    fun channel(
        id: Long,
        name: String,
        parent: Long? = null,
        sortOrder: Int = 0,
        expanded: Boolean = true,
    ) = Channel(
        id = id,
        name = name,
        parentChannelId = parent,
        sortOrder = sortOrder,
        expanded = expanded,
    )

    fun note(
        id: Long,
        channelId: Long,
        body: String,
        createdAt: Long = 1_700_000_000_000L,
        updatedAt: Long = createdAt,
    ) = Note(
        id = id,
        channelId = channelId,
        body = body,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    fun attachment(
        id: Long,
        noteId: Long,
        type: AttachmentType = AttachmentType.IMAGE,
        path: String = "images/$id.jpg",
        width: Int = 1600,
        height: Int = 1200,
        sizeBytes: Long = 1_048_576L,
        durationMs: Long = 0L,
    ) = Attachment(
        id = id,
        noteId = noteId,
        type = type,
        relativePath = path,
        width = width,
        height = height,
        sizeBytes = sizeBytes,
        durationMs = durationMs,
    )

    /**
     * ```
     * Work(1)
     *   Projects(2)
     *     NAS(3)
     *     AGAMOB(4)
     *   Meetings(5)
     * Personal(6)
     *   Random(7)
     * ```
     */
    fun sample(): List<Channel> = listOf(
        channel(1, "Work", sortOrder = 0),
        channel(2, "Projects", parent = 1, sortOrder = 0),
        channel(3, "NAS", parent = 2, sortOrder = 0),
        channel(4, "AGAMOB", parent = 2, sortOrder = 1),
        channel(5, "Meetings", parent = 1, sortOrder = 1),
        channel(6, "Personal", sortOrder = 1),
        channel(7, "Random", parent = 6, sortOrder = 0),
    )
}
