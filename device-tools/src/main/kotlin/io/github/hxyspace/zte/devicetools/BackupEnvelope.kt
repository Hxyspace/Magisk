package io.github.hxyspace.zte.devicetools

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal data class BackupSnapshot(
    val first: String,
    val second: String,
    val firmware: String,
    val savedAt: Long,
) {
    init {
        require(Imei.hasFormat(first) && Imei.hasFormat(second))
        require(firmware.length in 1..300 && '\n' !in firmware && '\r' !in firmware)
        require(savedAt > 0)
    }
}

internal object BackupEnvelope {
    const val MAX_BYTES = 1024
    const val MIN_PASSWORD_LENGTH = 8
    private val magic = "ZDM1".encodeToByteArray()
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val HEADER_BYTES = 4 + SALT_BYTES + NONCE_BYTES
    private const val TAG_BITS = 128
    private const val ITERATIONS = 600_000
    private val random = SecureRandom()

    fun isEnvelope(data: ByteArray): Boolean =
        data.size in (HEADER_BYTES + TAG_BITS / 8 + 1)..MAX_BYTES &&
            magic.indices.all { data[it] == magic[it] }

    fun encrypt(snapshot: BackupSnapshot, passphrase: CharArray): ByteArray {
        val header = ByteBuffer.allocate(HEADER_BYTES)
            .put(magic)
            .put(ByteArray(SALT_BYTES).also(random::nextBytes))
            .put(ByteArray(NONCE_BYTES).also(random::nextBytes))
            .array()
        val plainText = listOf(snapshot.first, snapshot.second, snapshot.savedAt, snapshot.firmware)
            .joinToString("\n").encodeToByteArray()
        return try {
            val encrypted = header + cipher(Cipher.ENCRYPT_MODE, header, passphrase).doFinal(plainText)
            if (!isEnvelope(encrypted)) throw GeneralSecurityException("Invalid encrypted backup size")
            encrypted
        } finally {
            plainText.fill(0)
        }
    }

    fun decrypt(data: ByteArray, passphrase: CharArray): BackupSnapshot {
        if (!isEnvelope(data)) throw GeneralSecurityException("Invalid backup format")
        val header = data.copyOfRange(0, HEADER_BYTES)
        val plainText = cipher(Cipher.DECRYPT_MODE, header, passphrase)
            .doFinal(data, HEADER_BYTES, data.size - HEADER_BYTES)
        try {
            val fields = plainText.decodeToString(throwOnInvalidSequence = true).split('\n', limit = 4)
            if (fields.size != 4) throw GeneralSecurityException("Incomplete backup")
            return BackupSnapshot(fields[0], fields[1], fields[3], fields[2].toLong())
        } catch (e: IllegalArgumentException) {
            throw GeneralSecurityException("Invalid backup contents", e)
        } finally {
            plainText.fill(0)
        }
    }

    private fun cipher(mode: Int, header: ByteArray, passphrase: CharArray): Cipher {
        require(passphrase.size >= MIN_PASSWORD_LENGTH)
        val salt = header.copyOfRange(magic.size, magic.size + SALT_BYTES)
        val nonce = header.copyOfRange(magic.size + SALT_BYTES, HEADER_BYTES)
        val spec = PBEKeySpec(passphrase, salt, ITERATIONS, 256)
        val rawKey = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        try {
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(rawKey, "AES"), GCMParameterSpec(TAG_BITS, nonce))
                updateAAD(header)
            }
        } finally {
            rawKey.fill(0)
        }
    }
}
