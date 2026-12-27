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
import com.zhuli.assistant.agent.tools.SearchSourcesTool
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
    const val SEARCH_SOURCES = "search_sources"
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

/**
 * P2-1：全部已注册工具的 descriptor 单一事实源。
 * Chat 工具调用、AgentPlanner 目录、core:agent 校验注册表全部从这一份派生，
 * 不再出现「core 注册表」与「可执行注册表」两张各自手工维护的工具清单。
 */
fun allToolDescriptors(): List<ToolDescriptor> = listOf(
    descriptorSearchMemory(),
    descriptorListReminders(),
    descriptorListCalendar(),
    descriptorCreateReminder(),
    descriptorCreateCalendarEvent(),
    descriptorDeleteCalendarEvent(),
    descriptorUpdateCalendarEvent(),
    descriptorSearchSources(),
)

/** core:agent ToolRegistry（供 PlanValidator/ApprovalBinder 使用）：由 [allToolDescriptors] 派生。 */
fun buildCoreToolRegistry(): ToolRegistry =
    ToolRegistry().apply { allToolDescriptors().forEach { register(it) } }

/** 构造全部注册工具（R0 查询 + R2 审批工具）；R3 不注册任何可执行工具。 */
fun buildAgentToolRegistry(
    context: android.content.Context,
    memoryRepository: com.zhuli.assistant.core.data.repository.MemoryRepository,
    reminderRepository: com.zhuli.assistant.core.data.repository.ReminderRepository,
    sourceRepository: com.zhuli.assistant.core.data.repository.SourceRepository? = null,
): AgentToolRegistry = AgentToolRegistry(
    linkedMapOf<String, AgentTool>().apply {
        allToolDescriptors().forEach { descriptor ->
            val tool = createToolExecutor(
                descriptor = descriptor,
                context = context,
                memoryRepository = memoryRepository,
                reminderRepository = reminderRepository,
                sourceRepository = sourceRepository,
            )
            // 依赖不齐（如未提供来源仓储）时不注册空实现，保持「未注册即拒绝」。
            if (tool != null) put(descriptor.toolId, tool)
        }
    },
)

/**
 * 把 descriptor 对应的执行器装配出来；descriptor 本身来自 [allToolDescriptors]，
 * 保证执行器显示的风险级别/超时/参数 schema 与校验注册表永远一致。
 */
private fun createToolExecutor(
    descriptor: ToolDescriptor,
    context: android.content.Context,
    memoryRepository: com.zhuli.assistant.core.data.repository.MemoryRepository,
    reminderRepository: com.zhuli.assistant.core.data.repository.ReminderRepository,
    sourceRepository: com.zhuli.assistant.core.data.repository.SourceRepository?,
): AgentTool? = when (descriptor.toolId) {
    AgentToolIds.SEARCH_MEMORY -> SearchMemoryTool(memoryRepository, descriptor)
    AgentToolIds.LIST_REMINDERS -> ListRemindersTool(reminderRepository, descriptor)
    AgentToolIds.LIST_CALENDAR -> ListCalendarTool(context, descriptor = descriptor)
    AgentToolIds.CREATE_REMINDER -> CreateReminderTool(context, reminderRepository, descriptor)
    AgentToolIds.CREATE_CALENDAR_EVENT -> CreateCalendarEventTool(context, descriptor = descriptor)
    AgentToolIds.DELETE_CALENDAR_EVENT -> DeleteCalendarEventTool(context, descriptor)
    AgentToolIds.UPDATE_CALENDAR_EVENT -> UpdateCalendarEventTool(context, descriptor = descriptor)
    AgentToolIds.SEARCH_SOURCES -> sourceRepository?.let { SearchSourcesTool(it, descriptor) }
    else -> null
}

/**
 * P2-2：工具参数声明（type + 描述 + 枚举/范围约束），统一生成 JSON Schema。
 * Planner 目录与 Chat 的 ToolDefinition 来自同一份 descriptor，模型看到的参数约束一致。
 */
internal data class ParamSpec(
    val type: String,
    val description: String,
    val enumValues: List<String> = emptyList(),
    val minimum: Int? = null,
    val maximum: Int? = null,
)

internal fun textParam(description: String, enumValues: List<String> = emptyList()) =
    ParamSpec(type = "string", description = description, enumValues = enumValues)

internal fun intParam(description: String, minimum: Int? = null, maximum: Int? = null) =
    ParamSpec(type = "integer", description = description, minimum = minimum, maximum = maximum)

private fun objectSchema(
    properties: Map<String, ParamSpec>,
    required: List<String> = emptyList(),
): kotlinx.serialization.json.JsonElement = buildJsonObject {
    put("type", "object")
    put("properties", buildJsonObject {
        properties.forEach { (name, spec) ->
            put(name, buildJsonObject {
                put("type", spec.type)
                put("description", spec.description)
                if (spec.enumValues.isNotEmpty()) {
                    put("enum", buildJsonArray { spec.enumValues.forEach { add(JsonPrimitive(it)) } })
                }
                spec.minimum?.let { put("minimum", it) }
                spec.maximum?.let { put("maximum", it) }
            })
        }
    })
    put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
    put("additionalProperties", JsonPrimitive(false))
}

internal fun descriptorSearchMemory() = ToolDescriptor(
    toolId = AgentToolIds.SEARCH_MEMORY,
    version = TOOL_VERSION,
    name = "检索记忆",
    description = "在本地长期记忆中按关键词检索相关事实（只读）",
    inputJsonSchema = objectSchema(
        properties = mapOf("query" to textParam("检索关键词，如地点/物品/人名")),
        required = listOf("query"),
    ),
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
    inputJsonSchema = objectSchema(
        properties = mapOf(
            "status" to textParam(
                "按状态过滤；不填返回全部",
                enumValues = listOf("PENDING", "FIRED", "CANCELLED"),
            ),
        ),
    ),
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
    inputJsonSchema = objectSchema(
        properties = mapOf("days" to intParam("读取未来多少天，默认 7", minimum = 1, maximum = 90)),
    ),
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
    description = "创建一条本地提醒并注册闹钟（写系统数据，需逐次批准；atEpochMillis 接受 epoch 毫秒数字字符串或可解析的自然时间；leadMinutes 可选，表示相对事件开始时间提前多少分钟提醒，如事件 15:00、提前 30 分钟则填 30；精确闹钟不可用时自动降级为非精确）",
    inputJsonSchema = objectSchema(
        properties = mapOf(
            "title" to textParam("提醒标题"),
            "atEpochMillis" to textParam("事件开始时间：epoch 毫秒数字字符串或自然时间（如“明天下午三点”）"),
            "body" to textParam("可选正文说明"),
            "leadMinutes" to intParam("可选：提前多少分钟提醒（相对 atEpochMillis），0–1440", minimum = 0, maximum = 1440),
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
    description = "在系统日历写入一个事件（需 WRITE_CALENDAR 与逐次批准；begin/endEpochMillis 接受 epoch 毫秒数字字符串或可解析的自然时间；calendarId 可选，不填则用首个可用日历）",
    inputJsonSchema = objectSchema(
        properties = mapOf(
            "title" to textParam("事件标题"),
            "beginEpochMillis" to textParam("开始时间：epoch 毫秒数字字符串或自然时间"),
            "endEpochMillis" to textParam("结束时间：epoch 毫秒数字字符串或自然时间"),
            "description" to textParam("可选事件描述"),
            "calendarId" to intParam("可选：指定写入的日历账户 id", minimum = 1),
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
    description = "按事件 id 删除系统日历事件（写系统数据，需逐次批准；删除后回读确认）",
    inputJsonSchema = objectSchema(
        properties = mapOf("eventId" to intParam("要删除的日历事件 id", minimum = 1)),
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
    description = "按事件 id 更新系统日历事件的标题/描述/时间（写系统数据，需逐次批准；时间接受 epoch 毫秒数字字符串或自然时间；时间变更会校验未来时间窗与日程冲突，重复事件/全天事件不可改时间，修改后回读验证）",
    inputJsonSchema = objectSchema(
        properties = mapOf(
            "eventId" to intParam("要更新的事件 id", minimum = 1),
            "title" to textParam("可选：新标题"),
            "description" to textParam("可选：新描述（空串表示清空）"),
            "beginEpochMillis" to textParam("可选：新开始时间（epoch 毫秒或自然时间）"),
            "endEpochMillis" to textParam("可选：新结束时间（epoch 毫秒或自然时间）"),
        ),
        required = listOf("eventId"),
    ),
    riskLevel = RiskLevel.R2,
    sideEffectClass = SideEffectClass.SYSTEM_DATA_WRITE,
    idempotencyStrategy = IdempotencyStrategy.NEVER,
    timeoutMillis = 15_000L,
    permissions = listOf("android.permission.READ_CALENDAR", "android.permission.WRITE_CALENDAR"),
)

internal fun descriptorSearchSources() = ToolDescriptor(
    toolId = AgentToolIds.SEARCH_SOURCES,
    version = TOOL_VERSION,
    name = "查询来源",
    description = "在本地已采集的信息来源（通知/短信/分享/日历等）中按关键词检索，只返回类型、摘要和时间（只读）",
    inputJsonSchema = objectSchema(
        properties = mapOf(
            "query" to textParam("检索关键词"),
            "sourceType" to textParam("可选：限定来源类型，如 SMS/NOTIFICATION/CALENDAR/SHARE"),
            "days" to intParam("可选：只看最近多少天内采集的来源", minimum = 1, maximum = 365),
        ),
        required = listOf("query"),
    ),
    riskLevel = RiskLevel.R0,
    sideEffectClass = SideEffectClass.READ_ONLY,
    idempotencyStrategy = IdempotencyStrategy.IDEMPOTENT_READ,
    timeoutMillis = 10_000L,
)

private const val TOOL_VERSION = "1.0.0"
