package familyhub.app.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppEnvironment
import familyhub.app.model.AppModel
import familyhub.app.model.Connection
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.FakeHubData
import familyhub.app.model.HubConnector
import familyhub.app.model.HubProblem
import familyhub.app.model.HubState
import familyhub.app.model.SavedHub
import familyhub.app.theme.FamilyHubTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The root by the active hub's state, on fake hubs. */
@RunWith(RobolectricTestRunner::class)
class AppRootTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun noSavedHubShowsTheNoHubScreen() {
        val model = show(FakeAppEnvironment())

        assertNull(model.active)
        compose.onNodeWithText(text(R.string.ios_placeholder_text)).assertExists()
    }

    @Test
    fun aHubStartsBeforeItConnects() {
        val model = AppModel(FakeAppEnvironment(FakeHubData()), scope)

        assertEquals(HubState.Starting, model.active?.state)
    }

    @Test
    fun aHubIsConnectingUntilItAnswers() {
        val hub = FakeHubData()
        val answer = CompletableDeferred<Connection>()
        val env = object : AppEnvironment by FakeAppEnvironment(hub) {
            override val connector = object : HubConnector {
                override suspend fun connect(hub: SavedHub) = answer.await()
            }
        }
        val model = show(env)

        assertEquals(HubState.Connecting, model.active?.state)
        compose.onNodeWithText(text(R.string.ios_link_hub, hub.saved.origin)).assertExists()

        answer.complete(Connection.SignedOut)
        compose.waitForIdle()

        assertEquals(HubState.SignedOut(expired = false), model.active?.state)
    }

    @Test
    fun aConnectorThatThrowsIsAProblem() {
        val env = object : AppEnvironment by FakeAppEnvironment(FakeHubData()) {
            override val connector = object : HubConnector {
                override suspend fun connect(hub: SavedHub): Connection = throw IllegalStateException("broken")
            }
        }
        val model = show(env)

        assertEquals(HubState.Problem(HubProblem.Unreachable), model.active?.state)
    }

    @Test
    fun aSignedInPersonGetsTheTabs() {
        val model = show(FakeAppEnvironment(FakeHubData()))

        assertEquals(HubState.Ready, model.active?.state)
        compose.onNodeWithText(text(R.string.tab_connect)).assertExists()
    }

    @Test
    fun noSessionIsSignedOut() {
        val model = show(FakeAppEnvironment(FakeHubData(signedIn = false)))

        assertEquals(HubState.SignedOut(expired = false), model.active?.state)
        compose.onNodeWithText(text(R.string.tab_connect)).assertDoesNotExist()
    }

    @Test
    fun aHubThatDoesNotAnswerIsAProblemUntilItDoes() {
        val hub = FakeHubData(problem = HubProblem.Unreachable)
        val model = show(FakeAppEnvironment(hub))

        assertEquals(HubState.Problem(HubProblem.Unreachable), model.active?.state)
        compose.onNodeWithText(text(R.string.offline_title)).assertExists()
        compose.onNodeWithText(text(R.string.ios_link_hub, hub.saved.origin)).assertExists()

        hub.problem = null
        compose.onNodeWithText(text(R.string.offline_retry)).performClick()
        compose.waitForIdle()

        assertEquals(HubState.Ready, model.active?.state)
        compose.onNodeWithText(text(R.string.tab_connect)).assertExists()
    }

    @Test
    fun aHubTheAppDoesNotHoldDoesNotAnswer() {
        val stranger = FakeHubData(origin = "https://other.example.org")
        val env = object : AppEnvironment by FakeAppEnvironment() {
            override fun savedHubs() = listOf(stranger.saved)
        }
        val model = show(env)

        assertEquals(HubState.Problem(HubProblem.Unreachable), model.active?.state)
    }

    @Test
    fun aRefusedHubIsAProblem() {
        val model = show(FakeAppEnvironment(FakeHubData(problem = HubProblem.Blocked)))

        assertEquals(HubState.Problem(HubProblem.Blocked), model.active?.state)
        compose.onNodeWithText(text(R.string.offline_retry)).assertExists()
    }

    private fun show(env: AppEnvironment): AppModel {
        val model = AppModel(env, scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        return model
    }

    private fun text(@StringRes id: Int, vararg args: Any) =
        ApplicationProvider.getApplicationContext<Context>().getString(id, *args)
}
