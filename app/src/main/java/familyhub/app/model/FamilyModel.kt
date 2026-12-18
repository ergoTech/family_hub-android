package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.InviteRow
import familyhub.hubkit.models.Member
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * What F1 shows and does: the family's people and invites, and the counts behind «Passkeys» and «Where you're signed in»
 * (`fh:ios/FamilyHub/UI/Family/FamilyModel.swift`, family-hub v1.11.0). Every read goes through the active hub's
 * [ActiveHub.call]. Read and changed on the main thread; Compose observes its fields.
 *
 * Starts from the hub's snapshot: the people, drawn at once and read again by [load]. The snapshot does not hold the
 * counts yet (they join it with their screens, T2.6 and T2.7), so they are empty until the first read.
 */
@Stable
class FamilyModel(private val hub: ActiveHub) {
    var account: Account? by mutableStateOf(hub.snapshot?.account)
        private set

    /** The people read failed and there is nothing to show yet. */
    var accountError: Throwable? by mutableStateOf(null)
        private set

    var passkeyCount: Int? by mutableStateOf(null)
        private set

    var sessionCount: Int? by mutableStateOf(null)
        private set

    /** What the last page said when it closed, for the root's snackbar; [consumeFlash] takes it. */
    var flash: Flash? by mutableStateOf(null)
        private set

    /** A short confirmation of F3 and F4, shown on the root once their pages are closed (`AppModel.showToast`). */
    sealed interface Flash {
        /** A recovery link was revoked. */
        data object RecoveryRevoked : Flash

        /** A person left the family. */
        data class MemberRemoved(val name: String) : Flash
    }

    /** The root showed [shown]: it is not shown again. */
    fun consumeFlash(shown: Flash) {
        if (flash == shown) flash = null
    }

    /** Says [message] on the root, whatever page it comes from. */
    fun say(message: Flash) {
        flash = message
    }

    /** Reads that run now: two overlapping loads (a pull and a return to the foreground) both count. */
    private var running by mutableIntStateOf(0)

    val isLoading: Boolean get() = running > 0

    /** The family's name: the account's, else the person's, else the saved hub's. */
    val title: String get() = account?.name ?: hub.me?.account?.name ?: hub.saved.name

    /** The hub's discovery says the hub restores access (IA §1.5). */
    val recoveryOn: Boolean get() = hub.document?.gatekeeper?.recovery ?: false

    /**
     * Reads everything F1 shows: the person (the pending-recovery banner), the people, the two counts. A failed counts
     * read leaves the old value; a failed people read shows its error only while there is nothing yet.
     */
    suspend fun load() {
        running++
        try {
            coroutineScope {
                listOf(
                    async { hub.refreshMe() },
                    async { loadAccount() },
                    async { loadCounts() },
                ).awaitAll()
            }
        } finally {
            running--
        }
    }

    /** The hub's refresh epoch [load] last finished for. */
    private var loadedEpoch = -1

    /** Grows when the people must be read again once the root is shown ([invalidate]): the root's read keys on it. */
    var staleness: Int by mutableIntStateOf(0)
        private set

    /** A page changed the people (an invite was made): the root reads them again when it is back. */
    fun invalidate() {
        loadedEpoch = -1
        staleness++
    }

    /**
     * [load] unless the screen already read for this [epoch] (`.task` once, then `onHubRefresh`): coming back to the
     * root from a page, or from another tab, does not read again.
     */
    suspend fun loadOnce(epoch: Int) {
        if (epoch == loadedEpoch) return
        load()
        loadedEpoch = epoch
    }

    private suspend fun loadAccount() {
        try {
            val fresh = hub.call { it.account() }
            if (fresh != account) account = fresh
            accountError = null
            hub.keep { it.withAccount(fresh) }
        } catch (_: ActionDroppedException) {
            // The answer is not for this session or hub any more: nothing to show or say.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (account == null) accountError = e
        }
    }

    private suspend fun loadCounts() {
        read { it.passkeys() }?.size?.let { if (it != passkeyCount) passkeyCount = it }
        read { it.sessions() }?.size?.let { if (it != sessionCount) sessionCount = it }
    }

    /** A read whose failure leaves what is shown (`try?`): null, also for an answer that is no longer wanted. */
    private suspend fun <T> read(body: suspend (HubApi) -> T): T? = try {
        hub.call(body = body)
    } catch (_: ActionDroppedException) {
        null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    // Who may be tapped

    /**
     * The owner may open another person's sheet; a member sees the list only. Another owner is for the superadmin alone
     * when the hub has co-owners; Family Hub has none, so every other person is open to an owner.
     */
    fun canManage(member: Member): Boolean = hub.isOwner && !member.you

    /**
     * «Restore access» is offered for this person: the hub restores access (discovery) and the row says the viewer may
     * recover them (the hub sends `recovery` only then; absent is "not allowed").
     */
    fun canRecover(member: Member): Boolean = recoveryOn && member.recovery.isAllowed

    // A person (F3)

    /**
     * F3's «Revoke» on a person's live recovery link; the link gone already counts as done. The people are read again
     * either way. The page says «Recovery link revoked» itself.
     *
     * @throws ActionDroppedException when the answer is no longer wanted: say nothing.
     */
    suspend fun revokeRecovery(member: Member) {
        try {
            try {
                hub.call { it.deleteMemberRecovery(member.id) }
            } catch (e: HubError) {
                if (e.code != HubErrorCode.NotFound) throw e
            }
        } finally {
            load()
        }
    }

    /**
     * F3's «Remove from family» (the owner's step-up first). A person gone already counts as done. The people are read
     * again after.
     *
     * @throws ActionDroppedException when the prompt was cancelled or the answer is no longer wanted: say nothing.
     */
    suspend fun remove(member: Member) {
        try {
            hub.call(stepUp = hub.text(R.string.stepup_action_remove_member, member.name)) { it.removeMember(member.id) }
            flash = Flash.MemberRemoved(member.name)
        } catch (e: HubError) {
            if (e.code != HubErrorCode.NotFound) throw e
        }
        load()
    }

    // Invites

    /**
     * Revokes an open invite (an owner's step-up if the hub asks), then reads the people again.
     *
     * @throws ActionDroppedException when the prompt was cancelled or the answer is no longer wanted: say nothing.
     */
    suspend fun revokeInvite(invite: InviteRow) {
        hub.call(stepUp = hub.text(R.string.stepup_action_invite_revoke)) { it.deleteInvite(invite.id) }
        account = account?.let { current -> current.copy(invites = current.invites.filterNot { it.id == invite.id }) }
        loadAccount()
    }
}
