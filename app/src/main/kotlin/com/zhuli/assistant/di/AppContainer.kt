package com.zhuli.assistant.di

import android.content.Context
import com.zhuli.assistant.capability.AiCapabilityProvider
import com.zhuli.assistant.capability.AppearanceCapabilityProvider
import com.zhuli.assistant.capability.BackgroundCapabilityProvider
import com.zhuli.assistant.capability.PersonaCapabilityProvider
import com.zhuli.assistant.capability.ProactiveCapabilityProvider
import com.zhuli.assistant.core.ai.ChatModelClient
import com.zhuli.assistant.core.ai.OpenAiCompatibleClient
import com.zhuli.assistant.core.data.db.ZhuliDatabase
import com.zhuli.assistant.core.data.db.ZhuliDatabaseFactory
import com.zhuli.assistant.core.data.keystore.DatabasePassphraseStore
import com.zhuli.assistant.core.data.keystore.KeystoreSecretStore
import com.zhuli.assistant.core.data.repository.DiagnosticRepository
import com.zhuli.assistant.core.data.repository.ConversationRepository
import com.zhuli.assistant.core.data.repository.ProviderRepository
import com.zhuli.assistant.core.data.repository.SettingsRepository
import com.zhuli.assistant.core.data.repository.UsageRepository
import com.zhuli.assistant.core.model.capability.CapabilityRecord
import com.zhuli.assistant.core.model.capability.CapabilityRegistry
import com.zhuli.assistant.core.model.secret.SecretStore
import com.zhuli.assistant.core.model.settings.SettingsRegistry
import com.zhuli.assistant.core.privacy.egress.EgressAuditSummary
import com.zhuli.assistant.core.privacy.egress.EgressGateway
import com.zhuli.assistant.core.data.repository.DataSourceConfigRepository
import com.zhuli.assistant.core.data.repository.NotificationSourceRepository
import com.zhuli.assistant.core.data.repository.OutboundAuditRepository
import com.zhuli.assistant.core.data.repository.SourceRepository
import com.zhuli.assistant.platform.capture.CaptureRuntime
import com.zhuli.assistant.platform.capture.CaptureSink
import com.zhuli.assistant.platform.capture.CaptureSourceType
import com.zhuli.assistant.platform.capture.CapturedSource
import com.zhuli.assistant.platform.capture.ReminderScheduler
import com.zhuli.assistant.core.data.repository.ReminderRepository
import com.zhuli.assistant.core.data.repository.ReminderStatus
import com.zhuli.assistant.platform.capture.DefaultPackageAllowlist
import com.zhuli.assistant.background.BackgroundRuntime
import com.zhuli.assistant.background.BackgroundScheduler
import com.zhuli.assistant.core.data.repository.BackgroundJobInput
import com.zhuli.assistant.core.data.repository.BackgroundJobRepository
import com.zhuli.assistant.core.data.repository.JobType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * 手工依赖容器（A0 不引入 DI 框架）。持有唯一的数据库、设置注册表与能力注册表；
 * 所有启动失败都映射为固定错误码，不把异常 message / 路径 / 秘密值带入 UI。
 */
class AppContainer(context: Context) {
    private val appContext: Context = context.applicationContext

    /** B7：应用私有目录（简报历史等加密文件落盘用）。 */
    fun filesDir(): java.io.File = appContext.filesDir

    /** A10：暴露应用 Context 供构建只读工具注册表（日历等工具需要 Context）。 */
    fun appContext(): Context = appContext

    val settingsRegistry: SettingsRegistry = SettingsRegistry()
    val capabilityRegistry: CapabilityRegistry = CapabilityRegistry()
    val secretStore: SecretStore = KeystoreSecretStore(appContext)
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingAudits = ConcurrentLinkedQueue<EgressAuditSummary>()
    @Volatile
    private var outboundAuditRepository: OutboundAuditRepository? = null
    @Volatile
    private var enabledCaptureTypes: Set<String> = emptySet()
    @Volatile
    private var allowedNotificationPackages: Set<String> = emptySet()

    private val captureSink = object : CaptureSink {
        override suspend fun submit(capture: CapturedSource): Boolean {
            val ready = (bootstrap() as? BootOutcome.Ready)?.handle ?: return false
            val id = ready.sources.submit(
                com.zhuli.assistant.core.data.repository.SourceInput(
                    sourceType = capture.sourceType.name,
                    sourceRef = capture.sourceRef,
                    sourceKey = capture.sourceKey ?: "${capture.sourceType.name}:${capture.sourceRef}",
                    capturedAt = capture.capturedAt,
                    contentType = capture.contentType,
                    contentText = capture.contentText,
                    originPackage = capture.originPackage,
                    title = capture.title,
                    privacyLevel = capture.privacyLevel,
                    retentionPolicy = "DEFAULT",
                    metadataJson = capture.metadata.entries
                        .joinToString(";") { "${it.key}=${it.value}" }
                        .take(4000)
                        .takeIf { it.isNotEmpty() },
                ),
            )
            if (id != null) {
                notifyDataChanged()
                // 只有在用户明确允许该来源云端处理时，才把来源交给后台抽取。
                // 抽取服务内部仍会再次校验，防止入队后用户关闭开关仍出网。
                val apiAllowed = try {
                    ready.dataSourceConfig.isApiAllowed(capture.sourceType.name)
                } catch (_: Exception) {
                    false
                }
                if (apiAllowed) {
                    appScope.launch {
                        try {
                            BackgroundJobRepository(ready.database.backgroundJobDao()).enqueue(
                                BackgroundJobInput(
                                    jobType = JobType.BATCH_ANALYZE,
                                    notBefore = System.currentTimeMillis(),
                                    dedupeKey = "extract:$id",
                                    payloadJson = id,
                                ),
                            )
                            BackgroundScheduler.scheduleImmediate(appContext)
                        } catch (_: Exception) {
                            // 入队失败不丢来源；用户可在记忆页手动抽取。
                        }
                    }
                }
            }
            return id != null
        }
    }

    /** 唯一模型客户端；所有出网经 EgressGateway，阻断/脱敏结果由 auditHandler 写无正文审计。 */
    val chatClient: ChatModelClient = OpenAiCompatibleClient(
        gateway = EgressGateway(),
        auditHandler = { summary -> recordAudit(summary) },
    )
    private val passphraseStore = DatabasePassphraseStore(appContext)
    private val capabilityHost = AppCapabilityHost(settingsRegistry)

    @Volatile
    private var bootOutcome: BootOutcome? = null

    private val _revision = MutableStateFlow(0L)
    /** 数据变更代号；设置/用量/会话写入后可通知 ViewModel 重新读取快照。 */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun notifyDataChanged() {
        _revision.update { it + 1 }
        refreshCapturePolicy()
    }

    /** 由 Application 在容器创建后调用一次；未安装时采集适配器安全 no-op。 */
    fun installCaptureRuntime() {
        CaptureRuntime.install(
            sink = captureSink,
            sourceEnabled = { type -> type.name in enabledCaptureTypes },
            packageAllowed = { pkg -> pkg in allowedNotificationPackages },
            onBoot = {
                appScope.launch { refreshCapturePolicyInternal() }
                BackgroundScheduler.scheduleImmediate(appContext)
                // B4：开机后重排未来 PENDING 提醒（AlarmManager 闹钟不跨重启保留）。
                appScope.launch { rearmPendingReminders() }
            },
            onReminderDelivered = { reminderId, shown ->
                // B4：提醒到达并成功展示后回写 FIRED；未展示则保持 PENDING 待人工/重试。
                // R-05：reminderId 为稳定字符串 ID（rem-<uuid> 或历史数字字符串）。
                if (shown) {
                    appScope.launch {
                        try {
                            val ready = (current() as? BootOutcome.Ready)?.handle ?: return@launch
                            ReminderRepository(ready.database.reminderDao()).markFired(reminderId)
                            notifyDataChanged()
                        } catch (_: Exception) {
                            // 回写失败不影响通知已展示。
                        }
                    }
                }
            },
        )
        // P9-C2：启动后在 IO 线程 bootstrap；就绪后若上次是备份恢复后的首次启动，强制重排提醒与后台队列。
        appScope.launch {
            val ready = (bootstrap() as? BootOutcome.Ready)?.handle ?: return@launch
            rearmAfterRestoreIfNeeded(ready)
        }
    }

    /**
     * P9-C2：进程启动（bootstrap 就绪）后检查「备份恢复待重排」标记；有标记时重排未来 PENDING 提醒、
     * 清标记并触发一次后台队列，避免恢复后的提醒/任务在重启后丢失闹钟或调度。
     * 只在标记存在时动作，正常启动零开销。
     */
    private suspend fun rearmAfterRestoreIfNeeded(handle: Bootstrapped) {
        try {
            val dao = handle.database.settingsDao()
            val pending = runCatching {
                dao.get(com.zhuli.assistant.backup.BackupService.RESTORE_PENDING_REARM_SETTING)?.value
            }.getOrNull() == "1"
            if (!pending) return
            val now = System.currentTimeMillis()
            val scheduler = ReminderScheduler(appContext)
            ReminderRepository(handle.database.reminderDao())
                .list(ReminderStatus.PENDING)
                .filter { it.triggerAt > now }
                .forEach { reminder -> scheduler.schedule(reminder.id, reminder.triggerAt, reminder.title) }
            runCatching { dao.delete(com.zhuli.assistant.backup.BackupService.RESTORE_PENDING_REARM_SETTING) }
            BackgroundScheduler.scheduleImmediate(appContext)
        } catch (_: Exception) {
            // 重排失败不影响启动；保留标记，下次启动再试。
        }
    }

    /**
     * B4：开机重排所有未来的 PENDING 提醒（AlarmManager 闹钟不跨重启保留）。
     * R-05：不再过滤 Long id——UUID 型（rem-<uuid>）与历史数字型统一按字符串 ID 重排。
     */
    private suspend fun rearmPendingReminders() {
        try {
            val ready = (current() as? BootOutcome.Ready)?.handle ?: return
            val repo = ReminderRepository(ready.database.reminderDao())
            val scheduler = ReminderScheduler(appContext)
            val now = System.currentTimeMillis()
            repo.list(ReminderStatus.PENDING)
                .filter { it.triggerAt > now }
                .forEach { reminder ->
                    scheduler.schedule(reminder.id, reminder.triggerAt, reminder.title)
                }
        } catch (_: Exception) {
            // 重排失败不影响开机流程。
        }
    }

    private fun refreshCapturePolicy() {
        val ready = (current() as? BootOutcome.Ready)?.handle ?: return
        appScope.launch {
            try {
                enabledCaptureTypes = ready.dataSourceConfig.all()
                    .filter { it.enabled }
                    .map { it.sourceType }
                    .toSet()
                val rules = ready.notificationSources.all()
                allowedNotificationPackages = if (rules.isEmpty()) {
                    // 默认保守白名单；用户一旦保存过规则，就以规则表为准（可全部关闭）。
                    DefaultPackageAllowlist.DEFAULT_PACKAGES
                } else {
                    rules.filter { it.enabled }.map { it.packageName }.toSet()
                }
            } catch (_: Exception) {
                // 保留上一次策略；采集层本身 fail-closed。
            }
        }
    }

    private suspend fun refreshCapturePolicyInternal() {
        val ready = (current() as? BootOutcome.Ready)?.handle ?: return
        try {
            enabledCaptureTypes = ready.dataSourceConfig.all().filter { it.enabled }.map { it.sourceType }.toSet()
            val rules = ready.notificationSources.all()
            allowedNotificationPackages = if (rules.isEmpty()) {
                DefaultPackageAllowlist.DEFAULT_PACKAGES
            } else {
                rules.filter { it.enabled }.map { it.packageName }.toSet()
            }
        } catch (_: Exception) {
            // 保持 fail-closed 默认值。
        }
    }

    init {
        capabilityRegistry.register(AppearanceCapabilityProvider())
        capabilityRegistry.register(AiCapabilityProvider())
        capabilityRegistry.register(BackgroundCapabilityProvider())
        capabilityRegistry.register(PersonaCapabilityProvider())
        capabilityRegistry.register(ProactiveCapabilityProvider())
    }

    sealed interface BootOutcome {
        class Ready(val handle: Bootstrapped) : BootOutcome
        data class Blocked(val code: String) : BootOutcome
    }

    class Bootstrapped(
        val database: ZhuliDatabase,
        val diagnostics: DiagnosticRepository,
        val settings: SettingsRepository,
        val schemaVersion: Int,
        val capabilities: List<CapabilityRecord>,
        val providers: ProviderRepository,
        val usage: UsageRepository,
        val conversations: ConversationRepository,
        val sources: SourceRepository,
        val dataSourceConfig: DataSourceConfigRepository,
        val notificationSources: NotificationSourceRepository,
        val outboundAudit: OutboundAuditRepository,
    )

    fun current(): BootOutcome? = bootOutcome

    /** 阻塞 IO，由调用方切到 Dispatchers.IO。同进程只真正执行一次。 */
    @Synchronized
    fun bootstrap(): BootOutcome {
        bootOutcome?.let { return it }
        val result = try {
            doBootstrap()
        } catch (_: Exception) {
            BootOutcome.Blocked(CODE_BOOTSTRAP_FAILED)
        }
        bootOutcome = result
        return result
    }

    private fun doBootstrap(): BootOutcome {
        val passphrase = when (val outcome = passphraseStore.loadOrCreate()) {
            is DatabasePassphraseStore.Outcome.Ready -> outcome.passphrase
            is DatabasePassphraseStore.Outcome.Blocked -> return BootOutcome.Blocked(outcome.code)
        }

        val database = try {
            ZhuliDatabaseFactory.create(appContext, passphrase)
        } catch (_: UnsatisfiedLinkError) {
            return BootOutcome.Blocked(CODE_SQLCIPHER_LIBRARY_UNAVAILABLE)
        } catch (_: Exception) {
            return BootOutcome.Blocked(CODE_DATABASE_OPEN_FAILED)
        }

        return try {
            // 强制打开（并执行迁移）后再做加密文件头校验，避免“以为加密了其实没加密”。
            val actualVersion = database.openHelper.writableDatabase.version
            if (ZhuliDatabaseFactory.looksLikePlaintextSqlite(appContext)) {
                runCatching { database.close() }
                return BootOutcome.Blocked(CODE_ENCRYPTION_NOT_ACTIVE)
            }
            val diagnostics = DiagnosticRepository(database.diagnosticsDao())
            val settings = SettingsRepository(database.settingsDao(), settingsRegistry)
            val providers = ProviderRepository(database.providerDao(), secretStore)
            val usage = UsageRepository(database.apiUsageDao())
            val conversations = ConversationRepository(database.conversationDao())
            val sources = SourceRepository(database.sourceDao())
            val dataSourceConfig = DataSourceConfigRepository(database.dataSourceConfigDao())
            val notificationSources = NotificationSourceRepository(database.notificationSourceRuleDao())
            val outboundAudit = OutboundAuditRepository(database.outboundAuditDao())
            outboundAuditRepository = outboundAudit
            appScope.launch {
                dataSourceConfig.ensureDefaults()
                while (true) {
                    val next = pendingAudits.poll() ?: break
                    outboundAudit.recordSummary(next)
                }
                refreshCapturePolicyInternal()
            }
            val capabilities = capabilityRegistry.startAll(capabilityHost)
            val ready = Bootstrapped(
                database = database,
                diagnostics = diagnostics,
                settings = settings,
                schemaVersion = actualVersion,
                capabilities = capabilities,
                providers = providers,
                usage = usage,
                conversations = conversations,
                sources = sources,
                dataSourceConfig = dataSourceConfig,
                notificationSources = notificationSources,
                outboundAudit = outboundAudit,
            )
            appScope.launch {
                runCatching { BackgroundRuntime.enqueueRetentionSweep(ready) }
                runCatching { BackgroundRuntime.ensureProactiveScanScheduled(ready) }
            }
            BootOutcome.Ready(ready)
        } catch (_: Exception) {
            runCatching { database.close() }
            BootOutcome.Blocked(CODE_DATABASE_OPEN_FAILED)
        }
    }

    companion object {
        const val CODE_SQLCIPHER_LIBRARY_UNAVAILABLE: String = "SQLCIPHER_LIBRARY_UNAVAILABLE"
        const val CODE_DATABASE_OPEN_FAILED: String = "DATABASE_OPEN_FAILED"
        const val CODE_ENCRYPTION_NOT_ACTIVE: String = "ENCRYPTION_NOT_ACTIVE"
        const val CODE_BOOTSTRAP_FAILED: String = "BOOTSTRAP_FAILED"
        private const val MAX_PENDING_AUDITS: Int = 256
    }

    private fun recordAudit(summary: EgressAuditSummary) {
        val repository = outboundAuditRepository
        if (repository == null) {
            pendingAudits.add(summary)
            while (pendingAudits.size > MAX_PENDING_AUDITS) pendingAudits.poll()
            return
        }
        appScope.launch { repository.recordSummary(summary) }
    }

}
