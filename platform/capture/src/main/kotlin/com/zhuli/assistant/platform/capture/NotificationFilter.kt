package com.zhuli.assistant.platform.capture

/**
 * 通知噪声过滤（纯函数，V1.4 §6.2 / 旧工程已验证的过滤规则移植）。
 *
 * 过滤掉：常驻/前台服务、组摘要、媒体播放、通话、进度条/下载、系统常驻、低电量等噪声；
 * 未知包名一律由白名单（[CaptureRuntime.isPackageAllowed]）在调用方判定。
 */
object NotificationFilter {

    /**
     * 已知噪声类别（Notification.category 字符串）。
     * 含系统错误、通话、进度、服务、交通、媒体相关常驻通知。
     */
    private val NOISE_CATEGORIES: Set<String> = setOf(
        "call",            // 来电
        "voicemail",       // 语音邮件
        "progress",        // 进度条/下载
        "service",         // 前台服务常驻
        "systemError",     // 系统错误
        "battery",         // 电量/充电系统通知
    )

    /**
     * 判断是否为噪声。结构性噪声（ongoing/组摘要/进度/媒体/噪声类别）直接丢弃；
     * 内容全空也视为噪声（由调用方再合成一次确认，这里按结构字段判定）。
     */
    fun isNoise(payload: NotificationPayload): Boolean {
        if (payload.ongoing) return true
        if (payload.groupSummary) return true
        if (payload.isMedia) return true
        if (payload.progress > 0 || payload.progressMax > 0) return true
        if (payload.category != null && payload.category in NOISE_CATEGORIES) return true
        if (isContentEmpty(payload)) return true
        return false
    }

    /** 标题/正文/消息全部为空：无可采集内容。 */
    fun isContentEmpty(payload: NotificationPayload): Boolean {
        val hasTitle = !payload.title.isNullOrBlank()
        val hasBody = !payload.text.isNullOrBlank() ||
            !payload.bigText.isNullOrBlank() ||
            payload.textLines.any { it.isNotBlank() } ||
            payload.messages.any { it.text.isNotBlank() }
        return !hasTitle && !hasBody
    }
}
