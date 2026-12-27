package com.zhuli.assistant.core.model.source

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SourceSyncStatusCodecTest {
    @Test
    fun roundTripsSuccessfulAndFailedStatus() {
        val success = SourceSyncStatus(
            lastAttemptAt = 1_800_000_000_000L,
            lastCode = "SYNC_OK",
            lastCreated = 3,
            lastSuccessAt = 1_800_000_000_000L,
            lastSuccessCreated = 3,
        )
        assertThat(SourceSyncStatusCodec.decode(SourceSyncStatusCodec.encode(success))).isEqualTo(success)

        val failureAfterSuccess = SourceSyncStatus(
            lastAttemptAt = 1_800_000_060_000L,
            lastCode = "PERMISSION_REQUIRED",
            lastCreated = 0,
            lastSuccessAt = 1_800_000_000_000L,
            lastSuccessCreated = 3,
        )
        assertThat(SourceSyncStatusCodec.decode(SourceSyncStatusCodec.encode(failureAfterSuccess)))
            .isEqualTo(failureAfterSuccess)
    }

    @Test
    fun rejectsMalformedOrUnsafeEncodedStatus() {
        assertThat(SourceSyncStatusCodec.decode(null)).isNull()
        assertThat(SourceSyncStatusCodec.decode("bad")).isNull()
        assertThat(SourceSyncStatusCodec.decode("-1|SYNC_OK|0|-1|0")).isNull()
        assertThat(SourceSyncStatusCodec.decode("1|bad code|0|-1|0")).isNull()
        assertThat(SourceSyncStatusCodec.decode("1|SYNC_OK|-2|-1|0")).isNull()
        assertThat(SourceSyncStatusCodec.decode("1|SYNC_FAILED|0|no|0")).isNull()
    }

    @Test
    fun onlyOkAndEmptyAreSuccessCodes() {
        assertThat(SourceSyncStatusCodec.isSuccessCode("SYNC_OK")).isTrue()
        assertThat(SourceSyncStatusCodec.isSuccessCode("SYNC_EMPTY")).isTrue()
        assertThat(SourceSyncStatusCodec.isSuccessCode("PERMISSION_REQUIRED")).isFalse()
        assertThat(SourceSyncStatusCodec.isSuccessCode("SYNC_FAILED")).isFalse()
    }
}
