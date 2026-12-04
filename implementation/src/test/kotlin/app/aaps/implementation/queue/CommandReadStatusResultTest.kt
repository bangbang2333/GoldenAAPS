package app.aaps.implementation.queue

import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpStatusReadResultProvider
import app.aaps.core.interfaces.queue.Callback
import app.aaps.implementation.queue.commands.CommandReadStatus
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

class CommandReadStatusResultTest {
    interface ReportingPump : Pump, PumpStatusReadResultProvider

    private fun command(pump: Pump, callback: Callback, fallback: PumpEnactResult): CommandReadStatus {
        val activePlugin = mock<ActivePlugin>()
        whenever(activePlugin.activePump).thenReturn(pump)
        val injector = HasAndroidInjector {
            AndroidInjector<Any> { instance ->
                (instance as CommandReadStatus).apply {
                    aapsLogger = mock()
                    rh = mock()
                    this.activePlugin = activePlugin
                    localAlertUtils = mock()
                    pumpEnactResultProvider = Provider { fallback }
                }
            }
        }
        return CommandReadStatus(injector, "manual", callback)
    }

    @Test
    fun `explicit partial failure wins over recent successful contact`() {
        val pump = mock<ReportingPump>()
        val failure = mock<PumpEnactResult>()
        val fallback = mock<PumpEnactResult>(defaultAnswer = Answers.RETURNS_SELF)
        val callback = object : Callback() { override fun run() {} }
        whenever(pump.lastDataTime).thenReturn(System.currentTimeMillis())
        whenever(pump.readPumpStatus("manual")).thenReturn(failure)

        command(pump, callback, fallback).execute()

        assertThat(callback.result).isSameInstanceAs(failure)
        verify(pump).readPumpStatus("manual")
        verify(pump, never()).getPumpStatus(any())
        verify(fallback, never()).success(any())
    }

    @Test
    fun `other pumps retain their existing contact-time result`() {
        for (recent in listOf(true, false)) {
            val pump = mock<Pump>()
            val fallback = mock<PumpEnactResult>(defaultAnswer = Answers.RETURNS_SELF)
            val callback = object : Callback() { override fun run() {} }
            whenever(pump.lastDataTime).thenReturn(if (recent) System.currentTimeMillis() else 0L)

            command(pump, callback, fallback).execute()

            verify(pump).getPumpStatus("manual")
            verify(fallback).success(recent)
            assertThat(callback.result).isSameInstanceAs(fallback)
        }
    }

    @Test
    fun `null explicit result falls back without repeating the read`() {
        val pump = mock<ReportingPump>()
        val fallback = mock<PumpEnactResult>(defaultAnswer = Answers.RETURNS_SELF)
        val callback = object : Callback() { override fun run() {} }
        whenever(pump.lastDataTime).thenReturn(System.currentTimeMillis())

        command(pump, callback, fallback).execute()

        verify(pump).readPumpStatus("manual")
        verify(pump, never()).getPumpStatus(any())
        verify(fallback).success(true)
    }
}
