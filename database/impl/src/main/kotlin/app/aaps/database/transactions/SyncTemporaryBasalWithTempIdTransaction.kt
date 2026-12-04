package app.aaps.database.transactions

import app.aaps.database.entities.TemporaryBasal
import app.aaps.database.entities.interfaces.end

/**
 * Creates or updates the TemporaryBasal from pump synchronization
 */
class SyncTemporaryBasalWithTempIdTransaction(
    private val bolus: TemporaryBasal,
    private val newType: TemporaryBasal.Type?
) : Transaction<SyncTemporaryBasalWithTempIdTransaction.TransactionResult>() {

    override fun run(): TransactionResult {
        bolus.interfaceIDs.temporaryId ?: bolus.interfaceIDs.pumpType
        ?: bolus.interfaceIDs.pumpSerial ?: throw IllegalStateException("Some pump ID is null")
        val result = TransactionResult()
        val current = database.temporaryBasalDao.findByPumpTempIds(bolus.interfaceIDs.temporaryId!!, bolus.interfaceIDs.pumpType!!, bolus.interfaceIDs.pumpSerial!!)
        if (current != null) {
            val old = current.copy()
            val previouslyConfirmedEnd = current.end.takeIf { current.interfaceIDs.endId != null }
            current.timestamp = bolus.timestamp
            current.rate = bolus.rate
            current.duration = previouslyConfirmedEnd
                ?.takeIf { bolus.timestamp + bolus.duration > it }
                ?.let { (it - bolus.timestamp).coerceAtLeast(1L) }
                ?: bolus.duration
            current.isAbsolute = bolus.isAbsolute
            current.type = newType ?: current.type
            current.interfaceIDs.pumpId = bolus.interfaceIDs.pumpId
            database.temporaryBasalDao.updateExistingEntry(current)
            result.updated.add(Pair(old, current))
        }
        return result
    }

    class TransactionResult {

        val updated = mutableListOf<Pair<TemporaryBasal, TemporaryBasal>>()
    }
}
