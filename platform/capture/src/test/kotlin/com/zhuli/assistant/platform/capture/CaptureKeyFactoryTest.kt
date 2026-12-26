package com.zhuli.assistant.platform.capture

import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Test

/**
 * P3 幂等键单测：内容哈希键的稳定性、区分度与幂等语义（纯 JVM，不依赖 Android）。
 *
 * 覆盖任务要求：
 * - 同内容稳定：重复生成同一键；
 * - 不同内容不同键：同一毫秒/同一通知 key 下内容变化不冲突；
 * - 同 key 同内容幂等：进程内 LRU 与 sink sourceKey 唯一索引语义一致。
 */
class CaptureKeyFactoryTest {

    @After
    fun tearDown() {
        CaptureDeduplicator.reset()
    }

    // ---- 分享键 ----

    @Test
    fun `share key is stable for identical content`() {
        val first = CaptureKeyFactory.shareSourceKey("hello world")
        val second = CaptureKeyFactory.shareSourceKey("hello world")
        assertThat(first).isEqualTo(second)
        assertThat(first).startsWith("share:")
        // share:<sha256 前 16 位>
        assertThat(first.substringAfter("share:")).hasLength(CaptureKeyFactory.CONTENT_HASH_TAIL)
    }

    @Test
    fun `share key does not depend on wall clock`() {
        // 连续两次调用（现实中必然落在同一或相邻毫秒）必须恒等——键不含时间成分。
        val a = CaptureKeyFactory.shareSourceKey("same content")
        val b = CaptureKeyFactory.shareSourceKey("same content")
        assertThat(a).isEqualTo(b)
    }

    @Test
    fun `share key differs for different content within same millisecond`() {
        val a = CaptureKeyFactory.shareSourceKey("order 123 paid")
        val b = CaptureKeyFactory.shareSourceKey("order 456 paid")
        assertThat(a).isNotEqualTo(b)
    }

    @Test
    fun `share key normalizes whitespace variants to one key`() {
        assertThat(CaptureKeyFactory.shareSourceKey("hello   world"))
            .isEqualTo(CaptureKeyFactory.shareSourceKey("hello world"))
        assertThat(CaptureKeyFactory.shareSourceKey("\n hello \t world "))
            .isEqualTo(CaptureKeyFactory.shareSourceKey("hello world"))
    }

    @Test
    fun `share stream-only key distinguishes different uris`() {
        val a = CaptureKeyFactory.shareStreamSourceKey("content://media/1")
        val b = CaptureKeyFactory.shareStreamSourceKey("content://media/2")
        assertThat(a).isNotEqualTo(b)
        // 与空正文文本分享不会互相冲突（不同前缀命名空间）。
        assertThat(a).isNotEqualTo(CaptureKeyFactory.shareSourceKey(""))
    }

    @Test
    fun `share ref matches share key`() {
        assertThat(CaptureKeyFactory.shareSourceRef("abc")).isEqualTo(CaptureKeyFactory.shareSourceKey("abc"))
    }

    // ---- 短信键 ----

    @Test
    fun `sms key keeps sender and timestamp prefix with content tail`() {
        val key = CaptureKeyFactory.smsSourceKey("+8613800138000", 1700000000123L, "您的验证码是 1234")
        val expectedTail = CaptureKeyFactory.contentHashTail("您的验证码是 1234")
        assertThat(key).isEqualTo("sms:+8613800138000:1700000000123:$expectedTail")
    }

    @Test
    fun `same sender same millisecond different bodies produce different sms keys`() {
        val timestamp = 1700000000123L
        val first = CaptureKeyFactory.smsSourceKey("A", timestamp, "first message")
        val second = CaptureKeyFactory.smsSourceKey("A", timestamp, "second message")
        assertThat(first).isNotEqualTo(second)
    }

    @Test
    fun `identical sms is idempotent across repeated broadcasts`() {
        val first = CaptureKeyFactory.smsSourceKey("A", 42L, "same body")
        val second = CaptureKeyFactory.smsSourceKey("A", 42L, "same body")
        assertThat(first).isEqualTo(second)
        // sink 语义：同 sourceKey 第二次提交被唯一索引忽略（幂等）。
        val dedupKey = "$first:${NotificationPayloadSynthesis.contentHash("same body")}"
        assertThat(CaptureDeduplicator.remember(dedupKey)).isTrue()
        assertThat(CaptureDeduplicator.remember(dedupKey)).isFalse()
    }

    @Test
    fun `different senders or timestamps never collide even with same body`() {
        val body = "hi"
        assertThat(CaptureKeyFactory.smsSourceKey("A", 1L, body))
            .isNotEqualTo(CaptureKeyFactory.smsSourceKey("B", 1L, body))
        assertThat(CaptureKeyFactory.smsSourceKey("A", 1L, body))
            .isNotEqualTo(CaptureKeyFactory.smsSourceKey("A", 2L, body))
    }

    // ---- 通知键 ----

    @Test
    fun `notification source key embeds content hash tail`() {
        val hash = NotificationPayloadSynthesis.contentHash("content v1")
        val key = NotificationParser.sourceKeyOf("com.example.app", "key|1|2", hash)
        assertThat(key).isEqualTo("com.example.app:key|1|2:${hash.take(CaptureKeyFactory.CONTENT_HASH_TAIL)}")
    }

    @Test
    fun `same notification key with changed content gets a new source key`() {
        val pkg = "com.example.app"
        val nkey = "key|1|2"
        val v1 = NotificationParser.sourceKeyOf(pkg, nkey, NotificationPayloadSynthesis.contentHash("content v1"))
        val v2 = NotificationParser.sourceKeyOf(pkg, nkey, NotificationPayloadSynthesis.contentHash("content v2"))
        assertThat(v1).isNotEqualTo(v2)
    }

    @Test
    fun `same notification key and content dedups through process lru and stable sink key`() {
        val pkg = "com.example.app"
        val nkey = "key|1|2"
        val hash = NotificationPayloadSynthesis.contentHash("unchanged")
        val sourceKey = NotificationParser.sourceKeyOf(pkg, nkey, hash)
        val dedupKey = "$sourceKey:$hash"

        // 进程内 LRU：同 key 同内容重复回调只入库一次。
        assertThat(CaptureDeduplicator.remember(dedupKey)).isTrue()
        assertThat(CaptureDeduplicator.remember(dedupKey)).isFalse()

        // sink 侧：sourceKey 唯一，重复提交被 insertIgnore 忽略（幂等）。
        val again = NotificationParser.sourceKeyOf(pkg, nkey, hash)
        assertThat(again).isEqualTo(sourceKey)
    }

    @Test
    fun `changed notification content passes dedup instead of being dropped forever`() {
        val pkg = "com.example.app"
        val nkey = "key|1|2"
        val h1 = NotificationPayloadSynthesis.contentHash("v1")
        val h2 = NotificationPayloadSynthesis.contentHash("v2")

        val dk1 = "${NotificationParser.sourceKeyOf(pkg, nkey, h1)}:$h1"
        val dk2 = "${NotificationParser.sourceKeyOf(pkg, nkey, h2)}:$h2"

        assertThat(CaptureDeduplicator.remember(dk1)).isTrue()
        // 关键回归：内容变化后第二条必须放行（旧实现会永久丢弃新内容）。
        assertThat(CaptureDeduplicator.remember(dk2)).isTrue()
    }
}