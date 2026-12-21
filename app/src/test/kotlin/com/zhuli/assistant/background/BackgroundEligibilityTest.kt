package com.zhuli.assistant.background

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.repository.JobType
import org.junit.Test

class BackgroundEligibilityTest {
    @Test
    fun allClearAllowsProcessing() {
        val decision = BackgroundEligibility(
            networkAvailable = true,
            budgetPaused = false,
            permissionRevoked = false,
            userPaused = false,
        ).decide()
        assertThat(decision).isEqualTo(EligibilityDecision.ALLOW)
    }

    @Test
    fun noNetworkWaitsInsteadOfBurningRetries() {
        val decision = BackgroundEligibility(
            networkAvailable = false,
            budgetPaused = false,
            permissionRevoked = false,
            userPaused = false,
        ).decide()
        assertThat(decision).isEqualTo(EligibilityDecision.WAIT_NETWORK)
    }

    @Test
    fun userPausedWinsOverEveryOtherFact() {
        val decision = BackgroundEligibility(
            networkAvailable = false,
            budgetPaused = true,
            permissionRevoked = true,
            userPaused = true,
        ).decide()
        assertThat(decision).isEqualTo(EligibilityDecision.PAUSED_USER)
    }

    @Test
    fun budgetPausedPausesWithoutRetry() {
        val decision = BackgroundEligibility(
            networkAvailable = true,
            budgetPaused = true,
            permissionRevoked = false,
            userPaused = false,
        ).decide()
        assertThat(decision).isEqualTo(EligibilityDecision.PAUSED_BUDGET)
    }

    @Test
    fun permissionRevokedPauses() {
        val decision = BackgroundEligibility(
            networkAvailable = true,
            budgetPaused = false,
            permissionRevoked = true,
            userPaused = false,
        ).decide()
        assertThat(decision).isEqualTo(EligibilityDecision.PAUSED_PERMISSION)
    }

    @Test
    fun pausePrecedenceIsUserThenBudgetThenPermissionThenNetwork() {
        assertThat(
            BackgroundEligibility(false, true, true, false).decide(),
        ).isEqualTo(EligibilityDecision.PAUSED_BUDGET)
        assertThat(
            BackgroundEligibility(false, false, true, false).decide(),
        ).isEqualTo(EligibilityDecision.PAUSED_PERMISSION)
        assertThat(
            BackgroundEligibility(false, false, false, false).decide(),
        ).isEqualTo(EligibilityDecision.WAIT_NETWORK)
    }

    @Test
    fun networkJobsRequireNetwork() {
        assertThat(JobNetworkRequirements.requiresNetwork(JobType.BATCH_ANALYZE)).isTrue()
        assertThat(JobNetworkRequirements.requiresNetwork(JobType.MEMORY_MAINTENANCE)).isTrue()
        assertThat(JobNetworkRequirements.requiresNetwork(JobType.EMBEDDING_REBUILD)).isTrue()
    }

    @Test
    fun localJobsDoNotRequireNetwork() {
        assertThat(JobNetworkRequirements.requiresNetwork(JobType.RETENTION_SWEEP)).isFalse()
        assertThat(JobNetworkRequirements.requiresNetwork(JobType.BACKUP)).isFalse()
    }

    @Test
    fun unknownJobTypeDoesNotRequireNetwork() {
        assertThat(JobNetworkRequirements.requiresNetwork("MEMORY_EXTRACT")).isFalse()
        assertThat(JobNetworkRequirements.requiresNetwork("totally-unknown")).isFalse()
    }

    @Test
    fun allowAllCompanionIsTheMostPermissiveInput() {
        val decision = BackgroundEligibility.ALLOW_ALL.decide()
        assertThat(decision).isEqualTo(EligibilityDecision.ALLOW)
    }

    @Test
    fun jobTypeLookupIsCaseInsensitive() {
        assertThat(JobNetworkRequirements.requiresNetwork("batch_analyze")).isTrue()
        assertThat(JobNetworkRequirements.requiresNetwork("retention_sweep")).isFalse()
    }
}
