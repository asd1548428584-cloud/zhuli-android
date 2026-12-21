package com.zhuli.assistant.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.db.ZhuliDatabase
import com.zhuli.assistant.core.data.repository.BackgroundJobInput
import com.zhuli.assistant.core.data.repository.BackgroundJobRepository
import com.zhuli.assistant.core.data.repository.JobStatus
import com.zhuli.assistant.core.data.repository.JobType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackgroundJobRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: ZhuliDatabase
    private lateinit var repo: BackgroundJobRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, ZhuliDatabase::class.java).allowMainThreadQueries().build()
        repo = BackgroundJobRepository(db.backgroundJobDao(), clock = { 1_000L })
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun enqueueIsIdempotentByDedupeKey() = runBlocking {
        val input = BackgroundJobInput(
            jobType = JobType.BATCH_ANALYZE,
            notBefore = 0L,
            dedupeKey = "dedupe-1",
        )
        val first = repo.enqueue(input)
        val second = repo.enqueue(input)
        assertThat(first).isNotNull()
        assertThat(second).isNull()
        assertThat(repo.nextRunnable()).hasSize(1)
    }

    @Test
    fun claimIsAtomicOnlyOnce() = runBlocking {
        val id = repo.enqueue(
            BackgroundJobInput(jobType = JobType.BATCH_ANALYZE, notBefore = 0L),
        )!!
        assertThat(repo.claim(id, "worker-a")).isTrue()
        assertThat(repo.get(id)?.status).isEqualTo(JobStatus.RUNNING)
        assertThat(repo.claim(id, "worker-b")).isFalse()
    }

    @Test
    fun heartbeatUpdatesProgress() = runBlocking {
        val id = repo.enqueue(
            BackgroundJobInput(jobType = JobType.BATCH_ANALYZE, notBefore = 0L, progressTotal = 10),
        )!!
        repo.claim(id, "worker-a")
        assertThat(repo.heartbeat(id, 3, 10, "cursor-3")).isTrue()
        val job = repo.get(id)!!
        assertThat(job.progressCurrent).isEqualTo(3)
        assertThat(job.nextCursor).isEqualTo("cursor-3")
    }

    @Test
    fun completeMarksSucceeded() = runBlocking {
        val id = repo.enqueue(
            BackgroundJobInput(jobType = JobType.BATCH_ANALYZE, notBefore = 0L),
        )!!
        repo.claim(id, "worker-a")
        assertThat(repo.complete(id)).isTrue()
        assertThat(repo.get(id)?.status).isEqualTo(JobStatus.SUCCEEDED)
    }

    @Test
    fun failOnlyAfterMaxAttempts() = runBlocking {
        val id = repo.enqueue(
            BackgroundJobInput(jobType = JobType.BATCH_ANALYZE, notBefore = 0L, maxAttempts = 1),
        )!!
        repo.claim(id, "worker-a")
        assertThat(repo.fail(id, "NETWORK_ERROR")).isTrue()
        assertThat(repo.get(id)?.status).isEqualTo(JobStatus.FAILED)
        assertThat(repo.get(id)?.lastErrorCode).isEqualTo("NETWORK_ERROR")
    }

    @Test
    fun pauseResumeAndCancel() = runBlocking {
        val id = repo.enqueue(
            BackgroundJobInput(jobType = JobType.BATCH_ANALYZE, notBefore = 0L),
        )!!
        assertThat(repo.pause(id, "user paused")).isTrue()
        assertThat(repo.get(id)?.status).isEqualTo(JobStatus.PAUSED)
        assertThat(resumeJob(id)).isTrue()
        assertThat(repo.get(id)?.status).isEqualTo(JobStatus.PENDING)
        assertThat(repo.cancel(id)).isTrue()
        assertThat(repo.get(id)?.status).isEqualTo(JobStatus.CANCELLED)
    }

    private suspend fun resumeJob(id: String): Boolean = repo.resume(id)

    @Test
    fun reclaimExpiredLeasesReturnsRunningJobs() = runBlocking {
        val id = repo.enqueue(
            BackgroundJobInput(jobType = JobType.BATCH_ANALYZE, notBefore = 0L),
        )!!
        repo.claim(id, "worker-a")
        // 用一个已过期的租约时钟回收。
        val reclaimer = BackgroundJobRepository(db.backgroundJobDao(), clock = { 1_000_000L })
        val reclaimed = reclaimer.reclaimExpiredLeases()
        assertThat(reclaimed).isEqualTo(1)
        assertThat(repo.get(id)?.status).isEqualTo(JobStatus.RETRY_WAIT)
    }

    @Test
    fun countsByStatusReportsAllStatuses() = runBlocking {
        repo.enqueue(BackgroundJobInput(jobType = JobType.BATCH_ANALYZE, notBefore = 0L))
        val id = repo.enqueue(
            BackgroundJobInput(jobType = JobType.MEMORY_MAINTENANCE, notBefore = 0L),
        )!!
        repo.claim(id, "worker-a")
        val counts = repo.countsByStatus()
        assertThat(counts[JobStatus.PENDING]).isEqualTo(1)
        assertThat(counts[JobStatus.RUNNING]).isEqualTo(1)
        assertThat(counts[JobStatus.SUCCEEDED]).isEqualTo(0)
    }
}
