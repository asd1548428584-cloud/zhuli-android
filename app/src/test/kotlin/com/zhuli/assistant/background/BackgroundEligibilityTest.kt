package com.zhuli.assistant.background

import com.google.common.truth.Truth.assertThat
import com.zhuli.assistant.core.data.repository.JobType
import com.zhuli.assistant.core.data.repository.SourceTypes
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
        assertThat(JobNetworkRequirements.requiresNetwork(JobType.MEMORY_MAINTENANCE)).isFalse()
        assertThat(JobNetworkRequirements.requiresNetwork(JobType.EMBEDDING_REBUILD)).isTrue()
    }

    @Test
    fun localJobsDoNotRequireNetwork() {
        assertThat(JobNetworkRequirements.requiresNetwork(JobType.RETENTION_SWEEP)).isFalse()
        assertThat(JobNetworkRequirements.requiresNetwork(JobType.BACKUP)).isFalse()
        assertThat(JobNetworkRequirements.requiresNetwork(JobType.PROACTIVE_SCAN)).isFalse()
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

    @Test
    fun userPauseStopsLocalJobsToo() {
        val eligibility = BackgroundEligibility(
            networkAvailable = true,
            budgetPaused = false,
            permissionRevoked = false,
            userPaused = true,
        )
        assertThat(eligibility.decideFor(JobType.RETENTION_SWEEP))
            .isEqualTo(EligibilityDecision.PAUSED_USER)
        assertThat(eligibility.decideFor(JobType.BATCH_ANALYZE))
            .isEqualTo(EligibilityDecision.PAUSED_USER)
    }

    @Test
    fun budgetPauseOnlyStopsCloudAiJobs() {
        val eligibility = BackgroundEligibility(
            networkAvailable = true,
            budgetPaused = true,
            permissionRevoked = false,
            userPaused = false,
        )
        assertThat(eligibility.decideFor(JobType.BATCH_ANALYZE))
            .isEqualTo(EligibilityDecision.PAUSED_BUDGET)
        assertThat(eligibility.decideFor(JobType.EMBEDDING_REBUILD))
            .isEqualTo(EligibilityDecision.PAUSED_BUDGET)
        assertThat(eligibility.decideFor(JobType.RETENTION_SWEEP))
            .isEqualTo(EligibilityDecision.ALLOW)
        assertThat(eligibility.decideFor(JobType.BACKUP))
            .isEqualTo(EligibilityDecision.ALLOW)
    }

    @Test
    fun sourcePermissionGateOnlyStopsSourceExtraction() {
        val eligibility = BackgroundEligibility(
            networkAvailable = true,
            budgetPaused = false,
            permissionRevoked = true,
            userPaused = false,
        )
        assertThat(eligibility.decideFor(JobType.BATCH_ANALYZE))
            .isEqualTo(EligibilityDecision.PAUSED_PERMISSION)
        assertThat(eligibility.decideFor(JobType.BATCH_ANALYZE, SourceTypes.CHAT))
            .isEqualTo(EligibilityDecision.ALLOW)
        assertThat(eligibility.decideFor(JobType.EMBEDDING_REBUILD))
            .isEqualTo(EligibilityDecision.ALLOW)
        assertThat(eligibility.decideFor(JobType.RETENTION_SWEEP))
            .isEqualTo(EligibilityDecision.ALLOW)
    }

    @Test
    fun offlineWaitsNetworkJobsButRunsLocalJobs() {
        val eligibility = BackgroundEligibility(
            networkAvailable = false,
            budgetPaused = false,
            permissionRevoked = false,
            userPaused = false,
        )
        assertThat(eligibility.decideFor(JobType.BATCH_ANALYZE))
            .isEqualTo(EligibilityDecision.WAIT_NETWORK)
        assertThat(eligibility.decideFor(JobType.EMBEDDING_REBUILD))
            .isEqualTo(EligibilityDecision.WAIT_NETWORK)
        assertThat(eligibility.decideFor(JobType.RETENTION_SWEEP))
            .isEqualTo(EligibilityDecision.ALLOW)
        assertThat(eligibility.decideFor(JobType.DAILY_BRIEF))
            .isEqualTo(EligibilityDecision.ALLOW)
    }

    @Test
    fun probeDerivesBudgetPauseFromRealLimitsAndSpend() {
        val overDaily = BackgroundEligibilityProbe.fromFacts(
            networkAvailable = true,
            backgroundEnabled = true,
            dailyLimitMicros = 1_000_000,
            monthlyLimitMicros = 0,
            spentTodayMicros = 1_000_000,
            spentThisMonthMicros = 1_000_000,
            hasCloudAllowedSource = true,
        )
        assertThat(overDaily.budgetPaused).isTrue()
        assertThat(overDaily.decideFor(JobType.BATCH_ANALYZE))
            .isEqualTo(EligibilityDecision.PAUSED_BUDGET)

        val withinBudget = BackgroundEligibilityProbe.fromFacts(
            networkAvailable = true,
            backgroundEnabled = true,
            dailyLimitMicros = 1_000_000,
            monthlyLimitMicros = 0,
            spentTodayMicros = 999_999,
            spentThisMonthMicros = 999_999,
            hasCloudAllowedSource = true,
        )
        assertThat(withinBudget.budgetPaused).isFalse()
        assertThat(withinBudget.decideFor(JobType.BATCH_ANALYZE))
            .isEqualTo(EligibilityDecision.ALLOW)
    }

    @Test
    fun probeDerivesUserPauseAndSourcePermissionFromRealFacts() {
        val paused = BackgroundEligibilityProbe.fromFacts(
            networkAvailable = true,
            backgroundEnabled = false,
            dailyLimitMicros = 0,
            monthlyLimitMicros = 0,
            spentTodayMicros = 0,
            spentThisMonthMicros = 0,
            hasCloudAllowedSource = true,
        )
        assertThat(paused.userPaused).isTrue()
        assertThat(paused.decideFor(JobType.RETENTION_SWEEP))
            .isEqualTo(EligibilityDecision.PAUSED_USER)

        val noPermission = BackgroundEligibilityProbe.fromFacts(
            networkAvailable = true,
            backgroundEnabled = true,
            dailyLimitMicros = 0,
            monthlyLimitMicros = 0,
            spentTodayMicros = 0,
            spentThisMonthMicros = 0,
            hasCloudAllowedSource = false,
        )
        assertThat(noPermission.permissionRevoked).isTrue()
        assertThat(noPermission.decideFor(JobType.BATCH_ANALYZE))
            .isEqualTo(EligibilityDecision.PAUSED_PERMISSION)
        assertThat(noPermission.decideFor(JobType.RETENTION_SWEEP))
            .isEqualTo(EligibilityDecision.ALLOW)
    }
}
