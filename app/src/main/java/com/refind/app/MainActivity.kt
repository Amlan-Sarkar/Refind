package com.refind.app

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import com.refind.app.ui.RefindAppScreen
import com.refind.app.ui.RefindViewModel
import com.refind.app.ui.theme.RefindTheme
import java.io.File

class MainActivity : FragmentActivity() {

    private val viewModel: RefindViewModel by viewModels()
    private var promptActive: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            handleIncomingShareIntent(intent)
        }
        setContent {
            RefindTheme {
                val state by viewModel.uiState.collectAsState()

                LaunchedEffect(state.vaultLockEnabled, state.isVaultUnlocked) {
                    if (state.vaultLockEnabled && !state.isVaultUnlocked) {
                        authenticateAndUnlock()
                    }
                }

                RefindAppScreen(
                    state = state,
                    onQueryChange = viewModel::onQueryChange,
                    onCommitQuery = viewModel::commitSearchQuery,
                    onClearRecentQueries = viewModel::clearRecentQueries,
                    onSelectCategory = viewModel::onSelectCategory,
                    onToggleSortMode = viewModel::toggleSortMode,
                    onToggleGrouped = viewModel::toggleGroupedView,
                    onAddFolder = viewModel::addFolder,
                    onRemoveFolder = viewModel::removeFolder,
                    onScanNow = { viewModel.triggerImmediateScan(forceReindex = false) },
                    onForceReindex = { viewModel.triggerImmediateScan(forceReindex = true) },
                    onClearIndex = viewModel::clearAllIndex,
                    onExportBackup = viewModel::exportEncryptedVault,
                    onImportBackup = viewModel::importEncryptedVault,
                    onToggleAutoSync = viewModel::setAutoSyncEnabled,
                    onToggleVaultLock = viewModel::setVaultLockEnabled,
                    onUnlockVault = ::authenticateAndUnlock,
                    onTogglePin = viewModel::togglePin,
                    onSaveNote = viewModel::saveUserNote,
                    onUpdateLocationSpot = viewModel::updateLocationSpot,
                    onPrepareSpotCamera = viewModel::createSpotCameraTarget,
                    onSaveSpot = viewModel::saveSpot,
                    onDeleteDoc = viewModel::deleteDocument,
                    onOpenPreview = viewModel::openPreview,
                    onOpenFoldersSheet = viewModel::setFoldersSheetVisible,
                    onDismissStatus = viewModel::clearStatusNote,
                    onOpenExternal = ::openDocumentExternally,
                    onShareExternal = ::shareDocumentExternally
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingShareIntent(intent)
    }

    @Suppress("DEPRECATION")
    private fun authenticateAndUnlock() {
        if (promptActive) return

        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        val biometricManager = BiometricManager.from(this)
        val canAuth = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            biometricManager.canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            ) == BiometricManager.BIOMETRIC_SUCCESS
        } else {
            keyguard?.isDeviceSecure == true ||
                biometricManager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
                BiometricManager.BIOMETRIC_SUCCESS
        }

        if (!canAuth) {
            viewModel.unlockVault()
            return
        }

        promptActive = true
        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    promptActive = false
                    viewModel.unlockVault()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    promptActive = false
                }

                override fun onAuthenticationFailed() {
                    // Keep prompt open for retry
                }
            }
        )

        val infoBuilder = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Refind")
            .setSubtitle("Verify to access your locally indexed files")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            infoBuilder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            infoBuilder.setDeviceCredentialAllowed(true)
        }

        prompt.authenticate(infoBuilder.build())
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

    private fun resolveShareableUri(docUri: String): Uri {
        val parsed = Uri.parse(docUri)
        return if (parsed.scheme == "file" && !parsed.path.isNullOrBlank()) {
            FileProvider.getUriForFile(
                this,
                "$packageName.fileprovider",
                File(parsed.path!!)
            )
        } else {
            parsed
        }
    }

    private fun openDocumentExternally(docUri: String, mimeType: String) {
        val shareableUri = resolveShareableUri(docUri)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(shareableUri, mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(intent, "Open with")) }
    }

    private fun shareDocumentExternally(docUri: String, mimeType: String, fileName: String) {
        val shareableUri = resolveShareableUri(docUri)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType.ifBlank { "*/*" }
            putExtra(Intent.EXTRA_STREAM, shareableUri)
            putExtra(Intent.EXTRA_SUBJECT, fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(intent, "Share $fileName")) }
    }
}
