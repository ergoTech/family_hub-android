package familyhub.app.model

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the app connect page's answer and the tab's closing meet: the callback comes as an intent, on its own. */
class CustomTabSheetTest {
    /** A tab that stays open until [closed]. */
    private class Tab : InAppBrowser {
        val closed = CompletableDeferred<Unit>()
        val opened = mutableListOf<Pair<String, Boolean>>()

        override suspend fun open(url: String, sensitive: Boolean) {
            opened += url to sensitive
            closed.await()
        }
    }

    private val tab = Tab()
    private val sheet = CustomTabSheet { tab }

    @Test
    fun theCallbackIsTheAnswerAndTheTabIsNoLongerWaitedFor() = runBlocking {
        val answer = async(Dispatchers.Unconfined) { sheet.open("https://hub.example.org/connect-app#c=x&s=y") }
        // The fragment may hold a one-time link: no sharing from the tab's menu.
        assertEquals(listOf("https://hub.example.org/connect-app#c=x&s=y" to true), tab.opened)

        assertTrue(sheet.receive("familyhub://connect?1"))
        assertEquals("familyhub://connect?1", answer.await())
        assertFalse("answered once", sheet.receive("familyhub://connect?2"))
    }

    @Test
    fun aTabClosedWithoutAnAnswerIsNull() = runBlocking {
        val answer = async(Dispatchers.Unconfined) { sheet.open("https://hub.example.org/connect-app") }
        tab.closed.complete(Unit)
        assertNull(answer.await())
        assertFalse("nobody waits any more", sheet.receive("familyhub://connect?late"))
    }

    /** The system delivers the intent before it resumes the activity; both may be there when the wait runs again. */
    @Test
    fun theCallbackWinsOverTheTabThatClosedWithIt() = runBlocking {
        val answer = async { sheet.open("https://hub.example.org/connect-app") }
        while (tab.opened.isEmpty()) yield()
        sheet.receive("familyhub://connect?1")
        tab.closed.complete(Unit)
        assertEquals("familyhub://connect?1", answer.await())
    }

    @Test
    fun aCancelledAttemptTakesNoCallback() = runBlocking {
        val answer = async(Dispatchers.Unconfined) { sheet.open("https://hub.example.org/connect-app") }
        answer.cancel()
        assertFalse(sheet.receive("familyhub://connect?1"))
    }

    @Test
    fun withoutAnActivityNothingOpens() = runBlocking {
        assertNull(CustomTabSheet { null }.open("https://hub.example.org/connect-app"))
    }
}
