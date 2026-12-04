package app.aaps.pump.common.hw.rileylink.ble.operations

import android.bluetooth.BluetoothGatt
import app.aaps.pump.common.hw.rileylink.ble.RileyLinkBLE
import java.util.UUID
import java.util.concurrent.Semaphore

/**
 * Created by geoff on 5/26/16.
 */
abstract class BLECommOperation {

    var timedOut: Boolean = false
    var interrupted: Boolean = false
    var failed: Boolean = false
    var value: ByteArray? = null
    var operationComplete: Semaphore = Semaphore(0, true)

    // This is to be run on the main thread
    abstract fun execute(comm: RileyLinkBLE)

    open fun gattOperationCompletionCallback(uuid: UUID, value: ByteArray, status: Int) {
        if (status != BluetoothGatt.GATT_SUCCESS) failed = true
        operationComplete.release()
    }

    fun interrupt() {
        interrupted = true
        operationComplete.release()
    }

    fun resultCode(): Int = when {
        timedOut   -> BLECommOperationResult.RESULT_TIMEOUT
        interrupted -> BLECommOperationResult.RESULT_INTERRUPTED
        failed      -> BLECommOperationResult.RESULT_FAILED
        else        -> BLECommOperationResult.RESULT_SUCCESS
    }

    fun getGattOperationTimeout_ms(): Int = 22000
}
