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
import com.aprax.teledrive.security.TelegramCredentials
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Phase of the authorization flow exposed to the UI. */
sealed interface AuthState {
    /** TDLib is starting or applying its parameters. */
    data object Initializing : AuthState
    /** Parameters missing/invalid: the app cannot talk to Telegram yet. */
    data class NotConfigured(val reason: String) : AuthState
    data object WaitPhoneNumber : AuthState
    data class WaitCode(val phone: String, val hint: String, val codeLength: Int) : AuthState
    data class WaitPassword(val hint: String) : AuthState
    data class WaitRegistration(val termsOfService: String) : AuthState
    /** Authorized and usable. Only set by TDLib's authorizationStateReady. */
    data object Ready : AuthState
    data object LoggingOut : AuthState
    data object Closed : AuthState
    data class Error(val message: String) : AuthState
}

/** A private channel found on the account that could be reused as storage. */
data class ChannelOption(val chatId: Long, val title: String, val memberCount: Int)

/** Phase of the storage-channel setup exposed to the UI. */
sealed interface StorageState {
    data object Unknown : StorageState
    /** Authorized, no storage bound yet. [existing] lists matching channels. */
    data class NeedsDecision(val existing: List<ChannelOption>) : StorageState
    data class Ready(val chatId: Long, val title: String) : StorageState
    data class Error(val message: String) : StorageState
}

/** Live network state straight from TDLib's updateConnectionState. */
data class ConnectionState(val label: String, val isConnected: Boolean)

/** Progress emitted while a transfer is running. */
data class TransferProgress(
    val transferId: String,
    val fileName: String,
    val direction: String,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val partIndex: Int,
    val partCount: Int
) {
    /** 0f..1f for a progress bar; 0 when the total is not known yet. */
    val fraction: Float
        get() = if (totalBytes > 0) (bytesTransferred.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

/**
 * The single TDLib owner for the process.
 *
 * Everything here is driven by real TDLib responses: authorization states come
 * from `updateAuthorizationState`, progress from `updateFile`, created chats from
 * `createNewSupergroupChat`. Nothing is simulated — if a request fails the
 * failure is reported to the UI as [AuthState.Error] / a thrown [TdException].
 *
 * TDLib persists its own session database in `filesDir/tdlib`, so the user logs
 * in once; later launches resume directly at [AuthState.Ready].
 */
class TelegramSession(
    private val context: Context,
    private val crypto: CryptoManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences("teledrive_session", Context.MODE_PRIVATE)

    /**
     * Telegram API credentials. Each user may enter their own on the device; those
     * values are Keystore-encrypted and take precedence over the build-time default.
     */
    private val credentials = TelegramCredentials(context, crypto)

    /** Where the credentials in use came from, for the Settings screen label. */
    private val _credentialSource = MutableStateFlow(
        TelegramCredentials.Resolved.Source.BUILD
    )
    val credentialSource: StateFlow<TelegramCredentials.Resolved.Source> =
        _credentialSource.asStateFlow()

    /** True when a usable pair exists right now (device or build). */
    private val _credentialsAvailable = MutableStateFlow(false)
    val credentialsAvailable: StateFlow<Boolean> = _credentialsAvailable.asStateFlow()

    private val _authState = MutableStateFlow<AuthState>(AuthState.Initializing)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    private val _storageState = MutableStateFlow<StorageState>(StorageState.Unknown)
    val storageState: StateFlow<StorageState> = _storageState.asStateFlow()

    private val _connection = MutableStateFlow(ConnectionState("Starting", false))
    val connection: StateFlow<ConnectionState> = _connection.asStateFlow()

    private val _profile = MutableStateFlow<Profile?>(null)
    val profile: StateFlow<Profile?> = _profile.asStateFlow()

    private val _progress = MutableSharedFlow<TransferProgress>(extraBufferCapacity = 256)
    val progress: SharedFlow<TransferProgress> = _progress.asSharedFlow()

    /** Every transfer state change, so the repository can persist it. */
    private val _transferUpdates = MutableSharedFlow<TransferEntity>(extraBufferCapacity = 256)
    val transferUpdates: SharedFlow<TransferEntity> = _transferUpdates.asSharedFlow()

    /** Every completed upload, so the repository can index it. */
    private val _fileUploaded = MutableSharedFlow<DriveFileEntity>(extraBufferCapacity = 64)
    val fileUploaded: SharedFlow<DriveFileEntity> = _fileUploaded.asSharedFlow()

    private var client: Client? = null
    @Volatile private var started = false
    @Volatile private var parametersSent = false

    /** Maps a local file path being uploaded to its transfer id, for progress. */
    private val uploadPathIndex = ConcurrentHashMap<String, String>()
    private val uploadFileIds = ConcurrentHashMap<String, Int>()
    private val running = ConcurrentHashMap<String, Boolean>()

    /**
     * Transfer ids the user cancelled. Kept separate from [running] so a cancel can
     * be told apart from a transfer that never started, and so retrying the same
     * transfer id works after a cancel.
     */
    private val cancelledTransfers = ConcurrentHashMap<String, Boolean>()

    data class Profile(val id: Long, val firstName: String, val lastName: String, val username: String, val phone: String) {
        val displayName: String get() = listOf(firstName, lastName).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "Telegram user" }
    }

    init {
        // Publish the credential state immediately so the UI can decide between the
        // sign-in form and the "add your API credentials" form before TDLib starts.
        val resolved = resolveCredentials()
        _credentialsAvailable.value = resolved != null
        _credentialSource.value = resolved?.source
            ?: TelegramCredentials.Resolved.Source.BUILD
    }

    // ---------------------------------------------------------------- lifecycle

    /**
     * Starts TDLib once per process. Safe to call from the UI on every recomposition
     * because [started] guards it.
     */
    fun start() {
        if (started) return
        started = true

        val resolved = resolveCredentials()
        if (resolved == null) {
            started = false
            _credentialsAvailable.value = false
            _authState.value = AuthState.NotConfigured(
                "Enter your Telegram API ID and API hash to continue. " +
                    "Get them from my.telegram.org → API development tools."
            )
            _connection.value = ConnectionState("Not configured", false)
            return
        }
        _credentialsAvailable.value = true
        _credentialSource.value = resolved.source

        try {
            val created = Client.create(
                { update -> onUpdate(update) },
                { t -> Log.w(TAG, "update handler threw", t) },
                { t -> Log.w(TAG, "result handler threw", t) }
            )
            client = created
            runCatching {
                Client.execute(Td.fn("SetLogVerbosityLevel", "newVerbosityLevel" to if (BuildConfig.DEBUG) 2 else 1))
            }
        } catch (t: Throwable) {
            Log.e(TAG, "TDLib failed to start", t)
            _authState.value = AuthState.Error("Could not start TDLib: ${t.message ?: t.javaClass.simpleName}")
            _connection.value = ConnectionState("Offline", false)
        }
    }

    /**
     * Sends setTdlibParameters. TDLib only accepts this in authorizationStateWaitTdlibParameters,
     * which is why it is triggered from [handleAuth] rather than from [start].
     */
    private suspend fun sendParameters() {
        if (parametersSent) return
        val resolved = resolveCredentials()
        if (resolved == null) {
            _authState.value = AuthState.NotConfigured(
                "Enter your Telegram API ID and API hash to continue."
            )
            return
        }
        val base = File(context.filesDir, "tdlib").apply { mkdirs() }
        val filesDir = File(base, "files").apply { mkdirs() }
        val key = crypto.rawDataKey(prefs)
        val fields: Array<Pair<String, Any?>> = arrayOf(
            "useTestDc" to false,
            "databaseDirectory" to base.absolutePath,
            "filesDirectory" to filesDir.absolutePath,
            "databaseEncryptionKey" to key,
            "useFileDatabase" to true,
            "useChatInfoDatabase" to true,
            "useMessageDatabase" to true,
            "useSecretChats" to false,
            "apiId" to resolved.apiId,
            "apiHash" to resolved.apiHash,
            "systemLanguageCode" to "en",
            "deviceModel" to deviceModel(),
            "systemVersion" to android.os.Build.VERSION.RELEASE.orEmpty(),
            "applicationVersion" to BuildConfig.VERSION_NAME
        )
        try {
            send(buildTdlibParameters(fields))
            parametersSent = true
        } catch (t: Throwable) {
            _authState.value = AuthState.Error(describe("TDLib initialization failed", t))
        }
    }

    /**
     * Newer TDLib schemas take the parameters as flat fields on setTdlibParameters;
     * older ones nest them in a `tdlibParameters` object. Both shapes are built so
     * the app keeps working across `io.github.tdlib-android:core` updates.
     */
    private fun buildTdlibParameters(fields: Array<Pair<String, Any?>>): TdApi.Function<*> {
        val flat = Td.new("SetTdlibParameters")
        var nested = false
        for (field in fields) {
            if (Td.setIfPresent(flat, field.first, field.second)) continue
            // Unknown flat field: the schema may use a nested parameters object.
            val holder = Td.newOrNull("TdlibParameters") ?: continue
            if (Td.setIfPresent(holder, field.first, field.second)) nested = true
        }
        if (nested) {
            Td.setIfPresent(flat, "parameters", holderOrNull(fields))
        }
        return flat as TdApi.Function<*>
    }

    private fun holderOrNull(fields: Array<Pair<String, Any?>>): Any? {
        val holder = Td.newOrNull("TdlibParameters") ?: return null
        for (field in fields) Td.setIfPresent(holder, field.first, field.second)
        return holder
    }

    /** Sends close and releases the native client. The room is fully torn down. */
    fun stop() {
        val current = client ?: return
        started = false
        parametersSent = false
        client = null
        runCatching { current.send(Td.fn("Close"), null) }
    }

    /**
     * Recovers from a fatal TDLib failure: drops the existing client and starts a
     * fresh one. Backs the "Try again" button, which previously had no handler.
     */
    fun restart() {
        val current = client
        started = false
        parametersSent = false
        client = null
        runCatching { current?.send(Td.fn("Close"), null) }

        downloadWaiters.values.forEach { it.cancel() }
        downloadWaiters.clear()
        downloadFileIds.clear()
        messageIdWaiters.values.forEach { it.cancel() }
        messageIdWaiters.clear()
        settledMessageIds.clear()
        uploadPathIndex.clear()
        uploadFileIds.clear()
        running.clear()
        cancelledTransfers.clear()

        _authState.value = AuthState.Initializing
        _connection.value = ConnectionState("Starting", false)
        _storageState.value = StorageState.Unknown
        _profile.value = null
        start()
    }

    // ------------------------------------------------------------ request plumbing

    /**
     * Sends a request and suspends until TDLib answers.
     *
     * @throws TdException when TDLib returns `TdApi.Error`.
     */
    suspend fun send(function: TdApi.Function<*>): TdApi.Object = withContext(Dispatchers.IO) {
        val active = client ?: throw TdException(500, "TDLib is not running")
        // The explicit type argument matters: without it the lambda body (which
        // ends in resumeWith -> Unit) would make this suspendCancellableCoroutine<Unit>
        // and the function would not return TdApi.Object.
        suspendCancellableCoroutine<TdApi.Object> { continuation ->
            try {
                @Suppress("UNCHECKED_CAST")
                active.send(function as TdApi.Function<TdApi.Object>) { result ->
                    if (result is TdApi.Error) {
                        continuation.resumeWith(
                            Result.failure(TdException(result.code, result.message))
                        )
                    } else {
                        continuation.resumeWith(Result.success(result))
                    }
                }
            } catch (t: Throwable) {
                continuation.resumeWith(Result.failure(t))
            }
        }
    }

    /** Named-field variant of [send]; unknown fields are skipped, not fatal. */
    suspend fun send(name: String, vararg fields: Pair<String, Any?>): TdApi.Object =
        send(Td.fn(name, *fields))

    private suspend inline fun <reified T : TdApi.Object> sendAs(
        name: String,
        vararg fields: Pair<String, Any?>
    ): T {
        val result = send(name, *fields)
        return result as? T
            ?: throw TdException(500, "$name returned ${result.javaClass.simpleName}, expected ${T::class.java.simpleName}")
    }

    // ------------------------------------------------------------------ updates

    private fun onUpdate(update: TdApi.Object) {
        when (update) {
            is TdApi.UpdateAuthorizationState -> handleAuth(update.authorizationState)
            is TdApi.UpdateConnectionState -> handleConnection(update.state)
            is TdApi.UpdateFile -> handleFile(update.file)
            is TdApi.UpdateMessageSendSucceeded -> handleMessageSent(update)
            is TdApi.UpdateMessageSendFailed -> handleMessageFailed(update)
            else -> Unit
        }
    }

    /**
     * Records the permanent id of a message that just finished sending.
     *
     * Everything we send is a document, so the id swap is the only thing needed;
     * the caption written at send time is already final.
     */
    private fun handleMessageSent(update: TdApi.UpdateMessageSendSucceeded) {
        val temporary = Td.getLong(update, "oldMessageId")
        val permanent = Td.getLong(update.message, "id")
        if (temporary == 0L || permanent == 0L) return
        settledMessageIds[temporary] = permanent
        messageIdWaiters.remove(temporary)?.complete(permanent)
    }

    /** Fails any waiters for a message Telegram refused to accept. */
    private fun handleMessageFailed(update: TdApi.UpdateMessageSendFailed) {
        val temporary = Td.getLong(update, "oldMessageId")
        val error = Td.getObject(update, "error")
        val text = error?.let { Td.getString(it, "message") }.orEmpty().ifBlank { "send failed" }
        messageIdWaiters.remove(temporary)?.completeExceptionally(
            TdException(error?.let { Td.getInt(it, "code") } ?: 400, text)
        )
    }

    /**
     * Waits for the permanent id of a just-sent message.
     *
     * TDLib always assigns a temporary id first and swaps it once the upload is
     * done. Falling back to [temporary] is only a safety net: persisting a
     * temporary id makes the reply unfetchable later.
     */
    private suspend fun awaitMessageId(temporary: Long, timeoutMs: Long): Long {
        settledMessageIds.remove(temporary)?.let { return it }
        val waiter = kotlinx.coroutines.CompletableDeferred<Long>()
        messageIdWaiters[temporary] = waiter
        @Suppress("UNCHECKED_CAST")
        return withTimeoutOrNull(timeoutMs) { waiter.await() }
            ?: temporary
    }

    private fun handleConnection(state: TdApi.ConnectionState) {
        _connection.value = when (state) {
            is TdApi.ConnectionStateReady -> ConnectionState("Connected", true)
            is TdApi.ConnectionStateConnecting -> ConnectionState("Connecting…", false)
            is TdApi.ConnectionStateConnectingToProxy -> ConnectionState("Connecting to proxy…", false)
            is TdApi.ConnectionStateUpdating -> ConnectionState("Updating…", true)
            is TdApi.ConnectionStateWaitingForNetwork -> ConnectionState("Waiting for network", false)
            else -> ConnectionState("Connecting…", false)
        }
    }

    private fun handleAuth(state: TdApi.AuthorizationState) {
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                _authState.value = AuthState.Initializing
                scope.launch { sendParameters() }
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                _authState.value = AuthState.WaitPhoneNumber
            }
            is TdApi.AuthorizationStateWaitCode -> {
                val info = Td.getObject(state, "codeInfo")
                val type = info?.let { Td.getObject(it, "type") }
                _authState.value = AuthState.WaitCode(
                    phone = info?.let { Td.getString(it, "phoneNumber") } ?: prefs.getString(PREF_PHONE, "").orEmpty(),
                    hint = codeHint(type),
                    // AuthenticationCodeInfo itself has no codeLength field; the
                    // length lives on its `type` (AuthenticationCodeType*). Fall
                    // back to 5 when the schema does not expose it.
                    codeLength = type?.let { Td.getInt(it, "length") }?.takeIf { it > 0 } ?: 5
                )
            }
            is TdApi.AuthorizationStateWaitPassword -> {
                val hint = Td.getString(state, "passwordHint").orEmpty()
                _authState.value = AuthState.WaitPassword(hint)
            }
            is TdApi.AuthorizationStateWaitRegistration -> {
                val terms = Td.getObject(state, "termsOfService")
                val text = terms?.let { Td.getObject(it, "text") }?.let { Td.getString(it, "text") }
                _authState.value = AuthState.WaitRegistration(text.orEmpty())
            }
            is TdApi.AuthorizationStateReady -> {
                _authState.value = AuthState.Ready
                scope.launch { onAuthorized() }
            }
            is TdApi.AuthorizationStateLoggingOut -> _authState.value = AuthState.LoggingOut
            is TdApi.AuthorizationStateClosing -> _authState.value = AuthState.Closed
            is TdApi.AuthorizationStateClosed -> {
                _authState.value = AuthState.Closed
                _storageState.value = StorageState.Unknown
                _profile.value = null
            }
            else -> {
                // States this build does not handle (email login, payment, etc.)
                val name = state.javaClass.simpleName.removePrefix("AuthorizationState")
                _authState.value = AuthState.Error(
                    "This account requires an unimplemented Telegram step: $name"
                )
            }
        }
    }

    private fun codeHint(type: Any?): String = when (type?.javaClass?.simpleName) {
        "AuthenticationCodeTypeSms" -> "Enter the code from the SMS"
        "AuthenticationCodeTypeCall" -> "Enter the code from the automated call"
        "AuthenticationCodeTypeFlashCall" -> "Answer the incoming call and type the number shown"
        "AuthenticationCodeTypeMissedCall" -> "Enter the last digits of the missed call"
        "AuthenticationCodeTypeFragment" -> "Open Fragment and confirm the code"
        "AuthenticationCodeTypeFirebaseAndroid" -> "Enter the app verification code"
        else -> "Enter the code Telegram sent you"
    }

    private suspend fun onAuthorized() {
        fetchProfile()
        waitForStorage()
    }

    private suspend fun fetchProfile() {
        runCatching { sendAs<TdApi.User>("GetMe") }.onSuccess { user ->
            _profile.value = Profile(
                id = user.id,
                firstName = Td.getString(user, "firstName").orEmpty(),
                lastName = Td.getString(user, "lastName").orEmpty(),
                username = Td.getString(user, "username").orEmpty(),
                phone = Td.getString(user, "phoneNumber").orEmpty()
            )
        }.onFailure { Log.w(TAG, "getMe failed", it) }
    }

    // ------------------------------------------------------------- auth actions

    /** Step 1: submits the phone number. TDLib then moves to WaitCode/WaitPassword. */
    suspend fun submitPhoneNumber(rawPhone: String) {
        val phone = normalizePhone(rawPhone)
        require(phone.length > 3) { "Enter a valid phone number in international format" }
        prefs.edit().putString(PREF_PHONE, phone).apply()
        val settings = Td.obj(
            "PhoneNumberAuthenticationSettings",
            "allowFlashCall" to false,
            "allowMissedCall" to false,
            "isCurrentPhoneNumber" to false,
            "hasUnknownPhoneNumber" to false,
            "allowSmsRetrieverApi" to false
        )
        send("SetAuthenticationPhoneNumber", "phoneNumber" to phone, "settings" to settings)
    }

    /** Step 2: submits the login code. The state machine handles what happens next. */
    suspend fun submitCode(code: String) {
        require(code.isNotBlank()) { "Enter the code" }
        send(
            "CheckAuthenticationCode",
            "code" to code.trim(),
            "firstName" to "",
            "lastName" to ""
        )
    }

    /** Step 3 (optional): submits the Two-Step Verification cloud password. */
    suspend fun submitPassword(password: String) {
        require(password.isNotEmpty()) { "Enter your password" }
        send("CheckAuthenticationPassword", "password" to password)
    }

    /** Used when Telegram asks a brand-new account to complete registration. */
    suspend fun submitRegistration(firstName: String, lastName: String) {
        require(firstName.isNotBlank()) { "First name is required" }
        send(
            "RegisterUser",
            "firstName" to firstName.trim(),
            "lastName" to lastName.trim(),
            "disableNotification" to false
        )
    }

    /**
     * Logs out: TDLib destroys the server-side session and wipes the local database,
     * so the next launch starts again at WaitPhoneNumber.
     */
    suspend fun logOut() {
        runCatching { send("LogOut") }
        prefs.edit()
            .remove(PREF_STORAGE_CHAT_ID)
            .remove(PREF_STORAGE_TITLE)
            .remove(PREF_PHONE)
            .apply()
        _storageState.value = StorageState.Unknown
        _profile.value = null
    }

    // -------------------------------------------------- storage channel handling

    /**
     * Looks for a usable private channel. Called after login only; it never creates
     * anything, it just decides between "bind existing" and "ask the user".
     *
     * Detection order matters for repeated logins: a channel created by an earlier
     * run of this app is reused automatically rather than a second one being made.
     *  * the chat id remembered on this device, if the chat still exists;
     *  * a private channel with exactly our title, found via the account's own
     *    owned-channel list and a username/title search;
     *  * otherwise the user is asked, and any similar channel is offered for reuse.
     */
    private suspend fun waitForStorage() {
        val storedId = prefs.getLong(PREF_STORAGE_CHAT_ID, 0L)
        if (storedId != 0L) {
            val bound = runCatching { sendAs<TdApi.Chat>("GetChat", "chatId" to storedId) }
            bound.onSuccess { chat ->
                val title = chat.title.orEmpty().ifBlank { prefs.getString(PREF_STORAGE_TITLE, STORAGE_TITLE).orEmpty() }
                _storageState.value = StorageState.Ready(storedId, title)
                return
            }.onFailure {
                Log.w(TAG, "Stored storage chat is gone, re-detecting", it)
                prefs.edit().remove(PREF_STORAGE_CHAT_ID).apply()
            }
        }

        // Nothing remembered (fresh install, new device, or the channel was deleted),
        // so look for a channel this app created before and adopt it silently.
        val adopted = runCatching { findOwnedStorageChannel() }.getOrNull()
        if (adopted != null) {
            Log.i(TAG, "Reusing existing storage channel ${adopted.chatId}")
            bind(adopted.chatId, adopted.title)
            return
        }

        _storageState.value = StorageState.NeedsDecision(findChannels())
    }

    /**
     * Set to the title of an existing channel that was reused instead of creating a
     * duplicate; the UI surfaces it once and clears it.
     */
    private val reusedChannel = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Emits a one-shot note when an existing channel was adopted rather than created. */
    val reusedChannelNotice: kotlinx.coroutines.flow.StateFlow<String?> = reusedChannel

    /** Clears [reusedChannelNotice] after the UI has shown it. */
    fun acknowledgeReusedChannel() { reusedChannel.value = null }

    /** Stores the binding in memory and on disk, in one place. */
    private fun bind(chatId: Long, title: String) {
        val safeTitle = title.ifBlank { STORAGE_TITLE }
        prefs.edit()
            .putLong(PREF_STORAGE_CHAT_ID, chatId)
            .putString(PREF_STORAGE_TITLE, safeTitle)
            .apply()
        _storageState.value = StorageState.Ready(chatId, safeTitle)
    }

    /**
     * A private channel owned by this account whose title is exactly [STORAGE_TITLE].
     *
     * `SearchChats` alone is not dependable: it can miss a channel that has no
     * messages, and a newly created channel is empty. The owned-channel list is
     * asked for explicitly, then a plain title search is used as the second net.
     * Returns null when nothing matches, so the caller can ask the user instead of
     * silently attaching to an unrelated channel.
     */
    private suspend fun findOwnedStorageChannel(): ChannelOption? {
        val candidates = LinkedHashSet<Long>()

        // Make TDLib pull the chat list from the server before searching it. On a new
        // device the local database starts empty, and SearchChats only looks there,
        // so without this the first login could miss a channel that exists remotely.
        runCatching { send("LoadChats", "limit" to 100) }

        // Channels created through public usernames appear here; ours has none, but
        // a channel the user happened to publish still shows up and is a valid match.
        runCatching {
            sendAs<TdApi.Chats>(
                "GetCreatedPublicChats",
                "type" to Td.obj("PublicChatTypeHasUsername")
            )
        }.onSuccess { chats -> chats.chatIds.forEach { candidates.add(it) } }

        // Search by the exact title: covers the private channel this app creates.
        runCatching { sendAs<TdApi.Chats>("SearchChats", "query" to STORAGE_TITLE, "limit" to 20) }
            .onSuccess { chats -> chats.chatIds.forEach { candidates.add(it) } }

        // Server-side search as the third net. The local cache above is normally
        // enough, but this still finds the channel on a freshly installed app.
        runCatching { sendAs<TdApi.Chats>("SearchChatsOnServer", "query" to STORAGE_TITLE, "limit" to 20) }
            .onSuccess { chats -> chats.chatIds.forEach { candidates.add(it) } }

        for (chatId in candidates) {
            val chat = runCatching { sendAs<TdApi.Chat>("GetChat", "chatId" to chatId) }
                .getOrNull() ?: continue
            if (chat.title.orEmpty().trim() != STORAGE_TITLE) continue
            val type = Td.getObject(chat, "type") ?: continue
            if (type.javaClass.simpleName != "ChatTypeSupergroup") continue
            if (!Td.getBool(type, "isChannel")) continue
            if (!isOwnedChannel(type)) continue
            if (Td.getBool(chat, "hasProtectedContent")) continue
            return ChannelOption(
                chatId = chatId,
                title = chat.title.orEmpty(),
                memberCount = Td.getInt(chat, "memberCount")
            )
        }
        return null
    }

    /**
     * True when the logged-in account administers the channel.
     *
     * Only our own channel may be adopted automatically: picking up someone else's
     * channel with a coincidentally identical name would silently upload files into
     * a place the user does not control.
     */
    private suspend fun isOwnedChannel(type: Any): Boolean {
        val supergroupId = Td.getLong(type, "supergroupId")
        if (supergroupId == 0L) return false
        val info = runCatching {
            sendAs<TdApi.Supergroup>("GetSupergroup", "supergroupId" to supergroupId)
        }.getOrNull() ?: return false
        val status = Td.getObject(info, "status") ?: return false
        return when (status.javaClass.simpleName) {
            "ChatMemberStatusCreator", "ChatMemberStatusAdministrator" -> true
            else -> false
        }
    }

    /** Searches the account for private channels that could already be the drive. */
    private suspend fun findChannels(): List<ChannelOption> {
        val chats = runCatching { sendAs<TdApi.Chats>("SearchChats", "query" to STORAGE_TITLE, "limit" to 20) }
            .getOrElse { return emptyList() }
        val found = ArrayList<ChannelOption>()
        for (chatId in chats.chatIds) {
            val chat = runCatching { sendAs<TdApi.Chat>("GetChat", "chatId" to chatId) }.getOrNull() ?: continue
            val type = Td.getObject(chat, "type") ?: continue
            if (type.javaClass.simpleName != "ChatTypeSupergroup") continue
            if (!Td.getBool(type, "isChannel")) continue
            if (Td.getBool(chat, "hasProtectedContent")) {
                // Protected channels forbid saving/exporting; unusable as a drive.
                continue
            }
            found.add(
                ChannelOption(
                    chatId = chatId,
                    title = chat.title.orEmpty(),
                    memberCount = Td.getInt(chat, "memberCount")
                )
            )
        }
        return found
    }

    /** Binds an existing channel the user picked. */
    suspend fun useExistingChannel(chatId: Long) {
        val chat = sendAs<TdApi.Chat>("GetChat", "chatId" to chatId)
        bind(chatId, chat.title.orEmpty())
    }

    /**
     * Returns the storage channel, creating it only when it does not exist yet.
     *
     * The user has already confirmed in the UI, but a channel from an earlier
     * install may still be sitting on the account: creating a second one with the
     * same name every time is exactly the duplicate this guards against. So the
     * existing channel is looked up first and adopted; `CreateNewSupergroupChat`
     * runs only when the lookup genuinely finds nothing.
     */
    suspend fun createStorageChannel(): Long {
        findOwnedStorageChannel()?.let { existing ->
            Log.i(TAG, "Channel ${existing.chatId} already exists, reusing it instead of creating")
            bind(existing.chatId, existing.title)
            reusedChannel.value = existing.title
            return existing.chatId
        }

        val chat = sendAs<TdApi.Chat>(
            "CreateNewSupergroupChat",
            "title" to STORAGE_TITLE,
            "isForum" to false,
            "isChannel" to true,
            "description" to "TeleDrive - Aprax backup storage. Created by the TeleDrive app.",
            "location" to null,
            "messageAutoDeleteTime" to 0,
            "forImport" to false
        )
        bind(chat.id, chat.title.orEmpty())
        return chat.id
    }

    // -------------------------------------------------------------- file tracking

    /** fileId -> waiter for a finished download. */
    private val downloadWaiters = ConcurrentHashMap<Int, kotlinx.coroutines.CompletableDeferred<Unit>>()
    /** fileId -> transfer id, for download progress. */
    private val downloadFileIds = ConcurrentHashMap<Int, String>()
    /**
     * fileId -> byte offset of its part inside the whole file.
     *
     * `updateFile` only reports how much of *one part* has arrived. Without this
     * offset every part restarts progress at zero, so a multi-part file looked like
     * it was starting over instead of advancing.
     */
    private val downloadPartOffsets = ConcurrentHashMap<Int, Long>()
    /** transfer id -> bytes already finished by earlier parts (downloads). */
    private val downloadBaseBytes = ConcurrentHashMap<String, Long>()
    /** transfer id -> denominator for the progress bar: the whole file's bytes. */
    private val downloadTotalBytes = ConcurrentHashMap<String, Long>()
    /** transfer id -> bytes already finished by earlier parts (uploads). */
    private val uploadBaseBytes = ConcurrentHashMap<String, Long>()

    /**
     * Temporary message id -> waiter for the permanent id.
     *
     * `SendMessage` answers immediately with a *temporary* id while the file is
     * still uploading; the permanent id only arrives later, in
     * `updateMessageSendSucceeded`. Storing the temporary id makes every later
     * `getMessage` fail, which surfaced as "Storage manifest is missing".
     */
    private val messageIdWaiters = ConcurrentHashMap<Long, kotlinx.coroutines.CompletableDeferred<Long>>()
    /** Temporary id -> permanent id, for updates that arrive before a waiter exists. */
    private val settledMessageIds = ConcurrentHashMap<Long, Long>()

    private fun handleFile(file: TdApi.File) {
        val local = Td.getObject(file, "local") ?: return
        val remote = Td.getObject(file, "remote")
        val path = Td.getString(local, "path").orEmpty()
        val completed = Td.getBool(local, "isDownloadingCompleted")
        val downloaded = Td.getLong(local, "downloadedSize")
        val total = Td.getLong(file, "expectedSize").takeIf { it > 0 }
            ?: maxOf(downloaded, Td.getLong(file, "size"))

        // Upload progress is matched by the local path we are sending.
        val uploadTransfer = uploadPathIndex[path]
        if (uploadTransfer != null && remote != null) {
            val uploaded = Td.getLong(remote, "uploadedSize")
            val active = Td.getBool(remote, "isUploadingActive")
            // Same accounting as downloads: bytes of this part plus what the
            // earlier parts already finished, so the bar keeps moving forward.
            val base = uploadBaseBytes[uploadTransfer] ?: 0L
            val whole = (base + uploaded.coerceAtLeast(0L)).coerceAtLeast(base)
            emitProgress(
                id = uploadTransfer,
                name = path.substringAfterLast('/'),
                direction = TransferDirection.UPLOAD,
                bytes = whole,
                total = maxOf(base + total, whole)
            )
            if (!active && uploaded >= total && total > 0) uploadPathIndex.remove(path)
        }

        // Download progress is matched by file id.
        val downloadTransfer = downloadFileIds[file.id]
        if (downloadTransfer != null) {
            // TDLib reports bytes for *this part* only, so add the offset of the
            // part inside the whole file plus everything earlier parts finished.
            val relative = downloaded.coerceAtLeast(0L)
            val partOffset = downloadPartOffsets[file.id] ?: 0L
            val base = downloadBaseBytes[downloadTransfer] ?: 0L
            val whole = (base + partOffset + relative).coerceAtLeast(base)
            // The denominator must be the whole file, not the current part.
            // Using base + partSize here made the bar hit 100% at every part
            // boundary and then jump backwards on the next part.
            val wholeTotal = downloadTotalBytes[downloadTransfer]
                ?: maxOf(whole, total)
            emitProgress(
                id = downloadTransfer,
                name = path.substringAfterLast('/'),
                direction = TransferDirection.DOWNLOAD,
                bytes = whole.coerceAtMost(wholeTotal),
                total = wholeTotal
            )
        }
        if (completed) {
            downloadWaiters.remove(file.id)?.complete(Unit)
        }
    }

    /**
     * Publishes one progress tick.
     *
     * [progress] is the single source of truth for percent-complete; the repository
     * persists it with a targeted `UPDATE` so a tick cannot overwrite the transfer's
     * `driveFileId` / `sourceUri` (a full `upsert` would, which is why retry used to
     * lose its file and why the bar never moved).
     */
    private fun emitProgress(
        id: String,
        name: String,
        direction: String,
        bytes: Long,
        total: Long,
        partIndex: Int = 1,
        partCount: Int = 1
    ) {
        _progress.tryEmit(
            TransferProgress(
                transferId = id,
                fileName = name,
                direction = direction,
                bytesTransferred = bytes,
                totalBytes = total,
                partIndex = partIndex,
                partCount = partCount
            )
        )
    }

    // ------------------------------------------------------------------- upload

    /**
     * Uploads [source] into the storage channel.
     *
     * Large files are split into parts no bigger than [CHUNK_SIZE]; every part is a
     * normal Telegram document and the manifest in its caption records ordering and
     * hashes, so the original can be reassembled. This works *with* Telegram's
     * limits rather than around them: each part is an ordinary message the account
     * is allowed to send.
     */
    suspend fun upload(
        source: File,
        name: String,
        mimeType: String,
        encrypt: Boolean,
        transferId: String = UUID.randomUUID().toString(),
        sourceUri: String? = null,
        onTransferUpdate: (TransferEntity) -> Unit = {}
    ): DriveFileEntity = withContext(Dispatchers.IO) {
        val chatId = requireStorageChatId()
        val work = File(context.cacheDir, "upload_$transferId").apply { mkdirs() }
        try {
            val fileId = UUID.randomUUID().toString()
            onTransferUpdate(
                TransferEntity(
                    id = transferId,
                    fileName = name,
                    direction = TransferDirection.UPLOAD,
                    state = TransferState.RUNNING,
                    bytesTransferred = 0,
                    totalBytes = source.length(),
                    driveFileId = fileId,
                    errorMessage = null,
                    sourceUri = sourceUri,
                    createdAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis()
                )
            )
            running[transferId] = true

            val dataKey = crypto.dataKey(prefs)
            val payload: File
            val plainSha: String
            if (encrypt) {
                payload = File(work, "payload.enc")
                plainSha = FileEncryptor(crypto, dataKey).encrypt(source, payload)
            } else {
                payload = source
                plainSha = sha256(source)
            }

            val parts = split(payload, work)
            val messageIds = LongArray(parts.size)
            // Give the Transfers row a denominator before any byte moves, so the
            // bar renders instead of the row appearing already finished.
            emitProgress(
                id = transferId,
                name = name,
                direction = TransferDirection.UPLOAD,
                bytes = 0L,
                total = source.length(),
                partIndex = 0,
                partCount = parts.size
            )
            val header = ChunkManifest(
                fileId = fileId,
                originalName = name,
                mimeType = mimeType,
                originalSize = source.length(),
                sha256 = plainSha,
                encrypted = encrypt,
                partCount = parts.size,
                createdAtEpochMs = System.currentTimeMillis()
            )
            // Captions are written with the first message, so no separate
            // editMessageCaption round-trip is needed. Part 0 carries the file
            // header; every part carries its own index + hash.
            val headerCaption = ChunkManifest.encodeHeader(header)

            var uploadedSoFar = 0L
            uploadBaseBytes[transferId] = 0L
            for (index in parts.indices) {
                if (cancelledTransfers.containsKey(transferId)) throw TransferCancelledException()
                val part = parts[index]
                // Bytes of the parts before this one, so progress keeps climbing
                // instead of restarting from zero for every part.
                uploadBaseBytes[transferId] = uploadedSoFar
                uploadPathIndex[part.absolutePath] = transferId
                val caption = if (index == 0) headerCaption
                    else ChunkManifest.encodePart(index, sha256(part), fileId)
                // Only the first message is a real media message worth previewing;
                // the later parts are chunks and never get a thumbnail.
                val partThumbnail = if (index == 0) {
                    inputThumbnailFor(part, name, mimeType, encrypt)
                } else {
                    null
                }
                val message = sendAs<TdApi.Message>(
                    "SendMessage",
                    "chatId" to chatId,
                    "topicId" to null,
                    "replyTo" to null,
                    "options" to null,
                    "replyMarkup" to null,
                    "inputMessageContent" to inputDocument(part, mimeType, caption, partThumbnail)
                )
                // The id returned above is temporary while the document uploads;
                // only the id from updateMessageSendSucceeded can be fetched later.
                messageIds[index] = awaitMessageId(message.id, SEND_TIMEOUT_MS)
                uploadedSoFar += part.length()
                emitProgress(
                    id = transferId,
                    name = name,
                    direction = TransferDirection.UPLOAD,
                    bytes = uploadedSoFar.coerceAtMost(source.length()),
                    total = source.length(),
                    partIndex = index + 1,
                    partCount = parts.size
                )
            }
            uploadBaseBytes.remove(transferId)

            val entity = DriveFileEntity(
                id = fileId,
                name = name,
                mimeType = mimeType,
                sizeBytes = source.length(),
                telegramChatId = chatId,
                telegramMessageIds = messageIds.joinToString(","),
                sha256 = plainSha,
                parentFolderId = null,
                isEncrypted = encrypt,
                chunkCount = parts.size,
                remoteUniqueId = null,
                createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis()
            )
            _fileUploaded.tryEmit(entity)
            onTransferUpdate(transferState(transferId, name, TransferDirection.UPLOAD, TransferState.COMPLETED, source.length(), source.length(), fileId, null, sourceUri))
            entity
        } catch (t: Throwable) {
            onTransferUpdate(
                transferState(
                    transferId, name, TransferDirection.UPLOAD,
                    if (t is TransferCancelledException) TransferState.CANCELLED else TransferState.FAILED,
                    0, source.length(), null, describe("Upload failed", t), sourceUri
                )
            )
            throw t
        } finally {
            running.remove(transferId)
            cancelledTransfers.remove(transferId)
            uploadPathIndex.entries.removeAll { it.value == transferId }
            uploadBaseBytes.remove(transferId)
            work.deleteRecursively()
        }
    }

    private fun emptyEntities(): Any {
        // FormattedText.entities is TdApi.TextEntity[]; a plain Array<Any> would be
        // rejected by reflection, so build an array of the right component type.
        val cls = runCatching { Class.forName("${Td.PKG}\$TextEntity") }.getOrNull()
        return if (cls != null) java.lang.reflect.Array.newInstance(cls, 0)!! else emptyArray<Any>()
    }

    /**
     * Builds the `InputMessageDocument` for one upload part.
     *
     * TDLib changed this message content's shape, and picking the wrong one fails
     * late and confusingly: [Td.setIfPresent] swallows the field type mismatch, so
     * `document` stays null and TDLib answers "Document must be non-empty" (code
     * 400) for every upload. The declared field type decides which shape to build;
     * see the inline comment for the two schemas.
     */
    private fun inputDocument(
        file: File,
        mimeType: String,
        caption: String,
        thumbnail: Any? = null
    ): Any {
        val inputFile = Td.obj("InputFileLocal", "path" to file.absolutePath)
        val formatted = Td.obj("FormattedText", "text" to caption, "entities" to emptyEntities())
        val content = Td.obj("InputMessageDocument")

        // A known MIME type means detection is not needed; an unknown one lets TDLib
        // sniff the content instead of shipping a meaningless octet-stream label.
        val detect = mimeType.isBlank() || mimeType == "application/octet-stream"

        // TDLib has shipped two different shapes for this message content:
        //
        //  1. TDLib >= 1.8.68
        //     inputMessageDocument document:InputDocument caption:FormattedText
        //     inputDocument document:InputFile thumbnail:inputThumbnail
        //                   disable_content_type_detection:Bool
        //  2. older
        //     inputMessageDocument document:InputFile thumbnail:inputThumbnail
        //                           disable_content_type_detection:Bool
        //                           caption:FormattedText
        //
        // Passing an `InputFileLocal` where shape 1 expects an `InputDocument` does
        // not throw: setIfPresent swallows the type mismatch, the field stays null
        // and TDLib answers "Document must be non-empty" (code 400). The declared
        // type of the field decides which shape to build.
        val declared = Td.fieldType(content, "document")
        val needsWrapper = declared != null && declared.simpleName == "InputDocument"

        val document = if (needsWrapper) {
            val holder = Td.newOrNull("InputDocument") ?: inputFile
            if (holder !== inputFile) {
                // Shape 1 wraps the file under a generic `document` field.
                val nested = Td.setIfPresent(holder, "document", inputFile)
                if (!nested) {
                    // Shape 1b: the pre-1.7 InputDocument { id, accessHash, file }.
                    Td.setIfPresent(holder, "id", "")
                    Td.setIfPresent(holder, "accessHash", 0L)
                    Td.setIfPresent(holder, "file", inputFile)
                }
                Td.setIfPresent(holder, "thumbnail", thumbnail)
                Td.setIfPresent(holder, "disableContentTypeDetection", !detect)
            }
            holder
        } else {
            inputFile
        }

        if (!Td.setIfPresent(content, "document", document)) {
            throw IllegalStateException(
                "TdApi.InputMessageDocument.document is ${declared?.name ?: "absent"}; " +
                    "cannot attach ${file.name}"
            )
        }
        Td.setIfPresent(content, "caption", formatted)
        // Only shape 2 carries these on the content object itself.
        Td.setIfPresent(content, "thumbnail", thumbnail)
        Td.setIfPresent(content, "disableContentTypeDetection", !detect)
        return content
    }

    /**
     * Which preview Telegram can store for [mimeType], or null for anything else.
     *
     * Kept next to the upload code because it decides what thumbnail, if any, gets
     * attached — the read side only ever consumes what was written here.
     */
    private fun previewKind(name: String, mimeType: String): PreviewKind? {
        val type = mimeType.lowercase()
        if (type.startsWith("image/") && !type.contains("svg")) return PreviewKind.Image
        if (type.startsWith("video/")) return PreviewKind.Video
        return when (name.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "gif" -> PreviewKind.Image
            "mp4", "mkv", "webm", "mov", "3gp", "m4v" -> PreviewKind.Video
            else -> null
        }
    }

    /**
     * Builds the `InputThumbnail` Telegram stores next to a media message.
     *
     * Only meaningful for user data: an encrypted payload is ciphertext, so its
     * "preview" would be noise and none is sent. Returns null for anything that is
     * not an image or a video, for a file that is too large to be a part worth
     * previewing, and whenever decoding fails — the upload itself never depends on
     * this, so a null here simply means "no preview", not a failed upload.
     */
    private suspend fun inputThumbnailFor(
        source: File,
        name: String,
        mimeType: String,
        encrypt: Boolean
    ): Any? = withContext(Dispatchers.IO) {
        if (encrypt) return@withContext null
        val kind = previewKind(name, mimeType) ?: return@withContext null
        // A part bigger than this is either the whole file or a slice of one, and a
        // thumbnail of a slice would look broken. Telegram caps thumbnails anyway.
        if (source.length() > THUMBNAIL_SOURCE_LIMIT_BYTES) return@withContext null
        val frame = when (kind) {
            PreviewKind.Image -> OnlinePreview.imageAt(source, THUMBNAIL_MAX_PIXELS * 4)
            PreviewKind.Video -> OnlinePreview.representativeVideoFrame(source)
        } ?: return@withContext null
        val bytes = OnlinePreview.jpegBytes(frame, THUMBNAIL_MAX_PIXELS)
            ?: return@withContext null
        val local = File(source.parentFile, "${source.name}.thumb.jpg")
        runCatching { local.writeBytes(bytes) }.getOrNull() ?: return@withContext null
        // The declared size is what Telegram validates its own thumbnail bounds
        // against, so the scaled dimensions are passed rather than placeholders.
        val scale = THUMBNAIL_MAX_PIXELS.toFloat() / maxOf(frame.width, frame.height, 1)
        val thumbWidth = if (scale < 1f) (frame.width * scale).toInt().coerceAtLeast(1)
            else frame.width
        val thumbHeight = if (scale < 1f) (frame.height * scale).toInt().coerceAtLeast(1)
            else frame.height
        Td.obj(
            "InputThumbnail",
            "thumbnail" to Td.obj("InputFileLocal", "path" to local.absolutePath),
            "width" to thumbWidth,
            "height" to thumbHeight
        ).also { built ->
            // TDLib rejects a message whose thumbnail is malformed, and that would
            // fail the whole upload, so a thumbnail that did not build cleanly is
            // dropped here instead of being sent.
            val attached = Td.getObject(built, "thumbnail") != null
            val sized = Td.getInt(built, "width") > 0 && Td.getInt(built, "height") > 0
            if (!attached || !sized) return@withContext null
        }
    }

    /**
     * Rewrites only the header caption (part 0) — used by rename. Every other
     * part caption holds nothing but its own index and hash, so it is untouched.
     */
    private suspend fun rewriteHeaderCaption(chatId: Long, messageId: Long, manifest: ChunkManifest) {
        val formatted = Td.obj(
            "FormattedText",
            "text" to ChunkManifest.encodeHeader(manifest),
            "entities" to emptyEntities()
        )
        send(
            "EditMessageCaption",
            "chatId" to chatId,
            "messageId" to messageId,
            "replyMarkup" to null,
            "caption" to formatted,
            "showCaptionAboveMedia" to false
        )
    }

    // ----------------------------------------------------------------- download

    /**
     * Downloads a stored file back to [destination], verifying hashes.
     *
     * @throws IllegalStateException when the manifest is missing or the checksum fails.
     */
    suspend fun download(
        entity: DriveFileEntity,
        destination: File,
        transferId: String = UUID.randomUUID().toString(),
        onTransferUpdate: (TransferEntity) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        val work = File(context.cacheDir, "download_$transferId").apply { mkdirs() }
        try {
            onTransferUpdate(
                TransferEntity(
                    id = transferId,
                    fileName = entity.name,
                    direction = TransferDirection.DOWNLOAD,
                    state = TransferState.RUNNING,
                    bytesTransferred = 0,
                    totalBytes = entity.sizeBytes,
                    driveFileId = entity.id,
                    errorMessage = null,
                    createdAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis()
                )
            )
            running[transferId] = true
            downloadBaseBytes[transferId] = 0L

            val manifest = readManifest(entity)
                ?: throw IllegalStateException("Storage manifest is missing for ${entity.name}")
            repairMessageIds(entity, manifest)
            // Report the real payload size up front (the sum of the parts), so the
            // bar has a denominator even before the first byte of a part arrives.
            val payloadTotal = manifest.parts.sumOf { it.size }.takeIf { it > 0 } ?: entity.sizeBytes
            // Fallback denominator only; downloadPart refines it with each part's
            // real size from TDLib, which is exact even for encrypted files.
            downloadTotalBytes[transferId] = payloadTotal
            emitProgress(
                id = transferId,
                name = entity.name,
                direction = TransferDirection.DOWNLOAD,
                bytes = 0L,
                total = payloadTotal,
                partIndex = 0,
                partCount = manifest.parts.size
            )
            val partFiles = ArrayList<File>(manifest.parts.size)
            for (part in manifest.parts) {
                if (cancelledTransfers.containsKey(transferId)) throw TransferCancelledException()
                partFiles.add(downloadPart(entity.telegramChatId, part, work, transferId, entity.name, manifest))
            }

            val assembled = File(work, "assembled.bin")
            assembled.outputStream().use { out ->
                for (part in partFiles) {
                    part.inputStream().use { it.copyTo(out) }
                    part.delete()
                }
            }

            if (manifest.encrypted) {
                val key = crypto.dataKey(prefs)
                destination.parentFile?.mkdirs()
                FileEncryptor(crypto, key).decrypt(assembled, destination, manifest.sha256)
            } else {
                destination.parentFile?.mkdirs()
                assembled.copyTo(destination, overwrite = true)
                val actual = sha256(destination)
                check(actual.equals(manifest.sha256, ignoreCase = true)) {
                    "Checksum mismatch: expected ${manifest.sha256} but got $actual"
                }
            }

            onTransferUpdate(
                transferState(
                    transferId, entity.name, TransferDirection.DOWNLOAD, TransferState.COMPLETED,
                    entity.sizeBytes, entity.sizeBytes, entity.id, null
                )
            )
            destination
        } catch (t: Throwable) {
            onTransferUpdate(
                transferState(
                    transferId, entity.name, TransferDirection.DOWNLOAD,
                    if (t is TransferCancelledException) TransferState.CANCELLED else TransferState.FAILED,
                    0, entity.sizeBytes, entity.id, describe("Download failed", t)
                )
            )
            throw t
        } finally {
            running.remove(transferId)
            cancelledTransfers.remove(transferId)
            downloadBaseBytes.remove(transferId)
            downloadTotalBytes.remove(transferId)
            work.deleteRecursively()
        }
    }

    /**
     * Rebuilds the full manifest from the channel.
     *
     * The header (name, size, plaintext hash, encryption flag) comes from part 0's
     * caption; the ordered message ids come from the Room index; and each part's
     * own hash is read back from its own caption.
     *
     * A stored id can be unusable (older builds persisted temporary ids, and
     * messages can be deleted by hand). When part 0 cannot be fetched the channel
     * is rescanned, which recovers the ids from the captions themselves.
     */
    private suspend fun readManifest(entity: DriveFileEntity): ChunkManifest? {
        val ids = entity.telegramMessageIds.split(",").mapNotNull { it.trim().toLongOrNull() }
        val header = fetchHeader(entity.telegramChatId, ids.firstOrNull())
        if (header != null && ids.isNotEmpty()) {
            val parts = ArrayList<ChunkManifest.Part>(ids.size)
            var complete = true
            for (index in ids.indices) {
                val messageId = ids[index]
                if (index == 0) {
                    parts.add(ChunkManifest.Part(0, messageId, 0L, ""))
                    continue
                }
                // A stored id can be a leftover *temporary* id (older builds
                // persisted those) or point at a deleted message. Either way the
                // part is unreachable, so the whole id list is untrustworthy —
                // bail out and let the rescan rebuild every id from the captions.
                val message = runCatching {
                    sendAs<TdApi.Message>("GetMessage", "chatId" to entity.telegramChatId, "messageId" to messageId)
                }.getOrNull()
                val content = message?.let { Td.getObject(it, "content") }
                if (content == null) {
                    complete = false
                    break
                }
                val marker = ChunkManifest.parsePartMarker(messageCaption(content))
                parts.add(
                    ChunkManifest.Part(
                        index = index,
                        messageId = messageId,
                        size = 0L,
                        sha256 = marker?.takeIf { it.index == index }?.sha256.orEmpty()
                    )
                )
            }
            val countMatches = header.partCount <= 0 || header.partCount == parts.size
            if (complete && countMatches && parts.isNotEmpty()) {
                return header.copy(parts = parts, partCount = parts.size)
            }
        }

        // The stored ids are gone: rebuild them from the channel history.
        return rescanChannel(entity)
    }

    /** Reads and parses the header caption of one message, or null. */
    private suspend fun fetchHeader(chatId: Long, messageId: Long?): ChunkManifest? {
        if (messageId == null || messageId == 0L) return null
        val message = runCatching {
            sendAs<TdApi.Message>("GetMessage", "chatId" to chatId, "messageId" to messageId)
        }.getOrNull() ?: return null
        val content = Td.getObject(message, "content") ?: return null
        return ChunkManifest.parseHeader(messageCaption(content))
    }

    /**
     * Rebuilds a manifest by scanning recent channel history.
     *
     * Matching is by [ChunkManifest.fileId], which part 0 carries in its header and
     * every later part carries in its own caption marker. This is the last-resort
     * path that keeps an uploaded file downloadable even when the Room index lost
     * its ids entirely.
     */
    private suspend fun rescanChannel(entity: DriveFileEntity): ChunkManifest? {
        val found = LinkedHashMap<Int, Long>()
        // Per-part hashes read back from the captions, so assembly can verify each
        // part instead of only the whole file at the very end.
        val hashes = HashMap<Int, String>()
        // Part captions written by older builds carry no file id, so they cannot be
        // attributed by caption alone. They are parked here and matched by position
        // further down.
        val orphans = ArrayList<ChunkManifest.Part>()
        var header: ChunkManifest? = null
        var fromMessageId = 0L
        var guard = 0

        while (guard++ < RESCAN_PAGES) {
            val history = runCatching {
                sendAs<TdApi.Messages>(
                    "GetChatHistory",
                    "chatId" to entity.telegramChatId,
                    "fromMessageId" to fromMessageId,
                    "offset" to 0,
                    "limit" to RESCAN_PAGE_SIZE,
                    "onlyLocal" to false
                )
            }.getOrNull() ?: break

            val messages = (Td.get(history, "messages") as? Array<*>) ?: break
            if (messages.isEmpty()) break

            for (raw in messages) {
                val message = raw as? TdApi.Message ?: continue
                val content = Td.getObject(message, "content") ?: continue
                val caption = messageCaption(content)
                if (header == null) {
                    val candidate = ChunkManifest.parseHeader(caption)
                    if (candidate != null && candidate.fileId == entity.id) {
                        header = candidate
                        found[0] = message.id
                        continue
                    }
                }
                val marker = ChunkManifest.parsePartMarker(caption)
                if (marker != null) {
                    if (marker.fileId == entity.id) {
                        found[marker.index] = message.id
                        hashes[marker.index] = marker.sha256
                    } else if (marker.fileId == null) {
                        orphans.add(ChunkManifest.Part(marker.index, message.id, 0L, marker.sha256))
                    }
                }
            }

            // History is returned newest first, so keep paging back until exhausted.
            //
            // A short page is NOT proof that history ended: TDLib documents that it
            // may return fewer messages than `limit` even when older messages exist.
            // Stopping on `size < LIMIT` therefore abandoned files older than the
            // first short page, which made them permanently undownloadable. The only
            // reliable terminators are an empty page and a cursor that fails to move.
            val nextFrom = (messages.lastOrNull() as? TdApi.Message)?.id ?: break
            if (nextFrom == fromMessageId) break
            fromMessageId = nextFrom
        }

        val known = header ?: return null
        if (found.isEmpty()) return null

        // Legacy fallback: builds before per-part file ids wrote captions with only
        // an index and a hash. They cannot be attributed by caption, but messages in
        // a channel are ordered, and a file's parts are sent back-to-back, so the
        // newest run of N consecutive part messages belongs to the newest file.
        //
        // Restricted to the case where *nothing* was attributed (only part 0, found
        // via the header) so a partially recovered file is never overwritten with
        // guessed ids. Files older than the newest are not rescued; they keep the
        // ids the Room index already holds, or must be re-uploaded.
        if (found.size == 1 && known.partCount > 1 && orphans.size >= known.partCount - 1) {
            val orderedOrphans = orphans.sortedBy { it.messageId }
            val run = orderedOrphans.subList(orderedOrphans.size - (known.partCount - 1), orderedOrphans.size)
            for (index in 1 until known.partCount) {
                val candidate = run[index - 1]
                found[index] = candidate.messageId
                if (candidate.sha256.isNotBlank()) hashes[index] = candidate.sha256
            }
        }

        // Every part index 0 until the header's declared count must be present.
        // Assembly concatenates parts in order, so a single gap would silently
        // produce a truncated file that only fails later as a checksum error —
        // a message that names the wrong problem. Fail with the real cause instead.
        val missing = (0 until known.partCount).filter { !found.containsKey(it) }
        check(missing.isEmpty()) {
            "Only ${found.size} of ${known.partCount} Telegram parts could be found for " +
                "${known.originalName} (missing part${if (missing.size == 1) "" else "s"} " +
                "${missing.take(5).joinToString(", ") { (it + 1).toString() }}). " +
                "The messages may have been deleted from the storage channel."
        }
        val ordered = found.toSortedMap().map { (index, messageId) ->
            ChunkManifest.Part(index, messageId, 0L, hashes[index].orEmpty())
        }
        return known.copy(parts = ordered, partCount = ordered.size)
    }

    /**
     * Writes recovered message ids back to the Room index.
     *
     * Recovery is otherwise repeated on every download: a legacy record keeps its
     * stale ids, so each attempt re-walks the whole channel before it can start
     * transferring. Persisting the resolved ids makes the first recovery the last
     * one and keeps delete/rename working from then on.
     */
    private fun repairMessageIds(entity: DriveFileEntity, manifest: ChunkManifest) {
        val resolved = manifest.parts.sortedBy { it.index }.joinToString(",") { it.messageId.toString() }
        if (resolved.isBlank() || resolved == entity.telegramMessageIds) return
        _fileUploaded.tryEmit(entity.copy(telegramMessageIds = resolved, updatedAt = System.currentTimeMillis()))
    }

    private fun messageCaption(content: Any): String? {
        val caption = Td.getObject(content, "caption") ?: return null
        return Td.getString(caption, "text")
    }

    private fun messageFileId(content: Any): Int {
        val document = Td.getObject(content, "document") ?: return 0
        val file = Td.getObject(document, "document") ?: return 0
        return Td.getInt(file, "id")
    }

    /**
     * Downloads one part and waits for completion.
     *
     * The waiter is registered *before* downloadFile is sent, and the immediate
     * response is checked too, so neither a fast completion nor a lost update can
     * leave this hanging.
     */
    private suspend fun downloadPart(
        chatId: Long,
        part: ChunkManifest.Part,
        work: File,
        transferId: String,
        name: String,
        manifest: ChunkManifest
    ): File {
        val message = sendAs<TdApi.Message>("GetMessage", "chatId" to chatId, "messageId" to part.messageId)
        val content = Td.getObject(message, "content")
            ?: throw IllegalStateException("Part ${part.index} has no content")
        val fileId = messageFileId(content)
        check(fileId != 0) { "Part ${part.index} is not a document" }

        val waiter = kotlinx.coroutines.CompletableDeferred<Unit>()
        downloadWaiters[fileId] = waiter
        downloadFileIds[fileId] = transferId
        // Byte offset of this part inside the whole file. TDLib's downloadedSize is
        // per part, so without the offset a multi-part download showed the bar
        // resetting to zero at every part boundary.
        downloadPartOffsets[fileId] = downloadBaseBytes[transferId] ?: 0L
        try {
            val file = sendAs<TdApi.File>(
                "DownloadFile",
                "fileId" to fileId,
                "priority" to 16,
                "offset" to 0L,
                "limit" to 0L,
                "synchronous" to false
            )
            val local = Td.getObject(file, "local")
            val path = local?.let { Td.getString(it, "path") }.orEmpty()
            val done = local?.let { Td.getBool(it, "isDownloadingCompleted") } ?: false
            if (done && path.isNotBlank()) {
                waiter.complete(Unit)
            } else {
                withTimeoutOrNull(DOWNLOAD_TIMEOUT_MS) { waiter.await() }
                    ?: throw IllegalStateException("Timed out downloading part ${part.index + 1} of $name")
            }
        } finally {
            downloadWaiters.remove(fileId)
            downloadFileIds.remove(fileId)
            downloadPartOffsets.remove(fileId)
        }

        val finished = sendAs<TdApi.File>("GetFile", "fileId" to fileId)
        val localPath = Td.getObject(finished, "local")?.let { Td.getString(it, "path") }.orEmpty()
        val target = File(work, "part_%04d.bin".format(part.index))
        val source = File(localPath)
        check(source.isFile) { "Downloaded file is missing for part ${part.index + 1}" }
        source.copyTo(target, overwrite = true)
        check(part.sha256.isBlank() || sha256(target).equals(part.sha256, ignoreCase = true)) {
            "Part ${part.index + 1} of $name failed its checksum"
        }
        // Advance the base by the real size of this part so the next part's
        // progress continues from here instead of starting again at zero.
        downloadBaseBytes[transferId] = (downloadBaseBytes[transferId] ?: 0L) + target.length()
        // Grow the denominator by this part's real size. TDLib's own `size` is
        // authoritative (the manifest's per-part sizes are 0 after a rescan), and
        // never letting the total shrink keeps the bar from moving backwards.
        val partSize = Td.getLong(finished, "size").takeIf { it > 0 } ?: target.length()
        val previousTotal = downloadTotalBytes[transferId] ?: 0L
        val grownTotal = (downloadBaseBytes[transferId] ?: 0L) + partSize
        downloadTotalBytes[transferId] = maxOf(previousTotal, grownTotal)
        emitProgress(
            id = transferId,
            name = name,
            direction = TransferDirection.DOWNLOAD,
            bytes = downloadBaseBytes[transferId] ?: 0L,
            total = maxOf(downloadTotalBytes[transferId] ?: 0L, downloadBaseBytes[transferId] ?: 0L),
            partIndex = part.index + 1,
            partCount = manifest.parts.size
        )
        return target
    }

    // ---------------------------------------------------------- delete / rename

    /**
     * The small preview Telegram keeps next to a media document, without
     * downloading the file itself.
     *
     * Every photo, video and animated file carries a `thumbnail` object holding a
     * 15–50 KB JPEG, and a `minithumbnail` holding a blurred ~200-byte copy. Asking
     * TDLib to download only that file id gives the UI something to paint while the
     * real bytes are still on the server — which is exactly an online preview.
     *
     * Returns null when the message has no thumbnail (an ordinary document such as
     * a ZIP never has one), so the caller can honestly say a download is required
     * instead of showing an empty frame.
     */
    suspend fun thumbnail(entity: DriveFileEntity): ByteArray? {
        val ids = entity.telegramMessageIds.split(",").mapNotNull { it.trim().toLongOrNull() }
        val firstId = ids.firstOrNull() ?: return null
        val message = runCatching {
            sendAs<TdApi.Message>("GetMessage", "chatId" to entity.telegramChatId, "messageId" to firstId)
        }.getOrNull() ?: return null

        // Only media content types can carry a preview. Reading the constructor name
        // keeps the lookup honest rather than probing fields that do not exist.
        val content = Td.getObject(message, "content") ?: return null
        val kind = content.javaClass.simpleName.removePrefix("Message")

        val media: Any = when (kind) {
            "Photo" -> content
            "Video" -> Td.getObject(content, "video")
            "Animation" -> Td.getObject(content, "animation")
            "VideoNote" -> Td.getObject(content, "videoNote")
            "Document" -> Td.getObject(content, "document")
            else -> null
        } ?: return null

        // A Photo keeps its sizes as several resolutions of the same image, so the
        // largest one is used. Everything else has a single dedicated thumbnail.
        if (kind == "Photo") {
            val sizes = Td.getObjectOrNull(media, "sizes")
            if (sizes is Array<*>) {
                // Sizes are ordered smallest first, so the last entry is the largest.
                val best = sizes.lastOrNull()?.let { Td.getObject(it, "photo") }
                if (best != null) downloadThumbnailBytes(best)?.let { return it }
            }
        }

        // Video, animation and video-note all expose `thumbnail`, which holds the
        // file under a field that TDLib has named differently across releases.
        val attached = Td.getObjectOrNull(media, "thumbnail")
        val holder = attached ?: Td.getObjectOrNull(media, "photoSize")
        val holderFile = holder?.let {
            Td.getObject(it, "file") ?: Td.getObject(it, "photo")
        }
        if (holderFile != null) {
            downloadThumbnailBytes(holderFile)?.let { return it }
        }

        // Last resort: the blurred minithumbnail, which needs no download at all.
        val mini = Td.getOrNull(media, "minithumbnail")
            ?: Td.getOrNull(content, "minithumbnail")
        if (mini == null) return null
        return (Td.get(mini, "data") as? ByteArray)?.takeIf { it.isNotEmpty() }
    }

    /**
     * Downloads one thumbnail file and returns its bytes.
     *
     * Bounded by a short timeout on purpose: a preview that is not ready in a few
     * seconds is not worth blocking the dialog for, and the caller has a fallback.
     */
    private suspend fun downloadThumbnailBytes(file: Any): ByteArray? {
        val fileId = Td.getInt(file, "id")
        if (fileId == 0) return null

        val local = Td.getObject(file, "local")
        val alreadyThere = local?.let { Td.getString(it, "path") }.orEmpty()
        val isDone = local?.let { Td.getBool(it, "isDownloadingCompleted") } ?: false

        if (!isDone || alreadyThere.isBlank()) {
            // Only the id and a high priority: a thumbnail is tiny, so there is no
            // reason to restrict the range, and `offset`/`limit` behave differently
            // across TDLib versions for non-seekable files.
            runCatching { sendAs<TdApi.File>("DownloadFile", "fileId" to fileId, "priority" to 32) }
            // Poll instead of waiting on the shared waiter map: this path must never
            // interfere with a real file download that happens to be in flight.
            val deadline = System.currentTimeMillis() + THUMBNAIL_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                val current = runCatching { sendAs<TdApi.File>("GetFile", "fileId" to fileId) }
                    .getOrNull() ?: return null
                val currentLocal = Td.getObject(current, "local")
                val done = currentLocal?.let { Td.getBool(it, "isDownloadingCompleted") } ?: false
                val path = currentLocal?.let { Td.getString(it, "path") }.orEmpty()
                if (done && path.isNotBlank()) {
                    return runCatching { File(path).readBytes() }.getOrNull()
                        ?.takeIf { it.isNotEmpty() }
                }
                delay(150)
            }
            return null
        }

        return runCatching { File(alreadyThere).readBytes() }.getOrNull()
            ?.takeIf { it.isNotEmpty() }
    }

    suspend fun deleteFile(entity: DriveFileEntity) {
        // Prefer the ids the manifest resolves to. A legacy record can hold
        // temporary ids, which DeleteMessages silently ignores, leaving the app
        // index and the channel disagreeing. Falling back to the stored ids keeps
        // files whose messages are already gone deletable from the index.
        val resolved = runCatching { readManifest(entity) }.getOrNull()
        val ids = (resolved?.parts?.map { it.messageId }?.toLongArray()
            ?: entity.telegramMessageIds.split(",").mapNotNull { it.trim().toLongOrNull() }.toLongArray())
        if (ids.isEmpty()) return
        send(
            "DeleteMessages",
            "chatId" to entity.telegramChatId,
            "messageIds" to ids,
            "revoke" to true
        )
    }

    /** Renames a file by rewriting the header caption (part 0 only). */
    suspend fun renameFile(entity: DriveFileEntity, newName: String): DriveFileEntity {
        require(newName.isNotBlank()) { "Name cannot be empty" }
        val manifest = readManifest(entity) ?: throw IllegalStateException("Storage manifest is missing")
        val firstId = manifest.parts.firstOrNull { it.index == 0 }?.messageId
            ?: entity.telegramMessageIds.split(",").firstOrNull()?.trim()?.toLongOrNull()
            ?: throw IllegalStateException("Stored message ids are unreadable")
        rewriteHeaderCaption(entity.telegramChatId, firstId, manifest.copy(originalName = newName))
        return entity.copy(name = newName, updatedAt = System.currentTimeMillis())
    }

    /**
     * Cancels a running transfer. The transfer loop notices on its next part and
     * aborts; any in-flight Telegram download is cancelled too.
     */
    suspend fun cancel(transferId: String) {
        cancelledTransfers[transferId] = true
        running.remove(transferId)
        downloadFileIds.forEach { (fileId, id) ->
            if (id == transferId) {
                runCatching { send(Td.fn("CancelDownloadFile", "fileId" to fileId, "onlyIfPending" to false)) }
            }
        }
    }

    private suspend fun requireStorageChatId(): Long {
        val ready = _storageState.value as? StorageState.Ready
            ?: throw IllegalStateException("No storage channel is selected yet")
        return ready.chatId
    }

    // ------------------------------------------------------------------ helpers

    private fun transferState(
        id: String,
        name: String,
        direction: String,
        state: String,
        bytes: Long,
        total: Long,
        fileId: String?,
        error: String?,
        sourceUri: String? = null
    ): TransferEntity {
        val entity = TransferEntity(
            id = id,
            fileName = name,
            direction = direction,
            state = state,
            bytesTransferred = bytes,
            totalBytes = total,
            driveFileId = fileId,
            sourceUri = sourceUri,
            errorMessage = error,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
        _transferUpdates.tryEmit(entity)
        return entity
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
                        val want = minOf(buffer.size.toLong(), CHUNK_SIZE - written).toInt()
                        val read = input.read(buffer, 0, want)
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

    private fun normalizePhone(raw: String): String {
        val trimmed = raw.trim()
        val digits = trimmed.filter { it.isDigit() || it == '+' }
        return if (digits.startsWith("+")) digits else "+$digits"
    }

    private fun deviceModel(): String =
        "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim().ifBlank { "Android" }

    /**
     * Resolves the pair TDLib should authenticate with: a pair the user saved on
     * this device wins, otherwise the build-time default from `local.properties`
     * or the CI secrets.
     */
    private fun resolveCredentials(): TelegramCredentials.Resolved? {
        val buildId = BuildConfig.TELEGRAM_API_ID.trim().toIntOrNull() ?: 0
        return credentials.resolve(buildId, BuildConfig.TELEGRAM_API_HASH.trim())
    }

    /** True when a usable pair exists, from either source. */
    fun hasCredentials(): Boolean = resolveCredentials() != null

    /** API id currently in effect, or 0. Used only for display in Settings. */
    fun effectiveApiId(): Int = resolveCredentials()?.apiId ?: 0

    /**
     * Saves a user-supplied pair and restarts TDLib so it is applied immediately.
     *
     * TDLib only accepts `setTdlibParameters` once per client, so the old client
     * must be closed before the new credentials can take effect. Throws
     * [IllegalArgumentException] with a user-readable message when the values are
     * malformed; nothing is stored in that case.
     */
    suspend fun saveCredentials(apiIdRaw: String, apiHashRaw: String) {
        when (val result = credentials.save(apiIdRaw, apiHashRaw)) {
            is TelegramCredentials.Validation.Ok -> Unit
            is TelegramCredentials.Validation.Invalid ->
                throw IllegalArgumentException(result.reason)
        }
        restart()
    }

    /** Forgets the device pair and restarts, falling back to the build default. */
    suspend fun clearCredentials() {
        credentials.clear()
        restart()
    }

    /** Masked form of the api_hash, safe to render: first 4 and last 4 characters. */
    fun maskedApiHash(): String {
        val hash = when (_credentialSource.value) {
            TelegramCredentials.Resolved.Source.DEVICE -> credentials.deviceApiHash()
            else -> BuildConfig.TELEGRAM_API_HASH.trim()
        }
        return if (hash.length <= 8) "—" else "${hash.take(4)}…${hash.takeLast(4)}"
    }

    private fun describe(prefix: String, t: Throwable): String = when (t) {
        is TdException -> "$prefix: ${t.message} (code ${t.code})"
        else -> "$prefix: ${t.message ?: t.javaClass.simpleName}"
    }

    companion object {
        private const val TAG = "TelegramSession"
        const val STORAGE_TITLE = "TeleDrive - Aprax Storage"
        private const val PREF_STORAGE_CHAT_ID = "storage_chat_id"
        private const val PREF_STORAGE_TITLE = "storage_chat_title"
        private const val PREF_PHONE = "auth_phone"
        private const val DEFAULT_BUFFER = 1 shl 20 // 1 MiB
        private const val DOWNLOAD_TIMEOUT_MS = 30L * 60 * 1000

        /**
         * How long a preview waits for Telegram's thumbnail. Short on purpose: a
         * thumbnail that is not there in a few seconds means the dialog should fall
         * back to "download to preview" instead of spinning.
         */
        private const val THUMBNAIL_TIMEOUT_MS = 15L * 1000

        /**
         * Largest side of the JPEG stored as a message thumbnail.
         *
         * Telegram itself keeps thumbnails around this size, and a smaller preview
         * also keeps the upload cheap: this is generated once per part, not per byte.
         */
        private const val THUMBNAIL_MAX_PIXELS = 320

        /**
         * Upload parts larger than this get no thumbnail.
         *
         * Set just above the chunk size so an ordinary photo or a video clip of any
         * reasonable length still qualifies; only a part that is a slice of a larger
         * file can exceed it, and a still frame from a chunk is not a real preview.
         */
        private const val THUMBNAIL_SOURCE_LIMIT_BYTES = 1_600L * 1024 * 1024

        /**
         * How long to wait for the permanent id of a sent message. The document
         * has already uploaded by the time Telegram assigns it, so this only needs
         * to cover the server round-trip.
         */
        private const val SEND_TIMEOUT_MS = 2L * 60 * 1000

        /** Minimum gap between persisted progress rows for one transfer. */
        private const val PROGRESS_WRITE_INTERVAL_MS = 250L

        /** How many history pages to walk when rebuilding a lost manifest. */
        private const val RESCAN_PAGES = 20
        /** Messages per history page; 100 is TDLib's maximum. */
        private const val RESCAN_PAGE_SIZE = 100

        /** Files up to this size are a single Telegram message. */
        private const val CHUNK_THRESHOLD = 1_500L * 1024 * 1024
        /** Maximum size of one Telegram part; Telegram's hard limit is 2 GB. */
        private const val CHUNK_SIZE = 1_500L * 1024 * 1024
    }
}

/** Error surfaced from TDLib. */
class TdException(val code: Int, message: String) : Exception(message) {
    /**
     * A local copy on purpose: inside a subclass body an unqualified `message`
     * resolves to the inherited `Throwable.message`, which is `String?`, and
     * `super.message` is nullable too, so neither can be used directly.
     */
    private val text: String = message

    val isFloodWait: Boolean get() = code == 429 || text.startsWith("FLOOD_WAIT_")
    val floodWaitSeconds: Long
        get() = text.removePrefix("FLOOD_WAIT_").trim().toLongOrNull() ?: 0L
    val isUnauthorized: Boolean get() = code == 401
}

/** Thrown when the user cancels a transfer; mapped to TransferState.CANCELLED. */
class TransferCancelledException : Exception("Cancelled")

/**
 * Media kinds Telegram can store an inline preview for.
 *
 * Used on the upload side to decide whether a thumbnail can be generated, and read
 * back on the download side when picking a file out of a message.
 */
internal enum class PreviewKind { Image, Video }