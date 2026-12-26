package com.zhuli.assistant.background

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * WorkManager 调度入口（A6 / §10.2 / §10.3）。
 *
 * 诚实边界：WorkManager 不保证准点执行，周期任务可能被系统延后；
 * 这里只保证“唯一 + 幂等 + 可重复调用”，真实节奏以数据库任务队列为准。
 *
 * 约束策略（保守）：
 * - 不设网络约束：维护/保留清理离线可跑；需要网络的任务由 worker 内按 jobType
 *   判定为 WAIT_NETWORK 且不领取，避免系统反复唤醒空转。
 * - 不设充电/电量约束（§10.4）：产品明确不要电量硬规则。
 *
 * 初始化：WorkManager 默认 auto-init（androidx.startup），无需改 Manifest。
 */
object BackgroundScheduler {
    const val PERIODIC_WORK_NAME: String = "zhuli.background.periodic"
    const val KICK_WORK_NAME: String = "zhuli.background.kick"
    const val WORK_TAG: String = "zhuli_background"

    /** 默认批量处理周期（分钟）。用户可调（§13.5 后台任务设置），当前先取常量。 */
    const val DEFAULT_PERIOD_MINUTES: Long = 60L

    /** 周期任务的弹性窗口（分钟）：系统可在该窗口内任意时刻执行。 */
    const val DEFAULT_FLEX_MINUTES: Long = 15L

    /**
     * 幂等地保证唯一周期任务存在（KEEP：已存在则保留，不重置进度/尝试次数）。
     * 可在 Application.onCreate 与开机恢复路径重复调用。
     */
    fun ensureScheduled(context: Context) {
        val request = PeriodicWorkRequestBuilder<ZhuliBackgroundWorker>(DEFAULT_PERIOD_MINUTES, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().build())
            .addTag(WORK_TAG)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /**
     * 立即触发一次处理（启动、新数据到达、用户“立即处理”）。
     * KEEP：不与正在运行的周期任务互相取消；一次只保留一个 kick。
     * 立即任务同样走分块预算，不会一口气跑完整个队列。
     */
    fun scheduleImmediate(context: Context) {
        val request = OneTimeWorkRequestBuilder<ZhuliBackgroundWorker>()
            .addTag("$WORK_TAG:kick")
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(KICK_WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }

    /** 取消全部已排队的后台工作（数据库记录保留；任务靠 lease/下一周期恢复）。 */
    fun cancelAll(context: Context) {
        WorkManager.getInstance(context).cancelAllWorkByTag(WORK_TAG)
    }

    /** 周期任务当前是否已排（供“后台状态”UI 展示；查询失败按“未知”保守处理为 false）。 */
    fun isPeriodicScheduled(context: Context): Boolean = runCatching {
        WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(PERIODIC_WORK_NAME)
            .get()
            .any { it.state.isFinished.not() }
    }.getOrDefault(false)
}
