package com.zhuli.assistant.learning

import com.zhuli.assistant.core.model.secret.SecretStore
import com.zhuli.assistant.core.model.secret.SecretStoreOutcome
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * B1：简报历史的加密工具（AES-256-GCM，设备密钥来自 Keystore 包装的 [SecretStore]）。
 *
 * - 落盘格式：`ZLBH1:` + Base64(IV(12B) || 密文+Tag)。
 * - 设备密钥 32 字节随机数，Base64 存 SecretStore（Keystore 包装）；仅本机可解。
 * - 解密失败/密钥不符返回 null（fail-closed，不返回半截明文）。
 * - 旧明文文件由 [BriefHistoryStore] 在下次写入时自动加密迁移。
 */
object BriefHistoryCrypto {

    private const val PREFIX = "ZLBH1:"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_BYTES = 12
    private const val KEY_BYTES = 32
    const val DEFAULT_ALIAS: String = "brief_history_key"

    fun isEncrypted(stored: String): Boolean = stored.startsWith(PREFIX)

    fun encrypt(plainText: String, key: ByteArray): String {
        val iv = ByteArray(IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        val cipherText = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + cipherText.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(cipherText, 0, combined, iv.size, cipherText.size)
        return PREFIX + Base64.getEncoder().encodeToString(combined)
    }

    fun decrypt(stored: String, key: ByteArray): String? = runCatching {
        if (!isEncrypted(stored)) return null
        val combined = Base64.getDecoder().decode(stored.substring(PREFIX.length))
        if (combined.size <= IV_BYTES) return null
        val iv = combined.copyOfRange(0, IV_BYTES)
        val cipherText = combined.copyOfRange(IV_BYTES, combined.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        String(cipher.doFinal(cipherText), Charsets.UTF_8)
    }.getOrNull()

    /**
     * 从 SecretStore 读取或生成设备密钥。失败（Keystore 不可用/读写失败）返回 null，
     * 调用方据此回退明文，避免用“无法持久化的密钥”加密导致重启后无法解密。
     */
    fun loadOrCreateKey(secretStore: SecretStore, alias: String = DEFAULT_ALIAS): ByteArray? {
        return try {
            when (val got = secretStore.get(alias)) {
                is SecretStoreOutcome.Failed -> null
                is SecretStoreOutcome.Ok -> {
                    val existing = got.value
                    if (!existing.isNullOrBlank()) {
                        Base64.getDecoder().decode(existing)
                    } else {
                        val key = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }
                        val put = secretStore.put(alias, Base64.getEncoder().encodeToString(key))
                        if (put is SecretStoreOutcome.Failed) null else key
                    }
                }
            }
        } catch (_: Exception) {
            null
        }
    }
}