package familyhub.fakehub

import familyhub.hubkit.confirm.ConfirmAnswerBody
import familyhub.hubkit.confirm.ConfirmEnvelope
import familyhub.hubkit.confirm.ConfirmItem
import familyhub.hubkit.confirm.DeviceKeysWire
import familyhub.hubkit.confirm.PendingConfirm
import familyhub.hubkit.models.DeviceRegistration
import familyhub.hubkit.models.DeployerJob
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.ManifestTool
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.ModuleAlert
import familyhub.hubkit.models.ModuleManifest
import familyhub.hubkit.models.ModuleState
import familyhub.hubkit.models.RecoveryNotice
import familyhub.hubkit.models.Role
import familyhub.hubkit.models.SealKey
import familyhub.hubkit.models.SessionKind
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.models.SetupScope
import familyhub.hubkit.models.SetupStep
import familyhub.hubkit.models.TunnelScope
import familyhub.hubkit.push.CallPhase
import familyhub.hubkit.push.NotifyKind
import familyhub.hubkit.tabs.ModuleTab
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionStyle
import familyhub.hubkit.tabs.TabBadge
import familyhub.hubkit.tabs.TabEmpty
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.TabRow
import familyhub.hubkit.tabs.TabSection
import familyhub.hubkit.tabs.TabTone
import java.time.Duration
import java.time.Instant

/*
 * The in-memory state of FakeHub and its seed: a port of `fh:ios/HubKit/Sources/HubKit/Fakes/FakeHubSeed.swift`
 * (itself a port of the hub web's mocks, `web/src/mocks`), made-up people and modules included, so the same names
 * and counts show on both phones.
 *
 * Ported: what `discovery`, the links' redemption and the sign-in, `me`, `account`, `passkeys`, `sessions` and the
 * family's modules read: accounts, people, invites, modules with their setup fields and icons, the per-account
 * switches, passkeys, sessions and the assistants' grants (the connections), the recovery notices, for the scenarios of
 * [Scenario]; and of the pushes, the devices, the modules' notifications and calls ([PushState]). The rest of the iOS
 * state (audit, the allowlist, deployer jobs, alerts, the push switches' API, tab documents) joins FakeHub with the calls
 * that read it. The personal setups and the tab pins are here.
 */

/** The web mocks' scenarios (`?mock=<name>`), with the same names. */
enum class Scenario(val wire: String) {
    /** Alice: the owner of "Our Family" and the superadmin; three families, three modules. */
    Default("default"),

    /** Bob, a member of Alice's family. */
    Member("member"),

    /** Nobody signed in. */
    SignedOut("signed-out"),

    /** Only Alice, no modules. */
    Fresh("fresh"),

    /** The school diary refuses the saved login, the photo album does not answer, hello failed. */
    Trouble("trouble"),

    /**
     * As [Default], and the allowlist also holds a repo whose plan comes back with fatal findings
     * (`github.com/example/fatal-module`) and one whose plan fails with `502 upstream`
     * (`github.com/example/unplannable-module`).
     */
    PlanProblems("plan-problems"),
    /** The first «Delete everything» fails in the school diary. */
    DeleteFails("delete-fails"),

    /** The family still holds the data of a module that is not installed («weather»). */
    DeleteKept("delete-kept"),

    /** A personal service (the notebook) on for the family: Bob signed in to his, Alice not yet. */
    Personal("personal"),

    /** As [Personal], seen by Bob. */
    PersonalMember("personal-member"),

    /** The notebook switched off for the family, seen by Bob, who is still signed in to it. */
    PersonalOff("personal-off"),

    /** The notebook switched off, seen by Alice, who is signed in to it too. */
    PersonalOffOwner("personal-off-owner"),

    /** The notebook hidden from the family by the superadmin, while Alice and Bob are signed in to it. */
    PersonalHidden("personal-hidden"),

    /** The app's "Try the demo": a made-up family, in the app's language ([DemoData]). */
    Demo("demo"),

    /** The demo's data with the hub's own rules of self-deletion, seen by Bella, a member: `allowed`. */
    LeaveMember("leave-member"),

    /** As [LeaveMember], seen by Sam, an owner while Alice, another owner, remains: `allowed`. */
    LeaveOwner("leave-owner"),

    /** As [LeaveMember], seen by Morgan, the only owner of the Hilltop Family: `last_owner`. */
    LeaveLastOwner("leave-last-owner"),

    /** As [LeaveMember], seen by Alice, the hub's superadmin: `superadmin`. */
    LeaveSuperadmin("leave-superadmin"),
    ;

    /** The viewer of a «delete my account» scenario, one of the demo's people; null for any other scenario. */
    internal val leaveViewer: String?
        get() = when (this) {
            LeaveMember -> "per_bella"
            LeaveOwner -> "per_sam"
            LeaveLastOwner -> "per_morgan"
            LeaveSuperadmin -> "per_alice"
            else -> null
        }

    /** The scenario runs on the demo's data. */
    internal val usesDemoData: Boolean get() = this == Demo || leaveViewer != null

    companion object {
        /** The scenario named on the wire, or null for a name that is not ported (yet). */
        fun fromWire(name: String): Scenario? = entries.firstOrNull { it.wire == name }
    }
}

internal data class MAccount(val id: String, val name: String, val createdAt: Instant)

internal data class MPerson(
    val id: String,
    val account: String,
    val name: String,
    val role: Role,
    val superadmin: Boolean,
    val joinedAt: Instant,
)

internal enum class InviteKind { Setup, Owner, Member, Device, Recovery }

internal data class MInvite(
    val id: String,
    val token: String,
    val kind: InviteKind,
    val account: String?,
    val name: String,
    val createdAt: Instant,
    val expiresAt: Instant,
    val used: Boolean = false,
    /** device: the person; recovery: the target. */
    val personId: String? = null,
    val createdBy: String? = null,
)

/** What the hub knows of a module from its manifest and the deployer. */
internal data class MModule(
    val id: String,
    val state: ModuleState,
    /** Everyone, or only these accounts (`visibility`). */
    val visibleToAll: Boolean,
    val visibleTo: List<String> = emptyList(),
    val manifest: Manifest,
    /** The repo the deployer installed it from, "github.com/owner/name". */
    val repo: String = "",
    /** The directory in the repo: "" (a module is its repo's root), or a folder an older install used. */
    val path: String = "",
    val commit: String = "",
    /** The version the module ran before the last deploy: what a rollback goes back to. */
    val prevCommit: String? = null,
    /** The release tag the running version was deployed by. */
    val tag: String? = null,
    val prevTag: String? = null,
    val deployedAt: Instant = Instant.EPOCH,
)

/** What a deployer job does to the module when it ends well. */
internal sealed interface MEffect {
    data class Deploy(val repo: String, val path: String, val commit: String, val tag: String?, val manifest: Manifest) : MEffect

    data class SetState(val to: ModuleState) : MEffect

    data object Rollback : MEffect

    data class Remove(val wipe: Boolean) : MEffect

    data object Wipe : MEffect
}

/** A deployer job: it moves step by step with the fake hub's clock. */
internal data class MJob(
    val id: String,
    val module: String,
    val kind: String,
    val steps: List<String>,
    val started: Instant,
    /** The step that fails, if any. */
    val fail: String? = null,
    val applied: Boolean = false,
    val effect: MEffect,
)

/** A field of a manifest's `setup` (`ManifestSetupField` on iOS). */
internal data class ManifestSetupField(
    val key: String,
    val label: LocalizedText,
    val type: SetupFieldType,
    val required: Boolean,
    val step: String? = null,
)

/** A module's manifest: what the account route and the deployer's plan show of it. */
internal data class Manifest(
    val name: String,
    val description: String,
    val id: String = "",
    val version: String = "",
    val tools: List<ManifestTool> = emptyList(),
    val processes: Map<String, ModuleManifest.ProcessSpec> = emptyMap(),
    val storage: ModuleManifest.Storage = ModuleManifest.Storage(volume = false),
    val egress: List<String> = emptyList(),
    /** The setup form's fields, in order. */
    val setup: List<ManifestSetupField> = emptyList(),
    val setupScope: SetupScope = SetupScope.Account,
    val setupSteps: List<SetupStep> = emptyList(),
    /** The texts of the module's setup error codes. */
    val setupErrors: Map<String, LocalizedText> = emptyMap(),
    /** The secret names the manifest declares. */
    val secrets: List<String> = emptyList(),
) {
    /** The keys of the required setup fields. */
    val requiredSetup: List<String> get() = setup.filter { it.required }.map { it.key }
}

internal data class MSwitch(
    val account: String,
    val module: String,
    val enabled: Boolean,
    /** The setup fields that hold a value. */
    val set: Map<String, Boolean>,
    val healthy: Boolean,
    val error: String? = null,
    /** Who of the family may use the module (the owner always may). */
    val access: ModuleAccess = ModuleAccess.All,
)

/**
 * A person's own setup of a person-scoped module (`MPersonal` of `FakeHubSeed.swift`): the fields that hold a value, the
 * step a stepped form is at, the module's error code, and whether they are signed in.
 */
internal data class MPersonal(
    val account: String,
    val person: String,
    val module: String,
    val set: Map<String, Boolean> = emptyMap(),
    val step: String? = null,
    val error: String? = null,
    val configured: Boolean = false,
)

/** An assistant's grant: what a connection of the account is (`MGrant` of `FakeHubSeed.swift`). */
internal data class MGrant(
    val grantId: String,
    val account: String,
    val person: String,
    val module: String,
    val assistant: String,
    val clientName: String,
    val createdAt: Instant,
    val lastUsedAt: Instant? = null,
)

/** A person's "all in one" card as they saved it (`MBundleChoice` of `FakeHubSeed.swift`). */
internal data class MBundleChoice(
    /** The ids ticked in. */
    val ticked: List<String>,
    /** The ids the card held then: a service on the card now that is not among them is new. */
    val seen: List<String>,
)

internal data class MPasskey(
    val id: String,
    val person: String,
    val name: String,
    val createdAt: Instant,
    val lastUsedAt: Instant? = null,
    val app: String? = null,
    /** The WebAuthn credential id (base64url) of a passkey registered on this fake hub; null for a seeded one. */
    val credentialId: String? = null,
)

internal data class MSession(
    val id: String,
    val person: String,
    val kind: SessionKind,
    val client: String?,
    val platform: String?,
    val createdAt: Instant,
    val lastSeenAt: Instant,
    val expiresAt: Instant,
)

/** One line of the audit log (`MAudit` of `FakeHubSeed.swift`): [account] null is the hub's own (system) log. */
internal data class MAudit(
    val id: String,
    val at: Instant,
    val account: String?,
    val actor: String?,
    val action: String,
    val target: String? = null,
    val detail: Map<String, String> = emptyMap(),
    val ip: String? = null,
    /** The actor's name as it was, for one who is gone; null: the person's name now. */
    val actorName: String? = null,
)

/** The mock hub's whole state. */
internal data class State(
    val scenario: Scenario,
    val viewer: String?,
    val sessionId: String?,
    val stepUpUntil: Instant,
    val accounts: List<MAccount>,
    val people: List<MPerson>,
    val invites: List<MInvite>,
    val modules: List<MModule>,
    val switches: List<MSwitch>,
    val passkeys: List<MPasskey>,
    val sessions: List<MSession>,
    /** The assistants' grants: the connections of the accounts. */
    val grants: List<MGrant> = emptyList(),
    /** The people's own setups of person-scoped modules. */
    val personal: List<MPersonal> = emptyList(),
    /** Each person's saved "all in one" card, by person id; a person who never saved has none. */
    val bundleChoices: Map<String, MBundleChoice> = emptyMap(),
    /** Every write of the "all in one" card that was saved, oldest first: the ticked ids joined by ",". */
    val bundleWrites: List<String> = emptyList(),
    /** "<person> <module>" → whether the person pinned the module's tab; a pin never set follows `TabPinMode`. */
    val pins: Map<String, Boolean> = emptyMap(),
    /** The access-restored notices waiting for their person (a recovery link was redeemed), by the person's id. */
    val notices: Map<String, RecoveryNotice> = emptyMap(),
    /** Every access change that reached the hub, oldest first: `module:mode:person,person`. */
    val accessChanges: List<String> = emptyList(),
    /** The registration `register/begin` started and `register/finish` ends (one at a time, as one client's). */
    val pending: PendingRegistration? = null,
    /** The devices, the push switches, the calls and the pushes sent. */
    val push: PushState = PushState(),
    /** The deployer's jobs, oldest first. */
    val jobs: List<MJob> = emptyList(),
    /** `host/owner/name[@ref,ref]`. */
    val allowlist: List<String> = emptyList(),
    val alerts: List<ModuleAlert> = emptyList(),
    val telegramChatId: String = "",
    /** The bot token; never leaves the hub. */
    val telegramToken: String = "",
    val watched: List<String> = emptyList(),
    /** The audit log, newest first. */
    val audit: List<MAudit> = emptyList(),
    /** Counts the entries the fake adds: their ids sort after the seed's. */
    val auditSeq: Int = AUDIT_SEQ_START,
    /** The module whose erase fails once, on the next «Delete everything» (the scenario [Scenario.DeleteFails]). */
    val failDeleteOnce: String? = null,
    /** The tunnels the hub offers: a scope that has none answers 404, as a hub without tunnels. */
    val tunnels: Map<TunnelScope, FakeTunnel> = emptyMap(),
    /** The tunnel writes the hub took, oldest first. */
    val tunnelWrites: List<String> = emptyList(),
    /** The codes the modules show at their setup steps: module → field key → code (FakeHubSetupCode.kt). */
    val setupCodes: Map<String, Map<String, String>> = emptyMap(),
    /** How the linked-device sample finishes its waiting step; null while it is not offered. */
    val linking: SetupCodeLinking? = null,
    /** The reads of its waiting step since it was reached. */
    val linkReads: Int = 0,
    /** Every setup PUT that reached the hub, `module:key,key` each (the keys sorted, never the values). */
    val setupPuts: List<String> = emptyList(),
)

/** The first number of [State.auditSeq]. */
internal const val AUDIT_SEQ_START = 100

/**
 * A device of a person on the hub (`MDevice` of `fh:ios/HubKit/Sources/HubKit/Fakes/FakeHubPush.swift`): what the hub
 * keeps of it. The tokens are lowercase hex, as the hub stores them.
 */
internal class MDevice(
    val id: String,
    val person: String,
    /** The app id the device registered with: its pushes are sealed for it. */
    val bundle: String,
    val voipToken: String?,
    val alertToken: String?,
    val sealKey: ByteArray,
    val name: String,
    val ring: Boolean,
    /** SHA-256 of the device's secret. */
    val secretHash: ByteArray,
    val createdAt: Instant,
    val lastUsedAt: Instant?,
    val platform: String = DeviceRegistration.PLATFORM,
    /** The device keys it registered; null: it cannot confirm. */
    val keys: DeviceKeysWire? = null,
    val confirmFeatures: List<String> = emptyList(),
    val lang: String? = null,
    /** An Android phone's one token, for its calls and its alerts. */
    val fcmToken: String? = null,
) {
    /** Whether the hub has a token for a call; `ring` is another matter. */
    val takesCalls: Boolean get() = voipToken != null || fcmToken != null

    /** Whether the hub has a token for an alert. */
    val takesAlerts: Boolean get() = alertToken != null || fcmToken != null

    fun copy(
        voipToken: String? = this.voipToken,
        alertToken: String? = this.alertToken,
        lastUsedAt: Instant? = this.lastUsedAt,
        sealKey: ByteArray = this.sealKey,
        keys: DeviceKeysWire? = this.keys,
        confirmFeatures: List<String> = this.confirmFeatures,
        lang: String? = this.lang,
        fcmToken: String? = this.fcmToken,
        ring: Boolean = this.ring,
    ) = MDevice(
        id, person, bundle, voipToken, alertToken, sealKey, name, ring, secretHash, createdAt, lastUsedAt, platform, keys,
        confirmFeatures, lang, fcmToken,
    )
}

/** A person's switch of a module's notifications; a kind never set is on. */
internal data class MNotifySwitch(
    val person: String,
    val module: String,
    val alert: Boolean? = null,
    val call: Boolean? = null,
    val confirm: Boolean? = null,
)

/**
 * A call: whose it is and of which module, device id → its capability, when it stops ringing, its state and the device
 * that decided it.
 */
internal data class MCall(
    val id: String,
    val person: String,
    val module: String,
    val caps: Map<String, String>,
    val exp: Instant,
    val state: CallPhase = CallPhase.Ringing,
    val by: String? = null,
)

/**
 * A module's confirmation of a person (`MConfirm` of `fh:ios/HubKit/Sources/HubKit/Fakes/FakeHubConfirm.swift`). [web] is
 * what the hub says about the web app's right to approve it (`requires: any` and no bundle). [state] is its result once it
 * has one (`approved`, `denied`, `no_devices`, …), null while it is open.
 */
internal data class MConfirm(
    val id: String,
    val person: String,
    val module: String,
    val moduleName: String,
    /** The module's item exactly as the hub took it. */
    val item: ConfirmItem,
    val takenAt: Instant,
    val expiresAt: Instant,
    val web: Boolean,
    /** What the list shows of the receiver of its bundle, its mint or its pairing. */
    val receiver: PendingConfirm.Receiver?,
    /** Device id → its capability. */
    val caps: Map<String, String> = emptyMap(),
    /** Its push broke through Do Not Disturb. */
    val urgent: Boolean = false,
    val state: String? = null,
    /** The phone's answer that decided it. */
    val answer: ConfirmAnswerBody? = null,
    /** What the receiver opened from the answer's envelope. */
    val envelope: ConfirmEnvelope? = null,
)

/** A login the fake module saved: the site as sent, and the bundle exactly as it came. */
internal data class MSavedLogin(
    val site: String,
    val bundle: String,
    /** The form whose submission the bundle is. */
    val form: String,
    /** The text fields as sent with the bundle: what "Edit" prefills. */
    val text: Map<String, String>,
) {
    val host: String get() = site.substringAfter("://").substringBefore('/')
}

/** The part of the fake hub's state that belongs to pushes (`PushState` of `FakeHubPush.swift`). */
internal data class PushState(
    val confirms: List<MConfirm> = emptyList(),
    /** The receiver of the fake module's confirmations. */
    val receiver: FakeReceiver = FakeReceiver(),
    /** The person's phone, for the bundles the fake module names. */
    val phone: PhoneSealer? = null,
    /** How many confirmations the fake module asked for. */
    val asked: Int = 0,
    val devices: List<MDevice> = emptyList(),
    /** Each person's device tests of the last minutes. */
    val tests: Map<String, List<Instant>> = emptyMap(),
    val switches: List<MNotifySwitch> = emptyList(),
    val calls: List<MCall> = emptyList(),
    val pushes: List<FakeHub.FakePush> = emptyList(),
    /** "<person> <module>" → the tab's sections as the person left them (an action changes them). */
    val tabs: Map<String, List<TabSection>> = emptyMap(),
    /** A module's document actions, when a test set them; otherwise [FakeData.docActions]. */
    val docActions: Map<String, List<TabAction>> = emptyMap(),
    /** The browser sample ([FakeElements]), when a module's tab is it. */
    val elements: MElements? = null,
    /** Every tab action that reached the hub, oldest first, the refused ones too. */
    val tabActions: List<TabActionRequest> = emptyList(),
    /** Every form that reached the hub, oldest first, the refused ones too. */
    val formPosts: List<FakeHub.FormPost> = emptyList(),
    /** The kid the forms' sealing key is published under now. */
    val formKid: String = FakeData.sealKey.kid,
    /** "<module> <form>" → fields a test added or replaced, as a newer module would declare them. */
    val extraFormFields: Map<String, List<FormField>> = emptyMap(),
    /** "<person> <row>" → the logins the fake module saved ([FakeHub.offerSavedLogins]). */
    val logins: Map<String, MSavedLogin> = emptyMap(),
    /** How "Edit" of a saved login offers its bundle. */
    val prefillOffer: FakeHub.PrefillOffer = FakeHub.PrefillOffer.REAL,
    /** Fields taken off a form, as `"module form key"`. */
    val droppedFormFields: Set<String> = emptySet(),
    /** The tasks of the people-and-pages sample ([FakeTasks]); null: no module's tab is it. */
    val tasks: List<MTask>? = null,
    /** The module whose tab shows [tasks]. */
    val tasksModule: String = "school",
    /** The one module that declares workers, with its sessions; null: no module declares any. */
    val workers: MWorkers? = null,
    /** The ids of the workers the superadmin stopped, oldest first. */
    val stoppedWorkers: List<String> = emptyList(),
) {
    companion object {
        /**
         * Alice turned the photo album's alerts off. Her old iPhone has no alert token and does not ring, so it takes
         * no pushes: every push the fake sends goes to devices added since.
         */
        fun seed(now: Instant) = PushState(
            switches = listOf(MNotifySwitch("per_alice", "photos", alert = false)),
            devices = listOf(
                MDevice(
                    id = "seedOldIphone000000000", person = "per_alice", bundle = "com.devxpro.familyhub",
                    voipToken = "a1".repeat(32), alertToken = null, sealKey = ByteArray(32), name = "iPhone",
                    ring = false, secretHash = ByteArray(32), createdAt = now.minus(Duration.ofDays(30)),
                    lastUsedAt = now.minus(Duration.ofDays(2)), platform = "ios",
                ),
            ),
        )
    }
}

/** A registration between its begin and its finish: the link, and the names the begin was given. */
internal data class PendingRegistration(val token: String, val name: String, val accountName: String?, val userId: String)

/** The fixed data of the mocks. */
internal object FakeData {
    private fun label(uk: String, en: String) = LocalizedText(mapOf("uk" to uk, "en" to en))

    val school = Manifest(
        id = "school",
        name = "School Diary",
        description = "School diary: grades, timetable and messages from teachers.",
        version = "1.4.0",
        tools = listOf(
            ManifestTool("grades", "Grades", access = "read"),
            ManifestTool("timetable", "Timetable", access = "read"),
            ManifestTool("messages_list", "Messages from teachers", access = "read"),
            ManifestTool("announcements", "School announcements", access = "read"),
            ManifestTool("message_send", "Write to a teacher", access = "write"),
            ManifestTool("message_mark_read", "Mark a message as read", access = "write"),
        ),
        processes = mapOf("worker" to ModuleManifest.ProcessSpec(listOf("python", "-m", "worker"))),
        storage = ModuleManifest.Storage(volume = true, database = "mongo"),
        egress = listOf("portal.example.org", "api.example.org"),
        setup = listOf(
            ManifestSetupField("login", label("Логін щоденника", "Diary login"), SetupFieldType.Text, required = true),
            ManifestSetupField("password", label("Пароль щоденника", "Diary password"), SetupFieldType.Secret, required = true),
        ),
    )

    val photos = Manifest(
        id = "photos",
        name = "Photo Album",
        description = "Family albums and recent photos.",
        version = "0.9.2",
        tools = listOf(
            ManifestTool("albums", "Albums", access = "read"),
            ManifestTool("recent", "Recent photos", access = "read"),
            ManifestTool("search", "Search by caption", access = "read"),
            ManifestTool("album_create", "Create an album", access = "write"),
        ),
        storage = ModuleManifest.Storage(volume = true),
        egress = listOf("photos.example.org"),
        setup = listOf(
            ManifestSetupField("login", label("Логін фотосервісу", "Photo service login"), SetupFieldType.Text, required = true),
            ManifestSetupField(
                "password", label("Пароль фотосервісу", "Photo service password"), SetupFieldType.Secret, required = true,
            ),
        ),
    )

    val hello = Manifest(
        id = "hello",
        name = "Notes",
        description = "A sample module: notes the family shares.",
        version = "0.1.0",
        tools = listOf(
            ManifestTool("note_list", "List notes", access = "read"),
            ManifestTool("note_add", "Add a note", access = "write"),
        ),
    )

    /** A personal setup in two steps: an email address, then the emailed code and a sealed password. */
    val notes = Manifest(
        name = "Notebook",
        description = "Personal notes: everyone in the family has their own notebook.",
        setup = listOf(
            ManifestSetupField("login", label("Пошта", "Email"), SetupFieldType.Text, required = true, step = "login"),
            ManifestSetupField("code", label("Код із листа", "Code from the email"), SetupFieldType.Text, required = true, step = "code"),
            ManifestSetupField(
                "password", label("Пароль (якщо ввімкнено)", "Password (if you set one)"), SetupFieldType.Sealed,
                required = false, step = "code",
            ),
        ),
        setupScope = SetupScope.Person,
        setupSteps = listOf(
            SetupStep("login", label("Блокнот надішле на цю адресу код для входу.", "The notebook emails a sign-in code to this address.")),
            SetupStep(
                "code",
                label(
                    "Введіть код із листа. Якщо в Блокноті ввімкнено пароль, введіть і його.",
                    "Enter the code from the email, and your notebook password if you set one.",
                ),
            ),
        ),
        setupErrors = mapOf(
            "invalid_code" to label(
                "Код не підійшов. Перевірте лист і введіть код ще раз.",
                "That code didn't work. Check the email and enter it again.",
            ),
            "password_required" to label(
                "У Блокноті ввімкнено пароль: введіть його разом із кодом.",
                "Your notebook has a password: enter it with the code.",
            ),
        ),
    )

    /** The notebook's sealing key: the throwaway test key of `pkg/contract/sealed/testdata/test-key.json`. */
    val sealKey = SealKey(
        kid = "test-only-key-1",
        alg = "RSA-OAEP-256",
        spki = "MIIBojANBgkqhkiG9w0BAQEFAAOCAY8AMIIBigKCAYEAngPIqPWQ0ZYqDGPN7Y0owVoeU0nHIYpHqY5BSGukQdc85u/X81H9dlvN" +
            "S4950GujyJP/9ajqXp8G9Zi7EAoPppeSWhf6xI/704dsYn4BDMgCgBrLNK19Fymzx4SOuTJE2JGch1+ONn+j+Q89bULzxSR3ZeQ2" +
            "u2f+KMBDPcOra912O1W0BT6KXSdzTtOkFiKNN7hWmUPzP5mtAvhr2UPM6hl3qlkQ082rKU+e68oicBHrDNcG1S3axsBg1qdnDZRK" +
            "A/+ZYIgx11VNpHluoXgO5VjC1p3dpGtHhVzhezKPw526/QibZeyw7Nx7Bj4943WQZ84xNMnhLiWhtRYn+rirh9jQRC4zR5dx6cIm" +
            "ND03Vw0FKRefmORQ9LbPmAQGI4Ifs4Zks5HxdlDZvy7nNmot+Xv1VM/2siCdgIcJRg6+oc6dHsQpL5lQCCC4uAdDxU44YlkOs8Bv" +
            "CVyHkWAVCg6jAFRR9FGjtEE+7znmzZnyGsAkfJ80wOT+AJGONLCXAvatAgMBAAE=",
    )

    /** The manifest the mock deployer finds at a repo's root. */
    val known: Map<String, Manifest> = mapOf(
        "github.com/example/school-module" to school,
        "github.com/example/photos-module" to photos,
        "github.com/example/hello" to hello,
    )

    /** The repos' release tags, the highest first. */
    val releases: Map<String, List<Pair<String, String>>> = mapOf(
        "github.com/example/school-module" to listOf(
            "v1.5.0" to commitOf("school-1.5.0"), "v1.4.0" to commitOf("school-1.4.0"),
            "v1.3.2" to commitOf("school-1.3.2"),
        ),
        "github.com/example/photos-module" to listOf("v0.9.2" to commitOf("photos-0.9.2"), "v0.9.1" to commitOf("photos-0.9.1")),
    )

    /** What an unknown repo "contains": one read tool, one secret. */
    fun genericManifest(repo: String): Manifest {
        val last = repo.substringAfterLast('/').ifEmpty { "module" }
        var id = last.lowercase().map { if (it in 'a'..'z' || it in '0'..'9' || it == '-') it else '-' }.joinToString("")
        id = id.dropWhile { it !in 'a'..'z' }.ifEmpty { "module" }
        return Manifest(
            id = id.take(MAX_ID), name = last.replaceFirstChar { it.uppercase() }, description = "A module from $repo.",
            version = "0.1.0", tools = listOf(ManifestTool("status", "Status", access = "read")),
            storage = ModuleManifest.Storage(volume = true), egress = listOf("api.example.com"), secrets = listOf("API_TOKEN"),
        )
    }

    private const val MAX_ID = 31

    /** An icon of the mocks: the hub's hash of the PNG and the PNG itself. */
    class MockIcon(val hash: String, private val base64: String) {
        /** The PNG's bytes. */
        val png: ByteArray by lazy { java.util.Base64.getDecoder().decode(base64) }
    }

    /**
     * The mock modules' `icon.png` (the hub web's `icons.ts`, copied from `FakeData.icons` of the iOS FakeHub): school
     * and hello have one, photos does not. Both are 128 × 128.
     */
    val icons: Map<String, MockIcon> = mapOf(
        "school" to MockIcon("98f7e2d3ca0c09d2", "iVBORw0KGgoAAAANSUhEUgAAAIAAAACACAIAAABMXPacAAABo0lEQVR42uzcQU7EMAwFULBmx5FZc2TW5Qwjlfi7fn+NhONXJwWpeV3X9SF9KS0AAEAAABAAAAQAAAEAQAAAEAAABAAAAQBAAAAQAAAEAAABAEAAABAAAATA+LwG1fr188YP/37PWNRn+BcybzV9IkYuwC2tz2dIBLi99ckMWQD/2vpMhlrY/cO/awbA+Y6EGPRvQe2N6N2Oann322uo5d1vr6R0v7ce/wta+RaU9vg3VlW631tb6X5vhc6ATWdA/uN/vk4TsGYCpjz+h6s1ATsmYNbjf7JmE7DyL2EBsAlg4gFwrHITYAsCIAAACAAAAgCAAAAgAAAIAAB3ZcoXoy2VmwBbEAB5PsDEY+BMzSZgzRY0awiOVWsCNh3CU4bgZJ0mYNlraP4QHK6wHr/C8NpqyTpjq3IGLDsDYoegq55auOaoSmrtykNqSLkzruUbggT+WrsJhGyAtfMYzDl+3BsK4BSDm3PbGNwd3YDh9nSZ9hYEQAAAEAAABAAAAQBAAAAQAAAEAAABAEAAABAAAAQAAAEAQAAAEAAABMDc/AUAAP//UAlq1i+UCBEAAAAASUVORK5CYII="),
        "hello" to MockIcon("7f4712f6c774af28", "iVBORw0KGgoAAAANSUhEUgAAAIAAAACACAIAAABMXPacAAAA5klEQVR42uzdwQmAMAyG0SA56ZJupkt6tkOUn1J43wKFPNJj2/9zltZ1GAEAAAIAQAAACAAAAQAgAAAEAIAAABAAAAIAQAAACAAAAQAgAAAEAIDm6/gJ97f3hN7LBriCBACAAAAQAAACAEAAAAgAAAEAIAAABACAAAAQAAACAEAAAAgAAAEAIAAABACAAAAQAAACAEAAAAgAAAEAAEAAAAgAAAEAIAAABACAAAAQAABKl/8/IPz+vg0QAAACAEAAAAgAAAEAIAAABACAAAAQAAACAEAAAAgAAAEAIAAABACAagQAAP//HpEFWvuVlbgAAAAASUVORK5CYII="),
    )

    /** The kinds each mock module's manifest declares in `notify` (`FakeData.notify` in `FakeHubPush.swift`). */
    val notify: Map<String, List<NotifyKind>> = mapOf(
        "school" to listOf(NotifyKind.ALERT, NotifyKind.CALL),
        "photos" to listOf(NotifyKind.ALERT),
        "hello" to listOf(NotifyKind.ALERT),
    )

    /** The tab's empty state (`FakeData.tabEmpty`). */
    val tabEmpty = TabEmpty(title = "All quiet", text = "No new grades or messages.")

    /**
     * The mock modules' own document actions (`FakeData.docActions` in `FakeHubForms.swift`, at most 2). Both open a form
     * (a later task draws them): the screen's header shows them as buttons.
     */
    val docActions: Map<String, List<TabAction>> = mapOf(
        "school" to listOf(
            TabAction(id = "add_note", title = "Add a note", form = "note"),
            TabAction(id = "portal_login", title = "Portal login", form = "portal_login"),
        ),
    )

    /** A mock module's tab as it starts: sections, badges in every tone, actions (one the module refuses) and a link. */
    fun tabSections(module: String): List<TabSection> {
        val delete = TabAction(id = "delete", title = "Delete", style = TabActionStyle.Destructive, confirm = "Delete the message?")
        return when (module) {
            "school" -> listOf(
                TabSection(
                    id = "today", title = "Today",
                    rows = listOf(
                        TabRow(id = "l1", title = "Maths", subtitle = "Room 12", detail = "8:00", emoji = "📐"),
                        TabRow(
                            id = "l2", title = "Physics", subtitle = "Instead of History", detail = "8:55", emoji = "🔭",
                            badge = TabBadge("Replaced", TabTone.Warning),
                        ),
                        TabRow(id = "l3", title = "English", detail = "9:50", emoji = "🇬🇧"),
                    ),
                ),
                TabSection(
                    id = "grades", title = "New grades", footer = "The last week's grades.",
                    rows = listOf(
                        TabRow(id = "g1", title = "Maths", subtitle = "Test", badge = TabBadge("5", TabTone.Success)),
                        TabRow(id = "g2", title = "Physics", subtitle = "Lab work", badge = TabBadge("3", TabTone.Danger)),
                        TabRow(id = "g3", title = "History", subtitle = "Oral answer", badge = TabBadge("4", TabTone.Accent)),
                    ),
                ),
                TabSection(
                    id = "messages", title = "Messages",
                    rows = listOf(
                        TabRow(
                            id = "m1", title = "Parents' evening", subtitle = "Form teacher", detail = "yesterday",
                            emoji = "✉️", badge = TabBadge("New", TabTone.Accent),
                            actions = listOf(TabAction(id = "read", title = "Mark as read"), delete),
                        ),
                        TabRow(
                            id = "m2", title = "Trip to the museum", subtitle = "Open in the diary", detail = "Mon",
                            emoji = "🏛️", badge = TabBadge("Archive", TabTone.Neutral),
                            url = "https://school.example.org/messages/42",
                            actions = listOf(TabAction(id = "archive", title = "To the archive"), delete),
                        ),
                    ),
                ),
            )
            "hello" -> listOf(
                TabSection(
                    id = "notes",
                    rows = listOf(
                        TabRow(
                            id = "n1", title = "Buy milk", emoji = "🥛",
                            actions = listOf(
                                TabAction(id = "delete", title = "Delete", style = TabActionStyle.Destructive, confirm = "Delete the note?"),
                            ),
                        ),
                    ),
                ),
            )
            else -> emptyList()
        }
    }

    /** Modules' own tabs (`FakeData.tabs` in `FakeHubPush.swift`): only the school diary and the notes have one. */
    val tabs: Map<String, ModuleTab> = mapOf(
        "school" to ModuleTab(title = mapOf("en" to "Diary", "uk" to "Щоденник"), icon = "school"),
        "hello" to ModuleTab(title = mapOf("en" to "Notes", "uk" to "Нотатки"), icon = "list"),
    )

    /** The mocks' commit of a seed: FNV-1a rounds, 40 hex characters (`commitOf` of the web mocks' `data.ts`). */
    fun commitOf(seed: String): String {
        var h = 0x811C9DC5.toInt()
        val out = StringBuilder()
        var round = 0
        while (out.length < 40) {
            for (unit in seed) {
                h = h xor (unit.code + round)
                h *= 0x01000193
            }
            out.append("%08x".format(h))
            round++
        }
        return out.substring(0, 40)
    }

    private const val FAM = "acc_family"
    private const val FRIENDS = "acc_kowalscy"
    private const val NOWAK = "acc_nowak"
    private const val APP = "Family Hub AI"

    fun seed(scenario: Scenario, now: Instant): State {
        fun ago(d: Duration): Instant = now.minus(d)
        fun ahead(d: Duration): Instant = now.plus(d)
        val h = { n: Long -> Duration.ofHours(n) }
        val d = { n: Long -> Duration.ofDays(n) }
        val m = { n: Long -> Duration.ofMinutes(n) }
        val s = { n: Long -> Duration.ofSeconds(n) }

        val base = State(
            scenario = scenario,
            viewer = "per_alice",
            sessionId = "ses_phone22222222222",
            stepUpUntil = Instant.MIN,
            accounts = listOf(
                MAccount(FAM, "Our Family", ago(d(40))),
                MAccount(FRIENDS, "Kowalski Family", ago(d(12))),
                MAccount(NOWAK, "Nowak Family", ago(h(2))),
            ),
            people = listOf(
                MPerson("per_alice", FAM, "Alice", Role.Owner, superadmin = true, joinedAt = ago(d(40))),
                MPerson("per_bob", FAM, "Bob", Role.Member, superadmin = false, joinedAt = ago(d(39))),
                MPerson("per_marek", FRIENDS, "Marek", Role.Owner, superadmin = false, joinedAt = ago(d(12))),
                MPerson("per_ola", FRIENDS, "Ola", Role.Member, superadmin = false, joinedAt = ago(d(11))),
                MPerson("per_kuba", FRIENDS, "Kuba", Role.Member, superadmin = false, joinedAt = ago(d(9))),
            ),
            invites = listOf(
                MInvite("inv_grandma", "member-ok", InviteKind.Member, FAM, "Grandma", ago(h(4)), ahead(h(20))),
                MInvite("inv_anna", "owner-ok", InviteKind.Owner, NOWAK, "Anna", ago(h(2)), ahead(h(22))),
            ),
            modules = listOf(
                MModule(
                    "school", ModuleState.Running, visibleToAll = true, manifest = school,
                    repo = "github.com/example/school-module", path = "app", commit = commitOf("school-1.4.0"),
                    prevCommit = commitOf("school-1.3.2"), deployedAt = ago(d(3)),
                ),
                MModule(
                    "photos", ModuleState.Running, visibleToAll = false, visibleTo = listOf(FAM), manifest = photos,
                    repo = "github.com/example/photos-module", commit = commitOf("photos-0.9.2"), deployedAt = ago(d(6)),
                ),
                MModule(
                    "hello", ModuleState.Stopped, visibleToAll = false, manifest = hello,
                    repo = "github.com/example/hello", commit = commitOf("hello-0.1.0"), deployedAt = ago(d(9)),
                ),
            ),
            switches = listOf(
                MSwitch(FAM, "school", enabled = true, set = mapOf("login" to true, "password" to true), healthy = true),
                MSwitch(
                    FAM, "photos", enabled = true, set = mapOf("login" to true, "password" to true), healthy = true,
                    access = ModuleAccess.selected(listOf("per_bob")),
                ),
                MSwitch(FRIENDS, "school", enabled = true, set = mapOf("login" to true, "password" to true), healthy = true),
                // "weather" is not deployed any more but its data was kept.
                MSwitch(FRIENDS, "weather", enabled = true, set = emptyMap(), healthy = false),
                MSwitch(NOWAK, "weather", enabled = true, set = emptyMap(), healthy = false),
            ),
            grants = listOf(
                MGrant("grt_alice_school", FAM, "per_alice", "school", "chatgpt", "ChatGPT", ago(d(3)), ago(m(25))),
                MGrant("grt_bob_school", FAM, "per_bob", "school", "claude", "Claude", ago(d(2)), ago(h(5))),
                MGrant("grt_alice_photos", FAM, "per_alice", "photos", "claude", "Claude", ago(d(6)), ago(h(26))),
            ),
            passkeys = listOf(
                MPasskey("pk_iphone", "per_alice", "iPhone", ago(d(40)), ago(m(20))),
                MPasskey("pk_mac", "per_alice", "MacBook Pro", ago(d(38)), ago(d(2))),
                MPasskey("pk_app", "per_alice", APP, ago(d(1)), ago(m(10)), app = APP),
                MPasskey("pk_bob", "per_bob", "iPhone", ago(d(39)), ago(h(5))),
            ),
            audit = listOf(
                MAudit("a0000000000000000000000a", ago(m(25)), FAM, "per_alice", "auth.login", ip = "203.0.113.7"),
                MAudit(
                    "a00000000000000000000009", ago(h(5)), FAM, "per_bob", "oauth.grant.create", "school",
                    mapOf("assistant" to "claude"), "203.0.113.9",
                ),
                MAudit("a00000000000000000000008", ago(h(26)), FAM, "per_alice", "module.setup", "photos"),
                MAudit(
                    "a00000000000000000000007", ago(d(3)), null, "per_alice", "module.deploy", "school",
                    mapOf("commit" to commitOf("school-1.4.0").take(12)),
                ),
                MAudit("a00000000000000000000006", ago(d(6)), null, "per_alice", "module.deploy", "photos"),
                MAudit("a00000000000000000000005", ago(d(12)), null, "per_alice", "account.create", FRIENDS),
                MAudit("a00000000000000000000004", ago(d(39)), FAM, "per_bob", "auth.join"),
                MAudit("a00000000000000000000003", ago(d(40)), FAM, "per_alice", "auth.register"),
                MAudit("a00000000000000000000002", ago(d(40)), null, null, "admin.setup-link"),
            ),
            sessions = listOf(
                MSession(
                    "ses_phone22222222222", "per_alice", SessionKind.App, APP, "iPhone",
                    ago(d(1)), ago(s(60)), ahead(d(6)),
                ),
                MSession(
                    "ses_laptop2222222222", "per_alice", SessionKind.Browser, "Chrome", "Mac",
                    ago(d(2)), ago(h(8)), ahead(d(5)),
                ),
                MSession(
                    "ses_bobphone22222222", "per_bob", SessionKind.Browser, "Safari", "iPhone",
                    ago(d(3)), ago(h(5)), ahead(d(4)),
                ),
            ),
            allowlist = listOf(
                "github.com/example/school-module@main,stable",
                "github.com/example/photos-module@main,stable",
                "github.com/example/hello@main",
                "github.com/example/weather-mcp@main",
                "github.com/example/broken-module@main",
            ),
        )

        return when (scenario) {
            // The demo has its own seed, with its words: [DemoData.seed].
            Scenario.Demo, Scenario.LeaveMember, Scenario.LeaveOwner, Scenario.LeaveLastOwner, Scenario.LeaveSuperadmin,
            -> error("${scenario.wire} is seeded by DemoData")
            Scenario.Default -> base.copy(push = PushState.seed(now))
            Scenario.PlanProblems -> base.copy(
                push = PushState.seed(now),
                allowlist = base.allowlist + listOf(
                    "github.com/example/fatal-module@main",
                    "github.com/example/unplannable-module@main",
                ),
            )
            Scenario.DeleteFails -> base.copy(push = PushState.seed(now), failDeleteOnce = "school")
            Scenario.DeleteKept -> base.copy(
                push = PushState.seed(now),
                switches = base.switches + MSwitch(FAM, "weather", enabled = true, set = emptyMap(), healthy = false),
            )
            Scenario.Member -> base.copy(viewer = "per_bob", sessionId = "ses_bobphone22222222")
            Scenario.SignedOut -> base.copy(viewer = null, sessionId = null)
            Scenario.Fresh -> base.copy(
                accounts = base.accounts.filter { it.id == FAM },
                people = base.people.filter { it.id == "per_alice" },
                passkeys = base.passkeys.filter { it.person == "per_alice" },
                sessions = base.sessions.filter { it.person == "per_alice" },
                invites = emptyList(),
                modules = emptyList(),
                switches = emptyList(),
                grants = emptyList(),
                audit = base.audit.filter { it.action.startsWith("auth.") || it.action.startsWith("admin.") },
            )
            Scenario.Trouble -> base.copy(
                switches = base.switches.map { x ->
                    when {
                        x.account != FAM -> x
                        x.module == "school" -> x.copy(set = emptyMap(), healthy = false, error = "invalid_credentials")
                        else -> x.copy(healthy = false)
                    }
                },
                modules = base.modules.map { if (it.id == "hello") it.copy(state = ModuleState.Failed) else it },
                alerts = listOf(ModuleAlert(module = "school", account = FRIENDS, since = ago(m(40)))),
                telegramChatId = "-1001234567890",
                telegramToken = "set",
                watched = listOf("school"),
            )
            Scenario.Personal, Scenario.PersonalMember, Scenario.PersonalOff, Scenario.PersonalOffOwner,
            Scenario.PersonalHidden,
            -> {
                val bob = scenario == Scenario.PersonalMember || scenario == Scenario.PersonalOff
                val off = scenario == Scenario.PersonalOff || scenario == Scenario.PersonalOffOwner
                val hidden = scenario == Scenario.PersonalHidden
                val alice = scenario == Scenario.PersonalOffOwner || hidden
                val signedIn = { person: String -> MPersonal(FAM, person, "notes", set = mapOf("login" to true), configured = true) }
                base.copy(
                    viewer = if (bob) "per_bob" else base.viewer,
                    sessionId = if (bob) "ses_bobphone22222222" else base.sessionId,
                    modules = base.modules + MModule(
                        "notes", ModuleState.Running, visibleToAll = false, visibleTo = if (hidden) emptyList() else listOf(FAM),
                        manifest = notes,
                    ),
                    switches = base.switches + MSwitch(FAM, "notes", enabled = !off, set = emptyMap(), healthy = true),
                    personal = listOf(signedIn("per_bob")) + if (alice) listOf(signedIn("per_alice")) else emptyList(),
                )
            }
        }
    }
}
