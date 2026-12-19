package familyhub.app.ui.shell

import android.content.Context
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.ScriptedEnvironment
import familyhub.app.model.ScriptedHub
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.app.ui.CONFIRM_BANNER_TAG
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.confirm.PendingConfirm
import familyhub.hubkit.discovery.DiscoveryFetch
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/**
 * The banner over the tabs and the reads behind it (`ConfirmBanner`, `fh:ios/FamilyHub/Confirm/ConfirmViews.swift:5-55`,
 * family-hub v1.11.0): shown with the newest open confirmation, read again every 20 s while the app is in front, and
 * not at all once it is stopped.
 */
@RunWith(RobolectricTestRunner::class)
class ConfirmBannerTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val scope = MainScope()
    private val fake = FakeHub(conditions = FakeHub.Conditions(confirm = true))
    private val api = CountingApi(fake)

    @After
    fun tearDown() = scope.cancel()

    /** [fake] as the app's client: counts the reads of the list. */
    private class CountingApi(private val fake: FakeHub) : HubApi by fake {
        @Volatile
        var reads = 0

        override suspend fun pendingConfirms(): List<PendingConfirm> {
            reads += 1
            return fake.pendingConfirms()
        }
    }

    @Test
    fun theBannerNamesTheNewestConfirmation() {
        fake.addConfirm("cf_1", "Old request", moduleName = "Mail · mail", moduleId = "mail")
        fake.addConfirm("cf_2", "Share the school login", moduleName = "School diary", moduleId = "school")

        show()

        compose.onNodeWithText(text(R.string.confirm_banner)).assertExists()
        // The label is the module's name followed by its id.
        compose.onNodeWithText("School diary · school: Share the school login").assertExists()
        compose.onAllNodesWithText("Old request", substring = true).assertCountEquals(0)
        // One more waits: the count of the others.
        compose.onNodeWithText("+1").assertExists()
    }

    @Test
    fun aSingleConfirmationHasNoCount() {
        fake.addConfirm("cf_1", "Only one")

        show()

        compose.onNodeWithTag(CONFIRM_BANNER_TAG).assertExists()
        compose.onAllNodesWithText("+", substring = true).assertCountEquals(0)
    }

    @Test
    fun withoutConfirmationsThereIsNoBanner() {
        show()

        compose.onAllNodesWithTag(CONFIRM_BANNER_TAG).assertCountEquals(0)
        assertEquals("the hub was asked once", 1, api.reads)
    }

    @Test
    fun aConfirmationThatArrivesIsShownOnTheNextRead() {
        show()
        compose.onAllNodesWithTag(CONFIRM_BANNER_TAG).assertCountEquals(0)

        fake.addConfirm("cf_1", "Late")
        pass(20)

        compose.onNodeWithTag(CONFIRM_BANNER_TAG).assertExists()
    }

    @Test
    fun aConfirmationPastItsExpiryShowsNoBanner() {
        fake.addConfirm("cf_1", "Short", expiresIn = Duration.ofSeconds(-5))
        show()
        // The hub still lists it for its 15 s of grace, the app does not show it.
        compose.onAllNodesWithTag(CONFIRM_BANNER_TAG).assertCountEquals(0)
        assertEquals(1, api.reads)
    }

    // The polling

    @Test
    fun theListIsReadAtOnceAndThenEvery20Seconds() {
        show()
        assertEquals(1, api.reads)

        pass(19)
        assertEquals(1, api.reads)
        pass(1)
        assertEquals(2, api.reads)
        pass(20)
        assertEquals(3, api.reads)
    }

    /** The criterion: the reads stop on `ON_STOP`, and start again at once on `ON_START`. */
    @Test
    fun thePollingStopsOnStopAndStartsAgainOnStart() {
        show()
        pass(20)
        assertEquals(2, api.reads)

        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitForIdle()
        pass(120)
        assertEquals("not one read while the app is stopped", 2, api.reads)

        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        pass(0)
        assertEquals("one at once on the way back", 3, api.reads)
        pass(20)
        assertEquals(4, api.reads)
    }

    @Test
    fun aHubThatDoesNotSendConfirmationsIsNeverAsked() {
        val old = FakeHub(conditions = FakeHub.Conditions(confirm = false))
        val oldApi = CountingApi(old)

        show(ScriptedHub(api = oldApi, document = document(old)))
        pass(60)

        assertEquals(0, oldApi.reads)
        compose.onAllNodesWithTag(CONFIRM_BANNER_TAG).assertCountEquals(0)
    }

    private fun document(hub: FakeHub) = runBlocking { (hub.discovery() as DiscoveryFetch.Document).document }

    private fun show(hub: ScriptedHub = ScriptedHub(api = api, document = document(fake))): AppModel {
        val model = AppModel(ScriptedEnvironment(hub), scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        pass(0)
        return model
    }

    /** Lets [seconds] go by on the app's clock, and the frames that follow. */
    private fun pass(seconds: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))
        compose.waitForIdle()
    }

    private fun text(id: Int) = ApplicationProvider.getApplicationContext<Context>().getString(id)
}
