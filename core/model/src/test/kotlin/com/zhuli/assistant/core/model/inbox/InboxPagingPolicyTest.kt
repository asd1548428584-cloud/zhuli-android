package com.zhuli.assistant.core.model.inbox

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class InboxPagingPolicyTest {
    @Test
    fun nextLimitAddsOnePageAndClampsToFilteredTotal() {
        assertThat(InboxPagingPolicy.PAGE_SIZE).isEqualTo(50)
        assertThat(InboxPagingPolicy.nextLimit(50, 120)).isEqualTo(100)
        assertThat(InboxPagingPolicy.nextLimit(100, 120)).isEqualTo(120)
        assertThat(InboxPagingPolicy.nextLimit(50, 50)).isEqualTo(50)
        assertThat(InboxPagingPolicy.nextLimit(0, 12)).isEqualTo(12)
        assertThat(InboxPagingPolicy.nextLimit(50, 0)).isEqualTo(0)
    }
}
