package app.aaps.core.interfaces.pump

/** Optional, read-only preparation and independently rendered progress. */
interface BolusPreparation {
    fun prepareForBolus(): AutoCloseable
    fun isBolusProgressActive(id: Long): Boolean
    fun deferBolusProgressCompletion(id: Long, completion: () -> Unit): Boolean
}
