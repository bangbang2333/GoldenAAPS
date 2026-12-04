package app.aaps.pump.medtronic.dialog

import app.aaps.core.utils.DateTimeUtil
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntry
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntryType
import app.aaps.pump.medtronic.defs.MedtronicDeviceType
import app.aaps.pump.medtronic.keys.MedtronicStringNonKey
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.reset
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class MedtronicHistoryDisplayCacheTest : TestBaseWithProfile() {

    @Test
    fun `cache survives recreation and deduplicates pump record`() {
        whenever(preferences.get(MedtronicStringNonKey.HistoryDisplayCache)).thenReturn("")
        val entry = PumpHistoryEntry().apply {
            setEntryType(MedtronicDeviceType.Medtronic_522, PumpHistoryEntryType.LowBattery)
            atechDateTime = DateTimeUtil.toATechDate(System.currentTimeMillis())
            displayableValue = "Low Battery"
        }
        val cache = MedtronicHistoryDisplayCache(preferences, aapsLogger)
        cache.merge(listOf(entry, entry))

        val json = argumentCaptor<String>().also {
            verify(preferences).put(eq(MedtronicStringNonKey.HistoryDisplayCache), it.capture())
        }.firstValue
        reset(preferences)
        whenever(preferences.get(MedtronicStringNonKey.HistoryDisplayCache)).thenReturn(json)

        val restored = MedtronicHistoryDisplayCache(preferences, aapsLogger).snapshot()
        assertThat(restored).hasSize(1)
        assertThat(restored.single().entryType).isEqualTo(PumpHistoryEntryType.LowBattery)
        assertThat(restored.single().displayableValue).isEqualTo("Low Battery")
    }

    @Test
    fun `local TBR outcome is persisted and clearly separated from pump history`() {
        whenever(preferences.get(MedtronicStringNonKey.HistoryDisplayCache)).thenReturn("")
        val cache = MedtronicHistoryDisplayCache(preferences, aapsLogger)

        cache.recordTbrCommand(
            MedtronicLocalTbrOperation.SET,
            MedtronicLocalTbrOutcome.NOT_SENT,
            requestedRate = 0.0,
            requestedDurationMinutes = 120
        )

        val json = argumentCaptor<String>().also {
            verify(preferences).put(eq(MedtronicStringNonKey.HistoryDisplayCache), it.capture())
        }.firstValue
        reset(preferences)
        whenever(preferences.get(MedtronicStringNonKey.HistoryDisplayCache)).thenReturn(json)

        val restored = MedtronicHistoryDisplayCache(preferences, aapsLogger).snapshot().single()
        assertThat(restored.isLocalTbrCommand).isTrue()
        assertThat(restored.localTbrOperation).isEqualTo(MedtronicLocalTbrOperation.SET.name)
        assertThat(restored.localTbrOutcome).isEqualTo(MedtronicLocalTbrOutcome.NOT_SENT.name)
        assertThat(restored.requestedRate).isEqualTo(0.0)
        assertThat(restored.requestedDurationMinutes).isEqualTo(120)
        assertThat(restored.group).isEqualTo(app.aaps.pump.common.defs.PumpHistoryEntryGroup.All)
    }

    @Test
    fun `pump change clears persisted display-only history`() {
        whenever(preferences.get(MedtronicStringNonKey.HistoryDisplayCache)).thenReturn("")
        val cache = MedtronicHistoryDisplayCache(preferences, aapsLogger)
        cache.recordTbrCommand(MedtronicLocalTbrOperation.SET, MedtronicLocalTbrOutcome.NOT_SENT)
        reset(preferences)

        cache.clearForPumpChange()

        verify(preferences).put(MedtronicStringNonKey.HistoryDisplayCache, "[]")
        assertThat(cache.snapshot()).isEmpty()
    }
}
