package com.zhuli.assistant.background

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.zhuli.assistant.ZhuliApplication
import com.zhuli.assistant.capability.AiCapabilityProvider
import com.zhuli.assistant.capability.BackgroundCapabilityProvider
import com.zhuli.assistant.di.AppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * WorkManager 入口 worker（A6 / §10.2 / §10.3）。
 *
 * 只做三件事：拿容器 → bootstrap（阻塞 IO）→ 调用 [BackgroundRuntime.processDueJobs]。
 * 容器未就绪（异常进程/测试）时安全返回 success，不 crash；bootstrap 被阻断
 * （密钥/数据库/加密不可用）时也不无限重试——返回 success，等下一个周期或用户操作再试。
 *
 * 不在 Worker 里跑长循环：分块预算由 [BackgroundRuntime] 控制，
 * WorkManager 的实际执行时间可能远短于 1–2 小时，工作台要如实展示（§10.6）。
 */
class ZhuliBackgroundWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as? ZhuliApplication)?.container ?: return Result.success()
        val outcome = withContext(Dispatchers.IO) { container.bootstrap() }
        return when (outcome) {
            is AppContainer.BootOutcome.Ready -> {
                // B7：周期入队日报/周报（按天/周 dedupeKey 幂等），再由队列统一执行。
                BackgroundRuntime.ensureBriefScheduled(outcome.handle)
                // P6：周期入队主动扫描（15 分钟去重桶），由 PROACTIVE_SCAN handler 执行。
                BackgroundRuntime.ensureProactiveScanScheduled(outcome.handle)
                // P4：每天幂等入队记忆维护（清理非 ACTIVE/孤儿向量与当前空间之外的旧空间向量）。
                BackgroundRuntime.ensureMemoryMaintenanceScheduled(outcome.handle)
                // P9：每天幂等入队本地自动恢复点（设备密钥加密，仅保留最近 3 份）。
                BackgroundRuntime.ensureBackupScheduled(outcome.handle)
                BackgroundRuntime.processDueJobs(
                    handle = outcome.handle,
                    workerId = "wm-${runAttemptCount}",
                    eligibility = DefaultEligibilityProbe.probe(applicationContext, outcome.handle),
                )
                // P3：后台处理会改变来源的抽取状态；通知已存活的 ViewModel 重新投影信息箱。
                container.notifyDataChanged()
                Result.success()
            }
            is AppContainer.BootOutcome.Blocked -> {
                // 启动被阻断时拿不到诊断仓储（数据库可能不可用），不写诊断、不重试。
                Result.success()
            }
        }
    }
}

/**
 * 资格探测（Android 侧）：网络、用户后台开关、真实预算用量与来源云端授权。
 * 只负责收集事实；判定逻辑在纯函数 [BackgroundEligibilityProbe.fromFacts]。
 */
internal object DefaultEligibilityProbe {
    suspend fun probe(context: Context, handle: AppContainer.Bootstrapped): BackgroundEligibility {
        val networkAvailable = runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val active = cm?.getActiveNetwork() ?: return@runCatching false
            cm.getNetworkCapabilities(active)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }.getOrDefault(false)
        val backgroundEnabled = runCatching {
            handle.settings.read(BackgroundCapabilityProvider.ENABLED_ID)?.toBooleanStrictOrNull() ?: true
        }.getOrDefault(false)
        val dailyLimit = runCatching {
            handle.settings.read(AiCapabilityProvider.DAILY_LIMIT_ID)?.toLongOrNull() ?: 0L
        }.getOrDefault(0L)
        val monthlyLimit = runCatching {
            handle.settings.read(AiCapabilityProvider.MONTHLY_LIMIT_ID)?.toLongOrNull() ?: 0L
        }.getOrDefault(0L)
        val usage = handle.usage.summary()
        val hasCloudAllowedSource = runCatching {
            handle.dataSourceConfig.all().any { it.enabled && it.allowApiProcessing }
        }.getOrDefault(false)
        return BackgroundEligibilityProbe.fromFacts(
            networkAvailable = networkAvailable,
            backgroundEnabled = backgroundEnabled,
            dailyLimitMicros = dailyLimit,
            monthlyLimitMicros = monthlyLimit,
            spentTodayMicros = usage.todayCostMicros,
            spentThisMonthMicros = usage.monthCostMicros,
            hasCloudAllowedSource = hasCloudAllowedSource,
        )
    }
}
