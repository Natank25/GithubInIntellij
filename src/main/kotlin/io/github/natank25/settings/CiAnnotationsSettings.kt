package io.github.natank25.settings

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

/** Whether the editor shows what CI checks said about the code. */
@Service(Service.Level.APP)
@State(name = "GHInPlaceCiAnnotations", storages = [Storage("ghInPlace.xml")])
class CiAnnotationsSettings : SimplePersistentStateComponent<CiAnnotationsSettings.SettingsState>(SettingsState()) {
    class SettingsState : BaseState() {
        var enabled by property(true)
    }
}
