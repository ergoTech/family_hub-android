package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryVerdict
import familyhub.hubkit.models.InviteKind
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * Why a link or a hub cannot go on (O3's states, G3, G4–G4c): `LinkProblem` of
 * `fh:ios/FamilyHub/Model/Onboarding.swift` (family-hub v1.11.0, app connect's from `8b0179f`).
 */
sealed interface LinkProblem {
    /** The address does not answer as a Family Hub. */
    data class NotHub(val origin: HubOrigin) : LinkProblem

    /** The link's origin is not the hub's `public_url`. */
    data object Mismatch : LinkProblem

    /** No network, or the hub does not answer (G2, G3). */
    class Offline(val error: HubError) : LinkProblem

    /** Hub too old, app too old, not allowed (G4, G4b, G4c). */
    data class Verdict(val verdict: DiscoveryVerdict) : LinkProblem

    /** A dead link: unknown, used, withdrawn, expired. The kind picks the words, when known. */
    data class Dead(val kind: InviteKind?) : LinkProblem

    /** `429`: wait [retryAfter] seconds (the `Retry-After` header; null when the hub did not say). */
    data class RateLimited(val retryAfter: Int?) : LinkProblem

    /** A setup link: web only (O9). */
    data object WebOnly : LinkProblem

    /** Any other error. */
    class Failed(val error: HubError) : LinkProblem

    /** App connect did not finish: the code expired, was used, or the callback was not this run's. Start again. */
    data object StartAgain : LinkProblem

    /**
     * The hub wants proof that the app is genuine, and this phone has none to give, or the hub refused it. Trying again
     * changes nothing; a device link, an invite and a recovery link need no proof.
     */
    data object CannotAttest : LinkProblem

    /** The phone could not get that proof from its system now: the same code may be tried again ([AppConnectFlow.resume]). */
    data object AttestFailed : LinkProblem

    /** Android only: app connect got as far as the app's key, and the device has no screen lock to keep it behind. */
    data object NoScreenLock : LinkProblem

    companion object {
        /** The problem of a discovery verdict that is not `Ok`, for a hub reached through [origin]. */
        fun of(verdict: DiscoveryVerdict, origin: HubOrigin): LinkProblem = when (verdict) {
            is DiscoveryVerdict.Ok, DiscoveryVerdict.NotAHub -> NotHub(origin)
            is DiscoveryVerdict.OriginMismatch -> Mismatch
            is DiscoveryVerdict.HubTooOld, is DiscoveryVerdict.AppTooOld, is DiscoveryVerdict.NotAllowed -> Verdict(verdict)
        }

        /** The problem of a failed call. */
        fun of(error: HubError): LinkProblem = when (error.code) {
            HubErrorCode.Offline, HubErrorCode.Unreachable -> Offline(error)
            HubErrorCode.NotFound -> Dead(null)
            HubErrorCode.RateLimited -> RateLimited(error.retryAfter)
            else -> Failed(error)
        }
    }
}

/**
 * A `429`'s wait (`SignInFlow.rateLimited` of `Onboarding.swift:579-588`): the button that sent the request stays off
 * for `Retry-After` seconds, 60 when the hub did not say. Main thread only.
 */
@Stable
class RateLimit internal constructor(private val model: AppModel) {
    /** The button is off until the wait is over. */
    var isBlocked: Boolean by mutableStateOf(false)
        private set

    private var wait: Job? = null

    /** Starts the wait of a `429` that said [retryAfter] seconds (null: 60); [over] runs when it ends. */
    fun block(retryAfter: Int?, over: () -> Unit = {}) {
        val seconds = retryAfter?.takeIf { it > 0 } ?: DEFAULT_WAIT_SECONDS
        wait?.cancel()
        isBlocked = true
        wait = model.launch {
            delay(seconds * MILLIS_PER_SECOND)
            isBlocked = false
            over()
        }
    }

    companion object {
        /** The wait when a `429` has no `Retry-After`. */
        const val DEFAULT_WAIT_SECONDS = 60
        private const val MILLIS_PER_SECOND = 1000L
    }
}
