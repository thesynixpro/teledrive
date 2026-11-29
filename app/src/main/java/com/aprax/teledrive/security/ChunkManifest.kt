package com.aprax.teledrive.security

import org.json.JSONObject

/**
 * Manifest describing how a logical file is stored inside the Telegram channel.
 *
 * A small file is a single Telegram document. A large file is split into ordered
 * parts; each part is an ordinary Telegram document.
 *
 * Storage layout of the metadata (this is what makes arbitrary file sizes work):
 *
 *  - **Part 0's caption** carries the *header* (this class): file name, MIME type,
 *    plaintext size, plaintext SHA-256, encryption flag and the part count. The
 *    header is small and constant-size, so it always fits Telegram's 1024
 *    character caption limit.
 *  - **Every part's caption** carries a tiny per-part marker: its own index and
 *    the SHA-256 of that part's bytes.
 *
 * The part *ordering* lives in [com.aprax.teledrive.data.local.DriveFileEntity.telegramMessageIds],
 * which already stores every message id in order. Keeping the part table out of
 * the captions is deliberate: a single caption listing every part would exceed
 * 1024 characters once a file is split into roughly nine parts, which would make
 * `editMessageCaption` fail and the file unrecoverable.
 *
 * When [encrypted] is true the ordered part bytes form a stream produced by
 * [FileEncryptor] (AES-256-GCM, per-block), and [originalSize] / [sha256] refer
 * to the *plaintext*, so they are verified after decryption.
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
    /** Number of Telegram parts that make up the file. */
    val partCount: Int,
    val parts: List<Part> = emptyList(),
    val createdAtEpochMs: Long
) {
    data class Part(
        val index: Int,
        val messageId: Long,
        val size: Long,
        val sha256: String
    )

    /** What a non-header part caption records. */
    data class PartMarker(val index: Int, val sha256: String, val fileId: String?)

    val chunkCount: Int get() = partCount

    /** Header caption: everything except the per-part table. */
    fun toHeaderJson(): String {
        val root = JSONObject()
        root.put("v", version)
        root.put("id", fileId)
        root.put("name", originalName)
        root.put("mime", mimeType)
        root.put("size", originalSize)
        root.put("sha256", sha256)
        root.put("enc", encrypted)
        root.put("n", partCount)
        root.put("created", createdAtEpochMs)
        return root.toString()
    }

    companion object {
        const val CURRENT_VERSION = 1

        /** Marks a part-0 caption that carries the file header. */
        const val HEADER_PREFIX = "TDRV1H:"

        /** Marks any other part caption carrying a per-part integrity marker. */
        const val PART_PREFIX = "TDRV1P:"

        /** Telegram caps message captions at 1024 characters. */
        const val MAX_CAPTION = 1024

        fun encodeHeader(manifest: ChunkManifest): String {
            val caption = HEADER_PREFIX + manifest.toHeaderJson()
            // Never let a pathological file name silently truncate the manifest.
            check(caption.length <= MAX_CAPTION) {
                "File name is too long to store in a Telegram caption (${caption.length}/$MAX_CAPTION characters)"
            }
            return caption
        }

        fun parseHeader(caption: String?): ChunkManifest? {
            if (caption == null || !caption.startsWith(HEADER_PREFIX)) return null
            return runCatching { headerFromJson(caption.substring(HEADER_PREFIX.length)) }.getOrNull()
        }

        fun headerFromJson(json: String): ChunkManifest {
            val root = JSONObject(json)
            return ChunkManifest(
                version = root.optInt("v", CURRENT_VERSION),
                fileId = root.getString("id"),
                originalName = root.getString("name"),
                mimeType = root.optString("mime", "application/octet-stream"),
                originalSize = root.getLong("size"),
                sha256 = root.optString("sha256", ""),
                encrypted = root.optBoolean("enc", false),
                partCount = root.optInt("n", 1),
                parts = emptyList(),
                createdAtEpochMs = root.optLong("created", 0L)
            )
        }

        /**
         * Caption for a part: its index, its own hash, and the owning file id.
         *
         * The file id makes recovery possible: if the local Room index loses a
         * message id, the channel can still be rescanned and the parts regrouped.
         */
        fun encodePart(index: Int, sha256: String, fileId: String): String {
            val root = JSONObject()
            root.put("i", index)
            root.put("h", sha256)
            root.put("f", fileId)
            return PART_PREFIX + root.toString()
        }

        /** Reads a part caption, or null when absent. Older captions lack `f`. */
        fun parsePartMarker(caption: String?): PartMarker? {
            if (caption == null || !caption.startsWith(PART_PREFIX)) return null
            return runCatching {
                val root = JSONObject(caption.substring(PART_PREFIX.length))
                PartMarker(
                    index = root.optInt("i", 0),
                    sha256 = root.optString("h", ""),
                    fileId = root.optString("f", "").takeIf { it.isNotBlank() }
                )
            }.getOrNull()
        }

        /** Reads `(index, sha256)` from a part caption, or null when absent. */
        fun parsePart(caption: String?): Pair<Int, String>? =
            parsePartMarker(caption)?.let { it.index to it.sha256 }

        /**
         * Attaches message ids (in upload order) to a header, producing a complete
         * manifest whose [Part] list can drive a download.
         */
        fun withMessageIds(header: ChunkManifest, messageIds: List<Long>): ChunkManifest =
            header.copy(parts = messageIds.mapIndexed { index, messageId ->
                Part(index = index, messageId = messageId, size = 0L, sha256 = "")
            })
    }
}