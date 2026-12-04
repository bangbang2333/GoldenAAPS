package app.aaps.pump.medtronic

import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryReadFailure
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class MedtronicRefreshResultTest {
    @Test
    fun `fresh status cannot hide failed history`() {
        val result = MedtronicRefreshResult(clock = true, history = false, reservoir = true, battery = true)
        assertThat(result.success).isFalse()
        assertThat(result.messageResource).isEqualTo(R.string.medtronic_refresh_history_failed)
    }

    @Test
    fun `every required read must succeed in this invocation`() {
        for (mask in 0..15) {
            val result = MedtronicRefreshResult(mask and 1 != 0, mask and 2 != 0, mask and 4 != 0, mask and 8 != 0)
            assertThat(result.success).isEqualTo(mask == 15)
        }
    }

    @Test
    fun `successful history with failed status is reported as partial`() {
        val result = MedtronicRefreshResult(history = true)
        assertThat(result.success).isFalse()
        assertThat(result.messageResource).isEqualTo(R.string.medtronic_refresh_history_only)
    }

    @Test
    fun `radio wake failure gets a recovery read only after fresh successful status`() {
        assertThat(MedtronicRefreshResult.shouldRetryHistory(PumpHistoryReadFailure.RadioWakeFailed, true, false)).isTrue()
        assertThat(MedtronicRefreshResult.shouldRetryHistory(PumpHistoryReadFailure.RadioWakeFailed, false, false)).isFalse()
        assertThat(MedtronicRefreshResult.shouldRetryHistory(PumpHistoryReadFailure.RadioWakeFailed, true, true)).isFalse()
    }

    @Test
    fun `yielding or invalid history is not immediately retried`() {
        for (failure in listOf(null, PumpHistoryReadFailure.YieldedForBolus, PumpHistoryReadFailure.Decode, PumpHistoryReadFailure.TargetNotReached)) {
            assertThat(MedtronicRefreshResult.shouldRetryHistory(failure, true, false)).isFalse()
        }
    }
}
