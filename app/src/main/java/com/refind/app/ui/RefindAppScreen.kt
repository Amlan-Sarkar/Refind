package com.refind.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.refind.app.BuildConfig
import com.refind.app.R
import com.refind.app.model.DocCategory
import com.refind.app.model.DocumentGroup
import com.refind.app.model.FileKind
import com.refind.app.model.IndexedDocument
import com.refind.app.model.SearchMatch
import com.refind.app.model.SortMode
import com.refind.app.voice.AudioQueryLauncher
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val SAMPLE_CUES = listOf(
    "electricity bill",
    "portrait",
    "passport",
    "charger",
    "warranty",
    "address"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RefindAppScreen(
    state: RefindUiState,
    onQueryChange: (String) -> Unit,
    onCommitQuery: (String) -> Unit,
    onClearRecentQueries: () -> Unit,
    onSelectCategory: (DocCategory) -> Unit,
    onToggleSortMode: () -> Unit,
    onToggleGrouped: () -> Unit,
    onAddFolder: (Uri) -> Unit,
    onRemoveFolder: (String) -> Unit,
    onScanNow: () -> Unit,
    onForceReindex: () -> Unit,
    onClearIndex: () -> Unit,
    onExportBackup: (Uri, String) -> Unit,
    onImportBackup: (Uri, String) -> Unit,
    onToggleAutoSync: (Boolean) -> Unit,
    onToggleVaultLock: (Boolean) -> Unit,
    onUnlockVault: () -> Unit,
    onTogglePin: (IndexedDocument) -> Unit,
    onSaveNote: (IndexedDocument, String) -> Unit,
    onUpdateLocationSpot: (IndexedDocument, String) -> Unit,
    onPrepareSpotCamera: () -> Pair<File, Uri>,
    onSaveSpot: (File?, Uri?, String, String, String) -> Unit,
    onDeleteDoc: (IndexedDocument) -> Unit,
    onOpenPreview: (SearchMatch?) -> Unit,
    onOpenFoldersSheet: (Boolean) -> Unit,
    onDismissStatus: () -> Unit,
    onOpenExternal: (String, String) -> Unit,
    onShareExternal: (String, String, String) -> Unit
) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var pendingBackupUri by remember { mutableStateOf<Uri?>(null) }
    var backupIsExport by remember { mutableStateOf(true) }
    var backupPassphrase by remember { mutableStateOf("") }

    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var spotDraftFile by remember { mutableStateOf<File?>(null) }
    var spotDraftGalleryUri by remember { mutableStateOf<Uri?>(null) }
    var spotPreviewUri by remember { mutableStateOf<Uri?>(null) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) onAddFolder(uri)
    }

    val spotGalleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            spotDraftFile = null
            spotDraftGalleryUri = uri
            spotPreviewUri = uri
        }
    }

    val spotCameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val file = pendingCameraFile
        val uri = pendingCameraUri
        if (success && file != null && file.length() > 0L && uri != null) {
            spotDraftFile = file
            spotDraftGalleryUri = null
            spotPreviewUri = uri
        } else {
            runCatching { file?.delete() }
        }
    }

    val backupExportPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            backupIsExport = true
            backupPassphrase = ""
            pendingBackupUri = uri
        }
    }

    val backupImportPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            backupIsExport = false
            backupPassphrase = ""
            pendingBackupUri = uri
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val spoken = AudioQueryLauncher.extractSpokenQuery(res.resultCode, res.data)
        if (!spoken.isNullOrBlank()) {
            onQueryChange(spoken)
        }
    }

    LaunchedEffect(state.statusNote) {
        val msg = state.statusNote
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            onDismissStatus()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    val (file, contentUri) = onPrepareSpotCamera()
                    pendingCameraFile = file
                    pendingCameraUri = contentUri
                    runCatching { spotCameraLauncher.launch(contentUri) }
                        .onFailure {
                            runCatching { file.delete() }
                            spotGalleryPicker.launch(arrayOf("image/*"))
                        }
                },
                icon = {
                    Icon(Icons.Outlined.PhotoCamera, contentDescription = null)
                },
                text = {
                    Text("Snap Spot")
                },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            )
        },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Surface(
                                color = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.18f),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "BETA",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "${stringResource(R.string.privacy_badge)} · ${state.totalIndexedCount} indexed",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { onOpenFoldersSheet(true) }) {
                        Icon(
                            imageVector = Icons.Outlined.FolderOpen,
                            contentDescription = "Manage watched folders"
                        )
                    }
                    IconButton(
                        onClick = onScanNow,
                        enabled = !state.scanProgress.isRunning && state.watchedFolders.isNotEmpty()
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Scan watched folders"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                placeholder = {
                    Text("Search bills, items kept, portraits, reg nos…")
                },
                leadingIcon = {
                    Icon(Icons.Outlined.Search, contentDescription = null)
                },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (state.query.isNotEmpty()) {
                            IconButton(onClick = { onQueryChange("") }) {
                                Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                            }
                        }
                        if (AudioQueryLauncher.isAnyVoiceInputAvailable(context)) {
                            IconButton(
                                onClick = {
                                    runCatching {
                                        voiceLauncher.launch(AudioQueryLauncher.buildRecognizerIntent())
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Mic,
                                    contentDescription = "Voice search",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            )

            Spacer(modifier = Modifier.height(10.dp))

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 2.dp)
            ) {
                item {
                    FilterChip(
                        selected = state.sortMode == SortMode.NEWEST,
                        onClick = onToggleSortMode,
                        label = { Text("Sort: ${state.sortMode.label}") }
                    )
                }
                item {
                    FilterChip(
                        selected = state.groupedView,
                        onClick = onToggleGrouped,
                        label = { Text("Grouped") }
                    )
                }
                items(DocCategory.entries) { category ->
                    FilterChip(
                        selected = state.selectedCategory == category,
                        onClick = { onSelectCategory(category) },
                        label = { Text(category.label) }
                    )
                }
            }

            if (state.scanProgress.isRunning) {
                Spacer(modifier = Modifier.height(8.dp))
                ScanProgressCard(state.scanProgress)
            }

            Spacer(modifier = Modifier.height(10.dp))

            when {
                state.watchedFolders.isEmpty() && state.totalIndexedCount == 0 -> {
                    OnboardingEmptyCard(
                        onPickFolder = { folderPicker.launch(null) }
                    )
                }

                state.results.isEmpty() -> {
                    EmptyResultsCard(
                        hasQuery = state.query.isNotBlank(),
                        onPickFolder = { folderPicker.launch(null) },
                        onScanNow = onScanNow,
                        onTryCue = onQueryChange
                    )
                }

                state.groupedView -> {
                    GroupedResultsList(
                        groups = state.groups,
                        onPreview = onOpenPreview,
                        onOpenExternal = onOpenExternal
                    )
                }

                else -> {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 88.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        if (state.query.isBlank() && state.recentQueries.isNotEmpty()) {
                            item {
                                RecentQueriesRow(
                                    queries = state.recentQueries,
                                    onPickQuery = {
                                        onQueryChange(it)
                                        onCommitQuery(it)
                                    },
                                    onClear = onClearRecentQueries
                                )
                            }
                        }
                        if (state.query.isBlank()) {
                            item {
                                QuickCueRow(onPickCue = {
                                    onQueryChange(it)
                                    onCommitQuery(it)
                                })
                            }
                        }
                        items(state.results, key = { it.document.id }) { match ->
                            ResultDocumentCard(
                                match = match,
                                onClick = {
                                    onCommitQuery(state.query)
                                    onOpenPreview(match)
                                },
                                onOpenExternal = {
                                    onOpenExternal(match.document.docUri, match.document.mimeType)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    state.previewMatch?.let { match ->
        DocumentPreviewSheet(
            match = match,
            savedSpots = state.savedSpots,
            onDismiss = { onOpenPreview(null) },
            onTogglePin = { onTogglePin(match.document) },
            onSaveNote = { note -> onSaveNote(match.document, note) },
            onUpdateLocationSpot = { spot -> onUpdateLocationSpot(match.document, spot) },
            onDelete = { onDeleteDoc(match.document) },
            onOpenExternal = {
                onOpenExternal(match.document.docUri, match.document.mimeType)
            },
            onShareExternal = {
                onShareExternal(
                    match.document.docUri,
                    match.document.mimeType,
                    match.document.fileName
                )
            }
        )
    }

    if (state.showFoldersSheet) {
        WatchedFoldersSheet(
            state = state,
            onDismiss = { onOpenFoldersSheet(false) },
            onAddFolder = { folderPicker.launch(null) },
            onRemoveFolder = onRemoveFolder,
            onForceReindex = {
                onOpenFoldersSheet(false)
                onForceReindex()
            },
            onExportBackupClick = {
                onOpenFoldersSheet(false)
                backupExportPicker.launch("refind-vault-backup.rfbk")
            },
            onImportBackupClick = {
                onOpenFoldersSheet(false)
                backupImportPicker.launch(arrayOf("*/*"))
            },
            onClearIndex = onClearIndex,
            onToggleAutoSync = onToggleAutoSync,
            onToggleVaultLock = onToggleVaultLock
        )
    }

    pendingBackupUri?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingBackupUri = null },
            title = {
                Text(
                    text = if (backupIsExport) "Encrypt Vault Backup" else "Decrypt & Restore Backup",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (backupIsExport) {
                            "Choose a passphrase (min 4 characters) to encrypt your index metadata, pins, notes, and Shared Vault files locally with AES-256-GCM."
                        } else {
                            "Enter the passphrase used when creating this encrypted Refind backup."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = backupPassphrase,
                        onValueChange = { backupPassphrase = it },
                        label = { Text("Passphrase") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = backupPassphrase.length >= 4,
                    onClick = {
                        val pass = backupPassphrase
                        pendingBackupUri = null
                        backupPassphrase = ""
                        if (backupIsExport) {
                            onExportBackup(uri, pass)
                        } else {
                            onImportBackup(uri, pass)
                        }
                    }
                ) {
                    Text(if (backupIsExport) "Export" else "Restore")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingBackupUri = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    spotPreviewUri?.let { uri ->
        SpotCaptureSheet(
            previewUri = uri,
            savedSpots = state.savedSpots,
            onPickFromGallery = { spotGalleryPicker.launch(arrayOf("image/*")) },
            onDismiss = {
                val unsavedFile = spotDraftFile
                spotPreviewUri = null
                spotDraftFile = null
                spotDraftGalleryUri = null
                runCatching { unsavedFile?.delete() }
            },
            onSave = { itemName, locationSpot, note ->
                val f = spotDraftFile
                val g = spotDraftGalleryUri
                spotPreviewUri = null
                spotDraftFile = null
                spotDraftGalleryUri = null
                onSaveSpot(f, g, itemName, locationSpot, note)
            }
        )
    }

    if (state.vaultLockEnabled && !state.isVaultUnlocked) {
        VaultLockOverlay(onUnlock = onUnlockVault)
    }
}

@Composable
private fun ScanProgressCard(progress: com.refind.app.model.ScanProgress) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Scanning locally (${progress.processed}/${progress.total})",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = progress.currentFile,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            if (progress.total > 0) {
                LinearProgressIndicator(
                    progress = { (progress.processed.toFloat() / progress.total.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecentQueriesRow(
    queries: List<String>,
    onPickQuery: (String) -> Unit,
    onClear: () -> Unit
) {
    Column(modifier = Modifier.padding(bottom = 2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Recent searches",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(
                onClick = onClear,
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                modifier = Modifier.height(24.dp)
            ) {
                Text("Clear", style = MaterialTheme.typography.labelSmall)
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            queries.forEach { q ->
                AssistChip(
                    onClick = { onPickQuery(q) },
                    label = { Text(q, style = MaterialTheme.typography.labelMedium) }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickCueRow(onPickCue: (String) -> Unit) {
    Column(modifier = Modifier.padding(bottom = 4.dp)) {
        Text(
            text = "Try memory cues",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(4.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SAMPLE_CUES.forEach { cue ->
                AssistChip(
                    onClick = { onPickCue(cue) },
                    label = { Text(cue, style = MaterialTheme.typography.labelMedium) }
                )
            }
        }
    }
}

@Composable
private fun OnboardingEmptyCard(onPickFolder: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                text = "Find anything you saved by what you remember",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Choose Screenshots or Documents to index files offline, or tap Snap Spot below to save photos of where physical things (keys, passports, chargers) are kept.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(16.dp))
            Button(onClick = onPickFolder, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.CreateNewFolder, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Select Folder to Index")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyResultsCard(
    hasQuery: Boolean,
    onPickFolder: () -> Unit,
    onScanNow: () -> Unit,
    onTryCue: (String) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                text = if (hasQuery) "No matching files found" else "No files indexed yet",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (hasQuery) {
                    "Try fewer words, switch the filter to All, or tap Scan if new files arrived recently."
                } else {
                    "Tap Scan to read screenshots, photos, and PDFs inside your watched folders."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onScanNow) {
                    Text("Scan Now")
                }
                OutlinedButton(onClick = onPickFolder) {
                    Text("Add Folder")
                }
                if (hasQuery) {
                    TextButton(onClick = { onTryCue("") }) {
                        Text("Clear Query")
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupedResultsList(
    groups: List<DocumentGroup>,
    onPreview: (SearchMatch) -> Unit,
    onOpenExternal: (String, String) -> Unit
) {
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 88.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(groups, key = { it.groupKey }) { group ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = group.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${group.items.size} file(s)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                group.items.forEach { match ->
                    ResultDocumentCard(
                        match = match,
                        onClick = { onPreview(match) },
                        onOpenExternal = {
                            onOpenExternal(match.document.docUri, match.document.mimeType)
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResultDocumentCard(
    match: SearchMatch,
    onClick: () -> Unit,
    onOpenExternal: () -> Unit
) {
    val doc = match.document
    val highlightColor = MaterialTheme.colorScheme.primary

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            DocumentThumbnail(docUri = doc.docUri, fileKind = doc.fileKind)

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (doc.isPinned) {
                        Icon(
                            imageVector = Icons.Filled.PushPin,
                            contentDescription = "Pinned",
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier
                                .size(15.dp)
                                .padding(end = 4.dp)
                        )
                    }
                    Text(
                        text = doc.fileName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onOpenExternal, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = "Open file",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Text(
                    text = "${doc.categoryHint} · ${formatDate(doc.modifiedAt)} · ${formatSize(doc.sizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (doc.locationSpot.isNotBlank() || match.matchReason.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (doc.locationSpot.isNotBlank()) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(999.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.LocationOn,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = doc.locationSpot,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        if (match.matchReason.isNotBlank()) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                                shape = RoundedCornerShape(999.dp)
                            ) {
                                Text(
                                    text = match.matchReason,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = highlightSnippet(match.snippet, match.matchedTerms, highlightColor),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )

                if (doc.entities.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        doc.entities.take(3).forEach { entity ->
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text(
                                    text = entity,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DocumentThumbnail(docUri: String, fileKind: FileKind) {
    if (fileKind == FileKind.PDF) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Icon(
                imageVector = Icons.Outlined.PictureAsPdf,
                contentDescription = "PDF document",
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(30.dp)
            )
        }
    } else {
        AsyncImage(
            model = Uri.parse(docUri),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun DocumentPreviewSheet(
    match: SearchMatch,
    savedSpots: List<String>,
    onDismiss: () -> Unit,
    onTogglePin: () -> Unit,
    onSaveNote: (String) -> Unit,
    onUpdateLocationSpot: (String) -> Unit,
    onDelete: () -> Unit,
    onOpenExternal: () -> Unit,
    onShareExternal: () -> Unit
) {
    val doc = match.document
    val clipboard = LocalClipboardManager.current
    var noteDraft by remember(doc.id, doc.userNote) { mutableStateOf(doc.userNote) }
    var spotDraft by remember(doc.id, doc.locationSpot) { mutableStateOf(doc.locationSpot) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 26.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = doc.fileName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${doc.categoryHint} · ${doc.fileKind.label} · ${formatDate(doc.modifiedAt)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onTogglePin) {
                    Icon(
                        imageVector = if (doc.isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                        contentDescription = if (doc.isPinned) "Unpin document" else "Pin document",
                        tint = if (doc.isPinned) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (doc.fileKind == FileKind.PDF) {
                PdfPagesPreview(
                    docUri = doc.docUri,
                    pageCountHint = doc.pageCount
                )
            } else {
                ZoomableImagePreview(
                    docUri = doc.docUri,
                    contentDescription = doc.fileName
                )
            }
            Spacer(modifier = Modifier.height(12.dp))

            if (doc.fileKind != FileKind.PDF) {
                OutlinedTextField(
                    value = spotDraft,
                    onValueChange = { spotDraft = it.take(120) },
                    label = { Text("Where It's Kept (Physical Spot)") },
                    placeholder = { Text("e.g., Wardrobe top shelf, Desk drawer") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.LocationOn,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                val spotPresets = remember(savedSpots) {
                    (savedSpots + listOf("Wardrobe", "Desk Drawer", "Backpack", "Car"))
                        .distinctBy { it.lowercase() }
                        .take(6)
                }
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    spotPresets.forEach { preset ->
                        FilterChip(
                            selected = spotDraft.equals(preset, ignoreCase = true),
                            onClick = { spotDraft = preset },
                            label = { Text(preset, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
                if (spotDraft.trim() != doc.locationSpot) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Button(
                        onClick = { onUpdateLocationSpot(spotDraft) },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text(if (doc.locationSpot.isBlank()) "Save Spot" else "Move / Update Spot")
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            OutlinedTextField(
                value = noteDraft,
                onValueChange = { noteDraft = it.take(280) },
                label = { Text("Personal Memory Note (searchable locally)") },
                placeholder = { Text("e.g., Dad's router login, Laptop warranty till 2028") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            if (noteDraft.trim() != doc.userNote) {
                Spacer(modifier = Modifier.height(6.dp))
                Button(
                    onClick = { onSaveNote(noteDraft) },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text("Save Note")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (doc.visualTags.isNotEmpty()) {
                Text(
                    text = "Detected Visual Tags",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    doc.visualTags.forEach { tag ->
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = tag,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            if (doc.entities.isNotEmpty()) {
                Text(
                    text = "Detected Cues (tap to copy)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    doc.entities.forEach { entity ->
                        AssistChip(
                            onClick = { clipboard.setText(AnnotatedString(entity)) },
                            label = { Text(entity) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(onClick = onOpenExternal, modifier = Modifier.weight(1f)) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Open")
                }
                OutlinedButton(onClick = onShareExternal, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Share")
                }
                OutlinedButton(
                    onClick = { clipboard.setText(AnnotatedString(doc.extractedText)) },
                    enabled = doc.extractedText.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Copy")
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Extracted Local Text",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = onDelete) {
                    Text(
                        text = "Remove from Index",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = doc.extractedText.ifBlank { "No text found inside this file." },
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WatchedFoldersSheet(
    state: RefindUiState,
    onDismiss: () -> Unit,
    onAddFolder: () -> Unit,
    onRemoveFolder: (String) -> Unit,
    onForceReindex: () -> Unit,
    onExportBackupClick: () -> Unit,
    onImportBackupClick: () -> Unit,
    onClearIndex: () -> Unit,
    onToggleAutoSync: (Boolean) -> Unit,
    onToggleVaultLock: (Boolean) -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 26.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Watched Folders & Privacy",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "v${BuildConfig.VERSION_NAME} · In Dev",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
            Text(
                text = "Indexed text stays in app-private SQLite with zero network permissions and cloud backup disabled.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(12.dp))

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Auto-sync folders every 6h",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Re-index new screenshots and downloads locally in the background",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    androidx.compose.material3.Switch(
                        checked = state.autoSyncEnabled,
                        onCheckedChange = onToggleAutoSync
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Require Device Lock",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Prompt fingerprint, face, or PIN when opening Refind",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    androidx.compose.material3.Switch(
                        checked = state.vaultLockEnabled,
                        onCheckedChange = onToggleVaultLock
                    )
                }
            }

            if (state.sharedVaultCount > 0) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Shared Vault: ${state.sharedVaultCount} file(s) saved offline via Share sheet",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            state.watchedFolders.forEach { folder ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = folder.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "${folder.fileCount} files",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { onRemoveFolder(folder.treeUri) }) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Remove folder"
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(onClick = onAddFolder, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.CreateNewFolder, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Add Folder")
                }
                OutlinedButton(
                    onClick = onForceReindex,
                    enabled = state.watchedFolders.isNotEmpty() && !state.scanProgress.isRunning,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Re-index All")
                }
            }
            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onExportBackupClick,
                    enabled = state.totalIndexedCount > 0,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Export Backup")
                }
                OutlinedButton(
                    onClick = onImportBackupClick,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Restore Backup")
                }
            }

            if (state.totalIndexedCount > 0 || state.watchedFolders.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                TextButton(
                    onClick = onClearIndex,
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(
                        text = "Clear All Index",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

private fun highlightSnippet(
    snippet: String,
    terms: List<String>,
    highlightColor: Color
): AnnotatedString {
    if (terms.isEmpty()) return AnnotatedString(snippet)
    val lower = snippet.lowercase(Locale.ROOT)
    return buildAnnotatedString {
        append(snippet)
        for (term in terms) {
            val needle = term.lowercase(Locale.ROOT)
            if (needle.length < 2) continue
            var index = lower.indexOf(needle)
            while (index >= 0) {
                addStyle(
                    style = SpanStyle(
                        color = highlightColor,
                        fontWeight = FontWeight.Bold
                    ),
                    start = index,
                    end = (index + needle.length).coerceAtMost(snippet.length)
                )
                index = lower.indexOf(needle, index + needle.length)
            }
        }
    }
}

private fun formatDate(millis: Long): String {
    if (millis <= 0L) return "Unknown date"
    return SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(millis))
}

private fun formatSize(bytes: Long): String {
    if (bytes <= 0L) return "0 KB"
    val kb = bytes / 1024.0
    return if (kb < 1024.0) {
        "${kb.toInt().coerceAtLeast(1)} KB"
    } else {
        String.format(Locale.getDefault(), "%.1f MB", kb / 1024.0)
    }
}
