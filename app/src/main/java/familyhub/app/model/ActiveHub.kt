package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.PasskeyException
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryDocument
import familyhub.hubkit.discovery.DiscoveryVerdict
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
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
    private val model: AppModel,
) {
    var state: HubState by mutableStateOf(HubState.Starting)
        private set

    /** The signed-in person; null until read. */
    var person: Person? by mutableStateOf(null)
        private set

    /** The tab bar's module tabs; null until the account was read. */
    var moduleTabs: List<ModuleTab>? by mutableStateOf(null)
        private set

    var badges: Badges by mutableStateOf(Badges())
        private set

    /** The person is the hub's superadmin. */
    val isSuperadmin: Boolean get() = person?.superadmin == true

    /**
     * Whether the hub can be reached (G2, G3): the banner's problem and the retries. Every call through [call] and
     * every [refresh] report to it.
     */
    val connection: HubConnection = HubConnection(model.scope).also { connection ->
        connection.probe = ::hubAnswers
        connection.onRecovery = {
            refreshEpoch += 1
            // The tab bar and its badges are the shell's own reads: no screen of theirs listens to the epoch.
            model.launch { refresh() }
        }
    }

    /**
     * Grows each time the screens should read their data again: the app came back to the foreground, or the hub answers
     * again after a problem. Screens react to it (`onHubRefresh` on iOS).
     */
    var refreshEpoch: Int by mutableIntStateOf(0)
        private set

    private var session: HubSession? = null

    /** Moves when this device's session here ends: an answer that lands after it is dropped. */
    private var epoch = 0

    /** The step-up that runs, shared by the calls that need one meanwhile. */
    private var stepUpRun: Deferred<StepUpOutcome>? = null

    /** The sign-in again that runs, shared the same way. */
    private var signInRun: Deferred<Boolean>? = null

    /**
     * Discovery, then the first read of the person. Ends in [HubState.Ready], [HubState.SignedOut] or
     * [HubState.Problem].
     *
     * @param quiet a retry of the problem screen: it stays until there is an answer.
     */
    suspend fun connect(quiet: Boolean = false) {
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
        when (connection) {
            is Connection.SignedOut -> state = HubState.SignedOut(expired = false)
            is Connection.Failed -> state = HubState.Problem(connection.problem)
            is Connection.SignedIn -> {
                session = connection.session
                try {
                    apply(connection.session.shell())
                    state = HubState.Ready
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

    /** This device's session here ended (it signed out before a link replaced its person): the sign-in (G5). */
    fun signedOut() {
        epoch++
        session = null
        state = HubState.SignedOut(expired = false)
    }

    /**
     * Reads the person, the module tabs and the badges again ([AppModel.shellStarted] calls it). A failed read keeps
     * what the tabs show.
     */
    suspend fun refresh() {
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

    // The foreground

    /**
     * The app came back to the foreground (IA §1.3): a retry now when something was wrong, discovery again after a
     * long time [awayFor] (the hub may have been updated meanwhile), and every screen reads again
     * (`ActiveHub.sceneBecameActive`).
     */
    suspend fun sceneBecameActive(awayFor: Duration = Duration.ZERO) {
        connection.retryNow()
        refreshEpoch += 1
        if (awayFor < REVALIDATE_AFTER || state != HubState.Ready) return
        val origin = HubOrigin.parse(saved.origin) ?: return
        try {
            when (val verdict = model.env.access.check(origin)) {
                is DiscoveryVerdict.Ok -> adopt(verdict.document)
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
        if (session === current) session = current.with(api, fresh)
    }

    /** The hub is the active one no longer (switched away from, removed, replaced): no more retries. */
    internal fun retire() {
        connection.stop()
    }

    /** The hub answers discovery (which needs no session): the probe of the retry schedule. */
    private suspend fun hubAnswers(): Boolean {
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
        // Only the superadmin has the Admin tab, so only they get its badge.
        badges = if (info.person.superadmin) info.badges else info.badges.copy(admin = 0)
        moduleTabs = info.moduleTabs
        model.hubChanged(this)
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
     * @param body the call, on the hub's client.
     */
    suspend fun <T> call(stepUp: String? = null, body: suspend (HubApi) -> T): T {
        // An answer belongs to this hub and this session: one that lands after the session ended, or after another hub
        // became the active one, is dropped.
        val epoch = epoch
        val api = session?.api ?: throw ActionDroppedException()
        var steppedUp = false
        var signedInAgain = false
        while (true) {
            // Nothing is sent, and no answer is taken, for a session or a hub that is gone.
            if (!isCurrent(epoch)) throw ActionDroppedException()
            try {
                val value = body(api)
                connection.succeeded()
                if (!isCurrent(epoch)) throw ActionDroppedException()
                return value
            } catch (e: HubError) {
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
                    e.code == HubErrorCode.NoSession && !signedInAgain -> {
                        signedInAgain = true
                        if (!signInAgain()) throw ActionDroppedException()
                    }
                    else -> throw e
                }
            }
        }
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
                PasskeyError.USER_VERIFICATION_UNAVAILABLE -> model.alert(R.string.error_title, R.string.android_no_screen_lock)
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
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            endSession(expired = true)
            false
        }
    }

    /** The session here ended: forgotten on this device, and the hub's sign-in (O7) replaces the tabs. */
    private suspend fun endSession(expired: Boolean) {
        epoch++
        session = null
        person = null
        moduleTabs = null
        badges = Badges()
        model.env.forgetSession(saved)
        state = HubState.SignedOut(expired = expired)
    }

    companion object {
        /** How long away the app is before discovery is read again (`ActiveHub.revalidateAfter`). */
        val REVALIDATE_AFTER: Duration = 300.seconds
    }
}
