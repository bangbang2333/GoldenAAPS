package app.aaps.pump.medtronic.keys

import app.aaps.core.keys.interfaces.LongNonPreferenceKey

enum class MedtronicLongNonKey(
    override val key: String,
    override val defaultValue: Long,
    override val exportable: Boolean = true
) : LongNonPreferenceKey {

    TbrsSet("medtronic_tbrs_set", 0),
    SmbBoluses("medtronic_smb_boluses_delivered", 0),
    StandardBoluses("medtronic_std_boluses_delivered", 0),
    FirstPumpUse("medtronic_first_pump_use", 0),
    LastGoodPumpCommunicationTime("medtronic_lastGoodPumpCommunicationTime", 0L),
    LastPumpHistoryEntry("medtronic_pump_history_entry", 0L),
    LastSuccessfulHistoryReadAt("medtronic_last_successful_history_read_at", 0L, false),
    PendingHistoryConfirmationAt("medtronic_pending_history_confirmation_at", 0L, false),
    LastPrime("medtronic_last_sent_prime", 0L),
    LastRewind("medtronic_last_sent_rewind", 0L),
    LastBatteryChange("medtronic_last_sent_battery_change", 0L),
}
