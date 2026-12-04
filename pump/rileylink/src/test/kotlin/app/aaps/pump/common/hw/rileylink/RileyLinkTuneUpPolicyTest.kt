package app.aaps.pump.common.hw.rileylink

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class RileyLinkTuneUpPolicyTest {

    @Test
    fun `automatic tuning remains enabled for a classic RileyLink target that supports it`() {
        assertThat(shouldStartAutomaticTuneUp(tuneUpEnabled = true, isOrangeLink = false)).isTrue()
    }

    @Test
    fun `automatic tuning is disabled for OrangeLink while manual tuning remains available`() {
        assertThat(shouldStartAutomaticTuneUp(tuneUpEnabled = true, isOrangeLink = true)).isFalse()
    }

    @Test
    fun `automatic tuning remains disabled for targets that do not support it`() {
        assertThat(shouldStartAutomaticTuneUp(tuneUpEnabled = false, isOrangeLink = false)).isFalse()
    }

    @Test
    fun `failed tuning restores a valid last good frequency`() {
        assertThat(shouldRestoreLastGoodFrequency(tunedFrequency = 0.0, lastGoodFrequency = 868.3, lastGoodFrequencyIsValid = true)).isTrue()
    }

    @Test
    fun `failed tuning cannot restore a missing or out of range frequency`() {
        assertThat(shouldRestoreLastGoodFrequency(tunedFrequency = 0.0, lastGoodFrequency = 0.0, lastGoodFrequencyIsValid = true)).isFalse()
        assertThat(shouldRestoreLastGoodFrequency(tunedFrequency = 0.0, lastGoodFrequency = 868.3, lastGoodFrequencyIsValid = false)).isFalse()
    }
}
