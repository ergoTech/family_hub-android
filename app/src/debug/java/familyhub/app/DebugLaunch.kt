package familyhub.app

import android.content.Context
import android.content.Intent
import android.util.Log
import familyhub.app.model.AppModel
import familyhub.app.model.AppTab
import familyhub.app.model.DemoLivePainter
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.PushTaps
import familyhub.fakehub.FakeHub
import familyhub.fakehub.FakeLiveScript
import familyhub.fakehub.FakeTunnelSample
import familyhub.fakehub.Scenario
import familyhub.fakehub.SetupCodeLinking
import familyhub.hubkit.android.KeystoreSnapshotStore
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.push.InMemoryPushEntryStore
import familyhub.hubkit.push.InMemoryPushSeenStore
import familyhub.hubkit.push.PushOpener
import familyhub.hubkit.snapshot.SnapshotStore
import familyhub.hubkit.tabs.FormField
import java.time.Duration
import kotlinx.coroutines.delay

/**
 * Debug launch extras, for previews by hand, UI checks and screenshots
 * (`fh:ios/FamilyHub/App/DebugLaunch.swift`). The release build ignores them all (its `DebugLaunch` returns null):
 * the app never runs on a fake hub there.
 *
 * ```
 * adb shell am start -n <applicationId>.debug/familyhub.app.MainActivity --es fakeHub default
 * ```
 *
 * - `fakeHub <scenario>`: run on FakeHub instead of real hubs, seeded with the web mocks' scenario (`default`,
 *   `member`, `signed-out`, `fresh`, `trouble`). A scenario with someone signed in is a saved, signed-in hub; with
 *   nobody it leaves the app with no hub (the onboarding). A name that is not ported yet runs `default`, as the iOS
 *   app does with an unknown one, and is logged.
 * - `fakeSecondHub YES`: a second saved hub (`https://demo.example.net`, Bob signed in) for the switcher (S1).
 * - `fakeSaved signed-out`: the saved hub's session is gone (its sign-in in place of the tabs); `signed-out-second`: the
 *   second hub's.
 * - `fakeState offline|unreachable`: the hub's global state.
 * - `fakeBreak offline|unreachable`, with `fakeBreakAfter <seconds>` (default 4) and `fakeHealAfter <seconds>` (default
 *   never): the hub (or the network) goes after the tabs showed, and later comes back; the banners of G2 and G3.
 * - `fakeLatency <seconds>`: every fake answer waits (loading states).
 * - `fakeLongForms YES`: the school module's setup and its "Portal login" form get six more text fields each ("Extra 1" to
 *   "Extra 6"), so both are taller than the screen with the keyboard up (keyboard-safe layout checks, [addLongForms]).
 * - `fakePeople YES`: the school module's tab is the people-and-pages sample: rows with people and pages of their own, and a
 *   "+" with a form of the newer field types ([FakeHub.offerPeoplePages]).
 * - `fakeElements handoff|running|empty`: the school module's tab is the browser sample, with the tab elements of family-hub
 *   v1.18.0 ([FakeHub.offerTabElements]): the assistant waits for the person, only runs, or never ran.
 * - `fakeLive control|watch|handoff|silent|drops|<close code>`, with `fakeElements`: the browser sample's live screen opens
 *   at once and follows that script ([FakeLiveScript]); a close code (`4001`, `4008 idle`, ...) ends it 2 s after its first
 *   picture (`-fakeLive` on iOS).
 * - `fakeWorkers running|empty`: the school module declares workers, with three sessions of two families or none
 *   (`-fakeWorkers` on iOS).
 * - `fakeTabPins all|empty|none`: the fake hub's tab pins: `all` (the default) pins every module's tab at first; `empty`
 *   is a hub with pins where nothing is pinned yet; `none` is an older hub without pins.
 * - `fakeConfirm banner`: the fake hub says `confirm`, and the school module's "Send the message?" waits in the banner.
 *   `fakeConfirm nokeys`: a request that only a device with confirmation keys may approve waits there, and this one has
 *   none (not on iOS).
 *   `fakeConfirm login|show|plain|mismatch|forged|changed|twin|signup|signup-rules|pair|pair-mismatch|pair-scan|pair-twin`:
 *   this phone's keys are made (software ones, whose prompt says yes at once), the fake module asks, and the sheet opens as
 *   from its tapped push ([DebugConfirms]). `changed`: the receiver was trusted before with another key; `twin`, `pair-twin`:
 *   another receiver of the same name is trusted; `forged`: the bundle is not one this phone signed; `signup`: a login whose
 *   password the phone makes, `signup-rules`: with rules no password fits; `pair`, `pair-mismatch`, `pair-scan`: a pairing
 *   with its code kept as after a form, with another one kept, or with none.
 * - `fakeTunnel <sample>[,<sample>]`: the hub has a tunnel in that state ([FakeTunnelSample], by its wire name): `empty`,
 *   `connecting`, `up`, `down-blocked`, `down-direct`, `error`, `unavailable`, `profile-error` for the family's, `hub`,
 *   `hub-down`, `hub-empty` for the hub's (`-fakeTunnel` on iOS). Without it the fake hub is one with no tunnels.
 * - `fakeSetupCode never|<n>`: the family has the linked-device sample, a personal setup whose second step shows a
 *   pairing code and waits ([FakeHub.offerSetupCode]): `never` never links it, a number links it on that read of the
 *   waiting step (any read counts: the page's own, «Check», the Services tab's).
 * - `fakeFresh YES`: the snapshots of the last `fakeHub` launch are deleted first, so the app starts as on its first
 *   launch.
 * - `screen family|hub|admin`: opens that tab once the hub has answered (`hub` opens the Family tab, whose hub row leads
 *   to S1; iOS opens S1 itself).
 *
 * The fake hubs keep their snapshots between launches (`snapshots-fake` in `noBackupFilesDir`, under Keystore keys of
 * their own), so a second launch starts from the snapshot as the real app does (`-fakeHub` on iOS). Their client logs
 * every discovery, `me` and `account` it sends (tag `FakeHubCalls`): a check on a device reads their order there.
 *
 * The extras of the iOS launch whose screens do not exist yet (`fakeLink`, `fakeConnect`, `fakePush`,
 * the other `fakeState`s and `screen`s, ...) join with those screens.
 */
object DebugLaunch {
    /** The device entries of the fake launch's taps: a test seals a push to one of them. */
    internal val pushEntries = InMemoryPushEntryStore()

    const val EXTRA_HUB = "fakeHub"
    const val EXTRA_SECOND_HUB = "fakeSecondHub"
    const val EXTRA_SAVED = "fakeSaved"
    const val EXTRA_STATE = "fakeState"
    const val EXTRA_SCREEN = "screen"
    const val EXTRA_LATENCY = "fakeLatency"
    const val EXTRA_LONG_FORMS = "fakeLongForms"
    const val EXTRA_PEOPLE = "fakePeople"
    const val EXTRA_ELEMENTS = "fakeElements"
    const val EXTRA_LIVE = "fakeLive"
    const val EXTRA_WORKERS = "fakeWorkers"
    const val EXTRA_TAB_PINS = "fakeTabPins"
    const val EXTRA_CONFIRM = "fakeConfirm"
    const val EXTRA_TUNNEL = "fakeTunnel"
    const val EXTRA_SETUP_CODE = "fakeSetupCode"
    const val EXTRA_FRESH = "fakeFresh"
    const val EXTRA_BREAK = "fakeBreak"
    const val EXTRA_BREAK_AFTER = "fakeBreakAfter"
    const val EXTRA_HEAL_AFTER = "fakeHealAfter"

    const val SECOND_ORIGIN = "https://demo.example.net"

    /** The request `fakeConfirm` leaves waiting. */
    const val CONFIRM_ID = "cf_debug"

    private const val TAG = "DebugLaunch"
    private const val CALLS_TAG = "FakeHubCalls"
    private const val DEFAULT_BREAK_AFTER_MS = 4_000L
    private const val LONG_FORM_EXTRAS = 6
    private const val LIVE_AFTER_MS = 2_000L

    /**
     * The launch the intent asks for, or null without `fakeHub`. With [context] the fake hubs keep their snapshots
     * between launches; without (tests), they keep them in [snapshots], if any.
     */
    fun from(
        intent: Intent,
        context: Context? = null,
        snapshots: SnapshotStore? = context?.let {
            KeystoreSnapshotStore.of(it, "snapshots-fake", "fh.snapshot.fake.v1", "fh.snapshot.names.fake.v1")
        },
    ): AppLaunch? {
        val name = intent.getStringExtra(EXTRA_HUB) ?: return null
        val scenario = Scenario.fromWire(name) ?: run {
            Log.w(TAG, "scenario '$name' is not ported yet: running 'default'")
            Scenario.Default
        }
        if (intent.getStringExtra(EXTRA_FRESH) == "YES") snapshots?.deleteAll()
        val confirm = intent.getStringExtra(EXTRA_CONFIRM)
        val hub = FakeHub(
            scenario = scenario,
            conditions = conditions(intent.getStringExtra(EXTRA_STATE)).copy(
                tabPins = tabPins(intent.getStringExtra(EXTRA_TAB_PINS)),
                confirm = confirm != null,
                fcm = confirm in DebugConfirms.NAMES,
            ),
            latency = latency(intent.getStringExtra(EXTRA_LATENCY)),
            // The iOS launch starts with a fresh step-up.
            stepUpFresh = true,
            livePainter = DemoLivePainter,
        )
        if (intent.getStringExtra(EXTRA_LONG_FORMS) == "YES") addLongForms(hub)
        if (intent.getStringExtra(EXTRA_PEOPLE) == "YES") hub.offerPeoplePages()
        intent.getStringExtra(EXTRA_ELEMENTS)?.let { addElements(hub, it) }
        val asks = confirm?.takeIf { it in DebugConfirms.NAMES && hub.viewerId() != null }?.let { DebugConfirms(hub, it) }
        if (confirm != null && asks == null) addConfirm(hub, confirm)
        intent.getStringExtra(EXTRA_TUNNEL)?.split(',')?.forEach { addTunnel(hub, it) }
        intent.getStringExtra(EXTRA_WORKERS)?.let { addWorkers(hub, it) }
        intent.getStringExtra(EXTRA_SETUP_CODE)?.let { addSetupCode(hub, it) }
        val second = if (intent.getStringExtra(EXTRA_SECOND_HUB) == "YES") FakeHub(Scenario.Member, origin = SECOND_ORIGIN) else null
        val env = FakeAppEnvironment(
            hubs = listOfNotNull(hub, second),
            snapshots = snapshots,
            taps = PushTaps(PushOpener(pushEntries, BuildConfig.APPLICATION_ID), InMemoryPushSeenStore()),
            phone = asks?.phone,
            client = ::LoggedHub,
        )
        // After the environment took both as saved hubs: the record stays, the session goes.
        when (val saved = intent.getStringExtra(EXTRA_SAVED)) {
            null -> Unit
            "signed-out" -> hub.forgetSession()
            "signed-out-second" -> second?.forgetSession()
            else -> Log.w(TAG, "fakeSaved '$saved' is not signed-out or signed-out-second: ignored")
        }
        val afterStart = breakLater(intent, hub, env) ?: asks?.let { it::ask } ?: intent.getStringExtra(EXTRA_LIVE)?.let { openLive(hub, it) }
        return AppLaunch(env, tab(intent.getStringExtra(EXTRA_SCREEN)), afterStart)
    }

    /**
     * `fakeLongForms`: six more text fields on the school module's setup and on its "Portal login" form (`addLongForms` of
     * the iOS launch).
     */
    fun addLongForms(hub: FakeHub) {
        for (n in 1..LONG_FORM_EXTRAS) {
            val label = mapOf("en" to "Extra $n")
            hub.addSetupField("school", "extra$n", label)
            hub.addFormField("school", "portal_login", FormField("extra$n", LocalizedText(label), SetupFieldType.Text))
        }
    }

    /** `fakeWorkers`: sessions on the school module's admin page. */
    private fun addWorkers(hub: FakeHub, name: String) {
        if (name == "running" || name == "empty") {
            hub.offerWorkers(running = name == "running")
        } else {
            Log.w(TAG, "fakeWorkers '$name' is not running or empty: ignored")
        }
    }

    /** `fakeElements`: the browser sample on the school module's tab. */
    private fun addElements(hub: FakeHub, name: String) {
        val sample = FakeHub.ElementsSample.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
        if (sample == null) Log.w(TAG, "fakeElements '$name' is not handoff, running or empty: ignored") else hub.offerTabElements(sample)
    }

    /** `fakeSetupCode`: the linked-device sample, never linked or linked by the n-th read of its waiting step. */
    private fun addSetupCode(hub: FakeHub, name: String) {
        val reads = name.toIntOrNull()
        when {
            name == "never" -> hub.offerSetupCode(SetupCodeLinking.Manual)
            reads != null && reads > 0 -> hub.offerSetupCode(SetupCodeLinking.AfterReads(reads))
            else -> Log.w(TAG, "fakeSetupCode '$name' is not never or a number of reads: ignored")
        }
    }

    /** `fakeTunnel`: a tunnel of its sample's scope. */
    private fun addTunnel(hub: FakeHub, name: String) {
        val sample = FakeTunnelSample.entries.firstOrNull { it.wire == name }
        if (sample == null) Log.w(TAG, "fakeTunnel '$name' is no sample: ignored") else hub.offerTunnel(sample)
    }

    /** `fakeLive`: the script of a live screen of the browser sample, and the viewer on it as a tapped action opens it. */
    private fun openLive(hub: FakeHub, name: String): (suspend (AppModel) -> Unit)? {
        val code = name.substringBefore(' ').toIntOrNull()
        val script = when {
            code != null -> FakeLiveScript.Ends(code, name.substringAfter(' ', ""), afterMs = LIVE_AFTER_MS)
            name == "control" -> FakeLiveScript.Control
            name == "watch" -> FakeLiveScript.Watch()
            name == "handoff" -> FakeLiveScript.Watch(handoffAfterMs = LIVE_AFTER_MS)
            name == "silent" -> FakeLiveScript.Silent
            name == "drops" -> FakeLiveScript.Drops(LIVE_AFTER_MS)
            else -> {
                Log.w(TAG, "fakeLive '$name' is no script: ignored")
                return null
            }
        }
        val session = if (script is FakeLiveScript.Watch) FakeHub.LIVE_WATCH else FakeHub.LIVE_HANDOFF
        hub.setLiveScript(script, session)
        return { model -> model.openLive("school", session, "Browser") }
    }

    /** `fakeConfirm`: a request of the school module waits for the person. */
    private fun addConfirm(hub: FakeHub, kind: String) {
        if (hub.viewerId() == null) {
            Log.w(TAG, "fakeConfirm '$kind': nobody is signed in to ask: ignored")
            return
        }
        when (kind) {
            "banner" -> hub.addConfirm(CONFIRM_ID, "Send the message?", lines = listOf("To: Bella's teacher"))
            "nokeys" -> hub.addConfirm(
                CONFIRM_ID, "Log in to example.com?",
                lines = listOf("Site: https://login.example.com"),
                requires = "device",
                receiver = "Mac (Paseo)" to "YWKM KTLR HZN7 PWC2",
            )
            else -> Log.w(TAG, "fakeConfirm '$kind' is no kind of it: ignored")
        }
    }

    /**
     * `fakeBreak`: after a while the hub (or the network) goes, and later comes back. The shell reads the hub at once
     * after it broke, which is what raises the banner; the banner then follows the retries.
     */
    private fun breakLater(intent: Intent, hub: FakeHub, env: FakeAppEnvironment): (suspend (AppModel) -> Unit)? {
        val kind = intent.getStringExtra(EXTRA_BREAK) ?: return null
        if (kind != "offline" && kind != "unreachable") {
            Log.w(TAG, "fakeBreak '$kind' is not offline or unreachable: ignored")
            return null
        }
        val after = seconds(intent.getStringExtra(EXTRA_BREAK_AFTER)) ?: DEFAULT_BREAK_AFTER_MS
        val heal = seconds(intent.getStringExtra(EXTRA_HEAL_AFTER))
        return { model ->
            delay(after)
            hub.update { if (kind == "offline") it.copy(offline = true) else it.copy(unreachable = true) }
            if (kind == "offline") env.network.set(online = false)
            model.active?.refresh()
            if (heal != null) {
                delay(heal)
                hub.update { it.copy(offline = false, unreachable = false) }
                env.network.set(online = true)
            }
        }
    }

    private fun seconds(value: String?): Long? =
        value?.toDoubleOrNull()?.takeIf { it >= 0 && it.isFinite() }?.let { (it * 1000).toLong() }

    private fun conditions(state: String?): FakeHub.Conditions = when (state) {
        null -> FakeHub.Conditions()
        "offline" -> FakeHub.Conditions(offline = true)
        "unreachable" -> FakeHub.Conditions(unreachable = true)
        else -> {
            Log.w(TAG, "fakeState '$state' is not ported yet: ignored")
            FakeHub.Conditions()
        }
    }

    private fun tabPins(pins: String?): FakeHub.TabPinMode = when (pins) {
        null, "all" -> FakeHub.TabPinMode.StartsOn
        "empty" -> FakeHub.TabPinMode.StartsOff
        "none" -> FakeHub.TabPinMode.Unsupported
        else -> {
            Log.w(TAG, "fakeTabPins '$pins' is not all, empty or none: ignored")
            FakeHub.TabPinMode.StartsOn
        }
    }

    private fun latency(seconds: String?): Duration {
        val value = seconds?.toDoubleOrNull()?.takeIf { it > 0 && it.isFinite() } ?: return Duration.ZERO
        return Duration.ofMillis((value * 1000).toLong())
    }

    /** The fake hub's client: logs the launch's reads as they are sent. */
    private class LoggedHub(private val hub: FakeHub) : HubApi by hub {
        override suspend fun discovery(): DiscoveryFetch {
            Log.i(CALLS_TAG, "discovery")
            return hub.discovery()
        }

        override suspend fun me(): Me {
            Log.i(CALLS_TAG, "me")
            return hub.me()
        }

        override suspend fun account(): Account {
            Log.i(CALLS_TAG, "account")
            return hub.account()
        }
    }

    private fun tab(screen: String?): AppTab? = when (screen) {
        null -> null
        "family", "hub" -> AppTab.Family
        "admin" -> AppTab.Admin
        else -> {
            Log.w(TAG, "screen '$screen' does not exist yet: ignored")
            null
        }
    }
}
