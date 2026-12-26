package com.zhuli.assistant.backup

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.zhuli.assistant.ZhuliApplication
import com.zhuli.assistant.core.data.repository.SettingWriteResult
import com.zhuli.assistant.di.AppContainer
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P9/A11：真实加密数据库上的备份导出 → 预览 → 未确认/错口令拒绝 → 确认恢复。
 *
 * 用用户可配置的 `appearance.theme` 作为恢复标记，不接触真实 API Key（备份本身也不含密钥）。
 */
@RunWith(AndroidJUnit4::class)
class BackupRoundTripInstrumentedTest {
    @Test
    fun exportPreviewAndConfirmedRestoreRoundTrip() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<ZhuliApplication>()
        val handle = when (val outcome = app.container.current() ?: app.container.bootstrap()) {
            is AppContainer.BootOutcome.Ready -> outcome.handle
            is AppContainer.BootOutcome.Blocked -> {
                fail("bootstrap blocked: ${outcome.code}")
                throw AssertionError("unreachable")
            }
        }

        val previous = handle.settings.read("appearance.theme")
        val password = "backup-test-pass-123".toCharArray()
        val exportFile = File(app.cacheDir, "backup-roundtrip-${System.nanoTime()}.zlb")
        try {
            assertTrue(
                handle.settings.write("appearance.theme", "DARK") is SettingWriteResult.Accepted,
            )
            val exported = BackupService(app).exportSnapshot(handle, password, exportFile)
            assertTrue("export failed: $exported", exported is BackupExportResult.Success)
            assertTrue(exportFile.length() > 0L)
            val container = exportFile.readBytes()

            val preview = BackupService(app).previewImport(handle, container, password)
            assertTrue("preview failed: $preview", preview is BackupPreviewResult.Success)
            val previewSuccess = preview as BackupPreviewResult.Success
            assertTrue(previewSuccess.preview.tableCount > 0)
            assertTrue(previewSuccess.preview.rowCount > 0)
            assertTrue(previewSuccess.preview.schemaMatches)
            assertTrue(previewSuccess.preview.tableNames.contains("setting_value"))
            assertTrue(previewSuccess.preview.tableNames.contains("memory_embedding"))

            // 导出后修改数据，确认恢复会把标记值带回备份时点。
            assertTrue(
                handle.settings.write("appearance.theme", "LIGHT") is SettingWriteResult.Accepted,
            )
            assertEquals("LIGHT", handle.settings.read("appearance.theme"))

            // 未确认不得触库。
            val notConfirmed = BackupService(app).restoreSnapshot(
                handle = handle,
                containerBytes = container,
                password = password,
                confirmed = false,
            )
            assertEquals(
                BackupRestoreResult.Failed("BACKUP_RESTORE_NOT_CONFIRMED"),
                notConfirmed,
            )
            assertEquals("LIGHT", handle.settings.read("appearance.theme"))

            // 错口令必须拒绝且不改库。
            val wrongPassword = BackupService(app).restoreSnapshot(
                handle = handle,
                containerBytes = container,
                password = "wrong-pass-123".toCharArray(),
                confirmed = true,
            )
            assertEquals(
                BackupRestoreResult.Failed("BACKUP_DECRYPT_FAILED"),
                wrongPassword,
            )
            assertEquals("LIGHT", handle.settings.read("appearance.theme"))

            // 确认恢复：真实库应回到 DARK，并返回 RequiresRestart（UI 层提示重启刷新）。
            val restored = BackupService(app).restoreSnapshot(
                handle = handle,
                containerBytes = container,
                password = password,
                confirmed = true,
            )
            assertEquals(BackupRestoreResult.RequiresRestart, restored)
            assertEquals("DARK", handle.settings.read("appearance.theme"))
        } finally {
            exportFile.delete()
            if (previous != null) {
                handle.settings.write("appearance.theme", previous)
            } else {
                handle.settings.reset("appearance.theme")
            }
        }
    }
}
