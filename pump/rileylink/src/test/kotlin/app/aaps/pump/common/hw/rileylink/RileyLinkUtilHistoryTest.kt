package app.aaps.pump.common.hw.rileylink

import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.pump.common.hw.rileylink.data.RLHistoryItem
import app.aaps.pump.common.hw.rileylink.data.RLHistoryItem.RLHistoryItemSource
import app.aaps.pump.common.hw.rileylink.defs.RileyLinkTargetDevice
import app.aaps.pump.common.hw.rileylink.keys.RileyLinkStringKey
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.reset
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class RileyLinkUtilHistoryTest : TestBaseWithProfile() {

    @Test
    fun `visible OrangeLink history survives recreation and deduplicates`() {
        whenever(preferences.get(RileyLinkStringKey.HistoryDisplayCache)).thenReturn("")
        val item = object : RLHistoryItem(source = RLHistoryItemSource.RileyLink, targetDevice = RileyLinkTargetDevice.MedtronicPump) {
            override fun getDescription(rh: ResourceHelper): String = "已连接"
        }
        val util = RileyLinkUtil(aapsLogger, context, rh, preferences)
        util.addHistory(item)
        util.addHistory(item)

        val json = argumentCaptor<String>().also {
            verify(preferences).put(eq(RileyLinkStringKey.HistoryDisplayCache), it.capture())
        }.lastValue
        reset(preferences)
        whenever(preferences.get(RileyLinkStringKey.HistoryDisplayCache)).thenReturn(json)

        val restored = RileyLinkUtil(aapsLogger, context, rh, preferences).historySnapshot()
        assertThat(restored).hasSize(1)
        assertThat(restored.single().source).isEqualTo("RileyLink")
        assertThat(restored.single().description).isEqualTo("已连接")
    }
}
