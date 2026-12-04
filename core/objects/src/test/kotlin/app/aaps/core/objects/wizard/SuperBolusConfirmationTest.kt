package app.aaps.core.objects.wizard

import androidx.fragment.app.FragmentActivity
import app.aaps.core.interfaces.aps.IobTotal
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.queue.Callback
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.ui.dialogs.BolusConfirmation
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class SuperBolusConfirmationTest : TestBaseWithProfile() {

    private val queue = mock<CommandQueue>()
    private val activity = mock<FragmentActivity>()
    private val callback = mock<Callback>()

    private fun calculate(superBolus: Boolean): BolusWizard {
        val profile = mock<Profile>()
        whenever(profile.getIc()).thenReturn(12.0)
        whenever(profile.getBasal()).thenReturn(0.5)
        whenever(profile.getBasal(any())).thenReturn(0.5)
        whenever(iobCobCalculator.calculateIobFromBolus()).thenReturn(IobTotal(0))
        whenever(iobCobCalculator.calculateIobFromTempBasalsIncludingConvertedExtended()).thenReturn(IobTotal(0))
        whenever(constraintsChecker.applyBolusConstraints(any())).thenAnswer { it.arguments[0] }
        return BolusWizard(
            aapsLogger, rh, rxBus, preferences, profileFunction, profileUtil, constraintsChecker, activePlugin,
            queue, mock(), iobCobCalculator, dateUtil, config, mock(), mock(), mock(), mock(), mock(), decimalFormatter, mock()
        ).doCalc(
            profile, "", null, 24, 0.0, 0.0, 0.0, useBg = false, useCob = false, includeBolusIOB = false,
            includeBasalIOB = false, useSuperBolus = superBolus, useTT = false, useTrend = false, useAlarm = false
        )
    }

    @Test fun superBolusUsesItsOriginalCalculationAndUntimedQueue() {
        val wizard = calculate(superBolus = true)
        assertThat(wizard.insulinAfterConstraints).isGreaterThan(0.0)
        var checkedPreview = false
        // Stop at input validation instead of displaying an Android window in this JVM test.
        wizard.prepareAndConfirm(activity, calculate = { error("A super bolus must use the existing calculation") }) {
            checkedPreview = it === wizard
            false
        }
        assertThat(checkedPreview).isTrue()
        verify(queue, never()).beginBolusConfirmation()

        val dose = DetailedBolusInfo().apply { insulin = wizard.insulinAfterConstraints }
        whenever(queue.bolus(dose, callback)).thenReturn(true)
        // A guarded handover would be rejected, as it would after its 10-second deadline.
        whenever(queue.bolusForConfirmation(any(), any(), any())).thenReturn(false)
        assertThat(wizard.enqueueWizardDose(null, dose, callback)).isTrue()
        verify(queue).bolus(dose, callback)
        verify(queue, never()).handOverBolusConfirmation(any())
        verify(queue, never()).bolusForConfirmation(any(), any(), any())
    }

    @Test fun ordinaryDoseCannotFallBackToUntimedQueue() {
        val wizard = calculate(superBolus = false)
        val dose = DetailedBolusInfo().apply { insulin = wizard.insulinAfterConstraints }
        val confirmation = mock<BolusConfirmation>()
        whenever(confirmation.enqueue(dose, callback)).thenReturn(false)
        assertThat(wizard.enqueueWizardDose(confirmation, dose, callback)).isFalse()
        assertThrows(IllegalStateException::class.java) { wizard.enqueueWizardDose(null, dose, callback) }
        verify(confirmation).enqueue(dose, callback)
        verify(queue, never()).bolus(any(), any())
    }
}
