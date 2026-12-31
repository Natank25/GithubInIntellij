package io.github.natank25.settings

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

/** IDE-wide choices of the artifact download dialog: the folder per repository, extracting, opening the folder. */
@Service(Service.Level.APP)
@State(name = "GHInPlaceArtifactSettings", storages = [Storage("ghInPlace.xml")])
class ArtifactSettings : SimplePersistentStateComponent<ArtifactSettings.SettingsState>(SettingsState()) {
    class SettingsState : BaseState() {
        /** The last folder used, by "host/owner/name". */
        var folders by map<String, String>()
        var extract by property(true)
        var openFolder by property(false)
    }
}
