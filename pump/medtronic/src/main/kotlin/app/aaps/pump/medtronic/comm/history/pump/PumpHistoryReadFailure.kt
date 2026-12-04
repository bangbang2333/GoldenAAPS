package app.aaps.pump.medtronic.comm.history.pump

enum class PumpHistoryReadFailure {
    AttentionTimeout,
    AttentionRejected,
    RadioWakeFailed,
    ArgumentsTimeout,
    NoMoreHistoryPages,
    UnexpectedFirstResponse,
    FrameTimeout,
    FrameMismatch,
    ShortPage,
    Checksum,
    Decode,
    BolusReconciliation,
    YieldedForBolus,
    TargetNotReached
}
