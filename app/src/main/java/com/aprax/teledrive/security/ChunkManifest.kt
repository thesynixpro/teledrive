package com.aprax.teledrive.security

data class ChunkManifest(
    val fileId: String,
    val originalName: String,
    val mimeType: String,
    val originalSize: Long,
    val sha256: String,
    val chunkCount: Int,
    val encrypted: Boolean,
    val createdAtEpochMs: Long
)
