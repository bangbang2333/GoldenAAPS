package app.aaps.pump.medtronic

import app.aaps.core.interfaces.pump.BolusFailureNotice
import app.aaps.core.interfaces.pump.PumpEnactResult

/** A failure known to have sent no new dose; success/enacted remain false. */
internal class MedtronicQuietBolusFailure(result: PumpEnactResult) : PumpEnactResult by result, BolusFailureNotice {
    override val alarmRequired = false
}
