package app.aaps.pump.common.hw.rileylink.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.utils.pump.ByteUtil
import app.aaps.core.utils.pump.ThreadUtil
import app.aaps.pump.common.hw.rileylink.RileyLinkConst
import app.aaps.pump.common.hw.rileylink.RileyLinkUtil
import app.aaps.pump.common.hw.rileylink.ble.data.GattAttributes
import app.aaps.pump.common.hw.rileylink.ble.device.OrangeLinkImpl
import app.aaps.pump.common.hw.rileylink.ble.operations.BLECommOperation
import app.aaps.pump.common.hw.rileylink.ble.operations.BLECommOperationResult
import app.aaps.pump.common.hw.rileylink.ble.operations.CharacteristicReadOperation
import app.aaps.pump.common.hw.rileylink.ble.operations.CharacteristicWriteOperation
import app.aaps.pump.common.hw.rileylink.ble.operations.DescriptorWriteOperation
import app.aaps.pump.common.hw.rileylink.defs.RileyLinkError
import app.aaps.pump.common.hw.rileylink.defs.RileyLinkServiceState
import app.aaps.pump.common.hw.rileylink.defs.RileyLinkTargetDevice
import app.aaps.pump.common.hw.rileylink.keys.RileyLinkStringKey
import app.aaps.pump.common.hw.rileylink.keys.RileylinkBooleanPreferenceKey
import app.aaps.pump.common.hw.rileylink.service.RileyLinkServiceData
import org.apache.commons.lang3.StringUtils
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Created by geoff on 5/26/16.
 * Added: State handling, configuration of RF for different configuration ranges, connection handling
 */
@Singleton
class RileyLinkBLE @Inject constructor(
    private val context: Context,
    private val aapsLogger: AAPSLogger,
    private val rileyLinkServiceData: RileyLinkServiceData,
    private val rileyLinkUtil: RileyLinkUtil,
    private val preferences: Preferences,
    private val orangeLink: OrangeLinkImpl,
    private val config: Config
) {

    private enum class DirectReconnectStage {
        IDLE,
        SCANNING,
        CONNECTING
    }

    private val gattDebugEnabled = true
    private var manualDisconnect = false
    @Volatile private var connectionInProgress = false
    @Volatile private var activeConnectionUsesAutoConnect = true
    @Volatile private var directReconnectStage = DirectReconnectStage.IDLE
    @Volatile private var lastBoundedDirectReconnectStartedAt = 0L

    //val bluetoothAdapter: BluetoothAdapter = BluetoothAdapter.getDefaultAdapter()
    val bluetoothAdapter: BluetoothAdapter? get() = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager?)?.adapter
    private val bluetoothGattCallback: BluetoothGattCallback
    var rileyLinkDevice: BluetoothDevice? = null
    private var bluetoothConnectionGatt: BluetoothGatt? = null
    @Volatile private var mCurrentOperation: BLECommOperation? = null
    private val gattOperationSema = Semaphore(1, true)
    private var radioResponseCountNotified: Runnable? = null
    private var connectionInvalidatedNotified: Runnable? = null
    private val connectionGeneration = AtomicLong(0L)
    var isConnected = false
        private set

    @Inject fun onInit() {
        //aapsLogger.debug(LTag.PUMPBTCOMM, "BT Adapter: " + this.bluetoothAdapter);
        orangeLink.rileyLinkBLE = this
    }

    private fun isAnyRileyLinkServiceFound(service: BluetoothGattService): Boolean {
        val found = GattAttributes.isRileyLink(service.uuid)
        if (found) return true
        else
            for (serviceI in service.includedServices) {
                if (isAnyRileyLinkServiceFound(serviceI)) return true
                orangeLink.checkIsOrange(serviceI.uuid)
            }
        return false
    }

    fun debugService(service: BluetoothGattService, indentCount: Int, stringBuilder: StringBuilder) {
        val indentString = StringUtils.repeat(' ', indentCount)
        if (gattDebugEnabled) {
            val uuidServiceString = service.uuid.toString()

            stringBuilder.append(indentString)
            stringBuilder.append(GattAttributes.lookup(uuidServiceString, "Unknown service"))
            stringBuilder.append(" ($uuidServiceString)")
            for (character in service.characteristics) {
                val uuidCharacteristicString = character.uuid.toString()
                stringBuilder.append("\n    ")
                stringBuilder.append(indentString)
                stringBuilder.append(" - " + GattAttributes.lookup(uuidCharacteristicString, "Unknown Characteristic"))
                stringBuilder.append(" ($uuidCharacteristicString)")
            }
            stringBuilder.append("\n\n")

            //aapsLogger.warn(LTag.PUMPBTCOMM, stringBuilder.toString());
            for (serviceI in service.includedServices) {
                debugService(serviceI, indentCount + 4, stringBuilder)
            }
        }
    }

    fun registerRadioResponseCountNotification(notifier: Runnable?) {
        radioResponseCountNotified = notifier
    }

    fun registerConnectionInvalidatedNotification(notifier: Runnable?) {
        connectionInvalidatedNotified = notifier
    }

    internal fun currentConnectionGeneration(): Long = connectionGeneration.get()

    internal fun isConnectionGenerationCurrent(generation: Long): Boolean =
        isConnectionGenerationCurrent(generation, connectionGeneration.get(), isConnected)

    private fun invalidateActiveConnection(reason: String) {
        val generation = connectionGeneration.incrementAndGet()
        mCurrentOperation?.interrupt()
        connectionInvalidatedNotified?.run()
        aapsLogger.warn(LTag.PUMPBTCOMM, "RileyLink GATT session invalidated [reason=$reason generation=$generation]")
    }

    private fun isCurrentGatt(gatt: BluetoothGatt): Boolean = bluetoothConnectionGatt === gatt

    @SuppressLint("MissingPermission")
    fun discoverServices(): Boolean {
        // shouldn't happen, but if it does we exit
        bluetoothConnectionGatt ?: return false

        return if (bluetoothConnectionGatt?.discoverServices() == true) {
            aapsLogger.warn(LTag.PUMPBTCOMM, "Starting to discover GATT Services.")
            true
        } else {
            aapsLogger.error(LTag.PUMPBTCOMM, "Cannot discover GATT Services.")
            false
        }
    }

    fun enableNotifications(): Boolean {
        val result = setNotificationBlocking(UUID.fromString(GattAttributes.SERVICE_RADIO), UUID.fromString(GattAttributes.CHARA_RADIO_RESPONSE_COUNT))
        if (result.resultCode != BLECommOperationResult.RESULT_SUCCESS) {
            aapsLogger.error(LTag.PUMPBTCOMM, "Error setting response count notification")
            return false
        }
        return if (rileyLinkServiceData.isOrange) orangeLink.enableNotifications()
        else true
    }

    fun findRileyLink(rileyLinkAddress: String) {
        directReconnectStage = DirectReconnectStage.IDLE
        lastBoundedDirectReconnectStartedAt = 0L
        aapsLogger.debug(LTag.PUMPBTCOMM, "RileyLink address: $rileyLinkAddress")
        // Must verify that this is a valid MAC, or crash.
        //macAddress = RileyLinkAddress;
        val useScanning = preferences.get(RileylinkBooleanPreferenceKey.OrangeUseScanning)
        if (useScanning) {
            aapsLogger.debug(LTag.PUMPBTCOMM, "Start scan for OrangeLink device.")
            orangeLink.startScan()
        } else {
            rileyLinkDevice = bluetoothAdapter?.getRemoteDevice(rileyLinkAddress)
            // if this succeeds, we get a connection state change callback?
            if (rileyLinkDevice != null) connectGattInternal()
            else aapsLogger.error(LTag.PUMPBTCOMM, "RileyLink device not found with address: $rileyLinkAddress")
        }
    }

    fun connectGatt() {
        directReconnectStage = DirectReconnectStage.IDLE
        lastBoundedDirectReconnectStartedAt = 0L
        val useScanning = preferences.get(RileylinkBooleanPreferenceKey.OrangeUseScanning)
        if (useScanning) {
            aapsLogger.debug(LTag.PUMPBTCOMM, "Start scan for OrangeLink device.")
            orangeLink.startScan()
        } else {
            connectGattInternal()
        }
    }

    // This function must be run on UI thread.
    @SuppressLint("HardwareIds")
    @Synchronized
    fun connectGattInternal(autoConnect: Boolean = true) {
        if (rileyLinkDevice == null) {
            aapsLogger.error(LTag.PUMPBTCOMM, "RileyLink device is null, can't do connectGatt.")
            return
        }
        if (shouldEnforceSingleGattConnection(rileyLinkServiceData.targetDevice) &&
            (isConnected || connectionInProgress || directReconnectStage === DirectReconnectStage.SCANNING)
        ) {
            aapsLogger.debug(
                LTag.PUMPBTCOMM,
                "Ignoring duplicate GATT connection request [connected=$isConnected, connecting=$connectionInProgress, directReconnectStage=$directReconnectStage]"
            )
            return
        }
        if (config.PUMPDRIVERS && ContextCompat.checkSelfPermission(context, "android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) {
            aapsLogger.debug(LTag.PUMPBTCOMM, "no permission")
            return
        }
        manualDisconnect = false
        connectionInProgress = true
        activeConnectionUsesAutoConnect = autoConnect
        bluetoothConnectionGatt = rileyLinkDevice?.connectGatt(context, autoConnect, bluetoothGattCallback)
        // , BluetoothDevice.TRANSPORT_LE
        if (bluetoothConnectionGatt == null) {
            connectionInProgress = false
            aapsLogger.error(LTag.PUMPBTCOMM, "Failed to connect to Bluetooth Low Energy device at " + bluetoothAdapter?.address)
        } else {
            if (gattDebugEnabled) aapsLogger.debug(LTag.PUMPBTCOMM, "GATT connection requested [autoConnect=$autoConnect]")
            bluetoothConnectionGatt?.device?.name?.let { deviceName ->
                // Update stored name upon connecting (also for backwards compatibility for device where a name was not yet stored)
                if (StringUtils.isNotEmpty(deviceName)) preferences.put(RileyLinkStringKey.Name, deviceName)
                else preferences.remove(RileyLinkStringKey.Name)
                rileyLinkServiceData.rileyLinkName = deviceName
                rileyLinkServiceData.rileyLinkAddress = bluetoothConnectionGatt?.device?.address
            }
        }
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun disconnect() {
        manualDisconnect = true
        directReconnectStage = DirectReconnectStage.IDLE
        orangeLink.stopScan()
        connectionInProgress = false
        isConnected = false
        invalidateActiveConnection("manual_disconnect")
        aapsLogger.warn(LTag.PUMPBTCOMM, "Closing GATT connection")
        // Close old connection
        if (bluetoothConnectionGatt != null) {
            // Not sure if to disconnect or to close first..
            bluetoothConnectionGatt?.disconnect()
        }
    }

    @SuppressLint("MissingPermission")
    fun close() {
        bluetoothConnectionGatt?.close()
        bluetoothConnectionGatt = null
        connectionInProgress = false
        directReconnectStage = DirectReconnectStage.IDLE
    }

    @Synchronized
    internal fun onOrangeLinkDirectReconnectScanResult(device: BluetoothDevice) {
        if (manualDisconnect || directReconnectStage !== DirectReconnectStage.SCANNING) return
        directReconnectStage = DirectReconnectStage.CONNECTING
        rileyLinkDevice = device
        connectionInProgress = false
        aapsLogger.info(LTag.PUMPBTCOMM, "OrangeLink bounded reconnect scan found the configured device; trying direct GATT")
        connectGattInternal(autoConnect = false)
        if (!connectionInProgress && !isConnected) {
            directReconnectStage = DirectReconnectStage.IDLE
            aapsLogger.warn(LTag.PUMPBTCOMM, "OrangeLink direct reconnect could not be started; falling back to automatic connection")
            connectGattInternal(autoConnect = true)
        }
    }

    @Synchronized
    internal fun onOrangeLinkDirectReconnectScanFailed(reason: String) {
        if (directReconnectStage !== DirectReconnectStage.SCANNING) return
        directReconnectStage = DirectReconnectStage.IDLE
        connectionInProgress = false
        if (manualDisconnect) return
        aapsLogger.warn(LTag.PUMPBTCOMM, "OrangeLink bounded reconnect scan failed [$reason]; falling back to automatic connection")
        connectGattInternal(autoConnect = true)
    }

    private fun startBoundedOrangeLinkDirectReconnect(): Boolean {
        val now = SystemClock.elapsedRealtime()
        val shouldStart = shouldTryBoundedDirectReconnect(
            targetDevice = rileyLinkServiceData.targetDevice,
            isOrangeLink = rileyLinkServiceData.isOrange,
            scanningEnabled = preferences.get(RileylinkBooleanPreferenceKey.OrangeUseScanning),
            manualDisconnect = manualDisconnect,
            activeConnectionUsesAutoConnect = activeConnectionUsesAutoConnect,
            recoveryAlreadyInProgress = directReconnectStage !== DirectReconnectStage.IDLE,
            reconnectCooldownElapsed = lastBoundedDirectReconnectStartedAt == 0L ||
                now - lastBoundedDirectReconnectStartedAt >= DIRECT_RECONNECT_COOLDOWN_MS
        )
        if (!shouldStart) return false

        lastBoundedDirectReconnectStartedAt = now
        directReconnectStage = DirectReconnectStage.SCANNING
        connectionInProgress = false
        aapsLogger.info(
            LTag.PUMPBTCOMM,
            "OrangeLink GATT disconnected; starting one bounded ${OrangeLinkImpl.DIRECT_RECONNECT_TIME_OUT} ms scan before automatic fallback"
        )
        orangeLink.startDirectReconnectScan()
        return true
    }

    @SuppressLint("MissingPermission")
    fun setNotificationBlocking(serviceUUID: UUID?, charaUUID: UUID?): BLECommOperationResult {
        val retValue = BLECommOperationResult()
        val gatt = bluetoothConnectionGatt
        if (gatt == null) {
            aapsLogger.error(LTag.PUMPBTCOMM, "setNotification_blocking: not configured!")
            retValue.resultCode = BLECommOperationResult.RESULT_NOT_CONFIGURED
            return retValue
        }
        gattOperationSema.acquire()
        try {
            SystemClock.sleep(1) // attempting to yield thread, to make sequence of events easier to follow
            if (!isCurrentGatt(gatt)) {
                retValue.resultCode = BLECommOperationResult.RESULT_NOT_CONFIGURED
                return retValue
            }
            if (mCurrentOperation != null) {
                retValue.resultCode = BLECommOperationResult.RESULT_BUSY
                return retValue
            }
            val service = gatt.getService(serviceUUID)
            if (service == null) {
                // Catch if the service is not supported by the BLE device
                retValue.resultCode = BLECommOperationResult.RESULT_NONE
                aapsLogger.error(LTag.PUMPBTCOMM, "BT Device not supported")
                // TODO: 11/07/2016 UI update for user
                // xyz rileyLinkServiceData.setServiceState(RileyLinkServiceState.BluetoothError, RileyLinkError.NoBluetoothAdapter);
                return retValue
            }
            val chara = service.getCharacteristic(charaUUID)
                ?: return retValue.apply { resultCode = BLECommOperationResult.RESULT_NONE }
            // Tell Android that we want the notifications
            if (!gatt.setCharacteristicNotification(chara, true)) {
                aapsLogger.error(LTag.PUMPBTCOMM, "Failed to enable local characteristic notification")
                return retValue.apply { resultCode = BLECommOperationResult.RESULT_FAILED }
            }
            val descriptors = chara.descriptors
            if (descriptors.isEmpty()) return retValue.apply { resultCode = BLECommOperationResult.RESULT_NONE }
            if (gattDebugEnabled) for (descriptor in descriptors) aapsLogger.debug(LTag.PUMPBTCOMM, "Found descriptor: $descriptor")
            // Tell the remote device to send the notifications
            val operation = DescriptorWriteOperation(aapsLogger, gatt, descriptors[0], BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            mCurrentOperation = operation
            operation.execute(this)
            retValue.resultCode = operation.resultCode()
        } finally {
            mCurrentOperation = null
            gattOperationSema.release()
        }
        return retValue
    }

    // call from main
    fun writeCharacteristicBlocking(serviceUUID: UUID, charaUUID: UUID, value: ByteArray): BLECommOperationResult {
        val retValue = BLECommOperationResult()
        val gatt = bluetoothConnectionGatt
        if (gatt == null) {
            aapsLogger.error(LTag.PUMPBTCOMM, "writeCharacteristic_blocking: not configured!")
            retValue.resultCode = BLECommOperationResult.RESULT_NOT_CONFIGURED
            return retValue
        }
        retValue.value = value
        gattOperationSema.acquire()
        try {
            SystemClock.sleep(1) // attempting to yield thread, to make sequence of events easier to follow
            if (!isCurrentGatt(gatt)) {
                retValue.resultCode = BLECommOperationResult.RESULT_NOT_CONFIGURED
                return retValue
            }
            if (mCurrentOperation != null) {
                retValue.resultCode = BLECommOperationResult.RESULT_BUSY
                return retValue
            }
            val service = gatt.getService(serviceUUID)
            if (service == null) {
                // Catch if the service is not supported by the BLE device
                // GGW: Tue Jul 12 01:14:01 UTC 2016: This can also happen if the
                // app that created the bluetoothConnectionGatt has been destroyed/created,
                // e.g. when the user switches from portrait to landscape.
                retValue.resultCode = BLECommOperationResult.RESULT_NONE
                aapsLogger.error(LTag.PUMPBTCOMM, "BT Device not supported")
                // TODO: 11/07/2016 UI update for user
                // xyz rileyLinkServiceData.setServiceState(RileyLinkServiceState.BluetoothError, RileyLinkError.NoBluetoothAdapter);
                return retValue
            }
            val chara = service.getCharacteristic(charaUUID)
                ?: return retValue.apply { resultCode = BLECommOperationResult.RESULT_NOT_CONFIGURED }
            val operation = CharacteristicWriteOperation(aapsLogger, gatt, chara, value)
            mCurrentOperation = operation
            operation.execute(this)
            retValue.resultCode = operation.resultCode()
        } finally {
            mCurrentOperation = null
            gattOperationSema.release()
        }
        return retValue
    }

    fun readCharacteristicBlocking(serviceUUID: UUID?, charaUUID: UUID?): BLECommOperationResult {
        val retValue = BLECommOperationResult()
        val gatt = bluetoothConnectionGatt
        if (gatt == null) {
            aapsLogger.error(LTag.PUMPBTCOMM, "readCharacteristic_blocking: not configured!")
            retValue.resultCode = BLECommOperationResult.RESULT_NOT_CONFIGURED
            return retValue
        }

        gattOperationSema.acquire()
        try {
            SystemClock.sleep(1) // attempting to yield thread, to make sequence of events easier to follow
            if (!isCurrentGatt(gatt)) {
                retValue.resultCode = BLECommOperationResult.RESULT_NOT_CONFIGURED
                return retValue
            }
            if (mCurrentOperation != null) {
                retValue.resultCode = BLECommOperationResult.RESULT_BUSY
                return retValue
            }
            val service = gatt.getService(serviceUUID)
            if (service == null) {
                // Catch if the service is not supported by the BLE device
                retValue.resultCode = BLECommOperationResult.RESULT_NONE
                aapsLogger.error(LTag.PUMPBTCOMM, "BT Device not supported")
                // TODO: 11/07/2016 UI update for user
                // xyz rileyLinkServiceData.setServiceState(RileyLinkServiceState.BluetoothError, RileyLinkError.NoBluetoothAdapter);
                return retValue
            }
            val chara = service.getCharacteristic(charaUUID)
                ?: return retValue.apply { resultCode = BLECommOperationResult.RESULT_NOT_CONFIGURED }
            val operation = CharacteristicReadOperation(aapsLogger, gatt, chara)
            mCurrentOperation = operation
            operation.execute(this)
            retValue.resultCode = operation.resultCode()
            if (retValue.resultCode == BLECommOperationResult.RESULT_SUCCESS) retValue.value = operation.value
        } finally {
            mCurrentOperation = null
            gattOperationSema.release()
        }

        return retValue
    }

    private fun getGattStatusMessage(status: Int): String =
        when (status) {
            BluetoothGatt.GATT_SUCCESS             -> "SUCCESS"
            BluetoothGatt.GATT_FAILURE             -> "FAILED"
            BluetoothGatt.GATT_WRITE_NOT_PERMITTED -> "NOT PERMITTED"
            133                                    -> "Found the strange 133 bug"
            else                                   -> "UNKNOWN ($status)"
        }

    init {
        //orangeLink.rileyLinkBLE = this;
        bluetoothGattCallback = object : BluetoothGattCallback() {
            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
            override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
                super.onCharacteristicChanged(gatt, characteristic)
                if (!isCurrentGatt(gatt)) return
                if (gattDebugEnabled) {
                    aapsLogger.debug(LTag.PUMPBTCOMM, "${ThreadUtil.sig()}onCharacteristicChanged ${GattAttributes.lookup(characteristic.uuid)} ${ByteUtil.getHex(characteristic.value)}")
                    if (characteristic.uuid == UUID.fromString(GattAttributes.CHARA_RADIO_RESPONSE_COUNT))
                        aapsLogger.debug(LTag.PUMPBTCOMM, "Response Count is " + ByteUtil.shortHexString(characteristic.value))
                }
                if (characteristic.uuid == UUID.fromString(GattAttributes.CHARA_RADIO_RESPONSE_COUNT))
                    radioResponseCountNotified?.run()
                orangeLink.onCharacteristicChanged(gatt.device.address, characteristic, characteristic.value)
            }

            @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
            override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                super.onCharacteristicRead(gatt, characteristic, status)
                if (!isCurrentGatt(gatt)) return
                val statusMessage = getGattStatusMessage(status)
                if (gattDebugEnabled)
                    aapsLogger.debug(LTag.PUMPBTCOMM, "${ThreadUtil.sig()}onCharacteristicRead (${GattAttributes.lookup(characteristic.uuid)}) $statusMessage:${ByteUtil.getHex(characteristic.value)}")
                mCurrentOperation?.gattOperationCompletionCallback(characteristic.uuid, characteristic.value, status)
            }

            @Suppress("DEPRECATION")
            override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
                super.onCharacteristicWrite(gatt, characteristic, status)
                if (!isCurrentGatt(gatt)) return
                val uuidString = GattAttributes.lookup(characteristic.uuid)
                if (gattDebugEnabled)
                    aapsLogger.debug(LTag.PUMPBTCOMM, "${ThreadUtil.sig()}onCharacteristicWrite ${getGattStatusMessage(status)} $uuidString ${ByteUtil.shortHexString(characteristic.value)}")
                mCurrentOperation?.gattOperationCompletionCallback(characteristic.uuid, characteristic.value, status)
            }

            @SuppressLint("MissingPermission")
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                super.onConnectionStateChange(gatt, status, newState)
                if (!isCurrentGatt(gatt)) {
                    aapsLogger.debug(LTag.PUMPBTCOMM, "Ignoring stale GATT connection callback [status=$status newState=$newState]")
                    return
                }

                // https://github.com/NordicSemiconductor/puck-central-android/blob/master/PuckCentral/app/src/main/java/no/nordicsemi/puckcentral/bluetooth/gatt/GattManager.java#L117
                if (status == 133) {
                    if (rileyLinkServiceData.targetDevice !== RileyLinkTargetDevice.MedtronicPump) {
                        // Preserve the original behavior for Omnipod and every non-Medtronic
                        // target; the automatic recovery below was validated only for OrangeLink.
                        aapsLogger.error(LTag.PUMPBTCOMM, "Got the status 133 bug, closing gatt")
                        disconnect()
                        SystemClock.sleep(500)
                        return
                    }
                    val reconnect = shouldReconnectAfterGatt133(
                        targetDevice = rileyLinkServiceData.targetDevice,
                        manualDisconnect = manualDisconnect
                    )
                    aapsLogger.error(LTag.PUMPBTCOMM, "Got the status 133 bug, closing gatt [reconnect=$reconnect]")
                    connectionInProgress = false
                    isConnected = false
                    invalidateActiveConnection("gatt_133")
                    rileyLinkUtil.sendBroadcastMessage(RileyLinkConst.Intents.RileyLinkDisconnected)
                    gatt.close()
                    if (bluetoothConnectionGatt === gatt) bluetoothConnectionGatt = null
                    SystemClock.sleep(500)
                    if (reconnect && !startBoundedOrangeLinkDirectReconnect()) {
                        directReconnectStage = DirectReconnectStage.IDLE
                        connectGattInternal(autoConnect = true)
                    }
                    return
                }
                if (gattDebugEnabled) {
                    val stateMessage: String = when (newState) {
                        BluetoothProfile.STATE_CONNECTED     -> "CONNECTED"
                        BluetoothProfile.STATE_CONNECTING    -> "CONNECTING"
                        BluetoothProfile.STATE_DISCONNECTED  -> "DISCONNECTED"
                        BluetoothProfile.STATE_DISCONNECTING -> "DISCONNECTING"
                        else                                 -> "UNKNOWN newState ($newState)"
                    }

                    aapsLogger.warn(LTag.PUMPBTCOMM, "onConnectionStateChange " + getGattStatusMessage(status) + " " + stateMessage)
                }
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    if (status == BluetoothGatt.GATT_SUCCESS) {
                        aapsLogger.info(LTag.PUMPBTCOMM, "GATT connection established [autoConnect=$activeConnectionUsesAutoConnect]")
                        rileyLinkUtil.sendBroadcastMessage(RileyLinkConst.Intents.BluetoothConnected)
                    }
                    else aapsLogger.debug(LTag.PUMPBTCOMM, "BT State connected, GATT status $status (${getGattStatusMessage(status)})")
                } else if (newState == BluetoothProfile.STATE_CONNECTING || newState == BluetoothProfile.STATE_DISCONNECTING) {
                    if (newState == BluetoothProfile.STATE_DISCONNECTING) invalidateActiveConnection("gatt_disconnecting")
                    aapsLogger.debug(LTag.PUMPBTCOMM, "We are in ${if (status == BluetoothProfile.STATE_CONNECTING) "Connecting" else "Disconnecting"} state.")
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    val shouldFallbackToAutoConnect = !manualDisconnect && (!activeConnectionUsesAutoConnect ||
                        (rileyLinkServiceData.targetDevice === RileyLinkTargetDevice.MedtronicPump && rileyLinkServiceData.isOrange))
                    connectionInProgress = !manualDisconnect && activeConnectionUsesAutoConnect
                    isConnected = false
                    invalidateActiveConnection("gatt_disconnected")
                    rileyLinkUtil.sendBroadcastMessage(RileyLinkConst.Intents.RileyLinkDisconnected)
                    if (manualDisconnect) close()
                    else if (shouldFallbackToAutoConnect) {
                        gatt.close()
                        bluetoothConnectionGatt = null
                        connectionInProgress = false
                        if (!startBoundedOrangeLinkDirectReconnect()) {
                            directReconnectStage = DirectReconnectStage.IDLE
                            aapsLogger.warn(LTag.PUMPBTCOMM, "Direct GATT connection failed; falling back to automatic connection")
                            connectGattInternal(autoConnect = true)
                        }
                    }
                    aapsLogger.warn(LTag.PUMPBTCOMM, "RileyLink Disconnected.")
                } else {
                    aapsLogger.warn(LTag.PUMPBTCOMM, String.format(Locale.ENGLISH, "Some other state: (status=%d, newState=%d)", status, newState))
                }
            }

            @Suppress("DEPRECATION")
            override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                super.onDescriptorWrite(gatt, descriptor, status)
                if (!isCurrentGatt(gatt)) return
                if (gattDebugEnabled)
                    aapsLogger.warn(LTag.PUMPBTCOMM, "onDescriptorWrite ${GattAttributes.lookup(descriptor.uuid)} ${getGattStatusMessage(status)} written: ${ByteUtil.getHex(descriptor.value)}")
                mCurrentOperation?.gattOperationCompletionCallback(descriptor.uuid, descriptor.value, status)
            }

            @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
            override fun onDescriptorRead(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                super.onDescriptorRead(gatt, descriptor, status)
                if (!isCurrentGatt(gatt)) return
                mCurrentOperation?.gattOperationCompletionCallback(descriptor.uuid, descriptor.value, status)
                if (gattDebugEnabled)
                    aapsLogger.warn(LTag.PUMPBTCOMM, "onDescriptorRead " + getGattStatusMessage(status) + " status " + descriptor)
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                super.onMtuChanged(gatt, mtu, status)
                if (gattDebugEnabled)
                    aapsLogger.warn(LTag.PUMPBTCOMM, "onMtuChanged $mtu status $status")
            }

            override fun onReadRemoteRssi(gatt: BluetoothGatt, rssi: Int, status: Int) {
                super.onReadRemoteRssi(gatt, rssi, status)
                if (gattDebugEnabled)
                    aapsLogger.warn(LTag.PUMPBTCOMM, "onReadRemoteRssi " + getGattStatusMessage(status) + ": " + rssi)
            }

            override fun onReliableWriteCompleted(gatt: BluetoothGatt, status: Int) {
                super.onReliableWriteCompleted(gatt, status)
                if (gattDebugEnabled)
                    aapsLogger.warn(LTag.PUMPBTCOMM, "onReliableWriteCompleted status $status")
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                super.onServicesDiscovered(gatt, status)
                if (!isCurrentGatt(gatt)) return
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    val services = gatt.services
                    var rileyLinkFound = false
                    orangeLink.resetOrangeLinkData()
                    val stringBuilder = StringBuilder("RileyLink Device Debug\n")
                    for (service in services) {
                        val uuidService = service.uuid
                        if (isAnyRileyLinkServiceFound(service)) {
                            rileyLinkFound = true
                        }
                        if (gattDebugEnabled) {
                            debugService(service, 0, stringBuilder)
                        }
                        orangeLink.checkIsOrange(uuidService)
                    }
                    if (gattDebugEnabled) {
                        aapsLogger.warn(LTag.PUMPBTCOMM, stringBuilder.toString())
                        aapsLogger.warn(LTag.PUMPBTCOMM, "onServicesDiscovered " + getGattStatusMessage(status))
                    }
                    aapsLogger.info(LTag.PUMPBTCOMM, "Gatt device is RileyLink device: $rileyLinkFound")
                    if (rileyLinkFound) {
                        isConnected = true
                        connectionInProgress = false
                        if (!activeConnectionUsesAutoConnect && directReconnectStage === DirectReconnectStage.CONNECTING) {
                            directReconnectStage = DirectReconnectStage.IDLE
                            aapsLogger.info(LTag.PUMPBTCOMM, "OrangeLink bounded direct reconnect completed")
                        }
                        rileyLinkUtil.sendBroadcastMessage(RileyLinkConst.Intents.RileyLinkReady)
                    } else {
                        isConnected = false
                        connectionInProgress = false
                        rileyLinkServiceData.setServiceState(
                            RileyLinkServiceState.RileyLinkError,
                            RileyLinkError.DeviceIsNotRileyLink
                        )
                    }
                } else {
                    connectionInProgress = false
                    aapsLogger.debug(LTag.PUMPBTCOMM, "onServicesDiscovered " + getGattStatusMessage(status))
                    rileyLinkUtil.sendBroadcastMessage(RileyLinkConst.Intents.RileyLinkGattFailed)
                }
            }
        }
    }

    companion object {

        internal fun shouldUseDirectGattConnection(targetDevice: RileyLinkTargetDevice, scanConfirmed: Boolean): Boolean =
            scanConfirmed && targetDevice === RileyLinkTargetDevice.MedtronicPump

        internal fun isConnectionGenerationCurrent(expected: Long, current: Long, connected: Boolean): Boolean =
            connected && expected == current

        internal fun shouldEnforceSingleGattConnection(targetDevice: RileyLinkTargetDevice): Boolean =
            targetDevice === RileyLinkTargetDevice.MedtronicPump

        internal fun shouldReconnectAfterGatt133(targetDevice: RileyLinkTargetDevice, manualDisconnect: Boolean): Boolean =
            !manualDisconnect && targetDevice === RileyLinkTargetDevice.MedtronicPump

        internal fun shouldTryBoundedDirectReconnect(
            targetDevice: RileyLinkTargetDevice,
            isOrangeLink: Boolean,
            @Suppress("UNUSED_PARAMETER") scanningEnabled: Boolean,
            manualDisconnect: Boolean,
            @Suppress("UNUSED_PARAMETER") activeConnectionUsesAutoConnect: Boolean,
            recoveryAlreadyInProgress: Boolean,
            reconnectCooldownElapsed: Boolean
        ): Boolean =
            targetDevice === RileyLinkTargetDevice.MedtronicPump &&
                isOrangeLink &&
                !manualDisconnect &&
                !recoveryAlreadyInProgress &&
                reconnectCooldownElapsed

        private const val DIRECT_RECONNECT_COOLDOWN_MS = 5 * 60_000L
    }
}
