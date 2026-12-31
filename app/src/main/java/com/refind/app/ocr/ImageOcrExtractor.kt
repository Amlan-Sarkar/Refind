package com.refind.app.ocr

import android.content.Context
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

/**
 * Runs Google ML Kit text recognition strictly on-device for image and screenshot URIs,
 * combining Latin with Devanagari script extraction when non-Latin text appears.
 */
class ImageOcrExtractor(private val context: Context) {

    private val latinRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val devanagariRecognizer by lazy {
        TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    }

    suspend fun extractText(uri: Uri): String {
        val bitmap = decodeSampledBitmap(uri, maxDimension = 1800)
        return if (bitmap != null) {
            try {
                recognizeBitmap(bitmap)
            } finally {
                bitmap.recycle()
            }
        } else {
            val image = InputImage.fromFilePath(context, uri)
            recognizeInputImage(image)
        }
    }

    suspend fun recognizeBitmap(bitmap: android.graphics.Bitmap): String {
        val image = InputImage.fromBitmap(bitmap, 0)
        return recognizeInputImage(image)
    }

    private suspend fun recognizeInputImage(image: InputImage): String {
        val latinText = awaitTask(latinRecognizer.process(image)).text.trim()
        val devaText = runCatching {
            awaitTask(devanagariRecognizer.process(image)).text.trim()
        }.getOrDefault("")

        if (devaText.isBlank()) return latinText
        if (latinText.isBlank()) return devaText

        val hasDevanagariChars = devaText.any { ch -> ch in '\u0900'..'\u097F' }
        if (!hasDevanagariChars) return latinText

        val existingLines = latinText.lines().map { it.trim() }.toHashSet()
        val extraLines = devaText.lines().map { it.trim() }.filter { line ->
            line.isNotEmpty() && line !in existingLines && line.any { it in '\u0900'..'\u097F' }
        }
        return if (extraLines.isEmpty()) latinText else latinText + "\n" + extraLines.joinToString("\n")
    }

    private fun decodeSampledBitmap(uri: Uri, maxDimension: Int): android.graphics.Bitmap? {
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
