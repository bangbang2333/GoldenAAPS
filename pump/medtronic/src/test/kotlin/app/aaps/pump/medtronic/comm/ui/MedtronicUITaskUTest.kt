package app.aaps.pump.medtronic.comm.ui

import app.aaps.pump.medtronic.comm.MedtronicBolusCommandOutcome
import app.aaps.pump.medtronic.comm.MedtronicCommunicationManager
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryResult
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntry
import app.aaps.pump.medtronic.defs.MedtronicCommandType
import app.aaps.pump.medtronic.defs.MedtronicUIResponseType
import app.aaps.pump.medtronic.driver.MedtronicPumpStatus
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.joda.time.LocalDateTime
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class MedtronicUITaskUTest {

    @Test
    fun `failed non-null history is an error and never advances communication time`() {
        val history = PumpHistoryResult(mock(), null, null)
        val manager = mock<MedtronicCommunicationManager>()
        val pumpStatus = mock<MedtronicPumpStatus>()
        whenever(manager.getPumpHistory(anyOrNull(), anyOrNull())).thenReturn(history)
        val task = MedtronicUITask(mock(), mock(), pumpStatus, mock())
            .with(MedtronicCommandType.GetHistoryData, listOf(mock<PumpHistoryEntry>(), LocalDateTime()))

        task.execute(manager)
        task.postProcess(mock())

        assertThat(task.result).isSameInstanceAs(history)
        assertThat(task.hasData()).isFalse()
        assertThat(task.responseType).isEqualTo(MedtronicUIResponseType.Error)
        assertThat(MedtronicUITask.resultConfirmsPumpCommunication(MedtronicCommandType.GetHistoryData, history)).isFalse()
        verify(pumpStatus, never()).setLastCommunicationToNow()
    }

    @Test
    fun `complete successful history advances communication time`() {
        val history = PumpHistoryResult(mock(), null, null).apply { markSuccessful() }
        val manager = mock<MedtronicCommunicationManager>()
        val pumpStatus = mock<MedtronicPumpStatus>()
        whenever(manager.getPumpHistory(anyOrNull(), anyOrNull())).thenReturn(history)
        val task = MedtronicUITask(mock(), mock(), pumpStatus, mock())
            .with(MedtronicCommandType.GetHistoryData, listOf(mock<PumpHistoryEntry>(), LocalDateTime()))

        task.execute(manager)
        task.postProcess(mock())

        assertThat(task.hasData()).isTrue()
        verify(pumpStatus).setLastCommunicationToNow()
    }

    @Test
    fun `false set result does not advance last communication`() {
        assertThat(MedtronicUITask.resultConfirmsPumpCommunication(MedtronicCommandType.SetTemporaryBasal, false)).isFalse()
        assertThat(MedtronicUITask.resultConfirmsPumpCommunication(MedtronicCommandType.SetBasalProfileSTD, false)).isFalse()
    }

    @Test
    fun `successful reads and writes confirm communication`() {
        assertThat(MedtronicUITask.resultConfirmsPumpCommunication(MedtronicCommandType.SetTemporaryBasal, true)).isTrue()
        assertThat(MedtronicUITask.resultConfirmsPumpCommunication(MedtronicCommandType.ReadTemporaryBasal, Any())).isTrue()
    }

    @Test
    fun `bolus requires the explicit acknowledged outcome`() {
        assertThat(MedtronicUITask.resultConfirmsPumpCommunication(MedtronicCommandType.SetBolus, MedtronicBolusCommandOutcome.ACKNOWLEDGED)).isTrue()
        assertThat(MedtronicUITask.resultConfirmsPumpCommunication(MedtronicCommandType.SetBolus, MedtronicBolusCommandOutcome.PAYLOAD_SENT_ACK_MISSING)).isFalse()
    }
}
