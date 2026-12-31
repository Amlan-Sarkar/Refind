package com.refind.app.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper

data class PdfExtractionResult(
    val text: String,
    val pageCount: Int
)

/**
 * Extracts text from digital PDFs using PdfBox-Android and falls back to
 * PdfRenderer + on-device ML Kit OCR for scanned or image-only PDFs.
 */
class PdfTextExtractor(
    private val context: Context,
    private val imageOcr: ImageOcrExtractor
) {
    init {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    suspend fun extract(uri: Uri): PdfExtractionResult {
        var totalPages = 1
        val digitalText = StringBuilder()

        try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                PDDocument.load(stream).use { doc ->
                    totalPages = doc.numberOfPages.coerceAtLeast(1)
                    val pagesToRead = totalPages.coerceAtMost(MAX_DIGITAL_PAGES)
                    val stripper = PDFTextStripper().apply {
                        startPage = 1
                        endPage = pagesToRead
                    }
                    digitalText.append(stripper.getText(doc) ?: "")
                }
            }
        } catch (_: Exception) {
            // Fall through to renderer fallback
        }

        val cleanedDigital = digitalText.toString().trim()
        if (cleanedDigital.length >= MIN_DIGITAL_TEXT_LEN) {
            return PdfExtractionResult(text = cleanedDigital, pageCount = totalPages)
        }

        val ocrText = extractWithRendererOcr(uri)
        val combined = if (ocrText.isNotBlank()) ocrText else cleanedDigital
        return PdfExtractionResult(text = combined, pageCount = totalPages)
    }

    private suspend fun extractWithRendererOcr(uri: Uri): String {
        val builder = StringBuilder()
        try {
            val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: return ""
            descriptor.use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = renderer.pageCount.coerceAtMost(MAX_OCR_PAGES)
                    for (index in 0 until count) {
                        renderer.openPage(index).use { page ->
                            val width = (page.width * RENDER_SCALE).toInt().coerceIn(600, 1800)
                            val height = (page.height * RENDER_SCALE).toInt().coerceIn(600, 2400)
                            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                            try {
                                Canvas(bitmap).drawColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val pageText = imageOcr.recognizeBitmap(bitmap)
                                if (pageText.isNotBlank()) {
                                    if (builder.isNotEmpty()) builder.append('\n')
                                    builder.append(pageText)
                                }
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
            return ""
        }
        return builder.toString().trim()
    }

    companion object {
        private const val MAX_DIGITAL_PAGES = 20
        private const val MAX_OCR_PAGES = 6
        private const val MIN_DIGITAL_TEXT_LEN = 25
        private const val RENDER_SCALE = 1.5f
    }
}
