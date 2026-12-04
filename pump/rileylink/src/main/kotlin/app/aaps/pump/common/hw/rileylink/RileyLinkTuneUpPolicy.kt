package app.aaps.pump.common.hw.rileylink

fun shouldStartAutomaticTuneUp(tuneUpEnabled: Boolean, isOrangeLink: Boolean): Boolean =
    tuneUpEnabled && !isOrangeLink

internal fun shouldRestoreLastGoodFrequency(tunedFrequency: Double, lastGoodFrequency: Double, lastGoodFrequencyIsValid: Boolean): Boolean =
    tunedFrequency == 0.0 && lastGoodFrequency > 0.0 && lastGoodFrequencyIsValid
