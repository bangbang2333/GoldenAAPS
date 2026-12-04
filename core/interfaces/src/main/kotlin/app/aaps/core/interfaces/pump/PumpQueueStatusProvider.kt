package app.aaps.core.interfaces.pump

/** Optional driver-owned explanation for a busy pump; must not perform radio I/O. */
interface PumpQueueStatusProvider {
    fun queueBusyStatus(): String
}
