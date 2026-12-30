package familyhub.app.ui.live

import android.annotation.SuppressLint
import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.Selection
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import familyhub.app.R
import familyhub.hubkit.live.LiveFieldKind
import familyhub.hubkit.live.LiveFocus
import familyhub.hubkit.live.LiveKey
import familyhub.hubkit.live.LiveRect
import kotlinx.coroutines.delay

// The phone's keyboard for the page's own fields. A small view of its own takes the keyboard with the traits of the field
// the module reports, and keeps nothing: each change the keyboard makes goes to the page at once. Android's keyboards
// compose words where iOS's commit letters, so what goes is the difference between what the view held before and after a
// change, as the hub's web viewer does it on Android (`fh:web/src/features/live/PhoneKeyboard.tsx`, `typedDiff`,
// family-hub v1.22.0): characters as `text`, deletions as Backspace, and Enter and Tab as `key`.

/** The keyboard for the page's field (`LiveKeyTraits` of `fh:ios/FamilyHub/UI/Live/LiveKeys.swift`). */
internal data class LiveKeyTraits(val inputType: Int, val action: Int) {
    companion object {
        private const val TEXT = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        private const val DECIMAL =
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED

        /**
         * The traits for the module's `focus`; null, for a keyboard raised by hand, is plain text. The field's
         * `inputmode` picks the keyboard before its kind does, as in a browser; a password is always hidden from the
         * keyboard's suggestions and its memory.
         */
        fun of(focus: LiveFocus?): LiveKeyTraits {
            if (focus == null || !focus.editable) return LiveKeyTraits(TEXT, EditorInfo.IME_ACTION_NONE)
            val byMode = when (focus.mode) {
                "numeric" -> InputType.TYPE_CLASS_NUMBER
                "decimal" -> DECIMAL
                "tel" -> InputType.TYPE_CLASS_PHONE
                "email" -> TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                "url" -> TEXT or InputType.TYPE_TEXT_VARIATION_URI
                "search", "text" -> TEXT
                else -> null
            }
            val byKind = when (focus.kind) {
                LiveFieldKind.Email -> TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                LiveFieldKind.Tel -> InputType.TYPE_CLASS_PHONE
                LiveFieldKind.Number -> DECIMAL
                LiveFieldKind.Url -> TEXT or InputType.TYPE_TEXT_VARIATION_URI
                LiveFieldKind.Textarea, LiveFieldKind.Other -> TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                LiveFieldKind.Text, LiveFieldKind.Password, LiveFieldKind.Search -> TEXT
            }
            val type = when {
                focus.kind != LiveFieldKind.Password -> byMode ?: byKind
                byMode == InputType.TYPE_CLASS_NUMBER -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                else -> TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            val action = when (focus.enter) {
                "done" -> EditorInfo.IME_ACTION_DONE
                "go" -> EditorInfo.IME_ACTION_GO
                "next" -> EditorInfo.IME_ACTION_NEXT
                "previous" -> EditorInfo.IME_ACTION_PREVIOUS
                "search" -> EditorInfo.IME_ACTION_SEARCH
                "send" -> EditorInfo.IME_ACTION_SEND
                else -> if (focus.kind == LiveFieldKind.Search) EditorInfo.IME_ACTION_SEARCH else EditorInfo.IME_ACTION_NONE
            }
            return LiveKeyTraits(type, action)
        }
    }
}

/** What the person did between two of the field's texts, for the page: [back] Backspaces, then [text] typed. */
internal data class LiveTyped(val back: Int, val text: String) {
    override fun toString() = "LiveTyped($back, redacted)"

    companion object {
        /** By whole characters (code points), so an emoji is one. */
        fun between(before: String, after: String): LiveTyped {
            val a = before.codePoints().toArray()
            val b = after.codePoints().toArray()
            var same = 0
            while (same < a.size && same < b.size && a[same] == b[same]) same++
            return LiveTyped(a.size - same, String(b, same, b.size - same))
        }
    }
}

/** The view that holds the keyboard. It draws nothing. */
@SuppressLint("ViewConstructor")
internal class LiveKeyView(context: Context) : View(context) {
    var onText: (String) -> Unit = {}
    var onKey: (LiveKey) -> Unit = {}

    /** The keyboard's own «Paste». */
    var onPaste: () -> Unit = {}

    private var place: LiveRect? = null
    private var traits = LiveKeyTraits.of(null)
    private var shown = false
    private var connection: Connection? = null

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        // Neither the autofill service nor the system's content capture gets to see what is typed.
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        importantForContentCapture = IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        defaultFocusHighlightEnabled = false
    }

    private val inputMethods: InputMethodManager? get() = context.getSystemService(InputMethodManager::class.java)

    /** The keyboard with the page's field in [focus], or none. */
    fun show(up: Boolean, focus: LiveFocus?) {
        val next = LiveKeyTraits.of(focus)
        // Another place may be another field of the same kind, whose first letters must not go on with the former one's word.
        // It may as well be the same field that moved (the page scrolled, a textarea grew), so with no word under way the
        // keyboard is left alone.
        val leavesAWord = focus?.rect != place && connection?.isComposing == true
        val asks = up && (next != traits || !shown || leavesAWord)
        place = focus?.rect
        val hides = shown && !up
        traits = next
        shown = up
        if (asks) {
            raise()
            inputMethods?.restartInput(this)
        } else if (hides) {
            inputMethods?.hideSoftInputFromWindow(windowToken, 0)
            clearFocus()
        }
        // A screen reader meets the field only while it holds the keyboard.
        importantForAccessibility = if (up) IMPORTANT_FOR_ACCESSIBILITY_YES else IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /**
     * Asks for the keyboard. The system gives it only to a focused view of a window in front, so a view made again after a
     * rotation asks once more when it gets there.
     */
    fun raise() {
        if (!shown || !isAttachedToWindow || !hasWindowFocus()) return
        requestFocus()
        // After the focus reached the input method.
        post { if (shown) inputMethods?.showSoftInput(this, 0) }
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        raise()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        raise()
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(info: EditorInfo): InputConnection {
        info.inputType = traits.inputType
        info.imeOptions = traits.action or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_FULLSCREEN
        info.initialSelStart = SENTINEL.length
        info.initialSelEnd = SENTINEL.length
        return Connection().also { connection = it }
    }

    /** A hardware keyboard, and the keys some keyboards send as such. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = pressed(event) || super.onKeyDown(keyCode, event)

    private fun pressed(event: KeyEvent): Boolean {
        val key = when (event.keyCode) {
            KeyEvent.KEYCODE_DEL -> LiveKey.Backspace
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> LiveKey.Enter
            KeyEvent.KEYCODE_TAB -> LiveKey.Tab
            else -> null
        }
        if (key != null) {
            onKey(key)
            return true
        }
        // Shortcuts are not typing.
        if (event.isCtrlPressed || event.isMetaPressed) return false
        val typed = event.unicodeChar
        if (typed == 0 || typed and KeyCharacterMap.COMBINING_ACCENT != 0) return false
        onText(String(Character.toChars(typed)))
        return true
    }

    /**
     * The field as the keyboard sees it: always one space with the caret after it, so that a Backspace on an "empty" field
     * is still a deletion; a word being composed stays until the keyboard commits it.
     */
    private inner class Connection : BaseInputConnection(this@LiveKeyView, true) {
        private val text: Editable = Editable.Factory.getInstance().newEditable(SENTINEL).also { Selection.setSelection(it, it.length) }
        private var before = SENTINEL
        private var batch = 0

        val isComposing: Boolean get() = getComposingSpanStart(text).let { it >= 0 && it != getComposingSpanEnd(text) }

        override fun getEditable(): Editable = text

        override fun beginBatchEdit(): Boolean {
            batch++
            return true
        }

        override fun endBatchEdit(): Boolean {
            if (batch > 0) batch--
            sync()
            return batch > 0
        }

        private fun changed(done: Boolean): Boolean = done.also { sync() }

        override fun commitText(text: CharSequence, newCursorPosition: Int) = changed(super.commitText(text, newCursorPosition))

        override fun setComposingText(text: CharSequence, newCursorPosition: Int) = changed(super.setComposingText(text, newCursorPosition))

        override fun setComposingRegion(start: Int, end: Int) = changed(super.setComposingRegion(start, end))

        override fun finishComposingText() = changed(super.finishComposingText())

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) = changed(super.deleteSurroundingText(beforeLength, afterLength))

        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int) =
            changed(super.deleteSurroundingTextInCodePoints(beforeLength, afterLength))

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action == KeyEvent.ACTION_DOWN) pressed(event)
            return true
        }

        override fun performEditorAction(actionCode: Int): Boolean {
            onKey(LiveKey.Enter)
            return true
        }

        override fun performContextMenuAction(id: Int): Boolean {
            if (id != android.R.id.paste && id != android.R.id.pasteAsPlainText) return false
            onPaste()
            return true
        }

        /** Sends what changed; then, unless a word is being composed, the field is empty again. */
        private fun sync() {
            // A connection the keyboard was moved off (another field, the keyboard gone) says nothing more.
            if (batch > 0 || connection !== this) return
            val now = text.toString()
            val typed = LiveTyped.between(before, now)
            before = now
            repeat(typed.back) { onKey(LiveKey.Backspace) }
            if (typed.text == "\n") onKey(LiveKey.Enter) else if (typed.text.isNotEmpty()) onText(typed.text)
            val composing = isComposing
            if (!composing && now != SENTINEL) {
                text.replace(0, text.length, SENTINEL)
                before = SENTINEL
            }
            if (!composing) Selection.setSelection(text, text.length)
            inputMethods?.updateSelection(
                this@LiveKeyView, Selection.getSelectionStart(text), Selection.getSelectionEnd(text),
                getComposingSpanStart(text), getComposingSpanEnd(text),
            )
        }
    }

    private companion object {
        const val SENTINEL = " "
    }
}

/** The keyboard is there once it stayed so long: a rotation leaves the old one for a moment, then takes it away. */
private const val SETTLED_AFTER_MS = 500L

/** Longer than the way from the keyboard going to the activity being made again; short enough for a swipe. */
private const val HIDDEN_AFTER_MS = 300L

/** The keyboard in the viewer: it is up while [up], for the page's field in [focus]. [onHide]: it went by itself. */
@Composable
internal fun LiveKeyField(
    up: Boolean,
    focus: LiveFocus?,
    onText: (String) -> Unit,
    onKey: (LiveKey) -> Unit,
    onPaste: () -> Unit,
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.ios_live_field)
    val activity = LocalActivity.current
    var view by remember { mutableStateOf<LiveKeyView?>(null) }
    AndroidView(
        factory = { context -> LiveKeyView(context).also { view = it } },
        modifier = modifier,
        // Nothing is said to the input method when a rotation makes the activity again: the system carries the keyboard over
        // to the new window. Off its window by now, the view is refused a hide, but any such call also tells the keyboard
        // that the old window has no field, and a keyboard on its side goes away at that.
        onRelease = { if (activity?.isChangingConfigurations != true) it.show(up = false, focus = null) },
        update = {
            it.onText = onText
            it.onKey = onKey
            it.onPaste = onPaste
            it.contentDescription = label
            it.show(up, focus)
        },
    )
    // A swipe or the back button takes the keyboard away without asking the app. It counts once it was up: with a
    // hardware keyboard there may be none on screen at all. A rotation takes it too, and may drop what the new view asked.
    val visible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var was by remember { mutableStateOf(false) }
    val hidden by rememberUpdatedState(onHide)
    LaunchedEffect(up, visible) {
        when {
            !up -> was = false
            visible -> {
                delay(SETTLED_AFTER_MS)
                was = true
            }
            was -> {
                delay(HIDDEN_AFTER_MS)
                was = false
                hidden()
            }
            else -> {
                delay(SETTLED_AFTER_MS)
                view?.raise()
            }
        }
    }
}
