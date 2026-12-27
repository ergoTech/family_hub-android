package familyhub.app.model

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.icons.TileColor
import familyhub.hubkit.models.AuditEntry
import familyhub.hubkit.models.Role
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Whose log: the family's (F11: an owner sees all of it, a member only their own entries) or the hub's (A13, for the
 * superadmin; the Admin tab opens the same page).
 */
enum class AuditScope { Family, Hub }

/** The header of a day's entries: «Today», «Yesterday» or the date (`AuditModel.day`). */
sealed interface AuditDay {
    data object Today : AuditDay

    data object Yesterday : AuditDay

    /** Any other day, written in the app's language by the page. */
    data class On(val date: LocalDate, val noon: Instant) : AuditDay
}

/** The entries of one local day, in order. */
data class AuditGroup(val date: LocalDate, val day: AuditDay, val entries: List<AuditEntry>)

/**
 * F11's logic: the log, newest first, [PAGE_SIZE] at a time, paged by the last entry's id (`AuditModel` of
 * `fh:ios/FamilyHub/UI/Family/AuditView.swift`, family-hub v1.11.0). Read and changed on the main thread; Compose
 * observes its fields.
 */
@Stable
class AuditModel(private val hub: ActiveHub, val scope: AuditScope) {
    var entries: List<AuditEntry>? by mutableStateOf(null)
        private set

    /** The first read failed and there is nothing to show yet. */
    var loadError: Throwable? by mutableStateOf(null)
        private set

    /** The last page was full: there may be older entries. */
    var hasMore: Boolean by mutableStateOf(false)
        private set

    var loadingMore: Boolean by mutableStateOf(false)
        private set

    /** «Show more» failed. */
    var moreError: Throwable? by mutableStateOf(null)
        private set

    /** The family's people, to name an actor the entry carries only as an id. */
    private var names: Map<String, String> by mutableStateOf(emptyMap())

    /** Grows with every [load]: a «Show more» that started before it must not add its page to the new list. */
    private var generation = 0

    /** A member's own entries (what they did or what concerned them). */
    val isMine: Boolean get() = scope == AuditScope.Family && hub.me?.person?.role == Role.Member

    @get:StringRes
    val title: Int
        get() = when (scope) {
            AuditScope.Hub -> R.string.audit_admin_title
            AuditScope.Family -> if (isMine) R.string.audit_mine_title else R.string.audit_account_title
        }

    @get:StringRes
    val emptyText: Int
        get() = when (scope) {
            AuditScope.Hub -> R.string.audit_empty_admin
            AuditScope.Family -> if (isMine) R.string.audit_empty_mine else R.string.audit_empty_account
        }

    /** Reads the newest page again. A failed read leaves what is shown; its error shows only while there is nothing yet. */
    suspend fun load() {
        val started = ++generation
        try {
            val page = fetch(before = null)
            if (started != generation) return
            entries = page
            hasMore = page.size >= PAGE_SIZE
            loadError = null
            moreError = null
        } catch (_: ActionDroppedException) {
            // The answer is not for this session or hub any more: nothing to show or say.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (entries == null) loadError = e
        }
        if (scope == AuditScope.Family && names.isEmpty()) {
            try {
                names = hub.call { it.account() }.members.associate { it.id to it.name }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Without the names an actor is shown by its id: the log itself is read.
            }
        }
    }

    /** «Show more»: the entries before the last one. */
    suspend fun loadMore() {
        val last = entries?.lastOrNull() ?: return
        if (loadingMore) return
        val started = generation
        loadingMore = true
        moreError = null
        try {
            val page = fetch(before = last.id)
            // A refresh came in meanwhile: this page belongs to a list that is gone.
            if (started != generation) return
            // A hub that repeats an entry across two pages must not show it twice (the rows are keyed by id).
            val known = entries.orEmpty().mapTo(HashSet()) { it.id }
            entries = entries.orEmpty() + page.filter { it.id !in known }
            hasMore = page.size >= PAGE_SIZE
        } catch (_: ActionDroppedException) {
            // Nothing to say.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (started == generation) moreError = e
        } finally {
            loadingMore = false
        }
    }

    private suspend fun fetch(before: String?): List<AuditEntry> = when (scope) {
        AuditScope.Family -> hub.call { it.accountAudit(before, PAGE_SIZE) }
        AuditScope.Hub -> hub.call { it.adminAudit(before, PAGE_SIZE) }
    }

    // Words

    /** Who did it: the entry's actor, a person of the family by id, or «System» (null: the page says it). */
    fun who(entry: AuditEntry): String? {
        entry.actorName?.takeIf { it.isNotEmpty() }?.let { return it }
        entry.actorId?.takeIf { it.isNotEmpty() }?.let { return names[it] ?: it }
        return null
    }

    /** The groups of [entries] by local day, in order. */
    fun groups(now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): List<AuditGroup> {
        val groups = mutableListOf<AuditGroup>()
        for (entry in entries.orEmpty()) {
            val date = entry.at.atZone(zone).toLocalDate()
            val last = groups.lastOrNull()
            if (last != null && last.date == date) {
                groups[groups.lastIndex] = last.copy(entries = last.entries + entry)
            } else {
                groups += AuditGroup(date, day(entry.at, now, zone), listOf(entry))
            }
        }
        return groups
    }

    /** What a tile of an action looks like: the web's look table, by the action's prefix. */
    data class Look(@DrawableRes val icon: Int, val color: TileColor)

    companion object {
        /** The page's size: the hub's default, and the web's. */
        const val PAGE_SIZE = 50

        /** The words of [action], or null for an action this app does not know (the page shows the action itself). */
        @StringRes
        fun words(action: String): Int? = AuditActions.words[action]

        fun look(action: String): Look = when {
            action.startsWith("auth.") -> Look(R.drawable.ic_key, TileColor.Gray)
            action.startsWith("oauth.") -> Look(R.drawable.ic_link, TileColor.Green)
            action.startsWith("module.") -> Look(R.drawable.ic_tab_module, TileColor.Blue)
            action.startsWith("account.") -> Look(R.drawable.ic_tab_family, TileColor.Indigo)
            action.startsWith("admin.") -> Look(R.drawable.ic_tab_admin, TileColor.Orange)
            else -> Look(R.drawable.ic_history, TileColor.Gray)
        }

        /** The day header of [time]: «Today», «Yesterday» or the date. */
        fun day(time: Instant, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): AuditDay {
            val date = time.atZone(zone).toLocalDate()
            val today = now.atZone(zone).toLocalDate()
            return when (date) {
                today -> AuditDay.Today
                today.minusDays(1) -> AuditDay.Yesterday
                // Noon of the day: whatever the zone's offset, the date is the same day in the language's format.
                else -> AuditDay.On(date, date.atTime(NOON_HOUR, 0).atZone(zone).toInstant())
            }
        }

        private const val NOON_HOUR = 12
    }
}

/**
 * The log's words for the actions the hub writes (`auditAction` of `FamilyStrings.swift`): the hub's own list of events,
 * as the web's `audit.action.<action>`. An action not here is shown as it is.
 */
object AuditActions {
    val words: Map<String, Int> = mapOf(
        "account.create" to R.string.audit_action_account_create,
        "account.delete" to R.string.audit_action_account_delete,
        "account.invite.create" to R.string.audit_action_account_invite_create,
        "account.invite.revoke" to R.string.audit_action_account_invite_revoke,
        "account.member.leave" to R.string.audit_action_account_member_leave,
        "account.member.remove" to R.string.audit_action_account_member_remove,
        "account.recovery.create" to R.string.audit_action_account_recovery_create,
        "account.recovery.revoke" to R.string.audit_action_account_recovery_revoke,
        "admin.issue-link" to R.string.audit_action_admin_issue_link,
        "admin.reset-access" to R.string.audit_action_admin_reset_access,
        "admin.setup-link" to R.string.audit_action_admin_setup_link,
        "auth.device" to R.string.audit_action_auth_device,
        "auth.device-link.create" to R.string.audit_action_auth_device_link_create,
        "auth.device-link.revoke" to R.string.audit_action_auth_device_link_revoke,
        "auth.join" to R.string.audit_action_auth_join,
        "auth.login" to R.string.audit_action_auth_login,
        "auth.login.fail" to R.string.audit_action_auth_login_fail,
        "auth.logout" to R.string.audit_action_auth_logout,
        "auth.passkey.add" to R.string.audit_action_auth_passkey_add,
        "auth.passkey.delete" to R.string.audit_action_auth_passkey_delete,
        "auth.recover" to R.string.audit_action_auth_recover,
        "auth.register" to R.string.audit_action_auth_register,
        "auth.session.revoke" to R.string.audit_action_auth_session_revoke,
        "auth.sessions.revoke" to R.string.audit_action_auth_sessions_revoke,
        "auth.stepup" to R.string.audit_action_auth_stepup,
        "oauth.client.register" to R.string.audit_action_oauth_client_register,
        "oauth.grant.create" to R.string.audit_action_oauth_grant_create,
        "oauth.grant.revoke" to R.string.audit_action_oauth_grant_revoke,
        "oauth.refresh.reuse" to R.string.audit_action_oauth_refresh_reuse,
        "account.legacy-key.revoke" to R.string.audit_action_account_legacy_key_revoke,
        "admin.legacy-key.import" to R.string.audit_action_admin_legacy_key_import,
        "admin.legacy-key.revoke" to R.string.audit_action_admin_legacy_key_revoke,
        "alerts.telegram" to R.string.audit_action_alerts_telegram,
        "alerts.watched" to R.string.audit_action_alerts_watched,
        "bundle.left_out" to R.string.audit_action_bundle_left_out,
        "bundle.update" to R.string.audit_action_bundle_update,
        "module.consent.reset" to R.string.audit_action_module_consent_reset,
        "module.deploy" to R.string.audit_action_module_deploy,
        "module.access" to R.string.audit_action_module_access,
        "module.disable" to R.string.audit_action_module_disable,
        "module.enable" to R.string.audit_action_module_enable,
        "module.remove" to R.string.audit_action_module_remove,
        "module.remove.done" to R.string.audit_action_module_remove_done,
        "module.remove.fail" to R.string.audit_action_module_remove_fail,
        "module.rollback" to R.string.audit_action_module_rollback,
        "module.secrets" to R.string.audit_action_module_secrets,
        "module.setup" to R.string.audit_action_module_setup,
        "module.start" to R.string.audit_action_module_start,
        "module.stop" to R.string.audit_action_module_stop,
        "module.tools.added" to R.string.audit_action_module_tools_added,
        "module.visibility" to R.string.audit_action_module_visibility,
        "person.erase" to R.string.audit_action_person_erase,
        "person.erase.fail" to R.string.audit_action_person_erase_fail,
        "resources.clean" to R.string.audit_action_resources_clean,
    )
}
