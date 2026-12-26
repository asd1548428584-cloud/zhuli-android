package com.zhuli.assistant.background

import com.zhuli.assistant.core.ai.BudgetDecision
import com.zhuli.assistant.core.ai.BudgetLimits
import com.zhuli.assistant.core.ai.BudgetPolicy
import com.zhuli.assistant.core.data.repository.JobType
import com.zhuli.assistant.core.data.repository.SourceTypes

/**
 * 后台任务资格判定（A6 / §10.3 / §13.5“后台任务”设置）。
 *
 * 纯 JVM 逻辑，不依赖 Android：输入是已探测到的布尔事实，输出一个决策。
 * 调度层（WorkManager）不设网络/电量约束，资格判定在 Worker 内完成，
 * 这样“维护类任务离线可跑、AI 类任务断网挂起”可以由数据库驱动的 worker 自行判断。
 *
 * 明确不设充电/低电量硬规则（§10.4）：用户已确认电量策略不是当前核心需求。
 */
data class BackgroundEligibility(
    val networkAvailable: Boolean,
    val budgetPaused: Boolean,
    val permissionRevoked: Boolean,
    val userPaused: Boolean,
) {
    /** 决策优先级：用户暂停 > 预算暂停 > 权限撤销 > 网络；任一“暂停”都不消耗重试次数。 */
    fun decide(): EligibilityDecision = when {
        userPaused -> EligibilityDecision.PAUSED_USER
        budgetPaused -> EligibilityDecision.PAUSED_BUDGET
        permissionRevoked -> EligibilityDecision.PAUSED_PERMISSION
        !networkAvailable -> EligibilityDecision.WAIT_NETWORK
        else -> EligibilityDecision.ALLOW
    }

    /**
     * 按具体任务判定资格（P1-A / R-02、R-03）。
     *
     * - 用户关闭后台：所有任务暂停；
     * - 预算耗尽：只暂停需要云端 AI 的任务，本地维护/保留清理继续；
     * - 来源云端处理授权全部关闭：只暂停依赖来源云端处理的 BATCH_ANALYZE；
     * - 离线：只让需要网络的任务等待，本地任务照常执行。
     */
    fun decideFor(jobType: String, sourceType: String? = null): EligibilityDecision = when {
        userPaused -> EligibilityDecision.PAUSED_USER
        budgetPaused && JobNetworkRequirements.requiresNetwork(jobType) ->
            EligibilityDecision.PAUSED_BUDGET
        permissionRevoked &&
            JobNetworkRequirements.requiresSourceCloudPermission(jobType) &&
            !sourceType.equals(SourceTypes.CHAT, ignoreCase = true) ->
            EligibilityDecision.PAUSED_PERMISSION
        !networkAvailable && JobNetworkRequirements.requiresNetwork(jobType) ->
            EligibilityDecision.WAIT_NETWORK
        else -> EligibilityDecision.ALLOW
    }

    companion object {
        /** 全部事实未知/未接入时的最宽松取值（未接线前不因缺探测结果误暂停任务）。 */
        val ALLOW_ALL = BackgroundEligibility(
            networkAvailable = true,
            budgetPaused = false,
            permissionRevoked = false,
            userPaused = false,
        )
    }
}

/** 资格决策。PAUSED_* 表示任务被挂起（不消耗重试），WAIT_NETWORK 表示等网络恢复。 */
enum class EligibilityDecision {
    ALLOW,
    WAIT_NETWORK,
    PAUSED_BUDGET,
    PAUSED_PERMISSION,
    PAUSED_USER,
}

/** 各任务类型是否需要网络（§10.3：网络断开时不反复空转）。 */
object JobNetworkRequirements {
    private val NETWORK_JOB_TYPES = setOf(
        JobType.BATCH_ANALYZE,
        JobType.MEMORY_MAINTENANCE,
        JobType.EMBEDDING_REBUILD,
    )

    fun requiresNetwork(jobType: String): Boolean = jobType.uppercase() in NETWORK_JOB_TYPES

    /** 只有直接从来源抽取的批处理受“至少一个来源允许云端处理”的全局门控。 */
    fun requiresSourceCloudPermission(jobType: String): Boolean =
        jobType.equals(JobType.BATCH_ANALYZE, ignoreCase = true)
}

/**
 * 把 Worker 侧探测到的事实转成资格输入。纯函数，便于 JVM 测试；
 * Android 侧只负责读取网络、设置、预算与来源配置。
 */
object BackgroundEligibilityProbe {
    fun fromFacts(
        networkAvailable: Boolean,
        backgroundEnabled: Boolean,
        dailyLimitMicros: Long,
        monthlyLimitMicros: Long,
        spentTodayMicros: Long,
        spentThisMonthMicros: Long,
        hasCloudAllowedSource: Boolean,
    ): BackgroundEligibility {
        val budgetDecision = BudgetPolicy.evaluate(
            spentTodayMicros = spentTodayMicros,
            spentThisMonthMicros = spentThisMonthMicros,
            callsInTask = 0,
            limits = BudgetLimits(
                dailyLimitMicros = dailyLimitMicros,
                monthlyLimitMicros = monthlyLimitMicros,
                perTaskMaxCalls = 0,
            ),
        )
        return BackgroundEligibility(
            networkAvailable = networkAvailable,
            budgetPaused = budgetDecision != BudgetDecision.ALLOW,
            permissionRevoked = !hasCloudAllowedSource,
            userPaused = !backgroundEnabled,
        )
    }
}
