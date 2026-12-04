package app.aaps.pump.medtronic.comm.history.pump

import app.aaps.pump.medtronic.MedtronicTestBase
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class PumpHistoryResultUTest : MedtronicTestBase() {

    @Test
    fun `latestEntry returns the highest timestamp`() {
        val result = PumpHistoryResult(aapsLogger, null, 20250101000000L)
        val older = historyEntry(20260101000000L)
        val newer = historyEntry(20260102000000L)

        result.addHistoryEntries(mutableListOf(newer, older))

        assertThat(result.latestEntry).isSameInstanceAs(newer)
    }

    @Test
    fun `reaching pump history end completes the search`() {
        val result = PumpHistoryResult(aapsLogger, null, 20250101000000L)

        result.markEndReached()
        result.markSuccessful()

        assertThat(result.isSearchFinished).isTrue()
        assertThat(result.wasSuccessful).isTrue()
        assertThat(result.hasSearchTarget).isTrue()
    }

    private fun historyEntry(timestamp: Long): PumpHistoryEntry = PumpHistoryEntry().also {
        it.atechDateTime = timestamp
    }
}
