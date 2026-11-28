package com.aprax.teledrive.security

import java.io.File
import java.io.RandomAccessFile

/**
 * On-disk container format used when a file is marked for encryption.
 *
 * Layout:
 * ```
 * magic(4) "TDRW" | version(1) | blockSize(4) | blockCount(4) | firstBlockSize(4)
 * dataStart(8) | dataEnd(8)
 * ... encrypted blocks, back to back ...
 * ```
 *
 * The plaintext is read in [DEFAULT_BLOCK] sized blocks. Each block is encrypted
 * independently with AES-256-GCM under the install data key and written straight
 * to the output file.
 *
 * Every block except the last holds exactly [DEFAULT_BLOCK] plaintext bytes, so
 * all sealed blocks except the final one have the same on-disk length. That
 * length is recorded in the header ([firstBlockSize]) rather than derived from a
 * hardcoded IV size, so a platform that picks a different GCM IV length cannot
 * corrupt the reader. Only the final block can be shorter, and its length comes
 * from `dataEnd`.
 *
 * Memory use stays at roughly one block no matter how large the file is.
 * Accumulating blocks in a list would need ~1.4 GB of heap for an ordinary
 * 1.4 GB file and would OOM on any phone.
 */
class FileEncryptor(private val crypto: CryptoManager, private val key: javax.crypto.SecretKey) {

    /** Encrypts [input] into [output]. Returns the SHA-256 of the plaintext bytes. */
    fun encrypt(input: File, output: File, blockSize: Int = DEFAULT_BLOCK): String {
        require(blockSize > 0) { "Block size must be positive" }
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(blockSize)
        var blockCount = 0
        var firstBlockSize = 0

        RandomAccessFile(output, "rw").use { raf ->
            raf.setLength(0)
            raf.write(MAGIC)
            raf.writeByte(VERSION.toInt())
            raf.writeInt(blockSize)
            raf.writeInt(0)            // blockCount placeholder, patched below
            raf.writeInt(0)            // firstBlockSize placeholder, patched below
            val headerTail = raf.filePointer
            raf.writeLong(0L)          // dataStart placeholder
            raf.writeLong(0L)          // dataEnd placeholder

            val dataStart = raf.filePointer
            input.inputStream().use { stream ->
                while (true) {
                    // Fill the block completely: InputStream.read may return a
                    // short count without EOF, and equal block lengths keep the
                    // reader's arithmetic valid.
                    var filled = 0
                    while (filled < buffer.size) {
                        val n = stream.read(buffer, filled, buffer.size - filled)
                        if (n < 0) break
                        filled += n
                    }
                    if (filled == 0) break
                    val plain = if (filled == buffer.size) buffer else buffer.copyOf(filled)
                    digest.update(plain, 0, filled)
                    val sealed = crypto.encryptWithDataKey(key, plain)
                    if (blockCount == 0) firstBlockSize = sealed.size
                    raf.write(sealed)
                    blockCount++
                }
            }
            val dataEnd = raf.filePointer

            raf.seek(MAGIC.size + 1L + 4L)
            raf.writeInt(blockCount)
            raf.writeInt(firstBlockSize)
            raf.seek(headerTail)
            raf.writeLong(dataStart)
            raf.writeLong(dataEnd)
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
            val magic = ByteArray(MAGIC.size).also { raf.readFully(it) }
            require(magic.contentEquals(MAGIC)) { "Not a TeleDrive encrypted container" }
            val version = raf.readByte().toInt()
            require(version == VERSION) { "Unsupported container version $version" }
            val blockSize = raf.readInt()
            require(blockSize > 0) { "Corrupt container: bad block size" }
            val blockCount = raf.readInt()
            require(blockCount in 0 until MAX_BLOCKS) { "Corrupt container: bad block count" }
            val firstBlockSize = raf.readInt()
            if (blockCount > 0) require(firstBlockSize > 0) { "Corrupt container: bad block size" }
            val dataStart = raf.readLong()
            val dataEnd = raf.readLong()
            require(dataStart > 0 && dataEnd >= dataStart && dataEnd <= raf.length()) {
                "Corrupt container: bad data range"
            }
            if (blockCount > 0) {
                val expected = dataStart + firstBlockSize * (blockCount - 1L)
                require(expected <= dataEnd) { "Corrupt container: block sizes inconsistent" }
            }

            output.outputStream().use { out ->
                var offset = dataStart
                for (i in 0 until blockCount) {
                    val next = if (i + 1 < blockCount) offset + firstBlockSize else dataEnd
                    val size = (next - offset).toInt()
                    check(size > 0) { "Corrupt container: short block $i" }
                    val sealed = ByteArray(size)
                    raf.seek(offset)
                    raf.readFully(sealed)
                    val plain = crypto.decryptWithDataKey(key, sealed)
                        ?: error("Failed to decrypt block $i — key may have changed or data is corrupt")
                    digest.update(plain)
                    out.write(plain)
                    offset = next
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
        private const val VERSION = 2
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