package app.aaps.pump.medtronic.comm.history

import app.aaps.pump.medtronic.MedtronicTestBase
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class RawHistoryPageUTest : MedtronicTestBase() {

    @Test
    fun `zero filled complete page marks end of history`() {
        val page = RawHistoryPage(aapsLogger)

        page.appendData(ByteArray(1024))

        assertThat(page.isEmpty).isTrue()
    }

    @Test
    fun `page containing history data does not mark end of history`() {
        val data = ByteArray(1024)
        data[0] = 1
        val page = RawHistoryPage(aapsLogger)

        page.appendData(data)

        assertThat(page.isEmpty).isFalse()
    }

    @Test
    fun `partial page does not mark end of history`() {
        val page = RawHistoryPage(aapsLogger)

        page.appendData(ByteArray(1022))

        assertThat(page.isEmpty).isFalse()
    }
}
