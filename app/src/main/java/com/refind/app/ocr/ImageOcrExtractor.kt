package com.refind.app.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ImageAnalysisResult(
    val ocrText: String,
    val visualTags: List<String>
)

/**
 * Runs Google ML Kit text recognition (Latin + Devanagari) and optional on-device
 * visual tagging strictly offline from a single sampled bitmap decode.
 */
class ImageOcrExtractor(private val context: Context) {

    private val latinRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val devanagariRecognizer by lazy {
        TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    }

    private val visualTagger by lazy { VisualTagger() }

    suspend fun extractText(uri: Uri): String {
        return analyzeImage(uri, includeVisualTags = false).ocrText
    }

    suspend fun analyzeImage(
        uri: Uri,
        includeVisualTags: Boolean = true
    ): ImageAnalysisResult {
        val bitmap = decodeSampledBitmap(uri, maxDimension = 1800)
        return if (bitmap != null) {
            try {
                val image = InputImage.fromBitmap(bitmap, 0)
                val ocr = recognizeInputImage(image)
                val tags = if (includeVisualTags) {
                    visualTagger.extractTags(image, bitmap.width, bitmap.height)
                } else {
                    emptyList()
                }
                ImageAnalysisResult(ocrText = ocr, visualTags = tags)
            } finally {
                bitmap.recycle()
            }
        } else {
            val image = InputImage.fromFilePath(context, uri)
            val ocr = recognizeInputImage(image)
            val tags = if (includeVisualTags) {
                visualTagger.extractTags(image)
            } else {
                emptyList()
            }
            ImageAnalysisResult(ocrText = ocr, visualTags = tags)
        }
    }

    suspend fun recognizeBitmap(bitmap: Bitmap): String {
        val image = InputImage.fromBitmap(bitmap, 0)
        return recognizeInputImage(image)
    }

    private suspend fun recognizeInputImage(image: InputImage): String {
        val latinText = awaitTask(latinRecognizer.process(image)).text.trim()
        val devaText = runCatching {
            awaitTask(devanagariRecognizer.process(image)).text.trim()
        }.getOrDefault("")

        if (devaText.isBlank()) return latinText

        val devaCharCount = devaText.count { ch -> ch in '\u0900'..'\u097F' }
        if (devaCharCount < 3) {
            return latinText
        }

        val existingLines = latinText.lines().map { it.trim() }.toHashSet()
        val extraLines = devaText.lines().map { it.trim() }.filter { line ->
            line.isNotEmpty() &&
                line !in existingLines &&
                line.count { it in '\u0900'..'\u097F' } >= 3
        }
        return when {
            latinText.isBlank() -> extraLines.joinToString("\n")
            extraLines.isEmpty() -> latinText
            else -> latinText + "\n" + extraLines.joinToString("\n")
        }
    }

    private fun decodeSampledBitmap(uri: Uri, maxDimension: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            while ((bounds.outWidth / sampleSize) > maxDimension ||
                (bounds.outHeight / sampleSize) > maxDimension
            ) {
                sampleSize *= 2
            }

            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, opts)
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun awaitTask(task: com.google.android.gms.tasks.Task<Text>): Text =
        suspendCancellableCoroutine { cont ->
            task.addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result)
            }.addOnFailureListener { error ->
                if (cont.isActive) cont.resumeWithException(error)
            }
        }
}
