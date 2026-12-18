package familyhub.app.model

import androidx.annotation.StringRes
import kotlinx.coroutines.CompletableDeferred

/**
 * A dialog the model asks the screen to show over everything (`Presenter` of `fh:ios/FamilyHub/Model/Presenter.swift`):
 * the step-up's alerts and the account chooser. [AppModel.dialog] holds the one on screen; the root draws it.
 */
sealed interface AppDialog {
    /** An alert with one OK button: [title] over [message]. */
    data class Alert(@StringRes val title: Int, @StringRes val message: Int) : AppDialog

    /**
     * A choice among [options], with Cancel (an action sheet on iOS). The model waits for [choose]: the index of the
     * option, or null when cancelled.
     */
    class Choice internal constructor(
        @StringRes val title: Int,
        val options: List<String>,
        private val answer: CompletableDeferred<Int?>,
    ) : AppDialog {
        /** The person chose [index] of [options], or cancelled (null). Only the first answer counts. */
        fun choose(index: Int?) {
            answer.complete(index?.takeIf { it in options.indices })
        }
    }
}

/**
 * O10's notice over everything (`Presenter.recoveryNotice`): «Access restored», the person's own assistant connections
 * and «Disconnect all». [AppModel.notice] holds the one on screen; the model waits until the person closes it.
 */
class RecoveryNoticeDialog internal constructor(
    val title: String,
    val message: String,
    val button: String,
    val connections: List<NoticeConnection>,
    /** «Disconnect all»: ends every connection of [connections]; throws what the hub refused. */
    val disconnectAll: suspend () -> Unit,
    private val closed: CompletableDeferred<Unit>,
) {
    /** The button was pressed, or the notice was dismissed. */
    fun close() {
        closed.complete(Unit)
    }
}
