package com.aprax.teledrive.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.aprax.teledrive.data.local.DriveFileDao
import com.aprax.teledrive.data.local.DriveFileEntity
import com.aprax.teledrive.data.local.TransferDao
import com.aprax.teledrive.data.local.TransferDirection
import com.aprax.teledrive.data.local.TransferEntity
import com.aprax.teledrive.data.local.TransferState
import com.aprax.teledrive.data.telegram.AuthState
import com.aprax.teledrive.data.telegram.StorageState
import com.aprax.teledrive.data.telegram.TelegramSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Single source of truth for the UI: exposes the TDLib session state and the Room
 * index, and coordinates the two (transfer updates are persisted, uploads are
 * indexed as soon as they finish).
 */
class DriveRepository(
    private val context: Context,
    private val session: TelegramSession,
    private val fileDao: DriveFileDao,
    private val transferDao: TransferDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val authState: Flow<AuthState> = session.authState
    val storageState: Flow<StorageState> = session.storageState
    val connection = session.connection
    val profile = session.profile
    val progress = session.progress
    val credentialsAvailable = session.credentialsAvailable
    val credentialSource = session.credentialSource

    val files: Flow<List<DriveFileEntity>> = fileDao.observeAll()
    val recentFiles: Flow<List<DriveFileEntity>> = fileDao.observeRecent(20)
    val transfers: Flow<List<TransferEntity>> = transferDao.observeAll()
    val activeTransfers: Flow<List<TransferEntity>> = transferDao.observeActive()
    val totalSize: Flow<Long> = fileDao.observeTotalSize()
    val fileCount: Flow<Int> = fileDao.observeCount()

    init {
        // Persist everything the session reports so the UI survives process death.
        scope.launch { session.transferUpdates.collect { transferDao.upsert(it) } }
        scope.launch { session.fileUploaded.collect { fileDao.upsert(it) } }
        session.start()
    }

    fun search(query: String): Flow<List<DriveFileEntity>> = fileDao.search(query)

    suspend fun findFile(id: String): DriveFileEntity? = fileDao.findById(id)

    // ------------------------------------------------------------------- auth

    suspend fun submitPhoneNumber(phone: String) = runAction { session.submitPhoneNumber(phone) }
    suspend fun submitCode(code: String) = runAction { session.submitCode(code) }
    suspend fun submitPassword(password: String) = runAction { session.submitPassword(password) }
    suspend fun submitRegistration(first: String, last: String) =
        runAction { session.submitRegistration(first, last) }

    suspend fun logOut() = runAction { session.logOut() }

    /** Tears down and rebuilds the TDLib client (used by the "Try again" action). */
    suspend fun restart() = session.restart()

    /**
     * Stores a user-supplied API id/hash pair and restarts TDLib so it takes effect.
     *
     * @throws IllegalArgumentException when the values are malformed.
     */
    suspend fun saveCredentials(apiId: String, apiHash: String) =
        session.saveCredentials(apiId, apiHash)

    /** Forgets the device pair and falls back to the build-time default. */
    suspend fun clearCredentials() = session.clearCredentials()

    /** Masked api_hash for display, e.g. `abcd…1234`. */
    fun maskedApiHash(): String = session.maskedApiHash()

    /** API id currently in effect, or 0 when none is configured. */
    fun effectiveApiId(): Int = session.effectiveApiId()

    // ---------------------------------------------------------------- storage

    suspend fun createStorageChannel(): Long = session.createStorageChannel()
    suspend fun useExistingChannel(chatId: Long) = session.useExistingChannel(chatId)

    // --------------------------------------------------------------- transfers

    /**
     * Copies a picked document into app storage, then uploads it.
     *
     * Copying first is required: TDLib uploads from a filesystem path, and the
     * picked `content://` URI may become unreadable once our process is backgrounded.
     */
    suspend fun uploadDocument(
        uri: Uri,
        encrypt: Boolean,
        onTransferUpdate: (TransferEntity) -> Unit
    ): DriveFileEntity = withContext(Dispatchers.IO) {
        val meta = readMetadata(uri)
        val staging = File(context.cacheDir, "staging_${System.currentTimeMillis()}_${meta.name}")
        staging.parentFile?.mkdirs()
        context.contentResolver.openInputStream(uri)?.use { input ->
            staging.outputStream().use { output -> input.copyTo(output) }
        } ?: throw IllegalStateException("Cannot read the selected file")

        val transfer = TransferEntity(
            id = java.util.UUID.randomUUID().toString(),
            fileName = meta.name,
            direction = "UPLOAD",
            state = TransferState.QUEUED,
            bytesTransferred = 0,
            totalBytes = meta.size,
            driveFileId = null,
            sourceUri = uri.toString(),
            errorMessage = null,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
        transferDao.upsert(transfer)

        try {
            session.upload(
                source = staging,
                name = meta.name,
                mimeType = meta.mimeType,
                encrypt = encrypt,
                transferId = transfer.id,
                sourceUri = uri.toString()
            ) { update ->
                scope.launch { transferDao.upsert(update) }
                onTransferUpdate(update)
            }
        } finally {
            staging.delete()
        }
    }

    suspend fun downloadFile(
        entity: DriveFileEntity,
        onTransferUpdate: (TransferEntity) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val outDir = File(context.filesDir, "downloads").apply { mkdirs() }
        val destination = uniqueFile(outDir, entity.name)
        val transferId = java.util.UUID.randomUUID().toString()
        session.download(entity, destination, transferId) { update ->
            scope.launch { transferDao.upsert(update) }
            onTransferUpdate(update)
        }
    }

    suspend fun deleteFile(entity: DriveFileEntity) = runAction {
        try {
            session.deleteFile(entity)
            fileDao.deleteById(entity.id)
        } catch (t: Throwable) {
            Log.w(TAG, "delete failed", t)
            throw t
        }
    }

    suspend fun renameFile(entity: DriveFileEntity, newName: String): DriveFileEntity {
        val updated = session.renameFile(entity, newName)
        fileDao.upsert(updated)
        return updated
    }

    suspend fun cancelTransfer(transferId: String) {
        session.cancel(transferId)
        transferDao.updateState(transferId, TransferState.CANCELLED, "Cancelled", System.currentTimeMillis())
    }

    suspend fun clearFinishedTransfers() = transferDao.clearFinished()

    /**
     * Retries a failed transfer. Uploads resume from the picked URI that is
     * persisted on the transfer; downloads look their file up again by id so a
     * failure on the Downloads tab is not a dead end.
     */
    suspend fun retryTransfer(transfer: TransferEntity, onTransferUpdate: (TransferEntity) -> Unit) {
        when (transfer.direction) {
            TransferDirection.UPLOAD -> {
                val uri = transfer.sourceUri ?: return
                uploadDocument(Uri.parse(uri), encrypt = false, onTransferUpdate = onTransferUpdate)
            }
            TransferDirection.DOWNLOAD -> {
                val entity = transfer.driveFileId?.let { fileDao.findById(it) } ?: return
                downloadFile(entity, onTransferUpdate)
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private suspend fun runAction(block: suspend () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            Log.w(TAG, "action failed", t)
            throw t
        }
    }

    private data class Metadata(val name: String, val size: Long, val mimeType: String)

    private fun readMetadata(uri: Uri): Metadata {
        var name = "file_${System.currentTimeMillis()}"
        var size = -1L
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) cursor.getString(nameIdx)?.let { name = it }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        }
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        return Metadata(name, size, mime)
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var index = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base ($index)$ext")
            index++
        }
        return candidate
    }

    private companion object {
        const val TAG = "DriveRepository"
    }
}
