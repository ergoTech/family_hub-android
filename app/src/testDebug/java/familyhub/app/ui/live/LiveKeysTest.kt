package familyhub.app.ui.live

import android.app.Activity
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import familyhub.hubkit.live.LiveFieldKind
import familyhub.hubkit.live.LiveFocus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * The keyboard for the page's fields: the traits of each kind (`fh:ios/FamilyHubTests/Live/LiveStickAndKeysTests.swift`), and
 * what goes to the page of the changes Android's keyboards make (`typedDiff` of `fh:web/src/lib/live.test.ts`,
 * family-hub v1.22.0).
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(shadows = [RestartsShadow::class])
class LiveKeysTest {
    private val said = mutableListOf<String>()
    private val view = LiveKeyView(Robolectric.buildActivity(Activity::class.java).setup().get()).apply {
        onText = { said += it }
        onKey = { said += "<${it.wire}>" }
    }
    private val info = EditorInfo()

    private fun connect(focus: LiveFocus? = null): InputConnection {
        view.show(up = false, focus)
        return view.onCreateInputConnection(info)!!
    }

    private fun InputConnection.held() = getTextBeforeCursor(100, 0).toString() + getTextAfterCursor(100, 0)

    private fun field(kind: LiveFieldKind, mode: String = "", enter: String = "") = LiveFocus(true, kind, mode, enter)

    @Test
    fun committedLettersGoAtOnceAndNothingStays() {
        val c = connect()
        c.commitText("a", 1)
        c.commitText("4821 09", 1)
        c.commitText("😀", 1)
        assertEquals(listOf("a", "4821 09", "😀"), said)
        assertEquals("only the space that lets Backspace work", " ", c.held())
    }

    @Test
    fun aBackspaceReachesThePageThoughTheFieldIsEmpty() {
        val c = connect()
        c.deleteSurroundingText(1, 0)
        c.deleteSurroundingTextInCodePoints(1, 0)
        c.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
        c.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
        assertEquals(List(3) { "<Backspace>" }, said)
        assertEquals(" ", c.held())
    }

    /** A keyboard that composes words: each letter goes as it comes, and a correction as Backspaces and the new letters. */
    @Test
    fun aComposedWordGoesLetterByLetter() {
        val c = connect()
        c.setComposingText("h", 1)
        c.setComposingText("he", 1)
        c.setComposingText("hel", 1)
        assertEquals(listOf("h", "e", "l"), said)
        said.clear()
        c.setComposingText("he", 1)
        assertEquals(listOf("<Backspace>"), said)
        said.clear()
        c.commitText("hey ", 1)
        assertEquals(listOf("y "), said)
        assertEquals(" ", c.held())
        said.clear()
        // Pinyin: the letters give way to the word.
        c.setComposingText("ni", 1)
        c.commitText("你", 1)
        assertEquals(listOf("ni", "<Backspace>", "<Backspace>", "你"), said)
    }

    @Test
    fun aFinishedWordLeavesTheFieldEmpty() {
        val c = connect()
        c.setComposingText("ok", 1)
        c.finishComposingText()
        assertEquals(listOf("ok"), said)
        assertEquals(" ", c.held())
    }

    /** What the keyboard does in one batch is one change for the page. */
    @Test
    fun aBatchIsOneChange() {
        val c = connect()
        c.beginBatchEdit()
        c.setComposingText("teh", 1)
        c.commitText("the", 1)
        assertTrue(said.isEmpty())
        c.endBatchEdit()
        assertEquals(listOf("the"), said)
    }

    @Test
    fun enterAndTabAreKeysAndAHardwareKeyboardTypes() {
        val c = connect()
        c.performEditorAction(EditorInfo.IME_ACTION_GO)
        c.commitText("\n", 1)
        view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_TAB))
        view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A))
        view.dispatchKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_A, 0, KeyEvent.META_CTRL_ON))
        assertEquals(listOf("<Enter>", "<Enter>", "<Enter>", "<Tab>", "a"), said)
        assertFalse("back is the system's", view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)))
    }

    /** Once another field has the keyboard, the connection of the one before says nothing more. */
    @Test
    fun aFormerConnectionIsSilent() {
        val former = connect()
        former.setComposingText("ab", 1)
        said.clear()
        connect(field(LiveFieldKind.Password))
        former.finishComposingText()
        former.commitText("abc", 1)
        assertTrue("$said", said.isEmpty())
    }

    /**
     * Two fields of one kind: the word being composed stays with the first. A field that only moved, with no word under
     * way, leaves the keyboard as it is (its digits' page too).
     */
    @Test
    fun aFieldOfTheSameKindStartsAfreshOnlyInTheMiddleOfAWord() {
        fun place(y: Double) = field(LiveFieldKind.Text).copy(rect = familyhub.hubkit.live.LiveRect(0.1, y, 0.2, 0.05))
        view.show(up = true, place(0.1))
        val keyboard = view.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
        val shadow = org.robolectric.shadow.api.Shadow.extract<RestartsShadow>(keyboard)
        val before = shadow.restarts
        view.show(up = true, place(0.1))
        assertEquals("the same field", before, shadow.restarts)
        val c = view.onCreateInputConnection(info)
        c.commitText("a", 1)
        view.show(up = true, place(0.2))
        assertEquals("the page scrolled", before, shadow.restarts)
        c.setComposingText("wor", 1)
        view.show(up = true, place(0.3))
        assertEquals(before + 1, shadow.restarts)
    }

    @Test
    fun theKeyboardsOwnPasteIsThePages() {
        var pastes = 0
        view.onPaste = { pastes++ }
        val c = connect()
        assertTrue(c.performContextMenuAction(android.R.id.paste))
        assertFalse(c.performContextMenuAction(android.R.id.copy))
        assertEquals(1, pastes)
        assertTrue(said.isEmpty())
    }

    @Test
    fun aChangeIsCountedInWholeCharacters() {
        assertEquals(LiveTyped(0, "b"), LiveTyped.between(" a", " ab"))
        assertEquals(LiveTyped(1, ""), LiveTyped.between(" 😀", " "))
        assertEquals(LiveTyped(1, "😁"), LiveTyped.between(" 😀", " 😁"))
        assertEquals(LiveTyped(0, ""), LiveTyped.between("same", "same"))
        assertFalse("typed text is never printed", "secret" in LiveTyped.between("", "secret").toString())
    }

    /** After a rotation the view is a new one, in a window that is not in front yet: it asks for the keyboard once it is. */
    @Test
    fun theKeyboardIsAskedForOnceTheWindowIsInFront() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().start().resume()
        val made = LiveKeyView(activity.get())
        val keyboard = org.robolectric.Shadows.shadowOf(activity.get().getSystemService(android.view.inputmethod.InputMethodManager::class.java))
        made.show(up = true, focus = null)
        activity.get().setContentView(made)
        activity.visible()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertFalse(keyboard.isSoftInputVisible)
        activity.windowFocusChanged(true)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(made.isFocused && keyboard.isSoftInputVisible)
        made.show(up = false, focus = null)
        assertFalse(keyboard.isSoftInputVisible)
    }

    // The traits

    @Test
    fun theKeyboardLearnsNothingAndNeverCoversTheScreen() {
        connect(field(LiveFieldKind.Email, enter = "next"))
        for (flag in listOf(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING, EditorInfo.IME_FLAG_NO_FULLSCREEN, EditorInfo.IME_FLAG_NO_EXTRACT_UI)) {
            assertEquals(flag, info.imeOptions and flag)
        }
        assertEquals(EditorInfo.IME_ACTION_NEXT, info.imeOptions and EditorInfo.IME_MASK_ACTION)
        assertEquals(android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, view.importantForAutofill)
    }

    @Test
    fun eachFieldKindHasItsKeyboard() {
        fun type(kind: LiveFieldKind, mode: String = "") = LiveKeyTraits.of(field(kind, mode)).inputType
        fun variation(type: Int) = type and InputType.TYPE_MASK_VARIATION
        fun klass(type: Int) = type and InputType.TYPE_MASK_CLASS
        val plain = LiveKeyTraits.of(null)
        assertEquals(plain, LiveKeyTraits.of(LiveFocus.BLUR))
        assertEquals(plain, LiveKeyTraits.of(field(LiveFieldKind.Text)))
        assertEquals(InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, plain.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        assertEquals(InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, variation(type(LiveFieldKind.Email)))
        assertEquals(InputType.TYPE_CLASS_PHONE, klass(type(LiveFieldKind.Tel)))
        assertEquals(InputType.TYPE_CLASS_NUMBER, klass(type(LiveFieldKind.Number)))
        assertEquals(InputType.TYPE_TEXT_VARIATION_URI, variation(type(LiveFieldKind.Url)))
        assertEquals(InputType.TYPE_TEXT_VARIATION_PASSWORD, variation(type(LiveFieldKind.Password)))
        assertEquals("a PIN", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD, type(LiveFieldKind.Password, "numeric"))
        assertEquals("never in the clear", InputType.TYPE_TEXT_VARIATION_PASSWORD, variation(type(LiveFieldKind.Password, "email")))
        // `inputmode` comes before the kind, as in a browser.
        assertEquals(InputType.TYPE_CLASS_NUMBER, type(LiveFieldKind.Text, "numeric"))
        assertEquals(InputType.TYPE_CLASS_PHONE, type(LiveFieldKind.Text, "tel"))
        assertEquals(plain.inputType, type(LiveFieldKind.Email, "text"))
        assertEquals(type(LiveFieldKind.Email), type(LiveFieldKind.Email, "none"))
    }

    @Test
    fun theEnterKeyIsTheFieldsOwn() {
        fun action(kind: LiveFieldKind, enter: String = "") = LiveKeyTraits.of(field(kind, enter = enter)).action
        assertEquals(EditorInfo.IME_ACTION_GO, action(LiveFieldKind.Text, "go"))
        assertEquals(EditorInfo.IME_ACTION_DONE, action(LiveFieldKind.Text, "done"))
        assertEquals(EditorInfo.IME_ACTION_SEND, action(LiveFieldKind.Text, "send"))
        assertEquals(EditorInfo.IME_ACTION_SEARCH, action(LiveFieldKind.Search))
        assertEquals(EditorInfo.IME_ACTION_GO, action(LiveFieldKind.Search, "go"))
        assertEquals(EditorInfo.IME_ACTION_NONE, action(LiveFieldKind.Text, "surprise"))
    }
}
