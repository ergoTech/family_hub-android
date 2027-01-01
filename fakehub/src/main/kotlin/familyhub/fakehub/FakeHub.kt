package familyhub.fakehub

import familyhub.hubkit.auth.AppAttest
import familyhub.hubkit.auth.AppConnectExchangeAnswer
import familyhub.hubkit.auth.AppConnectPkce
import familyhub.hubkit.auth.AppConnectToken
import familyhub.hubkit.auth.KeyAttestation
import familyhub.hubkit.auth.WebAuthnWire
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.confirm.BundleBinding
import familyhub.hubkit.confirm.ConfirmAnswerBody
import familyhub.hubkit.confirm.ConfirmCrypto
import familyhub.hubkit.confirm.ConfirmDocument
import familyhub.hubkit.confirm.ConfirmError
import familyhub.hubkit.confirm.ConfirmException
import familyhub.hubkit.confirm.ConfirmFormat
import familyhub.hubkit.confirm.ConfirmItem
import familyhub.hubkit.confirm.ConfirmMint
import familyhub.hubkit.confirm.ConfirmReceiver
import familyhub.hubkit.confirm.ConfirmTrust
import familyhub.hubkit.confirm.DeviceBundle
import familyhub.hubkit.confirm.DeviceKeysWire
import familyhub.hubkit.confirm.OpenedBundle
import familyhub.hubkit.confirm.PendingConfirm
import familyhub.hubkit.discovery.DiscoveryDocument
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.icons.PeoplePalette
import familyhub.hubkit.live.LiveClose
import familyhub.hubkit.live.LiveConnection
import familyhub.hubkit.live.LiveInput
import familyhub.hubkit.live.LiveMessage
import familyhub.hubkit.live.LiveModuleState
import familyhub.hubkit.live.LiveWire
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.AccountConnection
import familyhub.hubkit.models.AccountModule
import familyhub.hubkit.models.AccountRef
import familyhub.hubkit.models.AdminAccount
import familyhub.hubkit.models.AdminAccountCreated
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.AdminWorkers
import familyhub.hubkit.models.WorkerState
import familyhub.hubkit.models.AdminOwner
import familyhub.hubkit.models.Allowlist
import familyhub.hubkit.models.AuditEntry
import familyhub.hubkit.models.BundleCard
import familyhub.hubkit.models.BundleModule
import familyhub.hubkit.models.CreatedLink
import familyhub.hubkit.models.CreatedRecoveryLink
import familyhub.hubkit.models.DeviceKeysInfo
import familyhub.hubkit.models.DeviceLink
import familyhub.hubkit.models.DeployRequest
import familyhub.hubkit.models.DeployerJob
import familyhub.hubkit.models.DeviceRegistered
import familyhub.hubkit.models.DeviceRegistration
import familyhub.hubkit.models.InviteRow
import familyhub.hubkit.models.KeptModule
import familyhub.hubkit.models.LeavingModule
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.MePerson
import familyhub.hubkit.models.Member
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.ModuleAlert
import familyhub.hubkit.models.ModuleDataChoice
import familyhub.hubkit.models.ModuleManifest
import familyhub.hubkit.models.ModuleRelease
import familyhub.hubkit.models.ModuleState
import familyhub.hubkit.models.ModuleStatus
import familyhub.hubkit.models.NotifyModule
import familyhub.hubkit.models.NotifySettings
import familyhub.hubkit.models.ModuleVisibility
import familyhub.hubkit.models.Passkey
import familyhub.hubkit.models.PendingRecovery
import familyhub.hubkit.models.PersonRef
import familyhub.hubkit.models.PlanProblem
import familyhub.hubkit.models.PlanRequest
import familyhub.hubkit.models.PlanResponse
import familyhub.hubkit.models.PushDevice
import familyhub.hubkit.models.RecoveryLinkInfo
import familyhub.hubkit.models.RecoveryNotice
import familyhub.hubkit.models.RecoveryState
import familyhub.hubkit.models.ReleaseRef
import familyhub.hubkit.models.ReleaseState
import familyhub.hubkit.models.ResourceRef
import familyhub.hubkit.models.Role
import familyhub.hubkit.models.SelfDelete
import familyhub.hubkit.models.SessionInfo
import familyhub.hubkit.models.SessionKind
import familyhub.hubkit.models.SetupField
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.models.SetupScope
import familyhub.hubkit.models.SetupState
import familyhub.hubkit.models.SignedIn
import familyhub.hubkit.models.StepUp
import familyhub.hubkit.models.TelegramSettings
import familyhub.hubkit.models.TelegramUpdate
import familyhub.hubkit.models.TokenInfo
import familyhub.hubkit.models.TunnelCheck
import familyhub.hubkit.models.TunnelModuleUpdate
import familyhub.hubkit.models.TunnelProblem
import familyhub.hubkit.models.TunnelScope
import familyhub.hubkit.models.TunnelState
import familyhub.hubkit.models.WebAuthnOptions
import familyhub.hubkit.push.CallPhase
import familyhub.hubkit.push.CallState
import familyhub.hubkit.push.NotifyKind
import familyhub.hubkit.push.PushCall
import familyhub.hubkit.push.PushConfirmRef
import familyhub.hubkit.push.PushDeviceEntry
import familyhub.hubkit.push.PushKind
import familyhub.hubkit.push.PushPayload
import familyhub.hubkit.push.PushPublicApi
import familyhub.hubkit.push.PushSeal
import familyhub.hubkit.tabs.FormBundle
import familyhub.hubkit.tabs.FormDatetime
import familyhub.hubkit.tabs.FormDevice
import familyhub.hubkit.tabs.FormEmoji
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.FormRequest
import familyhub.hubkit.tabs.ModuleForm
import familyhub.hubkit.tabs.ModuleTab
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionResult
import familyhub.hubkit.tabs.TabDocument
import familyhub.hubkit.tabs.TabPage
import familyhub.hubkit.tabs.TabPin
import familyhub.hubkit.tabs.TabRow
import familyhub.hubkit.tabs.TabActionStyle
import familyhub.hubkit.tabs.TabSection
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.URLEncoder
import java.security.KeyPair
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import familyhub.hubkit.models.InviteKind as WireInviteKind
import familyhub.hubkit.models.SessionToken as WireSessionToken

/**
 * A whole hub in memory, for debug builds, previews and tests (`fh:ios/HubKit/Sources/HubKit/Fakes/FakeHub.swift`):
 * [HubApi] with the hub's rules where the app can see them (a session, the owner and superadmin marks), seeded from
 * the hub web's mocks, made-up people included (`FakeHubSeed.kt`). The global states the app must show are switches
 * ([Conditions]). The demo ([Scenario.Demo]) is the same hub with other data.
 *
 * Not real: the ceremonies' signatures (a registration keeps the credential's id, and a sign-in is any credential whose
 * id this hub registered: nothing is verified), and time: nothing moves on its own. The modules follow the hub's rules
 * for what a person sees (`fh:docs/SECURITY.md`, "Module access"), where the iOS FakeHub is looser: a person left out
 * of a module gets 404 for its icon and its status, as for a module that does not exist.
 *
 * Pushes (`FakeHubPush.swift`): the public notify API ([PushPublicApi]) with the hub's rules, a module's notification
 * sealed with the device's own key (so the app's opener reads it), and calls. Not real: the relay (a push is a
 * [FakePush] in [sentPushes]). This phone registers itself as an Android device ([registerDevice]); [addDevice] puts
 * one with push tokens there.
 *
 * @param scenario the web mocks' scenario.
 * @param conditions the global states.
 * @param origin the hub's address.
 * @param latency a delay before every answer, for previews that show loading states.
 * @param now the clock.
 * @param demo the demo's words in the app's language ([Scenario.Demo] only).
 */
class FakeHub(
    scenario: Scenario = Scenario.Default,
    conditions: Conditions = Conditions(),
    val origin: String = DEFAULT_ORIGIN,
    private val latency: Duration = Duration.ZERO,
    private val now: () -> Instant = Instant::now,
    stepUpFresh: Boolean = false,
    demo: DemoWords = DemoWords(),
    /** What tokens and ids are made from; a screenshot test seeds it, so the QR code of a link is the same on every run. */
    private val random: java.util.Random = SecureRandom(),
    /** Draws the page of the live screens; the app draws it with Android's graphics. */
    private val livePainter: FakeLivePainter = FakeLivePainter.Blank,
) : HubApi, PushPublicApi {
    /** The global states (`fh:ios/design/IA.md` §8) as switches. */
    data class Conditions(
        /** Every call throws [HubErrorCode.Offline]. */
        val offline: Boolean = false,
        /** Every call throws [HubErrorCode.Unreachable] (a proxy's 502 page). */
        val unreachable: Boolean = false,
        /** What discovery answers. */
        val discovery: DiscoveryMode = DiscoveryMode.Current,
        /** Discovery says `app_connect: true`. */
        val appConnect: Boolean = false,
        /** Discovery says `app_attest: true`: App Connect needs an Apple attestation an Android app cannot make. */
        val appAttest: Boolean = false,
        /** Discovery says `android_key_attestation: true`: App Connect needs an Android Key Attestation. */
        val androidKeyAttestation: Boolean = false,
        /**
         * The sign-in routes (`/api/auth/token`, `app-connect/token`, `register/begin` and `/finish`, `login/begin` and `/finish`) answer `429 rate_limited`, with
         * `Retry-After: <retryAfter>` when that is set.
         */
        val rateLimited: Boolean = false,
        /** The seconds of `Retry-After` while [rateLimited]; null: no header. */
        val retryAfter: Int? = null,
        /** `login/finish` answers `403 access_ended`: the person's term has ended. */
        val accessEnded: Boolean = false,
        /** The hub sends no pushes (`FH_RELAY_URL` unset): discovery says `push: false`, and no notification goes out. */
        val pushOff: Boolean = false,
        /**
         * The hub takes device keys and sends confirmations (with `push`): discovery says `confirm`. Off, it is an older
         * hub: it has no `GET /api/me/confirms`, and that answers `404`.
         */
        val confirm: Boolean = false,
        /** The hub's `FH_APP_BUNDLES` names this app (`android:<applicationId>`): off, it takes no Android device. */
        val android: Boolean = true,
        /**
         * The relay of the hub's Android pushes serves this app: discovery says `fcm` (with [android] and pushes on), and
         * the hub takes a phone's `fcm_token`. Off, it ignores one without a word.
         */
        val fcm: Boolean = false,
        /** New device keys need a fresh step-up, as from a session of another passkey than the device's. */
        val keysNeedStepUp: Boolean = false,
        /** Discovery says `recovery: false`: the hub does not restore access, so the app offers no recovery. */
        val recoveryOff: Boolean = false,
        /** Ending a connection needs a fresh step-up, so `revokeConnection` can answer `step_up_required`. */
        val revokeNeedsStepUp: Boolean = false,
        /** What the hub does about the per-person pins of module tabs. */
        val tabPins: TabPinMode = TabPinMode.StartsOn,
        /**
         * The hub serves the pages of rows and takes the newer form fields: discovery says `tab_pages` and `form_fields`.
         * Off, it is an older hub: no such route, and discovery names neither.
         */
        val tabPages: Boolean = true,
        /** The hub serves modules' live screens: discovery says `live`. Off, it is a hub before v1.18.0. */
        val live: Boolean = true,

        /** Every owner or superadmin route answers `403 forbidden` (a role lost meanwhile). */
        val noAccess: Boolean = false,

        /** The account carries `self_delete` and `DELETE /api/me` exists; off, it is an older hub. */
        val selfDelete: Boolean = true,
        /** `DELETE /api/me` answers this refusal whatever the account said (another owner left meanwhile). */
        val selfDeleteRefusal: SelfDelete? = null,

        /** The hub offers the "all in one" connector; off, it is an older hub: both of its routes answer `404`. */
        val bundle: Boolean = true,
    ) {
        /** Discovery's `fcm`: a hub that names the app, with a relay that serves it. */
        internal val takesFcm: Boolean get() = !pushOff && android && fcm
    }

    /** What the hub does about the per-person pins of module tabs (`FakeHub.TabPinMode` on iOS). */
    enum class TabPinMode {
        /** An older hub: no `tab_pins` in discovery, no `pinned` on a tab, `PUT /api/me/tabs/{id}` answers 404. */
        Unsupported,

        /** A hub with pins where nobody has pinned anything yet: every module's tab starts off, as the real hub's do. */
        StartsOff,

        /** A hub where each person starts with every tab pinned, so the tab bar looks as it did before pins. */
        StartsOn,
    }

    /** What `discovery()` answers (`FakeHub.DiscoveryMode` on iOS). */
    sealed interface DiscoveryMode {
        /** A hub at API and native level 1 with every native feature on. */
        data object Current : DiscoveryMode

        /** `404`: a hub from before the app ("hub too old"). */
        data object Missing : DiscoveryMode

        /** A hub whose API level is [level] (above 1: "app too old"; 0: "hub too old"). */
        data class ApiLevel(val level: Int) : DiscoveryMode

        /** A hub with the native transport off ("not allowed"). */
        data object NativeSessionsOff : DiscoveryMode
    }

    /** The CSRF header the discovery document names. */
    val csrfHeader = "X-Family-Hub"

    /** The RP ID the discovery document names: the origin's host. */
    val rpId: String = origin.substringAfter("://").substringBefore('/').substringBefore(':')

    private val demoData = if (scenario.usesDemoData) DemoData(demo) else null

    /** What the hub knows about modules in its scenario. */
    private val catalog = demoData?.catalog() ?: FakeCatalog.MOCK

    private val lock = Any()
    private var conditions = conditions
    private var db: State

    /** The approvals of app connect's page that wait for their exchange. */
    private var grants: List<AppConnectGrant> = emptyList()

    init {
        val t = now()
        val seed = demoData?.seed(scenario, t) ?: FakeData.seed(scenario, t)
        db = if (stepUpFresh) seed.copy(stepUpUntil = t.plus(STEP_UP_WINDOW)) else seed
    }

    // Switches

    /** The current conditions. */
    fun conditions(): Conditions = synchronized(lock) { conditions }

    /** Replaces the conditions. */
    fun setConditions(c: Conditions) = synchronized(lock) { conditions = c }

    /** Sets one condition. */
    fun update(change: (Conditions) -> Conditions) = synchronized(lock) { conditions = change(conditions) }

    /** Ends the step-up. */
    fun expireStepUp() = synchronized(lock) { db = db.copy(stepUpUntil = Instant.MIN) }

    /** Grants a fresh step-up. */
    fun grantStepUp() = synchronized(lock) { db = db.copy(stepUpUntil = now().plus(STEP_UP_WINDOW)) }

    /**
     * Makes [personId] the viewer, on that person's first seeded session, so that one hub shows what each person of the
     * family sees after the owner changed something. Not a sign-in: no ceremony is made.
     */
    fun signInAs(personId: String) = synchronized(lock) {
        val session = db.sessions.firstOrNull { it.person == personId }
            ?: throw IllegalArgumentException("$personId has no session in this seed")
        db = db.copy(viewer = personId, sessionId = session.id)
    }

    /** Ends the session on the hub's side: the next call answers `no_session`. */
    fun endSession() = synchronized(lock) {
        db = db.copy(sessions = db.sessions.filter { it.id != db.sessionId }, viewer = null, sessionId = null)
    }

    /** Forgets the session on this device without asking the hub: the next call answers `no_session` as well. */
    fun forgetSession() = synchronized(lock) { db = db.copy(viewer = null, sessionId = null) }

    /**
     * The name of the viewer's family, or null with nobody signed in. A hub with a viewer is one the app has saved
     * (`seedFake` on iOS): the family's name is the saved hub's name.
     */
    fun viewerFamilyName(): String? = synchronized(lock) {
        val person = db.people.firstOrNull { it.id == db.viewer } ?: return null
        db.accounts.firstOrNull { it.id == person.account }?.name
    }

    /**
     * One more field on a module's setup form (`addSetupField` of the iOS FakeHub), for the debug launch's `fakeLongForms`:
     * a form taller than the screen with the keyboard up. Nothing happens for a module the hub does not hold.
     */
    fun addSetupField(module: String, key: String, label: Map<String, String>, type: SetupFieldType = SetupFieldType.Text) =
        synchronized(lock) {
            db = db.copy(
                modules = db.modules.map { m ->
                    if (m.id != module) {
                        m
                    } else {
                        m.copy(manifest = m.manifest.copy(setup = m.manifest.setup + ManifestSetupField(key, LocalizedText(label), type, required = false)))
                    }
                },
            )
        }

    /**
     * Offers the linked-device sample to Alice's family (on for the family, nobody linked yet): a personal setup whose
     * second step shows a pairing code and waits ([FakeSetupCode], `offerSetupCode` of the iOS FakeHub).
     */
    fun offerSetupCode(linking: SetupCodeLinking = SetupCodeLinking.Manual) = synchronized(lock) {
        val id = FakeSetupCode.ID
        db = db.copy(linking = linking, setupCodes = db.setupCodes + (id to mapOf(FakeSetupCode.FIELD to FakeSetupCode.CODE)))
        if (db.modules.none { it.id == id }) {
            db = db.copy(
                modules = db.modules + MModule(
                    id, ModuleState.Running, visibleToAll = false, visibleTo = listOf(FakeSetupCode.FAMILY), manifest = FakeSetupCode.manifest,
                    repo = "github.com/example/linked-module", commit = FakeData.commitOf("linked-0.1.0"),
                    deployedAt = now().minusSeconds(86_400),
                ),
                switches = db.switches + MSwitch(FakeSetupCode.FAMILY, id, enabled = true, set = emptyMap(), healthy = true),
            )
        }
    }

    /** The other device takes the linked-device sample's code: every person at its waiting step is linked. */
    fun linkSetupCode() = synchronized(lock) {
        db.personal.filter { it.module == FakeSetupCode.ID && it.step == "pair" }
            .forEach { p -> updatePersonal(p) { it.copy(step = null, error = null, configured = true) } }
    }

    /** Every setup PUT that reached the hub so far, oldest first: `module:key,key` (the keys sorted, no values). */
    fun receivedSetupPuts(): List<String> = synchronized(lock) { db.setupPuts }

    /** Seeds a tunnel in one of the mock-ups' states; its scope answers from now on. */
    fun offerTunnel(sample: FakeTunnelSample) = synchronized(lock) {
        db = db.copy(tunnels = db.tunnels + (sample.scope to FakeTunnels.sample(sample, now())))
    }

    /** Replaces the state of a tunnel already offered (tests: a hub that changed meanwhile). */
    fun changeTunnel(scope: TunnelScope, change: (TunnelState) -> TunnelState) = synchronized(lock) {
        db.tunnels[scope]?.let { t -> db = db.copy(tunnels = db.tunnels + (scope to t.copy(state = change(t.state)))) }
    }

    /**
     * The tunnel writes the fake hub took, oldest first (`profile`, `remove`, `settings kill_switch=…`, `module <id> on=…
     * kill_switch=… lan=…`, `check`, `broken <account>`): never a profile's text.
     */
    fun tunnelWrites(): List<String> = synchronized(lock) { db.tunnelWrites }

    /** The tunnel of a scope as the fake hub keeps it (tests). */
    fun tunnelState(scope: TunnelScope): TunnelState? = synchronized(lock) { db.tunnels[scope]?.state }

    /** The scenario the hub was seeded with. */
    val scenario: Scenario get() = synchronized(lock) { db.scenario }

    // Gates

    private suspend fun gate() {
        if (latency > Duration.ZERO) delay(latency.toMillis())
        val c = conditions()
        if (c.offline) throw HubError.offline()
        if (c.unreachable) throw HubError.unreachable(status = 502, message = "the hub answered 502 without JSON")
    }

    private fun fail(status: Int, code: String, message: String) = HubError(HubErrorCode.fromWire(code), status, message)

    /**
     * The rules of a route: a session, with [owner] an owner of the account, with [superadmin] the hub's administrator,
     * and with [stepUp] a fresh step-up. Moves the session's last-seen mark.
     */
    private fun viewer(owner: Boolean = false, stepUp: Boolean = false, superadmin: Boolean = false): MPerson {
        val id = db.viewer
        val person = id?.let { v -> db.people.firstOrNull { it.id == v } } ?: throw fail(401, "no_session", "no session")
        if (superadmin && (!person.superadmin || conditions.noAccess)) throw fail(403, "forbidden", "superadmin only")
        if (owner && (person.role != Role.Owner || conditions.noAccess)) throw fail(403, "forbidden", "owner only")
        // The demo never asks again (iOS's fake ceremony answers at once): it has no key on the device to step up with.
        if (stepUp && db.scenario != Scenario.Demo && db.stepUpUntil < now()) throw fail(403, "step_up_required", "this needs a fresh passkey")
        val session = db.sessionId
        db = db.copy(sessions = db.sessions.map { if (it.id == session) it.copy(lastSeenAt = now()) else it })
        return person
    }

    /** Adds a line to the log, the viewer as its actor (`audit(_:account:target:detail:)` of the iOS FakeHub). */
    private fun audit(
        action: String,
        account: String? = null,
        target: String? = null,
        detail: Map<String, String> = emptyMap(),
        actorName: String? = null,
    ) {
        val seq = db.auditSeq + 1
        val entry = MAudit("b" + "%023x".format(seq), now(), account, db.viewer, action, target, detail, AUDIT_IP, actorName)
        db = db.copy(auditSeq = seq, audit = listOf(entry) + db.audit)
    }

    // Discovery

    override suspend fun discovery(): DiscoveryFetch {
        gate()
        val conditions = conditions()
        val mode = conditions.discovery
        if (mode == DiscoveryMode.Missing) return DiscoveryFetch.Missing
        val gatekeeper = DiscoveryDocument.Gatekeeper(
            nativeLevel = 1,
            publicUrl = origin,
            rpId = rpId,
            csrfHeader = csrfHeader,
            nativeSessions = mode != DiscoveryMode.NativeSessionsOff,
            deviceLinks = true,
            recovery = !conditions.recoveryOff,
            appConnect = conditions.appConnect,
            appAttest = conditions.appAttest,
            androidKeyAttestation = conditions.androidKeyAttestation,
        )
        return DiscoveryFetch.Document(
            DiscoveryDocument(
                name = "Family Hub",
                version = "1.5.0",
                apiLevel = (mode as? DiscoveryMode.ApiLevel)?.level ?: 1,
                gatekeeper = gatekeeper,
                app = DiscoveryDocument.AppLinks(scheme = "familyhub", appStoreUrl = null),
                push = !conditions.pushOff,
                confirm = !conditions.pushOff && conditions.confirm,
                // The hub says both with its relay (`fh:internal/wellknown/wellknown.go`).
                watchAlerts = !conditions.pushOff,
                tabPins = conditions.tabPins != TabPinMode.Unsupported,
                tabPages = conditions.tabPages,
                formFields = if (conditions.tabPages) listOf("textarea", "emoji", "choice", "people") else emptyList(),
                live = conditions.live,
                fcm = conditions.takesFcm,
            ),
        )
    }


    // Auth (`gk:docs/NATIVE.md`, "One-time links", "Getting a token"; `FakeHub.swift`'s auth, family-hub v1.11.0)

    /**
     * Makes a member invite into the account [accountId] for [name], as an owner's «Invite» would, and answers its
     * token (43 characters, as a real link's). The seed's accounts: `acc_family` (Alice's), `acc_kowalscy`, and
     * `acc_nowak`, which has nobody yet. Not a [HubApi] call: the app never makes one yet.
     */
    fun issueMemberInvite(accountId: String, name: String): String = synchronized(lock) {
        issue(InviteKind.Member, accountId, name, personId = null, createdBy = null)
    }

    /**
     * Makes an owner invite into the account [accountId] for [name], as the superadmin would: an account that has an
     * owner gets a co-owner. Answers its token.
     */
    fun issueOwnerInvite(accountId: String, name: String): String = synchronized(lock) {
        issue(InviteKind.Owner, accountId, name, personId = null, createdBy = null)
    }

    /**
     * Makes a device link for [personId] ("Connect a device"), as `POST /api/me/device-links` would, and answers its
     * token. Not a [HubApi] call: the app never makes one yet.
     */
    fun issueDeviceLink(personId: String): String = synchronized(lock) {
        val person = db.people.firstOrNull { it.id == personId } ?: throw IllegalArgumentException("no $personId")
        issue(InviteKind.Device, person.account, person.name, personId = person.id, createdBy = person.id)
    }

    /** Makes a recovery link for [personId] by [issuerId], as the hub's recovery route would, and answers its token. */
    fun issueRecoveryLink(personId: String, issuerId: String): String = synchronized(lock) {
        val person = db.people.firstOrNull { it.id == personId } ?: throw IllegalArgumentException("no $personId")
        issue(InviteKind.Recovery, person.account, person.name, personId = person.id, createdBy = issuerId)
    }

    private fun issue(kind: InviteKind, account: String?, name: String, personId: String?, createdBy: String?): String {
        val t = now()
        val invite = MInvite(
            id = newId("inv"), token = newToken(), kind = kind, account = account, name = name, createdAt = t,
            expiresAt = t.plus(LINK_LIFETIME), personId = personId, createdBy = createdBy,
        )
        db = db.copy(invites = db.invites + invite)
        return invite.token
    }

    /** The passkeys of [personId] on the hub. */
    fun passkeyCount(personId: String): Int = synchronized(lock) { db.passkeys.count { it.person == personId } }

    /** The id of the person signed in on this hub, if any. */
    fun viewerId(): String? = synchronized(lock) { db.viewer }

    /** The name of the person signed in on this hub, if any. */
    fun viewerName(): String? = synchronized(lock) { db.people.firstOrNull { it.id == db.viewer }?.name }

    /** The sign-in routes' rate limit (`Conditions.rateLimited`). */
    private fun authGate() {
        val c = conditions()
        if (c.rateLimited) {
            throw HubError(HubErrorCode.RateLimited, 429, "too many requests", retryAfter = c.retryAfter?.takeIf { it > 0 })
        }
    }

    /** The hub's answer for a link that is unknown, used, withdrawn or expired, or whose rules no longer hold. */
    private fun deadLink() = fail(404, "not_found", "invalid or expired token")

    private fun liveInvite(token: String): MInvite? {
        val t = now()
        return db.invites.firstOrNull { it.token == token && !it.used && it.expiresAt > t }
    }

    override suspend fun tokenInfo(token: String): TokenInfo {
        gate()
        return synchronized(lock) {
            authGate()
            val inv = liveInvite(token) ?: throw deadLink()
            val accountName = inv.account?.let { a -> db.accounts.firstOrNull { it.id == a }?.name }
            when (inv.kind) {
                InviteKind.Device, InviteKind.Recovery -> {
                    val person = linkTarget(inv) ?: throw deadLink()
                    val issuer = if (inv.kind == InviteKind.Recovery) {
                        inv.createdBy?.let { b -> db.people.firstOrNull { it.id == b }?.name }
                    } else {
                        null
                    }
                    TokenInfo(inv.kind.wire, person.name, accountName, issuedBy = issuer)
                }
                InviteKind.Owner -> TokenInfo(inv.kind.wire, inv.name, accountName, coOwner = hasOwner(inv.account))
                InviteKind.Member, InviteKind.Setup -> TokenInfo(inv.kind.wire, inv.name, accountName)
            }
        }
    }

    // App connect (`gk:docs/NATIVE.md`, "App connect")

    /** The grant behind a code (`POST /api/me/app-connect` on the real hub): one use, [GRANT_LIFETIME]. */
    private data class AppConnectGrant(
        val id: String,
        val code: String,
        val challenge: String,
        val person: String,
        val expiresAt: Instant,
        val used: Boolean = false,
    )

    /**
     * What the page does after [personId] approved: makes the grant for [challenge] (43 base64url characters) and
     * answers its code. Not a [HubApi] call: the app never makes it.
     */
    fun issueAppConnectGrant(challenge: String, personId: String): String = synchronized(lock) {
        if (!AppConnectPkce.isBase64Url(challenge, 43..43)) throw fail(400, "invalid", "bad challenge")
        val person = db.people.firstOrNull { it.id == personId } ?: throw fail(404, "not_found", "no such person")
        val t = now()
        if (grants.count { it.person == personId && !it.used && it.expiresAt > t } >= MAX_GRANTS) {
            throw fail(409, "conflict", "too many pending connections")
        }
        val grant = AppConnectGrant(newId("grt"), newToken(), challenge, personId, t.plus(GRANT_LIFETIME))
        grants = grants + grant
        audit("auth.app-connect.approve", account = person.account, target = person.id, detail = mapOf("grant" to grant.id))
        grant.code
    }

    /**
     * What the page navigates to after the person approved ([code]) or cancelled (null): the app's callback, with the
     * page's own origin as `iss`, percent-encoded as `encodeURIComponent` does.
     */
    fun appConnectCallback(scheme: String, state: String, code: String?): String {
        val outcome = if (code != null) "code=$code" else "error=cancelled"
        return "$scheme://connect?$outcome&state=$state&iss=${URLEncoder.encode(origin, "UTF-8")}"
    }

    /**
     * `POST /api/auth/app-connect/token`. A hub that wants an attestation checks it before it looks at the code: only
     * [FakeAppAttester]'s over this hub, this code and this verifier passes, and only with
     * [Conditions.androidKeyAttestation].
     */
    @OptIn(AppConnectExchangeAnswer::class)
    override suspend fun exchangeAppConnect(code: String, verifier: String, attestation: KeyAttestation?): AppConnectToken {
        gate()
        return synchronized(lock) {
            authGate()
            if (!conditions.appConnect) throw fail(404, "not_found", "not found")
            val attested = conditions.androidKeyAttestation && attestation != null &&
                FakeAppAttester.accepts(attestation, AppAttest.clientDataHash(origin, code, verifier))
            if ((conditions.appAttest || conditions.androidKeyAttestation) && !attested) {
                throw fail(400, "attestation_invalid", "the app could not prove it is a genuine copy of an app this server accepts")
            }
            val t = now()
            // A wrong verifier does not use the grant up.
            val grant = grants.firstOrNull { it.code == code && !it.used && it.expiresAt > t }
                ?.takeIf { it.challenge == AppConnectPkce.challenge(verifier) } ?: throw fail(404, "not_found", "not found")
            val person = db.people.firstOrNull { it.id == grant.person } ?: throw fail(404, "not_found", "not found")
            grants = grants.map { if (it.id == grant.id) it.copy(used = true) else it }
            val invite = MInvite(
                id = newId("inv"), token = newToken(), kind = InviteKind.Device, account = person.account, name = person.name,
                createdAt = t, expiresAt = t.plus(GRANT_LINK_LIFETIME), personId = person.id, createdBy = person.id,
            )
            db = db.copy(invites = db.invites + invite)
            audit(
                "auth.app-connect.exchange",
                account = person.account,
                target = person.id,
                detail = mapOf("grant" to grant.id, "invite" to invite.id) +
                    if (attested) mapOf("attested_app" to ATTESTED_APP, "attestation_format" to KeyAttestation.FORMAT) else emptyMap(),
            )
            AppConnectToken(invite.token, invite.expiresAt)
        }
    }

    /** An owner invite into an account that has an owner already makes a co-owner. */
    private fun hasOwner(account: String?): Boolean = db.people.any { it.account == account && it.role == Role.Owner }

    override suspend fun registerBegin(token: String, name: String?, accountName: String?): WebAuthnOptions {
        gate()
        return synchronized(lock) {
            authGate()
            val inv = liveInvite(token) ?: throw deadLink()
            val trimmed = name?.trim().orEmpty()
            val family = accountName?.trim()?.takeIf { it.isNotEmpty() }
            val pending: PendingRegistration
            val excluded: List<String>
            when (inv.kind) {
                InviteKind.Device, InviteKind.Recovery -> {
                    // Nothing is renamed: the hub ignores both names.
                    val person = linkTarget(inv) ?: throw deadLink()
                    pending = PendingRegistration(token, person.name, null, person.id)
                    // The person's passkeys for a device link (an authenticator that holds one says so); none for a
                    // recovery link, whose redemption deletes them.
                    excluded = if (inv.kind == InviteKind.Device) {
                        db.passkeys.filter { it.person == person.id }.mapNotNull { it.credentialId }
                    } else {
                        emptyList()
                    }
                }
                InviteKind.Owner, InviteKind.Member -> {
                    if (trimmed.isEmpty()) throw fail(400, "invalid", "name is required")
                    val needsFamily = inv.kind == InviteKind.Owner && !hasOwner(inv.account)
                    if (needsFamily && family == null) throw fail(400, "invalid", "account_name is required")
                    pending = PendingRegistration(token, trimmed, if (needsFamily) family else null, newId("per"))
                    excluded = emptyList()
                }
                // The first run is the website's (O9): the app never redeems a setup link.
                InviteKind.Setup -> throw deadLink()
            }
            db = db.copy(pending = pending)
            creationOptions(pending.userId, pending.name, excluded)
        }
    }

    override suspend fun registerFinish(credential: ByteArray): SignedIn {
        gate()
        return synchronized(lock) {
            authGate()
            val credentialId = credentialId(credential)
            val p = db.pending ?: throw fail(400, "invalid", "no registration in progress")
            val inv = db.invites.firstOrNull { it.token == p.token && !it.used && it.expiresAt > now() } ?: run {
                db = db.copy(pending = null)
                throw deadLink()
            }
            if (db.passkeys.any { it.credentialId == credentialId }) {
                throw fail(409, "conflict", "this credential is already registered")
            }
            val t = now()
            db = db.copy(pending = null, invites = db.invites.map { if (it.id == inv.id) it.copy(used = true) else it })
            val person = when (inv.kind) {
                InviteKind.Device -> (linkTarget(inv) ?: throw deadLink()).also {
                    audit("auth.device", account = it.account, target = it.id)
                }
                InviteKind.Recovery -> {
                    val target = linkTarget(inv) ?: throw deadLink()
                    // Every old passkey, session and live link of the person goes (NATIVE.md, "Redeeming").
                    val issuer = db.people.firstOrNull { it.id == inv.createdBy }
                    val notice = issuer?.let { target.id to RecoveryNotice(t, PersonRef(it.id, it.name)) }
                    db = db.copy(
                        notices = if (notice == null) db.notices else db.notices + notice,
                        passkeys = db.passkeys.filter { it.person != target.id },
                        sessions = db.sessions.filter { it.person != target.id },
                        invites = db.invites.map {
                            if (!it.used && (it.personId == target.id || it.createdBy == target.id)) it.copy(used = true) else it
                        },
                        viewer = db.viewer.takeIf { it != target.id },
                        sessionId = db.sessionId.takeIf { db.viewer != target.id },
                    )
                    audit("auth.recover", account = target.account, target = target.id, detail = mapOf("by" to inv.createdBy.orEmpty()))
                    target
                }
                InviteKind.Owner, InviteKind.Member -> {
                    val account = inv.account ?: throw deadLink()
                    p.accountName?.let { name ->
                        db = db.copy(accounts = db.accounts.map { if (it.id == account) it.copy(name = name) else it })
                    }
                    val role = if (inv.kind == InviteKind.Member) Role.Member else Role.Owner
                    MPerson(p.userId, account, p.name, role, superadmin = false, joinedAt = t).also {
                        db = db.copy(people = db.people + it)
                    }
                }
                InviteKind.Setup -> throw deadLink()
            }
            db = db.copy(
                passkeys = db.passkeys + MPasskey(
                    newId("pk"), person.id, APP, createdAt = t, lastUsedAt = t, app = APP, credentialId = credentialId,
                ),
            )
            signIn(person)
        }
    }

    override suspend fun loginBegin(): WebAuthnOptions {
        gate()
        return synchronized(lock) {
            authGate()
            options(
                buildJsonObject {
                    put("challenge", challenge())
                    put("rpId", rpId)
                    put("timeout", CEREMONY_TIMEOUT_MS)
                    put("userVerification", "required")
                    putJsonArray("allowCredentials") {}
                },
            )
        }
    }

    override suspend fun loginFinish(credential: ByteArray): SignedIn {
        gate()
        return synchronized(lock) {
            authGate()
            val credentialId = credentialId(credential)
            val passkey = db.passkeys.firstOrNull { it.credentialId == credentialId }
                ?: throw fail(400, "invalid", "unknown passkey")
            val person = db.people.firstOrNull { it.id == passkey.person } ?: throw fail(400, "invalid", "unknown passkey")
            if (conditions().accessEnded) throw fail(403, "access_ended", "your access has ended")
            val t = now()
            db = db.copy(passkeys = db.passkeys.map { if (it.id == passkey.id) it.copy(lastUsedAt = t) else it })
            signIn(person).also { audit("auth.login", account = person.account) }
        }
    }

    /**
     * `stepup/begin` for the viewer: request options whose `allowCredentials` lists the viewer's passkeys registered on
     * this hub (`gk:docs/NATIVE.md`, "Assertion"). A seeded passkey has no credential id, so it is not listed.
     */
    override suspend fun stepUpBegin(): WebAuthnOptions {
        gate()
        return synchronized(lock) {
            val v = viewer()
            val listed = db.passkeys.filter { it.person == v.id }.mapNotNull { it.credentialId }
            options(
                buildJsonObject {
                    put("challenge", challenge())
                    put("rpId", rpId)
                    put("timeout", CEREMONY_TIMEOUT_MS)
                    put("userVerification", "required")
                    putJsonArray("allowCredentials") {
                        listed.forEach { id -> addJsonObject { put("type", "public-key"); put("id", id) } }
                    }
                },
            )
        }
    }

    /**
     * `stepup/finish`: a credential of one of the viewer's passkeys grants a fresh step-up (`{"step_up_until": …}`);
     * any other is `400 invalid`. The signature is not checked, as at the sign-in.
     */
    override suspend fun stepUpFinish(credential: ByteArray): StepUp {
        gate()
        return synchronized(lock) {
            val v = viewer()
            val credentialId = credentialId(credential)
            val passkey = db.passkeys.firstOrNull { it.credentialId == credentialId && it.person == v.id }
                ?: throw fail(400, "invalid", "the credential did not verify")
            val t = now()
            db = db.copy(
                passkeys = db.passkeys.map { if (it.id == passkey.id) it.copy(lastUsedAt = t) else it },
                stepUpUntil = t.plus(STEP_UP_WINDOW),
            )
            audit("auth.stepup", account = v.account)
            StepUp(db.stepUpUntil)
        }
    }

    override suspend fun logout() {
        synchronized(lock) {
            db.people.firstOrNull { it.id == db.viewer }?.let { audit("auth.logout", account = it.account) }
            db = db.copy(
                sessions = db.sessions.filter { it.id != db.sessionId },
                viewer = null,
                sessionId = null,
                stepUpUntil = Instant.MIN,
            )
        }
        gate()
    }

    /** Opens an app session for [person], who becomes the viewer, and answers it as a header-transport finish. */
    private fun signIn(person: MPerson): SignedIn {
        val t = now()
        val session = MSession(newId("ses"), person.id, SessionKind.App, APP, PLATFORM, t, t, t.plus(SESSION_LIFETIME))
        // A sign-in counts as a step-up for its window.
        db = db.copy(
            sessions = db.sessions + session,
            viewer = person.id,
            sessionId = session.id,
            stepUpUntil = t.plus(STEP_UP_WINDOW),
        )
        val me = me(person)
        val token = WireSessionToken(
            session.id, newToken(), SessionKind.App, session.expiresAt, IDLE_TIMEOUT.seconds.toInt(),
        )
        return SignedIn(me.person, me.account, token)
    }

    /** `PublicKeyCredentialCreationOptionsJSON` as the hub answers `register/begin` (NATIVE.md). */
    private fun creationOptions(userId: String, name: String, excluded: List<String>): WebAuthnOptions = options(
        buildJsonObject {
            putJsonObject("rp") {
                put("name", "Family Hub")
                put("id", rpId)
            }
            putJsonObject("user") {
                put("id", WebAuthnWire.base64Url(userId.encodeToByteArray()))
                put("name", name)
                put("displayName", name)
            }
            put("challenge", challenge())
            putJsonArray("pubKeyCredParams") {
                addJsonObject { put("type", "public-key"); put("alg", ES256) }
                addJsonObject { put("type", "public-key"); put("alg", RS256) }
            }
            put("timeout", CEREMONY_TIMEOUT_MS)
            put("attestation", "none")
            putJsonObject("authenticatorSelection") {
                put("residentKey", "required")
                put("requireResidentKey", true)
                put("userVerification", "required")
            }
            putJsonArray("excludeCredentials") {
                excluded.forEach { id -> addJsonObject { put("type", "public-key"); put("id", id) } }
            }
        },
    )

    private fun options(json: JsonObject): WebAuthnOptions =
        WebAuthnOptions(HubJson.json.encodeToString(JsonObject.serializer(), json).encodeToByteArray())

    /** The credential's `id`; a credential that has none did not verify (`400 invalid`). */
    private fun credentialId(credential: ByteArray): String {
        val id = try {
            (HubJson.parse(credential) as? JsonObject)?.get("id") as? JsonPrimitive
        } catch (_: IllegalArgumentException) {
            null
        }
        return id?.takeIf { it.isString && it.content.isNotEmpty() }?.content
            ?: throw fail(400, "invalid", "the credential did not verify")
    }

    private fun challenge(): String = WebAuthnWire.base64Url(ByteArray(CHALLENGE_BYTES).also(random::nextBytes))

    private fun newToken(): String = WebAuthnWire.base64Url(ByteArray(TOKEN_BYTES).also(random::nextBytes))

    private fun newId(prefix: String): String {
        val alphabet = "abcdefghijklmnopqrstuvwxyz0123456789"
        return prefix + "_" + (1..ID_LENGTH).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
    }

    private val InviteKind.wire: WireInviteKind
        get() = when (this) {
            InviteKind.Setup -> WireInviteKind.Setup
            InviteKind.Owner -> WireInviteKind.Owner
            InviteKind.Member -> WireInviteKind.Member
            InviteKind.Device -> WireInviteKind.Device
            InviteKind.Recovery -> WireInviteKind.Recovery
        }

    // Me

    override suspend fun me(): Me {
        gate()
        return synchronized(lock) { me(viewer()) }
    }

    private fun me(v: MPerson): Me {
        val account = db.accounts.firstOrNull { it.id == v.account }
        val t = now()
        return Me(
            person = MePerson(v.id, v.name, v.role, v.superadmin),
            account = AccountRef(v.account, account?.name.orEmpty()),
            stepUpUntil = db.stepUpUntil.takeIf { it > t },
            recoveryNotice = db.notices[v.id],
            pendingRecovery = liveRecovery(v)?.let { PendingRecovery(it.createdBy, it.expiresAt) },
        )
    }

    /** `DELETE /api/me/recovery-notice`: the notice goes once it was shown. */
    override suspend fun acknowledgeRecoveryNotice() {
        gate()
        synchronized(lock) {
            val v = viewer()
            db = db.copy(notices = db.notices - v.id)
        }
    }

    override suspend fun passkeys(): List<Passkey> {
        gate()
        return synchronized(lock) {
            val v = viewer()
            db.passkeys.filter { it.person == v.id }
                .map { Passkey(it.id, it.name, it.createdAt, it.lastUsedAt, it.app) }
        }
    }

    /**
     * `POST /api/me/passkeys/begin` (step-up): creation options for the viewer, whose `excludeCredentials` list the
     * passkeys they hold on this hub (an authenticator that holds one says so at once, as at a device link).
     */
    override suspend fun passkeyBegin(): WebAuthnOptions {
        gate()
        return synchronized(lock) {
            val v = viewer(stepUp = true)
            creationOptions(v.id, v.name, db.passkeys.filter { it.person == v.id }.mapNotNull { it.credentialId })
        }
    }

    /**
     * `POST /api/me/passkeys/finish` (step-up, as the hub's route is): a new passkey of the viewer, named [name] or "Passkey N". The signature is not
     * checked, as at the sign-in; a credential id the hub holds is `409 conflict`.
     */
    override suspend fun passkeyFinish(credential: ByteArray, name: String?): Passkey {
        gate()
        return synchronized(lock) {
            val v = viewer(stepUp = true)
            val credentialId = credentialId(credential)
            if (db.passkeys.any { it.credentialId == credentialId }) {
                throw fail(409, "conflict", "this credential is already registered")
            }
            val t = now()
            val count = db.passkeys.count { it.person == v.id } + 1
            val passkey = MPasskey(
                newId("pk"), v.id, name?.trim()?.takeIf { it.isNotEmpty() } ?: "Passkey $count", createdAt = t,
                app = APP, credentialId = credentialId,
            )
            db = db.copy(passkeys = db.passkeys + passkey)
            Passkey(passkey.id, passkey.name, passkey.createdAt, passkey.lastUsedAt, passkey.app)
        }
    }

    override suspend fun renamePasskey(id: String, name: String): Passkey {
        gate()
        return synchronized(lock) {
            val v = viewer()
            val passkey = db.passkeys.firstOrNull { it.id == id && it.person == v.id }
                ?: throw fail(404, "not_found", "no such passkey")
            val trimmed = name.trim()
            if (trimmed.isEmpty()) throw fail(400, "invalid", "name is required")
            val renamed = passkey.copy(name = trimmed)
            db = db.copy(passkeys = db.passkeys.map { if (it.id == id) renamed else it })
            Passkey(renamed.id, renamed.name, renamed.createdAt, renamed.lastUsedAt, renamed.app)
        }
    }

    /**
     * `DELETE /api/me/passkeys/{id}` (step-up): never the viewer's only one (`409 conflict`). A rotation
     * (`gk:docs/NATIVE.md`, "Relation to «sign out on other devices» and to deleting a passkey"): every other session
     * of the person ends and every live device link is withdrawn; this session goes on.
     */
    override suspend fun deletePasskey(id: String) {
        gate()
        synchronized(lock) {
            val v = viewer(stepUp = true)
            val mine = db.passkeys.filter { it.person == v.id }
            if (mine.none { it.id == id }) throw fail(404, "not_found", "no such passkey")
            if (mine.size <= 1) throw fail(409, "conflict", "the last passkey cannot be deleted")
            db = db.copy(
                passkeys = db.passkeys.filter { it.id != id },
                sessions = db.sessions.filter { it.person != v.id || it.id == db.sessionId },
                invites = db.invites.filterNot { it.isLiveDeviceLinkOf(v.id, now()) },
            )
        }
    }

    private fun MInvite.isLiveDeviceLinkOf(person: String, at: Instant): Boolean =
        kind == InviteKind.Device && personId == person && !used && expiresAt > at

    override suspend fun deviceLinks(): List<DeviceLink> {
        gate()
        return synchronized(lock) {
            val v = viewer()
            val t = now()
            db.invites.filter { it.isLiveDeviceLinkOf(v.id, t) }.map { DeviceLink(it.id, it.createdAt, it.expiresAt) }
        }
    }

    /** `POST /api/me/device-links` (step-up): at most five wait at once, then `409 conflict`. */
    override suspend fun createDeviceLink(): CreatedLink {
        gate()
        return synchronized(lock) {
            val v = viewer(stepUp = true)
            val t = now()
            if (db.invites.count { it.isLiveDeviceLinkOf(v.id, t) } >= MAX_DEVICE_LINKS) {
                throw fail(409, "conflict", "withdraw a pending device link first")
            }
            val invite = MInvite(
                id = newId("inv"), token = newToken(), kind = InviteKind.Device, account = v.account, name = v.name,
                createdAt = t, expiresAt = t.plus(LINK_LIFETIME), personId = v.id, createdBy = v.id,
            )
            db = db.copy(invites = db.invites + invite)
            CreatedLink(invite.id, joinUrl(invite.token), invite.expiresAt)
        }
    }

    /** `DELETE /api/me/device-links/{id}`: `404` for an unknown, used, expired or another person's link. */
    override suspend fun deleteDeviceLink(id: String) {
        gate()
        synchronized(lock) {
            val v = viewer()
            val link = db.invites.firstOrNull { it.id == id && it.isLiveDeviceLinkOf(v.id, now()) }
                ?: throw fail(404, "not_found", "no such link")
            db = db.copy(invites = db.invites - link)
        }
    }

    override suspend fun sessions(): List<SessionInfo> {
        gate()
        return synchronized(lock) {
            val v = viewer()
            val t = now()
            db.sessions
                .filter { it.person == v.id && it.expiresAt > t && Duration.between(it.lastSeenAt, t) < IDLE_TIMEOUT }
                .map { s ->
                    SessionInfo(
                        id = s.id, kind = s.kind, label = label(s), client = s.client, platform = s.platform,
                        createdAt = s.createdAt, lastSeenAt = s.lastSeenAt, expiresAt = s.expiresAt,
                        current = s.id == db.sessionId,
                    )
                }
                // The current one first, then by `last_seen_at`, newest first.
                .sortedWith(compareByDescending<SessionInfo> { it.current }.thenByDescending { it.lastSeenAt })
        }
    }

    /**
     * `DELETE /api/me/sessions/{id}`: this device's own session is a sign-out; another needs a fresh step-up, and `404`
     * when it is gone or not the viewer's.
     */
    override suspend fun deleteSession(id: String) {
        gate()
        synchronized(lock) {
            val v = viewer()
            if (id == db.sessionId) {
                audit("auth.logout", account = v.account)
                db = db.copy(sessions = db.sessions.filter { it.id != id }, viewer = null, sessionId = null, stepUpUntil = Instant.MIN)
                return@synchronized
            }
            if (db.sessions.none { it.id == id && it.person == v.id }) throw fail(404, "not_found", "no such session")
            viewer(stepUp = true)
            db = db.copy(sessions = db.sessions.filter { it.id != id })
            audit("auth.session.revoke", account = v.account, detail = mapOf("session" to id))
        }
    }

    /**
     * `POST /api/me/sessions/revoke` (step-up): every other session of the viewer ends, and this one stays. (The iOS
     * fake also gives this device a new id and token, which a client's transport keeps; here the fake has no transport,
     * and the real client's rotation is read by `HubClient`.)
     */
    override suspend fun revokeOtherSessions() {
        gate()
        synchronized(lock) {
            val v = viewer(stepUp = true)
            db = db.copy(sessions = db.sessions.filter { it.person != v.id || it.id == db.sessionId })
            audit("auth.sessions.revoke", account = v.account)
        }
    }

    /** The label as the hub builds it (`gk:docs/NATIVE.md`, "Kind and label"). */
    private fun label(s: MSession): String = when {
        s.client != null && s.platform != null -> "${s.client} on ${s.platform}"
        s.client != null -> s.client
        s.platform != null -> "${if (s.kind == SessionKind.App) "App" else "Browser"} on ${s.platform}"
        else -> if (s.kind == SessionKind.App) "App" else "Browser"
    }

    // Account

    override suspend fun account(): Account {
        gate()
        return synchronized(lock) {
            val v = viewer()
            val account = db.accounts.firstOrNull { it.id == v.account }
            val members = db.people.filter { it.account == v.account }.map { p ->
                Member(p.id, p.name, p.role, p.joinedAt, you = p.id == v.id, recovery = recoveryState(p, v))
            }
            val t = now()
            // Invites are the owners' business: a member sees the account but not its pending invites.
            val invites = if (v.role != Role.Owner) {
                emptyList()
            } else {
                db.invites
                    .filter { it.account == v.account && it.kind == InviteKind.Member && !it.used && it.expiresAt > t }
                    .map { InviteRow(it.id, it.name, it.expiresAt) }
            }
            val modules = visible(v.account)
                .map { it to switchOf(v.account, it.id) }
                .filter { (_, s) -> v.role == Role.Owner || (s.enabled && allows(s.access, v)) }
                .map { (m, s) ->
                    val module = accountModule(m, s)
                    // The owner reads who may use each module; a member never does. The tab carries the viewer's pin.
                    module.copy(
                        access = if (v.role == Role.Owner) s.access else null,
                        tab = module.tab?.let { tab ->
                            if (conditions.tabPins == TabPinMode.Unsupported) tab else tab.copy(pinned = isPinned(v, module.id))
                        },
                    )
                }
            // The family's colours as the hub gives them: by joining, the creator first, ties broken by id.
            val peopleColors = members.sortedWith(compareBy({ it.joinedAt }, { it.id }))
                .mapIndexed { i, m -> m.id to PeoplePalette.familyOrder[i % PeoplePalette.familyOrder.size] }
                .toMap()
            val selfDelete = if (conditions.selfDelete) selfDelete(v) else null
            Account(v.account, account?.name.orEmpty(), members, invites, modules, leaving(v), peopleColors, selfDelete)
        }
    }

    /**
     * What the hub says about [v] deleting their own account (the gatekeeper's `people.Service.Leave`): the superadmin
     * never, an owner while another owner of the family remains, a member always. The demo shows the whole flow, whatever
     * the rules.
     */
    private fun selfDelete(v: MPerson): SelfDelete = when {
        db.scenario == Scenario.Demo -> SelfDelete.Allowed
        v.superadmin -> SelfDelete.Superadmin
        v.role == Role.Owner && db.people.none { it.account == v.account && it.id != v.id && it.role == Role.Owner } ->
            SelfDelete.LastOwner
        else -> SelfDelete.Allowed
    }

    /**
     * `DELETE /api/me`, with the hub's order of checks: the session, the refusals, the step-up, the body. The person goes
     * with their passkeys, sessions, connections and own setups; the family stays.
     */
    override suspend fun deleteMe(confirm: String) {
        gate()
        synchronized(lock) {
            if (!conditions.selfDelete) throw fail(404, "not_found", "not found")
            val v = viewer()
            when (conditions.selfDeleteRefusal ?: selfDelete(v)) {
                SelfDelete.Allowed -> Unit
                SelfDelete.LastOwner ->
                    throw fail(409, "last_owner", "you are the last owner of the account: delete the account instead")
                SelfDelete.Superadmin -> throw fail(409, "superadmin", "the superadmin cannot delete their own account here")
            }
            viewer(stepUp = true)
            if (confirm != v.name) throw fail(400, "invalid", "confirm must equal your name")
            audit("account.member.leave", account = v.account, target = v.id, detail = mapOf("role" to v.role.wire), actorName = v.name)
            db = db.copy(
                people = db.people - v,
                grants = db.grants.filter { it.person != v.id },
                passkeys = db.passkeys.filter { it.person != v.id },
                sessions = db.sessions.filter { it.person != v.id },
                personal = db.personal.filter { it.person != v.id },
                notices = db.notices - v.id,
                viewer = null,
                sessionId = null,
                stepUpUntil = Instant.MIN,
            )
        }
    }

    /** `DELETE /api/account/invites/{id}` (owner): a member or owner invite of the viewer's account goes, as the hub's `RevokeInvite` finds it: by id and kind. */
    override suspend fun deleteInvite(id: String) {
        gate()
        synchronized(lock) {
            val v = viewer(owner = true)
            val invite = db.invites.firstOrNull {
                it.id == id && it.account == v.account && it.kind in OPEN_INVITE_KINDS
            } ?: throw fail(404, "not_found", "no such invite")
            db = db.copy(invites = db.invites - invite)
            audit("account.invite.revoke", account = v.account, target = invite.name)
        }
    }

    override suspend fun createInvite(name: String): CreatedLink {
        gate()
        return synchronized(lock) {
            val v = viewer(owner = true, stepUp = true)
            val trimmed = name.trim()
            if (trimmed.isEmpty()) throw fail(400, "invalid", "name is required")
            val t = now()
            val invite = MInvite(
                id = newId("inv"), token = newToken(), kind = InviteKind.Member, account = v.account, name = trimmed,
                createdAt = t, expiresAt = t.plus(LINK_LIFETIME), createdBy = v.id,
            )
            db = db.copy(invites = db.invites + invite)
            audit("account.invite.create", account = v.account, target = trimmed)
            CreatedLink(invite.id, joinUrl(invite.token), invite.expiresAt)
        }
    }

    /** `DELETE /api/account/members/{id}` (owner, step-up): the person, their keys, sessions and grants go. */
    override suspend fun removeMember(id: String) {
        gate()
        synchronized(lock) {
            val v = viewer(owner = true, stepUp = true)
            if (id == v.id) throw fail(400, "invalid", "you cannot remove yourself")
            val person = db.people.firstOrNull { it.id == id && it.account == v.account }
                ?: throw fail(404, "not_found", "no such member")
            db = db.copy(
                people = db.people - person,
                grants = db.grants.filter { it.person != person.id },
                passkeys = db.passkeys.filter { it.person != person.id },
                sessions = db.sessions.filter { it.person != person.id },
                notices = db.notices - person.id,
            )
            audit("account.member.remove", account = v.account, target = person.name)
        }
    }

    override suspend fun createMemberRecovery(personId: String): CreatedRecoveryLink {
        gate()
        return synchronized(lock) {
            val v = viewer(owner = true, stepUp = true)
            val target = db.people.firstOrNull { it.id == personId && it.account == v.account }
                ?: throw fail(404, "not_found", "no such member")
            issueRecovery(v, target)
        }
    }

    override suspend fun deleteMemberRecovery(personId: String) {
        gate()
        synchronized(lock) {
            val v = viewer(owner = true)
            val target = db.people.firstOrNull { it.id == personId && it.account == v.account }
                ?: throw fail(404, "not_found", "no such member")
            withdrawRecovery(v, target)
        }
    }

    override suspend fun createOwnerRecovery(personId: String): CreatedRecoveryLink {
        gate()
        return synchronized(lock) {
            val v = viewer(stepUp = true)
            if (!v.superadmin) throw fail(403, "forbidden", "the hub's administrator only")
            val target = db.people.firstOrNull { it.id == personId && it.role == Role.Owner }
                ?: throw fail(404, "not_found", "no such owner")
            issueRecovery(v, target)
        }
    }

    override suspend fun deleteOwnerRecovery(personId: String) {
        gate()
        synchronized(lock) {
            val v = viewer()
            if (!v.superadmin) throw fail(403, "forbidden", "the hub's administrator only")
            val target = db.people.firstOrNull { it.id == personId && it.role == Role.Owner }
                ?: throw fail(404, "not_found", "no such owner")
            withdrawRecovery(v, target)
        }
    }

    /** A new recovery link replaces any live one of the person (`MayRecover` first, as the hub's route checks it). */
    private fun issueRecovery(issuer: MPerson, target: MPerson): CreatedRecoveryLink {
        if (!mayRecover(issuer, target)) throw fail(403, "recovery_refused", "you may not recover this person")
        val t = now()
        val invite = MInvite(
            id = newId("inv"), token = newToken(), kind = InviteKind.Recovery, account = target.account,
            name = target.name, createdAt = t, expiresAt = t.plus(LINK_LIFETIME), personId = target.id,
            createdBy = issuer.id,
        )
        db = db.copy(
            invites = db.invites.map {
                if (it.kind == InviteKind.Recovery && it.personId == target.id) it.copy(used = true) else it
            } + invite,
        )
        audit("account.recovery.create", account = target.account, target = target.id, detail = mapOf("invite" to invite.id))
        return CreatedRecoveryLink(invite.id, joinUrl(invite.token), invite.expiresAt, PersonRef(target.id, target.name))
    }

    private fun withdrawRecovery(issuer: MPerson, target: MPerson) {
        val t = now()
        val index = db.invites.indexOfLast {
            it.kind == InviteKind.Recovery && it.personId == target.id && !it.used && it.expiresAt > t
        }
        if (index < 0 || !(db.invites[index].createdBy == issuer.id || mayRecover(issuer, target))) {
            throw fail(404, "not_found", "no live recovery link")
        }
        val withdrawn = db.invites[index]
        db = db.copy(invites = db.invites.mapIndexed { i, inv -> if (i == index) inv.copy(used = true) else inv })
        audit("account.recovery.revoke", account = target.account, target = target.id, detail = mapOf("invite" to withdrawn.id))
    }

    private fun joinUrl(token: String): String = "$origin/join#t=$token"

    /**
     * `GET /api/account/audit`: an owner reads the family's log, a member what they did or what was done to them, and no
     * one else's address.
     */
    override suspend fun accountAudit(before: String?, limit: Int): List<AuditEntry> {
        gate()
        return synchronized(lock) {
            val v = viewer()
            val family = db.audit.filter { it.account == v.account }
            if (v.role == Role.Owner) {
                page(family, before, limit)
            } else {
                val own = family.filter { it.actor == v.id || it.target == v.id }.map { if (it.actor == v.id) it else it.copy(ip = null) }
                page(own, before, limit)
            }
        }
    }

    /** `GET /api/admin/audit` (the superadmin): the entries of no family. */
    override suspend fun adminAudit(before: String?, limit: Int): List<AuditEntry> {
        gate()
        return synchronized(lock) {
            val v = viewer()
            if (!v.superadmin) throw fail(403, "forbidden", "superadmin only")
            page(db.audit.filter { it.account == null }, before, limit)
        }
    }

    /** [limit] entries (50 when it is not positive) after [before], newest first: the log's paging by id. */
    private fun page(list: List<MAudit>, before: String?, limit: Int): List<AuditEntry> {
        val sorted = list.sortedByDescending { it.id }
        val from = if (before == null) 0 else sorted.indexOfFirst { it.id < before }.let { if (it < 0) sorted.size else it }
        return sorted.drop(from).take(if (limit > 0) limit else DEFAULT_AUDIT_LIMIT).map { e ->
            val name = e.actorName ?: e.actor?.let { actor -> db.people.firstOrNull { it.id == actor }?.name }
            AuditEntry(e.id, e.at, e.action, e.actor, name, e.target, e.detail, e.ip)
        }
    }

    /**
     * `DELETE /api/account` (owner, step-up): the name must be typed as it is. A module that fails is named in a `502
     * upstream` and the family stays; a switch of a module that is not installed any more says `not_deployed`, as the
     * hub does when a module cannot be asked to erase its data.
     */
    override suspend fun deleteAccount(confirm: String) {
        gate()
        synchronized(lock) {
            val v = viewer(owner = true, stepUp = true)
            val account = db.accounts.firstOrNull { it.id == v.account }
            if (account == null || confirm != account.name) throw fail(400, "invalid", "confirm must equal the account name")
            db.failDeleteOnce?.let { module ->
                db = db.copy(failDeleteOnce = null)
                throw HubError(HubErrorCode.Upstream, 502, "a module did not erase the account", module = module)
            }
            db.switches.firstOrNull { s -> s.account == account.id && db.modules.none { it.id == s.module } }?.let { kept ->
                throw HubError(
                    HubErrorCode.Upstream, 502, "a module is not installed and may hold the family data",
                    module = kept.module, reason = "not_deployed",
                )
            }
            val people = db.people.filter { it.account == account.id }.map { it.id }.toSet()
            db = db.copy(
                accounts = db.accounts - account,
                people = db.people.filter { it.id !in people },
                passkeys = db.passkeys.filter { it.person !in people },
                sessions = db.sessions.filter { it.person !in people },
                grants = db.grants.filter { it.account != account.id },
                switches = db.switches.filter { it.account != account.id },
                invites = db.invites.filter { it.account != account.id },
                notices = db.notices - people,
                audit = db.audit.filter { it.account != account.id },
                viewer = null,
                sessionId = null,
                stepUpUntil = Instant.MIN,
            )
            audit("account.delete", target = account.id)
        }
    }

    override suspend fun connections(): List<AccountConnection> {
        gate()
        return synchronized(lock) {
            val v = viewer()
            db.grants.filter { it.account == v.account && (v.role == Role.Owner || it.person == v.id) }.map { g ->
                AccountConnection(
                    id = g.grantId,
                    resource = ResourceRef(g.module),
                    assistant = g.assistant,
                    clientName = g.clientName,
                    label = null,
                    person = PersonRef(g.person, db.people.firstOrNull { it.id == g.person }?.name.orEmpty()),
                    createdAt = g.createdAt,
                    lastUsedAt = g.lastUsedAt,
                )
            }
        }
    }

    override suspend fun revokeConnection(id: String) {
        gate()
        synchronized(lock) {
            val v = viewer(stepUp = conditions.revokeNeedsStepUp)
            val grant = db.grants.firstOrNull { it.grantId == id && it.account == v.account }
                ?: throw fail(404, "not_found", "no such connection")
            if (grant.person != v.id && v.role != Role.Owner) throw fail(403, "forbidden", "not yours")
            db = db.copy(grants = db.grants - grant)
            audit("oauth.grant.revoke", account = v.account, target = grant.module)
        }
    }

    // The "all in one" connector (`FakeHubBundle.swift`), by the hub's rules (`fh:internal/bundle/selection.go`)

    /** A service the person may have in their bundle: running, on and open to them. [configured]: its setup is finished. */
    private class BundleCandidate(val module: MModule, val configured: Boolean)

    private fun bundleCandidates(v: MPerson): List<BundleCandidate> = visible(v.account)
        .filter { it.state == ModuleState.Running && switchOf(v.account, it.id).enabled && reachable(v, it) }
        .map { m ->
            val personal = m.manifest.setupScope == SetupScope.Person
            BundleCandidate(m, if (personal) connected(v, m.id) else configured(m, switchOf(v.account, m.id)))
        }
        .sortedBy { it.module.id }

    /**
     * The person's card. A service whose setup is not finished shows only when they ticked it before; a card that was
     * never saved has everything on it ticked; what came after the last save is new and unticked.
     */
    private fun bundleCard(v: MPerson): BundleCard {
        val choice = db.bundleChoices[v.id]
        val rows = bundleCandidates(v).mapNotNull { c ->
            val id = c.module.id
            val ticked = choice?.ticked?.contains(id) ?: c.configured
            if (!ticked && !c.configured) return@mapNotNull null
            BundleModule(
                id = id,
                name = c.module.manifest.name,
                selected = ticked,
                new = choice != null && id !in choice.seen,
                needsSetup = choice != null && ticked && !c.configured,
            )
        }
        return BundleCard(BundleCard.FALLBACK_NAME, "$origin/mcp/${BundleCard.RESOURCE_ID}", saved = choice != null, modules = rows)
    }

    override suspend fun bundle(): BundleCard {
        gate()
        return synchronized(lock) {
            val v = viewer()
            if (!conditions.bundle) throw fail(404, "not_found", "no such route")
            bundleCard(v)
        }
    }

    override suspend fun setBundle(modules: List<String>): BundleCard {
        gate()
        return synchronized(lock) {
            val v = viewer()
            if (!conditions.bundle) throw fail(404, "not_found", "no such route")
            val card = bundleCard(v)
            val shown = card.modules.map { it.id }
            if (!shown.containsAll(modules)) throw fail(400, "invalid", "not a service you can put in the bundle")
            val added = (modules - card.selectedIds.toSet()).distinct().sorted()
            val removed = card.selectedIds - modules.toSet()
            // Only a change that adds a service asks for a fresh step-up.
            if (added.isNotEmpty()) viewer(stepUp = true)
            // A tick of a service that is not on the card now stays, and it is not new when it comes back.
            val kept = db.bundleChoices[v.id]?.ticked.orEmpty() - shown.toSet()
            db = db.copy(
                bundleChoices = db.bundleChoices + (v.id to MBundleChoice(modules.distinct() + kept, shown + kept)),
                bundleWrites = db.bundleWrites + modules.joinToString(","),
            )
            if (added.isNotEmpty() || removed.isNotEmpty()) {
                val detail = buildMap {
                    if (added.isNotEmpty()) put("added", added.joinToString(","))
                    if (removed.isNotEmpty()) put("removed", removed.joinToString(","))
                }
                audit("bundle.update", account = v.account, target = v.id, detail = detail)
            }
            bundleCard(v)
        }
    }

    /** Every write of the "all in one" card the hub saved so far, oldest first: the ticked ids joined by ",". */
    fun receivedBundleWrites(): List<String> = synchronized(lock) { db.bundleWrites }

    /** Sets what the viewer saved on their "all in one" card: the [ticked] ids, and the [new] ones they have not seen yet. */
    fun saveBundle(ticked: List<String>, new: List<String> = emptyList()) = synchronized(lock) {
        val v = viewer()
        val seen = bundleCandidates(v).map { it.module.id } - new.toSet()
        db = db.copy(bundleChoices = db.bundleChoices + (v.id to MBundleChoice(ticked, seen)))
    }

    /**
     * Connects [assistant] ("chatgpt", "claude") to a module, or to the bundle ([BundleCard.RESOURCE_ID]), for a person
     * of the viewer's family; the viewer when null.
     */
    fun addConnection(module: String, assistant: String, person: String? = null) = synchronized(lock) {
        val v = viewer()
        val grant = MGrant(
            newId("grt"), v.account, person ?: v.id, module, assistant, if (assistant == "claude") "Claude" else "ChatGPT",
            createdAt = now().minus(Duration.ofDays(1)), lastUsedAt = now().minus(Duration.ofHours(3)),
        )
        db = db.copy(grants = db.grants + grant)
    }

    /** Ends the viewer's connections to single services; the one to the bundle stays. */
    fun removeSeparateConnections() = synchronized(lock) {
        val v = viewer()
        db = db.copy(grants = db.grants.filterNot { it.person == v.id && it.module != BundleCard.RESOURCE_ID })
    }

    private fun visible(account: String): List<MModule> =
        db.modules.filter { it.visibleToAll || account in it.visibleTo }

    /** The account's switch of a module; one that was never set is off (the hub creates it on first read). */
    private fun switchOf(account: String, module: String): MSwitch =
        db.switches.firstOrNull { it.account == account && it.module == module }
            ?: MSwitch(account, module, enabled = false, set = emptyMap(), healthy = true)

    private fun configured(m: MModule, s: MSwitch): Boolean =
        m.manifest.requiredSetup.all { s.set[it] == true } && s.error == null

    /** Changes the account's switch of a module, making it first if the hub never had one. */
    private fun updateSwitch(account: String, module: String, change: (MSwitch) -> MSwitch) {
        val current = switchOf(account, module)
        val next = change(current)
        db = db.copy(
            switches = if (db.switches.any { it.account == account && it.module == module }) {
                db.switches.map { if (it.account == account && it.module == module) next else it }
            } else {
                db.switches + next
            },
        )
    }

    private fun accountModule(m: MModule, s: MSwitch): AccountModule = AccountModule(
        id = m.id,
        name = m.manifest.name,
        description = m.manifest.description,
        enabled = s.enabled,
        configured = configured(m, s),
        healthy = s.healthy && m.state == ModuleState.Running,
        mcpUrl = "$origin/mcp/${m.id}",
        setupScope = m.manifest.setupScope,
        setupSteps = m.manifest.setupSteps,
        setupErrors = m.manifest.setupErrors,
        // A tab is for the people who see the module among the family's services: on only.
        tab = if (s.enabled) tabOf(m.id) else null,
        hasSetup = m.manifest.setup.isNotEmpty(),
    )

    private fun allows(access: ModuleAccess, person: MPerson): Boolean =
        person.role == Role.Owner || access.mode == ModuleAccess.Mode.All || person.id in access.people

    // The family's modules

    /** The module the viewer's family sees, for a route that is a 404 for everything else. */
    private fun visibleModule(v: MPerson, id: String): MModule =
        visible(v.account).firstOrNull { it.id == id } ?: throw fail(404, "not_found", "no such module")

    /**
     * The module as the hub answers a person for it: the family sees it, and the person has not been left out of it.
     * An owner is never left out.
     */
    private fun reachable(v: MPerson, m: MModule): Boolean =
        (m.visibleToAll || v.account in m.visibleTo) && allows(switchOf(v.account, m.id).access, v)

    override suspend fun setModuleEnabled(id: String, enabled: Boolean) {
        gate()
        synchronized(lock) {
            val v = viewer(owner = true, stepUp = true)
            visibleModule(v, id)
            updateSwitch(v.account, id) { it.copy(enabled = enabled) }
            audit(if (enabled) "module.enable" else "module.disable", account = v.account, target = id)
        }
    }

    /** Whether the person pinned the module's tab; a pin never set follows [Conditions.tabPins]. */
    private fun isPinned(v: MPerson, module: String): Boolean =
        db.pins["${v.id} $module"]
            ?: (conditions.tabPins == TabPinMode.StartsOn && catalog.pinnedByDefault?.contains(module) != false)

    /**
     * `PUT /api/me/tabs/{id}`: only for a module the person can see, that is on, that has a tab and that the person
     * is not left out of. Everything else is a 404, as is the whole route on a hub without pins.
     */
    override suspend fun setTabPin(moduleId: String, pinned: Boolean) {
        gate()
        synchronized(lock) {
            val v = viewer()
            if (conditions.tabPins == TabPinMode.Unsupported) throw fail(404, "not_found", "no such route")
            val m = db.modules.firstOrNull { it.id == moduleId && reachable(v, it) }
            if (m == null || !switchOf(v.account, moduleId).enabled || tabOf(moduleId) == null) {
                throw fail(404, "not_found", "no such module")
            }
            db = db.copy(pins = db.pins + ("${v.id} $moduleId" to pinned))
        }
    }

    /** The modules the viewer sees among the family's services that declare a tab, switched on and not left out. */
    private fun pinnable(v: MPerson): List<MModule> = db.modules.filter {
        tabOf(it.id) != null && reachable(v, it) && switchOf(v.account, it.id).enabled
    }

    override suspend fun tabPins(): List<TabPin> {
        gate()
        return synchronized(lock) {
            val v = viewer()
            if (conditions.tabPins == TabPinMode.Unsupported) throw fail(404, "not_found", "not found")
            pinnable(v).map { TabPin(it.id, it.manifest.name, isPinned(v, it.id)) }
        }
    }

    /** The module whose tab the viewer may open; otherwise the hub's answer: 404, 403 `module_off`, 502 `upstream`. */
    private fun tabModule(v: MPerson, id: String): MModule {
        val m = db.modules.firstOrNull { it.id == id && reachable(v, it) }
        if (m == null || tabOf(id) == null) throw fail(404, "not_found", "no such tab")
        val s = switchOf(v.account, id)
        if (!s.enabled) throw fail(403, "module_off", "the module is off for the family")
        if (m.state != ModuleState.Running || !s.healthy) {
            throw HubError(HubErrorCode.Upstream, 502, "the module did not answer", module = id, reason = "tab")
        }
        return m
    }

    /** A module's tab in the account; null for a module that declares none. */
    private fun tabOf(id: String): ModuleTab? = if (elementsOf(id) != null) catalog.elements.tab else catalog.tabs[id]

    /** What the browser sample has when [module]'s tab is it; null for any other module. */
    private fun elementsOf(module: String): MElements? = db.push.elements?.takeIf { it.module == module }

    /** The tasks of the people-and-pages sample ([FakeTasks]) when [module]'s tab is it; null for any other module. */
    private fun tasksOf(module: String): List<MTask>? = db.push.tasks.takeIf { module == db.push.tasksModule }

    private fun setTasks(tasks: List<MTask>) {
        db = db.copy(push = db.push.copy(tasks = tasks))
    }

    /** The school diary's tab becomes the people-and-pages sample, with its "+" and its form ([FakeTasks]). */
    fun offerPeoplePages() = synchronized(lock) { setTasks(FakeTasks.SAMPLE_TASKS) }

    /** What the browser sample shows at first (`FakeHub.ElementsSample` on iOS). */
    enum class ElementsSample {
        /** A session runs, and the assistant waits for the person: the attention card. */
        Handoff,

        /** A session runs; nothing waits. */
        Running,

        /** No session, no files, no sites, and the vault is not connected. */
        Empty,
    }

    /**
     * The school diary's tab becomes the browser [sample], its label and icon too: the tab elements of family-hub v1.18.0
     * ([FakeElements]).
     */
    fun offerTabElements(sample: ElementsSample) = synchronized(lock) {
        db = db.copy(push = db.push.copy(elements = catalog.elements.start("school", sample)))
    }

    /**
     * The sample of the sessions admin (`offerWorkers` of the iOS FakeHub): [module] declares workers, with three
     * sessions of two families (one held, one stopping), or with none.
     */
    fun offerWorkers(running: Boolean, module: String = "school") = synchronized(lock) {
        db = db.copy(push = db.push.copy(workers = MWorkers.sample(module, running, now())))
    }

    /** The worker stops the fake hub received, oldest first. */
    fun stoppedWorkers(): List<String> = synchronized(lock) { db.push.stoppedWorkers }

    /** A test takes a session away, as when the module deleted its worker. */
    fun dropWorker(id: String) = synchronized(lock) {
        val w = db.push.workers ?: return@synchronized
        db = db.copy(push = db.push.copy(workers = w.copy(workers = w.workers.filter { it.id != id })))
    }

    private fun workersOf(moduleId: String): MWorkers =
        db.push.workers?.takeIf { w -> w.module == moduleId && db.modules.any { it.id == moduleId } }
            ?: throw fail(404, "not_found", "the module declares no workers")

    override suspend fun adminWorkers(moduleId: String): AdminWorkers {
        gate()
        return synchronized(lock) {
            viewer(superadmin = true)
            workersOf(moduleId).view()
        }
    }

    override suspend fun setWorkerLimit(moduleId: String, limit: Int): AdminWorkers {
        gate()
        return synchronized(lock) {
            viewer(superadmin = true, stepUp = true)
            val w = workersOf(moduleId)
            if (limit !in 1..w.max) throw fail(400, "invalid", "the limit must be 1 to ${w.max}")
            val next = w.copy(limit = limit)
            db = db.copy(push = db.push.copy(workers = next))
            audit("module.workers.limit", target = moduleId)
            next.view()
        }
    }

    override suspend fun stopWorker(moduleId: String, id: String) {
        gate()
        synchronized(lock) {
            viewer(superadmin = true, stepUp = true)
            val w = workersOf(moduleId)
            if (w.workers.none { it.id == id }) throw fail(404, "not_found", "no such worker")
            val next = w.copy(workers = w.workers.map { if (it.id == id) it.copy(state = WorkerState.Stopping) else it })
            db = db.copy(push = db.push.copy(workers = next, stoppedWorkers = db.push.stoppedWorkers + id))
            audit("module.worker.stop", target = moduleId)
        }
    }

    private fun tabSections(v: MPerson, id: String): List<TabSection> =
        tasksOf(id)?.let(catalog.tasks::sections) ?: db.push.tabs["${v.id} $id"] ?: catalog.tabSections(id, now()).also {
            db = db.copy(push = db.push.copy(tabs = db.push.tabs + ("${v.id} $id" to it)))
        }

    private fun docActions(module: String): List<TabAction> = db.push.docActions[module]
        ?: tasksOf(module)?.let { listOf(catalog.tasks.addAction) }
        ?: catalog.docActions[module].orEmpty()

    private fun tabDocument(v: MPerson, id: String) = elementsOf(id)?.let { catalog.elements.document(it, origin, now()) } ?: TabDocument(
        sections = tabSections(v, id),
        empty = catalog.tabEmpty,
        refreshAfter = 300,
        actions = docActions(id),
    )

    override suspend fun tab(moduleId: String, language: String): TabDocument {
        gate()
        return synchronized(lock) {
            val v = viewer()
            tabModule(v, moduleId)
            tabDocument(v, moduleId)
        }
    }

    override suspend fun tabPage(moduleId: String, language: String, section: String, row: String): TabPage {
        gate()
        return synchronized(lock) {
            val v = viewer()
            if (!conditions.tabPages) throw fail(404, "not_found", "no such route")
            tabModule(v, moduleId)
            elementsOf(moduleId)?.let {
                return@synchronized catalog.elements.page(it, section, row) ?: throw fail(404, "gone", catalog.words.documentGone)
            }
            val shown = tabSections(v, moduleId).firstOrNull { it.id == section }?.rows?.firstOrNull { it.id == row && it.page }
            val task = tasksOf(moduleId)?.firstOrNull { it.id == row }
            val page = if (task != null) catalog.tasks.page(task) else catalog.tabPage(moduleId, section, row, now())
            page?.takeIf { shown != null } ?: throw fail(404, "gone", catalog.words.documentGone)
        }
    }

    // Live screens of the browser sample ([FakeLive.kt])

    /** The live sessions the fake module made, by id. */
    private val lives = mutableMapOf<String, FakeLiveSession>()

    /** The session of the browser sample; null for an id it never made. */
    private fun liveSession(id: String): FakeLiveSession? = lives[id] ?: when (id) {
        LIVE_HANDOFF -> FakeLiveSession(catalog.elements.handoffWords, FakeLiveScript.Control, livePainter) {
            // The person is done: the assistant goes on, and its request leaves the tab.
            synchronized(lock) { db = db.copy(push = db.push.copy(elements = db.push.elements?.copy(waiting = false))) }
        }
        LIVE_WATCH -> FakeLiveSession(title = "", FakeLiveScript.Watch(), livePainter) {}
        else -> null
    }?.also { lives[id] = it }

    /** After the upgrade a refusal is a close code: a module off or hidden is 4003, a session the module never made 4004. */
    override suspend fun openLive(moduleId: String, session: String): LiveConnection {
        gate()
        val live = synchronized(lock) {
            val v = viewer()
            if (!conditions.live || LiveWire.viewerPath(moduleId, session) == null) throw fail(404, "not_found", "no such route")
            val m = db.modules.firstOrNull { it.id == moduleId }
            when {
                m == null || !reachable(v, m) || !switchOf(v.account, moduleId).enabled -> return FakeLiveSession.closedConnection(LiveClose(LiveClose.ACCESS))
                elementsOf(moduleId) == null -> return FakeLiveSession.closedConnection(LiveClose(LiveClose.UNKNOWN))
                else -> liveSession(session) ?: return FakeLiveSession.closedConnection(LiveClose(LiveClose.UNKNOWN))
            }
        }
        return live.open()
    }

    /** How the fake module answers the viewers of [session] from now on. */
    fun setLiveScript(script: FakeLiveScript, session: String = LIVE_HANDOFF) =
        synchronized(lock) { liveSession(session)!! }.let { it.script = script }

    /** What the viewers of [session] sent, in order. */
    fun liveInputs(session: String = LIVE_HANDOFF): List<LiveInput> = synchronized(lock) { liveSession(session)!! }.inputs

    /** The upgrades of [session] that happened. */
    fun liveOpens(session: String = LIVE_HANDOFF): Int = synchronized(lock) { liveSession(session)!! }.opens

    /** What the page of [session] shows now. */
    fun livePage(session: String = LIVE_HANDOFF): FakePage = synchronized(lock) { liveSession(session)!! }.page

    /** The module says [message] to the viewer of [session] now. */
    fun liveSays(message: LiveMessage, session: String = LIVE_HANDOFF) = synchronized(lock) { liveSession(session)!! }.say(message)

    /** Closes the viewer of [session] with [close], after the module's last [state]. */
    fun endLive(close: LiveClose, state: LiveModuleState? = null, session: String = LIVE_HANDOFF) =
        synchronized(lock) { liveSession(session)!! }.end(close, state)

    override suspend fun tabAction(moduleId: String, language: String, request: TabActionRequest): TabActionResult {
        gate()
        return synchronized(lock) {
            val v = viewer()
            db = db.copy(push = db.push.copy(tabActions = db.push.tabActions + request))
            tabModule(v, moduleId)
            fun refuse(message: String) = HubError(HubErrorCode.ActionRefused, 422, message)
            elementsOf(moduleId)?.let { state ->
                val actions = catalog.elements.document(state, origin, now()).sections.firstOrNull { it.id == request.section }
                    ?.rows?.firstOrNull { it.id == request.row }?.actions.orEmpty()
                val action = actions.firstOrNull { it.id == request.action } ?: throw refuse(catalog.words.documentGone)
                // An app that predates the actions the apps run posts them: the module asks for an update.
                if (action.kind != null) throw refuse("This needs a newer app: update it.")
                val (changed, result) = catalog.elements.act(state, request.row, request.action) ?: throw refuse(catalog.words.unavailable)
                db = db.copy(push = db.push.copy(elements = changed))
                return@synchronized result.copy(document = tabDocument(v, moduleId))
            }
            if (request.section.isEmpty() && request.row.isEmpty()) return@synchronized documentAction(v, moduleId, request.action)
            tasksOf(moduleId)?.let { tasks ->
                val task = tasks.firstOrNull { it.id == request.row && it.section == request.section }
                if (task == null || catalog.tasks.offered(task).none { it.id == request.action }) throw refuse(catalog.words.documentGone)
                val (changed, said) = catalog.tasks.act(tasks, task.id, request.action) ?: throw refuse(catalog.words.unavailable)
                setTasks(changed)
                return@synchronized TabActionResult(tabDocument(v, moduleId), said)
            }
            val sections = tabSections(v, moduleId).toMutableList()
            val si = sections.indexOfFirst { it.id == request.section }
            val ri = if (si < 0) -1 else sections[si].rows.indexOfFirst { it.id == request.row }
            if (ri < 0 || sections[si].rows[ri].actions.none { it.id == request.action }) {
                throw refuse(catalog.words.gone)
            }
            val rows = sections[si].rows.toMutableList()
            val toast: String
            when (request.action) {
                "read" -> {
                    rows[ri] = rows[ri].copy(badge = null, actions = rows[ri].actions.filter { it.id != "read" })
                    toast = catalog.words.marked
                }
                "delete" -> {
                    rows.removeAt(ri)
                    toast = catalog.words.deleted
                }
                // The demo's reminders, shopping list and vault; the web mocks' modules declare neither.
                "done" -> {
                    rows.removeAt(ri)
                    toast = catalog.words.done
                }
                "reset" -> toast = catalog.words.done
                // The saved login's bundle goes to the person's phone in a confirmation, as a vault module would ask.
                "log_in" -> {
                    val id = askConfirm(moduleId, v.id, request.row) ?: throw refuse("No phone can confirm it.")
                    return@synchronized TabActionResult(tabDocument(v, moduleId), "Approve it on your phone", confirm = id)
                }
                else -> throw refuse(catalog.words.unavailable)
            }
            sections[si] = sections[si].copy(rows = rows)
            db = db.copy(push = db.push.copy(tabs = db.push.tabs + ("${v.id} $moduleId" to sections)))
            TabActionResult(tabDocument(v, moduleId), toast)
        }
    }

    /** A document action that is posted (one with a form is opened, never posted: an old app's post is refused). */
    private fun documentAction(v: MPerson, moduleId: String, action: String): TabActionResult {
        fun refuse(message: String) = HubError(HubErrorCode.ActionRefused, 422, message)
        val found = docActions(moduleId).firstOrNull { it.id == action } ?: throw refuse(catalog.words.documentGone)
        if (found.form != null) throw refuse("This opens a form: update the app.")
        return when (action) {
            "read_all" -> {
                val sections = tabSections(v, moduleId).map { s ->
                    s.copy(
                        rows = s.rows.map { r ->
                            if (r.actions.any { it.id == "read" }) r.copy(badge = null, actions = r.actions.filter { it.id != "read" }) else r
                        },
                    )
                }
                db = db.copy(push = db.push.copy(tabs = db.push.tabs + ("${v.id} $moduleId" to sections)))
                TabActionResult(tabDocument(v, moduleId), "All read")
            }
            else -> throw refuse("This action is not in the demo.")
        }
    }

    // Forms (`FakeHubForms.swift`); the forms themselves are [FakeForms].

    /** A form that reached the hub. */
    data class FormPost(val form: String, val request: FormRequest)

    override suspend fun form(moduleId: String, formId: String, language: String, opener: TabActionRequest): ModuleForm {
        gate()
        return synchronized(lock) {
            val v = viewer()
            var form = declaredForm(v, moduleId, formId, opener)
            // The module's state: the key while the form has a field sealed to it, the prefill of the row being edited.
            if (form.fields.any { it.type == SetupFieldType.Sealed && !it.sealsToDevice }) {
                form = form.copy(key = FakeData.sealKey.copy(kid = db.push.formKid))
            }
            if (formId == FakeForms.NOTE && opener.row.isNotEmpty()) {
                val row = tabSections(v, moduleId).firstOrNull { it.id == opener.section }?.rows?.firstOrNull { it.id == opener.row }
                    ?: throw formRefused("This note is gone.")
                form = form.copy(
                    fields = form.fields.map {
                        when (it.key) {
                            "text" -> it.copy(value = row.title)
                            "when" -> it.copy(value = row.subtitle)
                            else -> it
                        }
                    },
                )
            }
            if (formId == FakeForms.LOGIN) {
                form = form.copy(
                    notice = "Only the diary service can read the password.",
                    fields = form.fields.map { if (it.key == "site") it.copy(value = "https://school.example.org") else it },
                )
            }
            if (formId == FakeForms.SAVE) form = form.copy(notice = "Only your phone can open the password.")
            if (formId == FakeForms.EDIT) {
                val saved = db.push.logins["${v.id} ${opener.row}"] ?: throw formRefused("This is no longer there: reload the tab.")
                form = offered(form, saved, v)
            }
            // The hub's own, also for a person whose phones have no keys.
            if (form.sealsToDevice && form.device == null) form = form.copy(device = FormDevice(agreeKids(v.id)))
            form
        }
    }

    override suspend fun submitForm(moduleId: String, formId: String, language: String, request: FormRequest): TabActionResult {
        gate()
        return synchronized(lock) {
            val v = viewer()
            db = db.copy(push = db.push.copy(formPosts = db.push.formPosts + FormPost(formId, request)))
            val form = declaredForm(v, moduleId, formId, request.opener)
            // The hub's checks, before the module hears of it.
            for ((key, value) in request.values) {
                val field = form.fields.firstOrNull { it.key == key } ?: throw fail(400, "invalid", "$key is not a field of this form")
                val limit = if (field.type == SetupFieldType.Textarea) MAX_TEXTAREA_BYTES else MAX_VALUE_BYTES
                if (value.toByteArray(Charsets.UTF_8).size > limit) throw fail(400, "invalid", "$key is too long")
                if (field.sealsToDevice) throw fail(400, "invalid", "the value of $key is sealed to the device: send it in the bundle only")
                if (field.type == SetupFieldType.Sealed && !isSealedForm(value)) {
                    throw fail(400, "invalid", "the value of $key must be sealed on the device")
                }
                checkNewField(field, value)
                if (field.type == SetupFieldType.Datetime && value.isNotEmpty() && FormDatetime.parse(value) == null) {
                    throw fail(400, "invalid", "$key is not a date-time with its offset")
                }
            }
            request.bundle?.takeIf { it.isNotEmpty() }?.let { bundle ->
                bundleProblem(v, form, bundle, request.values)?.let { throw fail(400, "invalid", it) }
            }
            val values = request.values
            when (formId) {
                FakeForms.SAVE, FakeForms.EDIT -> saveLogin(v, moduleId, form, request)
                FakeForms.NOTE -> saveNote(v, moduleId, values, request.opener)
                FakeTasks.FORM -> try {
                    val (saved, said) = catalog.tasks.save(tasksOf(moduleId).orEmpty(), request.opener.row, values, now())
                    setTasks(saved)
                    TabActionResult(tabDocument(v, moduleId), said)
                } catch (e: FakeTasks.Refused) {
                    throw formRefused(e.message, e.field)
                }
                FakeForms.LOGIN -> {
                    if (values["site"]?.startsWith("https://") != true) throw formRefused("That is not a web address.", "site")
                    if (values["login"].isNullOrEmpty()) throw formRefused("Enter the login.", "login")
                    val password = values["password"]
                    if (password.isNullOrEmpty()) throw formRefused("Enter the password.", "password")
                    if (password.split('.')[2] != db.push.formKid) {
                        throw formRefused("The form expired. Send it again.", "password", "key_expired")
                    }
                    TabActionResult(tabDocument(v, moduleId), "Login saved")
                }
                else -> throw formRefused("This form is not in the demo.")
            }
        }
    }

    // Fields sealed to the device (docs/CONTRACT.md, "Sealed to the device" and "Sealed prefill")

    /** How the fake module offers a saved login's bundle with its "Edit" form. */
    enum class PrefillOffer {
        /** The bundle the phone sealed, with the text it was sealed with: the phone fills the form. */
        REAL,

        /** The alias prefilled differs from the bound one: a rename that kept the old bundle. */
        MISMATCH,

        /** A bundle another of the person's phones sealed. */
        OTHER,

        /** A bundle sealed to a key no device holds now. */
        GONE,

        /** Sealed to this phone's public key, but signed by someone else. */
        FORGED,

        /** No bundle at all: an older module. */
        NONE,
    }

    /**
     * The school diary's second document action is "Save a login" (a form whose password is sealed to the device) instead of
     * "Portal login". The module keeps the bundle as it came on a row of its "Logins", whose "Log in" asks a confirmation
     * that opens it and whose "Edit" offers it again ([offerPrefill]).
     */
    fun offerSavedLogins() =
        setDocActions("school", catalog.docActions["school"].orEmpty().take(1) + FakeForms.saveLogin)

    /** How "Edit" of a saved login offers its bundle from now on. */
    fun offerPrefill(offer: PrefillOffer) = synchronized(lock) { db = db.copy(push = db.push.copy(prefillOffer = offer)) }

    /** A login the viewer saved earlier on their phone with the "Save a login" form, whose text fields were [text]. */
    fun seedSavedLogin(text: Map<String, String>, bundle: String) = synchronized(lock) {
        addLogin(viewer(), "school", MSavedLogin(text.getValue("site"), bundle, FakeForms.SAVE, text))
    }

    /** The bundle of the viewer's saved login of [row], as it came. */
    fun savedLoginBundle(row: String): String? = synchronized(lock) { db.push.logins["${db.viewer} $row"]?.bundle }

    /** The key ids of the key agreement keys of the person's phones (the hub's `AgreeKIDs`). */
    private fun agreeKids(person: String): List<String> = db.push.devices.filter { it.person == person }
        .mapNotNull { device -> device.keys?.let { ConfirmFormat.kid(ConfirmFormat.decodeKey(it.agree)) } }.sorted()

    /** The hub's `checkBundle`: what is wrong with a submission's bundle, or null. It cannot open one. */
    private fun bundleProblem(v: MPerson, form: ModuleForm, bundle: String, values: Map<String, String>): String? {
        if (!form.sealsToDevice) return "this form has no field sealed to the device: send no bundle"
        val parsed = try {
            DeviceBundle.parse(bundle)
        } catch (_: ConfirmException) {
            return "the bundle must be ${DeviceBundle.PREFIX}<kid>.<ciphertext>.<signature>, at most ${DeviceBundle.MAX_LENGTH} characters"
        }
        return when {
            !parsed.hasRoomFor(form.bundleParts(values).bound) -> "the bundle has no room for the text fields it must bind"
            parsed.kid !in agreeKids(v.id) -> "the bundle must be sealed to the key of one of your iPhones"
            else -> null
        }
    }

    /** "Save a login" and a saved one's "Edit", which keeps the stored bundle when none came. */
    private fun saveLogin(v: MPerson, moduleId: String, form: ModuleForm, request: FormRequest): TabActionResult {
        val site = request.values["site"].orEmpty()
        if (!site.startsWith("https://")) throw formRefused("That is not a web address.", "site")
        if (request.values["alias"] == "taken") throw formRefused("This name is taken.", "alias")
        val bundle = request.bundle?.takeIf { it.isNotEmpty() }
        val text = form.fields.filter { it.type == SetupFieldType.Text }.associate { it.key to request.values[it.key].orEmpty() }
            .filterValues { it.isNotEmpty() }
        if (form.id == FakeForms.SAVE) {
            addLogin(v, moduleId, MSavedLogin(site, bundle ?: throw formRefused("Enter the password.", "password"), form.id, text))
        } else {
            val key = "${v.id} ${request.opener.row}"
            val old = db.push.logins[key] ?: throw formRefused("This is no longer there: reload the tab.")
            val kept = if (bundle == null) old.copy(site = site, text = text) else MSavedLogin(site, bundle, form.id, text)
            val sections = tabSections(v, moduleId).map { s ->
                if (s.id != "logins") s else s.copy(rows = s.rows.map { if (it.id == request.opener.row) it.copy(title = kept.host) else it })
            }
            db = db.copy(push = db.push.copy(logins = db.push.logins + (key to kept), tabs = db.push.tabs + ("${v.id} $moduleId" to sections)))
        }
        return TabActionResult(tabDocument(v, moduleId), "Login saved")
    }

    /** A new row of the module's "Logins", which keeps [login]. */
    private fun addLogin(v: MPerson, moduleId: String, login: MSavedLogin) {
        var sections = tabSections(v, moduleId)
        if (sections.none { it.id == "logins" }) sections = sections + TabSection(id = "logins", title = "Logins", rows = emptyList())
        val row = "k${sections.first { it.id == "logins" }.rows.size + 1}"
        val added = TabRow(id = row, title = login.host, subtitle = login.text["login"], emoji = "🔑", actions = FakeForms.loginActions)
        sections = sections.map { if (it.id == "logins") it.copy(rows = it.rows + added) else it }
        db = db.copy(
            push = db.push.copy(logins = db.push.logins + ("${v.id} $row" to login), tabs = db.push.tabs + ("${v.id} $moduleId" to sections)),
        )
    }

    /** "Edit" of a saved login: the text exactly as it was sent, and the bundle as [PushState.prefillOffer] says. */
    private fun offered(form: ModuleForm, saved: MSavedLogin, v: MPerson): ModuleForm {
        val offer = db.push.prefillOffer
        val alias = saved.text["alias"].orEmpty() + if (offer == PrefillOffer.MISMATCH) " (renamed)" else ""
        val text = saved.text + ("alias" to alias)
        val filled = form.copy(fields = form.fields.map { if (it.type == SetupFieldType.Text) it.copy(value = text[it.key]) else it })
        val kids = agreeKids(v.id)
        val stranger = ConfirmFormat.x963(FakeReceiver.pair().public as ECPublicKey)
        fun strangers(agree: ByteArray) =
            FakeConfirms.strangers(agree, saved.text, BundleBinding(origin, "school", v.account, v.id, saved.form))
        val (bundle, agree) = when (offer) {
            PrefillOffer.NONE -> return filled
            PrefillOffer.REAL, PrefillOffer.MISMATCH -> saved.bundle to kids
            PrefillOffer.OTHER -> strangers(stranger) to kids + ConfirmFormat.kid(stranger)
            PrefillOffer.GONE -> strangers(stranger) to kids
            PrefillOffer.FORGED -> {
                val keys = db.push.devices.firstNotNullOfOrNull { device -> device.keys.takeIf { device.person == v.id } }
                strangers(keys?.let { ConfirmFormat.decodeKey(it.agree) } ?: stranger) to kids
            }
        }
        return filled.copy(bundle = FormBundle(saved.form, bundle), device = FormDevice(agree))
    }

    /**
     * The form as the hub answers it (texts per language, no state yet), when the module declares it, its tab is open to
     * the viewer, and [opener] is an action of the document the viewer sees that opens this form.
     */
    private fun declaredForm(v: MPerson, moduleId: String, formId: String, opener: TabActionRequest): ModuleForm {
        tabModule(v, moduleId)
        val task = tasksOf(moduleId)?.firstOrNull { it.id == opener.row }
        var form = catalog.tasks.form(task, now()).takeIf { formId == FakeTasks.FORM && tasksOf(moduleId) != null }
            ?: FakeForms.forms[moduleId]?.get(formId)
            ?: throw fail(404, "not_found", "no such form")
        for (extra in db.push.extraFormFields["$moduleId $formId"].orEmpty()) {
            val fields = if (form.fields.any { it.key == extra.key }) {
                form.fields.map { if (it.key == extra.key) extra else it }
            } else {
                form.fields + extra
            }
            form = form.copy(fields = fields)
        }
        form = form.copy(fields = form.fields.filterNot { "$moduleId $formId ${it.key}" in db.push.droppedFormFields })
        if (opener.action.isEmpty() || opener.section.isEmpty() != opener.row.isEmpty()) throw fail(400, "invalid", "bad ids")
        val actions = if (opener.section.isEmpty()) {
            docActions(moduleId)
        } else if (tasksOf(moduleId) != null) {
            task?.takeIf { it.section == opener.section }?.let(catalog.tasks::offered).orEmpty()
        } else {
            tabSections(v, moduleId).firstOrNull { it.id == opener.section }?.rows?.firstOrNull { it.id == opener.row }?.actions.orEmpty()
        }
        if (actions.none { it.id == opener.action && it.form == formId }) throw formRefused("This is no longer there: reload the tab.")
        return form
    }

    /** The hub's checks of the field types it names in `form_fields`, before the module hears of the value. */
    private fun checkNewField(field: FormField, value: String) {
        val wrong = when (field.type) {
            SetupFieldType.Textarea -> value.codePointCount(0, value.length) > MAX_TEXTAREA_BYTES / 4
            SetupFieldType.Emoji -> !FormEmoji.isValid(value)
            SetupFieldType.Choice, SetupFieldType.People -> {
                val ids = if (value.isEmpty()) emptyList() else value.split(',')
                val choice = field.type == SetupFieldType.Choice
                "" in ids || ids.toSet().size != ids.size || (choice && (ids.size > 1 || field.options.none { it.id == value } && value.isNotEmpty()))
            }
            else -> false
        }
        if (wrong) throw fail(400, "invalid", "${field.key} is not a value of its type")
    }

    private fun formRefused(message: String, field: String? = null, code: String? = null) = HubError(
        HubErrorCode.FormRefused,
        422,
        message,
        details = JsonObject(
            buildMap {
                if (field != null) put("field", JsonPrimitive(field))
                if (code != null) put("code", JsonPrimitive(code))
            },
        ),
    )

    /** "Add a note" and a note's "Edit": a note needs words, and a reminder time in the future when it has one. */
    private fun saveNote(v: MPerson, moduleId: String, values: Map<String, String>, opener: TabActionRequest): TabActionResult {
        val text = values["text"].orEmpty().trim()
        if (text.isEmpty()) throw formRefused("Write the note.", "text")
        val time = values["when"].orEmpty()
        val moment = FormDatetime.parse(time)
        if (moment != null && moment.isBefore(now())) throw formRefused("Pick a time in the future.", "when")
        val subtitle = time.ifEmpty { null }
        var sections = tabSections(v, moduleId)
        val toast: String
        if (opener.row.isEmpty()) {
            if (sections.none { it.id == "notes" }) sections = sections + TabSection(id = "notes", title = "Notes", rows = emptyList())
            val actions = listOf(
                TabAction(id = "edit", title = "Edit", form = FakeForms.NOTE),
                TabAction(id = "delete", title = "Delete", style = TabActionStyle.Destructive, confirm = "Delete the note?"),
            )
            sections = sections.map { section ->
                if (section.id != "notes") {
                    section
                } else {
                    section.copy(rows = section.rows + TabRow(id = "n${section.rows.size + 1}", title = text, subtitle = subtitle, emoji = "📝", actions = actions))
                }
            }
            toast = "Note added"
        } else {
            sections = sections.map { section ->
                if (section.id != opener.section) {
                    section
                } else {
                    section.copy(rows = section.rows.map { if (it.id == opener.row) it.copy(title = text, subtitle = subtitle) else it })
                }
            }
            toast = "Note saved"
        }
        db = db.copy(push = db.push.copy(tabs = db.push.tabs + ("${v.id} $moduleId" to sections)))
        return TabActionResult(tabDocument(v, moduleId), toast)
    }

    /** Every form that reached the hub so far, oldest first, the refused ones too. */
    fun receivedForms(): List<FormPost> = synchronized(lock) { db.push.formPosts }

    /**
     * The module's forms publish a new key from now on (the same key material under another kid): a value sealed to the
     * old one is refused with `key_expired`, as a module that replaced its key refuses it.
     */
    fun rotateFormKey() = synchronized(lock) {
        val n = db.push.formKid.substringAfterLast('-').toIntOrNull() ?: 1
        db = db.copy(push = db.push.copy(formKid = "test-only-key-${n + 1}"))
    }

    /**
     * Adds a field to a module's form, as a newer module would (a type or a `seal` this app may not know), or replaces
     * the field of its key.
     */
    fun addFormField(module: String, form: String, field: FormField) = synchronized(lock) {
        val at = "$module $form"
        db = db.copy(push = db.push.copy(extraFormFields = db.push.extraFormFields + (at to (db.push.extraFormFields[at].orEmpty() + field))))
    }

    /** Takes a field off a module's form. */
    fun removeFormField(module: String, form: String, key: String) = synchronized(lock) {
        db = db.copy(push = db.push.copy(droppedFormFields = db.push.droppedFormFields + "$module $form $key"))
    }

    /** Every tab action that reached the hub so far, oldest first, the refused ones too. */
    fun receivedTabActions(): List<TabActionRequest> = synchronized(lock) { db.push.tabActions }

    /** Sets a module's own document actions (at most 2), in place of the mock's. */
    fun setDocActions(moduleId: String, actions: List<TabAction>) = synchronized(lock) {
        require(actions.size <= TabDocument.MAX_ACTIONS) { "a document has at most ${TabDocument.MAX_ACTIONS} actions" }
        db = db.copy(push = db.push.copy(docActions = db.push.docActions + (moduleId to actions)))
    }

    override suspend fun setModuleAccess(id: String, access: ModuleAccess): ModuleAccess {
        gate()
        return synchronized(lock) {
            val v = viewer(owner = true, stepUp = true)
            // Allowed while the module is off, so the owner can prepare the list.
            visibleModule(v, id)
            val family = db.people.filter { it.account == v.account }
            var stored = ModuleAccess.All
            if (access.mode == ModuleAccess.Mode.Selected) {
                val owners = family.filter { it.role == Role.Owner }.map { it.id }.toSet()
                val known = family.map { it.id }.toSet()
                if (access.people.size > MAX_ACCESS_PEOPLE || !known.containsAll(access.people)) {
                    throw fail(400, "invalid", "people must be people of the family")
                }
                stored = ModuleAccess.selected((access.people.toSet() - owners).sorted())
            }
            updateSwitch(v.account, id) { it.copy(access = stored) }
            db = db.copy(
                accessChanges = db.accessChanges + "$id:${stored.mode.wire}:${stored.people.joinToString(",")}",
            )
            audit(
                "module.access", account = v.account, target = id,
                detail = mapOf("mode" to stored.mode.wire, "people" to stored.people.size.toString()),
            )
            stored
        }
    }

    /** Every access change that reached the hub so far, oldest first: `module:mode:person,person`. */
    fun receivedAccessChanges(): List<String> = synchronized(lock) { db.accessChanges }

    // The people's own setups (person-scoped modules)

    /** The person's own setup of a module: what the hub has kept, or the blank one of a person who never started. */
    private fun personalOf(v: MPerson, module: String): MPersonal =
        db.personal.firstOrNull { it.account == v.account && it.person == v.id && it.module == module }
            ?: MPersonal(v.account, v.id, module)

    private fun updatePersonal(v: MPersonal, change: (MPersonal) -> MPersonal) {
        val next = change(v)
        val same = { p: MPersonal -> p.account == v.account && p.person == v.person && p.module == v.module }
        db = db.copy(personal = if (db.personal.any(same)) db.personal.map { if (same(it)) next else it } else db.personal + next)
    }

    /** The person is signed in to the person-scoped module. */
    private fun connected(v: MPerson, module: String): Boolean = personalOf(v, module).configured

    /** The person-scoped services the viewer is signed in to that the family no longer offers (`leaving`). */
    private fun leaving(v: MPerson): List<LeavingModule> =
        db.modules.filter { it.manifest.setupScope == SetupScope.Person && connected(v, it.id) }.mapNotNull { m ->
            val isVisible = visible(v.account).any { it.id == m.id }
            if (isVisible && switchOf(v.account, m.id).enabled) null else LeavingModule(m.id, m.manifest.name, hidden = !isVisible)
        }

    /**
     * The module the person may set up: one the family sees and has not left them out of, or a personal one they are
     * still signed in to (to sign out of).
     */
    private fun writable(v: MPerson, id: String): MModule? {
        val m = db.modules.firstOrNull { it.id == id } ?: return null
        if (visible(v.account).any { it.id == m.id }) return m.takeIf { reachable(v, it) }
        return m.takeIf { it.manifest.setupScope == SetupScope.Person && connected(v, it.id) }
    }

    override suspend fun setup(moduleId: String): SetupState {
        gate()
        return synchronized(lock) {
            val v = viewer()
            // A person left out of the module is answered as for one that does not exist.
            val m = writable(v, moduleId) ?: throw fail(404, "not_found", "no such module")
            readCodeStep(v, m.id)
            setupState(v, m)
        }
    }

    /** Every key of the manifest but the code fields' set to "": the disconnect. */
    private fun isSignOut(setup: List<ManifestSetupField>, values: Map<String, String>): Boolean {
        val keys = setup.filter { it.type != SetupFieldType.Code }
        return keys.isNotEmpty() && values.size == keys.size && keys.all { values[it.key] == "" }
    }

    override suspend fun putSetup(moduleId: String, values: Map<String, String>): SetupState {
        gate()
        return synchronized(lock) {
            val v = viewer()
            val m = writable(v, moduleId)
            val personal = m?.manifest?.setupScope == SetupScope.Person
            if (m != null && personal) {
                val on = visible(v.account).any { it.id == m.id } && switchOf(v.account, m.id).enabled
                if (!on && !isSignOut(m.manifest.setup, values)) {
                    throw fail(403, "module_off", "the module is switched off for the account")
                }
            }
            viewer(owner = !personal, stepUp = true)
            if (m == null) throw fail(404, "not_found", "no such module")
            for ((key, value) in values) {
                val field = m.manifest.setup.firstOrNull { it.key == key }
                    ?: throw fail(400, "invalid", "$key is not a setup field of this module")
                if (field.type == SetupFieldType.Sealed && !isSealedForm(value)) {
                    throw fail(400, "invalid", "the value of $key must be sealed in the app")
                }
                // A code is the module's to show: a PUT never carries its key.
                if (field.type == SetupFieldType.Code) throw fail(400, "invalid", "$key is a code the module shows")
            }
            db = db.copy(setupPuts = db.setupPuts + ("${m.id}:" + values.keys.sorted().joinToString(",")))
            if (m.id == FakeSetupCode.ID) {
                linkedPut(personalOf(v, m.id), m.manifest.setup, values)
            } else if (personal) {
                putPersonal(personalOf(v, m.id), m.manifest.setup, values)
            } else {
                updateSwitch(v.account, m.id) { s ->
                    val set = s.set + values.mapValues { it.value.isNotEmpty() }
                    // The mock portal refuses the password "wrong", like a real one refusing bad credentials.
                    if (values["password"] == "wrong") {
                        s.copy(set = set + ("password" to false), error = "invalid_credentials")
                    } else {
                        s.copy(set = set, error = null, healthy = true)
                    }
                }
            }
            audit("module.setup", account = v.account, target = m.id)
            setupState(v, m)
        }
    }

    /** The notebook's two-step sign-in (the web mocks' `personal.ts`), without opening the sealed password. */
    private fun putPersonal(p: MPersonal, setup: List<ManifestSetupField>, values: Map<String, String>) {
        if (values.isEmpty()) return
        if (isSignOut(setup, values)) {
            updatePersonal(p) { it.copy(set = emptyMap(), step = null, error = null, configured = false) }
            return
        }
        if ((p.step ?: "login") == "login") {
            val login = values["login"]
            updatePersonal(p) {
                if (!login.isNullOrEmpty()) it.copy(set = mapOf("login" to true), step = "code", error = null, configured = false)
                else it.copy(error = null)
            }
            return
        }
        // "000000" is the code the mock refuses.
        val code = values["code"]
        val codeSet = if (code == "000000") false else if (!code.isNullOrEmpty()) true else p.set["code"] == true
        val withCode = p.copy(set = p.set + ("code" to codeSet), error = null)
        if (!codeSet) return updatePersonal(p) { withCode.copy(error = "invalid_code") }
        val password = values["password"]
        if (password.isNullOrEmpty() || !isSealedForm(password)) {
            return updatePersonal(p) { withCode.copy(error = "password_required") }
        }
        if (password.split('.')[2] != FakeData.sealKey.kid) return updatePersonal(p) { withCode.copy(error = "key_expired") }
        updatePersonal(p) { withCode.copy(set = mapOf("login" to true), step = null, error = null, configured = true) }
    }

    /** A read of the linked-device sample's waiting step: with [SetupCodeLinking.AfterReads], the n-th one links it. */
    private fun readCodeStep(v: MPerson, module: String) {
        val linking = db.linking as? SetupCodeLinking.AfterReads ?: return
        if (module != FakeSetupCode.ID) return
        val p = db.personal.firstOrNull { it.account == v.account && it.person == v.id && it.module == module } ?: return
        if (p.step != "pair") return
        db = db.copy(linkReads = db.linkReads + 1)
        if (db.linkReads >= linking.reads) updatePersonal(p) { it.copy(step = null, configured = true) }
    }

    /** The sample's two steps: the phone moves on to the code; on the code, only a sign-out or a start over changes it. */
    private fun linkedPut(p: MPersonal, setup: List<ManifestSetupField>, values: Map<String, String>) {
        if (isSignOut(setup, values)) {
            updatePersonal(p) { it.copy(set = emptyMap(), step = null, error = null, configured = false) }
            db = db.copy(linkReads = 0)
            return
        }
        if ((p.step ?: "phone") == "phone") {
            val phone = values["phone"]
            if (!phone.isNullOrEmpty()) {
                updatePersonal(p) { it.copy(set = mapOf("phone" to true), step = "pair", error = null, configured = false) }
                db = db.copy(linkReads = 0)
            } else {
                updatePersonal(p) { it.copy(error = null) }
            }
        }
    }

    private fun setupState(v: MPerson, m: MModule): SetupState {
        val personal = m.manifest.setupScope == SetupScope.Person
        val set: Map<String, Boolean>
        val error: String?
        val configured: Boolean
        var current: String? = null
        if (personal) {
            val p = personalOf(v, m.id)
            set = p.set
            error = p.error
            configured = p.configured
            current = p.step
        } else {
            val s = switchOf(v.account, m.id)
            set = s.set
            error = s.error
            configured = configured(m, s)
        }
        val steps = m.manifest.setupSteps
        val step = steps.firstOrNull { it.id == current } ?: steps.firstOrNull()
        val sealedHere = m.manifest.setup.any { it.type == SetupFieldType.Sealed && (step == null || it.step == step.id) }
        // The module's codes of this step's code fields only, as the hub passes them on.
        val shown = m.manifest.setup.filter { it.type == SetupFieldType.Code && it.step == step?.id }.map { it.key }.toSet()
        val codes = db.setupCodes[m.id].orEmpty().filterKeys { it in shown }
        return SetupState(
            fields = m.manifest.setup.map { f ->
                SetupField(f.key, f.label, f.type, f.required, set = set[f.key] == true, step = f.step)
            },
            configured = configured,
            error = error,
            step = step?.id,
            key = if (sealedHere) FakeData.sealKey else null,
            note = step?.note,
            errorText = error?.let { m.manifest.setupErrors[it] },
            codes = codes,
        )
    }

    /** `sealed.v1.<kid>.<base64url of 384 bytes>`, or "": what the hub accepts for a sealed field. */
    private fun isSealedForm(value: String): Boolean {
        if (value.isEmpty()) return true
        val parts = value.split('.')
        if (parts.size != 4 || parts[0] != "sealed" || parts[1] != "v1" || parts[2].isEmpty() || parts[2].length > 64) {
            return false
        }
        if (value.length > MAX_SEALED_LENGTH) return false
        return try {
            java.util.Base64.getUrlDecoder().decode(parts[3]).size == SEALED_BYTES
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    override suspend fun moduleStatus(id: String): ModuleStatus {
        gate()
        return synchronized(lock) {
            val v = viewer()
            val m = db.modules.firstOrNull { it.id == id }?.takeIf { reachable(v, it) }
                ?: throw fail(404, "not_found", "no such module")
            val s = switchOf(v.account, id)
            val healthy = s.healthy && m.state == ModuleState.Running
            if (m.manifest.setupScope == SetupScope.Person) {
                return@synchronized ModuleStatus(configured = personalOf(v, id).configured, healthy = healthy)
            }
            ModuleStatus(
                configured = configured(m, s),
                healthy = healthy,
                detail = when {
                    s.error == "invalid_credentials" -> "The portal refused the saved login."
                    !healthy -> "The portal does not answer (HTTP 503)."
                    else -> null
                },
            )
        }
    }

    /** The modules whose tiles the viewer sees: the superadmin every installed module, anyone else those they reach. */
    private fun iconModules(v: MPerson): List<MModule> =
        if (v.superadmin) db.modules else db.modules.filter { reachable(v, it) }

    /**
     * `GET /api/me/confirms`: the viewer's open confirmations, newest first. The hub drops one a little after its
     * `expires_at` (the grace of a phone's answer), so a client that filters by the time is not redundant. A hub without
     * [Conditions.confirm] is an older one with no such route: its `404` is none (what [HubApi.pendingConfirms] says
     * [familyhub.hubkit.client.HubClient] makes of it), though a session is still asked for first.
     */
    override suspend fun pendingConfirms(): List<PendingConfirm> {
        gate()
        return synchronized(lock) {
            val v = viewer()
            if (!conditions.confirm) return@synchronized emptyList()
            val at = now()
            db.push.confirms
                .filter { it.person == v.id && it.state == null && it.expiresAt.plus(CONFIRM_GRACE) > at }
                .reversed()
                .map { c ->
                    PendingConfirm(
                        id = c.id, module = c.module, moduleName = c.moduleName, title = c.item.title,
                        lines = c.item.lines, code = c.item.code, requires = c.item.requires,
                        createdAt = c.item.createdAt, expiresAt = c.item.expiresAt, web = c.web, receiver = c.receiver,
                    )
                }
        }
    }

    override suspend fun confirmDocument(id: String, device: String): ConfirmDocument {
        gate()
        return synchronized(lock) {
            val v = viewer()
            val c = db.push.confirms.firstOrNull { it.id == id && it.person == v.id }.takeIf { conditions.confirm }
                ?: throw fail(404, "not_found", "no such confirmation")
            document(c, c.caps[device])
        }
    }

    private fun document(c: MConfirm, cap: String?): ConfirmDocument {
        val state = c.state ?: if (now() > c.expiresAt) "expired" else null
        return if (state != null) {
            ConfirmDocument(state)
        } else {
            ConfirmDocument("open", origin, c.id, c.module, c.moduleName, c.item, cap)
        }
    }

    override suspend fun approveConfirm(id: String) = decideConfirm(id, "approved")

    override suspend fun denyConfirm(id: String) = decideConfirm(id, "denied")

    /**
     * `POST /api/me/confirms/{id}`, with the hub's checks in the hub's order (`fh:internal/notify/confirms.go`,
     * `decideOnWeb`): whose it is, its result or its end, who may approve it, the step-up of an approval, its time.
     */
    private suspend fun decideConfirm(id: String, decision: String) {
        gate()
        synchronized(lock) {
            val v = viewer()
            val c = db.push.confirms.firstOrNull { it.id == id && it.person == v.id }.takeIf { conditions.confirm }
                ?: throw fail(404, "not_found", "no such confirmation")
            val at = now()
            c.state?.let {
                throw if (it == "expired") fail(410, "expired", "the confirmation has expired") else decided(it)
            }
            if (c.expiresAt.plus(CONFIRM_GRACE) <= at) throw fail(410, "expired", "the confirmation has expired")
            if (decision == "approved") {
                if (!c.web) throw fail(403, "device_required", "only the person's iPhone can approve this confirmation")
                viewer(stepUp = true)
            }
            if (c.expiresAt <= at) throw fail(410, "expired", "the confirmation has expired")
            settleConfirm(id, decision)
        }
    }

    /** The 409 of a confirmation that has a result, with that result. */
    private fun decided(state: String) = HubError(
        HubErrorCode.Decided, 409, "the confirmation is decided already",
        details = JsonObject(mapOf("state" to JsonPrimitive(state))),
    )

    override suspend fun moduleIcons(): Map<String, String> {
        gate()
        return synchronized(lock) {
            val v = viewer()
            iconModules(v).mapNotNull { m -> catalog.icons[m.id]?.let { m.id to it.hash } }.toMap()
        }
    }

    override suspend fun moduleIcon(id: String, hash: String): ByteArray {
        gate()
        return synchronized(lock) {
            val v = viewer()
            val icon = iconModules(v).firstOrNull { it.id == id }?.let { catalog.icons[it.id] }
                ?: throw fail(404, "not_found", "no such icon")
            icon.png.copyOf()
        }
    }

    // Superadmin: families

    override suspend fun adminAccounts(): List<AdminAccount> {
        gate()
        return synchronized(lock) {
            val viewer = viewer(superadmin = true)
            db.accounts.map { a ->
                val owners = db.people.filter { it.account == a.id && it.role == Role.Owner && !it.superadmin }
                    .sortedBy { it.joinedAt }
                    .map { AdminOwner(it.id, it.name, recoveryState(it, viewer)) }
                AdminAccount(
                    id = a.id, name = a.name, members = db.people.count { it.account == a.id },
                    modules = db.switches.count { s -> s.account == a.id && s.enabled && db.modules.any { it.id == s.module } },
                    createdAt = a.createdAt, owners = owners,
                )
            }
        }
    }

    override suspend fun createAdminAccount(name: String, ownerName: String): AdminAccountCreated {
        gate()
        return synchronized(lock) {
            val v = viewer(superadmin = true, stepUp = true)
            val n = name.trim()
            val o = ownerName.trim()
            if (n.isEmpty() || o.isEmpty()) throw fail(400, "invalid", "name and owner_name are required")
            val t = now()
            val account = MAccount(newId("acc"), n, t)
            val invite = MInvite(
                id = newId("inv"), token = newToken(), kind = InviteKind.Owner, account = account.id, name = o,
                createdAt = t, expiresAt = t.plus(LINK_LIFETIME), createdBy = v.id,
            )
            db = db.copy(accounts = db.accounts + account, invites = db.invites + invite)
            AdminAccountCreated(
                AccountRef(account.id, account.name),
                AdminAccountCreated.Invite(joinUrl(invite.token), invite.expiresAt),
            )
        }
    }

    override suspend fun deleteAdminAccount(id: String, confirm: String) {
        gate()
        synchronized(lock) {
            val v = viewer(superadmin = true, stepUp = true)
            if (id == v.account) throw fail(409, "conflict", "delete your own account from the account page")
            val account = db.accounts.firstOrNull { it.id == id } ?: throw fail(404, "not_found", "no such account")
            if (confirm != account.name) throw fail(400, "invalid", "confirm must equal the account name")
            val people = db.people.filter { it.account == account.id }.map { it.id }.toSet()
            db = db.copy(
                accounts = db.accounts.filter { it.id != account.id },
                people = db.people.filter { it.account != account.id },
                passkeys = db.passkeys.filter { it.person !in people },
                sessions = db.sessions.filter { it.person !in people },
                switches = db.switches.filter { it.account != account.id },
                grants = db.grants.filter { it.account != account.id },
                invites = db.invites.filter { it.account != account.id },
            )
        }
    }

    // Superadmin: modules

    private fun adminModule(m: MModule): AdminModule = AdminModule(
        id = m.id, name = m.manifest.name, version = m.manifest.version, repo = m.repo, path = m.path, commit = m.commit,
        tag = m.tag, state = m.state, deployedAt = m.deployedAt,
        visibility = ModuleVisibility(m.visibleToAll, if (m.visibleToAll) emptyList() else m.visibleTo),
        enabledIn = db.switches.count { it.module == m.id && it.enabled }, secrets = m.manifest.secrets,
        title = tabOf(m.id)?.title.orEmpty(),
        workers = db.push.workers?.module == m.id,
    )

    override suspend fun adminModules(): List<AdminModule> {
        gate()
        return synchronized(lock) {
            viewer(superadmin = true)
            applyFinishedJobs()
            db.modules.map(::adminModule)
        }
    }

    override suspend fun keptModules(): List<KeptModule> {
        gate()
        return synchronized(lock) {
            viewer(superadmin = true)
            applyFinishedJobs()
            db.switches.map { it.module }.filter { id -> db.modules.none { it.id == id } }.toSortedSet().map { id ->
                KeptModule(id, db.switches.filter { it.module == id }.map { it.account }.toSet().size)
            }
        }
    }

    override suspend fun release(moduleId: String, refresh: Boolean): ModuleRelease {
        gate()
        return synchronized(lock) {
            viewer(superadmin = true)
            applyFinishedJobs()
            val m = db.modules.firstOrNull { it.id == moduleId } ?: throw fail(404, "not_found", "no such module")
            val tags = catalog.releases[m.repo].orEmpty()
            val installed = ReleaseRef(m.commit, tag = m.tag ?: tags.firstOrNull { it.second == m.commit }?.first, version = m.manifest.version)
            if (db.scenario == Scenario.Trouble) {
                return@synchronized ModuleRelease(
                    m.id, ReleaseState.Unknown, update = false, installed = installed,
                    message = "git clone: unable to access https://github.com/", checkedAt = now(),
                )
            }
            val latest = tags.firstOrNull()
            if (latest == null) {
                val head = FakeData.commitOf("${m.repo}@main")
                return@synchronized ModuleRelease(
                    m.id, ReleaseState.NoReleases, update = head != m.commit, installed = installed,
                    latest = ReleaseRef(head, branch = "main"), checkedAt = now(),
                )
            }
            val version = latest.first.drop(1)
            val update = latest.second != m.commit &&
                (!FakeAdminRules.isVersion(m.manifest.version) || FakeAdminRules.above(version, m.manifest.version))
            ModuleRelease(
                m.id, if (update) ReleaseState.Update else ReleaseState.Latest, update = update, installed = installed,
                latest = ReleaseRef(latest.second, tag = latest.first, version = version, url = "https://${m.repo}/releases/tag/${latest.first}"),
                checkedAt = now(),
            )
        }
    }

    override suspend fun plan(request: PlanRequest): PlanResponse {
        gate()
        return synchronized(lock) {
            viewer(superadmin = true)
            if (request.repo.isEmpty()) throw fail(400, "invalid", "repo is required")
            if (request.path.isNotEmpty()) throw fail(400, "invalid", PATH_MUST_BE_EMPTY)
            val repo = request.repo
            val ref = request.ref.ifEmpty { "main" }
            // A repo the deployer cannot plan: it fails the way the hub reports it (502 upstream), not as a finding.
            if ("unplannable" in repo) throw fail(502, "upstream", "the deployer did not answer")
            if (db.allowlist.none { FakeAdminRules.matchAllow(it, repo, ref) }) {
                return@synchronized PlanResponse(
                    allowed = false, commit = "",
                    manifest = ModuleManifest(
                        contract = 0, id = "", name = "", description = "", version = "",
                        http = ModuleManifest.Http(port = 0, health = "", mcp = ""),
                    ),
                    problems = listOf(PlanProblem("allowlist", "$repo is not in the allowlist", fatal = true)),
                )
            }
            val known = catalog.known[repo]
            val manifest = known ?: catalog.generic(repo)
            val problems = mutableListOf<PlanProblem>()
            if (known == null) {
                problems += PlanProblem("egress.host", "egress api.example.com: the module reaches the internet", fatal = false)
            }
            if ("fatal" in repo) {
                problems += PlanProblem("manifest.tools", "tools: at least one tool is required", fatal = true)
                problems += PlanProblem("manifest.http.health", "http.health: must start with /", fatal = true)
            }
            if (ref == "broken") problems += PlanProblem("manifest.tools", "tools: at least one tool is required", fatal = true)
            if (FakeAdminRules.isReleaseTag(ref)) {
                val release = catalog.releases[repo].orEmpty().firstOrNull { it.first == ref }
                    ?: return@synchronized PlanResponse(
                        allowed = true, commit = "", manifest = manifest.wire(),
                        problems = listOf(PlanProblem("source.ref", "ref not found: $repo has no tag $ref", fatal = true)),
                    )
                return@synchronized PlanResponse(
                    allowed = true, commit = release.second, tag = ref,
                    manifest = manifest.copy(version = ref.drop(1)).wire(), problems = problems,
                )
            }
            PlanResponse(allowed = true, commit = FakeData.commitOf("$repo@$ref"), manifest = manifest.wire(), problems = problems)
        }
    }

    /** A manifest as the deployer's plan shows it. */
    private fun Manifest.wire(): ModuleManifest = ModuleManifest(
        id = id, name = name, description = description, version = version, tools = tools, processes = processes,
        storage = storage, egress = egress,
        setup = setup.map { familyhub.hubkit.models.ManifestSetupField(it.key, it.label, it.type, it.required, it.step) },
        setupScope = setupScope, setupSteps = setupSteps, setupErrors = setupErrors, secrets = secrets,
    )

    private fun startJob(module: String, kind: String, effect: MEffect, failAt: String? = null): DeployerJob {
        val job = MJob(
            id = "job_${newId("").drop(1).take(JOB_ID_LENGTH)}", module = module, kind = kind,
            steps = FakeAdminRules.jobSteps[kind] ?: listOf(kind), started = now(), fail = failAt, effect = effect,
        )
        db = db.copy(jobs = db.jobs + job)
        return jobOut(db.jobs.size - 1)
    }

    /** A job as the deployer shows it at `now`; a job that just succeeded takes effect. */
    private fun jobOut(index: Int): DeployerJob {
        val j = db.jobs[index]
        val view = FakeAdminRules.view(j, now())
        if (view.succeeded && !j.applied) applyJob(index)
        return view.job
    }

    /** Lets every job that has finished by now take effect. */
    private fun applyFinishedJobs() {
        for (i in db.jobs.indices) if (!db.jobs[i].applied) jobOut(i)
    }

    private fun applyJob(index: Int) {
        val j = db.jobs[index]
        db = db.copy(jobs = db.jobs.mapIndexed { i, job -> if (i == index) job.copy(applied = true) else job })
        val mi = db.modules.indexOfFirst { it.id == j.module }
        fun change(change: (MModule) -> MModule) {
            if (mi >= 0) db = db.copy(modules = db.modules.mapIndexed { i, m -> if (i == mi) change(m) else m })
        }
        when (val effect = j.effect) {
            is MEffect.Deploy -> {
                if (mi >= 0) {
                    change {
                        it.copy(
                            prevCommit = it.commit, prevTag = it.tag, commit = effect.commit, tag = effect.tag,
                            repo = effect.repo, path = effect.path, manifest = effect.manifest, state = ModuleState.Running,
                            deployedAt = now(),
                        )
                    }
                } else {
                    db = db.copy(
                        modules = db.modules + MModule(
                            id = j.module, state = ModuleState.Running, visibleToAll = false, manifest = effect.manifest,
                            repo = effect.repo, path = effect.path, commit = effect.commit, tag = effect.tag, deployedAt = now(),
                        ),
                    )
                }
            }
            is MEffect.SetState -> change { it.copy(state = effect.to) }
            MEffect.Rollback -> change {
                it.copy(
                    commit = it.prevCommit ?: it.commit, tag = if (it.prevCommit != null) it.prevTag else it.tag,
                    prevCommit = if (it.prevCommit != null) it.commit else null,
                    prevTag = if (it.prevCommit != null) it.tag else it.prevTag,
                    state = ModuleState.Running, deployedAt = now(),
                )
            }
            is MEffect.Remove -> db = db.copy(
                modules = db.modules.filter { it.id != j.module },
                grants = db.grants.filter { it.module != j.module },
                switches = if (effect.wipe) db.switches.filter { it.module != j.module } else db.switches,
            )
            MEffect.Wipe -> db = db.copy(switches = db.switches.filter { it.module != j.module })
        }
    }

    private fun jobRunning(module: String): Boolean =
        db.jobs.indices.any { db.jobs[it].module == module && jobOut(it).finishedAt == null }

    override suspend fun deploy(moduleId: String, request: DeployRequest): DeployerJob {
        gate()
        return synchronized(lock) {
            viewer(superadmin = true, stepUp = true)
            if (request.repo.isEmpty() || request.commit.length != COMMIT_LENGTH || !request.commit.all { it in '0'..'9' || it in 'a'..'f' }) {
                throw fail(400, "invalid", "repo and a 40-character commit are required")
            }
            if (request.path.isNotEmpty()) throw fail(400, "invalid", PATH_MUST_BE_EMPTY)
            request.tag?.let {
                if (!FakeAdminRules.isReleaseTag(it)) throw fail(400, "invalid", "tag $it is not a release tag vMAJOR.MINOR.PATCH")
            }
            if (jobRunning(moduleId)) throw fail(409, "conflict", "a job is running for this module")
            db.modules.firstOrNull { it.id == moduleId }?.let { current ->
                if (current.commit == request.commit && current.path.isEmpty()) {
                    throw fail(409, "conflict", "conflict: already installed: ${current.id} runs commit ${request.commit.take(SHORT_COMMIT)}")
                }
            }
            var manifest = catalog.known[request.repo] ?: catalog.generic(request.repo)
            request.tag?.let { manifest = manifest.copy(version = it.drop(1)) }
            startJob(
                moduleId, "deploy", MEffect.Deploy(request.repo, "", request.commit, request.tag, manifest),
                failAt = if ("broken" in request.repo) "sandbox" else null,
            )
        }
    }

    private fun simpleJob(moduleId: String, action: String): DeployerJob {
        val m = db.modules.firstOrNull { it.id == moduleId } ?: throw fail(404, "not_found", "no such module")
        return when (action) {
            "start" -> startJob(m.id, "start", MEffect.SetState(ModuleState.Running))
            "stop" -> startJob(m.id, "stop", MEffect.SetState(ModuleState.Stopped))
            else -> {
                if (m.prevCommit == null) throw fail(409, "conflict", "there is no previous version")
                startJob(m.id, "rollback", MEffect.Rollback)
            }
        }
    }

    override suspend fun rollback(moduleId: String): DeployerJob = adminJob(moduleId, "rollback")

    override suspend fun start(moduleId: String): DeployerJob = adminJob(moduleId, "start")

    override suspend fun stop(moduleId: String): DeployerJob = adminJob(moduleId, "stop")

    private suspend fun adminJob(moduleId: String, action: String): DeployerJob {
        gate()
        return synchronized(lock) {
            viewer(superadmin = true, stepUp = true)
            applyFinishedJobs()
            simpleJob(moduleId, action)
        }
    }

    override suspend fun removeModule(id: String, data: ModuleDataChoice, confirm: String?): DeployerJob? {
        gate()
        return synchronized(lock) {
            viewer(superadmin = true, stepUp = true)
            applyFinishedJobs()
            if (db.modules.none { it.id == id }) {
                // A module the registry lacks: only its kept data can be wiped, with the id typed.
                if (data != ModuleDataChoice.Wipe) throw fail(404, "not_found", "no such module")
                if (confirm != id) throw fail(400, "invalid", "confirm must equal the module id")
                if (db.switches.none { it.module == id }) return@synchronized null
                return@synchronized startJob(id, "wipe", MEffect.Wipe)
            }
            startJob(id, "remove", MEffect.Remove(wipe = data == ModuleDataChoice.Wipe))
        }
    }

    override suspend fun setSecrets(moduleId: String, values: Map<String, String>) {
        gate()
        synchronized(lock) {
            viewer(superadmin = true, stepUp = true)
            if (db.modules.none { it.id == moduleId }) throw fail(404, "not_found", "no such module")
            if (values.isEmpty() || !values.keys.all(FakeAdminRules::isSecretName)) throw fail(400, "invalid", "bad secret name")
        }
    }

    override suspend fun setVisibility(moduleId: String, visibility: ModuleVisibility): AdminModule {
        gate()
        return synchronized(lock) {
            viewer(superadmin = true, stepUp = true)
            val i = db.modules.indexOfFirst { it.id == moduleId }
            if (i < 0) throw fail(404, "not_found", "no such module")
            db = db.copy(
                modules = db.modules.mapIndexed { j, m ->
                    if (j == i) m.copy(visibleToAll = visibility.all, visibleTo = if (visibility.all) emptyList() else visibility.accounts) else m
                },
            )
            adminModule(db.modules[i])
        }
    }

    override suspend fun job(id: String): DeployerJob {
        gate()
        return synchronized(lock) {
            viewer(superadmin = true)
            val i = db.jobs.indexOfFirst { it.id == id }
            if (i < 0) throw fail(404, "not_found", "no such job")
            jobOut(i)
        }
    }

    override suspend fun allowlist(): Allowlist {
        gate()
        return synchronized(lock) {
            viewer(superadmin = true)
            Allowlist(db.allowlist)
        }
    }

    override suspend fun alerts(): List<ModuleAlert> {
        gate()
        return synchronized(lock) {
            viewer(superadmin = true)
            db.alerts
        }
    }

    private fun telegramOut() = TelegramSettings(db.telegramChatId, db.telegramToken.isNotEmpty(), db.watched)

    override suspend fun telegramSettings(): TelegramSettings {
        gate()
        return synchronized(lock) {
            viewer(superadmin = true)
            telegramOut()
        }
    }

    override suspend fun updateTelegramSettings(update: TelegramUpdate): TelegramSettings {
        gate()
        return synchronized(lock) {
            viewer(superadmin = true, stepUp = true)
            update.watched?.let { if (!it.all(FakeAdminRules::isModuleId)) throw fail(400, "invalid", "watched must hold module ids") }
            update.chatId?.let {
                if (it.isNotEmpty() && !FakeAdminRules.isChatId(it)) {
                    throw fail(400, "invalid", "chat_id must be a numeric chat id or an @channel")
                }
            }
            update.token?.let {
                if (it.isNotEmpty() && !FakeAdminRules.isBotToken(it)) throw fail(400, "invalid", "token must be a Telegram bot token")
            }
            db = db.copy(
                telegramChatId = update.chatId ?: db.telegramChatId,
                telegramToken = update.token ?: db.telegramToken,
                watched = update.watched?.toSortedSet()?.toList() ?: db.watched,
            )
            telegramOut()
        }
    }

    override suspend fun testTelegram() {
        gate()
        synchronized(lock) {
            viewer(superadmin = true)
            if (db.telegramToken.isEmpty() || db.telegramChatId.isEmpty()) {
                throw fail(400, "invalid", "set the bot token and the chat id first")
            }
        }
    }

    // Recovery

    /** `core.MayRecover`: an owner recovers a member or a co-owner of their account; the superadmin recovers owners. */
    private fun mayRecover(issuer: MPerson, target: MPerson): Boolean {
        if (issuer.id == target.id || target.superadmin) return false
        if (issuer.role == Role.Owner && issuer.account == target.account) return true
        return issuer.superadmin && target.role == Role.Owner
    }

    /** The person a recovery link belongs to, while its rules still hold. */
    private fun linkTarget(inv: MInvite): MPerson? {
        val person = db.people.firstOrNull { it.id == inv.personId } ?: return null
        if (person.account != inv.account) return null
        if (inv.kind == InviteKind.Recovery) {
            val issuer = db.people.firstOrNull { it.id == inv.createdBy } ?: return null
            if (!mayRecover(issuer, person)) return null
        }
        return person
    }

    /**
     * Leaves «Access restored» for [personId], as the redemption of a recovery link of [issuerId] does: `me` carries it
     * until it is acknowledged. Not a [HubApi] call.
     */
    fun leaveRecoveryNotice(personId: String, issuerId: String) = synchronized(lock) {
        val issuer = db.people.firstOrNull { it.id == issuerId } ?: throw IllegalArgumentException("no $issuerId")
        db = db.copy(notices = db.notices + (personId to RecoveryNotice(now(), PersonRef(issuer.id, issuer.name))))
    }

    /** The live recovery link of [personId], whoever may read it: for a test of the hub's route to an owner. */
    fun liveRecoveryLink(personId: String): RecoveryLinkInfo? = synchronized(lock) {
        db.people.firstOrNull { it.id == personId }?.let(::liveRecovery)
    }

    private fun liveRecovery(person: MPerson): RecoveryLinkInfo? {
        val t = now()
        val inv = db.invites.lastOrNull {
            it.kind == InviteKind.Recovery && it.personId == person.id && !it.used && it.expiresAt > t
        } ?: return null
        if (linkTarget(inv) == null) return null
        val issuer = db.people.firstOrNull { it.id == inv.createdBy } ?: return null
        return RecoveryLinkInfo(inv.id, inv.createdAt, inv.expiresAt, PersonRef(issuer.id, issuer.name))
    }

    /** What the hub says about the viewer recovering a person: the key only when they may (the link, or `null`). */
    private fun recoveryState(person: MPerson, viewer: MPerson): RecoveryState =
        if (mayRecover(viewer, person)) RecoveryState.Allowed(liveRecovery(person)) else RecoveryState.NotAllowed

    // Pushes and calls (`fh:docs/PUSH.md`; `FakeHubPush.swift`, family-hub v1.11.0)

    /** A push the fake hub "sent": what the relay would hand to the device. */
    data class FakePush(
        /** The device id: the push's `r`. */
        val device: String,
        val type: Type,
        /** The sealed payload: the push's `s`. */
        val sealed: String,
        /** The payload in clear, for tests. */
        val payload: PushPayload,
    ) {
        /** How the push goes out: a call rings, an alert shows. */
        enum class Type { CALL, ALERT }

        /** The push's data as the app receives it (`r` and `s`). */
        val data: Map<String, String> get() = mapOf("r" to device, "s" to sealed)

        /** Never prints the payload's texts or the capability. */
        override fun toString(): String = "FakePush($device, $type, ${payload.id})"
    }

    /** What a module's notification came to (the result the hub reports to the module, before any answer). */
    sealed interface NotifyOutcome {
        /** Sent to this many devices. */
        data class Delivered(val devices: Int) : NotifyOutcome

        /** The person switched the kind off for the module. */
        data object Off : NotifyOutcome

        /** No device of the person takes the kind. */
        data object NoDevices : NotifyOutcome

        /** The hub sends no pushes, or the module may not send this to the person. */
        data object Refused : NotifyOutcome
    }

    /**
     * Puts a device of [person] (the viewer when null) on the hub as its registration would
     * (`PUT /api/me/devices/{device}`), and answers [entry] with the secret the hub made for it. A token another device
     * holds moves to this one, as the hub's registration does. Not a [HubApi] call: the app's own is [registerDevice].
     *
     * @param bundle the app id the pushes are sealed for.
     * @param voipToken the token calls go to; null: the device never rings.
     * @param alertToken the token alerts go to; null: the device takes no alerts.
     */
    fun addDevice(
        entry: PushDeviceEntry,
        bundle: String,
        person: String? = null,
        name: String = "Android",
        ring: Boolean = true,
        voipToken: String? = randomToken(),
        alertToken: String? = randomToken(),
    ): PushDeviceEntry = synchronized(lock) {
        val owner = person ?: db.viewer ?: throw IllegalStateException("nobody to add the device for")
        require(db.people.any { it.id == owner }) { "no person $owner" }
        require(entry.origin == HubOrigin.parse(origin)) { "the entry is another hub's" }
        require(db.push.devices.none { it.id == entry.deviceId }) { "the device id is taken" }
        check(!conditions.pushOff) { "this hub sends no pushes" }
        check(db.push.devices.count { it.person == owner } < MAX_DEVICES) { "$MAX_DEVICES devices at most" }
        require(voipToken == null || isToken(voipToken)) { "voip_token must be hex of 16 to 100 bytes" }
        require(alertToken == null || isToken(alertToken)) { "alert_token must be hex of 16 to 100 bytes" }
        val secret = WebAuthnWire.base64Url(ByteArray(SECRET_BYTES).also(random::nextBytes))
        val device = MDevice(
            id = entry.deviceId, person = owner, bundle = bundle, voipToken = voipToken?.lowercase(),
            alertToken = alertToken?.lowercase(), sealKey = entry.sealKey.copyOf(), name = name, ring = ring,
            secretHash = sha256(secret), createdAt = now(), lastUsedAt = null,
        )
        putDevice(device)
        entry.withSecret(secret)
    }

    // Notification switches (`fh:internal/notify/switches.go`; `notifySettings` and `setNotify` of `FakeHubPush.swift`)

    /**
     * The modules the person sees among the family's services that declare `notify`, with their switches. The mock
     * modules never declare `confirm`: no module of the mocks asks for confirmations.
     */
    private fun notifyModules(v: MPerson): List<NotifyModule> =
        visible(v.account).filter { switchOf(v.account, it.id).enabled && reachable(v, it) }.sortedBy { it.id }.mapNotNull { m ->
            val kinds = catalog.notify[m.id] ?: return@mapNotNull null
            val s = db.push.switches.firstOrNull { it.person == v.id && it.module == m.id }
            NotifyModule(
                id = m.id, name = m.manifest.name, kinds = kinds,
                alert = s?.alert ?: true, call = s?.call ?: true, confirm = s?.confirm ?: true,
            )
        }

    override suspend fun notifySettings(): NotifySettings {
        gate()
        return synchronized(lock) {
            val v = viewer()
            NotifySettings(
                push = !conditions.pushOff,
                modules = notifyModules(v),
                devices = db.push.devices.filter { it.person == v.id }.map(::deviceInfo),
            )
        }
    }

    override suspend fun setNotify(moduleId: String, kind: NotifyKind, on: Boolean) {
        gate()
        synchronized(lock) {
            val v = viewer()
            val m = notifyModules(v).firstOrNull { it.id == moduleId } ?: throw fail(404, "not_found", "no such module")
            if (!m.declares(kind)) throw fail(400, "invalid", "the module does not send that kind")
            val current = db.push.switches.firstOrNull { it.person == v.id && it.module == moduleId }
                ?: MNotifySwitch(v.id, moduleId)
            val next = when (kind) {
                NotifyKind.ALERT -> current.copy(alert = on)
                NotifyKind.CALL -> current.copy(call = on)
                NotifyKind.CONFIRM -> current.copy(confirm = on)
            }
            val all = db.push.switches
            val switches = if (current in all) all.map { if (it == current) next else it } else all + next
            db = db.copy(push = db.push.copy(switches = switches))
        }
    }

    // The person's devices (`fh:docs/PUSH.md`, "Devices"; `setDeviceRing` and `testDevice` of `FakeHubPush.swift`)

    override suspend fun setDeviceRing(deviceId: String, ring: Boolean): PushDevice {
        gate()
        return synchronized(lock) {
            ownedByViewer(viewer(), deviceId)
            updateDevice(deviceId) { it.copy(ring = ring) }
            deviceInfo(db.push.devices.first { it.id == deviceId })
        }
    }

    override suspend fun testDevice(deviceId: String, kind: NotifyKind): String {
        gate()
        return synchronized(lock) {
            val v = viewer()
            val d = ownedByViewer(v, deviceId)
            if (conditions.pushOff) throw fail(409, "push_off", "this hub sends no pushes")
            if (kind == NotifyKind.CALL || d.takesAlerts) {
                val since = now().minus(TEST_WINDOW)
                val recent = db.push.tests[v.id].orEmpty().filter { it > since }
                if (recent.size >= MAX_TESTS) throw fail(429, "rate_limited", "5 tests in 10 minutes")
                db = db.copy(push = db.push.copy(tests = db.push.tests + (v.id to recent + now())))
            } else {
                throw fail(400, "invalid", "the device takes no alerts")
            }
            test(d, kind).first
        }
    }

    private fun ownedByViewer(viewer: MPerson, deviceId: String): MDevice =
        db.push.devices.firstOrNull { it.id == deviceId && it.person == viewer.id }
            ?: throw fail(404, "not_found", "no such device")

    // This phone as a device (`fh:docs/PUSH.md`, "Devices", "Device keys" and "Android", family-hub v1.22.0)

    private fun deviceInfo(d: MDevice): PushDevice {
        fun fingerprint(key: String) = ConfirmFormat.fingerprint(ConfirmFormat.decodeKey(key))
        val keys = d.keys?.let { DeviceKeysInfo(fingerprint(it.sign), fingerprint(it.agree)) }
        return PushDevice(d.id, d.platform, d.name, keys, alerts = d.takesAlerts, ring = d.ring, lastUsedAt = d.lastUsedAt)
    }

    /** The hub's check of a registration's `keys` (Go's `confirm.DeviceKeys.Check`). */
    private fun checkKeys(keys: DeviceKeysWire, device: String) {
        try {
            val sign = ConfirmFormat.decodeKey(keys.sign)
            val agree = ConfirmFormat.decodeKey(keys.agree)
            if (sign.contentEquals(agree)) throw ConfirmException(ConfirmError.KEY)
            val proof = ConfirmFormat.decode(keys.proof) ?: throw ConfirmException(ConfirmError.SIGNATURE)
            ConfirmFormat.verify(sign, ConfirmCrypto.keysStatement(origin, device, sign, agree), proof)
        } catch (_: ConfirmException) {
            throw fail(400, "invalid", "keys must be two different P-256 keys and a proof by the signing key for this hub and device")
        }
    }

    /**
     * The hub's rules for an Android device. [Conditions.android] off is a hub whose operator did not name the app.
     * [Conditions.keysNeedStepUp] stands for a session of another passkey than the device's, which may set new keys only
     * after a fresh step-up.
     */
    override suspend fun registerDevice(deviceId: String, registration: DeviceRegistration): DeviceRegistered {
        gate()
        return synchronized(lock) {
            val v = viewer()
            if (conditions.pushOff) throw fail(409, "push_off", "this hub sends no pushes")
            if (!conditions.android || !PushDeviceEntry.isDeviceId(deviceId)) throw fail(400, "invalid", "platform must be ios or watchos")
            val kept = db.push.devices.firstOrNull { it.id == deviceId }
            if (kept != null && kept.person != v.id) throw fail(409, "device_taken", "the device id is taken")
            if (kept == null && db.push.devices.count { it.person == v.id } >= MAX_DEVICES) {
                throw fail(409, "too_many_devices", "$MAX_DEVICES devices at most")
            }
            val fcmToken = registration.fcmToken?.takeIf { conditions.takesFcm }
            val keys = registration.keys?.takeIf { conditions.confirm }
            keys?.let { checkKeys(it, deviceId) }
            if (keys != null && conditions.keysNeedStepUp && (keys.sign != kept?.keys?.sign || keys.agree != kept.keys.agree)) {
                viewer(stepUp = true)
            }
            if (kept != null) {
                val next = kept.copy(
                    sealKey = registration.sealKey.copyOf(),
                    keys = keys ?: kept.keys,
                    confirmFeatures = registration.confirmFeatures ?: kept.confirmFeatures,
                    lang = registration.lang ?: kept.lang,
                    fcmToken = fcmToken ?: kept.fcmToken,
                )
                putDevice(next)
                DeviceRegistered(deviceInfo(next))
            } else {
                val secret = WebAuthnWire.base64Url(ByteArray(SECRET_BYTES).also(random::nextBytes))
                val made = MDevice(
                    id = deviceId, person = v.id, bundle = registration.bundle, voipToken = null, alertToken = null,
                    sealKey = registration.sealKey.copyOf(), name = DeviceRegistration.DEVICE_NAME, ring = true,
                    secretHash = sha256(secret), createdAt = now(), lastUsedAt = null, keys = keys,
                    confirmFeatures = registration.confirmFeatures.orEmpty(), lang = registration.lang, fcmToken = fcmToken,
                )
                putDevice(made)
                DeviceRegistered(deviceInfo(made), secret)
            }
        }
    }

    override suspend fun deleteDevice(deviceId: String) {
        gate()
        synchronized(lock) {
            val v = viewer()
            if (db.push.devices.none { it.id == deviceId && it.person == v.id }) throw fail(404, "not_found", "no such device")
            db = db.copy(push = db.push.copy(devices = db.push.devices.filter { it.id != deviceId }))
        }
    }

    /** What a device registered under `confirm_features`; null for an unknown id. */
    fun confirmFeatures(ofDevice: String): List<String>? = synchronized(lock) {
        db.push.devices.firstOrNull { it.id == ofDevice }?.confirmFeatures
    }

    /** The tokens the hub keeps for a device, voip first; null for an unknown id. */
    fun tokens(ofDevice: String): Pair<String?, String?>? = synchronized(lock) {
        db.push.devices.firstOrNull { it.id == ofDevice }?.let { it.voipToken to it.alertToken }
    }

    /** The FCM token the hub keeps for an Android phone; null for none and for an unknown id. */
    fun fcmToken(ofDevice: String): String? = synchronized(lock) {
        db.push.devices.firstOrNull { it.id == ofDevice }?.fcmToken
    }

    /** The language a device registered; null for none and for an unknown id. */
    fun lang(ofDevice: String): String? = synchronized(lock) { db.push.devices.firstOrNull { it.id == ofDevice }?.lang }

    /**
     * FCM answered `UNREGISTERED` for the device's token: the hub drops the device with its keys and its secret
     * (`fh:docs/PUSH.md`, "FCM's answers").
     */
    fun dropUnregistered(device: String) = synchronized(lock) {
        db = db.copy(push = db.push.copy(devices = db.push.devices.filter { it.id != device }))
    }

    /** The hub clears a device's alert token, as the real one does after the relay's `410`. */
    fun clearAlertToken(ofDevice: String) = synchronized(lock) {
        updateDevice(ofDevice) { it.copy(alertToken = null) }
    }

    /**
     * A module's confirmation for [person] (the viewer when null), open until [expiresIn] from now: what
     * `GET /api/me/confirms` lists, newest first. Not a [HubApi] call: the module's own request is not the app's.
     *
     * @param receiver the receiver of a bundle: its name and the fingerprint of its identity key.
     * @param web the web app may approve it (`requires: any` and no bundle).
     */
    fun addConfirm(
        id: String,
        title: String,
        moduleId: String = "school",
        moduleName: String = "School diary · school",
        lines: List<String> = emptyList(),
        code: String = "4821",
        requires: String = "any",
        expiresIn: Duration = Duration.ofMinutes(5),
        person: String? = null,
        receiver: Pair<String, String>? = null,
        web: Boolean = requires == "any" && receiver == null,
    ) = synchronized(lock) {
        val owner = person ?: db.viewer ?: throw IllegalStateException("nobody to ask")
        require(db.people.any { it.id == owner }) { "no person $owner" }
        require(db.push.confirms.none { it.id == id }) { "the confirmation id is taken" }
        val at = now()
        val confirm = MConfirm(
            id = id, person = owner, module = moduleId, moduleName = moduleName,
            item = ConfirmItem(
                id = "$moduleId:$id", account = db.people.first { it.id == owner }.account, person = owner, title = title,
                lines = lines, code = code, requires = requires, createdAt = at.toString(),
                expiresAt = at.plus(expiresIn).toString(),
            ),
            takenAt = at, expiresAt = at.plus(expiresIn), web = web,
            receiver = receiver?.let { PendingConfirm.Receiver(it.first, it.second) },
            // The bundle of [receiver] is only said to be there, so no device could decide it.
            caps = if (receiver == null) confirmDevices(owner).associate { it.id to newCap() } else emptyMap(),
        )
        db = db.copy(push = db.push.copy(confirms = db.push.confirms + confirm))
    }

    /**
     * Ends an open confirmation as another device, the web app or the hub itself would: [state] is `approved`, `denied`,
     * `expired`, `no_devices`, … Not a [HubApi] call.
     */
    fun settleConfirm(id: String, state: String) = synchronized(lock) {
        require(db.push.confirms.any { it.id == id }) { "no confirmation $id" }
        db = db.copy(push = db.push.copy(confirms = db.push.confirms.map { if (it.id == id) it.copy(state = state) else it }))
    }

    /** The devices of [person] that can decide a confirmation: with device keys, and with a token for its push. */
    private fun confirmDevices(person: String) = db.push.devices.filter { it.person == person && it.takesAlerts && it.keys != null }

    private fun newCap() = WebAuthnWire.base64Url(ByteArray(CAP_BYTES).also(random::nextBytes))

    /**
     * Lets the fake module's [FakeConfirmKind.LOGIN], [FakeConfirmKind.SHOW] and [FakeConfirmKind.MISMATCH] name a bundle
     * the person's phone sealed and signed: only the phone holds its bundle key, so without it [askConfirm] answers null.
     */
    fun usePhone(sealer: PhoneSealer?) = synchronized(lock) { db = db.copy(push = db.push.copy(phone = sealer)) }

    /** The identity key of the fake module's receiver (65 bytes): what the phone pins. */
    fun receiverIdentity(): ByteArray = synchronized(lock) { db.push.receiver.identityKey }

    /**
     * The receiver gets a new identity key under the same id, a P-256 pair ([identity]; a random one when null): a phone that
     * pinned the old one must refuse it.
     */
    fun rotateReceiverIdentity(identity: KeyPair? = null) = synchronized(lock) {
        db = db.copy(push = db.push.copy(receiver = identity?.let { FakeReceiver(it) } ?: FakeReceiver()))
    }

    /**
     * The fake module asks [person] (the viewer when null) to confirm. A push goes to each of the person's devices with
     * device keys (with a bundle, only to the one whose key it is sealed to). Answers the hub's notification id; null when
     * no device can confirm (`no_devices`).
     */
    fun askConfirm(
        kind: FakeConfirmKind,
        moduleId: String = "school",
        person: String? = null,
        lifetime: Duration = CONFIRM_LIFETIME,
    ): String? = synchronized(lock) {
        val (p, m) = asked(moduleId, person) ?: return@synchronized null
        var targets = confirmDevices(p.id)
        val (base, receiver) = newConfirm(p, moduleId, lifetime)
        val item = when (kind) {
            FakeConfirmKind.PLAIN -> FakeConfirms.plain(base)
            FakeConfirmKind.SIGNUP, FakeConfirmKind.SIGNUP_RULES -> {
                targets = targets.filter { ConfirmMint.FEATURE in it.confirmFeatures }
                FakeConfirms.signup(base, receiver(), impossible = kind == FakeConfirmKind.SIGNUP_RULES)
            }
            FakeConfirmKind.LOGIN, FakeConfirmKind.SHOW, FakeConfirmKind.MISMATCH, FakeConfirmKind.FORGED -> {
                val binding = BundleBinding(origin, moduleId, p.account, p.id, FakeConfirms.FORM)
                val value = if (kind == FakeConfirmKind.FORGED) {
                    targets.firstOrNull()?.keys?.let { FakeConfirms.forged(it.agree, binding) }
                } else {
                    db.push.phone?.invoke(OpenedBundle(FakeConfirms.login, FakeConfirms.bound), binding)
                } ?: return@synchronized null
                val kid = DeviceBundle.parse(value).kid
                targets = targets.filter { ConfirmFormat.kid(ConfirmFormat.decodeKey(it.keys!!.agree)) == kid }.take(1)
                if (kind == FakeConfirmKind.SHOW) {
                    FakeConfirms.show(base, value)
                } else {
                    FakeConfirms.login(base, value, receiver(), mismatch = kind == FakeConfirmKind.MISMATCH)
                }
            }
        }
        deliver(item, targets, m)
    }

    /** The next confirmation's own texts, and what makes its receiver's short-lived key. */
    private fun newConfirm(p: MPerson, moduleId: String, lifetime: Duration): Pair<FakeConfirms.Base, () -> ConfirmReceiver> {
        val n = db.push.asked + 1
        db = db.copy(push = db.push.copy(asked = n))
        // Whole seconds, as a module writes them.
        val at = now().truncatedTo(ChronoUnit.SECONDS)
        val base = FakeConfirms.Base(
            id = "$moduleId:c_$n", account = p.account, person = p.id, code = (1000 + n * 7919 % 9000).toString(),
            created = at, expires = at.plus(lifetime),
        )
        return base to {
            val (kept, receiver) = db.push.receiver.withKey(origin, moduleId, "c_$n", at)
            db = db.copy(push = db.push.copy(receiver = kept))
            receiver
        }
    }

    /**
     * "Log in" of the saved login of [row]: its bundle, for the receiver. Only the phone whose key it is sealed to gets it;
     * null when that one cannot confirm.
     */
    private fun askConfirm(moduleId: String, person: String, row: String): String? {
        val (p, m) = asked(moduleId, person) ?: return null
        val login = db.push.logins["$person $row"] ?: return null
        val kid = DeviceBundle.parse(login.bundle).kid
        val targets = confirmDevices(person).filter { ConfirmFormat.kid(ConfirmFormat.decodeKey(it.keys!!.agree)) == kid }.take(1)
        if (targets.isEmpty()) return null
        val (base, receiver) = newConfirm(p, moduleId, CONFIRM_LIFETIME)
        return deliver(FakeConfirms.savedLogin(base, login, receiver()), targets, m)
    }

    /**
     * The fake module pairs a receiver (`fh:docs/CONTRACT.md`, "Pairing a receiver"): a confirmation that asks the person's
     * phone to pin [identity] (base64url; the waiting computer's by default) for a new receiver id. Only devices whose
     * registration lists `trust` get it; null when none can.
     */
    fun askPairing(
        identity: String = PAIRING_IDENTITY,
        name: String = PAIRING_NAME,
        moduleId: String = "school",
        person: String? = null,
        lifetime: Duration = PAIRING_LIFETIME,
    ): String? = synchronized(lock) {
        val (p, m) = asked(moduleId, person) ?: return@synchronized null
        val fingerprint = requireNotNull(FakeConfirms.fingerprint(identity)) { "identity is no key" }
        val n = db.push.asked + 1
        db = db.copy(push = db.push.copy(asked = n))
        val at = now().truncatedTo(ChronoUnit.SECONDS)
        val item = ConfirmItem(
            id = "$moduleId:pair:rcv_pair_$n", account = p.account, person = p.id, title = "Pair $name?",
            lines = listOf("Code: $fingerprint", "For: Paseo"), code = fingerprint.take(4), requires = "device",
            createdAt = at.toString(), expiresAt = at.plus(lifetime).toString(),
            trust = ConfirmTrust("rcv_pair_$n", name, identity),
        )
        deliver(item, confirmDevices(p.id).filter { ConfirmTrust.FEATURE in it.confirmFeatures }, m)
    }

    /** Whom the module asks and the module; null when the hub would not take its request. */
    private fun asked(moduleId: String, person: String?): Pair<MPerson, MModule>? {
        if (conditions.pushOff || !conditions.confirm) return null
        val p = db.people.firstOrNull { it.id == (person ?: db.viewer) } ?: return null
        val m = visible(p.account).firstOrNull { it.id == moduleId } ?: return null
        return p to m
    }

    /**
     * The hub takes the module's item: a confirmation with a capability per device, and a push to each unless the person
     * switched the module's confirmations off (it still waits in the list). Null without a device.
     */
    private fun deliver(item: ConfirmItem, targets: List<MDevice>, m: MModule): String? {
        if (targets.isEmpty()) return null
        val at = now()
        val lately = db.push.confirms.count {
            it.person == item.person && it.module == m.id && it.urgent && it.takenAt > at.minus(Duration.ofHours(1))
        }
        val receiver = item.bundle?.receiver ?: item.mint?.receiver
        val c = MConfirm(
            id = newId("ntf"), person = item.person, module = m.id, moduleName = m.manifest.name, item = item,
            takenAt = at, expiresAt = Instant.parse(item.expiresAt), web = false,
            receiver = receiver?.let { PendingConfirm.Receiver(it.name, FakeConfirms.fingerprint(it.identity).orEmpty()) }
                ?: item.trust?.let { PendingConfirm.Receiver(it.name, FakeConfirms.fingerprint(it.identity).orEmpty()) },
            caps = targets.associate { it.id to newCap() }, urgent = lately < CONFIRM_URGENT_PER_HOUR,
        )
        db = db.copy(push = db.push.copy(confirms = db.push.confirms + c))
        val switch = db.push.switches.firstOrNull { it.person == item.person && it.module == m.id }
        if (switch?.confirm == false) return c.id
        for (d in targets) {
            val payload = PushPayload(
                hub = origin, kind = PushKind.CONFIRM, id = c.id, module = m.id, moduleName = c.moduleName, title = item.title,
                urgent = c.urgent, code = item.code, t0 = at.toEpochMilli(), exp = c.expiresAt.toEpochMilli(),
                cap = c.caps[d.id], api = origin + PUBLIC_NOTIFY_PATH,
            )
            val push = FakePush(d.id, FakePush.Type.ALERT, PushSeal.seal(payload, d.sealKey, d.bundle, d.id), payload)
            db = db.copy(push = db.push.copy(pushes = db.push.pushes + push))
        }
        return c.id
    }

    /** How a confirmation stands, as the fake module would get it; null for an unknown id. */
    fun confirmResult(id: String): FakeConfirmResult? = synchronized(lock) {
        db.push.confirms.firstOrNull { it.id == id }?.let { c ->
            FakeConfirmResult(
                state = document(c, null).state, reason = c.answer?.reason.orEmpty(), signed = c.answer?.isSigned == true,
                envelope = c.envelope, bundle = c.answer?.bundle,
            )
        }
    }

    /** The confirmation of [ref], whose capability must be its device's. */
    private fun confirmOf(ref: PushConfirmRef): MConfirm = db.push.confirms.firstOrNull {
        it.id == ref.id && ref.origin == HubOrigin.parse(origin) && it.caps[ref.device] == ref.cap
    } ?: throw fail(404, "not_found", "not found")

    override suspend fun confirmation(ref: PushConfirmRef): ConfirmDocument {
        gate()
        return synchronized(lock) { document(confirmOf(ref), null) }
    }

    /** The hub's checks of a phone's answer, in the hub's order: whose it is, its end, the device, what it carries, its signature. */
    override suspend fun answerConfirmation(ref: PushConfirmRef, answer: ConfirmAnswerBody) {
        gate()
        synchronized(lock) {
            if (answer.cap != ref.cap || answer.device != ref.device) throw fail(404, "not_found", "not found")
            val c = confirmOf(ref)
            c.state?.let { state ->
                // The same answer again succeeds.
                if (c.answer != null && c.answer.sig == answer.sig && c.answer.decidedAt == answer.decidedAt &&
                    c.answer.decision == answer.decision && c.answer.reason == answer.reason && c.answer.device == answer.device
                ) {
                    return@synchronized
                }
                throw if (state == "expired") fail(410, "expired", "the confirmation has expired") else decided(state)
            }
            // Decided before its end and received a little after it: still taken.
            if (answer.decidedAt > c.expiresAt.toEpochMilli() || now() > c.expiresAt.plus(CONFIRM_GRACE)) {
                throw fail(410, "expired", "the confirmation has expired")
            }
            val keys = db.push.devices.firstOrNull { it.id == answer.device && it.person == c.person }?.keys
                ?: throw fail(400, "invalid", "not a device that can confirm")
            FakeConfirms.problem(origin, c.module, c.item, keys, answer)?.let { throw fail(400, "invalid", it) }
            val opened = answer.envelope?.let {
                db.push.receiver.open(it, origin, c.module, c.item.id)
                    ?: throw fail(400, "invalid", "the envelope is not sealed to the receiver's key")
            }
            val done = c.copy(state = answer.decision.wire, answer = answer, envelope = opened?.second)
            db = db.copy(
                push = db.push.copy(
                    confirms = db.push.confirms.map { if (it.id == c.id) done else it },
                    receiver = opened?.first ?: db.push.receiver,
                ),
            )
        }
    }

    /** What a confirmation came to; null while it is open. */
    fun confirmState(id: String): String? = synchronized(lock) { db.push.confirms.first { it.id == id }.state }

    /** Every push sent so far, oldest first. */
    fun sentPushes(): List<FakePush> = synchronized(lock) { db.push.pushes }

    /** Every push sent so far, and forgets them: what the app's fake launch hands to its push handler. */
    fun takePushes(): List<FakePush> = synchronized(lock) {
        val pushes = db.push.pushes
        db = db.copy(push = db.push.copy(pushes = emptyList()))
        pushes
    }

    /** The state of a call, as the hub keeps it; null for an unknown id. */
    fun callPhase(id: String): CallState? = synchronized(lock) {
        val i = db.push.calls.indexOfFirst { it.id == id }
        if (i < 0) return@synchronized null
        val c = settle(i)
        CallState(c.state, c.by)
    }

    /**
     * A module's notification to a person (the viewer unless [person] is given), with the hub's checks: the module
     * declares the kind and is on for the person's family, the person sees it (an owner who left them out of it stops
     * it), the person's switch, their devices. A call rings for [ringFor].
     */
    fun notify(
        moduleId: String,
        kind: NotifyKind,
        title: String,
        body: String? = null,
        speech: String? = null,
        url: String? = null,
        urgent: Boolean = false,
        ringFor: Duration = RING,
        person: String? = null,
    ): NotifyOutcome = synchronized(lock) {
        val pid = person ?: db.viewer
        val p = db.people.firstOrNull { it.id == pid }
        val m = db.modules.firstOrNull { it.id == moduleId }
        if (kind == NotifyKind.CONFIRM || conditions.pushOff || p == null || m == null ||
            !switchOf(p.account, m.id).enabled || !reachable(p, m) || catalog.notify[m.id]?.contains(kind) != true
        ) {
            return@synchronized NotifyOutcome.Refused
        }
        val switch = db.push.switches.firstOrNull { it.person == p.id && it.module == m.id }
        val on = if (kind == NotifyKind.ALERT) switch?.alert ?: true else switch?.call ?: true
        if (!on) return@synchronized NotifyOutcome.Off
        val targets = db.push.devices.filter { d ->
            d.person == p.id && if (kind == NotifyKind.CALL) d.ring && d.takesCalls else d.takesAlerts
        }
        val base = PushPayload(
            hub = origin, kind = if (kind == NotifyKind.CALL) PushKind.CALL else PushKind.ALERT, id = newId("ntf"),
            module = m.id, moduleName = m.manifest.name, title = title, body = body, speech = speech, url = url,
            urgent = urgent,
        )
        seal(base, targets, ringFor.takeIf { kind == NotifyKind.CALL }, p.id)
        if (targets.isEmpty()) NotifyOutcome.NoDevices else NotifyOutcome.Delivered(targets.size)
    }

    /**
     * The hub's own test call to [device], without the route's session and limit: for tests of what a phone does with
     * one. No module and no words of its own.
     */
    fun testCall(device: String): NotifyOutcome = synchronized(lock) {
        test(db.push.devices.first { it.id == device }, NotifyKind.CALL)
    }.second

    /** A test goes whatever the device's «ring»; without a token a call ends `no_devices`. */
    private fun test(d: MDevice, kind: NotifyKind): Pair<String, NotifyOutcome> {
        val call = kind == NotifyKind.CALL
        val targets = listOf(d).filter { if (call) it.takesCalls else it.takesAlerts }
        val id = newId("ntf")
        seal(PushPayload(hub = origin, kind = PushKind.TEST, id = id), targets, RING.takeIf { call }, d.person)
        return id to if (targets.isEmpty()) NotifyOutcome.NoDevices else NotifyOutcome.Delivered(targets.size)
    }

    /**
     * Seals [base] to every device of [person], with `t0` (the same in every push of it); a call also gets its end, a
     * capability per device and a call record.
     */
    private fun seal(base: PushPayload, devices: List<MDevice>, ringFor: Duration?, person: String) {
        val t0 = now()
        val exp = ringFor?.let { t0.plus(it) }
        val caps = mutableMapOf<String, String>()
        for (d in devices) {
            var p = base.copy(t0 = t0.toEpochMilli())
            if (exp != null) {
                val cap = WebAuthnWire.base64Url(ByteArray(CAP_BYTES).also(random::nextBytes))
                caps[d.id] = cap
                p = p.copy(exp = exp.toEpochMilli(), cap = cap, api = origin + PUBLIC_NOTIFY_PATH)
            }
            val sealed = PushSeal.seal(p, d.sealKey, d.bundle, d.id)
            val push = FakePush(d.id, if (exp == null) FakePush.Type.ALERT else FakePush.Type.CALL, sealed, p)
            db = db.copy(push = db.push.copy(pushes = db.push.pushes + push))
            updateDevice(d.id) { it.copy(lastUsedAt = t0) }
        }
        if (exp != null && caps.isNotEmpty()) {
            val call = MCall(base.id, person, base.module.orEmpty(), caps, exp)
            db = db.copy(push = db.push.copy(calls = db.push.calls + call))
        }
    }

    private fun updateDevice(id: String, change: (MDevice) -> MDevice) {
        db = db.copy(push = db.push.copy(devices = db.push.devices.map { if (it.id == id) change(it) else it }))
    }

    /**
     * Stores [d], settling the other devices that hold one of its tokens as the hub does (`fh:internal/notify/devices.go`,
     * `replaceHolders`): a device of the same person is its reinstall and goes; on another person's device only that
     * token is cleared.
     */
    private fun putDevice(d: MDevice) {
        val tokens = setOfNotNull(d.voipToken, d.alertToken)
        fun held(t: String?) = t != null && t in tokens
        // An FCM token is only ever matched against another one.
        fun heldFcm(o: MDevice) = o.fcmToken != null && o.fcmToken == d.fcmToken
        val devices = db.push.devices.mapNotNull { o ->
            when {
                o.id == d.id -> d
                !held(o.voipToken) && !held(o.alertToken) && !heldFcm(o) -> o
                o.person == d.person -> null
                else -> o.copy(
                    voipToken = o.voipToken.takeUnless(::held),
                    alertToken = o.alertToken.takeUnless(::held),
                    fcmToken = o.fcmToken.takeUnless { heldFcm(o) },
                )
            }
        }
        val added = db.push.devices.none { it.id == d.id }
        db = db.copy(push = db.push.copy(devices = if (added) devices + d else devices))
    }

    // The public notify API (`fh:docs/PUSH.md`, "The device's own updates" and "Calls"): no session.

    /**
     * The entry's device when its secret is the one the hub made. An entry without a secret is `invalid`, as
     * `PublicNotifyClient` refuses it before sending; anything else wrong is the hub's one `not_found`.
     */
    private fun ownDevice(entry: PushDeviceEntry): MDevice {
        val secret = entry.secret
        if (secret.isNullOrEmpty()) throw fail(400, "invalid", "the device has no secret: register it first")
        val d = db.push.devices.firstOrNull { it.id == entry.deviceId }
        if (entry.origin != HubOrigin.parse(origin) || d == null ||
            !MessageDigest.isEqual(d.secretHash, sha256(secret))
        ) {
            throw fail(404, "not_found", "not found")
        }
        return d
    }

    override suspend fun updateTokens(entry: PushDeviceEntry, voipToken: String?, alertToken: String?) {
        gate()
        synchronized(lock) {
            val d = ownDevice(entry)
            if (voipToken != null && !isToken(voipToken)) {
                throw fail(400, "invalid", "voip_token must be hex of 16 to 100 bytes")
            }
            if (alertToken != null && alertToken.isNotEmpty() && !isToken(alertToken)) {
                throw fail(400, "invalid", "alert_token must be hex of 16 to 100 bytes")
            }
            putDevice(
                d.copy(
                    voipToken = voipToken?.lowercase() ?: d.voipToken,
                    alertToken = if (alertToken == null) d.alertToken else alertToken.lowercase().ifEmpty { null },
                    lastUsedAt = now(),
                ),
            )
        }
    }

    override suspend fun updateFcmToken(entry: PushDeviceEntry, fcmToken: String) {
        gate()
        synchronized(lock) {
            val d = ownDevice(entry)
            if (d.platform != DeviceRegistration.PLATFORM || DeviceRegistration.pushToken(fcmToken) == null) {
                throw fail(400, "invalid", "fcm_token must be an FCM registration token")
            }
            putDevice(d.copy(fcmToken = fcmToken, lastUsedAt = now()))
        }
    }

    override suspend fun deleteDevice(entry: PushDeviceEntry) {
        gate()
        synchronized(lock) {
            val d = ownDevice(entry)
            db = db.copy(push = db.push.copy(devices = db.push.devices.filter { it.id != d.id }))
        }
    }

    /** A ringing call ends `missed` once 15 seconds after `exp` have come. Answers the call as it is now. */
    private fun settle(i: Int): MCall {
        val c = db.push.calls[i]
        if (c.state != CallPhase.Ringing || now() < c.exp.plus(MISSED_AFTER)) return c
        val missed = c.copy(state = CallPhase.Missed)
        db = db.copy(push = db.push.copy(calls = db.push.calls.mapIndexed { j, x -> if (j == i) missed else x }))
        return missed
    }

    /** The call's index; with [ownCap] the capability must be the one of [call]'s device, else any of the call. */
    private fun callIndex(call: PushCall, ownCap: Boolean): Int {
        val i = db.push.calls.indexOfFirst { it.id == call.id }
        val c = db.push.calls.getOrNull(i)
        val known = c != null && if (ownCap) c.caps[call.device] == call.cap else call.cap in c.caps.values
        if (call.origin != HubOrigin.parse(origin) || !known) throw fail(404, "not_found", "not found")
        settle(i)
        return i
    }

    /**
     * Whether the owner left the call's person out of its module since it rang (`fh:internal/notify/calls.go`,
     * `getCall`): the call reads `missed` and takes no answer. The module switched off for the family changes nothing,
     * and so does a person the hub no longer has (`leftOutOf` in `fh:internal/notify/access.go`). Not real: the hub
     * would also end such a call on its next round; the fake has no rounds, so the call rings again once the person is
     * let back in before its end.
     */
    private fun leftOut(c: MCall): Boolean {
        val p = db.people.firstOrNull { it.id == c.person } ?: return false
        return !allows(switchOf(p.account, c.module).access, p)
    }

    override suspend fun callState(call: PushCall): CallState {
        gate()
        return synchronized(lock) {
            // The index first: `callIndex` settles the call, which replaces the list.
            val i = callIndex(call, ownCap = false)
            val c = db.push.calls[i]
            if (leftOut(c)) CallState(CallPhase.Missed) else CallState(c.state, c.by)
        }
    }

    override suspend fun answer(call: PushCall) = decide(call, CallPhase.Answered)

    override suspend fun decline(call: PushCall) = decide(call, CallPhase.Declined)

    private suspend fun decide(call: PushCall, phase: CallPhase) {
        gate()
        synchronized(lock) {
            val i = callIndex(call, ownCap = true)
            if (leftOut(db.push.calls[i])) throw fail(404, "not_found", "not found")
            if (db.push.calls[i].state != CallPhase.Ringing) return@synchronized
            val by = db.push.devices.firstOrNull { it.id == call.device }?.name ?: "Android"
            db = db.copy(
                push = db.push.copy(
                    calls = db.push.calls.mapIndexed { j, c -> if (j == i) c.copy(state = phase, by = by) else c },
                ),
            )
        }
    }

    private fun randomToken(): String =
        ByteArray(PUSH_TOKEN_BYTES).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    // Tunnels

    private fun tunnelViewer(scope: TunnelScope, stepUp: Boolean = false) {
        viewer(owner = scope == TunnelScope.Family, superadmin = scope == TunnelScope.Hub, stepUp = stepUp)
    }

    private fun keptTunnel(scope: TunnelScope): FakeTunnel =
        FakeTunnels.settle(db.tunnels[scope] ?: throw fail(404, "not_found", "this hub has no tunnels"), now())

    /** Keeps [tunnel]; [write] is its line of [tunnelWrites], null for a read. */
    private fun keepTunnel(tunnel: FakeTunnel, write: String? = null): TunnelState {
        db = db.copy(tunnels = db.tunnels + (tunnel.state.scope to tunnel), tunnelWrites = db.tunnelWrites + listOfNotNull(write))
        return tunnel.state
    }

    override suspend fun tunnel(scope: TunnelScope): TunnelState {
        gate()
        return synchronized(lock) {
            tunnelViewer(scope)
            keepTunnel(keptTunnel(scope))
        }
    }

    override suspend fun uploadTunnelProfile(scope: TunnelScope, conf: String): TunnelState {
        gate()
        return synchronized(lock) {
            tunnelViewer(scope, stepUp = true)
            val t = keptTunnel(scope)
            if (!t.state.available) throw fail(503, "unavailable", "this server cannot run tunnels")
            when (val parsed = FakeTunnels.parse(conf, now())) {
                is FakeTunnels.Parsed.Refused -> throw HubError(
                    HubErrorCode.Other("invalid_profile"), 400, "the profile is refused",
                    details = buildJsonObject { putJsonArray("problems") { parsed.problems.forEach { addProblem(it) } } },
                )
                is FakeTunnels.Parsed.Taken -> {
                    audit("tunnel.profile")
                    keepTunnel(FakeTunnels.uploaded(t, parsed.profile, now()), "profile")
                }
            }
        }
    }

    private fun JsonArrayBuilder.addProblem(problem: TunnelProblem) = addJsonObject {
        put("code", problem.code)
        put("line", problem.line)
        put("message", problem.message)
        put("warning", problem.warning)
    }

    override suspend fun removeTunnel(scope: TunnelScope) {
        gate()
        synchronized(lock) {
            tunnelViewer(scope, stepUp = true)
            keepTunnel(FakeTunnels.removed(keptTunnel(scope)), "remove")
            audit("tunnel.remove")
        }
    }

    override suspend fun setTunnelKillSwitch(scope: TunnelScope, on: Boolean): TunnelState {
        gate()
        return synchronized(lock) {
            tunnelViewer(scope)
            keepTunnel(FakeTunnels.withKillSwitch(keptTunnel(scope), on), "settings kill_switch=$on")
        }
    }

    override suspend fun setTunnelModule(scope: TunnelScope, moduleId: String, update: TunnelModuleUpdate): TunnelState {
        gate()
        return synchronized(lock) {
            tunnelViewer(scope)
            val t = keptTunnel(scope)
            val row = t.state.modules.firstOrNull { it.id == moduleId }
                ?: throw fail(404, "not_found", "the tunnel may not route this module")
            if (update.on && !row.on && !row.eligible) throw fail(400, "invalid", "this row can only be turned off")
            if (update.opensHome(row)) tunnelViewer(scope, stepUp = true)
            keepTunnel(
                FakeTunnels.withModule(t, moduleId, update),
                "module $moduleId on=${update.on} kill_switch=${update.killSwitch} lan=${update.lan}",
            )
        }
    }

    override suspend fun checkTunnel(scope: TunnelScope): TunnelCheck {
        gate()
        return synchronized(lock) {
            tunnelViewer(scope)
            val t = keptTunnel(scope)
            if (!t.state.available) throw fail(503, "unavailable", "this server cannot run tunnels")
            if (t.state.profile == null) throw fail(409, "no_profile", "no profile")
            if (!t.state.applied) throw fail(409, "not_applied", "not applied yet")
            val checked = FakeTunnels.checked(t, now()) ?: throw fail(429, "rate_limited", "6 checks a minute")
            keepTunnel(checked, "check").check!!
        }
    }

    override suspend fun removeBrokenTunnel(account: String) {
        gate()
        synchronized(lock) {
            tunnelViewer(TunnelScope.Hub, stepUp = true)
            val t = keptTunnel(TunnelScope.Hub)
            val left = t.state.broken.filter { it.account != account }
            if (left.size == t.state.broken.size) throw fail(404, "not_found", "no broken tunnel of this account")
            keepTunnel(t.copy(state = t.state.copy(broken = left)), "broken $account")
            audit("tunnel.broken.remove", target = account)
        }
    }

    companion object {
        /** How long an uploaded profile stays `applying`. */
        val TUNNEL_APPLY: Duration = FakeTunnels.APPLY

        /** A WireGuard profile the fake hub takes, and one it refuses with three problems (lines 3, 6 and 11). */
        val GOOD_TUNNEL_CONF: String = FakeTunnels.GOOD_CONF
        val BAD_TUNNEL_CONF: String = FakeTunnels.BAD_CONF

        const val DEFAULT_ORIGIN = "https://hub.example.org"

        /** The address of the demo's hub. */
        const val DEMO_ORIGIN = "https://hub.example.com"

        /** The browser sample's live screens: the one its assistant waits at (the attention card), and the one to watch. */
        const val LIVE_HANDOFF = FakeElements.HANDOFF
        const val LIVE_WATCH = FakeElements.WATCH

        private const val PATH_MUST_BE_EMPTY =
            "invalid: path must be empty: a module's hub-module.yaml and Dockerfile are at its repo's root"
        private const val COMMIT_LENGTH = 40
        private const val SHORT_COMMIT = 12
        private const val JOB_ID_LENGTH = 8

        /** The step-up window. */
        val STEP_UP_WINDOW: Duration = Duration.ofMinutes(5)

        /** The invites an owner may revoke: a member's and a co-owner's (the other kinds are links of the hub itself). */
        private val OPEN_INVITE_KINDS = setOf(InviteKind.Member, InviteKind.Owner)

        /** A session idle for this long is gone from the list. */
        private val IDLE_TIMEOUT: Duration = Duration.ofHours(12)

        /** A session's absolute end. */
        private val SESSION_LIFETIME: Duration = Duration.ofDays(7)

        /** A device or recovery link's lifetime. */
        private val LINK_LIFETIME: Duration = Duration.ofHours(24)

        /** App connect (NATIVE.md): how long an approval waits for its exchange, and the exchange's device link for its use. */
        private val GRANT_LIFETIME: Duration = Duration.ofMinutes(2)
        private val GRANT_LINK_LIFETIME: Duration = Duration.ofMinutes(10)

        /** The live approvals one person may have. */
        private const val MAX_GRANTS = 5

        /** The app the audit names when an attestation was checked. */
        const val ATTESTED_APP = "org.example.familyhub"

        /** Device links that may wait at once (`gk:docs/NATIVE.md`, "Device links"). */
        private const val MAX_DEVICE_LINKS = 5

        /** The address every entry the fake adds comes from. */
        private const val AUDIT_IP = "203.0.113.7"

        /** The page's size when a read gives none. */
        private const val DEFAULT_AUDIT_LIMIT = 50

        /** The app's name, as `auth.Options.Apps` names it, and the platform its User-Agent gives. */
        private const val APP = "Family Hub AI"
        private const val PLATFORM = "Android"

        private const val ES256 = -7
        private const val RS256 = -257
        private const val CEREMONY_TIMEOUT_MS = 300_000
        private const val CHALLENGE_BYTES = 32

        /** 32 bytes: 43 characters of base64url, as the hub's tokens. */
        private const val TOKEN_BYTES = 32
        private const val ID_LENGTH = 16

        /** The hub's limit on the people of one access list. */
        private const val MAX_ACCESS_PEOPLE = 100

        /** A sealed value's longest text and its ciphertext's size (RSA 3072). */
        private const val MAX_VALUE_BYTES = 4096
        private const val MAX_TEXTAREA_BYTES = 16_000
        private const val MAX_SEALED_LENGTH = 4096
        private const val SEALED_BYTES = 384

        /** How long a call rings unless the module says otherwise. */
        private val RING: Duration = Duration.ofSeconds(45)

        /** A ringing call is `missed` this long after `exp`. */
        private val MISSED_AFTER: Duration = Duration.ofSeconds(15)

        /** The public notify API's path, as a call's `api` names it after the hub's origin. */
        private const val PUBLIC_NOTIFY_PATH = "/api/notify/public/v1"

        /** The devices a person may have on a hub. */
        private const val MAX_DEVICES = 8

        /** The device tests a person may ask for in [TEST_WINDOW]. */
        private const val MAX_TESTS = 5
        private val TEST_WINDOW: Duration = Duration.ofMinutes(10)

        /** How long the fake module's confirmations wait. */
        private val CONFIRM_LIFETIME: Duration = Duration.ofMinutes(2)
        private val PAIRING_LIFETIME: Duration = Duration.ofMinutes(5)

        /** Confirmations of one module in an hour that break through Do Not Disturb (`contract.ConfirmUrgentPerHour`). */
        private const val CONFIRM_URGENT_PER_HOUR = 3

        /**
         * The identity key of the computer waiting to be paired on the fake module: a fixed made-up key, iOS's
         * (`FakeHub.pairingIdentity`), so a test knows its code.
         */
        const val PAIRING_IDENTITY =
            "BAaodq3u0SZaIo92E78PhSIVZvidUDPwyCF71NKuvdr1OH2FRsIohaFt8_jSEa0Vszg9yjPKhRztdcGdXe__Oh0"
        const val PAIRING_NAME = "macbook-pro"

        /** Its code, as its QR code holds it. */
        const val PAIRING_CODE = "G3SPNJHPMOQ63LEQ"

        /** A key nobody scanned: what a lying hub or module would have the phone pin in its place. */
        const val STRANGER_IDENTITY =
            "BBK0oKq5MLaMyylJCHQQVkKniTgSdluuHa47yyAPSmcTRJU3q4mIRsjzjM10jNUzobLkqnBbTWzuAGkZPvWFRmo"
        const val STRANGER_CODE = "TFRXTRSZ6LJPGUV6"

        /** How long the hub still lists a confirmation after its `expires_at` (`fh:docs/PUSH.md`: the phone's grace). */
        private val CONFIRM_GRACE: Duration = Duration.ofSeconds(15)

        /** A device's secret and a call's capability: 32 bytes, 43 characters of base64url. */
        private const val SECRET_BYTES = 32
        private const val CAP_BYTES = 32

        /** The bytes of a made-up push token. */
        private const val PUSH_TOKEN_BYTES = 32

        /** A push token's bytes, as the hub takes them (`fh:internal/notify/devices.go`, `token`). */
        private const val MIN_PUSH_TOKEN_BYTES = 16
        private const val MAX_PUSH_TOKEN_BYTES = 100

        /** Hex of 16 to 100 bytes, either case (the hub lowercases it). */
        private fun isToken(s: String): Boolean =
            s.length % 2 == 0 && s.length / 2 in MIN_PUSH_TOKEN_BYTES..MAX_PUSH_TOKEN_BYTES &&
                s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

        private fun sha256(s: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(s.encodeToByteArray())
    }
}
