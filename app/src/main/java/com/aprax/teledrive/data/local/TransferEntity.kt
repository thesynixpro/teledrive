package com.aprax.teledrive.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "transfers")
data class TransferEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val direction: String,
    val state: String,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val updatedAt: Long
)
