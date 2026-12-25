package com.zhuli.assistant.core.model.feedback

/** 通知来源的身份信息。 */
data class SourceOrigin(
    val packageName: String,
    /** 是否用户主动发起（如用户自己点开的分享），而非系统/应用被动产生。 */
    val isUserInitiated: Boolean = false,
)

/**
 * 自身提醒反馈环策略（A36 基础）。
 *
 * 目标：zhuli 自己创建并触发的提醒/通知，**不得**被当作外部采集来源再次入库、
 * 也不得再次生成记忆或重复任务（避免“自己的提醒又被自己采集 → 无限循环/重复”）。
 *
 * 纯函数；实际通知采集/抽取接入时调用本策略进行抑制判定。
 */
object SelfReminderFeedbackPolicy {

    /**
     * 该来源是否应作为“外部采集”被抑制（即自身应用产生的内容）。
     * 自身包名产生的通知一律抑制采集，避免自我反馈环。
     */
    fun shouldSuppressAsCapture(origin: SourceOrigin, ownPackage: String): Boolean =
        origin.packageName.isNotBlank() && origin.packageName == ownPackage

    /**
     * 该来源内容是否可用于生成新记忆/任务（自身来源 → 否，防止重复任务与重复记忆）。
     */
    fun isEligibleForNewMemory(origin: SourceOrigin, ownPackage: String): Boolean =
        !shouldSuppressAsCapture(origin, ownPackage)
}