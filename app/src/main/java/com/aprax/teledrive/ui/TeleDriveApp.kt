package com.aprax.teledrive.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.aprax.teledrive.data.local.DriveFileEntity
import com.aprax.teledrive.data.local.TransferState
import com.aprax.teledrive.data.telegram.AuthState
import com.aprax.teledrive.data.telegram.StorageState
import com.aprax.teledrive.update.ApkUpdater
import com.aprax.teledrive.update.UpdateState

/**
 * How long the launch screen is guaranteed to stay, at minimum, after TDLib reports a
 * real state. Only a flicker guard: it is never used to hide slow work.
 */
private const val SPLASH_MIN_VISIBLE_MS = 600L

/**
 * Upper bound on the launch screen. If TDLib never leaves [AuthState.Initializing] the
 * splash would otherwise be permanent and the user could never reach login or Settings,
 * so after this the normal UI takes over and reports the real (unfinished) state itself.
 */
private const val SPLASH_MAX_VISIBLE_MS = 20_000L

/**
 * The five destinations of the bottom bar.
 *
 * Transfers is deliberately *not* one of them: a queue is something you check while
 * it runs, not a place you browse, so it is a top-bar surface with a live badge and
 * the bar keeps the five peers the drive actually has.
 */
private enum class Tab(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Default.CloudUpload),
    MyDrive("My Drive", Icons.Default.Folder),
    Gallery("Gallery", Icons.Default.Image),
    Search("Search", Icons.Default.Search),
    Settings("Settings", Icons.Default.Settings)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TeleDriveApp(vm: DriveViewModel = viewModel()) {
    var selected by remember { mutableStateOf(Tab.Home) }
    // Which list the My Drive tab shows. Lives here so Home's shortcut cards can
    // land on Favourites/Trash directly.
    var section by remember { mutableStateOf(DriveSection.MyDrive) }
    // True while the transfer queue covers the tab content.
    var showTransfers by remember { mutableStateOf(false) }
    var creatingFolder by remember { mutableStateOf(false) }
    var encryptUploads by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val auth by vm.authState.collectAsStateWithLifecycle()
    val storage by vm.storageState.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val files by vm.files.collectAsStateWithLifecycle()
    val recent by vm.recentFiles.collectAsStateWithLifecycle()
    val rootItems by vm.rootItems.collectAsStateWithLifecycle()
    val folderItems by vm.folderItems.collectAsStateWithLifecycle()
    val breadcrumb by vm.breadcrumb.collectAsStateWithLifecycle()
    val currentFolderId by vm.currentFolderId.collectAsStateWithLifecycle()
    val favoriteItems by vm.favoriteItems.collectAsStateWithLifecycle()
    val trashedItems by vm.trashedItems.collectAsStateWithLifecycle()
    val allFolders by vm.allFolders.collectAsStateWithLifecycle()
    val folderCount by vm.folderCount.collectAsStateWithLifecycle()
    val favoriteCount by vm.favoriteCount.collectAsStateWithLifecycle()
    val trashCount by vm.trashCount.collectAsStateWithLifecycle()
    val imageSize by vm.imageSize.collectAsStateWithLifecycle()
    val videoSize by vm.videoSize.collectAsStateWithLifecycle()
    val audioSize by vm.audioSize.collectAsStateWithLifecycle()
    val documentSize by vm.documentSize.collectAsStateWithLifecycle()
    val transfers by vm.transfers.collectAsStateWithLifecycle()
    val totalSize by vm.totalSize.collectAsStateWithLifecycle()
    val fileCount by vm.fileCount.collectAsStateWithLifecycle()
    val gridThumbnails by vm.gridThumbnails.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val credentialsAvailable by vm.credentialsAvailable.collectAsStateWithLifecycle()
    val credentialSource by vm.credentialSource.collectAsStateWithLifecycle()
    val apiIdInUse by vm.apiIdInUse.collectAsStateWithLifecycle()
    val maskedApiHash by vm.maskedApiHash.collectAsStateWithLifecycle()
    val credentialsError by vm.credentialsError.collectAsStateWithLifecycle()
    val downloadFolder by vm.downloadFolder.collectAsStateWithLifecycle()

    // Non-null while the preview dialog is open. Kept here (not inside a route) so
    // it survives tab switches and every list can open it.
    var previewFile by remember { mutableStateOf<DriveFileEntity?>(null) }
    // Telegram's thumbnail for the file being previewed, loaded without downloading
    // it. Null means "none available (yet)" — the dialog says so rather than guessing.
    val thumbnailState by vm.thumbnail.collectAsStateWithLifecycle()
    val thumbnailLoading by vm.thumbnailLoading.collectAsStateWithLifecycle()

    // The updater owns its own state machine; the UI only reads it.
    val updater = remember { ApkUpdater(context) }
    val updateState by updater.state.collectAsStateWithLifecycle()

    // Whether Android will currently let this app hand an APK to the installer.
    // Re-read on every resume: the user grants "install unknown apps" on a different
    // screen, so a value cached when the card first composed would be stale.
    var canInstallUpdates by remember { mutableStateOf(updater.canInstallPackages()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canInstallUpdates = updater.canInstallPackages()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Show the masked values as soon as they are read from the encrypted store.
    LaunchedEffect(Unit) { vm.refreshCredentials() }

    // Surface real errors; never fake a success message.
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.clearMessage()
        }
    }

    // One-shot note when an existing channel was adopted instead of a duplicate.
    val reusedChannel by vm.reusedChannelNotice.collectAsStateWithLifecycle()
    LaunchedEffect(reusedChannel) {
        reusedChannel?.let {
            snackbar.showSnackbar("Reused your existing channel \"$it\" — no new channel created.")
            vm.acknowledgeReusedChannel()
        }
    }

    /*
     * The launch screen. It is shown while the very first TDLib state has not
     * arrived yet, which is the only honest definition of "still starting up":
     * AuthState.Initializing means the client has not finished loading its database.
     * It is dismissed as soon as a real state is known, so it never delays a signed-in
     * user behind a timer.
     *
     * Both guards live here rather than in the splash itself, so the splash stays a
     * dumb view of [auth] with no clock of its own:
     *  * SPLASH_MIN_VISIBLE_MS is only a *minimum*, so a fast start does not flicker;
     *  * SPLASH_MAX_VISIBLE_MS is a hard stop. If TDLib never leaves Initializing
     *    (no network, corrupt database, a client that silently died) the splash would
     *    otherwise cover the app forever with no escape. After this long we hand over
     *    to the normal UI, which truthfully shows "Starting..." and still lets the
     *    user reach Settings.
     */
    var splashDone by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(auth) {
        if (auth !is AuthState.Initializing) {
            // A short floor, so a warm start does not flash the splash for one frame.
            delay(SPLASH_MIN_VISIBLE_MS)
            splashDone = true
        }
    }
    LaunchedEffect(Unit) {
        // Safety net: never let a stuck TDLib client trap the user on the splash.
        delay(SPLASH_MAX_VISIBLE_MS)
        splashDone = true
    }

    if (!splashDone) {
        SplashScreen(
            status = when (auth) {
                is AuthState.Initializing -> "Starting Telegram..."
                is AuthState.NotConfigured -> "Checking API credentials..."
                else -> "Ready"
            }
        )
        return
    }
    // PART_TWO
    val uploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            // Persist read access so a retry after an app restart still resolves the URI.
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            // Upload into the folder the user is standing in, not always the root.
            vm.upload(uri, encryptUploads, currentFolderId)
            showTransfers = true
        }
    }

    // Folder picker for the download location. The tree permission must be taken
    // explicitly, otherwise the grant dies with the process and later downloads
    // could no longer write into the chosen folder.
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val granted = runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }.isSuccess
            if (granted) {
                vm.setDownloadFolder(uri.toString(), folderLabel(uri))
            } else {
                scope.launch { snackbar.showSnackbar("Could not keep access to that folder") }
            }
            selected = Tab.Settings
        }
    }

    val ready = auth is AuthState.Ready && storage is StorageState.Ready
    val activeTransfers = transfers.count {
        it.state == TransferState.RUNNING || it.state == TransferState.QUEUED
    }
    val failedTransfers = transfers.count { it.state == TransferState.FAILED }

    // Leaves the folder browser at the drive root. Used when the tab changes, so
    // coming back to My Drive never lands mid-tree by accident.
    fun resetFolder() {
        vm.closeFolder()
        section = DriveSection.MyDrive
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(32.dp)
                                .background(MaterialTheme.colorScheme.primary, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Default.CloudUpload,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            if (showTransfers) "Transfers" else selected.label,
                            fontWeight = FontWeight.Medium
                        )
                    }
                },
                navigationIcon = {
                    // Back out of the transfer queue, or out of a folder, before
                    // anything else — a single predictable place for "up".
                    when {
                        showTransfers -> IconButton(onClick = { showTransfers = false }) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back to the drive"
                            )
                        }
                        selected == Tab.MyDrive && section == DriveSection.MyDrive && currentFolderId != null ->
                            IconButton(onClick = { vm.openFolder(parentOf(currentFolderId, breadcrumb)) }) {
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Up one folder"
                                )
                            }
                    }
                },
                actions = {
                    if (ready) {
                        IconButton(onClick = { showTransfers = !showTransfers }) {
                            BadgedBox(
                                badge = {
                                    if (activeTransfers > 0) {
                                        Badge { Text(activeTransfers.toString()) }
                                    } else if (failedTransfers > 0) {
                                        Badge(containerColor = MaterialTheme.colorScheme.error) {
                                            Text(failedTransfers.toString())
                                        }
                                    }
                                }
                            ) {
                                Icon(Icons.Default.SwapVert, contentDescription = "Transfers")
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                )
            )
        },
        floatingActionButton = {
            if (ready && !showTransfers && (selected == Tab.Home || selected == Tab.MyDrive)) {
                ExtendedFloatingActionButton(
                    onClick = { uploadPicker.launch(arrayOf("*/*")) },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("Upload") }
                )
            }
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selected == tab,
                        onClick = {
                            if (tab == Tab.MyDrive && (selected == Tab.MyDrive) && currentFolderId != null) {
                                // Second tap on the active tab returns to the root.
                                resetFolder()
                            } else if (tab != selected) {
                                resetFolder()
                                selected = tab
                            }
                            showTransfers = false
                        },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            if (showTransfers) {
                TransfersRoute(
                    transfers = transfers,
                    onCancel = vm::cancelTransfer,
                    onRetry = vm::retryTransfer,
                    onClear = vm::clearFinishedTransfers
                )
            } else {
                when (selected) {
                    Tab.Home -> DashboardTab(
                        auth = auth,
                        storage = storage,
                        connection = connection,
                        ready = ready,
                        profileName = profile?.displayName,
                        recent = recent,
                        totalSize = totalSize,
                        fileCount = fileCount,
                        folderCount = folderCount,
                        favoriteCount = favoriteCount,
                        trashCount = trashCount,
                        imageSize = imageSize,
                        videoSize = videoSize,
                        audioSize = audioSize,
                        documentSize = documentSize,
                        encryptUploads = encryptUploads,
                        onEncryptChange = { encryptUploads = it },
                        onPickFile = { uploadPicker.launch(arrayOf("*/*")) },
                        onNewFolder = { creatingFolder = true },
                        onOpenFiles = {
                            section = DriveSection.MyDrive
                            vm.openFolder(null)
                            selected = Tab.MyDrive
                        },
                        onOpenGallery = { selected = Tab.Gallery },
                        onOpenFavorites = {
                            section = DriveSection.Favorites
                            vm.openFolder(null)
                            selected = Tab.MyDrive
                        },
                        onOpenTrash = {
                            section = DriveSection.Trash
                            vm.openFolder(null)
                            selected = Tab.MyDrive
                        },
                        onFileOpen = { previewFile = it },
                        onOpenSetup = {
                            section = DriveSection.MyDrive
                            vm.openFolder(null)
                            selected = Tab.MyDrive
                        },
                        onPhone = vm::submitPhoneNumber,
                        onCode = vm::submitCode,
                        onPassword = vm::submitPassword,
                        onRegister = vm::submitRegistration,
                        onRetry = vm::restart,
                        onSaveCredentials = { id, hash ->
                            vm.clearCredentialsError()
                            vm.saveCredentials(id, hash)
                        },
                        credentialsError = credentialsError,
                        busy = busy,
                        onCreateChannel = vm::createStorageChannel,
                        onUseChannel = vm::useExistingChannel
                    )
                    Tab.MyDrive -> DriveTab(
                        section = section,
                        onSectionChange = { next ->
                            section = next
                            // Favourites and trash are flat, so the folder walk
                            // must not stay active while they are shown.
                            vm.openFolder(null)
                        },
                        onOpenSetup = {
                            section = DriveSection.MyDrive
                            vm.openFolder(null)
                            selected = Tab.Home
                        },
                        auth = auth,
                        storage = storage,
                        connection = connection,
                        profileName = profile?.displayName,
                        busy = busy,
                        credentialsError = credentialsError,
                        onPhone = vm::submitPhoneNumber,
                        onCode = vm::submitCode,
                        onPassword = vm::submitPassword,
                        onRegister = vm::submitRegistration,
                        onRetry = vm::restart,
                        onSaveCredentials = { id, hash ->
                            vm.clearCredentialsError()
                            vm.saveCredentials(id, hash)
                        },
                        onCreateChannel = vm::createStorageChannel,
                        onUseChannel = vm::useExistingChannel,
                        rootItems = rootItems,
                        folderItems = folderItems,
                        breadcrumb = breadcrumb,
                        currentFolderId = currentFolderId,
                        onOpenFolder = { vm.openFolder(it.id) },
                        onNavigateTo = { vm.openFolder(it) },
                        favorites = favoriteItems,
                        trashed = trashedItems,
                        allFolders = allFolders,
                        transfers = transfers,
                        ready = ready,
                        onRestore = vm::restoreFromTrash,
                        onDeleteForever = vm::deletePermanently,
                        onEmptyTrash = vm::emptyTrash,
                        onOpen = { previewFile = it },
                        onDownload = {
                            vm.download(it)
                            showTransfers = true
                        },
                        onToggleFavorite = vm::toggleFavorite,
                        onTrash = vm::delete,
                        onTrashMany = vm::deleteMany,
                        onDownloadMany = { list ->
                            vm.downloadMany(list)
                            showTransfers = true
                        },
                        onRename = vm::rename,
                        onCreateFolder = { name -> vm.createFolder(name, currentFolderId) },
                        onMove = { entity, destination -> vm.moveTo(entity, destination) }
                    )
                    Tab.Gallery -> GalleryRoute(
                        files = files,
                        thumbnails = gridThumbnails,
                        onEnsureThumbnail = vm::ensureGridThumbnail,
                        onOpen = { previewFile = it },
                        onDownloadMany = { list ->
                            vm.downloadMany(list)
                            showTransfers = true
                        },
                        onTrashMany = vm::deleteMany,
                        onFavoriteMany = { list -> list.forEach { vm.toggleFavorite(it) } },
                        ready = ready
                    )
                    Tab.Search -> SearchRoute(
                        files = files,
                        transfers = transfers,
                        ready = ready,
                        onOpen = { previewFile = it },
                        onDownload = {
                            vm.download(it)
                            showTransfers = true
                        },
                        onToggleFavorite = vm::toggleFavorite,
                        onTrash = vm::delete,
                        onTrashMany = vm::deleteMany,
                        onDownloadMany = { list ->
                            vm.downloadMany(list)
                            showTransfers = true
                        },
                        onBrowse = {
                            section = DriveSection.MyDrive
                            vm.openFolder(null)
                            selected = Tab.MyDrive
                        },
                        // A matched folder can sit anywhere in the index, so go to My
                        // Drive first and open it there rather than fetching a preview
                        // of something that has no bytes of its own.
                        onOpenFolder = { folder ->
                            section = DriveSection.MyDrive
                            vm.openFolder(folder.id)
                            selected = Tab.MyDrive
                        }
                    )
                    Tab.Settings -> SettingsRoute(
                        auth = auth,
                        storage = storage,
                        connection = connection,
                        profileName = profile?.displayName,
                        profilePhone = profile?.phone,
                        totalSize = totalSize,
                        fileCount = fileCount,
                        encryptUploads = encryptUploads,
                        onEncryptChange = { encryptUploads = it },
                        busy = busy,
                        onLogOut = vm::logOut,
                        credentialsAvailable = credentialsAvailable,
                        credentialSource = credentialSource,
                        apiIdInUse = apiIdInUse,
                        maskedApiHash = maskedApiHash,
                        credentialsError = credentialsError,
                        onSaveCredentials = { id, hash ->
                            vm.clearCredentialsError()
                            vm.saveCredentials(id, hash)
                        },
                        onClearCredentials = {
                            vm.clearCredentialsError()
                            vm.clearCredentials()
                        },
                        appVersionName = vm.appVersionName,
                        appVersionCode = vm.appVersionCode,
                        updateState = updateState,
                        onCheckUpdate = { updater.checkForUpdate() },
                        onDownloadUpdate = {
                            (updateState as? UpdateState.Available)?.let { updater.download(it.info) }
                        },
                        onInstallUpdate = { apk ->
                            // Android 8+ refuses an install from an app that has not been
                            // granted "install unknown apps", and the refusal looks like a
                            // generic "can't open file". Ask first, explain, and let the
                            // user come back and tap again — the APK stays downloaded.
                            if (updater.canInstallPackages()) {
                                runCatching { updater.install(apk) }.onFailure {
                                    scope.launch {
                                        snackbar.showSnackbar(
                                            it.message ?: "Could not open the installer"
                                        )
                                    }
                                }
                            } else {
                                updater.openInstallSettings()
                                scope.launch {
                                    snackbar.showSnackbar(
                                        "Allow \"Install unknown apps\" for TeleDrive, then tap Install update again."
                                    )
                                }
                            }
                        },
                        onCancelUpdate = { updater.cancelDownload() },
                        onOpenInstallSettings = { updater.openInstallSettings() },
                        canInstallUpdates = canInstallUpdates,
                        downloadFolder = downloadFolder,
                        onPickDownloadFolder = { folderPicker.launch(null) },
                        onClearDownloadFolder = { vm.setDownloadFolder(null) }
                    )
                }
            }
        }
    }
    // PART_NINE
    // New folder from Home needs to know which folder is open, so the dialog lives
    // here instead of inside a single tab.
    if (creatingFolder) {
        NewFolderDialog(
            onCreate = { name ->
                creatingFolder = false
                vm.createFolder(name, currentFolderId)
            },
            onDismiss = { creatingFolder = false }
        )
    }

    // Preview sits outside the Scaffold body so it can cover the bottom bar too.
    val showing = previewFile
    if (showing != null) {
        // Follow the indexed row instead of a snapshot: a rename or a delete that
        // happens while the dialog is open must not leave stale text behind.
        val live = files.firstOrNull { it.id == showing.id }
        LaunchedEffect(showing.id, live) {
            if (live == null) previewFile = null
        }
        // The online preview: Telegram's thumbnail, fetched without downloading the
        // file. Restarted only when a different file is opened.
        LaunchedEffect(showing.id) { vm.loadThumbnail(showing) }
        // A download started from this tab must become visible when it finishes, so the
        // on-disk copy is re-resolved every time a transfer for this file completes.
        val completed = transfers.count {
            it.driveFileId == showing.id && it.state == TransferState.COMPLETED
        }
        val local = remember(live?.name, completed) { live?.let { vm.localCopy(it) } }
        // Only trust a cached thumbnail that belongs to this exact file.
        val thumbnail = thumbnailState?.takeIf { it.first == showing.id }?.second
        if (live != null) {
            val kind = fileKindOf(live.name, live.mimeType)
            val isMedia = kind == FileKind.Image || kind == FileKind.Video
            if (isMedia) {
                // Media gets the whole window: a photo squeezed into a 240 dp dialog
                // box is a thumbnail, and a video needs a player, not a still frame.
                FullScreenViewer(
                    file = live,
                    kind = kind,
                    localCopy = local,
                    thumbnail = thumbnail,
                    loadingThumbnail = thumbnailLoading && thumbnail == null,
                    onDownload = { vm.download(live) },
                    onOpenExternally = { local?.let { vm.openExternally(it) } },
                    onDismiss = { previewFile = null }
                )
            } else {
                PreviewDialog(
                    file = live,
                    localCopy = local,
                    thumbnail = thumbnail,
                    loadingThumbnail = thumbnailLoading && thumbnail == null,
                    onDownload = { vm.download(live) },
                    onOpenExternally = { local?.let { vm.openExternally(it) } },
                    onDismiss = { previewFile = null }
                )
            }
        }
    }
}

/**
 * Friendly name for a picked folder URI.
 *
 * SAF tree URIs look like `content://com.android.externalstorage.documents/tree/primary%3ADownload`,
 * so the last path segment is decoded and its `primary:` prefix dropped to show
 * `Download` instead. Falls back to the raw URI if nothing better is available.
 */
private fun folderLabel(uri: android.net.Uri): String {
    val segment = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
    val decoded = runCatching { android.net.Uri.decode(segment) }.getOrDefault(segment)
    val friendly = decoded.substringAfterLast(':').ifBlank { decoded }
    return friendly.ifBlank { uri.toString() }
}

/**
 * The Home tab: the dashboard once the drive is usable, the two-step setup when it
 * is not. The "is this drive ready?" question is answered once, here, instead of
 * being repeated inside every card.
 */
@Composable
private fun DashboardTab(
    auth: AuthState,
    storage: StorageState,
    connection: com.aprax.teledrive.data.telegram.ConnectionState,
    ready: Boolean,
    profileName: String?,
    recent: List<DriveFileEntity>,
    totalSize: Long,
    fileCount: Int,
    folderCount: Int,
    favoriteCount: Int,
    trashCount: Int,
    imageSize: Long,
    videoSize: Long,
    audioSize: Long,
    documentSize: Long,
    encryptUploads: Boolean,
    onEncryptChange: (Boolean) -> Unit,
    onPickFile: () -> Unit,
    onNewFolder: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenGallery: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenTrash: () -> Unit,
    onFileOpen: (DriveFileEntity) -> Unit,
    onOpenSetup: () -> Unit,
    onPhone: (String) -> Unit,
    onCode: (String) -> Unit,
    onPassword: (String) -> Unit,
    onRegister: (String, String) -> Unit,
    onRetry: () -> Unit,
    onSaveCredentials: (String, String) -> Unit,
    credentialsError: String?,
    busy: Boolean,
    onCreateChannel: () -> Unit,
    onUseChannel: (Long) -> Unit
) {
    if (!ready) {
        // The real setup flow: sign in, then bind the storage channel. Shown instead
        // of an empty dashboard, which would otherwise look like a broken drive.
        SetupRoute(
            auth = auth,
            storage = storage,
            connection = connection,
            profileName = profileName,
            busy = busy,
            credentialsError = credentialsError,
            onPhone = onPhone,
            onCode = onCode,
            onPassword = onPassword,
            onRegister = onRegister,
            onRetry = onRetry,
            onSaveCredentials = onSaveCredentials,
            onCreateChannel = onCreateChannel,
            onUseChannel = onUseChannel,
            onOpenSettings = onOpenSetup
        )
        return
    }
    DashboardRoute(
        auth = auth,
        storage = storage,
        connection = connection,
        recent = recent,
        totalSize = totalSize,
        fileCount = fileCount,
        folderCount = folderCount,
        favoriteCount = favoriteCount,
        trashCount = trashCount,
        imageSize = imageSize,
        videoSize = videoSize,
        audioSize = audioSize,
        documentSize = documentSize,
        encryptUploads = encryptUploads,
        onEncryptChange = onEncryptChange,
        onPickFile = onPickFile,
        onNewFolder = onNewFolder,
        onOpenFiles = onOpenFiles,
        onOpenGallery = onOpenGallery,
        onOpenFavorites = onOpenFavorites,
        onOpenTrash = onOpenTrash,
        onFileOpen = onFileOpen
    )
}

/**
 * The My Drive tab: the folder browser, or the setup screen when the drive cannot be
 * read yet, so the tab never shows an empty list to a user who has not signed in.
 */
@Composable
private fun DriveTab(
    section: DriveSection,
    onSectionChange: (DriveSection) -> Unit,
    onOpenSetup: () -> Unit,
    auth: AuthState,
    storage: StorageState,
    connection: com.aprax.teledrive.data.telegram.ConnectionState,
    profileName: String?,
    busy: Boolean,
    credentialsError: String?,
    onPhone: (String) -> Unit,
    onCode: (String) -> Unit,
    onPassword: (String) -> Unit,
    onRegister: (String, String) -> Unit,
    onRetry: () -> Unit,
    onSaveCredentials: (String, String) -> Unit,
    onCreateChannel: () -> Unit,
    onUseChannel: (Long) -> Unit,
    rootItems: List<DriveFileEntity>,
    folderItems: List<DriveFileEntity>,
    breadcrumb: List<DriveFileEntity>,
    currentFolderId: String?,
    onOpenFolder: (DriveFileEntity) -> Unit,
    onNavigateTo: (String?) -> Unit,
    favorites: List<DriveFileEntity>,
    trashed: List<DriveFileEntity>,
    allFolders: List<DriveFileEntity>,
    transfers: List<com.aprax.teledrive.data.local.TransferEntity>,
    ready: Boolean,
    onRestore: (DriveFileEntity) -> Unit,
    onDeleteForever: (DriveFileEntity) -> Unit,
    onEmptyTrash: () -> Unit,
    onOpen: (DriveFileEntity) -> Unit,
    onDownload: (DriveFileEntity) -> Unit,
    onToggleFavorite: (DriveFileEntity) -> Unit,
    onTrash: (DriveFileEntity) -> Unit,
    onTrashMany: (List<DriveFileEntity>) -> Unit,
    onDownloadMany: (List<DriveFileEntity>) -> Unit,
    onRename: (DriveFileEntity, String) -> Unit,
    onCreateFolder: (String) -> Unit,
    onMove: (DriveFileEntity, String?) -> Unit
) {
    if (!ready) {
        SetupRoute(
            auth = auth,
            storage = storage,
            connection = connection,
            profileName = profileName,
            busy = busy,
            credentialsError = credentialsError,
            onPhone = onPhone,
            onCode = onCode,
            onPassword = onPassword,
            onRegister = onRegister,
            onRetry = onRetry,
            onSaveCredentials = onSaveCredentials,
            onCreateChannel = onCreateChannel,
            onUseChannel = onUseChannel,
            onOpenSettings = onOpenSetup
        )
        return
    }
    DriveBrowserRoute(
        section = section,
        onSectionChange = onSectionChange,
        rootItems = rootItems,
        folderItems = folderItems,
        breadcrumb = breadcrumb,
        currentFolderId = currentFolderId,
        onOpenFolder = onOpenFolder,
        onNavigateTo = onNavigateTo,
        favorites = favorites,
        trashed = trashed,
        onRestore = onRestore,
        onDeleteForever = onDeleteForever,
        onEmptyTrash = onEmptyTrash,
        transfers = transfers,
        ready = ready,
        allFolders = allFolders,
        onOpen = onOpen,
        onDownload = onDownload,
        onToggleFavorite = onToggleFavorite,
        onTrash = onTrash,
        onTrashMany = onTrashMany,
        onDownloadMany = onDownloadMany,
        onRename = onRename,
        onCreateFolder = onCreateFolder,
        onMove = onMove
    )
}

/**
 * Parent id of [folderId], for the "up one folder" action.
 *
 * Read from the breadcrumb the ViewModel already resolved from the index, so the UI
 * never guesses a parent from a partial list.
 */
private fun parentOf(folderId: String?, trail: List<DriveFileEntity>): String? {
    if (folderId == null) return null
    val index = trail.indexOfFirst { it.id == folderId }
    return if (index <= 0) null else trail[index - 1].id
}