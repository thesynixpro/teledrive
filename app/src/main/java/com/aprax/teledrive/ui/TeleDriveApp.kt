package com.aprax.teledrive.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private enum class Tab(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Default.Home),
    Files("Files", Icons.Default.Folder),
    Transfers("Transfers", Icons.Default.SwapVert),
    Recent("Recent", Icons.Default.History),
    Settings("Settings", Icons.Default.Settings)
}

@Composable
fun TeleDriveApp() {
    var selected by remember { mutableStateOf(Tab.Home) }
    var selectedFile by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            context.contentResolver.takePersistableUriPermission(
                it, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            selectedFile = it.lastPathSegment ?: "Selected file"
            selected = Tab.Transfers
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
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
            if (selected == Tab.Home || selected == Tab.Files) {
                FloatingActionButton(
                    onClick = { filePicker.launch(arrayOf("*/*")) },
                    containerColor = MaterialTheme.colorScheme.primary
                ) { Icon(Icons.Default.CloudUpload, contentDescription = "Upload") }
            }
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(18.dp))
            when (selected) {
                Tab.Home -> HomeScreen(onUpload = { filePicker.launch(arrayOf("*/*")) })
                Tab.Files -> FilesScreen(onUpload = { filePicker.launch(arrayOf("*/*")) })
                Tab.Transfers -> TransfersScreen(selectedFile)
                Tab.Recent -> RecentScreen()
                Tab.Settings -> SettingsScreen()
            }
        }
    }
}

@Composable
private fun Header(title: String, subtitle: String) {
    Text(title, fontSize = 27.sp, fontWeight = FontWeight.Bold)
    Spacer(Modifier.height(4.dp))
    Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun HomeScreen(onUpload: () -> Unit) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Header("TeleDrive", "Your personal Telegram-powered drive")
        }
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Cloud, tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(30.dp), contentDescription = null)
                        Spacer(Modifier.width(10.dp))
                        Text("Cloud storage", fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.weight(1f))
                        AssistChip(onClick = {}, label = { Text("Not connected") })
                    }
                    Spacer(Modifier.height(18.dp))
                    Text("Connect your Telegram account", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Telegram login and private-channel setup will be enabled after TDLib authentication is configured.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(14.dp))
                    Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Send, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Connect Telegram — coming next")
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard("Files", "0", Icons.Default.Folder, Modifier.weight(1f))
                StatCard("Transfers", "0", Icons.Default.SwapVert, Modifier.weight(1f))
            }
        }
        item {
            SectionTitle("Quick actions")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                QuickAction("Upload file", Icons.Default.UploadFile, onUpload, Modifier.weight(1f))
                QuickAction("Browse files", Icons.Default.FolderOpen, {}, Modifier.weight(1f))
            }
        }
        item {
            SectionTitle("Recent activity")
            EmptyCard("Nothing here yet", "Your uploaded files and recent activity will appear here.")
        }
        item {
            Text("Storage is not unlimited. Telegram file-size, rate and account limits apply.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun FilesScreen(onUpload: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Header("My Files", "Browse your cloud library")
        OutlinedTextField(
            value = "", onValueChange = {}, readOnly = true,
            placeholder = { Text("Search files (coming soon)") },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = true, onClick = {}, label = { Text("All files") })
            FilterChip(selected = false, onClick = {}, label = { Text("Folders") })
            FilterChip(selected = false, onClick = {}, label = { Text("Media") })
        }
        EmptyCard("Your drive is empty", "Upload a file to start building your library.")
        Button(onClick = onUpload, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.CloudUpload, null)
            Spacer(Modifier.width(8.dp))
            Text("Choose a file")
        }
    }
}

@Composable
private fun TransfersScreen(file: String?) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Header("Transfers", "Manage uploads and downloads")
        if (file != null) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Selected locally", fontWeight = FontWeight.SemiBold)
                    Text(file, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Text("Not uploaded: Telegram connection is not configured yet.",
                        color = MaterialTheme.colorScheme.error)
                }
            }
        }
        EmptyCard("No active transfers", "Upload queue and progress will appear here.")
    }
}

@Composable
private fun RecentScreen() {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Header("Recent", "Your latest files and activity")
        EmptyCard("No recent files", "Files you access will appear here.")
    }
}

@Composable
private fun SettingsScreen() {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Header("Settings", "Account, security and preferences")
        SettingsRow(Icons.Default.Send, "Telegram account", "Not connected")
        SettingsRow(Icons.Default.Lock, "App lock", "Coming soon")
        SettingsRow(Icons.Default.Security, "Encryption", "AES-GCM foundation planned")
        SettingsRow(Icons.Default.Wifi, "Wi-Fi only uploads", "Coming soon")
        SettingsRow(Icons.Default.Info, "About", "TeleDrive - Aprax • 0.1.0")
    }
}

@Composable
private fun StatCard(title: String, value: String, icon: ImageVector, modifier: Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(12.dp))
            Text(value, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(title, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun QuickAction(title: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier) {
    Card(
        modifier.clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(16.dp)) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(10.dp))
            Text(title, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

@Composable
private fun EmptyCard(title: String, description: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Default.CloudOff, modifier = Modifier.size(34.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant, contentDescription = null)
            Spacer(Modifier.height(10.dp))
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SettingsRow(icon: ImageVector, title: String, subtitle: String) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}
