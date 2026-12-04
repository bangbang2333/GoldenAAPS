package app.aaps.pump.medtronic.data

import app.aaps.core.data.model.BS
import app.aaps.core.data.pump.defs.ManufacturerType
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.pump.common.sync.PumpSyncStorage
import javax.inject.Inject
import kotlin.math.abs

/** Reconciles normal Medtronic boluses only; it never sends a treatment command. */
class MedtronicBolusReconciler @Inject constructor(
    private val persistence: PersistenceLayer,
    private val pumpSync: PumpSync,
    private val storage: PumpSyncStorage,
    private val logger: AAPSLogger
) {
    private var incidentCheckedForPump: String? = null

    /** Runs on the history worker even after the approved incident leaves the RF lookback window. */
    fun repairApprovedIncident(pumpType: PumpType, serial: String) {
        val key = "$pumpType:$serial"
        if (incidentCheckedForPump == key || serial.isBlank()) return
        require(pumpType.manufacturer() == ManufacturerType.Medtronic)
        val rows = readRows(1789265884000L).filter { it.ids.pumpType == pumpType && it.ids.pumpSerial == serial }
        for ((localId, historyId, pumpId) in listOf(
            Triple(3971L, 3974L, 20260913101804001L), Triple(3970L, 3972L, 20260913101756001L)
        )) {
            val local = rows.singleOrNull { it.id == localId } ?: continue
            val recorded = rows.singleOrNull { it.id == historyId && it.ids.pumpId == pumpId } ?: continue
            if (approvedIncidentPair(local, recorded) && recorded.isValid) {
                reconcile(pumpId, recorded.timestamp, recorded.timestamp, local.amount, recorded.amount, pumpType, serial)
            }
        }
        incidentCheckedForPump = key
    }

    fun reconcile(pumpId: Long, timestamp: Long, matchingTimestamp: Long, requested: Double, delivered: Double, pumpType: PumpType, serial: String) {
        try {
            reconcileRecord(pumpId, timestamp, matchingTimestamp, requested, delivered, pumpType, serial)
        } catch (exception: Exception) {
            throw MedtronicBolusReconciliationException(exception)
        }
    }

    private fun reconcileRecord(pumpId: Long, timestamp: Long, matchingTimestamp: Long, requested: Double, delivered: Double, pumpType: PumpType, serial: String) {
        require(pumpType.manufacturer() == ManufacturerType.Medtronic)
        require(requested.isFinite() && delivered.isFinite() && requested >= 0 && delivered >= 0)
        val tolerance = (pumpType.bolusSize() / 2).coerceAtLeast(0.00001)
        val rows = persistence.getBolusesFromTimeIncludingInvalid(matchingTimestamp - WINDOW_MS, true).blockingGet()
            .filter { it.referenceId == null && it.timestamp <= matchingTimestamp + WINDOW_MS && it.ids.pumpType == pumpType && it.ids.pumpSerial == serial }
        val existing = rows.filter { it.ids.pumpId == pumpId }
        check(existing.size <= 1) { "Multiple Medtronic records share a pump history ID" }
        val candidates = rows.filter {
            it.ids.temporaryId != null && it.ids.pumpId == null && !it.isBasalInsulin &&
                it.type in setOf(BS.Type.NORMAL, BS.Type.SMB) && abs(it.amount - requested) < tolerance
        }
        check(candidates.size <= 1) { "Ambiguous Medtronic bolus match; retaining pending records" }
        val local = candidates.singleOrNull()
        val recorded = existing.singleOrNull()

        if (recorded != null && local != null) {
            // Do not turn a general time/amount heuristic into a database cleanup rule.
            // These are the two exact pairs approved for the 2026-09-13 incident.
            check(approvedIncidentPair(local, recorded)) { "Medtronic duplicate requires review; no record was removed" }
            check(recorded.isValid) { "Pump-history record was invalidated; retaining user decision" }
            pumpSync.syncBolusWithPumpId(timestamp, delivered, local.type, pumpId, pumpType, serial)
            val verified = readRows(matchingTimestamp).singleOrNull { it.id == recorded.id }
            check(verified != null && verified.isValid && verified.type == local.type && abs(verified.amount - delivered) < tolerance)
            if (local.isValid) {
                persistence.invalidateBolus(
                    local.id, Action.BOLUS_REMOVED, Sources.Medtronic,
                    "Duplicate local bolus reconciled with pump history record ${recorded.id}; no insulin command sent", emptyList()
                ).blockingGet()
            }
            check(readRows(matchingTimestamp).single { it.id == local.id }.isValid.not())
            storage.removeBolusWithTemporaryId(local.ids.temporaryId!!)
            logger.info(LTag.PUMP, "MedtronicBolusReconcile repaired duplicate localId=${local.id} historyId=${recorded.id} amount=$delivered")
            return
        }

        if (local != null) {
            // The database is authoritative even if the process died before the separate
            // pending-map preference was saved. Preserve both SMB type and user invalidation.
            check(pumpSync.syncBolusWithTempId(timestamp, delivered, local.ids.temporaryId!!, null, pumpId, pumpType, serial)) {
                "Medtronic temporary bolus update failed; retaining its mapping"
            }
            storage.removeBolusWithTemporaryId(local.ids.temporaryId!!)
            logger.debug(LTag.PUMP, "MedtronicBolusReconcile linked localId=${local.id} pumpId=$pumpId amount=$delivered")
        } else {
            pumpSync.syncBolusWithPumpId(timestamp, delivered, recorded?.type, pumpId, pumpType, serial)
            // Already linked before a process death: removing the leftover map is idempotent.
            recorded?.ids?.temporaryId?.let(storage::removeBolusWithTemporaryId)
        }
    }

    private fun readRows(timestamp: Long): List<BS> =
        persistence.getBolusesFromTimeIncludingInvalid(timestamp - WINDOW_MS, true).blockingGet()
            .filter { it.referenceId == null && it.timestamp <= timestamp + WINDOW_MS }

    private fun approvedIncidentPair(local: BS, recorded: BS): Boolean = when {
        local.id == 3971L && recorded.id == 3974L ->
            local.timestamp == 1789265884209L && recorded.timestamp == 1789265884000L &&
                abs(local.amount - 11.3) < 0.00001 && abs(recorded.amount - 11.3) < 0.00001 && local.type == BS.Type.NORMAL
        local.id == 3970L && recorded.id == 3972L ->
            local.timestamp == 1789265875390L && recorded.timestamp == 1789265876000L &&
                abs(local.amount - 0.1) < 0.00001 && abs(recorded.amount - 0.1) < 0.00001 && local.type == BS.Type.SMB
        else -> false
    }

    private companion object { const val WINDOW_MS = 120_000L }
}

class MedtronicBolusReconciliationException(cause: Exception) : IllegalStateException("Medtronic bolus reconciliation incomplete", cause)
