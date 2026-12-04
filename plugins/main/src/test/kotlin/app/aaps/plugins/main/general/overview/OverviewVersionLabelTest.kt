package app.aaps.plugins.main.general.overview

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class OverviewVersionLabelTest {
    @Test fun `missing build metadata cannot crash the overview`() {
        for (head in listOf("", " ", "NoGitSystemAvailable"))
            assertThat(overviewVersionLabel("3.4.2.3", head)).isEqualTo("3.4.2.3")
    }
    @Test fun `short and normal build metadata display safely`() {
        assertThat(overviewVersionLabel("3.4.2.3", "a")).isEqualTo("3.4.2.3 (a)")
        assertThat(overviewVersionLabel("3.4.2.3", "06ae0355d0")).isEqualTo("3.4.2.3 (06ae)")
    }
}
