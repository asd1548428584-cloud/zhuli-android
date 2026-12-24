package com.zhuli.assistant.core.data.repository

import com.zhuli.assistant.core.data.db.ConversationDao
import com.zhuli.assistant.core.data.db.ConversationEntity
import com.zhuli.assistant.core.data.db.MessageEntity
import java.util.UUID

object StoredRole {
    const val USER = "user"
    const val ASSISTANT = "assistant"
    const val SYSTEM = "system"
    const val TOOL = "tool"
}

object StoredMessageStatus {
    const val STREAMING = "STREAMING"
    const val COMPLETE = "COMPLETE"
    const val FAILED = "FAILED"
    const val CANCELLED = "CANCELLED"
    const val INTERRUPTED = "INTERRUPTED"
}

data class StoredConversation(
    val id: String,
    val title: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val providerId: String?,
    val modelId: String?,
)

data class StoredMessage(
    val id: String,
    val conversationId: String,
    val role: String,
    val content: String,
    val createdAt: Long,
    val status: String,
    val requestId: String?,
    val providerId: String?,
    val modelId: String?,
    val errorCode: String?,
)

/**
 * 聊天会话持久化。外部副作用没有（只写本机加密库）；流式过程中每次增量都保存 assistant 正文，
 * 进程被杀后由 [recoverInterrupted] 把 STREAMING 标成 INTERRUPTED 并保留已有部分。
 */
class ConversationRepository(
    private val dao: ConversationDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun recoverInterrupted(): Int = try {
        dao.markStreamingAs(StoredMessageStatus.INTERRUPTED, "PROCESS_RESTARTED")
    } catch (_: Exception) {
        0
    }

    suspend fun latest(): StoredConversation? = try {
        dao.latest()?.toStored()
    } catch (_: Exception) {
        null
    }

    suspend fun recent(limit: Int = 20): List<StoredConversation> = try {
        dao.recent(limit.coerceIn(1, 100)).map { it.toStored() }
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun get(id: String): StoredConversation? = try {
        dao.get(id)?.toStored()
    } catch (_: Exception) {
        null
    }

    /** 新建一段对话；没有消息时也可存在，标题由第一条用户消息写入。 */
    suspend fun startNew(now: Long = clock()): StoredConversation {
        val created = ConversationEntity(
            id = UUID.randomUUID().toString(),
            title = null,
            createdAt = now,
            updatedAt = now,
            providerId = null,
            modelId = null,
        )
        dao.upsert(created)
        return created.toStored()
    }

    suspend fun messages(conversationId: String): List<StoredMessage> = try {
        dao.messages(conversationId).map { it.toStored() }
    } catch (_: Exception) {
        emptyList()
    }

    suspend fun ensureActiveConversation(now: Long = clock()): StoredConversation {
        val existing = dao.latest()
        if (existing != null) return existing.toStored()
        val created = ConversationEntity(
            id = UUID.randomUUID().toString(),
            title = null,
            createdAt = now,
            updatedAt = now,
            providerId = null,
            modelId = null,
        )
        dao.upsert(created)
        return created.toStored()
    }

    suspend fun addUserMessage(conversationId: String, content: String, now: Long = clock()): StoredMessage {
        val message = MessageEntity(
            id = UUID.randomUUID().toString(),
            conversationId = conversationId,
            role = StoredRole.USER,
            content = content,
            createdAt = now,
            status = StoredMessageStatus.COMPLETE,
            requestId = null,
            providerId = null,
            modelId = null,
            errorCode = null,
        )
        dao.upsertMessage(message)
        return message.toStored()
    }

    suspend fun addAssistantPlaceholder(
        conversationId: String,
        requestId: String,
        providerId: String,
        modelId: String,
        now: Long = clock(),
    ): StoredMessage {
        val message = MessageEntity(
            id = UUID.randomUUID().toString(),
            conversationId = conversationId,
            role = StoredRole.ASSISTANT,
            content = "",
            createdAt = now,
            status = StoredMessageStatus.STREAMING,
            requestId = requestId,
            providerId = providerId,
            modelId = modelId,
            errorCode = null,
        )
        dao.upsertMessage(message)
        return message.toStored()
    }

    suspend fun updateAssistantMessage(
        messageId: String,
        content: String,
        status: String,
        errorCode: String? = null,
    ) {
        val existing = dao.getMessage(messageId) ?: return
        dao.upsertMessage(existing.copy(content = content, status = status, errorCode = errorCode))
    }

    suspend fun touchConversation(
        conversationId: String,
        titleCandidate: String?,
        updatedAt: Long,
        providerId: String?,
        modelId: String?,
    ) {
        val existing = dao.get(conversationId) ?: return
        val title = existing.title ?: titleCandidate?.trim()?.takeIf { it.isNotEmpty() }?.let {
            if (it.length > 60) it.take(60) else it
        }
        dao.upsert(
            existing.copy(
                title = title,
                updatedAt = maxOf(existing.updatedAt, updatedAt),
                providerId = providerId ?: existing.providerId,
                modelId = modelId ?: existing.modelId,
            ),
        )
    }

    private fun ConversationEntity.toStored(): StoredConversation = StoredConversation(
        id = id,
        title = title,
        createdAt = createdAt,
        updatedAt = updatedAt,
        providerId = providerId,
        modelId = modelId,
    )

    private fun MessageEntity.toStored(): StoredMessage = StoredMessage(
        id = id,
        conversationId = conversationId,
        role = role,
        content = content,
        createdAt = createdAt,
        status = status,
        requestId = requestId,
        providerId = providerId,
        modelId = modelId,
        errorCode = errorCode,
    )
}
