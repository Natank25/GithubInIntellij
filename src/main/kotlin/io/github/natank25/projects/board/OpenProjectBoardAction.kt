package io.github.natank25.projects.board

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction
import io.github.natank25.ui.GHInPlaceIcons

class OpenProjectBoardAction : DumbAwareAction() {
    init {
        templatePresentation.icon = GHInPlaceIcons.ProjectBoard
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        ProjectBoardOpener.open(e.project ?: return)
    }
}
