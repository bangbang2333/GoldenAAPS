package app.aaps.pump.medtronic.dialog

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.utils.DateTimeUtil
import app.aaps.pump.common.defs.PumpHistoryEntryGroup
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntry
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntryType
import app.aaps.pump.medtronic.keys.MedtronicStringNonKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Display-only pump history cache. It is deliberately separate from treatment
 * processing and never feeds dosing, command confirmation, or pump state.
 */
@Singleton
class MedtronicHistoryDisplayCache @Inject constructor(
    private val preferences: Preferences,
    private val aapsLogger: AAPSLogger
) {

    private val gson = Gson()
    private val records = mutableListOf<MedtronicHistoryDisplayItem>()

    init {
        restore()
    }

    @Synchronized
    fun isEmpty(): Boolean = records.isEmpty()

    @Synchronized
    fun snapshot(): List<MedtronicHistoryDisplayItem> = records.toList()

    /** Display-only history belongs to one physical pump and must not survive a pump swap. */
    @Synchronized
    fun clearForPumpChange() {
        records.clear()
        persist()
    }

    /**
     * Keep the AAPS command outcome visible without pretending it came from pump history.
     * These records are display-only and never participate in treatment processing or
     * command confirmation.
     */
    @Synchronized
    fun recordTbrCommand(
        operation: MedtronicLocalTbrOperation,
        outcome: MedtronicLocalTbrOutcome,
        requestedRate: Double? = null,
        requestedDurationMinutes: Int? = null
    ) {
        val now = System.currentTimeMillis()
        val atechDateTime = DateTimeUtil.toATechDate(now)
        var displayId = -now
        while (records.any { it.pumpId == displayId }) displayId--
        records.add(
            MedtronicHistoryDisplayItem(
                pumpId = displayId,
                atechDateTime = atechDateTime,
                dateTimeString = DateTimeUtil.toString(atechDateTime).replace(" ", "\n"),
                entryTypeName = PumpHistoryEntryType.None.name,
                displayableValue = "",
                chineseValue = "",
                localTbrOperation = operation.name,
                localTbrOutcome = outcome.name,
                requestedRate = requestedRate,
                requestedDurationMinutes = requestedDurationMinutes
            )
        )
        replaceWithPruned(records.toList())
        persist()
    }

    @Synchronized
    fun merge(entries: Collection<PumpHistoryEntry>) {
        if (entries.isEmpty()) return
        val merged = records.associateByTo(linkedMapOf()) { it.pumpId }
        entries.forEach { entry ->
            merged[entry.pumpId] = MedtronicHistoryDisplayItem(
                pumpId = entry.pumpId,
                atechDateTime = entry.atechDateTime,
                dateTimeString = entry.dateTimeString,
                entryTypeName = entry.entryType.name,
                displayableValue = entry.displayableValue,
                chineseValue = MedtronicHistoryChineseFormatter.value(entry)
            )
        }
        replaceWithPruned(merged.values)
        persist()
        aapsLogger.debug(LTag.PUMP, "Medtronic history display cache records=${records.size}")
    }

    private fun restore() {
        val json = runCatching { preferences.get(MedtronicStringNonKey.HistoryDisplayCache) }.getOrNull().orEmpty()
        if (json.isBlank()) return
        runCatching {
            val type = object : TypeToken<List<MedtronicHistoryDisplayItem>>() {}.type
            val restored: List<MedtronicHistoryDisplayItem> = gson.fromJson(json, type) ?: emptyList()
            replaceWithPruned(restored)
        }.onFailure {
            records.clear()
            aapsLogger.error(LTag.PUMP, "Unable to restore Medtronic history display cache", it)
        }
    }

    private fun replaceWithPruned(items: Collection<MedtronicHistoryDisplayItem>) {
        val cutoff = DateTimeUtil.toATechDate(System.currentTimeMillis() - RETENTION_MS)
        records.clear()
        records.addAll(
            items.asSequence()
                .filter { it.atechDateTime == 0L || it.atechDateTime >= cutoff }
                .sortedByDescending { it.atechDateTime }
                .take(MAX_RECORDS)
                .toList()
        )
    }

    private fun persist() {
        preferences.put(MedtronicStringNonKey.HistoryDisplayCache, gson.toJson(records))
    }

    private companion object {
        const val RETENTION_MS = 24L * 60L * 60L * 1000L
        const val MAX_RECORDS = 2_000
    }
}

data class MedtronicHistoryDisplayItem(
    val pumpId: Long,
    val atechDateTime: Long,
    val dateTimeString: String,
    val entryTypeName: String,
    val displayableValue: String,
    val chineseValue: String,
    val localTbrOperation: String? = null,
    val localTbrOutcome: String? = null,
    val requestedRate: Double? = null,
    val requestedDurationMinutes: Int? = null
) {
    val isLocalTbrCommand: Boolean
        get() = localTbrOperation != null && localTbrOutcome != null

    val entryType: PumpHistoryEntryType
        get() = PumpHistoryEntryType.entries.firstOrNull { it.name == entryTypeName } ?: PumpHistoryEntryType.None

    val group: PumpHistoryEntryGroup
        get() = if (isLocalTbrCommand) PumpHistoryEntryGroup.All else entryType.group
}

enum class MedtronicLocalTbrOperation { SET, CANCEL }

enum class MedtronicLocalTbrOutcome { NOT_SENT, STATE_UNKNOWN, VERIFIED, ALREADY_SATISFIED }
