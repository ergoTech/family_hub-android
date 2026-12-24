package familyhub.app.ui.services

import android.content.Context
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.models.AccountConnection
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * What the page takes for the person's return from an assistant, on a real activity: the app left and in front again,
 * once. Another page of the app in between is not that, and does not use the return up.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1800dp-xhdpi")
class AssistantReturnTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val fake = FakeHub(stepUpFresh = true)
    private val api = CountingApi(fake)

    @After
    fun tearDown() = scope.cancel()

    /** Counts the reads of the connections. */
    private class CountingApi(private val fake: FakeHub) : HubApi by fake {
        @Volatile
        var reads = 0

        override suspend fun connections(): List<AccountConnection> {
            reads += 1
            return fake.connections()
        }
    }

    private fun text(@StringRes id: Int) = context.getString(id)

    private fun settle() {
        repeat(10) {
            compose.waitForIdle()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun tap(@StringRes label: Int) {
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(text(label)) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        val node = compose.onNode(hasText(text(label)) and hasClickAction())
        try {
            node.performScrollTo()
        } catch (_: AssertionError) {
        }
        node.performClick()
        settle()
    }

    private fun leaveTheAppAndReturn() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        settle()
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        settle()
    }

    /** The page of the "all in one" connector, whose ChatGPT sheet was opened and closed. */
    private fun closeTheSheet() {
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }, client = { api }), scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        settle()
        tap(R.string.tab_connect)
        tap(R.string.ios_bundle_title)
        tap(R.string.ios_services_connect_title)
        tap(R.string.connect_chatgpt)
        compose.onNode(hasTextExactly(text(R.string.common_done)) and hasClickAction()).performClick()
        settle()
    }

    @Test
    fun theConnectionsAreReadOnceWhenThePersonComesBack() {
        closeTheSheet()
        val before = api.reads

        leaveTheAppAndReturn()
        assertEquals("back from the computer", before + 1, api.reads)

        leaveTheAppAndReturn()
        assertEquals("only once", before + 1, api.reads)
    }

    @Test
    fun anotherPageInBetweenDoesNotUseTheReturnUp() {
        closeTheSheet()
        // To another tab and back: the page is paused and shown again, the app is not left.
        tap(R.string.tab_account)
        tap(R.string.tab_connect)
        val before = api.reads

        leaveTheAppAndReturn()
        assertEquals(before + 1, api.reads)
    }
}
