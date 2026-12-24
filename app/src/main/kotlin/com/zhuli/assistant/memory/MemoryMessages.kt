package com.zhuli.assistant.memory

/**
 * 记忆域固定错误码 → 中文说明（纯函数，便于 JVM 测试与 UI 共用）。
 * 不包含任何正文或密钥。
 */
object MemoryMessages {

    fun extractionCode(code: String): String = when (code) {
        MemoryExtractionService.CODE_OK -> "抽取完成"
        MemoryExtractionService.CODE_PROVIDER_NOT_CONFIGURED -> "尚未配置 AI Provider，抽取不可用；请到「设置」填写"
        MemoryExtractionService.CODE_API_KEY_MISSING -> "尚未保存 API Key，抽取不可用；请到「设置」填写"
        MemoryExtractionService.CODE_SOURCE_NOT_FOUND -> "来源不存在或已删除"
        MemoryExtractionService.CODE_DAILY_LIMIT_REACHED -> "已达每日 API 预算上限，本地暂停抽取"
        MemoryExtractionService.CODE_MONTHLY_LIMIT_REACHED -> "已达每月 API 预算上限，本地暂停抽取"
        MemoryExtractionService.CODE_PER_TASK_LIMIT_REACHED -> "已达单任务模型调用上限"
        MemoryExtractionService.CODE_API_PROCESSING_NOT_ALLOWED ->
            "该来源的「允许云端 API 处理」已关闭，未发送任何内容；请在设置的数据来源中开启后再试"
        MemoryExtractionService.CODE_PRIVACY_BLOCKED -> "本地隐私门已阻断：来源含密码、验证码、API Key 等硬红线内容"
        MemoryExtractionParser.CODE_INVALID_MODEL_OUTPUT -> "模型输出不是合法的结构化 JSON，未写入任何记忆"
        else -> "抽取失败：$code"
    }

    fun indexCode(code: String): String = when (code) {
        EmbeddingIndexService.CODE_OK -> "Embedding 索引重建完成"
        EmbeddingIndexService.CODE_NO_FACTS -> "还没有 ACTIVE 事实可索引"
        EmbeddingIndexService.CODE_PROVIDER_NOT_CONFIGURED -> "尚未配置 AI Provider，索引不可用"
        EmbeddingIndexService.CODE_API_KEY_MISSING -> "尚未保存 API Key，索引不可用"
        EmbeddingIndexService.CODE_EMBEDDING_FAILED -> "Embedding 服务调用失败，记忆与旧向量均保留"
        else -> "索引失败：$code"
    }

    fun retrievalEmpty(): String = "没有检索到相关记忆（可能还没有记忆，或关键词不匹配）"

    fun sensitiveRejected(): String = "包含敏感值（密码/验证码/证件号等），已拒绝保存"
}
