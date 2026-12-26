package com.zhuli.assistant.inbox

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.zhuli.assistant.ZhuliApplication
import com.zhuli.assistant.core.data.db.BackgroundJobEntity
import com.zhuli.assistant.core.data.repository.BackgroundJobInput
import com.zhuli.assistant.core.data.repository.BackgroundJobRepository
import com.zhuli.assistant.core.data.repository.JobStatus
import com.zhuli.assistant.core.data.repository.JobType
import com.zhuli.assistant.core.data.repository.SourceInput
import com.zhuli.assistant.core.data.repository.SourceRepository
import com.zhuli.assistant.core.model.inbox.InboxProcessingStatus
import com.zhuli.assistant.core.model.inbox.InboxSourceState
import com.zhuli.assistant.di.AppContainer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P3：真实加密库上的来源 → 业务域 canonicalKey → 抽取任务真实状态 → 忽略/恢复/删除投影闭环。
 */
@RunWith(AndroidJUnit4::class)
class InboxProjectionInstrumentedTest {
    @Test
    fun realSourcesProjectWithBusinessKeyStatusAndUserActions() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<ZhuliApplication>()
        val handle = when (val outcome = app.container.current() ?: app.container.bootstrap()) {
            is AppContainer.BootOutcome.Ready -> outcome.handle
            is AppContainer.BootOutcome.Blocked -> {
                fail("bootstrap blocked: ${outcome.code}")
                throw AssertionError("unreachable")
            }
        }
        val marker = System.currentTimeMillis()
        val tracking = "SF$marker"
        val smsId = handle.sources.submit(
            SourceInput(
                sourceType = "SMS",
                sourceRef = "inbox-test",
                sourceKey = "inbox-test-sms-$marker",
                capturedAt = marker,
                contentText = "您的顺丰快件 $tracking 已到驿站，请及时取件。",
                originPackage = "com.android.mms",
            ),
        )
        val notifId = handle.sources.submit(
            SourceInput(
                sourceType = "NOTIFICATION",
                sourceRef = "inbox-test",
                sourceKey = "inbox-test-notif-$marker",
                capturedAt = marker + 1_000L,
                contentText = "顺丰速运 SF $marker 已签收",
                originPackage = "com.sf.express",
                title = "快递签收",
            ),
        )
        assertNotNull("sms source must be inserted", smsId)
        assertNotNull("notification source must be inserted", notifId)
        val sms = smsId!!
        val notif = notifId!!
        val jobRepo = BackgroundJobRepository(handle.database.backgroundJobDao())
        val jobId = jobRepo.enqueue(
            BackgroundJobInput(
                jobType = JobType.BATCH_ANALYZE,
                notBefore = marker,
                dedupeKey = "inbox-test-job-$marker",
                payloadJson = sms,
            ),
        )
        assertNotNull("test job must enqueue", jobId)
        val job = handle.database.backgroundJobDao().get(jobId!!)!!
        handle.database.backgroundJobDao().upsert(succeeded(job, marker))

        suspend fun project() = buildProjection(handle, listOf(sms, notif))

        val initial = project()
        assertEquals(1, initial.size)
        val parcel = initial.single()
        assertEquals("parcel:SF:$tracking", parcel.canonicalKey)
        assertEquals(2, parcel.sourceCount)
        assertEquals(2, parcel.evidenceCount)
        assertEquals(marker + 1_000L, parcel.occurredAt)
        // 一条已处理 + 一条尚无任务 → 聚合为 PENDING（不是统一伪装的 PENDING：有任务成功仍保留在来源详情里）。
        assertEquals(InboxProcessingStatus.PENDING, parcel.status)
        assertEquals(InboxProcessingStatus.PROCESSED, parcel.sources.first { it.sourceId == sms }.status)
        assertEquals(InboxProcessingStatus.PENDING, parcel.sources.first { it.sourceId == notif }.status)
        assertEquals("快递签收", parcel.title)

        // 忽略是持久化的真实状态，覆盖后台成功状态；恢复后回到真实任务状态聚合。
        assertEquals(2, handle.sources.setInboxState(listOf(sms, notif), InboxSourceState.IGNORED))
        val ignored = project().single()
        assertEquals(InboxProcessingStatus.IGNORED, ignored.status)
        assertTrue(ignored.userIgnored)
        assertEquals(InboxSourceState.IGNORED, handle.sources.get(sms)?.inboxState)

        assertEquals(2, handle.sources.setInboxState(listOf(sms, notif), InboxSourceState.ACTIVE))
        val restored = project().single()
        assertEquals(InboxProcessingStatus.PENDING, restored.status)
        assertEquals(InboxProcessingStatus.PROCESSED, restored.sources.first { it.sourceId == sms }.status)

        // 删除单个来源只从证据中移除该来源，不误删跨渠道归并的同一事件。
        assertTrue(handle.sources.softDelete(sms))
        val afterOneDelete = project()
        val remaining = afterOneDelete.single()
        assertEquals(1, remaining.sourceCount)
        assertEquals(notif, remaining.evidenceSourceIds.single())
        assertTrue(remaining.sources.none { it.sourceId == sms })

        assertTrue(handle.sources.softDelete(notif))
        assertTrue(project().isEmpty())
    }

    private fun succeeded(job: BackgroundJobEntity, now: Long): BackgroundJobEntity =
        job.copy(status = JobStatus.SUCCEEDED, finishedAt = now)

    private suspend fun buildProjection(
        handle: AppContainer.Bootstrapped,
        sourceIds: List<String>,
    ): List<InboxItemView> {
        val rows = sourceIds.mapNotNull { handle.sources.get(it) }.filter { it.deletedAt == null }
        val jobs = BackgroundJobRepository(handle.database.backgroundJobDao())
            .recentByJobType(JobType.BATCH_ANALYZE, 500)
        val latest = jobs.filter { !it.payloadJson.isNullOrBlank() }
            .groupBy { it.payloadJson!! }
            .mapValues { (_, perSource) -> perSource.maxByOrNull { it.createdAt }?.status }
        return InboxProjection.build(
            rows.map { row ->
                InboxSourceSnapshot(
                    sourceId = row.id,
                    sourceType = row.sourceType,
                    sourceRef = row.sourceRef,
                    sourceKey = row.sourceKey,
                    capturedAt = row.capturedAt,
                    contentText = row.contentText,
                    title = row.title,
                    originPackage = row.originPackage,
                    metadataJson = row.metadataJson,
                    inboxState = row.inboxState,
                    latestExtractionJobStatus = latest[row.id],
                )
            },
        )
    }
}
