package com.zhuli.assistant.core.data

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.repository.newReminderId
import java.util.UUID
import org.junit.Test

/**
 * R-05 提醒身份生成测试：CreateReminderTool 使用的稳定字符串 ID 规则。
 * - 前缀 rem- + 标准 UUID（全链路可进入 zhuli://reminder/<id> 与 requestCode 派生）；
 * - 非进程内计数器：多次生成互不相同、跨重启不冲突。
 */
class ReminderIdGenerationTest {

    @Test
    fun generatedIdsFollowStableRule() {
        val id = newReminderId()
        assertThat(id).startsWith("rem-")
        // 去掉前缀后是标准 UUID（8-4-4-4-12 十六进制段）。
        assertThat(
            Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
                .matches(id.substringAfter("rem-")),
        ).isTrue()
    }

    @Test
    fun generatedIdsAreUniqueAcrossCalls() {
        val seen = mutableSetOf<String>()
        repeat(500) {
            val id = newReminderId()
            assertThat(seen).doesNotContain(id)
            seen += id
        }
    }

    @Test
    fun generatedIdIsNotNumericSoLegacyLongPathCannotCollide() {
        // 数字型历史 ID 走 Long 兼容分支；新 ID 必须不是纯数字，避免被误当作旧格式。
        assertThat(newReminderId().toLongOrNull()).isNull()
    }

    @Test
    fun uuidRoundTripKeepsValue() {
        val uuid = UUID.randomUUID()
        val id = "rem-$uuid"
        assertThat(id.substringAfter("rem-")).isEqualTo(uuid.toString())
    }
}
