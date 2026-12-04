package app.aaps.pump.common.hw.rileylink.ble.device

import android.content.Context
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.shared.tests.SharedPreferencesMock
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class OrangeLinkBatteryCycleTest {

    private val context: Context = mock()
    private val dateUtil: DateUtil = mock()
    private val address = "00:11:22:33:44:AA"

    @BeforeEach
    fun setUp() {
        whenever(context.getSharedPreferences(any(), any())).thenReturn(SharedPreferencesMock())
    }

    @Test
    fun `first full reading starts a timer that survives full band fluctuations`() {
        val cycle = OrangeLinkBatteryCycle(context, dateUtil)
        assertThat(cycle.record(address, 40)).isFalse()
        assertThat(cycle.elapsedSinceFull(address)).isNull()

        whenever(dateUtil.now()).thenReturn(1_000L)
        assertThat(cycle.record(address, 100)).isTrue()
        assertThat(cycle.record(address, 90)).isFalse()

        whenever(dateUtil.now()).thenReturn(4_000L)
        assertThat(cycle.record(address, 100)).isFalse()
        assertThat(cycle.elapsedSinceFull(address.lowercase())).isEqualTo(3_000L)
        assertThat(cycle.elapsedSinceFull("00:11:22:33:44:BB")).isNull()
    }

    @Test
    fun `return to full after discharge starts a new cycle even across app restart`() {
        val cycle = OrangeLinkBatteryCycle(context, dateUtil)
        whenever(dateUtil.now()).thenReturn(1_000L)
        cycle.record(address, 100)
        cycle.record(address, 40)

        val restarted = OrangeLinkBatteryCycle(context, dateUtil)
        whenever(dateUtil.now()).thenReturn(5_000L)
        assertThat(restarted.elapsedSinceFull(address)).isEqualTo(4_000L)
        assertThat(restarted.record(address, 90)).isFalse()
        assertThat(restarted.record(address, 100)).isTrue()
        assertThat(restarted.elapsedSinceFull(address)).isEqualTo(0L)

        whenever(dateUtil.now()).thenReturn(6_000L)
        assertThat(restarted.record(address, 100)).isFalse()
        assertThat(restarted.elapsedSinceFull(address)).isEqualTo(1_000L)
    }
}
