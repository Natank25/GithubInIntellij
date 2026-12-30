package io.github.natank25.issues.detail

import com.intellij.ide.util.PropertiesComponent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.components.ActionLink
import com.intellij.util.ui.UIUtil

class CommentComposerTest : BasePlatformTestCase() {
    private val key = "GHInPlace.Test.CommentBoxCollapsed"

    override fun tearDown() {
        try {
            PropertiesComponent.getInstance().unsetValue(key)
        } finally {
            super.tearDown()
        }
    }

    private fun composer(collapseKey: String? = key) = CommentComposer(project, testRootDisposable, collapseKey = collapseKey) {}

    private fun link(composer: CommentComposer) = UIUtil.findComponentOfType(composer, ActionLink::class.java)

    fun testShownUntilHidden() {
        val composer = composer()
        assertFalse(composer.collapsed)
        assertNull("the box shows, not the bar", link(composer))
        composer.setCollapsed(true)
        assertTrue(composer.collapsed)
        assertEquals("Write a comment", link(composer)?.text)
        assertSame("focus goes to the bar's link", link(composer), composer.preferredFocus)
        composer.setCollapsed(false)
        assertFalse(composer.collapsed)
        assertNull(link(composer))
    }

    fun testTheChoiceIsRememberedAndSharedByBoxesWithTheKey() {
        composer().setCollapsed(true)
        val other = composer()
        assertTrue("a new box starts hidden", other.collapsed)
        val shown = composer().apply { setCollapsed(false) }
        other.syncCollapsed()
        assertFalse("the other box follows when it shows again", other.collapsed)
        assertFalse(shown.collapsed)
    }

    fun testHidingKeepsTheTextAndSaysThereIsADraft() {
        val composer = composer()
        composer.text = "half a thought"
        composer.setCollapsed(true)
        assertEquals("Continue your comment", link(composer)?.text)
        composer.setCollapsed(false)
        assertEquals("half a thought", composer.text)
    }

    fun testWithoutAKeyItCannotBeHidden() {
        val composer = composer(collapseKey = null)
        composer.setCollapsed(true)
        assertFalse(composer.collapsed)
    }
}
