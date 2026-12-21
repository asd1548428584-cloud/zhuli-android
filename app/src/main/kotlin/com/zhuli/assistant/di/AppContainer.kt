package com.zhuli.assistant.di

import android.content.Context
import com.zhuli.assistant.capability.AppearanceCapabilityProvider
import com.zhuli.assistant.core.data.db.ZhuliDatabase
import com.zhuli.assistant.core.data.db.ZhuliDatabaseFactory
import com.zhuli.assistant.core.data.keystore.DatabasePassphraseStore
import com.zhuli.assistant.core.data.keystore.KeystoreSecretStore
import com.zhuli.assistant.core.data.repository.DiagnosticRepository
import com.zhuli.assistant.core.data.repository.SettingsRepository
import com.zhuli.assistant.core.model.capability.CapabilityRecord
import com.zhuli.assistant.core.model.capability.CapabilityRegistry
import com.zhuli.assistant.core.model.secret.SecretStore
import com.zhuli.assistant.core.model.settings.SettingsRegistry

/**
 * 手工依赖容器（A0 不引入 DI 框架）。持有唯一的数据库、设置注册表与能力注册表；
 * 所有启动失败都映射为固定错误码，不把异常 message / 路径 / 秘密值带入 UI。
 */
class AppContainer(context: Context) {
    private val appContext: Context = context.applicationContext

    val settingsRegistry: SettingsRegistry = SettingsRegistry()
    val capabilityRegistry: CapabilityRegistry = CapabilityRegistry()
    val secretStore: SecretStore = KeystoreSecretStore(appContext)
    private val passphraseStore = DatabasePassphraseStore(appContext)
    private val capabilityHost = AppCapabilityHost(settingsRegistry)

    @Volatile
    private var bootOutcome: BootOutcome? = null

    init {
        capabilityRegistry.register(AppearanceCapabilityProvider())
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
            val capabilities = capabilityRegistry.startAll(capabilityHost)
            BootOutcome.Ready(
                Bootstrapped(
                    database = database,
                    diagnostics = diagnostics,
                    settings = settings,
                    schemaVersion = actualVersion,
                    capabilities = capabilities,
                ),
            )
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
    }
}
