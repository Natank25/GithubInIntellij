package io.github.natank25.ui

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.util.ExecUtil
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.util.SystemInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class HourCycle { AUTO, H24, H12 }

/**
 * How dates and times are shown: the locale (default: the system's `LC_TIME`/`LANG`) and the clock (default: the
 * desktop's clock setting where it can be read, else the locale's). The IDE often runs with an English locale
 * whatever the system says, so the IDE's own date format is not used.
 */
@Service(Service.Level.APP)
@State(name = "GHInPlaceDateFormats", storages = [Storage("ghInPlace.xml")])
class DateFormats(scope: CoroutineScope) : SimplePersistentStateComponent<DateFormats.FormatState>(FormatState()) {
    class FormatState : BaseState() {
        /** BCP 47 tag, or null for the system locale. */
        var localeTag by string()
        var hourCycle by enum(HourCycle.AUTO)
    }

    /** The desktop's clock: true for 24-hour, false for 12-hour, null when unknown (yet). */
    @Volatile var desktopUses24Hour: Boolean? = null
        private set

    @Volatile private var cached: Pair<Long, DateTexts>? = null

    init {
        if (SystemInfo.isLinux) scope.launch(Dispatchers.IO) {
            desktopUses24Hour = readGnomeClockFormat()
            cached = null
        }
    }

    val locale: Locale get() = state.localeTag?.let(Locale::forLanguageTag) ?: systemLocale()

    val use24Hour: Boolean get() = resolve24Hour(state.hourCycle, desktopUses24Hour, locale)

    /** The formatter for the current settings. */
    val texts: DateTexts
        get() {
            val stamp = state.modificationCount
            cached?.takeIf { it.first == stamp }?.let { return it.second }
            return DateTexts(locale, use24Hour).also { cached = stamp to it }
        }

    private fun readGnomeClockFormat(): Boolean? = try {
        val output = ExecUtil.execAndGetOutput(
            GeneralCommandLine("gsettings", "get", "org.gnome.desktop.interface", "clock-format"), 2_000)
        if (output.exitCode == 0) parseGnomeClockFormat(output.stdout) else null
    } catch (e: Exception) {
        thisLogger().debug("Could not read the desktop clock format", e)
        null
    }

    companion object {
        val texts: DateTexts get() = service<DateFormats>().texts

        /** The locale from `LC_ALL`, `LC_TIME` or `LANG` (like `de_CH.UTF-8@euro`), else the JVM's format locale. */
        fun systemLocale(env: (String) -> String? = System::getenv): Locale =
            listOf("LC_ALL", "LC_TIME", "LANG").firstNotNullOfOrNull { env(it)?.let(::parsePosixLocale) }
                ?: Locale.getDefault(Locale.Category.FORMAT)

        internal fun parsePosixLocale(value: String): Locale? {
            val name = value.substringBefore('.').substringBefore('@').trim()
            if (name.isEmpty() || name == "C" || name == "POSIX") return null
            return Locale.forLanguageTag(name.replace('_', '-')).takeIf { it.language.isNotEmpty() }
        }

        internal fun parseGnomeClockFormat(output: String): Boolean? = when (output.trim().trim('\'')) {
            "24h" -> true
            "12h" -> false
            else -> null
        }

        internal fun resolve24Hour(cycle: HourCycle, desktop: Boolean?, locale: Locale): Boolean = when (cycle) {
            HourCycle.H24 -> true
            HourCycle.H12 -> false
            HourCycle.AUTO -> desktop ?: localeUses24Hour(locale)
        }

        /** Whether the locale's own short time format ("j" skeleton) has no AM/PM. */
        internal fun localeUses24Hour(locale: Locale): Boolean =
            DateTimeFormatter.ofLocalizedPattern("jm").withLocale(locale)
                .format(java.time.LocalTime.of(15, 0)).contains("15")
    }
}
