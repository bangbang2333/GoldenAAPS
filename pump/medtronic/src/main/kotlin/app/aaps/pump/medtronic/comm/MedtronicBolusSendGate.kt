package app.aaps.pump.medtronic.comm

/**
 * Defines the only safe cancellation boundary for a Medtronic bolus.
 * Cancellation can win while the dose body has not been sent. Once sending starts,
 * the driver must treat the bolus as potentially delivered and must not claim cancellation.
 */
internal class MedtronicBolusSendGate {

    enum class CancelResult {
        CANCELLED_BEFORE_SEND,
        TOO_LATE,
        NOTHING_PENDING
    }

    private enum class State {
        IDLE,
        PREPARING,
        CANCELLED,
        SENDING
    }

    private val lock = Any()
    private var state = State.IDLE

    fun prepare() = synchronized(lock) {
        state = State.PREPARING
    }

    fun requestCancel(): CancelResult = synchronized(lock) {
        when (state) {
            State.PREPARING -> {
                state = State.CANCELLED
                CancelResult.CANCELLED_BEFORE_SEND
            }

            State.CANCELLED -> CancelResult.CANCELLED_BEFORE_SEND
            State.SENDING   -> CancelResult.TOO_LATE
            State.IDLE      -> CancelResult.NOTHING_PENDING
        }
    }

    fun isCancelled(): Boolean = synchronized(lock) {
        state == State.CANCELLED
    }

    /** Atomically closes the cancellation window and starts the send phase. */
    fun tryBeginSending(): Boolean = synchronized(lock) {
        if (state != State.PREPARING) false
        else {
            state = State.SENDING
            true
        }
    }

    fun reset() = synchronized(lock) {
        state = State.IDLE
    }
}
