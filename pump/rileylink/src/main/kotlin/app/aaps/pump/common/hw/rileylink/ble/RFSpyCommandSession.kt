package app.aaps.pump.common.hw.rileylink.ble

import java.util.concurrent.locks.ReentrantLock

/**
 * Serializes complete RFSpy command sessions while allowing nested helper calls from the same
 * thread. The BLE operation semaphore only protects one characteristic operation and cannot stop
 * initialization from interleaving with a multi-step pump command.
 */
internal class RFSpyCommandSession {

    private val lock = ReentrantLock(true)

    fun <T> run(block: () -> T): T {
        lock.lock()
        return try {
            block()
        } finally {
            lock.unlock()
        }
    }
}
