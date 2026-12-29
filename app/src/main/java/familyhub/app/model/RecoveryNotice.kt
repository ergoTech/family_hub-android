package familyhub.app.model

import familyhub.app.R
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.AccountConnection
import familyhub.hubkit.models.AccountModule
import familyhub.hubkit.models.BundleCard
import familyhub.hubkit.models.isBundle
import kotlinx.coroutines.CancellationException
import java.time.Instant

/**
 * One of the person's own assistant connections, as the access-restored notice lists it (`NoticeConnection` of
 * `fh:ios/FamilyHub/UI/Family/RecoveryNoticeSheet.swift`, family-hub v1.11.0).
 */
data class NoticeConnection(
    /** What `DELETE /api/account/connections/{id}` takes. */
    val id: String,
    /** "chatgpt", "claude", … */
    val assistant: String,
    /** ChatGPT, Claude, or the client's own name. */
    val assistantName: String,
    /** The service it is connected to, by the connection's own word for it. */
    private val resourceName: String,
    val since: Instant?,
    /** The family's module behind [resourceName], when the connection is one module's. */
    private val module: AccountModule? = null,
) {
    /** The service it is connected to, in [language] (the app's). */
    fun service(language: String): String = module?.displayName(language) ?: resourceName

    companion object {
        /** From a connection of the account and the family's services (for the service's name). */
        fun of(connection: AccountConnection, modules: List<AccountModule>): NoticeConnection {
            val bundle = connection.resource.isBundle
            val service = if (bundle) BundleCard.FALLBACK_NAME else connection.resource.name.orEmpty()
            val module = if (bundle) null else modules.firstOrNull { it.id == connection.resource.id }
            val name = when (connection.assistant) {
                "chatgpt" -> "ChatGPT"
                "claude" -> "Claude"
                else -> connection.clientName
            }
            return NoticeConnection(connection.id, connection.assistant, name, service, connection.createdAt, module)
        }
    }
}

/**
 * The signed-in person's own assistant connections (an owner reads the family's, so these are filtered). A read that
 * fails leaves the list empty, as `try?` does.
 */
suspend fun ActiveHub.ownConnections(): List<NoticeConnection> {
    val id = me?.person?.id ?: return emptyList()
    val connections = quietly { call { it.connections() } } ?: return emptyList()
    val modules = quietly { call { it.account() } }?.modules.orEmpty()
    return connections.filter { it.person.id == id }.map { NoticeConnection.of(it, modules) }
}

/**
 * «Disconnect all»: every connection one by one, each tried even if another is refused; one step-up (asked by the
 * first) covers the rest. A connection that is gone already counts as done.
 */
suspend fun ActiveHub.disconnectAll(ids: List<String>) {
    call(stepUp = text(R.string.stepup_action_disconnect_all)) { api ->
        var failure: Exception? = null
        for (id in ids) {
            try {
                api.revokeConnection(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: HubError) {
                when (e.code) {
                    HubErrorCode.StepUpRequired -> throw e
                    HubErrorCode.NotFound -> Unit
                    else -> failure = failure ?: e
                }
            } catch (e: Exception) {
                failure = failure ?: e
            }
        }
        failure?.let { throw it }
    }
}

/** A read whose failure leaves what is shown (`try?`): null, also for an answer that is no longer wanted. */
private suspend fun <T> quietly(body: suspend () -> T): T? = try {
    body()
} catch (_: ActionDroppedException) {
    null
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}
