package app.aaps.pump.medtronic.keys

import app.aaps.core.keys.interfaces.StringNonPreferenceKey

enum class MedtronicStringNonKey(
    override val key: String,
    override val defaultValue: String,
    override val exportable: Boolean = false
) : StringNonPreferenceKey {

    HistoryDisplayCache("medtronic_history_display_cache_v1", ""),
    HistoryPumpSerial("medtronic_history_pump_serial_v1", ""),
    PendingBolusConfirmation("medtronic_pending_bolus_confirmation_v1", ""),
}
