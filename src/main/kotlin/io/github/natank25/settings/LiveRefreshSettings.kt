package io.github.natank25.settings

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

/** How often the issue and pull request lists and the project board read GitHub again on their own. */
@Service(Service.Level.APP)
@State(name = "GHInPlaceLiveRefresh", storages = [Storage("ghInPlace.xml")])
class LiveRefreshSettings : SimplePersistentStateComponent<LiveRefreshSettings.SettingsState>(SettingsState()) {
    class SettingsState : BaseState() {
        /** Minutes between refreshes; 0 only refreshes on Refresh. */
        var minutes by property(DEFAULT_MINUTES)
    }

    companion object {
        const val DEFAULT_MINUTES = 3
        const val MAX_MINUTES = 60
    }
}
