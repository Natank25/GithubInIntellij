package io.github.natank25.actions

import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindowManager
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.WorkflowRun

/**
 * Shows a run in the "GitHub Actions" tool window from elsewhere (the trends tab). The request waits here until
 * the window's panel shows that repository and has read its branch: opening the window creates the panel, which
 * sets its repository later.
 */
@Service(Service.Level.PROJECT)
class ActionsNavigator(private val project: Project) {
    /** The tool window's panel, once created; it unregisters itself when disposed. */
    @Volatile
    internal var panel: ActionsPanel? = null

    private var pending: Pair<RepoCoordinates, WorkflowRun>? = null

    /** Opens the tool window and selects [run] of [repo] there once it shows that repository. Call on the EDT. */
    fun showRun(repo: RepoCoordinates, run: WorkflowRun) {
        pending = repo to run
        val window = ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID) ?: return
        window.activate({ panel?.focusPending() }, false)
    }

    /** The run waiting to be shown in [repo], removed; a request for another repository stays. */
    internal fun take(repo: RepoCoordinates): WorkflowRun? {
        val (forRepo, run) = pending ?: return null
        if (forRepo != repo) return null
        pending = null
        return run
    }

    companion object {
        const val TOOL_WINDOW_ID = "GitHub Actions"
    }
}
