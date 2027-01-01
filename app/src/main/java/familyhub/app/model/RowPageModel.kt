package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabPage
import kotlinx.coroutines.CancellationException

/**
 * A row's own page (`fh:docs/CONTRACT.md`, "Row pages"): what the module says about the row, read when the page opens,
 * after each of its actions and when the hub answers again. An action or a form of the page goes to the hub with the
 * row's ids; its answer refreshes the [list] behind, then the page is read again. A row that is [gone] ends the page, and
 * the tab is read again (`RowPageModel` of `fh:ios/FamilyHub/UI/ModuleTabs/RowPageView.swift`, family-hub v1.22.0).
 * Read and changed on the main thread; Compose observes its fields.
 */
@Stable
class RowPageModel(val section: String, val row: String, val list: ModuleTabModel) : AutoCloseable {
    private val hub = list.hub

    /** The page as last read; null before the first answer. */
    var page: TabPage? by mutableStateOf(null)
        private set

    /** The first read failed. */
    var loadError: Throwable? by mutableStateOf(null)
        private set

    /** The row is gone for the person: the screen goes back. */
    var gone: Boolean by mutableStateOf(false)
        private set

    /** An action's error, or a later read's, for the screen's alert. */
    var error: Throwable? by mutableStateOf(null)

    /** An action waiting for the person's yes. */
    var confirming: TabScreen.Action? by mutableStateOf(null)

    /** The form "Edit" or an action opened, shown over the page. */
    var openForm: ModuleFormModel? by mutableStateOf(null)
        private set

    /** The id of the action being sent: its button shows it, and every button waits. */
    var running: String? by mutableStateOf(null)
        private set

    /** The person left the page ([ActiveHub.forget]): what an action still in flight brings is told on the [list]. */
    var left: Boolean by mutableStateOf(false)
        private set

    /** Counts the reads: only the answer of the last one that began is taken, an older one may predate an action. */
    private var reads = 0

    /**
     * Reads the page. While the hub is known to be unreachable only a read [byHand] goes out, as for the tab
     * ([ModuleTabModel.load]). A failed read keeps what is shown.
     */
    suspend fun load(byHand: Boolean = false) {
        if (gone || left || (!byHand && hub.connection.problem != null)) return
        val read = ++reads
        val answer = try {
            hub.call { it.tabPage(list.moduleId, list.language, section, row) }
        } catch (_: ActionDroppedException) {
            return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (read == reads) failed(e)
            return
        }
        if (read != reads) return
        if (answer != page) page = answer
        loadError = null
    }

    private fun failed(e: Exception) {
        when {
            // The connection banner says it; what is on screen stays.
            e is HubError && e.isConnectivity -> if (page == null) loadError = e
            e is HubError && e.isGone -> {
                gone = true
                // What the page was about to say is said by the screen under it.
                error?.let { list.error = it }
                error = null
                // Not in this coroutine: it may be the screen's, which leaves now and would take the read with it.
                list.launch { list.load(force = true) }
            }
            page == null -> loadError = e
            else -> error = e
        }
    }

    /** "Edit" at the top right: the page's `edit` form. */
    fun edit() {
        val edit = page?.edit ?: return
        open(edit.form ?: return, edit.title, edit.id)
    }

    /**
     * The person chose a button: what the app does itself (on the [list], which shows it), else its form, else the question
     * first when it has one, else it is sent.
     */
    suspend fun choose(action: TabScreen.Action) {
        val form = action.form
        when {
            running != null -> Unit
            action.kind != null -> list.run(action.kind)
            form != null -> open(form, action.title, action.id)
            action.confirm != null -> confirming = action
            else -> perform(action.id)
        }
    }

    /** «Yes» of the question; the dialog closing may already have cleared [confirming]. */
    suspend fun confirm(action: TabScreen.Action) {
        if (confirming?.id == action.id) confirming = null
        perform(action.id)
    }

    private fun opener(action: String) = TabActionRequest(section, row, action)

    private fun open(form: String, title: String, action: String) {
        openForm = list.makeForm(form, title, opener(action))
    }

    private suspend fun perform(action: String) {
        if (running != null) return
        running = action
        try {
            val context = hub.confirms.answerContext(list.moduleId)
            val result = hub.call { it.tabAction(list.moduleId, list.language, opener(action)) }
            list.apply(result, context, announce = false)
            load()
            // Said after the read: when the row is gone the page leaves, and the screen under it says it.
            list.announce(result, context)
        } catch (_: ActionDroppedException) {
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            tell(e)
            // The row may have changed or gone.
            if (e is HubError && e.code == HubErrorCode.ActionRefused) readAgain()
        } finally {
            running = null
        }
    }

    private fun tell(e: Throwable) {
        if (left) list.error = e else error = e
    }

    /** After a refusal: the page, which tells whether the row is gone; once the page was left, the tab itself. */
    private suspend fun readAgain() = if (left) list.load(force = true) else load()

    override fun close() {
        left = true
        closeForm()
    }

    /** The form closed without an answer. */
    fun closeForm() {
        openForm?.close()
        openForm = null
    }

    /**
     * A submit of [form] ended with [outcome]: the module's answer refreshes the list and the page; a form or a row gone
     * meanwhile shows the hub's words and reads the page again.
     */
    suspend fun finish(form: ModuleFormModel, outcome: ModuleFormModel.Outcome) {
        when (outcome) {
            is ModuleFormModel.Outcome.Done -> {
                if (openForm === form) closeForm()
                list.apply(outcome.result, outcome.context, announce = false)
                load()
                list.announce(outcome.result, outcome.context)
            }
            is ModuleFormModel.Outcome.Gone -> {
                if (openForm === form) closeForm()
                tell(outcome.error)
                readAgain()
            }
            ModuleFormModel.Outcome.Stays -> Unit
        }
    }
}
