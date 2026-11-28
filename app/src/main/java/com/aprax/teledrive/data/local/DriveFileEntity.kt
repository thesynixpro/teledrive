package com.aprax.teledrive.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Index of a file that lives in the user's Telegram storage channel.
 *
 * For a large (chunked) file, [telegramMessageIds] holds every message id that
 * makes up the file, comma separated. For a single-part file it holds one id.
 */
@Entity(tableName = "drive_files")
data class DriveFileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val telegramChatId: Long,
    /** Comma-separated list of Telegram message ids that store this file. */
    val telegramMessageIds: String,
    val sha256: String,
    val parentFolderId: String?,
    /** True when the stored bytes are encrypted by the app before upload. */
    val isEncrypted: Boolean,
    /** Number of Telegram parts (chunks) used to store the file. */
    val chunkCount: Int,
    /** Remote unique id of the main document, used for dedupe/repair. */
    val remoteUniqueId: String?,
    val createdAt: Long,
    val updatedAt: Long
)
