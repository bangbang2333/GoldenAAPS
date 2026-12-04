package app.aaps.pump.medtronic

import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.bolusFailureAlarmRequired
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class MedtronicQuietBolusFailureTest {
    @Test fun `known not-sent and blocked retry keep failure semantics without another alarm`() {
        val result = mock<PumpEnactResult>()
        whenever(result.success).thenReturn(false)
        whenever(result.enacted).thenReturn(false)
        whenever(result.comment).thenReturn("No new dose was sent")
        val quiet = MedtronicQuietBolusFailure(result)
        assertThat(quiet.bolusFailureAlarmRequired()).isFalse()
        assertThat(quiet.success).isFalse()
        assertThat(quiet.enacted).isFalse()
        assertThat(quiet.comment).isEqualTo("No new dose was sent")
    }
    @Test fun `unknown delivery and all other pump results retain their alarm`() {
        val result = mock<PumpEnactResult>()
        assertThat(result.bolusFailureAlarmRequired()).isTrue()
    }
}
