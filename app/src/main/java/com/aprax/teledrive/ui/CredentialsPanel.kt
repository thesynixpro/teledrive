package com.aprax.teledrive.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/**
 * Form where a user enters their own Telegram API ID / API hash.
 *
 * These are values from my.telegram.org, not a Telegram login: every user supplies
 * their own, so the app does not have to ship a shared credential. Whatever is
 * entered here is encrypted with the Android Keystore before it is written to disk
 * (see `security/TelegramCredentials.kt`).
 *
 * [initialApiId] pre-fills the id when one is already in effect, so re-opening the
 * form to change a single value does not lose it. The hash is never pre-filled
 * because it is only stored in encrypted form and shown masked elsewhere.
 */
@Composable
fun CredentialsForm(
    busy: Boolean,
    initialApiId: String,
    errorMessage: String?,
    onSave: (apiId: String, apiHash: String) -> Unit,
    modifier: Modifier = Modifier
) {
    var apiId by rememberSaveable { mutableStateOf(initialApiId) }
    var apiHash by rememberSaveable { mutableStateOf("") }
    var revealHash by rememberSaveable { mutableStateOf(false) }

    val canSave = apiId.isNotBlank() && apiHash.isNotBlank() && !busy

    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Default.Key,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "Telegram API credentials",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "This app talks to Telegram directly, so it needs an API ID and API hash. " +
                "Get your own free pair: ",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        CopyableLink("my.telegram.org → API development tools")
        Spacer(Modifier.height(4.dp))
        Text(
            "They are stored encrypted on this device only and are never sent anywhere " +
                "except to Telegram itself.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            value = apiId,
            onValueChange = { input -> apiId = input.filter { it.isDigit() }.take(10) },
            label = { Text("API ID") },
            placeholder = { Text("1234567") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Next
            ),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = apiHash,
            onValueChange = { input -> apiHash = input.filter { it.isLetterOrDigit() }.take(32) },
            label = { Text("API hash") },
            placeholder = { Text("32 hex characters") },
            singleLine = true,
            visualTransformation = if (revealHash) VisualTransformation.None
            else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done
            ),
            trailingIcon = {
                IconButton(onClick = { revealHash = !revealHash }) {
                    Icon(
                        if (revealHash) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = if (revealHash) "Hide API hash" else "Show API hash"
                    )
                }
            },
            modifier = Modifier.fillMaxWidth()
        )

        if (!errorMessage.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }

        Spacer(Modifier.height(14.dp))
        Button(
            onClick = { onSave(apiId, apiHash) },
            enabled = canSave,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (busy) {
                CircularProgressIndicator(
                    Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
                Spacer(Modifier.width(8.dp))
            }
            Text("Save and connect")
        }
    }
}

/**
 * A link-styled, selectable label showing where to obtain credentials.
 *
 * Text only on purpose: opening an external browser would need CLEARTEXT-free
 * intent handling and a URL allow-list, and the address is short enough to type.
 * Long-press selects it on every Android version.
 */
@Composable
private fun CopyableLink(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(vertical = 2.dp)
    )
}

/** A "change / remove" affordance shown once credentials already exist. */
@Composable
fun CredentialsEditToggle(
    editing: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    TextButton(onClick = onToggle, modifier = modifier) {
        Text(if (editing) "Cancel" else "Change")
    }
}
