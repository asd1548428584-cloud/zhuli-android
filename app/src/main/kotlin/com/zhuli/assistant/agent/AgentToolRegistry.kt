package com.zhuli.assistant.agent

import com.zhuli.assistant.core.agent.IdempotencyStrategy
import com.zhuli.assistant.core.agent.SideEffectClass
import com.zhuli.assistant.core.agent.ToolDescriptor
import com.zhuli.assistant.core.agent.ToolRegistry
import com.zhuli.assistant.agent.tools.CreateCalendarEventTool
import com.zhuli.assistant.agent.tools.CreateReminderTool
import com.zhuli.assistant.agent.tools.DeleteCalendarEventTool
import com.zhuli.assistant.agent.tools.ListCalendarTool
import com.zhuli.assistant.agent.tools.ListRemindersTool
import com.zhuli.assistant.agent.tools.SearchMemoryTool
import com.zhuli.assistant.agent.tools.UpdateCalendarEventTool
import com.zhuli.assistant.core.model.policy.RiskLevel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A7/A8 工具 id（注册表 allowlist；模型只能用这些 id）。 */
object AgentToolIds {
    const val SEARCH_MEMORY = "search_memory"
    const val LIST_REMINDERS = "list_reminders"
    const val LIST_CALENDAR = "list_calendar"
    const val CREATE_REMINDER = "create_reminder"
    const val CREATE_CALENDAR_EVENT = "create_calendar_event"
    const val DELETE_CALENDAR_EVENT = "delete_calendar_event"
    const val UPDATE_CALENDAR_EVENT = "update_calendar_event"
}

/** 工具执行结果（不含密钥；summary 为给用户看的短摘要）。 */
data class AgentToolResult(
    val ok: Boolean,
    val summary: String,
    val code: String? = null,
    val externalReference: String? = null,
)

/** 注册工具的执行器；执行前必须先过 PolicyEngine/审批（R2），执行器本身不做策略判断。 */
interface AgentTool {
    val descriptor: ToolDescriptor

    suspend fun execute(args: Map<String, String>): AgentToolResult
}

/** 注册表查询 + 执行入口；未注册工具一律拒绝（返回 null，调用方固定码）。 */
class AgentToolRegistry(private val tools: Map<String, AgentTool>) {
    fun descriptorOf(toolId: String): ToolDescriptor? = tools[toolId]?.descriptor

    fun isRegistered(toolId: String): Boolean = toolId in tools

    suspend fun execute(toolId: String, args: Map<String, String>): AgentToolResult? = tools[toolId]?.execute(args)

    fun allDescriptors(): List<ToolDescriptor> = tools.values.map { it.descriptor }

    /** 供 Planner prompt 列出工具清单。 */
    fun catalogText(): String = tools.values.joinToString("\n") { tool ->
        val descriptor = tool.descriptor
        "- ${descriptor.toolId}（${riskLabel(descriptor.riskLevel)}）：${descriptor.description}\n" +
            "  参数：${schemaSummary(descriptor.inputJsonSchema)}"
    }

    private fun riskLabel(level: RiskLevel): String = when (level) {
        RiskLevel.R0 -> "只读，可自主执行"
        RiskLevel.R1 -> "内部可撤销"
        RiskLevel.R2 -> "高风险，需用户逐次批准"
        RiskLevel.R3 -> "默认不提供"
    }

    private fun schemaSummary(schema: kotlinx.serialization.json.JsonElement): String {
        val obj = schema as? kotlinx.serialization.json.JsonObject ?: return "（无 schema）"
        val props = obj["properties"] as? kotlinx.serialization.json.JsonObject ?: return "（无参数）"
        val required = (obj["required"] as? JsonArray)
            ?.map { it.toString().trim('"') }
            ?.toSet()
            ?: emptySet()
        return props.keys.sorted().joinToString(", ") { name ->
            if (name in required) "$name*" else name
        }
    }
}

/** 构造全部注册工具（R0 查询 + R2 审批工具）；R3 不注册任何可执行工具。 */
fun buildAgentToolRegistry(
    context: android.content.Context,
    memoryRepository: com.zhuli.assistant.core.data.repository.MemoryRepository,
    reminderRepository: com.zhuli.assistant.core.data.repository.ReminderRepository,
): AgentToolRegistry = AgentToolRegistry(
    linkedMapOf(
        AgentToolIds.SEARCH_MEMORY to SearchMemoryTool(memoryRepository),
        AgentToolIds.LIST_REMINDERS to ListRemindersTool(reminderRepository),
        AgentToolIds.LIST_CALENDAR to ListCalendarTool(context),
        AgentToolIds.CREATE_REMINDER to CreateReminderTool(context, reminderRepository),
        AgentToolIds.CREATE_CALENDAR_EVENT to CreateCalendarEventTool(context),
        AgentToolIds.DELETE_CALENDAR_EVENT to DeleteCalendarEventTool(context),
        AgentToolIds.UPDATE_CALENDAR_EVENT to UpdateCalendarEventTool(context),
    ),
)

/** core:agent ToolRegistry（供 PlanValidator/ApprovalBinder 使用；descriptor 构造不依赖 Android Context）。 */
fun buildCoreToolRegistry(): ToolRegistry =
    ToolRegistry().apply {
        register(descriptorSearchMemory())
        register(descriptorListReminders())
        register(descriptorListCalendar())
        register(descriptorCreateReminder())
        register(descriptorCreateCalendarEvent())
        register(descriptorDeleteCalendarEvent())
        register(descriptorUpdateCalendarEvent())
    }

private fun objectSchema(
    properties: Map<String, String>,
    required: List<String> = emptyList(),
): kotlinx.serialization.json.JsonElement = buildJsonObject {
    put("type", "object")
    put("properties", buildJsonObject {
        properties.forEach { (name, type) ->
            put(name, buildJsonObject { put("type", type) })
        }
    })
    put("required", buildJsonArray {
        required.forEach { add(JsonPrimitive(it)) }
    })
    put("additionalProperties", JsonPrimitive(false))
}

internal fun descriptorSearchMemory() = ToolDescriptor(
    toolId = AgentToolIds.SEARCH_MEMORY,
    version = TOOL_VERSION,
    name = "检索记忆",
    description = "在本地长期记忆中按关键词检索相关事实（只读）",
    inputJsonSchema = objectSchema(properties = mapOf("query" to "string"), required = listOf("query")),
    riskLevel = RiskLevel.R0,
    sideEffectClass = SideEffectClass.READ_ONLY,
    idempotencyStrategy = IdempotencyStrategy.IDEMPOTENT_READ,
    timeoutMillis = 10_000L,
)

internal fun descriptorListReminders() = ToolDescriptor(
    toolId = AgentToolIds.LIST_REMINDERS,
    version = TOOL_VERSION,
    name = "列出提醒",
    description = "列出本地提醒（可按状态过滤，只读）",
    inputJsonSchema = objectSchema(properties = mapOf("status" to "string")),
    riskLevel = RiskLevel.R0,
    sideEffectClass = SideEffectClass.READ_ONLY,
    idempotencyStrategy = IdempotencyStrategy.IDEMPOTENT_READ,
    timeoutMillis = 10_000L,
)

internal fun descriptorListCalendar() = ToolDescriptor(
    toolId = AgentToolIds.LIST_CALENDAR,
    version = TOOL_VERSION,
    name = "读取日历",
    description = "读取未来若干天的系统日历（只读）",
    inputJsonSchema = objectSchema(properties = mapOf("days" to "integer")),
    riskLevel = RiskLevel.R0,
    sideEffectClass = SideEffectClass.READ_ONLY,
    idempotencyStrategy = IdempotencyStrategy.IDEMPOTENT_READ,
    timeoutMillis = 10_000L,
    permissions = listOf("android.permission.READ_CALENDAR"),
)

internal fun descriptorCreateReminder() = ToolDescriptor(
    toolId = AgentToolIds.CREATE_REMINDER,
    version = TOOL_VERSION,
    name = "创建提醒",
    description = "创建一条本地提醒并注册闹钟（写系统数据，需逐次批准；atEpochMillis 接受 epoch 毫秒数字字符串或可解析的自然时间；精确闹钟不可用时自动降级为非精确）",
    inputJsonSchema = objectSchema(
        properties = mapOf(
            "title" to "string",
            "atEpochMillis" to "string",
            "body" to "string",
        ),
        required = listOf("title", "atEpochMillis"),
    ),
    riskLevel = RiskLevel.R2,
    sideEffectClass = SideEffectClass.SYSTEM_DATA_WRITE,
    idempotencyStrategy = IdempotencyStrategy.NEVER,
    timeoutMillis = 15_000L,
)

internal fun descriptorCreateCalendarEvent() = ToolDescriptor(
    toolId = AgentToolIds.CREATE_CALENDAR_EVENT,
    version = TOOL_VERSION,
    name = "创建日历事件",
    description = "在系统日历写入一个事件（需 WRITE_CALENDAR 与逐次批准；begin/endEpochMillis 接受 epoch 毫秒数字字符串或可解析的自然时间）",
    inputJsonSchema = objectSchema(
        properties = mapOf(
            "title" to "string",
            "beginEpochMillis" to "string",
            "endEpochMillis" to "string",
            "description" to "string",
        ),
        required = listOf("title", "beginEpochMillis", "endEpochMillis"),
    ),
    riskLevel = RiskLevel.R2,
    sideEffectClass = SideEffectClass.SYSTEM_DATA_WRITE,
    idempotencyStrategy = IdempotencyStrategy.NEVER,
    timeoutMillis = 15_000L,
    permissions = listOf("android.permission.WRITE_CALENDAR"),
)

internal fun descriptorDeleteCalendarEvent() = ToolDescriptor(
    toolId = AgentToolIds.DELETE_CALENDAR_EVENT,
    version = TOOL_VERSION,
    name = "删除日历事件",
    description = "按事件 id 删除系统日历事件（写系统数据，需逐次批准）",
    inputJsonSchema = objectSchema(
        properties = mapOf("eventId" to "integer"),
        required = listOf("eventId"),
    ),
    riskLevel = RiskLevel.R2,
    sideEffectClass = SideEffectClass.SYSTEM_DATA_WRITE,
    idempotencyStrategy = IdempotencyStrategy.NEVER,
    timeoutMillis = 15_000L,
    permissions = listOf("android.permission.WRITE_CALENDAR"),
)

internal fun descriptorUpdateCalendarEvent() = ToolDescriptor(
    toolId = AgentToolIds.UPDATE_CALENDAR_EVENT,
    version = TOOL_VERSION,
    name = "更新日历事件",
    description = "按事件 id 更新系统日历事件的标题/描述/时间（写系统数据，需逐次批准；时间接受 epoch 毫秒数字字符串或自然时间；时间变更会校验未来时间窗与日程冲突，修改后回读验证）",
    inputJsonSchema = objectSchema(
        properties = mapOf(
            "eventId" to "integer",
            "title" to "string",
            "description" to "string",
            "beginEpochMillis" to "string",
            "endEpochMillis" to "string",
        ),
        required = listOf("eventId"),
    ),
    riskLevel = RiskLevel.R2,
    sideEffectClass = SideEffectClass.SYSTEM_DATA_WRITE,
    idempotencyStrategy = IdempotencyStrategy.NEVER,
    timeoutMillis = 15_000L,
    permissions = listOf("android.permission.READ_CALENDAR", "android.permission.WRITE_CALENDAR"),
)

private const val TOOL_VERSION = "1.0.0"
