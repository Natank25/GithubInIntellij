package io.github.natank25.actions

import com.intellij.openapi.application.EDT
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.project.Project
import com.intellij.testFramework.LightVirtualFile
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.ActionsApi
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.ui.notifyFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A job's log made readable ([clean]: colour codes out, GitHub's grouping markers as plain lines; no Swing) and shown. */
object JobLogs {
    private val ANSI = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
    private val TIMESTAMP = Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z ")

    fun clean(log: String, timestamps: Boolean = false): String = log
        .removePrefix("﻿")
        .lineSequence()
        .map { line ->
            val text = ANSI.replace(line.removeSuffix("\r"), "")
            val body = if (timestamps) text else TIMESTAMP.replaceFirst(text, "")
            when {
                body.startsWith("##[group]") -> "▸ " + body.removePrefix("##[group]")
                body.startsWith("##[endgroup]") -> ""
                body.startsWith("##[error]") -> "Error: " + body.removePrefix("##[error]")
                body.startsWith("##[warning]") -> "Warning: " + body.removePrefix("##[warning]")
                body.startsWith("##[") && body.contains(']') -> body.substringAfter(']')
                else -> body
            }
        }
        .joinToString("\n")

    /** Reads job [jobId]'s log and opens it in a read-only editor tab; a failure is notified. */
    suspend fun open(project: Project, api: ActionsApi, repo: RepoCoordinates, jobId: Long, jobName: String) {
        try {
            val text = withContext(Dispatchers.Default) { clean(api.jobLog(repo, jobId)) }
            withContext(Dispatchers.EDT) {
                val file = LightVirtualFile(MyMessageBundle.message("actions.log.file", jobName.replace('/', '-')), PlainTextFileType.INSTANCE, text)
                file.isWritable = false
                OpenFileDescriptor(project, file).navigate(true)
            }
        } catch (e: GitHubApiException) {
            withContext(Dispatchers.EDT) { notifyFailure(project, MyMessageBundle.message("actions.log.failed", jobName), e.error) }
        }
    }
}
