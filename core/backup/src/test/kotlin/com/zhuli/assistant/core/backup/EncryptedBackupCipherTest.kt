package com.zhuli.assistant.core.backup

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Arrays

class EncryptedBackupCipherTest {
    private val cipher = EncryptedBackupCipher()
    private val password = "correct horse battery staple".toCharArray()
    private val plaintext = "zhuli backup\n合成样本：{\"设置\":\"深色\",\"数量\":3}\n".toByteArray(Charsets.UTF_8)

    private fun fastEncrypt(data: ByteArray = plaintext, pwd: CharArray = password): ByteArray =
        cipher.encrypt(data, pwd, iterations = 1_000)

    @Test
    fun roundTripWithUserPassword() {
        val container = fastEncrypt()
        assertThat(String(cipher.decrypt(container, password), Charsets.UTF_8))
            .isEqualTo(String(plaintext, Charsets.UTF_8))
        assertThat(String(container, Charsets.ISO_8859_1)).doesNotContain("zhuli backup")
        assertThat(container.copyOfRange(0, 4)).isEqualTo("ZLB1".toByteArray(Charsets.US_ASCII))
    }

    @Test
    fun wrongPasswordFailsClosedWithFixedCode() {
        val container = fastEncrypt()
        val error = assertThrows(BackupDecryptionException::class.java) {
            cipher.decrypt(container, "wrong password".toCharArray())
        }
        assertThat(error.code).isEqualTo("BACKUP_DECRYPT_FAILED")
    }

    @Test
    fun tamperingCiphertextOrHeaderFails() {
        val container = fastEncrypt()
        val tamperedCipher = container.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        assertThat(assertThrows(BackupDecryptionException::class.java) {
            cipher.decrypt(tamperedCipher, password)
        }.code).isEqualTo("BACKUP_DECRYPT_FAILED")

        val tamperedHeader = container.copyOf().also { it[16] = (it[16].toInt() xor 1).toByte() }
        assertThat(assertThrows(BackupDecryptionException::class.java) {
            cipher.decrypt(tamperedHeader, password)
        }.code).isEqualTo("BACKUP_DECRYPT_FAILED")
    }

    @Test
    fun truncationBadMagicUnsupportedVersionAndWeakKdfAreRejected() {
        val container = fastEncrypt()
        assertThat(assertThrows(BackupDecryptionException::class.java) {
            cipher.decrypt(container.copyOfRange(0, 10), password)
        }.code).isEqualTo("BACKUP_TRUNCATED")
        assertThat(assertThrows(BackupDecryptionException::class.java) {
            cipher.decrypt("NOPE".toByteArray() + container.copyOfRange(4, container.size), password)
        }.code).isEqualTo("BACKUP_BAD_MAGIC")
        val badVersion = container.copyOf().also { it[4] = 9 }
        assertThat(assertThrows(BackupDecryptionException::class.java) {
            cipher.decrypt(badVersion, password)
        }.code).isEqualTo("BACKUP_UNSUPPORTED_VERSION")
        val weak = container.copyOf().also {
            // header layout: magic(4) version(1) reserved(3) iterations(4) at offset 8..11
            it[8] = 0; it[9] = 0; it[10] = 0; it[11] = 1
        }
        assertThat(assertThrows(BackupDecryptionException::class.java) {
            cipher.decrypt(weak, password)
        }.code).isEqualTo("BACKUP_WEAK_KDF")
    }

    @Test
    fun encryptingSamePlaintextTwiceUsesFreshSaltAndIv() {
        val first = fastEncrypt()
        val second = fastEncrypt()
        assertThat(first).isNotEqualTo(second)
        // salt+iv region must differ, not just ciphertext
        assertThat(first.copyOfRange(12, 40)).isNotEqualTo(second.copyOfRange(12, 40))
        assertThat(String(cipher.decrypt(second, password), Charsets.UTF_8))
            .isEqualTo(String(plaintext, Charsets.UTF_8))
    }

    @Test
    fun defaultIterationsProducesDecryptableContainerAndEmptyPasswordRejected() {
        val container = cipher.encrypt(byteArrayOf(1, 2, 3), password)
        assertThat(cipher.decrypt(container, password)).isEqualTo(byteArrayOf(1, 2, 3))
        val iterations = ByteArray(4).also { container.copyOfRange(8, 12).copyInto(it) }
        val value = ((iterations[0].toInt() and 0xff) shl 24) or ((iterations[1].toInt() and 0xff) shl 16) or
            ((iterations[2].toInt() and 0xff) shl 8) or (iterations[3].toInt() and 0xff)
        assertThat(value).isEqualTo(EncryptedBackupCipher.DEFAULT_ITERATIONS)
        assertThrows(IllegalArgumentException::class.java) {
            cipher.encrypt(byteArrayOf(1), CharArray(0), iterations = 1_000)
        }
        assertThrows(IllegalArgumentException::class.java) {
            cipher.encrypt(byteArrayOf(1), password, iterations = 10)
        }
    }

    @Test
    fun passwordCharBufferIsNotModifiedByCipher() {
        val pwd = "user secret".toCharArray()
        val copy = Arrays.copyOf(pwd, pwd.size)
        fastEncrypt(pwd = pwd)
        assertThat(pwd).isEqualTo(copy)
    }
}
