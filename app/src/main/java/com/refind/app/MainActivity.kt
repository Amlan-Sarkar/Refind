package com.refind.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.FileProvider
import com.refind.app.ui.RefindAppScreen
import com.refind.app.ui.RefindViewModel
import com.refind.app.ui.theme.RefindTheme
import java.io.File

class MainActivity : ComponentActivity() {

    private val viewModel: RefindViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            handleIncomingShareIntent(intent)
        }
        setContent {
            RefindTheme {
                val state by viewModel.uiState.collectAsState()
                RefindAppScreen(
                    state = state,
                    onQueryChange = viewModel::onQueryChange,
                    onSelectCategory = viewModel::onSelectCategory,
                    onToggleGrouped = viewModel::toggleGroupedView,
                    onAddFolder = viewModel::addFolder,
                    onRemoveFolder = viewModel::removeFolder,
                    onScanNow = viewModel::triggerImmediateScan,
                    onClearIndex = viewModel::clearAllIndex,
                    onToggleAutoSync = viewModel::setAutoSyncEnabled,
                    onOpenPreview = viewModel::openPreview,
                    onOpenFoldersSheet = viewModel::setFoldersSheetVisible,
                    onDismissStatus = viewModel::clearStatusNote,
                    onOpenExternal = ::openDocumentExternally
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        val uris = extractSharedUris(intent)
        if (uris.isNotEmpty()) {
            viewModel.ingestSharedUris(uris)
        }
    }

    @Suppress("DEPRECATION")
    private fun extractSharedUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                val single = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                listOfNotNull(single)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                } else {
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                }
            }
            else -> emptyList()
        }
    }

    private fun openDocumentExternally(docUri: String, mimeType: String) {
        val parsed = Uri.parse(docUri)
        val shareableUri = if (parsed.scheme == "file" && !parsed.path.isNullOrBlank()) {
            FileProvider.getUriForFile(
                this,
                "$packageName.fileprovider",
                File(parsed.path!!)
            )
        } else {
            parsed
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(shareableUri, mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(intent, "Open with")) }
    }
}
