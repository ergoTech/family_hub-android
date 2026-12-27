package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import familyhub.hubkit.links.HubLink
import familyhub.hubkit.models.InviteKind
import familyhub.hubkit.models.SignedIn
import familyhub.hubkit.models.TokenInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job

/**
 * A one-time link's flow (IA O3–O6): discovery, `POST /api/auth/token`, then the steps of an invite, a device link or a
 * recovery link, the passkey, done. The hub is saved only when the passkey step succeeded. Ported from `LinkFlow` of
 * `fh:ios/FamilyHub/Model/Onboarding.swift` (family-hub v1.11.0, app connect from `8b0179f`); main thread only.
 *
 * A hub with app connect that wants no attestation takes the link on its own page instead ([AppConnectFlow]): the page
 * redeems it and asks to connect the app, and this flow only waits behind the tab.
 *
 * Differences from iOS:
 * - A hub whose app connect wants an attestation is redeemed here, in the app's own steps, which need none: its page would
 *   use the link up before the hub looks at the attestation, and a phone whose attestation it refuses has only links.
 * - Once the page has taken the link, «Retry» opens `/connect-app` and not the used link ([linkUsed]); when only the
 *   network failed after the page approved, it goes on with the same code ([AppConnectFlow.resume]).
 * - The problem screen's own retries never open the browser: the person taps «Continue» first ([Phase.ConfirmHub]).
 * - A hub that is not saved on this device asks the person to confirm its address before the token is read
 *   ([Phase.ConfirmHub]), whatever discovery says about app connect: the link may be anyone's.
 * - A `429` keeps the button that got it off for `Retry-After` seconds ([rateLimit]), on the problem screen and on the
 *   passkey step alike; iOS does that only on O7.
 *
 * The link, token included, stays in memory only: it is never logged, saved or put in a state bundle.
 */
@Stable
class LinkFlow internal constructor(val link: HubLink.Join, private val model: AppModel) {
    /** Where the flow is. */
    sealed interface Phase {
        data object Checking : Phase

        /** A hub that is not saved on this device: the person confirms its address before the link is read. */
        data object ConfirmHub : Phase

        /** This device is signed in to the hub as [personName]: the link would sign that person out here. */
        data class ConfirmReplace(val personName: String) : Phase

        data class Problem(val problem: LinkProblem) : Phase

        data object Redeem : Phase
    }

    enum class Step { Welcome, Name, Family, Passkey, Done }

    /** The words under the passkey button. */
    sealed interface Note {
        data object Cancelled : Note

        data object Exists : Note

        data object Failed : Note

        /**
         * Android only: the device has no screen lock, so the Keystore makes no key that needs the owner
         * (`PasskeyError.NO_SCREEN_LOCK`); the screen offers the system's security settings.
         */
        data object NoScreenLock : Note

        /** Android only: the system's prompt could not run (`PasskeyError.USER_VERIFICATION_UNAVAILABLE`). */
        data object NotAsked : Note

        data class Error(val code: HubErrorCode) : Note
    }

    val origin: HubOrigin get() = link.hub

    var phase: Phase by mutableStateOf(Phase.Checking)
        private set

    var info: TokenInfo? by mutableStateOf(null)
        private set

    var document: DiscoveryDocument? by mutableStateOf(null)
        private set

    private var steps: List<Step> by mutableStateOf(emptyList())

    var index: Int by mutableIntStateOf(0)
        private set

    /** O4's fields. */
    var name: String by mutableStateOf("")
    var familyName: String by mutableStateOf("")

    var busy: Boolean by mutableStateOf(false)
        private set

    var note: Note? by mutableStateOf(null)
        private set

    /** Who signed in, once the passkey step succeeded. */
    var signedIn: SignedIn? by mutableStateOf(null)
        private set

    /** A device link whose person this device is connected as already: the alert names them, then the flow closes. */
    var samePerson: String? by mutableStateOf(null)
        private set

    /** The wait after a `429`. */
    val rateLimit = RateLimit(model)

    private var api: HubApi? = null

    /** The person said «Continue» on the address check, so a retry does not ask again. */
    private var confirmed = false

    /** App connect's page approved with this link: it is used, and its person has an account and a passkey now. */
    private var linkUsed = false

    /** The last app connect run: it keeps an approval the network cut off. */
    private var connect: AppConnectFlow? = null

    private var job: Job? = null

    val step: Step get() = steps.getOrElse(index) { Step.Welcome }
    val kind: InviteKind? get() = info?.kind

    /** The family's name as the flow shows it. */
    val family: String get() = info?.accountName ?: familyName

    /** The step's position among the steps with dots (the done step has none). */
    val progress: Pair<Int, Int> get() = (index + 1) to maxOf(steps.size - 1, 1)

    val trimmedName: String get() = name.trim()
    val trimmedFamily: String get() = familyName.trim()

    /** Whether the current step's «Next» may be tapped. */
    val canGoOn: Boolean
        get() = when (step) {
            Step.Name -> trimmedName.length in 1..NAME_LIMIT
            Step.Family -> trimmedFamily.length in 1..NAME_LIMIT
            else -> true
        }

    // O3

    /** Discovery, then what the link is. Runs once, when the flow opens. */
    fun start() = launchJob { check(quiet = false) }

    /**
     * «Retry» on the problem screen: the whole check again; the screen stays until there is an answer. Nothing while
     * a check runs or a `429`'s wait lasts.
     */
    fun retry() {
        if (rateLimit.isBlocked || job?.isActive == true) return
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
        // The screens of these problems retry by themselves (`HubProblemView`).
        val byItself = quiet && (phase as? Phase.Problem)?.problem.let { it is LinkProblem.Offline || it is LinkProblem.Verdict }
        if (!quiet) phase = Phase.Checking
        val verdict = try {
            model.env.access.check(origin)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubError) {
            phase = Phase.Problem(LinkProblem.Offline(e))
            return
        } catch (_: Exception) {
            phase = Phase.Problem(LinkProblem.Offline(HubError.unreachable()))
            return
        }
        val document = (verdict as? DiscoveryVerdict.Ok)?.document ?: run {
            phase = Phase.Problem(LinkProblem.of(verdict, origin))
            return
        }
        this.document = document
        val api = model.env.access.client(document, personId = null) ?: run {
            phase = Phase.Problem(LinkProblem.NotHub(origin))
            return
        }
        this.api = api
        val opensBrowser = document.gatekeeper.appConnectTakesLinks
        if ((!confirmed && model.savedHub(origin) == null) || (byItself && opensBrowser)) {
            phase = Phase.ConfirmHub
            return
        }
        openLink(document, api)
    }

    /** The hub's page for a hub whose app connect wants no attestation, else the app's own steps. */
    private suspend fun openLink(document: DiscoveryDocument, api: HubApi) {
        if (document.gatekeeper.appConnectTakesLinks) connectThroughSite(document, api) else readLink(api)
    }

    /** The link in the hub's page (`/join#t=…&c=…&s=…`); this flow's spinner stays behind the tab. */
    private suspend fun connectThroughSite(document: DiscoveryDocument, api: HubApi) {
        phase = Phase.Checking
        val connect = AppConnectFlow(origin, document, api, model).also { this.connect = it }
        val used = linkUsed
        val outcome = connect.run(joining = link.takeUnless { used })
        if (connect.approved) linkUsed = true
        if (used && outcome == AppConnectFlow.Outcome.Dropped) {
            // Nothing is left to go back to: the link is used, and the words name how to make another.
            problem(LinkProblem.Dead(InviteKind.Device))
        } else {
            finish(outcome)
        }
    }

    private fun finish(outcome: AppConnectFlow.Outcome) {
        when (outcome) {
            is AppConnectFlow.Outcome.Connected -> model.adopt(origin, outcome.signedIn)
            AppConnectFlow.Outcome.Dropped -> model.closeFlow(this)
            is AppConnectFlow.Outcome.SamePerson -> samePerson = outcome.name
            is AppConnectFlow.Outcome.Problem -> problem(outcome.problem)
        }
    }

    /** «Continue» on the address check: the link is opened. */
    fun confirmHub() {
        val api = api ?: return
        val document = document ?: return
        if (phase != Phase.ConfirmHub) return
        confirmed = true
        phase = Phase.Checking
        launchJob { openLink(document, api) }
    }

    private suspend fun readLink(api: HubApi) {
        val info = try {
            api.tokenInfo(link.token.value)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubError) {
            problem(LinkProblem.of(e))
            return
        }
        this.info = info
        steps = when (info.kind) {
            InviteKind.Member -> listOf(Step.Welcome, Step.Name, Step.Passkey, Step.Done)
            InviteKind.Owner -> if (info.coOwner) {
                listOf(Step.Welcome, Step.Name, Step.Passkey, Step.Done)
            } else {
                listOf(Step.Welcome, Step.Name, Step.Family, Step.Passkey, Step.Done)
            }
            InviteKind.Device, InviteKind.Recovery -> listOf(Step.Welcome, Step.Passkey, Step.Done)
            InviteKind.Setup -> {
                phase = Phase.Problem(LinkProblem.WebOnly)
                return
            }
            is InviteKind.Other -> {
                phase = Phase.Problem(LinkProblem.Dead(null))
                return
            }
        }
        name = info.name.take(NAME_LIMIT)
        familyName = info.accountName.orEmpty().take(NAME_LIMIT)
        index = 0
        val saved = model.savedHub(origin)
        if (info.kind != InviteKind.Device && saved != null && model.env.hasSession(saved)) {
            phase = Phase.ConfirmReplace(saved.personName)
            return
        }
        phase = Phase.Redeem
    }

    /** «Continue» on the question whether to sign the person here out first: they are, then the steps start. */
    fun confirmReplace() {
        if (phase !is Phase.ConfirmReplace) return
        phase = Phase.Checking
        launchJob {
            model.savedHub(origin)?.let { model.signOut(it) }
            phase = Phase.Redeem
        }
    }

    private fun problem(problem: LinkProblem) {
        if (problem is LinkProblem.RateLimited) rateLimit.block(problem.retryAfter)
        phase = Phase.Problem(problem)
    }

    // The steps

    fun goOn() {
        if (!canGoOn || index + 1 >= steps.size || steps[index + 1] == Step.Done) return
        note = null
        index += 1
    }

    /** Back one step; false on the first step and on done, where back means something else. */
    fun goBack(): Boolean {
        // While the passkey is made and registered, back stays on the step: the hub's answer moves the flow to done.
        if (busy) return true
        if (index == 0 || step == Step.Done) return false
        note = null
        index -= 1
        return true
    }

    /**
     * The passkey step: `register/begin`, the ceremony (O8), `register/finish`; then the hub is saved. It becomes the
     * active hub on «Open services» ([finish]).
     *
     * @param reason the prompt's localized title.
     */
    fun createPasskey(reason: String) {
        val api = api ?: return
        val document = document ?: return
        val info = info ?: return
        if (busy || rateLimit.isBlocked) return
        busy = true
        note = null
        launchJob {
            try {
                register(api, document, info, reason)
            } finally {
                busy = false
            }
        }
    }

    private suspend fun register(api: HubApi, document: DiscoveryDocument, info: TokenInfo, reason: String) {
        val isInvite = info.kind == InviteKind.Member || info.kind == InviteKind.Owner
        try {
            model.removalSettled(origin)
            val authenticator = model.env.authenticator(RelyingParty.of(document))
            val signedIn = SignInCoordinator.register(
                api = api,
                authenticator = authenticator,
                token = link.token.value,
                name = if (isInvite) trimmedName else null,
                accountName = if (info.kind == InviteKind.Owner && !info.coOwner) trimmedFamily else null,
                reason = reason,
                keys = model.env.keyContext,
            )
            this.signedIn = signedIn
            model.remember(origin, signedIn)
            index = steps.lastIndex
        } catch (e: CancellationException) {
            throw e
        } catch (e: PasskeyException) {
            when {
                e.error == PasskeyError.CANCELLED -> note = Note.Cancelled
                e.error == PasskeyError.ALREADY_REGISTERED && info.kind == InviteKind.Device -> samePerson = info.name
                e.error == PasskeyError.ALREADY_REGISTERED -> note = Note.Exists
                e.error == PasskeyError.NO_SCREEN_LOCK -> note = Note.NoScreenLock
                e.error == PasskeyError.USER_VERIFICATION_UNAVAILABLE -> note = Note.NotAsked
                else -> note = Note.Failed
            }
        } catch (e: HubError) {
            when (e.code) {
                HubErrorCode.NotFound -> phase = Phase.Problem(LinkProblem.Dead(info.kind))
                HubErrorCode.Conflict -> note = Note.Exists
                HubErrorCode.Invalid -> note = Note.Failed
                HubErrorCode.RateLimited -> {
                    rateLimit.block(e.retryAfter)
                    note = Note.Error(e.code)
                }
                else -> note = Note.Error(e.code)
            }
        }
    }

    /** The alert about the person this device is connected as was read: the flow closes. */
    fun dismissSamePerson() {
        samePerson = null
        model.closeFlow(this)
    }

    /** Done: «Open services», the tabs of the hub that was saved. */
    fun finish() {
        val signedIn = signedIn ?: return
        model.adopt(origin, signedIn, tab = AppTab.Services)
    }

    companion object {
        /** The longest name and family name (`LinkFlow.nameLimit`). */
        const val NAME_LIMIT = 40
    }
}
