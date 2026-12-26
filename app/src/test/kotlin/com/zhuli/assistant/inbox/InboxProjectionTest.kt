package com.zhuli.assistant.inbox

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.repository.JobStatus
import com.zhuli.assistant.core.model.inbox.InboxProcessingStatus
import com.zhuli.assistant.core.model.inbox.InboxSourceState
import org.junit.Test

class InboxProjectionTest {
    private fun source(
        id: String,
        type: String = "SMS",
        key: String = "source:$id",
        content: String,
        capturedAt: Long = 1_000L,
        title: String? = null,
        inboxState: String = InboxSourceState.ACTIVE,
        jobStatus: String? = null,
        metadataJson: String? = null,
        originPackage: String? = null,
    ) = InboxSourceSnapshot(
        sourceId = id,
        sourceType = type,
        sourceRef = null,
        sourceKey = key,
        capturedAt = capturedAt,
        contentText = content,
        title = title,
        originPackage = originPackage,
        metadataJson = metadataJson,
        inboxState = inboxState,
        latestExtractionJobStatus = jobStatus,
    )

    @Test
    fun statusComesFromRealJobAndUserState() {
        assertThat(InboxStatusPolicy.of(InboxSourceState.ACTIVE, JobStatus.SUCCEEDED))
            .isEqualTo(InboxProcessingStatus.PROCESSED)
        assertThat(InboxStatusPolicy.of(InboxSourceState.ACTIVE, JobStatus.FAILED))
            .isEqualTo(InboxProcessingStatus.FAILED)
        assertThat(InboxStatusPolicy.of(InboxSourceState.ACTIVE, JobStatus.PENDING))
            .isEqualTo(InboxProcessingStatus.PENDING)
        assertThat(InboxStatusPolicy.of(InboxSourceState.ACTIVE, JobStatus.PAUSED))
            .isEqualTo(InboxProcessingStatus.PENDING)
        assertThat(InboxStatusPolicy.of(InboxSourceState.ACTIVE, JobStatus.CANCELLED))
            .isEqualTo(InboxProcessingStatus.IGNORED)
        assertThat(InboxStatusPolicy.of(InboxSourceState.ACTIVE, null))
            .isEqualTo(InboxProcessingStatus.PENDING)
        assertThat(InboxStatusPolicy.of(InboxSourceState.IGNORED, JobStatus.SUCCEEDED))
            .isEqualTo(InboxProcessingStatus.IGNORED)
    }

    @Test
    fun sameParcelAcrossChannelsBecomesOneItemWithRealCounts() {
        val items = InboxProjection.build(
            listOf(
                source(
                    id = "sms-1",
                    type = "SMS",
                    key = "sms:1",
                    content = "您的顺丰快件 SF1234567890123 已到驿站。",
                    capturedAt = 1_000L,
                    jobStatus = JobStatus.SUCCEEDED,
                ),
                source(
                    id = "notif-1",
                    type = "NOTIFICATION",
                    key = "notif:1",
                    content = "顺丰速运 SF 1234567890123 已签收",
                    capturedAt = 2_000L,
                    title = "快递签收",
                    jobStatus = JobStatus.PENDING,
                    originPackage = "com.sf.express",
                ),
            ),
        )
        assertThat(items).hasSize(1)
        val item = items.single()
        assertThat(item.canonicalKey).isEqualTo("parcel:SF:SF1234567890123")
        assertThat(item.evidenceSourceIds).containsExactly("sms-1", "notif-1")
        assertThat(item.sourceCount).isEqualTo(2)
        assertThat(item.evidenceCount).isEqualTo(2)
        assertThat(item.occurredAt).isEqualTo(2_000L)
        assertThat(item.status).isEqualTo(InboxProcessingStatus.PENDING)
        assertThat(item.title).isEqualTo("快递签收")
        assertThat(item.sources).hasSize(2)
    }

    @Test
    fun completedSourcesAggregateToProcessedAndFailedWins() {
        val processed = InboxProjection.build(
            listOf(
                source(id = "a", content = "同一个取件码 8-2-1234 请取件", jobStatus = JobStatus.SUCCEEDED),
                source(id = "b", type = "NOTIFICATION", content = "凭 8-2-1234 取件", jobStatus = JobStatus.SUCCEEDED),
            ),
        ).single()
        assertThat(processed.canonicalKey).isEqualTo("pickup:8-2-1234")
        assertThat(processed.status).isEqualTo(InboxProcessingStatus.PROCESSED)

        val failed = InboxProjection.build(
            listOf(
                source(id = "a", content = "同一个取件码 8-2-1234 请取件", jobStatus = JobStatus.SUCCEEDED),
                source(id = "b", type = "NOTIFICATION", content = "凭 8-2-1234 取件", jobStatus = JobStatus.FAILED),
            ),
        ).single()
        assertThat(failed.status).isEqualTo(InboxProcessingStatus.FAILED)
    }

    @Test
    fun ignoredStateOverridesJobStatusAndRestoreIsRepresented() {
        val ignored = InboxProjection.build(
            listOf(
                source(
                    id = "a",
                    content = "同一个取件码 8-2-1234 请取件",
                    jobStatus = JobStatus.SUCCEEDED,
                    inboxState = InboxSourceState.IGNORED,
                ),
                source(
                    id = "b",
                    type = "NOTIFICATION",
                    content = "凭 8-2-1234 取件",
                    jobStatus = JobStatus.SUCCEEDED,
                    inboxState = InboxSourceState.IGNORED,
                ),
            ),
        ).single()
        assertThat(ignored.status).isEqualTo(InboxProcessingStatus.IGNORED)
        assertThat(ignored.userIgnored).isTrue()
        assertThat(ignored.sources.all { it.userIgnored }).isTrue()
    }

    @Test
    fun itemsAreOrderedByLatestEvidenceAndPreviewIsSingleLineBounded() {
        val longText = "第一行\n" + "第二行".repeat(100)
        val items = InboxProjection.build(
            listOf(
                source(id = "old", content = "旧的一条普通消息内容足够长", capturedAt = 1_000L),
                source(id = "new", type = "SHARE", content = longText, capturedAt = 5_000L),
            ),
        )
        assertThat(items.map { it.sources.single().sourceId }).containsExactly("new", "old").inOrder()
        assertThat(items.first().preview).doesNotContain("\n")
        assertThat(items.first().preview.length).isAtMost(InboxProjection.PREVIEW_CHARS)
    }
}
