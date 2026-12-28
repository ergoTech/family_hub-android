package familyhub.app.model

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.live.LiveClose
import familyhub.hubkit.live.LiveFieldKind
import familyhub.hubkit.live.LiveFocus
import familyhub.hubkit.live.LiveInput
import familyhub.hubkit.live.LiveKey
import familyhub.hubkit.live.LiveMessage
import familyhub.hubkit.live.LiveModuleState
import familyhub.hubkit.live.LiveNotice
import familyhub.hubkit.live.LiveRect
import familyhub.hubkit.live.LiveRestartReason
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The viewer's rules and its state machine: `LiveViewerModelTests`, `LiveWatchModelTests` and the keyboard's flow of
 * `LiveStickAndKeysTests` (`fh:ios/FamilyHubTests/Live/`, family-hub v1.22.0), and `LivePasteAddressTests` of v1.23.0 where
 * the app does the same.
 */
class LiveViewerModelTest {
    private fun click(x: Double, y: Double) =
        listOf(LiveInput.Pointer(LiveInput.Phase.Down, x, y), LiveInput.Pointer(LiveInput.Phase.Up, x, y))

    private fun key(key: LiveKey) = listOf(LiveInput.Key(LiveInput.KeyPhase.Down, key), LiveInput.Key(LiveInput.KeyPhase.Up, key))

    private val email = LiveFocus(true, LiveFieldKind.Email, "email", "next", rect = LiveRect(0.2, 0.2, 0.3, 0.05))
    private val password = LiveFocus(true, LiveFieldKind.Password, rect = LiveRect(0.2, 0.3, 0.3, 0.05))

    // The rules

    @Test
    fun everyCloseCodeHasItsEnd() {
        fun end(code: Int, reason: String = "", done: Boolean = false) = LiveRules.end(LiveClose(code, reason), done)
        assertEquals(LiveEnd.Ended, end(4000))
        assertEquals(LiveEnd.Done, end(4000, done = true))
        assertEquals(LiveEnd.Ended, end(1000))
        assertEquals(LiveEnd.Expired, end(4001))
        assertEquals(LiveEnd.Replaced, end(4002))
        assertEquals(LiveEnd.NoAccess, end(4003))
        assertEquals("never said to be someone else's", LiveEnd.Gone, end(4004))
        assertEquals(LiveEnd.Gone, end(4004, done = true))
        assertEquals(LiveEnd.Idle, end(4008, "idle"))
        assertEquals(LiveEnd.Unavailable, end(4008, "flood"))
        assertEquals(LiveEnd.Unavailable, end(4009))
        for (code in listOf(1001, 1006, 1011, 1012, 4099)) assertNull("$code: a calm try again", end(code))
        assertEquals(listOf(LiveEnd.Replaced, LiveEnd.Idle, LiveEnd.Unavailable), LiveEnd.entries.filter { it.reopens })
    }

    @Test
    fun theModulesStateEndsOnlyWithDoneOrEnded() {
        fun end(state: String, reason: String = "") = LiveRules.end(LiveModuleState(state, reason))
        assertEquals(LiveEnd.Done, end("done"))
        assertEquals(LiveEnd.Done, end("done", "idle"))
        assertEquals(LiveEnd.EndedIdle, end("ended", "idle"))
        for (reason in listOf("", "flood", "Idle", "The assistant left")) assertEquals(reason, LiveEnd.Ended, end("ended", reason))
        for (state in listOf("live", "waiting", "watching", "surprise")) assertNull(state, end(state))
    }

    @Test
    fun theModulesStateSaysTheMode() {
        fun mode(state: String, reason: String = "") = LiveRules.mode(LiveModuleState(state, reason))
        assertEquals(LiveMode.Watching, mode("watching"))
        assertEquals(LiveMode.Control, mode("live"))
        assertEquals(LiveMode.Control, mode("live", "handoff"))
        for (word in listOf("waiting", "surprise", "Watching", "done", "ended")) assertNull(word, mode(word))
    }

    @Test
    fun aRefusedUpgradeIsNoAccessAndTheRestIsTriedAgain() {
        assertEquals(LiveEnd.NoAccess, LiveRules.end(HubError(HubErrorCode.Forbidden, 403)))
        assertEquals(LiveEnd.NoAccess, LiveRules.end(HubError(HubErrorCode.NotFound, 404)))
        for (e in listOf(HubError.offline(), HubError.unreachable(), HubError(HubErrorCode.RateLimited, 429))) assertNull("$e", LiveRules.end(e))
    }

    @Test
    fun waitsGrowToFifteenSecondsAndHonourRetryAfter() {
        assertEquals(listOf(1, 2, 4, 8, 15, 15, 15), (1..7).map { LiveRules.retrySeconds(it) })
        assertEquals(9, LiveRules.retrySeconds(1, HubError(HubErrorCode.RateLimited, 429, retryAfter = 9)))
        assertEquals(60, LiveRules.retrySeconds(1, HubError(HubErrorCode.RateLimited, 429, retryAfter = 600)))
    }

    // The machine

    @Test
    fun metaMakesItLiveAndAFrameShows() = LiveRig.run {
        model.hello = LiveInput.Hello(402, 874, 3.0)
        val line = connected()
        assertEquals(LivePhase.Connecting, model.phase)
        assertEquals(LiveDot.Waiting, model.dot)
        line.meta()
        eventually("live") { model.phase == LivePhase.Live }
        assertEquals("Sklep", model.meta?.title)
        line.frame()
        eventually("a frame") { model.frame === NoPicture }
        assertEquals(listOf(LiveInput.Hello(402, 874, 3.0)), line.sent)
        model.stop()
        assertTrue(line.closed)
    }

    /** The words are the hub's first `session` message; later ones change nothing, a reconnect's among them. */
    @Test
    fun theWordsAreTheFirstSessionTitle() = LiveRig.run {
        val first = connected()
        first.say(LiveMessage.Session("Your assistant says: “Solve the captcha”"))
        first.meta()
        first.say(LiveMessage.Session("Something else"))
        first.end(LiveClose.ABNORMAL)
        eventually("again") { attempts == 2 }
        line.say(LiveMessage.Session("Another title"))
        line.meta()
        eventually("live") { model.phase == LivePhase.Live }
        assertEquals("Your assistant says: “Solve the captcha”", model.words)
    }

    @Test
    fun anEmptyTitleShowsNoWords() = LiveRig.run {
        connected().say(LiveMessage.Session(""))
        line.say(LiveMessage.Session("late"))
        line.meta()
        eventually("live") { model.phase == LivePhase.Live }
        assertNull(model.words)
    }

    /** Each close code shows its own end, and none of them connects again by itself. */
    @Test
    fun endsByCloseCodeAndStaysThere() {
        val cases = listOf(
            Triple(4000, "", LiveEnd.Ended), Triple(4001, "", LiveEnd.Expired), Triple(4002, "", LiveEnd.Replaced),
            Triple(4003, "", LiveEnd.NoAccess), Triple(4004, "", LiveEnd.Gone), Triple(4008, "idle", LiveEnd.Idle),
            Triple(4009, "", LiveEnd.Unavailable),
        )
        for ((code, reason, end) in cases) {
            LiveRig.run {
                control().end(code, reason)
                eventually("$code") { model.end == end }
                delay(80)
                assertEquals("$code", 1, attempts)
                assertTrue(line.closed)
            }
        }
    }

    /** A screen opened just after it closed: the closed card, not «No access». */
    @Test
    fun anUnknownSessionBeforeAnyMetaIsGone() = LiveRig.run {
        connected().end(4004)
        eventually("gone") { model.end == LiveEnd.Gone }
        model.reopen()
        delay(50)
        assertEquals(LiveEnd.Gone to 1, model.end to attempts)
    }

    @Test
    fun theModulesOwnEndStaysAcrossItsClose() = LiveRig.run {
        val line = control()
        line.state("ended", "idle")
        line.end(4000, "over")
        eventually("closed as unused") { model.end == LiveEnd.EndedIdle }
        eventually("the line goes") { line.closed }
    }

    /** «Done»: it goes to the module, the card shows at once, and the module's close keeps it. */
    @Test
    fun doneSendsDoneAndShowsTheCardAtOnce() = LiveRig.run {
        val line = control()
        model.done()
        assertEquals(LiveEnd.Done, model.end)
        assertEquals(listOf(LiveInput.Done), line.sent)
        assertFalse("the module closes first", line.closed)
        line.end(4000, "over")
        delay(50)
        assertEquals(LiveEnd.Done to 1, model.end to attempts)
    }

    @Test
    fun doneLetsTheLineGoWhenTheModuleNeverCloses() = LiveRig.run {
        val line = control()
        model.done()
        eventually("the grace is over") { line.closed }
        assertEquals(LiveEnd.Done, model.end)
    }

    @Test
    fun aDropReconnectsCalmlyAndKeepsThePicture() = LiveRig.run {
        val first = control()
        first.frame()
        eventually("a frame") { model.frame != null }
        first.end(LiveClose.ABNORMAL)
        eventually("reconnecting") { model.phase == LivePhase.Reconnecting }
        assertTrue(model.frame != null && !model.acceptsInput && !model.showsStick)
        eventually("a new line") { attempts == 2 }
        line.meta()
        eventually("live") { model.phase == LivePhase.Live }
    }

    @Test
    fun theHubStoppingIsADropToo() = LiveRig.run {
        control().end(LiveClose.GOING_AWAY)
        eventually("a new line") { attempts == 2 }
    }

    @Test
    fun failedUpgradesAreTriedAgainUntilOneOpens() = LiveRig.run {
        failures += listOf(HubError.offline(), HubError.unreachable())
        connected().meta()
        eventually("live") { model.phase == LivePhase.Live }
        assertEquals(3, attempts)
    }

    @Test
    fun aForbiddenUpgradeIsNoAccess() = LiveRig.run {
        failures += HubError(HubErrorCode.Forbidden, 403)
        model.start()
        eventually("no access") { model.end == LiveEnd.NoAccess }
        assertEquals(1, attempts)
    }

    @Test
    fun aSignInThatDidNotHappenClosesTheViewer() = LiveRig.run {
        failures += ActionDroppedException()
        model.start()
        eventually("closes") { model.closes }
    }

    /** Nothing flows while nobody looks: the line closes at once, and opens again on return only. */
    @Test
    fun theBackgroundClosesTheLineAndTheForegroundOpensItAgain() = LiveRig.run {
        val first = control()
        model.enterBackground()
        assertTrue(first.closed)
        assertEquals(LivePhase.Reconnecting, model.phase)
        delay(80)
        assertEquals(1, attempts)
        model.enterForeground()
        eventually("a new line") { attempts == 2 }
        line.meta()
        eventually("live") { model.phase == LivePhase.Live }
    }

    @Test
    fun theBackgroundAlsoEndsAWaitAndTheLineAfterDone() {
        LiveRig.run {
            control().end(LiveClose.ABNORMAL)
            eventually("reconnecting") { model.phase == LivePhase.Reconnecting }
            model.enterBackground()
            delay(80)
            assertEquals("no try in the background", 1, attempts)
        }
        LiveRig.run {
            val line = control()
            model.done()
            model.enterBackground()
            assertTrue(line.closed)
            assertEquals(LiveEnd.Done, model.end)
        }
    }

    @Test
    fun anEndStaysOverAcrossTheBackground() = LiveRig.run {
        connected().end(4001)
        eventually("expired") { model.end == LiveEnd.Expired }
        model.enterBackground()
        model.enterForeground()
        delay(80)
        assertEquals(LiveEnd.Expired to 1, model.end to attempts)
    }

    @Test
    fun openHereConnectsAgain() = LiveRig.run {
        control().end(4002)
        eventually("replaced") { model.end == LiveEnd.Replaced }
        model.reopen()
        assertNull(model.end)
        eventually("a new line") { attempts == 2 }
        line.meta()
        eventually("live") { model.phase == LivePhase.Live }
    }

    // The restart line

    @Test
    fun aRestartReasonShowsUntilTheNextStateWithoutOne() = LiveRig.run {
        val line = control()
        line.state("live", "memory")
        eventually("memory") { model.restart == LiveRestartReason.Memory && model.acceptsInput }
        line.state("waiting", "crash")
        eventually("crash") { model.restart == LiveRestartReason.Crash }
        line.state("watching", "memory")
        eventually("in watch too") { model.restart == LiveRestartReason.Memory && model.watching }
        line.state("watching")
        eventually("gone") { model.restart == null && model.watching }
        line.state("live", "crash")
        eventually("crash again") { model.restart == LiveRestartReason.Crash }
        line.state("live", "handoff")
        eventually("only a reason of control") { model.restart == null && model.controlLine == LiveControlLine.Handoff }
        line.state("live", "The browser ran out of memory")
        delay(50)
        assertNull("never the module's string", model.restart)
    }

    @Test
    fun aRestartStaysAcrossAReconnectAndGoesWithTakeDoneAndTheEnd() = LiveRig.run {
        control().state("watching", "crash")
        eventually("crash") { model.restart != null }
        line.end(LiveClose.ABNORMAL)
        eventually("a new line") { attempts == 2 }
        line.meta()
        eventually("live") { model.phase == LivePhase.Live }
        assertEquals("the module says it once", LiveRestartReason.Crash, model.restart)
        model.take()
        assertNull(model.restart)
        line.state("live", "memory")
        eventually("memory") { model.restart != null }
        line.end(4000)
        eventually("over") { model.isOver }
        assertNull(model.restart)
    }

    // The input

    @Test
    fun inputGoesInOrderOnlyWhileLive() = LiveRig.run {
        val line = connected()
        model.tap(0.1, 0.1)
        model.type("early")
        model.press(LiveKey.Enter)
        line.meta()
        eventually("in control") { model.acceptsInput }
        assertTrue(model.tap(0.53, 0.21))
        model.scroll(0.5, 0.5, 0.0, 120.0)
        model.scroll(0.5, 0.5, 0.0, 0.0)
        model.type("4")
        model.press(LiveKey.Backspace)
        assertEquals(click(0.53, 0.21) + LiveInput.Wheel(0.5, 0.5, 0.0, 120.0) + LiveInput.Text("4") + key(LiveKey.Backspace), line.sent)
    }

    // Watch

    @Test
    fun watchingSendsNoInput() = LiveRig.run {
        val line = watching()
        assertTrue(model.phase == LivePhase.Live && model.canTake && model.zoomable)
        assertNull(model.controlLine)
        assertFalse(model.tap(0.5, 0.5))
        model.scroll(0.5, 0.5, 0.0, 120.0)
        model.type("4821 09")
        model.press(LiveKey.Enter)
        model.paste("text")
        model.navigate("4pda.to")
        model.reload()
        model.editAddress(true)
        line.focus(email)
        model.showKeyboard()
        model.done()
        delay(100)
        assertTrue("$line", line.sent.isEmpty())
        assertTrue(!model.keyboard && model.focus == null && !model.showsStick && !model.editingAddress && model.notice == null)
        assertFalse(line.closed)
    }

    /** Watch, «Take control», control on `live`, «Done», watch on `watching`: all on one line. */
    @Test
    fun takeThenDoneReturnsToWatch() = LiveRig.run {
        val line = watching()
        model.take()
        assertTrue(model.taking && !model.canTake && !model.acceptsInput)
        assertEquals(LiveDot.Waiting, model.dot)
        model.take()
        line.state("live")
        eventually("in control") { model.acceptsInput }
        assertEquals(LiveControlLine.YouControl, model.controlLine)
        model.tap(0.25, 0.75)
        model.done()
        assertTrue("no card: the viewer stays", model.phase == LivePhase.Live && model.handingBack && !model.acceptsInput)
        model.tap(0.1, 0.1)
        line.state("watching")
        eventually("watching") { model.watching && !model.handingBack && model.canTake }
        assertNull(model.controlLine)
        delay(150)
        assertFalse("the grace of a control screen's «Done» is not for it", line.closed)
        assertEquals(1, attempts)
        assertEquals(listOf(LiveInput.Take) + click(0.25, 0.75) + LiveInput.Done, line.sent)
    }

    @Test
    fun aHandOffWhileWatchingIsControlWithTheLine() = LiveRig.run {
        val line = watching()
        line.state("live", "handoff")
        eventually("in control") { model.acceptsInput }
        assertEquals(LiveControlLine.Handoff to LiveDot.Handoff, model.controlLine to model.dot)
        model.done()
        line.state("watching")
        eventually("watching") { model.watching }
        line.state("live", "assistant needs you")
        eventually("in control") { model.acceptsInput }
        assertEquals("an unknown reason is plain control", LiveControlLine.YouControl, model.controlLine)
    }

    @Test
    fun unknownStatesKeepWatching() = LiveRig.run {
        val line = watching()
        line.state("waiting")
        line.state("surprise", "handoff")
        delay(50)
        assertTrue(model.watching && !model.acceptsInput && model.phase == LivePhase.Live)
    }

    @Test
    fun aCloseAfterAWatchDoneIsDoneAndLaterIsEnded() {
        LiveRig.run {
            val line = watching()
            line.state("live")
            eventually("in control") { model.acceptsInput }
            model.done()
            line.end(4000, "over")
            eventually("done") { model.end == LiveEnd.Done }
        }
        LiveRig.run {
            val line = watching()
            line.state("live")
            eventually("in control") { model.acceptsInput }
            model.done()
            line.state("watching")
            eventually("watching") { model.watching }
            line.end(4000, "over")
            eventually("ended") { model.end == LiveEnd.Ended }
        }
    }

    @Test
    fun aDropKeepsWatchAndTakeWaitsForTheLine() = LiveRig.run {
        val first = watching()
        model.take()
        first.end(LiveClose.ABNORMAL)
        eventually("reconnecting") { model.phase == LivePhase.Reconnecting }
        assertTrue(model.watching && !model.canTake)
        eventually("a new line") { attempts == 2 }
        line.meta()
        eventually("live") { model.phase == LivePhase.Live }
        assertTrue("the old request may be lost", model.watching && model.canTake && !model.acceptsInput)
    }

    // The keyboard

    @Test
    fun aFocusedFieldRaisesTheKeyboardAndABlurLowersIt() = LiveRig.run {
        val line = control()
        line.focus(email)
        eventually("the keyboard") { model.keyboard }
        assertEquals(email to 1, model.focus to model.focusCount)
        line.focus(LiveFocus.BLUR)
        eventually("no keyboard") { !model.keyboard && model.focus == null }
        line.focus(email.copy(mode = "none"))
        eventually("the page's own keys") { model.focus != null }
        assertFalse(model.keyboard)
    }

    @Test
    fun aTapOutsideTheFieldLowersTheKeyboardUnlessAnotherFieldComes() = LiveRig.run {
        val line = control()
        line.focus(email)
        eventually("the keyboard") { model.keyboard }
        model.tap(0.3, 0.22)
        delay(250)
        assertTrue("a tap on the field keeps it", model.keyboard)
        model.tap(0.3, 0.32)
        line.focus(password)
        delay(250)
        assertTrue("another field came in time", model.keyboard && model.focus == password)
        model.tap(0.9, 0.9)
        assertTrue("the grace first", model.keyboard)
        eventually("no keyboard") { !model.keyboard }
        assertEquals("no blur came", password, model.focus)
        val count = model.focusCount
        model.tap(0.3, 0.32)
        assertTrue(model.keyboard && model.focusCount == count + 1)
    }

    @Test
    fun hideAndTheKeyboardsButton() = LiveRig.run {
        val line = control()
        line.frame()
        eventually("the stick") { model.showsStick }
        model.showKeyboard()
        assertTrue(model.keyboard && model.focus == null && !model.showsStick)
        model.hideKeyboard()
        assertTrue(!model.keyboard && model.showsStick)
        line.focus(email)
        eventually("the keyboard") { model.keyboard }
        model.tapBeside()
        assertTrue("the page's field keeps its focus", !model.keyboard && model.focus == email)
    }

    @Test
    fun theKeyboardGoesWithWatchADropAndDone() {
        val ends: List<LiveRig.() -> Unit> = listOf({ line.state("watching") }, { line.end(LiveClose.ABNORMAL) }, { model.done() })
        for (end in ends) {
            LiveRig.run {
                control().focus(email)
                eventually("the keyboard") { model.keyboard }
                end()
                eventually("no keyboard") { !model.keyboard && model.focus == null }
            }
        }
    }

    // The address

    @Test
    fun goSendsTheAddressAsTypedAndReloadReloads() = LiveRig.run {
        val line = control()
        model.showKeyboard()
        model.editAddress(true)
        assertTrue(model.editingAddress && !model.keyboard && !model.showsStick)
        model.navigate(" 4pda.to \n")
        assertFalse(model.editingAddress)
        model.reload()
        model.editAddress(true)
        model.navigate("   ")
        assertFalse(model.editingAddress)
        assertEquals(listOf(LiveInput.Navigate("4pda.to"), LiveInput.Reload), line.sent)
    }

    @Test
    fun anAddressTypedWhileTheLineIsDownIsNotLost() = LiveRig.run {
        control()
        model.editAddress(true)
        line.end(LiveClose.ABNORMAL)
        eventually("reconnecting") { model.phase == LivePhase.Reconnecting }
        model.navigate("4pda.to")
        assertTrue("the field stays", model.editingAddress)
        eventually("a new line") { attempts == 2 }
        line.meta()
        eventually("live") { model.acceptsInput }
        model.navigate("4pda.to")
        assertEquals(listOf(LiveInput.Navigate("4pda.to")), line.sent)
    }

    @Test
    fun aTapOnThePictureOnlyEndsTheEditAndSoDoesWatch() = LiveRig.run {
        val line = control()
        model.editAddress(true)
        assertFalse(model.tap(0.5, 0.5))
        assertTrue(!model.editingAddress && line.sent.isEmpty())
        model.editAddress(true)
        line.state("watching")
        eventually("watching") { model.watching }
        assertFalse(model.editingAddress)
    }

    /** The page moves its own focus while the person types an address: their typing goes on. */
    @Test
    fun aFieldOfThePageDoesNotInterruptTheAddress() = LiveRig.run {
        val line = control()
        model.editAddress(true)
        line.focus(email)
        eventually("the field is known") { model.focus == email }
        assertTrue(model.editingAddress && !model.keyboard)
    }

    // Paste, result lines, the assistant's clicks

    @Test
    fun aPasteGoesInOrderedParts() = LiveRig.run {
        val line = control()
        model.paste("")
        model.paste("Добрий день!")
        assertEquals(listOf(LiveInput.Paste("Добрий день!", 1, 1)), line.sent)
        line.sent.clear()
        val post = "Текст допису на форумі. ".repeat(600)
        model.paste(post)
        assertEquals(LiveInput.pasteParts(post).parts, line.sent)
        assertTrue(line.sent.size > 1)
        assertNull("the module says how it went", model.notice)
    }

    /** Past 20 000 characters the rest is not sent, and the line says so at once; the module's count is said of the whole. */
    @Test
    fun aPastePastTheCapSaysHowMuchWent() = LiveRig.run {
        val line = control()
        model.paste("ж".repeat(25_000))
        assertEquals(LiveNotice.PastePartial(20_000, 25_000), model.notice?.notice)
        line.say(LiveMessage.Notice(LiveNotice.PastePartial(500, 20_000)))
        eventually("of the whole clipboard") { model.notice?.notice == LiveNotice.PastePartial(500, 25_000) }
        line.say(LiveMessage.Notice(LiveNotice.PastePartial(1, 3)))
        eventually("the next one as the module says it") { model.notice?.notice == LiveNotice.PastePartial(1, 3) }
    }

    @Test
    fun noticesShowAndGoByThemselves() = LiveRig.run {
        val line = control()
        for (notice in listOf(LiveNotice.AddressRefused, LiveNotice.NavigateFailed, LiveNotice.NothingFocused)) {
            line.say(LiveMessage.Notice(notice))
            eventually("$notice") { model.notice?.notice == notice }
        }
        val id = model.notice!!.id
        line.say(LiveMessage.Notice(LiveNotice.NothingFocused))
        eventually("the same one again") { (model.notice?.id ?: 0) > id }
        eventually("gone") { model.notice == null }
        line.say(LiveMessage.Notice(LiveNotice.PasteDone))
        delay(50)
        assertNull("the text on the page says it", model.notice)
        line.say(LiveMessage.Notice(LiveNotice.AddressRefused))
        eventually("shown") { model.notice != null }
        line.end(4001)
        eventually("over") { model.isOver }
        assertNull(model.notice)
    }

    @Test
    fun theAssistantsClicksCountUpInWatchToo() = LiveRig.run {
        val line = watching()
        line.say(LiveMessage.Tap(0.42, 0.31))
        line.say(LiveMessage.Tap(0.42, 0.31))
        eventually("two") { model.agentTap == LiveAgentTap(2, 0.42, 0.31) }
        line.state("done")
        line.say(LiveMessage.Tap(0.1, 0.1))
        eventually("over") { model.isOver }
        delay(50)
        assertEquals(2, model.agentTap?.id)
    }
}
