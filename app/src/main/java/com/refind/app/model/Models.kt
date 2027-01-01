package com.refind.app.model

enum class FileKind(val label: String) {
    SCREENSHOT("Screenshot"),
    IMAGE("Image"),
    PDF("PDF"),
    SPOT("Spot")
}

enum class DocCategory(val label: String) {
    ALL("All"),
    PINNED("Pinned"),
    SPOTS("Spots"),
    RECEIPTS_BILLS("Receipts & Bills"),
    IDS_FORMS("IDs & Forms"),
    TICKETS("Tickets & Passes"),
    NOTES_ADDRESSES("Notes & Addresses"),
    PHOTOS("Photos"),
    SCREENSHOTS("Screenshots"),
    PDFS("PDFs")
}

enum class SortMode(val label: String) {
    RELEVANCE("Relevance"),
    NEWEST("Newest")
}

data class WatchedFolder(
    val treeUri: String,
    val displayName: String,
    val addedAt: Long,
    val lastScannedAt: Long,
    val fileCount: Int
)

data class IndexedDocument(
    val id: Long = 0L,
    val docUri: String,
    val treeUri: String,
    val fileName: String,
    val mimeType: String,
    val fileKind: FileKind,
    val sizeBytes: Long,
    val modifiedAt: Long,
    val indexedAt: Long,
    val pageCount: Int = 1,
    val extractedText: String,
    val entities: List<String> = emptyList(),
    val visualTags: List<String> = emptyList(),
    val categoryHint: String = "Documents",
    val groupKey: String = "",
    val ocrStatus: String = "OK",
    val isPinned: Boolean = false,
    val userNote: String = "",
    val locationSpot: String = ""
)

data class SearchMatch(
    val document: IndexedDocument,
    val score: Double,
    val snippet: String,
    val matchedTerms: List<String>,
    val matchReason: String = ""
)

data class DocumentGroup(
    val groupKey: String,
    val title: String,
    val categoryHint: String,
    val items: List<SearchMatch>
)

data class ScanProgress(
    val isRunning: Boolean = false,
    val processed: Int = 0,
    val total: Int = 0,
    val currentFile: String = "",
    val newlyIndexed: Int = 0,
    val skippedUnchanged: Int = 0
)
