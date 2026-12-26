package com.zhuli.assistant.core.model.connector

/**
 * 连接器渠道类型（A33）：清楚标识数据来自哪类渠道。
 *
 * 优先级（A34：官方接口优先）：API > SYSTEM_PROVIDER > SHARE > NOTIFICATION > GUI > INTERNAL。
 * 通知/分享仅作为无官方接口时的兜底渠道。
 */
enum class ConnectorChannel {
    API,
    SYSTEM_PROVIDER,
    SHARE,
    NOTIFICATION,
    GUI,
    INTERNAL,
}

/** 单个连接器描述（数据域 + 渠道 + 是否需要 OAuth + 当前是否可用 + 可用性级别）。 */
data class ConnectorDescriptor(
    val id: String,
    val displayName: String,
    val channel: ConnectorChannel,
    val dataDomain: String,
    val requiresOAuth: Boolean = false,
    val available: Boolean = true,
    val availability: Availability = Availability.SUPPORTED,
) {
    /** 由渠道推导的访问方式（方案 2.4 accessMode）。 */
    val accessMode: AccessMode
        get() = when (channel) {
            ConnectorChannel.API -> AccessMode.OAUTH_API
            ConnectorChannel.SYSTEM_PROVIDER -> AccessMode.SYSTEM_PROVIDER
            ConnectorChannel.SHARE -> AccessMode.SHARE_IMPORT
            ConnectorChannel.NOTIFICATION -> AccessMode.NOTIFICATION_FALLBACK
            ConnectorChannel.GUI -> AccessMode.GUI_FALLBACK
            ConnectorChannel.INTERNAL -> AccessMode.SYSTEM_PROVIDER
        }
}

/**
 * 连接器注册表骨架（A33/A34）。
 *
 * 仅描述“当前系统实际具备的渠道”，不做网络/OAuth 调用；后续接入官方 API/OAuth 时在此登记，
 * 并按 [preferredFor] 的渠道优先级选择“官方接口优先、通知兜底”。
 */
object ConnectorRegistry {

    val defaults: List<ConnectorDescriptor> = listOf(
        ConnectorDescriptor("memory", "本地记忆", ConnectorChannel.INTERNAL, "MEMORY"),
        ConnectorDescriptor("reminder", "提醒", ConnectorChannel.SYSTEM_PROVIDER, "REMINDER"),
        ConnectorDescriptor("calendar", "日历", ConnectorChannel.SYSTEM_PROVIDER, "CALENDAR"),
        ConnectorDescriptor("sms", "短信采集", ConnectorChannel.NOTIFICATION, "MESSAGE"),
        ConnectorDescriptor("notification", "通知采集", ConnectorChannel.NOTIFICATION, "NOTIFICATION"),
        ConnectorDescriptor("share", "分享输入", ConnectorChannel.SHARE, "SHARE"),
        ConnectorDescriptor("web_search", "网页搜索", ConnectorChannel.API, "WEB"),
        ConnectorDescriptor("page_read", "网页阅读", ConnectorChannel.API, "WEB"),
    )

    fun all(): List<ConnectorDescriptor> = defaults

    fun byChannel(channel: ConnectorChannel): List<ConnectorDescriptor> =
        defaults.filter { it.channel == channel }

    fun get(id: String): ConnectorDescriptor? = defaults.firstOrNull { it.id == id }

    /**
     * A34：为某数据域选择“最优先的可用渠道”。API/系统 Provider 优先，通知/分享兜底。
     * 同优先级按注册表顺序取先到者。
     */
    fun preferredFor(dataDomain: String): ConnectorDescriptor? =
        defaults.filter { it.dataDomain.equals(dataDomain, ignoreCase = true) && it.available }
            .minByOrNull { channelPriority(it.channel) }

    /** 渠道优先级（数值越小越优先）。 */
    fun channelPriority(channel: ConnectorChannel): Int = when (channel) {
        ConnectorChannel.API -> 0
        ConnectorChannel.SYSTEM_PROVIDER -> 1
        ConnectorChannel.SHARE -> 2
        ConnectorChannel.NOTIFICATION -> 3
        ConnectorChannel.GUI -> 4
        ConnectorChannel.INTERNAL -> 5
    }
}