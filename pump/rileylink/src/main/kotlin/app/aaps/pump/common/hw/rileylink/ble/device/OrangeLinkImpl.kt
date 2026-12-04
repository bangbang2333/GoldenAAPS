package app.aaps.pump.common.hw.rileylink.ble.device

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.Handler
import android.os.HandlerThread
import android.os.Message
import android.os.SystemClock
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventRefreshOverview
import app.aaps.core.utils.pump.ByteUtil
import app.aaps.pump.common.events.EventRileyLinkBatteryLevelChanged
import app.aaps.pump.common.hw.rileylink.ble.RileyLinkBLE
import app.aaps.pump.common.hw.rileylink.ble.data.GattAttributes
import app.aaps.pump.common.hw.rileylink.ble.operations.BLECommOperationResult
import app.aaps.pump.common.hw.rileylink.service.RileyLinkServiceData
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OrangeLinkImpl @Inject constructor(
    var aapsLogger: AAPSLogger,
    var rileyLinkServiceData: RileyLinkServiceData,
    private val rxBus: RxBus,
    private val batteryCycle: OrangeLinkBatteryCycle
) {

    lateinit var rileyLinkBLE: RileyLinkBLE
    private var lastLoggedFirmware: String? = null
    private var lastLoggedHardware: String? = null
    private var lastHeartbeatDebugAt = 0L
    @Volatile private var directReconnectScanActive = false

    fun onCharacteristicChanged(deviceAddress: String, characteristic: BluetoothGattCharacteristic, data: ByteArray) {
        if (characteristic.uuid.toString() == GattAttributes.CHARA_NOTIFICATION_ORANGE) {
            if (data.size < ORANGE_STATUS_MINIMUM_SIZE) {
                aapsLogger.warn(LTag.PUMPBTCOMM, "OrangeLink status notification is too short: ${data.size}")
                return
            }
            val first = 0xff and data[0].toInt()
            val fv = data[3].toString() + "." + data[4]
            val hv = data[5].toString() + "." + data[6]
            rileyLinkServiceData.versionOrangeFirmware = fv
            rileyLinkServiceData.versionOrangeHardware = hv

            reportedBatteryPercent(data)?.let { reportedBatteryLevel ->
                val cycleStarted = batteryCycle.record(deviceAddress, reportedBatteryLevel)
                if (rileyLinkServiceData.batteryLevel != reportedBatteryLevel) {
                    val previousBatteryLevel = rileyLinkServiceData.batteryLevel
                    rileyLinkServiceData.batteryLevel = reportedBatteryLevel
                    aapsLogger.info(
                        LTag.PUMPBTCOMM,
                        "OrangeLink battery updated from status notification: $previousBatteryLevel -> $reportedBatteryLevel"
                    )
                    rxBus.send(EventRileyLinkBatteryLevelChanged(reportedBatteryLevel))
                    rxBus.send(EventRefreshOverview("OrangeLink battery level updated", false))
                } else if (cycleStarted) {
                    rxBus.send(EventRileyLinkBatteryLevelChanged(reportedBatteryLevel))
                }
            }

            val versionChanged = fv != lastLoggedFirmware || hv != lastLoggedHardware
            val now = SystemClock.elapsedRealtime()
            if (shouldLogHeartbeat(versionChanged, now - lastHeartbeatDebugAt)) {
                aapsLogger.debug(LTag.PUMPBTCOMM) {
                    "OrangeLinkImpl: onCharacteristicChanged ${ByteUtil.shortHexString(data)}=====$first"
                }
                lastHeartbeatDebugAt = now
            }
            if (versionChanged) {
                aapsLogger.info(LTag.PUMPBTCOMM, "OrangeLink: Firmware: $fv, Hardware: $hv")
                lastLoggedFirmware = fv
                lastLoggedHardware = hv
            }
        }
    }

    fun resetOrangeLinkData() {
        rileyLinkServiceData.isOrange = false
        rileyLinkServiceData.versionOrangeFirmware = null
        rileyLinkServiceData.versionOrangeHardware = null
        lastLoggedFirmware = null
        lastLoggedHardware = null
        lastHeartbeatDebugAt = 0L
    }

    /**
     * We are checking if this is special Orange (with ORANGE_NOTIFICATION_SERVICE)
     */
    fun checkIsOrange(uuidService: UUID) {
        if (GattAttributes.isOrange(uuidService))
            rileyLinkServiceData.isOrange = true
    }

    fun enableNotifications(): Boolean {
        aapsLogger.info(LTag.PUMPBTCOMM, "OrangeLinkImpl::enableNotifications")
        val result: BLECommOperationResult = rileyLinkBLE.setNotificationBlocking(
            UUID.fromString(GattAttributes.SERVICE_RADIO_ORANGE),  //
            UUID.fromString(GattAttributes.CHARA_NOTIFICATION_ORANGE)
        )

        if (result.resultCode != BLECommOperationResult.RESULT_SUCCESS) {
            aapsLogger.error(LTag.PUMPBTCOMM, "Error setting response count notification")
            return false
        }
        return true
    }

    private fun buildScanFilters(): List<ScanFilter> {
        val scanFilterList: MutableList<ScanFilter> = mutableListOf() //ArrayList<*> = ArrayList<Any>()
        val scanFilterBuilder = ScanFilter.Builder()
        scanFilterBuilder.setDeviceAddress(rileyLinkServiceData.rileyLinkAddress)
        scanFilterList.add(scanFilterBuilder.build())
        return scanFilterList
    }

    private fun buildScanSettings(): ScanSettings? {
        val scanSettingBuilder = ScanSettings.Builder()
        scanSettingBuilder.setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
        scanSettingBuilder.setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
        scanSettingBuilder.setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
        return scanSettingBuilder.build()
    }

    fun startScan() = startScan(TIME_OUT, directReconnect = false)

    fun startDirectReconnectScan() = startScan(DIRECT_RECONNECT_TIME_OUT, directReconnect = true)

    private fun startScan(timeoutMs: Int, directReconnect: Boolean) {
        try {
            stopScan()
            directReconnectScanActive = directReconnect
            aapsLogger.debug(LTag.PUMPBTCOMM, "startScan [directReconnect=$directReconnect, timeoutMs=$timeoutMs]")
            handler.sendEmptyMessageDelayed(TIME_OUT_WHAT, timeoutMs.toLong())
            val bluetoothLeScanner = rileyLinkBLE.bluetoothAdapter?.bluetoothLeScanner ?: run {
                val notifyFallback = directReconnectScanActive
                stopScan()
                if (notifyFallback) rileyLinkBLE.onOrangeLinkDirectReconnectScanFailed("scanner_unavailable")
                return
            }
            // if (bluetoothLeScanner == null) {
            //     bluetoothAdapter.startLeScan(mLeScanCallback)
            //     return
            // }
            bluetoothLeScanner.startScan(buildScanFilters(), buildScanSettings(), scanCallback)
        } catch (e: Exception) {
            val notifyFallback = directReconnectScanActive
            stopScan()
            aapsLogger.error(LTag.PUMPBTCOMM, "Start scan: ${e.message}", e)
            if (notifyFallback) rileyLinkBLE.onOrangeLinkDirectReconnectScanFailed("scan_exception")
        }
    }

    private val scanCallback: ScanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            super.onScanResult(callbackType, result)
            //val name = result.device.name
            val address = result.device.address
            if (rileyLinkServiceData.rileyLinkAddress.equals(address)) {
                val directReconnect = directReconnectScanActive
                stopScan()
                if (directReconnect) {
                    rileyLinkBLE.onOrangeLinkDirectReconnectScanResult(result.device)
                } else {
                    rileyLinkBLE.rileyLinkDevice = result.device
                    val directConnection = RileyLinkBLE.shouldUseDirectGattConnection(
                        targetDevice = rileyLinkServiceData.targetDevice,
                        scanConfirmed = true
                    )
                    rileyLinkBLE.connectGattInternal(autoConnect = !directConnection)
                }
            }
        }

        override fun onBatchScanResults(results: List<ScanResult>) {
            super.onBatchScanResults(results)
        }

        override fun onScanFailed(errorCode: Int) {
            super.onScanFailed(errorCode)
            val notifyFallback = directReconnectScanActive
            stopScan()
            if (notifyFallback) rileyLinkBLE.onOrangeLinkDirectReconnectScanFailed("scan_error_$errorCode")
        }
    }

    private val handler: Handler = object : Handler(HandlerThread(this::class.java.simpleName + "Handler").also { it.start() }.looper) {
        override fun handleMessage(msg: Message) {
            super.handleMessage(msg)
            when (msg.what) {
                TIME_OUT_WHAT -> {
                    val notifyFallback = directReconnectScanActive
                    stopScan()
                    if (notifyFallback) rileyLinkBLE.onOrangeLinkDirectReconnectScanFailed("scan_timeout")
                }
            }
        }
    }

    fun stopScan() {
        handler.removeMessages(TIME_OUT_WHAT)
        directReconnectScanActive = false

        try {
            if (isBluetoothAvailable())
                rileyLinkBLE.bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback)

        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMPBTCOMM, "Stop scan: ${e.message}", e)
        }
    }

    private fun isBluetoothAvailable(): Boolean =
        rileyLinkBLE.bluetoothAdapter?.isEnabled == true && rileyLinkBLE.bluetoothAdapter?.state == BluetoothAdapter.STATE_ON

    companion object {

        const val TIME_OUT = 90 * 1000
        const val DIRECT_RECONNECT_TIME_OUT = 15 * 1000
        const val TIME_OUT_WHAT = 0x12

        internal fun shouldLogHeartbeat(versionChanged: Boolean, elapsedSinceLastLogMs: Long): Boolean =
            versionChanged || elapsedSinceLastLogMs >= HEARTBEAT_DEBUG_INTERVAL_MS

        internal fun reportedBatteryPercent(data: ByteArray): Int? {
            if (data.size <= ORANGE_STATUS_BATTERY_INDEX) return null
            if ((data[0].toInt() and 0xff) != 0xdd ||
                (data[1].toInt() and 0xff) != 0xfe ||
                (data[2].toInt() and 0xff) != 0xaa
            ) return null

            return (data[ORANGE_STATUS_BATTERY_INDEX].toInt() and 0xff).takeIf { it in 0..100 }
        }

        private const val HEARTBEAT_DEBUG_INTERVAL_MS = 15 * 60 * 1000L
        private const val ORANGE_STATUS_MINIMUM_SIZE = 7
        private const val ORANGE_STATUS_BATTERY_INDEX = 9
    }
}
