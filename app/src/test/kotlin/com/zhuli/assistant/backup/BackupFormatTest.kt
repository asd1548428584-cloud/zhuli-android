package com.zhuli.assistant.backup

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** 纯 JVM 备份命名/哈希 helper 测试。 */
class BackupFormatTest {

    @Test
    fun defaultFileName_hasPrefixAndSuffix() {
        val name = BackupFormat.defaultFileName(1_700_000_000_000L)
        assertThat(name).startsWith("zhuli-backup-")
        assertThat(name).endsWith(".zlb")
        assertThat(name).contains("zhuli-backup-")
    }

    @Test
    fun formatStamp_matchesPattern() {
        val stamp = BackupFormat.formatStamp(1_700_000_000_000L)
        assertThat(stamp).hasLength(15)
        assertThat(Regex("\\d{8}-\\d{6}").matches(stamp)).isTrue()
    }

    @Test
    fun sha256Hex_knownValue() {
        val digest = BackupFormat.sha256Hex("abc".toByteArray())
        assertThat(digest).isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    }

    @Test
    fun formatVersion_isOne() {
        assertThat(BackupFormat.FORMAT_VERSION).isEqualTo(1)
    }
}
