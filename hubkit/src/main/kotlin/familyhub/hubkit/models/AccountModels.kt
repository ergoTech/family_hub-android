package familyhub.hubkit.models

import familyhub.hubkit.tabs.ModuleTab
import familyhub.hubkit.tabs.moduleDisplayName
import java.time.Instant

/**
 * What a member or owner row says about recovering that person. The hub sends the `recovery` key only when the viewer
 * may recover them (its value is the live link, or `null` when there is none); the key is absent otherwise.
 */
sealed interface RecoveryState {
    /** The key is absent: the viewer may not recover this person. */
    data object NotAllowed : RecoveryState

    /** The viewer may recover this person: with a live [link], or null when there is none. */
    data class Allowed(val link: RecoveryLinkInfo?) : RecoveryState

    val isAllowed: Boolean get() = this is Allowed
}

/** A live recovery link as a member row shows it. */
data class RecoveryLinkInfo(
    val id: String,
    val createdAt: Instant,
    val expiresAt: Instant,
    val createdBy: PersonRef,
)

/**
 * A person of the account (`members` of `GET /api/account`). The fields of an application with a permission catalog
 * (`permissions`, `active`) are not in Family Hub and are not read; `access_until` is, for the snapshot's expiry.
 */
data class Member(
    val id: String,
    val name: String,
    val role: Role,
    val joinedAt: Instant,
    /** The viewer. */
    val you: Boolean,
    val recovery: RecoveryState = RecoveryState.NotAllowed,
    /** `access_until`: the end of the person's access term, when they have one. */
    val accessUntil: Instant? = null,
)

/** A pending invite of the account. */
data class InviteRow(
    val id: String,
    val name: String,
    val expiresAt: Instant,
    /** "owner" for a co-owner's invite (co-owners only). */
    val role: Role? = null,
)

/**
 * Who of the family may use a module (`access` of the owner's modules): everyone, or the owner and the people listed.
 * The owner is never in the list: the hub always lets them in.
 */
data class ModuleAccess(val mode: Mode, val people: List<String> = emptyList()) {
    enum class Mode(val wire: String) { All("all"), Selected("selected") }

    init {
        require(mode == Mode.Selected || people.isEmpty()) { "an access for everyone lists nobody" }
    }

    companion object {
        /** The whole family. */
        val All = ModuleAccess(Mode.All)

        /** The owner and these people. */
        fun selected(people: List<String>) = ModuleAccess(Mode.Selected, people)
    }
}

/** Who has their own setup of a module (`setup_scope`). */
enum class SetupScope(val wire: String) {
    Account("account"),
    Person("person"),
}

/** A module of the family (`modules` of `GET /api/account`). */
data class AccountModule(
    val id: String,
    val name: String,
    val description: String,
    /** Switched on for the family. */
    val enabled: Boolean,
    /** The family's setup is complete; meaningless for a personal setup, whose state is each person's own. */
    val configured: Boolean,
    /** The module runs. */
    val healthy: Boolean,
    /** `mcp_url`: the address an assistant connects to. */
    val mcpUrl: String,
    val setupScope: SetupScope = SetupScope.Account,
    /** The steps of a stepped setup form, each with its note; empty for a setup in one piece. */
    val setupSteps: List<SetupStep> = emptyList(),
    /** The manifest's texts for its setup error codes: code → text. */
    val setupErrors: Map<String, LocalizedText> = emptyMap(),
    /** The module's own tab, when its manifest declares one and the viewer sees it. */
    val tab: ModuleTab? = null,
    /** Who may use it: only in the owner's account, and only on a hub that has per-person access. */
    val access: ModuleAccess? = null,
    /**
     * `has_setup` (family-hub v1.24.0): the manifest has at least one setup field; null from an older hub, which then
     * keeps the rows it always had.
     */
    val hasSetup: Boolean? = null,
) {
    /** Every person of the family has their own setup of it. */
    val isPersonal: Boolean get() = setupScope == SetupScope.Person

    /**
     * The module has a setup to show: no Setup row and never "Needs setup" without one (`has_setup: false`). An older hub
     * does not say, and the module keeps its row.
     */
    val showsSetup: Boolean get() = hasSetup != false

    /** The name the screens show ([moduleDisplayName]). */
    fun displayName(language: String): String = moduleDisplayName(name, tab?.title, language)
}

/** A person-scoped module switched off for the family, or hidden from it, that the viewer is still signed in to. */
data class LeavingModule(val id: String, val name: String, val hidden: Boolean)

/** `GET /api/account`: the gatekeeper's account with the hub's modules. */
data class Account(
    val id: String,
    val name: String,
    val members: List<Member>,
    val invites: List<InviteRow>,
    /** The family's modules: every one visible to it for the owner, the enabled ones for a member. */
    val modules: List<AccountModule>,
    val leaving: List<LeavingModule>,
    /**
     * `people_colors` (family-hub v1.16.0): person id → the index in `PeoplePalette` the hub gives each of the family's
     * people; null from an older hub.
     */
    val peopleColors: Map<String, Int>? = null,
    /**
     * `self_delete` (family-hub v1.14.0): whether the viewer may delete their own account now (`DELETE /api/me`); null
     * from a hub that does not offer it, and for a word this app does not know.
     */
    val selfDelete: SelfDelete? = null,
)

/** What the hub says about the viewer deleting their own account (`gk:docs/NATIVE.md`, "Deleting your own account"). */
enum class SelfDelete(val wire: String) {
    Allowed("allowed"),

    /** The viewer is the family's last owner: deleting the whole family is how they leave. */
    LastOwner("last_owner"),

    /** The viewer is the hub's superadmin: the operator manages their access on the server. */
    Superadmin("superadmin"),
    ;

    companion object {
        fun fromWire(wire: String): SelfDelete? = entries.firstOrNull { it.wire == wire }
    }
}
