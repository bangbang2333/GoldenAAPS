package app.aaps.database.transactions

import app.aaps.database.DelegatedAppDatabase
import app.aaps.database.daos.TemporaryBasalDao
import app.aaps.database.daos.delegated.DelegatedTemporaryBasalDao
import app.aaps.database.entities.TemporaryBasal
import app.aaps.database.entities.embedments.InterfaceIDs
import app.aaps.database.entities.interfaces.DBEntry
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class InsertTemporaryBasalWithTempIdTransactionTest {

    private lateinit var database: DelegatedAppDatabase
    private lateinit var temporaryBasalDao: TemporaryBasalDao
    private lateinit var changes: MutableList<DBEntry>

    @BeforeEach
    fun setup() {
        temporaryBasalDao = mock()
        changes = mutableListOf()
        database = mock()
        whenever(database.temporaryBasalDao).thenReturn(DelegatedTemporaryBasalDao(changes, temporaryBasalDao))
    }

    @Test
    fun `inserts new temporary basal when not found by temp id`() {
        val tb = createTemporaryBasal(tempId = 500L, rate = 1.5, duration = 60_000L, timestamp = 2_000L)

        whenever(temporaryBasalDao.findByPumpTempIds(500L, InterfaceIDs.PumpType.DANA_I, "ABC123")).thenReturn(null)
        whenever(temporaryBasalDao.getTemporaryBasalActiveAtLegacy(tb.timestamp)).thenReturn(null)
        whenever(temporaryBasalDao.insertNewEntry(tb)).thenReturn(1L)

        val transaction = InsertTemporaryBasalWithTempIdTransaction(tb)
        transaction.database = database
        val result = transaction.run()

        assertThat(result.inserted).hasSize(1)
        assertThat(tb.id).isEqualTo(1L)
        assertThat(changes).containsExactly(tb)

        verify(temporaryBasalDao).insertNewEntry(tb)
    }

    @Test
    fun `does not insert when temporary basal already exists by temp id`() {
        val tb = createTemporaryBasal(tempId = 500L, rate = 1.5, duration = 60_000L, timestamp = 2_000L)
        val existing = createTemporaryBasal(tempId = 500L, rate = 1.5, duration = 60_000L, timestamp = 1_000L)

        whenever(temporaryBasalDao.findByPumpTempIds(500L, InterfaceIDs.PumpType.DANA_I, "ABC123")).thenReturn(existing)

        val transaction = InsertTemporaryBasalWithTempIdTransaction(tb)
        transaction.database = database
        val result = transaction.run()

        assertThat(result.inserted).isEmpty()
        assertThat(changes).isEmpty()

        verify(temporaryBasalDao, never()).insertNewEntry(any())
    }

    @Test
    fun `atomically cuts previous temporary basal from same pump before insert`() {
        val running = createTemporaryBasal(tempId = 400L, rate = 0.2, duration = 30 * 60_000L, timestamp = 1_000L).also { it.id = 10L }
        val replacement = createTemporaryBasal(tempId = 500L, rate = 0.6, duration = 30 * 60_000L, timestamp = 301_000L)

        whenever(temporaryBasalDao.findByPumpTempIds(500L, InterfaceIDs.PumpType.DANA_I, "ABC123")).thenReturn(null)
        whenever(temporaryBasalDao.getTemporaryBasalActiveAtLegacy(replacement.timestamp)).thenReturn(running)
        whenever(temporaryBasalDao.insertNewEntry(replacement)).thenReturn(11L)

        val transaction = InsertTemporaryBasalWithTempIdTransaction(replacement)
        transaction.database = database
        val result = transaction.run()

        assertThat(result.updated).hasSize(1)
        assertThat(running.duration).isEqualTo(300_000L)
        assertThat(running.interfaceIDs.endId).isEqualTo(500L)
        assertThat(result.inserted).containsExactly(replacement)
        assertThat(changes).containsExactly(running, replacement).inOrder()
        verify(temporaryBasalDao).updateExistingEntry(running)
        verify(temporaryBasalDao).insertNewEntry(replacement)
    }

    @Test
    fun `does not cut a record belonging to a different pump`() {
        val running = createTemporaryBasal(tempId = 400L, rate = 0.2, duration = 30 * 60_000L, timestamp = 1_000L).also {
            it.id = 10L
            it.interfaceIDs.pumpSerial = "OTHER"
        }
        val replacement = createTemporaryBasal(tempId = 500L, rate = 0.6, duration = 30 * 60_000L, timestamp = 301_000L)

        whenever(temporaryBasalDao.findByPumpTempIds(500L, InterfaceIDs.PumpType.DANA_I, "ABC123")).thenReturn(null)
        whenever(temporaryBasalDao.getTemporaryBasalActiveAtLegacy(replacement.timestamp)).thenReturn(running)
        whenever(temporaryBasalDao.insertNewEntry(replacement)).thenReturn(11L)

        val transaction = InsertTemporaryBasalWithTempIdTransaction(replacement)
        transaction.database = database
        transaction.run()

        assertThat(running.duration).isEqualTo(30 * 60_000L)
        verify(temporaryBasalDao, never()).updateExistingEntry(any())
    }

    private fun createTemporaryBasal(
        tempId: Long,
        rate: Double,
        duration: Long,
        timestamp: Long
    ): TemporaryBasal = TemporaryBasal(
        timestamp = timestamp,
        rate = rate,
        duration = duration,
        type = TemporaryBasal.Type.NORMAL,
        isAbsolute = true,
        interfaceIDs_backing = InterfaceIDs(
            temporaryId = tempId,
            pumpType = InterfaceIDs.PumpType.DANA_I,
            pumpSerial = "ABC123"
        )
    )
}
