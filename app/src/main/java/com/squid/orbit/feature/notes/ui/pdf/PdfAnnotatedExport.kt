package com.squid.orbit.feature.notes.ui.pdf

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfDocument
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.squid.orbit.feature.notes.data.NotesMediaStore
import com.squid.orbit.feature.notes.data.PdfAnnotation
import com.squid.orbit.feature.notes.domain.PdfPageSize
import com.squid.orbit.feature.notes.domain.PdfViewport
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.LayerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import kotlin.math.ceil
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal suspend fun writeAnnotatedPdf(
    context: Context,
    original: File,
    output: File,
    sizes: List<PdfPageSize>,
    annotations: List<PdfAnnotation>,
) {
    PDFBoxResourceLoader.init(context.applicationContext)
    val memory = MemoryUsageSetting.setupMixed(16L * 1024 * 1024).setTempDir(output.parentFile)
    PDDocument.load(original, memory).use { document ->
        check(!document.isEncrypted) { "Export the original to retain PDF protection." }
        check(document.signatureDictionaries.isEmpty()) { "Export the original to retain PDF signatures." }
        check(sizes.size == document.numberOfPages)
        val layers = LayerUtility(document)
        val marksByPage = annotations.groupBy(PdfAnnotation::pageIndex)
        for ((index, marks) in marksByPage) {
            currentCoroutineContext().ensureActive()
            val page = document.getPage(index)
            val size = sizes[index]
            val crop = page.cropBox
            // Android's viewer uses the rotated crop box with a top-left origin.
            // The overlay PDF uses a bottom-left origin in that same visible box.
            val x = crop.lowerLeftX
            val y = crop.lowerLeftY
            val w = crop.width
            val h = crop.height
            val transform = when (page.rotation) {
                90 -> Matrix(0f, h / size.widthPoints, -w / size.heightPoints, 0f, x + w, y)
                180 -> Matrix(-w / size.widthPoints, 0f, 0f, -h / size.heightPoints, x + w, y + h)
                270 -> Matrix(0f, -h / size.widthPoints, w / size.heightPoints, 0f, x, y + h)
                else -> Matrix(w / size.widthPoints, 0f, 0f, h / size.heightPoints, x, y)
            }
            val overlayFile = File.createTempFile("layer-", ".pdf", output.parentFile)
            try {
                writeOverlay(context, overlayFile, size, marks)
                PDDocument.load(overlayFile, memory).use { overlay ->
                    val form = layers.importPageAsForm(overlay, 0)
                    PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use {
                        it.saveGraphicsState()
                        it.transform(transform)
                        it.drawForm(form)
                        it.restoreGraphicsState()
                    }
                }
            } finally {
                overlayFile.delete()
            }
        }
        currentCoroutineContext().ensureActive()
        document.save(output)
    }
}

private suspend fun writeOverlay(
    context: Context,
    file: File,
    size: PdfPageSize,
    annotations: List<PdfAnnotation>,
) {
    val width = ceil(size.widthPoints).toInt()
    val height = ceil(size.heightPoints).toInt()
    val viewport = PdfViewport(listOf(size), size.widthPoints, size.heightPoints)
    val overlay = PdfDocument()
    try {
        val page = overlay.startPage(PdfDocument.PageInfo.Builder(width, height, 1).create())
        try {
            // Move any rounding slack above the visible layer in PDF coordinates.
            page.canvas.translate(0f, height - size.heightPoints)
            val scope = CanvasDrawScope()
            for (annotation in annotations) {
                currentCoroutineContext().ensureActive()
                val image = annotation.imagePath?.let { path ->
                    val source = NotesMediaStore.resolve(context, path)
                    check(source?.isFile == true) { "An annotation image is missing." }
                    checkNotNull(BitmapFactory.decodeFile(source.absolutePath)) { "An annotation image is unreadable." }
                }
                scope.draw(Density(1f), LayoutDirection.Ltr, Canvas(page.canvas), Size(width.toFloat(), height.toFloat())) {
                    drawAnnotation(annotation.copy(pageIndex = 0), viewport, { image?.asImageBitmap() }, Color.Black)
                }
            }
        } finally {
            overlay.finishPage(page)
        }
        file.outputStream().use(overlay::writeTo)
    } finally {
        overlay.close()
    }
}



