package app.aaps.pump.common.hw.rileylink.data

import app.aaps.core.interfaces.pump.defs.PumpDeviceState

data class RileyLinkHistoryRecord(
    val timestamp: Long,
    val source: String,
    val description: String,
    val pumpDeviceStateName: String
) {
    val pumpDeviceState: PumpDeviceState
        get() = PumpDeviceState.entries.firstOrNull { it.name == pumpDeviceStateName } ?: PumpDeviceState.NeverContacted

    val stableKey: String
        get() = "$timestamp\u0000$source\u0000$description\u0000$pumpDeviceStateName"
}
