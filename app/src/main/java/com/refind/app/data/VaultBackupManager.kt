package com.refind.app.data

import com.refind.app.model.FileKind
import com.refind.app.model.IndexedDocument
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class VaultBackupEntry(
    val document: IndexedDocument,
    val vaultFileBytes: ByteArray? = null
)

/**
 * Passphrase-protected offline backup encoder/decoder using PBKDF2-HMAC-SHA256
 * key derivation + AES-256-GCM authenticated encryption over a GZIP stream.
 */
object VaultBackupManager {

    private val MAGIC = byteArrayOf('R'.code.toByte(), 'F'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte())
    private const val FORMAT_VERSION = 2
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val PBKDF2_ITERATIONS = 100_000
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val MAX_VAULT_FILE_BYTES = 15 * 1024 * 1024

    fun exportEncrypted(
        entries: List<VaultBackupEntry>,
        passphrase: String,
        output: OutputStream
    ) {
        require(passphrase.length >= 4) { "Passphrase must be at least 4 characters." }

        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)

        val plainBytes = serializeEntries(entries)
        val key = deriveKey(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plainBytes)

        DataOutputStream(output).use { headerOut ->
            headerOut.write(MAGIC)
            headerOut.writeInt(FORMAT_VERSION)
            headerOut.writeInt(salt.size)
            headerOut.write(salt)
            headerOut.writeInt(iv.size)
            headerOut.write(iv)
            headerOut.writeInt(ciphertext.size)
            headerOut.write(ciphertext)
            headerOut.flush()
        }
    }

    fun importEncrypted(
        input: InputStream,
        passphrase: String
    ): List<VaultBackupEntry> {
        require(passphrase.isNotEmpty()) { "Passphrase is required." }

        val dataIn = DataInputStream(input)
        val magic = ByteArray(MAGIC.size)
        dataIn.readFully(magic)
        require(magic.contentEquals(MAGIC)) { "Not a valid Refind backup file." }

        val version = dataIn.readInt()
        require(version in 1..FORMAT_VERSION) { "Unsupported backup version $version." }

        val saltLen = dataIn.readInt()
        require(saltLen in 8..64) { "Invalid backup salt length." }
        val salt = ByteArray(saltLen).also(dataIn::readFully)

        val ivLen = dataIn.readInt()
        require(ivLen in 8..32) { "Invalid backup IV length." }
        val iv = ByteArray(ivLen).also(dataIn::readFully)

        val cipherLen = dataIn.readInt()
        require(cipherLen > 0 && cipherLen <= 128 * 1024 * 1024) { "Invalid backup payload size." }
        val ciphertext = ByteArray(cipherLen).also(dataIn::readFully)

        val key = deriveKey(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plainBytes = cipher.doFinal(ciphertext)

        return deserializeEntries(plainBytes, version)
    }

    private fun serializeEntries(entries: List<VaultBackupEntry>): ByteArray {
        val rawOut = ByteArrayOutputStream()
        DataOutputStream(GZIPOutputStream(rawOut)).use { out ->
            out.writeInt(entries.size)
            for (entry in entries) {
                val doc = entry.document
                out.writeUTF(doc.docUri)
                out.writeUTF(doc.treeUri)
                out.writeUTF(doc.fileName)
                out.writeUTF(doc.mimeType)
                out.writeUTF(doc.fileKind.name)
                out.writeLong(doc.sizeBytes)
                out.writeLong(doc.modifiedAt)
                out.writeLong(doc.indexedAt)
                out.writeInt(doc.pageCount)
                writeLongString(out, doc.extractedText)
                writeStringList(out, doc.entities)
                writeStringList(out, doc.visualTags)
                out.writeUTF(doc.categoryHint)
                out.writeUTF(doc.groupKey)
                out.writeUTF(doc.ocrStatus)
                out.writeBoolean(doc.isPinned)
                writeLongString(out, doc.userNote)
                writeLongString(out, doc.locationSpot)

                val bytes = entry.vaultFileBytes?.takeIf { it.size <= MAX_VAULT_FILE_BYTES }
                if (bytes != null) {
                    out.writeInt(bytes.size)
                    out.write(bytes)
                } else {
                    out.writeInt(-1)
                }
            }
            out.flush()
        }
        return rawOut.toByteArray()
    }

    private fun deserializeEntries(compressedBytes: ByteArray, version: Int): List<VaultBackupEntry> {
        DataInputStream(GZIPInputStream(ByteArrayInputStream(compressedBytes))).use { input ->
            val count = input.readInt()
            val list = ArrayList<VaultBackupEntry>(count.coerceAtLeast(0))
            repeat(count) {
                val docUri = input.readUTF()
                val treeUri = input.readUTF()
                val fileName = input.readUTF()
                val mimeType = input.readUTF()
                val fileKind = runCatching { FileKind.valueOf(input.readUTF()) }.getOrDefault(FileKind.IMAGE)
                val sizeBytes = input.readLong()
                val modifiedAt = input.readLong()
                val indexedAt = input.readLong()
                val pageCount = input.readInt()
                val extractedText = readLongString(input)
                val entities = readStringList(input)
                val visualTags = readStringList(input)
                val categoryHint = input.readUTF()
                val groupKey = input.readUTF()
                val ocrStatus = input.readUTF()
                val isPinned = input.readBoolean()
                val userNote = readLongString(input)
                val locationSpot = if (version >= 2) readLongString(input) else ""

                val fileLen = input.readInt()
                val fileBytes = if (fileLen >= 0) {
                    ByteArray(fileLen).also(input::readFully)
                } else {
                    null
                }

                list += VaultBackupEntry(
                    document = IndexedDocument(
                        docUri = docUri,
                        treeUri = treeUri,
                        fileName = fileName,
                        mimeType = mimeType,
                        fileKind = fileKind,
                        sizeBytes = sizeBytes,
                        modifiedAt = modifiedAt,
                        indexedAt = indexedAt,
                        pageCount = pageCount,
                        extractedText = extractedText,
                        entities = entities,
                        visualTags = visualTags,
                        categoryHint = categoryHint,
                        groupKey = groupKey,
                        ocrStatus = ocrStatus,
                        isPinned = isPinned,
                        userNote = userNote,
                        locationSpot = locationSpot
                    ),
                    vaultFileBytes = fileBytes
                )
            }
            return list
        }
    }

    private fun writeLongString(out: DataOutputStream, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        out.writeInt(bytes.size)
        if (bytes.isNotEmpty()) out.write(bytes)
    }

    private fun readLongString(input: DataInputStream): String {
        val len = input.readInt()
        if (len <= 0) return ""
        val bytes = ByteArray(len).also(input::readFully)
        return String(bytes, Charsets.UTF_8)
    }

    private fun writeStringList(out: DataOutputStream, items: List<String>) {
        out.writeInt(items.size)
        for (item in items) {
            writeLongString(out, item)
        }
    }

    private fun readStringList(input: DataInputStream): List<String> {
        val count = input.readInt()
        if (count <= 0) return emptyList()
        val list = ArrayList<String>(count)
        repeat(count) {
            list += readLongString(input)
        }
        return list
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_BITS)
        val secretBytes = factory.generateSecret(spec).encoded
        return SecretKeySpec(secretBytes, "AES")
    }
}
