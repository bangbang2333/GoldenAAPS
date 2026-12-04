package app.aaps.pump.medtronic.comm

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class MedtronicBolusSendGateUTest {

    @Test
    fun `cancel wins before dose sending starts`() {
        val gate = MedtronicBolusSendGate()

        gate.prepare()

        assertThat(gate.requestCancel()).isEqualTo(MedtronicBolusSendGate.CancelResult.CANCELLED_BEFORE_SEND)
        assertThat(gate.isCancelled()).isTrue()
        assertThat(gate.tryBeginSending()).isFalse()
    }

    @Test
    fun `cancel cannot claim success after dose sending starts`() {
        val gate = MedtronicBolusSendGate()

        gate.prepare()
        assertThat(gate.tryBeginSending()).isTrue()

        assertThat(gate.requestCancel()).isEqualTo(MedtronicBolusSendGate.CancelResult.TOO_LATE)
        assertThat(gate.isCancelled()).isFalse()
    }

    @Test
    fun `cancel with no pending bolus does nothing`() {
        val gate = MedtronicBolusSendGate()

        assertThat(gate.requestCancel()).isEqualTo(MedtronicBolusSendGate.CancelResult.NOTHING_PENDING)
    }

    @Test
    fun `reset allows the next bolus to use a fresh gate`() {
        val gate = MedtronicBolusSendGate()

        gate.prepare()
        gate.requestCancel()
        gate.reset()
        gate.prepare()

        assertThat(gate.tryBeginSending()).isTrue()
    }
}
