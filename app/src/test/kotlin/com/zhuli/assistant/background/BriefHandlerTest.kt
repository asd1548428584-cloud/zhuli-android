package com.zhuli.assistant.background

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.learning.BriefHistoryEntry
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * 定时简报 handler（R-04）JVM 单测：
 * - 成功路径返回 Success 且确实 append；
 * - append/加密/落盘任何异常返回固定错误码 BRIEF_HISTORY_WRITE_FAILED（非 Success）；
 * - 生成失败返回固定错误码 BRIEF_GENERATE_FAILED，且不进入落盘阶段；
 * - 返回值（错误码）不含正文/路径/异常 message。
 *
 * 通过 [AppJobHandlers.runBriefJob] 注入 compose / appendHistory，不依赖 Android Context。
 */
class BriefHandlerTest {

    private class RecordingReporter : BackgroundRuntime.JobProgressReporter {
        val reports = mutableListOf<List<Any?>>()
        override suspend fun report(current: Int, total: Int, cursor: String?) {
            reports += listOf(current, total, cursor)
        }
    }

    @Test
    fun successPathReturnsSuccessAndActuallyAppends() = runTest {
        val appended = mutableListOf<BriefHistoryEntry>()
        val reporter = RecordingReporter()

        val result = AppJobHandlers.runBriefJob(
            weekly = false,
            compose = { "zhuli 今日简报" },
            appendHistory = { appended += it },
            reporter = reporter,
        )

        assertThat(result is BackgroundRuntime.JobResult.Success).isTrue()
        assertThat(appended).hasSize(1)
        val entry = appended.single()
        assertThat(entry.kind).isEqualTo("DAILY")
        assertThat(entry.text).isEqualTo("zhuli 今日简报")
        assertThat(entry.source).isEqualTo("LOCAL_FALLBACK")
        assertThat(entry.label).isEqualTo("定时生成（本地模板）")
        assertThat(reporter.reports).containsExactly(
            listOf(0, 1, null),
            listOf(1, 1, null),
        )
    }

    @Test
    fun weeklySuccessPathUsesWeeklyKind() = runTest {
        val appended = mutableListOf<BriefHistoryEntry>()

        val result = AppJobHandlers.runBriefJob(
            weekly = true,
            compose = { "zhuli 每周回顾" },
            appendHistory = { appended += it },
            reporter = RecordingReporter(),
        )

        assertThat(result is BackgroundRuntime.JobResult.Success).isTrue()
        assertThat(appended.single().kind).isEqualTo("WEEKLY")
    }

    @Test
    fun appendFailureReturnsFixedRetryCodeWithoutLeakingDetails() = runTest {
        val reporter = RecordingReporter()
        // 异常 message 内含正文与绝对路径：必须全部被丢弃，不能进入返回值。
        val secretBody = "用户机密正文内容"
        val secretPath = "/data/user/0/com.zhuli.app/files/brief-history.json"

        val result = AppJobHandlers.runBriefJob(
            weekly = false,
            compose = { "$secretBody 的日报" },
            appendHistory = {
                throw java.io.IOException("write failed: $secretPath (body=$secretBody)")
            },
            reporter = reporter,
        )

        assertThat(result is BackgroundRuntime.JobResult.Success).isFalse()
        val retry = result as BackgroundRuntime.JobResult.RetryWait
        assertThat(retry.code).isEqualTo(AppJobHandlers.BRIEF_HISTORY_WRITE_FAILED)
        assertThat(retry.code).isEqualTo("BRIEF_HISTORY_WRITE_FAILED")
        // 错误码不得包含正文、路径或异常 message。
        assertThat(retry.code).doesNotContain(secretBody)
        assertThat(retry.code).doesNotContain(secretPath)
        assertThat(retry.code).doesNotContain("write failed")
        assertThat(reporter.reports).containsExactly(listOf(0, 1, null), listOf(1, 1, null))
    }

    @Test
    fun appendRuntimeExceptionAlsoReturnsFixedCode() = runTest {
        val result = AppJobHandlers.runBriefJob(
            weekly = true,
            compose = { "周报正文" },
            appendHistory = { throw IllegalStateException("keystore boom") },
            reporter = RecordingReporter(),
        )

        val retry = result as BackgroundRuntime.JobResult.RetryWait
        assertThat(retry.code).isEqualTo(AppJobHandlers.BRIEF_HISTORY_WRITE_FAILED)
        assertThat(retry.code).doesNotContain("keystore boom")
    }

    @Test
    fun composeFailureReturnsFixedCodeAndSkipsAppend() = runTest {
        var appended = false

        val result = AppJobHandlers.runBriefJob(
            weekly = false,
            compose = { throw IllegalStateException("collect failed with sensitive detail") },
            appendHistory = { appended = true },
            reporter = RecordingReporter(),
        )

        assertThat(result is BackgroundRuntime.JobResult.Success).isFalse()
        val retry = result as BackgroundRuntime.JobResult.RetryWait
        assertThat(retry.code).isEqualTo(AppJobHandlers.BRIEF_GENERATE_FAILED)
        assertThat(retry.code).isEqualTo("BRIEF_GENERATE_FAILED")
        assertThat(retry.code).doesNotContain("sensitive detail")
        // 生成失败时不得进入落盘阶段，也不得假成功。
        assertThat(appended).isFalse()
    }
}