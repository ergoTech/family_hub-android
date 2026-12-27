package familyhub.app.model

import familyhub.hubkit.auth.AppConnect
import familyhub.hubkit.auth.AppConnectCallback
import familyhub.hubkit.auth.AppConnectPkce
import familyhub.hubkit.auth.AppConnectToken
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.PasskeyException
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryDocument
import familyhub.hubkit.links.HubLink
import familyhub.hubkit.models.InviteKind
import familyhub.hubkit.models.SignedIn

/**
 * App connect (`gk:docs/NATIVE.md` v0.13.0, "App connect"): the hub's own page in a Custom Tab, the person's passkey
 * there, a one-time code back through the callback, exchanged with this run's PKCE verifier for a device link, which the
 * app redeems with a key of its own (no prompt of its own for that one registration). Then the hub is saved, as after a
 * device link. Ported from `fh:ios/FamilyHub/Model/AppConnectFlow.swift` (family-hub `5cd19c2`); main thread only.
 *
 * Only for a hub whose exchange wants no attestation ([DiscoveryDocument.Gatekeeper.appConnectAvailable]). The Android
 * Key Attestation (T9.3) is made in [redeem], between the callback and the exchange.
 */
class AppConnectFlow internal constructor(
    private val origin: HubOrigin,
    private val document: DiscoveryDocument,
    private val api: HubApi,
    private val model: AppModel,
) {
    sealed interface Outcome {
        /** The hub is saved for [signedIn]'s person; the caller makes it the active one. */
        data class Connected(val signedIn: SignedIn) : Outcome

        /** The person cancelled on the page or closed the tab: go back quietly. */
        data object Dropped : Outcome

        /** This device already holds the key of the person ([name]) for this hub. */
        data class SamePerson(val name: String) : Outcome

        /** Why it did not work ([LinkProblem.StartAgain] for an expired, used or foreign code). */
        data class Problem(val problem: LinkProblem) : Outcome
    }

    /** The page of this run approved: a one-time link it was opened on has been used there. */
    var approved = false
        private set

    /** An approval whose exchange got no answer, with the grant once there is one. In memory only. */
    private class Pending(val code: AppConnectCallback.Code, val pkce: AppConnectPkce, var grant: AppConnectToken? = null)

    private var pending: Pending? = null

    /** The network failed after the page approved: [resume] goes on with the same code, without the page. */
    val canResume: Boolean get() = pending != null

    /**
     * Opens the tab on `/connect-app`, or on `/join` for a one-time link the app scanned or pasted ([joining]), and runs
     * the rest when the page approves.
     */
    suspend fun run(joining: HubLink.Join? = null): Outcome {
        val pkce = AppConnectPkce.make()
        val page = if (joining != null) AppConnect.pageUrl(joining, pkce) else AppConnect.pageUrl(origin, pkce)
        val answer = model.env.webSheet.open(page) ?: return Outcome.Dropped
        // The state and the issuer are checked first: a callback that is not this run's, or that another hub's page sent
        // (the tab can be bounced from the hub it opened to any other), gives nothing to use, and nothing reaches the
        // exchange.
        val callback = try {
            AppConnectCallback.read(answer, APP_SCHEME, state = pkce.state, issuer = origin)
        } catch (_: AppConnectCallback.ParseException) {
            return Outcome.Problem(LinkProblem.StartAgain)
        }
        return when (callback) {
            is AppConnectCallback.Cancelled -> Outcome.Dropped
            is AppConnectCallback.Approved -> {
                approved = true
                redeem(Pending(callback.code, pkce))
            }
        }
    }

    /**
     * Goes on where the network failed. The code lives 2 minutes: an expired or used one is [LinkProblem.StartAgain]
     * (a lost answer may have used it up).
     */
    suspend fun resume(): Outcome = pending?.let { redeem(it) } ?: Outcome.Problem(LinkProblem.StartAgain)

    /**
     * The exchange, then the device link: token info, `register/begin`, the app's key without a prompt,
     * `register/finish` (header transport); the key is committed or discarded by the finish, as always.
     */
    private suspend fun redeem(approval: Pending): Outcome {
        pending = null
        var person = ""
        // Until the registration begins, an answer that did not come can be asked for again.
        var repeatable = true
        try {
            // T9.3: the attestation of (public URL, code, verifier) is made here and sent with the exchange.
            val grant = approval.grant
                ?: api.exchangeAppConnect(approval.code.value, approval.pkce.verifier).also { approval.grant = it }
            val info = api.tokenInfo(grant.token)
            repeatable = false
            if (info.kind != InviteKind.Device) return Outcome.Problem(LinkProblem.StartAgain)
            person = info.name
            model.removalSettled(origin)
            val authenticator = model.env.authenticator(RelyingParty.of(document))
            val signedIn = SignInCoordinator.register(api, authenticator, grant, model.env.keyContext)
            model.remember(origin, signedIn)
            return Outcome.Connected(signedIn)
        } catch (e: PasskeyException) {
            return when (e.error) {
                PasskeyError.ALREADY_REGISTERED -> Outcome.SamePerson(person)
                PasskeyError.USER_VERIFICATION_UNAVAILABLE -> Outcome.Problem(LinkProblem.NoScreenLock)
                else -> Outcome.Problem(LinkProblem.StartAgain)
            }
        } catch (e: HubError) {
            if (repeatable && e.isConnectivity) pending = approval
            return Outcome.Problem(
                when (e.code) {
                    HubErrorCode.NotFound -> LinkProblem.StartAgain
                    // The hub does not take this app without a proof it cannot give: trying again changes nothing.
                    HubErrorCode.AttestationInvalid -> LinkProblem.CannotAttest
                    else -> LinkProblem.of(e)
                },
            )
        }
    }
}
