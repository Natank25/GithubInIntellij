package io.github.natank25.pullrequests.review

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.util.Consumer
import io.github.natank25.MyMessageBundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Component
import java.awt.event.MouseEvent

/** Turns review mode on or off; shown while the checked-out branch belongs to a pull request. */
class ToggleReviewModeAction : ToggleAction(), DumbAware {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        super.update(e)
        e.presentation.isEnabledAndVisible = e.project?.service<ReviewMode>()?.currentPullRequest?.value != null
    }

    override fun isSelected(e: AnActionEvent): Boolean = e.project?.service<ReviewMode>()?.enabled?.value == true

    override fun setSelected(e: AnActionEvent, state: Boolean) {
        e.project?.service<ReviewMode>()?.setEnabled(state)
    }
}

class ReviewModeWidgetFactory : StatusBarWidgetFactory {
    override fun getId() = ReviewModeWidget.ID
    override fun getDisplayName() = MyMessageBundle.message("pr.review.mode.widget.name")
    override fun isAvailable(project: Project) = true
    override fun createWidget(project: Project, scope: CoroutineScope): StatusBarWidget = ReviewModeWidget(project, scope)
}

/** "Review: On" / "Review: Off" in the status bar on a pull request's branch; a click switches it. */
class ReviewModeWidget(private val project: Project, scope: CoroutineScope) : StatusBarWidget, StatusBarWidget.TextPresentation {
    @Volatile private var text = ""
    @Volatile private var tooltip: String? = null
    private var statusBar: StatusBar? = null

    init {
        scope.launch {
            project.service<ReviewMode>().status.collect { status ->
                val (newText, newTooltip) = when (status) {
                    ReviewMode.Status.None -> "" to null
                    is ReviewMode.Status.Off -> MyMessageBundle.message("pr.review.mode.off") to MyMessageBundle.message("pr.review.mode.tooltip.off", status.number)
                    is ReviewMode.Status.Loading -> MyMessageBundle.message("pr.review.mode.loading") to MyMessageBundle.message("pr.review.mode.tooltip.loading", status.number)
                    is ReviewMode.Status.Active -> MyMessageBundle.message("pr.review.mode.on") to
                        MyMessageBundle.message("pr.review.mode.tooltip.on", status.session.info.number, status.session.changes.size)
                    is ReviewMode.Status.Failed -> MyMessageBundle.message("pr.review.mode.failed") to
                        MyMessageBundle.message("pr.review.mode.tooltip.failed", status.number, status.message)
                }
                text = newText
                tooltip = newTooltip
                withContext(Dispatchers.EDT) { statusBar?.updateWidget(ID) }
            }
        }
    }

    override fun ID() = ID
    override fun install(statusBar: StatusBar) {
        this.statusBar = statusBar
    }

    override fun getPresentation(): StatusBarWidget.WidgetPresentation = this
    override fun getText() = text
    override fun getTooltipText() = tooltip
    override fun getAlignment() = Component.CENTER_ALIGNMENT
    override fun getClickConsumer() = Consumer<MouseEvent> {
        val mode = project.service<ReviewMode>()
        if (mode.currentPullRequest.value != null) mode.setEnabled(!mode.enabled.value)
    }

    companion object {
        const val ID = "GHInPlace.ReviewMode"
    }
}

/** Starts review mode with the project, so it follows checkouts whether or not its status bar widget is shown. */
class ReviewModeStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        project.service<ReviewMode>()
    }
}
