package app.aaps.implementation.queue.commands

import app.aaps.core.data.time.T
import app.aaps.core.interfaces.alerts.LocalAlertUtils
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpStatusReadResultProvider
import app.aaps.core.interfaces.queue.Callback
import app.aaps.core.interfaces.queue.Command
import app.aaps.core.interfaces.resources.ResourceHelper
import dagger.android.HasAndroidInjector
import javax.inject.Inject
import javax.inject.Provider

class CommandReadStatus(
    injector: HasAndroidInjector,
    val reason: String,
    override val callback: Callback?,
) : Command {

    @Inject lateinit var aapsLogger: AAPSLogger
    @Inject lateinit var rh: ResourceHelper
    @Inject lateinit var activePlugin: ActivePlugin
    @Inject lateinit var localAlertUtils: LocalAlertUtils

    @Inject lateinit var pumpEnactResultProvider: Provider<PumpEnactResult>

    init {
        injector.androidInjector().inject(this)
    }

    override val commandType: Command.CommandType = Command.CommandType.READSTATUS

    override fun execute() {
        val pump = activePlugin.activePump
        val explicitResult = if (pump is PumpStatusReadResultProvider) pump.readPumpStatus(reason)
        else {
            pump.getPumpStatus(reason)
            null
        }
        localAlertUtils.reportPumpStatusRead()
        aapsLogger.debug(LTag.PUMPQUEUE, "CommandReadStatus executed. Reason: $reason")
        val result = explicitResult ?: pumpEnactResultProvider.get()
            .success(pump.lastDataTime > System.currentTimeMillis() - T.mins(1).msecs())
        callback?.result(result)?.run()
    }

    override fun status(): String = rh.gs(app.aaps.core.ui.R.string.read_status, reason)

    override fun log(): String = "READSTATUS $reason"
    override fun cancel() {
        aapsLogger.debug(LTag.PUMPQUEUE, "Result cancel")
        callback?.result(pumpEnactResultProvider.get().success(false).comment(app.aaps.core.ui.R.string.connectiontimedout))?.run()
    }
}
