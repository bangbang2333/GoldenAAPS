package app.aaps.pump.common.hw.rileylink

import android.content.Context
import android.content.Intent
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.defs.PumpDeviceState
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.common.hw.rileylink.ble.data.encoding.Encoding4b6b
import app.aaps.pump.common.hw.rileylink.ble.data.encoding.Encoding4b6bGeoff
import app.aaps.pump.common.hw.rileylink.ble.defs.RileyLinkEncodingType
import app.aaps.pump.common.hw.rileylink.data.RLHistoryItem
import app.aaps.pump.common.hw.rileylink.data.RileyLinkHistoryRecord
import app.aaps.pump.common.hw.rileylink.keys.RileyLinkStringKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Created by andy on 17/05/2018.
 */
@Singleton
class RileyLinkUtil @Inject constructor(
    private val aapsLogger: AAPSLogger,
    private val context: Context,
    private val rh: ResourceHelper,
    private val preferences: Preferences
) {

    private val gson = Gson()
    private val rileyLinkHistory = mutableListOf<RileyLinkHistoryRecord>()

    init {
        restoreHistory()
    }

    @Synchronized
    fun addHistory(item: RLHistoryItem) {
        if (item.pumpDeviceState === PumpDeviceState.Sleeping ||
            item.pumpDeviceState === PumpDeviceState.Active ||
            item.pumpDeviceState === PumpDeviceState.WakingUp
        ) return

        val record = RileyLinkHistoryRecord(
            timestamp = item.dateTime.toDateTime().millis,
            source = item.source.desc,
            description = item.getDescription(rh),
            pumpDeviceStateName = item.pumpDeviceState.name
        )
        if (rileyLinkHistory.any { it.stableKey == record.stableKey }) return
        rileyLinkHistory.add(record)
        pruneHistory()
        preferences.put(RileyLinkStringKey.HistoryDisplayCache, gson.toJson(rileyLinkHistory))
    }

    @Synchronized
    fun historySnapshot(): List<RileyLinkHistoryRecord> = rileyLinkHistory.toList()

    private fun restoreHistory() {
        val json = runCatching { preferences.get(RileyLinkStringKey.HistoryDisplayCache) }.getOrNull().orEmpty()
        if (json.isBlank()) return
        runCatching {
            val type = object : TypeToken<List<RileyLinkHistoryRecord>>() {}.type
            val restored: List<RileyLinkHistoryRecord> = gson.fromJson(json, type) ?: emptyList()
            rileyLinkHistory.addAll(restored.distinctBy { it.stableKey })
            pruneHistory()
            aapsLogger.debug(LTag.PUMP, "RileyLink history display cache records=${rileyLinkHistory.size}")
        }.onFailure {
            rileyLinkHistory.clear()
            aapsLogger.error(LTag.PUMP, "Unable to restore RileyLink history display cache", it)
        }
    }

    private fun pruneHistory() {
        val cutoff = System.currentTimeMillis() - RETENTION_MS
        val retained = rileyLinkHistory.asSequence()
            .filter { it.timestamp >= cutoff }
            .sortedByDescending { it.timestamp }
            .take(MAX_RECORDS)
            .toList()
        rileyLinkHistory.clear()
        rileyLinkHistory.addAll(retained)
    }
    var encoding: RileyLinkEncodingType? = null
        set(value) {
            field = value
            if (encoding == RileyLinkEncodingType.FourByteSixByteLocal)
                encoding4b6b = Encoding4b6bGeoff(aapsLogger)
        }

    var encoding4b6b: Encoding4b6b = Encoding4b6bGeoff(aapsLogger)

    fun sendBroadcastMessage(message: String?) {
        val intent = Intent(message)
        LocalBroadcastManager.getInstance(context).sendBroadcast(intent)
    }

    private companion object {
        const val RETENTION_MS = 24L * 60L * 60L * 1000L
        const val MAX_RECORDS = 2_000
    }
}
