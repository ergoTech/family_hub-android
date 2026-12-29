package familyhub.app.scenarios

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToString
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import familyhub.app.DebugLaunch
import familyhub.app.MainActivity
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.fakehub.FakeHub
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import java.util.Locale

/**
 * The app itself on a device: [MainActivity] started by the debug launch's extras on `FakeHub`
 * (`fh:ios/FamilyHubUITests/UITestLaunch.swift`, family-hub v1.16.0). The Robolectric tests draw the same screens on a
 * JVM; here run the activity, its windows, the system's keyboard and the snapshots under Keystore keys.
 *
 * What the hub received is read from the fake hub itself: the test runs in the app's process, so iOS's `-fakeTabLog`
 * file is not needed.
 */
abstract class AppScenario {
    @get:Rule
    val compose = createEmptyComposeRule()

    protected val instrumentation = InstrumentationRegistry.getInstrumentation()!!
    private val context: Context = instrumentation.targetContext
    private var activity: ActivityScenario<MainActivity>? = null

    protected lateinit var model: AppModel
        private set

    /** The fake hub of the launch, the first one with `fakeSecondHub`. */
    protected lateinit var hub: FakeHub
        private set

    private var keyboardSetting: String? = null

    /**
     * Wakes the device and has its keyboard shown on the screen: an emulator may have a hardware keyboard, which hides
     * that one unless this setting says otherwise.
     */
    @Before
    fun prepareTheDevice() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        keyboardSetting = shell("settings get secure $SHOW_IME").trim()
        shell("settings put secure $SHOW_IME 1")
    }

    @After
    fun closeTheApp() {
        try {
            activity?.close()
        } finally {
            keyboardSetting?.let { before ->
                shell(if (before == "null") "settings delete secure $SHOW_IME" else "settings put secure $SHOW_IME $before")
            }
        }
    }

    /** Starts the app with these extras, on [scenario] and without the snapshots of the scenario before. */
    protected fun launch(vararg extras: Pair<String, String>, scenario: String = "default") {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(DebugLaunch.EXTRA_HUB, scenario)
            .putExtra(DebugLaunch.EXTRA_FRESH, "YES")
        extras.forEach { (key, value) -> intent.putExtra(key, value) }
        val started = ActivityScenario.launch<MainActivity>(intent)
        activity = started
        started.onActivity { model = it.app.model }
        hub = (model.env as FakeAppEnvironment).hubs.first()
    }

    /** Turns the app (`ActivityInfo.SCREEN_ORIENTATION_*`): the activity is made again. */
    protected fun rotate(orientation: Int) {
        activity!!.onActivity { it.requestedOrientation = orientation }
        instrumentation.waitForIdleSync()
    }

    /** The app is still in front: it neither ended nor opened another app over itself. */
    protected fun assertInFront() = assertEquals(Lifecycle.State.RESUMED, activity!!.state)

    // Words

    protected fun text(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)

    /** The name of a service as its card shows it. */
    protected fun serviceName(id: String): String =
        runBlocking { hub.account() }.modules.first { it.id == id }.displayName(Locale.getDefault().toLanguageTag())

    // Finding

    protected fun tab(label: String): SemanticsMatcher =
        SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and hasText(label)

    /** A button, a row or a menu's item with these words. */
    protected fun button(label: String): SemanticsMatcher = hasText(label) and hasClickAction()

    /** The row of a service: its words anywhere but on the tab bar, where a module's tab reads the same. */
    protected fun row(label: String): SemanticsMatcher =
        hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab).not()

    /** The title of the page in front. */
    protected fun title(label: String): SemanticsMatcher = hasText(label) and isHeading()

    protected fun exists(matcher: SemanticsMatcher): Boolean =
        compose.onAllNodes(matcher).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    /** Waits until the node is there, and returns it. */
    protected fun shown(matcher: SemanticsMatcher, why: String = "shows"): SemanticsNodeInteraction {
        waitFor("${matcher.description}: $why") { exists(matcher) }
        return compose.onNode(matcher)
    }

    protected fun shown(words: String, why: String = "shows"): SemanticsNodeInteraction = shown(hasText(words), why)

    protected fun waitUntilGone(matcher: SemanticsMatcher, why: String = "is gone") =
        waitFor("${matcher.description}: $why") { !exists(matcher) }

    /** Waits for [condition] and fails with what was on screen when it never came. */
    protected fun waitFor(what: String, condition: () -> Boolean) {
        try {
            compose.waitUntil(timeoutMillis = TIMEOUT_MS, condition = condition)
        } catch (e: Throwable) {
            val roots = compose.onAllNodes(isRoot())
            val screen = roots.fetchSemanticsNodes(atLeastOneRootRequired = false).indices
                .joinToString("\n") { roots[it].printToString(maxDepth = 40) }
            throw AssertionError("$what: not within $TIMEOUT_MS ms. On screen:\n$screen", e)
        }
    }

    // Touching

    /** Waits for the node, brings it into view where it is in a list, and taps it. */
    protected fun tap(matcher: SemanticsMatcher) {
        shown(matcher)
        if (exists(matcher and hasAnyAncestor(hasScrollAction()))) compose.onNode(matcher).performScrollTo()
        compose.onNode(matcher).assertIsDisplayed().performClick()
        compose.waitForIdle()
    }

    protected fun tap(words: String) = tap(button(words))

    /**
     * Lets the app run for a while (animations, a question that would close by itself, a second request): the test holds
     * Compose's clock, the rest of the app runs on the real one.
     */
    protected fun letRun(millis: Long) {
        val end = SystemClock.uptimeMillis() + millis
        while (SystemClock.uptimeMillis() < end) {
            compose.mainClock.advanceTimeBy(STEP_MS)
            compose.waitForIdle()
            Thread.sleep(STEP_MS)
        }
    }

    /** Services, then the page of this service (`-servicesOpen` on iOS). */
    protected fun openService(id: String) {
        tap(tab(text(R.string.tab_connect)))
        tap(row(serviceName(id)) and hasClickAction())
        shown(text(R.string.ios_services_connect_title), "the service's page is open")
    }

    // The system

    /** Runs a shell command as adb would, and waits until it ended. */
    protected fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .use { it.readBytes().decodeToString() }

    /** Where the system's keyboard is on the screen; null while it is down. Asked of the system, not of the app's insets. */
    protected fun keyboard(): Rect? {
        val automation = instrumentation.uiAutomation
        val info = automation.serviceInfo
        if (info.flags and AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS == 0) {
            info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            automation.serviceInfo = info
        }
        return automation.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            ?.let { window -> Rect().also(window::getBoundsInScreen) }
            ?.takeIf { !it.isEmpty }
    }

    protected companion object {
        /** Long enough for a slow emulator of a CI machine. */
        const val TIMEOUT_MS = 20_000L
        private const val STEP_MS = 50L
        private const val SHOW_IME = "show_ime_with_hard_keyboard"
    }
}
