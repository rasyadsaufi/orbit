package com.squid.orbit.feature.notes.ui.pdf

import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
// Extension functions on DrawScope, so each needs naming to be reachable.
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
// An extension property on Compose's Canvas, so it needs naming to be reachable
// — exactly like `drawIntoCanvas` and `asAndroidBitmap` above.
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.squid.orbit.feature.notes.data.PdfAnnotation
import com.squid.orbit.feature.notes.data.PdfAnnotationKind
import com.squid.orbit.feature.notes.domain.PdfLasso
import com.squid.orbit.feature.notes.domain.PdfPoint
import com.squid.orbit.feature.notes.domain.PdfRect
import com.squid.orbit.feature.notes.domain.PdfRuler
import com.squid.orbit.feature.notes.domain.PdfSelectionGeometry
import com.squid.orbit.feature.notes.domain.PdfViewport
import com.squid.orbit.feature.notes.domain.points
import com.squid.orbit.feature.notes.domain.rect

/**
 * Drawing annotations onto the page they belong to.
 *
 * ## Everything is converted, nothing is stored in pixels
 *
 * Each function here takes page-space geometry and a [PdfViewport] and converts
 * on the way to the canvas. That is the only direction conversion happens in:
 * no pixel value computed in this file is ever written back to an annotation,
 * which is the invariant that keeps a mark in the same place at every zoom.
 *
 * Stroke widths are converted too — `strokeWidth * pageScale` — so a 2-point pen
 * stays 2 points of document rather than 2 pixels of screen, and zooming in
 * makes the ink thicker along with the text it sits on.
 */

/** A page-space point, on the screen. */
internal fun PdfViewport.offsetOf(pageIndex: Int, point: PdfPoint): Offset {
    val screen = fromPage(pageIndex, point)
    return Offset(screen.x, screen.y)
}

/**
 * Draws one annotation.
 *
 * [images] resolves an annotation's stored image path to a loaded bitmap, or
 * null while it is still loading or if the file has gone. A missing image draws
 * as a quiet outline rather than as nothing — an empty space would look like the
 * annotation had been lost, when in fact it is still there and still movable.
 */
internal fun DrawScope.drawAnnotation(
    annotation: PdfAnnotation,
    viewport: PdfViewport,
    images: (String) -> ImageBitmap?,
    hairline: Color,
) {
    val page = annotation.pageIndex
    if (viewport.pageScale(page) <= 0f) return

    // A stroke keeps its turn in its own points, so there is nothing to apply
    // here; only the four boxed kinds carry an angle, because two corners cannot
    // describe one. See `PdfAnnotation.rotation`.
    val box = annotation.rect
    if (annotation.isStroke || annotation.rotation == 0f || box == null) {
        drawAnnotationBody(annotation, viewport, images, hairline)
        return
    }
    rotate(
        degrees = Math.toDegrees(annotation.rotation.toDouble()).toFloat(),
        pivot = viewport.offsetOf(page, box.center),
    ) {
        drawAnnotationBody(annotation, viewport, images, hairline)
    }
}

private fun DrawScope.drawAnnotationBody(
    annotation: PdfAnnotation,
    viewport: PdfViewport,
    images: (String) -> ImageBitmap?,
    hairline: Color,
) {
    val page = annotation.pageIndex
    val scale = viewport.pageScale(page)
    if (scale <= 0f) return

    val color = Color(annotation.colorArgb).copy(alpha = annotation.opacity.coerceIn(0f, 1f))
    val width = (annotation.strokeWidth * scale).coerceAtLeast(0.5f)

    when (annotation.kind) {
        PdfAnnotationKind.PEN, PdfAnnotationKind.HIGHLIGHTER -> {
            val points = annotation.points
            if (points.size < 2) return
            drawPath(
                path = strokePath(points, viewport, page),
                color = color,
                style = Stroke(
                    width = width,
                    cap = StrokeCap.Round,
                    // Round joins on purpose: a mitred join on a sharply
                    // doubled-back handwriting stroke throws a spike out of the
                    // corner, which reads as a glitch rather than as ink.
                    join = StrokeJoin.Round,
                ),
            )
        }

        PdfAnnotationKind.LINE -> {
            val points = annotation.points
            if (points.size < 2) return
            drawLine(
                color = color,
                start = viewport.offsetOf(page, points[0]),
                end = viewport.offsetOf(page, points[1]),
                strokeWidth = width,
                cap = StrokeCap.Round,
            )
        }

        PdfAnnotationKind.RECTANGLE -> {
            val box = annotation.rect ?: return
            val topLeft = viewport.offsetOf(page, PdfPoint(box.left, box.top))
            drawRect(
                color = color,
                topLeft = topLeft,
                size = Size(box.width * scale, box.height * scale),
                style = Stroke(width = width, join = StrokeJoin.Round),
            )
        }

        PdfAnnotationKind.ELLIPSE -> {
            val box = annotation.rect ?: return
            val topLeft = viewport.offsetOf(page, PdfPoint(box.left, box.top))
            drawOval(
                color = color,
                topLeft = topLeft,
                size = Size(box.width * scale, box.height * scale),
                style = Stroke(width = width),
            )
        }

        PdfAnnotationKind.TEXT -> {
            val box = annotation.rect ?: return
            val text = annotation.text
            if (text.isNullOrBlank()) return
            val topLeft = viewport.offsetOf(page, PdfPoint(box.left, box.top))
            drawWrappedText(
                text = text,
                left = topLeft.x,
                top = topLeft.y,
                maxWidth = box.width * scale,
                textSizePx = annotation.textSize * scale,
                argb = annotation.colorArgb,
                alpha = annotation.opacity,
            )
        }

        PdfAnnotationKind.IMAGE -> {
            val box = annotation.rect ?: return
            val topLeft = viewport.offsetOf(page, PdfPoint(box.left, box.top))
            val bitmap = annotation.imagePath?.let(images)
            val size = IntSize(
                (box.width * scale).toInt().coerceAtLeast(1),
                (box.height * scale).toInt().coerceAtLeast(1),
            )
            if (bitmap != null) {
                drawImage(
                    image = bitmap,
                    srcOffset = IntOffset.Zero,
                    srcSize = IntSize(bitmap.width, bitmap.height),
                    dstOffset = IntOffset(topLeft.x.toInt(), topLeft.y.toInt()),
                    dstSize = size,
                )
            } else {
                drawRect(
                    color = hairline,
                    topLeft = topLeft,
                    size = Size(size.width.toFloat(), size.height.toFloat()),
                    style = Stroke(width = 1f),
                )
            }
        }
    }
}

/** A polyline as a path, in screen space. */
internal fun strokePath(points: List<PdfPoint>, viewport: PdfViewport, pageIndex: Int): Path {
    val path = Path()
    if (points.isEmpty()) return path
    val first = viewport.offsetOf(pageIndex, points[0])
    path.moveTo(first.x, first.y)

    /*
     * Quadratic smoothing through the midpoints.
     *
     * A handwriting stroke sampled at the digitiser's rate and joined with
     * straight segments looks faceted at anything above 1x zoom — the facets are
     * below a pixel when drawn at fit-width and very visible when the user zooms
     * in to write. Curving through midpoints costs nothing per point and removes
     * all of it.
     *
     * Midpoints rather than the samples themselves because that is what makes
     * the curve continuous: each sample becomes a control point, and the curve
     * passes through the midpoint between consecutive samples, so there is no
     * corner anywhere along the stroke.
     */
    if (points.size == 2) {
        val second = viewport.offsetOf(pageIndex, points[1])
        path.lineTo(second.x, second.y)
        return path
    }
    for (i in 1 until points.lastIndex) {
        val control = viewport.offsetOf(pageIndex, points[i])
        val next = viewport.offsetOf(pageIndex, points[i + 1])
        path.quadraticBezierTo(
            control.x,
            control.y,
            (control.x + next.x) / 2f,
            (control.y + next.y) / 2f,
        )
    }
    val last = viewport.offsetOf(pageIndex, points.last())
    path.lineTo(last.x, last.y)
    return path
}

/**
 * Text wrapped into a box, drawn through the platform canvas.
 *
 * ## Why not Compose's text layout
 *
 * `TextMeasurer` would be the idiomatic choice and is the wrong one here. A
 * measurement is valid for one font size, and the font size of an annotation in
 * pixels changes on every frame of a pinch — so every text box on the page would
 * need re-measuring sixty times a second, or a cache keyed on a float.
 *
 * `android.graphics.Paint` takes a size in pixels and draws immediately, with
 * `breakText` doing the wrapping. For a handful of short notes on a page that is
 * both simpler and cheaper, and the [Paint] is reused rather than allocated per
 * frame.
 */
private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    isSubpixelText = true
}

private val measureBounds = Rect()

internal fun DrawScope.drawWrappedText(
    text: String,
    left: Float,
    top: Float,
    maxWidth: Float,
    textSizePx: Float,
    argb: Int,
    alpha: Float,
) {
    if (textSizePx <= 0.5f || maxWidth <= 1f) return

    textPaint.textSize = textSizePx
    textPaint.color = argb
    textPaint.alpha = (alpha.coerceIn(0f, 1f) * 255f).toInt()

    // Ascent is negative, so the first baseline sits one ascent below the top.
    textPaint.getTextBounds("Mg", 0, 2, measureBounds)
    val lineHeight = textSizePx * 1.3f
    var baseline = top - textPaint.fontMetrics.ascent

    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        for (paragraph in text.split('\n')) {
            if (paragraph.isEmpty()) {
                baseline += lineHeight
                continue
            }
            var start = 0
            while (start < paragraph.length) {
                val fitted = textPaint.breakText(
                    paragraph,
                    start,
                    paragraph.length,
                    true,
                    maxWidth,
                    null,
                )
                if (fitted <= 0) break

                // Break on a space where there is one, so words stay whole.
                var end = start + fitted
                if (end < paragraph.length) {
                    val space = paragraph.lastIndexOf(' ', end - 1)
                    if (space > start) end = space + 1
                }
                native.drawText(paragraph, start, end, left, baseline, textPaint)
                baseline += lineHeight
                start = end
            }
        }
    }
}

/**
 * The ruler, drawn as the tool it is.
 *
 * Translucent so the document stays readable underneath, with its drawing edge
 * marked by a solid line — the edge has to be obvious, because the whole
 * interaction depends on the user knowing which side to draw along.
 */
internal fun DrawScope.drawRuler(
    ruler: PdfRuler,
    viewport: PdfViewport,
    pageIndex: Int,
    body: Color,
    edge: Color,
) {
    val scale = viewport.pageScale(pageIndex)
    if (scale <= 0f) return

    val halfLength = ruler.lengthPoints / 2f
    val halfWidth = ruler.widthPoints / 2f
    val corners = listOf(
        PdfPoint(-halfLength, -halfWidth),
        PdfPoint(halfLength, -halfWidth),
        PdfPoint(halfLength, halfWidth),
        PdfPoint(-halfLength, halfWidth),
    ).map { viewport.offsetOf(pageIndex, ruler.fromLocal(it)) }

    val path = Path().apply {
        moveTo(corners[0].x, corners[0].y)
        for (i in 1 until corners.size) lineTo(corners[i].x, corners[i].y)
        close()
    }
    drawPath(path = path, color = body)

    // The drawing edge.
    drawLine(
        color = edge,
        start = viewport.offsetOf(pageIndex, ruler.edgeStart),
        end = viewport.offsetOf(pageIndex, ruler.edgeEnd),
        strokeWidth = 2f,
    )

    // Rotate handles, one at each end.
    for (point in listOf(ruler.edgeStart, ruler.edgeEnd)) {
        drawCircle(
            color = edge,
            radius = 7f,
            center = viewport.offsetOf(pageIndex, point),
            style = Stroke(width = 2f),
        )
    }
}

/**
 * A snapped shape, shown as a proposal.
 *
 * Drawn dashed so it reads as an offer rather than as ink that is already
 * there — the user has not agreed to it yet, and a solid preview would make
 * tapping "Keep drawing" feel like an undo.
 */
internal fun DrawScope.drawProposal(
    offered: SnapProposal,
    viewport: PdfViewport,
    accent: Color,
) {
    val page = offered.pageIndex
    val scale = viewport.pageScale(page)
    if (scale <= 0f) return
    val geometry = offered.proposal.geometry
    if (geometry.size < 2) return

    val dashes = androidx.compose.ui.graphics.PathEffect.dashPathEffect(
        floatArrayOf(12f, 8f),
        0f,
    )
    val style = Stroke(
        width = (offered.width * scale).coerceAtLeast(1.5f),
        pathEffect = dashes,
        cap = StrokeCap.Round,
    )

    when (offered.proposal.kind) {
        PdfAnnotationKind.LINE -> drawLine(
            color = accent,
            start = viewport.offsetOf(page, geometry[0]),
            end = viewport.offsetOf(page, geometry[1]),
            strokeWidth = style.width,
            pathEffect = dashes,
            cap = StrokeCap.Round,
        )

        PdfAnnotationKind.RECTANGLE -> {
            val box = com.squid.orbit.feature.notes.domain.PdfRect
                .between(geometry[0], geometry[1])
            drawRect(
                color = accent,
                topLeft = viewport.offsetOf(page, PdfPoint(box.left, box.top)),
                size = Size(box.width * scale, box.height * scale),
                style = style,
            )
        }

        else -> {
            val box = com.squid.orbit.feature.notes.domain.PdfRect
                .between(geometry[0], geometry[1])
            drawOval(
                color = accent,
                topLeft = viewport.offsetOf(page, PdfPoint(box.left, box.top)),
                size = Size(box.width * scale, box.height * scale),
                style = style,
            )
        }
    }
}

/**
 * The loop being drawn, while the finger is still down.
 *
 * Dashed and thin: it is a gesture in progress, not a mark, and it must not be
 * mistaken for ink. It disappears the moment the selection resolves.
 */
internal fun DrawScope.drawLasso(
    lasso: PdfLasso,
    viewport: PdfViewport,
    pageIndex: Int,
    accent: Color,
) {
    if (lasso.points.size < 2) return
    if (viewport.pageScale(pageIndex) <= 0f) return
    drawPath(
        path = strokePath(lasso.points, viewport, pageIndex),
        color = accent.copy(alpha = 0.9f),
        style = Stroke(
            width = 1.5f,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)),
        ),
    )
}

/**
 * The box round everything selected: dashed outline, four corner handles, and a
 * knob above for turning.
 *
 * Dashed rather than solid so that the outline cannot be read as a rectangle the
 * user drew — the shape tool makes those, and they look identical when solid.
 */
internal fun DrawScope.drawSelection(
    bounds: PdfRect,
    viewport: PdfViewport,
    pageIndex: Int,
    accent: Color,
    handleFill: Color,
) {
    val scale = viewport.pageScale(pageIndex)
    if (scale <= 0f) return

    val topLeft = viewport.offsetOf(pageIndex, PdfPoint(bounds.left, bounds.top))
    drawRect(
        color = accent,
        topLeft = topLeft,
        size = Size(bounds.width * scale, bounds.height * scale),
        style = Stroke(
            width = 1.5f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 7f)),
        ),
    )

    for (corner in PdfSelectionGeometry.corners(bounds).values) {
        val centre = viewport.offsetOf(pageIndex, corner)
        drawCircle(color = handleFill, radius = SelectionHandleRadiusPx, center = centre)
        drawCircle(
            color = accent,
            radius = SelectionHandleRadiusPx,
            center = centre,
            style = Stroke(width = 1.5f),
        )
    }

    // The rotate knob, on a short stalk so it reads as attached to the box
    // rather than as a stray handle floating above it.
    val knob = PdfSelectionGeometry.rotateHandle(bounds)
    val knobAt = viewport.offsetOf(pageIndex, knob)
    drawLine(
        color = accent,
        start = viewport.offsetOf(pageIndex, PdfPoint(bounds.centerX, bounds.top)),
        end = knobAt,
        strokeWidth = 1.5f,
    )
    drawCircle(color = handleFill, radius = SelectionHandleRadiusPx, center = knobAt)
    drawCircle(
        color = accent,
        radius = SelectionHandleRadiusPx,
        center = knobAt,
        style = Stroke(width = 1.5f),
    )
}

/** How big the resize handle is, in pixels — a fingertip, not a document unit. */
internal const val SelectionHandleRadiusPx = 11f

/** An ImageBitmap's underlying Android bitmap, for size queries. */
internal fun ImageBitmap.widthOrZero(): Int = runCatching { asAndroidBitmap().width }.getOrDefault(0)
