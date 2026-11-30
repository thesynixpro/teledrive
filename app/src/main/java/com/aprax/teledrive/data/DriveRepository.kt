package com.aprax.teledrive.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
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
import kotlinx.coroutines.flow.StateFlow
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

    /** Settings for this repository; separate from TDLib's own prefs. */
    private val prefs = context.getSharedPreferences("teledrive_settings", Context.MODE_PRIVATE)

    val authState: Flow<AuthState> = session.authState
    val storageState: Flow<StorageState> = session.storageState
    val connection = session.connection
    val profile = session.profile
    val progress = session.progress
    val credentialsAvailable = session.credentialsAvailable
    val credentialSource = session.credentialSource

    val files: Flow<List<DriveFileEntity>> = fileDao.observeAll()
    val rootItems: Flow<List<DriveFileEntity>> = fileDao.observeRootItems()
    val favoriteItems: Flow<List<DriveFileEntity>> = fileDao.observeFavorites()
    val trashedItems: Flow<List<DriveFileEntity>> = fileDao.observeTrash()
    /** Every folder row, for the "Move to..." picker. */
    val allFolders: Flow<List<DriveFileEntity>> = fileDao.observeFolders()
    val recentFiles: Flow<List<DriveFileEntity>> = fileDao.observeRecent(20)
    val transfers: Flow<List<TransferEntity>> = transferDao.observeAll()
    val activeTransfers: Flow<List<TransferEntity>> = transferDao.observeActive()
    val totalSize: Flow<Long> = fileDao.observeTotalSize()
    val fileCount: Flow<Int> = fileDao.observeCount()
    val folderCount: Flow<Int> = fileDao.observeFolderCount()
    val favoriteCount: Flow<Int> = fileDao.observeFavoriteCount()
    val trashCount: Flow<Int> = fileDao.observeTrashCount()

    /** Bytes per content family, for the Home screen's real storage breakdown. */
    val imageSize: Flow<Long> = fileDao.observeSizeOfType("image/")
    val videoSize: Flow<Long> = fileDao.observeSizeOfType("video/")
    val audioSize: Flow<Long> = fileDao.observeSizeOfType("audio/")
    val documentSize: Flow<Long> = fileDao.observeSizeOfType("application/")

    /** transfer id -> last progress write, so ticks are coalesced instead of flooding. */
    private val lastProgressPersist = java.util.concurrent.ConcurrentHashMap<String, Long>()

    init {
        // Persist everything the session reports so the UI survives process death.
        scope.launch { session.transferUpdates.collect { transferDao.upsert(it) } }
        scope.launch { session.fileUploaded.collect { fileDao.upsert(it) } }
        // Progress ticks are persisted with a targeted UPDATE (never a full upsert):
        // an upsert would blank driveFileId/sourceUri, breaking Retry, and would also
        // rewrite the row hundreds of times per second.
        scope.launch {
            session.progress.collect { tick ->
                val now = System.currentTimeMillis()
                val last = lastProgressPersist[tick.transferId] ?: 0L
                val reachedEnd = tick.totalBytes > 0 && tick.bytesTransferred >= tick.totalBytes
                if (!reachedEnd && now - last < PROGRESS_PERSIST_INTERVAL_MS) return@collect
                lastProgressPersist[tick.transferId] = now
                runCatching {
                    transferDao.updateProgress(
                        tick.transferId,
                        tick.bytesTransferred,
                        TransferState.RUNNING,
                        now
                    )
                }
            }
        }
        session.start()
    }

    /**
     * Brings back files whose folder row is gone.
     *
     * Runs once at startup: a row pointing at a missing folder is invisible in every
     * folder view although its bytes are still in the channel, and no screen offers a
     * way to reach it. Moved to the root, it shows up again and the user can move it
     * wherever it belongs.
     */
    suspend fun healOrphanedRows(): Int = withContext(Dispatchers.IO) {
        runCatching { fileDao.reparentOrphans() }
            .onFailure { Log.w(TAG, "could not re-attach orphaned rows", it) }
            .getOrDefault(0)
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

    /** Non-null once when an existing channel was reused instead of created. */
    val reusedChannelNotice: StateFlow<String?> get() = session.reusedChannelNotice

    fun acknowledgeReusedChannel() = session.acknowledgeReusedChannel()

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
        parentFolderId: String? = null,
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
            val uploaded = session.upload(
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
            // File the upload into the folder the user is standing in. Done here
            // rather than inside the session so TDLib never has to know about the
            // local index, and so the row is already parented when the list redraws.
            if (parentFolderId != null) {
                fileDao.setParent(uploaded.id, parentFolderId, System.currentTimeMillis())
                uploaded.copy(parentFolderId = parentFolderId)
            } else {
                uploaded
            }
        } finally {
            staging.delete()
        }
    }

    suspend fun downloadFile(
        entity: DriveFileEntity,
        onTransferUpdate: (TransferEntity) -> Unit
    ): File = withContext(Dispatchers.IO) {
        // Stage inside app storage first: the Telegram assembly and checksum
        // verification need a real file path. It is copied out afterwards when the
        // user has picked an external folder.
        val outDir = File(context.filesDir, "downloads").apply { mkdirs() }
        val destination = uniqueFile(outDir, entity.name)
        val transferId = java.util.UUID.randomUUID().toString()
        val produced = session.download(entity, destination, transferId) { update ->
            scope.launch { transferDao.upsert(update) }
            onTransferUpdate(update)
        }
        // Copy into the user's folder when one was picked. The app-private file is
        // kept either way: a failed SAF write must never lose a finished download.
        copyToChosenFolder(produced)
        produced
    }

    /**
     * Copies a finished download into the folder the user picked in Settings.
     *
     * Returns `true` when the bytes reached the user's folder. A `false` result is
     * not an error: the app-private copy is always kept, so a failed SAF write can
     * never lose a finished download.
     *
     * Folders are addressed with `DocumentFile`'s contract but without that
     * dependency: the tree URI is resolved through [android.provider.DocumentsContract]
     * and written with [android.content.ContentResolver.openOutputStream].
     */
    private fun copyToChosenFolder(source: File): Boolean {
        val tree = prefs.getString(PREF_DOWNLOAD_FOLDER, null)?.takeIf { it.isNotBlank() } ?: return false
        return runCatching {
            val treeUri = Uri.parse(tree)
            val parent = DocumentsContract.buildDocumentUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri)
            )
            // A fresh child document per download; an existing name gets a numeric
            // suffix so nothing already in the user's folder is overwritten.
            var name = source.name
            var attempt = 0
            var child: Uri? = null
            while (child == null && attempt < 25) {
                child = runCatching {
                    DocumentsContract.createDocument(
                        context.contentResolver,
                        parent,
                        "application/octet-stream",
                        name
                    )
                }.getOrNull()
                if (child == null) name = uniqueName(source, ++attempt)
            }
            val target = child ?: return@runCatching false
            context.contentResolver.openOutputStream(target)?.use { out ->
                source.inputStream().use { it.copyTo(out) }
            } ?: return@runCatching false
            true
        }.getOrDefault(false)
    }

    private fun uniqueName(source: File, attempt: Int): String {
        val base = source.nameWithoutExtension
        val ext = source.extension.let { if (it.isBlank()) "" else ".$it" }
        return "$base ($attempt)$ext"
    }

    /** Human-readable label of the chosen folder, for the Settings row. */
    fun downloadFolderLabel(): String? =
        prefs.getString(PREF_DOWNLOAD_FOLDER_LABEL, null)?.takeIf { it.isNotBlank() }

    /** The persisted tree URI, or null when downloads stay in app storage. */
    fun downloadFolderUri(): String? =
        prefs.getString(PREF_DOWNLOAD_FOLDER, null)?.takeIf { it.isNotBlank() }

    /**
     * Looks for an already-downloaded copy of [entity] in app storage.
     *
     * `downloadFile` always stages into `filesDir/downloads`, so a file downloaded
     * once can be previewed again without touching the network. Returns null when
     * no copy exists yet — the caller must then download it first.
     */
    fun localCopyOf(entity: DriveFileEntity): File? {
        val dir = File(context.filesDir, "downloads")
        val exact = File(dir, entity.name)
        if (exact.isFile) return exact
        // A second download of the same name is stored as "name (1).ext".
        val base = entity.name.substringBeforeLast('.', entity.name)
        val ext = entity.name.substringAfterLast('.', "").let { if (it.isBlank()) "" else ".$it" }
        for (index in 1..25) {
            val candidate = File(dir, "$base ($index)$ext")
            if (candidate.isFile) return candidate
        }
        return null
    }

    /**
     * Telegram's own preview bitmap for [entity], without downloading the file.
     *
     * Returns null when the message has no thumbnail at all (a ZIP, for instance)
     * or when the lookup fails, so the caller can fall back to "download first"
     * instead of showing a blank frame.
     */
    suspend fun thumbnailOf(entity: DriveFileEntity): ByteArray? = withContext(Dispatchers.IO) {
        runCatching { session.thumbnail(entity) }.getOrNull()
    }

    fun setDownloadFolder(uri: String?, label: String? = null) {
        prefs.edit()
            .putString(PREF_DOWNLOAD_FOLDER, uri)
            .putString(PREF_DOWNLOAD_FOLDER_LABEL, label)
            .apply()
    }

    /**
     * Moves a file or folder to the trash.
     *
     * Nothing is deleted from Telegram here, which is what makes the trash real
     * rather than a label: the row is only flagged, so restoring is instant and
     * costs no network. The messages are removed by [emptyTrash] or
     * [deletePermanently]. A folder keeps its children untouched, because the list
     * queries already hide anything whose ancestor is trashed.
     */
    suspend fun moveToTrash(entity: DriveFileEntity) = runAction {
        val ids = if (entity.isFolder) {
            // Flag the subtree as well: a child whose parent is trashed is already
            // hidden, but flagging it makes restoring the folder a single update and
            // stops the trash list from having to walk the tree.
            (fileDao.subtreeIds(entity.id) + entity.id).distinct()
        } else {
            listOf(entity.id)
        }
        fileDao.setTrashed(ids, trashed = true, trashedAt = System.currentTimeMillis())
    }

    /** Moves several items to the trash in one write. */
    suspend fun moveManyToTrash(entities: List<DriveFileEntity>) = runAction {
        val ids = ArrayList<String>(entities.size)
        entities.forEach { entity ->
            if (entity.isFolder) {
                ids.addAll(fileDao.subtreeIds(entity.id))
            }
            ids.add(entity.id)
        }
        if (ids.isEmpty()) return@runAction
        fileDao.setTrashed(ids.distinct(), trashed = true, trashedAt = System.currentTimeMillis())
    }

    /**
     * Puts a trashed row back where it came from.
     *
     * Restoring one file out of a trashed folder also restores the folder chain above
     * it: every list query hides a row whose parent is trashed, so the file alone
     * would come back invisible. A folder still brings its whole subtree along.
     */
    suspend fun restore(entity: DriveFileEntity) = runAction {
        val ids = if (entity.isFolder) {
            (fileDao.subtreeIds(entity.id) + entity.id).distinct()
        } else {
            // The file itself, then each trashed ancestor, so it lands somewhere visible.
            (fileDao.trashedChainIds(entity.id)).distinct()
        }
        fileDao.setTrashed(ids, trashed = false, trashedAt = null)
    }

    /**
     * Deletes one row for good.
     *
     * A file hands its message ids to TDLib first; if that fails the row stays, so
     * the index never claims a deletion that did not happen.
     *
     * A folder owns no messages of its own but its subtree does, so "delete forever"
     * on a folder has to reach the files inside it. Dropping the rows alone would
     * leave every child's messages sitting in the channel with nothing in the index
     * left to name them: invisible, undeletable and permanently paid for. The folder
     * (and its rows) is kept when any child could not be deleted, so the remainder
     * stays visible in the trash instead of silently becoming an orphan.
     */
    suspend fun deletePermanently(entity: DriveFileEntity) = runAction {
        if (entity.isFolder) {
            val contents = fileDao.descendantsOf(entity.id)
            val files = contents.filterNot { it.isFolder }
            var failed = 0
            files.forEach { file ->
                try {
                    session.deleteFile(file)
                    fileDao.deleteById(file.id)
                } catch (t: Throwable) {
                    Log.w(TAG, "delete failed for ${file.name}", t)
                    failed++
                }
            }
            if (failed > 0) throw IllegalStateException(folderNotDeleted(failed))
            // Anything already in the trash was left out of the sweep above on
            // purpose, so lift it to the root rather than orphaning it under a folder
            // that is about to disappear. It stays in the trash and reachable there.
            fileDao.reparentTrashedChildren(entity.id)
            // Deepest folder first: descendantsOf() has no depth order, and dropping a
            // parent ahead of its child would leave the recursive sub-query above it
            // unable to walk through to the rest of the subtree. One cache is shared by
            // the whole sort, otherwise each comparison would rebuild the depth.
            val depths = HashMap<String, Int>()
            fileDao.folderDescendants(entity.id)
                .sortedByDescending { folderDepth(it, contents, depths) }
                .forEach { fileDao.deleteById(it.id) }
            fileDao.deleteById(entity.id)
            return@runAction
        }
        try {
            session.deleteFile(entity)
            fileDao.deleteById(entity.id)
        } catch (t: Throwable) {
            Log.w(TAG, "delete failed", t)
            throw t
        }
    }

    /**
     * Empty the trash: really deletes every trashed file from the channel, then
     * drops the rows. Individual failures are counted and reported rather than
     * aborting the whole sweep, so one stuck message cannot wedge the trash.
     *
     * Files are attempted first, then folders deepest-first, and only a folder that
     * ends up empty loses its row. A folder still holding a surviving child is kept
     * and counted as failed, so that child never turns into an orphan whose messages
     * remain in the channel with no row left to name them.
     *
     * @return the number of items that could not be removed.
     */
    suspend fun emptyTrash(): Int = withContext(Dispatchers.IO) {
        val doomed = fileDao.trashedSnapshot()
        var failed = 0

        // Rows of this sweep that must stay because Telegram refused them. childrenOf()
        // only reports live rows, so a trashed file that survived would be invisible to
        // the folder check below; keeping the entities here is what stops a folder from
        // being dropped with an undeleted child still pointing at it.
        val survivors = ArrayList<DriveFileEntity>()

        // trashedSnapshot() is ordered newest-first, which says nothing about the
        // tree, so the folders have to be ordered by depth below instead.
        doomed.filterNot { it.isFolder }.forEach { entity ->
            try {
                session.deleteFile(entity)
                fileDao.deleteById(entity.id)
            } catch (t: Throwable) {
                Log.w(TAG, "permanent delete failed for ${entity.name}", t)
                failed++
                survivors.add(entity)
            }
        }

        // Deepest folder first, so a child folder is settled before its parent is
        // asked whether anything is left inside it.
        val folders = doomed.filter { it.isFolder }
        val depth = HashMap<String, Int>()
        val ordered = folders.sortedByDescending { folderDepth(it, folders, depth) }
        ordered.forEach { folder ->
            val holdsSurvivor = survivors.any { it.parentFolderId == folder.id }
            val holdsLiveRow = fileDao.childrenOf(folder.id).isNotEmpty()
            if (holdsSurvivor || holdsLiveRow) {
                // Something inside must stay, so the folder must stay with it.
                failed++
                survivors.add(folder)
            } else {
                fileDao.deleteById(folder.id)
            }
        }

        failed
    }

    /**
     * How far [folder] sits below the top of [set]; a folder whose parent is not in
     * that set is a root of the sweep and has depth 0. Used to walk a batch deepest
     * first, because a parent row must never be dropped while its children remain.
     */
    private fun folderDepth(
        folder: DriveFileEntity,
        set: List<DriveFileEntity>,
        cache: MutableMap<String, Int>,
        guard: Int = 0
    ): Int {
        cache[folder.id]?.let { return it }
        val parentId = folder.parentFolderId
        if (parentId == null || guard >= MAX_FOLDER_DEPTH) return 0
        val parent = set.firstOrNull { it.id == parentId } ?: return 0
        val value = folderDepth(parent, set, cache, guard + 1) + 1
        cache[folder.id] = value
        return value
    }

    private fun folderNotDeleted(failed: Int) = buildString {
        append("Could not delete $failed item(s) inside this folder, so it was kept.")
        append(" They are still in the trash.")
    }

    suspend fun renameFile(entity: DriveFileEntity, newName: String): DriveFileEntity {
        require(newName.isNotBlank()) { "Name cannot be empty" }
        val updated = if (entity.isFolder) {
            // A folder exists only in the index, so a rename is a local update. The
            // name is what the folder's own children show as their breadcrumb.
            entity.copy(name = newName, updatedAt = System.currentTimeMillis())
        } else {
            session.renameFile(entity, newName)
        }
        fileDao.upsert(updated)
        return updated
    }

    /**
     * Creates a folder row. Folders live only in the index: Telegram has no notion
     * of a directory, so nothing is uploaded and no message is spent.
     *
     * @return the created folder, or null when the name is already used at that
     * level (the caller shows why instead of silently making a duplicate).
     */
    suspend fun createFolder(name: String, parentId: String?): DriveFileEntity? =
        withContext(Dispatchers.IO) {
            val trimmed = name.trim()
            if (trimmed.isEmpty()) return@withContext null
            if (fileDao.countNamed(parentId, trimmed) > 0) return@withContext null
            val now = System.currentTimeMillis()
            val folder = DriveFileEntity(
                id = java.util.UUID.randomUUID().toString(),
                name = trimmed,
                mimeType = FOLDER_MIME,
                sizeBytes = 0L,
                telegramChatId = 0L,
                telegramMessageIds = "",
                sha256 = "",
                parentFolderId = parentId,
                isEncrypted = false,
                chunkCount = 0,
                remoteUniqueId = null,
                createdAt = now,
                updatedAt = now,
                isFolder = true
            )
            fileDao.upsert(folder)
            folder
        }

    /** Moves an item into [parentId] (null = drive root). */
    suspend fun moveTo(entity: DriveFileEntity, parentId: String?): Boolean =
        withContext(Dispatchers.IO) {
            if (entity.id == parentId) return@withContext false
            // Refuse to move a folder inside itself or one of its descendants, which
            // would detach the subtree from the root and make it unreachable.
            if (entity.isFolder && parentId != null) {
                val descendants = fileDao.subtreeIds(entity.id)
                if (parentId in descendants) return@withContext false
            }
            fileDao.setParent(entity.id, parentId, System.currentTimeMillis())
            true
        }

    suspend fun setFavorite(entity: DriveFileEntity, favorite: Boolean) = runAction {
        fileDao.setFavorite(entity.id, favorite, System.currentTimeMillis())
    }

    /** Children of [folderId], resolved once so opening a folder is a single read. */
    suspend fun childrenOf(folderId: String): List<DriveFileEntity> =
        withContext(Dispatchers.IO) { fileDao.childrenOf(folderId) }

    /** Live children of one folder, collected while the Files screen shows it. */
    fun childrenFlow(folderId: String): Flow<List<DriveFileEntity>> =
        fileDao.observeChildren(folderId)

    /** The chain from the root down to [folderId], for the breadcrumb. */
    suspend fun breadcrumb(folderId: String?): List<DriveFileEntity> =
        withContext(Dispatchers.IO) {
            if (folderId == null) return@withContext emptyList()
            val chain = ArrayList<DriveFileEntity>()
            var current = fileDao.findById(folderId)
            var guard = 0
            while (current != null && guard < MAX_FOLDER_DEPTH) {
                chain.add(0, current)
                current = current.parentFolderId?.let { fileDao.findById(it) }
                guard++
            }
            chain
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

        /** MIME marker that identifies a folder row; it never leaves the index. */
        const val FOLDER_MIME = "application/vnd.teledrive.folder"

        /** Guard against a corrupt parent chain turning the breadcrumb into a loop. */
        const val MAX_FOLDER_DEPTH = 64

        /** Minimum gap between persisted progress rows for one transfer. */
        const val PROGRESS_PERSIST_INTERVAL_MS = 250L

        /** SAF tree URI of the folder downloads are copied into. */
        const val PREF_DOWNLOAD_FOLDER = "download_folder_uri"

        /** Display name of that folder, so Settings can show it without resolving. */
        const val PREF_DOWNLOAD_FOLDER_LABEL = "download_folder_label"
    }
}
