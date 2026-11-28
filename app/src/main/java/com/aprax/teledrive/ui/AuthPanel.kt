package com.aprax.teledrive.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Password
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aprax.teledrive.data.telegram.AuthState
import com.aprax.teledrive.ui.theme.extended

/**
 * The whole Telegram sign-in flow, rendered from the real [AuthState] stream.
 *
 * No step is guessed: TDLib tells us whether it wants a phone number, a code, a
 * password or registration, and the matching form is shown.
 */
@Composable
fun AuthPanel(
    state: AuthState,
    busy: Boolean,
    onSubmitPhone: (String) -> Unit,
    onSubmitCode: (String) -> Unit,
    onSubmitPassword: (String) -> Unit,
    onSubmitRegistration: (String, String) -> Unit,
    onRetry: () -> Unit,
    onSaveCredentials: (String, String) -> Unit,
    credentialsError: String?
) {
    Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
        when (state) {
            is AuthState.Initializing -> BusyStep("Starting Telegram…", "Preparing the encrypted local session")
            is AuthState.NotConfigured -> CredentialsForm(
                busy = busy,
                initialApiId = "",
                errorMessage = credentialsError,
                onSave = onSaveCredentials
            )
            is AuthState.WaitPhoneNumber -> PhoneStep(busy, onSubmitPhone)
            is AuthState.WaitCode -> CodeStep(state, busy, onSubmitCode)
            is AuthState.WaitPassword -> PasswordStep(state, busy, onSubmitPassword)
            is AuthState.WaitRegistration -> RegistrationStep(busy, onSubmitRegistration)
            is AuthState.Ready -> PositiveStep("Connected to Telegram")
            is AuthState.LoggingOut -> BusyStep("Signing out…", "Clearing the local session")
            is AuthState.Closed -> ErrorStep(
                title = "Telegram session closed",
                message = "The session was closed. Restart the app to sign in again."
            )
            is AuthState.Error -> ErrorStep(title = "Telegram error", message = state.message, onRetry = onRetry)
        }
    }
}

@Composable
private fun BusyStep(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
        Spacer(Modifier.height(14.dp))
        Text(title, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ErrorStep(title: String, message: String, onRetry: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.ErrorOutline, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(6.dp))
        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (onRetry != null) {
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = onRetry) { Text("Try again") }
        }
    }
}

@Composable
private fun PositiveStep(title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Check, null, tint = MaterialTheme.extended.success, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.extended.success)
    }
}

@Composable
private fun PhoneStep(busy: Boolean, onSubmit: (String) -> Unit) {
    var phone by rememberSaveable { mutableStateOf("") }
    val valid = phone.count { it.isDigit() } >= 7

    Text("Sign in to Telegram", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(4.dp))
    Text(
        "Use your phone number in international format. Telegram will send a login code.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(16.dp))
    OutlinedTextField(
        value = phone,
        onValueChange = { phone = it },
        label = { Text("Phone number") },
        placeholder = { Text("+8801XXXXXXXXX") },
        leadingIcon = { Icon(Icons.Default.Phone, null) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(14.dp))
    Button(
        onClick = { onSubmit(phone) },
        enabled = valid && !busy,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            Spacer(Modifier.width(8.dp))
        }
        Text("Send code")
    }
}

@Composable
private fun CodeStep(state: AuthState.WaitCode, busy: Boolean, onSubmit: (String) -> Unit) {
    var code by rememberSaveable(state.phone) { mutableStateOf("") }

    Text("Enter your login code", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(4.dp))
    Text(
        state.hint + if (state.phone.isNotBlank()) "\nSent to ${state.phone}" else "",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(16.dp))
    OutlinedTextField(
        value = code,
        onValueChange = { code = it.filter { ch -> ch.isDigit() }.take(8) },
        label = { Text("Code") },
        leadingIcon = { Icon(Icons.Default.Sms, null) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(14.dp))
    Button(
        onClick = { onSubmit(code) },
        enabled = code.length >= 4 && !busy,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            Spacer(Modifier.width(8.dp))
        }
        Text("Verify")
    }
}

@Composable
private fun PasswordStep(state: AuthState.WaitPassword, busy: Boolean, onSubmit: (String) -> Unit) {
    var password by rememberSaveable { mutableStateOf("") }

    Text("Two-step verification", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(4.dp))
    Text(
        if (state.hint.isBlank()) "Your account is protected by a cloud password."
        else "Hint: ${state.hint}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(16.dp))
    OutlinedTextField(
        value = password,
        onValueChange = { password = it },
        label = { Text("Password") },
        leadingIcon = { Icon(Icons.Default.Password, null) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(14.dp))
    Button(
        onClick = { onSubmit(password) },
        enabled = password.isNotEmpty() && !busy,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            Spacer(Modifier.width(8.dp))
        }
        Text("Unlock")
    }
}

@Composable
private fun RegistrationStep(busy: Boolean, onSubmit: (String, String) -> Unit) {
    var first by rememberSaveable { mutableStateOf("") }
    var last by rememberSaveable { mutableStateOf("") }

    Text("Create your Telegram profile", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(4.dp))
    Text(
        "This phone number is not registered yet. Enter your name to finish signing up.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(Modifier.height(16.dp))
    OutlinedTextField(
        value = first,
        onValueChange = { first = it },
        label = { Text("First name") },
        leadingIcon = { Icon(Icons.Default.Person, null) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(10.dp))
    OutlinedTextField(
        value = last,
        onValueChange = { last = it },
        label = { Text("Last name (optional)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(14.dp))
    Button(
        onClick = { onSubmit(first, last) },
        enabled = first.isNotBlank() && !busy,
        modifier = Modifier.fillMaxWidth()
    ) { Text("Finish sign-up") }
}
