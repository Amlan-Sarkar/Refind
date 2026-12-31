package com.refind.app.indexer

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.refind.app.data.IndexDatabaseHelper
import com.refind.app.ocr.ImageOcrExtractor
import com.refind.app.ocr.PdfTextExtractor

class VaultSyncJob(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val db = IndexDatabaseHelper(applicationContext)
        val imageOcr = ImageOcrExtractor(applicationContext)
        val pdfText = PdfTextExtractor(applicationContext, imageOcr)
        val scanner = FolderScanner(applicationContext, db, imageOcr, pdfText)

        return try {
            val summary = scanner.scanAllFolders { step ->
                setProgressAsync(
                    workDataOf(
                        KEY_PROCESSED to step.processed,
                        KEY_TOTAL to step.total,
                        KEY_CURRENT_FILE to step.currentFile
                    )
                )
            }
            Result.success(
                workDataOf(
                    KEY_NEWLY_INDEXED to summary.newlyIndexed,
                    KEY_SKIPPED to summary.skippedUnchanged
                )
            )
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        const val UNIQUE_NAME = "refind_vault_sync"
        const val KEY_PROCESSED = "processed"
        const val KEY_TOTAL = "total"
        const val KEY_CURRENT_FILE = "current_file"
        const val KEY_NEWLY_INDEXED = "newly_indexed"
        const val KEY_SKIPPED = "skipped"
    }
}
