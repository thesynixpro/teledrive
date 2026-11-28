package com.aprax.teledrive.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aprax.teledrive.data.telegram.AuthState
import com.aprax.teledrive.data.telegram.StorageState

private enum class Tab(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Default.Home),
    Files("Files", Icons.Default.Folder),
    Transfers("Transfers", Icons.Default.SwapVert),
    Recent("Recent", Icons.Default.History),
    Settings("Settings", Icons.Default.Settings)
}

@Composable
fun TeleDriveApp(vm: DriveViewModel = viewModel()) {
    var selected by remember { mutableStateOf(Tab.Home) }
    var encryptUploads by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current

    val auth by vm.authState.collectAsStateWithLifecycle()
    val storage by vm.storageState.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val files by vm.files.collectAsStateWithLifecycle()
    val recent by vm.recentFiles.collectAsStateWithLifecycle()
    val transfers by vm.transfers.collectAsStateWithLifecycle()
    val totalSize by vm.totalSize.collectAsStateWithLifecycle()
    val fileCount by vm.fileCount.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val credentialsAvailable by vm.credentialsAvailable.collectAsStateWithLifecycle()
    val credentialSource by vm.credentialSource.collectAsStateWithLifecycle()
    val apiIdInUse by vm.apiIdInUse.collectAsStateWithLifecycle()
    val maskedApiHash by vm.maskedApiHash.collectAsStateWithLifecycle()
    val credentialsError by vm.credentialsError.collectAsStateWithLifecycle()

    // Show the masked values as soon as they are read from the encrypted store.
    LaunchedEffect(Unit) { vm.refreshCredentials() }

    // Surface real errors; never fake a success message.
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            vm.clearMessage()
        }
    }

    val uploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            // Persist read access so a retry after an app restart still resolves the URI.
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            vm.upload(uri, encryptUploads)
            selected = Tab.Transfers
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                Tab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selected == tab,
                        onClick = { selected = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) }
                    )
                }
            }
        },
        floatingActionButton = {
            val uploadReady = auth is AuthState.Ready && storage is StorageState.Ready
            if (uploadReady && (selected == Tab.Home || selected == Tab.Files)) {
                FloatingActionButton(
                    onClick = { uploadPicker.launch(arrayOf("*/*")) },
                    containerColor = MaterialTheme.colorScheme.primary
                ) { Icon(Icons.Default.CloudUpload, contentDescription = "Upload a file") }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(16.dp))
            when (selected) {
                Tab.Home -> HomeRoute(
                    auth = auth,
                    storage = storage,
                    connection = connection,
                    files = files,
                    transfers = transfers,
                    totalSize = totalSize,
                    fileCount = fileCount,
                    profileName = profile?.displayName,
                    busy = busy,
                    encryptUploads = encryptUploads,
                    onEncryptChange = { encryptUploads = it },
                    onPickFile = { uploadPicker.launch(arrayOf("*/*")) },
                    onBrowseFiles = { selected = Tab.Files },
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
                    onCreateChannel = vm::createStorageChannel,
                    onUseChannel = vm::useExistingChannel,
                    onDownload = vm::download,
                    onDelete = vm::delete,
                    onRename = vm::rename
                )
                Tab.Files -> FilesRoute(
                    auth = auth,
                    files = files,
                    busy = busy,
                    onPickFile = { uploadPicker.launch(arrayOf("*/*")) },
                    onDownload = vm::download,
                    onDelete = vm::delete,
                    onRename = vm::rename
                )
                Tab.Transfers -> TransfersRoute(
                    transfers = transfers,
                    onCancel = vm::cancelTransfer,
                    onRetry = vm::retryTransfer,
                    onClear = vm::clearFinishedTransfers
                )
                Tab.Recent -> RecentRoute(recent = recent, onOpen = { selected = Tab.Files })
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
                    }
                )
            }
        }
    }
}