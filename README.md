# Refind *(Working Title)*

> **Local-first memory search for Android screenshots, PDFs, receipts, and downloads.**

People accumulate hundreds of screenshots, bills, receipts, forms, and PDFs every month—often remembering *what was inside* a file (`"electricity bill screenshot"`, `"warranty PDF"`, `"registration number"`) without remembering its filename, folder, or date.

Refind watches only user-selected folders and files explicitly shared into its private vault, extracts text strictly on-device, builds a local SQLite full-text search index, and answers text or voice queries without ever sending a byte over the network.

---

## Privacy Guarantees

- **Zero Network Permissions:** `android.permission.INTERNET` and `ACCESS_NETWORK_STATE` are stripped from the merged app manifest (`tools:node="remove"`).
- **Cloud Backup Disabled:** `allowBackup="false"` and backup extraction rules exclude SQLite databases and internal storage from cloud sync.
- **Scoped Folder & Share Vault Access:** Uses Android Storage Access Framework (`OpenDocumentTree`) plus an app-private `shared_vault/` store exposed only via `FileProvider` for external opening.

---

## Architecture & Tech Stack

| Layer | Technology |
| :--- | :--- |
| **UI & Media** | Kotlin + Jetpack Compose (Material 3), pinch/double-tap zoomable image preview, scrollable `PdfRenderer` page preview |
| **Local Index** | SQLite FTS5 (`unicode61` tokenizer, automatic FTS4 fallback on legacy OEMs) |
| **Image OCR** | Google ML Kit Text Recognition (`Latin` + `Devanagari` offline scripts) |
| **PDF Extraction** | `PdfBox-Android` for digital PDFs + `PdfRenderer` + ML Kit OCR fallback for scanned PDFs |
| **Share Ingestion** | `ACTION_SEND` / `ACTION_SEND_MULTIPLE` receiver storing shared images & PDFs in `SharedVaultStore` |
| **Background Sync** | Toggleable `WorkManager` (`VaultSyncJob`, 6-hour periodic schedule) + incremental `(modifiedAt, sizeBytes)` skip tracking |
| **Voice Queries** | Android `RecognizerIntent` (`EXTRA_PREFER_OFFLINE = true`) with on-device engine support |
| **Semantic & Smart Cues** | Pure-Kotlin `ConceptSemanticEngine` (character-trigram cosine + life-admin concept clusters), `"Why it matched"` pills (`matchReason`), offline `EntityExtractor`, and `HybridRanker` |

---

## Project Structure

```text
Refind/
├── .github/workflows/ci.yml              # GitHub Actions unit tests + Debug & Release APKs
├── app/src/main/
│   ├── AndroidManifest.xml               # Zero-network manifest, Share filters & FileProvider
│   ├── res/
│   │   ├── drawable/                     # Adaptive icon background & vector foreground
│   │   ├── mipmap-*/                     # Adaptive launcher icon & legacy PNG fallbacks
│   │   ├── values/strings.xml            # Centralized display name (easy to rebrand)
│   │   └── xml/file_paths.xml            # FileProvider paths for shared_vault/
│   └── java/com/refind/app/
│       ├── MainActivity.kt               # Compose host, Share intent receiver & FileProvider open
│       ├── model/Models.kt               # Document, Folder, Group & SearchMatch (matchReason)
│       ├── data/
│       │   ├── IndexDatabaseHelper.kt    # Local SQLite + FTS5/FTS4 engine
│       │   ├── SharedVaultStore.kt       # Private app storage importer for shared files
│       │   └── RefindCoordinator.kt      # Folder & vault indexing, search & auto-grouping
│       ├── indexer/
│       │   ├── FolderScanner.kt          # Incremental SAF tree traversal & pruning
│       │   └── VaultSyncJob.kt           # WorkManager background indexer
│       ├── ocr/
│       │   ├── ImageOcrExtractor.kt      # Downsampled ML Kit Latin + Devanagari image OCR
│       │   └── PdfTextExtractor.kt       # PdfBox digital read + PdfRenderer OCR fallback
│       ├── search/
│       │   ├── EntityExtractor.kt        # Amounts, IDs, categories & group keys
│       │   ├── ConceptSemanticEngine.kt  # Trigram cosine & domain concept clusters
│       │   ├── QueryProcessor.kt         # Conversational filler removal & synonyms
│       │   └── HybridRanker.kt           # Multi-field scoring, conceptual boost & match reasons
│       ├── voice/
│       │   └── AudioQueryLauncher.kt     # Offline-preferred speech input helper
│       └── ui/
│           ├── RefindViewModel.kt        # Search state, auto-sync pref & Share ingestion
│           ├── RefindAppScreen.kt        # Search UI, match pills, filters & folder sheets
│           ├── MediaPreviewers.kt        # Zoomable image viewer & scrollable PDF page viewer
│           └── theme/Theme.kt            # Obsidian dark / clean light Material 3 theme
└── app/src/test/java/com/refind/app/search/
    └── RefindSearchTests.kt              # Pure-JVM JUnit tests for entities, concepts & ranking
```

---

## Building & Testing

```sh
./gradlew testDebugUnitTest testReleaseUnitTest
./gradlew assembleDebug assembleRelease
```

> **Note on App Name:** Display strings live centrally in `app/src/main/res/values/strings.xml`, so renaming the app later takes a single-line update.
