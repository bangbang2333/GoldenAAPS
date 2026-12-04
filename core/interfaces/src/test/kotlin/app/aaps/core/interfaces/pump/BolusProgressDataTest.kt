package app.aaps.core.interfaces.pump

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BolusProgressDataTest {
    @AfterEach fun reset() { BolusProgressData.set(0.0, false, -1L) }

    @Test fun `old SMB cannot end queued Medtronic manual bolus`() {
        BolusProgressData.set(0.1, true, 1L, true)
        BolusProgressData.set(11.3, false, 2L, true)
        assertThat(BolusProgressData.markEnded(1L, true)).isFalse()
        assertThat(BolusProgressData.bolusEnded).isFalse()
        assertThat(BolusProgressData.markEnded(2L, true)).isTrue()
    }

    @Test fun `delayed completion checks ownership when it actually runs`() {
        BolusProgressData.set(1.0, false, 1L, true)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val oldTimer = Thread {
            release.await(2, TimeUnit.SECONDS)
            BolusProgressData.markEnded(1L, true)
            finished.countDown()
        }.apply { start() }
        try {
            BolusProgressData.set(11.3, false, 2L, true)
            release.countDown()
            assertThat(finished.await(2, TimeUnit.SECONDS)).isTrue()
            assertThat(BolusProgressData.bolusEnded).isFalse()
            assertThat(BolusProgressData.acceptsCompletion(1L, true)).isFalse()
        } finally { release.countDown(); oldTimer.join(2000) }
    }

    @Test fun `non Medtronic keeps legacy completion behavior`() {
        BolusProgressData.set(1.0, false, 2L)
        assertThat(BolusProgressData.markEnded(1L)).isTrue()
        assertThat(BolusProgressData.bolusEnded).isTrue()
    }

    @Test fun `old Medtronic completion cannot end another pump session`() {
        BolusProgressData.set(1.0, false, 2L)
        assertThat(BolusProgressData.markEnded(1L, true)).isFalse()
        assertThat(BolusProgressData.bolusEnded).isFalse()
    }
}
