package app.aaps.pump.common.hw.rileylink.ble

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RFSpyCommandSessionTest {

    @Test
    fun `nested RF helper call is reentrant`() {
        val session = RFSpyCommandSession()

        val result = session.run { session.run { "complete" } }

        assertThat(result).isEqualTo("complete")
    }

    @Test
    fun `two RF command sessions cannot overlap`() {
        val session = RFSpyCommandSession()
        val firstEntered = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val secondEntered = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first = executor.submit {
                session.run {
                    firstEntered.countDown()
                    releaseFirst.await(2, TimeUnit.SECONDS)
                }
            }
            assertThat(firstEntered.await(1, TimeUnit.SECONDS)).isTrue()

            val second = executor.submit {
                session.run { secondEntered.countDown() }
            }
            assertThat(secondEntered.await(100, TimeUnit.MILLISECONDS)).isFalse()

            releaseFirst.countDown()
            first.get(2, TimeUnit.SECONDS)
            second.get(2, TimeUnit.SECONDS)
            assertThat(secondEntered.await(1, TimeUnit.SECONDS)).isTrue()
        } finally {
            releaseFirst.countDown()
            executor.shutdownNow()
        }
    }
}
