package io.github.natank25.actions.artifacts

import com.intellij.ide.actions.RevealFileAction
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.components.service
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.progress.runBlockingCancellable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.components.JBCheckBox
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.ActionsApi
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Artifact
import io.github.natank25.auth.GitHubAuthService
import io.github.natank25.settings.ArtifactSettings
import io.github.natank25.ui.notifyFailure
import io.github.natank25.ui.toUserMessage
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import javax.swing.JComponent

/**
 * Downloading a run's artifacts: [ArtifactDownloadDialog] for where (remembered per repository) and how (extracted or
 * kept as a ZIP), then in the background with progress; a notification says where they went.
 */
object ArtifactDownloads {
    /** Asks where, then downloads [artifacts] (expired ones are left out). Call on the EDT. */
    fun download(project: Project, api: ActionsApi, repo: RepoCoordinates, artifacts: List<Artifact>) {
        val wanted = artifacts.filterNot { it.expired }
        if (wanted.isEmpty()) return
        val settings = service<ArtifactSettings>().state
        val key = "${repo.server.host}/${repo.fullName}"
        val dialog = ArtifactDownloadDialog(project, wanted, settings.folders[key] ?: defaultFolder(repo).toString(), settings.extract, settings.openFolder)
        if (!dialog.showAndGet()) return
        val folder = Paths.get(dialog.folder)
        settings.folders = settings.folders.toMutableMap().apply { put(key, folder.toString()) }
        settings.extract = dialog.extract
        settings.openFolder = dialog.openFolder
        run(project, api, repo, wanted, folder, dialog.extract, dialog.openFolder)
    }

    private fun defaultFolder(repo: RepoCoordinates): Path {
        val home = Paths.get(System.getProperty("user.home"))
        val downloads = home.resolve("Downloads").takeIf { Files.isDirectory(it) } ?: home
        return downloads.resolve(ArtifactZips.safeName(repo.name))
    }

    private fun run(project: Project, api: ActionsApi, repo: RepoCoordinates, artifacts: List<Artifact>, folder: Path, extract: Boolean, open: Boolean) {
        val title = if (artifacts.size == 1) MyMessageBundle.message("actions.artifacts.downloading", artifacts[0].name)
        else MyMessageBundle.message("actions.artifacts.downloading.many", artifacts.size)
        object : Task.Backgroundable(project, title, true) {
            override fun run(indicator: ProgressIndicator) {
                indicator.isIndeterminate = false
                val total = artifacts.sumOf { it.sizeInBytes }.coerceAtLeast(1)
                var done = 0L
                val targets = mutableListOf<Path>()
                try {
                    Files.createDirectories(folder)
                    for (artifact in artifacts) {
                        indicator.text = MyMessageBundle.message("actions.artifacts.downloading", artifact.name)
                        val target = ArtifactZips.targetOf(folder, artifact, extract)
                        val zip = if (extract) Files.createTempFile("gh-artifact-", ".zip") else target
                        var complete = false
                        try {
                            runBlockingCancellable {
                                api.downloadArtifact(repo, artifact.id, zip) { written, _ ->
                                    indicator.fraction = ((done + written).toDouble() / total).coerceAtMost(1.0)
                                }
                            }
                            if (extract) {
                                indicator.text2 = MyMessageBundle.message("actions.artifacts.extracting")
                                ArtifactZips.extract(zip, target)
                            }
                            complete = true
                        } finally {
                            // No half-written ZIP left behind (failed or cancelled).
                            if (extract || !complete) Files.deleteIfExists(zip)
                        }
                        done += artifact.sizeInBytes
                        targets.add(target)
                    }
                } catch (e: GitHubApiException) {
                    notifyFailure(project, MyMessageBundle.message("actions.artifacts.failed"), e.error)
                    return
                } catch (e: IOException) {
                    notifyFailure(project, MyMessageBundle.message("actions.artifacts.failed"),
                        io.github.natank25.api.GitHubApiError.Network(e.message ?: e.javaClass.simpleName))
                    return
                }
                LocalFileSystem.getInstance().refreshNioFiles(targets)
                finished(project, artifacts, folder, open)
            }
        }.queue()
    }

    private fun finished(project: Project, artifacts: List<Artifact>, folder: Path, open: Boolean) {
        if (open) RevealFileAction.openDirectory(folder)
        val text = if (artifacts.size == 1) MyMessageBundle.message("actions.artifacts.done", artifacts[0].name, folder.toString())
        else MyMessageBundle.message("actions.artifacts.done.many", artifacts.size, folder.toString())
        NotificationGroupManager.getInstance().getNotificationGroup(GitHubAuthService.NOTIFICATION_GROUP).createNotification(StringUtil.escapeXmlEntities(text), NotificationType.INFORMATION)
            .addAction(NotificationAction.createSimpleExpiring(MyMessageBundle.message("actions.artifacts.open.folder")) { RevealFileAction.openDirectory(folder) })
            .notify(project)
    }

    /** For the tooltip and the list: "4.4 MB". */
    fun sizeText(bytes: Long): String = StringUtil.formatFileSize(bytes)
}

/** Where to download artifacts, and whether to extract them. Modal; no Markdown editor in it. */
class ArtifactDownloadDialog(project: Project, private val artifacts: List<Artifact>, folder: String, extract: Boolean, openFolder: Boolean) :
    DialogWrapper(project) {
    private val folderField = TextFieldWithBrowseButton().apply {
        text = folder
        addBrowseFolderListener(project, FileChooserDescriptorFactory.createSingleFolderDescriptor()
            .withTitle(MyMessageBundle.message("actions.artifacts.dialog.folder")))
    }
    private val extractBox = JBCheckBox(MyMessageBundle.message("actions.artifacts.dialog.extract"), extract)
    private val openBox = JBCheckBox(MyMessageBundle.message("actions.artifacts.dialog.open"), openFolder)

    val folder: String get() = folderField.text.trim()
    val extract: Boolean get() = extractBox.isSelected
    val openFolder: Boolean get() = openBox.isSelected

    init {
        title = if (artifacts.size == 1) MyMessageBundle.message("actions.artifacts.dialog.title", artifacts[0].name)
        else MyMessageBundle.message("actions.artifacts.dialog.title.many", artifacts.size)
        setOKButtonText(MyMessageBundle.message("actions.artifacts.dialog.ok"))
        init()
    }

    override fun createCenterPanel(): JComponent = panel {
        row(MyMessageBundle.message("actions.artifacts.dialog.to")) { cell(folderField).align(AlignX.FILL).resizableColumn() }
        row { cell(extractBox) }
        row { cell(openBox) }
        row {
            comment(MyMessageBundle.message("actions.artifacts.dialog.size", ArtifactDownloads.sizeText(artifacts.sumOf { it.sizeInBytes })))
        }
    }

    override fun doValidate() =
        if (folder.isEmpty()) com.intellij.openapi.ui.ValidationInfo(MyMessageBundle.message("actions.artifacts.dialog.no.folder"), folderField) else null
}
