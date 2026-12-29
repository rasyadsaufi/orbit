package com.squid.orbit.feature.money.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.squid.orbit.core.designsystem.theme.OrbitMotion
import com.squid.orbit.core.designsystem.theme.OrbitTheme
import com.squid.orbit.feature.money.domain.chartX
import com.squid.orbit.feature.money.domain.chartY
import com.squid.orbit.feature.money.domain.nearestChartIndex
import com.squid.orbit.feature.money.domain.tooltipX
import com.squid.orbit.feature.money.domain.tooltipY
import kotlin.math.roundToInt

/**
 * Point inspection for the module's line charts, written once and shared.
 *
 * Both charts here — the balance trend and the budget progress line — plot a
 * `List<BalancePoint>` into a Canvas the same way, so the touch handling, the
 * marker and the tooltip live in this file rather than being re-implemented per
 * chart. Each chart keeps its own drawing code; only the interaction is shared.
 *
 * ## The rules this encodes
 *
 * - **Nothing is selected until the user asks.** Selection lives in a plain
 *   `remember`, not `rememberSaveable`, so it dies with the composable: leaving
 *   the screen and coming back always lands on a clean chart.
 * - **Nearest by x, never a pixel hit-test.** A point's selectable region is half
 *   a step either side of it — far more forgiving than the dot drawn on the line.
 * - **The tooltip reads the plotted datum.** It is handed `points[index]`, the
 *   same element the line is drawn from, so label and line cannot disagree.
 *   [chartOffsets] is likewise the single place a value becomes a pixel, used by
 *   the line, the marker and the tooltip's position alike.
 */
@Stable
class ChartInspection internal constructor(private val pointCount: Int) {

    var selectedIndex by mutableIntStateOf(NONE)
        private set

    val hasSelection: Boolean get() = selectedIndex in 0 until pointCount

    /** Index nearest [x] across a plot [width] px wide. See [nearestChartIndex]. */
    fun indexAt(x: Float, width: Float): Int =
        nearestChartIndex(x, pointCount, width)

    /**
     * Moves the selection to whatever is nearest [x].
     *
     * @return true only when the selection actually moved, which is what the
     *   haptic tick keys off — dragging across the middle of one point's region
     *   must not buzz on every frame.
     */
    fun selectNearest(x: Float, width: Float): Boolean {
        val next = indexAt(x, width)
        if (next == selectedIndex) return false
        selectedIndex = next
        return true
    }

    /** Tap behaviour: the same point twice clears it; anywhere else re-aims. */
    fun toggleNearest(x: Float, width: Float) {
        val next = indexAt(x, width)
        selectedIndex = if (next == selectedIndex) NONE else next
    }

    fun clear() {
        selectedIndex = NONE
    }

    companion object {
        const val NONE = -1
    }
}

/**
 * Selection state for a chart of [pointCount] points.
 *
 * Keyed on the count so new data never leaves a stale index selected, and
 * deliberately not saved across process death — an inspection is a momentary
 * question about the chart, not a setting.
 */
@Composable
fun rememberChartInspection(pointCount: Int): ChartInspection =
    remember(pointCount) { ChartInspection(pointCount) }

/**
 * Tap to inspect, drag to scrub. Goes on the plot area itself.
 *
 * Two separate `pointerInput` blocks on purpose: the tap detector never fires
 * once movement passes touch slop, and the drag detector claims only horizontal
 * movement, so a chart sitting inside a vertically scrolling screen still
 * scrolls normally under a vertical swipe.
 */
fun Modifier.chartInspection(
    inspection: ChartInspection,
    haptics: HapticFeedback?,
): Modifier = this
    .pointerInput(inspection) {
        detectTapGestures { offset ->
            inspection.toggleNearest(offset.x, size.width.toFloat())
        }
    }
    .pointerInput(inspection) {
        detectHorizontalDragGestures(
            onDragStart = { offset ->
                if (inspection.selectNearest(offset.x, size.width.toFloat())) haptics?.tick()
            },
        ) { change, _ ->
            if (inspection.selectNearest(change.position.x, size.width.toFloat())) haptics?.tick()
            change.consume()
        }
    }

/**
 * Clears the selection on tap. Goes on the chart's outer column, so the margins
 * around the plot — the axis labels and the space beside them — dismiss, while
 * the plot itself keeps its own handler because children are hit first.
 */
fun Modifier.chartDismissOnTap(inspection: ChartInspection): Modifier =
    this.pointerInput(inspection) {
        detectTapGestures { inspection.clear() }
    }

/** One short tick, the same one a text handle uses. Only on a genuine change. */
private fun HapticFeedback.tick() =
    performHapticFeedback(HapticFeedbackType.TextHandleMove)

/**
 * Values to pixels — the one formula.
 *
 * The line, the selection marker and the tooltip's position all come from this,
 * so none of them can end up describing a different point from the others.
 */
fun chartOffsets(
    values: List<Long>,
    minValue: Long,
    span: Long,
    width: Float,
    height: Float,
): List<Offset> {
    if (values.isEmpty() || width <= 0f || height <= 0f) return emptyList()
    return values.mapIndexed { index, value ->
        Offset(
            x = chartX(index, values.size, width),
            y = chartY(value, minValue, span, height),
        )
    }
}

/**
 * The marker: a soft vertical guide, a halo, and a ring around a filled centre.
 *
 * Called from inside a chart's existing draw block and reading [reveal] there, so
 * a moving selection repaints without recomposing anything above it.
 */
fun DrawScope.drawInspectionMarker(
    position: Offset,
    accent: Color,
    guideColor: Color,
    coreColor: Color,
    reveal: Float,
) {
    if (reveal <= 0.01f) return
    drawLine(
        color = guideColor.copy(alpha = 0.30f * reveal),
        start = Offset(position.x, 0f),
        end = Offset(position.x, size.height),
        strokeWidth = 1.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 5.dp.toPx()), 0f),
    )
    drawCircle(accent.copy(alpha = 0.18f * reveal), 11.dp.toPx() * reveal, position)
    drawCircle(coreColor, 5f.dp.toPx() * reveal, position)
    drawCircle(
        color = accent,
        radius = 5f.dp.toPx() * reveal,
        center = position,
        style = Stroke(width = 2.dp.toPx()),
    )
}

/** Marker fade, read in the draw phase so scrubbing costs no recomposition. */
@Composable
fun rememberMarkerReveal(visible: Boolean): State<Float> = animateFloatAsState(
    targetValue = if (visible) 1f else 0f,
    animationSpec = tween(180, easing = OrbitMotion.Standard),
    label = "markerReveal",
)

/**
 * The floating label's shell, clamped inside the plot it belongs to.
 *
 * Positioning happens in the layout phase via [offset] rather than by
 * recomposing. The x is clamped to the plot's own width, so a point at either
 * edge slides the tooltip inward instead of letting it hang over the card; a
 * point high in the plot flips the tooltip below the marker. Because the tooltip
 * is a child of the plot box, "inside the plot" is the same thing as "inside the
 * card", and it can never reach system UI.
 *
 * The content slot is what lets one chart show a single value and another show a
 * line per series without either owning a second copy of this arithmetic.
 */
@Composable
fun BoxScope.ChartTooltipBox(
    accent: Color,
    anchor: Offset,
    plotSize: IntSize,
    modifier: Modifier = Modifier,
    gap: Dp = 12.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = OrbitTheme.colors
    val gapPx = with(LocalDensity.current) { gap.toPx() }
    var tipSize by remember { mutableStateOf(IntSize.Zero) }

    // Hidden until measured, which also gives the fade something to start from.
    val reveal by animateFloatAsState(
        targetValue = if (tipSize.width > 0) 1f else 0f,
        animationSpec = tween(160, easing = OrbitMotion.Standard),
        label = "tooltipReveal",
    )

    val targetX = tooltipX(anchor.x, tipSize.width, plotSize.width)
    val targetY = tooltipY(anchor.y, tipSize.height, plotSize.height, gapPx)

    val animatedX = animateFloatAsState(
        targetValue = targetX,
        animationSpec = tween(180, easing = OrbitMotion.Standard),
        label = "tooltipX",
    )
    val animatedY = animateFloatAsState(
        targetValue = targetY,
        animationSpec = tween(180, easing = OrbitMotion.Standard),
        label = "tooltipY",
    )

    Column(
        modifier = modifier
            .align(Alignment.TopStart)
            .offset { IntOffset(animatedX.value.roundToInt(), animatedY.value.roundToInt()) }
            .onSizeChanged { tipSize = it }
            .graphicsLayer {
                alpha = reveal
                scaleX = 0.94f + 0.06f * reveal
                scaleY = 0.94f + 0.06f * reveal
                transformOrigin = TransformOrigin(0.5f, 1f)
            }
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceRaised)
            .border(1.dp, accent.copy(alpha = 0.34f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        content = content,
    )
}

/** A period and one figure — what the single-series charts need. */
@Composable
fun BoxScope.ChartTooltip(
    dateText: String,
    amountText: String,
    accent: Color,
    anchor: Offset,
    plotSize: IntSize,
    modifier: Modifier = Modifier,
    gap: Dp = 12.dp,
) {
    val colors = OrbitTheme.colors
    ChartTooltipBox(
        accent = accent,
        anchor = anchor,
        plotSize = plotSize,
        modifier = modifier,
        gap = gap,
    ) {
        Text(
            text = dateText,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textTertiary,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = amountText,
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
        )
    }
}

/** One dot and one `Label: amount` line, for a tooltip that reports several series. */
@Composable
fun TooltipSeriesRow(label: String, amountText: String, tint: Color) {
    val colors = OrbitTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(tint),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = "$label: ",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
        )
        Text(
            text = amountText,
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
        )
    }
}
