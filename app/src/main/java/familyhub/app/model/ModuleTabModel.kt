package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.links.LinkHost
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionResult
import familyhub.hubkit.tabs.TabDocument
import familyhub.hubkit.tabs.TabLinks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * One module tab's data: the document the module wrote for this person, its reads and its actions, with the rules of the
 * web (`fh:docs/CONTRACT.md`, "Tabs"): read on open, on pull, when the app returns and every `refresh_after` seconds
 * while visible; an action asks its `confirm` first, then the module answers with the document as it is now and perhaps
 * a toast, or refuses it with a sentence the person reads. An action with a form opens that form ([ModuleFormModel]);
 * the document's own actions are the header's buttons, sent with no section and no row
 * (`fh:ios/FamilyHub/UI/ModuleTabs/ModuleTabModel.swift`, family-hub v1.22.0). Read and changed on the main thread;
 * Compose observes its fields.
 *
 * The iOS model starts from the hub's snapshot; this app's snapshot keeps no tab documents yet, so a tab starts empty
 * and reads.
 *
 * @param label the tab's label, the title until a document brings its own; the shell updates it.
 * @param now the clock behind the ten seconds a read stays fresh (IA §1.3), in milliseconds.
 */
@Stable
class ModuleTabModel(
    val moduleId: String,
    label: String,
    val hub: ActiveHub,
    val language: String = hub.language(),
    private val now: () -> Long = System::currentTimeMillis,
    private val afterConfirmation: List<Long> = AFTER_CONFIRMATION_MS,
) : AutoCloseable {
    var label: String by mutableStateOf(label)

    /** The last document the module wrote; null before the first answer, and after the hub's error state. */
    var document: TabDocument? by mutableStateOf(null)
        private set

    /** The first read failed, or the hub says the module cannot show its tab now (`502 upstream`, …). */
    var loadError: Throwable? by mutableStateOf(null)
        private set

    /** An action's error, for the screen's alert; a module's refusal is its own sentence ([HubError.refusal]). */
    var error: Throwable? by mutableStateOf(null)

    /** A row's action waiting for the person's yes. */
    var confirming: PendingAction? by mutableStateOf(null)

    /** A document action waiting for the person's yes. */
    var confirmingDocument: TabScreen.Action? by mutableStateOf(null)

    /** A link of the tab waiting for the person's yes: its host is shown first. */
    var linking: PendingLink? by mutableStateOf(null)

    /** What the screen does for an action that needs the system (the clipboard, a browser); [consumeHandover] takes it. */
    var handover: Handover? by mutableStateOf(null)
        private set

    /** The form an action opened, shown over the tab. */
    var openForm: ModuleFormModel? by mutableStateOf(null)
        private set

    /** Moves each time a form closes, sent or not. */
    var closedForms: Int by mutableIntStateOf(0)
        private set

    /** [closedForms] as this tab last read for it. */
    private var readForForms = 0

    /** What the last action's answer said (a toast of the module's own words); [consumeFlash] takes it. */
    var flash: String? by mutableStateOf(null)
        private set

    private var loadedAt: Long? = null
    private var loading = false

    /** A read was asked for while another ran: it goes out when that one ends. */
    private var readAgain = false

    /** Moves each time an action's answer (or a refusal) changes what is shown: a read that began before it is stale. */
    private var version = 0
    private var acting = false

    /** [PendingConfirms.closedCount] as this tab last read for it. */
    private var readForClosed = hub.confirms.closedCount

    /** [AppModel.closedLives] as this tab last read for it. */
    private var readForLives = hub.model.closedLives

    /** An action that has a `confirm` question. */
    data class PendingAction(val row: TabScreen.Row, val action: TabScreen.Action)

    /** A link of the tab: a row's or an action's. */
    data class PendingLink(val host: String, val url: String)

    /** What a tap hands over to the system. */
    sealed interface Handover {
        data class Copy(val text: String) : Handover

        data class Open(val url: String) : Handover
    }

    /** What the screen draws; null while there is no document. */
    val screen: TabScreen? get() = document?.let { TabScreen.of(it, label, pages = hub.document?.tabPages == true) }

    /** Seconds until the next read while the tab is on screen; 0: none. */
    val refreshAfter: Int get() = document?.refreshAfter ?: 0

    // Reading

    /**
     * Reads the document, unless the last read is under 10 s old (the app's rule, IA §1.3) and [force] is off.
     * While the hub is known to be unreachable only a read [byHand] goes out: the retry schedule asks the hub, and the
     * hub's epoch reads the tab again when it answers.
     */
    suspend fun load(force: Boolean = false, byHand: Boolean = false) {
        if (!byHand && hub.connection.problem != null) return
        val at = loadedAt
        if (!force && document != null && at != null && now() - at < FRESH_MS) return
        if (loading) {
            if (force) readAgain = true
            return
        }
        loading = true
        val started = version
        try {
            val fresh = hub.call { it.tab(moduleId, language) }
            // An action answered while this read was out: its document is the newer one.
            if (version == started) {
                keep(fresh)
                loadError = null
                loadedAt = now()
            }
        } catch (_: ActionDroppedException) {
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubError) {
            when {
                // The connection banner says it; what is on screen stays.
                e.isConnectivity -> if (document == null) loadError = e
                // The module went away or was switched off: its document is forgotten, and the tab bar reads the account
                // again and drops the tab.
                e.code == HubErrorCode.ModuleOff || e.code == HubErrorCode.NotFound -> {
                    document = null
                    loadError = e
                    hub.refreshBadges()
                }
                // The hub's error state, never a half-drawn tab: the module may refuse this person now (only it knows), so
                // nothing of the document stays on screen.
                else -> {
                    document = null
                    loadError = e
                }
            }
        } finally {
            loading = false
        }
        if (readAgain) {
            readAgain = false
            load(force = true, byHand = byHand)
        }
    }

    /**
     * A confirmation's sheet closed since this tab last read for one: the module may have learned the decision, now or a
     * moment later, so the tab reads at once and twice more (`ModuleTabModel.readAfterEvent` on iOS, family-hub
     * v1.16.0). Runs while the tab is on screen; one that was not, or that a rotation cut short, reads when it is shown
     * next.
     */
    suspend fun readAfterConfirmation() {
        val closed = hub.confirms.closedCount
        if (closed == readForClosed) return
        readAfterEvent()
        readForClosed = closed
    }

    /**
     * A form closed, sent or not: the module may change the document a moment later, so the tab reads at once and twice
     * more, as after a confirmation (the form sheet's `onDismiss` of `ModuleTabView.swift`, family-hub v1.16.0).
     */
    suspend fun readAfterForm() {
        val closed = closedForms
        if (closed == readForForms) return
        readAfterEvent()
        readForForms = closed
    }

    /** A live screen closed: the assistant takes the page back, and the module's tab changes a moment later. */
    suspend fun readAfterLive() {
        val closed = hub.model.closedLives
        if (closed == readForLives) return
        readAfterEvent()
        readForLives = closed
    }

    private suspend fun readAfterEvent() {
        load(force = true)
        for (wait in afterConfirmation) {
            delay(wait)
            load(force = true)
        }
    }

    /** Shows a document the module wrote (only when it changed). */
    private fun keep(fresh: TabDocument) {
        if (fresh != document) document = fresh
    }

    // Actions

    /**
     * Runs [block] in the app's scope: an action whose answer is in flight is not dropped with the screen (a tab switch,
     * a pop) that asked for it.
     */
    fun launch(block: suspend () -> Unit) {
        hub.launch(block)
    }

    /**
     * The person chose an action of a row (a swipe or the menu): what the app does itself ([run]), else its form, else the
     * question first when it has one.
     */
    suspend fun choose(action: TabScreen.Action, row: TabScreen.Row) {
        val form = action.form
        when {
            action.kind != null -> run(action.kind)
            form != null -> open(form, action.title, TabActionRequest(row.section, row.id, action.id))
            action.confirm != null -> confirming = PendingAction(row, action)
            else -> perform(action, row)
        }
    }

    /**
     * The person chose one of the document's own actions (a header button, the attention card's): what the app does itself
     * ([run]), else its form, else the question first when it has one, else it is sent with no section and no row.
     */
    suspend fun chooseDocument(action: TabScreen.Action) {
        val form = action.form
        when {
            action.kind != null -> run(action.kind)
            form != null -> open(form, action.title, TabActionRequest.document(action.id))
            action.confirm != null -> confirmingDocument = action
            else -> perform(TabActionRequest.document(action.id))
        }
    }

    /** What the app does itself for an action: nothing of it reaches the module. */
    fun run(kind: TabAction.Kind) {
        when (kind) {
            is TabAction.Kind.Copy -> handover = Handover.Copy(kind.text)
            is TabAction.Kind.Link -> open(kind.url)
            is TabAction.Kind.Live -> openLive(kind.session)
        }
    }

    /** Opens the viewer of the live [session]; the module's tab stays where the hub has none. */
    private fun openLive(session: String) {
        launch { hub.model.openLive(moduleId, session, label) }
    }

    /** Takes the handover to carry it out: false when it was taken already (two screens are on during a transition). */
    fun consumeHandover(shown: Handover): Boolean {
        if (handover != shown) return false
        handover = null
        return true
    }

    /** «Yes» of a document action's question. */
    suspend fun confirmDocument(action: TabScreen.Action) {
        if (confirmingDocument?.id == action.id) confirmingDocument = null
        perform(TabActionRequest.document(action.id))
    }

    /**
     * «Yes» of the confirmation, with the action the dialog presented: the dialog closing may already have cleared
     * [confirming] before this runs.
     */
    suspend fun confirm(pending: PendingAction) {
        if (confirming == pending) confirming = null
        perform(pending.action, pending.row)
    }

    /**
     * Sends the action. The module's answer replaces the document (or the tab is read again when it sends none), and its
     * toast is shown. A refusal (422) shows the module's sentence; the tab is then read again as the row may be gone.
     */
    suspend fun perform(action: TabScreen.Action, row: TabScreen.Row) =
        perform(TabActionRequest(row.section, row.id, action.id))

    /** Sends an action of a row, or of the document (no section, no row). */
    suspend fun perform(request: TabActionRequest) {
        if (acting) return
        acting = true
        try {
            val context = hub.confirms.answerContext(moduleId)
            val result = hub.call { it.tabAction(moduleId, language, request) }
            apply(result, context)
        } catch (_: ActionDroppedException) {
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubError) {
            error = e
            // The row may be gone: the tab is read again.
            if (e.code == HubErrorCode.ActionRefused) {
                version++
                load(force = true)
            }
        } catch (e: Exception) {
            error = e
        } finally {
            acting = false
        }
    }

    /**
     * The module's answer to an action or a form: its document replaces the old one (without one, the tab is read
     * again), and what it says is shown, unless the row's page that asked says it itself ([announce] off).
     */
    internal suspend fun apply(result: TabActionResult, context: PendingConfirms.AnswerContext, announce: Boolean = true) {
        val fresh = result.document
        version++
        if (fresh != null) {
            keep(fresh)
            loadError = null
            loadedAt = now()
        } else {
            load(force = true)
        }
        if (announce) announce(result, context)
    }

    /**
     * Shows what [result] says on whichever screen of the tab is in front: the confirmation the module just asked for, when
     * it passes the phone's rules against the [context] of the tap, else the live screen the action just made, else the
     * toast, the module's own words (with either of the others they are for an app, or a hub, that knows none).
     */
    internal suspend fun announce(result: TabActionResult, context: PendingConfirms.AnswerContext) {
        val confirm = result.confirm
        if (confirm != null && hub.confirms.openAnswered(confirm, context)) return
        val live = result.live
        if (live != null && (hub.document?.live == true || result.toast == null)) {
            openLive(live)
        } else if (result.toast != null) {
            flash = result.toast
        }
    }

    /** Takes the flash to draw it: false when it was taken already (two screens are on during a transition). */
    fun consumeFlash(shown: String): Boolean {
        if (flash != shown) return false
        flash = null
        return true
    }

    // Forms

    private fun open(form: String, title: String, opener: TabActionRequest) {
        openForm = makeForm(form, title, opener)
    }

    /** A form of the module for the action that names it, not shown yet (a row's page shows its own). */
    internal fun makeForm(form: String, title: String, opener: TabActionRequest) =
        ModuleFormModel(moduleId, form, opener, title, hub, language)

    /** The tab is not coming back ([ActiveHub.forget]): a form left open keeps nothing. */
    override fun close() {
        openForm?.close()
    }

    /** The form closed without an answer. */
    fun closeForm() {
        val form = openForm ?: return
        form.close()
        openForm = null
        closedForms++
    }

    /**
     * A submit of [form] ended with [outcome]: the module's answer is shown as an action's; a module, tab or form gone
     * meanwhile shows the hub's words and reads the tab again.
     */
    suspend fun finish(form: ModuleFormModel, outcome: ModuleFormModel.Outcome) {
        when (outcome) {
            is ModuleFormModel.Outcome.Done -> {
                if (openForm === form) closeForm()
                apply(outcome.result, outcome.context)
            }
            is ModuleFormModel.Outcome.Gone -> {
                if (openForm === form) closeForm()
                error = outcome.error
                version++
                load(force = true)
            }
            ModuleFormModel.Outcome.Stays -> Unit
        }
    }

    // Links

    /** A row with a link was tapped. */
    fun tap(row: TabScreen.Row) {
        open(row.url ?: return)
    }

    /**
     * A link of the tab, a row's or an action's: one to the module's own public sub-path on this hub opens at once, any
     * other shows its host and the person decides ([TabLinks]).
     */
    private fun open(url: String) {
        val origin = HubOrigin.parse(hub.saved.origin)
        if (origin != null && TabLinks.opensAtOnce(url, origin, moduleId)) {
            handover = Handover.Open(url)
        } else {
            linking = PendingLink(LinkHost.ascii(url) ?: return, url)
        }
    }

    private companion object {
        /** A read this young is not repeated (IA §1.3). */
        const val FRESH_MS = 10_000L

        /** The waits before the reads that follow the first one after a confirmation: 1.5 s and 4 s after it. */
        val AFTER_CONFIRMATION_MS = listOf(1_500L, 2_500L)
    }
}
