package io.github.natank25

import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * Minimal headless-IDE test: proves the plugin loads and the test fixture works.
 * Use this as the template for new platform tests.
 */
class PluginSmokeTest : BasePlatformTestCase() {

    fun testMessageBundleResolves() {
        assertEquals("Shuffle", MyMessageBundle.message("toolwindow.MyToolWindow.shuffle.button"))
    }

    fun testProjectFixtureIsAvailable() {
        assertNotNull(project)
        assertFalse(project.isDisposed)
    }
}
