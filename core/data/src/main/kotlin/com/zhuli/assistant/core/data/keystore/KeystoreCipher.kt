package com.zhuli.assistant.core.data.keystore

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 用 Android Keystore 中的 AES-256-GCM 密钥包装/解包一段随机秘密（数据库口令、API Key 等）。
 * 密钥本身不可导出；SharedPreferences 只保存本类输出的密文信封。
 */
class KeystoreCipher(private val keyAlias: String) {
    enum class Failure {
        KEY_UNAVAILABLE,
        KEY_INVALIDATED,
        CIPHERTEXT_CORRUPTED,
        CRYPTO_ERROR,
    }

    class CipherException(val failure: Failure, cause: Throwable? = null) :
        Exception(failure.name, cause)

    /** 返回自描述信封 v1:base64(iv):base64(ciphertext+tag)。 */
    fun encrypt(plaintext: ByteArray): String {
        val key = getOrCreateKey()
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            require(iv != null && iv.size == IV_LENGTH) { "UNEXPECTED_IV_LENGTH" }
            val ciphertext = cipher.doFinal(plaintext)
            "v1:${encode(iv)}:${encode(ciphertext)}"
        } catch (e: CipherException) {
            throw e
        } catch (e: Exception) {
            throw CipherException(Failure.CRYPTO_ERROR, e)
        }
    }

    /** 解包只使用现有 Keystore 密钥；密钥丢失时不重新生成（避免悄悄产生无法对应旧数据的新密钥）。 */
    fun decrypt(envelope: String): ByteArray {
        val parts = envelope.split(':')
        if (parts.size != 3 || parts[0] != "v1") {
            throw CipherException(Failure.CIPHERTEXT_CORRUPTED)
        }
        val iv: ByteArray
        val ciphertext: ByteArray
        try {
            iv = decode(parts[1])
            ciphertext = decode(parts[2])
        } catch (e: IllegalArgumentException) {
            throw CipherException(Failure.CIPHERTEXT_CORRUPTED, e)
        }
        if (iv.size != IV_LENGTH || ciphertext.isEmpty()) {
            throw CipherException(Failure.CIPHERTEXT_CORRUPTED)
        }
        val key = getExistingKey()
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(ciphertext)
        } catch (e: Exception) {
            throw CipherException(Failure.CIPHERTEXT_CORRUPTED, e)
        }
    }

    fun isKeyPresent(): Boolean = try {
        keyStore().containsAlias(keyAlias)
    } catch (_: Exception) {
        false
    }

    private fun keyStore(): KeyStore =
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun getExistingKey(): SecretKey {
        return try {
            val key = keyStore().getKey(keyAlias, null) as? SecretKey
            key ?: throw CipherException(Failure.KEY_INVALIDATED)
        } catch (e: CipherException) {
            throw e
        } catch (e: Exception) {
            throw CipherException(Failure.KEY_UNAVAILABLE, e)
        }
    }

    private fun getOrCreateKey(): SecretKey {
        return try {
            val store = keyStore()
            val existing = store.getKey(keyAlias, null) as? SecretKey
            if (existing != null) {
                existing
            } else {
                val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                generator.init(
                    KeyGenParameterSpec.Builder(
                        keyAlias,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                    )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .setRandomizedEncryptionRequired(true)
                        .build(),
                )
                generator.generateKey()
            }
        } catch (e: Exception) {
            throw CipherException(Failure.KEY_UNAVAILABLE, e)
        }
    }

    private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun decode(text: String): ByteArray = Base64.decode(text, Base64.NO_WRAP)

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
        const val TAG_BITS = 128
    }
}
