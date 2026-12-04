package app.aaps.plugins.main.general.overview.notifications

import android.app.NotificationManager
import android.content.Context
import app.aaps.core.interfaces.notifications.Notification
import app.aaps.core.interfaces.notifications.NotificationHolder
import app.aaps.core.interfaces.ui.IconsProvider
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.keys.BooleanKey
import app.aaps.shared.tests.TestBaseWithProfile
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mock
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class NotificationStoreTest : TestBaseWithProfile() {

    @Mock lateinit var iconsProvider: IconsProvider
    @Mock lateinit var uiInteraction: UiInteraction
    @Mock lateinit var notificationHolder: NotificationHolder
    @Mock lateinit var notificationManager: NotificationManager

    private lateinit var notificationStore: NotificationStore

    @BeforeEach
    fun prepare() {
        whenever(context.getSystemService(Context.NOTIFICATION_SERVICE)).thenReturn(notificationManager)
        notificationStore = NotificationStore(
            aapsLogger,
            preferences,
            rh,
            context,
            iconsProvider,
            uiInteraction,
            dateUtil,
            notificationHolder,
            activePlugin
        )
    }

    @Test
    fun `system notification failure does not suppress alarm or escape`() {
        whenever(preferences.get(BooleanKey.AlertUrgentAsAndroidNotification)).thenReturn(true)
        val notification = Notification(1, "Pump unreachable", Notification.URGENT).also { it.soundId = 123 }
        var systemNotificationAttempts = 0

        assertDoesNotThrow {
            notificationStore.deliverNotificationSideEffects(notification) {
                systemNotificationAttempts++
                error("Adaptive icon could not be decoded")
            }
        }

        assertThat(systemNotificationAttempts).isEqualTo(1)
        verify(uiInteraction).startAlarm(123, "Pump unreachable")
    }

    @Test
    fun `alarm failure does not suppress system notification or escape`() {
        whenever(preferences.get(BooleanKey.AlertUrgentAsAndroidNotification)).thenReturn(true)
        whenever(uiInteraction.startAlarm(eq(123), any())).thenThrow(IllegalStateException("Alarm service unavailable"))
        val notification = Notification(2, "Urgent warning", Notification.URGENT).also { it.soundId = 123 }
        var systemNotificationAttempts = 0

        assertDoesNotThrow {
            notificationStore.deliverNotificationSideEffects(notification) {
                systemNotificationAttempts++
            }
        }

        assertThat(systemNotificationAttempts).isEqualTo(1)
    }

    @Test
    fun `adaptive icon decode failure falls back to no large icon`() {
        whenever(iconsProvider.getIcon()).thenReturn(456)
        whenever(rh.decodeResource(456)).thenThrow(NullPointerException("decodeResource must not be null"))

        val largeIcon = notificationStore.decodeLargeIcon()

        assertThat(largeIcon).isNull()
    }

    @Test
    fun `removing notification also cancels Android system notification`() {
        val id = Notification.MEDTRONIC_UNCERTAIN_BOLUS
        notificationStore.add(Notification(id, "Uncertain bolus", Notification.URGENT))

        assertThat(notificationStore.remove(id)).isTrue()

        verify(notificationManager).cancel(id)
    }

    @Test
    fun `removing missing notification still cancels stale Android system notification`() {
        val id = Notification.MEDTRONIC_UNCERTAIN_BOLUS

        assertThat(notificationStore.remove(id)).isFalse()

        verify(notificationManager).cancel(id)
    }
}
