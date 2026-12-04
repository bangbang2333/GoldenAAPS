package app.aaps.pump.medtronic.data

import app.aaps.core.data.model.BS
import app.aaps.core.data.model.IDs
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.pump.common.sync.PumpSyncStorage
import com.google.common.truth.Truth.assertThat
import io.reactivex.rxjava3.core.Single
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class MedtronicBolusReconcilerTest {
    private val persistence = mock<PersistenceLayer>()
    private val sync = mock<PumpSync>()
    private val storage = mock<PumpSyncStorage>()
    private val rows = mutableListOf<BS>()
    private val type = PumpType.MEDTRONIC_512_712
    private val serial = "TEST01"
    private val start = 1789265884000L
    private var failUpdate = false
    private val reconciler get() = MedtronicBolusReconciler(persistence, sync, storage, mock())

    @BeforeEach fun setup() {
        whenever(persistence.getBolusesFromTimeIncludingInvalid(any(), any())).thenAnswer {
            Single.just(rows.map { it.copy(ids = it.ids.copy()) })
        }
        whenever(sync.syncBolusWithTempId(any(), any(), any(), anyOrNull(), anyOrNull(), any(), any())).thenAnswer { call ->
            val row = rows.singleOrNull { it.ids.temporaryId == call.getArgument<Long>(2) }
            if (failUpdate || row == null) false else {
                row.timestamp = call.getArgument(0)
                row.amount = call.getArgument(1)
                row.ids.pumpId = call.getArgument(4)
                true
            }
        }
        whenever(sync.syncBolusWithPumpId(any(), any(), anyOrNull(), any(), any(), any())).thenAnswer { call ->
            val pumpId = call.getArgument<Long>(3)
            val row = rows.singleOrNull { it.ids.pumpId == pumpId }
            if (row == null) {
                rows.add(BS(id = 9000L + rows.size, timestamp = call.getArgument(0), amount = call.getArgument(1),
                    type = call.getArgument<BS.Type?>(2) ?: BS.Type.NORMAL, ids = IDs(pumpId = pumpId, pumpType = type, pumpSerial = serial)))
                true
            } else {
                row.timestamp = call.getArgument(0)
                row.amount = call.getArgument(1)
                call.getArgument<BS.Type?>(2)?.let { row.type = it }
                false // Existing API reports insertion, not whether an update succeeded.
            }
        }
        whenever(persistence.invalidateBolus(any(), any(), any(), anyOrNull(), any())).thenAnswer { call ->
            val row = rows.single { it.id == call.getArgument<Long>(0) }
            val result = PersistenceLayer.TransactionResult<BS>()
            if (row.isValid) { row.isValid = false; result.invalidated.add(row.copy()) }
            Single.just(result)
        }
    }

    private fun local(id: Long, amount: Double, timestamp: Long = start, kind: BS.Type = BS.Type.NORMAL) =
        BS(id = id, timestamp = timestamp, amount = amount, type = kind, ids = IDs(temporaryId = id, pumpType = type, pumpSerial = serial))

    private fun reconcile(id: Long, amount: Double, timestamp: Long = start, delivered: Double = amount) =
        reconciler.reconcile(id, timestamp, timestamp, amount, delivered, type, serial)

    @Test fun `adjacent SMB and manual dose link once including replay after restart`() {
        rows += local(1, 0.1, start - 9000, BS.Type.SMB)
        rows += local(2, 11.3, start + 209)
        repeat(2) { // New reconciler each call has no in-memory matching cache.
            reconcile(101, 0.1, start - 8000)
            reconcile(102, 11.3)
        }
        assertThat(rows).hasSize(2)
        assertThat(rows.sumOf { it.amount }).isWithin(0.00001).of(11.4)
        assertThat(rows[0].type).isEqualTo(BS.Type.SMB)
        assertThat(rows.map { it.ids.pumpId }).containsExactly(101L, 102L)
    }

    @Test fun `failed database update retains temporary mapping and does not insert fallback`() {
        rows += local(1, 11.3)
        failUpdate = true
        assertThrows(MedtronicBolusReconciliationException::class.java) { reconcile(101, 11.3) }
        verify(storage, never()).removeBolusWithTemporaryId(any())
        verify(sync, never()).syncBolusWithPumpId(any(), any(), anyOrNull(), any(), any(), any())
        assertThat(rows[0].ids.pumpId).isNull()
    }

    @Test fun `equal dose ambiguity is retained rather than duplicated or guessed`() {
        rows += local(1, 0.1, start - 9000, BS.Type.SMB)
        rows += local(2, 0.1, start + 5000, BS.Type.SMB)
        assertThrows(MedtronicBolusReconciliationException::class.java) { reconcile(101, 0.1) }
        verify(storage, never()).removeBolusWithTemporaryId(any())
        assertThat(rows.map { it.ids.pumpId }).containsExactly(null, null)
    }

    @Test fun `partial delivery matches requested amount and preserves invalidation`() {
        rows += local(1, 11.3).apply { isValid = false }
        reconcile(101, 11.3, delivered = 4.2)
        assertThat(rows).hasSize(1)
        assertThat(rows[0].amount).isEqualTo(4.2)
        assertThat(rows[0].isValid).isFalse()
    }

    @Test fun `another pump serial is never consumed as a local match`() {
        rows += local(1, 11.3).apply { ids.pumpSerial = "OTHER" }
        reconcile(101, 11.3)
        assertThat(rows).hasSize(2)
        assertThat(rows[0].ids.pumpId).isNull()
        verify(storage, never()).removeBolusWithTemporaryId(any())
    }

    @Test fun `only exact approved incident pairs are repaired and remain idempotent`() {
        rows += local(3971, 11.3, start + 209)
        rows += BS(id = 3974, timestamp = start, amount = 11.3, type = BS.Type.NORMAL, ids = IDs(pumpId = 101, pumpType = type, pumpSerial = serial))
        rows += local(3970, 0.1, 1789265875390L, BS.Type.SMB)
        rows += BS(id = 3972, timestamp = 1789265876000L, amount = 0.1, type = BS.Type.NORMAL, ids = IDs(pumpId = 102, pumpType = type, pumpSerial = serial))
        repeat(2) {
            reconcile(101, 11.3)
            reconcile(102, 0.1, 1789265876000L)
        }
        val valid = rows.filter { it.isValid }
        assertThat(valid.map { it.id }).containsExactly(3974L, 3972L)
        assertThat(valid.sumOf { it.amount }).isWithin(0.00001).of(11.4)
        assertThat(valid.single { it.id == 3972L }.type).isEqualTo(BS.Type.SMB)
        assertThat(rows).hasSize(4) // Audit records are retained, not deleted.
    }

    @Test fun `unapproved duplicate is flagged without deleting any record`() {
        rows += local(30, 11.3)
        rows += BS(id = 31, timestamp = start, amount = 11.3, type = BS.Type.NORMAL, ids = IDs(pumpId = 101, pumpType = type, pumpSerial = serial))
        assertThrows(MedtronicBolusReconciliationException::class.java) { reconcile(101, 11.3) }
        verify(persistence, never()).invalidateBolus(any(), any(), any(), anyOrNull(), any())
    }

    @Test fun `approved repair does not depend on a new radio history record`() {
        rows += local(3971, 11.3, start + 209)
        rows += BS(id = 3974, timestamp = start, amount = 11.3, type = BS.Type.NORMAL,
            ids = IDs(pumpId = 20260913101804001L, pumpType = type, pumpSerial = serial))
        val worker = reconciler
        worker.repairApprovedIncident(type, serial)
        worker.repairApprovedIncident(type, serial)
        assertThat(rows.filter { it.isValid }.sumOf { it.amount }).isEqualTo(11.3)
        assertThat(rows).hasSize(2)
    }

    @Test fun `incident repair checks the exact timestamp as well as record IDs`() {
        rows += local(3971, 11.3, start + 5000)
        rows += BS(id = 3974, timestamp = start, amount = 11.3, type = BS.Type.NORMAL,
            ids = IDs(pumpId = 20260913101804001L, pumpType = type, pumpSerial = serial))
        reconciler.repairApprovedIncident(type, serial)
        assertThat(rows.all { it.isValid }).isTrue()
        verify(persistence, never()).invalidateBolus(any(), any(), any(), anyOrNull(), any())
    }
}
