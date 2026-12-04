package app.aaps.pump.medtronic

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Answers
import org.mockito.kotlin.mock
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MedtronicUiLockTest {
    @Test fun `UI reads and refresh requests do not wait on treatment monitor`() {
        val pump = mock<MedtronicPumpPlugin>(defaultAnswer = Answers.CALLS_REAL_METHODS)
        MedtronicPumpPlugin::class.java.getDeclaredField("manualRefreshLock").apply {
            isAccessible = true
            set(pump, Any())
        }
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val treatment = Thread { synchronized(pump) { held.countDown(); release.await(5, TimeUnit.SECONDS) } }.apply { start() }
        val ui = Executors.newSingleThreadExecutor()
        try {
            assertThat(held.await(2, TimeUnit.SECONDS)).isTrue()
            val result = ui.submit<Boolean> {
                assertThat(pump.nextHistoryReadAt).isNull()
                pump.resetStatusState()
            }
            assertThat(result.get(1, TimeUnit.SECONDS)).isTrue()
        } finally { release.countDown(); treatment.join(2000); ui.shutdownNow() }
    }
}
