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

/**
 * O7: sign in to a hub with this device's key, from O1a (the typed address), O1 «Your hubs», or as the signed-out state
 * of the active hub (G5). Ported from `SignInFlow` of `fh:ios/FamilyHub/Model/Onboarding.swift` (family-hub v1.11.0);
 * main thread only.
 *
 * iOS signs in to a hub that offers app connect, when the iPhone has no key for it, through the hub's own page. The
 * Android app does not (PLAN B3): «Sign in» is the one button, and a device with no key is told how to connect it
 * ([Footnote.NoKey]).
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

        data object RateLimited : Footnote

        data class Error(val code: HubErrorCode) : Footnote

        /** Shown in the danger colour. */
        val isError: Boolean get() = this != Normal && this != Cancelled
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

    private var api: HubApi? = null
    private var job: Job? = null

    /** O7's title: the hub's name from discovery. */
    val title: String? get() = document?.name

    /** Discovery; once ready, nothing. */
    fun start() {
        if (phase == Phase.Ready) return
        launchJob { check(quiet = false) }
    }

    /** «Retry» on the problem screen; the screen stays until there is an answer. */
    fun retry() {
        if (job?.isActive == true) return
        launchJob { check(quiet = true) }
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
                HubErrorCode.RateLimited -> {
                    footnote = Footnote.RateLimited
                    rateLimit.block(e.retryAfter) { if (footnote == Footnote.RateLimited) footnote = Footnote.Normal }
                }
                HubErrorCode.Offline, HubErrorCode.Unreachable -> phase = Phase.Problem(LinkProblem.Offline(e))
                else -> footnote = Footnote.Error(e.code)
            }
        }
    }
}
