package app.aaps.pump.medtronic

import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryReadFailure

/** Only readings made during this refresh count. Cached values cannot make a refresh successful. */
data class MedtronicRefreshResult(
    val clock: Boolean = false,
    val history: Boolean = false,
    val reservoir: Boolean = false,
    val battery: Boolean = false
) {
    val success: Boolean get() = clock && history && reservoir && battery

    val messageResource: Int
        get() = when {
            success -> R.string.medtronic_refresh_complete
            history -> R.string.medtronic_refresh_history_only
            clock && reservoir && battery -> R.string.medtronic_refresh_history_failed
            clock || reservoir || battery -> R.string.medtronic_refresh_partial
            else -> R.string.medtronic_refresh_failed
        }

    companion object {
        /** One additional history read is allowed after fresh status proves communication recovered. */
        internal fun shouldRetryHistory(failure: PumpHistoryReadFailure?, statusReadSucceeded: Boolean, treatmentQueued: Boolean): Boolean =
            statusReadSucceeded && !treatmentQueued && failure in setOf(
                PumpHistoryReadFailure.AttentionTimeout,
                PumpHistoryReadFailure.AttentionRejected,
                PumpHistoryReadFailure.RadioWakeFailed,
                PumpHistoryReadFailure.ArgumentsTimeout,
                PumpHistoryReadFailure.UnexpectedFirstResponse,
                PumpHistoryReadFailure.FrameTimeout,
                PumpHistoryReadFailure.FrameMismatch,
                PumpHistoryReadFailure.ShortPage,
                PumpHistoryReadFailure.Checksum
            )
    }
}
