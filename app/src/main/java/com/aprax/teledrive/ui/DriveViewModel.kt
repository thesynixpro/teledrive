package com.aprax.teledrive.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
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

    val transfers = repository.transfers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val totalSize = repository.totalSize
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val fileCount = repository.fileCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val progress: StateFlow<TransferProgress?> = repository.progress
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Transient user-facing message (validation errors, TDLib failures). */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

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

    // ---------------------------------------------------------------- storage

    fun createStorageChannel() = action("Could not create the storage channel") {
        repository.createStorageChannel()
    }

    fun useExistingChannel(chatId: Long) = action("Could not open that channel") {
        repository.useExistingChannel(chatId)
    }

    // --------------------------------------------------------------- transfers

    fun upload(uri: Uri, encrypt: Boolean) {
        viewModelScope.launch {
            _busy.value = true
            try {
                repository.uploadDocument(uri, encrypt) { /* persisted by repository */ }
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

    fun delete(entity: DriveFileEntity) {
        viewModelScope.launch {
            try {
                repository.deleteFile(entity)
            } catch (t: Throwable) {
                _message.value = t.message ?: "Delete failed"
            }
        }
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
}
