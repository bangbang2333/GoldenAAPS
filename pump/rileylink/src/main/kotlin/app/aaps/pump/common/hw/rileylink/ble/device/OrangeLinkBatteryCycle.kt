package app.aaps.pump.common.hw.rileylink.ble.device

import android.content.Context
import app.aaps.core.interfaces.utils.DateUtil
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OrangeLinkBatteryCycle @Inject constructor(context: Context, private val dateUtil: DateUtil) {

    private val preferences = context.getSharedPreferences("orangelink_battery_cycles", Context.MODE_PRIVATE)

    @Synchronized
    internal fun record(deviceAddress: String, percent: Int): Boolean {
        val address = deviceAddress.uppercase()
        val startedAt = preferences.getLong(address, 0L)
        val dischargedKey = "$address.discharged"
        val discharged = preferences.getBoolean(dischargedKey, false)

        // OrangeLink can bounce between 90% and 100% on the same set of batteries.
        if (percent == 100 && (startedAt == 0L || discharged)) {
            preferences.edit().putLong(address, dateUtil.now()).remove(dischargedKey).apply()
            return true
        }
        if (percent <= 80 && startedAt != 0L && !discharged) {
            preferences.edit().putBoolean(dischargedKey, true).apply()
        }
        return false
    }

    fun elapsedSinceFull(deviceAddress: String): Long? {
        val startedAt = preferences.getLong(deviceAddress.uppercase(), 0L)
        return if (startedAt == 0L) null else (dateUtil.now() - startedAt).coerceAtLeast(0L)
    }
}
