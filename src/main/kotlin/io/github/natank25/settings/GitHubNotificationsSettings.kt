package io.github.natank25.settings

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

/** IDE-wide preferences for GitHub notifications: popups for new ones. */
@Service(Service.Level.APP)
@State(name = "GHInPlaceNotificationSettings", storages = [Storage("ghInPlace.xml")])
class GitHubNotificationsSettings : SimplePersistentStateComponent<GitHubNotificationsSettings.SettingsState>(SettingsState()) {
    class SettingsState : BaseState() {
        /** A popup (and a desktop notification while the IDE is in the background) for each new notification. */
        var popups by property(true)

        /** Only for review requests, mentions, assignments and approvals. */
        var popupsOnlyDirect by property(false)
    }
}
