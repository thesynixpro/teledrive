package com.aprax.teledrive.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aprax.teledrive.data.telegram.AuthState
import com.aprax.teledrive.data.telegram.ConnectionState
import com.aprax.teledrive.data.telegram.StorageState

/**
 * The account / storage setup surface, shown in place of the file browser whenever
 * the drive is not usable yet: nothing signed in, or no storage channel bound.
 *
 * It is a separate screen from the dashboard so "sign in" and "browse my files"
 * never compete for the same space.
 */
@Composable
fun SetupRoute(
    auth: AuthState,
    storage: StorageState,
    connection: ConnectionState,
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
    onOpenSettings: () -> Unit
) {
    LazyColumn(Modifier.fillMaxWidth()) {
        item {
            ScreenHeader(
                "Set up TeleDrive",
                "Two steps: sign in to Telegram, then choose where files are stored."
            )
            Spacer(Modifier.height(16.dp))
        }
        item {
            ConnectionCard(auth, connection, storage, profileName)
            Spacer(Modifier.height(14.dp))
        }
        item {
            StepHeader(1, "Sign in to Telegram", auth is AuthState.Ready)
            Spacer(Modifier.height(8.dp))
        }
        if (auth !is AuthState.Ready) {
            item {
                AppCard {
                    AuthPanel(
                        state = auth,
                        busy = busy,
                        onSubmitPhone = onPhone,
                        onSubmitCode = onCode,
                        onSubmitPassword = onPassword,
                        onSubmitRegistration = onRegister,
                        onRetry = onRetry,
                        onSaveCredentials = onSaveCredentials,
                        credentialsError = credentialsError
                    )
                }
                Spacer(Modifier.height(14.dp))
            }
        } else {
            item {
                AppCard {
                    Text(
                        "Signed in. Your session is stored on this device and reused next launch.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                Spacer(Modifier.height(14.dp))
            }
        }
        item {
            StepHeader(2, "Choose your storage channel", storage is StorageState.Ready)
            Spacer(Modifier.height(8.dp))
        }
        item {
            AppCard {
                if (auth !is AuthState.Ready) {
                    Text(
                        "Sign in first — the storage channel is created on your own Telegram account.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    StorageSetupPanel(
                        state = storage,
                        busy = busy,
                        onCreate = onCreateChannel,
                        onUseExisting = onUseChannel
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
        }
        item {
            AppCard {
                Text(
                    "Everything else — uploads, encryption and the app update — lives in Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                    Text("Open Settings")
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Numbered step heading with a tick once the step genuinely succeeded. */
@Composable
private fun StepHeader(step: Int, title: String, done: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .padding(end = 10.dp)
                .size(26.dp)
                .background(
                    if (done) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                if (done) "✓" else step.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = if (done) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        SectionTitle(title)
    }
}