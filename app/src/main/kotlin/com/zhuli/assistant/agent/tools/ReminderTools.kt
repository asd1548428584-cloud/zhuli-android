package com.zhuli.assistant.agent.tools

import android.content.Context
import com.zhuli.assistant.agent.AgentTool
import com.zhuli.assistant.agent.AgentToolResult
import com.zhuli.assistant.agent.AgentToolIds
import com.zhuli.assistant.agent.descriptorCreateReminder
import com.zhuli.assistant.agent.descriptorListReminders
import com.zhuli.assistant.core.agent.ToolDescriptor
import com.zhuli.assistant.core.data.repository.ReminderRepository
import com.zhuli.assistant.core.data.repository.ReminderRecord
import com.zhuli.assistant.platform.capture.ReminderScheduler
import com.zhuli.assistant.platform.capture.ScheduleResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * R0 list_reminders：只读列出本地提醒。
 */
class ListRemindersTool(
    private val reminderRepository: ReminderRepository,
    override val descriptor: ToolDescriptor = descriptorListReminders(),
) : AgentTool {
    override suspend fun execute(args: Map<String, String>): AgentToolResult {
        return try {
            val status = args["status"]?.takeIf { it.isNotBlank() }
            val reminders = reminderRepository.list(status)
            if (reminders.isEmpty()) {
                AgentToolResult(ok = true, summary = "没有提醒")
            } else {
                val lines = reminders.take(MAX_ITEMS).map { format(it) }
                val header = if (reminders.size > MAX_ITEMS) {
                    "共 ${reminders.size} 条提醒（显示前 $MAX_ITEMS 条）："
                } else {
                    "共 ${reminders.size} 条提醒："
                }
                AgentToolResult(ok = true, summary = header + lines.joinToString("\n"))
            }
        } catch (_: Exception) {
            AgentToolResult(ok = false, summary = "读取提醒失败", code = "REMINDER_LIST_FAILED")
        }
    }

    private fun format(reminder: ReminderRecord): String {
        val time = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(reminder.triggerAt))
        return "- ${reminder.title}（$time · ${reminder.status}）"
    }

    companion object {
        const val MAX_ITEMS: Int = 10
    }
}

/**
 * R2 create_reminder：先写 ReminderRepository，再用 ReminderScheduler 注册闹钟。
 * - 精确闹钟不可用时返回明确文案（SCHEDULED_APPROXIMATE），不假装精确；
 * - 触发时间早于当前 60 秒以上由调度器拒绝（REJECTED_TOO_EARLY）；
 * - 执行前必须已过审批（PolicyEngine R2 → NEEDS_APPROVAL）。
 */
class CreateReminderTool(
    private val context: Context,
    private val reminderRepository: ReminderRepository,
    override val descriptor: ToolDescriptor = descriptorCreateReminder(),
    private val idGenerator: () -> Long = { reminderIdSequence.incrementAndGet() },
) : AgentTool {
    override suspend fun execute(args: Map<String, String>): AgentToolResult {
        val title = args["title"]?.trim().orEmpty()
        val atRaw = args["atEpochMillis"]?.trim().orEmpty()
        val body = args["body"]?.takeIf { it.isNotBlank() }
        if (title.isEmpty()) {
            return AgentToolResult(ok = false, summary = "提醒标题不能为空", code = "MISSING_TITLE")
        }
        val atEpochMillis = atRaw.toLongOrNull()
        if (atEpochMillis == null || atEpochMillis <= 0L) {
            return AgentToolResult(ok = false, summary = "提醒时间无效（需要 epoch 毫秒）", code = "INVALID_AT_TIME")
        }
        return try {
            val reminderId = idGenerator()
            val now = System.currentTimeMillis()
            reminderRepository.save(
                ReminderRecord(
                    id = reminderId.toString(),
                    title = title,
                    body = body,
                    triggerAt = atEpochMillis,
                    status = com.zhuli.assistant.core.data.repository.ReminderStatus.PENDING,
                    sourceId = null,
                    createdAt = now,
                    updatedAt = now,
                    firedAt = null,
                    repeatRule = null,
                    externalRef = null,
                ),
            )
            // A28/A42：写入后回读校验，确认提醒确实持久化且触发时间一致。
            val persisted = reminderRepository.get(reminderId.toString())
            if (persisted == null || persisted.triggerAt != atEpochMillis) {
                return AgentToolResult(
                    ok = false,
                    summary = "提醒写入后回读校验失败（未持久化或时间不一致）",
                    code = "VERIFY_FAILED",
                    externalReference = reminderId.toString(),
                )
            }
            val result = ReminderScheduler(context).schedule(reminderId, atEpochMillis, title)
            when (result) {
                ScheduleResult.SCHEDULED_EXACT -> AgentToolResult(
                    ok = true,
                    summary = "已创建提醒「$title」并按精确闹钟注册",
                    externalReference = reminderId.toString(),
                )

                ScheduleResult.SCHEDULED_APPROXIMATE -> AgentToolResult(
                    ok = true,
                    summary = "已创建提醒「$title」；精确闹钟权限未授予，已降级为非精确闹钟（时间可能偏差数分钟）",
                    externalReference = reminderId.toString(),
                )

                ScheduleResult.DENIED_EXACT -> AgentToolResult(
                    ok = false,
                    summary = "提醒已保存，但闹钟注册被系统拒绝",
                    code = "ALARM_DENIED",
                    externalReference = reminderId.toString(),
                )

                ScheduleResult.REJECTED_TOO_EARLY -> AgentToolResult(
                    ok = false,
                    summary = "提醒时间过早（早于当前 60 秒以上），未注册闹钟",
                    code = "REJECTED_TOO_EARLY",
                    externalReference = reminderId.toString(),
                )
            }
        } catch (_: Exception) {
            AgentToolResult(ok = false, summary = "创建提醒失败", code = "REMINDER_CREATE_FAILED")
        }
    }

    private companion object {
        /** 单调 id 序列（进程内）；持久化以 reminder 表主键为准。 */
        private val reminderIdSequence = AtomicLong(System.currentTimeMillis() % 1_000_000_000L)
    }
}
