package com.aprax.teledrive.security

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64

/**
 * Telegram API credentials entered by the user in the app's Settings screen.
 *
 * Why this exists: `TELEGRAM_API_ID` / `TELEGRAM_API_HASH` are the identity of the
 * *app*, so a build cannot ship them for every user. The build-time values (from
 * `local.properties` / CI secrets) are only a default; each user may instead paste
 * their own values on the device, and those win.
 *
 * Storage: the values are encrypted with the AES-256-GCM data key that
 * [CryptoManager] keeps wrapped by the Android Keystore, then written to a private
 * `SharedPreferences` file. Neither the API hash nor the wrapping key is ever
 * world-readable: the key is non-exportable and bound to this install.
 *
 * Nothing here is synced, backed up or logged. [load] never throws so a Keystore
 * reset degrades to "credentials missing" instead of crashing the app.
 */
class TelegramCredentials(
    context: Context,
    private val crypto: CryptoManager
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    /** Result of validating a user-entered pair. Never contains the raw hash. */
    sealed interface Validation {
        /** Both values are shaped correctly. */
        data class Ok(val apiId: Int) : Validation
        /** One or both values are malformed; [reason] is safe to show as-is. */
        data class Invalid(val reason: String) : Validation
    }

    /** A resolved credential pair. [source] says where it came from. */
    data class Resolved(
        val apiId: Int,
        val apiHash: String,
        val source: Source
    ) {
        enum class Source {
            /** Typed by the user on this device and stored encrypted. */
            DEVICE,
            /** Baked into the APK at build time; no secret has been saved yet. */
            BUILD
        }
    }

    /** True when the user has saved a pair on this device. */
    fun isConfiguredOnDevice(): Boolean = prefs.getBoolean(PREF_SAVED, false)

    /** The stored API id, or 0 when nothing is saved or the value is unreadable. */
    fun deviceApiId(): Int {
        val raw = readPref(PREF_API_ID) ?: return 0
        // readPref returns bytes; ByteArray has no trim(), so decode first.
        return String(raw, Charsets.UTF_8).trim().toIntOrNull() ?: 0
    }

    /**
     * The stored API hash, or an empty string.
     *
     * Only meant for the Settings field itself and for TDLib; the UI shows a
     * masked value everywhere else.
     */
    fun deviceApiHash(): String =
        readPref(PREF_API_HASH)?.let { String(it, Charsets.UTF_8) }.orEmpty()

    /**
     * Resolves the credentials TDLib should use.
     *
     * A device-stored pair always wins over the build-time default, so a user who
     * pasted their own values is not silently overridden by the CI build.
     * Returns null when neither source has a usable pair.
     */
    fun resolve(buildApiId: Int, buildApiHash: String): Resolved? {
        val deviceId = deviceApiId()
        val deviceHash = deviceApiHash()
        if (deviceId > 0 && deviceHash.isNotBlank()) {
            return Resolved(deviceId, deviceHash, Resolved.Source.DEVICE)
        }
        if (buildApiId > 0 && buildApiHash.isNotBlank()) {
            return Resolved(buildApiId, buildApiHash, Resolved.Source.BUILD)
        }
        return null
    }

    /**
     * Validates a user-entered pair without storing it.
     *
     * Telegram api_id values are positive integers and api_hash values are 32
     * lowercase hex characters. The hash is checked case-insensitively and stored
     * lowercased, because that is the form Telegram accepts everywhere.
     */
    fun validate(apiIdRaw: String, apiHashRaw: String): Validation {
        val apiId = apiIdRaw.trim()
        if (apiId.isEmpty()) return Validation.Invalid("api_id is empty")
        val id = apiId.toIntOrNull()
            ?: return Validation.Invalid("api_id must be a number")
        if (id <= 0) return Validation.Invalid("api_id must be greater than 0")

        val hash = apiHashRaw.trim().lowercase()
        if (hash.isEmpty()) return Validation.Invalid("api_hash is empty")
        if (hash.length != API_HASH_LENGTH) {
            return Validation.Invalid("api_hash must be exactly $API_HASH_LENGTH characters")
        }
        if (!hash.all { it in '0'..'9' || it in 'a'..'f' }) {
            return Validation.Invalid("api_hash may only contain 0-9 and a-f")
        }
        return Validation.Ok(id)
    }

    /**
     * Encrypts and persists a validated pair.
     *
     * @return the validated [Validation.Ok] on success, or an [Validation.Invalid]
     * when the input was rejected (nothing is written in that case).
     */
    fun save(apiIdRaw: String, apiHashRaw: String): Validation {
        val result = validate(apiIdRaw, apiHashRaw)
        if (result !is Validation.Ok) return result

        val key = crypto.dataKey(prefs)
        val encryptedId = crypto.encryptWithDataKey(key, result.apiId.toString().toByteArray(Charsets.UTF_8))
        val encryptedHash = crypto.encryptWithDataKey(
            key,
            apiHashRaw.trim().lowercase().toByteArray(Charsets.UTF_8)
        )
        prefs.edit()
            .putString(PREF_API_ID, Base64.encodeToString(encryptedId, Base64.NO_WRAP))
            .putString(PREF_API_HASH, Base64.encodeToString(encryptedHash, Base64.NO_WRAP))
            .putBoolean(PREF_SAVED, true)
            .apply()
        return result
    }

    /** Deletes the stored pair, falling back to the build-time default if any. */
    fun clear() {
        prefs.edit()
            .remove(PREF_API_ID)
            .remove(PREF_API_HASH)
            .remove(PREF_SAVED)
            .apply()
    }

    /** Decrypts a stored value, or null when absent or unreadable. */
    private fun readPref(name: String): ByteArray? {
        val encoded = prefs.getString(name, null) ?: return null
        val payload = runCatching { Base64.decode(encoded, Base64.NO_WRAP) }.getOrNull() ?: return null
        val key = runCatching { crypto.dataKey(prefs) }.getOrNull() ?: return null
        return crypto.decryptWithDataKey(key, payload)
    }

    private companion object {
        /** Separate file from the TDLib session state, which is wiped on logout. */
        const val PREFS_FILE = "teledrive_credentials"
        const val PREF_API_ID = "encrypted_api_id"
        const val PREF_API_HASH = "encrypted_api_hash"
        const val PREF_SAVED = "has_credentials"

        /** Telegram api_hash is always 32 hex characters. */
        const val API_HASH_LENGTH = 32
    }
}
