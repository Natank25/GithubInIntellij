package io.github.natank25.notifications

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.api.model.GitHubNotification
import io.github.natank25.api.model.NotificationSubject
import java.time.Instant

class NotificationPopupsTest : BasePlatformTestCase() {
    private val pr = GitHubNotification(
        "1", true, "review_requested", Instant.EPOCH, "Fix it", NotificationSubject.PULL_REQUEST, "o/r", 7, "https://github.com/o/r/pull/7",
    )

    fun testANewThreadShowsWhyTheUserGetsIt() {
        assertEquals("review requested", NotificationPopups.detailText(NewNotifications.Fresh(pr, update = false)))
    }

    fun testAnUpdateSaysItIsNewActivity() {
        assertEquals("New activity (review requested)", NotificationPopups.detailText(NewNotifications.Fresh(pr, update = true)))
    }

    fun testAnUpdateSaysWhatHappenedWhenKnown() {
        assertEquals("Mentioned in #205", NotificationPopups.detailText(NewNotifications.Fresh(pr, update = true), "Mentioned in #205"))
        assertEquals("a new thread still says why", "review requested", NotificationPopups.detailText(NewNotifications.Fresh(pr, update = false), "Mentioned in #205"))
    }
}
