package com.zhuli.assistant.core.privacy.egress

import com.zhuli.assistant.core.privacy.SecretScanner
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 统一出网隐私门（V1.4 §6.4）。所有模型请求的唯一出口。
 *
 * 流程：用途授权 → 大小上限 → 严格 JSON 解析 → 严格结构校验 → 二进制授权 →
 * 硬红线扫描（命中即整轮阻断，不做脱敏放行）→ D2 敏感值脱敏 → 返回脱敏后的合法 JSON。
 *
 * 不变式：
 * - fail-closed：解析失败、结构未知、扫描失败一律阻断；
 * - 审计摘要不含任何正文或秘密值；
 * - [EgressDecision.Allowed.sanitizedPayloadJson] 是调用方唯一允许发送的请求体。
 */
class EgressGateway(
    private val maxPayloadBytes: Int = 2_000_000,
    private val maxScannedFields: Int = 10_000,
) {
    private val json = Json { isLenient = false }

    fun evaluate(request: OutboundRequest): EgressDecision {
        val options = request.options
        val baseAudit = EgressAuditSummary(
            requestId = request.requestId,
            providerId = request.providerId,
            modelId = request.modelId,
            purpose = options.purpose,
            dataClass = options.dataClass,
            sourceIds = options.sourceIds,
            schema = request.schema,
            scannedStringFields = 0,
            redactedStringFields = 0,
            scannedBytes = request.payloadJson.toByteArray(Charsets.UTF_8).size.toLong(),
            attachmentCount = options.attachments.size,
            allowed = false,
            blockedReason = null,
        )

        // 1. 用途授权：consent 为空集视为完全未授权。
        if (options.consent.allowedPurposes.isEmpty()) {
            return blocked(EgressBlockCode.CONSENT_MISSING, baseAudit)
        }
        if (options.purpose !in options.consent.allowedPurposes) {
            return blocked(EgressBlockCode.PURPOSE_NOT_ALLOWED, baseAudit)
        }

        // 2. 大小上限。
        if (baseAudit.scannedBytes > maxPayloadBytes.toLong()) {
            return blocked(EgressBlockCode.PAYLOAD_TOO_LARGE, baseAudit)
        }

        // 3. 严格 JSON 解析（空字符串只对 EMPTY_BODY 视为空对象）。
        val parsed = runCatching { json.parseToJsonElement(request.payloadJson) }.getOrNull()
        val root: JsonObject? = when {
            request.schema == PayloadSchema.EMPTY_BODY && request.payloadJson.isBlank() ->
                JsonObject(emptyMap())
            else -> parsed as? JsonObject
        }
        if (root == null) {
            return blocked(
                if (parsed == null) EgressBlockCode.PAYLOAD_UNREADABLE else EgressBlockCode.UNKNOWN_PAYLOAD_SHAPE,
                baseAudit,
            )
        }

        // 4. 严格结构校验。
        val shape = when (request.schema) {
            PayloadSchema.OPENAI_CHAT_COMPLETIONS -> PayloadValidators.validateChat(root)
            PayloadSchema.OPENAI_EMBEDDINGS -> PayloadValidators.validateEmbeddings(root)
            PayloadSchema.EMPTY_BODY -> PayloadValidators.validateEmpty(root)
        }
        val ok = shape as? PayloadValidators.ShapeResult.Ok
        if (ok == null) {
            return blocked((shape as PayloadValidators.ShapeResult.Rejected).code, baseAudit)
        }

        // 5. 二进制授权：附件或媒体部件必须显式同意。
        if (!options.consent.allowBinaryUpload &&
            (options.attachments.isNotEmpty() || ok.hasBinaryMedia)
        ) {
            return blocked(EgressBlockCode.BINARY_NOT_CONSENTED, baseAudit)
        }

        // 6. 硬红线扫描（含嵌套在字符串值里的 JSON 结构）。
        val state = ScanState(0)
        if (gateWalk(root, state)) {
            return blocked(
                EgressBlockCode.HARD_REDLINE_DETECTED,
                baseAudit.copy(scannedStringFields = state.scannedFields),
            )
        }
        if (state.scannedFields > maxScannedFields) {
            return blocked(
                EgressBlockCode.PAYLOAD_TOO_LARGE,
                baseAudit.copy(scannedStringFields = state.scannedFields),
            )
        }

        // 7. D2 敏感值脱敏（手机号/邮箱/地址形态），输出保持合法 JSON。
        val (sanitized, redactedFields) = sanitizeWalk(root)
        return EgressDecision.Allowed(
            sanitizedPayloadJson = sanitized.toString(),
            audit = baseAudit.copy(
                scannedStringFields = state.scannedFields,
                redactedStringFields = redactedFields,
                allowed = true,
                blockedReason = null,
            ),
        )
    }

    private fun blocked(code: EgressBlockCode, audit: EgressAuditSummary) =
        EgressDecision.Blocked(code, audit.copy(allowed = false, blockedReason = code.name))

    // ---- 硬红线扫描 ----------------------------------------------------------------

    private class ScanState(var scannedFields: Int)

    /**
     * 递归扫描所有字符串值（含 system/history/user/assistant/tool args/tool result/
     * embedding input/tools schema，以及嵌套在字符串值里的 JSON）。
     * 命中任意硬红线返回 true；敏感字段名（password/token/密码…）下的非空值同样视为硬红线。
     */
    private fun gateWalk(element: JsonElement, state: ScanState): Boolean = when (element) {
        is JsonObject -> {
            for ((key, value) in element) {
                if (isSensitiveKeyName(key) && leaksSecretValue(value)) return true
                if (gateWalk(value, state)) return true
            }
            false
        }
        is JsonArray -> {
            for (item in element) if (gateWalk(item, state)) return true
            false
        }
        is JsonPrimitive -> {
            if (!element.isString) return false
            state.scannedFields++
            if (SecretScanner.containsSecret(element.content)) return true
            val nested = parseNestedJson(element.content)
            if (nested != null && gateWalk(nested, state)) return true
            false
        }
        is JsonNull -> false
    }

    private fun leaksSecretValue(value: JsonElement): Boolean = when (value) {
        is JsonNull -> false
        is JsonPrimitive -> !(value.isString && value.content.isBlank())
        is JsonObject, is JsonArray -> true
    }

    private fun parseNestedJson(text: String): JsonElement? = runCatching {
        json.parseToJsonElement(text)
    }.getOrNull()?.let { if (it is JsonObject || it is JsonArray) it else null }

    private val SENSITIVE_CJK_KEYS = listOf("密码", "口令", "私钥", "凭据", "令牌")
    private val SENSITIVE_KEY_TOKENS = setOf(
        "password", "passwd", "pwd", "secret", "token", "cookie",
        "apikey", "key", "credential", "authorization", "bearer",
        "session", "passphrase", "accesstoken", "refreshtoken",
        "privatekey", "secretkey",
    )

    /** 敏感字段名：中文子串命中，或按非字母数字切分后有敏感 token（max_tokens 不会被误伤）。 */
    private fun isSensitiveKeyName(key: String): Boolean {
        if (key.isBlank()) return false
        if (SENSITIVE_CJK_KEYS.any { key.contains(it) }) return true
        val tokens = key.lowercase().split(Regex("[^a-z0-9]+"))
        return tokens.any { it in SENSITIVE_KEY_TOKENS }
    }

    // ---- D2 脱敏 -------------------------------------------------------------------

    /** 递归重建元素：字符串值脱敏，嵌套 JSON 字符串整体重写后保持合法。 */
    private fun sanitizeWalk(element: JsonElement): Pair<JsonElement, Int> = when (element) {
        is JsonObject -> {
            var redacted = 0
            val out = LinkedHashMap<String, JsonElement>()
            for ((key, value) in element) {
                val (clean, count) = sanitizeWalk(value)
                redacted += count
                out[key] = clean
            }
            JsonObject(out) to redacted
        }
        is JsonArray -> {
            var redacted = 0
            val out = ArrayList<JsonElement>(element.size)
            for (item in element) {
                val (clean, count) = sanitizeWalk(item)
                redacted += count
                out.add(clean)
            }
            JsonArray(out) to redacted
        }
        is JsonPrimitive -> {
            if (!element.isString) return element to 0
            val nested = parseNestedJson(element.content)
            if (nested != null) {
                val (clean, count) = sanitizeWalk(nested)
                if (count > 0) return JsonPrimitive(clean.toString()) to count
                return element to 0
            }
            val redacted = redactSensitiveText(element.content)
            if (redacted == element.content) return element to 0
            JsonPrimitive(redacted) to 1
        }
        is JsonNull -> JsonNull to 0
    }

    private val EMAIL = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    // B1：覆盖中国大陆 11 位手机号与带 + 前缀的国际号码（+81 等），避免只脱敏大陆号码漏掉国际号。
    private val PHONE = Regex("(?<![0-9])(?:\\+\\d{1,3}(?:[ -]?\\d){6,14}|1[3-9]\\d{9})(?![0-9])")
    private val ADDRESS_RUN = Regex("[0-9]*[\\u4e00-\\u9fff]+(?:[0-9]+[\\u4e00-\\u9fff]*)*")
    private val ADDRESS_KEYWORDS = listOf("省", "市", "区", "县", "镇", "村", "路", "街", "巷", "大道", "道", "小区")
    private val BUILDING_SUFFIX = Regex("[0-9]+[号室楼栋幢]")

    private fun redactSensitiveText(text: String): String {
        var out = EMAIL.replace(text) { "[邮箱]" }
        out = PHONE.replace(out) { "[手机号]" }
        out = redactAddressTokens(out)
        return out
    }

    /** 只脱敏含地址形态的关键片段（省/市/区/路/街/巷/号/室/小区…），避免整句误伤与普通数字误伤。 */
    private fun redactAddressTokens(text: String): String {
        if (!text.any { it.code in 0x4E00..0x9FFF }) return text
        return ADDRESS_RUN.replace(text) { match ->
            val run = match.value
            val fragment = addressFragment(run) ?: return@replace run
            run.replace(fragment, "[地址]")
        }
    }

    private fun addressFragment(run: String): String? {
        val ranges = ArrayList<Pair<Int, Int>>()
        for (keyword in ADDRESS_KEYWORDS) {
            var index = run.indexOf(keyword)
            while (index >= 0) {
                ranges.add(index to index + keyword.length)
                index = run.indexOf(keyword, index + 1)
            }
        }
        BUILDING_SUFFIX.find(run)?.let { ranges.add(it.range.first to it.range.last + 1) }
        if (ranges.isEmpty()) return null
        val first = ranges.minOf { it.first }
        val last = ranges.maxOf { it.second }
        val fragment = run.substring(first, last)
        return if (fragment.length < 3) run else fragment
    }
}
