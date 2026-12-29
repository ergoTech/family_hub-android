package familyhub.app.model

import androidx.annotation.StringRes
import familyhub.app.R
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.AccountConnection
import familyhub.hubkit.models.AccountModule
import familyhub.hubkit.models.BundleCard
import familyhub.hubkit.models.LeavingModule
import familyhub.hubkit.models.Member
import familyhub.hubkit.models.ModuleAccess
import java.text.Collator
import java.util.Locale

/*
 * The rules of the Services tab (C1, C2) that need no hub: how a service looks, which cards the viewer sees, what an
 * empty list says, whom a connection belongs to (`ServicesModel.swift` and `AccessSheet.swift` of
 * `fh:ios/FamilyHub/UI/Services/`, family-hub v1.11.0). They are the web's (`web/src/lib/setup.ts`, `lib/status.ts`,
 * `features/connect/slots.tsx`, and the gatekeeper UI's `ConnectPage.tsx`).
 */

/** How the viewer sees one of the family's services (the web's `serviceLook`). */
enum class ServiceLook(@StringRes val words: Int) {
    Off(R.string.service_off),
    Setup(R.string.service_setup),
    Down(R.string.service_down),
    Ok(R.string.service_ok),
    ;

    companion object {
        fun of(enabled: Boolean, configured: Boolean, healthy: Boolean): ServiceLook = when {
            !enabled -> Off
            !configured -> Setup
            !healthy -> Down
            else -> Ok
        }
    }
}

/**
 * A service of C1 and C2: one of the family's modules (with [leaving] while the viewer is still signed in to its
 * switched-off personal setup), or a bare card: a personal service the account no longer lists that the viewer is still
 * signed in to, which only offers «Sign out» (the web's `serviceCards`).
 */
data class ServiceCard(
    /** The family's module; null for a bare card. */
    val module: AccountModule?,
    val leaving: LeavingModule? = null,
) {
    val id: String get() = module?.id ?: leaving?.id.orEmpty()
    /** The name shown: a module's as its tab shows it, in [language] (the app's). */
    fun name(language: String): String = module?.displayName(language) ?: leaving?.name.orEmpty()

    /** The manifest's name: what a connector is called in an assistant, which warns about a name that is not ASCII. */
    val connectorName: String get() = module?.name ?: leaving?.name.orEmpty()
    val description: String get() = module?.description.orEmpty()
    val isBare: Boolean get() = module == null

    /** The "all in one" connector's card, not a service's. */
    val isBundle: Boolean get() = id == BundleCard.RESOURCE_ID
    val enabled: Boolean get() = module?.enabled ?: false

    /** Every person has their own setup of it (a bare card is always a personal service). */
    val isPersonal: Boolean get() = module?.isPersonal ?: true
    val mcpUrl: String get() = module?.mcpUrl.orEmpty()

    /** The viewer can only sign out of it: a personal service switched off or hidden that they are still signed in to. */
    val canOnlyLeave: Boolean get() = leaving != null && !enabled

    companion object {
        /** The cards of an account: its modules, then the bare cards of what it no longer lists. */
        fun cards(account: Account): List<ServiceCard> {
            val listed = account.modules.map { m -> ServiceCard(m, account.leaving.firstOrNull { it.id == m.id }) }
            val bare = account.leaving.filter { l -> account.modules.none { it.id == l.id } }.map { ServiceCard(null, it) }
            return listed + bare
        }

        /**
         * What C1 lists: a member sees what the owner switched on and the bare cards, the owner everything the hub offers
         * the family; the enabled ones first, then by name in [locale]'s order (as the web sorts them).
         */
        fun shown(cards: List<ServiceCard>, owner: Boolean, locale: Locale = Locale.getDefault()): List<ServiceCard> {
            val collator = Collator.getInstance(locale)
            return cards.filter { owner || it.enabled || it.isBare }
                .sortedWith { a, b -> if (a.enabled != b.enabled) (if (a.enabled) -1 else 1) else collator.compare(a.name(locale.toLanguageTag()), b.name(locale.toLanguageTag())) }
        }
    }
}

/** The words of an empty C1 (the gatekeeper's `ConnectPage` with the hub's `connect.empty`). */
enum class ServicesEmpty(@StringRes val text: Int) {
    /** The superadmin: install the first module. */
    Admin(R.string.connect_empty_admin),

    /** The owner, or a family the hub offers nothing. */
    NothingOffered(R.string.connect_empty_text),

    /** A member whose owner switched nothing on. */
    Member(R.string.connect_empty_member),
    ;

    companion object {
        fun of(superadmin: Boolean, owner: Boolean, offered: Int): ServicesEmpty = when {
            superadmin -> Admin
            owner || offered == 0 -> NothingOffered
            else -> Member
        }
    }
}

/** A ChatGPT Site's standing key, listed among the connections and revoked by the owner only. */
val AccountConnection.isSite: Boolean get() = assistant == "site"

/**
 * The name shown: the assistant's ("ChatGPT", "Claude"), a Site key's label. [siteFallback] is the words of a Site key that
 * has neither a label nor a client name.
 */
fun AccountConnection.displayName(siteFallback: String): String {
    if (isSite) {
        label?.takeIf { it.isNotEmpty() }?.let { return it }
        return clientName.ifEmpty { siteFallback }
    }
    return Assistant.name(assistant, fallback = clientName)
}

/** The viewer may revoke it: their own grant, or any as the owner; a Site's key, the owner only. */
fun AccountConnection.canRevoke(viewer: String, owner: Boolean): Boolean =
    if (isSite) owner else person.id == viewer || owner

/** The assistants a connection can be. */
object Assistant {
    fun name(assistant: String, fallback: String = ""): String = when (assistant) {
        "chatgpt" -> "ChatGPT"
        "claude" -> "Claude"
        else -> fallback.ifEmpty { assistant }
    }
}

/** What the collapsed connect section of a service's page says: which assistants the viewer connected it to. */
sealed interface ConnectSummary {
    /** The connections are not read yet (or could not be). */
    data object Unknown : ConnectSummary

    data object None : ConnectSummary

    /** The assistants' names: ChatGPT, then Claude, then any other by name. */
    data class Some(val names: List<String>) : ConnectSummary

    companion object {
        /**
         * @param connections the service's connections the viewer sees; null while unknown.
         * @param viewer the viewer's person id: only their own connections count (the owner sees everyone's).
         */
        fun of(connections: List<AccountConnection>?, viewer: String): ConnectSummary {
            if (connections == null) return Unknown
            val names = connections.filter { !it.isSite && it.person.id == viewer }.map { Assistant.name(it.assistant, it.clientName) }.toSet()
            val order = listOf("ChatGPT", "Claude")
            val sorted = order.filter { it in names } + (names - order.toSet()).sorted()
            return if (sorted.isEmpty()) None else Some(sorted)
        }
    }
}

/** What the "Who can use it" row says (the web's wording): everyone, only the owner, the owner and named people. */
object AccessSummary {
    /** The people a `selected` access names, in the order the hub sent them, unknown ids skipped. */
    fun names(access: ModuleAccess, members: List<Member>): List<String> =
        access.people.mapNotNull { id -> members.firstOrNull { it.id == id }?.name }

    /** How the row reads: [All], [OnlyYou], [YouAnd] with up to two names, or [YouAndMore] with a count. */
    sealed interface Words {
        data object All : Words

        data object OnlyYou : Words

        data class YouAnd(val names: List<String>) : Words

        data class YouAndMore(val count: Int) : Words
    }

    fun words(access: ModuleAccess, members: List<Member>): Words {
        if (access.mode != ModuleAccess.Mode.Selected) return Words.All
        val names = names(access, members)
        return when {
            names.isEmpty() -> Words.OnlyYou
            names.size <= 2 -> Words.YouAnd(names)
            else -> Words.YouAndMore(names.size)
        }
    }
}
