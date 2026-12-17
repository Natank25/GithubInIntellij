package io.github.natank25.checks

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity

/** Starts reading the checked-out commit's CI checks. */
class CiAnnotationsStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        // Tests must not reach the token chain or the network.
        if (ApplicationManager.getApplication().isUnitTestMode) return
        project.service<CiAnnotationsService>().start()
    }
}
