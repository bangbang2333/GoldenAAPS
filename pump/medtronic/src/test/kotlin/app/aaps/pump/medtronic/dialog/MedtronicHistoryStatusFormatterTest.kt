package app.aaps.pump.medtronic.dialog

import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.medtronic.R
import app.aaps.pump.medtronic.comm.history.pump.PumpHistoryReadFailure
import app.aaps.pump.medtronic.data.MedtronicHistoryData
import app.aaps.pump.medtronic.keys.MedtronicLongNonKey
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class MedtronicHistoryStatusFormatterTest {
    @Test
    fun `successful recovery removes failure and retry while keeping actual sync time`() {
        val rh = mock<ResourceHelper>()
        val dates = mock<DateUtil>()
        val preferences = mock<Preferences>()
        val history = mock<MedtronicHistoryData>()
        val formatter = MedtronicHistoryStatusFormatter(rh, dates, preferences, history, mock())
        whenever(preferences.get(MedtronicLongNonKey.LastSuccessfulHistoryReadAt)).thenReturn(1000L)
        whenever(dates.dateAndTimeAndSecondsString(1000L)).thenReturn("last success")
        whenever(dates.timeStringWithSeconds(3000L)).thenReturn("next attempt")
        whenever(dates.now()).thenReturn(2000L)
        whenever(rh.gs(R.string.medtronic_history_last_sync, "last success")).thenReturn("synced: last success")
        whenever(rh.gs(R.string.medtronic_history_next_retry, "next attempt")).thenReturn("retry: next attempt")
        whenever(rh.gs(R.string.medtronic_history_failure_radio_wake)).thenReturn("radio wake failed")
        whenever(history.lastHistoryReadSucceeded).thenReturn(false)
        whenever(history.lastHistoryReadFailure).thenReturn(PumpHistoryReadFailure.RadioWakeFailed)

        assertThat(formatter.details(3000L)).isEqualTo("radio wake failed\nsynced: last success\nretry: next attempt")

        whenever(history.lastHistoryReadSucceeded).thenReturn(true)
        assertThat(formatter.details(3000L)).isEqualTo("synced: last success")
    }
}
