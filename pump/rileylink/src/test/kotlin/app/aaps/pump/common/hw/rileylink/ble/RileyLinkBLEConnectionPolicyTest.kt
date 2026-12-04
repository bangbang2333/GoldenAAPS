package app.aaps.pump.common.hw.rileylink.ble

import app.aaps.pump.common.hw.rileylink.defs.RileyLinkTargetDevice
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class RileyLinkBLEConnectionPolicyTest {

    @Test
    fun `RF response is accepted only from the same connected GATT generation`() {
        assertThat(RileyLinkBLE.isConnectionGenerationCurrent(expected = 4L, current = 4L, connected = true)).isTrue()
        assertThat(RileyLinkBLE.isConnectionGenerationCurrent(expected = 4L, current = 5L, connected = true)).isFalse()
        assertThat(RileyLinkBLE.isConnectionGenerationCurrent(expected = 4L, current = 4L, connected = false)).isFalse()
    }

    @Test
    fun `confirmed Medtronic scan uses direct GATT connection`() {
        assertThat(
            RileyLinkBLE.shouldUseDirectGattConnection(
                targetDevice = RileyLinkTargetDevice.MedtronicPump,
                scanConfirmed = true
            )
        ).isTrue()
    }

    @Test
    fun `Medtronic without a confirmed scan keeps automatic connection`() {
        assertThat(
            RileyLinkBLE.shouldUseDirectGattConnection(
                targetDevice = RileyLinkTargetDevice.MedtronicPump,
                scanConfirmed = false
            )
        ).isFalse()
    }

    @Test
    fun `other RileyLink pumps keep automatic connection after scan`() {
        assertThat(
            RileyLinkBLE.shouldUseDirectGattConnection(
                targetDevice = RileyLinkTargetDevice.Omnipod,
                scanConfirmed = true
            )
        ).isFalse()
    }

    @Test
    fun `single GATT connection guard is limited to Medtronic`() {
        assertThat(RileyLinkBLE.shouldEnforceSingleGattConnection(RileyLinkTargetDevice.MedtronicPump)).isTrue()
        assertThat(RileyLinkBLE.shouldEnforceSingleGattConnection(RileyLinkTargetDevice.Omnipod)).isFalse()
    }

    @Test
    fun `Medtronic status 133 reconnects unless disconnect was requested`() {
        assertThat(
            RileyLinkBLE.shouldReconnectAfterGatt133(
                targetDevice = RileyLinkTargetDevice.MedtronicPump,
                manualDisconnect = false
            )
        ).isTrue()
        assertThat(
            RileyLinkBLE.shouldReconnectAfterGatt133(
                targetDevice = RileyLinkTargetDevice.MedtronicPump,
                manualDisconnect = true
            )
        ).isFalse()
        assertThat(
            RileyLinkBLE.shouldReconnectAfterGatt133(
                targetDevice = RileyLinkTargetDevice.Omnipod,
                manualDisconnect = false
            )
        ).isFalse()
    }

    @Test
    fun `bounded direct reconnect is limited to one Medtronic OrangeLink scan`() {
        assertThat(
            RileyLinkBLE.shouldTryBoundedDirectReconnect(
                targetDevice = RileyLinkTargetDevice.MedtronicPump,
                isOrangeLink = true,
                scanningEnabled = true,
                manualDisconnect = false,
                activeConnectionUsesAutoConnect = false,
                recoveryAlreadyInProgress = false,
                reconnectCooldownElapsed = true
            )
        ).isTrue()

        val policies = listOf(
            RileyLinkBLE.shouldTryBoundedDirectReconnect(
                RileyLinkTargetDevice.Omnipod, true, true, false, false, false, true
            ),
            RileyLinkBLE.shouldTryBoundedDirectReconnect(
                RileyLinkTargetDevice.MedtronicPump, false, true, false, false, false, true
            ),
            RileyLinkBLE.shouldTryBoundedDirectReconnect(
                RileyLinkTargetDevice.MedtronicPump, true, false, false, false, false, true
            ),
            RileyLinkBLE.shouldTryBoundedDirectReconnect(
                RileyLinkTargetDevice.MedtronicPump, true, true, true, false, false, true
            ),
            RileyLinkBLE.shouldTryBoundedDirectReconnect(
                RileyLinkTargetDevice.MedtronicPump, true, true, false, true, false, true
            ),
            RileyLinkBLE.shouldTryBoundedDirectReconnect(
                RileyLinkTargetDevice.MedtronicPump, true, true, false, false, true, true
            ),
            RileyLinkBLE.shouldTryBoundedDirectReconnect(
                RileyLinkTargetDevice.MedtronicPump, true, true, false, false, false, false
            )
        )
        assertThat(policies).containsExactly(false, false, true, false, true, false, false).inOrder()
    }
}
