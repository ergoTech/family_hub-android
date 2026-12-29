package familyhub.app.model

import android.content.res.Resources
import android.icu.text.DateFormat
import android.icu.text.ListFormatter
import android.icu.util.TimeZone
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import familyhub.app.R
import familyhub.hubkit.models.TunnelCheck
import familyhub.hubkit.models.TunnelEvent
import familyhub.hubkit.models.TunnelModule
import familyhub.hubkit.models.TunnelModuleUpdate
import familyhub.hubkit.models.TunnelPhase
import familyhub.hubkit.models.TunnelProblem
import familyhub.hubkit.models.TunnelProfileError
import familyhub.hubkit.models.TunnelRoute
import familyhub.hubkit.models.TunnelRouteCounts
import familyhub.hubkit.models.TunnelScope
import familyhub.hubkit.models.TunnelSession
import familyhub.hubkit.models.TunnelSetting
import familyhub.hubkit.models.TunnelState
import familyhub.hubkit.tabs.TabTone
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

// What the tunnel card says, worked out from the hub's state with no view involved (`TunnelLogic` of
// `fh:ios/FamilyHub/UI/Tunnel/TunnelLogic.swift`, family-hub v1.23.0; `fh:docs/DESIGN.md` §8.12), so the unit tests read
// every word the screens draw. Times are the hub's: Europe/Warsaw, 24-hour.

/**
 * How the status row looks: the tile's glyph and colour, the title, the subtitle's parts, the hub's deployer words, and
 * what sits at its end.
 */
data class TunnelLook(
    val title: String,
    val parts: List<String>,
    val tone: TabTone,
    /** «!» in place of the router: an error that needs action. */
    val isError: Boolean = false,
    /** The superadmin's card: the deployer's own words, in mono on their own line. */
    val deployerWords: String? = null,
    /** A spinner at the end (connecting). */
    val busy: Boolean = false,
    /** «Check» at the end (working and down). */
    val checks: Boolean = false,
    /** «Replace profile» under the status (error states). */
    val replaces: Boolean = false,
)

/**
 * The footnote under the status card: when the router answered and the check (working), what to check (down), and the
 * hub's warnings (in the warning colour). Other states have none.
 */
data class TunnelFootnote(
    /** The plain lines, each of parts joined by «·». */
    val lines: List<List<String>>,
    /** The hub's warning parts; empty: none. */
    val warning: List<String>,
) {
    val isEmpty: Boolean get() = lines.isEmpty() && warning.isEmpty()
}

/** The value at the end of the entry row: the words and their dot's tone (null: no dot). */
data class TunnelEntry(val text: String, val tone: TabTone?)

/** The question before a change that ends sessions. */
data class TunnelQuestion(val title: String, val text: String)

/** The tunnel card's words in the app's language: [resources] and [locale] are the ones the screen draws with. */
class TunnelWords(
    private val resources: Resources,
    private val locale: Locale,
    /** The language the modules' titles are picked in, a BCP 47 tag. */
    private val language: String = locale.toLanguageTag(),
) {
    private fun text(@StringRes id: Int, vararg args: Any): String = resources.getString(id, *args)

    private fun plural(@PluralsRes id: Int, n: Int, vararg args: Any): String = resources.getQuantityString(id, n, *args)

    // Times and names

    /** «12:10»: a clock time in Europe/Warsaw, whatever the phone's settings. */
    fun clock(at: Instant): String = CLOCK.format(at)

    /** «today, 09:41», «yesterday, 21:00», «19 December, 08:55»: the day in the app's language, the clock in Warsaw. */
    fun eventTime(at: Instant, now: Instant): String {
        val day = at.atZone(ZONE).toLocalDate()
        val today = now.atZone(ZONE).toLocalDate()
        return when (day) {
            today -> text(R.string.tunnel_time_today, clock(at))
            today.minusDays(1) -> text(R.string.tunnel_time_yesterday, clock(at))
            else -> {
                val format = DateFormat.getInstanceForSkeleton(if (day.year == today.year) "dMMMM" else "dMMMMy", locale)
                format.timeZone = TimeZone.getTimeZone(ZONE.id)
                "${format.format(Date.from(at))}, ${clock(at)}"
            }
        }
    }

    /** «20 s ago», «2 min ago», «2 h ago», «3 days ago»: days in full words. */
    fun ago(at: Instant, now: Instant): String {
        val seconds = maxOf(0, java.time.Duration.between(at, now).seconds)
        return when {
            seconds < MINUTE -> text(R.string.tunnel_ago_seconds, seconds.toInt())
            seconds < HOUR -> text(R.string.tunnel_ago_minutes, (seconds / MINUTE).toInt())
            seconds < DAY -> text(R.string.tunnel_ago_hours, (seconds / HOUR).toInt())
            else -> (seconds / DAY).toInt().let { plural(R.plurals.tunnel_ago_days, it, it) }
        }
    }

    /** «Alice and Bob», «Alice, Bob, and Carol» in the app's language. */
    fun names(names: List<String>): String = ListFormatter.getInstance(locale).format(names)

    /** The module as the person reads it: its tab's title in the app's language, else English, else its name. */
    fun name(row: TunnelModule): String = row.displayName(language)

    // The status row

    /** Null for a state without a status row: no tunnels here, or no profile. */
    fun look(s: TunnelState): TunnelLook? {
        val hub = s.scope == TunnelScope.Hub
        val deployer = s.status?.error?.takeIf { hub && it.isNotEmpty() }
        return when (s.phase) {
            TunnelPhase.Unavailable, TunnelPhase.Empty -> null
            TunnelPhase.Up -> TunnelLook(text(R.string.tunnel_up), exitParts(s.check), TabTone.Success, checks = true)
            TunnelPhase.Down -> {
                val since = s.status?.downSince ?: s.incident?.since
                val noAnswer = since?.let { text(R.string.tunnel_down_since, clock(it)) } ?: text(R.string.tunnel_down_notime)
                val effect = if (hub) {
                    hubDownParts(s.routeCounts)
                } else {
                    listOf(text(if (s.holds) R.string.tunnel_down_wait else R.string.tunnel_down_direct))
                }
                TunnelLook(
                    text(R.string.tunnel_down), listOf(noAnswer) + effect, TabTone.Warning, deployerWords = deployer, checks = true,
                )
            }
            TunnelPhase.Error -> TunnelLook(
                text(R.string.tunnel_error_title),
                listOf(errorText(s.status?.errorCode.orEmpty(), s.profile?.endpointHost.orEmpty(), s.profile?.shortAddress.orEmpty())),
                TabTone.Danger, isError = true, deployerWords = deployer, replaces = true,
            )
            TunnelPhase.ProfileError -> TunnelLook(
                profileErrorText(s.profileError), listOf(text(R.string.tunnel_profile_error_text)), TabTone.Danger,
                isError = true, replaces = true,
            )
            TunnelPhase.Applying -> TunnelLook(
                text(R.string.tunnel_connecting), listOf(text(R.string.tunnel_connecting_text)), TabTone.Neutral, busy = true,
            )
        }
    }

    /**
     * «Exit via Poland», «203.0.113.7», or «The router answers» before a check (or after a failed one: the footnote says
     * it failed).
     */
    private fun exitParts(check: TunnelCheck?): List<String> {
        if (check == null || !check.ok || check.exitIp.isEmpty()) return listOf(text(R.string.tunnel_up_unchecked))
        val code = check.country.uppercase(Locale.ROOT)
        if (code == "PL") return listOf(text(R.string.tunnel_exit_pl), check.exitIp)
        // An unknown code comes back as it is.
        val country = if (code.length == 2) Locale.Builder().setRegionOrNull(code)?.getDisplayCountry(locale).orEmpty() else ""
        if (country.isEmpty() || country == code) return listOf(check.exitIp)
        return listOf(text(R.string.tunnel_exit_country, country), check.exitIp)
    }

    private fun Locale.Builder.setRegionOrNull(code: String): Locale? = runCatching { setRegion(code).build() }.getOrNull()

    /** The hub's down line after the time: «2 modules wait, 1 goes direct», or one of them alone. */
    fun hubDownParts(c: TunnelRouteCounts): List<String> = when {
        c.blocked == 0 && c.direct == 0 -> emptyList()
        c.direct == 0 -> listOf(plural(R.plurals.tunnel_hub_down_wait, c.blocked, c.blocked))
        c.blocked == 0 -> listOf(plural(R.plurals.tunnel_hub_down_direct, c.direct, c.direct))
        else -> listOf(
            plural(R.plurals.tunnel_hub_down_wait, c.blocked, c.blocked) + ", " +
                plural(R.plurals.tunnel_hub_down_direct_after, c.direct, c.direct),
        )
    }

    /** The app's words of the server's error codes. */
    private fun errorText(code: String, host: String, address: String): String = when (code) {
        "address_refused" -> text(R.string.tunnel_error_address_refused, address)
        "endpoint_refused" -> text(R.string.tunnel_error_endpoint_refused)
        "endpoint_unresolved" -> text(R.string.tunnel_error_endpoint_unresolved, host)
        else -> text(R.string.tunnel_error_tunnel_error)
    }

    private fun profileErrorText(error: TunnelProfileError?): String = text(
        when (error) {
            TunnelProfileError.Unreadable -> R.string.tunnel_profile_error_unreadable
            TunnelProfileError.Invalid -> R.string.tunnel_profile_error_invalid
            TunnelProfileError.Refused -> R.string.tunnel_profile_error_refused
            TunnelProfileError.TooMany, is TunnelProfileError.Other, null -> R.string.tunnel_profile_error_too_many
        },
    )

    fun footnote(s: TunnelState, now: Instant): TunnelFootnote {
        val lines = mutableListOf<List<String>>()
        val warning = mutableListOf<String>()
        val hub = s.scope == TunnelScope.Hub
        when (s.phase) {
            TunnelPhase.Up -> {
                val check = s.check
                val parts = listOfNotNull(
                    s.status?.latestHandshake?.let { text(R.string.tunnel_answered, ago(it, now)) },
                    check?.at?.takeIf { check.ok }?.let { text(R.string.tunnel_checked_at, clock(it)) },
                )
                if (parts.isNotEmpty()) lines += parts
                if (check != null && !check.ok) lines += listOf(text(R.string.tunnel_check_failed))
                val errors = s.routeCounts.error
                if (hub && errors > 0) warning += plural(R.plurals.tunnel_hub_warn_modules, errors, errors)
            }
            TunnelPhase.Down ->
                lines += listOf(text(if (hub) R.string.tunnel_hub_down_footnote else R.string.tunnel_down_footnote))
            else -> Unit
        }
        if (hub && s.broken.isNotEmpty() && (s.phase == TunnelPhase.Up || s.phase == TunnelPhase.Down)) {
            warning += plural(R.plurals.tunnel_hub_warn_families, s.broken.size, s.broken.size)
        }
        return TunnelFootnote(lines, warning)
    }

    fun entry(s: TunnelState): TunnelEntry = when (s.phase) {
        TunnelPhase.Unavailable -> TunnelEntry(text(R.string.tunnel_entry_unavailable), null)
        TunnelPhase.Empty -> TunnelEntry(text(R.string.tunnel_entry_none), null)
        TunnelPhase.Applying -> TunnelEntry(text(R.string.tunnel_connecting), TabTone.Neutral)
        TunnelPhase.Up -> TunnelEntry(text(R.string.tunnel_entry_up), TabTone.Success)
        TunnelPhase.Down -> TunnelEntry(text(R.string.tunnel_entry_down), TabTone.Warning)
        TunnelPhase.Error, TunnelPhase.ProfileError -> TunnelEntry(text(R.string.tunnel_entry_error), TabTone.Danger)
    }

    // A module's row

    /** The summary's parts; empty for a switched-off module without settings of its own (only its name shows). */
    fun summary(row: TunnelModule): List<String> {
        if (!row.on && !row.hasOwnSettings) return emptyList()
        return listOfNotNull(
            text(if (row.effectiveKillSwitch.value) R.string.tunnel_summary_block else R.string.tunnel_summary_direct),
            text(R.string.tunnel_summary_module).takeIf { row.effectiveKillSwitch.source == TunnelSetting.Source.Module },
            text(R.string.tunnel_summary_lan).takeIf { row.lan },
        )
    }

    /** «own settings» after the summary on a row with settings of its own. */
    fun badge(row: TunnelModule): TabScreen.Badge? =
        if (row.hasOwnSettings) TabScreen.Badge(text(R.string.tunnel_badge_own), TabTone.Accent) else null

    /**
     * A route's badge: green through the tunnel, grey waiting or held, orange direct, red an error. A route the deployer
     * has not reported is waiting.
     */
    fun route(route: TunnelRoute?): TabScreen.Badge = when (route?.state ?: TunnelRoute.State.Pending) {
        TunnelRoute.State.Tunnel -> TabScreen.Badge(
            route?.since?.let { text(R.string.tunnel_route_tunnel, clock(it)) } ?: text(R.string.tunnel_route_pending),
            TabTone.Success,
        )
        TunnelRoute.State.Direct -> TabScreen.Badge(text(R.string.tunnel_route_direct), TabTone.Warning)
        TunnelRoute.State.Error -> TabScreen.Badge(text(R.string.tunnel_route_error), TabTone.Danger)
        TunnelRoute.State.Pending, TunnelRoute.State.Blocked -> TabScreen.Badge(text(R.string.tunnel_route_pending), TabTone.Neutral)
    }

    // A profile's problems and notes, by code

    /** «Line 3: …», or the reason alone (capitalised) for the profile as a whole. */
    fun problem(problem: TunnelProblem): String {
        val reason = text(
            when (problem.code) {
                TunnelProblem.PARSE -> R.string.tunnel_code_conf_parse
                "conf_unknown_key" -> R.string.tunnel_code_conf_unknown_key
                "conf_duplicate_key" -> R.string.tunnel_code_conf_duplicate_key
                "conf_missing_section" -> R.string.tunnel_code_conf_missing_section
                "conf_missing_key" -> R.string.tunnel_code_conf_missing_key
                "conf_multiple_interfaces" -> R.string.tunnel_code_conf_multiple_interfaces
                "conf_multiple_peers" -> R.string.tunnel_code_conf_multiple_peers
                "conf_not_full_tunnel" -> R.string.tunnel_code_conf_not_full_tunnel
                "conf_bad_endpoint" -> R.string.tunnel_code_conf_bad_endpoint
                "conf_bad_address" -> R.string.tunnel_code_conf_bad_address
                "conf_address_taken" -> R.string.tunnel_code_conf_address_taken
                "conf_bad_key" -> R.string.tunnel_code_conf_bad_key
                "conf_bad_value" -> R.string.tunnel_code_conf_bad_value
                else -> R.string.tunnel_code_other
            },
        )
        return atLine(problem, reason) ?: reason.replaceFirstChar { it.titlecase(locale) }
    }

    /** «Line 3: …»; null for the profile as a whole. */
    private fun atLine(problem: TunnelProblem, words: String): String? =
        if (problem.line > 0) text(R.string.tunnel_problems_line, problem.line, words) else null

    /** Why the hub refused an upload: its [problems] without the warnings, which it lists among them. */
    fun refusals(problems: List<TunnelProblem>): List<String> = problems.filterNot { it.warning }.map(::problem)

    /**
     * What a refused upload's [problems] only note (`warning` of `fh:docs/DESIGN.md` §8.12): nothing the profile breaks.
     * A note this app has no words for is the hub's own English ones, as on the web; one without any is not drawn.
     */
    fun notes(problems: List<TunnelProblem>): List<String> = problems.filter { it.warning }.mapNotNull { note ->
        val words = warning(note.code) ?: note.message.trim().ifEmpty { null } ?: return@mapNotNull null
        atLine(note, words) ?: words
    }

    /** A profile's note; null for a code this app does not know (not drawn). */
    fun warning(code: String): String? = when (code) {
        "conf_ipv6_dropped" -> text(R.string.tunnel_warn_conf_ipv6_dropped)
        "conf_dns_ignored" -> text(R.string.tunnel_warn_conf_dns_ignored)
        "conf_listen_port_ignored" -> text(R.string.tunnel_warn_conf_listen_port_ignored)
        else -> null
    }

    /** Why a family's tunnel is left out, for the superadmin. */
    fun broken(error: TunnelProfileError): String = text(
        when (error) {
            TunnelProfileError.Unreadable -> R.string.tunnel_broken_unreadable
            TunnelProfileError.Invalid -> R.string.tunnel_broken_invalid
            TunnelProfileError.Refused -> R.string.tunnel_broken_refused
            TunnelProfileError.TooMany, is TunnelProfileError.Other -> R.string.tunnel_broken_too_many
        },
    )

    /** An event's words; null for a kind of a newer hub. */
    fun event(kind: TunnelEvent.Kind?): String? = when (kind) {
        TunnelEvent.Kind.Profile -> text(R.string.tunnel_event_profile)
        TunnelEvent.Kind.DownBlocked -> text(R.string.tunnel_event_down_blocked)
        TunnelEvent.Kind.DownDirect -> text(R.string.tunnel_event_down_direct)
        TunnelEvent.Kind.Restored -> text(R.string.tunnel_event_restored)
        null -> null
    }

    // The questions that end sessions: the count and the people

    /** «Services go direct from the server again. 2 sessions end: Alice and Bob.» */
    fun removeText(s: TunnelState): String {
        val base = text(R.string.tunnel_remove_text)
        val count = s.sessions.size
        if (count == 0) return base
        return base + " " + plural(R.plurals.tunnel_remove_sessions, count, count, names(s.sessions.shownNames()))
    }

    /** «End 2 sessions?» and whose. */
    fun endSessions(sessions: List<TunnelSession>): TunnelQuestion {
        val names = sessions.shownNames()
        val whose = when (names.size) {
            0 -> ""
            1 -> text(R.string.tunnel_confirm_end_one, names.single())
            else -> text(R.string.tunnel_confirm_end_many, names(names))
        }
        return TunnelQuestion(plural(R.plurals.tunnel_confirm_end_title, sessions.size, sessions.size), whose)
    }

    /** The people of the sessions, those who are gone and one named twice left out. */
    private fun List<TunnelSession>.shownNames(): List<String> = distinctBy { it.person }.map { it.name }.filter { it.isNotEmpty() }

    private companion object {
        val ZONE: ZoneId = ZoneId.of("Europe/Warsaw")
        val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(ZONE)

        const val MINUTE = 60L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
    }
}

/** The events this app can name. */
val TunnelState.shownEvents: List<TunnelEvent> get() = events.filter { it.kind != null }

/** The sessions that end when the general kill switch turns to [on]: of the rows that are on and follow it. */
fun TunnelState.endedByGeneralKillSwitch(on: Boolean): List<TunnelSession> = modules.flatMap { it.endedByGeneralKillSwitch(on) }

/** The sessions [update] ends: the change is asked about first when there are any. */
fun TunnelModule.endedBy(update: TunnelModuleUpdate): List<TunnelSession> = if (update.endsSessions(this)) sessions else emptyList()
