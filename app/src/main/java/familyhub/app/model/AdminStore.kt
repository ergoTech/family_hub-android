package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.AdminAccount
import familyhub.hubkit.models.AdminAccountCreated
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.AdminOwner
import familyhub.hubkit.models.Allowlist
import familyhub.hubkit.models.DeployerJob
import familyhub.hubkit.models.KeptModule
import familyhub.hubkit.models.ModuleAlert
import familyhub.hubkit.models.ModuleDataChoice
import familyhub.hubkit.models.ModuleRelease
import familyhub.hubkit.models.ModuleVisibility
import familyhub.hubkit.models.TelegramSettings
import familyhub.hubkit.models.TelegramUpdate
import familyhub.hubkit.snapshot.AdminSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * What the Admin tab knows about the hub: the installed modules, the families, the alerts and the rest, read through
 * [ActiveHub.call], and every write of the tab (`fh:ios/FamilyHub/UI/Admin/AdminStore.swift`, family-hub v1.11.0). The
 * screens read it; they never call the hub themselves, so the rules (step-up words, what is read again after a write)
 * live in one place. Read and changed on the main thread; Compose observes its fields.
 *
 * Starts from the hub's snapshot: the lists it holds are drawn at once and read again by [refreshAll].
 */
@Stable
class AdminStore(private val hub: ActiveHub) {
    /** The installed modules; null until read (or kept in the snapshot). */
    var modules: List<AdminModule>? by mutableStateOf(null)
        private set

    var modulesError: Throwable? by mutableStateOf(null)
        private set

    /** The modules removed with their data kept. */
    var kept: List<KeptModule> by mutableStateOf(emptyList())
        private set

    var alerts: List<ModuleAlert>? by mutableStateOf(null)
        private set

    var alertsError: Throwable? by mutableStateOf(null)
        private set

    var accounts: List<AdminAccount>? by mutableStateOf(null)
        private set

    var accountsError: Throwable? by mutableStateOf(null)
        private set

    var allowlist: Allowlist? by mutableStateOf(null)
        private set

    var allowlistError: Throwable? by mutableStateOf(null)
        private set

    /** Telegram's settings: read by their own screen, and never kept in the snapshot (a form). */
    var telegram: TelegramSettings? by mutableStateOf(null)
        private set

    var telegramError: Throwable? by mutableStateOf(null)
        private set

    private val releaseChecks = mutableStateMapOf<String, ModuleRelease>()
    private var loadingReleases: Set<String> by mutableStateOf(emptySet())

    /** A module's release check by module id: absent until read. */
    val releases: Map<String, ModuleRelease> get() = releaseChecks

    /** The release check of [id] is being read now. */
    fun isReleaseLoading(id: String): Boolean = id in loadingReleases

    /** What a page over the root did, for the root's snackbar (the iOS app's toast); [consumeFlash] takes it. */
    sealed interface Flash {
        data class FamilyDeleted(val name: String) : Flash

        data class KeptWiped(val module: String) : Flash

        /** An owner's recovery link was revoked: A3's to say, or the root's when A3 was left meanwhile. */
        data object RecoveryRevoked : Flash
    }

    var flash: Flash? by mutableStateOf(null)
        private set

    fun say(message: Flash) {
        flash = message
    }

    fun consumeFlash(shown: Flash) {
        if (flash == shown) flash = null
    }

    init {
        bind()
    }

    /** Starts from the hub's snapshot for the lists it has none of yet. */
    fun bind() {
        val snapshot = hub.snapshot?.admin ?: return
        if (modules == null) modules = snapshot.modules
        if (kept.isEmpty()) kept = snapshot.kept.orEmpty()
        if (alerts == null) alerts = snapshot.alerts
        if (accounts == null) accounts = snapshot.accounts
        if (allowlist == null) allowlist = snapshot.allowlist
    }

    /** The lists as they are now, into the hub's snapshot (Telegram's settings stay out: a form). */
    private fun keep() {
        val snapshot = AdminSnapshot(modules, kept, alerts, accounts, allowlist)
        hub.keep { it.withAdmin { snapshot } }
    }

    /** The module with this id, when it is installed. */
    fun module(id: String): AdminModule? = modules?.firstOrNull { it.id == id }

    /** A module's name, or its id for one that is not installed. */
    fun name(id: String): String = module(id)?.displayName(hub.language()) ?: id

    fun alerts(module: String): ModuleAlerts = ModuleAlerts.of(alerts.orEmpty(), module)

    /** G6: the hub says this person is not its administrator (a role lost while the tab was open). */
    val noAccess: Boolean get() = (modulesError as? HubError)?.code == HubErrorCode.Forbidden && modules == null

    // Reads

    /** The hub's refresh epoch [loadOnce] last read for. */
    private var loadedEpoch = -1

    /**
     * [refreshAll] unless the root already read for this [epoch] (`.task` once, then `onHubRefresh`): coming back to the
     * root from a page does not read again.
     */
    suspend fun loadOnce(epoch: Int) {
        if (epoch == loadedEpoch) return
        bind()
        refreshAll()
        loadedEpoch = epoch
    }

    /** Everything the root shows, at once: on appear, on pull to refresh and when the app comes back. */
    suspend fun refreshAll() {
        coroutineScope {
            listOf(
                async { refreshModules() },
                async { refreshKept() },
                async { refreshAlerts() },
                async { refreshAccounts() },
                async { refreshAllowlist() },
            ).awaitAll()
        }
    }

    /**
     * The modules and the alerts every [interval] while it runs (A1, IA §1.3): the caller runs it only while the tab is
     * on the front, and stops it with the coroutine.
     */
    suspend fun poll(interval: Duration = POLL_INTERVAL) {
        while (true) {
            delay(interval)
            refreshModules()
            refreshAlerts()
        }
    }

    suspend fun refreshModules() {
        when (val read = read { it.adminModules() }) {
            is Read.Ok -> {
                if (read.value != modules) modules = read.value
                modulesError = null
                keep()
            }
            is Read.Err -> modulesError = read.error
            null -> Unit
        }
    }

    suspend fun refreshKept() {
        // An optional section: a hub without the route shows nothing rather than an error.
        val read = read { it.keptModules() }
        if (read is Read.Ok) {
            if (read.value != kept) kept = read.value
            keep()
        }
    }

    suspend fun refreshAlerts() {
        when (val read = read { it.alerts() }) {
            is Read.Ok -> {
                if (read.value != alerts) alerts = read.value
                alertsError = null
                keep()
            }
            is Read.Err -> alertsError = read.error
            null -> Unit
        }
    }

    suspend fun refreshAccounts() {
        when (val read = read { it.adminAccounts() }) {
            is Read.Ok -> {
                if (read.value != accounts) accounts = read.value
                accountsError = null
                keep()
            }
            is Read.Err -> accountsError = read.error
            null -> Unit
        }
    }

    suspend fun refreshAllowlist() {
        when (val read = read { it.allowlist() }) {
            is Read.Ok -> {
                if (read.value != allowlist) allowlist = read.value
                allowlistError = null
                keep()
            }
            is Read.Err -> allowlistError = read.error
            null -> Unit
        }
    }

    suspend fun refreshTelegram() {
        when (val read = read { it.telegramSettings() }) {
            is Read.Ok -> {
                telegram = read.value
                telegramError = null
            }
            is Read.Err -> telegramError = read.error
            null -> Unit
        }
    }

    /**
     * A module's release check; [refresh] makes the deployer read the repo again.
     *
     * @throws ActionDroppedException when the answer is no longer wanted.
     */
    suspend fun refreshRelease(id: String, refresh: Boolean = false) {
        loadingReleases = loadingReleases + id
        try {
            releaseChecks[id] = hub.call { it.release(id, refresh) }
        } finally {
            loadingReleases = loadingReleases - id
        }
    }

    /** The release check, once; an answer the deployer cannot give just leaves it unknown (the plain «Update»). */
    suspend fun loadRelease(id: String) {
        if (id in releaseChecks || id in loadingReleases) return
        try {
            refreshRelease(id)
        } catch (e: CancellationException) {
            if (e !is ActionDroppedException) throw e
        } catch (_: Exception) {
        }
    }

    private sealed interface Read<out T> {
        class Ok<T>(val value: T) : Read<T>

        class Err(val error: Throwable) : Read<Nothing>
    }

    /** A read: the helper handles the session; null when the screen's action was dropped. */
    private suspend fun <T> read(body: suspend (HubApi) -> T): Read<T>? = try {
        Read.Ok(hub.call(body = body))
    } catch (_: ActionDroppedException) {
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Read.Err(e)
    }

    // Families

    /** The name of a write's target in the language's own quotes, for the step-up's words. */
    private fun quoted(name: String): String = quoted(name, hub.locale)

    /** A2: a new family and its owner's invite. Step-up. */
    suspend fun createFamily(name: String, owner: String): AdminAccountCreated {
        val created = hub.call(stepUp = hub.text(R.string.stepup_action_family_create)) { it.createAdminAccount(name, owner) }
        refreshAccounts()
        return created
    }

    /** A3: deletes a family; [typed] must be its name. Step-up. */
    suspend fun deleteFamily(account: AdminAccount, typed: String) {
        hub.call(stepUp = hub.text(R.string.stepup_action_family_delete, quoted(account.name))) {
            it.deleteAdminAccount(account.id, typed)
        }
        accounts = accounts?.filterNot { it.id == account.id }
        keep()
        refreshModules()
    }

    /** Withdraws an owner's live recovery link; one that is gone already (`not_found`) counts as done. */
    suspend fun withdrawRecovery(owner: AdminOwner) {
        try {
            try {
                hub.call { it.deleteOwnerRecovery(owner.id) }
            } catch (e: HubError) {
                if (e.code != HubErrorCode.NotFound) throw e
            }
        } finally {
            refreshAccounts()
        }
    }

    // Modules

    /** A4: erases the kept data of a module that is not installed; a job, or null when nothing was left. Step-up. */
    suspend fun wipeKept(id: String, typed: String): DeployerJob? =
        hub.call(stepUp = hub.text(R.string.stepup_action_wipe, quoted(id))) { it.removeModule(id, ModuleDataChoice.Wipe, typed) }

    enum class Action { Start, Stop, Rollback }

    /** A6: start, stop or roll back; a job. Step-up. */
    suspend fun run(action: Action, module: AdminModule): DeployerJob {
        val name = quoted(module.displayName(hub.language()))
        return when (action) {
            Action.Start -> hub.call(stepUp = hub.text(R.string.stepup_action_start, name)) { it.start(module.id) }
            Action.Stop -> hub.call(stepUp = hub.text(R.string.stepup_action_stop, name)) { it.stop(module.id) }
            Action.Rollback -> hub.call(stepUp = hub.text(R.string.stepup_action_rollback, name)) { it.rollback(module.id) }
        }
    }

    /** A9: removes a module, keeping or erasing its data; a job, or null when nothing was left to do. Step-up. */
    suspend fun remove(module: AdminModule, wipe: Boolean): DeployerJob? =
        hub.call(stepUp = hub.text(R.string.stepup_action_remove, quoted(module.displayName(hub.language())))) {
            it.removeModule(module.id, if (wipe) ModuleDataChoice.Wipe else ModuleDataChoice.Keep, null)
        }

    /** A7: who may use a module. Step-up. */
    suspend fun setVisibility(module: AdminModule, visibility: ModuleVisibility) {
        val updated = hub.call(stepUp = hub.text(R.string.stepup_action_visibility, quoted(module.displayName(hub.language())))) {
            it.setVisibility(module.id, visibility)
        }
        modules = modules?.map { if (it.id == module.id) updated else it }
        keep()
    }

    /** A8: sets or replaces secrets (only the filled ones are sent). Step-up. */
    suspend fun saveSecrets(module: AdminModule, values: Map<String, String>) {
        hub.call(stepUp = hub.text(R.string.stepup_action_secrets, quoted(module.displayName(hub.language())))) { it.setSecrets(module.id, values) }
    }

    /** After a job ended: what it changed is read again, and the tab's badge with it. */
    suspend fun jobEnded() {
        // A release check says which version is installed: after a job it may name the old one.
        releaseChecks.clear()
        refreshModules()
        refreshKept()
        refreshAlerts()
        hub.refreshBadges()
    }

    // Alerts

    /** A11: the chat id and, when typed, the bot token. Step-up. */
    suspend fun saveTelegram(chatId: String, token: String) {
        val update = TelegramUpdate(chatId = chatId, token = token.ifEmpty { null })
        telegram = hub.call(stepUp = hub.text(R.string.stepup_action_telegram)) { it.updateTelegramSettings(update) }
    }

    /**
     * A11: watches or stops watching a module. Optimistic: the switch moves at once, and goes back on an error or a
     * cancelled step-up (which is rethrown, so the caller knows to stay quiet). Step-up.
     */
    suspend fun setWatched(id: String, on: Boolean) {
        val before = telegram ?: throw ActionDroppedException()
        val next = before.watched.filter { it != id }.let { if (on) it + id else it }
        telegram = before.copy(watched = next.sorted())
        val name = quoted(name(id))
        val words = hub.text(if (on) R.string.stepup_action_watch else R.string.stepup_action_unwatch, name)
        try {
            telegram = hub.call(stepUp = words) { it.updateTelegramSettings(TelegramUpdate(watched = next)) }
        } catch (e: Throwable) {
            telegram = before
            throw e
        }
    }

    suspend fun sendTelegramTest() {
        hub.call { it.testTelegram() }
    }

    companion object {
        /** How often the modules and the alerts are read while the tab is up (IA §1.3). */
        val POLL_INTERVAL: Duration = 60.seconds
    }
}
