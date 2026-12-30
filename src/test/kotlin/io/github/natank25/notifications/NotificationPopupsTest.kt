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
}
