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