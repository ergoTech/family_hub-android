package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The app's tabs (`AppTab`). */
sealed interface AppTab {
    /** A key that names the tab, kept by its saved state. */
    val key: String

    data object Services : AppTab {
        override val key = "services"
    }

    data object Family : AppTab {
        override val key = "family"
    }

    /** The hub's administration: the superadmin only. */
    data object Admin : AppTab {
        override val key = "admin"
    }

    /** A module's own tab, by the module's id. */
    data class Module(val id: String) : AppTab {
        override val key = "module:$id"
    }
}

/**
 * The app's state: the active hub and the selected tab (`fh:ios/FamilyHub/Model/AppModel.swift`). Read and changed
 * on the main thread.
 *
 * @param scope where the hub's reads run; the main thread's.
 */
@Stable
class AppModel(val env: AppEnvironment, private val scope: CoroutineScope) {
    /** The hub in use; null while the app has none. */
    var active: ActiveHub? by mutableStateOf(null)
        private set

    private var selected: AppTab by mutableStateOf(AppTab.Services)

    /** The selected tab. Any change of it cancels the launch rule. */
    var tab: AppTab
        get() = selected
        set(value) {
            selected = value
            landsOnLeftmost = false
        }

    /**
     * The app opens on the leftmost tab: set with the hub, applied when its module tabs are known, dropped by the first
     * selection of any tab.
     */
    private var landsOnLeftmost = true

    init {
        env.savedHubs().firstOrNull()?.let { active = ActiveHub(it, env.connector, ::hubChanged) }
    }

    /** The retry that runs, if any: a second tap waits for it instead of starting another. */
    private var retrying: Job? = null

    /** The shell's reads while it is in front. */
    private var watching: Job? = null

    /** Starts the active hub. */
    fun start(): Job = scope.launch { active?.connect() }

    /** The problem screen's «Retry»: the screen stays until there is an answer. */
    fun retry(): Job {
        retrying?.takeIf { it.isActive }?.let { return it }
        return scope.launch { active?.connect(quiet = true) }.also { retrying = it }
    }

    /**
     * The shell came to the front (it appeared, or the app returned to the foreground): the person, the tabs and the
     * badges are read now, then again every [BADGE_INTERVAL_MS] while the person is the superadmin (IA §1.2).
     */
    fun shellStarted(hub: ActiveHub) {
        watching?.cancel()
        watching = scope.launch {
            hub.refresh()
            while (hub.isSuperadmin) {
                delay(BADGE_INTERVAL_MS)
                hub.refresh()
            }
        }
    }

    /** The shell left the front: no more reads until it is back. */
    fun shellStopped() {
        watching?.cancel()
        watching = null
    }

    /** The leftmost tab: the first module tab of the active hub, else Services. */
    val leftmostTab: AppTab
        get() = active?.moduleTabs?.firstOrNull()?.let { AppTab.Module(it.id) } ?: AppTab.Services

    private fun hubChanged(hub: ActiveHub) {
        if (hub !== active) return
        val tabs = hub.moduleTabs ?: return
        val current = selected
        when {
            // Once: setting the tab drops the rule.
            landsOnLeftmost -> tab = leftmostTab
            // A tab whose module went away: the leftmost one.
            current is AppTab.Module && tabs.none { it.id == current.id } -> tab = leftmostTab
            // The superadmin lost the role: the Admin tab goes, Services takes its place (ShellView).
            current == AppTab.Admin && !hub.isSuperadmin -> tab = AppTab.Services
        }
    }

    companion object {
        /** How often the superadmin's badges are read while the app is in front (`ShellView`). */
        const val BADGE_INTERVAL_MS = 60_000L
    }
}
