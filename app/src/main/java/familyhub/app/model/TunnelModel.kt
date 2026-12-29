package familyhub.app.model

import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.TunnelLimits
import familyhub.hubkit.models.TunnelModule
import familyhub.hubkit.models.TunnelModuleUpdate
import familyhub.hubkit.models.TunnelPhase
import familyhub.hubkit.models.TunnelProblem
import familyhub.hubkit.models.TunnelScope
import familyhub.hubkit.models.TunnelState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * The tunnel card's state and writes for one scope: the family owner's «Family internet» or the superadmin's «Hub tunnel»
 * (`TunnelModel` of `fh:ios/FamilyHub/UI/Tunnel/TunnelModel.swift`, family-hub v1.23.0; `fh:docs/DESIGN.md` §8.12). Every
 * write answers the whole state, which replaces the view's. An upload, a removal, a broken family tunnel's removal and
 * opening a module's home network ask for the step-up ([ActiveHub.call] runs it when the hub answers `step_up_required`).
 *
 * Kept by the hub ([of]) and shared by the entry row and the pages, so an upload outlives a rotation: every write runs on
 * the hub's scope.
 *
 * A profile's text holds a private key. It lives only in the coroutine of [upload] or [uploadFile] until the hub answers:
 * never in a field here, in a screen's saved state, in the hub's snapshot (the tunnel's state is not kept there either) or
 * in a log.
 */
@Stable
class TunnelModel(val scope: TunnelScope, private val hub: ActiveHub) {
    /** What the hub last said; null before the first answer. */
    var state: TunnelState? by mutableStateOf(null)
        private set

    /** The hub has no tunnel routes (404): the entry row is not drawn. */
    var unsupported: Boolean by mutableStateOf(false)
        private set

    /** The first read failed: the page shows it in place. */
    var loadError: Throwable? by mutableStateOf(null)
        private set

    /** A write's failure: the page shows it once ([dismissError]). */
    var error: Throwable? by mutableStateOf(null)
        private set

    /** One of the card's own messages, for a dialog (no hub error behind it); [dismissNotice]. */
    @get:StringRes
    var notice: Int? by mutableStateOf(null)
        private set

    /** The words of the page's snackbar; [consumeFlash] takes them. */
    @get:StringRes
    var flash: Int? by mutableStateOf(null)
        private set

    /** The problems of the last refused upload; an accepted one, a removal and leaving the page clear them. */
    var problems: List<TunnelProblem>? by mutableStateOf(null)
        private set

    var uploading: Boolean by mutableStateOf(false)
        private set

    var checking: Boolean by mutableStateOf(false)
        private set

    var removing: Boolean by mutableStateOf(false)
        private set

    /** The modules whose write waits for the hub (and maybe the step-up). */
    var saving: Set<String> by mutableStateOf(emptySet())
        private set

    var savingKillSwitch: Boolean by mutableStateOf(false)
        private set

    /** The broken family tunnels whose removal waits. */
    var removingBroken: Set<String> by mutableStateOf(emptySet())
        private set

    // A read is taken only when no write began or ended while it ran ([writes] did not move): its answer may be older than
    // the write's. Two writes at once may answer in the other order than the hub took them, so the state is read again
    // after them ([overlapped]).
    private var writes = 0
    private var writing = 0
    private var overlapped = false

    // A read whose answer was not taken because of a write: the write's end reads again, for a refused or a cancelled one
    // brings no state itself.
    private var missed = false

    /** The deployer has not caught up yet: read again soon. */
    val needsQuickRead: Boolean get() = state?.let { !it.applied || it.phase == TunnelPhase.Applying } ?: false

    fun dismissError() {
        error = null
    }

    fun dismissNotice() {
        notice = null
    }

    fun consumeFlash() {
        flash = null
    }

    /** The person left the page: what it said of the last upload does not wait for the next visit. */
    fun left() {
        problems = null
        error = null
        notice = null
        flash = null
    }

    // Reads

    private var loadedEpoch = -1

    /** [load] unless this [epoch] was read already ([ActiveHub.refreshEpoch]): the entry row's read. */
    suspend fun loadOnce(epoch: Int) {
        if (epoch == loadedEpoch) return
        load()
        loadedEpoch = epoch
    }

    suspend fun load() {
        val before = writes
        try {
            val fresh = hub.call { it.tunnel(scope) }
            if (before != writes) {
                if (writing > 0) missed = true else load()
                return
            }
            unsupported = false
            loadError = null
            if (fresh != state) state = fresh
        } catch (_: ActionDroppedException) {
            // The answer is not for this session or hub any more: nothing to show or say.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val code = (e as? HubError)?.code
            // No tunnels here, or not for this person any more: what was read goes.
            if (code == HubErrorCode.NotFound || code == HubErrorCode.Forbidden) state = null
            unsupported = code == HubErrorCode.NotFound
            // The connection banner says a lost connection; what is on screen stays.
            if (state == null) loadError = e
        }
    }

    /** While the page is on the front: a read every few seconds while the deployer applies a change, a calm one else. */
    suspend fun poll() {
        var waited = 0L
        while (true) {
            delay(QUICK_MS)
            waited += QUICK_MS
            if (needsQuickRead || waited >= CALM_MS) {
                waited = 0
                load()
            }
        }
    }

    // Writes

    /** The text of a .conf, from a QR code. */
    fun upload(conf: String) = uploadFile { TunnelFile.Text(conf) }

    /** The profile [read] answers: the hub's step-up first, then its verdict. */
    fun uploadFile(read: suspend () -> TunnelFile) {
        if (uploading) return
        uploading = true
        hub.launch {
            try {
                when (val file = read()) {
                    is TunnelFile.Text -> send(file)
                    // As the hub says of one: it does not read it.
                    TunnelFile.TooLarge -> problems = listOf(TunnelProblem(TunnelProblem.PARSE))
                    TunnelFile.Unreadable -> notice = R.string.tunnel_file_unreadable
                }
            } finally {
                uploading = false
            }
        }
    }

    private suspend fun send(file: TunnelFile.Text) {
        if (file.conf.encodeToByteArray().size > TunnelLimits.MAX_PROFILE_BYTES) {
            problems = listOf(TunnelProblem(TunnelProblem.PARSE))
            return
        }
        write(
            stepUp = hub.text(R.string.tunnel_stepup_upload),
            refused = { e ->
                TunnelProblem.of(e)?.let { list ->
                    // Always a reason: warnings alone do not say why.
                    problems = if (list.any { !it.warning }) list else listOf(TunnelProblem(TunnelProblem.PARSE)) + list
                } != null
            },
            body = { it.uploadTunnelProfile(scope, file.conf) },
        ) {
            problems = null
            state = it
        }
    }

    fun remove() {
        if (removing) return
        removing = true
        hub.launch {
            try {
                write(stepUp = hub.text(R.string.tunnel_stepup_remove), body = { it.removeTunnel(scope) }, reads = true) {
                    problems = null
                    // What the hub keeps of a removed tunnel; the read that follows says the rest.
                    state = state?.let { TunnelState(scope, it.available, it.reason, broken = it.broken) }
                }
            } finally {
                removing = false
            }
        }
    }

    fun setKillSwitch(on: Boolean) {
        if (savingKillSwitch) return
        savingKillSwitch = true
        hub.launch {
            try {
                write(body = { it.setTunnelKillSwitch(scope, on) }) { state = it }
            } finally {
                savingKillSwitch = false
            }
        }
    }

    /** Sends a module's row whole. Opening its home network asks for the step-up, which names the module. */
    fun setModule(row: TunnelModule, update: TunnelModuleUpdate) {
        if (row.id in saving) return
        saving = saving + row.id
        hub.launch {
            try {
                val stepUp = if (scope == TunnelScope.Family) R.string.tunnel_stepup_lan_family else R.string.tunnel_stepup_lan_hub
                write(
                    stepUp = hub.text(stepUp, row.displayName(hub.language())),
                    refused = { e ->
                        (e.code == HubErrorCode.Other("too_many_routes")).also { if (it) notice = R.string.tunnel_too_many_routes }
                    },
                    body = { it.setTunnelModule(scope, row.id, update) },
                ) { state = it }
            } finally {
                saving = saving - row.id
            }
        }
    }

    /** «Check»: the exit check; its answer is kept as the state's `check`. */
    fun check() {
        if (checking) return
        checking = true
        hub.launch {
            try {
                write(
                    refused = { e ->
                        (e.code == HubErrorCode.RateLimited).also { if (it) flash = R.string.tunnel_check_too_often }
                    },
                    body = { it.checkTunnel(scope) },
                ) { result -> state = state?.copy(check = result) }
            } finally {
                checking = false
            }
        }
    }

    /** The superadmin removes a family's broken tunnel, unread (step-up). */
    fun removeBroken(account: String) {
        if (account in removingBroken) return
        removingBroken = removingBroken + account
        hub.launch {
            try {
                write(stepUp = hub.text(R.string.tunnel_stepup_broken), body = { it.removeBrokenTunnel(account) }, reads = true) {
                    state = state?.let { s -> s.copy(broken = s.broken.filter { it.account != account }) }
                }
            } finally {
                removingBroken = removingBroken - account
            }
        }
    }

    /**
     * A write: [body] asks the hub, [take] shows its answer. A failure is the page's to show ([error]), unless [refused]
     * takes it; one that was cancelled or is no longer wanted says nothing. The state is read again after a failure (the
     * hub's may not be the one on screen), after writes that overlapped, and after one whose answer has no state ([reads]).
     */
    private suspend fun <T> write(
        stepUp: String? = null,
        refused: (HubError) -> Boolean = { false },
        reads: Boolean = false,
        body: suspend (HubApi) -> T,
        take: (T) -> Unit,
    ) {
        writes++
        writing++
        if (writing > 1) overlapped = true
        var again = false
        try {
            take(hub.call(stepUp = stepUp, body = body))
            again = reads
        } catch (_: ActionDroppedException) {
            // Nothing to say.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e !is HubError || !refused(e)) {
                error = e
                again = true
            }
        } finally {
            writes++
            writing--
            if (writing == 0 && (overlapped || missed)) {
                overlapped = false
                missed = false
                again = true
            }
        }
        if (again) load()
    }

    companion object {
        private const val QUICK_MS = 3_000L
        private const val CALM_MS = 30_000L

        /** The model of [scope] on [hub], one for its entry row and its pages, across a rotation. */
        fun of(hub: ActiveHub, scope: TunnelScope): TunnelModel = hub.kept(key(scope)) { TunnelModel(scope, hub) }

        private fun key(scope: TunnelScope) = "tunnel:${scope.wire}"
    }
}
