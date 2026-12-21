package com.zhuli.assistant.core.data.repository

import com.zhuli.assistant.core.ai.ProviderConfig
import com.zhuli.assistant.core.ai.ProviderConfigException
import com.zhuli.assistant.core.data.db.ProviderConfigEntity
import com.zhuli.assistant.core.data.db.ProviderDao
import com.zhuli.assistant.core.model.secret.SecretStore
import com.zhuli.assistant.core.model.secret.SecretStoreOutcome

sealed interface ProviderSaveResult {
    data class Accepted(val config: ProviderConfig) : ProviderSaveResult
    data class Rejected(val code: String) : ProviderSaveResult
}

/**
 * Provider 配置 + SecretStore 密钥的组合仓储。
 *
 * - 配置表没有任何 API Key 字段；
 * - 保存时 key 先写入 SecretStore，写入失败则配置不落库；
 * - apiKey 为 null 表示“保留原密钥”；首次保存必须有密钥。
 */
class ProviderRepository(
    private val dao: ProviderDao,
    private val secretStore: SecretStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun save(config: ProviderConfig, apiKey: String?): ProviderSaveResult {
        val valid = try {
            config.validated()
        } catch (e: ProviderConfigException) {
            return ProviderSaveResult.Rejected(e.code)
        }
        val alias = ProviderConfig.secretAlias(valid.id)
        val cleanKey = apiKey?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanKey != null) {
            when (val result = secretStore.put(alias, cleanKey)) {
                is SecretStoreOutcome.Ok -> Unit
                is SecretStoreOutcome.Failed -> return ProviderSaveResult.Rejected("API_KEY_STORE_FAILED_${result.reason.name}")
            }
        } else {
            when (val existing = secretStore.get(alias)) {
                is SecretStoreOutcome.Ok -> {
                    if (existing.value == null) return ProviderSaveResult.Rejected("API_KEY_REQUIRED")
                }

                is SecretStoreOutcome.Failed -> {
                    return ProviderSaveResult.Rejected("API_KEY_UNAVAILABLE_${existing.reason.name}")
                }
            }
        }
        return try {
            dao.upsert(valid.toEntity(updatedAt = clock()))
            ProviderSaveResult.Accepted(valid)
        } catch (_: Exception) {
            ProviderSaveResult.Rejected("STORAGE_FAILURE")
        }
    }

    suspend fun find(id: String): ProviderConfig? = try {
        dao.get(id)?.toDomain()
    } catch (_: Exception) {
        null
    }

    suspend fun active(): ProviderConfig? = try {
        dao.active()?.toDomain()
    } catch (_: Exception) {
        null
    }

    suspend fun all(): List<ProviderConfig> = try {
        dao.all().map { it.toDomain() }
    } catch (_: Exception) {
        emptyList()
    }

    /** 返回的 Outcome 是密钥读取结果；Ok(null) 表示尚未保存密钥。 */
    suspend fun apiKey(providerId: String): SecretStoreOutcome<String?> =
        secretStore.get(ProviderConfig.secretAlias(providerId))

    suspend fun delete(id: String): Boolean = try {
        dao.delete(id)
        secretStore.delete(ProviderConfig.secretAlias(id))
        true
    } catch (_: Exception) {
        false
    }

    private fun ProviderConfigEntity.toDomain(): ProviderConfig = ProviderConfig(
        id = id,
        displayName = displayName,
        baseUrl = baseUrl,
        modelId = modelId,
        enabled = enabled,
        inputPriceMicrosPerMillionTokens = inputPriceMicrosPerMillionTokens,
        outputPriceMicrosPerMillionTokens = outputPriceMicrosPerMillionTokens,
    )

    private fun ProviderConfig.toEntity(updatedAt: Long): ProviderConfigEntity = ProviderConfigEntity(
        id = id,
        displayName = displayName,
        baseUrl = baseUrl,
        modelId = modelId,
        enabled = enabled,
        inputPriceMicrosPerMillionTokens = inputPriceMicrosPerMillionTokens,
        outputPriceMicrosPerMillionTokens = outputPriceMicrosPerMillionTokens,
        updatedAt = updatedAt,
    )
}
