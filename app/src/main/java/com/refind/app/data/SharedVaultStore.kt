package com.refind.app.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.refind.app.model.FileKind
import java.io.File
import java.util.Locale

data class VaultStoredFile(
    val localUri: Uri,
    val displayName: String,
    val mimeType: String,
    val fileKind: FileKind,
    val sizeBytes: Long
)

/**
 * Copies files sent via the Android Share sheet into app-private storage so
 * temporarily granted content URIs remain readable and searchable offline.
 */
class SharedVaultStore(private val context: Context) {

    private val vaultDir: File by lazy {
        File(context.filesDir, "shared_vault").apply { mkdirs() }
    }

    fun importUri(sourceUri: Uri): VaultStoredFile? {
        val resolver = context.contentResolver
        val rawMime = resolver.getType(sourceUri).orEmpty()
        val rawName = queryDisplayName(sourceUri)
        val kind = detectKind(rawName, rawMime) ?: return null

        val safeName = sanitizeName(rawName.ifBlank { defaultNameForKind(kind) })
        val stamp = System.currentTimeMillis()
        val destFile = File(vaultDir, "${stamp}_$safeName")

        resolver.openInputStream(sourceUri)?.use { input ->
            destFile.outputStream().use { output ->
                input.copyTo(output)
            }
        } ?: return null

        if (destFile.length() == 0L) {
            destFile.delete()
            return null
        }

        return VaultStoredFile(
            localUri = Uri.fromFile(destFile),
            displayName = safeName,
            mimeType = rawMime.ifBlank { defaultMimeForKind(kind) },
            fileKind = kind,
            sizeBytes = destFile.length()
        )
    }

    fun clearVaultFiles() {
        vaultDir.listFiles()?.forEach { it.delete() }
    }

    private fun queryDisplayName(uri: Uri): String {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val name = cursor.getString(0)
                if (!name.isNullOrBlank()) return name
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: ""
    }

    private fun detectKind(name: String, mime: String): FileKind? {
        val lowName = name.lowercase(Locale.ROOT)
        val lowMime = mime.lowercase(Locale.ROOT)
        return when {
            lowMime == "application/pdf" || lowName.endsWith(".pdf") -> FileKind.PDF
            lowMime.startsWith("image/") ||
                lowName.endsWith(".png") ||
                lowName.endsWith(".jpg") ||
                lowName.endsWith(".jpeg") ||
                lowName.endsWith(".webp") -> {
                if ("screenshot" in lowName) FileKind.SCREENSHOT else FileKind.IMAGE
            }
            else -> null
        }
    }

    private fun sanitizeName(name: String): String {
        return name.replace(Regex("""[^\w.\- ]"""), "_").take(80).ifBlank { "shared_item" }
    }

    private fun defaultNameForKind(kind: FileKind): String =
        if (kind == FileKind.PDF) "shared_document.pdf" else "shared_image.jpg"

    private fun defaultMimeForKind(kind: FileKind): String =
        if (kind == FileKind.PDF) "application/pdf" else "image/jpeg"

    companion object {
        const val VAULT_TREE_ID = "refind://shared-vault"
    }
}
