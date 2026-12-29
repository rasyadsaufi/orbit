package com.squid.orbit.feature.notes.ui.pdf

import com.squid.orbit.feature.notes.ui.components.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.Highlight
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.NearMe
import androidx.compose.material.icons.rounded.Redo
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material.icons.rounded.AutoFixNormal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
// Extension on Modifier, so it needs naming to be reachable.
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.ui.components.NotesInk
import com.squid.orbit.feature.notes.ui.components.notesActionFill
import com.squid.orbit.feature.notes.domain.PdfTool
import com.squid.orbit.feature.notes.domain.PdfViewport

/**
 * The tools, laid out for whatever screen this is.
 *
 * ## One toolbar, two densities
 *
 * There is no tablet editor and no phone editor — there is this, measuring the
 * width it has been given and deciding how much to show. Past
 * [TabletWidthDp] every tool gets its own button and the tool's own settings
 * sit beside them; below it the row scrolls and the settings move into a sheet.
 *
 * Two separate layouts would have meant two sets of gesture plumbing and two
 * places for a tool to be forgotten. The canvas, the gesture tracker and the
 * annotation model are identical on both, which is why a document annotated on
 * a phone opens correctly on a tablet.
 */
@Composable
internal fun PdfToolbar(
    state: PdfWorkspaceState,
    viewModel: PdfWorkspaceViewModel,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    var settingsFor by remember { mutableStateOf<PdfTool?>(null) }
    var showOptions by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.surfaceRaised)
            .navigationBarsPadding(),
    ) {
        val roomy = maxWidth >= TabletWidthDp.dp

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .then(
                        // On a phone the tools scroll rather than shrink: a
                        // 28dp tap target is not a tap target.
                        //
                        // A scrolling row that gives no sign of scrolling is a
                        // tool that does not exist, which is exactly how Select
                        // and Image were lost off the right-hand edge. The edge
                        // now fades into the bar, so there is visibly something
                        // past it.
                        if (roomy) {
                            Modifier
                        } else {
                            // The fade is applied *outside* the scroll, which is
                            // the only order that works: inside it, the draw
                            // scope's width is the full scrollable content, so
                            // the gradient would land at the right-hand end of
                            // the row — off the screen, where nobody would see
                            // the hint that there is more to see.
                            Modifier
                                .drawWithContent {
                                    drawContent()
                                    drawRect(
                                        brush = Brush.horizontalGradient(
                                            colors = listOf(
                                                Color.Transparent,
                                                colors.surfaceRaised,
                                            ),
                                            startX = size.width - FadeWidthPx,
                                            endX = size.width,
                                        ),
                                    )
                                }
                                .horizontalScroll(rememberScrollState())
                        },
                    ),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (tool in Tools) {
                    ToolButton(
                        icon = iconFor(tool),
                        label = tool.label,
                        selected = state.tools.activeTool == tool,

                        onClick = {
                            when {
                                // Tapping the selected tool again opens its
                                // settings — the shortest path to a colour
                                // change, and the one a stylus user expects.
                                state.tools.tool == tool && tool.hasSettings ->
                                    settingsFor = tool

                                tool == PdfTool.Ruler -> {
                                    val page = state.pageSize(0)
                                    viewModel.toggleRuler(page)
                                }

                                else -> viewModel.setTool(tool)
                            }
                        },
                    )
                }
            }

            Spacer(Modifier.width(6.dp))

            ToolButton(
                icon = Icons.Rounded.Undo,
                label = "Undo",
                selected = false,

                enabled = state.history.canUndo,
                onClick = viewModel::undo,
            )
            ToolButton(
                icon = Icons.Rounded.Redo,
                label = "Redo",
                selected = false,

                enabled = state.history.canRedo,
                onClick = viewModel::redo,
            )
            ToolButton(
                icon = Icons.Rounded.Tune,
                label = "Options",
                selected = false,

                onClick = { showOptions = true },
            )
        }
    }

    settingsFor?.let { tool ->
        PdfToolSettingsSheet(
            tool = tool,
            state = state,
            viewModel = viewModel,
            onDismiss = { settingsFor = null },
        )
    }

    if (showOptions) {
        PdfOptionsSheet(
            state = state,
            viewModel = viewModel,
            onDismiss = { showOptions = false },
        )
    }
}

/**
 * The order they appear in, which is the order they are reached for.
 *
 * Select sits fourth, with the marking tools rather than at the end. Eight
 * 44dp buttons plus undo, redo and options need about 530dp, and a phone has
 * 360–410 — so the row scrolls, and whatever is last is off the screen. Select
 * was last, which made the one tool that acts on marks you have already made
 * the hardest one to find.
 *
 * Image and Ruler take the end instead: both are reached for deliberately,
 * once, rather than switched between while working.
 */
private val Tools = listOf(
    PdfTool.Pen,
    PdfTool.Highlighter,
    PdfTool.Eraser,
    PdfTool.Select,
    PdfTool.Shape,
    PdfTool.Text,
    PdfTool.Ruler,
    PdfTool.Image,
)

private val PdfTool.hasSettings: Boolean
    get() = this == PdfTool.Pen ||
        this == PdfTool.Highlighter ||
        this == PdfTool.Eraser ||
        this == PdfTool.Shape ||
        this == PdfTool.Select ||
        this == PdfTool.Text

private fun iconFor(tool: PdfTool): ImageVector = when (tool) {
    PdfTool.Pen -> Icons.Rounded.Brush
    PdfTool.Highlighter -> Icons.Rounded.Highlight
    PdfTool.Eraser -> Icons.Rounded.AutoFixNormal
    PdfTool.Shape -> Icons.Rounded.CropSquare
    PdfTool.Ruler -> Icons.Rounded.Straighten
    PdfTool.Text -> Icons.Rounded.TextFields
    PdfTool.Image -> Icons.Rounded.Image
    PdfTool.Select -> Icons.Rounded.NearMe
}

/** 600dp is where a tablet's short side starts. */
private const val TabletWidthDp = 600

/** How wide the "there is more this way" fade is, in pixels. */
private const val FadeWidthPx = 48f

@Composable
private fun ToolButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val colors = OrbitTheme.colors
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) notesActionFill() else colors.surface)
            .border(2.dp, colors.hairlineStrong, RoundedCornerShape(8.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = when {
                !enabled -> colors.textTertiary.copy(alpha = 0.35f)
                selected -> NotesInk
                else -> colors.textSecondary
            },
            modifier = Modifier.size(21.dp),
        )
    }
}

/** A colour, as a tappable dot. */
@Composable
internal fun ColorDot(
    argb: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    Box(
        modifier = modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(Color(argb))
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) colors.textPrimary else colors.hairline,
                shape = CircleShape,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
                role = Role.RadioButton,
                onClick = onClick,
            ),
    )
}

/** A named width, as a chip. */
@Composable
internal fun WidthChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) colors.notes.copy(alpha = 0.18f) else colors.surfaceElevated)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = NoteFill(),
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) colors.notes else colors.textSecondary,
        )
    }
}

/** The page counter, shown over the document while it is being scrolled. */
@Composable
internal fun PdfPageIndicator(
    viewport: PdfViewport,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    if (viewport.pageCount <= 1) return
    Box(
        modifier = modifier
            .padding(12.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceRaised.copy(alpha = 0.92f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = "${viewport.dominantPage() + 1} / ${viewport.pageCount}",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
        )
    }
}

/** A short-lived message: an image that would not copy, and the like. */
@Composable
internal fun PdfNotice(message: String, modifier: Modifier = Modifier) {
    val colors = OrbitTheme.colors
    Box(
        modifier = modifier
            .padding(12.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceRaised)
            .border(2.dp, colors.hairlineStrong, RoundedCornerShape(8.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textPrimary,
        )
    }
}

/**
 * Keep or discard a snapped shape.
 *
 * Deliberately a decision rather than an automatic replacement. Shape assist is
 * a guess about intent, and the cost of a wrong guess — a word turning into a
 * rectangle — is high enough that it should never happen without a tap.
 */
@Composable
internal fun PdfShapeProposalBar(
    proposal: com.squid.orbit.feature.notes.domain.PdfShapeProposal,
    onKeep: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = modifier
            .padding(16.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceRaised)
            .border(2.dp, colors.hairlineStrong, RoundedCornerShape(8.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column {
            Text(
                text = "Snap to ${proposal.kind.name.lowercase()}?",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textPrimary,
            )
            Text(
                text = "Keep what you drew, or tidy it up",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )
        }
        WidthChip(label = "Keep drawing", selected = false, onClick = onDismiss)
        WidthChip(label = "Snap", selected = true, onClick = onKeep)
    }
}

