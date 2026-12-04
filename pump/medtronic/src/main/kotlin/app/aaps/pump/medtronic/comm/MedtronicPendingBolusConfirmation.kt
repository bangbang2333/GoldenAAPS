package app.aaps.pump.medtronic.comm

import app.aaps.core.utils.DateTimeUtil
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntry
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntryType
import app.aaps.pump.medtronic.data.dto.BolusDTO
import app.aaps.pump.medtronic.defs.PumpBolusType
import kotlin.math.abs

private const val HISTORY_COMPLETION_MARGIN_MS = 2 * 60_000L

/**
 * Durable description of a Medtronic bolus whose physical delivery still needs to be
 * reconciled with pump history.
 *
 * The record is persisted immediately before the dose-bearing RF payload is sent. This closes
 * the process-death window where a dose could reach the pump while AAPS forgets that it was sent.
 */
internal data class MedtronicPendingBolusConfirmation(
    val payloadSendStartedAtMs: Long,
    val expectedDeliveryEndAtMs: Long,
    val requestedUnits: Double,
    val state: State
) {

    enum class State {
        /** The dose payload may have reached the pump, but a valid ACK was not observed. */
        PAYLOAD_DELIVERY_UNCERTAIN,

        /** Legacy state written by a previous build; the next valid history reconciliation handles it. */
        HISTORY_READ_NO_MATCH_MANUAL_CHECK_REQUIRED,

        /** The pump ACKed the dose payload; history is still required to reconcile actual delivery. */
        ACKNOWLEDGED_AWAITING_HISTORY
    }

    val blocksAdditionalInsulin: Boolean
        get() = state == State.PAYLOAD_DELIVERY_UNCERTAIN ||
            state == State.HISTORY_READ_NO_MATCH_MANUAL_CHECK_REQUIRED

    fun deliveryWindowActiveAt(now: Long): Boolean = now < expectedDeliveryEndAtMs

    val historyAbsenceCanResolveAtMs: Long
        get() = expectedDeliveryEndAtMs + HISTORY_COMPLETION_MARGIN_MS

    fun canResolveFromHistoryAbsence(historyReadCompletedAtMs: Long): Boolean =
        historyReadCompletedAtMs >= historyAbsenceCanResolveAtMs

    fun encode(): String = listOf(
        FORMAT_VERSION,
        payloadSendStartedAtMs,
        expectedDeliveryEndAtMs,
        requestedUnits,
        state.name
    ).joinToString(SEPARATOR)

    companion object {

        private const val FORMAT_VERSION = "v1"
        private const val SEPARATOR = "|"

        fun decode(value: String): MedtronicPendingBolusConfirmation? {
            val fields = value.split(SEPARATOR)
            if (fields.size != 5 || fields[0] != FORMAT_VERSION) return null
            val startedAt = fields[1].toLongOrNull()?.takeIf { it > 0L } ?: return null
            val expectedEnd = fields[2].toLongOrNull()?.takeIf { it >= startedAt } ?: return null
            val units = fields[3].toDoubleOrNull()?.takeIf { it > 0.0 && it <= 25.0 } ?: return null
            val state = runCatching { State.valueOf(fields[4]) }.getOrNull() ?: return null
            return MedtronicPendingBolusConfirmation(startedAt, expectedEnd, units, state)
        }
    }
}

internal data class MedtronicBolusHistoryConfirmation(
    val pumpTimestampMs: Long,
    val requestedUnits: Double,
    val deliveredUnits: Double
)

internal object MedtronicBolusHistoryMatcher {

    // A 512/712 normal bolus is encoded in 0.1 U increments. Half a step avoids matching a
    // neighbouring valid dose while allowing harmless floating-point conversion noise.
    private const val AMOUNT_TOLERANCE_UNITS = 0.051
    private const val HISTORY_CLOCK_SKEW_BEFORE_MS = 30_000L
    private const val LEGACY_MAX_LOOKBACK_MS = 20 * 60_000L

    fun findConfirmation(
        pending: MedtronicPendingBolusConfirmation,
        history: Iterable<PumpHistoryEntry>
    ): MedtronicBolusHistoryConfirmation? {
        val earliest = pending.payloadSendStartedAtMs - HISTORY_CLOCK_SKEW_BEFORE_MS
        val latest = pending.expectedDeliveryEndAtMs + HISTORY_COMPLETION_MARGIN_MS

        return history.asSequence()
            .filter { it.entryType == PumpHistoryEntryType.Bolus }
            .mapNotNull { entry ->
                val bolus = entry.decodedData["Object"] as? BolusDTO ?: return@mapNotNull null
                if (bolus.bolusType != PumpBolusType.Normal) return@mapNotNull null
                val timestamp = runCatching { DateTimeUtil.toMillisFromATD(entry.atechDateTime) }.getOrNull()
                    ?: return@mapNotNull null
                if (timestamp !in earliest..latest) return@mapNotNull null
                if (abs(bolus.requestedAmount - pending.requestedUnits) > AMOUNT_TOLERANCE_UNITS) return@mapNotNull null
                MedtronicBolusHistoryConfirmation(timestamp, bolus.requestedAmount, bolus.deliveredAmount)
            }
            .minByOrNull { abs(it.pumpTimestampMs - pending.payloadSendStartedAtMs) }
    }

    /**
     * Older test builds persisted only the time at which post-bolus history confirmation was
     * requested (normally after the estimated delivery window). They can be migrated only when a
     * complete decoded history contains exactly one normal bolus in the entire possible x12
     * delivery interval. Ambiguous or empty history remains fail-closed.
     */
    fun findSingleLegacyConfirmation(
        legacyConfirmationRequestedAtMs: Long,
        history: Iterable<PumpHistoryEntry>
    ): MedtronicBolusHistoryConfirmation? {
        if (legacyConfirmationRequestedAtMs <= 0L) return null
        val earliest = legacyConfirmationRequestedAtMs - LEGACY_MAX_LOOKBACK_MS
        val latest = legacyConfirmationRequestedAtMs + HISTORY_COMPLETION_MARGIN_MS
        val candidates = history.asSequence()
            .filter { it.entryType == PumpHistoryEntryType.Bolus }
            .mapNotNull { entry ->
                val bolus = entry.decodedData["Object"] as? BolusDTO ?: return@mapNotNull null
                if (bolus.bolusType != PumpBolusType.Normal) return@mapNotNull null
                val timestamp = runCatching { DateTimeUtil.toMillisFromATD(entry.atechDateTime) }.getOrNull()
                    ?: return@mapNotNull null
                if (timestamp !in earliest..latest) return@mapNotNull null
                MedtronicBolusHistoryConfirmation(timestamp, bolus.requestedAmount, bolus.deliveredAmount)
            }
            .toList()
        return candidates.singleOrNull()
    }
}
