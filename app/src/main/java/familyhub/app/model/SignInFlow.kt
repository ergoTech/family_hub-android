package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

/**
 * O7: sign in to a hub, from O1a (the typed address), O1 «Your hubs», or as the signed-out state
 * of the active hub (G5). Ported from `SignInFlow` of `fh:ios/FamilyHub/Model/Onboarding.swift` (family-hub v1.11.0,
 * app connect from `8b0179f`); main thread only.
 *
 * A hub whose key this device holds signs in with the owner's prompt («Sign in»). A hub with app connect that this app
 * can use, and no key here, signs in through its own page in a Custom Tab («Sign in through the hub's website»,
 * [usesSite]). On any other hub «Sign in» stays, and a device with no key is told how to connect it ([Footnote.NoKey]).
 */
@Stable
class SignInFlow internal constructor(
    val origin: HubOrigin,
    /** The active hub when this is its signed-out state. */
    val hub: ActiveHub?,
    private val model: AppModel,
) {
    sealed interface Phase {
        data object Checking : Phase

        data class Problem(val problem: LinkProblem) : Phase

        data object Ready : Phase
    }

    /** The footnote's state (O7's table). */
    sealed interface Footnote {
        data object Normal : Footnote

        data object Cancelled : Footnote

        data object Failed : Footnote

        data object Ended : Footnote

        data object NoKey : Footnote

        /** Android only: this device's key for the hub was lost with the screen lock (`PasskeyError.KEY_LOST`). */
        data object KeyLost : Footnote

        /** Android only: the device has no screen lock (`PasskeyError.NO_SCREEN_LOCK`). */
        data object NoScreenLock : Footnote

        /** Android only: the system's prompt could not run (`PasskeyError.USER_VERIFICATION_UNAVAILABLE`). */
        data object NotAsked : Footnote

        /**
         * The person came back from the hub's website without connecting: closed the tab, or cancelled there. Android
         * says how else to connect this device: Chrome gets no page from a hub before v1.23.0 (docs/PLAN.md, B5).
         */
        data object SiteLeft : Footnote

        /** App connect did not finish ([LinkProblem.StartAgain]). */
        data object StartAgain : Footnote

        /** The hub wants proof that the app is genuine ([LinkProblem.CannotAttest]). */
        data object CannotAttest : Footnote

        /** The phone has no such proof now ([LinkProblem.AttestFailed]): the button says «Retry». */
        data object AttestFailed : Footnote

        data object RateLimited : Footnote

        data class Error(val code: HubErrorCode) : Footnote

        /** Shown in the danger colour. */
        val isError: Boolean get() = this != Normal && this != Cancelled && this != SiteLeft
    }

    var phase: Phase by mutableStateOf(Phase.Checking)
        private set

    var document: DiscoveryDocument? by mutableStateOf(null)
        private set

    var footnote: Footnote by mutableStateOf(Footnote.Normal)
        private set

    var busy: Boolean by mutableStateOf(false)
        private set

    /** The wait after a `429`: «Sign in» stays off. */
    val rateLimit = RateLimit(model)

    /**
     * This device holds a key for the hub that can still sign: a lost one ([AppEnvironment.lostKeyHubs]) signs nobody in.
     * Read with discovery.
     */
    private var hasKey: Boolean by mutableStateOf(true)

    /** «Sign in through the hub's website» instead of «Sign in»: the hub offers app connect and there is no key here. */
    val usesSite: Boolean get() = document?.gatekeeper?.appConnectAvailable == true && !hasKey

    /** The last app connect run: it keeps an approval the network or the attestation cut off. */
    private var connect: AppConnectFlow? = null
    private var api: HubApi? = null
    private var job: Job? = null

    /** O7's title: the hub's name from discovery. */
    val title: String? get() = document?.name

    /**
     * Discovery; once ready, nothing. The active hub's screen calls it again when it is made again (a rotation): what runs
     * goes on, and an approval that waits for the network stays for [retry].
     */
    fun start() {
        if (phase == Phase.Ready || job?.isActive == true || connect?.canResume == true) return
        launchJob { check(quiet = false) }
    }

    /** «Retry» on the problem screen; the screen stays until there is an answer. */
    fun retry() {
        if (job?.isActive == true) return
        val connect = connect?.takeIf { it.canResume }
        launchJob { if (connect != null) finish(connect.resume()) else check(quiet = true) }
    }

    /** The flow left the screen: what it was doing stops. */
    fun cancel() {
        job?.cancel()
    }

    private fun launchJob(block: suspend () -> Unit) {
        job?.cancel()
        job = model.launch(block)
    }

    private suspend fun check(quiet: Boolean) {
        if (!quiet) phase = Phase.Checking
        try {
            val verdict = model.env.access.check(origin)
            val document = (verdict as? DiscoveryVerdict.Ok)?.document ?: run {
                phase = Phase.Problem(LinkProblem.of(verdict, origin))
                return
            }
            val api = model.env.access.client(document, personId = model.savedHub(origin)?.personId) ?: run {
                phase = Phase.Problem(LinkProblem.NotHub(origin))
                return
            }
            hasKey = withContext(model.env.keyContext) { origin in model.env.knownHubs() && origin !in model.env.lostKeyHubs() }
            this.document = document
            this.api = api
            phase = Phase.Ready
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubError) {
            phase = Phase.Problem(LinkProblem.Offline(e))
        } catch (_: Exception) {
            phase = Phase.Problem(LinkProblem.Offline(HubError.unreachable()))
        }
    }

    /**
     * «Sign in»: `login/begin`, the ceremony, `login/finish`; then the hub is saved and becomes the active one.
     *
     * @param reason the prompt's localized title.
     */
    fun signIn(reason: String) {
        val api = api ?: return
        val document = document ?: return
        if (busy || rateLimit.isBlocked) return
        busy = true
        launchJob {
            try {
                signIn(api, document, reason)
            } finally {
                busy = false
            }
        }
    }

    private suspend fun signIn(api: HubApi, document: DiscoveryDocument, reason: String) {
        try {
            model.removalSettled(origin)
            val authenticator = model.env.authenticator(RelyingParty.of(document))
            val signedIn = SignInCoordinator.signIn(api, authenticator, reason, model.env.keyContext, model::chooseAccount)
            footnote = Footnote.Normal
            model.remember(origin, signedIn)
            model.adopt(origin, signedIn)
        } catch (e: CancellationException) {
            throw e
        } catch (e: PasskeyException) {
            // The key went since it was looked for: the hub's website, where it offers one, is the way in now.
            if (e.error == PasskeyError.NO_KEY_FOR_THIS_SERVER || e.error == PasskeyError.KEY_LOST) hasKey = false
            footnote = when (e.error) {
                PasskeyError.CANCELLED -> Footnote.Cancelled
                PasskeyError.NO_KEY_FOR_THIS_SERVER, PasskeyError.ORIGIN_MISMATCH -> Footnote.NoKey
                PasskeyError.KEY_LOST -> Footnote.KeyLost
                PasskeyError.NO_SCREEN_LOCK -> Footnote.NoScreenLock
                PasskeyError.USER_VERIFICATION_UNAVAILABLE -> Footnote.NotAsked
                else -> Footnote.Failed
            }
        } catch (e: HubError) {
            when (e.code) {
                HubErrorCode.Invalid, HubErrorCode.Forbidden, HubErrorCode.NotFound, HubErrorCode.NoSession ->
                    footnote = Footnote.Failed
                HubErrorCode.AccessEnded -> footnote = Footnote.Ended
                HubErrorCode.RateLimited -> rateLimited(e.retryAfter)
                HubErrorCode.Offline, HubErrorCode.Unreachable -> phase = Phase.Problem(LinkProblem.Offline(e))
                else -> footnote = Footnote.Error(e.code)
            }
        }
    }

    /**
     * «Sign in through the hub's website»: app connect on `/connect-app`; then the hub is the active one. After
     * [Footnote.AttestFailed] it goes on with the code the page already gave.
     */
    fun connectThroughSite() {
        val api = api ?: return
        val document = document ?: return
        if (busy || rateLimit.isBlocked) return
        busy = true
        launchJob {
            try {
                val waiting = connect?.takeIf { it.canResume }
                finish(waiting?.resume() ?: AppConnectFlow(origin, document, api, model).also { connect = it }.run())
            } finally {
                busy = false
            }
        }
    }

    private fun finish(outcome: AppConnectFlow.Outcome) {
        footnote = Footnote.Normal
        // A resumed run comes from the offline screen.
        phase = Phase.Ready
        when (outcome) {
            is AppConnectFlow.Outcome.Connected -> model.adopt(origin, outcome.signedIn)
            AppConnectFlow.Outcome.Dropped -> footnote = Footnote.SiteLeft
            // The key is here after all: «Sign in» uses it.
            is AppConnectFlow.Outcome.SamePerson -> hasKey = true
            is AppConnectFlow.Outcome.Problem -> when (val problem = outcome.problem) {
                is LinkProblem.Offline -> phase = Phase.Problem(problem)
                is LinkProblem.RateLimited -> rateLimited(problem.retryAfter)
                is LinkProblem.Failed -> footnote = Footnote.Error(problem.error.code)
                LinkProblem.CannotAttest -> footnote = Footnote.CannotAttest
                LinkProblem.AttestFailed -> footnote = Footnote.AttestFailed
                LinkProblem.NoScreenLock -> footnote = Footnote.NoScreenLock
                else -> footnote = Footnote.StartAgain
            }
        }
    }

    /**
     * The hub's page answered, and no attempt waits for it: the system ended the app's process while the tab was open,
     * and the attempt's verifier went with it. The person starts again.
     */
    internal fun connectLost() {
        if (!busy) footnote = Footnote.StartAgain
    }

    /** `429`: the button waits `Retry-After`. */
    private fun rateLimited(retryAfter: Int?) {
        footnote = Footnote.RateLimited
        rateLimit.block(retryAfter) { if (footnote == Footnote.RateLimited) footnote = Footnote.Normal }
    }
}
