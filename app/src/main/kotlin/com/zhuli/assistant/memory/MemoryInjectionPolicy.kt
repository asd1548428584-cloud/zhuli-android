package com.zhuli.assistant.memory

import com.zhuli.assistant.core.memory.SensitiveMemoryPolicy
import kotlinx.coroutines.CancellationException

/**
 * P1-B / R-06：聊天记忆注入的 fail-closed 过滤。
 *
 * - 没有策略对象（null）时绝不注入任何记忆；
 * - 策略判断抛异常时按拒绝处理；
 * - 只有策略明确返回 true 的记忆才允许进入云端请求；
 * - P4：授权过滤之后再做总量限额与敏感类别二次过滤——即使来源被授权，
 *   明显秘密（密码/令牌/TOTP/手机号/API Key 等）或超量记忆也不注入，
 *   防止记忆污染云端上下文；全程保持输入顺序（稳定），异常仍 fail-closed。
 */
object MemoryInjectionPolicy {
    /** 注入条数上限默认值。 */
    const val DEFAULT_MAX_ITEMS = 5

    /** 注入总字符上限默认值（按序列化片段估算，与 buildMemoryContext 的呈现一致）。 */
    const val DEFAULT_MAX_CHARS = 1200

    /** 单条片段的固定开销（分隔符、标签、置信度等呈现字符）。 */
    private const val PER_ITEM_OVERHEAD = 32

    /**
     * @param maxItems 注入条数上限（<=0 视为 0，即全部拒绝）；默认 [DEFAULT_MAX_ITEMS]。
     * @param maxChars 注入总字符上限（<=0 视为 0）；默认 [DEFAULT_MAX_CHARS]。
     */
    suspend fun filterForCloud(
        rawMemories: List<MemoryRetrievalService.RetrievedMemory>,
        maxItems: Int = DEFAULT_MAX_ITEMS,
        maxChars: Int = DEFAULT_MAX_CHARS,
        isAllowed: (suspend (String) -> Boolean)?,
    ): List<MemoryRetrievalService.RetrievedMemory> {
        if (isAllowed == null || rawMemories.isEmpty()) return emptyList()
        val itemLimit = maxItems.coerceAtLeast(0)
        val charLimit = maxChars.coerceAtLeast(0)
        val allowed = ArrayList<MemoryRetrievalService.RetrievedMemory>(rawMemories.size)
        var usedChars = 0
        for (memory in rawMemories) {
            if (allowed.size >= itemLimit) break
            // 来源授权是必要条件，不是充分条件：敏感类别二次过滤不依赖授权结果。
            val ok = try {
                isAllowed(memory.memoryId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!ok) continue
            if (isLikelySecret(memory)) continue
            val cost = injectionCharCost(memory)
            if (usedChars + cost > charLimit) continue // 超预算跳过本条，继续尝试后续更小的条目
            usedChars += cost
            allowed += memory
        }
        return allowed
    }

    /**
     * 敏感类别二次过滤：明显秘密/凭据类记忆一律不注入。
     *
     * - memoryType 直接声明为秘密/凭据类 → 拒绝；
     * - predicate 命中密码/令牌/密钥等关键词 → 拒绝；
     * - 谓词/值/证据摘录复用 core 的敏感策略（含手机号、密码类关键词与
     *   [com.zhuli.assistant.core.privacy.SecretScanner] 全模式）→ 命中即拒绝。
     * 普通偏好（FACT/PREFERENCE 等自然语言值）不会命中上述保守规则。
     */
    internal fun isLikelySecret(memory: MemoryRetrievalService.RetrievedMemory): Boolean {
        if (memory.memoryType.trim().uppercase() in SECRET_MEMORY_TYPES) return true
        if (SECRET_PREDICATE.containsMatchIn(memory.predicate)) return true
        return sensitiveFields(memory).any { SensitiveMemoryPolicy.isSensitive(it) }
    }

    /** 该条记忆进入上下文的估算字符数（与 buildMemoryContext 的序列化保持一致）。 */
    internal fun injectionCharCost(memory: MemoryRetrievalService.RetrievedMemory): Int =
        PER_ITEM_OVERHEAD +
            (memory.subjectName?.length ?: 0) +
            memory.predicate.length +
            memory.value.take(VALUE_MAX_CHARS).length +
            memory.memoryType.length

    private fun sensitiveFields(memory: MemoryRetrievalService.RetrievedMemory): List<String> {
        val fields = ArrayList<String>(4 + memory.evidenceExcerpts.size)
        memory.subjectName?.takeIf { it.isNotBlank() }?.let(fields::add)
        fields.add(memory.predicate)
        fields.add(memory.value)
        fields.addAll(memory.evidenceExcerpts)
        return fields
    }

    private val SECRET_MEMORY_TYPES = setOf(
        "SECRET", "SECRETS", "CREDENTIAL", "CREDENTIALS", "PASSWORD", "PASSWORDS",
        "TOKEN", "TOKENS", "API_KEY", "APIKEY", "APIKEYS", "PRIVATE_KEY", "PRIVATEKEY",
    )

    private val SECRET_PREDICATE = Regex(
        "(?i)(?<![A-Za-z])(?:password|passwd|pwd|passphrase|secret|secrets|credential|credentials|" +
            "token|tokens|api[_-]?key|access[_-]?key|private[_-]?key|totp|one[-_]?time[-_]?code)(?![A-Za-z])",
    )

    private const val VALUE_MAX_CHARS = 300
}
