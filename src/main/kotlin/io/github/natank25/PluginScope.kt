package io.github.natank25

import com.intellij.openapi.components.Service
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.job

/** The plugin's project-level coroutine scope; cancelled when the project closes or the plugin unloads. */
@Service(Service.Level.PROJECT)
class PluginScope(val scope: CoroutineScope) {
    /** A child scope for a UI component; cancel it when the component is disposed. */
    fun childScope(): CoroutineScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
}
