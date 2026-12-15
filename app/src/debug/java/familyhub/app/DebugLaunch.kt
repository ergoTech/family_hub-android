package familyhub.app

import android.content.Intent
import android.util.Log
import familyhub.app.model.AppModel
import familyhub.app.model.AppTab
import familyhub.app.model.FakeAppEnvironment
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import kotlinx.coroutines.delay
import java.time.Duration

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
 * - `fakeState offline|unreachable`: the hub's global state.
 * - `fakeBreak offline|unreachable`, with `fakeBreakAfter <seconds>` (default 4) and `fakeHealAfter <seconds>` (default
 *   never): the hub (or the network) goes after the tabs showed, and later comes back; the banners of G2 and G3.
 * - `fakeLatency <seconds>`: every fake answer waits (loading states).
 * - `screen family|hub|admin`: opens that tab once the hub has answered (`hub` is the Family tab's S1 on iOS).
 *
 * The extras of the iOS launch whose screens do not exist yet (`fakeLink`, `fakeConnect`, `fakeSecondHub`, `fakePush`,
 * the other `fakeState`s and `screen`s, ...) join with those screens.
 */
object DebugLaunch {
    const val EXTRA_HUB = "fakeHub"
    const val EXTRA_STATE = "fakeState"
    const val EXTRA_SCREEN = "screen"
    const val EXTRA_LATENCY = "fakeLatency"
    const val EXTRA_BREAK = "fakeBreak"
    const val EXTRA_BREAK_AFTER = "fakeBreakAfter"
    const val EXTRA_HEAL_AFTER = "fakeHealAfter"

    private const val TAG = "DebugLaunch"
    private const val DEFAULT_BREAK_AFTER_MS = 4_000L

    /** The launch the intent asks for, or null without `fakeHub`. */
    fun from(intent: Intent): AppLaunch? {
        val name = intent.getStringExtra(EXTRA_HUB) ?: return null
        val scenario = Scenario.fromWire(name) ?: run {
            Log.w(TAG, "scenario '$name' is not ported yet: running 'default'")
            Scenario.Default
        }
        val hub = FakeHub(
            scenario = scenario,
            conditions = conditions(intent.getStringExtra(EXTRA_STATE)),
            latency = latency(intent.getStringExtra(EXTRA_LATENCY)),
            // The iOS launch starts with a fresh step-up.
            stepUpFresh = true,
        )
        val env = FakeAppEnvironment(hub)
        return AppLaunch(env, tab(intent.getStringExtra(EXTRA_SCREEN)), breakLater(intent, hub, env))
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

    private fun latency(seconds: String?): Duration {
        val value = seconds?.toDoubleOrNull()?.takeIf { it > 0 && it.isFinite() } ?: return Duration.ZERO
        return Duration.ofMillis((value * 1000).toLong())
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
