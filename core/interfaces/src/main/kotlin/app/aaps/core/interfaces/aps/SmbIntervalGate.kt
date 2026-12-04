package app.aaps.core.interfaces.aps

/** Shared by the algorithm, the loop and the command immediately before pump delivery. */
object SmbIntervalGate {

    const val TOLERANCE_MS = 6_000L

    fun tooSoon(lastBolusTime: Long, intervalMinutes: Int, now: Long): Boolean =
        lastBolusTime != 0L && (now < lastBolusTime || now - lastBolusTime < intervalMinutes.coerceIn(1, 10) * 60_000L - TOLERANCE_MS)
}
