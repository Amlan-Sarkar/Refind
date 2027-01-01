package com.refind.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import com.refind.app.indexer.FolderScanner
import com.refind.app.model.DocCategory
import com.refind.app.model.DocumentGroup
import com.refind.app.model.FileKind
import com.refind.app.model.IndexedDocument
import com.refind.app.model.ScanProgress
import com.refind.app.model.SearchMatch
import com.refind.app.model.SortMode
import com.refind.app.model.WatchedFolder
import com.refind.app.ocr.ImageOcrExtractor
import com.refind.app.ocr.PdfTextExtractor
import com.refind.app.search.EntityExtractor
import com.refind.app.search.HybridRanker
import com.refind.app.search.QueryProcessor
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

class RefindCoordinator(private val appContext: Context) {

    private val db = IndexDatabaseHelper(appContext)
    private val vaultStore = SharedVaultStore(appContext)
    private val imageOcr by lazy { ImageOcrExtractor(appContext) }
    private val pdfText by lazy { PdfTextExtractor(appContext, imageOcr) }
    private val scanner by lazy { FolderScanner(appContext, db, imageOcr, pdfText) }

    suspend fun registerFolder(treeUri: Uri): WatchedFolder = withContext(Dispatchers.IO) {
        val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(treeUri, takeFlags)
        }
        val label = resolveFolderDisplayName(treeUri)
        val entry = WatchedFolder(
            treeUri = treeUri.toString(),
            displayName = label,
            addedAt = System.currentTimeMillis(),
            lastScannedAt = 0L,
            fileCount = 0
        )
        db.upsertFolder(entry)
        entry
    }

    suspend fun removeFolder(treeUri: String) = withContext(Dispatchers.IO) {
        runCatching {
            appContext.contentResolver.releasePersistableUriPermission(
                Uri.parse(treeUri),
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        db.removeFolder(treeUri)
    }

    suspend fun listFolders(): List<WatchedFolder> = withContext(Dispatchers.IO) {
        db.getWatchedFolders()
    }

    suspend fun totalIndexedCount(): Int = withContext(Dispatchers.IO) {
        db.getDocumentCount()
    }

    suspend fun sharedVaultCount(): Int = withContext(Dispatchers.IO) {
        db.getSharedVaultCount()
    }

    suspend fun hasPendingVisualUpgrade(): Boolean = withContext(Dispatchers.IO) {
        db.hasPendingVisualUpgrade()
    }

    suspend fun scanAll(
        forceReindex: Boolean = false,
        onProgress: (ScanProgress) -> Unit
    ): ScanProgress = withContext(Dispatchers.IO) {
        scanner.scanAllFolders(forceReindex = forceReindex, onProgress = onProgress)
    }

    suspend fun search(
        queryText: String,
        selectedCategory: DocCategory,
        sortMode: SortMode = SortMode.RELEVANCE
    ): List<SearchMatch> = withContext(Dispatchers.IO) {
        val parsed = QueryProcessor.parse(queryText)
        val ftsExpr = QueryProcessor.toFtsQuery(parsed)
        val pool = if (ftsExpr.isBlank()) {
            db.getRecentDocuments(limit = 250)
        } else {
            db.queryFtsCandidates(ftsExpr, limit = 250)
        }

        val ranked = HybridRanker.rank(parsed, pool, sortMode = sortMode)
        filterByCategory(ranked, selectedCategory)
    }

    suspend fun togglePin(docId: Long, pinned: Boolean) = withContext(Dispatchers.IO) {
        db.updatePin(docId, pinned)
    }

    suspend fun saveUserNote(docId: Long, note: String) = withContext(Dispatchers.IO) {
        db.updateUserNote(docId, note)
    }

    suspend fun removeDocument(doc: IndexedDocument) = withContext(Dispatchers.IO) {
        db.deleteDocument(doc.id)
        if (doc.treeUri == SharedVaultStore.VAULT_TREE_ID) {
            val parsed = Uri.parse(doc.docUri)
            if (parsed.scheme == "file" && !parsed.path.isNullOrBlank()) {
                runCatching { File(parsed.path!!).delete() }
            }
        }
    }

    suspend fun exportEncryptedBackup(destUri: Uri, passphrase: String): Int = withContext(Dispatchers.IO) {
        val docs = db.getAllDocumentsForBackup()
        val entries = docs.map { doc ->
            val rawBytes = if (doc.treeUri == SharedVaultStore.VAULT_TREE_ID) {
                val parsed = Uri.parse(doc.docUri)
                if (parsed.scheme == "file" && !parsed.path.isNullOrBlank()) {
                    runCatching {
                        val f = File(parsed.path!!)
                        if (f.exists() && f.length() <= 15L * 1024L * 1024L) f.readBytes() else null
                    }.getOrNull()
                } else {
                    null
                }
            } else {
                null
            }
            VaultBackupEntry(document = doc, vaultFileBytes = rawBytes)
        }
        appContext.contentResolver.openOutputStream(destUri)?.use { out ->
            VaultBackupManager.exportEncrypted(entries, passphrase, out)
        } ?: error("Unable to open backup destination")
        entries.size
    }

    suspend fun importEncryptedBackup(sourceUri: Uri, passphrase: String): Int = withContext(Dispatchers.IO) {
        val entries = appContext.contentResolver.openInputStream(sourceUri)?.use { input ->
            VaultBackupManager.importEncrypted(input, passphrase)
        } ?: error("Unable to read backup file")

        val vaultDir = File(appContext.filesDir, "shared_vault").apply { mkdirs() }
        var restored = 0
        for (entry in entries) {
            var doc = entry.document
            val fileBytes = entry.vaultFileBytes
            if (doc.treeUri == SharedVaultStore.VAULT_TREE_ID && fileBytes != null) {
                val safeName = doc.fileName.replace(Regex("""[^\w.\- ]"""), "_").ifBlank { "restored_item" }
                val destFile = File(vaultDir, "${System.currentTimeMillis()}_$safeName")
                destFile.writeBytes(fileBytes)
                doc = doc.copy(docUri = Uri.fromFile(destFile).toString())
            }
            db.upsertDocument(doc)
            restored += 1
        }
        restored
    }

    fun groupResults(matches: List<SearchMatch>): List<DocumentGroup> {
        return matches
            .groupBy { it.document.groupKey.ifBlank { it.document.categoryHint.lowercase(Locale.ROOT) } }
            .entries
            .map { (key, list) ->
                val lead = list.first().document
                val label = formatGroupTitle(key, lead.categoryHint)
                DocumentGroup(
                    groupKey = key,
                    title = label,
                    categoryHint = lead.categoryHint,
                    items = list
                )
            }
            .sortedByDescending { group -> group.items.maxOf { it.score } }
    }

    suspend fun clearIndex() = withContext(Dispatchers.IO) {
        db.clearAll()
        vaultStore.clearVaultFiles()
    }

    suspend fun ingestSharedUris(uris: List<Uri>): List<IndexedDocument> = withContext(Dispatchers.IO) {
        val imported = ArrayList<IndexedDocument>()
        for (sourceUri in uris) {
            val stored = vaultStore.importUri(sourceUri) ?: continue
            var pages = 1
            var status = "OK"
            var visualTags: List<String> = emptyList()
            val text = try {
                if (stored.fileKind == FileKind.PDF) {
                    val pdf = pdfText.extract(stored.localUri)
                    pages = pdf.pageCount
                    pdf.text
                } else {
                    val analysis = imageOcr.analyzeImage(stored.localUri, includeVisualTags = true)
                    visualTags = analysis.visualTags
                    analysis.ocrText
                }
            } catch (_: Exception) {
                status = "ERR"
                ""
            }
            val bounded = text.take(20_000)
            val meta = EntityExtractor.extract(
                fileName = stored.displayName,
                extractedText = bounded,
                fileKind = stored.fileKind,
                modifiedAtMillis = System.currentTimeMillis()
            )
            val doc = IndexedDocument(
                docUri = stored.localUri.toString(),
                treeUri = SharedVaultStore.VAULT_TREE_ID,
                fileName = stored.displayName,
                mimeType = stored.mimeType,
                fileKind = stored.fileKind,
                sizeBytes = stored.sizeBytes,
                modifiedAt = System.currentTimeMillis(),
                indexedAt = System.currentTimeMillis(),
                pageCount = pages,
                extractedText = bounded,
                entities = meta.entities,
                visualTags = visualTags,
                categoryHint = meta.categoryHint,
                groupKey = meta.groupKey,
                ocrStatus = status
            )
            db.upsertDocument(doc)
            imported += doc
        }
        imported
    }

    private fun filterByCategory(
        matches: List<SearchMatch>,
        category: DocCategory
    ): List<SearchMatch> {
        if (category == DocCategory.ALL) return matches
        return matches.filter { item ->
            val doc = item.document
            when (category) {
                DocCategory.ALL -> true
                DocCategory.PINNED -> doc.isPinned
                DocCategory.PHOTOS -> doc.fileKind == FileKind.IMAGE
                DocCategory.SCREENSHOTS -> doc.fileKind == FileKind.SCREENSHOT
                DocCategory.PDFS -> doc.fileKind == FileKind.PDF
                DocCategory.RECEIPTS_BILLS -> doc.categoryHint == DocCategory.RECEIPTS_BILLS.label
                DocCategory.IDS_FORMS -> doc.categoryHint == DocCategory.IDS_FORMS.label
                DocCategory.TICKETS -> doc.categoryHint == DocCategory.TICKETS.label
                DocCategory.NOTES_ADDRESSES -> doc.categoryHint == DocCategory.NOTES_ADDRESSES.label
            }
        }
    }

    private fun resolveFolderDisplayName(uri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull().orEmpty()
        val tail = docId.substringAfterLast(':').substringAfterLast('/').trim()
        return tail.ifEmpty { "Selected Folder" }
    }

    private fun formatGroupTitle(groupKey: String, fallbackCategory: String): String {
        val topic = groupKey.substringAfter(':', "").trim()
        if (topic.isEmpty()) return fallbackCategory
        val prettyTopic = topic.replace('-', ' ').replaceFirstChar {
            if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString()
        }
        return "$fallbackCategory · $prettyTopic"
    }
}
