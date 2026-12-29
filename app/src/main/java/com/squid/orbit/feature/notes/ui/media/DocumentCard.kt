package com.squid.orbit.feature.notes.ui.media

import com.squid.orbit.feature.notes.ui.components.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.data.Attachment
import com.squid.orbit.feature.notes.domain.formatDocumentSummary

/**
 * A PDF under a note: named, measured, and openable.
 *
 * ## Why a card and not a thumbnail
 *
 * Because a document is identified by what it is called, not by what it looks
 * like. A PDF rendered into a square tile shows the top-left corner of page one,
 * which for almost every real document is white paper — so a grid of them is a
 * grid of blank squares, and the user has to tap each one to find out which is
 * the lease and which is the payslip. A filename, a page count and a size answer
 * that without opening anything.
 *
 * It is also honest about cost: a 2.4 MB attachment is 2.4 MB of the phone and
 * of every backup, and the card says so in the same place the video rows do.
 *
 * ## The annotation badge
 *
 * Shown only when there is ink on the document. It is the one thing about a PDF
 * that the filename cannot tell you and that matters most — whether this is the
 * copy you have already worked on.
 */
@Composable
fun DocumentCard(
    attachment: Attachment,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    /** How many annotations it carries. 0 hides the badge. */
    annotationCount: Int = 0,
) {
    val colors = OrbitTheme.colors
    val shape = RoundedCornerShape(8.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .noteFrame(small = true)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
                role = Role.Button,
                onClick = onOpen,
            )
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surface),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.PictureAsPdf,
                contentDescription = null,
                tint = colors.notes,
                modifier = Modifier.size(22.dp),
            )
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                // "PDF" above the name, so the kind reads before the filename —
                // which on a phone is usually truncated.
                text = "PDF",
                style = MaterialTheme.typography.labelSmall,
                color = colors.notes,
            )
            Text(
                text = attachment.displayName.ifBlank { "Document" },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = formatDocumentSummary(attachment.pageCount, attachment.sizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                )
                if (annotationCount > 0) {
                    Icon(
                        imageVector = Icons.Rounded.Draw,
                        contentDescription = null,
                        tint = colors.textTertiary,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = if (annotationCount == 1) "1 mark" else "$annotationCount marks",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                    )
                }
            }
        }
    }
}
