package familyhub.hubkit.snapshot

import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryDocument
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.AdminAccount
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.Allowlist
import familyhub.hubkit.models.KeptModule
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.ModuleAlert
import java.time.Instant

/**
 * The last good answer of every read the app shows, for one hub (origin) and one person: what the screens draw at once
 * at launch, while they read the hub again quietly (stale-while-revalidate). Ported from
 * `fh:ios/HubKit/Sources/HubKit/Snapshot/HubSnapshot.swift` (family-hub v1.11.0).
 *
 * Nothing secret is ever part of it: no session, token, device secret, capability, recovery code or password, no setup
 * values and no sealed field. The answers it holds are the hub's own, which carry none of those (an invite row has no
 * link); `me` loses its one-time recovery notice.
 *
 * Only the reads the Android app makes so far are here: discovery, `GET /api/me` and `GET /api/account` (the module
 * tabs and the Services badge), and the superadmin's lists ([AdminSnapshot]). The iOS snapshot's other parts
 * (connections, tab documents, icons, passkeys, device links, sessions, notification settings) join with the screens
 * that read them.
 */
@ConsistentCopyVisibility
data class HubSnapshot private constructor(
    val origin: HubOrigin,
    val personId: String,
    /** The hub's discovery document. Security never trusts it: discovery is read again at every launch. */
    val document: DiscoveryDocument?,
    /** `GET /api/me`, without its one-time recovery notice. */
    val me: Me?,
    /** `GET /api/account`: the family, its people, invites and modules (the module tabs come from it). */
    val account: Account?,
    /** What the Admin tab lists (the superadmin only). */
    val admin: AdminSnapshot,
) {
    constructor(origin: HubOrigin, personId: String) :
        this(origin, personId, document = null, me = null, account = null, admin = AdminSnapshot())

    fun withDocument(document: DiscoveryDocument?): HubSnapshot = copy(document = document)

    /**
     * Keeps the person, without the recovery notice (shown once, from a fresh answer only). A person who is not (or no
     * longer) the hub's superadmin keeps no admin list.
     */
    fun withMe(me: Me?): HubSnapshot = copy(
        me = me?.copy(recoveryNotice = null),
        admin = if (me?.person?.superadmin == true) admin else AdminSnapshot(),
    )

    fun withAccount(account: Account?): HubSnapshot = copy(account = account)

    /** Keeps the superadmin's lists, whatever [change] does to them. */
    fun withAdmin(change: (AdminSnapshot) -> AdminSnapshot): HubSnapshot = copy(admin = change(admin))

    /**
     * The snapshot must not be shown at [now]: the person's access term (their own member row's `access_until`) or
     * [sessionEnd] (the end of this device's session there) has passed.
     */
    fun hasExpired(now: Instant, sessionEnd: Instant? = null): Boolean =
        listOf(account?.members?.firstOrNull { it.you }?.accessUntil, sessionEnd).any { it != null && !it.isAfter(now) }
}

/** The superadmin's lists, each null until read (`HubSnapshot.Admin`). */
data class AdminSnapshot(
    val modules: List<AdminModule>? = null,
    val kept: List<KeptModule>? = null,
    val alerts: List<ModuleAlert>? = null,
    val accounts: List<AdminAccount>? = null,
    val allowlist: Allowlist? = null,
)
