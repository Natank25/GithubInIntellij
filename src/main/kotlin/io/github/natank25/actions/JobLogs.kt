package io.github.natank25.actions

import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import io.github.natank25.api.ActionsApi
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.actions.logs.JobLogOpener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A job's log made readable ([clean]: colour codes out, GitHub's grouping markers as plain lines; no Swing) and opened. */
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

    /** Opens job [jobId]'s log in a tab, folded by step (see [JobLogOpener]); the tab reads it. */
    suspend fun open(project: Project, api: ActionsApi, repo: RepoCoordinates, jobId: Long, jobName: String) {
        withContext(Dispatchers.EDT) { JobLogOpener.open(project, api, repo, jobId, jobName) }
    }
}
