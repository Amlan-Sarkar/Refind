# Refind *(Working Title)*

> **Local-first memory search for Android screenshots, PDFs, receipts, and downloads.**

People accumulate hundreds of screenshots, bills, receipts, forms, and PDFs every month—often remembering *what was inside* a file (`"electricity bill screenshot"`, `"warranty PDF"`, `"registration number"`) without remembering its filename, folder, or date.

Refind watches only user-selected folders, extracts text strictly on-device, builds a local SQLite full-text search index, and answers text or voice queries without ever sending a byte over the network.

---

## Privacy Guarantees

- **Zero Network Permissions:** `android.permission.INTERNET` and `ACCESS_NETWORK_STATE` are stripped from the merged app manifest (`tools:node="remove"`).
- **Cloud Backup Disabled:** `allowBackup="false"` and backup extraction rules exclude SQLite databases and internal storage from cloud sync.
- **Scoped Folder Access:** Uses Android Storage Access Framework (`OpenDocumentTree`) so only folders you explicitly select are scanned.

---

## Architecture & Tech Stack

| Layer | Technology |
| :--- | :--- |
| **UI** | Kotlin + Jetpack Compose (Material 3), Coil thumbnails |
| **Local Index** | SQLite FTS5 (`unicode61` tokenizer, automatic FTS4 fallback on legacy OEMs) |
| **Image OCR** | Google ML Kit Text Recognition (bundled offline Latin recognizer) |
| **PDF Extraction** | `PdfBox-Android` for digital PDFs + `PdfRenderer` + ML Kit OCR fallback for scanned PDFs |
| **Background Sync** | `WorkManager` (`VaultSyncJob`) + incremental `(modifiedAt, sizeBytes)` skip tracking |
| **Voice Queries** | Android `RecognizerIntent` (`EXTRA_PREFER_OFFLINE = true`) with on-device engine support |
| **Smart Cues** | Offline `EntityExtractor` (`₹/$` totals, dates, registration/order IDs, smart groups) + `HybridRanker` (phrase, field weights, synonyms, bounded typo tolerance) |

---

## Project Structure

```text
Refind/
├── .github/workflows/ci.yml              # GitHub Actions unit test + debug APK build
├── app/src/main/
│   ├── AndroidManifest.xml               # Zero-network manifest & backup opt-out
│   ├── res/values/strings.xml            # Centralized display name (easy to rebrand)
│   └── java/com/refind/app/
│       ├── MainActivity.kt               # Compose host + external file viewer intent
│       ├── model/Models.kt               # Document, Folder, Group & SearchMatch models
│       ├── data/
│       │   ├── IndexDatabaseHelper.kt    # Local SQLite + FTS5/FTS4 engine
│       │   └── RefindCoordinator.kt      # Folder registration, search & auto-grouping
│       ├── indexer/
│       │   ├── FolderScanner.kt          # Incremental SAF tree traversal & pruning
│       │   └── VaultSyncJob.kt           # WorkManager background indexer
│       ├── ocr/
│       │   ├── ImageOcrExtractor.kt      # Downsampled ML Kit image/screenshot OCR
│       │   └── PdfTextExtractor.kt       # PdfBox digital read + PdfRenderer OCR fallback
│       ├── search/
│       │   ├── EntityExtractor.kt        # Amounts, IDs, categories & group keys
│       │   ├── QueryProcessor.kt         # Conversational filler removal & synonyms
│       │   └── HybridRanker.kt           # Multi-field scoring, typo distance & snippets
│       ├── voice/
│       │   └── AudioQueryLauncher.kt     # Offline-preferred speech input helper
│       └── ui/
│           ├── RefindViewModel.kt        # Search state, folder sync & WorkManager observer
│           ├── RefindAppScreen.kt        # Search UI, filters, preview & folder sheets
│           └── theme/Theme.kt            # Obsidian dark / clean light Material 3 theme
└── app/src/test/java/com/refind/app/search/
    └── RefindSearchTests.kt              # Pure-JVM JUnit tests for entities, queries & ranking
```

---

## Building & Testing

```sh
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

> **Note on App Name:** Display strings live centrally in `app/src/main/res/values/strings.xml`, so renaming the app later takes a single-line update.
