package app.aaps.pump.medtronic.comm

/**
 * Separates the safe retry boundary of a Medtronic bolus from the irreversible
 * dose-payload send. Attention failures are known to happen before any dose data
 * is sent. Once the payload send starts, a missing ACK is treated as uncertain
 * delivery and the payload must not be sent again automatically.
 */
internal enum class MedtronicBolusCommandOutcome {
    ACKNOWLEDGED,
    ATTENTION_FAILED,
    CANCELLED_BEFORE_PAYLOAD,
    PAYLOAD_SENT_ACK_MISSING
}

internal data class MedtronicBolusCommandCallbacks(
    val isCancelled: () -> Boolean,
    val beginPayloadSend: () -> Boolean
)
