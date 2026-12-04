package app.aaps.core.objects.extensions

import android.content.Context
import android.content.Intent
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.bolusFailureAlarmRequired
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.ui.UiInteraction

const val EXTRA_BOLUS_FAILURE_NOTICE = "app.aaps.extra.BOLUS_FAILURE_NOTICE"

fun UiInteraction.reportBolusFailure(result: PumpEnactResult, rh: ResourceHelper, context: Context) {
    if (result.bolusFailureAlarmRequired()) {
        runAlarm(result.comment, rh.gs(app.aaps.core.ui.R.string.treatmentdeliveryerror), app.aaps.core.ui.R.raw.boluserror)
    } else {
        context.startActivity(Intent(context, errorHelperActivity).apply {
            putExtra(EXTRA_BOLUS_FAILURE_NOTICE, result.comment)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }
}
