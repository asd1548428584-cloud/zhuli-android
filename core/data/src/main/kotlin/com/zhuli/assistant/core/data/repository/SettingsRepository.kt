package com.zhuli.assistant.core.data.repository

import com.zhuli.assistant.core.data.db.SettingValueEntity
import com.zhuli.assistant.core.data.db.SettingsDao
import com.zhuli.assistant.core.model.settings.SettingDefinition
import com.zhuli.assistant.core.model.settings.SettingValidationException
import com.zhuli.assistant.core.model.settings.SettingsRegistry

data class SettingEntry(
    val definition: SettingDefinition,
    val value: String,
    val isDefault: Boolean,
)

sealed interface SettingWriteResult {
    data class Accepted(val normalizedValue: String) : SettingWriteResult
    data class Rejected(val code: String) : SettingWriteResult
}

/** 设置值持久化 + 校验。定义永远来自 SettingsRegistry，不接受未注册的设置 ID。 */
class SettingsRepository(
    private val dao: SettingsDao,
    private val registry: SettingsRegistry,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun read(id: String): String? {
        val definition = registry.find(id) ?: return null
        val stored = try {
            dao.get(id)?.value
        } catch (_: Exception) {
            null
        }
        if (stored == null) return definition.defaultValue
        return runCatching { registry.normalize(definition, stored) }.getOrElse { definition.defaultValue }
    }

    suspend fun write(
        id: String,
        rawValue: String,
        updatedBy: String = "USER",
    ): SettingWriteResult {
        val definition = registry.find(id) ?: return SettingWriteResult.Rejected("UNKNOWN_SETTING")
        if (!definition.userConfigurable) return SettingWriteResult.Rejected("NOT_USER_CONFIGURABLE")
        val normalized = try {
            registry.normalize(definition, rawValue)
        } catch (e: SettingValidationException) {
            return SettingWriteResult.Rejected(e.message ?: "INVALID_VALUE")
        }
        return try {
            dao.upsert(SettingValueEntity(id, normalized, clock(), updatedBy))
            SettingWriteResult.Accepted(normalized)
        } catch (_: Exception) {
            SettingWriteResult.Rejected("STORAGE_FAILURE")
        }
    }

    suspend fun reset(id: String): SettingWriteResult {
        val definition = registry.find(id) ?: return SettingWriteResult.Rejected("UNKNOWN_SETTING")
        if (!definition.userConfigurable) return SettingWriteResult.Rejected("NOT_USER_CONFIGURABLE")
        return try {
            dao.delete(id)
            SettingWriteResult.Accepted(definition.defaultValue)
        } catch (_: Exception) {
            SettingWriteResult.Rejected("STORAGE_FAILURE")
        }
    }

    suspend fun entries(moduleId: String? = null): List<SettingEntry> {
        val definitions = registry.all().filter { moduleId == null || it.ownerModuleId == moduleId }
        val rows = try {
            dao.all().associateBy { it.settingId }
        } catch (_: Exception) {
            emptyMap()
        }
        return definitions.map { definition ->
            val stored = rows[definition.id]?.value
            val normalized = stored?.let {
                runCatching { registry.normalize(definition, it) }.getOrNull()
            }
            val effective = normalized ?: definition.defaultValue
            SettingEntry(
                definition = definition,
                value = effective,
                isDefault = normalized == null || effective == definition.defaultValue,
            )
        }
    }
}
