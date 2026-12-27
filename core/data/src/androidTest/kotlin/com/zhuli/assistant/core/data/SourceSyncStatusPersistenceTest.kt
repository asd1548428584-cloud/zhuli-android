package com.zhuli.assistant.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.db.ZhuliDatabase
import com.zhuli.assistant.core.data.repository.SourceSyncStatusRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SourceSyncStatusPersistenceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: ZhuliDatabase
    private lateinit var repo: SourceSyncStatusRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, ZhuliDatabase::class.java).allowMainThreadQueries().build()
        repo = SourceSyncStatusRepository(db.settingsDao(), clock = { 1_800_000_000_000L })
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun recordsLastAttemptAndPreservesLastSuccessAcrossFailure() = runBlocking {
        val first = repo.record("CALENDAR", "SYNC_OK", created = 2, success = true)
        assertThat(first).isNotNull()
        assertThat(first!!.lastAttemptAt).isEqualTo(1_800_000_000_000L)
        assertThat(first.lastSuccessAt).isEqualTo(1_800_000_000_000L)
        assertThat(first.lastSuccessCreated).isEqualTo(2)
        assertThat(repo.read("CALENDAR")).isEqualTo(first)
        assertThat(repo.all(listOf("CALENDAR", "CONTACTS")).keys).containsExactly("CALENDAR")

        val failed = repo.record("CALENDAR", "PERMISSION_REQUIRED", created = 0, success = false)
        assertThat(failed).isNotNull()
        assertThat(failed!!.lastCode).isEqualTo("PERMISSION_REQUIRED")
        assertThat(failed.lastSuccessAt).isEqualTo(first.lastSuccessAt)
        assertThat(failed.lastSuccessCreated).isEqualTo(2)
        assertThat(repo.read("CALENDAR")).isEqualTo(failed)
    }
}
