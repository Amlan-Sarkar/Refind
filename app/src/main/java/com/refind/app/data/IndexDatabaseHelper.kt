package com.refind.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import com.refind.app.model.FileKind
import com.refind.app.model.IndexedDocument
import com.refind.app.model.WatchedFolder

/**
 * Local-only SQLite + FTS5 (with automatic FTS4 fallback) storage engine.
 * Keeps every file path, OCR text, and extracted cue strictly on-device.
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
                category_hint TEXT NOT NULL DEFAULT 'Documents',
                group_key TEXT NOT NULL DEFAULT '',
                ocr_status TEXT NOT NULL DEFAULT 'OK'
            )
            """.trimIndent()
        )

        db.execSQL("CREATE INDEX IF NOT EXISTS idx_docs_tree ON documents(tree_uri)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_docs_modified ON documents(modified_at DESC)")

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
        db.execSQL("DROP TABLE IF EXISTS documents_fts")
        db.execSQL("DROP TABLE IF EXISTS documents")
        db.execSQL("DROP TABLE IF EXISTS watched_folders")
        onCreate(db)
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

    fun getExistingSignaturesForFolder(treeUri: String): Map<String, Pair<Long, Long>> {
        val db = readableDatabase
        val map = HashMap<String, Pair<Long, Long>>()
        db.rawQuery(
            "SELECT doc_uri, modified_at, size_bytes FROM documents WHERE tree_uri = ?",
            arrayOf(treeUri)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                map[cursor.getString(0)] = cursor.getLong(1) to cursor.getLong(2)
            }
        }
        return map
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
            val entitiesJoined = doc.entities.joinToString(" | ")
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
                put("category_hint", doc.categoryHint)
                put("group_key", doc.groupKey)
                put("ocr_status", doc.ocrStatus)
            }

            val existingId = findDocId(db, doc.docUri)
            val rowId: Long = if (existingId != null) {
                db.update("documents", values, "id = ?", arrayOf(existingId.toString()))
                if (ftsEnabled) {
                    db.delete("documents_fts", "doc_id = ?", arrayOf(existingId.toString()))
                }
                existingId
            } else {
                db.insertOrThrow("documents", null, values)
            }

            if (ftsEnabled) {
                val ftsValues = ContentValues().apply {
                    put("doc_id", rowId)
                    put("file_name", doc.fileName)
                    put("category_hint", doc.categoryHint)
                    put("entities_joined", entitiesJoined)
                    put("extracted_text", doc.extractedText)
                }
                db.insert("documents_fts", null, ftsValues)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun findDocId(db: SQLiteDatabase, docUri: String): Long? {
        db.rawQuery("SELECT id FROM documents WHERE doc_uri = ? LIMIT 1", arrayOf(docUri)).use { c ->
            return if (c.moveToFirst()) c.getLong(0) else null
        }
    }

    fun getDocumentCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM documents", null).use { c ->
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
                   category_hint, group_key, ocr_status
            FROM documents
            ORDER BY modified_at DESC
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
                       d.category_hint, d.group_key, d.ocr_status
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

        // Also include recent documents not yet in FTS slice so fuzzy typo tolerance works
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
            categoryHint = cursor.getString(12) ?: "Documents",
            groupKey = cursor.getString(13) ?: "",
            ocrStatus = cursor.getString(14) ?: "OK"
        )
    }

    companion object {
        const val DATABASE_NAME = "refind_local_index.db"
        const val DATABASE_VERSION = 1
    }
}
