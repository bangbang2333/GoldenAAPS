package app.aaps.pump.common

import app.aaps.pump.common.driver.refresh.PumpDataRefreshType
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class PumpPluginRefreshSchedulerTest {

    @Test
    fun `waits until earliest scheduled refresh`() {
        val now = 1_000_000L
        val schedule = mapOf(
            PumpDataRefreshType.BatteryStatus to now + 55_000L,
            PumpDataRefreshType.PumpHistory to now + 5_000L
        )

        assertThat(
            PumpPluginAbstract.calculateRefreshWaitMillis(schedule, false, now, 300_000L)
        ).isEqualTo(5_000L)
    }

    @Test
    fun `new scheduler retains bounded idle wake`() {
        assertThat(
            PumpPluginAbstract.calculateRefreshWaitMillis(emptyMap(), false, 1_000L, 300_000L)
        ).isEqualTo(300_000L)
    }

    @Test
    fun `due refresh and clock change wake immediately`() {
        val now = 1_000_000L
        assertThat(
            PumpPluginAbstract.calculateRefreshWaitMillis(
                mapOf(PumpDataRefreshType.PumpHistory to now),
                false,
                now,
                300_000L
            )
        ).isEqualTo(1_000L)
        assertThat(
            PumpPluginAbstract.calculateRefreshWaitMillis(emptyMap(), true, now, 300_000L)
        ).isEqualTo(1_000L)
    }
}
