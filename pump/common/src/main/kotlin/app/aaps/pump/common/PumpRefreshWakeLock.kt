package app.aaps.pump.common

import android.os.PowerManager

/** Keeps an urgent refresh deadline running across screen-off sleep, only while opted in. */
internal class PumpRefreshWakeLock(private val createWakeLock: () -> PowerManager.WakeLock?) {

    private var wakeLock: PowerManager.WakeLock? = null

    fun update(required: Boolean) {
        if (!required) {
            release()
            return
        }
        val lock = wakeLock ?: createWakeLock()?.also {
            it.setReferenceCounted(false)
            wakeLock = it
        } ?: return
        // Renew a bounded lease. If the scheduler stops making progress, Android releases it.
        lock.acquire(LEASE_MS)
    }

    fun release() {
        wakeLock?.let { if (it.isHeld) it.release() }
    }

    companion object {
        const val MAX_WAIT_MS = 60_000L
        const val LEASE_MS = 2 * MAX_WAIT_MS
    }
}
