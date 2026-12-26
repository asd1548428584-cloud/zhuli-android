package com.zhuli.assistant.platform.capture

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * R-05 调度 ID 规则纯 JVM 测试：
 * - 同一 ID 的 URI / requestCode 固定（跨进程、跨重启确定）；
 * - 不同 ID 的 (requestCode, data URI) 键互不相同（PendingIntent 身份）；
 * - 历史数字型 ID 与 UUID 型 ID 同规则可用；
 * - 不再使用 Long.toInt() 作为唯一键。
 */
class ReminderIdRulesTest {

    @Test
    fun uriMatchesConventionAndIsStablePerId() {
        val id = "rem-550e8400-e29b-41d4-a716-446655440000"
        assertThat(ReminderScheduler.reminderUri(id)).isEqualTo("zhuli://reminder/$id")
        // 同一 ID 必须得到同一 URI（重排/取消才能命中已注册的闹钟）。
        assertThat(ReminderScheduler.reminderUri(id)).isEqualTo(ReminderScheduler.reminderUri(id))
    }

    @Test
    fun uriDistinguishesDifferentIds() {
        val first = ReminderScheduler.reminderUri("rem-11111111-1111-1111-1111-111111111111")
        val second = ReminderScheduler.reminderUri("rem-22222222-2222-2222-2222-222222222222")
        assertThat(first).isNotEqualTo(second)
    }

    @Test
    fun legacyNumericIdsKeepTheSameUriShapeAsBefore() {
        // 升级前的历史提醒：URI 形态不变（zhuli://reminder/<digits>），升级后仍可命中/回写。
        val legacy = "1700000000123"
        assertThat(ReminderScheduler.reminderUri(legacy)).isEqualTo("zhuli://reminder/$legacy")
    }

    @Test
    fun requestCodeIsDeterministicAndNonNegative() {
        val id = "rem-9b8d5b7a-1c2e-4f0a-8d3b-6a5c4e3f2d10"
        val first = ReminderScheduler.requestCodeFor(id)
        assertThat(first).isAtLeast(0)
        assertThat(first).isAtMost(Int.MAX_VALUE)
        assertThat(ReminderScheduler.requestCodeFor(id)).isEqualTo(first)
    }

    @Test
    fun requestCodeDoesNotTruncateLargeLegacyLongs() {
        // 旧实现 reminderId.toInt() 会截断大 Long；新规则对同一长数字串稳定且不丢信息。
        val legacy = "9223372036854775807" // Long.MAX_VALUE，toInt() 后为 -1
        val code = ReminderScheduler.requestCodeFor(legacy)
        assertThat(code).isNotEqualTo((legacy.toLong()).toInt())
        assertThat(code).isAtLeast(0)
        assertThat(ReminderScheduler.requestCodeFor(legacy)).isEqualTo(code)
    }

    @Test
    fun distinctIdsGetDistinctPendingIntentKeys() {
        // PendingIntent 身份 = (requestCode, data URI)：大量不同 ID 应全部可区分。
        val ids = (1..128).map { "rem-$it-${"x".repeat(it % 7)}" }
        val keys = ids.map { ReminderScheduler.requestCodeFor(it) to ReminderScheduler.reminderUri(it) }
        assertThat(keys).hasSize(ids.size)
        assertThat(keys.map { it.first }.toSet()).hasSize(ids.size)
        assertThat(keys.map { it.second }.toSet()).hasSize(ids.size)
    }

    @Test
    fun requestCodeMatchesFNV1aDefinition() {
        // 与算法定义逐项对照（测试内独立实现），确保生产实现就是 FNV-1a 32 位取正。
        val fnv1a = { value: String ->
            var hash = 0x811C9DC5.toInt()
            for (byte in value.toByteArray(Charsets.UTF_8)) {
                hash = hash xor (byte.toInt() and 0xFF)
                hash = hash * 0x01000193
            }
            hash and 0x7FFFFFFF
        }
        listOf("a", "rem-1", "1700000000123", "rem-550e8400-e29b-41d4-a716-446655440000").forEach {
            assertThat(ReminderScheduler.requestCodeFor(it)).isEqualTo(fnv1a(it))
        }
    }

    @Test
    fun blankOrUnsafeIdsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { ReminderScheduler.reminderUri("") }
        assertThrows(IllegalArgumentException::class.java) { ReminderScheduler.reminderUri("   ") }
        assertThrows(IllegalArgumentException::class.java) { ReminderScheduler.requestCodeFor("") }
        // 含 URI 分隔符的 ID 无法安全进入 zhuli://reminder/<id>，必须在入口拒绝。
        assertThrows(IllegalArgumentException::class.java) { ReminderScheduler.reminderUri("rem-1/2") }
        assertThrows(IllegalArgumentException::class.java) { ReminderScheduler.requestCodeFor("a#b") }
    }
}