package app.aaps.implementation.queue

import app.aaps.core.data.model.BS
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.queue.Callback
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.implementation.queue.commands.CommandSMBBolus
import com.google.common.truth.Truth.assertThat
import dagger.android.AndroidInjector
import dagger.android.HasAndroidInjector
import org.junit.jupiter.api.Test
import org.mockito.Answers
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import javax.inject.Provider

class SmbExecutionGateTest {

    private val now = System.currentTimeMillis()
    private val pump = mock<Pump>()
    private val active = mock<ActivePlugin>().also { whenever(it.activePump).thenReturn(pump) }
    private val history = mock<PersistenceLayer>()
    private val clock = mock<DateUtil>().also { whenever(it.now()).thenReturn(now) }
    private val prefs = mock<Preferences>().also { whenever(it.get(IntKey.ApsMaxSmbFrequency)).thenReturn(3) }
    private val result: PumpEnactResult = mock(defaultAnswer = Answers.RETURNS_SELF)
    private val injector = HasAndroidInjector {
        AndroidInjector<Any> { target ->
            (target as CommandSMBBolus).apply {
                aapsLogger = mock()
                rh = mock()
                dateUtil = clock
                activePlugin = active
                persistenceLayer = history
                preferences = prefs
                pumpEnactResultProvider = Provider { result }
            }
        }
    }

    private fun execute(age: Long, paused: Boolean = false, requestAge: Long = 0L, newerBolus: Boolean = false) {
        val last = now - age
        whenever(history.getNewestBolus()).thenReturn(BS(timestamp = last, type = BS.Type.SMB, amount = 0.1))
        whenever(pump.deliverTreatment(any())).thenReturn(result)
        val request = DetailedBolusInfo().apply {
            insulin = 0.1
            lastKnownBolusTime = if (newerBolus) last - 1 else last
            deliverAtTheLatest = now - requestAge
        }
        var callbacks = 0
        val callback = object : Callback() {
            override fun run() { callbacks++ }
        }
        CommandSMBBolus(injector, request, callback, true) { paused }.execute()
        assertThat(callbacks).isEqualTo(1)
    }

    @Test fun exactBoundaryReachesFakePump() {
        execute(age = 174_000)
        verify(pump).deliverTreatment(any())
    }

    @Test fun oneMillisecondEarlyStopsBeforePump() {
        execute(age = 173_999)
        verify(pump, never()).deliverTreatment(any())
    }

    @Test fun newlyRecordedBolusStopsAnOtherwiseOldEnoughRequest() {
        execute(age = 300_000, newerBolus = true)
        verify(pump, never()).deliverTreatment(any())
    }

    @Test fun expiredRequestStopsBeforePump() {
        execute(age = 300_000, requestAge = 61_000)
        verify(pump, never()).deliverTreatment(any())
    }

    @Test fun pausedCommandStopsBeforePump() {
        execute(age = 300_000, paused = true)
        verify(pump, never()).deliverTreatment(any())
    }
}
