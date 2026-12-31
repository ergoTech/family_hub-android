package familyhub.app.model

import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.app.ui.services.ServicesFormat
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.discovery.DiscoveryDocument
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.AccountConnection
import familyhub.hubkit.models.AccountModule
import familyhub.hubkit.models.BundleCard
import familyhub.hubkit.models.BundleModule
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.SetupState
import familyhub.hubkit.models.isBundle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The data of the Services tab (C1, C2), read through [ActiveHub.call]: the family's services and the ones the person can
 * only leave, the person's connections, their own setup of each personal service and why a service is unwell
 * (`fh:ios/FamilyHub/UI/Services/ServicesModel.swift`, family-hub v1.11.0), and the "all in one" connector (v1.17.1).
 * Read and changed on the main thread; Compose observes its fields.
 *
 * Starts from the hub's snapshot: the last account, drawn at once and read again by [load]. The snapshot does not hold
 * the connections, the personal setups or the reasons yet, so they are empty until the first read.
 *
 * @param now the clock behind the ten seconds a read stays fresh (`IA §1.3`), in milliseconds.
 * @param quoting puts a name in its language's quotation marks (ICU on a device, a plain pair in a JVM test).
 */
@Stable
class ServicesModel(
    val hub: ActiveHub,
    private val now: () -> Long = System::currentTimeMillis,
    private val quoting: (text: String, language: String) -> String = ServicesFormat::quote,
) {
    /** `GET /api/account`; null before the first answer. */
    var account: Account? by mutableStateOf(hub.snapshot?.account)
        private set

    /** The first read failed (shown in place of the list while there is no account). */
    var loadError: Throwable? by mutableStateOf(null)
        private set

    /** `GET /api/account/connections`; null while it loads. */
    var connections: List<AccountConnection>? by mutableStateOf(null)
        private set

    var connectionsError: Throwable? by mutableStateOf(null)
        private set

    /** The viewer's own setup of each switched-on personal service; a failed read makes the service "down". */
    private val ownSetup = mutableStateMapOf<String, OwnSetup>()

    /** Why a service is unwell (`GET …/status` `detail`), for the services that are not `ok`. */
    private val details = mutableStateMapOf<String, String>()

    /** The services whose switch is being written. */
    val switching: List<String> get() = switchingIds

    /** The services whose tab-bar pin is being written. */
    val pinning: List<String> get() = pinningIds

    private val switchingIds = mutableStateListOf<String>()
    private val pinningIds = mutableStateListOf<String>()

    /** `GET /api/account/bundle`: the person's "all in one" card; null while it loads, and for a hub that has none. */
    var bundle: BundleCard? by mutableStateOf(null)
        private set

    /** The first read of [bundle] failed (shown on its page in place of the card; the list shows no row). */
    var bundleError: Throwable? by mutableStateOf(null)
        private set

    /** The hub, as its discovery describes it, that answered `404`: it has no bundle. */
    private var withoutBundle: DiscoveryDocument? by mutableStateOf(null)

    /** The hub has no bundle. It is asked again only once its discovery says something new: it was updated. */
    val hasNoBundle: Boolean get() = withoutBundle != null && withoutBundle == hub.document

    /** The bundle's services whose switch waits for the hub: the row shows the old value until it answers. */
    val bundlePending: List<String> get() = bundlePendingIds

    private val bundlePendingIds = mutableStateListOf<String>()

    /** The bundle's writes run one after the other: each sends the complete list on top of the one before. */
    private val bundleWrites = Mutex()

    /** Grows with every write of the bundle, so a read that was on its way meanwhile is not drawn over it. */
    private var bundleVersion = 0

    /** An action's error, for the screen's alert. */
    var error: Throwable? by mutableStateOf(null)

    /** What the last action said, for the screen's snackbar; [consumeFlash] takes it. */
    var flash: Flash? by mutableStateOf(null)
        private set

    /** A short confirmation of an action (`AppModel.showToast` on iOS). */
    sealed interface Flash {
        /** A connection was revoked: the assistant's name. */
        data class Revoked(val name: String) : Flash

        /** A Site's key was revoked: its name. */
        data class SiteRevoked(val name: String) : Flash

        /** The person signed out of a service: its name. */
        data class SignedOut(val name: String) : Flash

        /** A service's setup was saved and the service accepted it. */
        data object SetupSaved : Flash

        /** The owner reset the family's setup of a service: its name, in quotes. */
        data class SetupReset(val name: String) : Flash
    }

    /** Says [what] on the page the setup page returns to (`AppModel.showToast` on iOS). */
    fun announce(what: Flash) {
        flash = what
    }

    /** The screen showed [shown]: it is not shown again. */
    fun consumeFlash(shown: Flash) {
        if (flash == shown) flash = null
    }

    private var loadedAt: Long? = null

    /** A read again failed while the screen showed what it had: said once, until a read succeeds. */
    private var toldRevalidation = false

    /** The viewer's own setup of a personal service. */
    sealed interface OwnSetup {
        data class Known(val state: SetupState) : OwnSetup

        data object Failed : OwnSetup

        /** The service's setup is signed in, or not: what a snapshot would keep of it, never its fields. */
        val configured: Boolean? get() = (this as? Known)?.state?.configured
    }

    private val owner: Boolean get() = hub.isOwner
    private val viewerId: String get() = hub.me?.person?.id.orEmpty()

    // What the screens show

    /** Every card of the account, in the account's order. */
    val allCards: List<ServiceCard> get() = account?.let(ServiceCard::cards).orEmpty()

    /** C1's rows. */
    val cards: List<ServiceCard> get() = ServiceCard.shown(allCards, owner, hub.locale)

    /** The card of a service, null when the account no longer has it. */
    fun card(id: String): ServiceCard? = allCards.firstOrNull { it.id == id }

    /** What an empty C1 says. */
    val empty: ServicesEmpty get() = ServicesEmpty.of(hub.isSuperadmin, owner, allCards.size)

    /** The family's members, for the access row and sheet. */
    val members get() = account?.members.orEmpty()

    /**
     * How the viewer sees a service; null for a bare card, and while the viewer's own setup of a personal service loads.
     */
    fun look(card: ServiceCard): ServiceLook? {
        val m = card.module ?: return null
        // Nothing to set up (`has_setup: false`): never "Needs setup", and no own setup to wait for.
        if (!m.showsSetup) return ServiceLook.of(m.enabled, configured = true, healthy = m.healthy)
        if (!m.isPersonal || !m.enabled) return ServiceLook.of(m.enabled, m.configured, m.healthy)
        return when (val own = ownSetup[m.id]) {
            OwnSetup.Failed -> ServiceLook.Down
            is OwnSetup.Known -> ServiceLook.of(enabled = true, configured = own.state.configured, healthy = m.healthy)
            null -> null
        }
    }

    /** Why a service is unwell, while it is enabled and not `ok`. */
    fun detail(card: ServiceCard): String? {
        val look = look(card) ?: return null
        if (look == ServiceLook.Ok || look == ServiceLook.Off) return null
        return details[card.id]
    }

    /** The Setup row's state: whether it is set up (null while unknown), and whether that wants attention. */
    data class SetupRow(val configured: Boolean?, val warns: Boolean)

    fun setupState(card: ServiceCard): SetupRow {
        val m = card.module ?: return SetupRow(null, false)
        if (m.isPersonal) {
            val configured = ownSetup[m.id]?.configured
            return if (configured != null) SetupRow(configured, warns = !configured) else SetupRow(null, false)
        }
        return SetupRow(m.configured, warns = look(card) == ServiceLook.Setup)
    }

    /** The service has a screen of its own (a tab in its manifest): «Open», and a pin when the hub keeps them. */
    fun hasScreen(card: ServiceCard): Boolean = card.enabled && card.module?.tab != null

    /** The person's pin of the service's tab: in their tab bar. */
    fun isPinned(card: ServiceCard): Boolean = card.module?.tab?.pinned == true

    /** The service's connections the viewer sees. */
    fun connections(of: ServiceCard): List<AccountConnection>? = connections?.filter { it.resource.id == of.id }

    /** What the connect section's header says: who the viewer connected this service to. */
    fun connectSummary(card: ServiceCard): ConnectSummary = ConnectSummary.of(connections(card), viewerId)

    /** The footnote under the Connect buttons: a member whose family's service is not set up hears so. */
    @StringRes
    fun hint(card: ServiceCard): Int = hint(card.isPersonal, look(card), owner)

    /** Whether the viewer may revoke a connection. */
    fun canRevoke(c: AccountConnection): Boolean = c.canRevoke(viewerId, owner)

    /** The connection is someone else's (the owner sees everyone's). */
    fun isOthers(c: AccountConnection): Boolean = c.person.id != viewerId

    /** The words of a connection: the assistant's, or a Site key's label. */
    fun nameOf(c: AccountConnection): String = c.displayName(hub.text(R.string.connect_site_fallback))

    // The bundle («All in one»)

    /** The Services list has the bundle's row: only for a person with at least two services to put in it. */
    val showsBundle: Boolean get() = (bundle?.modules?.size ?: 0) >= 2

    /** The bundle's services in the order of the Services list (one that list does not have comes last). */
    val bundleModules: List<BundleModule>
        get() {
            val order = cards.withIndex().associate { (i, card) -> card.id to i }
            return bundle?.modules.orEmpty().sortedWith(compareBy({ order[it.id] ?: Int.MAX_VALUE }, { it.name }))
        }

    /** A service of the bundle named as its card is (by its tab), else by the name the bundle sent. */
    fun bundleName(module: BundleModule): String =
        cards.firstOrNull { it.id == module.id && !it.isBare }?.name(hub.language()) ?: module.name

    /** The bundle as the card its connect section draws: its address, and the name it has in the assistants. */
    val bundleServiceCard: ServiceCard?
        get() = bundle?.let {
            ServiceCard(
                AccountModule(
                    BundleCard.RESOURCE_ID, it.name, description = "", enabled = true, configured = true, healthy = true, mcpUrl = it.mcpUrl,
                ),
            )
        }

    /**
     * The services that are in the bundle and that the viewer also connected on their own: in one chat both would bring
     * the same tools. Named in the order of the list.
     */
    val bundleDuplicates: List<String>
        get() {
            val ticked = bundle?.selectedIds.orEmpty().toSet()
            val separate = connections.orEmpty()
                .filter { !it.isSite && !isOthers(it) && !it.resource.isBundle }
                .map { it.resource.id }
                .toSet()
            return cards.filter { it.id in ticked && it.id in separate }.map { it.name(hub.language()) }
        }

    // Reading

    /** Reads everything again, unless the last read is under 10 s old (IA §1.3) and [force] is off. */
    suspend fun load(force: Boolean = false) {
        val at = loadedAt
        if (!force && at != null && now() - at < FRESH_MS && account != null) {
            // Leaving the screen ended its reads: those it cut short are made now. The bundle is the slow one, since the hub
            // asks every service about it. A read that failed is not repeated here, or an answer that never comes would be
            // asked for each time the connection recovers.
            coroutineScope {
                if (connections == null && connectionsError == null) launch { loadConnections() }
                if (bundle == null && bundleError == null) launch { loadBundle() }
                if (ownServices.any { it !in ownSetup }) {
                    launch {
                        loadOwnSetups()
                        loadDetails()
                    }
                }
            }
            return
        }
        coroutineScope {
            listOf(async { loadAccount() }, async { loadConnections() }, async { loadBundle() }).awaitAll()
        }
    }

    private suspend fun loadAccount() {
        try {
            val fresh = hub.call { it.account() }
            if (fresh != account) account = fresh
            hub.accountRead(fresh)
            loadError = null
            loadedAt = now()
            toldRevalidation = false
            hub.keep { it.withAccount(fresh) }
        } catch (_: ActionDroppedException) {
            return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (account == null) loadError = e else tell(e)
            return
        }
        loadOwnSetups()
        loadDetails()
    }

    private suspend fun loadConnections() {
        try {
            val fresh = hub.call { it.connections() }
            if (fresh != connections) connections = fresh
            connectionsError = null
        } catch (_: ActionDroppedException) {
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (connections == null) connectionsError = e else tell(e)
        }
    }

    /**
     * The bundle's card. It is an extra: a hub without it (`404`) shows none, and any other failure leaves what is drawn,
     * without an alert.
     */
    private suspend fun loadBundle() {
        if (hasNoBundle) return
        val version = bundleVersion
        try {
            val fresh = hub.call { it.bundle() }
            if (bundlePendingIds.isNotEmpty() || version != bundleVersion) return
            if (fresh != bundle) bundle = fresh
            bundleError = null
        } catch (_: ActionDroppedException) {
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if ((e as? HubError)?.code == HubErrorCode.NotFound) {
                withoutBundle = hub.document
                bundle = null
            } else if (bundle == null) {
                bundleError = e
            }
        }
    }

    /**
     * A read again failed while the list shows: the banner says a connectivity problem; another error is said once with
     * the actions' alert, and the list stays.
     */
    private fun tell(e: Exception) {
        if ((e as? HubError)?.isConnectivity == true || toldRevalidation) return
        toldRevalidation = true
        error = e
    }

    /** The switched-on personal services with a setup: whether each is set up is the viewer's own state. */
    private val ownServices: List<String>
        get() = account?.modules.orEmpty().filter { it.isPersonal && it.enabled && it.showsSetup }.map { it.id }

    /** The viewer's own setup of every switched-on personal service (the web's `useOwnSetup`), read side by side. */
    private suspend fun loadOwnSetups() {
        val reads = coroutineScope {
            ownServices.map { id ->
                async {
                    id to try {
                        Result.success(hub.call { it.setup(id) })
                    } catch (e: CancellationException) {
                        if (e is ActionDroppedException) Result.failure(e) else throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
            }.awaitAll()
        }
        for ((id, read) in reads) {
            val e = read.exceptionOrNull()
            when {
                e == null -> {
                    val fresh = OwnSetup.Known(read.getOrThrow())
                    if (ownSetup[id] != fresh) ownSetup[id] = fresh
                }
                e is ActionDroppedException -> Unit
                // The banner says it; the last known state stays. So it does after too many reads (a setup page that
                // waits for a code reads its setup every few seconds, from the same budget).
                ((e as? HubError)?.isConnectivity == true || (e as? HubError)?.code == HubErrorCode.RateLimited) &&
                    ownSetup[id] != null -> Unit
                else -> ownSetup[id] = OwnSetup.Failed
            }
        }
    }

    /** Why each unwell service is unwell (the web's `Detail`: only an enabled service that is not `ok`). */
    private suspend fun loadDetails() {
        val unwell = cards.filter { card -> card.enabled && look(card).let { it != null && it != ServiceLook.Ok } }.map { it.id }
        val reads = coroutineScope {
            unwell.map { id ->
                async {
                    id to try {
                        Result.success(hub.call { it.moduleStatus(id) })
                    } catch (e: CancellationException) {
                        if (e is ActionDroppedException) Result.failure(e) else throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
            }.awaitAll()
        }
        for ((id, read) in reads) {
            val e = read.exceptionOrNull()
            // A dropped answer, or the banner's: the words stay.
            if (e is ActionDroppedException || (e as? HubError)?.isConnectivity == true) continue
            val detail = read.getOrNull()?.detail?.takeIf { it.isNotEmpty() }
            if (detail == null) details.remove(id) else if (details[id] != detail) details[id] = detail
        }
    }

    // Writing

    /**
     * The owner's switch (optimistic, as the web's): flips at once, rolls back on an error or a cancelled step-up.
     */
    suspend fun setEnabled(card: ServiceCard, on: Boolean) {
        val index = account?.modules?.indexOfFirst { it.id == card.id } ?: return
        if (index < 0) return
        val before = account!!.modules[index].enabled
        replace(card.id) { it.copy(enabled = on) }
        switchingIds += card.id
        val name = quote(card.name(hub.language()))
        try {
            hub.call(stepUp = hub.text(if (on) R.string.stepup_action_enable else R.string.stepup_action_disable, name)) {
                it.setModuleEnabled(card.id, on)
            }
        } catch (e: ActionDroppedException) {
            replace(card.id) { it.copy(enabled = before) }
        } catch (e: CancellationException) {
            replace(card.id) { it.copy(enabled = before) }
            switchingIds -= card.id
            throw e
        } catch (e: Exception) {
            replace(card.id) { it.copy(enabled = before) }
            error = e
        }
        switchingIds -= card.id
        load(force = true)
        hub.refreshBadges()
    }

    /**
     * The owner's «Who can use it»: the hub's answer is kept at once and the account read again. True when the hub stored
     * it; a cancelled step-up changes nothing and says nothing, an error goes to [error].
     */
    suspend fun setAccess(card: ServiceCard, access: ModuleAccess): Boolean {
        val stored = try {
            hub.call(stepUp = hub.text(R.string.stepup_action_access, quote(card.name(hub.language())))) { it.setModuleAccess(card.id, access) }
        } catch (_: ActionDroppedException) {
            return false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e
            return false
        }
        replace(card.id) { it.copy(access = stored) }
        load(force = true)
        return true
    }

    /**
     * The person's pin of a service's tab (optimistic, as the owner's switch): the switch and the tab bar flip at once,
     * and roll back with the hub's words on an error.
     */
    suspend fun setPinned(card: ServiceCard, on: Boolean) {
        if (card.id in pinningIds || account?.modules?.firstOrNull { it.id == card.id }?.tab == null) return
        val before = isPinned(card)
        pinningIds += card.id
        apply(pin = on, to = card.id)
        try {
            hub.call { it.setTabPin(card.id, on) }
        } catch (e: ActionDroppedException) {
            apply(pin = before, to = card.id)
            pinningIds -= card.id
            return
        } catch (e: CancellationException) {
            apply(pin = before, to = card.id)
            pinningIds -= card.id
            throw e
        } catch (e: Exception) {
            apply(pin = before, to = card.id)
            pinningIds -= card.id
            error = e
            return
        }
        pinningIds -= card.id
        load(force = true)
    }

    /** The pin in the account the screens draw, in the tab bar and in the snapshot. */
    private fun apply(pin: Boolean, to: String) {
        replace(to) { m -> m.copy(tab = m.tab?.copy(pinned = pin)) }
        hub.setLocalPin(to, pin)
        account?.let { fresh -> hub.keep { it.withAccount(fresh) } }
    }

    private fun replace(id: String, change: (AccountModule) -> AccountModule) {
        val current = account ?: return
        if (current.modules.none { it.id == id }) return
        account = current.copy(modules = current.modules.map { if (it.id == id) change(it) else it })
    }

    /**
     * The bundle's switch of a service. It changes only when the hub has answered: adding a service asks for the step-up
     * first, taking one out asks nothing. A cancelled step-up changes nothing and says nothing.
     */
    suspend fun setBundle(id: String, on: Boolean) {
        if (id in bundlePendingIds) return
        bundlePendingIds += id
        try {
            bundleWrites.withLock { writeBundle(id, on) }
        } finally {
            bundlePendingIds -= id
        }
    }

    private suspend fun writeBundle(id: String, on: Boolean) {
        val name = bundle?.modules?.firstOrNull { it.id == id }?.let(::bundleName) ?: return
        val action = if (on) hub.text(R.string.stepup_action_bundle_add, quote(name)) else null
        try {
            // The complete list is sent, so it is made from the card as the hub has it then, and once more after the
            // step-up: from an older one it would put back a service that another device took out meanwhile.
            bundle = hub.call(stepUp = action) { api ->
                val current = api.bundle()
                bundle = current
                if (current.modules.none { it.id == id && it.selected != on }) return@call current
                api.setBundle(current.modules.filter { if (it.id == id) on else it.selected }.map { it.id })
            }
        } catch (_: ActionDroppedException) {
            return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e
        } finally {
            bundleVersion++
        }
    }

    /** Revokes a connection: a grant at once; a Site's key with step-up when the hub asks. */
    suspend fun revoke(c: AccountConnection) {
        try {
            if (c.isSite) {
                hub.call(stepUp = hub.text(R.string.stepup_action_site_revoke)) { it.revokeConnection(c.id) }
            } else {
                hub.call { it.revokeConnection(c.id) }
            }
        } catch (_: ActionDroppedException) {
            return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e
            return
        }
        connections = connections?.filterNot { it.id == c.id }
        val name = nameOf(c)
        flash = if (c.isSite) Flash.SiteRevoked(quote(name)) else Flash.Revoked(name)
    }

    /**
     * «Sign out» of a service the viewer can only leave (the web's card `SignOutRow`): reads the setup's keys, then sends
     * every one of them "" with step-up, but a code's ([SetupModel.blankValues]). True when it went through.
     */
    suspend fun leave(card: ServiceCard): Boolean {
        val name = quote(card.name(hub.language()))
        try {
            val state = hub.call { it.setup(card.id) }
            val values = SetupModel.blankValues(state)
            val after = hub.call(stepUp = hub.text(R.string.stepup_action_signout, name)) { it.putSetup(card.id, values) }
            ownSetup[card.id] = OwnSetup.Known(after)
        } catch (_: ActionDroppedException) {
            return false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e
            return false
        }
        flash = Flash.SignedOut(name)
        load(force = true)
        hub.refreshBadges()
        return true
    }

    /**
     * A setup page's answer: the caches follow it (a personal setup is the viewer's own, not the family's), then the
     * account is read again.
     */
    suspend fun setupChanged(card: ServiceCard, state: SetupState) {
        if (card.isPersonal) {
            ownSetup[card.id] = OwnSetup.Known(state)
        } else {
            replace(card.id) { it.copy(configured = state.configured) }
        }
        load(force = true)
        hub.refreshBadges()
    }

    /** A name in the language's quotation marks (the web's `quote`). */
    private fun quote(text: String): String = quoting(text, hub.language())

    companion object {
        /** A read stays fresh for this long (`IA §1.3`). */
        const val FRESH_MS = 10_000L

        /** The footnote under the Connect buttons (`ServicesModel.hint`). */
        @StringRes
        fun hint(personal: Boolean, look: ServiceLook?, owner: Boolean): Int =
            if (!personal && look == ServiceLook.Setup && !owner) R.string.connect_not_configured_member else R.string.connect_hint
    }
}
