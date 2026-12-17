package io.github.natank25.actions

/** A job's log made readable: colour codes out, GitHub's grouping markers as plain lines. No Swing. */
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
}
