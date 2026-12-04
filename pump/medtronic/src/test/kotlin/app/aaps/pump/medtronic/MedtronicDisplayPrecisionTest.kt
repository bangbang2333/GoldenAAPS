package app.aaps.pump.medtronic

import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntry
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryEntryType
import app.aaps.pump.medtronic.data.dto.TempBasalPair
import app.aaps.pump.medtronic.defs.MedtronicDeviceType
import app.aaps.pump.medtronic.dialog.MedtronicHistoryChineseFormatter
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.jupiter.api.Test

class MedtronicDisplayPrecisionTest {

    private val rates = listOf(
        0.0 to "0.00",
        0.05 to "0.05",
        0.10 to "0.10",
        0.15 to "0.15",
        0.15000000000000002 to "0.15", // The same rate decoded from pump history.
        0.25 to "0.25",
        0.65 to "0.65",
        0.80 to "0.80",
        1.05 to "1.05",
        3.35 to "3.35"
    )

    @Test
    fun `all temporary basal translations preserve 005 steps`() {
        val formats = stringResources("mdt_tbr_remaining")
        assertThat(formats.keys).containsAtLeast("values", "values-zh-rCN")
        for ((qualifier, format) in formats) {
            for (locale in listOf(Locale.US, Locale.CHINA, Locale.GERMANY)) {
                for ((rate, expected) in rates) {
                    val rendered = String.format(locale, format, rate, 29)
                    val renderedRate = Regex("^[0-9]+[.,][0-9]+").find(rendered)?.value
                    val localizedExpected = if (locale == Locale.GERMANY) expected.replace('.', ',') else expected
                    assertWithMessage("$qualifier / $locale / $rate").that(renderedRate).isEqualTo(localizedExpected)
                    assertThat(rendered).contains("29")
                }
            }
        }
    }

    @Test
    fun `reported Chinese temporary basal shows 015 rather than 02`() {
        val format = stringResources("mdt_tbr_remaining").getValue("values-zh-rCN")
        assertThat(String.format(Locale.CHINA, format, 0.15, 29)).isEqualTo("0.15 U/h（剩余 29 分钟）")
        assertThat(String.format(Locale.CHINA, format, 0.0, 30)).isEqualTo("0.00 U/h（剩余 30 分钟）")
    }

    @Test
    fun `last bolus preserves hundredths for supported Medtronic models`() {
        val formats = stringResources("mdt_last_bolus")
        assertThat(formats).isNotEmpty()
        for (format in formats.values) {
            for ((amount, expected) in rates) {
                assertThat(String.format(Locale.US, format, amount, "U", "now")).isEqualTo("$expected U (now)")
            }
        }
    }

    @Test
    fun `history precision and zero temporary basal remain unchanged`() {
        for ((rate, expected) in listOf(0.15 to "0.150", 0.15000000000000002 to "0.150", 0.0 to "0.000")) {
            val pair = TempBasalPair(rate, false, 30)
            val entry = PumpHistoryEntry().apply {
                setEntryType(MedtronicDeviceType.Medtronic_712, PumpHistoryEntryType.TempBasalCombined)
                addDecodedData("Object", pair)
            }
            assertThat(MedtronicHistoryChineseFormatter.value(entry)).isEqualTo("速率：$expected U/h，时长：30 分钟")
            assertThat(pair.insulinRate).isEqualTo(rate)
            assertThat(pair.isCancelTBR).isFalse()
        }
    }

    // Read the actual resources, so changing a translation back to one decimal fails this test.
    private fun stringResources(name: String): Map<String, String> {
        val resourceRoot = File("src/main/res")
        assertThat(resourceRoot.isDirectory).isTrue()
        val builder = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder()
        return resourceRoot.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.startsWith("values") }
            .mapNotNull { directory ->
                val stringsFile = File(directory, "strings.xml")
                if (!stringsFile.isFile) return@mapNotNull null
                val strings = builder.parse(stringsFile).getElementsByTagName("string")
                (0 until strings.length).firstNotNullOfOrNull { index ->
                    val node = strings.item(index)
                    if (node.attributes.getNamedItem("name").nodeValue == name) directory.name to node.textContent else null
                }
            }.toMap()
    }
}
