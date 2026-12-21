package com.zhuli.assistant.core.model.settings

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class SettingsRegistryTest {
    private fun themeDefinition() = SettingDefinition(
        id = "appearance.theme",
        ownerModuleId = "core.appearance",
        title = "主题",
        description = "选择界面明暗主题。",
        type = SettingType.ENUM,
        defaultValue = "SYSTEM",
        impact = "立即改变界面配色，可随时恢复默认。",
        options = listOf(
            SettingOption("SYSTEM", "跟随系统"),
            SettingOption("LIGHT", "浅色"),
            SettingOption("DARK", "深色"),
        ),
    )

    @Test
    fun registersAndNormalizesEnum() {
        val registry = SettingsRegistry()
        registry.register(themeDefinition())
        assertThat(registry.find("appearance.theme")?.defaultValue).isEqualTo("SYSTEM")
        assertThat(registry.normalize("appearance.theme", "DARK")).isEqualTo("DARK")
        assertThrows(SettingValidationException::class.java) {
            registry.normalize("appearance.theme", "dark")
        }
        assertThrows(SettingValidationException::class.java) {
            registry.normalize("appearance.theme", "PINK")
        }
    }

    @Test
    fun rejectsDuplicateSettingId() {
        val registry = SettingsRegistry()
        registry.register(themeDefinition())
        assertThrows(SettingValidationException::class.java) { registry.register(themeDefinition()) }
        assertThat(registry.all()).hasSize(1)
    }

    @Test
    fun normalizesBooleanAndInteger() {
        val registry = SettingsRegistry()
        registry.register(
            SettingDefinition(
                id = "learning.autosave",
                ownerModuleId = "core.learning",
                title = "自动保存",
                description = "是否自动保存学习结果。",
                type = SettingType.BOOLEAN,
                defaultValue = "true",
                impact = "关闭后只形成候选。",
            ),
        )
        registry.register(
            SettingDefinition(
                id = "background.batch_interval_minutes",
                ownerModuleId = "core.background",
                title = "批量处理间隔",
                description = "两次批量分析之间的最短间隔。",
                type = SettingType.INTEGER,
                defaultValue = "120",
                impact = "调短会增加 API 调用频次。",
                minValue = 15,
                maxValue = 360,
                userConfigurable = true,
                autoTunable = true,
            ),
        )
        assertThat(registry.normalize("learning.autosave", " FALSE ")).isEqualTo("false")
        assertThat(registry.normalize("background.batch_interval_minutes", " 90 ")).isEqualTo("90")
        assertThrows(SettingValidationException::class.java) {
            registry.normalize("background.batch_interval_minutes", "5")
        }
        assertThrows(SettingValidationException::class.java) {
            registry.normalize("background.batch_interval_minutes", "abc")
        }
        assertThrows(SettingValidationException::class.java) {
            registry.normalize("learning.autosave", "yes")
        }
    }

    @Test
    fun rejectsInvalidDefaultValueAtRegistration() {
        val registry = SettingsRegistry()
        assertThrows(SettingValidationException::class.java) {
            registry.register(
                SettingDefinition(
                    id = "background.batch_interval_minutes",
                    title = "批量处理间隔",
                    description = "两次批量分析之间的最短间隔。",
                    type = SettingType.INTEGER,
                    defaultValue = "1",
                    impact = "影响调用频次。",
                    minValue = 15,
                    maxValue = 360,
                ),
            )
        }
        assertThat(registry.all()).isEmpty()
    }

    @Test
    fun validatesStringLengthAndAutoTunableConstraint() {
        val registry = SettingsRegistry()
        registry.register(
            SettingDefinition(
                id = "assistant.nickname",
                title = "称呼",
                description = "助理对用户的称呼。",
                type = SettingType.STRING,
                defaultValue = "你",
                impact = "只影响对话语气。",
                maxLength = 8,
            ),
        )
        assertThat(registry.normalize("assistant.nickname", "阿亮")).isEqualTo("阿亮")
        assertThrows(SettingValidationException::class.java) {
            registry.normalize("assistant.nickname", "123456789")
        }
        assertThrows(IllegalArgumentException::class.java) {
            registry.register(
                SettingDefinition(
                    id = "security.approval_bypass",
                    title = "跳过审批",
                    description = "绕过审批。",
                    type = SettingType.BOOLEAN,
                    defaultValue = "false",
                    impact = "不应允许注册为自动优化项。",
                    userConfigurable = false,
                    autoTunable = true,
                ),
            )
        }
    }
}
