package com.refind.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.refind.app.ui.RefindAppScreen
import com.refind.app.ui.RefindViewModel
import com.refind.app.ui.theme.RefindTheme

class MainActivity : ComponentActivity() {

    private val viewModel: RefindViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
                    onOpenPreview = viewModel::openPreview,
                    onOpenFoldersSheet = viewModel::setFoldersSheetVisible,
                    onDismissStatus = viewModel::clearStatusNote,
                    onOpenExternal = ::openDocumentExternally
                )
            }
        }
    }

    private fun openDocumentExternally(docUri: String, mimeType: String) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(docUri), mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(intent, "Open with")) }
    }
}
