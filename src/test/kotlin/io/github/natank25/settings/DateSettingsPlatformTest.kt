package io.github.natank25.settings

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.components.service
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.ui.DateFormats
import io.github.natank25.ui.HourCycle
import java.util.Locale

class DateSettingsPlatformTest : BasePlatformTestCase() {
    fun testSettingsPageBuildsAndIsNotModified() {
        PropertiesComponent.getInstance().setValue("io.github.natank25.settings.host", "example.invalid", "github.com")
        val configurable = GitHubAccountConfigurable()
        try {
            assertNotNull(configurable.createComponent())
            configurable.reset()
            assertFalse(configurable.isModified)
        } finally {
            configurable.disposeUIResources()
            PropertiesComponent.getInstance().unsetValue("io.github.natank25.settings.host")
        }
    }

    fun testChosenLocaleAndClockAreUsed() {
        val formats = service<DateFormats>()
        val saved = formats.state.localeTag to formats.state.hourCycle
        try {
            formats.state.localeTag = "de-DE"
            formats.state.hourCycle = HourCycle.H12
            assertEquals(Locale.GERMANY, DateFormats.texts.locale)
            assertFalse(DateFormats.texts.use24Hour)
            formats.state.hourCycle = HourCycle.H24
            assertTrue(DateFormats.texts.use24Hour)
        } finally {
            formats.state.localeTag = saved.first
            formats.state.hourCycle = saved.second
        }
    }

    fun testLocaleListStartsWithSystem() {
        val all = GitHubAccountConfigurable.LocaleChoice.all()
        assertNull(all.first().tag)
        assertTrue(all.any { it.tag == "de-DE" })
    }
}
