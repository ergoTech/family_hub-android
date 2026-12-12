package familyhub.hubkit.models

import familyhub.hubkit.tabs.ModuleTab
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Reads `GET /api/account` key by key, with explicit wire names, by the rules of the Swift `Codable` models
 * (`fh:ios/HubKit/Sources/HubKit/Models/AccountModels.swift`, `ModuleModels.swift`, `NativeModels.swift`,
 * `Tabs/TabModels.swift`, family-hub v1.11.0). Hand-written rather than generated because those rules are not
 * kotlinx.serialization's:
 * - a list Go may send as `null` or leave out reads as empty (`decodeList`);
 * - a row's `recovery` is three states: absent, `null`, or a link (`RecoveryState.decode`);
 * - a module's `tab` or `access` this app cannot read is none, and the account still reads (`try?`).
 *
 * A required key that is missing, `null` or of another type, or an optional one of another type, makes the whole
 * answer unreadable ([SerializationException]).
 */
internal object AccountJson : WireStrategy<Account>("familyhub.Account") {
    override fun read(root: JsonElement): Account {
        val o = root.obj()
        return Account(
            id = o.string("id"),
            name = o.string("name"),
            members = o.list("members", ::member),
            invites = o.list("invites", ::invite),
            modules = o.list("modules", ::module),
            leaving = o.list("leaving", ::leaving),
        )
    }

    private fun member(e: JsonElement): Member {
        val o = e.obj()
        // The permission catalog's keys (`access_until`, `permissions`, `active`) are not in Family Hub, but Swift
        // reads them: one of another type is an error there too.
        o.optional("access_until")?.time()
        o.optional("permissions")?.arr()?.forEach { it.str() }
        o.optional("active")?.bool()
        return Member(
            id = o.string("id"),
            name = o.string("name"),
            role = o.required("role").role(),
            joinedAt = o.required("joined_at").time(),
            you = o.required("you").bool(),
            recovery = recovery(o),
        )
    }

    private fun recovery(o: JsonObject): RecoveryState {
        if (!o.containsKey("recovery")) return RecoveryState.NotAllowed
        return RecoveryState.Allowed(o.optional("recovery")?.let(::recoveryLink))
    }

    private fun recoveryLink(e: JsonElement): RecoveryLinkInfo {
        val o = e.obj()
        return RecoveryLinkInfo(
            id = o.string("id"),
            createdAt = o.required("created_at").time(),
            expiresAt = o.required("expires_at").time(),
            createdBy = personRef(o.required("created_by")),
        )
    }

    private fun personRef(e: JsonElement): PersonRef {
        val o = e.obj()
        return PersonRef(id = o.string("id"), name = o.string("name"))
    }

    private fun invite(e: JsonElement): InviteRow {
        val o = e.obj()
        o.optional("access_until")?.time()
        o.optional("permissions")?.arr()?.forEach { it.str() }
        return InviteRow(
            id = o.string("id"),
            name = o.string("name"),
            expiresAt = o.required("expires_at").time(),
            role = o.optional("role")?.role(),
        )
    }

    private fun module(e: JsonElement): AccountModule {
        val o = e.obj()
        return AccountModule(
            id = o.string("id"),
            name = o.string("name"),
            description = o.optional("description")?.str() ?: "",
            enabled = o.required("enabled").bool(),
            configured = o.required("configured").bool(),
            healthy = o.required("healthy").bool(),
            mcpUrl = o.optional("mcp_url")?.str() ?: "",
            setupScope = o.optional("setup_scope")?.setupScope() ?: SetupScope.Account,
            setupSteps = o.list("setup_steps", ModuleJson::setupStep),
            setupErrors = o.optional("setup_errors")?.obj()?.mapValues { ModuleJson.localizedText(it.value) } ?: emptyMap(),
            // A tab or an access of a newer contract (a bad shape, an unknown mode) is none: the account still reads.
            tab = orNull { o.optional("tab")?.let(::tab) },
            access = orNull { o.optional("access")?.let(ModuleJson::access) },
        )
    }

    private fun tab(e: JsonElement): ModuleTab {
        val o = e.obj()
        return ModuleTab(
            title = o.optional("title")?.obj()?.mapValues { it.value.str() } ?: emptyMap(),
            icon = o.optional("icon")?.str() ?: "",
            // `try?` in Swift: a pin of another type is "not said".
            pinned = orNull { o.optional("pinned")?.bool() },
        )
    }

    private fun leaving(e: JsonElement): LeavingModule {
        val o = e.obj()
        return LeavingModule(id = o.string("id"), name = o.string("name"), hidden = o.required("hidden").bool())
    }

    private fun JsonElement.role(): Role = when (str()) {
        "owner" -> Role.Owner
        "member" -> Role.Member
        else -> throw SerializationException("an unknown role")
    }

    private fun JsonElement.setupScope(): SetupScope = when (str()) {
        "account" -> SetupScope.Account
        "person" -> SetupScope.Person
        else -> throw SerializationException("an unknown setup scope")
    }
}
