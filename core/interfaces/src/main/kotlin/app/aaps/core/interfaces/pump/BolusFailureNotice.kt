package app.aaps.core.interfaces.pump

/** Only opted-in results alter the existing failure alarm behavior. */
interface BolusFailureNotice {
    val alarmRequired: Boolean
}

fun PumpEnactResult.bolusFailureAlarmRequired(): Boolean =
    (this as? BolusFailureNotice)?.alarmRequired ?: true
