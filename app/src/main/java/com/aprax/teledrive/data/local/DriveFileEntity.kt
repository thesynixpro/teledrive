package com.aprax.teledrive.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Index of a file that lives in the user's Telegram storage channel.
 *
 * For a large (chunked) file, [telegramMessageIds] holds every message id that
 * makes up the file, comma separated. For a single-part file it holds one id.
 *
 * Folders are rows in this same table with [isFolder] set, so a folder and a file
 * share one id space, one breadcrumb walk and one set of list queries. A folder
 * row carries no Telegram messages of its own: its identity is its row, and it is
 * recreated on a rebuild by every child that points at it.
 */
@Entity(
    tableName = "drive_files",
    indices = [
        Index("parentFolderId"),
        Index("isTrashed"),
        Index("isFavorite")
    ]
)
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
    val updatedAt: Long,
    /**
     * True for a folder row. A folder owns no Telegram message; deleting one moves
     * it (and everything under it) to the trash for as long as it has children.
     */
    val isFolder: Boolean = false,
    /** Pinned to the top of the list and to the Favourites screen. */
    val isFavorite: Boolean = false,
    /**
     * Soft-delete marker. A trashed row stays in the index so the trash is browsable
     * and restorable; emptying the trash performs the real Telegram deletion.
     */
    val isTrashed: Boolean = false,
    /** When the row entered the trash, so the screen can sort by deletion time. */
    val trashedAt: Long? = null
)
[exit code: 0