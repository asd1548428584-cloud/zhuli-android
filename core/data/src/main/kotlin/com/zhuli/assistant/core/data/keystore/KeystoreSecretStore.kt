package com.zhuli.assistant.core.data.keystore

import android.content.Context
import com.zhuli.assistant.core.model.secret.SecretStore
import com.zhuli.assistant.core.model.secret.SecretStoreError
import com.zhuli.assistant.core.model.secret.SecretStoreOutcome

/**
 * SecretStore 的 Android 实现：每个 alias 一条 AES-GCM 信封，存于应用私有 SharedPreferences。
 * 明文秘密不落盘；Keystore 密钥失效时读取返回失败，不回退明文。
 */
class KeystoreSecretStore(
    context: Context,
    prefsName: String = "zhuli_secrets",
    cipher: KeystoreCipher = KeystoreCipher("zhuli.secretstore.v1"),
) : SecretStore {
    private val prefs = context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val cipher: KeystoreCipher = cipher

    override fun put(alias: String, value: String): SecretStoreOutcome<Unit> {
        if (!ALIAS.matches(alias)) return SecretStoreOutcome.Failed(SecretStoreError.INVALID_ALIAS)
        if (value.isEmpty()) return SecretStoreOutcome.Failed(SecretStoreError.INVALID_VALUE)
        val envelope = try {
            cipher.encrypt(value.toByteArray(Charsets.UTF_8))
        } catch (e: KeystoreCipher.CipherException) {
            return SecretStoreOutcome.Failed(mapError(e.failure))
        }
        val stored = prefs.edit().putString(key(alias), envelope).commit()
        return if (stored) {
            SecretStoreOutcome.Ok(Unit)
        } else {
            SecretStoreOutcome.Failed(SecretStoreError.STORAGE_FAILURE)
        }
    }

    override fun get(alias: String): SecretStoreOutcome<String?> {
        if (!ALIAS.matches(alias)) return SecretStoreOutcome.Failed(SecretStoreError.INVALID_ALIAS)
        val envelope = prefs.getString(key(alias), null) ?: return SecretStoreOutcome.Ok(null)
        return try {
            val plaintext = cipher.decrypt(envelope)
            SecretStoreOutcome.Ok(String(plaintext, Charsets.UTF_8))
        } catch (e: KeystoreCipher.CipherException) {
            SecretStoreOutcome.Failed(mapError(e.failure))
        }
    }

    override fun delete(alias: String): SecretStoreOutcome<Unit> {
        if (!ALIAS.matches(alias)) return SecretStoreOutcome.Failed(SecretStoreError.INVALID_ALIAS)
        val removed = prefs.edit().remove(key(alias)).commit()
        return if (removed) {
            SecretStoreOutcome.Ok(Unit)
        } else {
            SecretStoreOutcome.Failed(SecretStoreError.STORAGE_FAILURE)
        }
    }

    private fun key(alias: String): String = "v1.$alias"

    private fun mapError(failure: KeystoreCipher.Failure): SecretStoreError = when (failure) {
        KeystoreCipher.Failure.KEY_UNAVAILABLE -> SecretStoreError.KEY_UNAVAILABLE
        KeystoreCipher.Failure.KEY_INVALIDATED -> SecretStoreError.KEY_INVALIDATED
        KeystoreCipher.Failure.CIPHERTEXT_CORRUPTED -> SecretStoreError.CIPHERTEXT_CORRUPTED
        KeystoreCipher.Failure.CRYPTO_ERROR -> SecretStoreError.STORAGE_FAILURE
    }

    private companion object {
        val ALIAS = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")
    }
}
