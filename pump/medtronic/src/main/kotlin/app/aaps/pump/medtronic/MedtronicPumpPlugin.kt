package app.aaps.pump.medtronic

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.PowerManager
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import app.aaps.core.interfaces.pump.BolusPreparation
import app.aaps.core.interfaces.queue.CustomCommand
import android.os.IBinder
import android.os.SystemClock
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceScreen
import app.aaps.core.data.model.BS
import app.aaps.core.data.model.TB
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.ManufacturerType
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.pump.defs.TimeChangeType
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.Notification
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpQueueStatusProvider
import app.aaps.core.interfaces.pump.PumpStatusReadResultProvider
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.PumpSync.TemporaryBasalType
import app.aaps.core.interfaces.pump.actions.CustomAction
import app.aaps.core.interfaces.pump.actions.CustomActionType
import app.aaps.core.interfaces.pump.defs.determineCorrectBasalSize
import app.aaps.core.interfaces.queue.Command
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.AapsSchedulers
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventDismissBolusProgressIfRunning
import app.aaps.core.interfaces.rx.events.EventInitializationChanged
import app.aaps.core.interfaces.rx.events.EventOverviewBolusProgress
import app.aaps.core.interfaces.rx.events.EventOverviewBolusStopDeliveryEnabled
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.rx.events.EventRefreshButtonState
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.interfaces.rx.events.EventSWRLStatus
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.utils.DateTimeUtil
import app.aaps.core.validators.DefaultEditTextValidator
import app.aaps.core.validators.EditTextValidator
import app.aaps.core.validators.preferences.AdaptiveIntPreference
import app.aaps.core.validators.preferences.AdaptiveIntentPreference
import app.aaps.core.validators.preferences.AdaptiveListIntPreference
import app.aaps.core.validators.preferences.AdaptiveListPreference
import app.aaps.core.validators.preferences.AdaptiveStringPreference
import app.aaps.core.validators.preferences.AdaptiveSwitchPreference
import app.aaps.pump.common.PumpPluginAbstract
import app.aaps.pump.common.data.PumpStatus
import app.aaps.pump.common.defs.PumpDriverState
import app.aaps.pump.common.dialog.RileyLinkBLEConfigActivity
import app.aaps.pump.common.driver.refresh.PumpDataRefreshAction
import app.aaps.pump.common.driver.refresh.PumpDataRefreshType
import app.aaps.pump.common.events.EventRileyLinkDeviceStatusChange
import app.aaps.pump.common.hw.rileylink.shouldStartAutomaticTuneUp
import app.aaps.pump.common.hw.rileylink.ble.defs.RileyLinkEncodingType
import app.aaps.pump.common.hw.rileylink.ble.defs.RileyLinkTargetFrequency
import app.aaps.pump.common.hw.rileylink.defs.RileyLinkPumpDevice
import app.aaps.pump.common.hw.rileylink.defs.RileyLinkPumpInfo
import app.aaps.pump.common.hw.rileylink.defs.RileyLinkServiceState
import app.aaps.pump.common.hw.rileylink.keys.RileyLinkDoubleKey
import app.aaps.pump.common.hw.rileylink.keys.RileyLinkIntentPreferenceKey
import app.aaps.pump.common.hw.rileylink.keys.RileyLinkLongKey
import app.aaps.pump.common.hw.rileylink.keys.RileyLinkStringKey
import app.aaps.pump.common.hw.rileylink.keys.RileyLinkStringPreferenceKey
import app.aaps.pump.common.hw.rileylink.keys.RileylinkBooleanPreferenceKey
import app.aaps.pump.common.hw.rileylink.service.RileyLinkServiceData
import app.aaps.pump.common.hw.rileylink.service.tasks.ResetRileyLinkConfigurationTask
import app.aaps.pump.common.hw.rileylink.service.tasks.ServiceTaskExecutor
import app.aaps.pump.common.hw.rileylink.service.tasks.WakeAndTuneTask
import app.aaps.pump.common.sync.PumpDbEntryTBR
import app.aaps.pump.common.sync.PumpSyncEntriesCreator
import app.aaps.pump.common.sync.PumpSyncStorage
import app.aaps.pump.common.utils.ProfileUtil
import app.aaps.pump.medtronic.comm.MedtronicBolusSendGate
import app.aaps.pump.medtronic.comm.MedtronicBolusCommandCallbacks
import app.aaps.pump.medtronic.comm.MedtronicBolusCommandOutcome
import app.aaps.pump.medtronic.comm.MedtronicBolusHistoryMatcher
import app.aaps.pump.medtronic.comm.MedtronicPendingBolusConfirmation
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntry
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryResult
import app.aaps.pump.medtronic.data.MedtronicHistoryData
import app.aaps.pump.medtronic.data.dto.BasalProfile
import app.aaps.pump.medtronic.data.dto.BasalProfile.Companion.getProfilesByHourToString
import app.aaps.pump.medtronic.data.dto.BasalProfileEntry
import app.aaps.pump.medtronic.data.dto.ClockDTO
import app.aaps.pump.medtronic.dialog.MedtronicHistoryDisplayCache
import app.aaps.pump.medtronic.dialog.MedtronicLocalTbrOperation
import app.aaps.pump.medtronic.dialog.MedtronicLocalTbrOutcome
import app.aaps.pump.medtronic.data.dto.TempBasalPair
import app.aaps.pump.medtronic.defs.BasalProfileStatus
import app.aaps.pump.medtronic.defs.BatteryType
import app.aaps.pump.medtronic.defs.MedtronicCommandType
import app.aaps.pump.medtronic.defs.MedtronicCommandType.Companion.getSettings
import app.aaps.pump.medtronic.defs.MedtronicCustomActionType
import app.aaps.pump.medtronic.defs.MedtronicDeviceType
import app.aaps.pump.medtronic.defs.MedtronicNotificationType
import app.aaps.pump.medtronic.defs.MedtronicStatusRefreshType
import app.aaps.pump.medtronic.defs.MedtronicUIResponseType
import app.aaps.pump.medtronic.driver.MedtronicPumpStatus
import app.aaps.pump.medtronic.events.EventMedtronicPumpConfigurationChanged
import app.aaps.pump.medtronic.events.EventMedtronicPumpHistoryChanged
import app.aaps.pump.medtronic.events.EventMedtronicPumpValuesChanged
import app.aaps.pump.medtronic.keys.MedtronicBooleanPreferenceKey
import app.aaps.pump.medtronic.keys.MedtronicIntPreferenceKey
import app.aaps.pump.medtronic.keys.MedtronicLongNonKey
import app.aaps.pump.medtronic.keys.MedtronicStringNonKey
import app.aaps.pump.medtronic.keys.MedtronicStringPreferenceKey
import app.aaps.pump.medtronic.service.RileyLinkMedtronicService
import app.aaps.pump.medtronic.util.MedtronicUtil
import app.aaps.pump.medtronic.util.MedtronicUtil.Companion.isSame
import app.aaps.pump.medtronic.driver.MedtronicPumpDriverConfiguration
import org.joda.time.LocalDateTime
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.floor

/**
 * Created by andy on 23.04.18.
 *
 * @author Andy Rozman (andy.rozman@gmail.com)
 */
@Singleton
class MedtronicPumpPlugin @Inject constructor(
    aapsLogger: AAPSLogger,
    rh: ResourceHelper,
    preferences: Preferences,
    commandQueue: CommandQueue,
    rxBus: RxBus,
    context: Context,
    private val activePlugin: ActivePlugin,
    fabricPrivacy: FabricPrivacy,
    private val persistenceLayer: PersistenceLayer,
    private val medtronicUtil: MedtronicUtil,
    private val medtronicPumpStatus: MedtronicPumpStatus,
    private val medtronicHistoryData: MedtronicHistoryData,
    private val historyDisplayCache: MedtronicHistoryDisplayCache,
    private val rileyLinkServiceData: RileyLinkServiceData,
    private val serviceTaskExecutor: ServiceTaskExecutor,
    private val uiInteraction: UiInteraction,
    dateUtil: DateUtil,
    aapsSchedulers: AapsSchedulers,
    pumpSync: PumpSync,
    pumpSyncStorage: PumpSyncStorage,
    decimalFormatter: DecimalFormatter,
    pumpEnactResultProvider: Provider<PumpEnactResult>,
    private val wakeAndTuneTaskProvider: Provider<WakeAndTuneTask>,
    private val resetRileyLinkConfigurationTaskProvider: Provider<ResetRileyLinkConfigurationTask>
) : PumpPluginAbstract(
    pluginDescription = PluginDescription()
        .mainType(PluginType.PUMP)
        .fragmentClass(MedtronicFragment::class.java.name)
        .pluginIcon(app.aaps.core.ui.R.drawable.ic_veo_128)
        .pluginName(R.string.medtronic_name)
        .shortName(R.string.medtronic_name_short)
        .preferencesId(PluginDescription.PREFERENCE_SCREEN)
        .description(R.string.description_pump_medtronic),
    ownPreferences = listOf(
        RileylinkBooleanPreferenceKey::class.java, RileyLinkDoubleKey::class.java, RileyLinkIntentPreferenceKey::class.java,
        RileyLinkLongKey::class.java, RileyLinkStringKey::class.java, RileyLinkStringPreferenceKey::class.java,
        MedtronicBooleanPreferenceKey::class.java, MedtronicIntPreferenceKey::class.java,
        MedtronicLongNonKey::class.java, MedtronicStringNonKey::class.java, MedtronicStringPreferenceKey::class.java
    ),
    PumpType.MEDTRONIC_522_722,  // we default to most basic model, correct model from config is loaded later
    rh = rh,
    aapsLogger = aapsLogger,
    preferences = preferences,
    commandQueue = commandQueue,
    rxBus = rxBus,
    //activePlugin = activePlugin,
    context = context,
    fabricPrivacy = fabricPrivacy,
    dateUtil = dateUtil,
    aapsSchedulers = aapsSchedulers,
    pumpSync = pumpSync,
    pumpSyncStorage = pumpSyncStorage,
    decimalFormatter = decimalFormatter,
    //instantiator = instantiator,
    pumpEnactResultProvider = pumpEnactResultProvider,
    pumpDriverConfigurationInternal = MedtronicPumpDriverConfiguration()
), Pump, RileyLinkPumpDevice, PumpSyncEntriesCreator, PumpStatusReadResultProvider, BolusPreparation, PumpQueueStatusProvider {

    private var rileyLinkMedtronicService: RileyLinkMedtronicService? = null

    // variables for handling statuses and history (most moved to PumpAbstract now)
    private var lastPumpHistoryEntry: PumpHistoryEntry? = null
    private val progressCompletions = ConcurrentHashMap<Long, CompletableFuture<Unit>>()
    @Volatile private var bolusProgressRunning = false
    @Volatile private var bolusProgressOwnerId: Long? = null
    private var notifiedUncertainMarker: String? = null
    private class PrepareBolusCommand(val expiresAt: Long) : CustomCommand {
        val cancelled = AtomicBoolean(false)
        override val statusDescription = "准备美敦力连接"
    }

    override fun prepareForBolus(): AutoCloseable {
        val command = PrepareBolusCommand(SystemClock.elapsedRealtime() + 30_000L)
        val wakeLock = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AAPS:MedtronicBolusPreparation")
        wakeLock?.setReferenceCounted(false)
        wakeLock?.acquire(30_000L)
        // The ordinary pump queue serializes this probe with all radio commands.
        commandQueue.customCommand(command, null)
        return AutoCloseable {
            command.cancelled.set(true)
            if (wakeLock?.isHeld == true) wakeLock.release()
        }
    }

    @Synchronized
    override fun executeCustomCommand(customCommand: CustomCommand): PumpEnactResult? {
        if (customCommand !is PrepareBolusCommand) return null
        val eligible = !customCommand.cancelled.get() && SystemClock.elapsedRealtime() < customCommand.expiresAt &&
            !hasUnresolvedBolusDeliveryUncertainty() && !isBusy() && !canYieldBackgroundReadToTreatmentCommand()
        val ready = eligible && isRileyLinkTransportReady &&
            rileyLinkMedtronicService?.deviceCommunicationManager?.quickTreatmentProbe() == true
        return pumpEnactResultProvider.get().success(ready).enacted(false)
    }

    override fun isBolusProgressActive(id: Long): Boolean = bolusProgressRunning && bolusProgressOwnerId == id

    override fun deferBolusProgressCompletion(id: Long, completion: () -> Unit): Boolean {
        val future = progressCompletions.remove(id) ?: return false
        future.whenComplete { _, _ -> completion() }
        return true
    }

    private val busyTimestamps: MutableList<Long> = ArrayList()
    private var isBusy = false
    @Volatile private var priorityHistoryConfirmationPending = false
    @Volatile private var startupHistorySyncPending = false
    @Volatile private var manualQuickRefreshRequested = false
    @Volatile private var manualQuickRefreshInProgress = false
    @Volatile var manualRefreshRequestId: Long = 0L
        private set
    @Volatile var manualRefreshResult: MedtronicRefreshResult? = null
        private set
    val manualRefreshPending: Boolean get() = manualQuickRefreshRequested || manualQuickRefreshInProgress
    @Volatile var nextHistoryReadAt: Long? = null
        private set
    private val manualRefreshLock = Any()
    @Volatile private var lastHistoryRecoveryRequestedFailureStreak = 0
    @Volatile private var activePumpIdentityCheckedForSerial: String? = null
    @Volatile private var activeBolusProgressId: Long? = null
    private val backgroundRefreshFailureStreaks = mutableMapOf<PumpDataRefreshType, Int>()

    override fun onStart() {
        aapsLogger.debug(LTag.PUMP, deviceID() + " started. (V2.0007)")
        serviceConnection = object : ServiceConnection {
            override fun onServiceDisconnected(name: ComponentName) {
                aapsLogger.debug(LTag.PUMP, "RileyLinkMedtronicService is disconnected")
                //rileyLinkMedtronicService = null
            }

            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                aapsLogger.debug(LTag.PUMP, "RileyLinkMedtronicService is connected")
                val mLocalBinder = service as RileyLinkMedtronicService.LocalBinder
                rileyLinkMedtronicService = mLocalBinder.serviceInstance
                isServiceSet = true
                rileyLinkMedtronicService?.verifyConfiguration()
                Thread {
                    for (i in 0..19) {
                        // The service is already bound and its configuration has been verified.
                        // Try the normal startup immediately; keep the legacy delay only between
                        // retries so a transient initialization race still has the same recovery.
                        if (i > 0) SystemClock.sleep(5000)
                        aapsLogger.debug(LTag.PUMP, "Starting Medtronic-RileyLink service")
                        if (rileyLinkMedtronicService?.setNotInPreInit() == true) {
                            break
                        }
                    }
                }.start()
            }
        }
        // Pass only to setup wizard
        disposable.add(
            rxBus
                .toObservable(EventRileyLinkDeviceStatusChange::class.java)
                .observeOn(aapsSchedulers.io)
                .subscribe({ event: EventRileyLinkDeviceStatusChange -> rxBus.send(EventSWRLStatus(event.getStatus(context))) }, fabricPrivacy::logException)
        )
        super.onStart()
    }

    override fun updatePreferenceSummary(pref: Preference) {
        super.updatePreferenceSummary(pref)
        if (pref.key == RileyLinkStringPreferenceKey.MacAddress.key) {
            val value = preferences.getIfExists(RileyLinkStringPreferenceKey.MacAddress)
            pref.summary = value ?: rh.gs(app.aaps.core.ui.R.string.not_set_short)
        }
    }

    override fun initPumpStatusData() {
        medtronicPumpStatus.lastConnection = preferences.get(RileyLinkLongKey.LastGoodDeviceCommunicationTime)
        medtronicPumpStatus.lastDataTime = medtronicPumpStatus.lastConnection
        medtronicPumpStatus.previousConnection = medtronicPumpStatus.lastConnection

        aapsLogger.debug(LTag.PUMP, "initPumpStatusData: $medtronicPumpStatus")

        // this is only thing that can change, by being configured
        pumpDescription.maxTempAbsolute = medtronicPumpStatus.maxBasal ?: MedtronicIntPreferenceKey.MaxBasal.defaultValue.toDouble()

        // set first Medtronic Pump Start
        if (preferences.getIfExists(MedtronicLongNonKey.FirstPumpUse) == null)
            preferences.put(MedtronicLongNonKey.FirstPumpUse, System.currentTimeMillis())
        migrateSettings()

        pumpSyncStorage.initStorage()

        this.displayConnectionMessages = false
    }

    override fun triggerPumpConfigurationChangedEvent() {
        rxBus.send(EventMedtronicPumpConfigurationChanged())
    }

    private fun migrateSettings() {
        if (preferences.get(MedtronicStringPreferenceKey.PumpFrequency) == "US (916 MHz)")
            preferences.put(MedtronicStringPreferenceKey.PumpFrequency, pumpFreqValues[0].toString())
        val encoding = preferences.get(RileyLinkStringPreferenceKey.Encoding)
        if (encoding == "RileyLink 4b6b Encoding")
            preferences.put(RileyLinkStringPreferenceKey.Encoding, encodingValues[1].toString())
        if (encoding == "Local 4b6b Encoding")
            preferences.put(RileyLinkStringPreferenceKey.Encoding, encodingValues[0].toString())
    }

    override fun onStartScheduledPumpActions() {
        // Keep only pending treatment confirmation awake across screen-off sleep. Ordinary
        // background reads retain deadline-driven power saving.
        startDeadlineDrivenRefreshOfPumpCommands(keepAwakeWhileWaiting = ::hasPendingHistoryConfirmation)
    }

    override val serviceClass: Class<*> = RileyLinkMedtronicService::class.java
    override val pumpStatusData: PumpStatus get() = medtronicPumpStatus
    override fun deviceID(): String = "Medtronic"
    override val isFakingTempsByExtendedBoluses: Boolean = false
    override fun canHandleDST(): Boolean = false
    private var isServiceSet: Boolean = false
    override val rileyLinkService: RileyLinkMedtronicService? get() = rileyLinkMedtronicService

    override val pumpInfo: RileyLinkPumpInfo
        get() = RileyLinkPumpInfo(
            rileyLinkServiceData.rileyLinkTargetFrequency.friendlyName?.let { rh.gs(it) } ?: "UNKNOWN",
            if (!medtronicUtil.isModelSet) "???" else "Medtronic " + medtronicPumpStatus.medtronicDeviceType.pumpModel,
            medtronicPumpStatus.serialNumber
        )

    override val lastConnectionTimeMillis: Long get() = medtronicPumpStatus.lastConnection

    override fun setLastCommunicationToNow() {
        medtronicPumpStatus.setLastCommunicationToNow()
    }

    override fun isInitialized(): Boolean {
        if (displayConnectionMessages) aapsLogger.debug(LTag.PUMP, "MedtronicPumpPlugin::isInitialized")
        return isServiceSet && isDriverInitialized
    }

    override fun setBusy(busy: Boolean) {
        isBusy = busy
    }

    override fun isBusy(): Boolean {
        if (displayConnectionMessages) aapsLogger.debug(LTag.PUMP, "MedtronicPumpPlugin::isBusy")
        if (isServiceSet) {
            if (isBusy || bolusProgressRunning) return true
            // Restore the physical delivery window after process death, including ACKed doses.
            if (pendingBolusConfirmation()?.deliveryWindowActiveAt(System.currentTimeMillis()) == true) return true
            if (this.busyTimestamps.isNotEmpty()) {
                clearBusyQueue()
                return this.busyTimestamps.isNotEmpty()
            }
        }
        return false
    }

    override fun queueBusyStatus(): String {
        val pending = pendingBolusConfirmation()
        return rh.gs(queueBusyStatusRes(
            pending = pending,
            bolusProgressRunning = bolusProgressRunning,
            now = System.currentTimeMillis()
        ))
    }

    @Synchronized
    private fun clearBusyQueue() {
        if (busyTimestamps.isEmpty()) {
            return
        }
        val deleteFromQueue: MutableSet<Long> = HashSet()
        for (busyTimestamp in busyTimestamps) {
            if (System.currentTimeMillis() > busyTimestamp) {
                deleteFromQueue.add(busyTimestamp)
            }
        }
        if (deleteFromQueue.size == busyTimestamps.size) {
            busyTimestamps.clear()
            setEnableCustomAction(MedtronicCustomActionType.ClearBolusBlock, false)
        }
        if (deleteFromQueue.isNotEmpty()) {
            busyTimestamps.removeAll(deleteFromQueue)
        }
    }

    override fun isConnected(): Boolean {
        if (displayConnectionMessages) aapsLogger.debug(LTag.PUMP, "MedtronicPumpPlugin::isConnected")
        return isServiceSet && rileyLinkMedtronicService?.isInitialized == true
    }

    override fun isConnecting(): Boolean {
        if (displayConnectionMessages) aapsLogger.debug(LTag.PUMP, "MedtronicPumpPlugin::isConnecting")
        return !isServiceSet || rileyLinkMedtronicService?.isInitialized != true
    }

    override fun prioritizesTreatmentCommandsOverBackgroundReads(): Boolean = true

    override fun getPumpStatus(reason: String) {
        readPumpStatus(reason)
    }

    override fun readPumpStatus(reason: String): PumpEnactResult? {
        val manual = synchronized(manualRefreshLock) {
            manualQuickRefreshRequested.also {
                if (it) {
                    manualQuickRefreshRequested = false
                    manualQuickRefreshInProgress = true
                    manualRefreshResult = MedtronicRefreshResult()
                }
            }
        }
        var needRefresh = true
        var completedManualResult = MedtronicRefreshResult()
        try {
            if (firstRun) {
                needRefresh = initializePump(manual)
                if (manual && !isDriverInitialized) manualRefreshResult = MedtronicRefreshResult()
            } else if (manual) {
                manualRefreshResult = refreshCriticalPumpStatus()
            } else {
                refreshAnyStatusThatNeedsToBeRefreshed()
            }
            if (manual) completedManualResult = manualRefreshResult ?: MedtronicRefreshResult()
        } catch (exception: Exception) {
            if (!manual) throw exception
            manualRefreshResult = MedtronicRefreshResult()
            aapsLogger.error(LTag.PUMPCOMM, "Manual Medtronic refresh failed", exception)
        } finally {
            if (manual) {
                if (!completedManualResult.history) {
                    val retryAt = System.currentTimeMillis() + STARTUP_HISTORY_RETRY_MS
                    val scheduledAt = nextHistoryReadAt?.takeIf { it > 0L } ?: retryAt
                    scheduleMedtronicRefreshAt(PumpDataRefreshType.PumpHistory, minOf(scheduledAt, retryAt))
                }
                manualQuickRefreshInProgress = false
                setRefreshButtonEnabled(true)
                rxBus.send(EventMedtronicPumpHistoryChanged())
            }
            if (needRefresh) rxBus.send(EventMedtronicPumpValuesChanged())
        }
        return if (manual) completedManualResult.let {
            pumpEnactResultProvider.get().success(it.success).enacted(false).comment(it.messageResource)
        } else null
    }

    fun resetStatusState(): Boolean = synchronized(manualRefreshLock) {
        if (manualQuickRefreshRequested || manualQuickRefreshInProgress) return@synchronized false
        manualRefreshRequestId++
        manualRefreshResult = null
        manualQuickRefreshRequested = true
        return@synchronized true
    }//

    /** A queue rejection/cancellation must not leave a manual refresh armed for a later read. */
    fun cancelPendingManualRefresh(requestId: Long) = synchronized(manualRefreshLock) {
        if (requestId != manualRefreshRequestId || !manualQuickRefreshRequested || manualQuickRefreshInProgress) return@synchronized
        manualQuickRefreshRequested = false
        manualRefreshResult = MedtronicRefreshResult()
        rxBus.send(EventMedtronicPumpValuesChanged())
    }

    private fun refreshCriticalPumpStatus(): MedtronicRefreshResult {
        setRefreshButtonEnabled(false)
        if (isPumpNotReachable) {
            aapsLogger.error(LTag.PUMP, "Manual Medtronic status refresh: pump unreachable")
            medtronicUtil.sendNotification(MedtronicNotificationType.PumpUnreachable, rh)
            return MedtronicRefreshResult()
        }
        medtronicUtil.dismissNotification(MedtronicNotificationType.PumpUnreachable, rxBus)

        // Match the official full refresh safety order: establish treatment history before
        // secondary live status. This is a read-only command; treatment writes can still
        // preempt between complete history pages.
        val clockSucceeded = checkTimeAndOptionallySetTime(manageRefreshButton = false)
        val historyReady = readPumpHistory()
        if (!historyReady) {
            aapsLogger.warn(LTag.PUMPCOMM, "Manual Medtronic refresh: pump history synchronization failed; scheduled retry remains active")
        }
        val reservoirTask = rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(MedtronicCommandType.GetRemainingInsulin)
        if (reservoirTask?.hasData() == true) scheduleNextRefresh(PumpDataRefreshType.RemainingInsulin)
        else scheduleBackgroundRefreshRetry(PumpDataRefreshType.RemainingInsulin)
        val batteryTask = rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(MedtronicCommandType.GetBatteryStatus)
        // The requested normal pump-battery cadence remains exactly 55 minutes.
        scheduleNextRefresh(PumpDataRefreshType.BatteryStatus)
        return finishManualStatusRead(clockSucceeded, reservoirTask?.hasData() == true, batteryTask?.hasData() == true)
    }

    private fun finishManualStatusRead(clock: Boolean, reservoir: Boolean, battery: Boolean): MedtronicRefreshResult {
        // History has its own success flag: an unresolved dose guard is a separate concern.
        if (medtronicHistoryData.lastHistoryReadSucceeded == false && MedtronicRefreshResult.shouldRetryHistory(
                medtronicHistoryData.lastHistoryReadFailure, reservoir || battery, canYieldBackgroundReadToTreatmentCommand()
            )) {
            aapsLogger.info(LTag.PUMPCOMM, "Manual Medtronic refresh: retrying history once after verified status communication")
            readPumpHistory()
        }
        val historySucceeded = medtronicHistoryData.lastHistoryReadSucceeded == true
        val result = MedtronicRefreshResult(clock, historySucceeded, reservoir, battery)
        aapsLogger.info(LTag.PUMPCOMM, "Manual Medtronic refresh completed: $result")
        return result
    }

    private val isPumpNotReachable: Boolean
        get() {
            if (!isRileyLinkTransportReady) {
                aapsLogger.debug(LTag.PUMP, "RileyLink unreachable.")
                return true
            }
            val communicationManager = rileyLinkMedtronicService?.deviceCommunicationManager ?: return true
            if (communicationManager.hasRecentVerifiedCommunication()) {
                aapsLogger.info(LTag.PUMPCOMM, "MedtronicBolusTiming stage=reachability outcome=reused_recent_verified_connection")
                return false
            }
            return !communicationManager.isDeviceReachable()
        }

    /**
     * Treatment writes must never rely on Bluetooth transport state or a cached RF success.
     * Medtronic pumps can go back to sleep while RileyLink remains connected, and the
     * communication manager disables per-command wake-ups after initialization.  Therefore
     * every treatment operation restores the original driver's real pump wake/model probe
     * before any treatment state is read or written.
     */
    private fun isTreatmentPumpNotReachable(
        remainingWakeMillis: (() -> Long)? = null,
        abortRequested: () -> Boolean = { false }
    ): Boolean {
        ensurePumpSyncNamespaceMatchesConfiguredPump()
        if (!isRileyLinkTransportReady) {
            aapsLogger.warn(LTag.PUMPCOMM, "MedtronicTreatmentPreflight outcome=transport_unavailable")
            return true
        }
        val communicationManager = rileyLinkMedtronicService?.deviceCommunicationManager
        if (communicationManager == null) {
            aapsLogger.warn(LTag.PUMPCOMM, "MedtronicTreatmentPreflight outcome=communication_manager_unavailable")
            return true
        }
        val reachable = communicationManager.isDeviceReachable(abortRequested, remainingWakeMillis)
        aapsLogger.info(LTag.PUMPCOMM, "MedtronicTreatmentPreflight outcome=${if (reachable) "pump_awake_and_verified" else "pump_unreachable_or_aborted"}")
        return !reachable
    }

    private val isRileyLinkTransportReady: Boolean
        get() = rileyLinkServiceData.rileyLinkServiceState in setOf(
            RileyLinkServiceState.PumpConnectorReady,
            RileyLinkServiceState.RileyLinkReady,
            RileyLinkServiceState.TuneUpDevice
        ) && rileyLinkMedtronicService?.deviceCommunicationManager != null

    /** Apply the existing bolus wake budget to TBR probes, including read-only recovery. */
    private fun isTbrPumpNotReachable(): Boolean {
        updatePumpActionStatus(R.string.medtronic_tbr_connecting)
        val deadline = SystemClock.elapsedRealtime() + 15_000L
        return isTreatmentPumpNotReachable(remainingWakeMillis = {
            deadline - SystemClock.elapsedRealtime()
        })
    }


    private fun refreshAnyStatusThatNeedsToBeRefreshed() {
        val statusRefresh = workWithStatusRefresh(
            PumpDataRefreshAction.GetData, null,
            null
        ) ?: return
        val now = System.currentTimeMillis()
        val dueRefreshTypes = backgroundRefreshTypesDue(statusRefresh, now)
        val clockChangePending = hasTimeDateOrTimeZoneChanged
        if (dueRefreshTypes.isEmpty() && !clockChangePending) return

        // Do not spend a separate RF exchange asking for PumpModel before every scheduled read.
        // The first real read is itself a validated reachability check. If it fails, stop the
        // batch so a single outage cannot fan out into several additional radio timeouts.
        if (!isRileyLinkTransportReady) {
            aapsLogger.error(LTag.PUMP, "Medtronic background refresh: RileyLink transport unavailable.")
            medtronicUtil.sendNotification(MedtronicNotificationType.PumpUnreachable, rh)
            deferBackgroundRefreshBatch(dueRefreshTypes)
            if (clockChangePending) {
                hasTimeDateOrTimeZoneChanged = false
                scheduleBackgroundRefreshRetry(PumpDataRefreshType.PumpTime)
            }
            return
        }

        if (clockChangePending) {
            if (!checkTimeAndOptionallySetTime(performReachabilityCheck = false)) {
                aapsLogger.warn(LTag.PUMPCOMM, "Medtronic background refresh stopped after pump-time communication failed.")
                hasTimeDateOrTimeZoneChanged = false
                scheduleBackgroundRefreshRetry(PumpDataRefreshType.PumpTime)
                return
            }
            hasTimeDateOrTimeZoneChanged = false
            medtronicUtil.dismissNotification(MedtronicNotificationType.PumpUnreachable, rxBus)
        }

        for (key in dueRefreshTypes) {
            if (canYieldBackgroundReadToTreatmentCommand()) {
                aapsLogger.info(LTag.PUMPQUEUE, "Stopping Medtronic background refresh at a safe command boundary for a pending treatment command")
                break
            }
            if (clockChangePending && key == PumpDataRefreshType.PumpTime) continue

            val succeeded = when (key) {
                PumpDataRefreshType.PumpHistory -> readPumpHistory()
                PumpDataRefreshType.PumpTime -> checkTimeAndOptionallySetTime(performReachabilityCheck = false)
                PumpDataRefreshType.BatteryStatus,
                PumpDataRefreshType.RemainingInsulin -> {
                    val command = getPumpCommandForRefresh(key, medtronicUtil.medtronicPumpModel) ?: return
                    rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(command)?.hasData() == true
                }
                PumpDataRefreshType.Configuration -> {
                    val command = getPumpCommandForRefresh(key, medtronicUtil.medtronicPumpModel) ?: return
                    rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(command)?.hasData() == true
                }
                else -> true
            }

            if (!succeeded) {
                val failedAndUnattempted = dueRefreshTypes.dropWhile { it != key }
                // readPumpHistory() has already applied its existing 5/30-minute history policy.
                if (key == PumpDataRefreshType.PumpHistory) {
                    aapsLogger.warn(LTag.PUMPCOMM, "Medtronic background refresh stopped after $key failed; history keeps its existing retry policy.")
                    deferBackgroundRefreshBatch(failedAndUnattempted.drop(1), BACKGROUND_FAILURE_RETRY_MS)
                } else {
                    val failureStreak = recordBackgroundRefreshFailure(key)
                    val retryDelayMs = backgroundFailureRetryDelayMs(failureStreak)
                    aapsLogger.warn(
                        LTag.PUMPCOMM,
                        "Medtronic background refresh stopped after $key failed; failureStreak=$failureStreak retryDelayMs=$retryDelayMs"
                    )
                    deferBackgroundRefreshBatch(failedAndUnattempted, retryDelayMs)
                }
                break
            }
            resetBackgroundRefreshFailureStreaks()
            medtronicUtil.dismissNotification(MedtronicNotificationType.PumpUnreachable, rxBus)
            if (key != PumpDataRefreshType.PumpHistory) {
                requestHistoryRecoveryAfterVerifiedCommunication("background_${key.name.lowercase(Locale.ENGLISH)}")
            }
            if (key == PumpDataRefreshType.BatteryStatus || key == PumpDataRefreshType.RemainingInsulin) {
                scheduleNextRefresh(key)
            } else if (key == PumpDataRefreshType.Configuration) {
                workWithStatusRefresh(PumpDataRefreshAction.Delete, key, null)
            }
        }
    }

    private fun deferBackgroundRefreshBatch(
        refreshTypes: Collection<PumpDataRefreshType>,
        retryDelayMs: Long = BACKGROUND_FAILURE_RETRY_MS
    ) {
        val retryAt = System.currentTimeMillis() + retryDelayMs
        refreshTypes.forEach { refreshType ->
            scheduleMedtronicRefreshAt(refreshType, retryAt)
        }
    }

    @Synchronized
    private fun recordBackgroundRefreshFailure(refreshType: PumpDataRefreshType): Int {
        val failureStreak = (backgroundRefreshFailureStreaks[refreshType] ?: 0) + 1
        backgroundRefreshFailureStreaks[refreshType] = failureStreak
        return failureStreak
    }

    @Synchronized
    private fun resetBackgroundRefreshFailureStreaks() {
        backgroundRefreshFailureStreaks.clear()
    }

    // UI reads only this volatile snapshot; it must never acquire the treatment monitor.
    private fun scheduleMedtronicRefreshAt(refreshType: PumpDataRefreshType, whenToRefresh: Long) {
        scheduleNextRefreshWithSpecifiedTime(refreshType, whenToRefresh)
        if (refreshType == PumpDataRefreshType.PumpHistory) nextHistoryReadAt = whenToRefresh
    }

    private fun scheduleBackgroundRefreshRetry(refreshType: PumpDataRefreshType) {
        scheduleMedtronicRefreshAt(
            refreshType,
            System.currentTimeMillis() + BACKGROUND_FAILURE_RETRY_MS
        )
    }

    private fun reconcileOverlappingLocalTbrs(now: Long) {
        runCatching {
            val corrections = overlappingTbrDurationCorrections(
                persistenceLayer.getTemporaryBasalsStartingFromTimeToTime(
                    now - MEDTRONIC_TBR_RECONCILIATION_LOOKBACK_MS,
                    now,
                    true
                ),
                medtronicPumpStatus.pumpType,
                medtronicPumpStatus.serialNumber
            )
            var repaired = 0
            for ((tbr, correctedDuration) in corrections) {
                val updated = when {
                    tbr.ids.temporaryId != null -> pumpSync.syncTemporaryBasalWithTempId(
                        tbr.timestamp,
                        tbr.rate,
                        correctedDuration,
                        tbr.isAbsolute,
                        tbr.ids.temporaryId!!,
                        null,
                        tbr.ids.pumpId,
                        medtronicPumpStatus.pumpType,
                        medtronicPumpStatus.serialNumber
                    )

                    tbr.ids.pumpId != null      -> pumpSync.syncTemporaryBasalWithPumpId(
                        tbr.timestamp,
                        tbr.rate,
                        correctedDuration,
                        tbr.isAbsolute,
                        null,
                        tbr.ids.pumpId!!,
                        medtronicPumpStatus.pumpType,
                        medtronicPumpStatus.serialNumber
                    )

                    else                        -> false
                }
                if (updated) repaired++
                else aapsLogger.error(
                    LTag.PUMP,
                    "MedtronicTbrReconcile failed id=${tbr.id} temporaryId=${tbr.ids.temporaryId} pumpId=${tbr.ids.pumpId} duration=$correctedDuration"
                )
            }
            if (corrections.isNotEmpty()) {
                aapsLogger.info(LTag.PUMP, "MedtronicTbrReconcile corrections=${corrections.size} repaired=$repaired")
            }
        }.onFailure {
            aapsLogger.error(LTag.PUMP, "MedtronicTbrReconcile failed", it)
        }
    }

    private fun closeVerifiedLocalTemporaryBasal(timestamp: Long, reason: String) {
        val endId = generateTempId(timestamp)
        val updated = pumpSync.syncStopTemporaryBasalWithPumpId(
            timestamp,
            endId,
            medtronicPumpStatus.pumpType,
            medtronicPumpStatus.serialNumber
        )
        aapsLogger.info(
            LTag.PUMP,
            "MedtronicTbrLocalClose reason=$reason timestamp=$timestamp endId=$endId updated=$updated"
        )
    }

    fun canYieldBackgroundReadToTreatmentCommand(): Boolean =
        isDriverInitialized && PRIORITY_TREATMENT_COMMANDS.any(commandQueue::isInQueue)


    private fun setRefreshButtonEnabled(enabled: Boolean) {
        rxBus.send(EventRefreshButtonState(enabled))
    }

    private fun initializePump(manualRefresh: Boolean = false): Boolean {
        if (!isServiceSet) return false
        aapsLogger.info(LTag.PUMP, "initializePump - start")
        rileyLinkMedtronicService?.deviceCommunicationManager?.setDoWakeUpBeforeCommand(false)
        setRefreshButtonEnabled(false)
        if (isRefresh) {
            if (isPumpNotReachable) {
                aapsLogger.error("initializePump::Pump unreachable.")
                medtronicUtil.sendNotification(MedtronicNotificationType.PumpUnreachable, rh)
                setRefreshButtonEnabled(true)
                return true
            }
            medtronicUtil.dismissNotification(MedtronicNotificationType.PumpUnreachable, rxBus)
        }

        // model (once)
        if (!medtronicUtil.isModelSet) {
            rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(MedtronicCommandType.PumpModel)
        } else {
            if (medtronicPumpStatus.medtronicDeviceType !== medtronicUtil.medtronicPumpModel) {
                aapsLogger.warn(LTag.PUMP, "Configured pump is not the same as one detected.")
                medtronicUtil.sendNotification(MedtronicNotificationType.PumpTypeNotSame, rh)
            }
        }
        pumpState = PumpDriverState.Connected

        // time (1h)
        val clockSucceeded = checkTimeAndOptionallySetTime()

        // Establish the pump-history/IOB baseline before slower secondary status reads.  The
        // official Medtronic startup does this immediately after the clock check; reservoir,
        // battery, settings or profile timeouts must not postpone treatment-history recovery.
        val now = System.currentTimeMillis()
        val historyReady = readPumpHistory()
        if (!historyReady) {
            startupHistorySyncPending = true
            scheduleMedtronicRefreshAt(PumpDataRefreshType.PumpHistory, now + STARTUP_HISTORY_RETRY_MS)
            aapsLogger.warn(LTag.PUMPCOMM, "MedtronicHistory startup synchronization failed; retry scheduled")
        }
        reconcileOverlappingLocalTbrs(now)

        // remaining insulin (>50 = 4h; 50-20 = 1h; 15m)
        val reservoirTask = rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(MedtronicCommandType.GetRemainingInsulin)
        if (reservoirTask?.hasData() == true) scheduleNextRefresh(PumpDataRefreshType.RemainingInsulin, 10)
        else scheduleBackgroundRefreshRetry(PumpDataRefreshType.RemainingInsulin)

        // remaining power (1h)
        val batteryTask = rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(MedtronicCommandType.GetBatteryStatus)
        // Preserve the user-approved 55-minute pump-battery read interval.
        scheduleNextRefresh(PumpDataRefreshType.BatteryStatus)

        if (manualRefresh) {
            manualRefreshResult = finishManualStatusRead(clockSucceeded, reservoirTask?.hasData() == true, batteryTask?.hasData() == true)
        }

        // configuration (once and then if history shows config changes)
        rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(getSettings(medtronicUtil.medtronicPumpModel))

        // read profile (once, later its controlled by isThisProfileSet method)
        basalProfiles
        val errorCount = rileyLinkMedtronicService?.medtronicUIComm?.invalidResponsesCount ?: 0
        if (errorCount >= 5) {
            setRefreshButtonEnabled(true)
            if (shouldStartAutomaticTuneUp(rileyLinkServiceData.targetDevice.tuneUpEnabled, rileyLinkServiceData.isOrange)) {
                aapsLogger.error("Number of error counts was 5 or more. Starting tuning.")
                serviceTaskExecutor.startTask(wakeAndTuneTaskProvider.get())
            } else {
                aapsLogger.warn(LTag.PUMPCOMM, "Pump initialization failed; automatic tuning is skipped for OrangeLink.")
            }
            return true
        }
        setRefreshButtonEnabled(true)
        if (!isRefresh) {
            pumpState = PumpDriverState.Initialized
        }
        isDriverInitialized = true
        // this.pumpState = PumpDriverState.Initialized;
        firstRun = false
        // Overview and Actions derive treatment-button state from Pump.isInitialized().
        // Medtronic's own value-change event is not observed by those generic screens, so
        // notify them after every successful transition to the initialized driver state.
        rxBus.send(EventInitializationChanged())
        return true
    }

    private val basalProfiles: Unit
        get() {
            val medtronicUITask = rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(MedtronicCommandType.GetBasalProfileSTD)
            if (medtronicUITask?.responseType === MedtronicUIResponseType.Error) {
                rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(MedtronicCommandType.GetBasalProfileSTD)
            }
        }

    @Synchronized
    override fun isThisProfileSet(profile: Profile): Boolean {
        aapsLogger.debug(LTag.PUMP, "isThisProfileSet: basalInitialized=" + medtronicPumpStatus.basalProfileStatus)
        if (!isDriverInitialized) return true
        if (medtronicPumpStatus.basalProfileStatus === BasalProfileStatus.NotInitialized) {
            // Refresh once, but never report "already set" when the current pump profile could
            // not be read. That false success can activate a profile locally without evidence
            // that the 712 is running it.
            basalProfiles
        }
        return medtronicPumpStatus.basalProfileStatus === BasalProfileStatus.ProfileOK && isProfileSame(profile)
    }

    private fun isProfileSame(profile: Profile): Boolean {
        val basalsByHalfHour = medtronicPumpStatus.basalsByHalfHour
        aapsLogger.debug(
            LTag.PUMP, "Current Basals (30m): "
                + (basalsByHalfHour?.let { getProfilesByHourToString(it) } ?: "null"))

        if (basalsByHalfHour == null) return false
        val stringBuilder = StringBuilder("Requested Basals (30m): ")
        stringBuilder.append(ProfileUtil.getBasalProfilesDisplayableAsStringOfArray(profile, this.pumpType))

        val requestedBasals = DoubleArray(48) { interval ->
            val rate = profile.getBasalTimeFromMidnight(interval * 30 * 60)
            pumpDescription.pumpType.determineCorrectBasalSize(rate)
        }
        val invalid = requestedBasals.indices.any { !isSame(basalsByHalfHour[it], requestedBasals[it]) }
        aapsLogger.debug(LTag.PUMP, stringBuilder.toString())
        if (!invalid) {
            aapsLogger.debug(LTag.PUMP, "Basal profile is same as AAPS one.")
        } else {
            aapsLogger.debug(LTag.PUMP, "Basal profile on Pump is different than the AAPS one.")
        }
        return !invalid
    }

    fun lastDataTime(): Long {
        return if (medtronicPumpStatus.lastConnection > 0) {
            medtronicPumpStatus.lastConnection
        } else System.currentTimeMillis()
    }

    override val baseBasalRate: Double
        get() = medtronicPumpStatus.basalProfileForHour

    override val reservoirLevel: Double
        get() = medtronicPumpStatus.reservoirRemainingUnits

    override val batteryLevel: Int?
        get() = medtronicPumpStatus.batteryRemaining

    override fun triggerUIChange() {
        rxBus.send(EventMedtronicPumpValuesChanged())
    }

    override fun generateTempId(objectA: Any): Long {
        val timestamp: Long = objectA as Long
        return DateTimeUtil.toATechDate(timestamp)
    }

    private val bolusSendGate = MedtronicBolusSendGate()

    private fun checkTimeAndOptionallySetTime(
        manageRefreshButton: Boolean = true,
        performReachabilityCheck: Boolean = true
    ): Boolean {
        aapsLogger.info(LTag.PUMP, "MedtronicPumpPlugin::checkTimeAndOptionallySetTime - Start")
        if (manageRefreshButton) setRefreshButtonEnabled(false)
        if (performReachabilityCheck && isPumpNotReachable) {
            aapsLogger.debug(LTag.PUMP, "MedtronicPumpPlugin::checkTimeAndOptionallySetTime - Pump Unreachable.")
            if (manageRefreshButton) setRefreshButtonEnabled(true)
            return false
        }
        medtronicUtil.dismissNotification(MedtronicNotificationType.PumpUnreachable, rxBus)
        var clock = rileyLinkMedtronicService?.medtronicUIComm
            ?.executeCommand(MedtronicCommandType.GetRealTimeClock)?.result as? ClockDTO
        if (clock == null) { // retry
            clock = rileyLinkMedtronicService?.medtronicUIComm
                ?.executeCommand(MedtronicCommandType.GetRealTimeClock)?.result as? ClockDTO
        }
        if (clock == null) {
            if (manageRefreshButton) setRefreshButtonEnabled(true)
            return false
        }
        val timeDiff = abs(clock.timeDifference)
        if (timeDiff <= 24 * 60 * 60) {
            medtronicUtil.dismissNotification(MedtronicNotificationType.TimeChangeOver24h, rxBus)
        }
        if (timeDiff > 20) {
            if (clock.localDeviceTime.year <= 2015 || timeDiff <= 24 * 60 * 60) {
                aapsLogger.info(LTag.PUMP, String.format(Locale.ENGLISH, "MedtronicPumpPlugin::checkTimeAndOptionallySetTime - Time difference is %d s. Set time on pump.", timeDiff))
                rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(MedtronicCommandType.SetRealTimeClock)
                // A final ACK can be lost even when the pump accepted the write, so verify the
                // actual clock instead of trusting either the ACK or the pre-write cached DTO.
                val verifiedClock = rileyLinkMedtronicService?.medtronicUIComm
                    ?.executeCommand(MedtronicCommandType.GetRealTimeClock)?.result as? ClockDTO
                if (verifiedClock == null || !isPumpClockDifferenceAcceptable(verifiedClock.timeDifference)) {
                    aapsLogger.error(LTag.PUMPCOMM, "Medtronic pump clock write could not be verified by read-back")
                    scheduleBackgroundRefreshRetry(PumpDataRefreshType.PumpTime)
                    if (manageRefreshButton) setRefreshButtonEnabled(true)
                    return false
                }
                uiInteraction.addNotificationValidFor(Notification.INSIGHT_DATE_TIME_UPDATED, rh.gs(R.string.pump_time_updated), Notification.INFO, 60)
            } else {
                if (clock.localDeviceTime.year > 2015) {
                    aapsLogger.error(String.format(Locale.ENGLISH, "MedtronicPumpPlugin::checkTimeAndOptionallySetTime - Time difference over 24h requested [diff=%d s]. Doing nothing.", timeDiff))
                    medtronicUtil.sendNotification(MedtronicNotificationType.TimeChangeOver24h, rh)
                }
            }
        } else {
            aapsLogger.info(LTag.PUMP, String.format(Locale.ENGLISH, "MedtronicPumpPlugin::checkTimeAndOptionallySetTime - Time difference is %d s. Do nothing.", timeDiff))
        }
        scheduleNextRefresh(PumpDataRefreshType.PumpTime, 0)
        if (manageRefreshButton) setRefreshButtonEnabled(true)
        return true
    }

    @Synchronized
    override fun deliverBolus(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        aapsLogger.info(LTag.PUMP, "MedtronicPumpPlugin::deliverBolus - preparing")
        val operationStartedAt = SystemClock.elapsedRealtime()
        activeBolusProgressId = detailedBolusInfo.id
        bolusSendGate.prepare()
        setPreSendBolusCancellationAvailable(true)
        try {
            sendBolusProgress(detailedBolusInfo, R.string.medtronic_bolus_progress_checking_pump, 2)
            setRefreshButtonEnabled(false)
            if (hasUnresolvedBolusDeliveryUncertainty()) {
                notifyUnresolvedBolusDelivery()
                return quietBolusFailure(R.string.medtronic_cmd_bolus_blocked_pending_confirmation)
            }
            if (!medtronicPumpStatus.reservoirStatusInitialized) {
                return pumpEnactResultProvider.get()
                    .success(false)
                    .enacted(false)
                    .comment(R.string.medtronic_cmd_bolus_could_not_verify_reservoir)
            }
            if (detailedBolusInfo.insulin > medtronicPumpStatus.reservoirRemainingUnits) {
                return pumpEnactResultProvider.get() //
                    .success(false) //
                    .enacted(false) //
                    .comment(
                        rh.gs(
                            R.string.medtronic_cmd_bolus_could_not_be_delivered_no_insulin,
                            medtronicPumpStatus.reservoirRemainingUnits,
                            detailedBolusInfo.insulin
                        )
                    )
            }

            if (bolusSendGate.isCancelled()) return cancelledBolusBeforeSend(detailedBolusInfo)
            if (isBolusRequestExpired(detailedBolusInfo)) return rejectExpiredBolus()
            val wakeDeadline = SystemClock.elapsedRealtime() + 15_000L
            val pumpNotReachable = isTreatmentPumpNotReachable(remainingWakeMillis = {
                minOf(wakeDeadline - SystemClock.elapsedRealtime(),
                    bolusRequestExpiresAt(detailedBolusInfo.deliverAtTheLatest, detailedBolusInfo.timestamp) - System.currentTimeMillis())
            }) {
                shouldAbortTreatmentWakeProbe(
                    requestExpired = isBolusRequestExpired(detailedBolusInfo),
                    cancellationRequested = bolusSendGate.isCancelled()
                )
            }
            if (isBolusRequestExpired(detailedBolusInfo)) return rejectExpiredBolus()
            if (bolusSendGate.isCancelled()) return cancelledBolusBeforeSend(detailedBolusInfo)
            if (pumpNotReachable) {
                aapsLogger.debug(LTag.PUMP, "MedtronicPumpPlugin::deliverBolus - Pump unreachable after treatment preflight.")
                return quietBolusFailure(R.string.medtronic_bolus_connection_not_sent)
            }
            aapsLogger.info(LTag.PUMPCOMM, "MedtronicBolusTiming stage=treatment_preflight elapsedMs=${SystemClock.elapsedRealtime() - operationStartedAt} outcome=pump_awake_and_verified")
            medtronicUtil.dismissNotification(MedtronicNotificationType.PumpUnreachable, rxBus)
            if (bolusSendGate.isCancelled()) return cancelledBolusBeforeSend(detailedBolusInfo)

            val delayMs = preferences.get(MedtronicIntPreferenceKey.BolusDelay) * 1000L
            if (delayMs > 0) sendBolusProgress(detailedBolusInfo, R.string.medtronic_bolus_progress_configured_delay, 5)
            if (!waitForBolusDelayOrCancellation(delayMs)) return cancelledBolusBeforeSend(detailedBolusInfo)
            if (isBolusRequestExpired(detailedBolusInfo)) return rejectExpiredBolus()

            val callbacks = MedtronicBolusCommandCallbacks(
                isCancelled = { bolusSendGate.isCancelled() || isBolusRequestExpired(detailedBolusInfo) },
                beginPayloadSend = {
                    // The communication layer calls this only after the pump ACKs the
                    // dose-free attention packet and immediately before dose data is sent.
                    val canSend = !isBolusRequestExpired(detailedBolusInfo) && bolusSendGate.tryBeginSending()
                    val armed = canSend && armPendingBolusConfirmation(detailedBolusInfo)
                    if (armed) {
                        setPreSendBolusCancellationAvailable(false)
                        sendBolusProgress(detailedBolusInfo, R.string.medtronic_bolus_progress_sending_command, 10)
                    }
                    armed
                }
            )
            val responseTask = rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(
                MedtronicCommandType.SetBolus,
                arrayListOf(detailedBolusInfo.insulin, callbacks)
            )
            val outcome = responseTask?.result as? MedtronicBolusCommandOutcome
                ?: MedtronicBolusCommandOutcome.ATTENTION_FAILED
            return when (outcome) {
                MedtronicBolusCommandOutcome.CANCELLED_BEFORE_PAYLOAD ->
                    if (isBolusRequestExpired(detailedBolusInfo)) rejectExpiredBolus()
                    else cancelledBolusBeforeSend(detailedBolusInfo)

                MedtronicBolusCommandOutcome.ATTENTION_FAILED         -> {
                    sendBolusProgress(detailedBolusInfo, R.string.medtronic_bolus_progress_not_sent, 100)
                    quietBolusFailure(R.string.medtronic_bolus_progress_not_sent)
                }

                MedtronicBolusCommandOutcome.PAYLOAD_SENT_ACK_MISSING -> {
                    // Dose data may have reached the pump. Never resend automatically.
                    notifyUnresolvedBolusDelivery()
                    val estimatedEnd = markPumpBusyForEstimatedBolus(detailedBolusInfo)
                    startBolusProgress(detailedBolusInfo, estimatedEnd, deliveryUncertain = true, localBolusRecorded = false)
                    pumpEnactResultProvider.get().success(false).enacted(false)
                        .comment(R.string.medtronic_cmd_bolus_delivery_uncertain)
                }

                MedtronicBolusCommandOutcome.ACKNOWLEDGED             -> {
                    val now = System.currentTimeMillis()
                    detailedBolusInfo.timestamp = now
                    // Capture the payload-send timestamp from the durable guard before the normal
                    // ACK path clears it, otherwise visible progress would start late at ACK time.
                    val estimatedEnd = markPumpBusyForEstimatedBolus(detailedBolusInfo)
                    val localBolusRecorded = runCatching {
                        pumpSyncStorage.addBolusWithTempId(detailedBolusInfo, true, this)
                    }.getOrElse { exception ->
                        // The pump has acknowledged the dose. Never turn a local database failure
                        // into a result that invites a repeat bolus; retain the restrictive durable
                        // marker so later insulin-increasing writes remain blocked.
                        aapsLogger.error(LTag.PUMPCOMM, "Pump acknowledged Medtronic bolus but AAPS could not persist its local treatment record", exception)
                        notifyUnresolvedBolusDelivery()
                        false
                    }
                    if (!localBolusRecorded) {
                        aapsLogger.error(
                            LTag.PUMPCOMM,
                            "Pump acknowledged Medtronic bolus but AAPS did not create its local treatment record; keeping confirmation guard"
                        )
                        notifyUnresolvedBolusDelivery()
                    }
                    // A pump ACK plus a durable local treatment record is enough to complete the
                    // normal command path, matching the upstream contract. Pump history remains a
                    // later reconciliation source instead of blocking every acknowledged bolus.
                    // If either local persistence or guard removal fails, keep the fail-closed
                    // marker and request an immediate history confirmation.

                    // The exact amount will be reconciled with pump history.
                    medtronicPumpStatus.reservoirRemainingUnits -= detailedBolusInfo.insulin
                    preferences.inc(if (detailedBolusInfo.bolusType === BS.Type.SMB) MedtronicLongNonKey.SmbBoluses else MedtronicLongNonKey.StandardBoluses)

                    if (localBolusRecorded) markBolusAcknowledged()
                    startBolusProgress(detailedBolusInfo, estimatedEnd, deliveryUncertain = false, localBolusRecorded = localBolusRecorded)
                    pumpEnactResultProvider.get().success(true).enacted(true).bolusDelivered(detailedBolusInfo.insulin)
                }
            }
        } finally {
            setPreSendBolusCancellationAvailable(false)
            aapsLogger.info(LTag.PUMPCOMM, "MedtronicBolusTiming stage=operation_complete elapsedMs=${SystemClock.elapsedRealtime() - operationStartedAt}")
            finishAction("Bolus")
            bolusSendGate.reset()
            if (activeBolusProgressId == detailedBolusInfo.id) activeBolusProgressId = null
        }
    }

    private fun sendBolusProgress(detailedBolusInfo: DetailedBolusInfo, message: Int, percent: Int) {
        rxBus.send(EventOverviewBolusProgress(status = rh.gs(message), id = detailedBolusInfo.id, percent = percent))
    }

    private fun sendBolusProgress(detailedBolusInfo: DetailedBolusInfo, status: String, percent: Int) {
        rxBus.send(EventOverviewBolusProgress(status = status, id = detailedBolusInfo.id, percent = percent))
    }

    private fun markPumpBusyForEstimatedBolus(detailedBolusInfo: DetailedBolusInfo): Long {
        // The pump can start moving insulin as soon as it receives the dose payload, so visible
        // progress is anchored to that durable pre-send timestamp. Use the same conservative
        // 42 s/U window for visible progress, the durable guard, and pump-busy handling. Keeping
        // one timing source prevents the UI and guard from ending while the pump is still dosing.
        val pending = pendingBolusConfirmation()
        val matchingPending = pending?.takeIf { abs(it.requestedUnits - detailedBolusInfo.insulin) <= 0.0001 }
        val payloadStartedAt = matchingPending?.payloadSendStartedAtMs ?: System.currentTimeMillis()
        val progressEnd = estimatedBolusProgressEndAtMs(payloadStartedAt, detailedBolusInfo.insulin)
        val safetyEnd = if (matchingPending != null) {
            matchingPending.expectedDeliveryEndAtMs
        } else {
            estimatedBolusSafetyEndAtMs(payloadStartedAt, detailedBolusInfo.insulin)
        }
        busyTimestamps.add(safetyEnd)
        setEnableCustomAction(MedtronicCustomActionType.ClearBolusBlock, true)
        return progressEnd
    }

    private fun markBolusAcknowledged() {
        val pending = pendingBolusConfirmation() ?: return
        runCatching {
            preferences.put(MedtronicStringNonKey.PendingBolusConfirmation,
                pending.copy(state = MedtronicPendingBolusConfirmation.State.ACKNOWLEDGED_AWAITING_HISTORY).encode())
        }.onFailure { aapsLogger.error(LTag.PUMPCOMM, "Could not persist acknowledged bolus; retaining uncertainty guard", it) }
    }

    private fun startBolusProgress(
        request: DetailedBolusInfo, estimatedEnd: Long, deliveryUncertain: Boolean, localBolusRecorded: Boolean
    ) {
        val guardStartedAt = pendingBolusConfirmation()?.payloadSendStartedAtMs
        val pumpSerial = serialNumber()
        val progressWakeLock = (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AAPS:MedtronicBolusProgress")
        progressWakeLock?.acquire((estimatedEnd - System.currentTimeMillis()).coerceIn(1L, 25 * 42_000L) + 30_000L)
        val completion = CompletableFuture<Unit>()
        progressCompletions[request.id] = completion
        bolusProgressOwnerId = request.id
        bolusProgressRunning = true
        // No radio I/O on this thread. The pump remains busy through the same delivery window.
        Thread({
            try {
                waitForEstimatedBolusCompletion(request, estimatedEnd, deliveryUncertain)
                synchronized(this) {
                    if (activePlugin.activePump !== this || serialNumber() != pumpSerial || pendingBolusConfirmation()?.payloadSendStartedAtMs != guardStartedAt) {
                        aapsLogger.warn(LTag.PUMPCOMM, "Bolus progress belongs to an earlier pump/guard; leaving current state untouched")
                        return@Thread
                    }
                    if (deliveryUncertain || !localBolusRecorded || !clearPendingBolusConfirmation()) {
                        requestBolusHistoryConfirmation()
                    } else {
                        requestHistoryRecoveryAfterVerifiedCommunication("bolus_ack")
                    }
                }
            } catch (exception: Exception) {
                aapsLogger.error(LTag.PUMPCOMM, "Medtronic bolus progress interrupted; retaining durable confirmation", exception)
                if (activePlugin.activePump === this) requestBolusHistoryConfirmation()
            } finally {
                completion.complete(Unit)
                bolusProgressRunning = false
                if (progressWakeLock?.isHeld == true) progressWakeLock.release()
            }
        }, "medtronic-bolus-progress").start()
    }

    private fun waitForEstimatedBolusCompletion(detailedBolusInfo: DetailedBolusInfo, estimatedEnd: Long, deliveryUncertain: Boolean) {
        val now = System.currentTimeMillis()
        val pending = pendingBolusConfirmation()
        val startedAt = if (pending != null && abs(pending.requestedUnits - detailedBolusInfo.insulin) <= 0.0001) {
            pending.payloadSendStartedAtMs
        } else {
            now
        }
        val duration = (estimatedEnd - startedAt).coerceAtLeast(1L)
        while (System.currentTimeMillis() < estimatedEnd) {
            if (activePlugin.activePump !== this) return
            val elapsed = System.currentTimeMillis() - startedAt
            val percent = (20 + elapsed * 79 / duration).toInt().coerceIn(20, 99)
            if (deliveryUncertain) {
                // Without the payload ACK even the starting point is uncertain. Showing a dose
                // here would turn a timing window into misleading delivery evidence.
                sendBolusProgress(detailedBolusInfo, R.string.medtronic_bolus_progress_uncertain, percent)
            } else {
                val estimate = estimateBolusDelivery(detailedBolusInfo.insulin, elapsed, duration)
                sendBolusProgress(
                    detailedBolusInfo,
                    rh.gs(
                        R.string.medtronic_bolus_progress_estimated_amounts,
                        estimate.deliveredUnits,
                        detailedBolusInfo.insulin
                    ),
                    percent
                )
            }
            SystemClock.sleep((estimatedEnd - System.currentTimeMillis()).coerceIn(1L, 1000L))
        }
        if (deliveryUncertain) {
            sendBolusProgress(detailedBolusInfo, R.string.medtronic_bolus_progress_uncertain_waiting_history, 100)
        } else {
            sendBolusProgress(
                detailedBolusInfo,
                rh.gs(
                    R.string.medtronic_bolus_progress_estimated_complete_with_amount,
                    detailedBolusInfo.insulin,
                    detailedBolusInfo.insulin
                ),
                100
            )
        }
        SystemClock.sleep(750)
    }

    /**
     * Persist before the first dose-bearing RF write. If the process dies after this returns,
     * startup must treat the dose as unresolved until matching pump history is read.
     */
    private fun armPendingBolusConfirmation(detailedBolusInfo: DetailedBolusInfo): Boolean {
        val startedAt = System.currentTimeMillis()
        val pending = MedtronicPendingBolusConfirmation(
            payloadSendStartedAtMs = startedAt,
            expectedDeliveryEndAtMs = estimatedBolusSafetyEndAtMs(startedAt, detailedBolusInfo.insulin),
            requestedUnits = detailedBolusInfo.insulin,
            state = MedtronicPendingBolusConfirmation.State.PAYLOAD_DELIVERY_UNCERTAIN
        )
        return runCatching {
            // Write the complete structured record first. A crash before the legacy timestamp is
            // written still leaves enough information for the new code to fail closed.
            preferences.put(MedtronicStringNonKey.PendingBolusConfirmation, pending.encode())
            preferences.put(MedtronicLongNonKey.PendingHistoryConfirmationAt, startedAt)
            priorityHistoryConfirmationPending = true
            wakeScheduledRefreshWorker()
            true
        }.getOrElse { exception ->
            aapsLogger.error(LTag.PUMPCOMM, "Unable to persist Medtronic bolus send guard; dose payload will not be sent", exception)
            false
        }
    }

    private fun pendingBolusConfirmation(): MedtronicPendingBolusConfirmation? =
        MedtronicPendingBolusConfirmation.decode(preferences.get(MedtronicStringNonKey.PendingBolusConfirmation))

    private fun hasPendingHistoryConfirmation(): Boolean {
        val structured = preferences.get(MedtronicStringNonKey.PendingBolusConfirmation)
        return priorityHistoryConfirmationPending || structured.isNotBlank() ||
            preferences.get(MedtronicLongNonKey.PendingHistoryConfirmationAt) > 0L
    }

    private fun hasUnresolvedBolusDeliveryUncertainty(): Boolean {
        val raw = preferences.get(MedtronicStringNonKey.PendingBolusConfirmation)
        val pending = MedtronicPendingBolusConfirmation.decode(raw)
        return pending?.blocksAdditionalInsulin == true ||
            (raw.isNotBlank() && pending == null) ||
            (raw.isBlank() && preferences.get(MedtronicLongNonKey.PendingHistoryConfirmationAt) > 0L)
    }

    @Synchronized
    private fun notifyUnresolvedBolusDelivery() {
        if (!hasUnresolvedBolusDeliveryUncertainty()) return
        val marker = preferences.get(MedtronicStringNonKey.PendingBolusConfirmation).ifBlank {
            preferences.get(MedtronicLongNonKey.PendingHistoryConfirmationAt).toString()
        }
        if (notifiedUncertainMarker == marker) return
        medtronicUtil.sendNotification(MedtronicNotificationType.BolusDeliveryUncertain, rh)
        notifiedUncertainMarker = marker
    }

    private fun requestBolusHistoryConfirmation() {
        priorityHistoryConfirmationPending = true
        val now = System.currentTimeMillis()
        val deadline = immediateHistoryRefreshDeadline(now)
        scheduleMedtronicRefreshAt(PumpDataRefreshType.PumpHistory, deadline)
        aapsLogger.info(LTag.PUMPCOMM, "MedtronicHistory priority confirmation scheduled deadline=$deadline now=$now")
        commandQueue.readStatus(rh.gs(R.string.medtronic_bolus_history_confirmation), null)
    }

    private fun setPreSendBolusCancellationAvailable(available: Boolean) {
        rxBus.send(
            EventOverviewBolusStopDeliveryEnabled(
                isEnabled = available,
                isVisible = available,
                buttonText = rh.gs(R.string.medtronic_bolus_cancel_send_button)
            )
        )
    }

    private fun waitForBolusDelayOrCancellation(delayMs: Long): Boolean {
        val deadline = SystemClock.elapsedRealtime() + delayMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (bolusSendGate.isCancelled()) return false
            val remaining = deadline - SystemClock.elapsedRealtime()
            SystemClock.sleep(remaining.coerceIn(1L, BOLUS_CANCEL_POLL_INTERVAL_MS))
        }
        return !bolusSendGate.isCancelled()
    }

    private fun cancelledBolusBeforeSend(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        aapsLogger.info(LTag.PUMPCOMM, "Medtronic bolus cancelled before dose data was sent")
        sendBolusProgress(detailedBolusInfo, R.string.medtronic_bolus_cancelled_before_send, 100)
        return pumpEnactResultProvider.get()
            .success(true)
            .enacted(false)
            .comment(R.string.medtronic_bolus_cancelled_before_send)
    }

    private fun setNotReachable(): PumpEnactResult {
        return pumpEnactResultProvider.get()
            .success(false)
            .enacted(false)
            .comment(R.string.medtronic_pump_status_pump_unreachable)
    }

    override fun stopBolusDelivering() {
        when (bolusSendGate.requestCancel()) {
            MedtronicBolusSendGate.CancelResult.CANCELLED_BEFORE_SEND -> {
                aapsLogger.info(LTag.PUMPCOMM, "Medtronic bolus cancellation accepted before dose sending")
                setPreSendBolusCancellationAvailable(false)
                activeBolusProgressId?.let { progressId ->
                    rxBus.send(
                        EventOverviewBolusProgress(
                            status = rh.gs(R.string.medtronic_bolus_cancelled_before_send),
                            id = progressId,
                            percent = 100
                        )
                    )
                    Thread {
                        SystemClock.sleep(MEDTRONIC_CANCELLED_DIALOG_DISMISS_MS)
                        rxBus.send(EventDismissBolusProgressIfRunning(true, progressId))
                    }.start()
                }
            }

            MedtronicBolusSendGate.CancelResult.TOO_LATE              -> {
                aapsLogger.warn(LTag.PUMPCOMM, "Medtronic bolus cancellation rejected because dose sending already started")
                setPreSendBolusCancellationAvailable(false)
                rxBus.send(EventOverviewBolusProgress(status = rh.gs(R.string.medtronic_bolus_cancel_too_late)))
            }

            MedtronicBolusSendGate.CancelResult.NOTHING_PENDING       ->
                aapsLogger.debug(LTag.PUMPCOMM, "Ignoring Medtronic bolus cancellation because no bolus is pending")
        }
    }

    private fun isBolusRequestExpired(detailedBolusInfo: DetailedBolusInfo): Boolean {
        return isBolusRequestExpired(
            deliverAtTheLatest = detailedBolusInfo.deliverAtTheLatest,
            requestTimestamp = detailedBolusInfo.timestamp,
            now = System.currentTimeMillis()
        )
    }

    private fun quietBolusFailure(message: Int): PumpEnactResult = MedtronicQuietBolusFailure(
        pumpEnactResultProvider.get().success(false).enacted(false).comment(message)
    )

    private fun rejectExpiredBolus(): PumpEnactResult = quietBolusFailure(R.string.medtronic_cmd_bolus_request_expired)

    // if enforceNew===true the requested TBR is written even when the current rate matches;
    // if false and the same rate is requested enacted=false and success=true is returned.
    @Synchronized
    override fun setTempBasalAbsolute(absoluteRate: Double, durationInMinutes: Int, profile: Profile, enforceNew: Boolean, tbrType: TemporaryBasalType): PumpEnactResult {
        setRefreshButtonEnabled(false)
        updatePumpActionStatus(R.string.medtronic_tbr_status_requesting, absoluteRate, durationInMinutes)
        if (isTbrPumpNotReachable()) {
            updatePumpActionStatus(R.string.medtronic_tbr_connection_failed)
            recordTbrCommandOutcome(
                MedtronicLocalTbrOperation.SET,
                MedtronicLocalTbrOutcome.NOT_SENT,
                absoluteRate,
                durationInMinutes
            )
            setRefreshButtonEnabled(true)
            return pumpEnactResultProvider.get() //
                .success(false) //
                .enacted(false) //
                .comment(R.string.medtronic_tbr_connection_failed)
        }
        medtronicUtil.dismissNotification(MedtronicNotificationType.PumpUnreachable, rxBus)
        aapsLogger.info(LTag.PUMP, "setTempBasalAbsolute: rate: ${absoluteRate}, duration= $durationInMinutes")

        // read current TBR
        val tbrCurrent = readTBRWithWakeRecovery("before_set")
        if (tbrCurrent == null) {
            aapsLogger.warn(LTag.PUMP, "setTempBasalAbsolute - Could not read current TBR, canceling operation.")
            updatePumpActionStatus(R.string.medtronic_tbr_status_not_sent)
            recordTbrCommandOutcome(
                MedtronicLocalTbrOperation.SET,
                MedtronicLocalTbrOutcome.NOT_SENT,
                absoluteRate,
                durationInMinutes
            )
            finishAction("TBR")
            return pumpEnactResultProvider.get().success(false).enacted(false)
                .comment(R.string.medtronic_cmd_cant_read_tbr)
        } else {
            aapsLogger.info(LTag.PUMP, "setTempBasalAbsolute: Current Basal: duration: " + tbrCurrent.durationMinutes + " min, rate=" + tbrCurrent.insulinRate)
        }
        val insulinReducing = isInsulinReducingTbr(absoluteRate, durationInMinutes, tbrCurrent, baseBasalRate)
        if (hasUnresolvedBolusDeliveryUncertainty() && !insulinReducing) {
            notifyUnresolvedBolusDelivery()
            updatePumpActionStatus(R.string.medtronic_tbr_status_not_sent)
            recordTbrCommandOutcome(
                MedtronicLocalTbrOperation.SET,
                MedtronicLocalTbrOutcome.NOT_SENT,
                absoluteRate,
                durationInMinutes
            )
            finishAction("TBR")
            return pumpEnactResultProvider.get().success(false).enacted(false)
                .comment(R.string.medtronic_cmd_insulin_increase_blocked_pending_bolus)
        }
        if (!enforceNew && isTbrReadBackMatching(tbrCurrent, absoluteRate, durationInMinutes)) {
            aapsLogger.info(LTag.PUMP, "setTempBasalAbsolute - Requested rate and remaining duration are already satisfied. Exiting.")
            recordTbrCommandOutcome(
                MedtronicLocalTbrOperation.SET,
                MedtronicLocalTbrOutcome.ALREADY_SATISFIED,
                absoluteRate,
                durationInMinutes,
                tbrCurrent.insulinRate,
                tbrCurrent.durationMinutes
            )
            requestHistoryRecoveryAfterVerifiedCommunication("tbr_set_already_satisfied")
            finishAction("TBR")
            return pumpEnactResultProvider.get().success(true).enacted(false)
            // if not the same rate, replace it with one dose-bearing TBR command below
        }

        // The 512/712 exposes this operation as Set/Edit Temp Basal. Replacing the active TBR
        // directly avoids a dangerous split transaction where a successful cancellation resumes
        // the programmed basal but the subsequent zero/low TBR write fails.
        val responseTask = rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(
            MedtronicCommandType.SetTemporaryBasal,
            arrayListOf(absoluteRate, durationInMinutes)
        )
        val response = responseTask?.result as Boolean?
        aapsLogger.info(LTag.PUMP, "setTempBasalAbsolute - setTBR. Response: " + response)
        val readBack = readTBRWithWakeRecovery("after_set")
        return if (!isTbrReadBackMatching(readBack, absoluteRate, durationInMinutes)) {
            updatePumpActionStatus(R.string.medtronic_tbr_status_unknown)
            recordTbrCommandOutcome(
                MedtronicLocalTbrOperation.SET,
                MedtronicLocalTbrOutcome.STATE_UNKNOWN,
                absoluteRate,
                durationInMinutes,
                readBack?.insulinRate,
                readBack?.durationMinutes
            )
            finishAction("TBR")
            pumpEnactResultProvider.get().success(false).enacted(false) //
                .comment(R.string.medtronic_cmd_tbr_state_unknown)
        } else {
            updatePumpActionStatus(R.string.medtronic_tbr_status_verified)
            recordTbrCommandOutcome(
                MedtronicLocalTbrOperation.SET,
                MedtronicLocalTbrOutcome.VERIFIED,
                absoluteRate,
                durationInMinutes,
                readBack!!.insulinRate,
                readBack.durationMinutes
            )
            medtronicPumpStatus.tempBasalStart = System.currentTimeMillis()
            medtronicPumpStatus.tempBasalAmount = absoluteRate
            medtronicPumpStatus.tempBasalDuration = readBack!!.durationMinutes
            medtronicPumpStatus.tempBasalEnd = null

            val tempData = PumpDbEntryTBR(absoluteRate, true, readBack.durationMinutes * 60, tbrType)

            medtronicPumpStatus.runningTBRWithTemp = tempData
            pumpSyncStorage.addTemporaryBasalRateWithTempId(tempData, true, this)

            preferences.inc(MedtronicLongNonKey.TbrsSet)
            requestHistoryRecoveryAfterVerifiedCommunication("tbr_set_read_back")
            finishAction("TBR")
            pumpEnactResultProvider.get().success(true).enacted(true) //
                .absolute(absoluteRate).duration(readBack.durationMinutes)
        }
    }

    @Deprecated("Not used, TBRs fixed in history, should be removed.")
    private fun cancelTBRWithTemporaryId() {
        val tbrs: MutableList<PumpDbEntryTBR> = pumpSyncStorage.getTBRs()
        if (tbrs.isNotEmpty() && medtronicPumpStatus.runningTBRWithTemp != null) {
            aapsLogger.info(LTag.PUMP, "cancelTBRWithTemporaryId - TBR items: ${tbrs.size}")

            var item: PumpDbEntryTBR? = null

            if (tbrs.size == 1) {
                item = tbrs[0]
            } else {
                for (tbr in tbrs) {
                    if (tbr.date == medtronicPumpStatus.runningTBRWithTemp!!.date) {
                        item = tbr
                        break
                    }
                }
            }

            if (item != null) {

                aapsLogger.debug(LTag.PUMP, "DD: cancelTBRWithTemporaryId: tempIdEntry=${item}")

                val differenceS = (System.currentTimeMillis() - item.date) / 1000

                aapsLogger.debug(
                    LTag.PUMP, "syncTemporaryBasalWithTempId " +
                        "[date=${item.date}, " +
                        "rate=${item.rate}, " +
                        "duration=${differenceS} s, " +
                        "isAbsolute=${!item.isAbsolute}, temporaryId=${item.temporaryId}, " +
                        "pumpId=NO, pumpType=${medtronicPumpStatus.pumpType}, " +
                        "pumpSerial=${medtronicPumpStatus.serialNumber}]"
                )

                val result = pumpSync.syncTemporaryBasalWithTempId(
                    timestamp = item.date,
                    rate = item.rate,
                    duration = differenceS * 1000L,
                    isAbsolute = item.isAbsolute,
                    temporaryId = item.temporaryId,
                    type = item.tbrType,
                    pumpId = null,
                    pumpType = medtronicPumpStatus.pumpType,
                    pumpSerial = medtronicPumpStatus.serialNumber
                )

                aapsLogger.debug(LTag.PUMP, "syncTemporaryBasalWithTempId - Result: $result")
            }

        } else {
            aapsLogger.info(LTag.PUMP, "cancelTBRWithTemporaryId - TBR items: ${tbrs.size}, runningTBRWithTemp=${medtronicPumpStatus.runningTBRWithTemp}")
        }

        if (medtronicPumpStatus.runningTBRWithTemp != null) {
            medtronicPumpStatus.runningTBRWithTemp = null
        }
    }

    @Synchronized
    override fun setTempBasalPercent(percent: Int, durationInMinutes: Int, profile: Profile, enforceNew: Boolean, tbrType: TemporaryBasalType): PumpEnactResult {
        return if (percent == 0) {
            setTempBasalAbsolute(0.0, durationInMinutes, profile, enforceNew, tbrType)
        } else {
            var absoluteValue = profile.getBasal() * (percent / 100.0)
            absoluteValue = pumpDescription.pumpType.determineCorrectBasalSize(absoluteValue)
            aapsLogger.warn(
                LTag.PUMP,
                "setTempBasalPercent [MedtronicPumpPlugin] - You are trying to use setTempBasalPercent with percent other then 0% ($percent). This will start setTempBasalAbsolute, with calculated value ($absoluteValue). Result might not be 100% correct."
            )
            setTempBasalAbsolute(absoluteValue, durationInMinutes, profile, enforceNew, tbrType)
        }
    }

    private fun finishAction(overviewKey: String?) {
        if (overviewKey != null) rxBus.send(EventRefreshOverview(overviewKey, false))
        triggerUIChange()
        setRefreshButtonEnabled(true)
    }

    private fun updatePumpActionStatus(stringRes: Int, vararg arguments: Any) {
        rxBus.send(EventPumpStatusChanged(rh.gs(stringRes, *arguments)))
    }

    private fun recordTbrCommandOutcome(
        operation: MedtronicLocalTbrOperation,
        outcome: MedtronicLocalTbrOutcome,
        requestedRate: Double? = null,
        requestedDurationMinutes: Int? = null,
        readBackRate: Double? = null,
        readBackDurationMinutes: Int? = null
    ) {
        aapsLogger.info(
            LTag.PUMPCOMM,
            "MedtronicTbrAudit operation=$operation outcome=$outcome requestedRate=$requestedRate " +
                "requestedDurationMinutes=$requestedDurationMinutes readBackRate=$readBackRate " +
                "readBackDurationMinutes=$readBackDurationMinutes"
        )
        // This is a display-only audit record. A storage/UI failure must never alter the
        // treatment result or prevent the verified pump state from being synchronized.
        runCatching {
            historyDisplayCache.recordTbrCommand(operation, outcome, requestedRate, requestedDurationMinutes)
            rxBus.send(EventMedtronicPumpHistoryChanged())
        }.onFailure {
            aapsLogger.error(LTag.PUMP, "Unable to persist the local Medtronic TBR command outcome", it)
        }
    }

    @Synchronized
    private fun requestHistoryRecoveryAfterVerifiedCommunication(source: String) {
        val communicationManager = rileyLinkMedtronicService?.deviceCommunicationManager ?: return
        resetBackgroundRefreshFailureStreaks()
        val failureStreak = communicationManager.consecutiveHistoryAttentionFailures
        val now = System.currentTimeMillis()
        val proposedDeadline = now + HISTORY_RECOVERY_AFTER_VERIFIED_COMMUNICATION_DELAY_MS
        val currentDeadline = workWithStatusRefresh(PumpDataRefreshAction.GetData, null, null)
            ?.get(PumpDataRefreshType.PumpHistory)
        val recoveryDeadline = historyRecoveryDeadlineAfterVerifiedCommunication(
            attentionFailureStreak = failureStreak,
            lastRequestedFailureStreak = lastHistoryRecoveryRequestedFailureStreak,
            currentHistoryDeadline = currentDeadline,
            proposedDeadline = proposedDeadline
        ) ?: return

        lastHistoryRecoveryRequestedFailureStreak = failureStreak
        scheduleMedtronicRefreshAt(PumpDataRefreshType.PumpHistory, recoveryDeadline)
        aapsLogger.info(
            LTag.PUMPCOMM,
            "MedtronicHistory recovery=verified_communication source=$source failureStreak=$failureStreak " +
                "previousDeadline=$currentDeadline scheduledDeadline=$recoveryDeadline delayMs=${recoveryDeadline - now}"
        )
    }

    private fun readPumpHistory(): Boolean {
        if (!manualRefreshPending) manualRefreshResult = null
        medtronicHistoryData.setHistoryReadInProgress(true)
        rxBus.send(EventMedtronicPumpHistoryChanged())
        return try {
            performPumpHistoryRead()
        } catch (exception: app.aaps.pump.medtronic.data.MedtronicBolusReconciliationException) {
            medtronicHistoryData.updateHistoryReadStatus(false, app.aaps.pump.medtronic.comm.history.pump.PumpHistoryReadFailure.BolusReconciliation)
            scheduleMedtronicRefreshAt(PumpDataRefreshType.PumpHistory, System.currentTimeMillis() + STARTUP_HISTORY_RETRY_MS)
            aapsLogger.error(LTag.PUMPCOMM, "Medtronic history reconciliation retained for retry", exception)
            false
        } finally {
            medtronicHistoryData.setHistoryReadInProgress(false)
            rxBus.send(EventMedtronicPumpHistoryChanged())
        }
    }

    private fun performPumpHistoryRead(): Boolean {
        val priorityConfirmation = hasPendingHistoryConfirmation()
        val historyReadOutcome = readPumpHistoryLogic()
        if (historyReadOutcome.succeeded) lastHistoryRecoveryRequestedFailureStreak = 0
        val attentionFailureStreak = rileyLinkMedtronicService?.deviceCommunicationManager?.consecutiveHistoryAttentionFailures ?: 0
        val refreshDelayMinutes = if (!historyReadOutcome.succeeded && startupHistorySyncPending) HISTORY_STARTUP_RETRY_MINUTES
        else historyRefreshDelayMinutes(attentionFailureStreak, priorityConfirmation)
        scheduleMedtronicRefreshAt(
            PumpDataRefreshType.PumpHistory,
            System.currentTimeMillis() + getTimeInMs(refreshDelayMinutes)
        )
        aapsLogger.info(
            LTag.PUMPCOMM,
            "MedtronicHistory scheduling delayMinutes=$refreshDelayMinutes priorityConfirmation=$priorityConfirmation attentionFailureStreak=$attentionFailureStreak"
        )
        if (!historyReadOutcome.succeeded || historyReadOutcome.latestEntry == null) {
            if (historyReadOutcome.succeeded && !priorityConfirmation) {
                completeSuccessfulHistorySynchronization()
            } else if (historyReadOutcome.succeeded) {
                // A successful transport with no returned record is not enough to settle an
                // unresolved dose command. Keep the durable guard and retry promptly.
                scheduleMedtronicRefreshAt(
                    PumpDataRefreshType.PumpHistory,
                    System.currentTimeMillis() + STARTUP_HISTORY_RETRY_MS
                )
                aapsLogger.warn(LTag.PUMPCOMM, "MedtronicHistory command confirmation returned no records; confirmation remains pending")
            }
            rxBus.send(EventMedtronicPumpHistoryChanged())
            return historyReadOutcome.succeeded && !priorityConfirmation
        }
        if (medtronicHistoryData.hasRelevantConfigurationChanged()) {
            scheduleNextRefresh(PumpDataRefreshType.Configuration, -1)
        }
        if (medtronicHistoryData.hasPumpTimeChanged()) {
            scheduleNextRefresh(PumpDataRefreshType.PumpTime, -1)
        }
        if (medtronicPumpStatus.basalProfileStatus !== BasalProfileStatus.NotInitialized
            && medtronicHistoryData.hasBasalProfileChanged()
        ) {
            medtronicHistoryData.processLastBasalProfileChange(pumpDescription.pumpType, medtronicPumpStatus)
        }
        val previousState = pumpState
        if (medtronicHistoryData.isPumpSuspended()) {
            pumpState = PumpDriverState.Suspended
            aapsLogger.debug(LTag.PUMP, "isPumpSuspended: true")
        } else {
            if (previousState === PumpDriverState.Suspended) {
                pumpState = PumpDriverState.Ready
            }
            aapsLogger.debug(LTag.PUMP, "isPumpSuspended: false")
        }
        try {
            medtronicHistoryData.processNewHistoryData()
            medtronicHistoryData.finalizeNewHistoryRecords()
            runCatching { historyDisplayCache.merge(medtronicHistoryData.allHistory) }
                .onFailure { exception ->
                    // The persistent list exists only for the history screen. A cache/storage
                    // failure must not invalidate a CRC-checked pump history read or keep closed
                    // loop treatment blocked during startup.
                    aapsLogger.error(LTag.PUMP, "Unable to update Medtronic history display cache; pump history synchronization remains valid", exception)
                }
            lastPumpHistoryEntry = historyReadOutcome.latestEntry
            reconcilePendingBolusConfirmation(medtronicHistoryData.allHistory)
        } catch (exception: Exception) {
            medtronicHistoryData.updateHistoryReadStatus(
                false,
                if (exception is app.aaps.pump.medtronic.data.MedtronicBolusReconciliationException)
                    app.aaps.pump.medtronic.comm.history.pump.PumpHistoryReadFailure.BolusReconciliation
                else app.aaps.pump.medtronic.comm.history.pump.PumpHistoryReadFailure.Decode
            )
            throw exception
        } finally {
            rxBus.send(EventMedtronicPumpHistoryChanged())
        }
        completeSuccessfulHistorySynchronization()
        return true
    }

    private fun completeSuccessfulHistorySynchronization() {
        runCatching {
            preferences.put(MedtronicLongNonKey.LastSuccessfulHistoryReadAt, System.currentTimeMillis())
        }.onFailure { exception ->
            // This timestamp only avoids redundant startup reads. Failure to persist the
            // optimization must not invalidate the completed, CRC-checked history sync.
            aapsLogger.error(LTag.PUMP, "Unable to persist Medtronic history freshness checkpoint", exception)
        }
        if (startupHistorySyncPending) {
            startupHistorySyncPending = false
            aapsLogger.info(LTag.PUMPCOMM, "MedtronicHistory startup synchronization complete")
            rxBus.send(EventMedtronicPumpValuesChanged())
        }
    }

    private fun reconcilePendingBolusConfirmation(history: Iterable<PumpHistoryEntry>): Boolean {
        if (!hasPendingHistoryConfirmation()) return true
        val pending = pendingBolusConfirmation()
        if (pending == null) {
            if (preferences.get(MedtronicStringNonKey.PendingBolusConfirmation).isNotBlank()) {
                aapsLogger.error(LTag.PUMPCOMM, "Corrupt structured Medtronic bolus confirmation marker remains unresolved")
                notifyUnresolvedBolusDelivery()
                return false
            }
            val legacyAt = preferences.get(MedtronicLongNonKey.PendingHistoryConfirmationAt)
            val legacyConfirmation = MedtronicBolusHistoryMatcher.findSingleLegacyConfirmation(legacyAt, history)
            if (legacyConfirmation == null) {
                // A marker created by an older build lacks the exact requested amount. Resolve it
                // only when the complete decoded interval is unambiguous; never clear it merely
                // because some unrelated history page was read successfully.
                aapsLogger.error(LTag.PUMPCOMM, "Legacy or corrupt Medtronic bolus confirmation marker remains unresolved or ambiguous")
                notifyUnresolvedBolusDelivery()
                return false
            }
            aapsLogger.info(
                LTag.PUMPCOMM,
                "Legacy Medtronic bolus guard reconciled by its only possible pump-history record requested=${legacyConfirmation.requestedUnits} delivered=${legacyConfirmation.deliveredUnits} timestamp=${legacyConfirmation.pumpTimestampMs}"
            )
            return clearPendingBolusConfirmation()
        }
        val confirmation = MedtronicBolusHistoryMatcher.findConfirmation(pending, history)
        if (confirmation == null) {
            val historyReadCompletedAt = System.currentTimeMillis()
            if (!pending.canResolveFromHistoryAbsence(historyReadCompletedAt)) {
                scheduleMedtronicRefreshAt(
                    PumpDataRefreshType.PumpHistory,
                    pendingBolusHistoryRetryAt(historyReadCompletedAt, pending.historyAbsenceCanResolveAtMs)
                )
                aapsLogger.warn(
                    LTag.PUMPCOMM,
                    "Medtronic bolus history did not yet contain expected ${pending.requestedUnits} U record, " +
                        "but the history-write margin has not elapsed; confirmation remains pending until ${pending.historyAbsenceCanResolveAtMs}"
                )
                notifyUnresolvedBolusDelivery()
                return false
            }
            // Reconciliation is reached only after a complete, CRC-valid and decodable pump-history
            // read. Once the pump's delivery window and history-write margin have elapsed, absence
            // of the expected amount/time record is authoritative: discard the expired request and
            // let the next loop calculate from current glucose and IOB. Never replay the old dose.
            aapsLogger.info(
                LTag.PUMPCOMM,
                "Medtronic bolus not present in complete pump history after write margin; clearing guard without recording or resending dose " +
                    "requested=${pending.requestedUnits} startedAt=${pending.payloadSendStartedAtMs} historyReadAt=$historyReadCompletedAt"
            )
            return clearPendingBolusConfirmation()
        }

        aapsLogger.info(
            LTag.PUMPCOMM,
            "Medtronic bolus confirmed by pump history requested=${confirmation.requestedUnits} delivered=${confirmation.deliveredUnits} timestamp=${confirmation.pumpTimestampMs}"
        )
        return clearPendingBolusConfirmation()
    }

    private fun clearPendingBolusConfirmation(): Boolean {
        val cleared = runCatching {
            // Clear the compatibility marker first and the structured safety guard last. If a
            // preference write fails part-way through, the structured guard remains fail-closed.
            preferences.put(MedtronicLongNonKey.PendingHistoryConfirmationAt, 0L)
            preferences.put(MedtronicStringNonKey.PendingBolusConfirmation, "")
        }.onFailure { exception ->
            aapsLogger.error(LTag.PUMPCOMM, "Unable to clear Medtronic bolus confirmation guard", exception)
        }.isSuccess
        if (!cleared) {
            priorityHistoryConfirmationPending = true
            notifyUnresolvedBolusDelivery()
            return false
        }
        priorityHistoryConfirmationPending = false
        notifiedUncertainMarker = null
        wakeScheduledRefreshWorker()
        runCatching {
            medtronicUtil.dismissNotification(MedtronicNotificationType.BolusDeliveryUncertain, rxBus)
        }.onFailure { exception ->
            // Notification cleanup is display-only and must not recreate a safety guard that was
            // already durably cleared.
            aapsLogger.error(LTag.PUMPCOMM, "Unable to dismiss resolved Medtronic bolus notification", exception)
        }
        return true
    }

    private data class HistoryReadOutcome(val succeeded: Boolean, val latestEntry: PumpHistoryEntry?)

    private fun readPumpHistoryLogic(): HistoryReadOutcome {

        ensureHistoryNamespaceMatchesConfiguredPump()
        medtronicHistoryData.repairApprovedDuplicateBoluses()

        val debugHistory = false
        val targetDate: LocalDateTime?
        if (lastPumpHistoryEntry == null) {  // first read
            if (debugHistory) aapsLogger.debug(LTag.PUMP, "readPumpHistoryLogic(): lastPumpHistoryEntry: null")
            val lastPumpHistoryEntryTime = lastPumpEntryTime
            medtronicHistoryData.setIsInInit(true)
            if (lastPumpHistoryEntryTime == 0L) {
                val initialLookbackTarget = LocalDateTime().minusMinutes(
                    historyStartupLookbackMinutes(hasPersistedCheckpoint = false, hasDisplayCache = false)
                )
                if (debugHistory) aapsLogger.debug(LTag.PUMP, "readPumpHistoryLogic(): lastPumpHistoryEntryTime: 0L")
                targetDate = initialLookbackTarget
                aapsLogger.info(LTag.PUMPCOMM, "MedtronicHistory startup mode=initial lookbackHours=36")
            } else if (historyDisplayCache.isEmpty()) {
                targetDate = LocalDateTime().minusMinutes(
                    historyStartupLookbackMinutes(hasPersistedCheckpoint = true, hasDisplayCache = false)
                )
                aapsLogger.info(LTag.PUMPCOMM, "MedtronicHistory startup mode=display_cache_rebuild lookbackHours=24")
            } else {
                if (debugHistory) aapsLogger.debug(LTag.PUMP, "readPumpHistoryLogic(): lastPumpHistoryEntryTime: " + lastPumpHistoryEntryTime)
                // The durable entry is the completed-history checkpoint from the previous process.
                // Resume with the same overlap used by normal in-process polling instead of
                // replaying twelve hours after every app restart. Page reads remain complete and
                // CRC-validated; if the app was offline, reading continues until this target is met.
                targetDate = LocalDateTime(
                    DateTimeUtil.getMillisFromATDWithAddedMinutes(
                        lastPumpHistoryEntryTime,
                        -historyStartupLookbackMinutes(hasPersistedCheckpoint = true, hasDisplayCache = true)
                    )
                )
                aapsLogger.info(
                    LTag.PUMPCOMM,
                    "MedtronicHistory startup mode=incremental overlapMinutes=$HISTORY_INCREMENTAL_OVERLAP_MINUTES checkpoint=$lastPumpHistoryEntryTime"
                )
                if (debugHistory) aapsLogger.debug(LTag.PUMP, "readPumpHistoryLogic(): targetDate: " + targetDate)
            }
        } else { // all other reads
            if (debugHistory) aapsLogger.debug(LTag.PUMP, "readPumpHistoryLogic(): lastPumpHistoryEntry: not null - " + medtronicUtil.gsonInstance.toJson(lastPumpHistoryEntry))
            medtronicHistoryData.setIsInInit(false)
            // we need to read 35 minutes in the past so that we can repair any TBR or Bolus values if needed
            targetDate = LocalDateTime(
                DateTimeUtil.getMillisFromATDWithAddedMinutes(
                    lastPumpHistoryEntry!!.atechDateTime,
                    -historyStartupLookbackMinutes(hasPersistedCheckpoint = true, hasDisplayCache = true)
                )
            )
        }

        //aapsLogger.debug(LTag.PUMP, "HST: Target Date: " + targetDate);
        @Suppress("UNCHECKED_CAST")
        val responseTask2 = rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(
            MedtronicCommandType.GetHistoryData,
            arrayListOf(/*lastPumpHistoryEntry*/ null, targetDate) as? ArrayList<Any>?
        )
        if (debugHistory) aapsLogger.debug(LTag.PUMP, "HST: After task")
        val historyResult = responseTask2?.result as PumpHistoryResult?
        val historySucceeded = historyResult?.wasSuccessful == true
        medtronicHistoryData.updateHistoryReadStatus(
            historySucceeded,
            if (historySucceeded) null else rileyLinkMedtronicService?.deviceCommunicationManager?.lastHistoryReadFailure
        )
        if (historyResult?.wasSuccessful != true) return HistoryReadOutcome(false, null)
        if (debugHistory) aapsLogger.debug(LTag.PUMP, "HST: History Result: $historyResult")
        val latestEntry = historyResult.latestEntry
        if (debugHistory) aapsLogger.debug(LTag.PUMP, "Last entry: " + latestEntry)
        if (latestEntry == null) // no new history to read
            return HistoryReadOutcome(true, null)
        if (debugHistory) aapsLogger.debug(LTag.PUMP, "HST: History: valid=" + historyResult.validEntries.size + ", unprocessed=" + historyResult.unprocessedEntries.size)
        medtronicHistoryData.addNewHistory(historyResult)
        medtronicHistoryData.filterNewEntries()
        return HistoryReadOutcome(true, latestEntry)
    }

    /**
     * Treat every configured pump serial as a fresh history namespace. Legacy builds did not
     * persist an owner, so an existing unowned checkpoint/cache is rebuilt once after upgrade.
     * Treatment records and IOB stay intact; only pump-reader state is reset.
     */
    private fun ensureHistoryNamespaceMatchesConfiguredPump() {
        val configuredSerial = medtronicPumpStatus.serialNumber
        if (configuredSerial.isBlank() || configuredSerial == "000000") return
        ensurePumpSyncNamespaceMatchesConfiguredPump()
        val storedSerial = preferences.get(MedtronicStringNonKey.HistoryPumpSerial)
        val hasLegacyState = preferences.get(MedtronicLongNonKey.LastPumpHistoryEntry) > 0L ||
            preferences.get(MedtronicLongNonKey.LastSuccessfulHistoryReadAt) > 0L ||
            !historyDisplayCache.isEmpty()
        if (!shouldResetHistoryNamespace(storedSerial, configuredSerial, hasLegacyState)) {
            if (storedSerial.isBlank()) {
                preferences.put(MedtronicStringNonKey.HistoryPumpSerial, configuredSerial)
            }
            return
        }

        aapsLogger.warn(LTag.PUMPCOMM, "MedtronicHistory pump changed; rebuilding pump-scoped history state")
        lastPumpHistoryEntry = null
        medtronicHistoryData.resetForPumpChange()
        historyDisplayCache.clearForPumpChange()
        preferences.put(MedtronicLongNonKey.LastPumpHistoryEntry, 0L)
        preferences.put(MedtronicLongNonKey.LastSuccessfulHistoryReadAt, 0L)
        preferences.put(MedtronicLongNonKey.LastGoodPumpCommunicationTime, 0L)
        preferences.put(MedtronicStringNonKey.HistoryPumpSerial, configuredSerial)
        startupHistorySyncPending = true
        rxBus.send(EventMedtronicPumpHistoryChanged())
    }

    /**
     * PumpSync keeps a second, global active-pump identity in addition to the Medtronic
     * preferences. Changing only the Medtronic serial leaves that identity owned by the old
     * pump, causing every treatment returned by the replacement pump to be rejected as wrong
     * pump data. Switch the PumpSync namespace once per configured serial before either history
     * processing or a treatment write can run.
     */
    @Synchronized
    private fun ensurePumpSyncNamespaceMatchesConfiguredPump() {
        val configuredSerial = medtronicPumpStatus.serialNumber
        if (!shouldCheckActivePumpIdentity(activePumpIdentityCheckedForSerial, configuredSerial)) return

        if (!pumpSync.verifyPumpIdentification(medtronicPumpStatus.pumpType, configuredSerial)) {
            aapsLogger.warn(
                LTag.PUMPCOMM,
                "Medtronic pump identity changed; switching the global PumpSync namespace to the configured pump"
            )
            // This is the same replacement-pump transition used by the Dana, Diaconn and other
            // drivers. It closes old running TBR/extended-bolus state and resets only the active
            // pump identity; historical treatments and their physiological IOB remain intact.
            pumpSync.connectNewPump(true)
        }
        activePumpIdentityCheckedForSerial = configuredSerial
    }

    private val lastPumpEntryTime: Long
        get() {
            val lastPumpEntryTime = preferences.get(MedtronicLongNonKey.LastPumpHistoryEntry)
            return try {
                val localDateTime = DateTimeUtil.toLocalDateTime(lastPumpEntryTime)
                if (localDateTime.year != GregorianCalendar()[Calendar.YEAR]) {
                    aapsLogger.warn(LTag.PUMP, "Saved LastPumpHistoryEntry was invalid. Year was not the same.")
                    return 0L
                }
                lastPumpEntryTime
            } catch (_: Exception) {
                aapsLogger.warn(LTag.PUMP, "Saved LastPumpHistoryEntry was invalid.")
                0L
            }
        }

    // private fun scheduleNextRefresh(refreshType: MedtronicStatusRefreshType, additionalTimeInMinutes: Int = 0) {
    //     when (refreshType) {
    //         MedtronicStatusRefreshType.RemainingInsulin                                                                                                                     -> {
    //             val remaining = medtronicPumpStatus.reservoirRemainingUnits
    //             val min: Int = if (remaining > 50) 4 * 60 else if (remaining > 20) 60 else 15
    //             synchronized(statusRefreshMap) { statusRefreshMap[refreshType] = getTimeInFutureFromMinutes(min) }
    //         }
    //
    //         MedtronicStatusRefreshType.PumpTime, MedtronicStatusRefreshType.Configuration, MedtronicStatusRefreshType.BatteryStatus, MedtronicStatusRefreshType.PumpHistory -> {
    //             synchronized(statusRefreshMap) { statusRefreshMap[refreshType] = getTimeInFutureFromMinutes(refreshType.refreshTime + additionalTimeInMinutes) }
    //         }
    //     }
    // }

    // private fun getTimeInFutureFromMinutes(minutes: Int): Long {
    //     return System.currentTimeMillis() + getTimeInMs(minutes)
    // }
    //
    // private fun getTimeInMs(minutes: Int): Long {
    //     return minutes * 60 * 1000L
    // }

    private fun readTBR(): TempBasalPair? {
        val responseTask = rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(MedtronicCommandType.ReadTemporaryBasal)
        return if (responseTask?.hasData() == true) {
            val tbr = responseTask.result as TempBasalPair?

            // we sometimes get rate returned even if TBR is no longer running
            if (tbr != null) {
                if (tbr.durationMinutes == 0) {
                    tbr.insulinRate = 0.0
                }
                tbr
            } else
                null
        } else {
            null
        }
    }

    /**
     * A failed TBR read is safe to retry, unlike an insulin-delivery payload.  Recover by doing
     * another real pump wake/model probe and then repeat only the read; never repeat a preceding
     * CancelTBR or SetTemporaryBasal write.
     */
    private fun readTBRWithWakeRecovery(stage: String): TempBasalPair? {
        readTBR()?.let { return it }
        aapsLogger.warn(LTag.PUMPCOMM, "MedtronicTbrRead stage=$stage outcome=failed recovery=fresh_pump_probe")
        if (isTbrPumpNotReachable()) return null
        return readTBR().also { recovered ->
            aapsLogger.info(
                LTag.PUMPCOMM,
                "MedtronicTbrRead stage=$stage recovery=fresh_pump_probe outcome=${if (recovered != null) "success" else "failed"}"
            )
        }
    }

    private fun isTbrReadBackMatching(readBack: TempBasalPair?, requestedRate: Double, requestedDurationMinutes: Int): Boolean {
        if (readBack == null || !isSame(readBack.insulinRate, requestedRate)) return false
        val minimumExpectedDuration = (requestedDurationMinutes - TBR_READ_BACK_TOLERANCE_MINUTES).coerceAtLeast(1)
        return readBack.durationMinutes in minimumExpectedDuration..requestedDurationMinutes
    }

    private fun clearTemporaryBasalStatus() {
        medtronicPumpStatus.tempBasalStart = null
        medtronicPumpStatus.tempBasalAmount = null
        medtronicPumpStatus.tempBasalDuration = null
        medtronicPumpStatus.tempBasalEnd = null
        medtronicPumpStatus.runningTBRWithTemp = null
    }

    @Synchronized
    override fun cancelTempBasal(enforceNew: Boolean): PumpEnactResult {
        aapsLogger.info(LTag.PUMP, "cancelTempBasal - started")
        updatePumpActionStatus(R.string.medtronic_tbr_cancel_status_requesting)
        if (isTbrPumpNotReachable()) {
            updatePumpActionStatus(R.string.medtronic_tbr_connection_failed)
            recordTbrCommandOutcome(MedtronicLocalTbrOperation.CANCEL, MedtronicLocalTbrOutcome.NOT_SENT)
            setRefreshButtonEnabled(true)
            return pumpEnactResultProvider.get() //
                .success(false) //
                .enacted(false) //
                .comment(R.string.medtronic_tbr_connection_failed)
        }
        medtronicUtil.dismissNotification(MedtronicNotificationType.PumpUnreachable, rxBus)
        setRefreshButtonEnabled(false)
        val tbrCurrent = readTBRWithWakeRecovery("before_cancel")
        if (tbrCurrent != null) {
            if (tbrCurrent.durationMinutes == 0) {
                aapsLogger.info(LTag.PUMP, "cancelTempBasal - TBR already canceled.")
                updatePumpActionStatus(R.string.medtronic_tbr_cancel_status_verified)
                recordTbrCommandOutcome(
                    MedtronicLocalTbrOperation.CANCEL,
                    MedtronicLocalTbrOutcome.ALREADY_SATISFIED,
                    readBackRate = tbrCurrent.insulinRate,
                    readBackDurationMinutes = tbrCurrent.durationMinutes
                )
                closeVerifiedLocalTemporaryBasal(System.currentTimeMillis(), "already_canceled_read_back")
                clearTemporaryBasalStatus()
                requestHistoryRecoveryAfterVerifiedCommunication("tbr_cancel_already_satisfied")
                finishAction("TBR")
                return pumpEnactResultProvider.get().success(true).enacted(false)
            }
        } else {
            aapsLogger.warn(LTag.PUMP, "cancelTempBasal - Could not read current TBR, canceling operation.")
            updatePumpActionStatus(R.string.medtronic_tbr_status_not_sent)
            recordTbrCommandOutcome(MedtronicLocalTbrOperation.CANCEL, MedtronicLocalTbrOutcome.NOT_SENT)
            finishAction("TBR")
            return pumpEnactResultProvider.get().success(false).enacted(false)
                .comment(R.string.medtronic_cmd_cant_read_tbr)
        }
        val insulinReducing = isTbrCancellationInsulinReducing(tbrCurrent, baseBasalRate)
        if (hasUnresolvedBolusDeliveryUncertainty() && !insulinReducing) {
            notifyUnresolvedBolusDelivery()
            updatePumpActionStatus(R.string.medtronic_tbr_status_not_sent)
            recordTbrCommandOutcome(MedtronicLocalTbrOperation.CANCEL, MedtronicLocalTbrOutcome.NOT_SENT)
            finishAction("TBR")
            return pumpEnactResultProvider.get().success(false).enacted(false)
                .comment(R.string.medtronic_cmd_insulin_increase_blocked_pending_bolus)
        }
        val responseTask2 = rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(MedtronicCommandType.CancelTBR)
        val response = responseTask2?.result as Boolean?
        val readBack = readTBRWithWakeRecovery("after_cancel")
        finishAction("TBR")
        return if (readBack == null || readBack.durationMinutes > 0) {
            aapsLogger.info(LTag.PUMP, "cancelTempBasal - Could not verify cancellation. ACK=$response")
            updatePumpActionStatus(R.string.medtronic_tbr_status_unknown)
            recordTbrCommandOutcome(
                MedtronicLocalTbrOperation.CANCEL,
                MedtronicLocalTbrOutcome.STATE_UNKNOWN,
                readBackRate = readBack?.insulinRate,
                readBackDurationMinutes = readBack?.durationMinutes
            )
            pumpEnactResultProvider.get().success(false).enacted(false) //
                .comment(R.string.medtronic_cmd_tbr_state_unknown)
        } else {
            val cancellationVerifiedAt = System.currentTimeMillis()
            updatePumpActionStatus(R.string.medtronic_tbr_cancel_status_verified)
            recordTbrCommandOutcome(
                MedtronicLocalTbrOperation.CANCEL,
                MedtronicLocalTbrOutcome.VERIFIED,
                readBackRate = readBack.insulinRate,
                readBackDurationMinutes = readBack.durationMinutes
            )
            closeVerifiedLocalTemporaryBasal(cancellationVerifiedAt, "cancel_read_back")
            clearTemporaryBasalStatus()
            aapsLogger.info(LTag.PUMP, "cancelTempBasal - Cancel TBR verified.")
            requestHistoryRecoveryAfterVerifiedCommunication("tbr_cancel_read_back")

            val runningTBR = medtronicPumpStatus.runningTBR
            if (runningTBR != null && medtronicHistoryData.isTBRActive(runningTBR)) {
                val differenceTime = System.currentTimeMillis() - runningTBR.date
                val pumpId = runningTBR.pumpId!!
                val result = pumpSync.syncTemporaryBasalWithPumpId(
                    runningTBR.date,
                    runningTBR.rate,
                    differenceTime,
                    runningTBR.isAbsolute,
                    runningTBR.tbrType,
                    pumpId,
                    runningTBR.pumpType,
                    runningTBR.serialNumber
                )
                val differenceTimeMin = floor(differenceTime / (60.0 * 1000.0))
                aapsLogger.debug(
                    LTag.PUMP, "canceling running TBR - syncTemporaryBasalWithPumpId [date=${runningTBR.date}, " +
                        "pumpId=$pumpId, rate=${runningTBR.rate} U, duration=${differenceTimeMin.toInt()}, " +
                        "pumpSerial=${medtronicPumpStatus.serialNumber}] - Result: $result"
                )
            }

            //cancelTBRWithTemporaryId()

            pumpEnactResultProvider.get().success(true).enacted(true) //
                .isTempCancel(true)
        }
    }

    override fun manufacturer(): ManufacturerType {
        return ManufacturerType.Medtronic
    }

    override fun model(): PumpType {
        return pumpDescription.pumpType
    }

    override fun serialNumber(): String {
        return medtronicPumpStatus.serialNumber
    }

    @Synchronized
    override fun setNewBasalProfile(profile: Profile): PumpEnactResult {
        aapsLogger.info(LTag.PUMP, "setNewBasalProfile")

        val unsupportedTimes = profile.getBasalValues()
            .filter { it.timeAsSeconds % (30 * 60) != 0 }
            .joinToString { String.format(Locale.ENGLISH, "%02d:%02d", it.timeAsSeconds / 3600, it.timeAsSeconds % 3600 / 60) }
        if (unsupportedTimes.isNotEmpty()) {
            return pumpEnactResultProvider.get()
                .success(false)
                .enacted(false)
                .comment(rh.gs(R.string.medtronic_cmd_set_profile_unsupported_times, unsupportedTimes))
        }

        // this shouldn't be needed, but let's do check if profile setting we are setting is same as current one
        if (isProfileSame(profile)) {
            return pumpEnactResultProvider.get() //
                .success(true) //
                .enacted(false) //
                .comment(R.string.medtronic_cmd_basal_profile_not_set_is_same)
        }
        if (hasUnresolvedBolusDeliveryUncertainty()) {
            notifyUnresolvedBolusDelivery()
            return pumpEnactResultProvider.get()
                .success(false)
                .enacted(false)
                .comment(R.string.medtronic_cmd_insulin_increase_blocked_pending_bolus)
        }
        setRefreshButtonEnabled(false)
        if (isTreatmentPumpNotReachable()) {
            setRefreshButtonEnabled(true)
            return pumpEnactResultProvider.get() //
                .success(false) //
                .enacted(false) //
                .comment(R.string.medtronic_pump_status_pump_unreachable)
        }
        medtronicUtil.dismissNotification(MedtronicNotificationType.PumpUnreachable, rxBus)
        if (medtronicPumpStatus.basalsByHalfHour == null) {
            val currentProfileTask = rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(MedtronicCommandType.GetBasalProfileSTD)
            if (currentProfileTask?.result !is BasalProfile) {
                finishAction("BasalProfile")
                return pumpEnactResultProvider.get()
                    .success(false)
                    .enacted(false)
                    .comment(R.string.medtronic_cmd_basal_profile_could_not_be_verified)
            }
            if (isProfileSame(profile)) {
                finishAction("BasalProfile")
                return pumpEnactResultProvider.get()
                    .success(true)
                    .enacted(false)
                    .comment(R.string.medtronic_cmd_basal_profile_not_set_is_same)
            }
        }
        val basalProfile = convertProfileToMedtronicProfile(profile)
        aapsLogger.debug("Basal Profile: $basalProfile")
        val profileInvalid = isProfileValid(basalProfile)
        if (profileInvalid != null) {
            setRefreshButtonEnabled(true)
            return pumpEnactResultProvider.get() //
                .success(false) //
                .enacted(false) //
                .comment(rh.gs(R.string.medtronic_cmd_set_profile_pattern_overflow, profileInvalid))
        }
        val responseTask = rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(
            MedtronicCommandType.SetBasalProfileSTD,
            arrayListOf(basalProfile)
        )
        val response = responseTask?.result as Boolean?
        aapsLogger.info(LTag.PUMP, "Basal Profile was set: " + response)
        val readBackTask = rileyLinkMedtronicService?.medtronicUIComm?.executeCommand(MedtronicCommandType.GetBasalProfileSTD)
        val readBackProfile = readBackTask?.result as? BasalProfile
        val verified = readBackProfile != null && basalProfilesMatch(basalProfile, readBackProfile)
        finishAction("BasalProfile")
        return if (verified) {
            requestHistoryRecoveryAfterVerifiedCommunication("basal_profile_read_back")
            pumpEnactResultProvider.get().success(true).enacted(true)
        } else {
            pumpEnactResultProvider.get().success(false).enacted(false)
                .comment(R.string.medtronic_cmd_basal_profile_could_not_be_verified)
        }
    }

    private fun isProfileValid(basalProfile: BasalProfile): String? {
        val stringBuilder = StringBuilder()
        if (medtronicPumpStatus.maxBasal == null) return null
        for (profileEntry in basalProfile.getEntries()) {
            if (profileEntry.rate > medtronicPumpStatus.maxBasal!!) {
                stringBuilder.append(profileEntry.startTime!!.toString("HH:mm"))
                stringBuilder.append("=")
                stringBuilder.append(profileEntry.rate)
            }
        }
        return if (stringBuilder.isEmpty()) null else stringBuilder.toString()
    }

    private fun convertProfileToMedtronicProfile(profile: Profile): BasalProfile {
        val basalProfile = BasalProfile(aapsLogger)
        for (basalValue in profile.getBasalValues()) {
            val hour = basalValue.timeAsSeconds / (60 * 60)
            val minutes = basalValue.timeAsSeconds % (60 * 60) / 60
            val rate = pumpType.determineCorrectBasalSize(basalValue.value)
            val basalEntry = BasalProfileEntry(rate, hour, minutes)
            basalProfile.addEntry(basalEntry)
        }
        basalProfile.generateRawDataFromEntries()
        return basalProfile
    }

    private fun basalProfilesMatch(expected: BasalProfile, actual: BasalProfile): Boolean {
        val expectedValues = expected.getProfilesByHalfHour(pumpType)
        val actualValues = actual.getProfilesByHalfHour(pumpType)
        return expectedValues.indices.all { isSame(expectedValues[it], actualValues[it]) }
    }

    // OPERATIONS not supported by Pump or Plugin
    private var customActions: List<CustomAction>? = null
    private val customActionWakeUpAndTune = CustomAction(
        R.string.medtronic_custom_action_wake_and_tune,
        MedtronicCustomActionType.WakeUpAndTune,
        app.aaps.core.ui.R.drawable.ic_actions_profileswitch
    )
    private val customActionClearBolusBlock = CustomAction(
        R.string.medtronic_custom_action_clear_bolus_block, MedtronicCustomActionType.ClearBolusBlock, app.aaps.core.ui.R.drawable.ic_actions_profileswitch, false
    )
    private val customActionResetRLConfig = CustomAction(
        R.string.medtronic_custom_action_reset_rileylink, MedtronicCustomActionType.ResetRileyLinkConfiguration, app.aaps.core.ui.R.drawable.ic_actions_profileswitch, true
    )

    override fun getCustomActions(): List<CustomAction>? {
        if (customActions == null) {
            customActions = listOf(
                customActionWakeUpAndTune,  //
                customActionClearBolusBlock,  //
                customActionResetRLConfig
            )
        }
        return customActions
    }

    override fun executeCustomAction(customActionType: CustomActionType) {
        when (customActionType as? MedtronicCustomActionType) {
            MedtronicCustomActionType.WakeUpAndTune               -> {
                if (rileyLinkMedtronicService?.verifyConfiguration() == true) {
                    serviceTaskExecutor.startTask(wakeAndTuneTaskProvider.get())
                } else {
                    uiInteraction.runAlarm(rh.gs(R.string.medtronic_error_operation_not_possible_no_configuration), rh.gs(R.string.medtronic_warning), app.aaps.core.ui.R.raw.boluserror)
                }
            }

            MedtronicCustomActionType.ClearBolusBlock             -> {
                busyTimestamps.clear()
                customActionClearBolusBlock.isEnabled = false
                refreshCustomActionsList()
            }

            MedtronicCustomActionType.ResetRileyLinkConfiguration -> {
                serviceTaskExecutor.startTask(resetRileyLinkConfigurationTaskProvider.get())
            }

            null                                                  -> { // do nothing

            }
        }
    }

    override fun timezoneOrDSTChanged(timeChangeType: TimeChangeType) {
        super<PumpPluginAbstract>.timezoneOrDSTChanged(timeChangeType)
    }

    override fun setNeutralTempAtFullHour(): Boolean {
        return preferences.get(MedtronicBooleanPreferenceKey.SetNeutralTemp)
    }

    @Suppress("SameParameterValue")
    private fun setEnableCustomAction(customAction: MedtronicCustomActionType, isEnabled: Boolean) {
        if (customAction === MedtronicCustomActionType.ClearBolusBlock) {
            customActionClearBolusBlock.isEnabled = isEnabled
        } else if (customAction === MedtronicCustomActionType.ResetRileyLinkConfiguration) {
            customActionResetRLConfig.isEnabled = isEnabled
        }
        refreshCustomActionsList()
    }

    companion object {

        internal fun queueBusyStatusRes(
            pending: MedtronicPendingBolusConfirmation?,
            bolusProgressRunning: Boolean,
            now: Long
        ): Int = when {
            pending?.blocksAdditionalInsulin == true -> R.string.medtronic_queue_waiting_confirmation
            bolusProgressRunning || pending?.deliveryWindowActiveAt(now) == true -> R.string.medtronic_queue_waiting_delivery
            else -> R.string.medtronic_queue_busy
        }

        private const val TREATMENT_REQUEST_MAX_AGE_MS = 60_000L
        private const val BOLUS_CANCEL_POLL_INTERVAL_MS = 100L
        private const val MEDTRONIC_CANCELLED_DIALOG_DISMISS_MS = 3_000L
        private const val TBR_READ_BACK_TOLERANCE_MINUTES = 2
        private const val TBR_RATE_COMPARISON_EPSILON = 0.0001
        private const val MEDTRONIC_BOLUS_SAFETY_SECONDS_PER_UNIT = 42.0
        private const val HISTORY_STANDARD_REFRESH_MINUTES = 5
        private const val HISTORY_CONFIRMATION_REFRESH_MINUTES = 1
        private const val HISTORY_BACKOFF_REFRESH_MINUTES = 30
        private const val HISTORY_BACKOFF_FAILURE_THRESHOLD = 3
        private const val BACKGROUND_FAILURE_RETRY_MS = 60_000L
        private val BACKGROUND_FAILURE_RETRY_DELAYS_MS = longArrayOf(60_000L, 120_000L, 300_000L, 900_000L)
        private const val STARTUP_HISTORY_RETRY_MS = 60_000L
        private const val HISTORY_STARTUP_RETRY_MINUTES = 1
        private const val HISTORY_RECOVERY_AFTER_VERIFIED_COMMUNICATION_DELAY_MS = 30_000L
        private const val MEDTRONIC_TBR_RECONCILIATION_LOOKBACK_MS = 24 * 60 * 60_000L

        internal fun bolusRequestExpiresAt(deliverAtTheLatest: Long, requestTimestamp: Long): Long =
            (if (deliverAtTheLatest > 0L) deliverAtTheLatest else requestTimestamp) + TREATMENT_REQUEST_MAX_AGE_MS

        internal fun isBolusRequestExpired(deliverAtTheLatest: Long, requestTimestamp: Long, now: Long): Boolean {
            val expiresAt = bolusRequestExpiresAt(deliverAtTheLatest, requestTimestamp)
            // CommandSMBBolus defines deliverAtTheLatest as the start of a one-minute SMB
            // validity window. Keep the existing manual-bolus boundary unchanged.
            return if (deliverAtTheLatest > 0L) now >= expiresAt else now > expiresAt
        }

        internal fun shouldAbortTreatmentWakeProbe(requestExpired: Boolean, cancellationRequested: Boolean): Boolean =
            requestExpired || cancellationRequested

        private val PRIORITY_TREATMENT_COMMANDS = setOf(
            Command.CommandType.BOLUS,
            Command.CommandType.SMB_BOLUS,
            Command.CommandType.TEMPBASAL,
            Command.CommandType.BASAL_PROFILE
        )
        private val BACKGROUND_REFRESH_ORDER = listOf(
            PumpDataRefreshType.PumpHistory,
            PumpDataRefreshType.RemainingInsulin,
            PumpDataRefreshType.BatteryStatus,
            PumpDataRefreshType.PumpTime,
            PumpDataRefreshType.Configuration
        )
        private const val HISTORY_INCREMENTAL_OVERLAP_MINUTES = 35
        private const val HISTORY_INITIAL_LOOKBACK_MINUTES = 36 * 60
        private const val HISTORY_DISPLAY_CACHE_REBUILD_MINUTES = 24 * 60

        internal fun historyRefreshDelayMinutes(attentionFailureStreak: Int, priorityConfirmation: Boolean): Int = when {
            priorityConfirmation -> HISTORY_CONFIRMATION_REFRESH_MINUTES
            attentionFailureStreak >= HISTORY_BACKOFF_FAILURE_THRESHOLD -> HISTORY_BACKOFF_REFRESH_MINUTES
            else -> HISTORY_STANDARD_REFRESH_MINUTES
        }

        internal fun pendingBolusHistoryRetryAt(now: Long, historyAbsenceCanResolveAt: Long): Long =
            minOf(now + HISTORY_CONFIRMATION_REFRESH_MINUTES * 60_000L, historyAbsenceCanResolveAt)

        internal fun backgroundFailureRetryDelayMs(consecutiveFailures: Int): Long =
            BACKGROUND_FAILURE_RETRY_DELAYS_MS[(consecutiveFailures.coerceAtLeast(1) - 1).coerceAtMost(BACKGROUND_FAILURE_RETRY_DELAYS_MS.lastIndex)]

        internal fun immediateHistoryRefreshDeadline(now: Long): Long = (now - 1L).coerceAtLeast(1L)

        internal fun historyRecoveryDeadlineAfterVerifiedCommunication(
            attentionFailureStreak: Int,
            lastRequestedFailureStreak: Int,
            currentHistoryDeadline: Long?,
            proposedDeadline: Long
        ): Long? = proposedDeadline.takeIf {
            attentionFailureStreak > 0 &&
                attentionFailureStreak != lastRequestedFailureStreak &&
                (currentHistoryDeadline == null || currentHistoryDeadline > proposedDeadline)
        }

        internal fun shouldRequestImmediateHistoryAfterAcknowledgedBolus(
            localBolusRecorded: Boolean,
            durableGuardCleared: Boolean
        ): Boolean = !localBolusRecorded || !durableGuardCleared

        internal fun overlappingTbrDurationCorrections(
            records: List<TB>,
            pumpType: PumpType,
            pumpSerial: String
        ): List<Pair<TB, Long>> = records
            .asSequence()
            .filter { record ->
                record.isValid &&
                    record.ids.pumpType == pumpType &&
                    record.ids.pumpSerial == pumpSerial
            }
            .sortedBy(TB::timestamp)
            .windowed(size = 2, step = 1, partialWindows = false)
            .mapNotNull { (current, next) ->
                val correctedDuration = next.timestamp - current.timestamp
                if (correctedDuration in 1L until current.duration) current to correctedDuration else null
            }
            .toList()

        internal fun historyStartupLookbackMinutes(hasPersistedCheckpoint: Boolean, hasDisplayCache: Boolean): Int = when {
            !hasPersistedCheckpoint -> HISTORY_INITIAL_LOOKBACK_MINUTES
            !hasDisplayCache        -> HISTORY_DISPLAY_CACHE_REBUILD_MINUTES
            else                    -> HISTORY_INCREMENTAL_OVERLAP_MINUTES
        }

        internal fun shouldResetHistoryNamespace(
            storedSerial: String,
            configuredSerial: String,
            hasLegacyState: Boolean
        ): Boolean = configuredSerial.isNotBlank() &&
            storedSerial != configuredSerial &&
            (storedSerial.isNotBlank() || hasLegacyState)

        internal data class BolusDeliveryEstimate(val deliveredUnits: Double, val remainingUnits: Double)

        internal fun estimatedBolusProgressDurationMs(requestedUnits: Double): Long =
            estimatedBolusSafetyDurationMs(requestedUnits)

        internal fun estimatedBolusSafetyDurationMs(requestedUnits: Double): Long =
            (requestedUnits * MEDTRONIC_BOLUS_SAFETY_SECONDS_PER_UNIT * 1000.0).toLong().coerceAtLeast(1000L)

        internal fun estimatedBolusProgressEndAtMs(payloadSendStartedAtMs: Long, requestedUnits: Double): Long =
            payloadSendStartedAtMs + estimatedBolusProgressDurationMs(requestedUnits)

        internal fun estimatedBolusSafetyEndAtMs(payloadSendStartedAtMs: Long, requestedUnits: Double): Long =
            payloadSendStartedAtMs + estimatedBolusSafetyDurationMs(requestedUnits)

        internal fun estimateBolusDelivery(requestedUnits: Double, elapsedMs: Long, durationMs: Long): BolusDeliveryEstimate {
            val target = requestedUnits.coerceAtLeast(0.0)
            if (durationMs <= 0L || target == 0.0) return BolusDeliveryEstimate(0.0, target)
            val elapsed = elapsedMs.coerceIn(0L, durationMs)
            val delivered = (target * elapsed.toDouble() / durationMs.toDouble()).coerceIn(0.0, target)
            return BolusDeliveryEstimate(delivered, (target - delivered).coerceAtLeast(0.0))
        }

        internal fun effectiveTbrRate(tbr: TempBasalPair, programmedBasalRate: Double): Double = when {
            tbr.durationMinutes <= 0 -> programmedBasalRate
            tbr.isPercent            -> programmedBasalRate * tbr.insulinRate / 100.0
            else                     -> tbr.insulinRate
        }

        internal fun isInsulinReducingTbr(
            requestedRate: Double,
            requestedDurationMinutes: Int,
            currentTbr: TempBasalPair,
            programmedBasalRate: Double
        ): Boolean = requestedDurationMinutes > 0 &&
            requestedRate <= effectiveTbrRate(currentTbr, programmedBasalRate) + TBR_RATE_COMPARISON_EPSILON

        internal fun isTbrCancellationInsulinReducing(currentTbr: TempBasalPair, programmedBasalRate: Double): Boolean =
            programmedBasalRate > 0.0 &&
                programmedBasalRate <= effectiveTbrRate(currentTbr, programmedBasalRate) + TBR_RATE_COMPARISON_EPSILON

        internal fun isPumpClockDifferenceAcceptable(timeDifferenceSeconds: Int): Boolean =
            kotlin.math.abs(timeDifferenceSeconds) <= 20

        internal fun shouldCheckActivePumpIdentity(lastCheckedSerial: String?, configuredSerial: String): Boolean =
            configuredSerial.isNotBlank() && configuredSerial != "000000" && lastCheckedSerial != configuredSerial

        internal fun backgroundRefreshTypesDue(
            schedule: Map<out PumpDataRefreshType?, Long?>,
            now: Long
        ): List<PumpDataRefreshType> = BACKGROUND_REFRESH_ORDER.filter { refreshType ->
            schedule[refreshType]?.let { it > 0L && now > it } == true
        }

        val pumpFreqValues = arrayOf<CharSequence>(RileyLinkTargetFrequency.MedtronicUS.key!!, RileyLinkTargetFrequency.MedtronicWorldWide.key!!)
        val encodingValues = arrayOf<CharSequence>(RileyLinkEncodingType.FourByteSixByteLocal.key!!, RileyLinkEncodingType.FourByteSixByteRileyLink.key!!)
        val batteryValues = mutableListOf<CharSequence>().also { list -> BatteryType.entries.forEach { list.add(it.key) } }.toTypedArray()
    }

    private val pumpFreqEntries = arrayOf<CharSequence>(rh.gs(RileyLinkTargetFrequency.MedtronicUS.friendlyName!!), rh.gs(RileyLinkTargetFrequency.MedtronicWorldWide.friendlyName!!))

    override fun addPreferenceScreen(preferenceManager: PreferenceManager, parent: PreferenceScreen, context: Context, requiredKey: String?) {
        if (requiredKey != null) return

        val batteryEntries = mutableListOf<CharSequence>().also { list -> BatteryType.entries.forEach { list.add(rh.gs(it.friendlyName)) } }.toTypedArray()
        val encodingEntries = arrayOf<CharSequence>(rh.gs(RileyLinkEncodingType.FourByteSixByteLocal.friendlyName!!), rh.gs(RileyLinkEncodingType.FourByteSixByteRileyLink.friendlyName!!))

        val pumpTypeEntries = arrayOf<CharSequence>(
            "Other (unsupported)",
            "512",
            "712",
            "515",
            "715",
            "522",
            "722",
            "523 (Fw 2.4A or lower)",
            "723 (Fw 2.4A or lower)",
            "554 (EU Fw. <= 2.6A)",
            "754 (EU Fw. <= 2.6A)",
            "554 (CA Fw. <= 2.7A)",
            "754 (CA Fw. <= 2.7A)"
        )

        val bolusDelayEntries = arrayOf<CharSequence>(rh.gs(R.string.medtronic_pump_bolus_delay_none), "5", "10", "15")
        val bolusDelayValues = arrayOf<CharSequence>("0", "5", "10", "15")

        val category = PreferenceCategory(context)
        parent.addPreference(category)
        category.apply {
            key = "medtronic_settings"
            title = rh.gs(R.string.medtronic_name)
            initialExpandedChildrenCount = 0
            addPreference(
                AdaptiveStringPreference(
                    ctx = context, stringKey = MedtronicStringPreferenceKey.Serial, title = R.string.medtronic_serial_number,
                    validatorParams = DefaultEditTextValidator.Parameters(
                        testType = EditTextValidator.TEST_REGEXP,
                        customRegexp = rh.gs(R.string.sixdigitnumber),
                        testErrorString = rh.gs(app.aaps.core.validators.R.string.error_mustbe6digitnumber)
                    )
                )
            )
            addPreference(
                AdaptiveListPreference(
                    ctx = context,
                    stringKey = MedtronicStringPreferenceKey.PumpType,
                    title = R.string.medtronic_pump_type,
                    entries = pumpTypeEntries,
                    entryValues = pumpTypeEntries
                )
            )
            addPreference(
                AdaptiveListPreference(
                    ctx = context,
                    stringKey = MedtronicStringPreferenceKey.PumpFrequency,
                    title = R.string.medtronic_pump_frequency,
                    entries = pumpFreqEntries,
                    entryValues = pumpFreqValues
                )
            )
            addPreference(AdaptiveIntPreference(ctx = context, intKey = MedtronicIntPreferenceKey.MaxBasal, title = R.string.medtronic_pump_max_basal))
            addPreference(AdaptiveIntPreference(ctx = context, intKey = MedtronicIntPreferenceKey.MaxBolus, title = R.string.medtronic_pump_max_bolus))
            addPreference(
                AdaptiveListIntPreference(
                    ctx = context,
                    intKey = MedtronicIntPreferenceKey.BolusDelay,
                    title = R.string.medtronic_pump_bolus_delay,
                    entries = bolusDelayEntries,
                    entryValues = bolusDelayValues
                )
            )
            addPreference(
                AdaptiveListPreference(
                    ctx = context,
                    stringKey = RileyLinkStringPreferenceKey.Encoding,
                    title = R.string.medtronic_pump_encoding,
                    summary = R.string.medtronic_pump_encoding_summary,
                    entries = encodingEntries,
                    entryValues = encodingValues
                )
            )
            addPreference(
                AdaptiveListPreference(
                    ctx = context,
                    stringKey = MedtronicStringPreferenceKey.BatteryType,
                    title = R.string.medtronic_pump_battery_select,
                    entries = batteryEntries,
                    entryValues = batteryValues
                )
            )
            addPreference(
                AdaptiveIntentPreference(
                    ctx = context, intentKey = RileyLinkIntentPreferenceKey.MacAddressSelector, title = app.aaps.pump.common.hw.rileylink.R.string.rileylink_configuration,
                    intent = Intent(context, RileyLinkBLEConfigActivity::class.java)
                )
            )
            addPreference(
                AdaptiveSwitchPreference(
                    ctx = context,
                    booleanKey = RileylinkBooleanPreferenceKey.OrangeUseScanning,
                    title = app.aaps.pump.common.hw.rileylink.R.string.orange_use_scanning_level,
                    summary = app.aaps.pump.common.hw.rileylink.R.string.orange_use_scanning_level_summary
                )
            )
            addPreference(
                AdaptiveSwitchPreference(
                    ctx = context,
                    booleanKey = RileylinkBooleanPreferenceKey.ShowReportedBatteryLevel,
                    title = app.aaps.pump.common.hw.rileylink.R.string.riley_link_show_battery_level,
                    summary = app.aaps.pump.common.hw.rileylink.R.string.riley_link_show_battery_level_summary
                )
            )
            addPreference(AdaptiveSwitchPreference(ctx = context, booleanKey = MedtronicBooleanPreferenceKey.SetNeutralTemp, title = R.string.set_neutral_temps_title, summary = R.string.set_neutral_temps_summary))
        }
    }


    fun getPumpCommandForRefresh(pumpDataRefreshType: PumpDataRefreshType, medtronicDeviceType: MedtronicDeviceType) : MedtronicCommandType? {
        return when (pumpDataRefreshType) {
            PumpDataRefreshType.Configuration    -> MedtronicCommandType.getSettings(medtronicDeviceType)
            PumpDataRefreshType.RemainingInsulin -> MedtronicCommandType.GetRemainingInsulin
            PumpDataRefreshType.BatteryStatus    -> MedtronicCommandType.GetBatteryStatus
            PumpDataRefreshType.PumpTime         -> MedtronicCommandType.GetRealTimeClock
            else
                                                 -> null
        }
    }


    override fun getRefreshTime(pumpDataRefreshType: PumpDataRefreshType): Int {
        return (
            when(pumpDataRefreshType) {
                PumpDataRefreshType.PumpHistory      -> 5
                PumpDataRefreshType.RemainingInsulin -> {
                    val remaining = medtronicPumpStatus.reservoirRemainingUnits
                    if (remaining > 50) 4 * 60 else if (remaining > 20) 60 else 15
                }
                PumpDataRefreshType.BatteryStatus    -> 55
                PumpDataRefreshType.PumpTime         -> 300
                PumpDataRefreshType.Configuration    -> 0
                else                                 -> -1
            })
    }
}
