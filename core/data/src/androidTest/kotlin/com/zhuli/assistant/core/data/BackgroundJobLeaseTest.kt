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

/**
 * R-01 后台任务租约续期与 fencing 数据层测试。
 *
 * 覆盖：claim 原子唯一（仅一个 Worker 拿到租约）；heartbeat 同时写进度/游标并延长租期；
 * 旧租约在过期回收并被新 Worker 领取后，heartbeat/complete/retryWait/fail 全部失败，
 * 新租约可正常完成；伪造 owner/attempt 的写回被拒绝；最大尝试次数 fail 语义；
 * 管理员式 pause/cancel 按 id 语义保留。
 */
@RunWith(AndroidJUnit4::class)
class BackgroundJobLeaseTest {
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

    private suspend fun enqueueJob(maxAttempts: Int = 5): String =
        repo.enqueue(
            BackgroundJobInput(jobType = JobType.BATCH_ANALYZE, notBefore = 0L, maxAttempts = maxAttempts),
        )!!

    @Test
    fun claimIsAtomicUniqueAcrossWorkers() = runBlocking {
        val id = enqueueJob()
        // 两个并发 Worker 竞争同一任务：条件 UPDATE 保证只有一个成功。
        val leaseA = repo.claim(id, "worker-a")
        val leaseB = repo.claim(id, "worker-b")
        assertThat(leaseA).isNotNull()
        assertThat(leaseB).isNull()

        val job = repo.get(id)!!
        assertThat(job.status).isEqualTo(JobStatus.RUNNING)
        assertThat(job.leaseOwner).isEqualTo("worker-a")
        assertThat(job.attemptCount).isEqualTo(1)
        // attempt 是 claim 后递增完成的值。
        assertThat(leaseA!!.attempt).isEqualTo(1)

        // 租约未过期时，即便换 owner 再领也失败。
        assertThat(repo.claim(id, "worker-a")).isNull()
    }

    @Test
    fun heartbeatWritesProgressAndExtendsLeaseExpiry() = runBlocking {
        var now = 1_000L
        val timed = BackgroundJobRepository(db.backgroundJobDao(), clock = { now })
        val id = timed.enqueue(
            BackgroundJobInput(jobType = JobType.BATCH_ANALYZE, notBefore = 0L),
        )!!
        val lease = timed.claim(id, "worker-a", leaseTtlMillis = 30_000L)!!
        assertThat(timed.get(id)!!.leaseExpiresAt).isEqualTo(31_000L)

        // 时间推进到 20s 后心跳：租期必须从 31s 延长到 50s，而不只是写进度。
        now = 20_000L
        assertThat(timed.heartbeat(lease, current = 7, total = 9, cursor = "cursor-7", leaseTtlMillis = 30_000L)).isTrue()
        val job = timed.get(id)!!
        assertThat(job.progressCurrent).isEqualTo(7)
        assertThat(job.progressTotal).isEqualTo(9)
        assertThat(job.nextCursor).isEqualTo("cursor-7")
        assertThat(job.leaseExpiresAt).isEqualTo(50_000L)
        assertThat(job.status).isEqualTo(JobStatus.RUNNING)
    }

    @Test
    fun heartbeatRejectsForgedOwnerOrAttempt() = runBlocking {
        val id = enqueueJob()
        val lease = repo.claim(id, "worker-a")!!
        val before = repo.get(id)!!

        // 伪造 owner：写回必须失败，进度/租期不动。
        assertThat(repo.heartbeat(lease.copy(owner = "worker-b"), 3, 10)).isFalse()
        // 伪造 attempt（旧代 token）：写回必须失败。
        assertThat(repo.heartbeat(lease.copy(attempt = lease.attempt + 1), 3, 10)).isFalse()
        // 其他任务的合法 lease 只能写它自己的任务，不能污染当前任务。
        val otherId = enqueueJob()
        val otherLease = repo.claim(otherId, "worker-a")!!
        assertThat(repo.heartbeat(otherLease, 3, 10)).isTrue()
        assertThat(repo.get(otherId)!!.progressCurrent).isEqualTo(3)

        val after = repo.get(id)!!
        assertThat(after.progressCurrent).isEqualTo(before.progressCurrent)
        assertThat(after.nextCursor).isNull()
        assertThat(after.leaseExpiresAt).isEqualTo(before.leaseExpiresAt)

        // 本代真实 lease 仍然有效。
        assertThat(repo.heartbeat(lease, 3, 10, "cursor-3")).isTrue()
        assertThat(repo.get(id)!!.nextCursor).isEqualTo("cursor-3")
    }

    @Test
    fun staleLeaseFailsAfterReclaimAndNewWorkerClaims() = runBlocking {
        val id = enqueueJob()
        val ttl = 60_000L
        val staleLease = repo.claim(id, "worker-a", ttl)!!
        assertThat(staleLease.attempt).isEqualTo(1)

        // 模拟崩溃：租约过期被回收（清空租约并置 RETRY_WAIT）。
        val reclaimer = BackgroundJobRepository(db.backgroundJobDao(), clock = { 200_000L })
        assertThat(reclaimer.reclaimExpiredLeases()).isEqualTo(1)
        val reclaimed = repo.get(id)!!
        assertThat(reclaimed.status).isEqualTo(JobStatus.RETRY_WAIT)
        assertThat(reclaimed.leaseOwner).isNull()
        assertThat(reclaimed.leaseExpiresAt).isNull()

        // 新 Worker 领取：attemptCount 递增为 2，成为新的 fencing token。
        val freshLease = repo.claim(id, "worker-b", ttl)!!
        assertThat(freshLease.attempt).isEqualTo(2)
        assertThat(freshLease.owner).isEqualTo("worker-b")

        // 旧 Worker 迟到写回：heartbeat/complete/retryWait/fail 全部失败。
        assertThat(repo.heartbeat(staleLease, 5, 10)).isFalse()
        assertThat(repo.complete(staleLease)).isFalse()
        assertThat(repo.retryWait(staleLease, "LATE_WRITE")).isFalse()
        assertThat(repo.fail(staleLease, "LATE_WRITE")).isFalse()

        // 任务仍归新 Worker 所有，进度没被旧 Worker 污染。
        val stillRunning = repo.get(id)!!
        assertThat(stillRunning.status).isEqualTo(JobStatus.RUNNING)
        assertThat(stillRunning.leaseOwner).isEqualTo("worker-b")
        assertThat(stillRunning.attemptCount).isEqualTo(2)
        assertThat(stillRunning.progressCurrent).isEqualTo(0)
        assertThat(stillRunning.lastErrorCode).isNull()

        // 新 Worker 的写回全部生效并可完成。
        assertThat(repo.heartbeat(freshLease, 5, 10, "cursor-5")).isTrue()
        assertThat(repo.complete(freshLease)).isTrue()
        val finished = repo.get(id)!!
        assertThat(finished.status).isEqualTo(JobStatus.SUCCEEDED)
        assertThat(finished.progressCurrent).isEqualTo(5)
        assertThat(finished.nextCursor).isEqualTo("cursor-5")
    }

    @Test
    fun staleLeaseCannotPauseButNewLeaseCan() = runBlocking {
        val id = enqueueJob()
        val ttl = 60_000L
        val staleLease = repo.claim(id, "worker-a", ttl)!!
        // 回收过期租约并被新 Worker 领取。
        val reclaimer = BackgroundJobRepository(db.backgroundJobDao(), clock = { 200_000L })
        assertThat(reclaimer.reclaimExpiredLeases()).isEqualTo(1)
        val freshLease = repo.claim(id, "worker-b", ttl)!!

        // 旧 Worker 迟到 pause：必须失败，任务仍 RUNNING 且租约归新 Worker。
        assertThat(repo.pause(staleLease, "late pause")).isFalse()
        val stillRunning = repo.get(id)!!
        assertThat(stillRunning.status).isEqualTo(JobStatus.RUNNING)
        assertThat(stillRunning.leaseOwner).isEqualTo("worker-b")
        assertThat(stillRunning.pausedReason).isNull()

        // 新 Worker 的 pause（handler 未注册等场景）生效并清空租约。
        assertThat(repo.pause(freshLease, "HANDLER_NOT_REGISTERED")).isTrue()
        val paused = repo.get(id)!!
        assertThat(paused.status).isEqualTo(JobStatus.PAUSED)
        assertThat(paused.pausedReason).isEqualTo("HANDLER_NOT_REGISTERED")
        assertThat(paused.leaseOwner).isNull()
        assertThat(paused.leaseExpiresAt).isNull()
        // PAUSED 后任何租约内写回失败。
        assertThat(repo.complete(freshLease)).isFalse()
        assertThat(repo.heartbeat(freshLease, 1, 1)).isFalse()
    }

    @Test
    fun writesFailOnceJobReachesTerminalState() = runBlocking {
        val id = enqueueJob()
        val lease = repo.claim(id, "worker-a")!!
        assertThat(repo.complete(lease)).isTrue()
        // 终态后（SUCCEEDED）任何租约内写回都失败，包括本代 lease。
        assertThat(repo.heartbeat(lease, 1, 1)).isFalse()
        assertThat(repo.complete(lease)).isFalse()
        assertThat(repo.retryWait(lease, "TOO_LATE")).isFalse()
        assertThat(repo.fail(lease, "TOO_LATE")).isFalse()
        assertThat(repo.get(id)!!.status).isEqualTo(JobStatus.SUCCEEDED)
    }

    @Test
    fun failOnlyWhenAttemptsExhausted() = runBlocking {
        // maxAttempts = 2：第一次失败不置 FAILED，降级为 retryWait。
        val id = enqueueJob(maxAttempts = 2)
        val firstLease = repo.claim(id, "worker-a")!!
        assertThat(firstLease.attempt).isEqualTo(1)
        assertThat(repo.fail(firstLease, "NETWORK_ERROR")).isFalse()
        assertThat(repo.retryWait(firstLease, "NETWORK_ERROR")).isTrue()
        var job = repo.get(id)!!
        assertThat(job.status).isEqualTo(JobStatus.RETRY_WAIT)
        assertThat(job.attemptCount).isEqualTo(1)
        assertThat(job.lastErrorCode).isEqualTo("NETWORK_ERROR")
        assertThat(job.leaseOwner).isNull()

        // 第二次领取消耗尝试次数；达到上限后 fail 真正置 FAILED。
        val secondLease = repo.claim(id, "worker-b")!!
        assertThat(secondLease.attempt).isEqualTo(2)
        assertThat(repo.fail(secondLease, "NETWORK_ERROR")).isTrue()
        job = repo.get(id)!!
        assertThat(job.status).isEqualTo(JobStatus.FAILED)
        assertThat(job.finishedAt).isNotNull()
        // FAILED 后旧代 lease 写回失败。
        assertThat(repo.fail(firstLease, "LATE")).isFalse()
        assertThat(repo.retryWait(firstLease, "LATE")).isFalse()
    }

    @Test
    fun adminPauseAndCancelStillWorkById() = runBlocking {
        val id = enqueueJob()
        val lease = repo.claim(id, "worker-a")!!
        // 管理员按 id 暂停/恢复不需要租约。
        assertThat(repo.pause(id, "user paused")).isTrue()
        assertThat(repo.get(id)?.status).isEqualTo(JobStatus.PAUSED)
        assertThat(repo.resume(id)).isTrue()
        assertThat(repo.get(id)?.status).isEqualTo(JobStatus.PENDING)

        repo.claim(id, "worker-a")
        assertThat(repo.cancel(id)).isTrue()
        assertThat(repo.get(id)?.status).isEqualTo(JobStatus.CANCELLED)
        // 取消后租约内写回失败。
        assertThat(repo.complete(lease)).isFalse()
        assertThat(repo.heartbeat(lease, 1, 1)).isFalse()
    }
}
