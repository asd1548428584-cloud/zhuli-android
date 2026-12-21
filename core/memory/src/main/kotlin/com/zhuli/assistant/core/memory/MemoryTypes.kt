package com.zhuli.assistant.core.memory

/**
 * A4/A5 记忆领域规则（纯 JVM，不依赖 Room/SQLite/Android/UI）。
 *
 * 规格依据：V1.4 §7（7.1–7.7）、A4（记忆模型与候选抽取）、A5（检索与记忆维护）、
 * A9（自动经验学习）、§15.2 Memory 必测场景、§26.3 自动经验学习。
 *
 * 本包只实现确定性规则：候选校验、去重、冲突裁决、修订计划、排序、经验学习阈值。
 * 模型抽取提示词/JSON Schema 见 [MemoryExtractionSchema]；向量相似度由调用方注入。
 */

/** 记忆抽取动作（§7.3）。每个候选必须由模型明确选择一种动作。 */
enum class MemoryAction {
    /** 新事实。 */
    ADD,
    /** 同一事实槽位的值变化。 */
    UPDATE,
    /** 多个候选是同一事实。 */
    MERGE,
    /** 与已有事实不一致，不能自动覆盖。 */
    CONFLICT,
    /** 删除建议，执行前确认适用范围。 */
    DELETE,
    /** 没有价值或质量不足。 */
    REJECT,
    /** 当前内容不应形成长期记忆。 */
    NO_MEMORY,
}

/** 记忆类型（§7.2 逻辑实体的领域分类）。 */
enum class MemoryType {
    FACT,
    PREFERENCE,
    RELATION,
    EVENT,
    TASK,
    PROJECT,
    EXPERIENCE,
    INSTRUCTION,
    SKILL,
}

/** 记忆状态（§7.1）。 */
enum class MemoryStatus {
    /** 待用户确认的候选。 */
    CANDIDATE,
    /** 当前有效。 */
    ACTIVE,
    /** 被更新/纠正后的新值取代。 */
    SUPERSEDED,
    /** 已删除。 */
    DELETED,
    /** 用户/系统拒绝。 */
    REJECTED,
    /** 超过有效期。 */
    EXPIRED,
}

/**
 * 记忆作用域（§7.2 scope）。
 * [scopeKey] 是稳定的机器键；[scopeRef] 在候选/事实上携带项目 ID 或实体 ID。
 */
enum class MemoryScope(val scopeKey: String) {
    GLOBAL("global"),
    PROJECT("project"),
    ENTITY("entity"),
}

/** 原始来源的信任级别。 */
enum class SourceTrust {
    /** 用户明确陈述。 */
    USER_EXPLICIT,
    /** 用户对候选/事实的明确确认。 */
    USER_CONFIRMED,
    /** 外部数据源（通知、分享、文件等）。 */
    EXTERNAL_DATA,
    /** 规则确定性抽取（非模型）。 */
    RULE_EXTRACTION,
    /** 模型基于外部来源的推断。 */
    MODEL_INFERENCE,
    /** 助手生成的回答。 */
    ASSISTANT_OUTPUT,
    /** 系统提示词。 */
    SYSTEM_PROMPT,
    /** 工具日志/工具结果。 */
    TOOL_OUTPUT,
}

/** 证据角色：谁在什么来源上说了什么。 */
enum class MemoryEvidenceRole {
    USER_STATEMENT,
    USER_CONFIRMATION,
    USER_CORRECTION,
    EXTERNAL_SOURCE,
    ASSISTANT_STATEMENT,
    SYSTEM_PROMPT,
    TOOL_LOG,
    MODEL_INFERENCE,
    RULE_EXTRACTION,
}

/** 事实依据（§7.1 “它是用户明确陈述、用户确认、外部来源、模型推断还是规则抽取”）。 */
enum class MemoryBasis {
    USER_EXPLICIT,
    USER_CONFIRMED,
    USER_CORRECTION,
    EXTERNAL_SOURCE,
    MODEL_INFERENCE,
    RULE_EXTRACTION,
}

/** 修订变更类型（§7.2 MemoryRevision.changeKind）。 */
enum class MemoryChangeKind {
    ADD,
    UPDATE,
    MERGE,
    SUPERSEDE,
    DELETE,
    REJECT,
    RESTORE,
    NO_CHANGE,
}

/** 冲突裁决后的计划动作（lead 接入 Room 写入时按此执行）。 */
enum class MemoryPlanAction {
    /** 新增 ACTIVE 事实。 */
    ADD_NEW,
    /** 旧值 SUPERSEDED + 新值 ACTIVE（保留 revision 链）。 */
    UPDATE_EXISTING,
    /** 冲突待定，等待用户裁决。 */
    CONFLICT_PENDING_USER,
    /** 删除并写墓碑。 */
    DELETE,
    /** 拒绝候选。 */
    REJECT,
    /** 无需动作。 */
    NOOP,
    /** 用户确认后从墓碑恢复。 */
    RESTORE_AFTER_USER_CONFIRM,
}

/** 候选被拒绝的原因（校验器输出）。 */
enum class MemoryRejectReason {
    /** 没有任何来源证据。 */
    NO_EVIDENCE,
    /** 证据来源不可回溯（不在可回溯来源集合内）。 */
    EVIDENCE_NOT_TRACEABLE,
    /** 助手回答/系统提示词/工具日志/模型生成文本不能直接成为用户事实来源。 */
    PROVENANCE_FORBIDDEN,
    /** 主体归属错误（如“我哥哥是律师”记为“用户是律师”）。 */
    SUBJECT_MISMATCH,
    /** 敏感值不得进入长期记忆。 */
    SENSITIVE_NOT_MEMORIZED,
    /** 置信度非法或过高。 */
    INVALID_CONFIDENCE,
    /** 命中墓碑，自动抽取不能悄悄复活。 */
    TOMBSTONED,
    /** 单次临时安排不应默认为长期偏好。 */
    TEMPORARY_NOT_LONG_TERM,
    /** 动作不合法。 */
    INVALID_ACTION,
    /** 缺少主体。 */
    MISSING_SUBJECT,
    /** 缺少谓词。 */
    MISSING_PREDICATE,
    /** 值为空。 */
    INVALID_VALUE,
    /** DELETE 必须有用户证据。 */
    DELETE_REQUIRES_USER,
    /** 质量不足。 */
    LOW_VALUE,
    /** 模型声明 NO_MEMORY，不入库。 */
    NO_MEMORY_DECLARED,
    /** UPDATE/MERGE/CONFLICT/DELETE 找不到匹配的 ACTIVE 事实。 */
    NO_MATCHING_FACT,
}

/** 经验学习决策（A9 / §7.7 自动学习规则）。 */
enum class ExperienceDecision {
    /** 丢弃，不形成经验。 */
    IGNORE,
    /** 保留候选继续观察。 */
    KEEP_CANDIDATE,
    /** 达到阈值，自动保存为可复用经验/常用指令。 */
    PROMOTE,
    /** 需要用户复核/修订。 */
    NEEDS_REVIEW,
}
