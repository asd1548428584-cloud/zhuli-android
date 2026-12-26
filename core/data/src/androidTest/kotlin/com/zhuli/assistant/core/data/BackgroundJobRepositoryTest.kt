package com.zhuli.assistant.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.db.ZhuliDatabase
import com.zhuli.assistant.core.data.repository.BackgroundJobInput
import com.zhuli.assistant.core.data.repository.BackgroundJobRepository
import com.zhuli.assistant.core.data.repository.JobLease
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
        val lease = repo.claim(id, "worker-a")
        assertThat(lease).isNotNull()
        assertThat(lease!!.jobId).isEqualTo(id)
        assertThat(lease.owner).isEqualTo("worker-a")
        // attempt 是 claim 后递增完成的值。
        assertThat(lease.attempt).isEqualTo(1)
        assertThat(repo.get(id)?.status).isEqualTo(JobStatus.RUNNING)
        assertThat(repo.claim(id, "worker-b")).isNull()
    }

    @Test
    fun heartbeatUpdatesProgressAndExtendsLease() = runBlocking {
        val id = repo.enqueue(
            BackgroundJobInput(jobType = JobType.BATCH_ANALYZE, notBefore = 0L, progressTotal = 10),
        )!!
        val lease = repo.claim(id, "worker-a")!!
        val claimed = repo.get(id)!!
        assertThat(claimed.leaseExpiresAt).isEqualTo(1_000L + 60_000L)
        assertThat(repo.heartbeat(lease, 3, 10, "cursor-3")).isTrue()
        val job = repo.get(id)!!
        assertThat(job.progressCurrent).isEqualTo(3)
        assertThat(job.nextCursor).isEqualTo("cursor-3")
        // 心跳把租期延长到 now+ttl（now=1000，ttl=60000）。
        assertThat(job.leaseExpiresAt).isEqualTo(61_000L)
        assertThat(job.leaseOwner).isEqualTo("worker-a")
    }

    @Test
    fun completeMarksSucceededWithLease() = runBlocking {
        val id = repo.enqueue(
            BackgroundJobInput(jobType = JobType.BATCH_ANALYZE, notBefore = 0L),
        )!!
        val lease = repo.claim(id, "worker-a")!!
        assertThat(repo.complete(lease)).isTrue()
        val job = repo.get(id)!!
        assertThat(job.status).isEqualTo(JobStatus.SUCCEEDED)
        assertThat(job.leaseOwner).isNull()
        assertThat(job.leaseExpiresAt).isNull()
        // 终态后旧租约写回必须失败。
        assertThat(repo.complete(lease)).isFalse()
    }

    @Test
    fun failOnlyAfterMaxAttempts() = runBlocking {
        val id = repo.enqueue(
            BackgroundJobInput(jobType = JobType.BATCH_ANALYZE, notBefore = 0L, maxAttempts = 1),
        )!!
        val lease = repo.claim(id, "worker-a")!!
        assertThat(repo.fail(lease, "NETWORK_ERROR")).isTrue()
        val job = repo.get(id)!!
        assertThat(job.status).isEqualTo(JobStatus.FAILED)
        assertThat(job.lastErrorCode).isEqualTo("NETWORK_ERROR")
        assertThat(job.finishedAt).isNotNull()
    }

    @Test
    fun pauseResumeAndCancel() = runBlocking {
        val id = repo.enqueue(
            BackgroundJobInput(jobType = JobType.BATCH_ANALYZE, notBefore = 0L),
        )!!
        assertThat(repo.pause(id, "user paused")).isTrue()
        assertThat(repo.get(id)?.status).isEqualTo(JobStatus.PAUSED)
        assertThat(repo.resume(id)).isTrue()
        assertThat(repo.get(id)?.status).isEqualTo(JobStatus.PENDING)
        assertThat(repo.cancel(id)).isTrue()
        assertThat(repo.get(id)?.status).isEqualTo(JobStatus.CANCELLED)
    }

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
        val job = repo.get(id)!!
        assertThat(job.status).isEqualTo(JobStatus.RETRY_WAIT)
        assertThat(job.leaseOwner).isNull()
        assertThat(job.leaseExpiresAt).isNull()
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