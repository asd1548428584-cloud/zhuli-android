package com.zhuli.assistant.core.model.gui

/** GUI 自动化所依赖的分发渠道。 */
enum class DistributionChannel {
    /** Google Play 分发的正式版本。 */
    GOOGLE_PLAY,

    /** 官方渠道侧载安装的版本。 */
    SIDELOAD_OFFICIAL,

    /** 尚未确定的分发渠道。 */
    UNKNOWN,
}

/** GUI 自动化可采用的通道类型。 */
enum class GuiChannel {
    /** 仅使用系统公开 API 直连，不操控第三方 App。 */
    SYSTEM_API_ONLY,

    /** 借助无障碍服务操控界面，需要用户显式开启。 */
    ACCESSIBILITY_SERVICE,

    /** 借助屏幕媒体投影。 */
    MEDIA_PROJECTION,
}

/** GUI 自动化策略门给出的决策结果（安全默认）。 */
enum class GuiDecision {
    /** 允许，但仅限系统 API 直连。 */
    ALLOWED_SYSTEM_API_ONLY,

    /** 允许，可借助无障碍服务（需用户显式开启）。 */
    ALLOWED_ACCESSIBILITY,

    /** 策略未定，暂不做 GUI 自动化。 */
    DISABLED_POLICY_PENDING,

    /** 当前条件下不可用。 */
    UNAVAILABLE,
}

/**
 * GUI 自动化策略门（验收 A30/A43，安全默认）。
 *
 * 默认优先“系统 API 直连”，不依赖无障碍操控第三方 App；在未确定分发渠道前
 * 一律不做 GUI 自动化。宁可保守，也不宣称可操控任意 App。
 */
object GuiAutomationPolicy {

    /**
     * 根据分发渠道与无障碍服务可用性给出 GUI 自动化决策。
     */
    fun decide(distribution: DistributionChannel, hasAccessibilityService: Boolean): GuiDecision =
        when (distribution) {
            DistributionChannel.GOOGLE_PLAY -> GuiDecision.ALLOWED_SYSTEM_API_ONLY
            DistributionChannel.SIDELOAD_OFFICIAL ->
                if (hasAccessibilityService) {
                    GuiDecision.ALLOWED_ACCESSIBILITY
                } else {
                    GuiDecision.ALLOWED_SYSTEM_API_ONLY
                }
            DistributionChannel.UNKNOWN -> GuiDecision.DISABLED_POLICY_PENDING
        }

    /**
     * 返回对应决策的真实中文说明，如实描述能力边界，不夸大可操控范围。
     */
    fun rationale(decision: GuiDecision): String =
        when (decision) {
            GuiDecision.ALLOWED_SYSTEM_API_ONLY ->
                "仅允许通过系统公开 API 直连完成任务，不借助无障碍操控第三方 App；若需跨 App 操作请由用户手动完成。"
            GuiDecision.ALLOWED_ACCESSIBILITY ->
                "侧载版本可借助无障碍服务执行 GUI 自动化，但仍需用户在系统设置中显式开启无障碍权限，且能力受所开启的服务范围限制。"
            GuiDecision.DISABLED_POLICY_PENDING ->
                "当前尚未确定分发渠道，策略未定，暂不启用任何 GUI 自动化能力。"
            GuiDecision.UNAVAILABLE ->
                "当前条件下 GUI 自动化不可用，请检查运行环境或所需的系统能力是否就绪。"
        }
}