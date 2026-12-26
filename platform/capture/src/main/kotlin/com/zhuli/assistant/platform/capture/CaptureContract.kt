package com.zhuli.assistant.platform.capture

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 采集层公共契约（V1.4 §6 采集管线）。
 *
 * 设计约束：
 * - Adapter 只做快速确定性操作：开关检查、权限检查、结构解析、噪声过滤、硬红线早筛；
 * - 回调内不调用 AI、不阻塞、不崩溃；落库统一交给 [CaptureSink]（由 app 提供）；
 * - 未安装 sink / 来源未启用 / 包名不在白名单时必须安全 no-op。
 */

/** 已确认的数据源范围（V1.4 §6.1，不重新缩减）。 */
enum class CaptureSourceType {
    /** Android 通知监听（白名单 + 结构过滤）。 */
    NOTIFICATION,

    /** 短信（本地存储，不调用 AI）。 */
    SMS,

    /** 用户主动分享（ACTION_SEND 透传）。 */
    SHARE,

    /** 系统日历只读。 */
    CALENDAR,

    /** 最近一次已知位置快照。 */
    LOCATION,

    /** Health Connect（当前未接通，见 HealthConnect.kt）。 */
    HEALTH,

    /** 联系人（只读姓名+号码）。 */
    CONTACTS,

    /** 通话记录元数据（号码脱敏）。 */
    CALL_LOG,

    /** App 使用情况（需特殊权限授权）。 */
    APP_USAGE,

    /** 用户提醒/闹钟。 */
    REMINDER,

    /** 链接（仅本地提取，抓取须走 EgressGateway）。 */
    LINK,

    /** 快递取件码（本地解析）。 */
    COURIER,

    /** 账单金额（本地解析）。 */
    LEDGER,
}

/**
 * 一条采集结果。构造后由 sink 落库；[contentText] 已经过 [CapturedSourceSanitizer] 硬红线早筛。
 *
 * privacyLevel 使用 V1.4 §6.3 的 D0–D3 字符串（D2 为默认）。
 */
data class CapturedSource(
    val sourceType: CaptureSourceType,
    val sourceRef: String,
    val sourceKey: String?,
    val capturedAt: Long,
    val contentType: String,
    val contentText: String,
    val originPackage: String? = null,
    val title: String? = null,
    val metadata: Map<String, String> = emptyMap(),
    val privacyLevel: String = "D2",
)

/**
 * 采集结果落库出口。返回 false 表示未接受（去重、禁用、来源关闭等）。
 * 实现必须幂等/可重试，主去重由 sink 负责。
 */
fun interface CaptureSink {
    suspend fun submit(capture: CapturedSource): Boolean
}

/**
 * 保守的默认通知白名单（V1.4 §6.2：白名单默认保守，用户可见可编辑）。
 * 真正生效的白名单由 app 通过 [CaptureRuntime.install] 注入；这里只是未配置时的兜底。
 */
object DefaultPackageAllowlist {
    /** 即时通讯 + 系统短信等即时性来源；其他 App 必须由用户显式加入。 */
    val DEFAULT_PACKAGES: Set<String> = setOf(
        "com.tencent.mm",        // 微信
        "com.tencent.mobileqq",  // QQ
        "com.android.mms",       // 系统短信
        "org.telegram.messenger", // Telegram
        "com.whatsapp",          // WhatsApp
    )

    /** 永不允许的系统包（系统常驻/状态栏类通知）。 */
    val SYSTEM_PACKAGES: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.providers.settings",
    )

    fun isAllowed(packageName: String): Boolean =
        packageName !in SYSTEM_PACKAGES && packageName in DEFAULT_PACKAGES
}

/**
 * 采集运行时：由 app 在 Application 初始化时安装 sink、来源开关与包名白名单。
 * 未安装时所有适配器安全 no-op。
 */
object CaptureRuntime {
    @Volatile
    var sink: CaptureSink? = null

    @Volatile
    var isSourceEnabled: (CaptureSourceType) -> Boolean = { false }

    @Volatile
    var isPackageAllowed: (String) -> Boolean = { DefaultPackageAllowlist.isAllowed(it) }

    /** 开机重排回调（app 可选注册，用于重排提醒/待分析队列）。 */
    @Volatile
    var onBoot: (() -> Unit)? = null

    /**
     * 提醒到达回调（app 注册：成功展示通知后回写 FIRED）。
     * 参数：稳定字符串 reminderId（rem-<uuid> 或历史数字字符串）、是否成功展示。
     */
    @Volatile
    var onReminderDelivered: ((String, Boolean) -> Unit)? = null

    /**
     * 安装采集配置（app 在 Application.onCreate 调用）。
     * @param sink 落库出口；传 null 表示停用采集。
     * @param sourceEnabled 来源开关；默认全关。
     * @param packageAllowed 包名白名单判定；默认保守白名单。
     */
    fun install(
        sink: CaptureSink?,
        sourceEnabled: (CaptureSourceType) -> Boolean = { false },
        packageAllowed: (String) -> Boolean = { DefaultPackageAllowlist.isAllowed(it) },
        onBoot: (() -> Unit)? = null,
        onReminderDelivered: ((String, Boolean) -> Unit)? = null,
    ) {
        this.sink = sink
        this.isSourceEnabled = sourceEnabled
        this.isPackageAllowed = packageAllowed
        this.onBoot = onBoot
        this.onReminderDelivered = onReminderDelivered
    }

    /** 仅供单元测试重置全局状态。 */
    fun resetForTest() {
        sink = null
        isSourceEnabled = { false }
        isPackageAllowed = { DefaultPackageAllowlist.isAllowed(it) }
        onBoot = null
        onReminderDelivered = null
    }

    /** 采集回调统一提交入口：异步、不阻塞回调线程、任何异常都不外抛。 */
    fun submitAsync(capture: CapturedSource) {
        CaptureScope.io.launch {
            try {
                CaptureRuntime.sink?.submit(capture)
            } catch (_: Throwable) {
                // 采集失败不得影响系统回调或宿主进程。
            }
        }
    }
}

/** 共享 IO 作用域：回调线程 fire-and-forget，进程生命周期内存活。 */
internal object CaptureScope {
    val io: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}
