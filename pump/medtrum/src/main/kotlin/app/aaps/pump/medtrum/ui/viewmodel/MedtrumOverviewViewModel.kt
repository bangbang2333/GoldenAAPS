package app.aaps.pump.medtrum.ui.viewmodel

import androidx.lifecycle.LiveData
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.pump.medtrum.MedtrumPlugin
import app.aaps.pump.medtrum.MedtrumPump
import app.aaps.pump.medtrum.R
import app.aaps.pump.medtrum.code.ConnectionState
import app.aaps.pump.medtrum.code.EventType
import app.aaps.pump.medtrum.comm.enums.BasalType
import app.aaps.pump.medtrum.comm.enums.MedtrumPumpState
import app.aaps.pump.medtrum.comm.enums.ModelType
import app.aaps.pump.medtrum.ui.MedtrumBaseNavigator
import app.aaps.pump.medtrum.ui.event.SingleLiveEvent
import app.aaps.pump.medtrum.ui.event.UIEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

class MedtrumOverviewViewModel @Inject constructor(
    private val aapsLogger: AAPSLogger,
    private val rh: ResourceHelper,
    private val profileFunction: ProfileFunction,
    private val commandQueue: CommandQueue,
    private val dateUtil: DateUtil,
    private val medtrumPlugin: MedtrumPlugin,
    val medtrumPump: MedtrumPump
) : BaseViewModel<MedtrumBaseNavigator>() {

    private val scope = CoroutineScope(Dispatchers.Default)

    private val _eventHandler = SingleLiveEvent<UIEvent<EventType>>()
    val eventHandler: LiveData<UIEvent<EventType>>
        get() = _eventHandler

    private val _canDoRefresh = SingleLiveEvent<Boolean>()
    val canDoRefresh: LiveData<Boolean>
        get() = _canDoRefresh

    private val _canDoResetAlarms = SingleLiveEvent<Boolean>()
    val canDoResetAlarms: LiveData<Boolean>
        get() = _canDoResetAlarms

    private val _bleStatus = SingleLiveEvent<String>()
    val bleStatus: LiveData<String>
        get() = _bleStatus

    private val _lastConnectionMinAgo = SingleLiveEvent<String>()
    val lastConnectionMinAgo: LiveData<String>
        get() = _lastConnectionMinAgo

    private val _lastBolus = SingleLiveEvent<String>()
    val lastBolus: LiveData<String>
        get() = _lastBolus

    private val _activeAlarms = SingleLiveEvent<String>()
    val activeAlarms: LiveData<String>
        get() = _activeAlarms

    private val _pumpType = SingleLiveEvent<String>()
    val pumpType: LiveData<String>
        get() = _pumpType

    private val _fwVersion = SingleLiveEvent<String>()
    val fwVersion: LiveData<String>
        get() = _fwVersion

    private val _patchNo = SingleLiveEvent<String>()
    val patchNo: LiveData<String>
        get() = _patchNo

    private val _patchExpiry = SingleLiveEvent<String>()
    val patchExpiry: LiveData<String>
        get() = _patchExpiry

    private val _patchAge = SingleLiveEvent<String>()
    val patchAge: LiveData<String>
        get() = _patchAge

    private val _activeBolusStatus = SingleLiveEvent<String>()
    val activeBolusStatus: LiveData<String>
        get() = _activeBolusStatus

    private val _pumpStateText = SingleLiveEvent<String>()
    val pumpStateText: LiveData<String>
        get() = _pumpStateText

    private val _basalTypeText = SingleLiveEvent<String>()
    val basalTypeText: LiveData<String>
        get() = _basalTypeText

    init {
        scope.launch {
            medtrumPump.connectionStateFlow.collect { state ->
                aapsLogger.debug(LTag.PUMP, "MedtrumViewModel connectionStateFlow: $state")
                when (state) {
                    ConnectionState.CONNECTING    -> {
                        _bleStatus.postValue("{fa-bluetooth-b spin}")
                        _canDoRefresh.postValue(false)
                    }

                    ConnectionState.CONNECTED     -> {
                        _bleStatus.postValue("{fa-bluetooth}")
                        _canDoRefresh.postValue(false)
                    }

                    ConnectionState.DISCONNECTED  -> {
                        _bleStatus.postValue("{fa-bluetooth-b}")
                        if (medtrumPump.pumpState > MedtrumPumpState.EJECTED && medtrumPump.pumpState < MedtrumPumpState.STOPPED) {
                            _canDoRefresh.postValue(true)
                        } else {
                            _canDoRefresh.postValue(false)
                        }
                    }

                    ConnectionState.DISCONNECTING -> {
                        _bleStatus.postValue("{fa-bluetooth-b spin}")
                        _canDoRefresh.postValue(true)
                    }
                }
                updateGUI()
            }
        }
        scope.launch {
            medtrumPump.pumpStateFlow.collect { state ->
                aapsLogger.debug(LTag.PUMP, "MedtrumViewModel pumpStateFlow: $state")
                _pumpStateText.postValue(pumpStateText(state))
                _canDoResetAlarms.postValue(
                    medtrumPump.pumpState.isSuspendedByPump()
                )

                updateGUI()
            }
        }
        scope.launch {
            medtrumPump.lastBasalTypeFlow.collect { type ->
                _basalTypeText.postValue(basalTypeText(type))
            }
        }
        scope.launch {
            medtrumPump.bolusAmountDeliveredFlow.collect { bolusAmount ->
                aapsLogger.debug(LTag.PUMP, "MedtrumViewModel bolusAmountDeliveredFlow: $bolusAmount")
                if (!medtrumPump.bolusDone && medtrumPlugin.isInitialized()) {
                    _activeBolusStatus.postValue(
                        dateUtil.timeString(medtrumPump.bolusStartTime) + " " + dateUtil.sinceString(medtrumPump.bolusStartTime, rh)
                            + " " + rh.gs(app.aaps.core.ui.R.string.format_insulin_units, bolusAmount) + " / " + rh.gs(
                            app.aaps.core.ui.R.string.format_insulin_units, medtrumPump.bolusAmountToBeDelivered
                        )
                    )
                }
            }
        }
        // Periodically update gui
        scope.launch {
            while (true) {
                updateGUI()
                kotlinx.coroutines.delay(T.mins(1).msecs())
            }
        }
        // Update gui on init
        updateGUI()
    }

    override fun onCleared() {
        super.onCleared()
        scope.cancel()
    }

    fun onClickRefresh() {
        commandQueue.readStatus(rh.gs(R.string.requested_by_user), null)
    }

    fun onClickResetAlarms() {
        commandQueue.clearAlarms(null)
    }

    fun onClickChangePatch() {
        aapsLogger.debug(LTag.PUMP, "ChangePatch Patch clicked!")
        val profile = profileFunction.getProfile()
        if (profile == null) {
            _eventHandler.postValue(UIEvent(EventType.PROFILE_NOT_SET))
        } else if (medtrumPump.pumpSN == 0L) {
            _eventHandler.postValue(UIEvent(EventType.SERIAL_NOT_SET))
        } else {
            _eventHandler.postValue(UIEvent(EventType.CHANGE_PATCH_CLICKED))
        }
    }

    private fun pumpStateText(state: MedtrumPumpState): String = when (state) {
        MedtrumPumpState.NONE                 -> rh.gs(R.string.pump_state_none)
        MedtrumPumpState.IDLE                 -> rh.gs(R.string.pump_state_idle)
        MedtrumPumpState.FILLED               -> rh.gs(R.string.pump_state_filled)
        MedtrumPumpState.PRIMING              -> rh.gs(R.string.pump_state_priming)
        MedtrumPumpState.PRIMED               -> rh.gs(R.string.pump_state_primed)
        MedtrumPumpState.EJECTING             -> rh.gs(R.string.pump_state_ejecting)
        MedtrumPumpState.EJECTED              -> rh.gs(R.string.pump_state_ejected)
        MedtrumPumpState.ACTIVE,
        MedtrumPumpState.ACTIVE_ALT           -> rh.gs(R.string.pump_state_active)
        MedtrumPumpState.LOW_BG_SUSPENDED,
        MedtrumPumpState.LOW_BG_SUSPENDED2    -> rh.gs(R.string.pump_state_low_glucose_suspended)
        MedtrumPumpState.AUTO_SUSPENDED       -> rh.gs(R.string.pump_state_auto_suspended)
        MedtrumPumpState.HOURLY_MAX_SUSPENDED -> rh.gs(R.string.pump_state_hourly_limit_suspended)
        MedtrumPumpState.DAILY_MAX_SUSPENDED  -> rh.gs(R.string.pump_state_daily_limit_suspended)
        MedtrumPumpState.SUSPENDED            -> rh.gs(R.string.pump_state_suspended)
        MedtrumPumpState.PAUSED               -> rh.gs(R.string.pump_state_paused)
        MedtrumPumpState.OCCLUSION            -> rh.gs(R.string.pump_state_occlusion)
        MedtrumPumpState.EXPIRED              -> rh.gs(R.string.pump_state_expired)
        MedtrumPumpState.RESERVOIR_EMPTY      -> rh.gs(R.string.pump_state_reservoir_empty)
        MedtrumPumpState.PATCH_FAULT,
        MedtrumPumpState.PATCH_FAULT2         -> rh.gs(R.string.pump_state_patch_fault)
        MedtrumPumpState.BASE_FAULT           -> rh.gs(R.string.pump_state_base_fault)
        MedtrumPumpState.BATTERY_OUT          -> rh.gs(R.string.pump_state_battery_empty)
        MedtrumPumpState.NO_CALIBRATION       -> rh.gs(R.string.pump_state_calibration_required)
        MedtrumPumpState.STOPPED              -> rh.gs(R.string.pump_state_stopped)
    }

    private fun basalTypeText(type: BasalType): String = when (type) {
        BasalType.NONE                               -> rh.gs(R.string.basal_type_none)
        BasalType.STANDARD                           -> rh.gs(R.string.basal_type_standard)
        BasalType.EXERCISE                           -> rh.gs(R.string.basal_type_exercise)
        BasalType.HOLIDAY                            -> rh.gs(R.string.basal_type_holiday)
        BasalType.PROGRAM_A                          -> rh.gs(R.string.basal_type_program_a)
        BasalType.PROGRAM_B                          -> rh.gs(R.string.basal_type_program_b)
        BasalType.ABSOLUTE_TEMP                      -> rh.gs(R.string.basal_type_temp_absolute)
        BasalType.RELATIVE_TEMP                      -> rh.gs(R.string.basal_type_temp_relative)
        BasalType.PROGRAM_C                          -> rh.gs(R.string.basal_type_program_c)
        BasalType.PROGRAM_D                          -> rh.gs(R.string.basal_type_program_d)
        BasalType.SICK                               -> rh.gs(R.string.basal_type_sick)
        BasalType.AUTO                               -> rh.gs(R.string.basal_type_auto)
        BasalType.NEW                                -> rh.gs(R.string.basal_type_new)
        BasalType.SUSPEND_LOW_GLUCOSE,
        BasalType.SUSPEND_PREDICT_LOW_GLUCOSE        -> rh.gs(R.string.basal_type_low_glucose_suspended)
        BasalType.SUSPEND_AUTO                       -> rh.gs(R.string.basal_type_auto_suspended)
        BasalType.SUSPEND_MORE_THAN_MAX_PER_HOUR     -> rh.gs(R.string.basal_type_hourly_limit_suspended)
        BasalType.SUSPEND_MORE_THAN_MAX_PER_DAY      -> rh.gs(R.string.basal_type_daily_limit_suspended)
        BasalType.SUSPEND_MANUAL                     -> rh.gs(R.string.basal_type_manually_suspended)
        BasalType.SUSPEND_KEY_LOST                   -> rh.gs(R.string.basal_type_key_lost_suspended)
        BasalType.STOP_OCCLUSION                     -> rh.gs(R.string.basal_type_occlusion_stopped)
        BasalType.STOP_EXPIRED                       -> rh.gs(R.string.basal_type_expired_stopped)
        BasalType.STOP_EMPTY                         -> rh.gs(R.string.basal_type_empty_stopped)
        BasalType.STOP_PATCH_FAULT,
        BasalType.STOP_PATCH_FAULT2                  -> rh.gs(R.string.basal_type_patch_fault_stopped)
        BasalType.STOP_BASE_FAULT                    -> rh.gs(R.string.basal_type_base_fault_stopped)
        BasalType.STOP_DISCARD                       -> rh.gs(R.string.basal_type_discarded)
        BasalType.STOP_BATTERY_EMPTY                 -> rh.gs(R.string.basal_type_battery_empty_stopped)
        BasalType.STOP                               -> rh.gs(R.string.basal_type_stopped)
        BasalType.PAUSE_INTERRUPT                    -> rh.gs(R.string.basal_type_interrupted)
        BasalType.PRIME                              -> rh.gs(R.string.basal_type_priming)
        BasalType.AUTO_MODE_START                    -> rh.gs(R.string.basal_type_auto_started)
        BasalType.AUTO_MODE_EXIT                     -> rh.gs(R.string.basal_type_auto_exited)
        BasalType.AUTO_MODE_TARGET_100,
        BasalType.AUTO_MODE_TARGET_110,
        BasalType.AUTO_MODE_TARGET_120               -> rh.gs(R.string.basal_type_auto_target)
        BasalType.AUTO_MODE_BREAKFAST                -> rh.gs(R.string.basal_type_auto_breakfast)
        BasalType.AUTO_MODE_LUNCH                    -> rh.gs(R.string.basal_type_auto_lunch)
        BasalType.AUTO_MODE_DINNER                   -> rh.gs(R.string.basal_type_auto_dinner)
        BasalType.AUTO_MODE_SNACK                    -> rh.gs(R.string.basal_type_auto_snack)
        BasalType.AUTO_MODE_EXERCISE_START,
        BasalType.AUTO_MODE_EXERCISE_EXIT            -> rh.gs(R.string.basal_type_auto_exercise)
    }

    private fun updateGUI() {
        // Update less dynamic values
        if (medtrumPump.lastConnection != 0L) {
            val agoMilliseconds = System.currentTimeMillis() - medtrumPump.lastConnection
            val agoMinutes = agoMilliseconds / 1000 / 60
            _lastConnectionMinAgo.postValue(rh.gs(app.aaps.core.interfaces.R.string.minago, agoMinutes))
        }
        if (medtrumPump.lastBolusTime != 0L) {
            val agoMilliseconds = System.currentTimeMillis() - medtrumPump.lastBolusTime
            val agoHours = agoMilliseconds.toDouble() / 60.0 / 60.0 / 1000.0
            if (agoHours < 6)
            // max 6h back
                _lastBolus.postValue(
                    dateUtil.timeString(medtrumPump.lastBolusTime) + " " + dateUtil.sinceString(medtrumPump.lastBolusTime, rh) + " " + rh.gs(
                        app.aaps.core.ui.R.string.format_insulin_units, medtrumPump.lastBolusAmount
                    )
                )
            else _lastBolus.postValue("")
        }
        if (medtrumPump.bolusDone || !medtrumPlugin.isInitialized()) {
            _activeBolusStatus.postValue("")
        }

        val activeAlarmStrings = medtrumPump.activeAlarms.map { medtrumPump.alarmStateToString(it) }
        _activeAlarms.postValue(activeAlarmStrings.joinToString("\n"))
        _pumpType.postValue(ModelType.fromValue(medtrumPump.deviceType).toString())
        _fwVersion.postValue(medtrumPump.swVersion)
        _patchNo.postValue(medtrumPump.patchId.toString())

        // Pump age
        if (medtrumPump.patchStartTime == 0L) {
            _patchAge.postValue("")
        } else {
            val age = System.currentTimeMillis() - medtrumPump.patchStartTime
            val agoString = dateUtil.timeAgoFullString(age, rh)
            val ageString = dateUtil.dateAndTimeString(medtrumPump.patchStartTime) + "\n" + agoString

            _patchAge.postValue(ageString)
        }

        // Pump Expiration
        if (medtrumPump.desiredPatchExpiration) {
            if (medtrumPump.patchStartTime == 0L) {
                _patchExpiry.postValue("")
            } else {
                val expiry = medtrumPump.patchStartTime + T.hours(72).msecs()
                val currentTime = System.currentTimeMillis()
                val timeLeft = expiry - currentTime
                val daysLeft = T.msecs(timeLeft).days()
                val hoursLeft = T.msecs(timeLeft).hours() % 24

                val daysString = if (daysLeft > 0) "$daysLeft ${rh.gs(app.aaps.core.interfaces.R.string.days)} " else ""
                val hoursString = "$hoursLeft ${rh.gs(app.aaps.core.interfaces.R.string.hours)}"

                val expiryString = dateUtil.dateAndTimeString(expiry) + "\n(" + daysString + hoursString + ")"

                _patchExpiry.postValue(expiryString)
            }
        } else {
            _patchExpiry.postValue(rh.gs(R.string.expiry_not_enabled))
        }
    }
}
