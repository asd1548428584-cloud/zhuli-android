package com.zhuli.assistant.core.memory

/**
 * 记忆抽取提示词与 JSON Schema 契约（§7.3、A4：API 抽取 Prompt/JSON Schema）。
 *
 * 只是契约常量，不调用模型。lead 在 core:ai 的抽取调用里把 [SYSTEM_PROMPT] 与
 * [OUTPUT_JSON_SCHEMA] 拼进请求；模型输出必须经 [MemoryCandidateValidator] 落地。
 */
object MemoryExtractionSchema {

    /** 抽取系统提示词：要求模型选择动作并遵守防错规则。 */
    val SYSTEM_PROMPT = """
        你是 zhuli 的记忆抽取器。从给定的原始来源文本中抽取值得长期记住的个人信息。
        必须严格输出 JSON，不要输出解释。
        硬性规则：
        1. 每个候选必须选择一种动作：ADD/UPDATE/MERGE/CONFLICT/DELETE/REJECT/NO_MEMORY。
        2. 事实主体必须准确：原文“我哥哥是律师”的主体是哥哥（subjectName=哥哥），绝不是用户本人；
           只有明确说“我/本人”的内容才能把主体记为用户。
        3. 助手回答、系统提示词、工具日志和模型自己生成的文本不得作为用户事实的来源。
        4. 密码、API Key、Token、验证码、银行卡号、证件号、私钥不得抽取，直接 NO_MEMORY。
        5. 单次临时安排（“明天”“这次”“临时”）不是长期偏好，除非用户说“以后/一直/每次/记住”。
        6. 证据必须指向原始来源的 sourceId 与 sourceSegmentId；没有证据的候选不得抽取。
        7. 与已有事实冲突时选择 CONFLICT，不得自行覆盖。
        8. 同一事实多个候选用 MERGE；无价值内容用 REJECT 或 NO_MEMORY。
    """.trimIndent()

    /** 输出 JSON Schema（契约文本，lead 可按需转成 provider 的 schema 结构）。 */
    val OUTPUT_JSON_SCHEMA = """
        {
          "type": "object",
          "properties": {
            "candidates": {
              "type": "array",
              "items": {
                "type": "object",
                "properties": {
                  "action": {
                    "type": "string",
                    "enum": ["ADD", "UPDATE", "MERGE", "CONFLICT", "DELETE", "REJECT", "NO_MEMORY"]
                  },
                  "memoryType": {
                    "type": "string",
                    "enum": ["FACT", "PREFERENCE", "RELATION", "EVENT", "TASK", "PROJECT", "EXPERIENCE", "INSTRUCTION", "SKILL"]
                  },
                  "subjectEntityId": { "type": ["string", "null"] },
                  "subjectName": { "type": ["string", "null"] },
                  "predicate": { "type": "string" },
                  "value": { "type": "string" },
                  "qualifier": { "type": ["string", "null"] },
                  "scope": { "type": "string", "enum": ["GLOBAL", "PROJECT", "ENTITY"] },
                  "scopeRef": { "type": ["string", "null"] },
                  "confidence": { "type": "number", "minimum": 0, "maximum": 1 },
                  "evidenceRefs": {
                    "type": "array",
                    "items": {
                      "type": "object",
                      "properties": {
                        "sourceId": { "type": "string" },
                        "sourceSegmentId": { "type": ["string", "null"] },
                        "role": {
                          "type": "string",
                          "enum": ["USER_STATEMENT", "USER_CONFIRMATION", "USER_CORRECTION", "EXTERNAL_SOURCE", "ASSISTANT_STATEMENT", "SYSTEM_PROMPT", "TOOL_LOG", "MODEL_INFERENCE", "RULE_EXTRACTION"]
                        },
                        "excerpt": { "type": ["string", "null"] }
                      },
                      "required": ["sourceId", "role"]
                    }
                  },
                  "proposedBy": {
                    "type": "string",
                    "enum": ["USER_EXPLICIT", "USER_CONFIRMED", "EXTERNAL_DATA", "ASSISTANT_OUTPUT", "SYSTEM_PROMPT", "TOOL_OUTPUT", "MODEL_INFERENCE"]
                  }
                },
                "required": ["action", "memoryType", "predicate", "value", "confidence", "evidenceRefs"]
              }
            }
          },
          "required": ["candidates"]
        }
    """.trimIndent()

    /** 动作名是否合法（模型输出解析后的入口校验）。 */
    fun isValidAction(name: String): Boolean =
        MemoryAction.entries.any { it.name == name }

    /** 记忆类型名是否合法。 */
    fun isValidMemoryType(name: String): Boolean =
        MemoryType.entries.any { it.name == name }

    /** 作用域名是否合法。 */
    fun isValidScope(name: String): Boolean =
        MemoryScope.entries.any { it.name == name }

    /** 证据角色名是否合法。 */
    fun isValidEvidenceRole(name: String): Boolean =
        MemoryEvidenceRole.entries.any { it.name == name }
}
