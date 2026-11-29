package com.aprax.teledrive.data.telegram

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import java.io.File

/**
 * Decoding helpers for file previews.
 *
 * Two very different inputs reach the preview dialog and both must be honest about
 * what they are:
 *
 *  * a **local copy** on disk, which can be decoded fully;
 *  * a **Telegram thumbnail**, a few kilobytes of JPEG that Telegram stores next to
 *    every photo, video and document. It is available without downloading the file
 *    itself, which is what makes an online preview possible at all.
 *
 * Nothing here fabricates an image: when neither source can be decoded the caller
 * is told, so the UI can say "download it first" instead of showing a placeholder
 * that looks like the real preview.
 */
internal object OnlinePreview {

    /** Decodes an image file, downsampled so a 40 MP photo cannot exhaust the heap. */
    fun imageAt(file: File, maxPixels: Int = 1600): Bitmap? = runCatching {
        downsample(decodeBounds(file.absolutePath, null), maxPixels).let { sample ->
            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
        }
    }.getOrNull()

    /** Decodes an image straight from memory, used for thumbnails and minithumbnails. */
    fun imageFromBytes(bytes: ByteArray, maxPixels: Int = 1600): Bitmap? = runCatching {
        downsample(decodeBounds(null, bytes), maxPixels).let { sample ->
            BitmapFactory.decodeByteArray(
                bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
        }
    }.getOrNull()

    /** Reads the first frame of a video file. */
    fun videoFrame(file: File): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.getFrameAtTime(0)
        } catch (t: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * A frame from a few seconds into a video.
     *
     * The very first frame of many clips is black or a fade-in, which makes a poor
     * thumbnail, so a frame around the 10% mark is preferred and the first frame is
     * used only when that fails.
     */
    fun representativeVideoFrame(file: File): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val at = (durationMs / 10L).coerceIn(0L, 3_000L) * 1000L
            retriever.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(0)
        } catch (t: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Encodes a bitmap as JPEG bytes, scaled so its longest side is at most
     * [maxSide] pixels.
     *
     * Used when uploading: the result is what Telegram stores as the message
     * thumbnail, so keeping it small matters more than keeping it sharp.
     */
    fun jpegBytes(bitmap: Bitmap?, maxSide: Int = 320): ByteArray? {
        if (bitmap == null) return null
        val scaled = runCatching {
            val longest = maxOf(bitmap.width, bitmap.height)
            if (longest <= maxSide) bitmap else {
                val ratio = maxSide.toFloat() / longest
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * ratio).toInt().coerceAtLeast(1),
                    (bitmap.height * ratio).toInt().coerceAtLeast(1),
                    true
                )
            }
        }.getOrNull() ?: return null
        return runCatching {
            java.io.ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
                out.toByteArray()
            }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private fun decodeBounds(path: String?, bytes: ByteArray?): BitmapFactory.Options {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (path != null) {
            BitmapFactory.decodeFile(path, options)
        } else if (bytes != null) {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }
        return options
    }

    /**
     * Smallest power-of-two subsample that keeps the decoded image within
     * [maxPixels] on both axes. `1` means no subsampling.
     */
    private fun downsample(bounds: BitmapFactory.Options, maxPixels: Int): Int {
        var sample = 1
        while (bounds.outWidth / sample > maxPixels || bounds.outHeight / sample > maxPixels) {
            sample *= 2
        }
        return sample
    }
}