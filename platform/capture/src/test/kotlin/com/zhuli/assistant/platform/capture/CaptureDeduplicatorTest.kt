package com.zhuli.assistant.platform.capture

import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Test

/** CaptureDeduplicator 进程内去重单测（纯逻辑）。 */
class CaptureDeduplicatorTest {

    @After
    fun tearDown() {
        CaptureDeduplicator.reset()
    }

    @Test
    fun `first occurrence is remembered`() {
        assertThat(CaptureDeduplicator.remember("key-1")).isTrue()
    }

    @Test
    fun `same key twice is deduplicated`() {
        assertThat(CaptureDeduplicator.remember("key-1")).isTrue()
        assertThat(CaptureDeduplicator.remember("key-1")).isFalse()
    }

    @Test
    fun `different keys pass through`() {
        assertThat(CaptureDeduplicator.remember("key-1")).isTrue()
        assertThat(CaptureDeduplicator.remember("key-2")).isTrue()
    }

    @Test
    fun `empty key always passes`() {
        assertThat(CaptureDeduplicator.remember("")).isTrue()
        assertThat(CaptureDeduplicator.remember("")).isTrue()
    }

    @Test
    fun `capacity evicts least recently used`() {
        assertThat(CaptureDeduplicator.remember("a", capacity = 2)).isTrue()
        assertThat(CaptureDeduplicator.remember("b", capacity = 2)).isTrue()
        // 插入第三条触发淘汰最久未使用的 a。
        assertThat(CaptureDeduplicator.remember("c", capacity = 2)).isTrue()
        // a 已被淘汰，重新出现视为新内容；同时再淘汰 b。
        assertThat(CaptureDeduplicator.remember("a", capacity = 2)).isTrue()
        assertThat(CaptureDeduplicator.remember("a", capacity = 2)).isFalse()
        // b 已被淘汰，c 仍在缓存。
        assertThat(CaptureDeduplicator.remember("b", capacity = 2)).isTrue()
        // 第 6 步重新插入 b 时淘汰了 c（最久未使用），因此 c 再次出现是新内容。
        assertThat(CaptureDeduplicator.remember("c", capacity = 2)).isTrue()
    }

    @Test
    fun `size reflects cached entries`() {
        CaptureDeduplicator.remember("a")
        CaptureDeduplicator.remember("b")
        assertThat(CaptureDeduplicator.size()).isEqualTo(2)
    }

    @Test
    fun `reset clears cache`() {
        CaptureDeduplicator.remember("a")
        CaptureDeduplicator.reset()
        assertThat(CaptureDeduplicator.size()).isEqualTo(0)
        assertThat(CaptureDeduplicator.remember("a")).isTrue()
    }
}
