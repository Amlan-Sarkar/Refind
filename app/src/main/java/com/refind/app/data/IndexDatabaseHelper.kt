package com.refind.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import com.refind.app.model.FileKind
import com.refind.app.model.IndexedDocument
import com.refind.app.model.WatchedFolder

data class IndexedFileSignature(
    val modifiedAt: Long,
    val sizeBytes: Long,
    val visualScanned: Boolean
)

/**
 * Local-only SQLite + FTS5 (with automatic FTS4 fallback) storage engine.
 * Keeps every file path, OCR text, visual tags, user notes, pins, and extracted cues strictly on-device.
 */
class IndexDatabaseHelper(context: Context) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    @Volatile
    private var ftsEnabled: Boolean = true

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS watched_folders (
                tree_uri TEXT PRIMARY KEY,
                display_name TEXT NOT NULL,
                added_at INTEGER NOT NULL,
                last_scanned_at INTEGER NOT NULL DEFAULT 0,
                file_count INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS documents (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                doc_uri TEXT NOT NULL UNIQUE,
                tree_uri TEXT NOT NULL,
                file_name TEXT NOT NULL,
                mime_type TEXT NOT NULL,
                file_kind TEXT NOT NULL,
                size_bytes INTEGER NOT NULL,
                modified_at INTEGER NOT NULL,
                indexed_at INTEGER NOT NULL,
                page_count INTEGER NOT NULL DEFAULT 1,
                extracted_text TEXT NOT NULL DEFAULT '',
                entities_joined TEXT NOT NULL DEFAULT '',
                visual_tags TEXT NOT NULL DEFAULT '',
                category_hint TEXT NOT NULL DEFAULT 'Documents',
                group_key TEXT NOT NULL DEFAULT '',
                ocr_status TEXT NOT NULL DEFAULT 'OK',
                is_pinned INTEGER NOT NULL DEFAULT 0,
                user_note TEXT NOT NULL DEFAULT '',
                location_spot TEXT NOT NULL DEFAULT '',
                visual_scanned INTEGER NOT NULL DEFAULT 1
            )
            """.trimIndent()
        )

        db.execSQL("CREATE INDEX IF NOT EXISTS idx_docs_tree ON documents(tree_uri)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_docs_modified ON documents(modified_at DESC)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_docs_pinned ON documents(is_pinned DESC, modified_at DESC)")

        createFtsTable(db)
    }

    private fun createFtsTable(db: SQLiteDatabase) {
        try {
            db.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS documents_fts USING fts5(
                    doc_id UNINDEXED,
                    file_name,
                    category_hint,
                    entities_joined,
                    visual_tags,
                    user_note,
                    location_spot,
                    extracted_text,
                    tokenize='unicode61'
                )
                """.trimIndent()
            )
            ftsEnabled = true
        } catch (_: SQLiteException) {
            try {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS documents_fts USING fts4(
                        doc_id,
                        file_name,
                        category_hint,
                        entities_joined,
                        visual_tags,
                        user_note,
                        location_spot,
                        extracted_text,
                        tokenize=unicode61
                    )
                    """.trimIndent()
                )
                ftsEnabled = true
            } catch (_: SQLiteException) {
                ftsEnabled = false
            }
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            runCatching { db.execSQL("ALTER TABLE documents ADD COLUMN is_pinned INTEGER NOT NULL DEFAULT 0") }
            runCatching { db.execSQL("ALTER TABLE documents ADD COLUMN user_note TEXT NOT NULL DEFAULT ''") }
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_docs_pinned ON documents(is_pinned DESC, modified_at DESC)")
        }
        if (oldVersion < 3) {
            runCatching { db.execSQL("ALTER TABLE documents ADD COLUMN visual_tags TEXT NOT NULL DEFAULT ''") }
            runCatching { db.execSQL("ALTER TABLE documents ADD COLUMN visual_scanned INTEGER NOT NULL DEFAULT 0") }
        }
        if (oldVersion < 4) {
            runCatching { db.execSQL("ALTER TABLE documents ADD COLUMN location_spot TEXT NOT NULL DEFAULT ''") }
        }
        db.execSQL("DROP TABLE IF EXISTS documents_fts")
        createFtsTable(db)
        if (ftsEnabled) {
            db.execSQL(
                """
                INSERT INTO documents_fts(doc_id, file_name, category_hint, entities_joined, visual_tags, user_note, location_spot, extracted_text)
                SELECT id, file_name, category_hint, entities_joined, visual_tags, user_note, location_spot, extracted_text FROM documents
                """.trimIndent()
            )
        }
    }

    fun upsertFolder(folder: WatchedFolder) {
        val db = writableDatabase
        val values = ContentValues().apply {
            put("tree_uri", folder.treeUri)
            put("display_name", folder.displayName)
            put("added_at", folder.addedAt)
            put("last_scanned_at", folder.lastScannedAt)
            put("file_count", folder.fileCount)
        }
        db.insertWithOnConflict("watched_folders", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun updateFolderStats(treeUri: String, lastScannedAt: Long, fileCount: Int) {
        val db = writableDatabase
        val values = ContentValues().apply {
            put("last_scanned_at", lastScannedAt)
            put("file_count", fileCount)
        }
        db.update("watched_folders", values, "tree_uri = ?", arrayOf(treeUri))
    }

    fun getWatchedFolders(): List<WatchedFolder> {
        val db = readableDatabase
        val folders = ArrayList<WatchedFolder>()
        db.rawQuery(
            "SELECT tree_uri, display_name, added_at, last_scanned_at, file_count FROM watched_folders ORDER BY added_at DESC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                folders += WatchedFolder(
                    treeUri = cursor.getString(0),
                    displayName = cursor.getString(1),
                    addedAt = cursor.getLong(2),
                    lastScannedAt = cursor.getLong(3),
                    fileCount = cursor.getInt(4)
                )
            }
        }
        return folders
    }

    fun removeFolder(treeUri: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (ftsEnabled) {
                db.execSQL(
                    "DELETE FROM documents_fts WHERE doc_id IN (SELECT id FROM documents WHERE tree_uri = ?)",
                    arrayOf(treeUri)
                )
            }
            db.delete("documents", "tree_uri = ?", arrayOf(treeUri))
            db.delete("watched_folders", "tree_uri = ?", arrayOf(treeUri))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getExistingSignaturesForFolder(treeUri: String): Map<String, IndexedFileSignature> {
        val db = readableDatabase
        val map = HashMap<String, IndexedFileSignature>()
        db.rawQuery(
            "SELECT doc_uri, modified_at, size_bytes, visual_scanned FROM documents WHERE tree_uri = ?",
            arrayOf(treeUri)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                map[cursor.getString(0)] = IndexedFileSignature(
                    modifiedAt = cursor.getLong(1),
                    sizeBytes = cursor.getLong(2),
                    visualScanned = cursor.getInt(3) == 1
                )
            }
        }
        return map
    }

    fun hasPendingVisualUpgrade(): Boolean {
        readableDatabase.rawQuery(
            "SELECT 1 FROM documents WHERE file_kind != 'PDF' AND visual_scanned = 0 LIMIT 1",
            null
        ).use { cursor ->
            return cursor.moveToFirst()
        }
    }

    fun pruneDeletedFromFolder(treeUri: String, activeDocUris: Set<String>) {
        val db = writableDatabase
        val existingIds = ArrayList<Pair<Long, String>>()
        db.rawQuery(
            "SELECT id, doc_uri FROM documents WHERE tree_uri = ?",
            arrayOf(treeUri)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                existingIds += cursor.getLong(0) to cursor.getString(1)
            }
        }
        val toDelete = existingIds.filter { (_, uri) -> uri !in activeDocUris }
        if (toDelete.isEmpty()) return

        db.beginTransaction()
        try {
            for ((docId, _) in toDelete) {
                if (ftsEnabled) {
                    db.delete("documents_fts", "doc_id = ?", arrayOf(docId.toString()))
                }
                db.delete("documents", "id = ?", arrayOf(docId.toString()))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun upsertDocument(doc: IndexedDocument) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existingMeta = findDocMeta(db, doc.docUri)
            val resolvedPinned = doc.isPinned || (existingMeta?.second == true)
            val resolvedNote = doc.userNote.ifBlank { existingMeta?.third.orEmpty() }
            val entitiesJoined = doc.entities.joinToString(" | ")
            val visualTagsJoined = doc.visualTags.joinToString(" | ")

            val values = ContentValues().apply {
                put("doc_uri", doc.docUri)
                put("tree_uri", doc.treeUri)
                put("file_name", doc.fileName)
                put("mime_type", doc.mimeType)
                put("file_kind", doc.fileKind.name)
                put("size_bytes", doc.sizeBytes)
                put("modified_at", doc.modifiedAt)
                put("indexed_at", doc.indexedAt)
                put("page_count", doc.pageCount)
                put("extracted_text", doc.extractedText)
                put("entities_joined", entitiesJoined)
                put("visual_tags", visualTagsJoined)
                put("category_hint", doc.categoryHint)
                put("group_key", doc.groupKey)
                put("ocr_status", doc.ocrStatus)
                put("is_pinned", if (resolvedPinned) 1 else 0)
                put("user_note", resolvedNote)
                put("location_spot", doc.locationSpot.ifBlank { existingMeta?.fourth.orEmpty() })
                put("visual_scanned", 1)
            }

            val rowId: Long = if (existingMeta != null) {
                db.update("documents", values, "id = ?", arrayOf(existingMeta.first.toString()))
                if (ftsEnabled) {
                    db.delete("documents_fts", "doc_id = ?", arrayOf(existingMeta.first.toString()))
                }
                existingMeta.first
            } else {
                db.insertOrThrow("documents", null, values)
            }

            if (ftsEnabled) {
                val ftsValues = ContentValues().apply {
                    put("doc_id", rowId)
                    put("file_name", doc.fileName)
                    put("category_hint", doc.categoryHint)
                    put("entities_joined", entitiesJoined)
                    put("visual_tags", visualTagsJoined)
                    put("user_note", resolvedNote)
                    put("location_spot", doc.locationSpot.ifBlank { existingMeta?.fourth.orEmpty() })
                    put("extracted_text", doc.extractedText)
                }
                db.insert("documents_fts", null, ftsValues)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun updatePin(docId: Long, pinned: Boolean) {
        val db = writableDatabase
        val values = ContentValues().apply {
            put("is_pinned", if (pinned) 1 else 0)
        }
        db.update("documents", values, "id = ?", arrayOf(docId.toString()))
    }

    fun updateUserNote(docId: Long, note: String) {
        val cleanNote = note.trim().take(280)
        val db = writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("user_note", cleanNote)
            }
            db.update("documents", values, "id = ?", arrayOf(docId.toString()))

            if (ftsEnabled) {
                db.delete("documents_fts", "doc_id = ?", arrayOf(docId.toString()))
                db.execSQL(
                    """
                    INSERT INTO documents_fts(doc_id, file_name, category_hint, entities_joined, visual_tags, user_note, location_spot, extracted_text)
                    SELECT id, file_name, category_hint, entities_joined, visual_tags, user_note, location_spot, extracted_text
                    FROM documents WHERE id = ?
                    """.trimIndent(),
                    arrayOf(docId.toString())
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun updateLocationSpot(docId: Long, spot: String) {
        val cleanSpot = spot.trim().take(120)
        val now = System.currentTimeMillis()
        val groupKey = if (cleanSpot.isNotEmpty()) {
            "spot:${cleanSpot.lowercase(java.util.Locale.ROOT)}"
        } else {
            ""
        }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("location_spot", cleanSpot)
                put("modified_at", now)
                if (groupKey.isNotEmpty()) {
                    put("group_key", groupKey)
                }
            }
            db.update("documents", values, "id = ?", arrayOf(docId.toString()))

            if (ftsEnabled) {
                db.delete("documents_fts", "doc_id = ?", arrayOf(docId.toString()))
                db.execSQL(
                    """
                    INSERT INTO documents_fts(doc_id, file_name, category_hint, entities_joined, visual_tags, user_note, location_spot, extracted_text)
                    SELECT id, file_name, category_hint, entities_joined, visual_tags, user_note, location_spot, extracted_text
                    FROM documents WHERE id = ?
                    """.trimIndent(),
                    arrayOf(docId.toString())
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getDistinctSpots(limit: Int = 8): List<String> {
        val out = ArrayList<String>()
        readableDatabase.rawQuery(
            "SELECT DISTINCT location_spot FROM documents WHERE location_spot != '' ORDER BY modified_at DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val spot = c.getString(0)?.trim().orEmpty()
                if (spot.isNotEmpty()) out += spot
            }
        }
        return out
    }

    fun deleteDocument(docId: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (ftsEnabled) {
                db.delete("documents_fts", "doc_id = ?", arrayOf(docId.toString()))
            }
            db.delete("documents", "id = ?", arrayOf(docId.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private data class ExistingDocMeta(
        val id: Long,
        val isPinned: Boolean,
        val userNote: String,
        val locationSpot: String
    )

    private fun findDocMeta(db: SQLiteDatabase, docUri: String): ExistingDocMeta? {
        db.rawQuery(
            "SELECT id, is_pinned, user_note, location_spot FROM documents WHERE doc_uri = ? LIMIT 1",
            arrayOf(docUri)
        ).use { c ->
            return if (c.moveToFirst()) {
                ExistingDocMeta(c.getLong(0), c.getInt(1) == 1, c.getString(2) ?: "", c.getString(3) ?: "")
            } else {
                null
            }
        }
    }

    fun getDocumentCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM documents", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun getSharedVaultCount(): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM documents WHERE tree_uri = ?",
            arrayOf(SharedVaultStore.VAULT_TREE_ID)
        ).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun getRecentDocuments(limit: Int = 250): List<IndexedDocument> {
        val db = readableDatabase
        val out = ArrayList<IndexedDocument>()
        db.rawQuery(
            """
            SELECT id, doc_uri, tree_uri, file_name, mime_type, file_kind, size_bytes,
                   modified_at, indexed_at, page_count, extracted_text, entities_joined,
                   visual_tags, category_hint, group_key, ocr_status, is_pinned, user_note, location_spot
            FROM documents
            ORDER BY is_pinned DESC, modified_at DESC
            LIMIT ?
            """.trimIndent(),
            arrayOf(limit.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                out += readDocumentRow(cursor)
            }
        }
        return out
    }

    fun getAllDocumentsForBackup(): List<IndexedDocument> = getRecentDocuments(limit = 10_000)

    fun queryFtsCandidates(ftsQuery: String, limit: Int = 250): List<IndexedDocument> {
        if (ftsQuery.isBlank() || !ftsEnabled) {
            return getRecentDocuments(limit)
        }
        val db = readableDatabase
        val seenIds = HashSet<Long>()
        val out = ArrayList<IndexedDocument>()

        try {
            db.rawQuery(
                """
                SELECT d.id, d.doc_uri, d.tree_uri, d.file_name, d.mime_type, d.file_kind, d.size_bytes,
                       d.modified_at, d.indexed_at, d.page_count, d.extracted_text, d.entities_joined,
                       d.visual_tags, d.category_hint, d.group_key, d.ocr_status, d.is_pinned, d.user_note, d.location_spot
                FROM documents_fts f
                JOIN documents d ON d.id = f.doc_id
                WHERE documents_fts MATCH ?
                LIMIT ?
                """.trimIndent(),
                arrayOf(ftsQuery, limit.toString())
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val doc = readDocumentRow(cursor)
                    if (seenIds.add(doc.id)) out += doc
                }
            }
        } catch (_: SQLiteException) {
            // Fall through to recent pool so typo/fuzzy matcher can still evaluate safely
        }

        if (out.size < 80) {
            for (doc in getRecentDocuments(150)) {
                if (seenIds.add(doc.id)) out += doc
            }
        }
        return out
    }

    fun clearAll() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (ftsEnabled) db.delete("documents_fts", null, null)
            db.delete("documents", null, null)
            db.delete("watched_folders", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun readDocumentRow(cursor: android.database.Cursor): IndexedDocument {
        val entitiesRaw = cursor.getString(11) ?: ""
        val entities = if (entitiesRaw.isBlank()) {
            emptyList()
        } else {
            entitiesRaw.split(" | ").map { it.trim() }.filter { it.isNotEmpty() }
        }
        val visualRaw = cursor.getString(12) ?: ""
        val visualTags = if (visualRaw.isBlank()) {
            emptyList()
        } else {
            visualRaw.split(" | ").map { it.trim() }.filter { it.isNotEmpty() }
        }
        val kind = runCatching { FileKind.valueOf(cursor.getString(5)) }.getOrDefault(FileKind.IMAGE)
        return IndexedDocument(
            id = cursor.getLong(0),
            docUri = cursor.getString(1),
            treeUri = cursor.getString(2),
            fileName = cursor.getString(3),
            mimeType = cursor.getString(4),
            fileKind = kind,
            sizeBytes = cursor.getLong(6),
            modifiedAt = cursor.getLong(7),
            indexedAt = cursor.getLong(8),
            pageCount = cursor.getInt(9),
            extractedText = cursor.getString(10) ?: "",
            entities = entities,
            visualTags = visualTags,
            categoryHint = cursor.getString(13) ?: "Documents",
            groupKey = cursor.getString(14) ?: "",
            ocrStatus = cursor.getString(15) ?: "OK",
            isPinned = cursor.getInt(16) == 1,
            userNote = cursor.getString(17) ?: "",
            locationSpot = cursor.getString(18) ?: ""
        )
    }

    companion object {
        const val DATABASE_NAME = "refind_local_index.db"
        const val DATABASE_VERSION = 4
    }
}
