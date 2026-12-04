package app.aaps.core.ui.dialogs

import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.queue.Callback
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.ui.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** The activity owns the confirmation after the input fragment dismisses. Used only by phone bolus dialogs. */
class BolusConfirmation private constructor(
    private val activity: FragmentActivity,
    private val queue: CommandQueue,
    private var pauseId: Long?
) : DefaultLifecycleObserver {

    private val handler = Handler(Looper.getMainLooper())
    private var dialog: AlertDialog? = null
    private var closed = false
    private val timeout = Runnable { expire() }

    val givesInsulin: Boolean get() = pauseId != null

    companion object {
        /** False leaves the entry dialog open with its original input. */
        fun prepare(activity: FragmentActivity, queue: CommandQueue, previewInsulin: Double, recordOnly: Boolean = false, show: (BolusConfirmation) -> Unit): Boolean {
            if (activity.isFinishing || activity.isDestroyed) return false
            val givesInsulin = !recordOnly && previewInsulin > 0.0
            val id = if (givesInsulin) queue.beginBolusConfirmation() else null
            if (givesInsulin && id == null) {
                OKDialog.show(activity, activity.getString(R.string.bolus), activity.getString(R.string.bolus_already_in_progress))
                return false
            }
            val confirmation = BolusConfirmation(activity, queue, id)
            try {
                activity.lifecycle.addObserver(confirmation)
                if (id != null) confirmation.handler.postDelayed(confirmation.timeout, CommandQueue.BOLUS_CONFIRMATION_MS)
                show(confirmation)
                return confirmation.dialog != null
            } catch (e: Throwable) {
                confirmation.close()
                throw e
            } finally {
                if (confirmation.dialog == null) confirmation.close()
            }
        }
    }

    /** A final calculation can reduce a positive preview to a carbs-only record. */
    fun releaseForRecord() {
        pauseId?.let(queue::endBolusConfirmation)
        pauseId = null
        handler.removeCallbacks(timeout)
    }

    override fun onDestroy(owner: LifecycleOwner) = close()

    private fun close() {
        if (closed) return
        closed = true
        releaseForRecord()
        activity.lifecycle.removeObserver(this)
        dialog?.dismiss()
        dialog = null
    }

    private fun expire() {
        if (closed) return
        close()
        if (!activity.isFinishing && !activity.isDestroyed)
            OKDialog.show(activity, activity.getString(R.string.bolus), activity.getString(R.string.bolus_confirmation_expired))
    }

    fun enqueue(info: DetailedBolusInfo, callback: Callback): Boolean {
        val id = pauseId
        if (info.insulin > 0.0) {
            check(id != null && !closed) { "Phone bolus submitted without its confirmation" }
            return queue.bolusForConfirmation(id, info, callback)
        }
        return queue.bolus(info, callback)
    }

    fun showConfirmation(title: String, message: CharSequence, ok: () -> Unit) {
        val builder = builder(title, message)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (closed || activity.isFinishing || activity.isDestroyed) {
                    close()
                } else if (pauseId?.let(queue::handOverBolusConfirmation) == false) {
                    expire()
                } else {
                    try {
                        ok()
                    } finally {
                        close()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> close() }
        display(builder)
    }

    fun showAdvisorChoice(title: String, message: String, yes: () -> Unit, no: () -> Unit) {
        val builder = builder(title, message)
            .setPositiveButton(R.string.yes) { _, _ -> nextStep(yes) }
            .setNegativeButton(R.string.no) { _, _ -> nextStep(no) }
            .setNeutralButton(R.string.cancel) { _, _ -> close() }
        display(builder)
    }

    private fun nextStep(showNext: () -> Unit) {
        if (closed || activity.isFinishing || activity.isDestroyed) {
            close()
            return
        }
        val previous = dialog
        try {
            showNext()
        } catch (e: Throwable) {
            close()
            throw e
        } finally {
            if (dialog === previous) close()
        }
    }

    private fun builder(title: String, message: CharSequence) =
        MaterialAlertDialogBuilder(activity, R.style.DialogTheme)
            .setCustomTitle(AlertDialogHelper.buildCustomTitle(activity, title))
            .setMessage(message)

    private fun display(builder: MaterialAlertDialogBuilder) {
        val next = builder.create()
        // An Advisor choice is dismissed after its listener has opened the final dialog.
        next.setOnDismissListener { if (dialog === next) close() }
        next.setCanceledOnTouchOutside(false)
        dialog = next
        next.show()
    }
}
