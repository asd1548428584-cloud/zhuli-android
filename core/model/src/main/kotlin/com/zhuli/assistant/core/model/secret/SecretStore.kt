package com.zhuli.assistant.core.model.secret

/**
 * 密钥/秘密存储契约。
 *
 * 实现必须把值以 Keystore 包装后的密文保存；本接口不接受也不返回“已存明文位置”。
 */
interface SecretStore {
    fun put(alias: String, value: String): SecretStoreOutcome<Unit>

    /** 不存在时返回 [SecretStoreOutcome.Ok] 且 value 为 null；读取失败必须返回失败，不能当不存在。 */
    fun get(alias: String): SecretStoreOutcome<String?>

    fun delete(alias: String): SecretStoreOutcome<Unit>
}

sealed interface SecretStoreOutcome<out T> {
    data class Ok<T>(val value: T) : SecretStoreOutcome<T>
    data class Failed(val reason: SecretStoreError) : SecretStoreOutcome<Nothing>
}

enum class SecretStoreError {
    INVALID_ALIAS,
    INVALID_VALUE,
    KEY_UNAVAILABLE,
    KEY_INVALIDATED,
    CIPHERTEXT_CORRUPTED,
    STORAGE_FAILURE,
}
