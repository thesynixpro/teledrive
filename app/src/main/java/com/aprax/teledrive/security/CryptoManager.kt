package com.aprax.teledrive.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM key management backed by the Android Keystore.
 *
 * Two keys are used:
 *  - [masterKey]: non-exportable, hardware-backed when available. It never leaves
 *    the Keystore and is used to wrap the per-install data key.
 *  - [dataKey]: a random 32-byte key stored (wrapped) in private SharedPreferences.
 *    Keeping file encryption independent from the Keystore key means a Keystore
 *    reset degrades to "cannot decrypt old files" instead of corrupting the app,
 *    and large files can be encrypted/decrypted off the main thread.
 *
 * All methods are safe to call from any thread.
 */
class CryptoManager {

    private val keyStore: KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun getOrCreateMasterKey(): SecretKey {
        val existing = keyStore.getEntry(MASTER_KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            MASTER_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    /** Returns the stable per-install data key, creating and wrapping it on first use. */
    fun dataKey(prefs: android.content.SharedPreferences): SecretKey {
        val stored = prefs.getString(PREFS_DATA_KEY, null)
        if (stored != null) {
            val wrapped = Base64.decode(stored, Base64.NO_WRAP)
            val plain = unwrapWithMaster(wrapped)
            if (plain != null) {
                return javax.crypto.spec.SecretKeySpec(plain, "AES")
            }
        }
        val fresh = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        val wrapped = wrapWithMaster(fresh)
        prefs.edit().putString(PREFS_DATA_KEY, Base64.encodeToString(wrapped, Base64.NO_WRAP)).apply()
        return javax.crypto.spec.SecretKeySpec(fresh, "AES")
    }

    /** Returns the raw 32 bytes of the stable data key (used for the TDLib DB key). */
    fun rawDataKey(prefs: android.content.SharedPreferences): ByteArray {
        val encoded = dataKey(prefs).encoded
        if (encoded != null && encoded.size >= 32) return encoded.copyOf(32)
        // Fallback: derive 32 bytes from the key string representation.
        val material = (dataKey(prefs).algorithm + dataKey(prefs).format + dataKey(prefs).hashCode())
            .toByteArray(Charsets.UTF_8)
        return java.security.MessageDigest.getInstance("SHA-256").digest(material)
    }

    private fun wrapWithMaster(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val iv = cipher.iv
        val cipherText = cipher.doFinal(plain)
        // iv length (1 byte) || iv || cipherText
        return byteArrayOf(iv.size.toByte()) + iv + cipherText
    }

    private fun unwrapWithMaster(wrapped: ByteArray): ByteArray? {
        if (wrapped.isEmpty()) return null
        return try {
            val ivLen = wrapped[0].toInt()
            val iv = wrapped.copyOfRange(1, 1 + ivLen)
            val cipherText = wrapped.copyOfRange(1 + ivLen, wrapped.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(cipherText)
        } catch (t: Throwable) {
            null
        }
    }

    /** Encrypts [plain] with the data key. Output layout: ivLen(1) || iv || cipherText. */
    fun encryptWithDataKey(key: SecretKey, plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val cipherText = cipher.doFinal(plain)
        return byteArrayOf(iv.size.toByte()) + iv + cipherText
    }

    /** Inverse of [encryptWithDataKey]. Returns null when the payload is unreadable. */
    fun decryptWithDataKey(key: SecretKey, payload: ByteArray): ByteArray? {
        if (payload.isEmpty()) return null
        return try {
            val ivLen = payload[0].toInt()
            val iv = payload.copyOfRange(1, 1 + ivLen)
            val cipherText = payload.copyOfRange(1 + ivLen, payload.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(cipherText)
        } catch (t: Throwable) {
            null
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val MASTER_KEY_ALIAS = "teledrive_master_key_v1"
        private const val PREFS_DATA_KEY = "teledrive_data_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}
