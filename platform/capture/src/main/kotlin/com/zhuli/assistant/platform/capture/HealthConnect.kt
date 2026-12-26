package com.zhuli.assistant.platform.capture

import android.content.Context

/**
 * Health Connect 数据源抽象（V1.4 §11.3）。
 *
 * **当前状态：** 已完成“能力探测”（诚实区分 可用 / 需安装 / 不支持），
 * 但**数据读取尚未接入**（需 connect-client 依赖 + 用户逐数据类型授权 + 后台读取权限）。
 * 未接通时 `adapter()` 返回不可用适配器，绝不伪造数据。
 */
interface HealthDataSource {

    /** 数据源是否可用（客户端存在且已授权）。 */
    val isAvailable: Boolean

    /** 当日步数；不可用/无数据返回 null。 */
    suspend fun readSteps(dayStartMillis: Long, dayEndMillis: Long): Long?

    /** 当日睡眠时长（分钟）；不可用/无数据返回 null。 */
    suspend fun readSleepMinutes(dayStartMillis: Long, dayEndMillis: Long): Long?
}

/** 不可用适配器：明确返回“未接通”，不假装读取成功。 */
class HealthConnectUnavailableAdapter : HealthDataSource {
    override val isAvailable: Boolean = false
    override suspend fun readSteps(dayStartMillis: Long, dayEndMillis: Long): Long? = null
    override suspend fun readSleepMinutes(dayStartMillis: Long, dayEndMillis: Long): Long? = null
}

/** Health Connect 能力可用性（仅“能不能用”这一层，不代表已读数据）。 */
enum class HealthConnectAvailability { AVAILABLE, NEEDS_INSTALL, UNSUPPORTED }

/**
 * 能力探测（A37 基础）：判断设备是否具备 Health Connect 能力，不读任何健康数据。
 * - Android 14(API 34)+：系统集成 → AVAILABLE；
 * - Android 9(API 28)~13：需安装 Health Connect（Play 应用）→ 有包 AVAILABLE，否则 NEEDS_INSTALL；
 * - <28：UNSUPPORTED。
 * 注意：AVAILABLE 仅表示“能接入”，真实数据仍需用户授权；未授权/无数据一律如实显示。
 */
object HealthConnectCapabilityProbe {

    const val HEALTH_CONNECT_PACKAGE = "com.google.android.apps.healthdata"

    fun probe(sdkInt: Int, hasHealthConnectPackage: Boolean): HealthConnectAvailability = when {
        sdkInt >= 34 -> HealthConnectAvailability.AVAILABLE
        sdkInt >= 28 && hasHealthConnectPackage -> HealthConnectAvailability.AVAILABLE
        sdkInt >= 28 -> HealthConnectAvailability.NEEDS_INSTALL
        else -> HealthConnectAvailability.UNSUPPORTED
    }

    fun probeFromContext(context: Context): HealthConnectAvailability {
        val hasPackage = try {
            context.packageManager.getPackageInfo(HEALTH_CONNECT_PACKAGE, 0)
            true
        } catch (_: Exception) {
            false
        }
        return probe(android.os.Build.VERSION.SDK_INT, hasPackage)
    }

    fun statusText(availability: HealthConnectAvailability): String = when (availability) {
        HealthConnectAvailability.AVAILABLE -> "Health Connect 可用（授权后读取，未授权不读取）"
        HealthConnectAvailability.NEEDS_INSTALL -> "需要安装 Health Connect 应用"
        HealthConnectAvailability.UNSUPPORTED -> "当前系统不支持 Health Connect"
    }
}

/** 统一入口。 */
object HealthConnect {
    fun adapter(): HealthDataSource = HealthConnectUnavailableAdapter()

    fun availability(context: Context): HealthConnectAvailability =
        HealthConnectCapabilityProbe.probeFromContext(context)
}
