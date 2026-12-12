package familyhub.hubkit.models

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.tabs.ModuleTab
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.time.Instant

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
internal object AccountJson : DeserializationStrategy<Account> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("familyhub.Account")

    override fun deserialize(decoder: Decoder): Account {
        val json = decoder as? JsonDecoder ?: throw SerializationException("the account reads only from JSON")
        return account(json.decodeJsonElement())
    }

    fun account(root: JsonElement): Account {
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
        // Read for their types only: the setup steps and errors join with the Services screens.
        o.optional("setup_steps")?.arr()?.forEach { it.obj() }
        o.optional("setup_errors")?.obj()
        return AccountModule(
            id = o.string("id"),
            name = o.string("name"),
            description = o.optional("description")?.str() ?: "",
            enabled = o.required("enabled").bool(),
            configured = o.required("configured").bool(),
            healthy = o.required("healthy").bool(),
            mcpUrl = o.optional("mcp_url")?.str() ?: "",
            setupScope = o.optional("setup_scope")?.setupScope() ?: SetupScope.Account,
            // A tab or an access of a newer contract (a bad shape, an unknown mode) is none: the account still reads.
            tab = orNull { o.optional("tab")?.let(::tab) },
            access = orNull { o.optional("access")?.let(::access) },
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

    private fun access(e: JsonElement): ModuleAccess {
        val o = e.obj()
        val mode = when (o.string("mode")) {
            "all" -> ModuleAccess.Mode.All
            "selected" -> ModuleAccess.Mode.Selected
            else -> throw SerializationException("an unknown access mode")
        }
        val people = o.optional("people")?.arr()?.map { it.str() } ?: emptyList()
        // Swift keeps the people only for `selected`.
        return if (mode == ModuleAccess.Mode.Selected) ModuleAccess.selected(people) else ModuleAccess.All
    }

    private fun leaving(e: JsonElement): LeavingModule {
        val o = e.obj()
        return LeavingModule(id = o.string("id"), name = o.string("name"), hidden = o.required("hidden").bool())
    }

    private fun <T> orNull(read: () -> T?): T? = try {
        read()
    } catch (_: SerializationException) {
        null
    }

    private fun JsonElement.obj(): JsonObject = this as? JsonObject ?: throw SerializationException("not an object")

    private fun JsonElement.arr(): JsonArray = this as? JsonArray ?: throw SerializationException("not a list")

    private fun JsonElement.str(): String {
        val p = this as? JsonPrimitive
        if (p == null || !p.isString) throw SerializationException("not a string")
        return p.content
    }

    private fun JsonElement.bool(): Boolean {
        val p = this as? JsonPrimitive
        if (p == null || p.isString) throw SerializationException("not a boolean")
        return p.booleanOrNull ?: throw SerializationException("not a boolean")
    }

    private fun JsonElement.time(): Instant =
        HubJson.parseTime(str()) ?: throw SerializationException("not an RFC 3339 time")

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

    /** The key's value; a missing key or `null` is absent. */
    private fun JsonObject.optional(key: String): JsonElement? = this[key]?.takeIf { it !is JsonNull }

    private fun JsonObject.required(key: String): JsonElement =
        optional(key) ?: throw SerializationException("no $key")

    private fun JsonObject.string(key: String): String = required(key).str()

    /** A list Go may send as `null` or leave out: both are empty. */
    private fun <T> JsonObject.list(key: String, item: (JsonElement) -> T): List<T> =
        optional(key)?.arr()?.map(item) ?: emptyList()
}
