package com.aprax.teledrive.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "drive_files")
data class DriveFileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val telegramChatId: Long?,
    val telegramMessageIds: String,
    val sha256: String,
    val parentFolderId: String?,
    val createdAt: Long,
    val updatedAt: Long
)
