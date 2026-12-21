package com.zhuli.assistant.core.data.keystore

import android.content.Context
import java.security.SecureRandom

/**
 * 随机数据库口令（32 字节）由 Keystore AES-GCM 包装后存入独立 SharedPreferences。
 * 首次启动生成；之后只解包现有信封。解包失败绝不覆盖旧信封、绝不回退明文库。
 */
class DatabasePassphraseStore(
    context: Context,
    private val cipher: KeystoreCipher = KeystoreCipher(KEYSTORE_ALIAS),
    prefsName: String = "zhuli_db_key",
) {
    sealed interface Outcome {
        class Ready(val passphrase: ByteArray) : Outcome
        data class Blocked(val code: String) : Outcome
    }

    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    @Synchronized
    fun loadOrCreate(): Outcome {
        val stored = prefs.getString(KEY_ENVELOPE, null)
        if (stored != null) {
            return try {
                Outcome.Ready(cipher.decrypt(stored))
            } catch (_: KeystoreCipher.CipherException) {
                Outcome.Blocked(CODE_KEY_UNAVAILABLE)
            } catch (_: Exception) {
                Outcome.Blocked(CODE_KEY_UNAVAILABLE)
            }
        }
        val passphrase = ByteArray(PASSPHRASE_BYTES)
        SecureRandom().nextBytes(passphrase)
        return try {
            val envelope = cipher.encrypt(passphrase)
            val committed = prefs.edit().putString(KEY_ENVELOPE, envelope).commit()
            if (committed) {
                Outcome.Ready(passphrase)
            } else {
                passphrase.fill(0)
                Outcome.Blocked(CODE_KEY_STORE_FAILED)
            }
        } catch (_: Exception) {
            passphrase.fill(0)
            Outcome.Blocked(CODE_KEY_CREATE_FAILED)
        }
    }

    fun hasStoredKey(): Boolean = prefs.contains(KEY_ENVELOPE)

    companion object {
        const val KEYSTORE_ALIAS: String = "zhuli.db.passphrase.v1"
        const val CODE_KEY_UNAVAILABLE: String = "DB_KEY_UNAVAILABLE"
        const val CODE_KEY_CREATE_FAILED: String = "DB_KEY_CREATE_FAILED"
        const val CODE_KEY_STORE_FAILED: String = "DB_KEY_STORE_FAILED"

        private const val KEY_ENVELOPE = "v1.envelope"
        private const val PASSPHRASE_BYTES = 32
    }
}
