package com.aprax.teledrive.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Direction of a transfer. */
object TransferDirection {
    const val UPLOAD = "UPLOAD"
    const val DOWNLOAD = "DOWNLOAD"
}

/** Lifecycle state of a transfer. */
object TransferState {
    const val QUEUED = "QUEUED"
    const val RUNNING = "RUNNING"
    const val COMPLETED = "COMPLETED"
    const val FAILED = "FAILED"
    const val CANCELLED = "CANCELLED"
}

/**
 * Persisted record of an upload or download, used to render the Transfers and
 * Recent screens and to support retry after a failure or app restart.
 */
@Entity(tableName = "transfers")
data class TransferEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val direction: String,
    val state: String,
    val bytesTransferred: Long,
    val totalBytes: Long,
    /** [DriveFileEntity.id] this transfer belongs to, when known. */
    val driveFileId: String?,
    /**
     * The exact local file that was uploaded (a `content://` URI or a file path).
     * Persisted so a failed upload can be retried after the app restarts.
     */
    val sourceUri: String? = null,
    /** Human readable error text when [state] is FAILED. */
    val errorMessage: String?,
    val createdAt: Long,
    val updatedAt: Long
)
