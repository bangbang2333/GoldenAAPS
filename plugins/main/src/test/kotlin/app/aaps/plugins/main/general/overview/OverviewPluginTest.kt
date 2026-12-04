package app.aaps.plugins.main.general.overview

import android.app.Activity
import app.aaps.core.interfaces.notifications.Notification
import app.aaps.core.interfaces.nsclient.NSSettingsStatus
import app.aaps.core.interfaces.overview.OverviewData
import app.aaps.core.interfaces.overview.OverviewMenus
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.rx.events.EventNewNotification
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.plugins.main.general.overview.notifications.NotificationStore
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class OverviewPluginTest : TestBaseWithProfile() {

    @Mock lateinit var overviewData: OverviewData
    @Mock lateinit var overviewMenus: OverviewMenus
    @Mock lateinit var notificationStore: NotificationStore
    @Mock lateinit var uiInteraction: UiInteraction
    @Mock lateinit var nsSettingsStatus: NSSettingsStatus

    private lateinit var overviewPlugin: OverviewPlugin

    @BeforeEach fun prepare() {
        overviewPlugin = OverviewPlugin(
            aapsLogger, rh, preferences, notificationStore, fabricPrivacy, rxBus,
            aapsSchedulers, overviewData, overviewMenus, context, constraintsChecker, uiInteraction, nsSettingsStatus, config, activePlugin
        )
        whenever(uiInteraction.quickWizardListActivity).thenReturn(Activity::class.java)
    }

    @Test
    fun preferenceScreenTest() {
        val screen = preferenceManager.createPreferenceScreen(context)
        overviewPlugin.addPreferenceScreen(preferenceManager, screen, context, null)
        assertThat(screen.preferenceCount).isGreaterThan(0)
    }

    @Test
    fun `one broken notification does not prevent processing the next notification`() {
        whenever(notificationStore.add(any()))
            .thenThrow(NullPointerException("Adaptive icon could not be decoded"))
            .thenReturn(true)

        overviewPlugin.processNewNotification(EventNewNotification(Notification(1, "First", Notification.URGENT)))
        overviewPlugin.processNewNotification(EventNewNotification(Notification(2, "Second", Notification.URGENT)))

        verify(notificationStore, times(2)).add(any())
        verify(fabricPrivacy).logException(any())
    }
}
