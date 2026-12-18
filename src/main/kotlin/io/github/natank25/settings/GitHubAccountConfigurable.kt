package io.github.natank25.settings

import com.intellij.ui.dsl.builder.bindIntValue
import com.intellij.ui.dsl.builder.selected
import com.intellij.ui.dsl.builder.bindSelected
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
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.project.ProjectManager
import io.github.natank25.MyMessageBundle
import io.github.natank25.checks.CiAnnotationsService
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.GitHubGraphQLClient
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.UserApi
import io.github.natank25.auth.GitHubTokenStore
import io.github.natank25.ui.DateFormats
import io.github.natank25.ui.DateTexts
import io.github.natank25.ui.HourCycle
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.dsl.builder.bindItem
import java.time.Instant
import java.util.Locale
import javax.swing.JLabel
import javax.swing.JList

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
        row(MyMessageBundle.message("settings.refresh.label")) {
            spinner(0..LiveRefreshSettings.MAX_MINUTES)
                .bindIntValue(service<LiveRefreshSettings>().state::minutes)
            label(MyMessageBundle.message("settings.refresh.unit"))
        }.rowComment(MyMessageBundle.message("settings.refresh.comment"))
        group(MyMessageBundle.message("settings.notifications.group")) {
            val settings = service<GitHubNotificationsSettings>().state
            lateinit var popups: com.intellij.ui.dsl.builder.Cell<javax.swing.JCheckBox>
            row {
                popups = checkBox(MyMessageBundle.message("settings.notifications.popups"))
                    .bindSelected(settings::popups)
                    .comment(MyMessageBundle.message("settings.notifications.popups.comment"))
            }
            row {
                checkBox(MyMessageBundle.message("settings.notifications.only.direct"))
                    .bindSelected(settings::popupsOnlyDirect)
                    .enabledIf(popups.selected)
            }
        }
        group(MyMessageBundle.message("settings.ci.group")) {
            row {
                checkBox(MyMessageBundle.message("settings.ci.enabled"))
                    .bindSelected(service<CiAnnotationsSettings>().state::enabled)
                    .comment(MyMessageBundle.message("settings.ci.enabled.comment"))
                    .onApply {
                        ProjectManager.getInstance().openProjects.forEach { it.serviceIfCreated<CiAnnotationsService>()?.requestReload() }
                    }
            }
        }
        group(MyMessageBundle.message("settings.dates.group")) {
            val formats = service<DateFormats>()
            lateinit var localeBox: ComboBox<LocaleChoice>
            lateinit var clockBox: ComboBox<HourCycle>
            val preview = JLabel()
            fun updatePreview() {
                val locale = (localeBox.item ?: LocaleChoice.SYSTEM).locale
                val use24Hour = DateFormats.resolve24Hour(clockBox.item ?: HourCycle.AUTO, formats.desktopUses24Hour, locale)
                preview.text = MyMessageBundle.message("settings.dates.preview", DateTexts(locale, use24Hour).dateTime(Instant.now()))
            }
            row(MyMessageBundle.message("settings.dates.locale")) {
                localeBox = comboBox(LocaleChoice.all(), LocaleChoice.Renderer())
                    .bindItem({ LocaleChoice(formats.state.localeTag) }, { formats.state.localeTag = it?.tag })
                    .component
                localeBox.isSwingPopup = false
            }
            row(MyMessageBundle.message("settings.dates.clock")) {
                clockBox = comboBox(HourCycle.entries, HourCycleRenderer(formats.desktopUses24Hour))
                    .bindItem({ formats.state.hourCycle }, { formats.state.hourCycle = it ?: HourCycle.AUTO })
                    .component
            }
            row { cell(preview) }
            localeBox.addActionListener { updatePreview() }
            clockBox.addActionListener { updatePreview() }
            onReset { updatePreview() }
        }
    }

    /** A locale choice; `tag == null` is the system locale. */
    internal data class LocaleChoice(val tag: String?) {
        val locale: Locale get() = tag?.let(Locale::forLanguageTag) ?: DateFormats.systemLocale()

        class Renderer : ColoredListCellRenderer<LocaleChoice>() {
            override fun customizeCellRenderer(list: JList<out LocaleChoice>, value: LocaleChoice?, index: Int, selected: Boolean, hasFocus: Boolean) {
                val choice = value ?: SYSTEM
                if (choice.tag == null) {
                    append(MyMessageBundle.message("settings.dates.locale.system", choice.locale.getDisplayName(choice.locale)))
                } else {
                    append(choice.locale.getDisplayName(choice.locale))
                    append("  ${choice.tag}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                }
            }
        }

        companion object {
            val SYSTEM = LocaleChoice(null)

            /** The system entry, then every language-and-country locale, by name. */
            fun all(): List<LocaleChoice> = listOf(SYSTEM) + Locale.getAvailableLocales()
                .filter { it.language.isNotEmpty() && it.country.isNotEmpty() && it.variant.isEmpty() && it.script.isEmpty() }
                .sortedBy { it.getDisplayName(it).lowercase() }
                .map { LocaleChoice(it.toLanguageTag()) }
        }
    }

    private class HourCycleRenderer(private val desktop: Boolean?) : ColoredListCellRenderer<HourCycle>() {
        override fun customizeCellRenderer(list: JList<out HourCycle>, value: HourCycle?, index: Int, selected: Boolean, hasFocus: Boolean) {
            append(when (value ?: HourCycle.AUTO) {
                HourCycle.AUTO -> MyMessageBundle.message(when (desktop) {
                    true -> "settings.dates.clock.auto.24"
                    false -> "settings.dates.clock.auto.12"
                    null -> "settings.dates.clock.auto"
                })
                HourCycle.H24 -> MyMessageBundle.message("settings.dates.clock.24")
                HourCycle.H12 -> MyMessageBundle.message("settings.dates.clock.12")
            })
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
