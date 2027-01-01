package familyhub.app.model

import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.app.ui.AppFormat
import familyhub.hubkit.auth.AppAuthenticator
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.PasskeyException
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryDocument
import familyhub.hubkit.discovery.DiscoveryVerdict
import familyhub.hubkit.icons.IconCache
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.PendingRecovery
import familyhub.hubkit.models.Role
import familyhub.hubkit.snapshot.HubSnapshot
import familyhub.hubkit.snapshot.SnapshotStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import java.time.Instant
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What the app can do with the active hub right now (`ActiveHub.State`). */
sealed interface HubState {
    /** Nothing is read yet: the background only. */
    data object Starting : HubState

    /** Discovery and the first read are running. */
    data object Connecting : HubState

    /** The hub cannot be used: no answer, refused, or the first read failed. */
    data class Problem(val problem: HubProblem) : HubState

    /** No session: the hub's sign-in screen (O7). [expired] when a session ended. */
    data class SignedOut(val expired: Boolean) : HubState

    /** Signed in: the tabs. */
    data object Ready : HubState
}

/**
 * A hub action that was dropped (`CancellationError` of `ActiveHub.call` on iOS): the person cancelled the prompt, an
 * alert already said why the step-up failed, signing in again did not happen, or the answer came for a session or a hub
 * that is gone. The caller says nothing and undoes what it showed (a switch flips back). A [CancellationException], so a
 * coroutine it ends ends quietly.
 */
class ActionDroppedException : CancellationException("the action was dropped")

/**
 * The hub in use: its state, the signed-in person, the module tabs and the badges, and the one way the screens call it
 * ([call]) (`fh:ios/FamilyHub/Model/ActiveHub.swift`, family-hub v1.11.0). Read and changed on the main thread; Compose
 * observes its fields.
 *
 * @param model the app: its environment, its dialogs, and the tab it fixes after the person or the module tabs were
 *   read.
 */
@Stable
class ActiveHub internal constructor(
    val saved: SavedHub,
    internal val model: AppModel,
) {
    /** The hub's address; null for a saved one this version cannot read. */
    internal val origin: HubOrigin? get() = HubOrigin.parse(saved.origin)

    var state: HubState by mutableStateOf(HubState.Starting)
        private set

    /** The hub keeps per-person pins of module tabs (discovery's `tab_pins`). */
    val hasTabPins: Boolean get() = document?.tabPins == true

    /** The signed-in person; null until read. */
    var person: Person? by mutableStateOf(null)
        private set

    /** The tab bar's module tabs; null until the account was read. */
    var moduleTabs: List<ModuleTab>? by mutableStateOf(null)
        private set

    /**
     * Every module that has a tab, pinned or not: what a service's page opens («Open») and a notification falls back to.
     * Null until the account was read.
     */
    var moduleScreens: List<ModuleScreen>? by mutableStateOf(null)
        private set

    var badges: Badges by mutableStateOf(Badges())
        private set

    /**
     * `GET /api/me` as last read: the person's role and their account (`ActiveHub.me`). Null until read, and in a session
     * that has none (scripted tests).
     */
    var me: Me? by mutableStateOf(null)
        private set

    /** The recovery link someone made for the person, while it still works at [now] (`ActiveHub.livePendingRecovery`). */
    fun livePendingRecovery(now: Instant): PendingRecovery? = me?.pendingRecovery?.takeIf { it.expiresAt.isAfter(now) }

    /** The open confirmations waiting for the person (the banner over the tabs). */
    val confirms: PendingConfirms = PendingConfirms(this) { model.env.now() }

    /** The person is the hub's superadmin. */
    val isSuperadmin: Boolean get() = person?.superadmin == true

    /** The person owns their family: the Family tab offers them the owner's rows. */
    val isOwner: Boolean get() = me?.person?.role == Role.Owner

    /**
     * Whether the hub can be reached (G2, G3): the banner's problem and the retries. Every call through [call] and
     * every [refresh] report to it.
     */
    val connection: HubConnection = HubConnection(model.scope).also { connection ->
        connection.probe = ::hubAnswers
        connection.onRecovery = {
            refreshEpoch += 1
            // The tab bar and its badges are the shell's own reads: no screen of theirs listens to the epoch. After a
            // launch from the snapshot this is the read again that did not get through.
            model.launch { refresh() }
        }
    }

    /**
     * Grows each time the screens should read their data again: the app came back to the foreground, or the hub answers
     * again after a problem. Screens react to it (`onHubRefresh` on iOS).
     */
    var refreshEpoch: Int by mutableIntStateOf(0)
        private set

    private var session: HubSession? by mutableStateOf(null)

    /** The hub's discovery document (its name and version in S1); the snapshot's until this run has read it. */
    val document: DiscoveryDocument? get() = session?.document ?: snapshot?.document

    /** The [document] of a session that ended here: where this device's keys for the hub are still found. */
    internal var lastDocument: DiscoveryDocument? = null
        private set

    /** Moves when this device's session here ends: an answer that lands after it is dropped. */
    private var epoch = 0

    /** The step-up that runs, shared by the calls that need one meanwhile. */
    private var stepUpRun: Deferred<StepUpOutcome>? = null

    /** The sign-in again that runs, shared the same way. */
    private var signInRun: Deferred<Boolean>? = null

    // The snapshot (stale-while-revalidate)

    /**
     * The last good answers of this hub and person on this device: the tabs draw them at launch and the hub is read
     * again quietly ([keep] stores what is read). Null while nobody is signed in here, without a store, and while the
     * file on disk cannot be read ([snapshotDeferred]).
     */
    internal var snapshot: HubSnapshot? = null
        private set

    /**
     * The tabs show the snapshot and the hub was not read again in this run: no call leaves before discovery's verdict
     * and this device's session ([verify]), which every call waits for.
     */
    private var needsRevalidation = false

    private var revalidating = false

    /** The one read of discovery and the session that the calls of a launch from the snapshot wait for. */
    private var verifying: Deferred<Verified>? = null

    /**
     * The person a [verify] has just read, for the [revalidate] that the recovery it brought runs at once (the retry
     * schedule's [hubAnswers], or a [call] that got through): one `GET /api/me` per verdict.
     */
    private var verifiedMe: Me? = null

    /**
     * [connect] reads, or has just read, what the shell reads when it appears: its first read would only repeat that
     * one. Gone once the shell appeared, or the app left the front before it did.
     */
    private var readForShell = false

    /** No longer the active hub (switched away from, replaced): nothing it reads is kept. */
    internal var retired = false
        private set

    /** The snapshot on disk could not be read (the device is locked): nothing is written over it until it can be. */
    private var snapshotDeferred = false

    /** A write of the snapshot is queued: later changes ride on it. */
    private var saveQueued = false

    /** What the tabs show now: the snapshot keeps it once it can. */
    private var shown: ShellInfo? = null

    /**
     * Discovery, then the first read of the person. Ends in [HubState.Ready], [HubState.SignedOut] or
     * [HubState.Problem].
     *
     * @param quiet a retry of the problem screen: it stays until there is an answer.
     */
    suspend fun connect(quiet: Boolean = false) {
        readForShell = true
        if (!quiet && state == HubState.Starting && startFromSnapshot()) {
            revalidate()
            return
        }
        if (!quiet) state = HubState.Connecting
        val connection = try {
            model.env.connector.connect(saved)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // No answer that could be read: as the hub not answering.
            state = HubState.Problem(HubProblem.Unreachable)
            return
        }
        // Another hub took its place meanwhile (this one may even be active again, as another instance): the answer is
        // dropped, and the snapshot on disk is not this instance's to delete.
        if (retired) return
        when (connection) {
            is Connection.SignedOut -> {
                // No session for this person: nothing of theirs stays on this device.
                wipeSnapshot()
                state = HubState.SignedOut(expired = false)
            }
            is Connection.Failed -> state = HubState.Problem(connection.problem)
            is Connection.SignedIn -> {
                session = connection.session
                try {
                    apply(connection.session.shell(connection.me))
                    state = HubState.Ready
                    beginSnapshot()
                    showRecoveryNoticeSoon()
                    refreshPhoneSoon()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HubCallException) {
                    state = HubState.Problem(e.problem)
                } catch (_: Exception) {
                    state = HubState.Problem(HubProblem.Failed)
                }
            }
        }
    }

    /**
     * This device's session here ended (it signed out before a link replaced its person): the sign-in (G5). The caller
     * deletes the snapshot on disk ([AppModel.signOut]).
     */
    fun signedOut() {
        lastDocument = document
        epoch++
        session = null
        snapshot = null
        needsRevalidation = false
        state = HubState.SignedOut(expired = false)
        forgetPages()
    }

    /** The shell came to the front: it reads the hub again, unless [connect] does that for it. */
    internal suspend fun shellStarted() {
        if (readForShell) {
            readForShell = false
            return
        }
        refresh()
    }

    /** The app left the front: what was read before is old by the time it is back. */
    internal fun leftFront() {
        readForShell = false
        verifiedMe = null
    }

    /**
     * Reads the person, the module tabs and the badges again ([AppModel.shellStarted] calls it). A failed read keeps
     * what the tabs show. After a launch from the snapshot that got no answer, the next try is the retry schedule's
     * ([hubAnswers]), not this one's: the recovery comes back here.
     */
    suspend fun refresh() {
        if (needsRevalidation) {
            if (connection.problem == null) revalidate()
            return
        }
        val session = session ?: return
        if (state != HubState.Ready) return
        try {
            apply(session.shell())
            connection.succeeded()
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubCallException) {
            // The banner (G2, G3) says it, and the tabs keep what they show.
            if (e.problem == HubProblem.Unreachable) connection.failed(e.error ?: HubError.unreachable())
        } catch (_: Exception) {
        }
    }

    /**
     * Reads the tab badges again (`ActiveHub.refreshBadges`): after a write that changes them. The person, the account and,
     * for the superadmin, the modules and the alerts are read as [refresh] does.
     */
    suspend fun refreshBadges() = refresh()

    /**
     * Reads the person again (`ActiveHub.refreshMe`): the pending recovery link, a changed role. A failed read keeps what
     * is shown.
     */
    suspend fun refreshMe() {
        val fresh = try {
            call { it.me() }
        } catch (_: ActionDroppedException) {
            return
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        if (fresh != me) me = fresh
        keep { it.withMe(fresh) }
    }

    // The notice of a restored access (O10)

    /** The notice is on screen: it is not shown twice. */
    private var noticeShown = false

    /**
     * Shows «Access restored» once when `GET /api/me` carries it, then acknowledges it (`ActiveHub.showRecoveryNotice`).
     * Returns when the person closed it.
     */
    internal suspend fun showRecoveryNotice() {
        val notice = me?.recoveryNotice ?: return
        if (noticeShown) return
        noticeShown = true
        try {
            val own = ownConnections()
            val locale = Locale.forLanguageTag(model.env.language())
            model.presentRecoveryNotice(
                title = text(R.string.recovery_notice_title),
                message = text(R.string.recovery_notice_text, notice.by.name, AppFormat.dateTime(notice.at, locale)),
                button = text(R.string.recovery_notice_ok),
                connections = own,
                disconnectAll = { disconnectAll(own.map { it.id }) },
            )
            try {
                call { it.acknowledgeRecoveryNotice() }
                me = me?.copy(recoveryNotice = null)
            } catch (e: CancellationException) {
                if (e !is ActionDroppedException) throw e
            } catch (_: Exception) {
                // Not acknowledged: the hub shows it again next time.
            }
        } finally {
            noticeShown = false
        }
    }

    /** Shows the notice without holding the caller up: the first read must not wait for the person. */
    private fun showRecoveryNoticeSoon() {
        if (me?.recoveryNotice != null) model.launch { showRecoveryNotice() }
    }

    /**
     * This phone goes to the hub again now that the session answered, as an iPhone does at every launch (`hubReady` of
     * `PushCenter.swift`): the hub may have dropped the device. Not through [call]: nobody asked for it, so it never
     * shows a prompt. The first hub that can push to this phone brings the system's question about notifications.
     *
     * @param always false: only when the phone's token, language or keys changed since the hub got them.
     */
    private fun refreshPhoneSoon(always: Boolean = true) {
        val phone = model.env.phone ?: return
        val api = session?.api ?: return
        val origin = HubOrigin.parse(saved.origin) ?: return
        val person = me?.person?.id ?: return
        val target = phoneTarget(api, origin, person)
        phone.refresh(target, always)
        if (target.fcm) model.launch { model.askAboutNotifications(phone) }
    }

    /**
     * The person may have picked another language for the app, in the system's settings or on the Family tab: the hub
     * writes its own alerts in the one this phone names.
     */
    internal fun languageMayHaveChanged() {
        relabelTabs()
        if (state == HubState.Ready && !needsRevalidation) refreshPhoneSoon(always = false)
    }

    /** Where [PhoneDevice] registers: this hub through [api], and what its discovery says it takes. */
    internal fun phoneTarget(api: HubApi, origin: HubOrigin, person: String): PhoneDevice.Target =
        PhoneDevice.Target(origin, person, api, confirm = document?.confirm == true, fcm = document?.fcm == true)

    // Models that outlive their screens (a rotation)

    private val kept = HashMap<String, Any>()

    /**
     * The model of a page that must survive a rotation (the activity is made again): [key]'s model, made by [make] the
     * first time. A one-time link is shown once and cannot be read again, so a page holding one keeps its model here
     * until the page is left ([forget]).
     */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> kept(key: String, make: () -> T): T = kept.getOrPut(key, make) as T

    /** The model [kept] under [key], if there is one. */
    fun keptOrNull(key: String): Any? = kept[key]

    /** The page of [key] was left for good: what its model was still waiting for is stopped. */
    fun forget(key: String) {
        (kept.remove(key) as? AutoCloseable)?.close()
    }

    /** No page of this session is coming back: the tabs start afresh after the next sign-in. */
    private fun forgetPages() {
        kept.keys.toList().forEach(::forget)
        // Its live screen too: the line was this session's.
        model.closeLive(this)
    }

    /** The app's language as a locale: the names in the words of a write ([quoted]) are quoted by it. */
    internal val locale: Locale get() = Locale.forLanguageTag(model.env.language())

    /** The app's words [id] with [args], in the app's language: the step-up prompts' titles of the writes a screen makes. */
    fun text(@StringRes id: Int, vararg args: Any): String = model.env.text(id, *args)

    /** The app's language, a BCP 47 tag. */
    fun language(): String = model.env.language()

    /** Where module icons are kept on this device; null keeps none (a store then holds them in memory). */
    internal val iconCache: IconCache? get() = model.env.icons

    /**
     * The app authenticator of this hub's sign-in keys (`PasskeysModel.makeCeremony` on iOS), made from the discovery this
     * run read: never from the snapshot's, since a ceremony signs for the hub as it is now. Null while no session has
     * read discovery. Throws [PasskeyException] ([PasskeyError.INVALID_RELYING_PARTY]) for a document that names no
     * valid relying party.
     */
    internal fun authenticator(): AppAuthenticator? {
        val document = session?.document ?: return null
        return model.env.authenticator(RelyingParty.of(document))
    }

    /** Where the [authenticator]'s key work runs (the Keystore blocks its caller). */
    internal val keyContext: CoroutineContext get() = model.env.keyContext

    /**
     * Signs out of this hub on this device (F1's «Sign out»): `POST /api/auth/logout`, the session and the snapshot
     * forgotten here, then the hub's sign-in (O7). Runs in the app's scope: the tabs, whose button this is, go away
     * meanwhile.
     */
    fun signOut(): Job = model.launch {
        // The demo has no session of its own to end: signing out leaves it.
        if (model.isDemo) model.exitDemo() else model.signOut(saved)
    }

    // The foreground

    /**
     * The app came back to the foreground (IA §1.3): a retry now when something was wrong, discovery again after a
     * long time [awayFor] (the hub may have been updated meanwhile), and every screen reads again
     * (`ActiveHub.sceneBecameActive`).
     */
    suspend fun sceneBecameActive(awayFor: Duration = Duration.ZERO) {
        connection.retryNow()
        refreshEpoch += 1
        // The device is unlocked again: a snapshot file that could not be read may be readable now.
        resumeSnapshot()
        if (state != HubState.Ready) return
        if (awayFor < REVALIDATE_AFTER) {
            languageMayHaveChanged()
            return
        }
        val origin = HubOrigin.parse(saved.origin) ?: return
        try {
            when (val verdict = model.env.access.check(origin)) {
                is DiscoveryVerdict.Ok -> {
                    adopt(verdict.document)
                    refreshPhoneSoon()
                }
                else -> state = HubState.Problem(HubProblem.Blocked)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubError) {
            connection.failed(e)
        } catch (_: Exception) {
        }
    }

    /** A fresh discovery document of this hub: kept, and a client made again when its CSRF header changed. */
    private suspend fun adopt(fresh: DiscoveryDocument) {
        val current = session ?: return
        val old = current.document ?: return
        if (fresh == old) return
        val api = if (old.gatekeeper.csrfHeader != fresh.gatekeeper.csrfHeader) {
            model.env.access.client(fresh, saved.personId) ?: run {
                state = HubState.Problem(HubProblem.Blocked)
                return
            }
        } else {
            current.api ?: return
        }
        // A sign-in again or another hub may have replaced the session while discovery was read.
        if (session === current) {
            session = current.with(api, fresh)
            keep { it.withDocument(fresh) }
        }
    }

    /**
     * Runs [block] in the app's scope, which a rotation or leaving a page does not cancel: a write whose answer holds a
     * one-time link must not be dropped with the screen that asked for it.
     */
    internal fun launch(block: suspend () -> Unit): Job = model.launch(block)

    /** The hub is the active one no longer (switched away from, removed, replaced): no more retries, nothing kept. */
    internal fun retire() {
        retired = true
        forgetPages()
        snapshot = null
        needsRevalidation = false
        connection.stop()
    }

    /**
     * The hub answers discovery (which needs no session): the probe of the retry schedule. After a launch from the
     * snapshot that got no answer it is that launch's own read ([verify]), so an attempt reads discovery once.
     */
    private suspend fun hubAnswers(): Boolean {
        if (needsRevalidation && session == null) {
            return try {
                verifiedMe = verify()
                true
            } catch (_: ActionDroppedException) {
                // The hub answered, and [verify] showed what it said.
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                (e as? HubError)?.isConnectivity != true
            }
        }
        val origin = HubOrigin.parse(saved.origin) ?: return false
        return try {
            model.env.access.check(origin)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    private fun apply(info: ShellInfo) {
        person = info.person
        info.me?.let { me = it }
        // Only the superadmin has the Admin tab, so only they get its badge; a read that failed leaves it as it was.
        val admin = when {
            !info.person.superadmin -> 0
            info.admin != null -> Badges.admin(info.admin.modules, info.admin.alerts)
            info.keepsAdminBadge -> badges.admin
            else -> info.badges.admin
        }
        badges = info.badges.copy(admin = admin)
        moduleTabs = info.moduleTabs
        moduleScreens = info.account?.let { moduleScreens(it.modules, model.env.language(), hasTabPins) }
            ?: info.moduleTabs.map { ModuleScreen(it.id, it.label, icon = it.icon) }
        shown = info
        model.hubChanged(this)
        keepShown()
    }

    /**
     * The Services tab read the account: the tab bar and the Services badge follow it (a module's tab pinned on another
     * device, a module switched on), as they do after [refreshBadges] reads the shell.
     */
    fun accountRead(account: Account) {
        val owner = me?.person?.role == Role.Owner
        val services = servicesBadge(account.modules, owner)
        if (services != badges.services) badges = badges.copy(services = services)
        shown = shown?.copy(account = account)
        setTabs(moduleScreens(account.modules, model.env.language(), hasTabPins))
    }

    /** The tabs' labels in the app's language of now, from the account as last read; the pins stay as they are. */
    private fun relabelTabs() {
        val modules = shown?.account?.modules?.associateBy { it.id } ?: return
        val language = model.env.language()
        setTabs(moduleScreens?.map { s -> modules[s.id]?.let { s.copy(label = it.displayName(language)) } ?: s } ?: return)
    }

    /**
     * Module [id]'s name as its tab shows it, else by the account as last read, else [fallback]: for a list that names
     * modules from another route (`ActiveHub.moduleName`).
     */
    fun moduleName(id: String, fallback: String): String =
        moduleScreens?.firstOrNull { it.id == id }?.label
            ?: shown?.account?.modules?.firstOrNull { it.id == id }?.displayName(language())
            ?: fallback

    /** The hub's own name of module [id], as the account lists it: never a title of its tab or of a form. */
    internal fun listedName(id: String): String? = shown?.account?.modules?.firstOrNull { it.id == id }?.name

    private fun setTabs(screens: List<ModuleScreen>) {
        if (screens != moduleScreens) moduleScreens = screens
        val tabs = tabBar(screens)
        if (tabs != moduleTabs) {
            moduleTabs = tabs
            model.hubChanged(this)
        }
    }

    /**
     * A pin the person just set (or took back on a failure): the tab bar follows at once, before the account is read
     * again.
     */
    fun setLocalPin(moduleId: String, pinned: Boolean) {
        val screens = moduleScreens ?: return
        if (screens.none { it.id == moduleId }) return
        setTabs(screens.map { if (it.id == moduleId) it.copy(pinned = pinned) else it })
    }
    // Calling the hub (for every screen)

    /**
     * Runs [body] against the hub, with the rules of `gk:docs/NATIVE.md` v0.9.0, "What a native client must handle":
     *
     * - `403 step_up_required`: the step-up (the owner's prompt, titled with [stepUp]), then [body] once more. Calls that
     *   need one while it runs wait for the same one: one prompt for all of them;
     * - `401 no_session`: sign in again with one prompt, shared the same way, then [body] once more; when that is
     *   cancelled or fails, the hub's sign-in (O7) replaces the tabs and says the session expired;
     * - every other [HubError] goes to the caller, which shows it. A second `step_up_required` or `no_session` too.
     *
     * Throws [ActionDroppedException] when the action was dropped: the person cancelled the prompt, the step-up failed
     * and an alert already said so, signing in again did not happen or chose another person, or the answer came after
     * the session here ended or another hub became the active one.
     *
     * @param stepUp the words of a write that may need a step-up, one of the `stepup_action_*` strings ("connect a
     *   device"), shown in the prompt; null for reads.
     * @param signInAgain false: a `no_session` answer is the caller's, not a reason to sign in again (a call that carries
     *   a one-time credential of the old session, which a new session must not send again).
     * @param body the call, on the hub's client.
     */
    suspend fun <T> call(stepUp: String? = null, signInAgain: Boolean = true, body: suspend (HubApi) -> T): T {
        // An answer belongs to this hub and this session: one that lands after the session ended, or after another hub
        // became the active one, is dropped.
        val epoch = epoch
        // Launched from the snapshot: no session traffic before discovery's verdict (the tabs draw meanwhile).
        var verified = if (session == null && needsRevalidation) verify() else null
        val api = session?.api ?: throw ActionDroppedException()
        var steppedUp = false
        var signedInAgain = false
        while (true) {
            // Nothing is sent, and no answer is taken, for a session or a hub that is gone.
            if (!isCurrent(epoch)) throw ActionDroppedException()
            try {
                val value = body(api)
                // The hub answers again: the recovery's read of the shell, which runs now, takes this verdict's person.
                if (verified != null && connection.problem != null) verifiedMe = verified
                verified = null
                connection.succeeded()
                if (!isCurrent(epoch)) throw ActionDroppedException()
                return value
            } catch (e: HubError) {
                // A late refusal of a hub that is gone (signing out of it ends its calls so) asks the person nothing.
                if (!isCurrent(epoch)) throw ActionDroppedException()
                when {
                    e.isConnectivity -> {
                        // Before the tabs show, the full screen and its own retries say it ([connect]).
                        if (state == HubState.Ready) connection.failed(e)
                        throw e
                    }
                    e.code == HubErrorCode.StepUpRequired && !steppedUp -> {
                        steppedUp = true
                        sharedStepUp(stepUp)
                    }
                    e.code == HubErrorCode.NoSession && signInAgain && !signedInAgain -> {
                        signedInAgain = true
                        if (!signInAgain()) throw ActionDroppedException()
                    }
                    else -> throw e
                }
            }
        }
    }

    /** Returns once the hub is in use; throws when it shows its sign-in or a problem instead (`ActiveHub.untilReady`). */
    internal suspend fun untilReady() {
        repeat(READY_POLLS) {
            if (retired) throw ActionDroppedException()
            when (state) {
                HubState.Ready -> return
                HubState.Starting, HubState.Connecting -> delay(READY_POLL_MS)
                is HubState.Problem -> throw HubError.unreachable()
                is HubState.SignedOut -> throw ActionDroppedException()
            }
        }
        throw HubError.unreachable(message = "the hub did not get ready")
    }

    /**
     * Discovery as this run has read it: after a launch from the snapshot, once its verdict is in (`verifiedDocument`).
     * Throws as [call] does.
     */
    internal suspend fun verifiedDocument(): DiscoveryDocument? {
        if (session == null && needsRevalidation) verify()
        return session?.document
    }

    /** This hub is still the active one, and its session here has not ended since [epoch]. */
    private fun isCurrent(epoch: Int): Boolean = epoch == this.epoch && model.active === this

    // Step-up and signing in again

    /** How a step-up ended, for every call that waited for it. */
    private sealed interface StepUpOutcome {
        data object Done : StepUpOutcome

        /** Cancelled, or failed and an alert said so: the action is dropped. */
        data object Dropped : StepUpOutcome

        /** The hub answered `stepup/begin` or `stepup/finish` with an error, or the key store failed: the caller's. */
        class Failed(val error: Exception) : StepUpOutcome
    }

    /** The step-up, shared by concurrent calls: the first one's [action] titles the prompt. */
    private suspend fun sharedStepUp(action: String?) {
        val run = stepUpRun ?: model.async { runStepUp(action) }.also { run ->
            stepUpRun = run
            run.invokeOnCompletion { if (stepUpRun === run) stepUpRun = null }
        }
        when (val outcome = run.await()) {
            StepUpOutcome.Done -> Unit
            StepUpOutcome.Dropped -> throw ActionDroppedException()
            is StepUpOutcome.Failed -> throw outcome.error
        }
    }

    private suspend fun runStepUp(action: String?): StepUpOutcome {
        val api = session?.api
        val document = session?.document
        if (api == null || document == null) return StepUpOutcome.Dropped
        val env = model.env
        val reason = action?.let { env.text(R.string.stepup_text, it) } ?: env.text(R.string.stepup_title)
        return try {
            val authenticator = env.authenticator(RelyingParty.of(document))
            SignInCoordinator.stepUp(api, authenticator, reason, env.keyContext, model::chooseAccount)
            StepUpOutcome.Done
        } catch (e: CancellationException) {
            throw e
        } catch (e: PasskeyException) {
            when (e.error) {
                PasskeyError.CANCELLED -> Unit
                PasskeyError.NO_KEY_FOR_THIS_SERVER, PasskeyError.ORIGIN_MISMATCH ->
                    model.alert(R.string.error_title, R.string.ios_login_no_key)
                // Android only: the Keystore dropped the key with the screen lock.
                PasskeyError.KEY_LOST -> model.alert(R.string.error_title, R.string.android_key_lost)
                // Android only: no screen lock, so the system's prompt cannot run.
                PasskeyError.NO_SCREEN_LOCK -> model.alert(R.string.error_title, R.string.android_no_screen_lock)
                else -> model.alert(R.string.error_title, R.string.stepup_failed)
            }
            StepUpOutcome.Dropped
        } catch (e: Exception) {
            StepUpOutcome.Failed(e)
        }
    }

    /**
     * Signs in again with one prompt (G5), shared by concurrent calls. False when it did not happen: the state is then
     * [HubState.SignedOut] with `expired`, or another person's key was chosen and the hub became theirs.
     */
    private suspend fun signInAgain(): Boolean {
        val run = signInRun ?: model.async { runSignInAgain() }.also { run ->
            signInRun = run
            run.invokeOnCompletion { if (signInRun === run) signInRun = null }
        }
        return run.await()
    }

    private suspend fun runSignInAgain(): Boolean {
        val session = session ?: return false
        val api = session.api
        val document = session.document
        val origin = HubOrigin.parse(saved.origin)
        if (api == null || document == null || origin == null) return false
        val env = model.env
        val started = epoch
        return try {
            val authenticator = env.authenticator(RelyingParty.of(document))
            val reason = env.text(R.string.ios_reason_signin, origin.string)
            val signedIn = SignInCoordinator.signIn(api, authenticator, reason, env.keyContext, model::chooseAccount)
            if (!isCurrent(started)) {
                // The hub was signed out or replaced while the prompt was open: the new session is not kept.
                env.forgetSession(saved.copy(personId = signedIn.person.id))
                return false
            }
            model.remember(origin, signedIn)
            if (signedIn.person.id != saved.personId) {
                // Another person's key was chosen: the hub on this device is theirs now, nothing of the other person's
                // stays, and the action is not repeated as them. This hub's client sends their session now: retired.
                epoch++
                this.session = null
                model.adopt(origin, signedIn)
                return false
            }
            apply(session.shell())
            state = HubState.Ready
            showRecoveryNoticeSoon()
            refreshPhoneSoon()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A hub that was replaced while the prompt was open has no session of its own to end.
            if (!retired) endSession(expired = true)
            false
        }
    }

    /** The session here ended: forgotten on this device, and the hub's sign-in (O7) replaces the tabs. */
    private suspend fun endSession(expired: Boolean) {
        lastDocument = document
        // The snapshot first: should the app stop between the two, no file outlives the session.
        wipeSnapshot()
        epoch++
        session = null
        person = null
        moduleTabs = null
        moduleScreens = null
        badges = Badges()
        model.env.forgetSession(saved)
        state = HubState.SignedOut(expired = expired)
        forgetPages()
    }

    // The snapshot (stale-while-revalidate, `ios/README.md`, "Snapshots")

    /**
     * The launch with a snapshot and a session on this device: the tabs at once, drawn from the snapshot, with no
     * connecting screen and nothing sent yet. False (the usual connect) without a store, without a snapshot of this
     * person (or one that cannot be read now), or without a session; a snapshot of a hub with no session here, or past
     * the person's access term or the session's end by this device's clock, is deleted.
     */
    private suspend fun startFromSnapshot(): Boolean {
        if (model.env.snapshots == null) return false
        val personId = saved.personId ?: return false
        val origin = HubOrigin.parse(saved.origin) ?: return false
        val read = model.snapshots { it.read(origin, personId) }
        val stored = (read as? SnapshotStore.Read.Found)?.snapshot ?: return false
        val document = stored.document ?: return false
        val me = stored.me?.takeIf { it.person.id == personId } ?: return false
        val account = stored.account ?: return false
        val local = model.env.localSession(saved)
        if (local == null || stored.hasExpired(model.env.now(), local.expiresAt)) {
            model.snapshots { it.deleteAll(origin) }
            return false
        }
        if (state != HubState.Starting || retired) return false
        snapshot = stored
        needsRevalidation = true
        val admin = stored.admin.let { lists ->
            val modules = lists.modules
            val alerts = lists.alerts
            if (me.person.superadmin && modules != null && alerts != null) AdminLists(modules, alerts) else null
        }
        apply(shellInfo(me, account, document.tabPins, model.env.language(), admin))
        state = HubState.Ready
        return true
    }

    /**
     * After a launch from the snapshot: discovery and the session again (security never trusts the snapshot: a verdict
     * that blocks the hub blocks it, a session that is gone goes to sign-in), then the person and the account. No answer
     * keeps the snapshot on screen with the banner, and the hub's next answer tries again; `access_ended` and
     * `forbidden` show the problem screen and delete the snapshot.
     */
    private suspend fun revalidate() {
        if (!needsRevalidation || revalidating || state != HubState.Ready) return
        revalidating = true
        try {
            // The person of this verdict: read by this [verify], or by the probe whose recovery this is.
            val me = verify() ?: verifiedMe
            verifiedMe = null
            val session = session ?: return
            val started = epoch
            val info = session.shell(me)
            if (!isCurrent(started)) return
            connection.succeeded()
            needsRevalidation = false
            apply(info)
            showRecoveryNoticeSoon()
            refreshPhoneSoon()
        } catch (_: ActionDroppedException) {
            // The hub is blocked, or the session is gone: [verify] showed it.
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubCallException) {
            refused(e.error)
            if (e.problem == HubProblem.Unreachable) connection.failed(e.error ?: HubError.unreachable())
        } catch (_: Exception) {
            // No answer: [verify] raised the banner. Another error: the snapshot stays.
        } finally {
            revalidating = false
        }
    }

    /** The hub refuses this person now (`access_ended`, `forbidden`): its problem screen, and nothing kept. */
    private suspend fun refused(error: HubError?): Boolean {
        if (error?.code != HubErrorCode.AccessEnded && error?.code != HubErrorCode.Forbidden) return false
        wipeSnapshot()
        needsRevalidation = false
        state = HubState.Problem(HubProblem.Failed)
        return true
    }

    /** How the read of discovery and the session after a launch from the snapshot ended, for every call that waited. */
    private sealed interface Verified {
        /** [me] is the person read with the verdict. */
        class Done(val me: Me?) : Verified

        /** The hub is blocked, refuses the person, or the session is gone: the action is dropped. */
        data object Dropped : Verified

        /** No answer, or another error: the caller's. */
        class Failed(val error: Exception) : Verified
    }

    /**
     * Discovery and this device's session once more while the tabs show the snapshot, shared by every caller (the
     * launch's read again, every [call]). Throws the connectivity error (the banner says it), or [ActionDroppedException]
     * when the hub is blocked now or the session is gone. Returns the person read with the verdict to the callers that
     * waited for it; null when the session was verified already.
     */
    private suspend fun verify(): Me? {
        if (session != null) return null
        val run = verifying ?: model.async { runVerify() }.also { run ->
            verifying = run
            run.invokeOnCompletion { if (verifying === run) verifying = null }
        }
        when (val outcome = run.await()) {
            is Verified.Done -> return outcome.me
            Verified.Dropped -> throw ActionDroppedException()
            is Verified.Failed -> throw outcome.error
        }
    }

    private suspend fun runVerify(): Verified {
        val started = epoch
        val reached = try {
            model.env.connector.connect(saved)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Connection.Failed(HubProblem.Unreachable)
        }
        if (!isCurrent(started)) return Verified.Dropped
        return when (reached) {
            is Connection.SignedIn -> {
                session = reached.session
                keep { it.withDocument(reached.session.document ?: it.document) }
                Verified.Done(reached.me)
            }
            Connection.SignedOut -> {
                endSession(expired = true)
                Verified.Dropped
            }
            is Connection.Failed -> when (reached.problem) {
                HubProblem.Blocked -> {
                    needsRevalidation = false
                    state = HubState.Problem(HubProblem.Blocked)
                    Verified.Dropped
                }
                HubProblem.Unreachable -> {
                    val error = reached.error ?: HubError.unreachable()
                    if (state == HubState.Ready) connection.failed(error)
                    Verified.Failed(error)
                }
                HubProblem.Failed ->
                    if (refused(reached.error)) {
                        Verified.Dropped
                    } else {
                        Verified.Failed(reached.error ?: HubCallException(HubProblem.Failed))
                    }
            }
        }
    }

    /**
     * The tabs show for this person: a snapshot of them starts (or goes on). When a snapshot of this person is on disk
     * but can't be read now (the device is locked), nothing is written over it: the snapshot waits until the app is
     * back in front ([resumeSnapshot]).
     */
    private suspend fun beginSnapshot() {
        if (model.env.snapshots == null || retired) return
        val personId = saved.personId ?: return
        val origin = HubOrigin.parse(saved.origin) ?: return
        if (snapshot?.personId == personId) return keepShown()
        snapshot = null
        when (val read = model.snapshots { it.read(origin, personId) }) {
            is SnapshotStore.Read.Found -> snapshot = read.snapshot
            SnapshotStore.Read.Unavailable -> {
                snapshotDeferred = true
                return
            }
            SnapshotStore.Read.None, null -> snapshot = HubSnapshot(origin, personId)
        }
        keepShown()
    }

    /** The app is in front again: a snapshot that could not be read is read and goes on (a fresh one when it is gone). */
    internal suspend fun resumeSnapshot() {
        if (!snapshotDeferred || state != HubState.Ready || retired) return
        val personId = saved.personId ?: return
        val origin = HubOrigin.parse(saved.origin) ?: return
        when (val read = model.snapshots { it.read(origin, personId) }) {
            is SnapshotStore.Read.Found -> snapshot = read.snapshot
            SnapshotStore.Read.Unavailable -> return
            SnapshotStore.Read.None, null -> snapshot = HubSnapshot(origin, personId)
        }
        snapshotDeferred = false
        keepShown()
    }

    /** Keeps what the tabs show, with the document of this run's discovery. */
    private fun keepShown() {
        val info = shown
        keep { s ->
            var next = s.withDocument(session?.document ?: s.document)
            info?.me?.let { next = next.withMe(it) }
            info?.account?.let { next = next.withAccount(it) }
            // The superadmin's lists, when this read got them; Admin's own reads keep them up to date after.
            info?.admin?.let { lists -> next = next.withAdmin { it.copy(modules = lists.modules, alerts = lists.alerts) } }
            next
        }
    }

    /**
     * Keeps a fresh answer in the snapshot, written soon. Nothing while the tabs don't show (an answer that arrives
     * after signing out is dropped), nor once the instance is retired.
     */
    internal fun keep(change: (HubSnapshot) -> HubSnapshot) {
        if (state != HubState.Ready || retired || model.active !== this) return
        val current = snapshot ?: return
        val next = change(current)
        if (next == current) return
        snapshot = next
        if (saveQueued || model.env.snapshots == null) return
        saveQueued = true
        model.queueSnapshot {
            saveQueued = false
            val latest = snapshot
            if (!retired && model.active === this && latest != null) model.snapshotsNow { it.write(latest) }
        }
    }

    /**
     * Deletes every snapshot of this hub on this device (the session gone, another person, signing out), after any
     * write already on its way; an answer whose call began before is dropped.
     */
    internal suspend fun wipeSnapshot() {
        snapshot = null
        snapshotDeferred = false
        needsRevalidation = false
        epoch++
        val origin = HubOrigin.parse(saved.origin) ?: return
        model.snapshots { it.deleteAll(origin) }
    }

    companion object {
        /** How long away the app is before discovery is read again (`ActiveHub.revalidateAfter`). */
        val REVALIDATE_AFTER: Duration = 300.seconds

        /** [untilReady] looks this often, for half a minute. */
        private const val READY_POLL_MS = 100L
        private const val READY_POLLS = 300
    }
}
