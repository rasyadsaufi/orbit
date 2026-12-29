package com.squid.orbit.feature.notes.ui.pdf

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.notes.domain.PdfEraserMode
import com.squid.orbit.feature.notes.domain.PdfRange
import com.squid.orbit.feature.notes.domain.PdfSelectMode
import com.squid.orbit.feature.notes.domain.PdfShapeTool
import com.squid.orbit.feature.notes.domain.PdfStylusAction
import com.squid.orbit.feature.notes.domain.PdfStylusButton
import com.squid.orbit.feature.notes.domain.PdfTool
import com.squid.orbit.feature.notes.domain.PdfToolDefaults
import com.squid.orbit.feature.notes.domain.previewStroke
import com.squid.orbit.feature.notes.ui.components.NotesOptionGroupLabel
import com.squid.orbit.feature.notes.ui.components.NotesSheetFrame
import com.squid.orbit.feature.notes.ui.components.NotesSheetHandle
import com.squid.orbit.feature.notes.ui.components.NotesTextField

/**
 * The sheets behind the toolbar: a tool's own settings, the workspace's
 * settings, and writing in a text box.
 *
 * All three are sheets rather than panels because the document is the point.
 * A colour palette permanently docked beside the page costs a fifth of a phone
 * screen for a choice made once a session.
 */

/** Colour, width and the handful of options one tool has. */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun PdfToolSettingsSheet(
    tool: PdfTool,
    state: PdfWorkspaceState,
    viewModel: PdfWorkspaceViewModel,
    onDismiss: () -> Unit,
) {
    val colors = OrbitTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(),
        containerColor = colors.surfaceRaised,
        contentColor = colors.textPrimary,
        dragHandle = { NotesSheetHandle() },
    ) {
        NotesSheetFrame(title = tool.label) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (tool) {
                    PdfTool.Pen -> {
                        StrokePreview(
                            colorArgb = state.tools.penColor,
                            widthPoints = state.tools.penWidth,
                            opacity = PdfToolDefaults.PenOpacity.clamp(state.tools.penOpacity),
                        )
                        NotesOptionGroupLabel(text = "Colour")
                        ColorRow(
                            colours = PdfToolDefaults.InkColors,
                            selected = state.tools.penColor,
                            onPick = { argb -> viewModel.updateTools { it.copy(penColor = argb) } },
                        )
                        SettingSlider(
                            label = "Thickness",
                            range = PdfToolDefaults.PenWidth,
                            value = state.tools.penWidth,
                            readout = { "%.1f pt".format(it) },
                            onChange = { w -> viewModel.updateTools { it.copy(penWidth = w) } },
                        )
                        SettingSlider(
                            label = "Opacity",
                            range = PdfToolDefaults.PenOpacity,
                            value = state.tools.penOpacity,
                            readout = { "${(it * 100).toInt()}%" },
                            onChange = { o -> viewModel.updateTools { it.copy(penOpacity = o) } },
                        )
                    }

                    PdfTool.Highlighter -> {
                        StrokePreview(
                            colorArgb = state.tools.highlighterColor,
                            widthPoints = state.tools.highlighterWidth,
                            opacity = PdfToolDefaults.HighlighterOpacity
                                .clamp(state.tools.highlighterOpacity),
                        )
                        NotesOptionGroupLabel(text = "Colour")
                        ColorRow(
                            colours = PdfToolDefaults.HighlighterColors,
                            selected = state.tools.highlighterColor,
                            onPick = { argb ->
                                viewModel.updateTools { it.copy(highlighterColor = argb) }
                            },
                        )
                        SettingSlider(
                            label = "Thickness",
                            range = PdfToolDefaults.HighlighterWidth,
                            value = state.tools.highlighterWidth,
                            readout = { "%.0f pt".format(it) },
                            onChange = { w ->
                                viewModel.updateTools { it.copy(highlighterWidth = w) }
                            },
                        )
                        SettingSlider(
                            label = "Opacity",
                            range = PdfToolDefaults.HighlighterOpacity,
                            value = state.tools.highlighterOpacity,
                            readout = { "${(it * 100).toInt()}%" },
                            onChange = { o ->
                                viewModel.updateTools { it.copy(highlighterOpacity = o) }
                            },
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "A highlighter draws translucent, so the text " +
                                "underneath stays readable.",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textTertiary,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }

                    PdfTool.Eraser -> {
                        EraserPreview(
                            radiusPoints = state.tools.eraserRadius,
                            accent = colors.notes,
                        )
                        SettingSlider(
                            label = "Size",
                            range = PdfToolDefaults.EraserRadius,
                            value = state.tools.eraserRadius,
                            readout = { "%.0f pt".format(it * 2f) },
                            onChange = { r -> viewModel.updateTools { it.copy(eraserRadius = r) } },
                        )
                        NotesOptionGroupLabel(text = "Mode")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (mode in PdfEraserMode.entries) {
                                WidthChip(
                                    label = mode.label,
                                    selected = state.tools.eraserMode == mode,
                                    onClick = {
                                        viewModel.updateTools { it.copy(eraserMode = mode) }
                                    },
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "The eraser only removes your own marks. " +
                                "The PDF underneath is never changed.",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textTertiary,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }

                    PdfTool.Select -> {
                        NotesOptionGroupLabel(text = "Select by")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (mode in PdfSelectMode.entries) {
                                WidthChip(
                                    label = mode.label,
                                    selected = state.tools.selectMode == mode,
                                    onClick = {
                                        viewModel.updateTools { it.copy(selectMode = mode) }
                                    },
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Draw around your marks to pick them up, or tap one. " +
                                "Drag inside the outline to move, a corner to resize, " +
                                "or the knob above it to turn.",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textTertiary,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                        if (!state.selection.isEmpty) {
                            Spacer(Modifier.height(8.dp))
                            TextButton(
                                onClick = {
                                    viewModel.deleteSelection()
                                    onDismiss()
                                },
                            ) {
                                Text(
                                    text = if (state.selection.count == 1) {
                                        "Delete mark"
                                    } else {
                                        "Delete ${state.selection.count} marks"
                                    },
                                    color = colors.expense,
                                )
                            }
                        }
                    }

                    PdfTool.Shape -> {
                        NotesOptionGroupLabel(text = "Shape")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (shape in PdfShapeTool.entries) {
                                WidthChip(
                                    label = shape.label,
                                    selected = state.tools.shape == shape,
                                    onClick = { viewModel.updateTools { it.copy(shape = shape) } },
                                )
                            }
                        }
                        NotesOptionGroupLabel(text = "Colour")
                        ColorRow(
                            colours = PdfToolDefaults.InkColors,
                            selected = state.tools.penColor,
                            onPick = { argb -> viewModel.updateTools { it.copy(penColor = argb) } },
                        )
                    }

                    PdfTool.Text -> {
                        NotesOptionGroupLabel(text = "Size")
                        WidthRow(
                            presets = PdfToolDefaults.TextSizes,
                            selected = state.tools.textSize,
                            onPick = { s -> viewModel.updateTools { it.copy(textSize = s) } },
                        )
                        NotesOptionGroupLabel(text = "Colour")
                        ColorRow(
                            colours = PdfToolDefaults.InkColors,
                            selected = state.tools.textColor,
                            onPick = { argb -> viewModel.updateTools { it.copy(textColor = argb) } },
                        )
                    }

                    PdfTool.Ruler, PdfTool.Image -> Unit
                }
            }
        }
    }
}

/** Draw with finger, two-finger undo, stylus buttons. */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun PdfOptionsSheet(
    state: PdfWorkspaceState,
    viewModel: PdfWorkspaceViewModel,
    onDismiss: () -> Unit,
) {
    val colors = OrbitTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(),
        containerColor = colors.surfaceRaised,
        contentColor = colors.textPrimary,
        dragHandle = { NotesSheetHandle() },
    ) {
        NotesSheetFrame(title = "Workspace") {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SwitchRow(
                    label = "Draw with finger",
                    supporting = if (state.tools.drawWithFinger) {
                        "A finger draws. Use two fingers to scroll and zoom."
                    } else {
                        "A finger scrolls and zooms; only a stylus draws."
                    },
                    checked = state.tools.drawWithFinger,
                    onChange = { on ->
                        viewModel.updateTools { it.copy(drawWithFinger = on) }
                    },
                )

                SwitchRow(
                    label = "Tap two fingers to undo",
                    supporting = "A quick two-finger tap. A pinch still zooms.",
                    checked = state.tools.twoFingerUndo,
                    onChange = { on -> viewModel.updateTools { it.copy(twoFingerUndo = on) } },
                )

                SwitchRow(
                    label = "Shape Assist",
                    supporting = "Offers to tidy a rough line, box or circle. " +
                        "With it off, hold still at the end of a stroke to ask.",
                    checked = state.tools.shapeAssist,
                    onChange = { on -> viewModel.updateTools { it.copy(shapeAssist = on) } },
                )

                NotesOptionGroupLabel(text = "Stylus buttons")
                Text(
                    text = "Standard Android stylus buttons. A pen with no buttons, " +
                        "or one whose buttons the device keeps to itself, simply has " +
                        "no shortcuts here.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
                for (button in PdfStylusButton.entries) {
                    val assigned = state.tools.stylusShortcuts.actionFor(button)
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        Text(
                            text = if (button == PdfStylusButton.Primary) {
                                "Primary button"
                            } else {
                                "Secondary button"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                        Spacer(Modifier.height(4.dp))
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (action in PdfStylusAction.entries) {
                                WidthChip(
                                    label = action.label,
                                    selected = assigned == action,
                                    onClick = {
                                        viewModel.updateTools {
                                            it.copy(
                                                stylusShortcuts = it.stylusShortcuts
                                                    .with(button, action),
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Writing in a text box.
 *
 * A sheet rather than an editable field floating on the page. Editing in place
 * would mean a text field living inside a canvas that is being panned and
 * zoomed, with a soft keyboard covering the thing being typed into — and the
 * caret, the selection handles and the page's own gestures all competing for
 * the same touches. The sheet is where the text is written; the page is where
 * it is placed and moved.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun PdfTextEditorSheet(
    target: TextTarget,
    onDismiss: () -> Unit,
    onSave: (text: String, size: Float, colorArgb: Int) -> Unit,
    onDelete: () -> Unit,
) {
    val colors = OrbitTheme.colors
    var text by remember(target) {
        mutableStateOf(target.existing?.text ?: target.initialText)
    }
    var size by remember(target) {
        mutableFloatStateOf(target.existing?.textSize?.takeIf { it > 0f } ?: target.initialSize)
    }
    var colour by remember(target) {
        mutableIntStateOf(target.existing?.colorArgb ?: target.initialColor)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(),
        containerColor = colors.surfaceRaised,
        contentColor = colors.textPrimary,
        dragHandle = { NotesSheetHandle() },
    ) {
        NotesSheetFrame(
            title = if (target.existing == null) "Text box" else "Edit text",
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NotesTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = "Write on the page…",
                    // A note on a page runs to several lines more often than
                    // not, so the field grows rather than scrolling sideways.
                    singleLine = false,
                    minHeight = 96,
                    maxHeight = 220,
                    modifier = Modifier.fillMaxWidth(),
                )

                NotesOptionGroupLabel(text = "Size")
                WidthRow(
                    presets = PdfToolDefaults.TextSizes,
                    selected = size,
                    onPick = { size = it },
                )

                NotesOptionGroupLabel(text = "Colour")
                ColorRow(
                    colours = PdfToolDefaults.InkColors,
                    selected = colour,
                    onPick = { colour = it },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (target.existing != null) {
                        TextButton(onClick = onDelete) {
                            Text(text = "Delete", color = colors.expense)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    TextButton(
                        onClick = { onSave(text, size, colour) },
                    ) {
                        Text(text = "Done", color = colors.notes)
                    }
                }
            }
        }
    }
}

// ----------------------------------------------------------------- small parts

@Composable
private fun ColorRow(
    colours: List<Int>,
    selected: Int,
    onPick: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (argb in colours) {
            ColorDot(argb = argb, selected = argb == selected, onClick = { onPick(argb) })
        }
    }
}

@Composable
private fun WidthRow(
    presets: List<com.squid.orbit.feature.notes.domain.PdfWidthPreset>,
    selected: Float,
    onPick: (Float) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (preset in presets) {
            WidthChip(
                label = preset.label,
                // Compared with slack rather than exactly: a width restored
                // from a previous session is a float that has been through a
                // database.
                selected = kotlin.math.abs(preset.points - selected) < 0.01f,
                onClick = { onPick(preset.points) },
            )
        }
    }
}

/**
 * One continuous setting: its name, its value, and a slider.
 *
 * The readout is a lambda rather than a format string because the three
 * settings say different things — a thickness in points, an opacity as a
 * percentage, an eraser as a diameter — and a number with no unit beside a
 * slider tells the user nothing they could not already see.
 */
@Composable
private fun SettingSlider(
    label: String,
    range: PdfRange,
    value: Float,
    readout: (Float) -> String,
    onChange: (Float) -> Unit,
) {
    val colors = OrbitTheme.colors
    val current = range.clamp(value)
    Column(modifier = Modifier.padding(horizontal = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = readout(current),
                style = MaterialTheme.typography.labelMedium,
                color = colors.textTertiary,
            )
        }
        Slider(
            value = current,
            onValueChange = onChange,
            valueRange = range.min..range.max,
            colors = SliderDefaults.colors(
                thumbColor = colors.notes,
                activeTrackColor = colors.notes,
                inactiveTrackColor = colors.textTertiary.copy(alpha = 0.3f),
            ),
        )
    }
}

/**
 * What the current pen or highlighter would actually draw.
 *
 * Drawn by [drawPreviewStroke], which takes the same colour, width and opacity
 * the tool will use, so this cannot flatter the settings. The width is scaled
 * from page points to pixels the same way the canvas scales a real stroke at
 * 100% zoom, which makes the preview a fair likeness rather than a decoration.
 */
@Composable
private fun StrokePreview(colorArgb: Int, widthPoints: Float, opacity: Float) {
    val colors = OrbitTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .height(76.dp)
            .clip(RoundedCornerShape(12.dp))
            // Paper, not Orbit's chrome: these marks are judged against a page.
            .background(PreviewPaper),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawPreviewStroke(
                color = Color(colorArgb).copy(alpha = opacity.coerceIn(0f, 1f)),
                widthPoints = widthPoints,
            )
        }
    }
    Spacer(Modifier.height(2.dp))
    Text(
        text = "Preview",
        style = MaterialTheme.typography.labelSmall,
        color = colors.textTertiary,
        modifier = Modifier.padding(horizontal = 10.dp),
    )
}

/** The eraser, shown at the size it will actually clear. */
@Composable
private fun EraserPreview(radiusPoints: Float, accent: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .height(76.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(PreviewPaper),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // A stroke to erase, so the size means something next to it.
            drawPreviewStroke(color = Color(0xFF1A1A1A), widthPoints = 2f)
            val radius = (radiusPoints * PreviewPointScale).coerceAtMost(size.minDimension / 2f)
            drawCircle(color = Color.White.copy(alpha = 0.85f), radius = radius, center = center)
            drawCircle(
                color = accent,
                radius = radius,
                center = center,
                style = Stroke(width = 2f),
            )
        }
    }
}

/**
 * The sample squiggle, from the same generator the tests pin.
 *
 * `previewStroke` produces page-space points; this maps them into the box and
 * strokes them with the same cap and join a real mark uses.
 */
private fun DrawScope.drawPreviewStroke(color: Color, widthPoints: Float) {
    val inset = 14f
    val points = previewStroke(
        width = size.width - inset * 2f,
        height = size.height - inset * 2f,
    )
    if (points.size < 2) return
    val path = Path().apply {
        moveTo(points.first().x + inset, points.first().y + inset)
        for (point in points.drop(1)) lineTo(point.x + inset, point.y + inset)
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(
            width = (widthPoints * PreviewPointScale).coerceAtLeast(1f),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        ),
    )
}

/**
 * Pixels per page point in the preview.
 *
 * A page point is about one screen pixel at 100% zoom on a typical phone, but
 * the preview is small, so it is exaggerated a little — otherwise the difference
 * between a 1-point and a 2-point pen is a pixel and the slider looks broken.
 */
private const val PreviewPointScale = 2.4f

/** A paper-coloured ground, because that is what these marks will sit on. */
private val PreviewPaper = Color(0xFFF4F1EA)

@Composable
private fun SwitchRow(
    label: String,
    supporting: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val colors = OrbitTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
            )
            Text(
                text = supporting,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textTertiary,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.textPrimary,
                checkedTrackColor = colors.notes,
                uncheckedThumbColor = colors.textTertiary,
                uncheckedTrackColor = colors.surfaceElevated,
            ),
        )
    }
}

