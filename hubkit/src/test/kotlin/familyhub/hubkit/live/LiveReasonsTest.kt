package familyhub.hubkit.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The reasons of the module's `state` the viewers know (`LiveEndReasonTests` and the wire part of `LiveWatchTests` of
 * `fh:ios/HubKit/Tests/HubKitTests/Live/`, family-hub v1.22.0): only a known token maps to the app's own words. The fake
 * module's part of `LiveWatchTests` is in `:fakehub`.
 */
class LiveReasonsTest {
    private fun state(text: String) = (LiveMessage.decode(text) as LiveMessage.State).state

    @Test
    fun idleIsTheOneKnownReasonOfAnEnd() {
        assertEquals(LiveEndReason.Idle, state("""{"t":"state","state":"ended","reason":"idle"}""").endReason)
    }

    @Test
    fun anyOtherReasonOrNoneIsNoReason() {
        for (reason in listOf("", "Idle", "idle ", "flood", "The assistant left")) assertNull(reason, LiveModuleState("ended", reason).endReason)
        assertNull(state("""{"t":"state","state":"ended"}""").endReason)
    }

    @Test
    fun onlyEndedCarriesAnEndReason() {
        for (word in listOf("done", "live", "waiting", "surprise")) assertNull(word, LiveModuleState(word, "idle").endReason)
    }

    @Test
    fun watchingDecodesAsAState() {
        val s = state("""{"t":"state","state":"watching"}""")
        assertEquals(LiveModuleState("watching"), s)
        assertTrue(s.isWatching)
        assertNull(s.endReason)
        assertNull(s.controlReason)
        for (word in listOf("live", "waiting", "done", "ended", "Watching", "watching ")) assertFalse(word, LiveModuleState(word).isWatching)
    }

    @Test
    fun handoffIsTheOneKnownReasonOfLive() {
        assertEquals(LiveControlReason.Handoff, state("""{"t":"state","state":"live","reason":"handoff"}""").controlReason)
        for (reason in listOf("", "Handoff", "handoff ", "idle", "Please help me")) assertNull(reason, LiveModuleState("live", reason).controlReason)
        for (word in listOf("watching", "ended", "done", "waiting")) assertNull(word, LiveModuleState(word, "handoff").controlReason)
        assertNull(LiveModuleState("ended", "handoff").endReason)
    }

    @Test
    fun memoryAndCrashAreTheRestartReasons() {
        assertEquals(LiveRestartReason.Memory, state("""{"t":"state","state":"live","reason":"memory"}""").restartReason)
        assertEquals(LiveRestartReason.Crash, state("""{"t":"state","state":"waiting","reason":"crash"}""").restartReason)
        val watching = state("""{"t":"state","state":"watching","reason":"memory"}""")
        assertEquals(LiveRestartReason.Memory, watching.restartReason)
        assertTrue(watching.isWatching)
        assertNull(LiveModuleState("live", "crash").controlReason)
        for (reason in listOf("", "Memory", "memory ", "oom", "handoff", "idle", "The browser crashed")) {
            assertNull(reason, LiveModuleState("live", reason).restartReason)
        }
        for (word in listOf("done", "ended", "surprise", "Live")) assertNull(word, LiveModuleState(word, "memory").restartReason)
        assertNull(LiveModuleState("ended", "crash").endReason)
    }
}
