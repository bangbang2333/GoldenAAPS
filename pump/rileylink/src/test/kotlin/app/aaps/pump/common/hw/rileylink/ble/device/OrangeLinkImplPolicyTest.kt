package app.aaps.pump.common.hw.rileylink.ble.device

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class OrangeLinkImplPolicyTest {

    @Test
    fun `heartbeat is logged on version change or after the diagnostic interval`() {
        assertThat(OrangeLinkImpl.shouldLogHeartbeat(versionChanged = true, elapsedSinceLastLogMs = 0)).isTrue()
        assertThat(OrangeLinkImpl.shouldLogHeartbeat(versionChanged = false, elapsedSinceLastLogMs = 60_000)).isFalse()
        assertThat(OrangeLinkImpl.shouldLogHeartbeat(versionChanged = false, elapsedSinceLastLogMs = 15 * 60_000L)).isTrue()
    }

    @Test
    fun `battery percentage is decoded from a valid OrangeLink status notification`() {
        val status = byteArrayOf(
            0xdd.toByte(), 0xfe.toByte(), 0xaa.toByte(),
            0x03, 0x03, 0x01, 0x01,
            0x0b, 0xf2.toByte(), 0x5a,
            0x01, 0x01
        )

        assertThat(OrangeLinkImpl.reportedBatteryPercent(status)).isEqualTo(90)
    }

    @Test
    fun `invalid or incomplete OrangeLink status does not change battery`() {
        val wrongHeader = byteArrayOf(0x00, 0xfe.toByte(), 0xaa.toByte(), 0x03, 0x03, 0x01, 0x01, 0x0b, 0xf2.toByte(), 0x5a)
        val impossiblePercentage = byteArrayOf(0xdd.toByte(), 0xfe.toByte(), 0xaa.toByte(), 0x03, 0x03, 0x01, 0x01, 0x0b, 0xf2.toByte(), 0xff.toByte())

        assertThat(OrangeLinkImpl.reportedBatteryPercent(byteArrayOf(0xdd.toByte(), 0xfe.toByte()))).isNull()
        assertThat(OrangeLinkImpl.reportedBatteryPercent(wrongHeader)).isNull()
        assertThat(OrangeLinkImpl.reportedBatteryPercent(impossiblePercentage)).isNull()
    }
}
