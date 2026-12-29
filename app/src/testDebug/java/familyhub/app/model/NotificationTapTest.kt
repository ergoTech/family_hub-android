package familyhub.app.model

import android.os.Looper
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.models.AccountRef
import familyhub.hubkit.models.MePerson
import familyhub.hubkit.models.Role
import familyhub.hubkit.models.SignedIn
import familyhub.hubkit.push.InMemoryPushEntryStore
import familyhub.hubkit.push.InMemoryPushSeenStore
import familyhub.hubkit.push.PushDeviceEntry
import familyhub.hubkit.push.PushKind
import familyhub.hubkit.push.PushOpener
import familyhub.hubkit.push.PushPayload
import familyhub.hubkit.push.PushSeal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * Where a tapped notification leads ([AppModel.openNotification], `PushCenter.openNotification` of
 * `fh:ios/FamilyHub/Push/PushCenter.swift`, family-hub v1.23.0), on pushes sealed as the hub seals them. With the cases of
 * a push of `LiveEntryTests` (`fh:ios/FamilyHubTests/Live/LiveEntryTests.swift`).
 */
@RunWith(RobolectricTestRunner::class)
class NotificationTapTest {
    private val entries = InMemoryPushEntryStore()
    private val taps = PushTaps(PushOpener(entries, BUNDLE), InMemoryPushSeenStore())
    private var app: FamilyApp? = null
    private var other: CoroutineScope? = null
    private var pushes = 0

    @After
    fun tearDown() {
        other?.cancel()
        app?.close()
    }

    private fun app(live: Boolean = true, second: FakeHub? = null, confirm: Boolean = false): FamilyApp = FamilyApp.make(
        stepUpFresh = true,
        conditions = FakeHub.Conditions(live = live, confirm = confirm),
        others = listOfNotNull(second),
        taps = taps,
    ).also {
        app = it
        it.fake.offerTabElements(FakeHub.ElementsSample.Handoff)
    }

    private fun second(live: Boolean = true) =
        FakeHub(Scenario.Member, FakeHub.Conditions(live = live), origin = SECOND, stepUpFresh = true)
            .also { it.offerTabElements(FakeHub.ElementsSample.Handoff) }

    /** An alert of the school module of the hub at [origin], sealed to this phone's entry there. */
    private fun push(
        origin: String,
        kind: PushKind = PushKind.ALERT,
        module: String? = "school",
        live: String? = null,
        url: String? = null,
        id: String = "ntf_${++pushes}",
    ): Map<String, String> {
        val hub = HubOrigin.parse(origin)!!
        val entry = entries.entry(hub, "per_alice") ?: PushDeviceEntry.make(hub, "per_alice").also(entries::save)
        val confirm = kind == PushKind.CONFIRM
        val payload = PushPayload(
            hub = hub.string, kind = kind, id = id, module = module, moduleName = module?.let { "School diary" },
            title = "Look", live = live, url = url,
            exp = if (confirm) System.currentTimeMillis() + 60_000 else null, cap = if (confirm) "c".repeat(43) else null,
            api = if (confirm) "${hub.string}/api/notify/public/v1" else null,
        )
        return mapOf("r" to entry.deviceId, "s" to PushSeal.seal(payload, entry.sealKey, BUNDLE, entry.deviceId))
    }

    private fun FamilyApp.tap(data: Map<String, String>) = runBlocking { model.openNotification(data) }

    private val school = AppTab.Module("school")

    private fun FamilyApp.assertNothingHappened() {
        assertEquals(AppTab.Family, model.tab)
        assertNull(model.live)
        assertNull(model.linking)
        assertNull(model.opensLink)
    }

    // The live screen

    @Test
    fun aTappedLivePushOpensTheViewer() {
        val app = app()
        app.tap(push(app.fake.origin, live = FakeHub.LIVE_HANDOFF))
        assertEquals(LiveTarget(app.fake.origin, "school", FakeHub.LIVE_HANDOFF, "School diary"), app.model.live?.target)
    }

    /** `live` wins over `url` (`fh:docs/PUSH.md`), though a hub never sends both. */
    @Test
    fun liveComesBeforeALink() {
        val app = app()
        app.tap(push(app.fake.origin, live = FakeHub.LIVE_HANDOFF, url = "https://shop.example.net/x"))
        assertNotNull(app.model.live)
        assertNull(app.model.linking)
    }

    @Test
    fun aLivePushOfAnotherHubSwitchesToItFirst() {
        val app = app(second = second())
        app.tap(push(SECOND, live = FakeHub.LIVE_HANDOFF))
        assertEquals(SECOND, app.model.active?.saved?.origin)
        assertEquals(SECOND, app.model.live?.target?.origin)
    }

    @Test
    fun aLivePushOnAnOlderHubOpensTheModulesTab() {
        val app = app(live = false)
        app.model.tab = AppTab.Family
        app.tap(push(app.fake.origin, live = FakeHub.LIVE_HANDOFF))
        assertNull(app.model.live)
        assertEquals(school, app.model.tab)
    }

    @Test
    fun aMalformedLiveSessionIsNotOpened() {
        val app = app()
        app.model.tab = AppTab.Family
        app.tap(push(app.fake.origin, live = "l-../../x"))
        assertNull(app.model.live)
        assertEquals("the alert opens its module as any alert does", school, app.model.tab)
    }

    /** The tap that started the app comes before the hub is ready: the viewer opens once it is. */
    @Test
    fun aColdStartTapOpensTheViewerOnceTheHubIsReady() = runBlocking {
        val first = app()
        val data = push(first.fake.origin, live = FakeHub.LIVE_HANDOFF)
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined).also { other = it }
        val model = AppModel(first.env, scope)
        assertTrue(model.active?.state != HubState.Ready)
        val tap = model.tapNotification(data)
        model.start()
        withTimeout(10_000) { tap.join() }
        assertEquals(FakeHub.LIVE_HANDOFF, model.live?.target?.session)
    }

    // The module and the link

    @Test
    fun anAlertOpensItsModuleAndClosesALiveScreenOverIt() {
        val app = app()
        app.tap(push(app.fake.origin, live = FakeHub.LIVE_HANDOFF))
        app.model.tab = AppTab.Family
        app.tap(push(app.fake.origin))
        assertNull(app.model.live)
        assertEquals(school, app.model.tab)
    }

    @Test
    fun aColdStartTapOpensTheModule() = runBlocking {
        val first = app(second = second())
        val data = push(SECOND)
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined).also { other = it }
        val model = AppModel(first.env, scope)
        val tap = model.tapNotification(data)
        model.start()
        withTimeout(10_000) { tap.join() }
        assertEquals(SECOND, model.active?.saved?.origin)
        // Bob's hub has the module too.
        assertTrue(model.tab == school || model.opensService == "school" || model.opensScreen == "school")
    }

    @Test
    fun aLinkUnderTheModulesOwnPublicPathOpensAtOnce() {
        val app = app()
        val url = "${app.fake.origin}/api/school/public/report"
        app.tap(push(app.fake.origin, url = url))
        assertEquals(url, app.model.opensLink)
        assertNull(app.model.linking)
        app.model.consumeOpensLink(url)
        assertNull(app.model.opensLink)
    }

    @Test
    fun anyOtherLinkShowsItsHostFirst() {
        val app = app()
        for (url in listOf(
            "https://shop.example.net/pay",
            "${app.fake.origin}/api/notes/public/report",
            "${app.fake.origin}/settings",
        )) {
            app.model.linking = null
            app.tap(push(app.fake.origin, url = url))
            assertEquals(url, app.model.linking?.url)
            assertNull(url, app.model.opensLink)
        }
        assertEquals(HubOrigin.parse(app.fake.origin)!!.host, app.model.linking?.host)
    }

    // Confirmations

    @Test
    fun aConfirmationOpensItsSheet() {
        val app = app(confirm = true)
        app.fake.addConfirm("ntf_confirm", "Log in?")
        app.tap(push(app.fake.origin, PushKind.CONFIRM, id = "ntf_confirm"))
        assertEquals("ntf_confirm", app.model.active?.confirms?.sheet?.request?.id)
    }

    @Test
    fun aConfirmationThatIsOverOpensNoSheet() {
        val app = app(confirm = true)
        app.tap(push(app.fake.origin, PushKind.CONFIRM, id = "ntf_gone"))
        assertNull(app.model.active?.confirms?.sheet)
    }

    // Taps that go nowhere

    @Test
    fun whatDoesNotOpenTestsAndCallsOnlyOpenTheApp() {
        val app = app()
        app.model.tab = AppTab.Family
        val stranger = PushDeviceEntry.make(HubOrigin.parse(app.fake.origin)!!, "per_eve")
        val forged = push(app.fake.origin, url = "https://evil.example.net/x")
        val sealed = PushSeal.seal(
            PushPayload(hub = stranger.origin.string, kind = PushKind.ALERT, id = "x", module = "school"),
            stranger.sealKey, BUNDLE, stranger.deviceId,
        )
        app.tap(mapOf("r" to forged.getValue("r"), "s" to sealed))
        app.tap(mapOf("r" to stranger.deviceId, "s" to sealed))
        app.tap(mapOf("r" to "x", "s" to "y"))
        app.tap(emptyMap())
        app.tap(push(app.fake.origin, PushKind.TEST, module = null))
        app.assertNothingHappened()
    }

    @Test
    fun aPushIsActedOnOnce() {
        val app = app()
        val data = push(app.fake.origin)
        app.tap(data)
        app.model.tab = AppTab.Family
        app.tap(data)
        app.assertNothingHappened()
    }

    /** A hub the person removed: its entry is gone with it, or waits to be told; nothing of it opens. */
    @Test
    fun aPushOfAHubThatIsNotSavedOpensNoScreen() {
        val app = app()
        app.model.tab = AppTab.Family
        app.tap(push("https://gone.example.org", live = FakeHub.LIVE_HANDOFF))
        app.tap(push("https://gone.example.org"))
        app.assertNothingHappened()
        assertEquals(app.fake.origin, app.model.active?.saved?.origin)
    }

    @Test
    fun aPushOfAHubThePersonSignedOutOfEndsOnItsSignIn() {
        val second = second()
        val app = app(second = second)
        second.forgetSession()
        app.tap(push(SECOND, live = FakeHub.LIVE_HANDOFF))
        assertEquals(SECOND, app.model.active?.saved?.origin)
        assertTrue(app.model.active?.state is HubState.SignedOut)
        assertNull(app.model.live)
        assertNull(app.model.opensService)
    }

    // A step over the tabs

    @Test
    fun aTapClosesAStepThatHoldsNoLink() {
        val app = app()
        app.model.addHub()
        app.tap(push(app.fake.origin, live = FakeHub.LIVE_HANDOFF))
        assertNull(app.model.overlay)
        assertNotNull(app.model.live)
    }

    @Test
    fun aTapWaitsForAStepThatHoldsAOneTimeLink() = runBlocking {
        val app = app()
        assertNull(app.model.paste("$SECOND/join#t=${"A".repeat(43)}", expected = null))
        val step = app.model.overlay
        assertNotNull(step)
        val tap = app.model.tapNotification(push(app.fake.origin, live = FakeHub.LIVE_HANDOFF))
        assertTrue("the link is not lost", app.model.overlay === step && tap.isActive)
        assertNull(app.model.live)
        app.model.close(step!!)
        withTimeout(10_000) { tap.join() }
        assertNotNull(app.model.live)
    }

    @Test
    fun aNewerTapTakesTheWaitingOnesPlace() = runBlocking {
        val app = app()
        app.model.paste("$SECOND/join#t=${"A".repeat(43)}", expected = null)
        val step = app.model.overlay!!
        val first = app.model.tapNotification(push(app.fake.origin, live = FakeHub.LIVE_HANDOFF))
        // What does not open takes nobody's place.
        app.model.tapNotification(mapOf("r" to "x", "s" to "y"))
        assertTrue(first.isActive)
        val latest = app.model.tapNotification(push(app.fake.origin))
        app.model.close(step)
        withTimeout(10_000) { latest.join() }
        assertTrue(first.isCancelled)
        assertNull(app.model.live)
        assertEquals(school, app.model.tab)
    }

    /**
     * The app's own dispatcher (`viewModelScope`'s) resumes inline on the main thread, inside the call that closed the step. The tap goes on
     * only after that call is done, so what it opens stays.
     */
    private fun afterTheStepCloses(pushOf: String, close: (AppModel) -> Unit): AppModel {
        val first = app(second = second())
        val scope = CoroutineScope(Job() + Dispatchers.Main.immediate).also { other = it }
        val model = AppModel(first.env, scope)
        model.start()
        idle()
        assertNull(model.paste("https://new.example.org/join#t=${"A".repeat(43)}", expected = null))
        val tap = model.tapNotification(push(pushOf))
        idle()
        assertTrue(tap.isActive)
        close(model)
        idle()
        assertTrue(tap.isCompleted)
        return model
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))

    /** The flow of the step ends signed in: it closes the step and adopts its hub. */
    private fun adopt(model: AppModel) = model.adopt(
        HubOrigin.parse(app!!.fake.origin)!!,
        SignedIn(MePerson("per_alice", "Alice", Role.Owner, superadmin = false), AccountRef("acc", "Family")),
    )

    @Test
    fun aWaitingTapOutlivesTheFlowThatAdoptsTheSameHub() {
        val model = afterTheStepCloses("https://hub.example.org", ::adopt)
        assertEquals(school, model.tab)
    }

    @Test
    fun aWaitingTapOfAnotherHubOutlivesTheFlowThatAdoptsOne() {
        val model = afterTheStepCloses(SECOND, ::adopt)
        assertEquals(SECOND, model.active?.saved?.origin)
        assertTrue(model.tab == school || model.opensService == "school" || model.opensScreen == "school")
    }

    @Test
    fun aWaitingTapOutlivesASwitchOfHubs() {
        val model = afterTheStepCloses("https://hub.example.org") { model -> model.activate(model.hubs.first { it.origin == SECOND }) }
        assertEquals(app!!.fake.origin, model.active?.saved?.origin)
        assertEquals(school, model.tab)
    }

    private companion object {
        const val BUNDLE = "org.example.familyhub"
        const val SECOND = "https://demo.example.net"
    }
}
