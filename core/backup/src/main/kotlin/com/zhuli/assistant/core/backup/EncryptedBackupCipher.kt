package com.zhuli.assistant.core.backup

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupDecryptionException(val code: String, cause: Throwable? = null) : Exception(code, cause)

/**
 * 用户口令派生的可跨设备加密备份容器（A11 基础）。
 *
 * 格式（所有整数大端）：
 *   magic 4 bytes "ZLB1" | version u8=1 | reserved 3 bytes | iterations u32 | salt 16 bytes | iv 12 bytes | ciphertext+tag
 *
 * KDF: PBKDF2-HMAC-SHA256 -> AES-256-GCM，AAD 绑定整个头部（magic/version/iterations/salt/iv），
 * 因此篡改任何头部字段或密文都会在解密时失败。口令不落盘；Keystore 设备密钥不用于此格式，
 * 这样备份可以在新设备上仅凭用户恢复口令解密（ADR-004/A11）。
 */
class EncryptedBackupCipher(
    private val random: SecureRandom = SecureRandom(),
) {
    fun encrypt(
        plaintext: ByteArray,
        password: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
    ): ByteArray {
        require(password.isNotEmpty()) { "EMPTY_BACKUP_PASSWORD" }
        require(iterations >= MIN_ITERATIONS) { "WEAK_KDF_ITERATIONS" }
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val header = buildHeader(iterations, salt, iv)
        val keyBytes = deriveKey(password, salt, iterations)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.ENCRYPT_MODE,
                SecretKeySpec(keyBytes, "AES"),
                GCMParameterSpec(TAG_BITS, iv),
            )
            cipher.updateAAD(header)
            val ciphertext = cipher.doFinal(plaintext)
            ByteArrayOutputStream(header.size + ciphertext.size).use { out ->
                out.write(header)
                out.write(ciphertext)
                out.toByteArray()
            }
        } finally {
            keyBytes.fill(0)
        }
    }

    fun decrypt(
        container: ByteArray,
        password: CharArray,
    ): ByteArray {
        if (container.size < HEADER_BYTES + TAG_BYTES) {
            throw BackupDecryptionException("BACKUP_TRUNCATED")
        }
        if (container[0] != 'Z'.code.toByte() || container[1] != 'L'.code.toByte() ||
            container[2] != 'B'.code.toByte() || container[3] != '1'.code.toByte()
        ) {
            throw BackupDecryptionException("BACKUP_BAD_MAGIC")
        }
        val view = ByteBuffer.wrap(container)
        view.position(4)
        val version = view.get().toInt() and 0xff
        if (version != FORMAT_VERSION) throw BackupDecryptionException("BACKUP_UNSUPPORTED_VERSION")
        view.position(8)
        val iterations = view.int
        if (iterations < MIN_ITERATIONS) throw BackupDecryptionException("BACKUP_WEAK_KDF")
        val salt = ByteArray(SALT_BYTES).also(view::get)
        val iv = ByteArray(IV_BYTES).also(view::get)
        val header = container.copyOfRange(0, HEADER_BYTES)
        val ciphertext = container.copyOfRange(HEADER_BYTES, container.size)
        val keyBytes = deriveKey(password, salt, iterations)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(keyBytes, "AES"),
                GCMParameterSpec(TAG_BITS, iv),
            )
            cipher.updateAAD(header)
            cipher.doFinal(ciphertext)
        } catch (_: Exception) {
            // Wrong password, tampered header/ciphertext and truncated tags are indistinguishable.
            throw BackupDecryptionException("BACKUP_DECRYPT_FAILED")
        } finally {
            keyBytes.fill(0)
        }
    }

    private fun buildHeader(iterations: Int, salt: ByteArray, iv: ByteArray): ByteArray {
        val header = ByteBuffer.allocate(HEADER_BYTES)
        header.put('Z'.code.toByte()).put('L'.code.toByte()).put('B'.code.toByte()).put('1'.code.toByte())
        header.put(FORMAT_VERSION.toByte())
        header.put(0).put(0).put(0)
        header.putInt(iterations)
        header.put(salt)
        header.put(iv)
        return header.array()
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        const val FORMAT_VERSION: Int = 1
        const val DEFAULT_ITERATIONS: Int = 210_000
        const val MIN_ITERATIONS: Int = 1_000
        const val SALT_BYTES: Int = 16
        const val IV_BYTES: Int = 12
        private const val KEY_BITS: Int = 256
        private const val TAG_BITS: Int = 128
        private const val TAG_BYTES: Int = 16
        private const val HEADER_BYTES: Int = 4 + 4 + 4 + SALT_BYTES + IV_BYTES
        private const val TRANSFORMATION: String = "AES/GCM/NoPadding"

        /** 便于导出前做完整性/去重标识的普通 SHA-256；不用于口令派生。 */
        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
