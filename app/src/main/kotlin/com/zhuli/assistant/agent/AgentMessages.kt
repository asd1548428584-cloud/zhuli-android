package com.zhuli.assistant.agent

/**
 * A7/A8 Agent 固定错误码 → 中文提示（V1.4 §15.2：UI 只展示固定码映射，不展示异常 message/密钥）。
 * 代码失败一律返回固定 code，由本表映射成用户可读文案；未知码兜底为通用文案。
 */
object AgentMessages {
    fun planError(code: String): String = when (code) {
        "MISSING_GOAL" -> "请先输入任务目标"
        "BOOTSTRAP_BLOCKED" -> "数据库未就绪，暂时无法制定计划"
        "PROVIDER_NOT_CONFIGURED" -> "尚未配置 Provider，请先到「设置」添加模型配置"
        "API_KEY_MISSING" -> "缺少 API Key，请先在设置中保存密钥"
        "DAILY_LIMIT_REACHED" -> "今日预算已用完，明天再试"
        "MONTHLY_LIMIT_REACHED" -> "本月预算已用完"
        "PER_TASK_LIMIT_REACHED" -> "单任务模型调用次数已达上限"
        "INVALID_PLAN_JSON" -> "模型返回的计划无法解析，请重试或换个说法"
        "PLAN_EMPTY" -> "模型没有给出任何步骤"
        "PLAN_REJECTED" -> "计划未通过安全校验：${rejectDetail(code)}"
        "PLAN_TOO_MANY_STEPS" -> "计划步骤过多（最多 8 步），请缩小任务范围"
        "PLAN_MODEL_ERROR" -> "制定计划时模型调用失败：${rejectDetail(code)}"
        "TASK_NOT_FOUND" -> "任务不存在或已被清除"
        "TASK_NOT_EXECUTABLE" -> "任务当前状态不可执行（可能已在运行或已结束）"
        "NO_PLAN" -> "任务没有可执行的计划"
        "TOOL_NOT_REGISTERED" -> "计划包含未注册的工具，已拒绝执行"
        "POLICY_DENIED" -> "该操作被安全策略拒绝：${rejectDetail(code)}"
        "PERMISSION_NOT_GRANTED" -> "缺少系统授权：${rejectDetail(code)}"
        "WAITING_APPROVAL" -> "已暂停，等待你批准高风险操作"
        "APPROVAL_NOT_FOUND" -> "审批不存在"
        "APPROVAL_ALREADY_DECIDED" -> "该审批已被处理"
        "APPROVAL_EXPIRED" -> "审批已过期，请重新执行任务生成新审批"
        "APPROVAL_BINDING_MISMATCH" -> "审批与本次参数不匹配（参数或工具版本已变化），需重新审批"
        "APPROVAL_ARGS_UNAVAILABLE" -> "审批参数不可用，请重新执行任务"
        "APPROVAL_DECIDE_FAILED" -> "审批状态更新失败，请刷新后重试"
        "EXECUTION_UNKNOWN" -> "执行结果未知（可能已生效），请到日历/提醒中人工确认"
        "EXECUTION_FAILED" -> "工具执行失败：${rejectDetail(code)}"
        "UNKNOWN_OUTCOME" -> "操作未成功，请检查日历或提醒后重试"
        else -> "操作失败：$code"
    }

    fun taskStatus(status: String): String = when (status) {
        "CREATED" -> "已创建"
        "PLANNING" -> "规划中"
        "WAITING_APPROVAL" -> "等待审批"
        "READY" -> "待执行"
        "RUNNING" -> "执行中"
        "PAUSED" -> "已暂停"
        "VERIFYING" -> "验证中"
        "COMPLETED" -> "已完成"
        "FAILED" -> "失败"
        "UNKNOWN" -> "结果未知"
        "CANCELLED" -> "已取消"
        "EXPIRED" -> "已过期"
        else -> status
    }

    fun stepStatus(status: String): String = when (status) {
        "PENDING" -> "待执行"
        "RUNNING" -> "执行中"
        "SUCCEEDED" -> "成功"
        "FAILED" -> "失败"
        "WAITING_APPROVAL" -> "待审批"
        "DENIED" -> "已拒绝"
        "UNKNOWN" -> "结果未知"
        "SKIPPED" -> "已跳过"
        else -> status
    }

    fun riskLevel(level: String): String = when (level) {
        "R0" -> "R0 只读"
        "R1" -> "R1 内部可撤销"
        "R2" -> "R2 需逐次审批"
        "R3" -> "R3 默认拒绝"
        else -> level
    }

    private fun rejectDetail(code: String): String = code.substringAfter(':', "校验未通过")
}
