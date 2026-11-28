package com.aprax.teledrive.security

import org.json.JSONArray
import org.json.JSONObject

/**
 * Manifest describing how a logical file is stored inside the Telegram channel.
 *
 * A small file is a single Telegram document. A large file is split into ordered
 * parts ([parts]); each part is a Telegram document whose caption is this same
 * manifest JSON, so the whole set can be reconstructed from any one part.
 *
 * When [encrypted] is true the ordered part bytes form a stream produced by
 * [FileEncryptor] (AES-256-GCM, per-block), and the stored [originalSize] /
 * [sha256] refer to the *plaintext*, so the manifest is the source of truth for
 * verification after decryption.
 */
data class ChunkManifest(
    val version: Int = CURRENT_VERSION,
    val fileId: String,
    val originalName: String,
    val mimeType: String,
    val originalSize: Long,
    /** SHA-256 of the plaintext file, hex encoded. */
    val sha256: String,
    val encrypted: Boolean,
    val parts: List<Part>,
    val createdAtEpochMs: Long
) {
    data class Part(
        val index: Int,
        val messageId: Long,
        val size: Long,
        val sha256: String
    )

    val chunkCount: Int get() = parts.size

    fun toJson(): String {
        val root = JSONObject()
        root.put("v", version)
        root.put("id", fileId)
        root.put("name", originalName)
        root.put("mime", mimeType)
        root.put("size", originalSize)
        root.put("sha256", sha256)
        root.put("enc", encrypted)
        root.put("created", createdAtEpochMs)
        val arr = JSONArray()
        parts.forEach { p ->
            val o = JSONObject()
            o.put("i", p.index)
            o.put("m", p.messageId)
            o.put("s", p.size)
            o.put("h", p.sha256)
            arr.put(o)
        }
        root.put("parts", arr)
        return root.toString()
    }

    companion object {
        const val CURRENT_VERSION = 1
        private const val PREFIX = "TDRV1:"

        /** Wraps the manifest JSON with a marker so captions are recognisable. */
        fun encodeCaption(manifest: ChunkManifest): String = PREFIX + manifest.toJson()

        /** Parses a caption produced by [encodeCaption]; returns null if not ours. */
        fun parseCaption(caption: String?): ChunkManifest? {
            if (caption == null || !caption.startsWith(PREFIX)) return null
            return runCatching { fromJson(caption.substring(PREFIX.length)) }.getOrNull()
        }

        fun fromJson(json: String): ChunkManifest {
            val root = JSONObject(json)
            val arr = root.getJSONArray("parts")
            val parts = ArrayList<Part>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                parts.add(Part(o.getInt("i"), o.getLong("m"), o.getLong("s"), o.optString("h", "")))
            }
            return ChunkManifest(
                version = root.optInt("v", CURRENT_VERSION),
                fileId = root.getString("id"),
                originalName = root.getString("name"),
                mimeType = root.optString("mime", "application/octet-stream"),
                originalSize = root.getLong("size"),
                sha256 = root.optString("sha256", ""),
                encrypted = root.optBoolean("enc", false),
                parts = parts,
                createdAtEpochMs = root.optLong("created", 0L)
            )
        }
    }
}
