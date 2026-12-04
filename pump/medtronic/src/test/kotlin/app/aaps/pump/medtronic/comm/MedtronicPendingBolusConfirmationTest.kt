package app.aaps.pump.medtronic.comm

import app.aaps.core.utils.DateTimeUtil
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntry
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntryType
import app.aaps.pump.medtronic.data.dto.BolusDTO
import app.aaps.pump.medtronic.defs.MedtronicDeviceType
import app.aaps.pump.medtronic.defs.PumpBolusType
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class MedtronicPendingBolusConfirmationTest {

    private val startedAt = 1_785_741_438_000L

    @Test
    fun `restart preserves acknowledged dose busy window without classifying it uncertain`() {
        val original = MedtronicPendingBolusConfirmation(startedAt, startedAt + 42_000L, 1.0,
            MedtronicPendingBolusConfirmation.State.ACKNOWLEDGED_AWAITING_HISTORY)
        val restored = requireNotNull(MedtronicPendingBolusConfirmation.decode(original.encode()))
        assertThat(restored.blocksAdditionalInsulin).isFalse()
        assertThat(restored.deliveryWindowActiveAt(startedAt + 41_999L)).isTrue()
        assertThat(restored.deliveryWindowActiveAt(startedAt + 42_000L)).isFalse()
        assertThat(restored.canResolveFromHistoryAbsence(startedAt + 42_000L)).isFalse()
    }

    @Test
    fun `durable record round trips without losing safety state`() {
        val pending = MedtronicPendingBolusConfirmation(
            payloadSendStartedAtMs = startedAt,
            expectedDeliveryEndAtMs = startedAt + 248_000L,
            requestedUnits = 5.9,
            state = MedtronicPendingBolusConfirmation.State.PAYLOAD_DELIVERY_UNCERTAIN
        )

        assertThat(MedtronicPendingBolusConfirmation.decode(pending.encode())).isEqualTo(pending)
        assertThat(pending.blocksAdditionalInsulin).isTrue()
    }

    @Test
    fun `acknowledged legacy state does not block additional insulin`() {
        val pending = MedtronicPendingBolusConfirmation(
            payloadSendStartedAtMs = startedAt,
            expectedDeliveryEndAtMs = startedAt + 248_000L,
            requestedUnits = 5.9,
            state = MedtronicPendingBolusConfirmation.State.ACKNOWLEDGED_AWAITING_HISTORY
        )

        assertThat(pending.blocksAdditionalInsulin).isFalse()
    }

    @Test
    fun `history no-match state round trips and remains fail closed`() {
        val pending = MedtronicPendingBolusConfirmation(
            payloadSendStartedAtMs = startedAt,
            expectedDeliveryEndAtMs = startedAt + 248_000L,
            requestedUnits = 0.1,
            state = MedtronicPendingBolusConfirmation.State.HISTORY_READ_NO_MATCH_MANUAL_CHECK_REQUIRED
        )

        assertThat(MedtronicPendingBolusConfirmation.decode(pending.encode())).isEqualTo(pending)
        assertThat(pending.blocksAdditionalInsulin).isTrue()
    }

    @Test
    fun `history absence resolves only after delivery and history write margin`() {
        val pending = pending(0.1)
        val resolutionAt = pending.expectedDeliveryEndAtMs + 2 * 60_000L

        assertThat(pending.historyAbsenceCanResolveAtMs).isEqualTo(resolutionAt)
        assertThat(pending.canResolveFromHistoryAbsence(resolutionAt - 1L)).isFalse()
        assertThat(pending.canResolveFromHistoryAbsence(resolutionAt)).isTrue()
    }

    @Test
    fun `invalid or incomplete durable records fail closed at the caller`() {
        assertThat(MedtronicPendingBolusConfirmation.decode("")).isNull()
        assertThat(MedtronicPendingBolusConfirmation.decode("v1|1|2|not-a-dose|PAYLOAD_DELIVERY_UNCERTAIN")).isNull()
        assertThat(MedtronicPendingBolusConfirmation.decode("v2|1|2|1.0|PAYLOAD_DELIVERY_UNCERTAIN")).isNull()
    }

    @Test
    fun `history confirmation requires matching normal bolus amount and time`() {
        val pending = pending(5.9)
        val wrongAmount = bolus(startedAt + 5_000L, requested = 5.8, delivered = 5.8)
        val tooOld = bolus(startedAt - 31_000L, requested = 5.9, delivered = 5.9)
        val matching = bolus(startedAt + 240_000L, requested = 5.9, delivered = 5.7)

        val confirmation = MedtronicBolusHistoryMatcher.findConfirmation(pending, listOf(wrongAmount, tooOld, matching))

        assertThat(confirmation).isNotNull()
        assertThat(confirmation!!.requestedUnits).isEqualTo(5.9)
        assertThat(confirmation.deliveredUnits).isEqualTo(5.7)
        assertThat(confirmation.pumpTimestampMs).isEqualTo(startedAt + 240_000L)
    }

    @Test
    fun `successful history without the expected bolus does not confirm delivery`() {
        val confirmation = MedtronicBolusHistoryMatcher.findConfirmation(
            pending(2.0),
            listOf(bolus(startedAt + 10_000L, requested = 1.9, delivered = 1.9))
        )

        assertThat(confirmation).isNull()
    }

    @Test
    fun `legacy marker resolves only with one unambiguous normal bolus`() {
        val legacyMarkerAt = startedAt + 10 * 60_000L
        val only = bolus(startedAt + 5 * 60_000L, requested = 1.2, delivered = 1.2)
        val second = bolus(startedAt + 2 * 60_000L, requested = 0.5, delivered = 0.5)

        assertThat(MedtronicBolusHistoryMatcher.findSingleLegacyConfirmation(legacyMarkerAt, listOf(only))?.deliveredUnits).isEqualTo(1.2)
        assertThat(MedtronicBolusHistoryMatcher.findSingleLegacyConfirmation(legacyMarkerAt, emptyList())).isNull()
        assertThat(MedtronicBolusHistoryMatcher.findSingleLegacyConfirmation(legacyMarkerAt, listOf(only, second))).isNull()
    }

    private fun pending(units: Double) = MedtronicPendingBolusConfirmation(
        payloadSendStartedAtMs = startedAt,
        expectedDeliveryEndAtMs = startedAt + 5 * 60_000L,
        requestedUnits = units,
        state = MedtronicPendingBolusConfirmation.State.PAYLOAD_DELIVERY_UNCERTAIN
    )

    private fun bolus(timestampMs: Long, requested: Double, delivered: Double): PumpHistoryEntry {
        val entry = PumpHistoryEntry()
        entry.atechDateTime = DateTimeUtil.toATechDate(timestampMs)
        entry.setEntryType(MedtronicDeviceType.Medtronic_712, PumpHistoryEntryType.Bolus)
        entry.addDecodedData(
            "Object",
            BolusDTO(entry.atechDateTime, requested, delivered).also { it.bolusType = PumpBolusType.Normal }
        )
        return entry
    }
}
