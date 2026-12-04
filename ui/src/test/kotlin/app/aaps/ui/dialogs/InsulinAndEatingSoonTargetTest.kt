package app.aaps.ui.dialogs

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class InsulinAndEatingSoonTargetTest {

    private fun actions(insulin: Double, recordOnly: Boolean = false, accepted: Boolean = true): List<String> {
        val actions = mutableListOf<String>()
        submitInsulinAndTarget(insulin, recordOnly, { actions.add("target") }) {
            actions.add(if (recordOnly) "record" else "enqueue")
            accepted
        }
        return actions
    }

    @Test fun deliveryAcceptancePrecedesTarget() {
        assertThat(actions(0.2)).containsExactly("enqueue", "target").inOrder()
    }

    @Test fun queueRefusalLeavesTargetUntouched() {
        assertThat(actions(0.2, accepted = false)).containsExactly("enqueue")
    }

    @Test fun historicalRecordRetainsTargetFirstOrder() {
        assertThat(actions(0.2, recordOnly = true)).containsExactly("target", "record").inOrder()
    }

    @Test fun targetOnlyDoesNotSubmitInsulin() {
        assertThat(actions(0.0)).containsExactly("target")
    }
}
