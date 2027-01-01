package com.refind.app.indexer

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.refind.app.data.IndexDatabaseHelper
import com.refind.app.model.FileKind
import com.refind.app.model.IndexedDocument
import com.refind.app.model.ScanProgress
import com.refind.app.ocr.ImageOcrExtractor
import com.refind.app.ocr.PdfTextExtractor
import com.refind.app.search.EntityExtractor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.Locale

private data class ScannedFileRef(
    val docUri: Uri,
    val treeUri: String,
    val fileName: String,
    val mimeType: String,
    val fileKind: FileKind,
    val sizeBytes: Long,
    val modifiedAt: Long
)

/**
 * Incrementally walks user-selected Storage Access Framework folders,
 * skips unchanged files by (modifiedAt, sizeBytes), extracts text on-device,
 * and stores results in local SQLite FTS.
 */
class FolderScanner(
    private val context: Context,
    private val db: IndexDatabaseHelper,
    private val imageOcr: ImageOcrExtractor,
    private val pdfExtractor: PdfTextExtractor
) {

    suspend fun scanAllFolders(
        forceReindex: Boolean = false,
        onProgress: (ScanProgress) -> Unit = {}
    ): ScanProgress {
        val folders = db.getWatchedFolders()
        if (folders.isEmpty()) {
            val done = ScanProgress(isRunning = false)
            onProgress(done)
            return done
        }

        val discoveredByFolder = LinkedHashMap<String, List<ScannedFileRef>>()
        var totalFiles = 0

        for (folder in folders) {
            currentCoroutineContext().ensureActive()
            val files = collectSupportedFiles(Uri.parse(folder.treeUri))
            discoveredByFolder[folder.treeUri] = files
            totalFiles += files.size
        }

        var processed = 0
        var newlyIndexed = 0
        var skippedUnchanged = 0

        onProgress(
            ScanProgress(
                isRunning = true,
                processed = 0,
                total = totalFiles,
                currentFile = "Checking changes…"
            )
        )

        for ((treeUriStr, files) in discoveredByFolder) {
            val signatures = db.getExistingSignaturesForFolder(treeUriStr)
            val activeUris = HashSet<String>(files.size)

            for (file in files) {
                currentCoroutineContext().ensureActive()
                val uriStr = file.docUri.toString()
                activeUris += uriStr

                val existingSig = signatures[uriStr]
                if (!forceReindex &&
                    existingSig != null &&
                    existingSig.modifiedAt == file.modifiedAt &&
                    existingSig.sizeBytes == file.sizeBytes &&
                    (existingSig.visualScanned || file.fileKind == FileKind.PDF)
                ) {
                    skippedUnchanged += 1
                    processed += 1
                    onProgress(
                        ScanProgress(
                            isRunning = true,
                            processed = processed,
                            total = totalFiles,
                            currentFile = file.fileName,
                            newlyIndexed = newlyIndexed,
                            skippedUnchanged = skippedUnchanged
                        )
                    )
                    continue
                }

                onProgress(
                    ScanProgress(
                        isRunning = true,
                        processed = processed,
                        total = totalFiles,
                        currentFile = file.fileName,
                        newlyIndexed = newlyIndexed,
                        skippedUnchanged = skippedUnchanged
                    )
                )

                val indexedDoc = extractAndBuildDocument(file)
                db.upsertDocument(indexedDoc)
                newlyIndexed += 1
                processed += 1
            }

            db.pruneDeletedFromFolder(treeUriStr, activeUris)
            db.updateFolderStats(treeUriStr, System.currentTimeMillis(), files.size)
        }

        val finished = ScanProgress(
            isRunning = false,
            processed = processed,
            total = totalFiles,
            currentFile = "",
            newlyIndexed = newlyIndexed,
            skippedUnchanged = skippedUnchanged
        )
        onProgress(finished)
        return finished
    }

    private suspend fun extractAndBuildDocument(file: ScannedFileRef): IndexedDocument {
        var pageCount = 1
        var status = "OK"
        var visualTags: List<String> = emptyList()
        val extractedText = try {
            when (file.fileKind) {
                FileKind.PDF -> {
                    val result = pdfExtractor.extract(file.docUri)
                    pageCount = result.pageCount
                    result.text
                }
                FileKind.IMAGE, FileKind.SCREENSHOT, FileKind.SPOT -> {
                    val analysis = imageOcr.analyzeImage(file.docUri, includeVisualTags = true)
                    visualTags = analysis.visualTags
                    analysis.ocrText
                }
            }
        } catch (_: Exception) {
            status = "ERR"
            ""
        }

        val boundedText = extractedText.take(MAX_STORED_TEXT_CHARS)
        val metadata = EntityExtractor.extract(
            fileName = file.fileName,
            extractedText = boundedText,
            fileKind = file.fileKind,
            modifiedAtMillis = file.modifiedAt
        )

        return IndexedDocument(
            docUri = file.docUri.toString(),
            treeUri = file.treeUri,
            fileName = file.fileName,
            mimeType = file.mimeType,
            fileKind = file.fileKind,
            sizeBytes = file.sizeBytes,
            modifiedAt = file.modifiedAt,
            indexedAt = System.currentTimeMillis(),
            pageCount = pageCount,
            extractedText = boundedText,
            entities = metadata.entities,
            visualTags = visualTags,
            categoryHint = metadata.categoryHint,
            groupKey = metadata.groupKey,
            ocrStatus = status
        )
    }

    private fun collectSupportedFiles(treeUri: Uri): List<ScannedFileRef> {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val results = ArrayList<ScannedFileRef>()
        val folderDisplay = treeUri.lastPathSegment?.lowercase(Locale.ROOT) ?: ""
        val queue = ArrayDeque<Pair<String, Int>>()
        queue.add(rootDocId to 0)

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        while (queue.isNotEmpty() && results.size < MAX_FILES_PER_FOLDER) {
            val (parentId, depth) = queue.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
            try {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    while (cursor.moveToNext() && results.size < MAX_FILES_PER_FOLDER) {
                        val docId = cursor.getString(0) ?: continue
                        val name = cursor.getString(1) ?: continue
                        val mime = cursor.getString(2) ?: ""
                        val size = if (cursor.isNull(3)) 0L else cursor.getLong(3)
                        val modified = if (cursor.isNull(4)) System.currentTimeMillis() else cursor.getLong(4)

                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (depth < MAX_FOLDER_DEPTH && !name.startsWith(".")) {
                                queue.add(docId to (depth + 1))
                            }
                            continue
                        }

                        val fileKind = classifyFileKind(name, mime, folderDisplay, docId) ?: continue
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        results += ScannedFileRef(
                            docUri = docUri,
                            treeUri = treeUri.toString(),
                            fileName = name,
                            mimeType = mime,
                            fileKind = fileKind,
                            sizeBytes = size,
                            modifiedAt = modified
                        )
                    }
                }
            } catch (_: Exception) {
                // Folder might no longer be accessible; skip gracefully
            }
        }
        return results
    }

    private fun classifyFileKind(
        name: String,
        mime: String,
        folderHint: String,
        docId: String
    ): FileKind? {
        val lowerName = name.lowercase(Locale.ROOT)
        val lowerMime = mime.lowercase(Locale.ROOT)
        return when {
            lowerMime == "application/pdf" || lowerName.endsWith(".pdf") -> FileKind.PDF
            lowerMime.startsWith("image/") ||
                lowerName.endsWith(".png") ||
                lowerName.endsWith(".jpg") ||
                lowerName.endsWith(".jpeg") ||
                lowerName.endsWith(".webp") -> {
                val looksLikeScreenshot = "screenshot" in lowerName ||
                    "screenshot" in folderHint ||
                    "screenshot" in docId.lowercase(Locale.ROOT)
                if (looksLikeScreenshot) FileKind.SCREENSHOT else FileKind.IMAGE
            }
            else -> null
        }
    }

    companion object {
        private const val MAX_FOLDER_DEPTH = 4
        private const val MAX_FILES_PER_FOLDER = 2500
        private const val MAX_STORED_TEXT_CHARS = 20_000
    }
}
