package app.aaps.pump.medtronic

import app.aaps.pump.medtronic.data.dto.TempBasalPair
import app.aaps.pump.medtronic.comm.MedtronicPendingBolusConfirmation
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class MedtronicBolusDeliveryEstimateUTest {

    @Test
    fun `acknowledged delivery window restored after restart is shown as waiting for delivery`() {
        val pending = MedtronicPendingBolusConfirmation(1_000L, 261_400L, 6.2,
            MedtronicPendingBolusConfirmation.State.ACKNOWLEDGED_AWAITING_HISTORY)
        assertThat(MedtronicPumpPlugin.queueBusyStatusRes(pending, false, 128_000L))
            .isEqualTo(R.string.medtronic_queue_waiting_delivery)
        assertThat(MedtronicPumpPlugin.queueBusyStatusRes(pending, false, 261_400L))
            .isEqualTo(R.string.medtronic_queue_busy)
    }

    @Test
    fun `missing payload ACK shows uncertainty even during or after estimated delivery`() {
        val pending = MedtronicPendingBolusConfirmation(1_000L, 206_800L, 4.9,
            MedtronicPendingBolusConfirmation.State.PAYLOAD_DELIVERY_UNCERTAIN)
        assertThat(MedtronicPumpPlugin.queueBusyStatusRes(pending, true, 128_000L))
            .isEqualTo(R.string.medtronic_queue_waiting_confirmation)
        assertThat(MedtronicPumpPlugin.queueBusyStatusRes(pending, false, 400_000L))
            .isEqualTo(R.string.medtronic_queue_waiting_confirmation)
    }

    @Test
    fun `busy status does not invent a bolus when no delivery is tracked`() {
        assertThat(MedtronicPumpPlugin.queueBusyStatusRes(null, false, 100_000L))
            .isEqualTo(R.string.medtronic_queue_busy)
        assertThat(MedtronicPumpPlugin.queueBusyStatusRes(null, true, 100_000L))
            .isEqualTo(R.string.medtronic_queue_waiting_delivery)
    }

    @Test
    fun `treatment wake probe stops only for expiry or pre-send cancellation`() {
        assertThat(MedtronicPumpPlugin.shouldAbortTreatmentWakeProbe(requestExpired = false, cancellationRequested = false)).isFalse()
        assertThat(MedtronicPumpPlugin.shouldAbortTreatmentWakeProbe(requestExpired = true, cancellationRequested = false)).isTrue()
        assertThat(MedtronicPumpPlugin.shouldAbortTreatmentWakeProbe(requestExpired = false, cancellationRequested = true)).isTrue()
    }

    @Test
    fun `SMB remains valid through pump wake and expires at the upstream one minute boundary`() {
        val algorithmTimestamp = 1_000_000L

        assertThat(MedtronicPumpPlugin.bolusRequestExpiresAt(algorithmTimestamp, algorithmTimestamp))
            .isEqualTo(algorithmTimestamp + 60_000L)
        assertThat(MedtronicPumpPlugin.isBolusRequestExpired(algorithmTimestamp, algorithmTimestamp, algorithmTimestamp))
            .isFalse()
        assertThat(MedtronicPumpPlugin.isBolusRequestExpired(algorithmTimestamp, algorithmTimestamp, algorithmTimestamp + 4_000L))
            .isFalse()
        assertThat(MedtronicPumpPlugin.isBolusRequestExpired(algorithmTimestamp, algorithmTimestamp, algorithmTimestamp + 59_999L))
            .isFalse()
        assertThat(MedtronicPumpPlugin.isBolusRequestExpired(algorithmTimestamp, algorithmTimestamp, algorithmTimestamp + 60_000L))
            .isTrue()
    }

    @Test
    fun `manual bolus keeps its existing request age boundary`() {
        val requestTimestamp = 2_000_000L

        assertThat(MedtronicPumpPlugin.bolusRequestExpiresAt(0L, requestTimestamp))
            .isEqualTo(requestTimestamp + 60_000L)
        assertThat(MedtronicPumpPlugin.isBolusRequestExpired(0L, requestTimestamp, requestTimestamp + 60_000L))
            .isFalse()
        assertThat(MedtronicPumpPlugin.isBolusRequestExpired(0L, requestTimestamp, requestTimestamp + 60_001L))
            .isTrue()
    }

    @Test
    fun `visible progress and safety window use the same conservative rate`() {
        val payloadStartedAt = 1_000_000L
        val ackReceivedAt = payloadStartedAt + 500L

        val halfUnitProgressEnd = MedtronicPumpPlugin.estimatedBolusProgressEndAtMs(payloadStartedAt, 0.5)
        val fiveUnitProgressEnd = MedtronicPumpPlugin.estimatedBolusProgressEndAtMs(payloadStartedAt, 5.0)
        val observedLargeBolusProgressEnd = MedtronicPumpPlugin.estimatedBolusProgressEndAtMs(payloadStartedAt, 10.6)
        val halfUnitSafetyEnd = MedtronicPumpPlugin.estimatedBolusSafetyEndAtMs(payloadStartedAt, 0.5)
        val fiveUnitSafetyEnd = MedtronicPumpPlugin.estimatedBolusSafetyEndAtMs(payloadStartedAt, 5.0)
        val observedLargeBolusSafetyEnd = MedtronicPumpPlugin.estimatedBolusSafetyEndAtMs(payloadStartedAt, 10.6)

        assertThat(halfUnitProgressEnd).isEqualTo(payloadStartedAt + 21_000L)
        assertThat(halfUnitProgressEnd - ackReceivedAt).isEqualTo(20_500L)
        assertThat(fiveUnitProgressEnd).isEqualTo(payloadStartedAt + 210_000L)
        assertThat(halfUnitSafetyEnd).isEqualTo(payloadStartedAt + 21_000L)
        assertThat(fiveUnitSafetyEnd).isEqualTo(payloadStartedAt + 210_000L)
        assertThat(halfUnitProgressEnd).isEqualTo(halfUnitSafetyEnd)
        assertThat(fiveUnitProgressEnd).isEqualTo(fiveUnitSafetyEnd)
        assertThat(observedLargeBolusProgressEnd).isEqualTo(payloadStartedAt + 445_200L)
        assertThat(observedLargeBolusProgressEnd).isEqualTo(observedLargeBolusSafetyEnd)
    }

    @Test
    fun `estimate follows elapsed delivery time`() {
        val estimate = MedtronicPumpPlugin.estimateBolusDelivery(
            requestedUnits = 2.0,
            elapsedMs = 42_000L,
            durationMs = 84_000L
        )

        assertThat(estimate.deliveredUnits).isWithin(0.0001).of(1.0)
        assertThat(estimate.remainingUnits).isWithin(0.0001).of(1.0)
    }

    @Test
    fun `estimate is clamped to the requested dose`() {
        val beforeStart = MedtronicPumpPlugin.estimateBolusDelivery(1.5, -1_000L, 63_000L)
        val afterEnd = MedtronicPumpPlugin.estimateBolusDelivery(1.5, 70_000L, 63_000L)

        assertThat(beforeStart.deliveredUnits).isEqualTo(0.0)
        assertThat(beforeStart.remainingUnits).isEqualTo(1.5)
        assertThat(afterEnd.deliveredUnits).isEqualTo(1.5)
        assertThat(afterEnd.remainingUnits).isEqualTo(0.0)
    }

    @Test
    fun `unconfirmed bolus still permits zero and lower temporary basal safety actions`() {
        val programmedBasal = 0.7
        val noActiveTbr = TempBasalPair(0.0, false, 0)
        val activeLowTbr = TempBasalPair(0.4, false, 60)

        assertThat(MedtronicPumpPlugin.isInsulinReducingTbr(0.0, 120, noActiveTbr, programmedBasal)).isTrue()
        assertThat(MedtronicPumpPlugin.isInsulinReducingTbr(0.5, 30, noActiveTbr, programmedBasal)).isTrue()
        assertThat(MedtronicPumpPlugin.isInsulinReducingTbr(0.8, 30, noActiveTbr, programmedBasal)).isFalse()
        assertThat(MedtronicPumpPlugin.isInsulinReducingTbr(0.5, 30, activeLowTbr, programmedBasal)).isFalse()
    }

    @Test
    fun `unconfirmed bolus blocks canceling a low temp but permits canceling a high temp`() {
        val programmedBasal = 0.7

        assertThat(
            MedtronicPumpPlugin.isTbrCancellationInsulinReducing(
                TempBasalPair(0.0, false, 60),
                programmedBasal
            )
        ).isFalse()
        assertThat(
            MedtronicPumpPlugin.isTbrCancellationInsulinReducing(
                TempBasalPair(1.0, false, 60),
                programmedBasal
            )
        ).isTrue()
        assertThat(
            MedtronicPumpPlugin.isTbrCancellationInsulinReducing(
                TempBasalPair(1.0, false, 60),
                programmedBasalRate = 0.0
            )
        ).isFalse()
    }

    @Test
    fun `pump clock readback must be within twenty seconds`() {
        assertThat(MedtronicPumpPlugin.isPumpClockDifferenceAcceptable(-20)).isTrue()
        assertThat(MedtronicPumpPlugin.isPumpClockDifferenceAcceptable(20)).isTrue()
        assertThat(MedtronicPumpPlugin.isPumpClockDifferenceAcceptable(21)).isFalse()
    }
}
