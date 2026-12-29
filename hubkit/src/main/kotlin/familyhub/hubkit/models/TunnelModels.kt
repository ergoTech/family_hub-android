package familyhub.hubkit.models

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.icons.PeoplePalette
import familyhub.hubkit.tabs.ModuleTab
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant

// The tunnel card's API (`fh:docs/DESIGN.md` §8.12; `fh:ios/HubKit/Sources/HubKit/Models/TunnelModels.swift`,
// family-hub v1.23.0): the superadmin's hub tunnel (`/api/admin/tunnel`) and a family owner's own
// (`/api/account/tunnel`). One state shape for both scopes; every write that answers the state answers this. The home
// network has no general switch: each module row has its own `lan`, off by default, opened only with step-up.

/** Whose tunnel: the family's (owner) or the hub's (superadmin). [path] is the routes' prefix. */
enum class TunnelScope(val wire: String, val path: String) {
    Family("family", "/api/account/tunnel"),
    Hub("hub", "/api/admin/tunnel"),
}

/** `GET …/tunnel`: the whole card. */
data class TunnelState(
    val scope: TunnelScope,
    /** Whether this server runs tunnels at all; [reason] is the deployer's word (the superadmin's answer only). */
    val available: Boolean = true,
    val reason: String = "",
    /** Null until a profile is uploaded; the keys are never in it. */
    val profile: TunnelProfile? = null,
    /** Why the stored profile is left out of what the server runs; null when it is not. */
    val profileError: TunnelProfileError? = null,
    /** The general kill switch. */
    val killSwitch: Boolean = false,
    val modules: List<TunnelModule> = emptyList(),
    /** The last exit check; null before any. */
    val check: TunnelCheck? = null,
    val routeCounts: TunnelRouteCounts = TunnelRouteCounts(),
    /** The deployer's view of the tunnel; null before it reported. */
    val status: TunnelStatus? = null,
    val statusAt: Instant? = null,
    /** False while the deployer has not applied the hub's last change: read again after a few seconds. */
    val applied: Boolean = true,
    val incident: TunnelIncident? = null,
    /** The last 20, newest first. */
    val events: List<TunnelEvent> = emptyList(),
    /** The superadmin's answer only: the families' tunnels left out (empty otherwise). */
    val broken: List<TunnelBroken> = emptyList(),
) {
    /** The card's state, as the screens sort it: what decides the status row and the entry row's words. */
    val phase: TunnelPhase
        get() = when {
            !available -> TunnelPhase.Unavailable
            profile == null -> TunnelPhase.Empty
            profileError != null -> TunnelPhase.ProfileError
            else -> when (status?.state) {
                TunnelStatus.State.Up -> TunnelPhase.Up
                TunnelStatus.State.Down -> TunnelPhase.Down
                TunnelStatus.State.Error -> TunnelPhase.Error
                TunnelStatus.State.Applying, null -> TunnelPhase.Applying
            }
        }

    /** The sessions through the tunnel: those of the rows that are on, in module order (a removal ends them). */
    val sessions: List<TunnelSession> get() = modules.filter { it.on }.flatMap { it.sessions }

    /** While down: any switched-on module holds its traffic back (its kill switch is on). */
    val holds: Boolean get() = modules.any { it.on && it.effectiveKillSwitch.value }
}

/** What the status row shows. */
enum class TunnelPhase {
    /** The server runs no tunnels. */
    Unavailable,

    /** No profile yet. */
    Empty,

    /** A profile, not running yet (`applying`, or no word from the deployer yet). */
    Applying,
    Up,
    Down,

    /** The server could not set the tunnel up ([TunnelStatus.errorCode]). */
    Error,

    /** The stored profile is left out ([TunnelState.profileError]). */
    ProfileError,
}

/** The profile's facts (no keys ever). */
data class TunnelProfile(
    val address: String,
    val endpointHost: String,
    val endpointPort: Int = 51820,
    /** The router public key's short fingerprint. */
    val peerFingerprint: String = "",
    val presharedKey: Boolean = false,
    val warnings: List<TunnelProblem> = emptyList(),
    val uploadedAt: Instant? = null,
) {
    /** The tunnel address without its prefix length ("10.66.0.2/32" → "10.66.0.2"). */
    val shortAddress: String get() = address.split('/').firstOrNull { it.isNotEmpty() } ?: address

    /** "vpn.example.net:51820". */
    val endpoint: String get() = if (endpointPort > 0) "$endpointHost:$endpointPort" else endpointHost
}

/**
 * A refusal of an upload (`problems` of `400 invalid_profile`) or a profile's warning: the code the app translates, the
 * line (0: the profile as a whole) and the hub's English words.
 */
data class TunnelProblem(
    val code: String,
    val line: Int = 0,
    val message: String = "",
    val warning: Boolean = false,
) {
    companion object {
        /** What the hub answers a profile it cannot read at all: also one larger than [TunnelLimits.MAX_PROFILE_BYTES]. */
        const val PARSE = "conf_parse"

        /** The problems of a refused upload (`400 invalid_profile`); null for any other error. */
        fun of(error: Throwable): List<TunnelProblem>? {
            if (error !is HubError || error.code != HubErrorCode.Other("invalid_profile")) return null
            val raw = error.details["problems"] ?: return null
            return orNull { raw.arr().map(TunnelJson::problem) } ?: emptyList()
        }
    }
}

object TunnelLimits {
    /** The largest profile the hub takes (`MaxProfileBytes` of `fh:internal/tunnels/profile.go`). */
    const val MAX_PROFILE_BYTES = 8 shl 10
}

/** Why a stored profile is left out of what the server runs. */
sealed interface TunnelProfileError {
    /** This hub cannot open the profile any more. */
    data object Unreadable : TunnelProfileError

    /** The stored profile breaks a rule. */
    data object Invalid : TunnelProfileError

    /** The server refused it (offered again after 30 minutes or once it changes). */
    data object Refused : TunnelProfileError

    /** Past the 64 tunnels the server takes. */
    data object TooMany : TunnelProfileError

    data class Other(val wire: String) : TunnelProfileError

    companion object {
        fun fromWire(wire: String): TunnelProfileError = when (wire) {
            "unreadable" -> Unreadable
            "invalid" -> Invalid
            "refused" -> Refused
            "too_many" -> TooMany
            else -> Other(wire)
        }
    }
}

/**
 * A module's row: the tick, its own kill switch (null: the default), its own home-network switch, what applies and what
 * "By default" stands for, the hub tunnel's route and the sessions its tick would end.
 */
data class TunnelModule(
    val id: String,
    /** The manifest's name: shown only for a module without a tab ([displayName]). */
    val name: String,
    /** The tab's title per language ("en", "uk", "pt-BR"); empty for a module without a tab. */
    val title: Map<String, String> = emptyMap(),
    /** False for a row kept from before (the module went): it can be turned off, not on. */
    val eligible: Boolean = true,
    val on: Boolean = false,
    /** The row's own kill switch; null: the default ([defaultKillSwitch]). */
    val killSwitch: Boolean? = null,
    /** The module's own home-network switch, off by default (no general one exists). */
    val lan: Boolean = false,
    val effectiveKillSwitch: TunnelSetting = TunnelSetting(false, TunnelSetting.Source.Tunnel),
    val defaultKillSwitch: TunnelSetting = effectiveKillSwitch,
    /** The hub tunnel's route of a row that is on; null for a family's rows and before the deployer reported. */
    val route: TunnelRoute? = null,
    /**
     * The workers the row's tick would move, and so end, the oldest first: of a row that is on those through the tunnel,
     * of one that is off those the tunnel would take (their route null).
     */
    val sessions: List<TunnelSession> = emptyList(),
) {
    /** The row has settings of its own (the "own mode" badge). */
    val hasOwnSettings: Boolean get() = killSwitch != null || lan

    /** Its name as its tab shows it in [language] ([ModuleTab.label]), else the manifest's name. */
    fun displayName(language: String): String {
        val label = if (title.isEmpty()) "" else ModuleTab(title = title, icon = "").label(language)
        return label.ifEmpty { name }
    }

    /** The sessions the general kill switch set to [value] ends: those of a row that is on, follows it, and would change. */
    fun endedByGeneralKillSwitch(value: Boolean): List<TunnelSession> =
        if (on && effectiveKillSwitch.source == TunnelSetting.Source.Tunnel && effectiveKillSwitch.value != value) {
            sessions
        } else {
            emptyList()
        }
}

/** A switch's value and where it comes from. */
data class TunnelSetting(val value: Boolean, val source: Source) {
    enum class Source(val wire: String) {
        /** The row's own. */
        Override("override"),

        /** The module's manifest default (`tunnel.kill_switch`). */
        Module("module"),

        /** The tunnel's general switch. */
        Tunnel("tunnel"),
    }
}

/** A route as the deployer sees it. */
data class TunnelRoute(
    /** An unknown state of a newer hub reads as [State.Pending]. */
    val state: State,
    val since: Instant? = null,
    /** The deployer's words (the superadmin's) or a fixed text (a family's). */
    val error: String = "",
    val errorCode: String = "",
) {
    enum class State(val wire: String) {
        /** Not running yet. */
        Pending("pending"),
        Tunnel("tunnel"),

        /** The tunnel is down and the kill switch off. */
        Direct("direct"),

        /** The tunnel is down and the kill switch on. */
        Blocked("blocked"),
        Error("error"),
    }
}

/** A family's worker through its tunnel: the person (name and colour) and its route. */
data class TunnelSession(
    val person: String,
    /** `""` for a person who is gone. */
    val name: String,
    /** The person's index in `PeoplePalette.entries`; null when gone. */
    val color: Int? = null,
    val route: TunnelRoute? = null,
)

/** The last exit check through the tunnel. */
data class TunnelCheck(
    val ok: Boolean,
    val exitIp: String = "",
    /** ISO 3166 alpha-2 ("PL"). */
    val country: String = "",
    val colo: String = "",
    val error: String = "",
    val at: Instant? = null,
)

/** The routes the answer shows, by state (a shown route that is `null` counts as [pending]). */
data class TunnelRouteCounts(
    val tunnel: Int = 0,
    val pending: Int = 0,
    val blocked: Int = 0,
    val direct: Int = 0,
    val error: Int = 0,
)

/** The deployer's view of the tunnel. */
data class TunnelStatus(
    /** An unknown state of a newer hub reads as [State.Applying]. */
    val state: State,
    val latestHandshake: Instant? = null,
    val downSince: Instant? = null,
    /** The deployer's words (the superadmin's) or a fixed text (a family's). */
    val error: String = "",
    /** `address_refused`, `endpoint_refused`, `endpoint_unresolved` or `tunnel_error`. */
    val errorCode: String = "",
) {
    enum class State(val wire: String) {
        Applying("applying"),
        Up("up"),
        Down("down"),
        Error("error"),
    }
}

/** A down tunnel while traffic should go through it. */
data class TunnelIncident(val since: Instant?, val blocked: Boolean)

/** An event of the tunnel's log. [kind] is null for a kind of a newer hub (not drawn). */
data class TunnelEvent(val kind: Kind?, val at: Instant?) {
    enum class Kind(val wire: String) {
        Profile("profile"),
        DownBlocked("down_blocked"),
        DownDirect("down_direct"),
        Restored("restored"),
    }
}

/** A family's tunnel left out, as the superadmin sees it: the account id and the error, nothing else. */
data class TunnelBroken(val account: String, val error: TunnelProfileError)

/**
 * `PUT …/modules/{id}`: the row, whole. [killSwitch] null is the default; [lan] true opens the home network for this
 * module alone (step-up), false keeps it closed.
 */
data class TunnelModuleUpdate(val on: Boolean, val killSwitch: Boolean?, val lan: Boolean) {
    /** The row as it is now. */
    constructor(row: TunnelModule) : this(row.on, row.killSwitch, row.lan)

    /** The change reaches the home network where the row did not before (the hub asks for step-up then). */
    fun opensHome(from: TunnelModule): Boolean = on && lan && !(from.on && from.lan)

    /**
     * The change moves the traffic of the row's sessions: a tick on or off (an off row's sessions are those the tunnel
     * would take), or, on a row that is on, a kill switch whose value in effect changes. The home network keeps the exit
     * address, so it ends no session.
     */
    fun endsSessions(of: TunnelModule): Boolean = when {
        of.sessions.isEmpty() -> false
        on != of.on -> true
        else -> of.on && (killSwitch ?: of.defaultKillSwitch.value) != of.effectiveKillSwitch.value
    }
}

/** Reads the tunnel's answers and writes its bodies. As in Swift, a scalar of the wrong type reads as its default. */
internal object TunnelJson {
    private fun JsonObject.text(key: String): String = orNull { optional(key)?.str() } ?: ""

    private fun JsonObject.flag(key: String): Boolean? = orNull { optional(key)?.bool() }

    private fun JsonObject.number(key: String): Int? = orNull { optional(key)?.int() }

    private fun JsonObject.at(key: String): Instant? = orNull { optional(key)?.time() }

    fun state(e: JsonElement): TunnelState {
        val o = e.obj()
        return TunnelState(
            scope = TunnelScope.entries.firstOrNull { it.wire == o.text("scope") } ?: TunnelScope.Family,
            available = o.flag("available") ?: false,
            reason = o.text("reason"),
            profile = o.optional("profile")?.let(::profile),
            profileError = o.text("profile_error").ifEmpty { null }?.let(TunnelProfileError::fromWire),
            killSwitch = o.flag("kill_switch") ?: false,
            modules = o.list("modules", ::module),
            check = o.optional("check")?.let(::check),
            routeCounts = o.optional("route_counts")?.let(::routeCounts) ?: TunnelRouteCounts(),
            status = o.optional("status")?.let(::status),
            statusAt = o.at("status_at"),
            applied = o.flag("applied") ?: true,
            incident = o.optional("incident")?.obj()?.let { TunnelIncident(it.at("since"), it.flag("blocked") ?: false) },
            events = o.list("events") { item ->
                val event = item.obj()
                TunnelEvent(TunnelEvent.Kind.entries.firstOrNull { it.wire == event.text("kind") }, event.at("at"))
            },
            broken = o.list("broken") { item ->
                val broken = item.obj()
                TunnelBroken(broken.string("account"), TunnelProfileError.fromWire(broken.text("error")))
            },
        )
    }

    private fun profile(e: JsonElement): TunnelProfile {
        val o = e.obj()
        return TunnelProfile(
            address = o.text("address"),
            endpointHost = o.text("endpoint_host"),
            endpointPort = o.number("endpoint_port") ?: 0,
            peerFingerprint = o.text("peer_fingerprint"),
            presharedKey = o.flag("preshared_key") ?: false,
            warnings = o.list("warnings", ::problem),
            uploadedAt = o.at("uploaded_at"),
        )
    }

    fun problem(e: JsonElement): TunnelProblem {
        val o = e.obj()
        return TunnelProblem(o.text("code"), o.number("line") ?: 0, o.text("message"), o.flag("warning") ?: false)
    }

    private fun module(e: JsonElement): TunnelModule {
        val o = e.obj()
        val effective = killSwitch(o, "effective") ?: TunnelSetting(false, TunnelSetting.Source.Tunnel)
        return TunnelModule(
            id = o.string("id"),
            name = o.text("name"),
            title = orNull { o.optional("title")?.obj()?.mapValues { it.value.str() } } ?: emptyMap(),
            eligible = o.flag("eligible") ?: false,
            on = o.flag("on") ?: false,
            killSwitch = o.flag("kill_switch"),
            lan = o.flag("lan") ?: false,
            effectiveKillSwitch = effective,
            defaultKillSwitch = killSwitch(o, "defaults") ?: effective,
            route = o.optional("route")?.let(::route),
            sessions = o.list("sessions", ::session),
        )
    }

    private fun killSwitch(row: JsonObject, key: String): TunnelSetting? = orNull {
        row.optional(key)?.obj()?.optional("kill_switch")?.obj()?.let { o ->
            TunnelSetting(
                value = o.flag("value") ?: false,
                source = TunnelSetting.Source.entries.firstOrNull { it.wire == o.text("source") } ?: TunnelSetting.Source.Tunnel,
            )
        }
    }

    private fun route(e: JsonElement): TunnelRoute {
        val o = e.obj()
        return TunnelRoute(
            state = TunnelRoute.State.entries.firstOrNull { it.wire == o.text("state") } ?: TunnelRoute.State.Pending,
            since = o.at("since"),
            error = o.text("error"),
            errorCode = o.text("error_code"),
        )
    }

    private fun session(e: JsonElement): TunnelSession {
        val o = e.obj()
        return TunnelSession(
            person = o.text("person"),
            name = o.text("name"),
            color = o.number("color")?.takeIf { it in PeoplePalette.entries.indices },
            route = o.optional("route")?.let(::route),
        )
    }

    fun check(e: JsonElement): TunnelCheck {
        val o = e.obj()
        return TunnelCheck(
            ok = o.flag("ok") ?: false,
            exitIp = o.text("exit_ip"),
            country = o.text("country"),
            colo = o.text("colo"),
            error = o.text("error"),
            at = o.at("at"),
        )
    }

    private fun routeCounts(e: JsonElement): TunnelRouteCounts {
        val o = e.obj()
        fun n(key: String) = maxOf(0, o.number(key) ?: 0)
        return TunnelRouteCounts(n("tunnel"), n("pending"), n("blocked"), n("direct"), n("error"))
    }

    private fun status(e: JsonElement): TunnelStatus {
        val o = e.obj()
        return TunnelStatus(
            state = TunnelStatus.State.entries.firstOrNull { it.wire == o.text("state") } ?: TunnelStatus.State.Applying,
            latestHandshake = o.at("latest_handshake"),
            downSince = o.at("down_since"),
            error = o.text("error"),
            errorCode = o.text("error_code"),
        )
    }

    /** The body of `PUT …/modules/{id}`. The default kill switch is sent as an explicit null: the row is sent whole. */
    fun body(update: TunnelModuleUpdate): JsonObject = JsonObject(
        mapOf(
            "on" to JsonPrimitive(update.on),
            "kill_switch" to (update.killSwitch?.let { JsonPrimitive(it) } ?: JsonNull),
            "lan" to JsonPrimitive(update.lan),
        ),
    )
}

/** `GET …/tunnel` and every write that answers the state. */
internal object TunnelStateJson : WireStrategy<TunnelState>("familyhub.TunnelState") {
    override fun read(root: JsonElement): TunnelState = TunnelJson.state(root)
}

/** `POST …/tunnel/check`. */
internal object TunnelCheckJson : WireStrategy<TunnelCheck>("familyhub.TunnelCheck") {
    override fun read(root: JsonElement): TunnelCheck = TunnelJson.check(root)
}
