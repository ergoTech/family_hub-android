package familyhub.app.ui.services

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A copied setup code: a sensitive clip that goes again after [CodeClipboard.KEEP_MS], unless something else was copied since. */
@RunWith(RobolectricTestRunner::class)
class CodeClipboardTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clipboard: ClipboardManager = context.getSystemService(ClipboardManager::class.java)

    private fun held(): String? = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()

    @Test
    fun aCopiedCodeIsSensitiveAndGoesAfterTenMinutes() {
        CodeClipboard.copy(context, label = "Pairing code", code = "K7QM-2X9P", now = 1_000)
        assertEquals("K7QM-2X9P", held())
        assertEquals(true, clipboard.primaryClip?.description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
        assertEquals(CodeClipboard.KEEP_MS, CodeClipboard.dueIn(now = 1_000))

        // Not yet due: it stays.
        CodeClipboard.clearIfDue(context, now = 1_000 + CodeClipboard.KEEP_MS - 1)
        assertEquals("K7QM-2X9P", held())
        CodeClipboard.clearIfDue(context, now = 1_000 + CodeClipboard.KEEP_MS)
        assertFalse(clipboard.hasPrimaryClip() && held() == "K7QM-2X9P")
        assertNull(CodeClipboard.dueIn())
    }

    @Test
    fun whatThePersonCopiedSinceStays() {
        CodeClipboard.copy(context, label = "Pairing code", code = "AB-12", now = 0)
        clipboard.setPrimaryClip(ClipData.newPlainText(null, "a note of mine"))
        CodeClipboard.clearIfDue(context, now = CodeClipboard.KEEP_MS)
        assertEquals("a note of mine", held())
        assertNull(CodeClipboard.dueIn())
    }

    @Test
    fun anotherSensitiveClipOfAnotherLabelStays() {
        CodeClipboard.copy(context, label = "Pairing code", code = "AB-12", now = 0)
        // A password manager's clip: sensitive too, but not this app's.
        val other = ClipData.newPlainText("Password", "hunter2")
        other.description.extras = android.os.PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        clipboard.setPrimaryClip(other)
        CodeClipboard.clearIfDue(context, now = CodeClipboard.KEEP_MS)
        assertEquals("hunter2", held())
    }
}
