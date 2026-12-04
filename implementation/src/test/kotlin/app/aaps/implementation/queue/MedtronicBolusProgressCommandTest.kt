package app.aaps.implementation.queue

import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.BolusPreparation
import app.aaps.core.interfaces.pump.Pump
import app.aaps.implementation.queue.commands.CommandSMBBolus
import com.google.common.truth.Truth.assertThat
import dagger.android.AndroidInjector
import dagger.android.HasAndroidInjector
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.mockito.Answers
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import javax.inject.Provider

class MedtronicBolusProgressCommandTest {
    @AfterEach fun reset() { BolusProgressData.set(0.0, false, -1L) }

    @Test fun `real SMB completion does not end subsequent Medtronic manual session`() { checkCompletion(true) }
    @Test fun `real SMB completion preserves other pumps legacy behavior`() { checkCompletion(false) }

    interface PreparedPump : Pump, BolusPreparation

    @Test fun `driver owned progress stays active until completion and cannot end a later session`() {
        checkCompletion(true, deferred = true)
    }

    private fun checkCompletion(scoped: Boolean, deferred: Boolean = false) {
        val request = DetailedBolusInfo().apply { insulin = 0.1; deliverAtTheLatest = System.currentTimeMillis() }
        val pump = if (deferred) mock<PreparedPump>() else mock<Pump>()
        var complete: (() -> Unit)? = null
        if (deferred) whenever((pump as PreparedPump).deferBolusProgressCompletion(any(), any())).thenAnswer {
            complete = it.getArgument(1)
            true
        }
        whenever(pump.deliverTreatment(any())).thenReturn(mock())
        val active = mock<ActivePlugin>()
        whenever(active.activePump).thenReturn(pump)
        val injector = HasAndroidInjector {
            AndroidInjector<Any> { target ->
                (target as CommandSMBBolus).apply {
                    aapsLogger = mock()
                    rh = mock()
                    dateUtil = mock()
                    activePlugin = active
                    persistenceLayer = mock()
                    preferences = mock()
                    pumpEnactResultProvider = Provider { mock(defaultAnswer = Answers.RETURNS_SELF) }
                }
            }
        }
        // Exactly the observed ordering: manual progress is created while the SMB runs.
        BolusProgressData.set(11.3, false, request.id + 1L, scoped)
        CommandSMBBolus(injector, request, null, scoped).execute()
        assertThat(BolusProgressData.bolusEnded).isEqualTo(!scoped)
        if (deferred) {
            assertThat(complete).isNotNull()
            complete!!()
            assertThat(BolusProgressData.bolusEnded).isFalse()
            BolusProgressData.set(0.1, true, request.id, true)
            complete!!()
            assertThat(BolusProgressData.bolusEnded).isTrue()
        }
    }
}
