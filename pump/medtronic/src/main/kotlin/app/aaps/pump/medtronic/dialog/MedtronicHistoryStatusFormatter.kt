package app.aaps.pump.medtronic.dialog

import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.medtronic.R
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryReadFailure
import app.aaps.pump.medtronic.data.MedtronicHistoryData
import app.aaps.pump.medtronic.keys.MedtronicLongNonKey
import app.aaps.pump.medtronic.util.MedtronicUtil
import javax.inject.Inject

/** Shared wording for the pump tab and history screen, based on history's own read result. */
class MedtronicHistoryStatusFormatter @Inject constructor(
    private val rh: ResourceHelper,
    private val dateUtil: DateUtil,
    private val preferences: Preferences,
    private val historyData: MedtronicHistoryData,
    private val medtronicUtil: MedtronicUtil
) {
    fun progress(): String = medtronicUtil.frameNumber?.let {
        rh.gs(R.string.medtronic_history_status_reading_frame, medtronicUtil.pageNumber + 1, it)
    } ?: rh.gs(R.string.medtronic_history_status_reading_page, medtronicUtil.pageNumber + 1)

    fun details(nextReadAt: Long?): String = buildList {
        if (!historyData.historyReadInProgress && historyData.lastHistoryReadSucceeded == false) {
            failureResource(historyData.lastHistoryReadFailure)?.let { add(rh.gs(it)) }
        }
        val lastReadAt = preferences.get(MedtronicLongNonKey.LastSuccessfulHistoryReadAt)
        add(if (lastReadAt > 0L) rh.gs(R.string.medtronic_history_last_sync, dateUtil.dateAndTimeAndSecondsString(lastReadAt))
            else rh.gs(R.string.medtronic_history_never_synced))
        if (!historyData.historyReadInProgress && historyData.lastHistoryReadSucceeded == false && nextReadAt != null && nextReadAt > 0L) {
            add(if (nextReadAt > dateUtil.now()) rh.gs(R.string.medtronic_history_next_retry, dateUtil.timeStringWithSeconds(nextReadAt))
                else rh.gs(R.string.medtronic_history_retry_due))
        }
    }.joinToString("\n")

    private fun failureResource(failure: PumpHistoryReadFailure?): Int? = when (failure) {
        PumpHistoryReadFailure.AttentionTimeout,
        PumpHistoryReadFailure.AttentionRejected -> R.string.medtronic_history_failure_attention
        PumpHistoryReadFailure.RadioWakeFailed -> R.string.medtronic_history_failure_radio_wake
        PumpHistoryReadFailure.ArgumentsTimeout -> R.string.medtronic_history_failure_arguments
        PumpHistoryReadFailure.NoMoreHistoryPages,
        PumpHistoryReadFailure.UnexpectedFirstResponse -> R.string.medtronic_history_failure_first_frame
        PumpHistoryReadFailure.FrameTimeout,
        PumpHistoryReadFailure.FrameMismatch -> R.string.medtronic_history_failure_frame
        PumpHistoryReadFailure.ShortPage -> R.string.medtronic_history_failure_short_page
        PumpHistoryReadFailure.Checksum -> R.string.medtronic_history_failure_checksum
        PumpHistoryReadFailure.BolusReconciliation -> R.string.medtronic_history_failure_reconciliation
        PumpHistoryReadFailure.Decode -> R.string.medtronic_history_failure_decode
        PumpHistoryReadFailure.YieldedForBolus -> R.string.medtronic_history_failure_yielded
        PumpHistoryReadFailure.TargetNotReached -> R.string.medtronic_history_failure_target
        null -> null
    }
}
