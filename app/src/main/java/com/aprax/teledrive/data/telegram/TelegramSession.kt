package com.aprax.teledrive.data.telegram

import android.content.Context
import android.util.Log
import com.aprax.teledrive.BuildConfig
import com.aprax.teledrive.data.local.DriveFileEntity
import com.aprax.teledrive.data.local.TransferDirection
import com.aprax.teledrive.data.local.TransferEntity
import com.aprax.teledrive.data.local.TransferState
import com.aprax.teledrive.security.ChunkManifest
import com.aprax.teledrive.security.CryptoManager
import com.aprax.teledrive.security.FileEncryptor
import com.aprax.teledrive.security.FileEncryptor.Companion.toHex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Phase of the authorization flow exposed to the UI. */
sealed interface AuthState {
    data object Initializing : AuthState
    data object WaitPhoneNumber : AuthState
    data class WaitCode(val phone: String, val hint: String) : AuthState
    data class WaitPassword(val hint: String) : AuthState
    data class WaitRegistration(val termsOfService: String) : AuthState
    data object Ready : AuthState
    data object LoggingOut : AuthState
    data object Closed : AuthState
    data class Error(val message: String) : AuthState
}

/** Phase of the storage-channel setup exposed to the UI. */
sealed interface StorageState {
    data object Unknown : StorageState
    data object NeedsDecision : StorageState
    data class Ready(val chatId: Long, val title: String) : StorageState
    data class Error(val message: String) : StorageState
}

/**
 * Progress emitted while a transfer is running.
 */
data class TransferProgress(
    val transferId: String,
    val fileName: String,
    val direction: String,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val partIndex: Int,
    val partCount: Int
)

/**
 * The single TDLib owner for the process.
 *
 * Responsibilities:
 *  - own the native `org.drinkless.tdlib.Client` (raw, so no ktx arity guessing),
 *  - drive the asynchronous authorization state machine (phone / code / password /
 *    registration) and keep the session persisted on disk,
 *  - create or locate the private storage channel after explicit user action,
 *  - upload files (chunked for large files), download them back, delete and rename.
 *
 * TDLib persists its own session database in `[workDir]/tdlib`, so the user only
 * logs in once; a restart resumes straight to [AuthState.Ready].
 */
class TelegramSession(
    private val context: Context,
    private val crypto: CryptoManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences("teledrive_session", Context.MODE_PRIVATE)

    private val _authState = MutableStateFlow<AuthState>(AuthState.Initializing)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    private val _storageState = MutableStateFlow<StorageState>(StorageState.Unknown)
    val storageState: StateFlow<StorageState> = _storageState.asStateFlow()

    private val _progress = MutableSharedFlow<TransferProgress>(extraBufferCapacity = 256)
    val progress: SharedFlow<TransferProgress> = _progress.asSharedFlow()

    /** Fired for each [TransferEntity] change so the repository can persist it. */
    private val _transferUpdates = MutableSharedFlow<TransferEntity>(extraBufferCapacity = 256)
    val transferUpdates: SharedFlow<TransferEntity> = _transferUpdates.asSharedFlow()

    private lateinit var client: Client
    @Volatile private var started = false

    // Pending request callbacks keyed by our own request id.
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<TdApi.Object>>()
    private val requestIds = AtomicLong(1)

    // Files currently being uploaded/downloaded, for progress + cancel.
    private val uploadJobs = ConcurrentHashMap<String, UploadHandle>()
    private val downloadJobs = ConcurrentHashMap<String, DownloadHandle>()
    private val fileIndex = ConcurrentHashMap<Int, String>() // tdlib fileId -> drive file id

    private val sendMutex = Mutex()

    private class UploadHandle(
        var fileId: Int,
        val cancel: () -> Unit
    )

    private class DownloadHandle(
        var fileId: Int,
        val cancel: () -> Unit
    )

    // ---------------------------------------------------------------- lifecycle

    fun start() {
        if (started) return
        started = true
        // Raw low-level client. ktx's TdClient is intentionally not used so the
        // build cannot break on a wrapper API change.
        client = Client.create(
            { update -> onUpdate(update) },
            { t -> Log.w(TAG, "update exception", t) },
            { t -> Log.w(TAG, "default exception", t) }
        )
        val box = Client.execute(TdApi.SetLogVerbosityLevel(if (BuildConfig.DEBUG) 2 else 1))
        @Suppress("UNUSED_EXPRESSION") box
        // The low-level client does not call SetTdlibParameters; we must.
        scope.launch { sendParameters() }
    }

    private suspend fun sendParameters() {
        val base = File(context.filesDir, "tdlib").apply { mkdirs() }
        File(base, "files").mkdirs()
        val key = crypto.rawDataKey(prefs)
        val params = Td.fn(
            "SetTdlibParameters",
            "useTestDc" to false,
            "databaseDirectory" to base.absolutePath,
            "filesDirectory" to File(base, "files").absolutePath,
            "databaseEncryptionKey" to key,
            "useFileDatabase" to true,
            "useChatInfoDatabase" to true,
            "useMessageDatabase" to true,
            "useSecretChats" to false,
            "apiId" to apiId(),
            "apiHash" to BuildConfig.TELEGRAM_API_HASH,
            "systemLanguageCode" to "en",
            "deviceModel" to ("${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}").trim(),
            "systemVersion" to android.os.Build.VERSION.RELEASE,
            "applicationVersion" to BuildConfig.VERSION_NAME
        )
        runCatching { send(params) }.onFailure {
            _authState.value = AuthState.Error("TDLib init failed: ${it.message}")
        }
        startKeepAlive()
    }

    /** Re-applies parameters periodically if the client reports it needs them. */
    private fun startKeepAlive() {
        scope.launch {
            while (true) {
                delay(KEEP_ALIVE_MS)
                val state = _authState.value
                if (state is AuthState.WaitPhoneNumber || state is AuthState.Initializing) {
                    runCatching { send(Td.fn("SetTdlibParameters")) }
                }
            }
        }
    }

    fun stop() {
        runCatching { client.send(TdApi.Close(), null, null) }
        started = false
    }

    private fun apiId(): Int = BuildConfig.TELEGRAM_API_ID.toIntOrNull() ?: 0

    // ------------------------------------------------------------ request plumbing

    private suspend fun send(function: TdApi.Function<*>): TdApi.Object = withContext(Dispatchers.IO) {
        val id = requestIds.incrementAndGet()
        val deferred = CompletableDeferred<TdApi.Object>()
        pending[id] = deferred
        deferred.invokeOnCompletion { pending.remove(id) }
        try {
            @Suppress("UNCHECKED_CAST")
            client.send(function as TdApi.Function<out TdApi.Object>, { result ->
                if (result is TdApi.Error) {
                    deferred.completeExceptionally(TdException(result.code, result.message))
                } else {
                    deferred.complete(result)
                }
            })
        } catch (t: Throwable) {
            pending.remove(id)
            deferred.completeExceptionally(t)
        }
        deferred.await()
    }

    private suspend fun send(name: String, vararg fields: Pair<String, Any?>): TdApi.Object =
        send(Td.fn(name, *fields))

    // ------------------------------------------------------------------ updates

    private fun onUpdate(update: TdApi.Object) {
        when (update) {
            is TdApi.UpdateAuthorizationState -> handleAuth(update.authorizationState)
            is TdApi.UpdateFile -> handleFile(update.file)
            is TdApi.UpdateNewChat -> handleNewChat(update.chat)
            is TdApi.UpdateConnectionState -> Unit
            else -> Unit
        }
    }

    private fun handleAuth(state: TdApi.AuthorizationState) {
        _authState.value = when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                scope.launch { runCatching { send(Td.fn("SetTdlibParameters")) } }
                AuthState.Initializing
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> AuthState.WaitPhoneNumber
            is TdApi.AuthorizationStateWaitCode -> {
                val info = state.codeInfo
                AuthState.WaitCode(info?.phoneNumber ?: "", codeHint(info))
            }
            is TdApi.AuthorizationStateWaitPassword -> AuthState.WaitPassword(state.passwordHint ?: "")
            is TdApi.AuthorizationStateWaitRegistration -> AuthState.WaitRegistration(
                state.termsOfService?.text?.text ?: ""
            )
            is TdApi.AuthorizationStateReady -> {
                scope.launch { onAuthorized() }
                AuthState.Ready
            }
            is TdApi.AuthorizationStateLoggingOut -> AuthState.LoggingOut
            is TdApi.AuthorizationStateClosed -> AuthState.Closed
            else -> _authState.value
        }
    }

    private fun codeHint(info: TdApi.AuthenticationCodeInfo?): String = when (info?.type) {
        is TdApi.AuthenticationCodeTypeSms -> "Enter the code we sent by SMS"
        is TdApi.AuthenticationCodeTypeCall -> "Enter the code we sent in the call"
        is TdApi.AuthenticationCodeTypeFlashCall -> "Answer the flash call to get the code"
        is TdApi.AuthenticationCodeTypeMissedCall -> "Missed call code"
        else -> "Enter the code Telegram sent you"
    }

    private fun handleNewChat(chat: TdApi.Chat) {
        if (chat.title == STORAGE_TITLE) {
            _storageState.value = StorageState.Ready(chat.id, chat.title)
            prefs.edit().putLong(PREF_STORAGE_CHAT_ID, chat.id).apply()
        }
    }

    private suspend fun onAuthorized() {
        // Resolve or create the storage channel, unless the user already stored one.
        val storedId = prefs.getLong(PREF_STORAGE_CHAT_ID, 0L)
        if (storedId != 0L) {
            val ok = runCatching { send("GetChat", "chatId" to storedId) }.isSuccess
            if (ok) {
                _storageState.value = StorageState.Ready(storedId, STORAGE_TITLE)
                return
            }
        }
        runCatching { findStorageChannel() }.getOrNull()?.let { chatId ->
            prefs.edit().putLong(PREF_STORAGE_CHAT_ID, chatId).apply()
            _storageState.value = StorageState.Ready(chatId, STORAGE_TITLE)
        } ?: run {
            _storageState.value = StorageState.NeedsDecision
        }
    }

    // -------------------------------------------------------------------- login

    fun submitPhoneNumber(phone: String) = scope.launch {
        runCatching {
            val settings = Td.new("PhoneNumberAuthenticationSettings").also {
                Td.set(it, "allowFlashCall", false)
                Td.set(it, "allowMissedCall", true)
                Td.set(it, "isCurrentPhoneNumber", false)
                Td.set(it, "hasUnknownPhoneNumber", false)
                Td.set(it, "allowSmsRetrieverApi", false)
            }
            send("SetAuthenticationPhoneNumber", "phoneNumber" to phone, "settings" to settings)
        }.onFailure { _authState.value = AuthState.Error(it.message ?: "Could not send code") }
    }

    fun submitCode(code: String) = scope.launch {
        runCatching {
            send("CheckAuthenticationCode", "code" to code, "firstName" to "", "lastName" to "")
        }.onFailure { _authState.value = AuthState.Error(it.message ?: "Invalid code") }
    }

    fun submitPassword(password: String) = scope.launch {
        runCatching {
            send("CheckAuthenticationPassword", "password" to password)
        }.onFailure { _authState.value = AuthState.Error(it.message ?: "Invalid password") }
    }

    fun registerUser(firstName: String, lastName: String) = scope.launch {
        runCatching {
            send("RegisterUser", "firstName" to firstName, "lastName" to lastName, "disableNotification" to false)
        }.onFailure { _authState.value = AuthState.Error(it.message ?: "Registration failed") }
    }

    fun logout() = scope.launch {
        prefs.edit().remove(PREF_STORAGE_CHAT_ID).apply()
        _storageState.value = StorageState.Unknown
        runCatching { send("LogOut") }
            .onFailure { _authState.value = AuthState.Error(it.message ?: "Logout failed") }
    }

    // ------------------------------------------------------------------ storage

    private suspend fun findStorageChannel(): Long? {
        runCatching { send("LoadChats", "chatList" to Td.new("ChatListMain"), "limit" to 200) }
        val chats = runCatching { send("GetChats", "chatList" to Td.new("ChatListMain"), "limit" to 200) }
            .getOrNull() ?: return null
        val ids = Td.get(chats, "chatIds") as? LongArray ?: return null
        for (id in ids) {
            val chat = runCatching { send("GetChat", "chatId" to id) }.getOrNull() ?: continue
            if (Td.getString(chat, "title") == STORAGE_TITLE) return id
        }
        return null
    }

    /** Creates the private storage channel. Only ever called after user confirmation. */
    fun createStorageChannel() = scope.launch {
        runCatching {
            val chat = send(
                "CreateNewSupergroupChat",
                "title" to STORAGE_TITLE,
                "isForum" to false,
                "isChannel" to true,
                "description" to "Private storage channel for TeleDrive - Aprax. Do not delete.",
                "location" to null,
                "messageAutoDeleteTime" to 0,
                "forImport" to false
            )
            val chatId = Td.getLong(chat, "id")
            prefs.edit().putLong(PREF_STORAGE_CHAT_ID, chatId).apply()
            _storageState.value = StorageState.Ready(chatId, STORAGE_TITLE)
        }.onFailure {
            _storageState.value = StorageState.Error(it.message ?: "Could not create the storage channel")
        }
    }

    /** Uses an existing channel the user already has (manual pick, by title or id). */
    fun useExistingChannel(chatId: Long) = scope.launch {
        runCatching { send("GetChat", "chatId" to chatId) }
            .onSuccess {
                prefs.edit().putLong(PREF_STORAGE_CHAT_ID, chatId).apply()
                _storageState.value = StorageState.Ready(chatId, STORAGE_TITLE)
            }
            .onFailure { _storageState.value = StorageState.Error(it.message ?: "Channel not found") }
    }

    // ------------------------------------------------------------------ uploads

    /**
     * Uploads [localFile]. Files larger than [CHUNK_THRESHOLD] are split into
     * ordered parts so the individual parts stay within Telegram's per-file limit.
     * When [encrypt] is true the bytes are encrypted first.
     */
    fun upload(localFile: File, mimeType: String, encrypt: Boolean): String {
        val id = UUID.randomUUID().toString()
        scope.launch {
            val job = scope.launch { runUpload(id, localFile, mimeType, encrypt) }
            uploadJobs[id] = UploadHandle(0, { job.cancel() })
        }
        return id
    }

    fun cancelUpload(transferId: String) {
        uploadJobs[transferId]?.cancel?.invoke()
        uploadJobs.remove(transferId)
        emitState(transferId, TransferState.CANCELLED, null)
    }

    private suspend fun runUpload(id: String, localFile: File, mimeType: String, encrypt: Boolean) {
        val start = System.currentTimeMillis()
        emitState(id, TransferState.RUNNING, null, fileName = localFile.name, total = localFile.length(), createdAt = start)
        try {
            val work = File(context.cacheDir, "td_upload_$id").apply { mkdirs() }
            val chatId = requireStorageChatId()

            // 1. Optionally encrypt into a staging file.
            var payload = localFile
            var plainSha = ""
            if (encrypt) {
                val enc = File(work, localFile.name + ".tdr")
                val key = crypto.dataKey(prefs)
                plainSha = FileEncryptor(crypto, key).encrypt(localFile, enc)
                payload = enc
            }

            // 2. Split into parts if needed.
            val parts = split(payload, work)

            // 3. Upload each part, capturing message ids, then rewrite captions
            //    with the final manifest.
            val manifestParts = ArrayList<ChunkManifest.Part>(parts.size)
            var uploaded = 0L
            parts.forEachIndexed { index, part ->
                val partSha = if (index == 0 && !encrypt) sha256(part) else sha256(part)
                val captionJson = ChunkManifest(
                    fileId = id,
                    originalName = localFile.name,
                    mimeType = mimeType,
                    originalSize = localFile.length(),
                    sha256 = "",
                    encrypted = encrypt,
                    parts = emptyList(),
                    createdAtEpochMs = start
                )
                val message = sendUpload(chatId, part, mimeType, ChunkManifest.encodeCaption(captionJson))
                val messageId = Td.getLong(message, "id")
                manifestParts.add(ChunkManifest.Part(index, messageId, part.length(), partSha))
                uploaded += part.length()
                _progress.tryEmit(
                    TransferProgress(id, localFile.name, TransferDirection.UPLOAD, uploaded, payload.length(), index + 1, parts.size)
                )
                emitState(id, TransferState.RUNNING, null, bytes = uploaded, fileName = localFile.name, total = payload.length(), createdAt = start)
            }

            // 4. Write the final manifest into every part caption.
            val manifest = ChunkManifest(
                fileId = id,
                originalName = localFile.name,
                mimeType = mimeType,
                originalSize = localFile.length(),
                sha256 = if (encrypt) plainSha else sha256(localFile),
                encrypted = encrypt,
                parts = manifestParts,
                createdAtEpochMs = start
            )
            val caption = ChunkManifest.encodeCaption(manifest)
            for (p in manifestParts) {
                runCatching {
                    send(
                        "EditMessageCaption",
                        "chatId" to chatId,
                        "messageId" to p.messageId,
                        "replyMarkup" to null,
                        "caption" to Td.fn("FormattedText", "text" to caption, "entities" to emptyArray<TdApi.TextEntity>()),
                        "showCaptionAboveMedia" to false
                    )
                }
            }

            emitFile(id, manifest, chatId)
            emitState(id, TransferState.COMPLETED, null, bytes = payload.length(), fileName = localFile.name, total = payload.length(), createdAt = start)

            work.deleteRecursively()
            if (payload !== localFile) payload.delete()
        } catch (t: Throwable) {
            emitState(id, TransferState.FAILED, t.message ?: "Upload failed", fileName = localFile.name, createdAt = start)
        } finally {
            uploadJobs.remove(id)
        }
    }

    private suspend fun sendUpload(chatId: Long, file: File, mimeType: String, caption: String): TdApi.Object {
        val local = Td.fn("InputFileLocal", "path" to file.absolutePath)
        val text = Td.fn("FormattedText", "text" to caption, "entities" to emptyArray<TdApi.TextEntity>())
        val doc = Td.fn(
            "InputMessageDocument",
            "document" to local,
            "thumbnail" to null,
            "disableContentTypeDetection" to true,
            "caption" to text
        )
        val message = send(
            "SendMessage",
            "chatId" to chatId,
            "topicId" to null,
            "replyTo" to null,
            "options" to null,
            "replyMarkup" to null,
            "inputMessageContent" to doc
        )
        return message
    }

    // ---------------------------------------------------------------- downloads

    fun download(driveFile: DriveFileEntity, destination: File): String {
        val id = UUID.randomUUID().toString()
        scope.launch {
            val job = scope.launch { runDownload(id, driveFile, destination) }
            downloadJobs[id] = DownloadHandle(0, { job.cancel() })
        }
        return id
    }

    fun cancelDownload(transferId: String) {
        downloadJobs[transferId]?.cancel?.invoke()
        downloadJobs.remove(transferId)
        emitState(transferId, TransferState.CANCELLED, null)
    }

    private suspend fun runDownload(id: String, driveFile: DriveFileEntity, destination: File) {
        val start = System.currentTimeMillis()
        emitState(id, TransferState.RUNNING, null, fileName = driveFile.name, total = driveFile.sizeBytes, createdAt = start)
        try {
            val manifest = readManifest(driveFile)
            val work = File(context.cacheDir, "td_download_$id").apply { mkdirs() }
            val assembled = File(work, "assembled.bin")
            assembled.outputStream().use { out ->
                var written = 0L
                manifest.parts.forEachIndexed { index, part ->
                    val partFile = downloadPart(driveFile.telegramChatId, part.messageId, index, id, written, manifest)
                    partFile.inputStream().use { it.copyTo(out) }
                    written += partFile.length()
                    _progress.tryEmit(
                        TransferProgress(id, driveFile.name, TransferDirection.DOWNLOAD, written, manifest.originalSize, index + 1, manifest.parts.size)
                    )
                    emitState(id, TransferState.RUNNING, null, bytes = written, fileName = driveFile.name, total = manifest.originalSize, createdAt = start)
                }
            }

            if (manifest.encrypted) {
                val key = crypto.dataKey(prefs)
                FileEncryptor(crypto, key).decrypt(assembled, destination, manifest.sha256)
            } else {
                assembled.copyTo(destination, overwrite = true)
            }
            work.deleteRecursively()
            emitState(id, TransferState.COMPLETED, null, bytes = destination.length(), fileName = driveFile.name, total = destination.length(), createdAt = start)
        } catch (t: Throwable) {
            emitState(id, TransferState.FAILED, t.message ?: "Download failed", fileName = driveFile.name, createdAt = start)
        } finally {
            downloadJobs.remove(id)
        }
    }

    private suspend fun downloadPart(
        chatId: Long,
        messageId: Long,
        index: Int,
        transferId: String,
        alreadyBytes: Long,
        manifest: ChunkManifest
    ): File {
        val message = send("GetMessage", "chatId" to chatId, "messageId" to messageId)
        val doc = Td.get(message, "content").let {
            if (it is TdApi.MessageDocument) it.document else null
        } ?: error("Message $messageId no longer contains a document")

        val tdFileId = Td.getInt(Td.get(doc, "document") ?: doc, "id")
        fileIndex[tdFileId] = transferId
        val file = send("DownloadFile", "fileId" to tdFileId, "priority" to 16, "offset" to 0L, "limit" to 0L, "synchronous" to false)

        // Wait until the local file is complete (progress arrives via UpdateFile).
        val localPath = awaitLocalFile(tdFileId)
        return File(localPath)
    }

    private val downloads = ConcurrentHashMap<Int, CompletableDeferred<String>>()

    private suspend fun awaitLocalFile(fileId: Int): String {
        val deferred = CompletableDeferred<String>()
        downloads[fileId] = deferred
        // Kick/verify the download.
        runCatching { send("DownloadFile", "fileId" to fileId, "priority" to 16, "offset" to 0L, "limit" to 0L, "synchronous" to false) }
        val path = deferred.await()
        downloads.remove(fileId)
        return path
    }

    private fun handleFile(file: TdApi.File) {
        val path = file.local?.path
        if (!file.local.isDownloadingCompleted || path.isNullOrBlank()) return
        downloads.remove(file.id)?.complete(path)
        // Update progress for an active transfer.
        fileIndex[file.id]?.let { transferId ->
            _progress.tryEmit(
                TransferProgress(transferId, "", TransferDirection.DOWNLOAD, file.local.downloadedSize, file.expectedSize, 0, 0)
            )
        }
    }

    // ----------------------------------------------------------- delete / rename

    suspend fun deleteFile(driveFile: DriveFileEntity) {
        val ids = driveFile.telegramMessageIds.split(",").mapNotNull { it.trim().toLongOrNull() }.toLongArray()
        if (ids.isNotEmpty()) {
            runCatching {
                send("DeleteMessages", "chatId" to driveFile.telegramChatId, "messageIds" to ids, "revoke" to true)
            }
        }
    }

    suspend fun renameFile(driveFile: DriveFileEntity, newName: String) {
        val manifest = readManifest(driveFile).copy(originalName = newName)
        val caption = ChunkManifest.encodeCaption(manifest)
        val ids = driveFile.telegramMessageIds.split(",").mapNotNull { it.trim().toLongOrNull() }
        for (messageId in ids) {
            runCatching {
                send(
                    "EditMessageCaption",
                    "chatId" to driveFile.telegramChatId,
                    "messageId" to messageId,
                    "replyMarkup" to null,
                    "caption" to Td.fn("FormattedText", "text" to caption, "entities" to emptyArray<TdApi.TextEntity>()),
                    "showCaptionAboveMedia" to false
                )
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private suspend fun readManifest(driveFile: DriveFileEntity): ChunkManifest {
        // Prefer the locally cached manifest; rebuild from a message caption otherwise.
        cachedManifests[driveFile.id]?.let { return it }
        val firstId = driveFile.telegramMessageIds.split(",").firstOrNull()?.trim()?.toLongOrNull()
            ?: error("No message ids for ${driveFile.name}")
        val message = send("GetMessage", "chatId" to driveFile.telegramChatId, "messageId" to firstId)
        val content = Td.get(message, "content")
        val caption = when (content) {
            is TdApi.MessageDocument -> content.caption?.text
            is TdApi.MessageText -> content.text?.text
            else -> null
        }
        return ChunkManifest.parseCaption(caption)
            ?: error("Stored file manifest is missing or unreadable")
    }

    private val cachedManifests = ConcurrentHashMap<String, ChunkManifest>()

    private fun emitFile(transferId: String, manifest: ChunkManifest, chatId: Long) {
        cachedManifests[transferId] = manifest
        val entity = DriveFileEntity(
            id = manifest.fileId,
            name = manifest.originalName,
            mimeType = manifest.mimeType,
            sizeBytes = manifest.originalSize,
            telegramChatId = chatId,
            telegramMessageIds = manifest.parts.joinToString(",") { it.messageId.toString() },
            sha256 = manifest.sha256,
            parentFolderId = null,
            isEncrypted = manifest.encrypted,
            chunkCount = manifest.chunkCount,
            remoteUniqueId = null,
            createdAt = manifest.createdAtEpochMs,
            updatedAt = System.currentTimeMillis()
        )
        _fileUpdates.tryEmit(entity)
    }

    private val _fileUpdates = MutableSharedFlow<DriveFileEntity>(extraBufferCapacity = 256)
    val fileUpdates: SharedFlow<DriveFileEntity> = _fileUpdates.asSharedFlow()

    private fun emitState(
        id: String,
        state: String,
        error: String?,
        bytes: Long = 0L,
        fileName: String = "",
        total: Long = 0L,
        createdAt: Long = System.currentTimeMillis()
    ) {
        val entity = TransferEntity(
            id = id,
            fileName = fileName,
            direction = currentDirection(id),
            state = state,
            bytesTransferred = bytes,
            totalBytes = total,
            driveFileId = null,
            errorMessage = error,
            createdAt = createdAt,
            updatedAt = System.currentTimeMillis()
        )
        _transferUpdates.tryEmit(entity)
    }

    private fun currentDirection(id: String): String =
        if (downloadJobs.containsKey(id)) TransferDirection.DOWNLOAD else TransferDirection.UPLOAD

    private suspend fun requireStorageChatId(): Long {
        val ready = _storageState.value as? StorageState.Ready
            ?: throw IllegalStateException("Storage channel is not ready")
        return ready.chatId
    }

    /** Splits [payload] into part files no larger than [CHUNK_SIZE]. */
    private fun split(payload: File, workDir: File): List<File> {
        if (payload.length() <= CHUNK_THRESHOLD) return listOf(payload)
        val parts = ArrayList<File>()
        payload.inputStream().use { input ->
            var index = 0
            while (true) {
                val part = File(workDir, "part_%04d.bin".format(index))
                var written = 0L
                part.outputStream().use { out ->
                    val buffer = ByteArray(DEFAULT_BUFFER)
                    while (written < CHUNK_SIZE) {
                        val read = input.read(buffer, 0, minOf(buffer.size.toLong(), CHUNK_SIZE - written).toInt())
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        written += read
                    }
                }
                if (written == 0L) {
                    part.delete()
                    break
                }
                parts.add(part)
                index++
                if (written < CHUNK_SIZE) break
            }
        }
        return parts
    }

    private fun sha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(DEFAULT_BUFFER)
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    companion object {
        private const val TAG = "TelegramSession"
        const val STORAGE_TITLE = "TeleDrive - Aprax Storage"
        private const val PREF_STORAGE_CHAT_ID = "storage_chat_id"
        private const val KEEP_ALIVE_MS = 15_000L
        private const val DEFAULT_BUFFER = 1 shl 20 // 1 MiB
        /** Files up to this size are a single Telegram message. */
        private const val CHUNK_THRESHOLD = 1_500L * 1024 * 1024
        /** Maximum size of one Telegram part (server hard limit is 2 GB). */
        private const val CHUNK_SIZE = 1_500L * 1024 * 1024
    }
}

/** Error surfaced from TDLib. */
class TdException(val code: Int, detail: String) : Exception(detail) {
    // `Throwable.message` is nullable; keep the non-null cause for the getters.
    private val reason: String = detail
    val isFloodWait: Boolean get() = reason.startsWith("FLOOD_WAIT_")
    val floodWaitSeconds: Long
        get() = if (isFloodWait) reason.removePrefix("FLOOD_WAIT_").trim().toLongOrNull() ?: 0L else 0L
    val isUnauthorized: Boolean get() = code == 401
}
