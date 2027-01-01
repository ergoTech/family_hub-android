package familyhub.app.model

import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import familyhub.app.R
import familyhub.fakehub.DemoWords
import familyhub.hubkit.auth.AppConnectCallback
import familyhub.hubkit.auth.AppKey
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryVerdict
import familyhub.hubkit.links.HubAddress
import familyhub.hubkit.links.HubLink
import familyhub.hubkit.links.LinkHost
import familyhub.hubkit.links.LinkInput
import familyhub.hubkit.live.LiveConnection
import familyhub.hubkit.live.LiveWire
import familyhub.hubkit.models.SignedIn
import familyhub.hubkit.push.PushKind
import familyhub.hubkit.push.PushOpenException
import familyhub.hubkit.push.PushSeen
import familyhub.hubkit.snapshot.SnapshotStore
import familyhub.hubkit.tabs.TabLinks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The app's URL scheme: `familyhub://open?…` and `familyhub://connect?…`. The manifest's intent filters name the same one. */
const val APP_SCHEME = "familyhub"

/** What the scanner did with a code it read. */
sealed interface ScanResult {
    /** A hub link: the scanner closed and the link's flow opened. */
    data object Opened : ScanResult

    /** Not a Family Hub link: the camera keeps reading. */
    data object NotHub : ScanResult

    /**
     * A setup link, which only the hub's website handles: the scanner offers to open it in the browser. The URL carries
     * a token, so this is not a data class: its `toString` never shows it.
     */
    class Setup(val url: String) : ScanResult {
        override fun toString() = "ScanResult.Setup(redacted)"
    }
}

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

    companion object {
        private const val MODULE = "module:"

        /** The tab a [key] names; null for none. */
        fun of(key: String): AppTab? = when {
            key == Services.key -> Services
            key == Family.key -> Family
            key == Admin.key -> Admin
            key.startsWith(MODULE) && key.length > MODULE.length -> Module(key.removePrefix(MODULE))
            else -> null
        }
    }
}

/** What the app keeps across the death of its process ([AppModel.savedUi]): nothing secret. */
data class SavedUi(
    /** The selected tab's [AppTab.key], while the app has a hub. */
    val tab: String? = null,
    /** O1's steps, while it has none. */
    val steps: List<SavedStep> = emptyList(),
)

/** A step of O1 that is kept: never a link's. */
sealed interface SavedStep {
    /** O1a: the field's text, and whether a `familyhub://open` link prefilled it. */
    data class Address(val text: String, val linked: Boolean = false) : SavedStep

    /** O7, for a hub's origin. */
    data class SignIn(val origin: String) : SavedStep
}

/**
 * The app's state: the active hub and the selected tab (`fh:ios/FamilyHub/Model/AppModel.swift`). Read and changed
 * on the main thread.
 *
 * @param scope where the hub's reads run; the main thread's.
 */
@Stable
class AppModel(
    val env: AppEnvironment,
    internal val scope: CoroutineScope,
    /** Milliseconds since boot, sleep included (`SystemClock.elapsedRealtime`); tests pass their own. */
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    /** What the app kept of its screens when the system ended its process ([savedUi]); null on a fresh start. */
    restored: SavedUi? = null,
) {
    /** The hub in use; null while the app has none. */
    var active: ActiveHub? by mutableStateOf(null)
        private set

    /** The hubs saved on this device, the most recently used first; not one that is being [remove]d. */
    var hubs: List<SavedHub> by mutableStateOf(env.savedHubs())
        private set

    /** The removals that still run, by the hub's origin. */
    private val removals = HashMap<String, Job>()

    /** O1 and its steps: the app's first screen while it has no hub. A new one starts after the farewell. */
    var rootOnboarding: Onboarding by mutableStateOf(Onboarding(this))
        private set

    /** F13: the family or the person was deleted, and the farewell covers everything until «Close» ([closeFarewell]). */
    var showsFarewell: Boolean by mutableStateOf(false)
        private set

    /** The farewell is of a person who deleted their own account, not of a whole family. */
    var farewellIsPerson: Boolean by mutableStateOf(false)
        private set

    private var shownOverlay: Onboarding? by mutableStateOf(null)

    /** A link's step over the tabs, while the app has a hub; null when there is none. */
    var overlay: Onboarding?
        get() = shownOverlay
        private set(value) {
            shownOverlay = value
            if (value == null) overlayClosed?.complete(Unit)
        }

    /** Completed when [overlay] closes: a tapped notification waits for it. */
    private var overlayClosed: CompletableDeferred<Unit>? = null

    /**
     * The demo's model while «Try the demo» runs (`AppModel.demo` on iOS): a second model on [demoEnvironment], whose
     * screens show in place of this one's. It shares nothing with this model but the app's words.
     */
    var demo: AppModel? by mutableStateOf(null)
        private set

    /** What the demo's scope lives in: cancelled when the demo ends. */
    private var demoJob: Job? = null

    /** Set on the demo's own model: how it leaves the demo. */
    private var leavesDemo: (() -> Unit)? = null

    /** This is the demo's model. */
    val isDemo: Boolean get() = leavesDemo != null

    /** One sentence for what the demo cannot do, until the screen has shown it. */
    var demoNote: Int? by mutableStateOf(null)
        private set

    /** «Try the demo» on the welcome screen: only while the app has no hub. */
    fun enterDemo(words: DemoWords) {
        if (demo != null || isDemo || active != null) return
        val job = SupervisorJob(scope.coroutineContext[Job])
        val model = AppModel(demoEnvironment(env, words), CoroutineScope(scope.coroutineContext + job), elapsed)
        model.leavesDemo = ::leaveDemo
        demoJob = job
        demo = model
        model.start()
    }

    /** «Leave the demo»: the demo's model goes with everything it held, and the welcome shows again. */
    fun leaveDemo() {
        val model = demo ?: return
        demo = null
        model.leavesDemo = null
        model.active?.retire()
        demoJob?.cancel()
        demoJob = null
    }

    /** Leaves the demo from any of its screens («Demo» in the bar, a sign-out, the hub's removal). */
    fun exitDemo() {
        leavesDemo?.invoke()
    }

    fun explainDemo(@StringRes text: Int) {
        demoNote = text
    }

    fun consumeDemoNote(shown: Int) {
        if (demoNote == shown) demoNote = null
    }

    /** The onboarding on screen, if any. */
    val onboarding: Onboarding?
        get() = if (active == null) rootOnboarding else overlay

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
        hubs.firstOrNull()?.let { active = ActiveHub(it, this) }
    }

    /** The retry that runs, if any: a second tap waits for it instead of starting another. */
    private var retrying: Job? = null

    /** The shell's reads while it is in front. */
    private var watching: Job? = null

    /** The reads of the open confirmations while the shell is in front. */
    private var watchingConfirms: Job? = null

    /**
     * Starts the active hub, then puts this phone on the other saved hubs too (`AppModel.start` on iOS); on the active one as
     * well when its tabs did not open: a hub whose session ended may still wait for a new push token.
     */
    fun start(): Job = scope.launch {
        active?.connect()
        env.phone?.let { phone ->
            for (hub in hubs) {
                val origin = HubOrigin.parse(hub.origin)
                // The open one put the phone there itself.
                val isOpen = active?.let { it.saved.origin == hub.origin && it.state == HubState.Ready } == true
                if (origin != null && hub.personId != null && !isOpen) phone.refresh(origin, hub.personId)
            }
        }
    }

    /** The system's question whether the app may show notifications is due: the screen asks it ([notificationsAsked]). */
    var asksNotifications: Boolean by mutableStateOf(false)
        private set

    /**
     * Asks once in the app's life, when the first hub that can push to this phone is open: not on a phone that gets no
     * token, where a yes would bring nothing.
     */
    internal suspend fun askAboutNotifications(phone: PhoneDevice) {
        val permission = env.notifications ?: return
        if (permission.canAsk && phone.hasToken() && permission.canAsk) asksNotifications = true
    }

    /** The question is on screen: a screen made again meanwhile does not ask it twice. */
    fun notificationsAsking() {
        asksNotifications = false
    }

    /** The person answered, the system's question or the app's screen before it, whatever they said. */
    fun notificationsAsked() {
        asksNotifications = false
        env.notifications?.asked()
    }

    /** Runs [block] in the app's scope, on the main thread: the flows' network calls and ceremonies. */
    internal fun launch(block: suspend () -> Unit): Job = scope.launch { block() }

    /**
     * Runs [block] in the app's scope, on the main thread, for callers that share its result: a ceremony goes on when
     * the call that started it is cancelled, for the others that wait for it.
     */
    internal fun <T> async(block: suspend () -> T): Deferred<T> = scope.async { block() }

    /** The problem screen's «Retry»: the screen stays until there is an answer. */
    fun retry(): Job {
        retrying?.takeIf { it.isActive }?.let { return it }
        return scope.launch { active?.connect(quiet = true) }.also { retrying = it }
    }

    /**
     * The shell came to the front (it appeared, or the app returned to the foreground): the person, the tabs and the
     * badges are read now (unless the launch has just read them for it), then again every [BADGE_INTERVAL_MS] while the
     * person is the superadmin (IA §1.2). The open confirmations are read at once, every [CONFIRMS_INTERVAL_MS], and
     * whenever the hub answers again after a problem (`ConfirmBanner`).
     */
    fun shellStarted(hub: ActiveHub) {
        watching?.cancel()
        watching = scope.launch {
            hub.shellStarted()
            while (hub.isSuperadmin) {
                delay(BADGE_INTERVAL_MS)
                hub.refresh()
            }
        }
        watchingConfirms?.cancel()
        watchingConfirms = scope.launch {
            // The epoch grows when the hub answers again and when the app returns; the first value is what is read now.
            launch { snapshotFlow { hub.refreshEpoch }.drop(1).collect { hub.confirms.refresh() } }
            while (true) {
                hub.confirms.refresh()
                delay(CONFIRMS_INTERVAL_MS)
            }
        }
    }

    /** The elapsed-time clock of [appStopped] and [appStarted]; it counts the time the device sleeps too. */
    private var leftAt: Long? = null

    /** The app went to the background (the last of its activities stopped). */
    fun appStopped() {
        demo?.appStopped()
        // A live screen shows what the person does in a browser: nothing of it flows while nobody looks.
        live?.enterBackground()
        leftAt = elapsed()
        active?.leftFront()
    }

    /**
     * The app came to the foreground (`ProcessLifecycleOwner`'s `ON_START`, `ShellView`'s `scenePhase` on iOS): the
     * screens read again, and discovery too after [ActiveHub.REVALIDATE_AFTER] away. Only a real return counts: the
     * app's first start was not preceded by a stop, so it reads nothing here (the hub's own start does).
     */
    fun appStarted(): Job? {
        demo?.appStarted()
        live?.enterForeground()
        val left = leftAt ?: return null
        leftAt = null
        val away = (elapsed() - left).milliseconds
        return scope.launch { active?.sceneBecameActive(away) }
    }

    /** The shell left the front: no more reads until it is back. */
    fun shellStopped() {
        watching?.cancel()
        watching = null
        watchingConfirms?.cancel()
        watchingConfirms = null
    }

    /** A module's screen the Services tab should open (a tapped link, a notification): its tab is not in the bar. */
    var opensScreen: String? by mutableStateOf(null)
        private set

    /** A service's page the Services tab should open: the module has no tab. */
    var opensService: String? by mutableStateOf(null)
        private set

    /**
     * Shows a module: its own tab when the bar has one; else, for a module with a tab that is not pinned, its screen in
     * Services; else its page in Services (`AppModel.openModule`).
     */
    fun openModule(moduleId: String) {
        when (val destination = moduleDestination(moduleId, active?.moduleScreens)) {
            is ModuleDestination.Tab -> tab = AppTab.Module(destination.id)
            is ModuleDestination.Screen -> {
                tab = AppTab.Services
                opensScreen = destination.id
            }
            is ModuleDestination.Service -> {
                tab = AppTab.Services
                opensService = destination.id
            }
        }
    }

    /** The viewer of a module's live screen, over the app; null when none (`AppModel.live` on iOS). */
    var live: LiveViewerModel? by mutableStateOf(null)
        private set

    /** Moves each time a live screen closes: what the person did there may have changed the module's tab. */
    var closedLives: Int by mutableIntStateOf(0)
        private set

    /** The hub of [live]. */
    private var liveHub: ActiveHub? = null

    /**
     * The one way into a live screen (`AppModel.openLive` on iOS): a tab's `live` action and an answer that names a
     * session come here, and a tapped notification with `live` ([openNotification]). It may come before the hub is in use, as
     * from a tap that starts the app. The viewer opens only on a hub whose discovery, read in this run, says `live`;
     * anywhere else, and for ids of another shape, the module's own tab does.
     *
     * @param moduleName the module's name when the caller knows it.
     */
    suspend fun openLive(moduleId: String, session: String, moduleName: String? = null) {
        val hub = active ?: return
        val opens = LiveWire.isSessionId(session) && LiveWire.isModuleId(moduleId) && try {
            hub.untilReady()
            hub.verifiedDocument()?.live == true
        } catch (_: ActionDroppedException) {
            false
        } catch (_: HubError) {
            false
        } catch (_: HubCallException) {
            false
        }
        // Another hub, or a link's step over the tabs, came while this one was asked: the person is elsewhere now.
        if (active !== hub || overlay != null) return
        if (!opens) return openModule(moduleId)
        closeLive()
        val target = LiveTarget(hub.saved.origin, moduleId, session, moduleName)
        liveHub = hub
        live = LiveViewerModel(target, scope, opener = { hub.openLine(target) }, decode = ::decodeLiveFrame).also {
            // The person may have left while the module was opening its screen: it connects when they are back.
            if (leftAt == null) it.start() else it.enterBackground()
        }
    }

    /** The viewer goes: ✕, back, the end card's «Close»; or its [hub] is no longer in use. */
    fun closeLive(hub: ActiveHub? = null) {
        val viewer = live ?: return
        if (hub != null && hub !== liveHub) return
        viewer.stop()
        live = null
        liveHub = null
        closedLives++
    }

    /** «Back» while a live screen is open, whichever handler of the app under it gets it: one step in the viewer. */
    fun backFromLive() {
        val viewer = live ?: return
        if (!viewer.stepBack()) closeLive()
    }

    /** The viewer's line through the hub's call helper; one that opened for a session that ended meanwhile is closed. */
    private suspend fun ActiveHub.openLine(target: LiveTarget): LiveConnection {
        var opened: LiveConnection? = null
        try {
            return call { api -> api.openLive(target.module, target.session).also { opened = it } }
        } catch (e: Exception) {
            opened?.close()
            throw e
        }
    }

    /** The Services tab opened [id]'s screen. */
    fun consumeOpensScreen(id: String) {
        if (opensScreen == id) opensScreen = null
    }

    /** The Services tab opened [id]'s page. */
    fun consumeOpensService(id: String) {
        if (opensService == id) opensService = null
    }

    /** The leftmost tab: the first module tab of the active hub, else Services. */
    val leftmostTab: AppTab
        get() = active?.moduleTabs?.firstOrNull()?.let { AppTab.Module(it.id) } ?: AppTab.Services

    /** The [hub] read its person or its module tabs: the selected tab follows them. */
    internal fun hubChanged(hub: ActiveHub) {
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

    // Tapped notifications (`PushCenter.openNotification` of `fh:ios/FamilyHub/Push/PushCenter.swift`, v1.23.0)

    /** A notification's link for the browser, to be opened at once by the screen, which [consumeOpensLink]s it. */
    var opensLink: String? by mutableStateOf(null)
        private set

    /** A notification's link outside its hub's module: its host is shown, and the person decides. */
    var linking: ModuleTabModel.PendingLink? by mutableStateOf(null)

    fun consumeOpensLink(url: String) {
        if (opensLink == url) opensLink = null
    }

    /** A notification was tapped; [sealed] is its push's `r` and `s`. */
    fun tapNotification(sealed: Map<String, String>): Job = scope.launch { openNotification(sealed) }

    /**
     * Goes where a tapped notification leads. Its push is opened again with this phone's key and only what it says is
     * used, so that another app, which can start the exported activity, leads nowhere; a push that does not open, a test,
     * a call (T7.5) or one already acted on just leaves the app open. Then: a confirmation's sheet; a `live` session's
     * viewer; the link (at once under the module's own public path on its hub, else after the person saw the host); the
     * module on its hub. Another saved hub becomes the active one first.
     */
    internal suspend fun openNotification(sealed: Map<String, String>) {
        val taps = env.taps ?: return
        val now = env.now()
        val push = withContext(env.keyContext) {
            try {
                taps.opener.open(sealed).takeIf {
                    (it.payload.kind == PushKind.ALERT || it.payload.kind == PushKind.CONFIRM) &&
                        taps.seen.markFirst(it.seenKey, now.plus(PushSeen.ALERT_WINDOW), now)
                }
            } catch (_: PushOpenException) {
                null
            }
        } ?: return
        // An earlier tap that still waits gives way to this one; only a tap that opened does that.
        overlayClosed?.cancel()
        leaveDemo()
        val payload = push.payload
        val module = payload.module
        val live = payload.live
        val url = payload.url
        val host = url?.let(LinkHost::ascii)
        val confirm = push.confirm
        when {
            confirm != null -> onHub(push.origin) { hub ->
                try {
                    hub.confirms.openNotified(confirm)
                } catch (_: ActionDroppedException) {
                } catch (_: HubError) {
                } catch (_: HubCallException) {
                }
            }
            live != null && module != null -> onHub(push.origin) { openLive(module, live, payload.moduleName) }
            url != null && host != null ->
                if (module != null && TabLinks.opensAtOnce(url, push.origin, module)) {
                    opensLink = url
                } else {
                    linking = ModuleTabModel.PendingLink(host, url)
                }
            module != null -> onHub(push.origin) {
                closeLive()
                openModule(module)
            }
        }
    }

    /**
     * Runs [go] once the hub at [origin] is the active one and in use; not at all on a hub that is not saved here, or that
     * shows its sign-in or a problem instead.
     *
     * A step over the tabs is closed by the tap, as a new link closes it, but not one that holds a one-time link, which
     * would be lost with it: the tap waits for the person to close that one.
     */
    private suspend fun onHub(origin: HubOrigin, go: suspend (ActiveHub) -> Unit) {
        while (overlay?.steps?.any { it is OnboardingStep.Link || it is OnboardingStep.WebOnly } == true) {
            val closed = CompletableDeferred<Unit>().also { overlayClosed = it }
            closed.await()
            // The overlay closes in the middle of what closes it (a flow that adopts its hub, a switch of hubs): the tap
            // goes on once that is done, or it would be undone.
            yield()
        }
        val saved = savedHub(origin) ?: return
        activate(saved)
        val hub = active ?: return
        try {
            hub.untilReady()
        } catch (_: ActionDroppedException) {
            return
        } catch (_: HubError) {
            return
        }
        if (active === hub && overlay == null) go(hub)
    }

    // Dialogs (`Presenter` on iOS)

    /** The dialog over everything, if any: the root draws it. */
    var dialog: AppDialog? by mutableStateOf(null)
        private set

    /**
     * O10's notice, while one is on screen: its own slot, so that an alert (a failed step-up) can stand over it without
     * ending it.
     */
    var notice: RecoveryNoticeDialog? by mutableStateOf(null)
        private set

    /** Shows O10's notice and returns once the person closed it (`Presenter.recoveryNotice`). */
    internal suspend fun presentRecoveryNotice(
        title: String,
        message: String,
        button: String,
        connections: List<NoticeConnection>,
        disconnectAll: suspend () -> Unit,
    ) {
        val closed = CompletableDeferred<Unit>()
        val shown = RecoveryNoticeDialog(title, message, button, connections, disconnectAll, closed)
        notice = shown
        try {
            closed.await()
        } finally {
            if (notice === shown) notice = null
        }
    }

    /** The alert's OK, or the dialog was dismissed: it closes. A choice dismissed so is cancelled. */
    fun dismiss(dialog: AppDialog) {
        if (dialog is AppDialog.Choice) dialog.choose(null)
        if (this.dialog === dialog) this.dialog = null
    }

    /** Shows an alert: [title] over [message], with OK. */
    internal fun alert(@StringRes title: Int, @StringRes message: Int) {
        show(AppDialog.Alert(title, message))
    }

    /** Asks the person to choose one of [options] under [title]; the index chosen, null when cancelled. */
    internal suspend fun choose(@StringRes title: Int, options: List<String>): Int? {
        val answer = CompletableDeferred<Int?>()
        val choice = AppDialog.Choice(title, options, answer)
        show(choice)
        try {
            return answer.await()
        } finally {
            if (dialog === choice) dialog = null
        }
    }

    /** A new dialog replaces the one on screen; a choice it replaces is cancelled. */
    private fun show(new: AppDialog) {
        (dialog as? AppDialog.Choice)?.choose(null)
        dialog = new
    }

    /**
     * The account chooser (`AppModel.makeCeremony` on iOS): this device holds keys of several people for one hub, and
     * the person picks whose, before the prompt. Null when cancelled.
     */
    internal suspend fun chooseAccount(candidates: List<AppKey>): AppKey? {
        val names = candidates.map { it.userDisplayName.ifEmpty { it.userName } }
        return choose(R.string.ios_login_choose, names)?.let(candidates::getOrNull)
    }

    // Sign-in

    /** O7 as the active hub's signed-out state (G5): one per active hub, kept while it is the active one. */
    private var hubSignIn: SignInFlow? = null

    /**
     * The sign-in of the active hub's signed-out state (G5). Not started: the screen starts it from an effect, never
     * from its composition.
     */
    fun signInFlow(hub: ActiveHub): SignInFlow {
        hubSignIn?.takeIf { it.hub === hub }?.let { return it }
        hubSignIn?.cancel()
        return SignInFlow(HubOrigin.parse(hub.saved.origin) ?: error("a saved hub's origin"), hub, this).also {
            hubSignIn = it
        }
    }

    /** O7 for a hub from the onboarding (O1a, «Your hubs»), started. */
    internal fun signInFlow(origin: HubOrigin): SignInFlow = SignInFlow(origin, hub = null, this).also { it.start() }

    /**
     * A redemption or a sign-in succeeded at [origin]: the hub is saved for the person, one person per hub on this
     * device. Another person's session there is forgotten here first (`AppModel.adopt` on iOS).
     */
    internal suspend fun remember(origin: HubOrigin, signedIn: SignedIn) {
        val old = savedHub(origin)
        if (old != null && old.personId != null && old.personId != signedIn.person.id) {
            // Nothing of the former person's stays: their snapshot first, then their session.
            wipeSnapshots(origin)
            env.forgetSession(old)
            env.phone?.let { phone -> scope.launch { phone.forget(origin, personId = old.personId) } }
        }
        env.saveHub(origin, signedIn)
        reloadHubs()
    }

    /**
     * The hub at [origin], where [signedIn]'s person has just signed in and was [remember]ed, becomes the active one:
     * every onboarding closes and its tabs load. A link's «Open services» opens [tab]; a sign-in follows the launch
     * rule (the leftmost tab).
     */
    internal fun adopt(origin: HubOrigin, signedIn: SignedIn, tab: AppTab? = null) {
        overlay = null
        rootOnboarding.path.forEach(::stopFlow)
        rootOnboarding.path.clear()
        rootOnboarding.problem = null
        val saved = SavedHub(
            origin = origin.string,
            name = signedIn.account.name,
            personId = signedIn.person.id,
            personName = signedIn.person.name,
        )
        replaceActive(saved)
        tab?.let { this.tab = it }
        start()
    }

    /**
     * Signs out of a saved hub on this device before a link replaces its person: `POST /api/auth/logout` there, errors
     * ignored, and its session forgotten here. The active hub shows its sign-in.
     *
     * @return whether no session of this device stays open on the hub: the hub ended it, or there was none here.
     */
    internal suspend fun signOut(hub: SavedHub): Boolean {
        val hadSession = env.hasSession(hub)
        active?.takeIf { it.saved.origin == hub.origin }?.signedOut()
        val origin = HubOrigin.parse(hub.origin)
        var ended = !hadSession
        try {
            val verdict = if (hadSession) origin?.let { env.access.check(it) } else null
            if (verdict is DiscoveryVerdict.Ok) {
                env.access.client(verdict.document, hub.personId)?.let { api ->
                    // While the session still works; its failure does not stop the sign-out.
                    origin?.let { env.phone?.forget(it, api) }
                    api.logout()
                    ended = true
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // As Swift's `try?`: the session is forgotten here all the same.
        } finally {
            // The hub already shows its sign-in: a flow left half-way still forgets the session, or the next launch
            // would sign straight back in. The snapshot first: no file outlives the session.
            withContext(NonCancellable) {
                try {
                    origin?.let { wipeSnapshots(it) }
                } finally {
                    env.forgetSession(hub)
                    // Without a session: the hub is asked with the device's own secret, and nobody waits for it.
                    origin?.let { env.phone?.forget(it) }
                }
            }
        }
        return ended
    }

    // Links (IA §3.1)

    /** The overlay's close button. */
    fun close(onboarding: Onboarding) {
        if (overlay === onboarding) {
            onboarding.steps.forEach(::stopFlow)
            overlay = null
        }
    }

    /** Closes the onboarding a link's flow is in (the person said no, or the flow ended). */
    fun closeFlow(flow: LinkFlow) {
        listOfNotNull(overlay, rootOnboarding)
            .filter { open -> open.steps.any { it is OnboardingStep.Link && it.flow === flow } }
            .forEach { open -> open.steps.firstOrNull { it is OnboardingStep.Link && it.flow === flow }?.let(open::drop) }
    }

    /**
     * A link the system handed over (`onOpenURL`): `familyhub://open?…`, or a hub's page answering app connect
     * (`familyhub://connect?…`), which goes to the attempt that waits for it. A token link enters the app from its own
     * scanner, the paste button or the share sheet only: an `https` link handed to the app is refused (the app has no
     * App Links).
     */
    fun openAppLink(text: String) {
        // As on iOS: the demo ignores the system's links.
        if (demo != null) return
        if (text.startsWith("$APP_SCHEME://connect", ignoreCase = true)) return receiveConnect(text)
        val link = try {
            HubLink.parse(text, APP_SCHEME)
        } catch (_: HubLink.ParseException) {
            return
        }
        if (link is HubLink.Open) open(link)
    }

    /**
     * The answer of app connect's page: checked by the attempt that waits for it. An approval nobody waits for is never
     * used: the system ended the app's process while the tab was open, and the attempt's verifier went with it. The
     * person is told to start again, on the sign-in on screen or in an alert.
     */
    private fun receiveConnect(callback: String) {
        if (callback.length > MAX_LINK_LENGTH || env.webSheet.receive(callback)) return
        val parsed = try {
            AppConnectCallback.parse(callback, APP_SCHEME)
        } catch (_: AppConnectCallback.ParseException) {
            return
        }
        if (parsed.callback !is AppConnectCallback.Approved) return
        val step = onboarding?.steps?.lastOrNull()
        val hub = active
        when {
            step is OnboardingStep.SignIn -> step.flow.connectLost()
            // A link's flow on screen tells its own state.
            step is OnboardingStep.Link -> Unit
            step == null && hub?.state is HubState.SignedOut -> signInFlow(hub).connectLost()
            else -> alert(R.string.ios_connect_failed_title, R.string.ios_connect_start_again)
        }
    }

    /**
     * Text the person pasted (O1, O2b) or typed as a link (O1a). Opens the link, or says why not: null is opened.
     * The caller clears the clipboard once this opened a link.
     */
    fun paste(text: String, expected: HubOrigin?): InputProblem? {
        if (text.length > MAX_LINK_LENGTH) return InputProblem.NotLink
        return when (val outcome = LinkInput.read(text, APP_SCHEME, expected)) {
            is LinkInput.Outcome.Link -> {
                open(outcome.link)
                null
            }
            is LinkInput.Outcome.OtherHub -> InputProblem.OtherHub(outcome.hub)
            LinkInput.Outcome.NotLink, is LinkInput.Outcome.Setup -> InputProblem.NotLink
        }
    }

    /** A code the scanner (O2) read. */
    fun scan(payload: String): ScanResult {
        if (payload.length > MAX_LINK_LENGTH) return ScanResult.NotHub
        return when (val outcome = LinkInput.read(payload, APP_SCHEME, expected = null)) {
            is LinkInput.Outcome.Link -> {
                open(outcome.link)
                ScanResult.Opened
            }
            is LinkInput.Outcome.Setup -> ScanResult.Setup(outcome.url)
            LinkInput.Outcome.NotLink, is LinkInput.Outcome.OtherHub -> ScanResult.NotHub
        }
    }

    /**
     * Text another app shared with this one (`ACTION_SEND`, the way Chrome's «Share» hands a page's address over). It is
     * read as a paste is: a `/join` link opens its flow, a setup link says it is web only, anything else leaves a note
     * on O1.
     */
    fun receiveShared(text: String) {
        // Android: what the person shared is not dropped. The demo ends and the text is read.
        leaveDemo()
        if (text.length > MAX_LINK_LENGTH) return noteOnWelcome(InputProblem.NotLink)
        when (val outcome = LinkInput.read(text, APP_SCHEME, expected = null)) {
            is LinkInput.Outcome.Link -> open(outcome.link)
            is LinkInput.Outcome.Setup -> present(OnboardingStep.WebOnly(outcome.url))
            LinkInput.Outcome.NotLink, is LinkInput.Outcome.OtherHub -> noteOnWelcome(InputProblem.NotLink)
        }
    }

    /** A link from any entry point: the app's scheme, a QR code, a paste or a share. */
    fun open(link: HubLink) {
        when (link) {
            is HubLink.Open -> {
                val saved = if (link.kind == null) savedHub(link.hub) else null
                when {
                    // «Open in the app» of a hub's page: O1a with that hub, which the person confirms.
                    link.kind == HubLink.Kind.CONNECT -> presentAddress(link.hub.string)
                    saved != null -> activate(saved)
                    else -> present(OnboardingStep.Paste(link.hub, link.kind))
                }
            }
            is HubLink.Join -> {
                val flow = LinkFlow(link, this)
                present(OnboardingStep.Link(flow))
                flow.start()
            }
        }
    }

    /** The saved hub at [origin], if any. */
    internal fun savedHub(origin: HubOrigin): SavedHub? = hubs.firstOrNull { it.origin == origin.string }

    /** A step that leaves the screen stops what its flow was doing. */
    internal fun stopFlow(step: OnboardingStep) {
        when (step) {
            is OnboardingStep.Link -> step.flow.cancel()
            is OnboardingStep.SignIn -> step.flow.cancel()
            else -> Unit
        }
    }

    /** Shows a step: on the root onboarding when the app has no hub, else over the tabs. */
    private fun present(step: OnboardingStep) {
        closeLive()
        if (active == null) {
            val root = rootOnboarding
            // A new link replaces the open link's step and the scanner; a paste screen stands alone.
            if (step is OnboardingStep.Paste) {
                root.path.forEach(::stopFlow)
                root.path.clear()
            }
            root.path.filter { it is OnboardingStep.Link }.forEach(::stopFlow)
            root.path.removeAll { it is OnboardingStep.Link || it == OnboardingStep.Scanner }
            root.path += step
            root.problem = null
        } else {
            overlay?.steps?.forEach(::stopFlow)
            overlay = Onboarding(this, step)
        }
    }

    /** Shows O1a prefilled with [text]. */
    private fun presentAddress(text: String) {
        closeLive()
        val target = if (active == null) rootOnboarding else Onboarding(this).also { overlay = it }
        target.path.forEach(::stopFlow)
        target.path.clear()
        target.problem = null
        target.enterAddress(text)
    }

    /** Puts a note under O1's buttons, back on O1. */
    private fun noteOnWelcome(problem: InputProblem) {
        closeLive()
        val target = if (active == null) rootOnboarding else Onboarding(this).also { overlay = it }
        target.path.forEach(::stopFlow)
        target.path.clear()
        target.problem = problem
    }

    // The saved hubs (S1, S3)

    /**
     * Switches to a hub saved here (`AppModel.activate` on iOS): its tabs from the leftmost one, or its sign-in. The
     * active one stays.
     */
    fun activate(saved: SavedHub) {
        closeOverlay()
        if (active?.saved?.origin == saved.origin) return
        replaceActive(saved)
        // The next launch opens it.
        scope.launch {
            storing { env.touchHub(saved) }
            reloadHubs()
        }
        start()
    }

    /** The saved hubs but the one at [origin], for «Another hub». */
    fun otherHubs(origin: String): List<SavedHub> = hubs.filter { it.origin != origin }

    /** «Another hub», where the tabs do not show (the sign-in, a hub that cannot be used): the person picks one. */
    fun chooseOtherHub(): Job = scope.launch {
        val others = otherHubs(active?.saved?.origin ?: return@launch)
        val names = others.map { "${it.name} · ${it.origin.substringAfter("://")}" }
        choose(R.string.ios_login_other_hub, names)?.let { activate(others[it]) }
    }

    /** «Add a hub» (S1): O1 over the tabs. */
    fun addHub() {
        if (isDemo) return explainDemo(R.string.demo_cant_add)
        overlay = Onboarding(this)
    }

    /**
     * Removes a hub from this device (S3, `AppModel.remove` on iOS): signs out there (errors ignored), deletes its
     * snapshots, forgets its session and its address. The sign-in key stays. Removing the active hub switches to the
     * next one, else to O1.
     *
     * Android: the hub leaves the screen at once, and the sign-out goes on behind it for at most [SIGN_OUT_WAIT] (iOS
     * shows the hub's sign-in until a hub that does not answer timed out). Its record goes last, so that a removal the
     * process did not live to finish leaves the hub in the list, to be removed again, and never a session without it.
     * When the hub did not end this device's session (no answer in time, or a refusal), an alert says that it stays
     * open there until it expires.
     */
    fun remove(saved: SavedHub): Job {
        // The demo's only hub is the demo: removing it ends the demo.
        if (isDemo) {
            exitDemo()
            return Job().apply { complete() }
        }
        removals[saved.origin]?.let { return it }
        // Undispatched work may end inside `launch`: the entry is there before it starts.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val ended = try {
                withTimeoutOrNull(SIGN_OUT_WAIT) { signOut(saved) } == true
            } finally {
                withContext(NonCancellable) { storing { env.removeHub(saved) } }
                removals -= saved.origin
                reloadHubs()
            }
            if (!ended) alert(R.string.android_hub_remove_failed_title, R.string.android_hub_remove_failed_text)
        }
        removals[saved.origin] = job
        reloadHubs()
        if (active?.saved?.origin == saved.origin) {
            closeOverlay()
            val next = hubs.firstOrNull()
            if (next != null) activate(next) else replaceActive(null)
        }
        job.start()
        return job
    }

    /**
     * The family of [people] was deleted on [hub] (F12): the hub is forgotten here ([forgetHub]), and the farewell (F13)
     * shows over everything (`AppModel.accountDeleted` of `fh:ios/FamilyHub/Model/AppModel.swift`, family-hub v1.17.1). The
     * answer may come after another hub was opened: this one is forgotten all the same, and the one in front stays there.
     */
    suspend fun accountDeleted(hub: ActiveHub, people: Collection<String>) =
        forgetHub(hub, leavers = people + personOf(hub), farewellIsPerson = false)

    /** The person deleted their own account on [hub]: as [accountDeleted], with the person's own farewell. */
    suspend fun personLeft(hub: ActiveHub) = forgetHub(hub, leavers = listOf(personOf(hub)), farewellIsPerson = true)

    private fun personOf(hub: ActiveHub): String = hub.saved.personId ?: hub.me?.person?.id.orEmpty()

    /**
     * [hub]'s snapshots, its session, the app's own keys for it and its saved record are forgotten now. The person has no
     * account there any more: nothing is asked of the hub.
     *
     * Only the keys of [leavers] go, the people whose accounts were deleted: another person who signed in on this device
     * (of another family, or of the family one person left) keeps theirs, and finds the hub on the welcome screen.
     *
     * Android: the key and the record go even if the process dies half-way, in the order a launch can recover from: the
     * snapshots and the session first (no file outlives the session), the record last (a record left over is a hub that
     * shows its sign-in, never a session without a record).
     */
    private suspend fun forgetHub(hub: ActiveHub, leavers: Collection<String>, farewellIsPerson: Boolean) {
        // The demo's family or person went on the fake hub: nothing is left of it but the welcome.
        if (isDemo) return exitDemo()
        // Another person signed in to the same hub while the answer was on its way: all but the leavers' keys, and
        // whom this phone trusts there (asked about again), is theirs.
        val replaced = env.savedHubs().any { it.origin == hub.saved.origin && it.personId != null && it.personId !in leavers }
        withContext(NonCancellable) {
            try {
                if (!replaced) HubOrigin.parse(hub.saved.origin)?.let { wipeSnapshots(it) }
            } finally {
                try {
                    if (!replaced) env.forgetSession(hub.saved)
                } finally {
                    try {
                        HubOrigin.parse(hub.saved.origin)?.let { origin ->
                            leavers.forEach { env.phone?.forget(origin, personId = it, tellHub = false) }
                        }
                        (hub.document ?: hub.lastDocument)?.let { document ->
                            withContext(env.keyContext) {
                                val keys = env.authenticator(RelyingParty.of(document))
                                leavers.forEach(keys::forgetKeysOf)
                            }
                        }
                    } catch (_: Exception) {
                        // The account is gone on the hub already: a key store that refuses must not keep the record
                        // and the farewell from the person (the key is useless without the hub's account).
                    }
                    if (!replaced) storing { env.removeHub(hub.saved) }
                }
            }
        }
        reloadHubs()
        if (replaced || active?.saved?.origin != hub.saved.origin) return
        closeOverlay()
        replaceActive(null)
        this.farewellIsPerson = farewellIsPerson
        showsFarewell = true
    }

    /** «Close» on the farewell: the next saved hub's tabs or sign-in, else the welcome (O1). */
    fun closeFarewell() {
        if (!showsFarewell) return
        showsFarewell = false
        val next = hubs.firstOrNull()
        if (next != null) {
            activate(next)
        } else {
            rootOnboarding = Onboarding(this)
        }
    }

    /**
     * Waits for the removal of the hub at [origin], if one runs: a sign-in there must not have its new session
     * forgotten with the old one.
     */
    internal suspend fun removalSettled(origin: HubOrigin) {
        removals[origin.string]?.join()
    }

    /** Whether this device has a session on a saved hub («Not signed in» in S1 otherwise). Asks nobody. */
    suspend fun hasSession(saved: SavedHub): Boolean = env.hasSession(saved)

    private fun reloadHubs() {
        hubs = env.savedHubs().filter { it.origin !in removals }
    }

    /** Puts [saved] in use, on the leftmost tab; null: no hub, O1. What ran for the hub before it stops. */
    private fun replaceActive(saved: SavedHub?) {
        hubSignIn?.cancel()
        hubSignIn = null
        watching?.cancel()
        watching = null
        // A retry of the former hub: the next hub's «Retry» must not wait for it.
        retrying?.cancel()
        retrying = null
        selected = AppTab.Services
        landsOnLeftmost = true
        // What the former hub's module links asked for is not asked of the next one.
        opensScreen = null
        opensService = null
        active?.retire()
        active = saved?.let { ActiveHub(it, this) }
    }

    private fun closeOverlay() {
        overlay?.steps?.forEach(::stopFlow)
        overlay = null
    }

    /** A change of the saved hubs' record. One the disk refused is not worth the app: the record stays as it was. */
    private suspend fun storing(change: suspend () -> Unit) {
        try {
            change()
        } catch (_: IOException) {
        }
    }

    // The snapshot store's work

    /** The last of the snapshot store's work, which the next one waits for. */
    private var snapshotWork: Job? = null

    /**
     * Runs [work] after the snapshot work already asked for, in the app's scope: the store's reads, writes and deletes
     * of every hub happen in the order they were asked, so a write never lands after a later delete.
     */
    internal fun <T> queueSnapshot(work: suspend () -> T): Deferred<T> {
        val previous = snapshotWork
        return scope.async {
            previous?.join()
            work()
        }.also { snapshotWork = it }
    }

    /**
     * [block] on the store, queued after the work already asked for, off the main thread. Null without a store, or
     * when the store failed.
     */
    internal suspend fun <T : Any> snapshots(block: (SnapshotStore) -> T): T? {
        if (env.snapshots == null) return null
        val previous = snapshotWork
        val queued = queueSnapshot { snapshotsNow(block) }
        return try {
            queued.await()
        } catch (e: CancellationException) {
            // The app's scope has ended while the caller goes on (a sign-out's cleanup under NonCancellable): the
            // queue runs nothing more, so the work runs here, once the work already running is done.
            if (scope.isActive || !currentCoroutineContext().isActive) throw e
            previous?.join()
            snapshotsNow(block)
        }
    }

    /** [block] on the store now, off the main thread: inside work [queueSnapshot] runs. Null when it failed. */
    internal suspend fun <T : Any> snapshotsNow(block: (SnapshotStore) -> T): T? {
        val store = env.snapshots ?: return null
        return withContext(env.snapshotContext) {
            try {
                block(store)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    /** Waits until the snapshot work asked for so far is done. */
    suspend fun snapshotSettled() {
        while (true) {
            val last = snapshotWork ?: return
            last.join()
            if (snapshotWork === last) return
        }
    }

    /**
     * Deletes every snapshot of the hub at [origin] on this device (signing out, another person), after the work on its
     * way. The active hub there drops what it holds, and any answer still on its way.
     */
    internal suspend fun wipeSnapshots(origin: HubOrigin) {
        val hub = active?.takeIf { it.saved.origin == origin.string }
        if (hub != null) hub.wipeSnapshot() else snapshots { it.deleteAll(origin) }
    }

    // The state kept across the death of the process

    /**
     * What the app keeps of its screens when the system ends its process in the background: the selected tab, and
     * the steps of O1 that hold nothing secret (O1a and its text, O7 and its hub). A link's step (O3–O6) is never kept:
     * its token stays in memory only.
     */
    fun savedUi(): SavedUi {
        if (active != null) return SavedUi(tab = selected.key)
        val steps = rootOnboarding.path.mapNotNull { step ->
            when (step) {
                is OnboardingStep.Address -> SavedStep.Address(
                    text = step.flow.text.takeIf(::holdsNoToken).orEmpty(),
                    linked = step.flow.asksToConfirmLink,
                )
                is OnboardingStep.SignIn -> SavedStep.SignIn(step.origin.string)
                else -> null
            }
        }
        return SavedUi(steps = steps)
    }

    private fun restore(ui: SavedUi) {
        if (active != null) {
            ui.tab?.let(AppTab::of)?.let {
                selected = it
                landsOnLeftmost = false
            }
            return
        }
        for (step in ui.steps) {
            when (step) {
                is SavedStep.Address -> rootOnboarding.enterAddress(step.text, linked = step.linked)
                is SavedStep.SignIn -> HubOrigin.parse(step.origin)?.let(rootOnboarding::signIn)
            }
        }
    }

    // Last, once every field of the model is set.
    init {
        // At each start the snapshots of no saved hub and person, and of another schema version, go: before the
        // active hub reads its own.
        if (env.snapshots != null) {
            val kept = hubs.mapNotNull { hub ->
                HubOrigin.parse(hub.origin)?.let { origin -> hub.personId?.let { origin to it } }
            }
            queueSnapshot { snapshotsNow { it.sweep(kept) } }
        }
        restored?.let(::restore)
    }

    companion object {
        /**
         * Whether O1a's [text] may be kept: never a link, whose token is in its fragment (`/join#t=…`, `/setup#…`),
         * even when typed or pasted there.
         */
        internal fun holdsNoToken(text: String): Boolean = '#' !in text &&
            HubAddress.read(text, APP_SCHEME) !is HubAddress.Outcome.Link && LinkInput.setupUrl(text) == null

        /** A text longer than this is not a link (a hub link is a few hundred bytes): not parsed at all. */
        const val MAX_LINK_LENGTH = 4096

        /** How long a removed hub may take to answer the sign-out before its session is forgotten here all the same. */
        val SIGN_OUT_WAIT: Duration = 10.seconds

        /** How often the superadmin's badges are read while the app is in front (`ShellView`). */
        const val BADGE_INTERVAL_MS = 60_000L

        /** How often the open confirmations are read while the app is in front (`ConfirmBanner`). */
        const val CONFIRMS_INTERVAL_MS = 20_000L
    }
}
