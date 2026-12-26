package com.zhuli.assistant.core.model.connector

/** 访问方式（方案 2.4 accessMode）。 */
enum class AccessMode {
    SYSTEM_PROVIDER,
    OAUTH_API,
    SDK,
    WEBHOOK,
    SHARE_IMPORT,
    NOTIFICATION_FALLBACK,
    GUI_FALLBACK,
}

/** 可用性（方案 2.4 availability）：不会把“文档存在”当成“已连接”。 */
enum class Availability {
    SUPPORTED,
    LIMITED,
    PARTNER_ONLY,
    NOT_AVAILABLE,
    UNVERIFIED,
}

/** 连接器授权状态。 */
enum class ConnectorAuthState {
    NOT_REQUIRED,
    NEEDS_AUTH,
    AUTHORIZED,
    EXPIRED,
    REVOKED,
    ERROR,
}

/**
 * 连接器运行状态（方案 2.4/3.2）：综合可用性与授权状态决定是否可同步。
 * UI 应展示 availability / authState / 最近同步 / 最近错误原因。
 */
data class ConnectorState(
    val connectorId: String,
    val availability: Availability,
    val authState: ConnectorAuthState,
    val lastSyncAtMillis: Long? = null,
    val lastErrorCode: String? = null,
) {
    /** 仅当可用（SUPPORTED/LIMITED）且授权就绪时才可同步。 */
    val canSync: Boolean
        get() = (availability == Availability.SUPPORTED || availability == Availability.LIMITED) &&
            (authState == ConnectorAuthState.AUTHORIZED || authState == ConnectorAuthState.NOT_REQUIRED)

    /** 给用户看的一句话状态（不夸大）。 */
    fun displayStatus(): String = when {
        availability == Availability.NOT_AVAILABLE -> "当前不可用"
        availability == Availability.PARTNER_ONLY -> "仅限合作方申请，个人不可用"
        availability == Availability.UNVERIFIED -> "待验证可用性"
        authState == ConnectorAuthState.NEEDS_AUTH -> "需要授权"
        authState == ConnectorAuthState.EXPIRED -> "授权已过期"
        authState == ConnectorAuthState.REVOKED -> "已断开授权"
        authState == ConnectorAuthState.ERROR -> "同步出错：${lastErrorCode ?: "UNKNOWN"}"
        canSync -> "已就绪"
        else -> "未就绪"
    }
}

/** 增量同步游标（分页/事件续传用）。 */
data class ConnectorSyncCursor(
    val connectorId: String,
    val cursor: String?,
    val updatedAtMillis: Long,
)

/**
 * 连接器“可接入性评估卡”（方案 2.4/3.2）：写代码前先记录官方文档、个人账号资格、
 * 审核/资质、scope、增量/速率、本地/云端处理限制。
 */
data class ConnectorAssessment(
    val connectorId: String,
    val displayName: String,
    val accessMode: AccessMode,
    val availability: Availability,
    val individualAccountAllowed: Boolean,
    val requiresAppReview: Boolean,
    val scopes: List<String>,
    val incrementalSupported: Boolean,
    val officialDocNote: String,
)

/** 首批连接器评估目录（如实标注，不伪装可用）。 */
object ConnectorCatalog {

    val assessments: List<ConnectorAssessment> = listOf(
        ConnectorAssessment(
            connectorId = "gmail",
            displayName = "Gmail 邮件",
            accessMode = AccessMode.OAUTH_API,
            availability = Availability.LIMITED,
            individualAccountAllowed = true,
            requiresAppReview = true,
            scopes = listOf("gmail.readonly"),
            incrementalSupported = true,
            officialDocNote = "Gmail API + OAuth；gmail.readonly 属 Restricted scope，需 OAuth 验证/安全评估；最小 scope。",
        ),
        ConnectorAssessment(
            connectorId = "msgraph",
            displayName = "Outlook / Microsoft 365",
            accessMode = AccessMode.OAUTH_API,
            availability = Availability.LIMITED,
            individualAccountAllowed = true,
            requiresAppReview = true,
            scopes = listOf("Mail.Read", "Calendars.Read"),
            incrementalSupported = true,
            officialDocNote = "Microsoft Graph delegated permissions；组织管理员可能限制 consent，需按账号实测。",
        ),
        ConnectorAssessment(
            connectorId = "health_connect",
            displayName = "Health Connect",
            accessMode = AccessMode.SYSTEM_PROVIDER,
            availability = Availability.LIMITED,
            individualAccountAllowed = true,
            requiresAppReview = false,
            scopes = emptyList(),
            incrementalSupported = true,
            officialDocNote = "Android 9+ 需 Google Play services；14+ 系统集成；仅能读实际写入其中的数据，无数据须如实显示。",
        ),
        ConnectorAssessment(
            connectorId = "parcel_agg",
            displayName = "快递查询（聚合/承运商 API）",
            accessMode = AccessMode.OAUTH_API,
            availability = Availability.PARTNER_ONLY,
            individualAccountAllowed = false,
            requiresAppReview = true,
            scopes = emptyList(),
            incrementalSupported = true,
            officialDocNote = "顺丰/快递100(百递云)等多为商家/合作方接口；个人项目需先验证申请资格，未获资质用短信/邮件/分享/通知补足。",
        ),
        ConnectorAssessment(
            connectorId = "feishu",
            displayName = "飞书",
            accessMode = AccessMode.OAUTH_API,
            availability = Availability.PARTNER_ONLY,
            individualAccountAllowed = false,
            requiresAppReview = true,
            scopes = emptyList(),
            incrementalSupported = true,
            officialDocNote = "开放平台机器人/应用权限受组织与 scope 限制；机器人可见范围不等于个人全部会话。",
        ),
        ConnectorAssessment(
            connectorId = "wechat_personal",
            displayName = "微信个人聊天",
            accessMode = AccessMode.NOTIFICATION_FALLBACK,
            availability = Availability.NOT_AVAILABLE,
            individualAccountAllowed = false,
            requiresAppReview = false,
            scopes = emptyList(),
            incrementalSupported = false,
            officialDocNote = "无允许第三方个人助手读取完整私人聊天的公开 API；仅用户主动分享/通知兜底，不逆向私有协议。",
        ),
    )

    fun get(connectorId: String): ConnectorAssessment? =
        assessments.firstOrNull { it.connectorId == connectorId }

    fun byAvailability(availability: Availability): List<ConnectorAssessment> =
        assessments.filter { it.availability == availability }
}