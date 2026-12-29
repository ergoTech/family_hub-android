package familyhub.fakehub

import familyhub.hubkit.icons.PeoplePalette
import familyhub.hubkit.models.TunnelBroken
import familyhub.hubkit.models.TunnelCheck
import familyhub.hubkit.models.TunnelEvent
import familyhub.hubkit.models.TunnelIncident
import familyhub.hubkit.models.TunnelLimits
import familyhub.hubkit.models.TunnelModule
import familyhub.hubkit.models.TunnelModuleUpdate
import familyhub.hubkit.models.TunnelProblem
import familyhub.hubkit.models.TunnelProfile
import familyhub.hubkit.models.TunnelProfileError
import familyhub.hubkit.models.TunnelRoute
import familyhub.hubkit.models.TunnelRouteCounts
import familyhub.hubkit.models.TunnelScope
import familyhub.hubkit.models.TunnelSession
import familyhub.hubkit.models.TunnelSetting
import familyhub.hubkit.models.TunnelState
import familyhub.hubkit.models.TunnelStatus
import java.time.Duration
import java.time.Instant

// The fake hub's tunnels (`fh:ios/HubKit/Sources/HubKit/Fakes/FakeHubTunnel.swift`, family-hub v1.23.0) with the hub's
// rules where the app can see them (`fh:docs/DESIGN.md` §8.12): the owner or the superadmin, step-up for an upload, a
// removal and opening the home network, `400 invalid_profile` with problems, the kill switch's precedence (the row's own,
// the module's default, the general switch), a change that moves a session's traffic ends it, the check's rate limit. A
// scope never offered answers 404, as a hub without tunnels. The samples are the mock-ups' data, with times relative to
// the fake hub's clock.

/** A tunnel the fake hub keeps. No conf text is ever in it: the hub keeps the facts, and its keys sealed. */
internal data class FakeTunnel(
    val state: TunnelState,
    /** The modules' own kill-switch defaults (the manifest's `tunnel.kill_switch`), by module id. */
    val declared: Map<String, Boolean> = emptyMap(),
    /** When an `applying` tunnel comes up; null: it is not applying. */
    val appliesAt: Instant? = null,
    /** The times of the exit checks (6 a minute). */
    val checks: List<Instant> = emptyList(),
)

/** The states of the mock-ups a debug launch or a test asks for; [wire] is the debug launch's word. */
enum class FakeTunnelSample(val wire: String, val scope: TunnelScope = TunnelScope.Family) {
    /** No profile (the family's). */
    Empty("empty"),

    /** A profile, `applying`; it comes up a moment later. */
    Connecting("connecting"),

    /** Working, checked, two sessions through the tunnel. */
    Up("up"),

    /** Down, the services wait. */
    DownBlocked("down-blocked"),

    /** Down, the browser's own "Go direct while down": it goes direct. */
    DownDirect("down-direct"),

    /** `endpoint_unresolved`. */
    Error("error"),

    /** The server runs no tunnels. */
    Unavailable("unavailable"),

    /** The stored profile is refused by the server (`profile_error: refused`). */
    ProfileError("profile-error"),

    /** The hub's tunnel, working, six modules, one broken family tunnel. */
    Hub("hub", TunnelScope.Hub),

    /** The hub's tunnel down. */
    HubDown("hub-down", TunnelScope.Hub),

    /** The hub's tunnel with no profile. */
    HubEmpty("hub-empty", TunnelScope.Hub),
}

/** The rules of the tunnels and the samples. */
internal object FakeTunnels {
    /** How long an uploaded profile stays `applying`. */
    val APPLY: Duration = Duration.ofSeconds(2)

    private val CHECK_WINDOW: Duration = Duration.ofMinutes(1)
    private const val MAX_CHECKS = 6

    /** A profile the fake hub takes (the family's router of the mock-ups). The keys are words in base64, not keys. */
    val GOOD_CONF = """
        [Interface]
        PrivateKey = cGxhY2Vob2xkZXJwbGFjZWhvbGRlcnBsYWNlaG9sZGVyPQ==
        Address = 10.66.0.2/32
        DNS = 192.0.2.53

        [Peer]
        PublicKey = eFRJQkE1cmJwbGFjZWhvbGRlcnBsYWNlaG9sZGVyMTI=
        PresharedKey = cHNrcGxhY2Vob2xkZXJwbGFjZWhvbGRlcnBsYWNlaG8=
        Endpoint = vpn.example.net:51820
        AllowedIPs = 0.0.0.0/0
    """.trimIndent()

    /** A profile the fake hub refuses with three problems (lines 3, 6 and 11). */
    val BAD_CONF = """
        [Interface]
        PrivateKey = cGxhY2Vob2xkZXJwbGFjZWhvbGRlcnBsYWNlaG9sZGVyPQ==
        Address = 203.0.113.9/32

        [Peer]
        PostUp = iptables -A FORWARD -j ACCEPT
        PublicKey = eFRJQkE1cmJwbGFjZWhvbGRlcnBsYWNlaG9sZGVyMTI=
        Endpoint = vpn.example.net:51820


        AllowedIPs = 10.0.0.0/8
    """.trimIndent()

    // Rules

    /** The tunnel at [now]: an applying one comes up once its time has come. */
    fun settle(t: FakeTunnel, now: Instant): FakeTunnel {
        val at = t.appliesAt ?: return t
        if (now < at) return t
        val modules = if (t.state.scope != TunnelScope.Hub) {
            t.state.modules
        } else {
            t.state.modules.map { if (it.on) it.copy(route = TunnelRoute(TunnelRoute.State.Tunnel, now)) else it }
        }
        return recount(
            t.copy(
                state = t.state.copy(
                    applied = true, modules = modules, statusAt = now,
                    status = TunnelStatus(TunnelStatus.State.Up, latestHandshake = now),
                ),
                appliesAt = null,
            ),
        )
    }

    fun uploaded(t: FakeTunnel, profile: TunnelProfile, now: Instant): FakeTunnel = recount(
        t.copy(
            state = t.state.copy(
                profile = profile, profileError = null, status = TunnelStatus(TunnelStatus.State.Applying), applied = false,
                check = null, incident = null, events = listOf(TunnelEvent(TunnelEvent.Kind.Profile, now)) + t.state.events,
                // A new profile moves the traffic of every session through the tunnel: they end.
                modules = t.state.modules.map { if (it.on) it.copy(sessions = emptyList()) else it },
            ),
            appliesAt = now.plus(APPLY),
        ),
    )

    fun removed(t: FakeTunnel): FakeTunnel = recount(
        reapply(
            FakeTunnel(
                TunnelState(
                    scope = t.state.scope, available = t.state.available, broken = t.state.broken,
                    modules = t.state.modules.map { TunnelModule(it.id, it.name, it.title, it.eligible) },
                ),
                t.declared,
            ),
        ),
    )

    fun withKillSwitch(t: FakeTunnel, on: Boolean): FakeTunnel {
        val next = reapply(t.copy(state = t.state.copy(killSwitch = on)))
        // A module that is on and whose effective kill switch moved ends its sessions.
        val modules = next.state.modules.zip(t.state.modules) { row, before ->
            if (row.on && row.effectiveKillSwitch.value != before.effectiveKillSwitch.value) row.copy(sessions = emptyList()) else row
        }
        return recount(next.copy(state = next.state.copy(modules = modules)))
    }

    fun withModule(t: FakeTunnel, id: String, update: TunnelModuleUpdate): FakeTunnel {
        val modules = t.state.modules.map { row ->
            if (row.id != id) {
                row
            } else {
                row.copy(
                    on = update.on, killSwitch = update.killSwitch, lan = update.lan,
                    sessions = if (update.endsSessions(row)) emptyList() else row.sessions,
                    route = when {
                        t.state.scope != TunnelScope.Hub -> row.route
                        !update.on -> null
                        row.on -> row.route
                        else -> TunnelRoute(TunnelRoute.State.Pending)
                    },
                )
            }
        }
        return recount(reapply(t.copy(state = t.state.copy(modules = modules))))
    }

    /** The checks of the last minute; null past the limit. */
    fun checked(t: FakeTunnel, now: Instant): FakeTunnel? {
        val recent = t.checks.filter { Duration.between(it, now) < CHECK_WINDOW }
        if (recent.size >= MAX_CHECKS) return null
        val hub = t.state.scope == TunnelScope.Hub
        val check = if (t.state.status?.state == TunnelStatus.State.Up) {
            TunnelCheck(ok = true, exitIp = if (hub) "198.51.100.24" else "203.0.113.7", country = "PL", colo = "WAW", at = now)
        } else {
            TunnelCheck(ok = false, error = if (hub) "no answer through the tunnel" else "the check through the tunnel failed", at = now)
        }
        return t.copy(state = t.state.copy(check = check), checks = recent + now)
    }

    /** Each row's kill switch from the precedence: its own, the module's default, the general switch. */
    fun reapply(t: FakeTunnel): FakeTunnel = t.copy(
        state = t.state.copy(
            modules = t.state.modules.map { row ->
                val fallback = t.declared[row.id]?.let { TunnelSetting(it, TunnelSetting.Source.Module) }
                    ?: TunnelSetting(t.state.killSwitch, TunnelSetting.Source.Tunnel)
                row.copy(
                    defaultKillSwitch = fallback,
                    effectiveKillSwitch = row.killSwitch?.let { TunnelSetting(it, TunnelSetting.Source.Override) } ?: fallback,
                )
            },
        ),
    )

    fun recount(t: FakeTunnel): FakeTunnel {
        val routes = if (t.state.scope == TunnelScope.Hub) {
            t.state.modules.filter { it.on }.map { it.route }
        } else {
            t.state.sessions.map { it.route }
        }
        val by = routes.groupingBy { it?.state ?: TunnelRoute.State.Pending }.eachCount()
        fun n(state: TunnelRoute.State) = by[state] ?: 0
        val counts = TunnelRouteCounts(
            tunnel = n(TunnelRoute.State.Tunnel), pending = n(TunnelRoute.State.Pending), blocked = n(TunnelRoute.State.Blocked),
            direct = n(TunnelRoute.State.Direct), error = n(TunnelRoute.State.Error),
        )
        return t.copy(state = t.state.copy(routeCounts = counts))
    }

    // The profile's parser (the few rules the app's screens show)

    /** What the parser reads of a .conf: a profile, or the problems that refuse it. */
    sealed interface Parsed {
        class Taken(val profile: TunnelProfile) : Parsed

        /** [problems] as the hub lists them: by line, the warnings among the refusals. */
        class Refused(val problems: List<TunnelProblem>) : Parsed
    }

    fun parse(conf: String, now: Instant): Parsed {
        // As the hub: nothing past the limit is read.
        if (conf.encodeToByteArray().size > TunnelLimits.MAX_PROFILE_BYTES) {
            return Parsed.Refused(listOf(TunnelProblem(TunnelProblem.PARSE, message = "the profile is too large")))
        }
        val problems = mutableListOf<TunnelProblem>()
        val warnings = mutableListOf<TunnelProblem>()
        val sections = mutableSetOf<String>()
        var section = ""
        var address = ""
        var host = ""
        var port = 0
        var preshared = false
        var full = false
        conf.lines().forEachIndexed { index, raw ->
            val n = index + 1
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            if (line.startsWith("[")) {
                section = line
                sections += line
                return@forEachIndexed
            }
            val key = line.substringBefore('=').trim()
            val value = line.substringAfter('=', "").trim()
            if (key.isEmpty() || value.isEmpty()) {
                problems += TunnelProblem(TunnelProblem.PARSE, n, "not a WireGuard profile line")
                return@forEachIndexed
            }
            when (section to key) {
                INTERFACE to "Address" -> {
                    address = value
                    if (PRIVATE.none { address.startsWith(it) }) {
                        problems += TunnelProblem("conf_bad_address", n, "the address must be a private one")
                    }
                }
                INTERFACE to "DNS" -> warnings += TunnelProblem("conf_dns_ignored", n, "DNS is not used", warning = true)
                INTERFACE to "PrivateKey", PEER to "PublicKey" -> Unit
                PEER to "PresharedKey" -> preshared = true
                PEER to "Endpoint" -> {
                    host = value.substringBefore(':')
                    port = value.substringAfter(':', "").toIntOrNull() ?: 0
                }
                PEER to "AllowedIPs" -> {
                    full = "0.0.0.0/0" in value
                    if (!full) problems += TunnelProblem("conf_not_full_tunnel", n, "AllowedIPs must route all traffic")
                }
                else -> problems += TunnelProblem("conf_unknown_key", n, "$key is not supported")
            }
        }
        if (INTERFACE !in sections || PEER !in sections) {
            problems += TunnelProblem("conf_missing_section", message = "no [Interface] or [Peer]")
        }
        if (problems.isEmpty() && (address.isEmpty() || host.isEmpty() || !full)) {
            problems += TunnelProblem("conf_missing_key", message = "a key is missing")
        }
        if (problems.isNotEmpty()) return Parsed.Refused((problems + warnings).sortedBy { it.line })
        return Parsed.Taken(TunnelProfile(address, host, port, "xTIBA5rb", preshared, warnings, now))
    }

    private const val INTERFACE = "[Interface]"
    private const val PEER = "[Peer]"
    private val PRIVATE = listOf("10.", "192.168.", "100.64.")

    // The mock-ups' samples

    private fun seconds(n: Long): Duration = Duration.ofSeconds(n)

    private fun at(hours: Long, minutes: Long = 0): Duration = Duration.ofHours(hours).plusMinutes(minutes)

    fun sample(sample: FakeTunnelSample, now: Instant): FakeTunnel =
        if (sample.scope == TunnelScope.Hub) hubSample(sample, now) else familySample(sample, now)

    private fun title(en: String, uk: String) = mapOf("en" to en, "uk" to uk)

    private fun familySample(sample: FakeTunnelSample, now: Instant): FakeTunnel {
        fun ago(d: Duration): Instant = now.minus(d)
        val tunnel = TunnelRoute.State.Tunnel
        val browser = TunnelModule(
            "browser", "Browser", title("Browser", "Браузер"), on = true,
            sessions = listOf(
                TunnelSession("per_alice", "Alice", 1, TunnelRoute(tunnel, ago(seconds(600)))),
                TunnelSession("per_bob", "Bob", 4, TunnelRoute(tunnel, ago(seconds(360)))),
            ),
        )
        val quiet = browser.copy(sessions = emptyList())
        val up = familyUp(now, listOf(browser))
        var appliesAt: Instant? = null
        val state = when (sample) {
            FakeTunnelSample.Empty ->
                up.copy(profile = null, check = null, status = null, events = emptyList(), modules = listOf(quiet))
            FakeTunnelSample.Connecting -> {
                appliesAt = now.plus(APPLY)
                up.copy(
                    status = TunnelStatus(TunnelStatus.State.Applying), applied = false, check = null,
                    profile = up.profile?.copy(uploadedAt = ago(seconds(60))),
                    events = listOf(TunnelEvent(TunnelEvent.Kind.Profile, ago(seconds(60)))), modules = listOf(quiet),
                )
            }
            FakeTunnelSample.DownBlocked, FakeTunnelSample.DownDirect -> {
                val direct = sample == FakeTunnelSample.DownDirect
                val since = ago(seconds(480))
                val route = TunnelRoute(if (direct) TunnelRoute.State.Direct else TunnelRoute.State.Blocked, since)
                val kind = if (direct) TunnelEvent.Kind.DownDirect else TunnelEvent.Kind.DownBlocked
                up.copy(
                    status = TunnelStatus(TunnelStatus.State.Down, latestHandshake = ago(seconds(660)), downSince = since),
                    incident = TunnelIncident(since, blocked = !direct),
                    events = listOf(TunnelEvent(kind, since)) + up.events,
                    modules = listOf(
                        browser.copy(
                            killSwitch = if (direct) false else null,
                            sessions = listOf(TunnelSession("per_alice", "Alice", 1, route)),
                        ),
                    ),
                )
            }
            FakeTunnelSample.Error -> up.copy(
                status = TunnelStatus(
                    TunnelStatus.State.Error, error = "the server could not set up this tunnel", errorCode = "endpoint_unresolved",
                ),
                check = null, modules = listOf(quiet),
            )
            FakeTunnelSample.Unavailable -> TunnelState(TunnelScope.Family, available = false)
            FakeTunnelSample.ProfileError ->
                up.copy(profileError = TunnelProfileError.Refused, status = null, check = null, modules = listOf(quiet))
            else -> up
        }
        return recount(reapply(FakeTunnel(state, mapOf("browser" to true), appliesAt)))
    }

    /** A family's working tunnel with [modules]. */
    private fun familyUp(now: Instant, modules: List<TunnelModule>, endpoint: String = "vpn.example.net"): TunnelState {
        fun ago(d: Duration): Instant = now.minus(d)
        return TunnelState(
            scope = TunnelScope.Family,
            profile = TunnelProfile(
                address = "10.66.0.2/32", endpointHost = endpoint, peerFingerprint = "xTIBA5rb", presharedKey = true,
                warnings = listOf(
                    TunnelProblem("conf_ipv6_dropped", 3, warning = true), TunnelProblem("conf_dns_ignored", 4, warning = true),
                ),
                uploadedAt = ago(at(15, 20)),
            ),
            modules = modules,
            check = TunnelCheck(ok = true, exitIp = "203.0.113.7", country = "PL", colo = "WAW", at = ago(seconds(300))),
            status = TunnelStatus(TunnelStatus.State.Up, latestHandshake = ago(seconds(20))),
            statusAt = ago(seconds(5)),
            events = listOf(
                TunnelEvent(TunnelEvent.Kind.Restored, ago(at(2, 39))),
                TunnelEvent(TunnelEvent.Kind.DownBlocked, ago(at(3, 2))),
                TunnelEvent(TunnelEvent.Kind.Profile, ago(at(15, 20))),
                TunnelEvent(TunnelEvent.Kind.Restored, ago(at(42, 18))),
                TunnelEvent(TunnelEvent.Kind.DownBlocked, ago(at(42, 40))),
            ),
        )
    }

    /** The hub's working tunnel with [modules]. */
    private fun hubUp(now: Instant, modules: List<TunnelModule>, endpoint: String = "pl-exit.example.net"): TunnelState {
        fun ago(d: Duration): Instant = now.minus(d)
        return TunnelState(
            scope = TunnelScope.Hub,
            profile = TunnelProfile(
                address = "10.77.0.2/32", endpointHost = endpoint, peerFingerprint = "Qm7cZ2vd", uploadedAt = ago(at(123, 25)),
            ),
            killSwitch = true,
            modules = modules,
            check = TunnelCheck(ok = true, exitIp = "198.51.100.24", country = "PL", colo = "WAW", at = ago(at(0, 22))),
            status = TunnelStatus(TunnelStatus.State.Up, latestHandshake = ago(seconds(35))),
            statusAt = ago(seconds(5)),
            events = listOf(
                TunnelEvent(TunnelEvent.Kind.Restored, ago(at(5))),
                TunnelEvent(TunnelEvent.Kind.DownBlocked, ago(at(5, 22))),
                TunnelEvent(TunnelEvent.Kind.Profile, ago(at(123, 25))),
            ),
        )
    }

    private fun hubSample(sample: FakeTunnelSample, now: Instant): FakeTunnel {
        fun ago(d: Duration): Instant = now.minus(d)
        val down = sample == FakeTunnelSample.HubDown
        val outage = ago(seconds(480))
        val through = TunnelRoute(if (down) TunnelRoute.State.Blocked else TunnelRoute.State.Tunnel, ago(at(3, 18)))
        val photos = if (down) {
            TunnelRoute(TunnelRoute.State.Direct, outage)
        } else {
            TunnelRoute(
                TunnelRoute.State.Error, errorCode = "route_refused",
                error = "route_refused: 10.77.0.0/24 overlaps fh-net-photos (10.77.0.0/24); give the tunnel another address",
            )
        }
        val modules = listOf(
            TunnelModule("school", "School", title("School diary", "Шкільний щоденник"), on = true, route = through),
            TunnelModule("photos", "Photos", title("Photo album", "Фотоальбом"), on = true, killSwitch = false, route = photos),
            TunnelModule(
                "browser", "Browser", title("Browser", "Браузер"), on = true,
                route = TunnelRoute(if (down) TunnelRoute.State.Blocked else TunnelRoute.State.Pending),
            ),
            TunnelModule("notes", "Notes", title("Notes", "Нотатки")),
            // An off row lists the direct workers a tick on would move.
            TunnelModule(
                "reminders", "Reminders", title("Reminders", "Нагадування"),
                sessions = if (down) {
                    emptyList()
                } else {
                    listOf(TunnelSession("per_marek", "Marek", 0), TunnelSession("per_alice", "Alice", 1))
                },
            ),
            TunnelModule("vault", "Vault", title("Vault", "Сейф"), lan = true),
        )
        val up = hubUp(now, modules).copy(broken = listOf(TunnelBroken("acc_7q2mxk", TunnelProfileError.Unreadable)))
        val state = when (sample) {
            FakeTunnelSample.HubDown -> up.copy(
                status = TunnelStatus(
                    TunnelStatus.State.Down, latestHandshake = ago(seconds(660)), downSince = outage,
                    error = "no handshake for 3m (last 2026-12-22 11:09:12 UTC)",
                ),
                incident = TunnelIncident(outage, blocked = true),
                events = listOf(TunnelEvent(TunnelEvent.Kind.DownBlocked, outage), up.events.last()),
            )
            FakeTunnelSample.HubEmpty -> up.copy(
                profile = null, status = null, check = null, events = emptyList(), broken = emptyList(),
                modules = modules.map { it.copy(on = false, route = null) },
            )
            else -> up
        }
        return recount(reapply(FakeTunnel(state, mapOf("browser" to true))))
    }

    // The demo's

    /**
     * The demo's two tunnels, both working: [browser] is the one module of the family's, and [hub] (id, name, on) those
     * of the hub's. [people] are the viewer's family in its order: the browser's sessions are the first two's.
     */
    fun demo(
        now: Instant,
        browser: Pair<String, String>,
        hub: List<Triple<String, String, Boolean>>,
        people: List<Pair<String, String>>,
    ): Map<TunnelScope, FakeTunnel> {
        fun since(minutes: Long) = TunnelRoute(TunnelRoute.State.Tunnel, now.minus(Duration.ofMinutes(minutes)))
        val sessions = people.take(2).mapIndexed { i, (id, name) -> TunnelSession(id, name, PeoplePalette.familyOrder[i], since(10L - 4 * i)) }
        val family = familyUp(
            now, listOf(TunnelModule(browser.first, browser.second, on = true, sessions = sessions)), endpoint = "vpn.example.com",
        )
        val rows = hub.map { (id, name, on) -> TunnelModule(id, name, on = on, route = if (on) since(198) else null) }
        return mapOf(
            TunnelScope.Family to recount(reapply(FakeTunnel(family, mapOf(browser.first to true)))),
            TunnelScope.Hub to recount(reapply(FakeTunnel(hubUp(now, rows, endpoint = "exit.example.com"), mapOf(browser.first to true)))),
        )
    }
}
