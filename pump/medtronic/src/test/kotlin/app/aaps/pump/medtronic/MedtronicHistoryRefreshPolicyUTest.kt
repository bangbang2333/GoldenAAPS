package app.aaps.pump.medtronic

import app.aaps.core.data.model.IDs
import app.aaps.core.data.model.TB
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.pump.common.driver.refresh.PumpDataRefreshType
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class MedtronicHistoryRefreshPolicyUTest {

    @Test
    fun `legacy unowned history is rebuilt once for the configured pump`() {
        assertThat(
            MedtronicPumpPlugin.shouldResetHistoryNamespace(
                storedSerial = "",
                configuredSerial = "123456",
                hasLegacyState = true
            )
        ).isTrue()
    }

    @Test
    fun `empty first run adopts the configured pump without a reset`() {
        assertThat(
            MedtronicPumpPlugin.shouldResetHistoryNamespace(
                storedSerial = "",
                configuredSerial = "123456",
                hasLegacyState = false
            )
        ).isFalse()
    }

    @Test
    fun `a different configured serial always starts a new history namespace`() {
        assertThat(
            MedtronicPumpPlugin.shouldResetHistoryNamespace(
                storedSerial = "123456",
                configuredSerial = "654321",
                hasLegacyState = false
            )
        ).isTrue()
        assertThat(
            MedtronicPumpPlugin.shouldResetHistoryNamespace(
                storedSerial = "123456",
                configuredSerial = "123456",
                hasLegacyState = true
            )
        ).isFalse()
    }

    @Test
    fun `active pump identity is checked once for every configured serial`() {
        assertThat(MedtronicPumpPlugin.shouldCheckActivePumpIdentity(null, "123456")).isTrue()
        assertThat(MedtronicPumpPlugin.shouldCheckActivePumpIdentity("123456", "123456")).isFalse()
        assertThat(MedtronicPumpPlugin.shouldCheckActivePumpIdentity("123456", "654321")).isTrue()
    }

    @Test
    fun `invalid configured serial never switches the active pump identity`() {
        assertThat(MedtronicPumpPlugin.shouldCheckActivePumpIdentity(null, "")).isFalse()
        assertThat(MedtronicPumpPlugin.shouldCheckActivePumpIdentity(null, "000000")).isFalse()
    }

    @Test
    fun `ordinary background failure retry is bounded exponential backoff`() {
        assertThat(MedtronicPumpPlugin.backgroundFailureRetryDelayMs(0)).isEqualTo(60_000L)
        assertThat(MedtronicPumpPlugin.backgroundFailureRetryDelayMs(1)).isEqualTo(60_000L)
        assertThat(MedtronicPumpPlugin.backgroundFailureRetryDelayMs(2)).isEqualTo(120_000L)
        assertThat(MedtronicPumpPlugin.backgroundFailureRetryDelayMs(3)).isEqualTo(300_000L)
        assertThat(MedtronicPumpPlugin.backgroundFailureRetryDelayMs(4)).isEqualTo(900_000L)
        assertThat(MedtronicPumpPlugin.backgroundFailureRetryDelayMs(20)).isEqualTo(900_000L)
    }

    @Test
    fun `background history backs off after three attention failures`() {
        assertThat(MedtronicPumpPlugin.historyRefreshDelayMinutes(attentionFailureStreak = 2, priorityConfirmation = false)).isEqualTo(5)
        assertThat(MedtronicPumpPlugin.historyRefreshDelayMinutes(attentionFailureStreak = 3, priorityConfirmation = false)).isEqualTo(30)
    }

    @Test
    fun `unresolved treatment history retries every minute regardless of radio failure streak`() {
        for (failureStreak in listOf(0, 1, 3, 20)) {
            assertThat(MedtronicPumpPlugin.historyRefreshDelayMinutes(failureStreak, priorityConfirmation = true)).isEqualTo(1)
        }
    }

    @Test
    fun `missing bolus before the write margin is checked again in one minute`() {
        val now = 1_000_000L
        assertThat(MedtronicPumpPlugin.pendingBolusHistoryRetryAt(now, now + 180_000L)).isEqualTo(now + 60_000L)
    }

    @Test
    fun `confirmation checks at the write margin when it is less than one minute away`() {
        val now = 1_000_000L
        assertThat(MedtronicPumpPlugin.pendingBolusHistoryRetryAt(now, now + 15_000L)).isEqualTo(now + 15_000L)
    }

    @Test
    fun `priority bolus history deadline is explicitly already due`() {
        val now = 1_000_000L

        assertThat(MedtronicPumpPlugin.immediateHistoryRefreshDeadline(now)).isLessThan(now)
        assertThat(MedtronicPumpPlugin.immediateHistoryRefreshDeadline(now)).isAtLeast(1L)
    }

    @Test
    fun `verified pump communication breaks a later history backoff once per failure streak`() {
        val proposedDeadline = 1_030_000L

        assertThat(
            MedtronicPumpPlugin.historyRecoveryDeadlineAfterVerifiedCommunication(
                attentionFailureStreak = 4,
                lastRequestedFailureStreak = 3,
                currentHistoryDeadline = 2_800_000L,
                proposedDeadline = proposedDeadline
            )
        ).isEqualTo(proposedDeadline)
    }

    @Test
    fun `verified communication does not duplicate recovery for the same failure streak`() {
        assertThat(
            MedtronicPumpPlugin.historyRecoveryDeadlineAfterVerifiedCommunication(
                attentionFailureStreak = 4,
                lastRequestedFailureStreak = 4,
                currentHistoryDeadline = 2_800_000L,
                proposedDeadline = 1_030_000L
            )
        ).isNull()
    }

    @Test
    fun `verified communication keeps an already earlier history deadline`() {
        assertThat(
            MedtronicPumpPlugin.historyRecoveryDeadlineAfterVerifiedCommunication(
                attentionFailureStreak = 4,
                lastRequestedFailureStreak = 3,
                currentHistoryDeadline = 1_010_000L,
                proposedDeadline = 1_030_000L
            )
        ).isNull()
    }

    @Test
    fun `verified communication does not request recovery without a history attention failure`() {
        assertThat(
            MedtronicPumpPlugin.historyRecoveryDeadlineAfterVerifiedCommunication(
                attentionFailureStreak = 0,
                lastRequestedFailureStreak = 0,
                currentHistoryDeadline = 2_800_000L,
                proposedDeadline = 1_030_000L
            )
        ).isNull()
    }

    @Test
    fun `normal acknowledged bolus does not require immediate history`() {
        assertThat(
            MedtronicPumpPlugin.shouldRequestImmediateHistoryAfterAcknowledgedBolus(
                localBolusRecorded = true,
                durableGuardCleared = true
            )
        ).isFalse()
    }

    @Test
    fun `acknowledged bolus requires immediate history when local safety state is unresolved`() {
        assertThat(
            MedtronicPumpPlugin.shouldRequestImmediateHistoryAfterAcknowledgedBolus(
                localBolusRecorded = false,
                durableGuardCleared = false
            )
        ).isTrue()
        assertThat(
            MedtronicPumpPlugin.shouldRequestImmediateHistoryAfterAcknowledgedBolus(
                localBolusRecorded = true,
                durableGuardCleared = false
            )
        ).isTrue()
    }

    @Test
    fun `startup resumes from durable checkpoint with normal repair overlap`() {
        assertThat(MedtronicPumpPlugin.historyStartupLookbackMinutes(hasPersistedCheckpoint = true, hasDisplayCache = true)).isEqualTo(35)
    }

    @Test
    fun `startup without durable checkpoint retains initial recovery window`() {
        assertThat(MedtronicPumpPlugin.historyStartupLookbackMinutes(hasPersistedCheckpoint = false, hasDisplayCache = false)).isEqualTo(36 * 60)
    }

    @Test
    fun `startup rebuilds one day display cache once after upgrade`() {
        assertThat(MedtronicPumpPlugin.historyStartupLookbackMinutes(hasPersistedCheckpoint = true, hasDisplayCache = false)).isEqualTo(24 * 60)
    }

    @Test
    fun `background batch includes only already due reads in safety first order`() {
        val now = 1_000_000L
        val schedule = mapOf(
            PumpDataRefreshType.PumpHistory to now - 1L,
            PumpDataRefreshType.BatteryStatus to now - 1L,
            PumpDataRefreshType.RemainingInsulin to now - 1L,
            PumpDataRefreshType.PumpTime to now + 1L
        )

        assertThat(MedtronicPumpPlugin.backgroundRefreshTypesDue(schedule, now)).containsExactly(
            PumpDataRefreshType.PumpHistory,
            PumpDataRefreshType.RemainingInsulin,
            PumpDataRefreshType.BatteryStatus
        ).inOrder()
    }

    @Test
    fun `startup reconciliation truncates only overlapping TBRs from the active pump`() {
        val records = listOf(
            tbr(timestamp = 100_000L, duration = 30 * 60_000L, temporaryId = 1L),
            tbr(timestamp = 400_000L, duration = 30 * 60_000L, temporaryId = 2L),
            tbr(timestamp = 500_000L, duration = 30 * 60_000L, temporaryId = 3L, serial = "OTHER")
        )

        val corrections = MedtronicPumpPlugin.overlappingTbrDurationCorrections(
            records,
            PumpType.MEDTRONIC_512_712,
            "ABC123"
        )

        assertThat(corrections).hasSize(1)
        assertThat(corrections.single().first.ids.temporaryId).isEqualTo(1L)
        assertThat(corrections.single().second).isEqualTo(300_000L)
    }

    @Test
    fun `startup reconciliation leaves non-overlapping TBRs unchanged`() {
        val records = listOf(
            tbr(timestamp = 100_000L, duration = 5 * 60_000L, temporaryId = 1L),
            tbr(timestamp = 400_000L, duration = 30 * 60_000L, temporaryId = 2L)
        )

        assertThat(
            MedtronicPumpPlugin.overlappingTbrDurationCorrections(
                records,
                PumpType.MEDTRONIC_512_712,
                "ABC123"
            )
        ).isEmpty()
    }

    @Test
    fun `background batch never reads a future battery deadline early`() {
        val now = 1_000_000L
        val schedule = mapOf(
            PumpDataRefreshType.PumpHistory to now - 1L,
            PumpDataRefreshType.BatteryStatus to now + 55 * 60_000L
        )

        assertThat(MedtronicPumpPlugin.backgroundRefreshTypesDue(schedule, now))
            .containsExactly(PumpDataRefreshType.PumpHistory)
    }

    private fun tbr(
        timestamp: Long,
        duration: Long,
        temporaryId: Long,
        serial: String = "ABC123"
    ): TB = TB(
        timestamp = timestamp,
        rate = 0.5,
        duration = duration,
        isAbsolute = true,
        type = TB.Type.NORMAL,
        ids = IDs(
            pumpType = PumpType.MEDTRONIC_512_712,
            pumpSerial = serial,
            temporaryId = temporaryId
        )
    )
}
