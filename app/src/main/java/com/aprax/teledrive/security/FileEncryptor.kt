package com.aprax.teledrive.security

import java.io.File
import java.io.RandomAccessFile

/**
 * On-disk container format used when a file is marked for encryption.
 *
 * Layout:
 * ```
 * magic(4) "TDRW" | version(1) | blockSize(4) | blockCount(4)
 * blockIndex[blockCount] of long offsets (data block positions)
 * ... encrypted blocks ...
 * ```
 *
 * The plaintext file is read in [DEFAULT_BLOCK] sized blocks. Each block is
 * encrypted independently with AES-256-GCM under the install data key and stored
 * back to back after a small random-access index. Storing a byte offset per block
 * lets the downloader reconstruct the plaintext with sequential reads and no
 * whole-file buffering.
 */
class FileEncryptor(private val crypto: CryptoManager, private val key: javax.crypto.SecretKey) {

    /** Encrypts [input] into [output]. Returns the SHA-256 of the plaintext bytes. */
    fun encrypt(input: File, output: File, blockSize: Int = DEFAULT_BLOCK): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val blocks = mutableListOf<ByteArray>()
        var total = 0L
        input.inputStream().use { stream ->
            val buffer = ByteArray(blockSize)
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                val chunk = if (read == buffer.size) buffer.copyOf() else buffer.copyOf(read)
                digest.update(chunk)
                blocks.add(crypto.encryptWithDataKey(key, chunk))
                total += read
            }
        }

        RandomAccessFile(output, "rw").use { raf ->
            raf.setLength(0)
            raf.write(MAGIC)
            raf.writeByte(VERSION.toInt())
            raf.writeInt(blockSize)
            raf.writeInt(blocks.size)
            // Reserve space for offsets, then fill once we know positions.
            val offsetTableStart = raf.filePointer
            repeat(blocks.size) { raf.writeLong(0L) }
            val offsets = LongArray(blocks.size)
            blocks.forEachIndexed { index, block ->
                offsets[index] = raf.filePointer
                raf.write(block)
            }
            raf.seek(offsetTableStart)
            offsets.forEach { raf.writeLong(it) }
        }
        return digest.digest().toHex()
    }

    /**
     * Decrypts [input] (produced by [encrypt]) into [output], verifying the
     * plaintext SHA-256 against [expectedSha256] when it is not blank.
     */
    fun decrypt(input: File, output: File, expectedSha256: String = "") {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        RandomAccessFile(input, "r").use { raf ->
            val magic = ByteArray(4).also { raf.readFully(it) }
            require(magic.contentEquals(MAGIC)) { "Not a TeleDrive encrypted container" }
            val version = raf.readByte().toInt()
            require(version == VERSION) { "Unsupported container version $version" }
            raf.readInt() // blockSize (informational)
            val blockCount = raf.readInt()
            require(blockCount >= 0 && blockCount < MAX_BLOCKS) { "Corrupt container" }
            val offsets = LongArray(blockCount) { raf.readLong() }

            output.outputStream().use { out ->
                for (i in 0 until blockCount) {
                    raf.seek(offsets[i])
                    val next = if (i + 1 < blockCount) offsets[i + 1] else raf.length()
                    val size = (next - offsets[i]).toInt()
                    val payload = ByteArray(size)
                    raf.readFully(payload)
                    val plain = crypto.decryptWithDataKey(key, payload)
                        ?: error("Failed to decrypt block $i — key may have changed or data is corrupt")
                    digest.update(plain)
                    out.write(plain)
                }
            }
        }
        if (expectedSha256.isNotBlank()) {
            val actual = digest.digest().toHex()
            check(actual.equals(expectedSha256, ignoreCase = true)) {
                "Checksum mismatch: expected $expectedSha256 but got $actual"
            }
        }
    }

    companion object {
        private val MAGIC = byteArrayOf('T'.code.toByte(), 'D'.code.toByte(), 'R'.code.toByte(), 'W'.code.toByte())
        private const val VERSION = 1
        private const val DEFAULT_BLOCK = 1 shl 20 // 1 MiB
        private const val MAX_BLOCKS = 1 shl 24 // 16 M blocks ≈ 16 TiB @1MiB blocks

        fun ByteArray.toHex(): String {
            val sb = StringBuilder(size * 2)
            forEach { b -> sb.append(CHAR[(b.toInt() shr 4) and 0x0F]).append(CHAR[b.toInt() and 0x0F]) }
            return sb.toString()
        }

        private val CHAR = "0123456789abcdef".toCharArray()
    }
}
