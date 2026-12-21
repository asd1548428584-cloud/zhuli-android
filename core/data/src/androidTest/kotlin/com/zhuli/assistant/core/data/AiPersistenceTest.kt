package com.zhuli.assistant.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.ai.BudgetPeriods
import com.zhuli.assistant.core.ai.ProviderConfig
import com.zhuli.assistant.core.data.db.ZhuliDatabase
import com.zhuli.assistant.core.data.repository.ConversationRepository
import com.zhuli.assistant.core.data.repository.ProviderRepository
import com.zhuli.assistant.core.data.repository.ProviderSaveResult
import com.zhuli.assistant.core.data.repository.StoredMessageStatus
import com.zhuli.assistant.core.data.repository.StoredRole
import com.zhuli.assistant.core.data.repository.UsageRepository
import com.zhuli.assistant.core.model.secret.SecretStore
import com.zhuli.assistant.core.model.secret.SecretStoreError
import com.zhuli.assistant.core.model.secret.SecretStoreOutcome
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class AiPersistenceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: ZhuliDatabase

    private class FakeSecretStore : SecretStore {
        val values = HashMap<String, String>()
        override fun put(alias: String, value: String): SecretStoreOutcome<Unit> {
            if (alias == "force.fail") return SecretStoreOutcome.Failed(SecretStoreError.STORAGE_FAILURE)
            values[alias] = value
            return SecretStoreOutcome.Ok(Unit)
        }

        override fun get(alias: String): SecretStoreOutcome<String?> = SecretStoreOutcome.Ok(values[alias])

        override fun delete(alias: String): SecretStoreOutcome<Unit> {
            values.remove(alias)
            return SecretStoreOutcome.Ok(Unit)
        }
    }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, ZhuliDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun providerRepositoryNeverStoresApiKeyInConfigTable() = runBlocking {
        val secret = FakeSecretStore()
        val repo = ProviderRepository(db.providerDao(), secret, clock = { 1000L })
        val config = ProviderConfig(
            displayName = "mock",
            baseUrl = "https://api.example.com/v1",
            modelId = "model-a",
            inputPriceMicrosPerMillionTokens = 2_000_000,
            outputPriceMicrosPerMillionTokens = 8_000_000,
        )
        assertThat(repo.save(config, "unit-test-api-key")).isInstanceOf(ProviderSaveResult.Accepted::class.java)
        assertThat(repo.find("default")?.modelId).isEqualTo("model-a")
        assertThat(secret.values).containsKey("provider.default.api_key")
        assertThat(repo.apiKey("default")).isEqualTo(SecretStoreOutcome.Ok("unit-test-api-key"))

        val columns = mutableListOf<String>()
        db.openHelper.readableDatabase.query("PRAGMA table_info(provider_config)").use { cursor ->
            val nameIndex = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) columns += cursor.getString(nameIndex)
        }
        assertThat(columns).doesNotContain("apiKey")
        assertThat(columns).doesNotContain("api_key")
        assertThat(columns).contains("modelId")

        // Updating without a key keeps the old encrypted key; new provider without key is rejected.
        assertThat(repo.save(config.copy(modelId = "model-b"), apiKey = null))
            .isInstanceOf(ProviderSaveResult.Accepted::class.java)
        assertThat(repo.apiKey("default")).isEqualTo(SecretStoreOutcome.Ok("unit-test-api-key"))
        val missing = repo.save(config.copy(id = "second"), apiKey = null)
        assertThat(missing).isEqualTo(ProviderSaveResult.Rejected("API_KEY_REQUIRED"))
    }

    @Test
    fun conversationRepositoryPersistsStreamingAndRecoversInterrupted() = runBlocking {
        val repo = ConversationRepository(db.conversationDao())
        val conversation = repo.ensureActiveConversation(1_000L)
        val user = repo.addUserMessage(conversation.id, "帮我查一下", 1_001L)
        val assistant = repo.addAssistantPlaceholder(conversation.id, "req-1", "default", "model", 1_002L)
        repo.updateAssistantMessage(assistant.id, "部分回复", StoredMessageStatus.STREAMING)
        repo.touchConversation(conversation.id, "帮我查一下", 1_003L, "default", "model")

        val before = repo.messages(conversation.id)
        assertThat(before.map { it.role }).containsExactly(StoredRole.USER, StoredRole.ASSISTANT).inOrder()
        assertThat(before.last().content).isEqualTo("部分回复")
        assertThat(before.last().status).isEqualTo(StoredMessageStatus.STREAMING)

        assertThat(repo.recoverInterrupted()).isEqualTo(1)
        val after = repo.messages(conversation.id)
        assertThat(after.last().status).isEqualTo(StoredMessageStatus.INTERRUPTED)
        assertThat(after.last().errorCode).isEqualTo("PROCESS_RESTARTED")
        assertThat(after.last().content).isEqualTo("部分回复")
        assertThat(repo.latest()?.title).isEqualTo("帮我查一下")
        assertThat(after.first().id).isEqualTo(user.id)
    }

    @Test
    fun usageRepositorySummarizesCostWithinLocalPeriods() = runBlocking {
        val repo = UsageRepository(db.apiUsageDao())
        val zone = ZoneId.of("UTC")
        val now = Instant.parse("2026-12-21T12:00:00Z").toEpochMilli()
        val today = Instant.parse("2026-12-21T08:00:00Z").toEpochMilli()
        val yesterday = Instant.parse("2026-12-20T08:00:00Z").toEpochMilli()
        val earlierThisMonth = Instant.parse("2026-12-02T08:00:00Z").toEpochMilli()
        val lastMonth = Instant.parse("2026-11-30T23:00:00Z").toEpochMilli()
        suspend fun add(id: String, at: Long, cost: Long, success: Boolean = true) {
            repo.record(
                requestId = id, providerId = "default", modelId = "model", purpose = "CHAT",
                inputTokens = 10, outputTokens = 5, totalTokens = 15,
                estimatedCostMicros = cost, usageEstimated = false, success = success,
                retryCount = 0, latencyMs = 100, errorCode = null, requestedAt = at,
            )
        }
        add("today-1", today, 1_500_000)
        add("today-2", today + 1000, 2_500_000)
        add("yesterday", yesterday, 10_000_000)
        add("this-month", earlierThisMonth, 3_000_000)
        add("last-month", lastMonth, 7_000_000)

        val summary = repo.summary(now, zone)
        assertThat(summary.todayCostMicros).isEqualTo(4_000_000)
        // Yesterday, today and Dec 2 are all in the same month: 10M + 4M + 3M.
        assertThat(summary.monthCostMicros).isEqualTo(17_000_000)
        assertThat(summary.todayRequests).isEqualTo(2)
        assertThat(summary.monthRequests).isEqualTo(4)
        assertThat(summary.totalRequests).isEqualTo(5)

        val dayStart = BudgetPeriods.startOfDayMillis(now, zone)
        val dayEnd = BudgetPeriods.startOfNextDayMillis(now, zone)
        assertThat(repo.spentBetween(dayStart, dayEnd)).isEqualTo(4_000_000)
        assertThat(repo.recent(1).single().requestId).isEqualTo("today-2")
    }
}
