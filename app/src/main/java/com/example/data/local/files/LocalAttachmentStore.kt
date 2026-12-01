package com.example.data.local.files

import android.content.Context
import com.example.data.local.entities.AttachmentEntity
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * Manages binary assets (images, audio, video, documents, captures) in private local storage
 * while keeping metadata, relative paths, and SHA-256 digests in Room.
 */
class LocalAttachmentStore(private val context: Context) {

    val attachmentsRoot: File = File(context.filesDir, "attachments").apply {
        if (!exists()) mkdirs()
    }

    fun storeStream(
        input: InputStream,
        fileName: String,
        mimeType: String,
        mediaCategory: String,
        ownerType: String,
        ownerId: String? = null
    ): AttachmentEntity {
        val id = UUID.randomUUID().toString()
        val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "asset_$id" }
        val subDir = File(attachmentsRoot, mediaCategory.lowercase()).apply {
            if (!exists()) mkdirs()
        }
        val targetFile = File(subDir, "${id}_$safeName")
        val relativePath = "attachments/${mediaCategory.lowercase()}/${targetFile.name}"

        val digest = MessageDigest.getInstance("SHA-256")
        var totalBytes = 0L
        targetFile.outputStream().use { out ->
            val buffer = ByteArray(64 * 1024)
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                out.write(buffer, 0, read)
                digest.update(buffer, 0, read)
                totalBytes += read
            }
        }
        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }

        return AttachmentEntity(
            id = id,
            ownerType = ownerType,
            ownerId = ownerId,
            fileName = fileName,
            mimeType = mimeType,
            mediaCategory = mediaCategory,
            localRelativePath = relativePath,
            sizeBytes = totalBytes,
            sha256 = sha256,
            isMissing = false,
            createdAt = System.currentTimeMillis()
        )
    }

    fun resolveFile(attachment: AttachmentEntity): File? {
        val file = File(context.filesDir, attachment.localRelativePath)
        return if (file.exists() && file.isFile) file else null
    }

    fun verifyIntegrity(attachment: AttachmentEntity): Boolean {
        val file = resolveFile(attachment) ?: return false
        if (file.length() != attachment.sizeBytes) return false
        val actualHash = calculateSha256(file)
        return actualHash.equals(attachment.sha256, ignoreCase = true)
    }

    fun deleteFile(attachment: AttachmentEntity): Boolean {
        val file = File(context.filesDir, attachment.localRelativePath)
        return if (file.exists()) file.delete() else true
    }

    private fun calculateSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            var read: Int
            while (input.read(buffer).also { read = it } != -1) {
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
