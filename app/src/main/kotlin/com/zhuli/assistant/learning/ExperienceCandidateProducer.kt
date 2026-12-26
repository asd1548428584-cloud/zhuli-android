package com.zhuli.assistant.learning

import com.zhuli.assistant.core.model.experience.ExperienceCandidatePolicy
import com.zhuli.assistant.core.model.experience.InstructionFingerprint
import com.zhuli.assistant.core.privacy.SecretScanner
import java.security.MessageDigest
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** 已完成任务的安全历史输入（只保留目标与工具 ID 顺序；不记录工具参数原文/秘密）。 */
data class ExperienceHistoryTask(
    val taskId: String,
    val goal: String,
    val updatedAt: Long,
    val toolIds: List<String>,
)

/** P5：重复模式候选（尚未落库；由 ExperienceCandidateService 写入 learned_experience）。 */
data class ExperienceCandidateDraft(
    val id: String,
    val intentKey: String,
    val title: String,
    val content: String,
    val aliases: List<String>,
    val confidence: Double,
    val occurrences: Int,
    val toolIds: List<String>,
    val requiresPerStepApproval: Boolean,
    val taskIds: List<String>,
    val lastSeenAt: Long,
)

data class ExperienceEvidence(
    val occurrences: Int,
    val toolIds: List<String>,
    val requiresPerStepApproval: Boolean,
    val taskIds: List<String>,
    val lastSeenAt: Long,
)

object ExperienceEvidenceCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(evidence: ExperienceEvidence): String = buildJsonObject {
        put("schemaVersion", JsonPrimitive(1))
        put("occurrences", JsonPrimitive(evidence.occurrences))
        put("requiresPerStepApproval", JsonPrimitive(evidence.requiresPerStepApproval))
        put("lastSeenAt", JsonPrimitive(evidence.lastSeenAt))
        put("toolIds", buildJsonArray { evidence.toolIds.forEach { add(JsonPrimitive(it)) } })
        put("taskIds", buildJsonArray { evidence.taskIds.forEach { add(JsonPrimitive(it)) } })
    }.toString()

    fun decode(raw: String?): ExperienceEvidence? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val obj = json.parseToJsonElement(raw).jsonObject
            ExperienceEvidence(
                occurrences = obj["occurrences"]?.jsonPrimitive?.longOrNull?.toInt() ?: 0,
                toolIds = obj.stringList("toolIds"),
                requiresPerStepApproval = obj["requiresPerStepApproval"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false,
                taskIds = obj.stringList("taskIds"),
                lastSeenAt = obj["lastSeenAt"]?.jsonPrimitive?.longOrNull ?: 0L,
            )
        }.getOrNull()
    }

    private fun JsonObject.stringList(key: String): List<String> {
        val element = this[key] ?: return emptyList()
        return runCatching {
            (element as JsonArray).mapNotNull { item -> runCatching { item.jsonPrimitive.content }.getOrNull() }
        }.getOrDefault(emptyList())
    }
}

object ExperienceAliasCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(aliases: List<String>): String? {
        val clean = aliases.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(12)
        if (clean.isEmpty()) return null
        return buildJsonArray { clean.forEach { add(JsonPrimitive(it)) } }.toString()
    }

    fun decode(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.parseToJsonElement(raw).jsonArray.mapNotNull { item ->
                runCatching { item.jsonPrimitive.content.trim() }.getOrNull()?.takeIf { it.isNotEmpty() }
            }
        }.getOrDefault(emptyList()).take(12)
    }
}

/**
 * P5：从已完成 Agent 任务历史生成经验候选（纯函数）。
 *
 * - 只使用 status=COMPLETED 的任务；
 * - 目标中存在秘密（SecretScanner）的任务直接剔除，绝不进入候选；
 * - 只保留意图/工具顺序，不记录工具参数原文，因此不能照搬一次性参数；
 * - 仅当同一“归一化意图 + 工具顺序”出现 ≥ ExperienceCandidatePolicy.MIN_OCCURRENCES(3) 次才生成；
 * - 含写工具的候选必须标记 requiresPerStepApproval=true，复用仍逐次审批；
 * - 候选 ID 对同一模式稳定，重复生成不会产生重复候选。
 */
object ExperienceCandidateProducer {
    const val TITLE_PREFIX: String = "常用流程："
    const val MIN_GOAL_CHARS: Int = 4
    const val MAX_DISPLAY_CHARS: Int = 40
    const val MAX_TOOL_IDS: Int = 12
    const val MAX_EVIDENCE_TASKS: Int = 10

    /** 写工具集合（R2）；P2 后续新增 update_calendar_event 也预先纳入。 */
    val WRITE_TOOL_IDS: Set<String> = setOf(
        "create_reminder",
        "create_calendar_event",
        "delete_calendar_event",
        "update_calendar_event",
    )

    fun normalizeIntent(goal: String): String = goal.trim().lowercase(Locale.ROOT)
        .replace(Regex("\\d+"), "#")
        .filter { it.isLetterOrDigit() || it == '#' }

    fun stableId(intentKey: String, toolIds: List<String>): String {
        val seed = intentKey + "\n" + toolIds.joinToString(",")
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "exp-cand-${digest.take(16)}"
    }

    fun build(
        history: List<ExperienceHistoryTask>,
        now: Long = System.currentTimeMillis(),
        maxTasksPerCandidate: Int = MAX_EVIDENCE_TASKS,
    ): List<ExperienceCandidateDraft> {
        val cleaned = history.mapNotNull { task ->
            val collapsed = task.goal.trim().replace(Regex("\\s+"), " ")
            if (collapsed.length < MIN_GOAL_CHARS || SecretScanner.containsSecret(collapsed)) return@mapNotNull null
            val tools = task.toolIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_TOOL_IDS)
            val intent = normalizeIntent(collapsed)
            if (intent.isEmpty()) return@mapNotNull null
            Triple(
                task.copy(goal = collapsed, toolIds = tools),
                intent,
                InstructionFingerprint(intent, tools, tools.any { it in WRITE_TOOL_IDS }),
            )
        }
        val fingerprints = cleaned.map { it.third }
        val seen = HashSet<String>()
        val drafts = mutableListOf<ExperienceCandidateDraft>()
        for ((task, intent, fingerprint) in cleaned) {
            val dedupe = intent + "|" + fingerprint.toolIds.joinToString(",")
            if (!seen.add(dedupe)) continue
            val candidate = ExperienceCandidatePolicy.evaluate(fingerprint, fingerprints) ?: continue
            val matching = cleaned.filter { it.second == intent && it.third.toolIds == fingerprint.toolIds }
            val latestTask = matching.maxByOrNull { it.first.updatedAt }?.first ?: task
            val display = latestTask.goal.take(MAX_DISPLAY_CHARS)
            val taskIds = matching.sortedByDescending { it.first.updatedAt }
                .map { it.first.taskId }.distinct().take(maxTasksPerCandidate.coerceIn(1, MAX_EVIDENCE_TASKS))
            val toolText = if (fingerprint.toolIds.isEmpty()) "未记录工具" else fingerprint.toolIds.joinToString(" → ")
            val activationLimit = if (fingerprint.usesWriteTools) {
                "包含写操作，每次执行仍须用户逐次审批；不保存或复用旧参数与审批令牌。"
            } else {
                "仅作流程参考，不会自动照搬旧参数；仍须遵守工具注册、权限与风险策略。"
            }
            val content = buildString {
                append("适用场景：").append(display).append('\n')
                append("常用工具顺序：").append(toolText).append('\n')
                append("复用限制：").append(activationLimit).append('\n')
                append("样本：").append(candidate.occurrences).append(" 次已完成任务 · 置信度 ")
                    .append(String.format(Locale.US, "%.2f", candidate.confidence))
            }
            drafts += ExperienceCandidateDraft(
                id = stableId(intent, fingerprint.toolIds),
                intentKey = intent,
                title = TITLE_PREFIX + display,
                content = content.take(2_000),
                aliases = listOf(display, intent).filter { it.isNotBlank() }.distinct(),
                confidence = candidate.confidence,
                occurrences = candidate.occurrences,
                toolIds = fingerprint.toolIds,
                requiresPerStepApproval = candidate.requiresPerStepApproval,
                taskIds = taskIds,
                lastSeenAt = latestTask.updatedAt,
            )
        }
        return drafts.sortedWith(compareByDescending<ExperienceCandidateDraft> { it.occurrences }.thenBy { it.id })
    }
}
