package app.aaps.core.interfaces.pump

/** Optional, per-invocation status result. A null result keeps the queue's legacy contact-time check. */
interface PumpStatusReadResultProvider {
    /** Performs the read itself; callers must not also call Pump.getPumpStatus. */
    fun readPumpStatus(reason: String): PumpEnactResult?
}
