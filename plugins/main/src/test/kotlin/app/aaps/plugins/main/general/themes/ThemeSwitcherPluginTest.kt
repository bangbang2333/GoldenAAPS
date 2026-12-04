package app.aaps.plugins.main.general.themes

import app.aaps.plugins.main.general.themes.ThemeSwitcherPlugin.Companion.THEME_DARK
import app.aaps.plugins.main.general.themes.ThemeSwitcherPlugin.Companion.THEME_LIGHT
import app.aaps.plugins.main.general.themes.ThemeSwitcherPlugin.Companion.THEME_SYSTEM
import app.aaps.plugins.main.general.themes.ThemeSwitcherPlugin.Companion.normalizeThemePreference
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ThemeSwitcherPluginTest {

    @Test
    fun `normalizes stable theme values`() {
        assertThat(normalizeThemePreference("dark")).isEqualTo(THEME_DARK)
        assertThat(normalizeThemePreference("light")).isEqualTo(THEME_LIGHT)
        assertThat(normalizeThemePreference("system")).isEqualTo(THEME_SYSTEM)
    }

    @Test
    fun `migrates legacy localized Chinese theme values`() {
        assertThat(normalizeThemePreference("深色")).isEqualTo(THEME_DARK)
        assertThat(normalizeThemePreference("浅色")).isEqualTo(THEME_LIGHT)
        assertThat(normalizeThemePreference("跟随系统")).isEqualTo(THEME_SYSTEM)
    }

    @Test
    fun `unknown theme value falls back to system`() {
        assertThat(normalizeThemePreference("unknown")).isNull()
    }
}
