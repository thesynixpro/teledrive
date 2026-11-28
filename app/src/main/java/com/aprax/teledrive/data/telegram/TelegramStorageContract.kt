package com.aprax.teledrive.data.telegram

/**
 * Boundary for the TDLib implementation.
 *
 * Implement using official TDLib authorization updates and message/file APIs.
 * Never treat a Bot API token as a substitute for personal-account TDLib login.
 */
interface TelegramStorageContract {
    suspend fun isAuthorized(): Boolean
    suspend fun createOrFindPrivateStorageChannel(title: String): Long
    suspend fun uploadEncryptedPart(channelId: Long, localPath: String, caption: String): Long
    suspend fun downloadMessageFile(chatId: Long, messageId: Long, destinationPath: String)
}
