package app.aaps.pump.medtronic.dialog

import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntry
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntryType
import app.aaps.pump.medtronic.data.dto.TempBasalPair
import app.aaps.pump.medtronic.defs.MedtronicDeviceType
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class MedtronicHistoryChineseFormatterUTest {

    @Test
    fun `every Medtronic history type has a Chinese display name`() {
        PumpHistoryEntryType.entries.forEach { type ->
            assertThat(MedtronicHistoryChineseFormatter.typeName(type)).isNotEmpty()
        }
    }

    @Test
    fun `temporary basal details are fully Chinese`() {
        val entry = PumpHistoryEntry().apply {
            setEntryType(MedtronicDeviceType.Medtronic_712, PumpHistoryEntryType.TempBasalCombined)
            addDecodedData("Object", TempBasalPair(1.0, false, 30))
        }
        assertThat(MedtronicHistoryChineseFormatter.typeName(entry.entryType)).isEqualTo("临时基础率")
        assertThat(MedtronicHistoryChineseFormatter.value(entry)).isEqualTo("速率：1.000 U/h，时长：30 分钟")
    }

    @Test
    fun `temporary basal cancellation is fully Chinese`() {
        val entry = PumpHistoryEntry().apply {
            setEntryType(MedtronicDeviceType.Medtronic_712, PumpHistoryEntryType.TempBasalCombined)
            addDecodedData("Object", TempBasalPair(0.0, false, 0))
        }
        assertThat(MedtronicHistoryChineseFormatter.value(entry)).isEqualTo("取消临时基础率")
    }
}
