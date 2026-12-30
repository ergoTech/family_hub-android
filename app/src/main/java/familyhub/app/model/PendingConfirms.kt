package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.hubkit.confirm.ConfirmCheckException
import familyhub.hubkit.confirm.ConfirmDocument
import familyhub.hubkit.confirm.ConfirmRequest
import familyhub.hubkit.confirm.PendingConfirm
import familyhub.hubkit.push.PushConfirmRef
import kotlinx.coroutines.CancellationException
import java.time.Duration
import java.time.Instant

/**
 * The active hub's open confirmations for the signed-in person, newest first: what the banner over the tabs shows, and
 * the sheet of the one being decided
 * (`fh:ios/FamilyHub/Confirm/ConfirmCenter.swift`, family-hub v1.23.0; `fh:docs/PUSH.md`, "Session routes"). One per [ActiveHub], so a list always belongs to the hub that read it. Read and changed on the main
 * thread; Compose observes [items].
 *
 * [AppModel.shellStarted] reads it every [AppModel.CONFIRMS_INTERVAL_MS] while the shell is in front, and again when the
 * hub answers after a problem.
 */
@Stable
class PendingConfirms internal constructor(private val hub: ActiveHub, private val now: () -> Instant) {
    /** The open ones, newest first; empty until read, and on a hub without confirmations. */
    var items: List<PendingConfirm> by mutableStateOf(emptyList())
        private set

    /** The confirmation on screen, over the tabs; null when none is. Kept here, it outlives a rotation. */
    var sheet: ConfirmSheetModel? by mutableStateOf(null)
        private set

    /**
     * How many sheets were closed, decided or not: the module screens read their documents again when it grows, as the
     * module may have learned the decision by then (`ConfirmCenter.closedCount`).
     */
    var closedCount: Int by mutableIntStateOf(0)
        private set

    /** The ones that ended here: a read that left before the answer may still list them. */
    private val settled = HashSet<String>()

    /** A read is on its way: another trigger meanwhile has nothing to add, so it does not start a second one. */
    private var reading = false

    /**
     * Reads the list. A hub that does not send confirmations (its discovery does not say `confirm`) has none; a hub
     * from before them answers `404`, which [familyhub.hubkit.client.HubApi.pendingConfirms] reads as none. Any other
     * failure keeps what is shown and says nothing: the connection banner already tells a hub that does not answer, and
     * the next read tries again. A confirmation past its `expires_at` is dropped at once; the hub drops it a little
     * later.
     */
    suspend fun refresh() {
        if (hub.document?.confirm != true || hub.state != HubState.Ready) {
            if (items.isNotEmpty()) items = emptyList()
            return
        }
        if (reading) return
        reading = true
        try {
            val list = hub.call { it.pendingConfirms() }
            val at = now()
            val open = list.filter { it.expires?.isAfter(at) != false && it.id !in settled }
            if (open != items) items = open
        } catch (_: ActionDroppedException) {
            // The session or the hub is gone, or the person cancelled a prompt: nothing to show, and the next read decides.
        } catch (e: CancellationException) {
            // The shell left the front.
            throw e
        } catch (_: Exception) {
        } finally {
            reading = false
        }
    }

    private val phone: PhoneDevice? get() = hub.model.env.phone

    /**
     * Opens [request]'s sheet (a tap on the banner). One at a time: it takes the place of one that is loading or decided,
     * never of one the person is deciding.
     */
    fun open(request: PendingConfirm) = open(request.id) { sheetOf(request, null) }

    private fun open(id: String, make: () -> ConfirmSheetModel) {
        val before = sheet
        if (before != null && (before.id == id || before.isDeciding)) return
        closeSheet()
        val model = make()
        sheet = model
        hub.launch { model.load() }
    }

    private fun sheetOf(listed: PendingConfirm?, ref: PushConfirmRef?, read: ConfirmDocument? = null) =
        ConfirmSheetModel(listed, hub, now, phone, ref, read) { id ->
            settled += id
            items = items.filter { it.id != id }
        }

    /**
     * The sheet of a tapped notification's confirmation. With the keys of the device it was sent to, the push itself says
     * how to read it; otherwise the person's list does, when it still has it open; it is read now, as the one kept may be
     * from before the push. Keys that work no more leave a request the session may approve to the session. Throws as
     * [ActiveHub.call] does.
     */
    suspend fun openNotified(ref: PushConfirmRef) {
        if (hub.document?.confirm != true || ref.id in settled) return
        val keys = phone?.confirmKeys(ref.device) != null
        if (keys && !keysLost()) return open(ref.id) { sheetOf(null, ref) }
        val list = hub.call { it.pendingConfirms() }
        val at = now()
        val listed = list.firstOrNull { it.id == ref.id && it.id !in settled && it.expires?.isAfter(at) != false }
        if (keys && listed?.approvable != true) return open(ref.id) { sheetOf(null, ref) }
        listed?.let(::open)
    }

    /** This phone's keys for the person work no more. */
    private suspend fun keysLost(): Boolean {
        val origin = hub.origin ?: return false
        val person = hub.me?.person?.id ?: return false
        return phone?.keys(origin, person) == PhoneDevice.Keys.Lost
    }

    /** Closes the sheet. A request nobody decided stays open, and the banner keeps it. */
    fun closeSheet() {
        val closed = sheet ?: return
        closed.leaveFront()
        sheet = null
        closedCount += 1
    }

    // Opened by an answer (`TabActionResult.confirm`)

    /**
     * What there was before the person sent an action or a form of [module]: its open confirmations as last read, and when
     * (`fh:docs/CONTRACT.md`, "A confirmation in place", R4).
     */
    class AnswerContext internal constructor(val module: String, internal val prior: Set<String>, internal val at: Instant)

    /** The context of a tap or a submit now. */
    fun answerContext(module: String) =
        AnswerContext(module, items.filter { it.module == module }.map { it.id }.toSet() + settled, now())

    /**
     * An action or a form answered with the confirmation [id] it just asked for: its sheet opens over the tab at once (R7),
     * never while another is being decided. False when it does not pass R1–R4 or cannot be read: the toast and the banner say
     * it instead, as with keys that work no more. Never throws but a cancellation.
     */
    suspend fun openAnswered(id: String, context: AnswerContext): Boolean {
        if (hub.document?.confirm != true || sheet?.isDeciding == true) return false
        val origin = hub.origin ?: return false
        val me = hub.me ?: return false
        val device = phone?.confirmKeys(origin, me.person.id)?.deviceId ?: return false
        if (keysLost()) return false
        val document = try {
            hub.call { it.confirmDocument(id, device) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
        if (!passesAnswerRules(document, id, context, me.account.id, me.person.id)) return false
        val ref = PushConfirmRef(origin, id, device, document.cap.orEmpty(), context.module)
        try {
            ConfirmRequest.make(document, ref)
        } catch (_: ConfirmCheckException) {
            return false
        }
        if (sheet?.isDeciding == true) return false
        // The document that passed the rules is the one the person decides: another read could answer another one.
        open(id) { sheetOf(null, ref, document) }
        return true
    }

    /** A form was taken with a receiver's code in it: the code is kept for the module, and its pairing may wait already. */
    suspend fun keepReceiverCode(value: String, module: String) {
        val origin = hub.origin ?: return
        val phone = phone ?: return
        phone.onWork { phone.codes.keep(value, origin, module, now()) }
        refresh()
    }

    /**
     * A module's form was read with these `pins: receiver` [fields]: false when it had another before, so it must not be
     * drawn. Throws when this phone cannot tell.
     */
    suspend fun checkPins(fields: Set<String>, module: String, form: String): Boolean {
        val origin = hub.origin ?: return true
        val phone = phone ?: return true
        return phone.onWork { phone.formPins.check(fields, origin, module, form) }
    }

    /** The labels of a module's form just read, for a confirmation that names its fields. */
    suspend fun keepLabels(labels: Map<String, String>, module: String, form: String) {
        val origin = hub.origin ?: return
        val phone = phone ?: return
        phone.onWork { phone.labels.keep(labels, origin, module, form) }
    }

    companion object {
        /** How far before the tap a named confirmation may have been written (`contract.ConfirmClockSkew`). */
        private val ANSWER_SKEW: Duration = Duration.ofSeconds(60)

        /**
         * R1–R4 on the document of a confirmation an answer named: the module that answered (R1), this account and person
         * (R2), open and with this device's capability (R3), and fresh: not open before the tap, and written at most a minute
         * before it (R4).
         */
        fun passesAnswerRules(
            document: ConfirmDocument,
            id: String,
            context: AnswerContext,
            account: String,
            person: String,
        ): Boolean {
            val item = document.item ?: return false
            val created = item.created ?: return false
            return document.isOpen && !document.cap.isNullOrEmpty() && document.id == id &&
                document.module == context.module && item.account == account && item.person == person &&
                id !in context.prior && created >= context.at - ANSWER_SKEW
        }
    }
}
