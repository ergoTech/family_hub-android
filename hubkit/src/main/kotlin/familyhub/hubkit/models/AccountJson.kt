package familyhub.hubkit.models

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.icons.PeoplePalette
import familyhub.hubkit.tabs.ModuleTab
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant

/**
 * Reads `GET /api/account` key by key, with explicit wire names, by the rules of the Swift `Codable` models
 * (`fh:ios/HubKit/Sources/HubKit/Models/AccountModels.swift`, `ModuleModels.swift`, `NativeModels.swift`,
 * `Tabs/TabModels.swift`, family-hub v1.11.0). Hand-written rather than generated because those rules are not
 * kotlinx.serialization's:
 * - a list Go may send as `null` or leave out reads as empty (`decodeList`);
 * - a row's `recovery` is three states: absent, `null`, or a link (`RecoveryState.decode`);
 * - a module's `tab` or `access` this app cannot read is none, and the account still reads (`try?`);
 * - so is `people_colors` (v1.16.0), and an index outside the people palette is dropped;
 * - so is `self_delete` (v1.14.0), a word this app does not know included.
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
            peopleColors = orNull { o.optional("people_colors")?.obj()?.mapValues { it.value.int() } }
                ?.filterValues { it in PeoplePalette.entries.indices },
            selfDelete = orNull { o.optional("self_delete")?.str()?.let(SelfDelete::fromWire) },
        )
    }

    private fun member(e: JsonElement): Member {
        val o = e.obj()
        // The permission catalog's keys (`permissions`, `active`) are not in Family Hub, but Swift reads them: one of
        // another type is an error there too.
        o.optional("permissions")?.arr()?.forEach { it.str() }
        o.optional("active")?.bool()
        return Member(
            id = o.string("id"),
            name = o.string("name"),
            role = o.required("role").role(),
            joinedAt = o.required("joined_at").time(),
            you = o.required("you").bool(),
            recovery = recovery(o),
            accessUntil = o.optional("access_until")?.time(),
        )
    }

    /** A row's `recovery` key: three states (absent, `null`, a link). */
    internal fun recovery(o: JsonObject): RecoveryState {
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
            // Of another type, it is not said: the module keeps the rows of an older hub.
            hasSetup = orNull { o.optional("has_setup")?.bool() },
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

    /**
     * The account as the hub writes it, for the snapshot (`HubSnapshot`): [read] gives the same account back. Only
     * what the model holds is written.
     */
    fun write(account: Account): JsonObject = JsonObject(
        buildMap {
            put("id", text(account.id))
            put("name", text(account.name))
            put("members", JsonArray(account.members.map(::writeMember)))
            put("invites", JsonArray(account.invites.map(::writeInvite)))
            put("modules", JsonArray(account.modules.map(::writeModule)))
            put("leaving", JsonArray(account.leaving.map(::writeLeaving)))
            account.peopleColors?.let { colors -> put("people_colors", JsonObject(colors.mapValues { JsonPrimitive(it.value) })) }
            account.selfDelete?.let { put("self_delete", text(it.wire)) }
        },
    )

    private fun writeMember(m: Member): JsonObject = JsonObject(
        buildMap {
            put("id", text(m.id))
            put("name", text(m.name))
            put("role", text(m.role.wire))
            put("joined_at", time(m.joinedAt))
            put("you", JsonPrimitive(m.you))
            // Three states: absent, `null`, or the link.
            when (val r = m.recovery) {
                RecoveryState.NotAllowed -> Unit
                is RecoveryState.Allowed -> put("recovery", r.link?.let(::writeRecoveryLink) ?: JsonNull)
            }
            m.accessUntil?.let { put("access_until", time(it)) }
        },
    )

    internal fun writeRecoveryLink(l: RecoveryLinkInfo): JsonObject = obj(
        "id" to text(l.id),
        "created_at" to time(l.createdAt),
        "expires_at" to time(l.expiresAt),
        "created_by" to obj("id" to text(l.createdBy.id), "name" to text(l.createdBy.name)),
    )

    private fun writeInvite(i: InviteRow): JsonObject = JsonObject(
        buildMap {
            put("id", text(i.id))
            put("name", text(i.name))
            put("expires_at", time(i.expiresAt))
            i.role?.let { put("role", text(it.wire)) }
        },
    )

    private fun writeModule(m: AccountModule): JsonObject = JsonObject(
        buildMap {
            put("id", text(m.id))
            put("name", text(m.name))
            put("description", text(m.description))
            put("enabled", JsonPrimitive(m.enabled))
            put("configured", JsonPrimitive(m.configured))
            put("healthy", JsonPrimitive(m.healthy))
            put("mcp_url", text(m.mcpUrl))
            put("setup_scope", text(m.setupScope.wire))
            put("setup_steps", JsonArray(m.setupSteps.map(ModuleJson::writeSetupStep)))
            put("setup_errors", JsonObject(m.setupErrors.mapValues { ModuleJson.writeLocalizedText(it.value) }))
            m.tab?.let { put("tab", writeTab(it)) }
            m.access?.let { put("access", ModuleJson.accessBody(it)) }
            m.hasSetup?.let { put("has_setup", JsonPrimitive(it)) }
        },
    )

    private fun writeTab(t: ModuleTab): JsonObject = JsonObject(
        buildMap {
            put("title", JsonObject(t.title.mapValues { text(it.value) }))
            put("icon", text(t.icon))
            t.pinned?.let { put("pinned", JsonPrimitive(it)) }
        },
    )

    private fun writeLeaving(l: LeavingModule): JsonObject =
        obj("id" to text(l.id), "name" to text(l.name), "hidden" to JsonPrimitive(l.hidden))

    private fun obj(vararg pairs: Pair<String, JsonElement>): JsonObject = JsonObject(mapOf(*pairs))

    private fun text(value: String): JsonPrimitive = JsonPrimitive(value)

    private fun time(value: Instant): JsonPrimitive = JsonPrimitive(HubJson.formatTime(value))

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
