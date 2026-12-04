package app.aaps.pump.medtronic.comm

import android.os.SystemClock
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.defs.PumpDeviceState
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.utils.DateTimeUtil
import app.aaps.core.utils.pump.ByteUtil
import app.aaps.pump.common.hw.rileylink.RileyLinkCommunicationManager
import app.aaps.pump.common.hw.rileylink.RileyLinkUtil
import app.aaps.pump.common.hw.rileylink.shouldStartAutomaticTuneUp
import app.aaps.pump.common.hw.rileylink.ble.RFSpy
import app.aaps.pump.common.hw.rileylink.ble.RileyLinkCommunicationException
import app.aaps.pump.common.hw.rileylink.ble.data.RadioPacket
import app.aaps.pump.common.hw.rileylink.ble.data.RadioResponse
import app.aaps.pump.common.hw.rileylink.ble.defs.RLMessageType
import app.aaps.pump.common.hw.rileylink.keys.RileyLinkLongKey
import app.aaps.pump.common.hw.rileylink.service.RileyLinkServiceData
import app.aaps.pump.common.hw.rileylink.service.tasks.ServiceTaskExecutor
import app.aaps.pump.common.hw.rileylink.service.tasks.WakeAndTuneTask
import app.aaps.pump.medtronic.MedtronicPumpPlugin
import app.aaps.pump.medtronic.comm.history.RawHistoryPage
import app.aaps.pump.medtronic.comm.history.pump.MedtronicPumpHistoryDecoder
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntry
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryReadFailure
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryResult
import app.aaps.pump.medtronic.comm.message.CarelinkLongMessageBody
import app.aaps.pump.medtronic.comm.message.CarelinkShortMessageBody
import app.aaps.pump.medtronic.comm.message.GetHistoryPageCarelinkMessageBody
import app.aaps.pump.medtronic.comm.message.MessageBody
import app.aaps.pump.medtronic.comm.message.PacketType
import app.aaps.pump.medtronic.comm.message.PumpAckMessageBody
import app.aaps.pump.medtronic.comm.message.PumpMessage
import app.aaps.pump.medtronic.data.dto.BasalProfile
import app.aaps.pump.medtronic.data.dto.BatteryStatusDTO
import app.aaps.pump.medtronic.data.dto.ClockDTO
import app.aaps.pump.medtronic.data.dto.PumpSettingDTO
import app.aaps.pump.medtronic.data.dto.TempBasalPair
import app.aaps.pump.medtronic.defs.MedtronicCommandType
import app.aaps.pump.medtronic.defs.MedtronicCommandType.Companion.getSettings
import app.aaps.pump.medtronic.defs.MedtronicDeviceType
import app.aaps.pump.medtronic.driver.MedtronicPumpStatus
import app.aaps.pump.medtronic.util.MedtronicUtil
import app.aaps.pump.medtronic.util.MedtronicUtil.Companion.createByteArray
import app.aaps.pump.medtronic.util.MedtronicUtil.Companion.getByteArrayFromUnsignedShort
import org.joda.time.LocalDateTime
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * Original file created by geoff on 5/30/16.
 *
 *
 * Split into 2 implementations, so that we can split it by target device. - Andy
 * This was mostly rewritten from Original version, and lots of commands and
 * functionality added.
 */
@Singleton
class MedtronicCommunicationManager @Inject constructor(
    private val medtronicPumpStatus: MedtronicPumpStatus,
    private val medtronicPumpPlugin: MedtronicPumpPlugin,
    private val medtronicConverter: MedtronicConverter,
    private val medtronicUtil: MedtronicUtil,
    private val medtronicPumpHistoryDecoder: MedtronicPumpHistoryDecoder,
    aapsLogger: AAPSLogger,
    preferences: Preferences,
    rileyLinkServiceData: RileyLinkServiceData,
    serviceTaskExecutor: ServiceTaskExecutor,
    rfspy: RFSpy,
    activePlugin: ActivePlugin,
    rileyLinkUtil: RileyLinkUtil,
    wakeAndTuneTaskProvider: Provider<WakeAndTuneTask>,
    radioResponseProvider: Provider<RadioResponse>
) : RileyLinkCommunicationManager<PumpMessage>(
    aapsLogger, preferences, rileyLinkServiceData, serviceTaskExecutor, rfspy, activePlugin, rileyLinkUtil, wakeAndTuneTaskProvider, radioResponseProvider
) {

    companion object {

        private const val MAX_COMMAND_TRIES = 3
        private const val MAX_UNEXPECTED_RESPONSE_RETRIES = 1
        private const val LEGACY_HISTORY_PAGES = 31
        private const val MODERN_HISTORY_PAGES = 16
        private const val HISTORY_FRAMES_PER_PAGE = 16
        private const val HISTORY_PAGE_LENGTH = 1024
        private const val HISTORY_PAGE_ATTEMPTS = 2
        private const val HISTORY_FRAME_RESPONSE_ATTEMPTS = 3
        // Match the proven 3.3.x history handshake. OrangeLink may deliver the
        // history attention ACK later than normal status responses; repeating a
        // 500 ms radio window causes the command to be abandoned too early.
        private const val HISTORY_RESPONSE_TIMEOUT_MS = 4_000
        private const val HISTORY_RF_RETRY_COUNT = 0
        private const val ORANGE_712_HISTORY_WAKE_PROBE_ATTEMPTS = 2
        private const val DEFAULT_TIMEOUT = 2000
        private const val TREATMENT_READ_INITIAL_TIMEOUT_MS = 4_000
        private const val RILEYLINK_TIMEOUT: Long = 15 * 60 * 1000L // 15 min
        private const val RECENT_VERIFIED_COMMUNICATION_MS = 15_000L
        private const val ORANGE_FIRST_PROBE_TIMEOUT_MS = 8_000
        private const val FULL_PROBE_TIMEOUT_MS = 25_000
        private const val STARTUP_QUICK_PROBE_FRESH_MS = 45_000L
        private const val STARTUP_QUICK_PROBE_TIMEOUT_MS = 800
        private const val STARTUP_RETRY_DELAY_MS = 300L
        private const val STANDARD_RETRY_DELAY_MS = 1_000L

        /** Reserve the transport response allowance before budgeting radio receive time. */
        internal fun bolusWakeProbeTimeoutMs(remainingMillis: Long): Int? =
            (remainingMillis - 7_500L).coerceAtMost(2_000L).takeIf { it >= 500L }?.toInt()

        internal fun wakeProbeTimeoutMs(isOrangeLink: Boolean, retry: Int): Int =
            if (isOrangeLink && retry == 0) ORANGE_FIRST_PROBE_TIMEOUT_MS else FULL_PROBE_TIMEOUT_MS

        internal fun shouldUseStartupQuickProbe(
            isOrangeLink: Boolean,
            pumpModel: MedtronicDeviceType,
            lastVerifiedCommunication: Long,
            now: Long
        ): Boolean {
            if (!isOrangeLink || pumpModel !== MedtronicDeviceType.Medtronic_712 || lastVerifiedCommunication <= 0L) return false
            return now - lastVerifiedCommunication in 0L..STARTUP_QUICK_PROBE_FRESH_MS
        }

        internal fun startupRetryDelayMs(isOrangeLink: Boolean, pumpModel: MedtronicDeviceType): Long =
            if (isOrangeLink && pumpModel === MedtronicDeviceType.Medtronic_712) STARTUP_RETRY_DELAY_MS else STANDARD_RETRY_DELAY_MS

        internal fun historyRepeatedWakeProbeAttempts(isOrangeLink: Boolean, pumpModel: MedtronicDeviceType): Int =
            if (isOrangeLink && pumpModel === MedtronicDeviceType.Medtronic_712) ORANGE_712_HISTORY_WAKE_PROBE_ATTEMPTS else 0

        internal fun historyPageLimit(model: MedtronicDeviceType): Int =
            if (model === MedtronicDeviceType.Medtronic_512 || model === MedtronicDeviceType.Medtronic_712) LEGACY_HISTORY_PAGES else MODERN_HISTORY_PAGES

        internal fun canFinishAtHistoryPageBoundary(
            pageNumber: Int,
            failure: PumpHistoryReadFailure,
            hasValidEntries: Boolean
        ): Boolean = pageNumber > 0 &&
            failure === PumpHistoryReadFailure.NoMoreHistoryPages &&
            hasValidEntries

        internal fun shouldRestartHistoryPage(failure: PumpHistoryReadFailure): Boolean =
            failure === PumpHistoryReadFailure.FrameTimeout ||
                failure === PumpHistoryReadFailure.FrameMismatch ||
                failure === PumpHistoryReadFailure.ShortPage ||
                failure === PumpHistoryReadFailure.Checksum

        internal fun responseMatchesRequest(requested: MedtronicCommandType, received: MedtronicCommandType?): Boolean =
            received === requested

        internal fun responseAddressMatches(expected: ByteArray?, received: ByteArray?): Boolean =
            expected != null && received != null && expected.contentEquals(received)

        internal fun minimumPayloadLength(commandType: MedtronicCommandType, pumpModel: MedtronicDeviceType): Int =
            when (commandType) {
                MedtronicCommandType.PumpModel            -> 4
                MedtronicCommandType.GetRealTimeClock     -> 7
                MedtronicCommandType.GetBatteryStatus     -> 1
                MedtronicCommandType.GetRemainingInsulin  -> if (pumpModel.bolusStrokes == 40) 4 else 2
                // Legacy x12 pumps may return either the 5-byte or 6-byte TBR form; both are
                // explicitly decoded by getTemporaryBasal(). Rejecting the valid 5-byte form can
                // turn a safety zero-temp into a false communication failure.
                MedtronicCommandType.ReadTemporaryBasal   -> 5
                else                                      -> commandType.expectedLength
            }

        internal fun isBatteryPayloadPlausible(rawContent: ByteArray): Boolean {
            if (rawContent.isEmpty() || ByteUtil.asUINT8(rawContent[0]) !in 0..2) return false
            if (rawContent.size == 1) return true
            val voltage =
                if (rawContent.size == 2) ByteUtil.asUINT8(rawContent[1]) / 100.0
                else ByteUtil.toInt(rawContent[1], rawContent[2]) / 100.0
            return voltage in 0.5..2.0
        }

        internal fun isReservoirValuePlausible(value: Double, configuredCapacity: Int): Boolean {
            val maximum = configuredCapacity.takeIf { it > 0 }?.toDouble() ?: 300.0
            return value.isFinite() && value in 0.0..maximum
        }

        internal fun shouldGrantUnexpectedResponseRetry(retriesAlreadyGranted: Int): Boolean =
            retriesAlreadyGranted < MAX_UNEXPECTED_RESPONSE_RETRIES

        internal fun shouldRetryHistoryFrameResponse(attemptsUsed: Int): Boolean =
            attemptsUsed < HISTORY_FRAME_RESPONSE_ATTEMPTS

    }

    var errorResponse: String? = null
        private set
    private val debugSetCommands = false
    private var doWakeUpBeforeCommand = true
    @Volatile var lastHistoryReadFailure: PumpHistoryReadFailure? = null
        private set
    @Volatile var consecutiveHistoryAttentionFailures: Int = 0
        private set

    private data class HistoryCommandAttempt(val response: PumpMessage? = null, val failure: PumpHistoryReadFailure? = null)
    private data class HistoryPageAttempt(val page: RawHistoryPage? = null, val failure: PumpHistoryReadFailure? = null)
    private data class FramedWriteAttempt(val acknowledged: Boolean, val payloadStarted: Boolean)

    @Inject
    fun onInit() {
        // we can't do this in the constructor, as sp only gets injected after the constructor has returned
        medtronicPumpStatus.previousConnection = preferences.get(RileyLinkLongKey.LastGoodDeviceCommunicationTime)
    }

    override fun createResponseMessage(payload: ByteArray): PumpMessage {
        return PumpMessage(aapsLogger, payload).also { response ->
            val expectedAddress = rileyLinkServiceData.pumpIDBytes
            val addressMatches = response.address != null && expectedAddress.contentEquals(response.address)
            if (!response.isValid() || !addressMatches || response.commandType === MedtronicCommandType.InvalidCommand) {
                aapsLogger.warn(
                    LTag.PUMPCOMM,
                    "MedtronicResponseDiagnostic ${response.diagnosticSummary(expectedAddress)}"
                )
            }
        }
    }

    override fun setPumpDeviceState(pumpDeviceState: PumpDeviceState) {
        medtronicPumpStatus.pumpDeviceState = pumpDeviceState
    }

    fun setDoWakeUpBeforeCommand(doWakeUp: Boolean) {
        doWakeUpBeforeCommand = doWakeUp
    }

    override fun isDeviceReachable(): Boolean {
        return isDeviceReachable(false)
    }

    fun isDeviceReachable(abortRequested: () -> Boolean, remainingWakeMillis: (() -> Long)? = null): Boolean =
        isDeviceReachable(canPreventTuneUp = false, startupProbe = false, abortRequested = abortRequested,
            treatmentProbe = true, remainingWakeMillis = remainingWakeMillis)

    /**
     * We do actual wakeUp and compare PumpModel with currently selected one. If returned model is
     * not Unknown, pump is reachable.
     *
     * @return
     */
    private fun isDeviceReachable(
        canPreventTuneUp: Boolean,
        startupProbe: Boolean = false,
        abortRequested: () -> Boolean = { false },
        treatmentProbe: Boolean = false,
        remainingWakeMillis: (() -> Long)? = null
    ): Boolean {
        if (abortRequested()) {
            aapsLogger.info(LTag.PUMPCOMM, "Medtronic wake probe aborted before first attempt")
            return false
        }
        if (treatmentProbe && (remainingWakeMillis == null || remainingWakeMillis() >= 8_300L) && quickTreatmentProbe()) return true
        if (abortRequested()) return false
        val state = medtronicPumpStatus.pumpDeviceState
        if (state !== PumpDeviceState.PumpUnreachable) medtronicPumpStatus.pumpDeviceState = PumpDeviceState.WakingUp
        val use712OrangeStartupPolicy =
            startupProbe && rileyLinkServiceData.isOrange && medtronicPumpStatus.medtronicDeviceType === MedtronicDeviceType.Medtronic_712
        if (
            use712OrangeStartupPolicy && shouldUseStartupQuickProbe(
                isOrangeLink = true,
                pumpModel = medtronicPumpStatus.medtronicDeviceType,
                lastVerifiedCommunication = medtronicPumpStatus.lastConnection,
                now = System.currentTimeMillis()
            )
        ) {
            val startedAt = SystemClock.elapsedRealtime()
            val connected = connectToDevice(STARTUP_QUICK_PROBE_TIMEOUT_MS, repeatCount = 0)
            aapsLogger.info(
                LTag.PUMPCOMM,
                "MedtronicStartupTiming stage=recent_quick_probe repeatCount=0 timeoutMs=$STARTUP_QUICK_PROBE_TIMEOUT_MS elapsedMs=${SystemClock.elapsedRealtime() - startedAt} outcome=${if (connected) "ack" else "fallback_full_wake"}"
            )
            if (connected) return true
        }
        val retryDelayMs =
            if (use712OrangeStartupPolicy) startupRetryDelayMs(true, medtronicPumpStatus.medtronicDeviceType)
            else STANDARD_RETRY_DELAY_MS
        val maxAttempts = if (remainingWakeMillis != null) 2 else 5
        for (retry in 0 until maxAttempts) {
            if (abortRequested()) {
                medtronicPumpStatus.pumpDeviceState = state
                aapsLogger.info(LTag.PUMPCOMM, "Medtronic wake probe aborted before attempt=${retry + 1}")
                return false
            }
            val startedAt = SystemClock.elapsedRealtime()
            val timeoutMs = if (remainingWakeMillis != null) {
                bolusWakeProbeTimeoutMs(remainingWakeMillis()) ?: break
            } else wakeProbeTimeoutMs(retry)
            aapsLogger.debug(LTag.PUMPCOMM, "isDeviceReachable. Waking pump... " + if (retry != 0) " (retry $retry)" else "")
            val connected = connectToDevice(timeoutMs, repeatCount = 200)
            aapsLogger.info(
                LTag.PUMPCOMM,
                "MedtronicBolusTiming stage=wake_probe attempt=${retry + 1} timeoutMs=$timeoutMs elapsedMs=${SystemClock.elapsedRealtime() - startedAt} outcome=${if (connected) "ack" else "no_response"}"
            )
            if (connected) return true
            if (abortRequested()) {
                medtronicPumpStatus.pumpDeviceState = state
                aapsLogger.info(LTag.PUMPCOMM, "Medtronic wake probe aborted after attempt=${retry + 1}")
                return false
            }
            if (retry + 1 < maxAttempts) {
                val delayMs = if (remainingWakeMillis != null) minOf(300L, remainingWakeMillis().coerceAtLeast(0L)) else retryDelayMs
                SystemClock.sleep(delayMs)
            }
        }
        if (state !== PumpDeviceState.PumpUnreachable) medtronicPumpStatus.pumpDeviceState = PumpDeviceState.PumpUnreachable
        if (!canPreventTuneUp && shouldStartAutomaticTuneUp(rileyLinkServiceData.targetDevice.tuneUpEnabled, rileyLinkServiceData.isOrange)) {
            val diff = System.currentTimeMillis() - medtronicPumpStatus.lastConnection
            if (diff > RILEYLINK_TIMEOUT) {
                serviceTaskExecutor.startTask(wakeAndTuneTaskProvider.get())
            }
        }
        return false
    }

    /** Read-only exchange; a successful reply must still match the configured pump. */
    fun quickTreatmentProbe(): Boolean {
        val startedAt = SystemClock.elapsedRealtime()
        val connected = try {
            connectToDevice(STARTUP_QUICK_PROBE_TIMEOUT_MS, repeatCount = 0)
        } catch (exception: RileyLinkCommunicationException) {
            aapsLogger.warn(LTag.PUMPCOMM, "Read-only treatment probe failed: ${exception.message}")
            false
        }
        aapsLogger.info(LTag.PUMPCOMM,
            "MedtronicBolusTiming stage=treatment_quick_probe elapsedMs=${SystemClock.elapsedRealtime() - startedAt} outcome=${if (connected) "verified" else "fallback_full_wake"}")
        return connected
    }

    internal fun wakeProbeTimeoutMs(retry: Int): Int =
        wakeProbeTimeoutMs(rileyLinkServiceData.isOrange, retry)

    fun hasRecentVerifiedCommunication(): Boolean =
        medtronicUtil.isModelSet &&
            medtronicPumpStatus.medtronicDeviceType === medtronicUtil.medtronicPumpModel &&
            System.currentTimeMillis() - medtronicPumpStatus.lastConnection in 0..RECENT_VERIFIED_COMMUNICATION_MS

    private fun connectToDevice(timeoutMs: Int, repeatCount: Int): Boolean {
        val state = medtronicPumpStatus.pumpDeviceState

        // check connection
        val pumpMsgContent = createPumpMessageContent(RLMessageType.ReadSimpleData) // simple
        val rfSpyResponse = rfspy.transmitThenReceive(
            RadioPacket(rileyLinkUtil, pumpMsgContent), 0.toByte(), repeatCount.toByte(), 0.toByte(), 0.toByte(), timeoutMs, 0.toByte()
        )
        aapsLogger.info(LTag.PUMPCOMM, "wakeup: raw response is " + ByteUtil.shortHexString(rfSpyResponse?.raw))
        if (rfSpyResponse?.wasTimeout() == true) {
            aapsLogger.error(LTag.PUMPCOMM, "isDeviceReachable. Failed to find pump (timeout).")
        } else if (rfSpyResponse?.looksLikeRadioPacket() == true) {
            try {
                // Keep the originating SendAndListen command attached while decoding.
                // Local 4b6b responses require that metadata; constructing RadioResponse
                // directly treats the still-encoded payload as a decoded pump message.
                val radioResponse = rfSpyResponse.getRadioResponse()
                if (radioResponse.isValid()) {
                    val pumpResponse = createResponseMessage(radioResponse.getPayload())
                    if (!pumpResponse.isValid() ||
                        !responseAddressMatches(rileyLinkServiceData.pumpIDBytes, pumpResponse.address) ||
                        !responseMatchesRequest(MedtronicCommandType.PumpModel, pumpResponse.commandType)) {
                        aapsLogger.warn(
                            LTag.PUMPCOMM, String.format(
                                Locale.ENGLISH, "Response is invalid ! [interrupted=%b, timeout=%b]", rfSpyResponse.wasInterrupted(),
                                rfSpyResponse.wasTimeout()
                            )
                        )
                    } else {

                        // radioResponse.rssi;
                        val dataResponse = medtronicConverter.decodeModel(pumpResponse.rawContent)
                        val pumpModel = dataResponse as MedtronicDeviceType?
                        val recognized = pumpModel != null && pumpModel !== MedtronicDeviceType.Unknown_Device
                        val valid = recognized && pumpModel === medtronicPumpStatus.medtronicDeviceType
                        if (!medtronicUtil.isModelSet && valid) {
                            medtronicUtil.medtronicPumpModel = pumpModel
                            medtronicUtil.isModelSet = true
                        }
                        aapsLogger.debug(
                            LTag.PUMPCOMM, String.format(
                                Locale.ENGLISH, "isDeviceReachable. PumpModel is %s - Valid: %b (rssi=%d)", medtronicUtil.medtronicPumpModel, valid,
                                radioResponse.rssi
                            )
                        )
                        if (valid) {
                            if (state === PumpDeviceState.PumpUnreachable)
                                medtronicPumpStatus.pumpDeviceState = PumpDeviceState.WakingUp
                            else
                                medtronicPumpStatus.pumpDeviceState = PumpDeviceState.Sleeping
                            rememberLastGoodDeviceCommunicationTime()
                            return true
                        } else {
                            if (state !== PumpDeviceState.PumpUnreachable) medtronicPumpStatus.pumpDeviceState = PumpDeviceState.PumpUnreachable
                        }
                    }
                } else {
                    aapsLogger.warn(
                        LTag.PUMPCOMM, "isDeviceReachable. Failed to parse radio response: "
                            + ByteUtil.shortHexString(rfSpyResponse.raw)
                    )
                }
            } catch (_: RileyLinkCommunicationException) {
                aapsLogger.warn(
                    LTag.PUMPCOMM, "isDeviceReachable. Failed to decode radio response: "
                        + ByteUtil.shortHexString(rfSpyResponse.raw)
                )
            }
        } else {
            aapsLogger.warn(LTag.PUMPCOMM, "isDeviceReachable. Unknown response: " + ByteUtil.shortHexString(rfSpyResponse?.raw))
        }
        return false
    }

    override fun tryToConnectToDevice(): Boolean {
        return isDeviceReachable(true)
    }

    override fun tryToConnectToDeviceAtStartup(): Boolean {
        return isDeviceReachable(canPreventTuneUp = true, startupProbe = true)
    }

    private fun runHistoryCommandWithArgs(msg: PumpMessage): HistoryCommandAttempt {
        val shortMessage = makePumpMessage(msg.commandType, CarelinkShortMessageBody(byteArrayOf(0)))
        val shortResponse = try {
            sendAndListen(
                shortMessage,
                HISTORY_RESPONSE_TIMEOUT_MS,
                repeatCount = 0,
                retryCount = HISTORY_RF_RETRY_COUNT
            )
        } catch (exception: RileyLinkCommunicationException) {
            aapsLogger.warn(LTag.PUMPCOMM, "MedtronicHistory stage=attention outcome=timeout error=${exception.message}")
            return HistoryCommandAttempt(failure = PumpHistoryReadFailure.AttentionTimeout)
        }
        if (shortResponse.commandType !== MedtronicCommandType.CommandACK) {
            aapsLogger.warn(LTag.PUMPCOMM, "MedtronicHistory stage=attention outcome=rejected response=${shortResponse.commandType}")
            return HistoryCommandAttempt(failure = PumpHistoryReadFailure.AttentionRejected)
        }

        val response = try {
            sendAndListen(
                msg,
                HISTORY_RESPONSE_TIMEOUT_MS,
                repeatCount = 0,
                retryCount = HISTORY_RF_RETRY_COUNT
            )
        } catch (exception: RileyLinkCommunicationException) {
            aapsLogger.warn(LTag.PUMPCOMM, "MedtronicHistory stage=arguments outcome=timeout error=${exception.message}")
            return HistoryCommandAttempt(failure = PumpHistoryReadFailure.ArgumentsTimeout)
        }
        if (response.commandType === MedtronicCommandType.CommandNAK) {
            aapsLogger.info(LTag.PUMPCOMM, "MedtronicHistory stage=first_frame outcome=no_more_pages")
            return HistoryCommandAttempt(failure = PumpHistoryReadFailure.NoMoreHistoryPages)
        }
        if (response.commandType !== MedtronicCommandType.GetHistoryData || response.messageBody?.txData?.isEmpty() != false) {
            aapsLogger.warn(LTag.PUMPCOMM, "MedtronicHistory stage=first_frame outcome=unexpected response=${response.commandType}")
            return HistoryCommandAttempt(failure = PumpHistoryReadFailure.UnexpectedFirstResponse)
        }
        return HistoryCommandAttempt(response = response)
    }

    private fun forceHistoryRadioWake(): Boolean {
        val repeatedWakeProbeAttempts = historyRepeatedWakeProbeAttempts(
            rileyLinkServiceData.isOrange,
            medtronicPumpStatus.medtronicDeviceType
        )
        if (repeatedWakeProbeAttempts > 0) {
            var pumpVerified = false
            for (attempt in 0 until repeatedWakeProbeAttempts) {
                val startedAt = SystemClock.elapsedRealtime()
                pumpVerified = connectToDevice(ORANGE_FIRST_PROBE_TIMEOUT_MS, repeatCount = 200)
                aapsLogger.info(
                    LTag.PUMPCOMM,
                    "MedtronicHistory stage=radio_wake_probe attempt=${attempt + 1} " +
                        "timeoutMs=$ORANGE_FIRST_PROBE_TIMEOUT_MS elapsedMs=${SystemClock.elapsedRealtime() - startedAt} " +
                        "outcome=${if (pumpVerified) "pump_awake_and_verified" else "no_response"}"
                )
                if (pumpVerified) break
                if (attempt + 1 < repeatedWakeProbeAttempts) SystemClock.sleep(STARTUP_RETRY_DELAY_MS)
            }
            if (!pumpVerified) {
                aapsLogger.warn(LTag.PUMPCOMM, "MedtronicHistory stage=radio_wake_probe outcome=failed")
                return false
            }
        }
        val wakeMessage = makePumpMessage(
            MedtronicCommandType.RFPowerOn,
            CarelinkLongMessageBody(byteArrayOf(2, 1, receiverDeviceAwakeForMinutes.toByte()))
        )
        val shortWake = makePumpMessage(MedtronicCommandType.RFPowerOn, CarelinkShortMessageBody(byteArrayOf(0)))
        return try {
            val attention = sendAndListen(
                shortWake,
                HISTORY_RESPONSE_TIMEOUT_MS,
                repeatCount = 0,
                retryCount = 1
            )
            if (attention.commandType !== MedtronicCommandType.CommandACK) {
                aapsLogger.warn(LTag.PUMPCOMM, "MedtronicHistory stage=radio_wake_attention outcome=rejected response=${attention.commandType}")
                false
            } else {
                val response = sendAndListen(
                    wakeMessage,
                    HISTORY_RESPONSE_TIMEOUT_MS,
                    repeatCount = 0,
                    retryCount = 1
                )
                val success = response.commandType === MedtronicCommandType.CommandACK
                aapsLogger.info(LTag.PUMPCOMM, "MedtronicHistory stage=radio_wake outcome=${if (success) "ack" else "rejected"}")
                success
            }
        } catch (exception: RileyLinkCommunicationException) {
            aapsLogger.warn(LTag.PUMPCOMM, "MedtronicHistory stage=radio_wake outcome=timeout error=${exception.message}")
            false
        }
    }

    private fun readHistoryPageOnce(pageNumber: Int, allowRadioWakeRecovery: Boolean): HistoryPageAttempt {
        val getHistoryMsg = makePumpMessage(
            MedtronicCommandType.GetHistoryData,
            GetHistoryPageCarelinkMessageBody(pageNumber)
        )
        var commandAttempt = runHistoryCommandWithArgs(getHistoryMsg)
        if (allowRadioWakeRecovery &&
            (commandAttempt.failure === PumpHistoryReadFailure.AttentionTimeout || commandAttempt.failure === PumpHistoryReadFailure.AttentionRejected)
        ) {
            aapsLogger.info(LTag.PUMPCOMM, "MedtronicHistory stage=attention recovery=radio_wake page=$pageNumber")
            if (!forceHistoryRadioWake()) return HistoryPageAttempt(failure = PumpHistoryReadFailure.RadioWakeFailed)
            SystemClock.sleep(150)
            commandAttempt = runHistoryCommandWithArgs(getHistoryMsg)
        }
        commandAttempt.failure?.let { return HistoryPageAttempt(failure = it) }

        val rawHistoryPage = RawHistoryPage(aapsLogger)
        val ackMsg = makePumpMessage(MedtronicCommandType.CommandACK, PumpAckMessageBody())
        var currentResponse = GetHistoryPageCarelinkMessageBody(commandAttempt.response!!.messageBody!!.txData)
        for (expectedFrameNumber in 1..HISTORY_FRAMES_PER_PAGE) {
            val frameData = currentResponse.frameData
            if (frameData.size != PumpMessage.FRAME_DATA_LENGTH || currentResponse.frameNumber != expectedFrameNumber) {
                aapsLogger.warn(
                    LTag.PUMPCOMM,
                    "MedtronicHistory stage=frame outcome=mismatch page=$pageNumber expected=$expectedFrameNumber received=${currentResponse.frameNumber} length=${frameData.size}"
                )
                return HistoryPageAttempt(failure = PumpHistoryReadFailure.FrameMismatch)
            }
            rawHistoryPage.appendData(frameData)
            medtronicUtil.setCurrentCommand(MedtronicCommandType.GetHistoryData, pageNumber, currentResponse.frameNumber)
            aapsLogger.info(LTag.PUMPCOMM, "getPumpHistory: Got frame ${currentResponse.frameNumber} of Page $pageNumber")

            if (expectedFrameNumber < HISTORY_FRAMES_PER_PAGE) {
                var nextResponse: PumpMessage? = null
                var lastFailure = PumpHistoryReadFailure.FrameMismatch
                var attemptsUsed = 0
                while (shouldRetryHistoryFrameResponse(attemptsUsed)) {
                    attemptsUsed++
                    val response = try {
                        sendAndListen(
                            ackMsg,
                            HISTORY_RESPONSE_TIMEOUT_MS,
                            repeatCount = 0,
                            retryCount = HISTORY_RF_RETRY_COUNT
                        )
                    } catch (exception: RileyLinkCommunicationException) {
                        lastFailure = PumpHistoryReadFailure.FrameTimeout
                        aapsLogger.warn(
                            LTag.PUMPCOMM,
                            "MedtronicHistory stage=frame outcome=timeout page=$pageNumber expected=${expectedFrameNumber + 1} attempt=$attemptsUsed error=${exception.message}"
                        )
                        continue
                    }
                    if (response.commandType === MedtronicCommandType.GetHistoryData && response.messageBody?.txData?.isEmpty() == false) {
                        nextResponse = response
                        break
                    }
                    lastFailure = PumpHistoryReadFailure.FrameMismatch
                    aapsLogger.warn(
                        LTag.PUMPCOMM,
                        "MedtronicHistory stage=frame outcome=unexpected page=$pageNumber expected=${expectedFrameNumber + 1} attempt=$attemptsUsed response=${response.commandType}"
                    )
                }
                if (nextResponse == null) return HistoryPageAttempt(failure = lastFailure)
                currentResponse = GetHistoryPageCarelinkMessageBody(nextResponse.messageBody!!.txData)
            }
        }
        if (rawHistoryPage.length != HISTORY_PAGE_LENGTH) {
            aapsLogger.warn(LTag.PUMPCOMM, "MedtronicHistory stage=page_length page=$pageNumber expected=$HISTORY_PAGE_LENGTH received=${rawHistoryPage.length}")
            return HistoryPageAttempt(failure = PumpHistoryReadFailure.ShortPage)
        }
        if (!rawHistoryPage.isChecksumOK) {
            aapsLogger.warn(LTag.PUMPCOMM, "MedtronicHistory stage=checksum outcome=invalid page=$pageNumber")
            return HistoryPageAttempt(failure = PumpHistoryReadFailure.Checksum)
        }
        return HistoryPageAttempt(page = rawHistoryPage)
    }

    private fun readHistoryPage(pageNumber: Int, allowRadioWakeRecovery: Boolean): HistoryPageAttempt {
        var lastAttempt = HistoryPageAttempt(failure = PumpHistoryReadFailure.UnexpectedFirstResponse)
        for (attempt in 0 until HISTORY_PAGE_ATTEMPTS) {
            lastAttempt = readHistoryPageOnce(pageNumber, allowRadioWakeRecovery && attempt == 0)
            if (lastAttempt.page != null || lastAttempt.failure?.let(::shouldRestartHistoryPage) != true) return lastAttempt
            aapsLogger.warn(
                LTag.PUMPCOMM,
                "MedtronicHistory stage=page_retry page=$pageNumber attempt=${attempt + 1} failure=${lastAttempt.failure}"
            )
        }
        return lastAttempt
    }

    private fun finishHistoryRead(failure: PumpHistoryReadFailure?) {
        lastHistoryReadFailure = failure
        consecutiveHistoryAttentionFailures = when (failure) {
            PumpHistoryReadFailure.AttentionTimeout,
            PumpHistoryReadFailure.AttentionRejected,
            PumpHistoryReadFailure.RadioWakeFailed -> consecutiveHistoryAttentionFailures + 1

            else                                   -> 0
        }
        aapsLogger.info(
            LTag.PUMPCOMM,
            "MedtronicHistory outcome=${if (failure == null) "success" else "failed"} failure=$failure attentionFailureStreak=$consecutiveHistoryAttentionFailures"
        )
    }

    @Suppress("SameParameterValue")
    private fun runCommandWithFrames(commandType: MedtronicCommandType, frames: List<List<Byte>>): FramedWriteAttempt {
        aapsLogger.debug(LTag.PUMPCOMM, "Run command with Frames: " + commandType.name)
        val shortMessage = makePumpMessage(commandType, CarelinkShortMessageBody(byteArrayOf(0)))
        val shortResponse = try {
            sendAndListen(shortMessage)
        } catch (exception: RileyLinkCommunicationException) {
            aapsLogger.warn(LTag.PUMPCOMM, "runCommandWithFrames: Attention timed out before any profile data was sent [error=${exception.message}]")
            return FramedWriteAttempt(acknowledged = false, payloadStarted = false)
        }
        if (!isAcknowledgementFromConfiguredPump(shortResponse)) {
            aapsLogger.error(LTag.PUMPCOMM, "runCommandWithFrames: Pump did not ack Attention packet")
            return FramedWriteAttempt(acknowledged = false, payloadStarted = false)
        } else {
            aapsLogger.debug(LTag.PUMPCOMM, "Run command with Frames: Got ACK response for Attention packet")
        }
        var frameNr = 1
        for (frame in frames) {
            val frameData = createByteArray(frame)

            // aapsLogger.debug(LTag.PUMPCOMM,"Frame {} data:\n{}", frameNr, ByteUtil.getCompactString(frameData));
            val msg = makePumpMessage(commandType, CarelinkLongMessageBody(frameData))
            val response = try {
                sendAndListen(msg)
            } catch (exception: RileyLinkCommunicationException) {
                aapsLogger.warn(
                    LTag.PUMPCOMM,
                    "runCommandWithFrames: Profile frame #$frameNr may have been sent but ACK is missing [error=${exception.message}]"
                )
                return FramedWriteAttempt(acknowledged = false, payloadStarted = true)
            }

            // aapsLogger.debug(LTag.PUMPCOMM,"PumpResponse: " + rval);
            if (!isAcknowledgementFromConfiguredPump(response)) {
                aapsLogger.error(LTag.PUMPCOMM, "runCommandWithFrames: Pump did not ACK frame #$frameNr")
                aapsLogger.error(
                    LTag.PUMPCOMM, String.format(
                        Locale.ENGLISH, "Run command with Frames FAILED (command=%s, response=%s)", commandType.name,
                        response.toString()
                    )
                )
                return FramedWriteAttempt(acknowledged = false, payloadStarted = true)
            } else {
                aapsLogger.debug(LTag.PUMPCOMM, "Run command with Frames: Got ACK response for frame #$frameNr")
            }
            frameNr++
        }
        return FramedWriteAttempt(acknowledged = true, payloadStarted = frames.isNotEmpty())
    }

    fun getPumpHistory(lastEntry: PumpHistoryEntry?, targetDate: LocalDateTime?): PumpHistoryResult {
        val pumpTotalResult = PumpHistoryResult(aapsLogger, lastEntry, if (targetDate == null) null else DateTimeUtil.toATechDate(targetDate))
        if (doWakeUpBeforeCommand) wakeUp(receiverDeviceAwakeForMinutes, false)
        aapsLogger.debug(LTag.PUMPCOMM, "Current command: " + medtronicUtil.getCurrentCommand())
        medtronicPumpStatus.pumpDeviceState = PumpDeviceState.Active
        val pageLimit = historyPageLimit(medtronicUtil.medtronicPumpModel)
        for (pageNumber in 0 until pageLimit) {
            if (pageNumber > 0 && medtronicPumpPlugin.canYieldBackgroundReadToTreatmentCommand()) {
                aapsLogger.info(LTag.PUMPCOMM, "Pausing Medtronic history download between complete pages for a pending treatment command")
                medtronicPumpStatus.pumpDeviceState = PumpDeviceState.Sleeping
                finishHistoryRead(PumpHistoryReadFailure.YieldedForBolus)
                return pumpTotalResult
            }
            aapsLogger.info(LTag.PUMPCOMM, "getPumpHistory: Page $pageNumber")
            medtronicUtil.setCurrentCommand(MedtronicCommandType.GetHistoryData, pageNumber, null)
            val pageAttempt = readHistoryPage(pageNumber, allowRadioWakeRecovery = pageNumber == 0)
            val rawHistoryPage = pageAttempt.page
            if (rawHistoryPage == null) {
                val failure = pageAttempt.failure ?: PumpHistoryReadFailure.UnexpectedFirstResponse
                if (canFinishAtHistoryPageBoundary(pageNumber, failure, pumpTotalResult.validEntries.isNotEmpty())) {
                    aapsLogger.info(
                        LTag.PUMPCOMM,
                        "MedtronicHistory stage=end_of_history page=$pageNumber outcome=success validEntries=${pumpTotalResult.validEntries.size}"
                    )
                    pumpTotalResult.markEndReached()
                    pumpTotalResult.markSuccessful()
                    medtronicPumpStatus.pumpDeviceState = PumpDeviceState.Sleeping
                    finishHistoryRead(null)
                    return pumpTotalResult
                }
                medtronicPumpStatus.pumpDeviceState = PumpDeviceState.Sleeping
                finishHistoryRead(failure)
                return pumpTotalResult
            }
            rawHistoryPage.dumpToDebug()
            val medtronicHistoryEntries = medtronicPumpHistoryDecoder.processPageAndCreateRecords(rawHistoryPage)
            aapsLogger.debug(LTag.PUMPCOMM, String.format(Locale.ENGLISH, "getPumpHistory: Found %d history entries.", medtronicHistoryEntries.size))
            if (medtronicHistoryEntries.isEmpty()) {
                medtronicPumpStatus.pumpDeviceState = PumpDeviceState.Sleeping
                if (rawHistoryPage.isEmpty) {
                    pumpTotalResult.markEndReached()
                    pumpTotalResult.markSuccessful()
                    finishHistoryRead(null)
                } else {
                    aapsLogger.error(LTag.PUMPCOMM, "getPumpHistory: Non-empty page $pageNumber produced no decodable records.")
                    finishHistoryRead(PumpHistoryReadFailure.Decode)
                }
                return pumpTotalResult
            }
            pumpTotalResult.addHistoryEntries(medtronicHistoryEntries) //, pageNumber)
            aapsLogger.debug(LTag.PUMPCOMM, String.format(Locale.ENGLISH, "getPumpHistory: Search status: Search finished: %b", pumpTotalResult.isSearchFinished))
            if (pumpTotalResult.isSearchFinished) {
                medtronicPumpStatus.pumpDeviceState = PumpDeviceState.Sleeping
                pumpTotalResult.markSuccessful()
                finishHistoryRead(null)
                return pumpTotalResult
            }
            if (!pumpTotalResult.hasSearchTarget) {
                medtronicPumpStatus.pumpDeviceState = PumpDeviceState.Sleeping
                pumpTotalResult.markSuccessful()
                finishHistoryRead(null)
                return pumpTotalResult
            }
        }
        medtronicPumpStatus.pumpDeviceState = PumpDeviceState.Sleeping
        aapsLogger.error(LTag.PUMPCOMM, "getPumpHistory: Target was not reached after $pageLimit pages.")
        finishHistoryRead(PumpHistoryReadFailure.TargetNotReached)
        return pumpTotalResult
    }

    override fun createPumpMessageContent(type: RLMessageType): ByteArray {
        return when (type) {
            RLMessageType.PowerOn        -> medtronicUtil.buildCommandPayload(rileyLinkServiceData, MedtronicCommandType.RFPowerOn, byteArrayOf(2, 1, receiverDeviceAwakeForMinutes.toByte()))
            RLMessageType.ReadSimpleData -> medtronicUtil.buildCommandPayload(rileyLinkServiceData, MedtronicCommandType.PumpModel, null)
            // else                         -> ByteArray(0)
        }
    }

    private fun makePumpMessage(messageType: MedtronicCommandType, body: ByteArray? = null): PumpMessage {
        return makePumpMessage(messageType, body?.let { CarelinkShortMessageBody(it) }
            ?: CarelinkShortMessageBody())
    }

    private fun makePumpMessage(messageType: MedtronicCommandType?, messageBody: MessageBody): PumpMessage {
        val msg = PumpMessage(aapsLogger)
        msg.init(PacketType.Carelink, rileyLinkServiceData.pumpIDBytes, messageType, messageBody)
        return msg
    }

    /**
     * Main wrapper method for sending data - (for getting responses)
     *
     * @param commandType
     * @param bodyData
     * @param timeoutMs
     * @return
     */
    @Throws(RileyLinkCommunicationException::class)
    private fun sendAndGetResponse(commandType: MedtronicCommandType, bodyData: ByteArray? = null, timeoutMs: Int = DEFAULT_TIMEOUT): PumpMessage {
        // wakeUp
        if (doWakeUpBeforeCommand) wakeUp(receiverDeviceAwakeForMinutes, false)
        medtronicPumpStatus.pumpDeviceState = PumpDeviceState.Active

        // create message
        val msg: PumpMessage = bodyData?.let { makePumpMessage(commandType, it) } ?: makePumpMessage(commandType)

        // send and wait for response
        val response = sendAndListen(msg, timeoutMs)
        medtronicPumpStatus.pumpDeviceState = PumpDeviceState.Sleeping
        return response
    }

    @Throws(RileyLinkCommunicationException::class)
    private fun sendAndListen(msg: PumpMessage): PumpMessage {
        return sendAndListen(msg, 4000) // 2000
    }

    private inline fun <reified T> sendAndGetResponseWithCheck(
        commandType: MedtronicCommandType,
        bodyData: ByteArray? = null,
        initialTimeoutMs: Int = DEFAULT_TIMEOUT,
        decode: (pumpType: PumpType, commandType: MedtronicCommandType, rawContent: ByteArray) -> T
    ): T? {
        aapsLogger.debug(LTag.PUMPCOMM, "getDataFromPump: $commandType")
        var attemptsRemaining = MAX_COMMAND_TRIES
        var attemptIndex = 0
        var unexpectedResponseRetries = 0
        while (attemptsRemaining > 0) {
            attemptsRemaining--
            try {
                val timeoutIndex = attemptIndex.coerceAtMost(MAX_COMMAND_TRIES - 1)
                attemptIndex++
                val response = sendAndGetResponse(commandType, bodyData, initialTimeoutMs + DEFAULT_TIMEOUT * timeoutIndex)
                val unexpectedResponse = response.isValid() &&
                    (!responseMatchesRequest(commandType, response.commandType) ||
                        !responseAddressMatches(rileyLinkServiceData.pumpIDBytes, response.address))
                val minimumLength = minimumPayloadLength(commandType, medtronicUtil.medtronicPumpModel)
                val check = checkResponseContent(response, commandType, minimumLength)
                if (check == null) {

                    if (!hasResponseRawContent(response.rawContent, commandType)) {
                        errorResponse = "${commandType.commandDescription}: Empty response content."
                        continue
                    }

                    if (commandType === MedtronicCommandType.GetBatteryStatus && !isBatteryPayloadPlausible(response.rawContent)) {
                        errorResponse = "${commandType.commandDescription}: Implausible battery response."
                        aapsLogger.warn(LTag.PUMPCOMM, errorResponse!!)
                        continue
                    }

                    val dataResponse = decode(medtronicPumpStatus.pumpType, commandType, response.rawContent)
                    if (dataResponse != null) {
                        if (commandType === MedtronicCommandType.GetRemainingInsulin &&
                            dataResponse is Double &&
                            !isReservoirValuePlausible(dataResponse, medtronicPumpStatus.reservoirFullUnits)
                        ) {
                            errorResponse = "${commandType.commandDescription}: Implausible reservoir value $dataResponse U."
                            aapsLogger.warn(LTag.PUMPCOMM, errorResponse!!)
                            continue
                        }
                        errorResponse = null
                        aapsLogger.debug(LTag.PUMPCOMM, String.format(Locale.ENGLISH, "Converted response for %s is %s.", commandType.name, dataResponse))
                        return dataResponse
                    } else {
                        errorResponse = "Error decoding response."
                    }
                } else {
                    errorResponse = check
                    if (unexpectedResponse && shouldGrantUnexpectedResponseRetry(unexpectedResponseRetries)) {
                        unexpectedResponseRetries++
                        attemptsRemaining++
                        aapsLogger.info(
                            LTag.PUMPCOMM,
                            "${commandType.commandDescription}: Ignoring one delayed/unrelated response and granting a bounded replacement attempt."
                        )
                    }
                }
            } catch (e: RileyLinkCommunicationException) {
                aapsLogger.warn(LTag.PUMPCOMM, String.format(Locale.ENGLISH, "Error getting response from RileyLink (error=%s, attempt=%d)", e.message, attemptIndex))
            }
        }
        return null
    }

    private fun hasResponseRawContent(rawContent: ByteArray?, commandType: MedtronicCommandType): Boolean {
        if (rawContent?.isEmpty() != false && commandType != MedtronicCommandType.PumpModel) {
            aapsLogger.warn(
                LTag.PUMPCOMM, String.format(
                    Locale.ENGLISH, "Content is empty or too short, no data to convert (type=%s,isNull=%b,length=%s)",
                    commandType.name, rawContent == null, rawContent?.size ?: "-"
                )
            )
            return false
        } else {
            aapsLogger.debug(LTag.PUMPCOMM, "Raw response before convert: " + ByteUtil.shortHexString(rawContent))
            return true
        }
    }

    private fun checkResponseContent(response: PumpMessage, requestedCommand: MedtronicCommandType, expectedLength: Int): String? {
        val method = requestedCommand.commandDescription
        if (!response.isValid()) {
            val responseData = String.format("%s: Invalid response.", method)
            aapsLogger.warn(LTag.PUMPCOMM, responseData)
            return responseData
        }
        if (!responseMatchesRequest(requestedCommand, response.commandType)) {
            val responseData = String.format(
                Locale.ENGLISH,
                "%s: Response command mismatch [expected=%s (0x%02X), received=%s].",
                method,
                requestedCommand.name,
                ByteUtil.asUINT8(requestedCommand.commandCode),
                response.commandType?.let { "${it.name} (0x${String.format(Locale.ENGLISH, "%02X", ByteUtil.asUINT8(it.commandCode))})" } ?: "null"
            )
            aapsLogger.warn(LTag.PUMPCOMM, responseData)
            return responseData
        }
        if (!responseAddressMatches(rileyLinkServiceData.pumpIDBytes, response.address)) {
            val responseData = String.format(
                Locale.ENGLISH,
                "%s: Response pump address mismatch [expected=%s, received=%s].",
                method,
                ByteUtil.shortHexString(rileyLinkServiceData.pumpIDBytes),
                ByteUtil.shortHexString(response.address)
            )
            aapsLogger.warn(LTag.PUMPCOMM, responseData)
            return responseData
        }
        val contents = response.rawContent
        return if (contents.isNotEmpty()) {
            if (contents.size >= expectedLength) {
                aapsLogger.debug(LTag.PUMPCOMM, String.format(Locale.ENGLISH, "%s: Content: %s", method, ByteUtil.shortHexString(contents)))
                null
            } else {
                val responseData = String.format(
                    "%s: Cannot return data. Data is too short [expected=%s, received=%s].", method, ""
                        + expectedLength, "" + contents.size
                )
                aapsLogger.warn(LTag.PUMPCOMM, responseData)
                responseData
            }
        } else {
            val responseData = String.format("%s: Cannot return data. Zero length response.", method)
            aapsLogger.warn(LTag.PUMPCOMM, responseData)
            responseData
        }
    }

    // PUMP SPECIFIC COMMANDS
    fun getRemainingInsulin(): Double? {
        return sendAndGetResponseWithCheck(MedtronicCommandType.GetRemainingInsulin) { _, _, rawContent ->
            medtronicConverter.decodeRemainingInsulin(rawContent)
        }
    }

    fun getPumpModel(): MedtronicDeviceType? {
        return sendAndGetResponseWithCheck(MedtronicCommandType.PumpModel) { _, _, rawContent ->
            medtronicConverter.decodeModel(rawContent)
        }
    }

    fun getBasalProfile(): BasalProfile? {

        // wakeUp
        if (doWakeUpBeforeCommand) wakeUp(receiverDeviceAwakeForMinutes, false)
        val commandType = MedtronicCommandType.GetBasalProfileSTD
        aapsLogger.debug(LTag.PUMPCOMM, "getDataFromPump: $commandType")
        medtronicUtil.setCurrentCommand(commandType)
        medtronicPumpStatus.pumpDeviceState = PumpDeviceState.Active
        for (retries in 0..MAX_COMMAND_TRIES) {
            try {
                // create message
                val msg: PumpMessage = makePumpMessage(commandType)

                // send and wait for response
                var response = sendAndListen(msg, DEFAULT_TIMEOUT + DEFAULT_TIMEOUT * retries)

//                aapsLogger.debug(LTag.PUMPCOMM,"1st Response: " + HexDump.toHexStringDisplayable(response.getRawContent()));
//                aapsLogger.debug(LTag.PUMPCOMM,"1st Response: " + HexDump.toHexStringDisplayable(response.getMessageBody().getTxData()));
                val check = checkResponseContent(response, commandType, 1)
                var data: ByteArray = byteArrayOf()
                if (check == null) {
                    data = response.rawContentOfFrame
                    val ackMsg = makePumpMessage(MedtronicCommandType.CommandACK, PumpAckMessageBody())
                    while (checkIfWeHaveMoreData(commandType, response, data)) {
                        response = sendAndListen(ackMsg, DEFAULT_TIMEOUT + DEFAULT_TIMEOUT * retries)

//                        aapsLogger.debug(LTag.PUMPCOMM,"{} Response: {}", runs, HexDump.toHexStringDisplayable(response2.getRawContent()));
//                        aapsLogger.debug(LTag.PUMPCOMM,"{} Response: {}", runs,
//                            HexDump.toHexStringDisplayable(response2.getMessageBody().getTxData()));
                        val check2 = checkResponseContent(response, commandType, 1)
                        if (check2 == null) {
                            data = ByteUtil.concat(data, response.rawContentOfFrame)
                        } else {
                            errorResponse = check2
                            aapsLogger.error(LTag.PUMPCOMM, "Error with response got GetProfile: $check2")
                        }
                    }
                } else {
                    errorResponse = check
                }

                aapsLogger.debug(LTag.PUMPCOMM, "End Response: {}", ByteUtil.getHex(data))

                val basalProfile: BasalProfile? = medtronicConverter.decodeBasalProfile(medtronicPumpPlugin.pumpDescription.pumpType, data)
                // hasResponseRawContent(data, commandType) {
                //     basalProfile = medtronicConverter.decodeBasalProfile(medtronicPumpPlugin.pumpDescription.pumpType, data)
                // }

                if (basalProfile != null) {
                    aapsLogger.debug(LTag.PUMPCOMM, String.format(Locale.ENGLISH, "Converted response for %s is %s.", commandType.name, basalProfile))
                    medtronicUtil.setCurrentCommand(null)
                    medtronicPumpStatus.pumpDeviceState = PumpDeviceState.Sleeping
                    return basalProfile
                }
            } catch (e: RileyLinkCommunicationException) {
                aapsLogger.error(LTag.PUMPCOMM, String.format(Locale.ENGLISH, "Error getting response from RileyLink (error=%s, retry=%d)", e.message, retries + 1))
            }
        }
        aapsLogger.warn(LTag.PUMPCOMM, "Error reading profile in max retries.")
        medtronicUtil.setCurrentCommand(null)
        medtronicPumpStatus.pumpDeviceState = PumpDeviceState.Sleeping
        return null
    }

    private fun checkIfWeHaveMoreData(commandType: MedtronicCommandType, response: PumpMessage, data: ByteArray): Boolean {
        if (commandType === MedtronicCommandType.GetBasalProfileSTD || //
            commandType === MedtronicCommandType.GetBasalProfileA || //
            commandType === MedtronicCommandType.GetBasalProfileB
        ) {
            val responseRaw = response.rawContentOfFrame
            val last = responseRaw.size - 1
            aapsLogger.debug(LTag.PUMPCOMM, "Length: " + data.size)
            if (data.size >= BasalProfile.MAX_RAW_DATA_SIZE) {
                return false
            }
            return if (responseRaw.size < 2) {
                false
            } else !(responseRaw[last] == 0x00.toByte() && responseRaw[last - 1] == 0x00.toByte() && responseRaw[last - 2] == 0x00.toByte())
        }
        return false
    }

    fun getPumpTime(): ClockDTO? {
        val localTime = LocalDateTime()
        val responseObject = sendAndGetResponseWithCheck(MedtronicCommandType.GetRealTimeClock) { _, _, rawContent ->
            medtronicConverter.decodeTime(rawContent)
        }
        if (responseObject != null) {
            return ClockDTO(localDeviceTime = localTime, pumpTime = responseObject)
        }
        return null
    }

    fun getTemporaryBasal(): TempBasalPair? {
        // This read is also the safe reachability check before a TBR write. Give the
        // first attempt enough time to wake a 712 instead of issuing a separate PumpModel probe.
        return sendAndGetResponseWithCheck(
            MedtronicCommandType.ReadTemporaryBasal,
            initialTimeoutMs = TREATMENT_READ_INITIAL_TIMEOUT_MS
        ) { _, _, rawContent ->
            if (rawContent.size >= 5) TempBasalPair(aapsLogger, rawContent)
            else {
                aapsLogger.debug(LTag.PUMPBTCOMM, "Received invalid TempBasal response" + ByteUtil.getHex(rawContent))
                null
            }
        }
    }

    fun getPumpSettings(): Map<String, PumpSettingDTO>? {
        return sendAndGetResponseWithCheck(getSettings(medtronicUtil.medtronicPumpModel)) { _, _, rawContent ->
            medtronicConverter.decodeSettingsLoop(rawContent)
        }
    }

    internal fun setBolus(
        units: Double,
        callbacks: MedtronicBolusCommandCallbacks = MedtronicBolusCommandCallbacks(
            isCancelled = { false },
            beginPayloadSend = { true }
        )
    ): MedtronicBolusCommandOutcome {
        aapsLogger.info(LTag.PUMPCOMM, "setBolus: $units")
        val commandType = MedtronicCommandType.SetBolus
        val shortMessage = makePumpMessage(commandType, CarelinkShortMessageBody(byteArrayOf(0)))
        val doseMessage = makePumpMessage(commandType, CarelinkLongMessageBody(medtronicUtil.getBolusStrokes(units)))

        if (callbacks.isCancelled()) return MedtronicBolusCommandOutcome.CANCELLED_BEFORE_PAYLOAD
        if (!hasRecentVerifiedCommunication()) {
            val wakeDeadline = SystemClock.elapsedRealtime() + 15_000L
            if (!isDeviceReachable(callbacks.isCancelled, { wakeDeadline - SystemClock.elapsedRealtime() })) {
                return if (callbacks.isCancelled()) MedtronicBolusCommandOutcome.CANCELLED_BEFORE_PAYLOAD
                else MedtronicBolusCommandOutcome.ATTENTION_FAILED
            }
        }

        for (attempt in 1..MAX_COMMAND_TRIES) {
            if (callbacks.isCancelled()) return MedtronicBolusCommandOutcome.CANCELLED_BEFORE_PAYLOAD
            val attentionStartedAt = SystemClock.elapsedRealtime()
            val attentionResponse = try {
                sendAndListen(shortMessage)
            } catch (exception: RileyLinkCommunicationException) {
                aapsLogger.warn(
                    LTag.PUMPCOMM,
                    "MedtronicBolusTiming stage=attention attempt=$attempt elapsedMs=${SystemClock.elapsedRealtime() - attentionStartedAt} outcome=timeout error=${exception.message}"
                )
                continue
            }
            if (!isAcknowledgementFromConfiguredPump(attentionResponse)) {
                aapsLogger.warn(
                    LTag.PUMPCOMM,
                    "MedtronicBolusTiming stage=attention attempt=$attempt elapsedMs=${SystemClock.elapsedRealtime() - attentionStartedAt} outcome=rejected response=${attentionResponse.commandType}"
                )
                continue
            }
            aapsLogger.info(
                LTag.PUMPCOMM,
                "MedtronicBolusTiming stage=attention attempt=$attempt elapsedMs=${SystemClock.elapsedRealtime() - attentionStartedAt} outcome=ack"
            )

            // The attention packet contains no dose. This callback atomically closes the
            // cancellation window immediately before the only dose-payload transmission.
            if (!callbacks.beginPayloadSend()) return MedtronicBolusCommandOutcome.CANCELLED_BEFORE_PAYLOAD

            val payloadStartedAt = SystemClock.elapsedRealtime()
            val payloadResponse = try {
                sendAndListen(doseMessage)
            } catch (exception: RileyLinkCommunicationException) {
                aapsLogger.warn(
                    LTag.PUMPCOMM,
                    "MedtronicBolusTiming stage=dose_payload elapsedMs=${SystemClock.elapsedRealtime() - payloadStartedAt} outcome=ack_missing error=${exception.message}"
                )
                return MedtronicBolusCommandOutcome.PAYLOAD_SENT_ACK_MISSING
            }
            return if (isAcknowledgementFromConfiguredPump(payloadResponse)) {
                aapsLogger.info(
                    LTag.PUMPCOMM,
                    "MedtronicBolusTiming stage=dose_payload elapsedMs=${SystemClock.elapsedRealtime() - payloadStartedAt} outcome=ack"
                )
                MedtronicBolusCommandOutcome.ACKNOWLEDGED
            } else {
                aapsLogger.warn(
                    LTag.PUMPCOMM,
                    "MedtronicBolusTiming stage=dose_payload elapsedMs=${SystemClock.elapsedRealtime() - payloadStartedAt} outcome=ack_missing response=${payloadResponse.commandType}"
                )
                MedtronicBolusCommandOutcome.PAYLOAD_SENT_ACK_MISSING
            }
        }
        return if (callbacks.isCancelled()) MedtronicBolusCommandOutcome.CANCELLED_BEFORE_PAYLOAD
        else MedtronicBolusCommandOutcome.ATTENTION_FAILED
    }

    private fun isAcknowledgementFromConfiguredPump(response: PumpMessage): Boolean =
        response.isValid() &&
            response.commandType === MedtronicCommandType.CommandACK &&
            responseAddressMatches(rileyLinkServiceData.pumpIDBytes, response.address)

    fun setTemporaryBasal(tbr: TempBasalPair): Boolean {
        aapsLogger.info(LTag.PUMPCOMM, "setTBR: " + tbr.description)
        return setCommand(MedtronicCommandType.SetTemporaryBasal, tbr.asRawData)
    }

    fun setPumpTime(): Boolean {
        val gc = GregorianCalendar()
        gc.add(Calendar.SECOND, 5)
        aapsLogger.info(LTag.PUMPCOMM, "setPumpTime: " + DateTimeUtil.toString(gc))
        val yearByte = getByteArrayFromUnsignedShort(gc[Calendar.YEAR], true)
        // val i = 1
        // val data = ByteArray(8)
        // data[0] = 7
        // data[i] = gc[Calendar.HOUR_OF_DAY].toByte()
        // data[i + 1] = gc[Calendar.MINUTE].toByte()
        // data[i + 2] = gc[Calendar.SECOND].toByte()
        // val yearByte = getByteArrayFromUnsignedShort(gc[Calendar.YEAR], true)
        // data[i + 3] = yearByte[0]
        // data[i + 4] = yearByte[1]
        // data[i + 5] = (gc[Calendar.MONTH] + 1).toByte()
        // data[i + 6] = gc[Calendar.DAY_OF_MONTH].toByte()

        val timeData = byteArrayOf(
            7,
            gc[Calendar.HOUR_OF_DAY].toByte(),
            gc[Calendar.MINUTE].toByte(),
            gc[Calendar.SECOND].toByte(),
            yearByte[0],
            yearByte[1],
            (gc[Calendar.MONTH] + 1).toByte(),
            gc[Calendar.DAY_OF_MONTH].toByte()
        )

        //aapsLogger.info(LTag.PUMPCOMM,"setPumpTime: Body:  " + ByteUtil.getHex(data));
        return setCommand(MedtronicCommandType.SetRealTimeClock, timeData)
    }

    private fun setCommand(commandType: MedtronicCommandType, body: ByteArray): Boolean {
        val attentionMessage = makePumpMessage(commandType, CarelinkShortMessageBody(byteArrayOf(0)))
        val payloadMessage = makePumpMessage(commandType, CarelinkLongMessageBody(body))
        if (debugSetCommands) {
            aapsLogger.debug(
                LTag.PUMPCOMM,
                String.format(Locale.ENGLISH, "%s: Body - %s", commandType.commandDescription, ByteUtil.getHex(body))
            )
        }
        if (!ensureFreshTreatmentPumpConnection(commandType)) return false
        for (attempt in 1..MAX_COMMAND_TRIES) {
            if (doWakeUpBeforeCommand) wakeUp(false)
            val attentionResponse = try {
                sendAndListen(attentionMessage)
            } catch (exception: RileyLinkCommunicationException) {
                aapsLogger.warn(
                    LTag.PUMPCOMM,
                    "${commandType.name}: attention failed before payload [attempt=$attempt, error=${exception.message}]"
                )
                continue
            }
            if (!isAcknowledgementFromConfiguredPump(attentionResponse)) {
                aapsLogger.warn(
                    LTag.PUMPCOMM,
                    "${commandType.name}: attention rejected before payload [attempt=$attempt, response=${attentionResponse.commandType}]"
                )
                continue
            }

            // From this point the payload may reach the pump. Never resend it merely because
            // its final ACK is missing; callers that require certainty perform a read-back.
            val payloadResponse = try {
                sendAndListen(payloadMessage)
            } catch (exception: RileyLinkCommunicationException) {
                aapsLogger.warn(LTag.PUMPCOMM, "${commandType.name}: payload sent but ACK missing [error=${exception.message}]")
                return false
            }
            return isAcknowledgementFromConfiguredPump(payloadResponse).also { acknowledged ->
                if (!acknowledged) {
                    aapsLogger.warn(
                        LTag.PUMPCOMM,
                        "${commandType.name}: payload sent but response was not a valid ACK [response=${payloadResponse.commandType}]"
                    )
                }
            }
        }
        return false
    }

    /**
     * Defense in depth for callers that reach the communication layer without the plugin's
     * mandatory treatment preflight.  The normal path has just completed a real PumpModel probe,
     * so its verified connection is safely reused only inside this short hand-off window.
     */
    private fun ensureFreshTreatmentPumpConnection(commandType: MedtronicCommandType): Boolean {
        if (hasRecentVerifiedCommunication()) return true
        val reachable = isDeviceReachable()
        aapsLogger.info(
            LTag.PUMPCOMM,
            "MedtronicTreatmentWriteGuard command=${commandType.name} outcome=${if (reachable) "pump_awake_and_verified" else "pump_unreachable"}"
        )
        return reachable
    }

    fun cancelTBR(): Boolean {
        return setTemporaryBasal(TempBasalPair(0.0, false, 0))
    }

    fun getRemainingBattery(): BatteryStatusDTO? {
        return sendAndGetResponseWithCheck(MedtronicCommandType.GetBatteryStatus) { _, _, rawContent ->
            medtronicConverter.decodeBatteryStatus(rawContent)
        }
    }

    fun setBasalProfile(basalProfile: BasalProfile): Boolean {
        val basalProfileFrames = medtronicUtil.getBasalProfileFrames(basalProfile.rawData)
        for (attempt in 1..MAX_COMMAND_TRIES) {
            val writeAttempt = runCommandWithFrames(
                MedtronicCommandType.SetBasalProfileSTD,
                basalProfileFrames
            )
            if (writeAttempt.acknowledged) return true
            if (writeAttempt.payloadStarted) {
                aapsLogger.warn(
                    LTag.PUMPCOMM,
                    "Set Basal Profile: write state is uncertain after profile data started; not resending frames automatically."
                )
                return false
            }
            aapsLogger.warn(LTag.PUMPCOMM, "Set Basal Profile: attention failed before data [attempt=$attempt].")
        }
        return false
    }
}
