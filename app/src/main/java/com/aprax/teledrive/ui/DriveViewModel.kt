package com.aprax.teledrive.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aprax.teledrive.BuildConfig
import com.aprax.teledrive.data.DriveRepository
import com.aprax.teledrive.data.local.DriveFileEntity
import com.aprax.teledrive.data.local.TeleDriveDatabase
import com.aprax.teledrive.data.local.TransferEntity
import com.aprax.teledrive.data.telegram.AuthState
import com.aprax.teledrive.data.telegram.ConnectionState
import com.aprax.teledrive.data.telegram.StorageState
import com.aprax.teledrive.data.telegram.TelegramSession
import com.aprax.teledrive.data.telegram.TransferProgress
import com.aprax.teledrive.security.CryptoManager
import com.aprax.teledrive.security.TelegramCredentials
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Holds the live Telegram session state and drives every user action.
 *
 * All state shown in the UI comes from here; there are no hardcoded "connected"
 * values. Errors raised by TDLib are surfaced through [message] instead of being
 * swallowed.
 */
class DriveViewModel(application: Application) : AndroidViewModel(application) {

    private val database = TeleDriveDatabase.get(application)
    private val session = TelegramSession(application.applicationContext, CryptoManager())
    private val repository = DriveRepository(
        context = application.applicationContext,
        session = session,
        fileDao = database.driveFileDao(),
        transferDao = database.transferDao()
    )

    init {
        // Repair the index before any list is drawn. A row left pointing at a folder
        // that no longer exists is invisible everywhere, so this is what makes an
        // affected library usable again instead of showing an empty drive.
        viewModelScope.launch { repository.healOrphanedRows() }
    }

    val authState: StateFlow<AuthState> = repository.authState
        .stateIn(viewModelScope, SharingStarted.Eagerly, AuthState.Initializing)

    val storageState: StateFlow<StorageState> = repository.storageState
        .stateIn(viewModelScope, SharingStarted.Eagerly, StorageState.Unknown)

    val connection: StateFlow<ConnectionState> = repository.connection
        .stateIn(viewModelScope, SharingStarted.Eagerly, ConnectionState("Starting", false))

    val profile: StateFlow<TelegramSession.Profile?> = repository.profile
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val files = repository.files
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recentFiles = repository.recentFiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Files and folders directly under the drive root. */
    val rootItems = repository.rootItems
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val favoriteItems = repository.favoriteItems
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val trashedItems = repository.trashedItems
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Every folder row, for the "Move to..." picker. */
    val allFolders = repository.allFolders
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val folderCount = repository.folderCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val favoriteCount = repository.favoriteCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val trashCount = repository.trashCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val imageSize = repository.imageSize
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val videoSize = repository.videoSize
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val audioSize = repository.audioSize
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val documentSize = repository.documentSize
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val transfers = repository.transfers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val totalSize = repository.totalSize
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val fileCount = repository.fileCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val progress: StateFlow<TransferProgress?> = repository.progress
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The installed build's version, shown in Settings next to the update card. */
    val appVersionName: String = BuildConfig.VERSION_NAME

    /** Monotonic build number; the updater compares it against the newest release. */
    val appVersionCode: Int = BuildConfig.VERSION_CODE

    /** True when a usable API id/hash pair exists (device or build). */
    val credentialsAvailable: StateFlow<Boolean> = repository.credentialsAvailable
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Where the pair in use came from, so Settings can label it honestly. */
    val credentialSource: StateFlow<TelegramCredentials.Resolved.Source> =
        repository.credentialSource
            .stateIn(
                viewModelScope,
                SharingStarted.Eagerly,
                TelegramCredentials.Resolved.Source.BUILD
            )

    /** Transient user-facing message (validation errors, TDLib failures). */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    /**
     * Validation error for the API credentials form.
     *
     * Kept separate from [message] because the snackbar clears [message] as soon as
     * it is shown, whereas the form needs the reason it stayed open.
     */
    private val _credentialsError = MutableStateFlow<String?>(null)
    val credentialsError: StateFlow<String?> = _credentialsError.asStateFlow()

    /** True while a request is in flight, so buttons can show a spinner. */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    fun clearMessage() { _message.value = null }

    // ------------------------------------------------------------------- auth

    fun submitPhoneNumber(phone: String) = action("Could not send the login code") {
        repository.submitPhoneNumber(phone)
    }

    fun submitCode(code: String) = action("The login code was rejected") {
        repository.submitCode(code)
    }

    fun submitPassword(password: String) = action("The password was rejected") {
        repository.submitPassword(password)
    }

    fun submitRegistration(first: String, last: String) = action("Registration failed") {
        repository.submitRegistration(first, last)
    }

    fun logOut() = action("Logout failed") { repository.logOut() }

    /**
     * Rebuilds the TDLib client from scratch after an unrecoverable error.
     *
     * TDLib re-emits the current authorization state on its own, so a stuck
     * error normally clears itself; this gives the user a manual escape hatch.
     */
    fun restart() = action("Could not restart the Telegram session") {
        repository.restart()
    }

    /**
     * Saves the user's own API id/hash pair (encrypted on this device) and restarts
     * TDLib so it is used immediately.
     */
    fun saveCredentials(apiId: String, apiHash: String) {
        _credentialsError.value = null
        viewModelScope.launch {
            _busy.value = true
            try {
                repository.saveCredentials(apiId, apiHash)
                // Re-read the masked display values from the live session.
                _credentialsError.value = null
                refreshCredentialDisplay()
            } catch (t: Throwable) {
                // Validation problems belong on the form, not only in a snackbar.
                _credentialsError.value = t.message ?: "Could not save the credentials"
            } finally {
                _busy.value = false
            }
        }
    }

    /** Removes the device pair and falls back to the build-time default. */
    fun clearCredentials() {
        _credentialsError.value = null
        viewModelScope.launch {
            _busy.value = true
            try {
                repository.clearCredentials()
                refreshCredentialDisplay()
            } catch (t: Throwable) {
                _message.value = "Could not remove the stored credentials: ${t.message ?: "unknown error"}"
            } finally {
                _busy.value = false
            }
        }
    }

    fun clearCredentialsError() { _credentialsError.value = null }

    // ------------------------------------------------- credential display values

    /**
     * Display-only mirror of the credentials in effect.
     *
     * The TDLib session owns the real values; these exist so Compose has stable,
     * readable state to render instead of reading (and decrypting) on every frame.
     */
    private val _apiIdInUse = MutableStateFlow(0)
    val apiIdInUse: StateFlow<Int> = _apiIdInUse.asStateFlow()

    private val _maskedApiHash = MutableStateFlow("—")
    val maskedApiHash: StateFlow<String> = _maskedApiHash.asStateFlow()

    private fun refreshCredentialDisplay() {
        _apiIdInUse.value = runCatching { repository.effectiveApiId() }.getOrDefault(0)
        _maskedApiHash.value = runCatching { repository.maskedApiHash() }.getOrDefault("—")
    }

    /** Public entry point so the UI can load the masked values on first composition. */
    fun refreshCredentials() = refreshCredentialDisplay()

    // ---------------------------------------------------------------- storage

    fun createStorageChannel() = action("Could not create the storage channel") {
        repository.createStorageChannel()
    }

    fun useExistingChannel(chatId: Long) = action("Could not open that channel") {
        repository.useExistingChannel(chatId)
    }

    /**
     * Set when an existing channel was reused instead of a duplicate being created,
     * so the UI can say so once instead of the user wondering what happened.
     */
    val reusedChannelNotice: StateFlow<String?> get() = repository.reusedChannelNotice

    fun acknowledgeReusedChannel() = repository.acknowledgeReusedChannel()

    // --------------------------------------------------------------- transfers

    fun upload(uri: Uri, encrypt: Boolean, parentFolderId: String? = null) {
        viewModelScope.launch {
            _busy.value = true
            try {
                repository.uploadDocument(uri, encrypt, parentFolderId) { /* persisted by repository */ }
            } catch (t: Throwable) {
                _message.value = t.message ?: "Upload failed"
            } finally {
                _busy.value = false
            }
        }
    }

    fun download(entity: DriveFileEntity) {
        viewModelScope.launch {
            try {
                repository.downloadFile(entity) { }
                _message.value = "Downloaded ${entity.name}"
            } catch (t: Throwable) {
                _message.value = t.message ?: "Download failed"
            }
        }
    }

    /**
     * Downloads several files one after another, so the network is not saturated
     * and each file reports its own progress row. A failure on one file does not
     * stop the rest; the failures are summarised at the end.
     */
    fun downloadMany(entities: List<DriveFileEntity>) {
        if (entities.isEmpty()) return
        viewModelScope.launch {
            var failed = 0
            for (index in entities.indices) {
                try {
                    repository.downloadFile(entities[index]) { }
                } catch (t: Throwable) {
                    failed++
                }
            }
            _message.value = when {
                failed == 0 && entities.size == 1 -> "Downloaded ${entities[0].name}"
                failed == 0 -> "Downloaded ${entities.size} files"
                failed == entities.size -> "Download failed for $failed file(s)"
                else -> "Downloaded ${entities.size - failed}, failed $failed"
            }
        }
    }

    /** Where downloads are saved: the user's folder, or the app's private folder. */
    fun setDownloadFolder(folderUri: String?, label: String? = null) {
        repository.setDownloadFolder(folderUri, label)
        _downloadFolder.value = label?.takeIf { folderUri != null }
    }

    /** Display name of the chosen download folder, or null for app storage. */
    private val _downloadFolder = MutableStateFlow(repository.downloadFolderLabel())
    val downloadFolder: StateFlow<String?> = _downloadFolder.asStateFlow()

    fun delete(entity: DriveFileEntity) {
        viewModelScope.launch {
            try {
                repository.moveToTrash(entity)
                _message.value = "\"${entity.name}\" moved to trash"
            } catch (t: Throwable) {
                _message.value = t.message ?: "Delete failed"
            }
        }
    }

    /** Moves several items to the trash, continuing past individual failures. */
    fun deleteMany(entities: List<DriveFileEntity>) {
        if (entities.isEmpty()) return
        viewModelScope.launch {
            var failed = 0
            for (index in entities.indices) {
                try {
                    repository.moveToTrash(entities[index])
                } catch (t: Throwable) {
                    failed++
                }
            }
            _message.value = when {
                failed == 0 && entities.size == 1 -> "\"${entities[0].name}\" moved to trash"
                failed == 0 -> "${entities.size} items moved to trash"
                failed == entities.size -> "Could not delete $failed item(s)"
                else -> "Moved ${entities.size - failed}, failed $failed"
            }
        }
    }

    fun restoreFromTrash(entity: DriveFileEntity) {
        viewModelScope.launch {
            try {
                repository.restore(entity)
                _message.value = "\"${entity.name}\" restored"
            } catch (t: Throwable) {
                _message.value = t.message ?: "Restore failed"
            }
        }
    }

    fun deletePermanently(entity: DriveFileEntity) {
        viewModelScope.launch {
            try {
                repository.deletePermanently(entity)
                _message.value = "\"${entity.name}\" deleted for good"
            } catch (t: Throwable) {
                _message.value = t.message ?: "Delete failed"
            }
        }
    }

    fun emptyTrash() {
        viewModelScope.launch {
            _busy.value = true
            try {
                val failed = repository.emptyTrash()
                _message.value = if (failed == 0) {
                    "Trash emptied"
                } else {
                    // Covers both a file Telegram refused and a folder kept because a
                    // child survived, so it does not promise the item is still listed
                    // in the trash.
                    "$failed item(s) could not be deleted and are still there"
                }
            } catch (t: Throwable) {
                _message.value = t.message ?: "Could not empty the trash"
            } finally {
                _busy.value = false
            }
        }
    }

    fun createFolder(name: String, parentId: String?) {
        viewModelScope.launch {
            try {
                val created = repository.createFolder(name, parentId)
                _message.value = if (created == null) {
                    "A folder with that name already exists here"
                } else {
                    "Folder \"${created.name}\" created"
                }
            } catch (t: Throwable) {
                _message.value = t.message ?: "Could not create the folder"
            }
        }
    }

    fun moveTo(entity: DriveFileEntity, parentId: String?) {
        viewModelScope.launch {
            try {
                val moved = repository.moveTo(entity, parentId)
                _message.value = if (moved) {
                    "\"${entity.name}\" moved"
                } else {
                    "You cannot move a folder into itself"
                }
            } catch (t: Throwable) {
                _message.value = t.message ?: "Move failed"
            }
        }
    }

    fun toggleFavorite(entity: DriveFileEntity) {
        viewModelScope.launch {
            try {
                repository.setFavorite(entity, !entity.isFavorite)
                _message.value = if (entity.isFavorite) {
                    "Removed from favourites"
                } else {
                    "Added to favourites"
                }
            } catch (t: Throwable) {
                _message.value = t.message ?: "Could not update favourites"
            }
        }
    }

    /**
     * Children of a folder, for the files screen.
     *
     * The Room flow is collected per open folder instead of exposing one flow for
     * every possible folder, so the query stays a single indexed lookup.
     */
    private var childrenJob: kotlinx.coroutines.Job? = null

    private val _folderItems = MutableStateFlow<List<DriveFileEntity>>(emptyList())
    val folderItems: StateFlow<List<DriveFileEntity>> = _folderItems.asStateFlow()

    /** The folder being browsed, or null at the drive root. */
    private val _currentFolderId = MutableStateFlow<String?>(null)
    val currentFolderId: StateFlow<String?> = _currentFolderId.asStateFlow()

    /** Root-to-current chain of folders, for the breadcrumb row. */
    private val _breadcrumb = MutableStateFlow<List<DriveFileEntity>>(emptyList())
    val breadcrumb: StateFlow<List<DriveFileEntity>> = _breadcrumb.asStateFlow()

    /**
     * Opens [folderId] (null = the drive root).
     *
     * The chain is resolved here rather than in the UI because only the index knows
     * the parent links; a screen that rebuilt it from the visible rows would guess.
     */
    fun openFolder(folderId: String?) {
        childrenJob?.cancel()
        childrenJob = null
        _currentFolderId.value = folderId
        if (folderId == null) {
            _folderItems.value = emptyList()
            _breadcrumb.value = emptyList()
            return
        }
        childrenJob = viewModelScope.launch {
            val trail = runCatching { repository.breadcrumb(folderId) }.getOrDefault(emptyList())
            _breadcrumb.value = trail
            repository.childrenFlow(folderId).collect { _folderItems.value = it }
        }
    }

    fun closeFolder() {
        childrenJob?.cancel()
        childrenJob = null
        _folderItems.value = emptyList()
        _currentFolderId.value = null
        _breadcrumb.value = emptyList()
    }

    fun rename(entity: DriveFileEntity, newName: String) {
        viewModelScope.launch {
            try {
                repository.renameFile(entity, newName)
            } catch (t: Throwable) {
                _message.value = t.message ?: "Rename failed"
            }
        }
    }

    // ---------------------------------------------------------------- preview

    /**
     * Telegram's preview bitmap for one file, keyed by file id.
     *
     * Held in memory so reopening a preview is instant and never re-fetches. The
     * value is a [ByteArray] rather than a `Bitmap` because the ViewModel must not
     * hold on to Android graphics objects that outlive a dismissed dialog.
     */
    private val thumbnailCache = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
    private val _thumbnail = MutableStateFlow<Pair<String, ByteArray>?>(null)

    /** The most recently loaded thumbnail plus the file id it belongs to. */
    val thumbnail: StateFlow<Pair<String, ByteArray>?> = _thumbnail.asStateFlow()

    private val _thumbnailLoading = MutableStateFlow(false)

    /** True while a thumbnail fetch for the current file is in flight. */
    val thumbnailLoading: StateFlow<Boolean> = _thumbnailLoading.asStateFlow()

    /** Files whose thumbnail is being fetched right now, so a re-open cannot double-fetch. */
    private val thumbnailsInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * Thumbnails for grid tiles, keyed by file id.
     *
     * The single-file flow above exists for the preview dialog; a gallery needs many
     * at once, so this keeps them together. The size is bounded because every entry
     * is a decoded-able JPEG of a few dozen kilobytes and an unbounded map would
     * grow with the library.
     */
    private val _gridThumbnails = MutableStateFlow<Map<String, ByteArray>>(emptyMap())
    val gridThumbnails: StateFlow<Map<String, ByteArray>> = _gridThumbnails.asStateFlow()

    /**
     * Loads a grid thumbnail if it is not cached yet.
     *
     * Deliberately fire-and-forget and idempotent: a LazyGrid asks for the tiles
     * that scroll into view, sometimes several times per frame, and the in-flight
     * set turns those repeats into a single request per file.
     */
    fun ensureGridThumbnail(entity: DriveFileEntity) {
        if (_gridThumbnails.value.containsKey(entity.id)) return
        if (!thumbnailsInFlight.add(entity.id)) return
        viewModelScope.launch {
            try {
                val bytes = repository.thumbnailOf(entity)
                if (bytes != null && bytes.isNotEmpty()) {
                    val next = _gridThumbnails.value.toMutableMap()
                    next[entity.id] = bytes
                    // Oldest entries fall out first; Map preserves insertion order.
                    while (next.size > MAX_GRID_THUMBNAILS) {
                        next.remove(next.keys.first())
                    }
                    _gridThumbnails.value = next
                }
            } finally {
                thumbnailsInFlight.remove(entity.id)
            }
        }
    }

    /** A copy of [entity] already on this device, or null when it must download. */
    fun localCopy(entity: DriveFileEntity): java.io.File? =
        runCatching { repository.localCopyOf(entity) }.getOrNull()

    /**
     * Loads the online preview for [entity]: Telegram's thumbnail, not the file.
     *
     * Emits `null` for the id when Telegram has no thumbnail, so the dialog shows
     * "download it first" rather than an empty box. Purely additive: a failure
     * here never affects the ability to download the file itself.
     */
    fun loadThumbnail(entity: DriveFileEntity) {
        val cached = thumbnailCache[entity.id]
        if (cached != null) {
            _thumbnail.value = entity.id to cached
            _thumbnailLoading.value = false
            return
        }
        if (!thumbnailsInFlight.add(entity.id)) return
        _thumbnailLoading.value = true
        viewModelScope.launch {
            try {
                val bytes = repository.thumbnailOf(entity)
                if (bytes != null && bytes.isNotEmpty()) {
                    thumbnailCache[entity.id] = bytes
                    _thumbnail.value = entity.id to bytes
                } else {
                    // Clearing rather than leaving the previous file's picture keeps
                    // the dialog from showing one file's preview under another name.
                    _thumbnail.value = null
                }
            } finally {
                thumbnailsInFlight.remove(entity.id)
                _thumbnailLoading.value = false
            }
        }
    }

    /**
     * Hands a downloaded file to whatever app can display it.
     *
     * Android has no built-in image/video viewer reachable through an Intent, so
     * this is a chooser: the system shows the apps the user actually has. The URI
     * is a FileProvider one because a `file://` extra throws on targetSdk 24+.
     */
    fun openExternally(file: java.io.File) {
        val context = getApplication<Application>()
        val mime = android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(file.extension.lowercase())
            ?: "application/octet-stream"
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(
                android.content.Intent.createChooser(intent, "Open with").apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }.onFailure {
            _message.value = if (it is android.content.ActivityNotFoundException) {
                "No installed app can open this file"
            } else {
                it.message ?: "Could not open the file"
            }
        }
    }

    fun cancelTransfer(transfer: TransferEntity) {
        viewModelScope.launch {
            try {
                repository.cancelTransfer(transfer.id)
            } catch (t: Throwable) {
                _message.value = t.message ?: "Cancel failed"
            }
        }
    }

    fun retryTransfer(transfer: TransferEntity) {
        viewModelScope.launch {
            try {
                repository.retryTransfer(transfer) { }
            } catch (t: Throwable) {
                _message.value = t.message ?: "Retry failed"
            }
        }
    }

    fun clearFinishedTransfers() {
        viewModelScope.launch { repository.clearFinishedTransfers() }
    }

    /**
     * Runs [block] with busy/message bookkeeping.
     *
     * The return type is explicitly `Unit`: without it `fun x() = action(...)` would
     * infer `Job`, and those functions are handed to the UI as plain `() -> Unit`.
     */
    private inline fun action(errorPrefix: String, crossinline block: suspend () -> Unit): Unit {
        viewModelScope.launch {
            _busy.value = true
            try {
                block()
                _message.value = null
            } catch (t: Throwable) {
                _message.value = "$errorPrefix: ${t.message ?: t.javaClass.simpleName}"
            } finally {
                _busy.value = false
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        session.stop()
    }

    private companion object {
        /** Ceiling on cached grid thumbnails; ~40 KB each at the stored size. */
        const val MAX_GRID_THUMBNAILS = 240
    }
}
