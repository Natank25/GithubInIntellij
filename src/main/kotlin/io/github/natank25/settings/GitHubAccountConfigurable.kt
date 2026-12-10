package io.github.natank25.settings

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.components.service
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.ui.DialogPanel
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.COLUMNS_LARGE
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.columns
import com.intellij.ui.dsl.builder.panel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.GitHubGraphQLClient
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.UserApi
import io.github.natank25.auth.GitHubTokenStore
import javax.swing.JLabel

/** Settings > Tools > GH InPlace: the personal access token for a GitHub host. */
class GitHubAccountConfigurable : BoundConfigurable(MyMessageBundle.message("settings.display.name")) {
    private val store get() = service<GitHubTokenStore>()
    private var host: String
        get() = PropertiesComponent.getInstance().getValue(HOST_KEY, GitHubServer.GITHUB_COM.host)
        set(value) = PropertiesComponent.getInstance().setValue(HOST_KEY, value, GitHubServer.GITHUB_COM.host)
    private lateinit var hostField: JBTextField
    private lateinit var tokenField: JBPasswordField
    private val testResult = JLabel()

    override fun createPanel(): DialogPanel = panel {
        row(MyMessageBundle.message("settings.host.label")) {
            hostField = textField()
                .bindText({ host }, { host = it.trim().ifEmpty { GitHubServer.GITHUB_COM.host } })
                .columns(COLUMNS_LARGE)
                .component
        }
        row(MyMessageBundle.message("settings.token.label")) {
            tokenField = passwordField()
                // The host is applied first (rows apply in order), so the token is saved under the new host.
                .bindText({ store.get(host).orEmpty() }, { store.set(host, it) })
                .align(AlignX.FILL)
                .comment(MyMessageBundle.message("settings.token.comment"))
                .component
        }
        row {
            browserLink(MyMessageBundle.message("settings.token.create"), CREATE_TOKEN_URL)
        }
        row {
            button(MyMessageBundle.message("settings.test.button")) { testConnection() }
            cell(testResult)
        }
    }

    private fun testConnection() {
        val server = serverFor(hostField.text.trim().ifEmpty { GitHubServer.GITHUB_COM.host })
        val token = String(tokenField.password).trim().ifEmpty { null } ?: store.get(server.host)
        if (token == null) {
            testResult.text = MyMessageBundle.message("settings.test.no.token")
            return
        }
        testResult.text = try {
            val login = runWithModalProgressBlocking(ModalTaskOwner.guess(), MyMessageBundle.message("settings.test.progress")) {
                UserApi(GitHubGraphQLClient(server, token = { token })).viewerLogin()
            }
            MyMessageBundle.message("settings.test.ok", login)
        } catch (e: GitHubApiException) {
            when (val error = e.error) {
                GitHubApiError.Unauthorized -> MyMessageBundle.message("settings.test.unauthorized")
                else -> MyMessageBundle.message("settings.test.failed", error.toString())
            }
        }
    }

    companion object {
        private const val HOST_KEY = "io.github.natank25.settings.host"
        private const val CREATE_TOKEN_URL =
            "https://github.com/settings/tokens/new?scopes=repo,read:org,project&description=GH%20InPlace"

        /** github.com, or a GitHub Enterprise Server host whose API lives under `/api/graphql`. */
        internal fun serverFor(host: String): GitHubServer =
            if (host.equals(GitHubServer.GITHUB_COM.host, ignoreCase = true)) GitHubServer.GITHUB_COM
            else GitHubServer(host, "https://$host", "https://$host/api/graphql")
    }
}
