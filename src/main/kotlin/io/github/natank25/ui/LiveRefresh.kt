package io.github.natank25.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import io.github.natank25.settings.LiveRefreshSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import javax.swing.JComponent

/**
 * Live refresh: calls [refresh] every few minutes (Settings > Tools > GH InPlace), but only while [component] is
 * on screen and the IDE is the active application, so hidden lists and a background IDE cost no requests. After
 * being hidden longer than the interval, it refreshes within [TICK] of showing again.
 */
object LiveRefresh {
    private val TICK = kotlin.time.Duration.parse("15s")

    fun install(component: JComponent, scope: CoroutineScope, refresh: () -> Unit) {
        scope.launch(Dispatchers.EDT) {
            var last = Instant.now()
            while (true) {
                delay(TICK)
                val now = Instant.now()
                val minutes = service<LiveRefreshSettings>().state.minutes
                if (due(now, last, minutes, component.isShowing, ApplicationManager.getApplication().isActive)) {
                    last = now
                    refresh()
                }
            }
        }
    }

    /** Whether a refresh is due: on, visible, active, and [minutes] passed since [last]. */
    fun due(now: Instant, last: Instant, minutes: Int, showing: Boolean, active: Boolean): Boolean =
        minutes > 0 && showing && active && Duration.between(last, now) >= Duration.ofMinutes(minutes.toLong())
}
