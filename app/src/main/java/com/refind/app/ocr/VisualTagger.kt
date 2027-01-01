package com.refind.app.ocr

import android.graphics.Bitmap
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Generates offline visual object, scene, and portrait/face tags for photos and
 * screenshots using bundled Google ML Kit models with zero network access.
 */
class VisualTagger {

    private val labeler by lazy {
        ImageLabeling.getClient(
            ImageLabelerOptions.Builder()
                .setConfidenceThreshold(0.55f)
                .build()
        )
    }

    private val faceDetector by lazy {
        FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
                .setMinFaceSize(0.12f)
                .build()
        )
    }

    suspend fun extractTags(bitmap: Bitmap): List<String> {
        val image = InputImage.fromBitmap(bitmap, 0)
        return extractTags(image, imageWidth = bitmap.width, imageHeight = bitmap.height)
    }

    suspend fun extractTags(
        image: InputImage,
        imageWidth: Int = image.width,
        imageHeight: Int = image.height
    ): List<String> {
        val tags = LinkedHashSet<String>()

        val faces = runCatching { awaitTask(faceDetector.process(image)) }.getOrDefault(emptyList())
        if (faces.isNotEmpty()) {
            tags += "Face"
            tags += "Person"
            tags += "Human"
            tags += "Portrait"

            val totalPixels = (imageWidth.toLong() * imageHeight.toLong()).coerceAtLeast(1L)
            val primaryFaceArea = faces.maxOf { face ->
                face.boundingBox.width().toLong().coerceAtLeast(0L) *
                    face.boundingBox.height().toLong().coerceAtLeast(0L)
            }
            if (faces.size == 1 && (primaryFaceArea.toDouble() / totalPixels.toDouble()) >= 0.04) {
                tags += "Selfie"
            } else if (faces.size >= 2) {
                tags += "Group Photo"
            }

            if (faces.any { (it.smilingProbability ?: 0f) >= 0.65f }) {
                tags += "Smiling"
            }
        }

        val labels = runCatching { awaitTask(labeler.process(image)) }.getOrDefault(emptyList())
        labels
            .sortedByDescending { it.confidence }
            .take(10)
            .forEach { label ->
                val clean = label.text.trim()
                if (clean.isNotEmpty()) tags += clean
            }

        return tags.toList().take(12)
    }

    private suspend fun <T> awaitTask(task: Task<T>): T =
        suspendCancellableCoroutine { cont ->
            task.addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result)
            }.addOnFailureListener { error ->
                if (cont.isActive) cont.resumeWithException(error)
            }
        }
}
