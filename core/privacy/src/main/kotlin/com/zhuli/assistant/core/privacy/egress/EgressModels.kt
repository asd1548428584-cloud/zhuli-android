package com.zhuli.assistant.core.privacy.egress

import com.zhuli.assistant.core.model.policy.DataClass

/**
 * 出网用途（V1.4 §6.4）。每一次出网都必须声明用途并落在用户授权范围内。
 */
enum class EgressPurpose {
    CHAT,
    MEMORY_EXTRACT,
    PLAN,
    VERIFY,
    EMBEDDING,
    CONNECTION_TEST,
    CLASSIFY,
    VISION,
    SPEECH_TO_TEXT,
    TEXT_TO_SPEECH,
    /** 生成每日/每周简报。 */
    BRIEF,
    /** 联网搜索（查询词与搜索结果摘要送入模型）。 */
    WEB_SEARCH,
    /** 阅读分享/输入的网页内容并送入模型。 */
    PAGE_READ,
}

/**
 * 用户对某次出网的授权。只保存用途集合与二进制上传开关，不保存任何正文。
 * allowBinaryUpload 为 true 时附件/媒体部件可以出网，但二进制内容无法文本脱敏，
 * 网关只记录 attachmentCount 元数据，不扫描也不改写二进制本身。
 */
data class EgressConsent(
    val allowedPurposes: Set<EgressPurpose> = emptySet(),
    val allowBinaryUpload: Boolean = false,
)

/** 出网附件的元数据（只允许元数据，不允许携带二进制内容）。 */
data class OutboundAttachment(
    val name: String,
    val mediaType: String,
    val sizeBytes: Long,
)

/**
 * 一次出网的授权选项。默认无任何授权：未传 egress 的调用方会被网关 fail-closed 阻断。
 */
data class EgressRequestOptions(
    val purpose: EgressPurpose = EgressPurpose.CHAT,
    val consent: EgressConsent = EgressConsent(),
    val sourceIds: Set<String> = emptySet(),
    val dataClass: DataClass = DataClass.D1_NORMAL_PERSONAL,
    val attachments: List<OutboundAttachment> = emptyList(),
)

/** 出网 payload 的结构族。网关只严格承认下列三种，其他一律 [EgressBlockCode.UNSUPPORTED_SCHEMA]。 */
enum class PayloadSchema {
    OPENAI_CHAT_COMPLETIONS,
    OPENAI_EMBEDDINGS,
    EMPTY_BODY,
}

/**
 * 网关的唯一入口请求：[payloadJson] 是即将发出的最终完整请求体（JSON 文本）。
 * 网关会重新解析、校验、扫描并返回脱敏后的文本，调用方必须以返回值作为真正的请求体。
 */
data class OutboundRequest(
    val requestId: String,
    val providerId: String,
    val modelId: String,
    val payloadJson: String,
    val schema: PayloadSchema,
    val options: EgressRequestOptions,
)

/** 阻断原因码。命中即整轮阻断，不做自动降级或脱敏后放行。 */
enum class EgressBlockCode {
    /** consent 存在但授权用途集合里没有该 purpose。 */
    PURPOSE_NOT_ALLOWED,

    /** consent 为空集：完全未授权。 */
    CONSENT_MISSING,

    /** payload 字节数超过上限。 */
    PAYLOAD_TOO_LARGE,

    /** payload 不是严格合法的 JSON。 */
    PAYLOAD_UNREADABLE,

    /** 结构不符合已知 schema：未知/匿名结构、未知顶层字段、缺必填字段、类型错误。 */
    UNKNOWN_PAYLOAD_SHAPE,

    /** 命中硬红线：密码、验证码、API Key、Token、Cookie、私钥、完整卡号/证件号等。 */
    HARD_REDLINE_DETECTED,

    /** 携带二进制内容（附件或媒体部件）但用户未授权二进制上传。 */
    BINARY_NOT_CONSENTED,

    /** 不支持的 payload schema。 */
    UNSUPPORTED_SCHEMA,
}

/**
 * 不含正文的审计摘要（V1.4 §6.4 第 6 条）。
 * 任何字段都不得携带消息原文、秘密值或模型正文。
 */
data class EgressAuditSummary(
    val requestId: String,
    val providerId: String,
    val modelId: String,
    val purpose: EgressPurpose,
    val dataClass: DataClass,
    val sourceIds: Set<String>,
    val schema: PayloadSchema,
    val scannedStringFields: Int,
    val redactedStringFields: Int,
    val scannedBytes: Long,
    val attachmentCount: Int,
    val allowed: Boolean,
    val blockedReason: String?,
)

sealed interface EgressDecision {
    /** 本次（允许或阻断）审计摘要；绝不含正文/密钥。 */
    val audit: EgressAuditSummary

    /** 放行的 payload（已脱敏、结构仍合法），调用方必须把它作为真正的请求体发送。 */
    data class Allowed(
        val sanitizedPayloadJson: String,
        override val audit: EgressAuditSummary,
    ) : EgressDecision

    /** 阻断。audit.allowed=false 且 blockedReason=原因码名。 */
    data class Blocked(
        val code: EgressBlockCode,
        override val audit: EgressAuditSummary,
    ) : EgressDecision
}
