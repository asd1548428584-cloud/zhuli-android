package com.zhuli.assistant.platform.capture

/**
 * Health Connect 数据源抽象（V1.4 §11.3）。
 *
 * **未接通说明：** 真实接入需要 health-connect connect-client 依赖（当前版本目录
 * `gradle/libs.versions.toml` 未包含该依赖）与后台读取权限声明。为避免引入不存在的
 * 外部库，本模块提供接口与不可用适配器（返回空并说明原因），由 lead 在依赖/编译阶段
 * 补充 connect-client 依赖与权限后再实现真实读取。
 */
interface HealthDataSource {

    /** 数据源是否可用（权限已授予且客户端可用）。 */
    val isAvailable: Boolean

    /** 当日步数；不可用返回 null。 */
    suspend fun readSteps(dayStartMillis: Long, dayEndMillis: Long): Long?

    /** 当日睡眠时长（分钟）；不可用返回 null。 */
    suspend fun readSleepMinutes(dayStartMillis: Long, dayEndMillis: Long): Long?
}

/** 不可用适配器：明确返回“未接通”，不假装读取成功。 */
class HealthConnectUnavailableAdapter : HealthDataSource {
    override val isAvailable: Boolean = false

    override suspend fun readSteps(dayStartMillis: Long, dayEndMillis: Long): Long? = null

    override suspend fun readSleepMinutes(dayStartMillis: Long, dayEndMillis: Long): Long? = null
}

/** 统一入口：未配置真实客户端前返回不可用适配器。 */
object HealthConnect {
    fun adapter(): HealthDataSource = HealthConnectUnavailableAdapter()
}
