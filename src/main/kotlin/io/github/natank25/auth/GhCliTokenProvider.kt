package io.github.natank25.auth

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.util.ExecUtil
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.EnvironmentUtil
import io.github.natank25.api.GitHubServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Tokens from the GitHub CLI: `gh auth token --hostname <host>`. Returns null if `gh` is missing or signed out. */
class GhCliTokenProvider(
    private val findGh: () -> String? = ::findGhOnPath,
) : GitHubTokenProvider {

    override suspend fun token(server: GitHubServer): String? {
        val gh = findGh() ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val commandLine = GeneralCommandLine(gh, "auth", "token", "--hostname", server.host)
                    .withEnvironment("GH_PROMPT_DISABLED", "1")
                val output = ExecUtil.execAndGetOutput(commandLine, TIMEOUT_MS)
                if (output.isTimeout) null else parseTokenOutput(output.exitCode, output.stdout)
            } catch (e: ExecutionException) {
                LOG.info("Could not run gh", e)
                null
            }
        }
    }

    companion object {
        private val LOG = logger<GhCliTokenProvider>()
        private const val TIMEOUT_MS = 5_000

        /** Looks for `gh` on the IDE's PATH (which the IDE loads from the user's shell at startup). */
        private fun findGhOnPath(): String? = findOnPath(EnvironmentUtil.getValue("PATH"), SystemInfo.isWindows)

        internal fun findOnPath(path: String?, windows: Boolean, isExecutable: (File) -> Boolean = { it.isFile && it.canExecute() }): String? {
            val names = if (windows) listOf("gh.exe", "gh.cmd", "gh.bat") else listOf("gh")
            return path.orEmpty().split(File.pathSeparatorChar).asSequence()
                .filter { it.isNotBlank() }
                .flatMap { dir -> names.asSequence().map { File(dir, it) } }
                .firstOrNull(isExecutable)
                ?.path
        }

        /** The token is the only line `gh` prints on success; any other outcome means "no token". */
        internal fun parseTokenOutput(exitCode: Int, stdout: String): String? {
            if (exitCode != 0) return null
            val token = stdout.trim()
            return token.takeIf { it.isNotEmpty() && token.none(Char::isWhitespace) }
        }
    }
}
