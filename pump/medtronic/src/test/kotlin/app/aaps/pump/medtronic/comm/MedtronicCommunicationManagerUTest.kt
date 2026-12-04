package app.aaps.pump.medtronic.comm

import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryReadFailure
import app.aaps.pump.medtronic.defs.MedtronicCommandType
import app.aaps.pump.medtronic.defs.MedtronicDeviceType
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class MedtronicCommunicationManagerUTest {

    @Test
    fun `bolus probes preserve transmission overhead and never select the long receive timeout`() {
        assertThat(MedtronicCommunicationManager.bolusWakeProbeTimeoutMs(15_000L)).isEqualTo(2_000)
        assertThat(MedtronicCommunicationManager.bolusWakeProbeTimeoutMs(8_000L)).isEqualTo(500)
        assertThat(MedtronicCommunicationManager.bolusWakeProbeTimeoutMs(7_999L)).isNull()
        assertThat(MedtronicCommunicationManager.bolusWakeProbeTimeoutMs(0L)).isNull()
        assertThat(MedtronicCommunicationManager.bolusWakeProbeTimeoutMs(-1L)).isNull()
    }

    @Test
    fun `OrangeLink gets one short wake probe followed by full fallback`() {
        assertThat(MedtronicCommunicationManager.wakeProbeTimeoutMs(isOrangeLink = true, retry = 0)).isEqualTo(8_000)
        assertThat(MedtronicCommunicationManager.wakeProbeTimeoutMs(isOrangeLink = true, retry = 1)).isEqualTo(25_000)
    }

    @Test
    fun `non OrangeLink keeps the full wake timeout`() {
        assertThat(MedtronicCommunicationManager.wakeProbeTimeoutMs(isOrangeLink = false, retry = 0)).isEqualTo(25_000)
    }

    @Test
    fun `recent 712 OrangeLink communication permits one startup quick probe`() {
        assertThat(
            MedtronicCommunicationManager.shouldUseStartupQuickProbe(
                isOrangeLink = true,
                pumpModel = MedtronicDeviceType.Medtronic_712,
                lastVerifiedCommunication = 100_000L,
                now = 145_000L
            )
        ).isTrue()
    }

    @Test
    fun `startup quick probe is denied when verification is stale future or for another device`() {
        assertThat(
            MedtronicCommunicationManager.shouldUseStartupQuickProbe(true, MedtronicDeviceType.Medtronic_712, 100_000L, 145_001L)
        ).isFalse()
        assertThat(
            MedtronicCommunicationManager.shouldUseStartupQuickProbe(true, MedtronicDeviceType.Medtronic_712, 146_000L, 145_000L)
        ).isFalse()
        assertThat(
            MedtronicCommunicationManager.shouldUseStartupQuickProbe(false, MedtronicDeviceType.Medtronic_712, 100_000L, 101_000L)
        ).isFalse()
        assertThat(
            MedtronicCommunicationManager.shouldUseStartupQuickProbe(true, MedtronicDeviceType.Medtronic_722, 100_000L, 101_000L)
        ).isFalse()
        assertThat(
            MedtronicCommunicationManager.shouldUseStartupQuickProbe(true, MedtronicDeviceType.Medtronic_712, 0L, 1_000L)
        ).isFalse()
    }

    @Test
    fun `short retry delay is isolated to 712 OrangeLink startup policy`() {
        assertThat(MedtronicCommunicationManager.startupRetryDelayMs(true, MedtronicDeviceType.Medtronic_712)).isEqualTo(300L)
        assertThat(MedtronicCommunicationManager.startupRetryDelayMs(false, MedtronicDeviceType.Medtronic_712)).isEqualTo(1_000L)
        assertThat(MedtronicCommunicationManager.startupRetryDelayMs(true, MedtronicDeviceType.Medtronic_722)).isEqualTo(1_000L)
    }

    @Test
    fun `history recovery adds repeated wake probes only for 712 OrangeLink`() {
        assertThat(MedtronicCommunicationManager.historyRepeatedWakeProbeAttempts(true, MedtronicDeviceType.Medtronic_712)).isEqualTo(2)
        assertThat(MedtronicCommunicationManager.historyRepeatedWakeProbeAttempts(false, MedtronicDeviceType.Medtronic_712)).isEqualTo(0)
        assertThat(MedtronicCommunicationManager.historyRepeatedWakeProbeAttempts(true, MedtronicDeviceType.Medtronic_722)).isEqualTo(0)
    }

    @Test
    fun `712 uses its 31 available history pages as a hard safety cap`() {
        assertThat(MedtronicCommunicationManager.historyPageLimit(MedtronicDeviceType.Medtronic_712)).isEqualTo(31)
        assertThat(MedtronicCommunicationManager.historyPageLimit(MedtronicDeviceType.Medtronic_722)).isEqualTo(16)
    }

    @Test
    fun `explicit NAK after a valid page ends shallow replacement pump history`() {
        assertThat(
            MedtronicCommunicationManager.canFinishAtHistoryPageBoundary(
                pageNumber = 1,
                failure = PumpHistoryReadFailure.NoMoreHistoryPages,
                hasValidEntries = true
            )
        ).isTrue()
    }

    @Test
    fun `history cannot finish from first page NAK timeout or no valid entries`() {
        assertThat(
            MedtronicCommunicationManager.canFinishAtHistoryPageBoundary(0, PumpHistoryReadFailure.NoMoreHistoryPages, true)
        ).isFalse()
        assertThat(
            MedtronicCommunicationManager.canFinishAtHistoryPageBoundary(1, PumpHistoryReadFailure.ArgumentsTimeout, true)
        ).isFalse()
        assertThat(
            MedtronicCommunicationManager.canFinishAtHistoryPageBoundary(1, PumpHistoryReadFailure.NoMoreHistoryPages, false)
        ).isFalse()
    }

    @Test
    fun `only integrity and frame failures restart a complete history page`() {
        assertThat(MedtronicCommunicationManager.shouldRestartHistoryPage(PumpHistoryReadFailure.FrameMismatch)).isTrue()
        assertThat(MedtronicCommunicationManager.shouldRestartHistoryPage(PumpHistoryReadFailure.Checksum)).isTrue()
        assertThat(MedtronicCommunicationManager.shouldRestartHistoryPage(PumpHistoryReadFailure.AttentionTimeout)).isFalse()
        assertThat(MedtronicCommunicationManager.shouldRestartHistoryPage(PumpHistoryReadFailure.ArgumentsTimeout)).isFalse()
    }

    @Test
    fun `remaining insulin never accepts a delayed ACK as its response`() {
        assertThat(
            MedtronicCommunicationManager.responseMatchesRequest(
                MedtronicCommandType.GetRemainingInsulin,
                MedtronicCommandType.CommandACK
            )
        ).isFalse()
        assertThat(
            MedtronicCommunicationManager.responseMatchesRequest(
                MedtronicCommandType.GetRemainingInsulin,
                MedtronicCommandType.GetRemainingInsulin
            )
        ).isTrue()
    }

    @Test
    fun `response must come from the configured pump address`() {
        assertThat(MedtronicCommunicationManager.responseAddressMatches(byteArrayOf(0x01, 0x02, 0x03), byteArrayOf(0x01, 0x02, 0x03))).isTrue()
        assertThat(MedtronicCommunicationManager.responseAddressMatches(byteArrayOf(0x01, 0x02, 0x03), byteArrayOf(0x01, 0x02, 0x04))).isFalse()
        assertThat(MedtronicCommunicationManager.responseAddressMatches(byteArrayOf(0x01), null)).isFalse()
    }

    @Test
    fun `712 remaining insulin requires both data bytes`() {
        assertThat(
            MedtronicCommunicationManager.minimumPayloadLength(
                MedtronicCommandType.GetRemainingInsulin,
                MedtronicDeviceType.Medtronic_712
            )
        ).isEqualTo(2)
        assertThat(
            MedtronicCommunicationManager.minimumPayloadLength(
                MedtronicCommandType.GetRemainingInsulin,
                MedtronicDeviceType.Medtronic_554_Veo
            )
        ).isEqualTo(4)
    }

    @Test
    fun `legacy temporary basal read accepts the valid five byte response`() {
        assertThat(
            MedtronicCommunicationManager.minimumPayloadLength(
                MedtronicCommandType.ReadTemporaryBasal,
                MedtronicDeviceType.Medtronic_712
            )
        ).isEqualTo(5)
    }

    @Test
    fun `battery payload accepts pump status and rejects impossible voltage`() {
        assertThat(MedtronicCommunicationManager.isBatteryPayloadPlausible(byteArrayOf(0x00))).isTrue()
        assertThat(MedtronicCommunicationManager.isBatteryPayloadPlausible(byteArrayOf(0x00, 0x00, 0x7C))).isTrue()
        assertThat(MedtronicCommunicationManager.isBatteryPayloadPlausible(byteArrayOf(0x5B))).isFalse()
        assertThat(MedtronicCommunicationManager.isBatteryPayloadPlausible(byteArrayOf(0x00, 0x00, 0x10))).isFalse()
    }

    @Test
    fun `reservoir value must fit the configured cartridge`() {
        assertThat(MedtronicCommunicationManager.isReservoirValuePlausible(258.8, 300)).isTrue()
        assertThat(MedtronicCommunicationManager.isReservoirValuePlausible(301.0, 300)).isFalse()
        assertThat(MedtronicCommunicationManager.isReservoirValuePlausible(Double.NaN, 300)).isFalse()
    }

    @Test
    fun `one delayed unrelated response gets one bounded replacement attempt`() {
        assertThat(MedtronicCommunicationManager.shouldGrantUnexpectedResponseRetry(0)).isTrue()
        assertThat(MedtronicCommunicationManager.shouldGrantUnexpectedResponseRetry(1)).isFalse()
    }

    @Test
    fun `history frame response gets the legacy bounded three attempts`() {
        assertThat(MedtronicCommunicationManager.shouldRetryHistoryFrameResponse(0)).isTrue()
        assertThat(MedtronicCommunicationManager.shouldRetryHistoryFrameResponse(1)).isTrue()
        assertThat(MedtronicCommunicationManager.shouldRetryHistoryFrameResponse(2)).isTrue()
        assertThat(MedtronicCommunicationManager.shouldRetryHistoryFrameResponse(3)).isFalse()
    }

}
