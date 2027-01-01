package com.refind.app.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.refind.app.data.RefindCoordinator
import com.refind.app.indexer.VaultSyncJob
import com.refind.app.model.DocCategory
import com.refind.app.model.DocumentGroup
import com.refind.app.model.IndexedDocument
import com.refind.app.model.ScanProgress
import com.refind.app.model.SearchMatch
import com.refind.app.model.SortMode
import com.refind.app.model.WatchedFolder
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

data class RefindUiState(
    val query: String = "",
    val selectedCategory: DocCategory = DocCategory.ALL,
    val sortMode: SortMode = SortMode.RELEVANCE,
    val groupedView: Boolean = false,
    val autoSyncEnabled: Boolean = false,
    val vaultLockEnabled: Boolean = false,
    val isVaultUnlocked: Boolean = true,
    val watchedFolders: List<WatchedFolder> = emptyList(),
    val totalIndexedCount: Int = 0,
    val sharedVaultCount: Int = 0,
    val savedSpots: List<String> = emptyList(),
    val recentQueries: List<String> = emptyList(),
    val scanProgress: ScanProgress = ScanProgress(),
    val results: List<SearchMatch> = emptyList(),
    val groups: List<DocumentGroup> = emptyList(),
    val previewMatch: SearchMatch? = null,
    val showFoldersSheet: Boolean = false,
    val statusNote: String? = null
)

class RefindViewModel(application: Application) : AndroidViewModel(application) {

    private val coordinator = RefindCoordinator(application.applicationContext)
    private val workManager = WorkManager.getInstance(application.applicationContext)
    private val prefs = application.getSharedPreferences("refind_prefs", Context.MODE_PRIVATE)

    private val initialLockEnabled = prefs.getBoolean(PREF_VAULT_LOCK, false)

    private val _uiState = MutableStateFlow(
        RefindUiState(
            autoSyncEnabled = prefs.getBoolean(PREF_AUTO_SYNC, false),
            vaultLockEnabled = initialLockEnabled,
            isVaultUnlocked = !initialLockEnabled,
            recentQueries = loadRecentQueries()
        )
    )
    val uiState: StateFlow<RefindUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null
    private var scanJob: Job? = null
    private var visualUpgradeChecked: Boolean = false

    init {
        viewModelScope.launch {
            refreshOverviewAndSearchInternal()
            if (!visualUpgradeChecked) {
                visualUpgradeChecked = true
                if (_uiState.value.watchedFolders.isNotEmpty() && coordinator.hasPendingVisualUpgrade()) {
                    triggerImmediateScan(forceReindex = false)
                }
            }
        }
        observeBackgroundWork()
    }

    fun onQueryChange(newQuery: String) {
        _uiState.update { it.copy(query = newQuery) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(140)
            runSearch()
            val trimmed = newQuery.trim()
            if (trimmed.length >= 3 && _uiState.value.results.isNotEmpty()) {
                recordRecentQuery(trimmed)
            }
        }
    }

    fun commitSearchQuery(queryText: String) {
        val trimmed = queryText.trim()
        if (trimmed.length >= 2) {
            recordRecentQuery(trimmed)
        }
    }

    fun clearRecentQueries() {
        prefs.edit().remove(PREF_RECENT_QUERIES).apply()
        _uiState.update { it.copy(recentQueries = emptyList()) }
    }

    fun onSelectCategory(category: DocCategory) {
        _uiState.update { it.copy(selectedCategory = category) }
        viewModelScope.launch { runSearch() }
    }

    fun toggleSortMode() {
        val next = if (_uiState.value.sortMode == SortMode.RELEVANCE) {
            SortMode.NEWEST
        } else {
            SortMode.RELEVANCE
        }
        _uiState.update { it.copy(sortMode = next) }
        viewModelScope.launch { runSearch() }
    }

    fun toggleGroupedView() {
        _uiState.update { it.copy(groupedView = !it.groupedView) }
    }

    fun openPreview(match: SearchMatch?) {
        _uiState.update { it.copy(previewMatch = match) }
    }

    fun setFoldersSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(showFoldersSheet = visible) }
    }

    fun clearStatusNote() {
        _uiState.update { it.copy(statusNote = null) }
    }

    fun setVaultLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_VAULT_LOCK, enabled).apply()
        _uiState.update {
            it.copy(
                vaultLockEnabled = enabled,
                isVaultUnlocked = true,
                statusNote = if (enabled) {
                    "App Lock enabled for future launches."
                } else {
                    "App Lock disabled."
                }
            )
        }
    }

    fun unlockVault() {
        _uiState.update { it.copy(isVaultUnlocked = true) }
    }

    fun lockVaultIfEnabled() {
        if (_uiState.value.vaultLockEnabled) {
            _uiState.update { it.copy(isVaultUnlocked = false, previewMatch = null) }
        }
    }

    fun togglePin(doc: IndexedDocument) {
        val target = !doc.isPinned
        viewModelScope.launch {
            coordinator.togglePin(doc.id, target)
            refreshOverviewAndSearch()
            syncPreviewDoc(doc.id) { it.copy(isPinned = target) }
            _uiState.update {
                it.copy(statusNote = if (target) "Pinned to top." else "Removed pin.")
            }
        }
    }

    fun saveUserNote(doc: IndexedDocument, rawNote: String) {
        val clean = rawNote.trim().take(280)
        viewModelScope.launch {
            coordinator.saveUserNote(doc.id, clean)
            refreshOverviewAndSearch()
            syncPreviewDoc(doc.id) { it.copy(userNote = clean) }
            _uiState.update {
                it.copy(
                    statusNote = if (clean.isBlank()) "Memory note cleared." else "Saved local memory note."
                )
            }
        }
    }

    fun updateLocationSpot(doc: IndexedDocument, rawSpot: String) {
        val clean = rawSpot.trim().take(120)
        viewModelScope.launch {
            coordinator.updateLocationSpot(doc.id, clean)
            refreshOverviewAndSearch()
            syncPreviewDoc(doc.id) {
                it.copy(
                    locationSpot = clean,
                    modifiedAt = System.currentTimeMillis(),
                    groupKey = if (clean.isNotEmpty()) "spot:${clean.lowercase(java.util.Locale.ROOT)}" else it.groupKey
                )
            }
            _uiState.update {
                it.copy(
                    statusNote = if (clean.isBlank()) "Location cleared." else "Updated spot to \"$clean\"."
                )
            }
        }
    }

    fun createSpotCameraTarget(): Pair<File, Uri> = coordinator.createSpotCaptureTarget()

    fun saveSpot(
        photoFile: File?,
        sourceUri: Uri?,
        itemName: String,
        locationSpot: String,
        note: String
    ) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    scanProgress = ScanProgress(
                        isRunning = true,
                        processed = 0,
                        total = 1,
                        currentFile = "Tagging spot offline…"
                    )
                )
            }
            val saved = coordinator.saveSpotPhoto(photoFile, sourceUri, itemName, locationSpot, note)
            _uiState.update { it.copy(scanProgress = ScanProgress(isRunning = false)) }
            refreshOverviewAndSearch()
            if (saved != null) {
                _uiState.update {
                    it.copy(statusNote = "Saved \"${saved.fileName}\" at ${saved.locationSpot}.")
                }
            } else {
                _uiState.update {
                    it.copy(statusNote = "Could not save photo for this spot.")
                }
            }
        }
    }

    fun deleteDocument(doc: IndexedDocument) {
        viewModelScope.launch {
            coordinator.removeDocument(doc)
            if (_uiState.value.previewMatch?.document?.id == doc.id) {
                _uiState.update { it.copy(previewMatch = null) }
            }
            refreshOverviewAndSearch()
            _uiState.update { it.copy(statusNote = "Removed ${doc.fileName} from Refind.") }
        }
    }

    fun addFolder(treeUri: Uri) {
        viewModelScope.launch {
            val folder = coordinator.registerFolder(treeUri)
            _uiState.update {
                it.copy(
                    statusNote = "Added ${folder.displayName} — scanning files locally…",
                    showFoldersSheet = false
                )
            }
            refreshOverviewAndSearch()
            triggerImmediateScan()
        }
    }

    fun removeFolder(treeUri: String) {
        viewModelScope.launch {
            coordinator.removeFolder(treeUri)
            refreshOverviewAndSearch()
        }
    }

    fun clearAllIndex() {
        viewModelScope.launch {
            coordinator.clearIndex()
            refreshOverviewAndSearch()
            _uiState.update { it.copy(statusNote = "Local index cleared.") }
        }
    }

    fun exportEncryptedVault(destUri: Uri, passphrase: String) {
        viewModelScope.launch {
            runCatching { coordinator.exportEncryptedBackup(destUri, passphrase) }
                .onSuccess { count ->
                    _uiState.update {
                        it.copy(statusNote = "Exported encrypted backup ($count indexed items).")
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(statusNote = err.localizedMessage ?: "Failed to export encrypted backup.")
                    }
                }
        }
    }

    fun importEncryptedVault(sourceUri: Uri, passphrase: String) {
        viewModelScope.launch {
            runCatching { coordinator.importEncryptedBackup(sourceUri, passphrase) }
                .onSuccess { count ->
                    refreshOverviewAndSearch()
                    _uiState.update {
                        it.copy(statusNote = "Restored $count item(s) from encrypted backup.")
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            statusNote = if (err.javaClass.simpleName.contains("AEAD", ignoreCase = true)) {
                                "Wrong passphrase or corrupted backup file."
                            } else {
                                err.localizedMessage ?: "Failed to restore backup."
                            }
                        )
                    }
                }
        }
    }

    fun setAutoSyncEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_AUTO_SYNC, enabled).apply()
        _uiState.update { it.copy(autoSyncEnabled = enabled) }
        if (enabled) {
            val periodic = PeriodicWorkRequestBuilder<VaultSyncJob>(6, TimeUnit.HOURS).build()
            workManager.enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                periodic
            )
            _uiState.update { it.copy(statusNote = "Background folder sync enabled (every 6h).") }
        } else {
            workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
            _uiState.update { it.copy(statusNote = "Background folder sync paused.") }
        }
    }

    fun ingestSharedUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    scanProgress = ScanProgress(
                        isRunning = true,
                        processed = 0,
                        total = uris.size,
                        currentFile = "Importing shared file…"
                    )
                )
            }
            val added = coordinator.ingestSharedUris(uris)
            _uiState.update { it.copy(scanProgress = ScanProgress(isRunning = false)) }
            refreshOverviewAndSearch()
            if (added.isNotEmpty()) {
                val first = added.first()
                _uiState.update {
                    it.copy(
                        statusNote = "Indexed ${added.size} shared file(s) offline.",
                        previewMatch = it.results.firstOrNull { m -> m.document.docUri == first.docUri }
                            ?: SearchMatch(
                                document = first,
                                score = 10.0,
                                snippet = first.extractedText.take(150),
                                matchedTerms = emptyList(),
                                matchReason = "Shared"
                            )
                    )
                }
            }
        }
    }

    fun triggerImmediateScan(forceReindex: Boolean = false) {
        if (scanJob?.isActive == true) return
        scanJob = viewModelScope.launch {
            val summary = coordinator.scanAll(forceReindex = forceReindex) { progress ->
                _uiState.update { it.copy(scanProgress = progress) }
            }
            refreshOverviewAndSearch()
            val note = when {
                summary.total == 0 -> "No images or PDFs found in selected folders."
                summary.newlyIndexed == 0 -> "Up to date (${summary.skippedUnchanged} files unchanged)."
                else -> "Indexed ${summary.newlyIndexed} file(s) locally (${summary.skippedUnchanged} skipped)."
            }
            _uiState.update { it.copy(scanProgress = summary, statusNote = note) }
        }
    }

    fun scheduleBackgroundSync() {
        val request = OneTimeWorkRequestBuilder<VaultSyncJob>().build()
        workManager.enqueueUniqueWork(
            VaultSyncJob.UNIQUE_NAME,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    private fun observeBackgroundWork() {
        viewModelScope.launch {
            workManager.getWorkInfosForUniqueWorkFlow(VaultSyncJob.UNIQUE_NAME)
                .collect { infos ->
                    val active = infos.firstOrNull() ?: return@collect
                    if (active.state == WorkInfo.State.RUNNING) {
                        val processed = active.progress.getInt(VaultSyncJob.KEY_PROCESSED, 0)
                        val total = active.progress.getInt(VaultSyncJob.KEY_TOTAL, 0)
                        val file = active.progress.getString(VaultSyncJob.KEY_CURRENT_FILE).orEmpty()
                        _uiState.update {
                            it.copy(
                                scanProgress = ScanProgress(
                                    isRunning = true,
                                    processed = processed,
                                    total = total,
                                    currentFile = file
                                )
                            )
                        }
                    } else if (active.state == WorkInfo.State.SUCCEEDED) {
                        refreshOverviewAndSearch()
                    }
                }
        }
    }

    private fun refreshOverviewAndSearch() {
        viewModelScope.launch {
            refreshOverviewAndSearchInternal()
        }
    }

    private suspend fun refreshOverviewAndSearchInternal() {
        val folders = coordinator.listFolders()
        val count = coordinator.totalIndexedCount()
        val vaultCount = coordinator.sharedVaultCount()
        val spots = coordinator.listSavedSpots()
        _uiState.update {
            it.copy(
                watchedFolders = folders,
                totalIndexedCount = count,
                sharedVaultCount = vaultCount,
                savedSpots = spots
            )
        }
        runSearch()
    }

    private suspend fun runSearch() {
        val state = _uiState.value
        val matches = coordinator.search(state.query, state.selectedCategory, state.sortMode)
        val grouped = coordinator.groupResults(matches)
        _uiState.update { it.copy(results = matches, groups = grouped) }
    }

    private fun syncPreviewDoc(docId: Long, transform: (IndexedDocument) -> IndexedDocument) {
        _uiState.update { state ->
            val current = state.previewMatch
            if (current != null && current.document.id == docId) {
                state.copy(previewMatch = current.copy(document = transform(current.document)))
            } else {
                state
            }
        }
    }

    private fun recordRecentQuery(query: String) {
        val updated = mergeRecentQueries(_uiState.value.recentQueries, query)
        prefs.edit().putString(PREF_RECENT_QUERIES, updated.joinToString(QUERY_SEP)).apply()
        _uiState.update { it.copy(recentQueries = updated) }
    }

    private fun loadRecentQueries(): List<String> {
        val raw = prefs.getString(PREF_RECENT_QUERIES, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split(QUERY_SEP).map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_RECENT_QUERIES)
    }

    companion object {
        private const val PREF_AUTO_SYNC = "auto_sync_enabled"
        private const val PREF_VAULT_LOCK = "vault_lock_enabled"
        private const val PREF_RECENT_QUERIES = "recent_queries"
        private const val PERIODIC_WORK_NAME = "refind_periodic_sync"
        private const val QUERY_SEP = "\u001F"
        private const val MAX_RECENT_QUERIES = 5

        internal fun mergeRecentQueries(existing: List<String>, candidate: String): List<String> {
            val clean = candidate.trim()
            if (clean.length < 2) return existing.take(MAX_RECENT_QUERIES)
            return (listOf(clean) + existing.filterNot { it.equals(clean, ignoreCase = true) })
                .take(MAX_RECENT_QUERIES)
        }
    }
}
