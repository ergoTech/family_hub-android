package familyhub.fakehub

import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.Role
import familyhub.hubkit.models.SessionKind
import familyhub.hubkit.models.SetupScope
import familyhub.hubkit.tabs.ModuleTab
import java.time.Duration
import java.time.Instant

/*
 * The in-memory state of FakeHub and its seed: a port of `fh:ios/HubKit/Sources/HubKit/Fakes/FakeHubSeed.swift`
 * (itself a port of the hub web's mocks, `web/src/mocks`), made-up people and modules included, so the same names
 * and counts show on both phones.
 *
 * Ported: what `discovery`, `me`, `account`, `passkeys` and `sessions` read: accounts, people, invites, modules,
 * the per-account switches, passkeys and sessions, for the scenarios of [Scenario]. The rest of the iOS state
 * (grants, audit, the allowlist, deployer jobs, alerts, personal setups, pushes) joins FakeHub with the calls that
 * read it.
 */

/** The web mocks' scenarios (`?mock=<name>`), with the same names. */
enum class Scenario(val wire: String) {
    /** Alice: the owner of «Наша семья» and the superadmin; three families, three modules. */
    Default("default"),

    /** Bob, a member of Alice's family. */
    Member("member"),

    /** Nobody signed in. */
    SignedOut("signed-out"),

    /** Only Alice, no modules. */
    Fresh("fresh"),

    /** The school diary refuses the saved login, the photo album does not answer, hello failed. */
    Trouble("trouble"),
    ;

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

internal enum class ModuleState { Deploying, Running, Stopped, Failed }

/** What the hub knows of a module from its manifest and the deployer. */
internal data class MModule(
    val id: String,
    val state: ModuleState,
    /** Everyone, or only these accounts (`visibility`). */
    val visibleToAll: Boolean,
    val visibleTo: List<String> = emptyList(),
    val manifest: Manifest,
)

/** The part of a module's manifest the account route shows. */
internal data class Manifest(
    val name: String,
    val description: String,
    /** The keys of the required setup fields. */
    val requiredSetup: List<String>,
    val setupScope: SetupScope = SetupScope.Account,
)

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

internal data class MPasskey(
    val id: String,
    val person: String,
    val name: String,
    val createdAt: Instant,
    val lastUsedAt: Instant? = null,
    val app: String? = null,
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
)

/** The fixed data of the mocks. */
internal object FakeData {
    val school = Manifest(
        name = "Школьный дневник",
        description = "Школьный дневник: оценки, расписание и сообщения от учителей.",
        requiredSetup = listOf("login", "password"),
    )

    val photos = Manifest(
        name = "Фотоальбом",
        description = "Семейные альбомы и недавние снимки.",
        requiredSetup = listOf("login", "password"),
    )

    val hello = Manifest(
        name = "Заметки",
        description = "Пример модуля: общие заметки семьи.",
        requiredSetup = emptyList(),
    )

    /** Modules' own tabs (`FakeData.tabs` in `FakeHubPush.swift`): only the school diary and the notes have one. */
    val tabs: Map<String, ModuleTab> = mapOf(
        "school" to ModuleTab(title = mapOf("en" to "Diary", "ru" to "Дневник"), icon = "school"),
        "hello" to ModuleTab(title = mapOf("en" to "Notes", "ru" to "Заметки"), icon = "list"),
    )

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
                MAccount(FAM, "Наша семья", ago(d(40))),
                MAccount(FRIENDS, "Ковальские", ago(d(12))),
                MAccount(NOWAK, "Новаки", ago(h(2))),
            ),
            people = listOf(
                MPerson("per_alice", FAM, "Алиса", Role.Owner, superadmin = true, joinedAt = ago(d(40))),
                MPerson("per_bob", FAM, "Боб", Role.Member, superadmin = false, joinedAt = ago(d(39))),
                MPerson("per_marek", FRIENDS, "Марек", Role.Owner, superadmin = false, joinedAt = ago(d(12))),
                MPerson("per_ola", FRIENDS, "Оля", Role.Member, superadmin = false, joinedAt = ago(d(11))),
                MPerson("per_kuba", FRIENDS, "Куба", Role.Member, superadmin = false, joinedAt = ago(d(9))),
            ),
            invites = listOf(
                MInvite("inv_grandma", "member-ok", InviteKind.Member, FAM, "Бабушка", ago(h(4)), ahead(h(20))),
                MInvite("inv_anna", "owner-ok", InviteKind.Owner, NOWAK, "Анна", ago(h(2)), ahead(h(22))),
            ),
            modules = listOf(
                MModule("school", ModuleState.Running, visibleToAll = true, manifest = school),
                MModule("photos", ModuleState.Running, visibleToAll = false, visibleTo = listOf(FAM), manifest = photos),
                MModule("hello", ModuleState.Stopped, visibleToAll = false, manifest = hello),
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
            passkeys = listOf(
                MPasskey("pk_iphone", "per_alice", "iPhone", ago(d(40)), ago(m(20))),
                MPasskey("pk_mac", "per_alice", "MacBook Pro", ago(d(38)), ago(d(2))),
                MPasskey("pk_app", "per_alice", APP, ago(d(1)), ago(m(10)), app = APP),
                MPasskey("pk_bob", "per_bob", "iPhone", ago(d(39)), ago(h(5))),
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
        )

        return when (scenario) {
            Scenario.Default -> base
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
            )
        }
    }
}
