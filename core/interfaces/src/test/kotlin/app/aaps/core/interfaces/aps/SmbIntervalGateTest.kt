package app.aaps.core.interfaces.aps

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SmbIntervalGateTest {

    private val last = 1_700_000_000_000L

    @Test fun boundaryIsInclusiveForEverySupportedInterval() {
        for (minutes in 1..10) {
            val boundary = last + minutes * 60_000L - 6_000L
            assertThat(SmbIntervalGate.tooSoon(last, minutes, boundary - 1)).isTrue()
            assertThat(SmbIntervalGate.tooSoon(last, minutes, boundary)).isFalse()
            assertThat(SmbIntervalGate.tooSoon(last, minutes, boundary + 1)).isFalse()
        }
    }

    @Test fun handlesMissingFutureAndOutOfRangeInputs() {
        assertThat(SmbIntervalGate.tooSoon(0L, 3, last)).isFalse()
        assertThat(SmbIntervalGate.tooSoon(last, 3, last - 1)).isTrue()
        assertThat(SmbIntervalGate.tooSoon(last, 0, last + 53_999)).isTrue()
        assertThat(SmbIntervalGate.tooSoon(last, 11, last + 594_000)).isFalse()
    }
}
