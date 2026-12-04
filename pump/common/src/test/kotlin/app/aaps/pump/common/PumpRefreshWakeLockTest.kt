package app.aaps.pump.common

import android.os.PowerManager
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class PumpRefreshWakeLockTest {

    @Test
    fun `ordinary refresh never creates a wake lock`() {
        var created = false
        val protection = PumpRefreshWakeLock { created = true; null }

        protection.update(false)
        protection.release()

        assertThat(created).isFalse()
    }

    @Test
    fun `pending confirmation renews a bounded nonreference counted lease`() {
        val lock = mock<PowerManager.WakeLock>()
        val protection = PumpRefreshWakeLock { lock }

        protection.update(true)
        protection.update(true)

        verify(lock).setReferenceCounted(false)
        verify(lock, times(2)).acquire(120_000L)
        assertThat(PumpRefreshWakeLock.MAX_WAIT_MS).isLessThan(PumpRefreshWakeLock.LEASE_MS)
    }

    @Test
    fun `resolved confirmation releases the wake lock immediately`() {
        val lock = mock<PowerManager.WakeLock>()
        val protection = PumpRefreshWakeLock { lock }
        protection.update(true)
        whenever(lock.isHeld).thenReturn(true)

        protection.update(false)

        verify(lock).release()
    }

    @Test
    fun `worker shutdown releases a pending lease and tolerates an already expired lease`() {
        val lock = mock<PowerManager.WakeLock>()
        val protection = PumpRefreshWakeLock { lock }
        protection.update(true)
        whenever(lock.isHeld).thenReturn(true)
        protection.release()
        whenever(lock.isHeld).thenReturn(false)
        protection.release()

        verify(lock).release()
    }
}
