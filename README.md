# Refind *(Beta · In Development)*

[![Status](https://img.shields.io/badge/Status-v0.5.0--beta_(In_Development)-f59e0b?style=flat-square)](https://github.com/Amlan-Sarkar/Refind/releases/tag/beta-latest)
[![Platform](https://img.shields.io/badge/Android-7.0%2B_(API_24)-38bdf8?style=flat-square)](https://github.com/Amlan-Sarkar/Refind/releases/tag/beta-latest)
[![License: MIT](https://img.shields.io/badge/License-MIT-8b5cf6.svg?style=flat-square)](LICENSE)
[![Network](https://img.shields.io/badge/Network_Permissions-Zero-10b981.svg?style=flat-square)](#privacy--security-guarantees)

> **Local-first memory search for Android screenshots, PDFs, receipts, and downloads.**  
> **Beta / In Development:** Features are evolving rapidly. Grab the latest directly installable APK (`Refind-beta-android.apk`) from [**GitHub Releases →**](https://github.com/Amlan-Sarkar/Refind/releases/tag/beta-latest).

People accumulate hundreds of screenshots, bills, receipts, forms, and PDFs every month—often remembering *what was inside* a file (`"electricity bill screenshot"`, `"warranty PDF"`, `"registration number"`) without remembering its filename, folder, or date.

Refind watches only user-selected folders and files explicitly shared into its private vault, extracts text strictly on-device, builds a local SQLite full-text search index, and answers text or voice queries without ever sending a byte over the network.

---

## Privacy & Security Guarantees

- **Zero Network Permissions:** `android.permission.INTERNET` and `ACCESS_NETWORK_STATE` are stripped from the merged app manifest (`tools:node="remove"`).
- **Cloud Backup Disabled:** `allowBackup="false"` and backup extraction rules exclude SQLite databases and internal storage from cloud sync.
- **Scoped Folder & Share Vault Access:** Uses Android Storage Access Framework (`OpenDocumentTree`) plus an app-private `shared_vault/` store exposed only via `FileProvider` for external viewing or sharing.
- **Optional Biometric / Device Lock:** Users can gate Refind behind `BiometricPrompt` (fingerprint, face, or device PIN/pattern) from the Privacy & Folders sheet.

---

## Architecture & Tech Stack

| Layer | Technology |
| :--- | :--- |
| **UI & Media** | Kotlin + Jetpack Compose (Material 3), pinch/double-tap zoomable image preview, scrollable `PdfRenderer` page preview |
| **Vault Lock** | AndroidX `BiometricPrompt` (`BIOMETRIC_WEAK` / `DEVICE_CREDENTIAL`) via [VaultLockOverlay.kt](app/src/main/java/com/refind/app/ui/VaultLockOverlay.kt) |
| **Local Index** | SQLite FTS5 v4 (`unicode61` tokenizer, automatic FTS4 fallback), non-destructive migrations preserving pins, notes, locations & visual upgrades |
| **Refind Spots (Physical Items)** | 1-tap `Snap Spot` camera capture ([SpotCaptureSheet.kt](app/src/main/java/com/refind/app/ui/SpotCaptureSheet.kt)), room/storage quick presets, `📍` location pills, editable `"Move / Update Spot"`, and `Spots` filter/grouping |
| **Organization & Notes** | Star/Pin important docs, attach searchable local memory notes (`userNote`), filter by `Pinned`, `Spots` & `Photos`, sort by `Relevance` or `Newest`, recent search history |
| **On-Device OCR & Vision** | Google ML Kit Text Recognition (`Latin` + `Devanagari`) + offline ML Kit `ImageLabeling` & `FaceDetection` ([VisualTagger.kt](app/src/main/java/com/refind/app/ocr/VisualTagger.kt)) so searches like `portrait`, `human`, `guy`, `face`, or `pet` match unlabelled photos |
| **PDF Extraction** | `PdfBox-Android` for digital PDFs + `PdfRenderer` + ML Kit OCR fallback for scanned PDFs |
| **Share In & Out** | `ACTION_SEND` / `ACTION_SEND_MULTIPLE` receiver into `SharedVaultStore` + `FileProvider` Share-out action |
| **Encrypted Backup** | Offline `PBKDF2WithHmacSHA256` + `AES-256-GCM` `.rfbk` export/restore ([VaultBackupManager.kt](app/src/main/java/com/refind/app/data/VaultBackupManager.kt)) preserving pins, notes, and Shared Vault files |
| **Background Sync** | Toggleable `WorkManager` (`VaultSyncJob`, 6-hour periodic schedule) + incremental `(modifiedAt, sizeBytes)` skip tracking |
| **Voice Queries** | Android `RecognizerIntent` (`EXTRA_PREFER_OFFLINE = true`) with on-device engine support |
| **Semantic & Smart Cues** | Pure-Kotlin `ConceptSemanticEngine` (character-trigram cosine + life-admin concept clusters), `"Why it matched"` pills (`matchReason`), offline `EntityExtractor`, and `HybridRanker` |

---

## Project Structure

```text
Refind/
├── .github/workflows/ci.yml              # GitHub Actions unit tests + Debug & Release APKs
├── app/src/main/
│   ├── AndroidManifest.xml               # Zero-network manifest, Share filters, Biometric & FileProvider
│   ├── res/
│   │   ├── drawable/                     # Adaptive icon background & vector foreground
│   │   ├── mipmap-*/                     # Adaptive launcher icon & legacy PNG fallbacks
│   │   ├── values/strings.xml            # Centralized display name (easy to rebrand)
│   │   └── xml/file_paths.xml            # FileProvider paths for shared_vault/
│   └── java/com/refind/app/
│       ├── MainActivity.kt               # FragmentActivity host, BiometricPrompt, Share in/out
│       ├── model/Models.kt               # Document (isPinned, userNote, locationSpot), SortMode, Group & SearchMatch
│       ├── data/
│       │   ├── IndexDatabaseHelper.kt    # Local SQLite + FTS5/FTS4 engine (v4 non-destructive schema)
│       │   ├── SharedVaultStore.kt       # Private app storage importer for shared files
│       │   ├── VaultBackupManager.kt     # AES-256-GCM + PBKDF2 offline vault export/import
│       │   └── RefindCoordinator.kt      # Folder & vault indexing, pins/notes, backups & search
│       ├── indexer/
│       │   ├── FolderScanner.kt          # Incremental SAF tree traversal & pruning
│       │   └── VaultSyncJob.kt           # WorkManager background indexer
│       ├── ocr/
│       │   ├── ImageOcrExtractor.kt      # Single-decode ML Kit Latin + Devanagari OCR + visual hooks
│       │   ├── VisualTagger.kt           # Bundled ML Kit ImageLabeling & FaceDetection tagger
│       │   └── PdfTextExtractor.kt       # PdfBox digital read + PdfRenderer OCR fallback
│       ├── search/
│       │   ├── EntityExtractor.kt        # Amounts, IDs, categories & group keys
│       │   ├── ConceptSemanticEngine.kt  # Trigram cosine & domain concept clusters
│       │   ├── QueryProcessor.kt         # Conversational filler removal & synonyms
│       │   └── HybridRanker.kt           # Multi-field scoring (notes/cues/filename), pins & sort modes
│       ├── voice/
│       │   └── AudioQueryLauncher.kt     # Offline-preferred speech input helper
│       └── ui/
│           ├── RefindViewModel.kt        # Search state, Spot capture, vault lock, pins & notes
│           ├── RefindAppScreen.kt        # Search UI, Snap Spot FAB, location pills & privacy sheet
│           ├── SpotCaptureSheet.kt       # Camera/gallery physical item spot & room tagger
│           ├── MediaPreviewers.kt        # Zoomable image viewer & scrollable PDF page viewer
│           ├── VaultLockOverlay.kt       # Biometric / device credential lock screen
│           └── theme/Theme.kt            # Obsidian dark / clean light Material 3 theme
└── app/src/test/java/com/refind/app/search/
    └── RefindSearchTests.kt              # Pure-JVM JUnit tests for entities, notes, pins & ranking
```

---

## Building & Testing

```sh
./gradlew testDebugUnitTest testReleaseUnitTest
./gradlew assembleDebug assembleRelease
```

> **Note on App Name:** Display strings live centrally in `app/src/main/res/values/strings.xml`, so renaming the app later takes a single-line update.
