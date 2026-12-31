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
import com.refind.app.model.ScanProgress
import com.refind.app.model.SearchMatch
import com.refind.app.model.WatchedFolder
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
    val groupedView: Boolean = false,
    val autoSyncEnabled: Boolean = false,
    val watchedFolders: List<WatchedFolder> = emptyList(),
    val totalIndexedCount: Int = 0,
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

    private val _uiState = MutableStateFlow(
        RefindUiState(autoSyncEnabled = prefs.getBoolean(PREF_AUTO_SYNC, false))
    )
    val uiState: StateFlow<RefindUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null
    private var scanJob: Job? = null

    init {
        refreshOverviewAndSearch()
        observeBackgroundWork()
    }

    fun onQueryChange(newQuery: String) {
        _uiState.update { it.copy(query = newQuery) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(140)
            runSearch()
        }
    }

    fun onSelectCategory(category: DocCategory) {
        _uiState.update { it.copy(selectedCategory = category) }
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

    fun triggerImmediateScan() {
        if (scanJob?.isActive == true) return
        scanJob = viewModelScope.launch {
            val summary = coordinator.scanAll { progress ->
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
            val folders = coordinator.listFolders()
            val count = coordinator.totalIndexedCount()
            _uiState.update { it.copy(watchedFolders = folders, totalIndexedCount = count) }
            runSearch()
        }
    }

    private suspend fun runSearch() {
        val state = _uiState.value
        val matches = coordinator.search(state.query, state.selectedCategory)
        val grouped = coordinator.groupResults(matches)
        _uiState.update { it.copy(results = matches, groups = grouped) }
    }

    companion object {
        private const val PREF_AUTO_SYNC = "auto_sync_enabled"
        private const val PERIODIC_WORK_NAME = "refind_periodic_sync"
    }
}
