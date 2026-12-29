package com.squid.orbit.feature.notes.domain

import com.squid.orbit.feature.notes.data.Attachment
import com.squid.orbit.feature.notes.data.AttachmentType

/**
 * What a PDF attachment says about itself, and what Orbit refuses to accept.
 *
 * ## Every way a PDF can go wrong, named
 *
 * A document picker will hand over whatever the user taps, and a file with a
 * `.pdf` on the end is not a promise. The honest set of outcomes is small and
 * worth enumerating, because the alternative to naming them is a single "could
 * not open this file" that tells the user nothing about whether the problem is
 * fixable:
 *
 * - it is not a PDF at all, whatever it is called;
 * - it is a PDF with a password on it;
 * - it is a PDF that is damaged;
 * - it is a PDF with no pages in it;
 * - it is too large to be worth copying into app storage;
 * - the device could not read it — storage full, grant expired, card removed.
 *
 * Each has its own sentence, and each is shown rather than logged. A silent
 * failure here looks exactly like a note that lost an attachment.
 */
enum class PdfOpenFailure {

    /** The bytes are not a PDF, whatever the name or the declared type said. */
    NotAPdf,

    /**
     * Encrypted. Android's renderer refuses these, and Orbit does not work
     * around it — see [message].
     */
    PasswordProtected,

    /** A PDF, but one the renderer cannot parse. */
    Corrupt,

    /** Structurally valid, zero pages. There is nothing to show. */
    NoPages,

    /** Larger than [PdfLimits.MaxFileBytes]. */
    TooLarge,

    /** Storage full, permission expired, provider gone. */
    Unreadable,
    ;

    /**
     * What the user is told.
     *
     * In the app's own voice, saying what happened and what can be done about
     * it. The password case says "yet" because that is true: the limitation is
     * the platform renderer's, not a decision, and a future Orbit with a
     * different renderer could lift it.
     */
    val message: String
        get() = when (this) {
            NotAPdf ->
                "That file isn't a PDF. Pick a PDF document and Orbit will copy it in."

            PasswordProtected ->
                "This PDF is password-protected and can't be opened in Orbit yet."

            Corrupt ->
                "This PDF appears to be damaged, so Orbit can't read its pages."

            NoPages ->
                "This PDF has no pages in it."

            TooLarge ->
                "That PDF is larger than ${PdfLimits.MaxFileBytes / (1024 * 1024)} MB, " +
                    "which is more than Orbit will copy into the app."

            Unreadable ->
                "Orbit couldn't read that file. It may have been moved, or this " +
                    "device may be out of storage."
        }
}

object PdfLimits {

    /**
     * 256 MB.
     *
     * Not a renderer limit — it is a limit on how much of the user's device
     * Orbit will quietly consume for one attachment. The file is *copied*, so
     * attaching it costs that much storage for as long as the note exists, and
     * the same amount again in every backup. A scanned textbook is the realistic
     * case that reaches this, and the right answer there is to say so rather
     * than to fill the phone.
     */
    const val MaxFileBytes = 256L * 1024L * 1024L

    /**
     * A sanity bound on page count.
     *
     * Not a performance limit: rendering is per-page and bounded by
     * `PdfRenderPolicy`, so page count costs almost nothing. This exists because
     * a file claiming two million pages is a malformed file, and finding that
     * out before building a layout for it is cheaper than after.
     */
    const val MaxPages = 10_000

    /** The only MIME type accepted, and the one the picker is asked for. */
    const val MimeType = "application/pdf"
}

/**
 * Whether a picked file is worth trying to open, from its metadata alone.
 *
 * Cheap checks before anything is copied: the type the provider declares and the
 * size it reports. Passing this does **not** mean the file is a readable PDF —
 * only the renderer can say that, and it says it after the copy, because it
 * needs a real file descriptor. So this is the first of two gates, and it exists
 * to avoid spending thirty seconds copying a video before finding out.
 *
 * The name is checked only when the provider declares no type at all, which some
 * cloud providers do. A declared type that is not PDF is believed; an extension
 * is not evidence and never overrides a declared type.
 *
 * ## An unreported size is not an empty file
 *
 * [sizeBytes] of 0 passes. It is tempting to refuse it — nobody wants to attach
 * an empty document — but a provider that declines to report a size returns
 * exactly the same 0, and cloud storage providers do that routinely. Refusing it
 * would refuse real documents from Drive to protect against a file that the copy
 * itself catches a moment later, with a better message. So the size here is only
 * ever checked against the ceiling, and the floor is checked where the truth is
 * known: `NotesMediaStore.import`, which sees how many bytes actually arrived.
 */
object PdfImportGuard {

    fun validate(mimeType: String?, displayName: String?, sizeBytes: Long): PdfOpenFailure? {
        if (sizeBytes > PdfLimits.MaxFileBytes) return PdfOpenFailure.TooLarge

        val declared = mimeType?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (declared != null) {
            // "application/pdf; charset=binary" is a real thing providers send.
            val base = declared.substringBefore(';').trim()
            return if (base == PdfLimits.MimeType) null else PdfOpenFailure.NotAPdf
        }

        val looksLikePdf = displayName?.substringAfterLast('.', "")
            ?.lowercase() == "pdf"
        return if (looksLikePdf) null else PdfOpenFailure.NotAPdf
    }

    /** Whether a stored attachment row is a PDF. */
    fun isPdf(attachment: Attachment): Boolean = attachment.type == AttachmentType.PDF
}

/**
 * The second line of a document card: `12 pages · 2.4 MB`.
 *
 * Page count is omitted rather than guessed when it is unknown — a row restored
 * from a backup written by a build that did not record it, for instance. "2.4 MB"
 * alone is honest; "0 pages" would not be, and is exactly the sort of detail
 * that makes a card look broken.
 */
fun formatDocumentSummary(pageCount: Int, sizeBytes: Long): String {
    val size = formatFileSize(sizeBytes)
    if (pageCount <= 0) return size
    val pages = if (pageCount == 1) "1 page" else "$pageCount pages"
    return "$pages · $size"
}

/** The attachments on a note that are documents, in the order they were added. */
val List<Attachment>.documents: List<Attachment>
    get() = filter { it.type == AttachmentType.PDF }

/** The attachments on a note that are pictures or videos. */
val List<Attachment>.visualMedia: List<Attachment>
    get() = filter { it.type != AttachmentType.PDF }
