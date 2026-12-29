package familyhub.app.ui.tunnel

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import familyhub.app.DebugLaunch
import familyhub.app.MainActivity
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.TunnelModel
import familyhub.fakehub.FakeHub
import familyhub.hubkit.models.TunnelScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The tunnel's pages in the app's own activity, made again by a rotation. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h2400dp-xhdpi")
class TunnelRotationTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun run(tunnel: String, body: (ActivityScenario<MainActivity>, AppModel, FakeHub) -> Unit) {
        val intent = Intent(context, MainActivity::class.java)
            .putExtra(DebugLaunch.EXTRA_HUB, "default").putExtra(DebugLaunch.EXTRA_TUNNEL, tunnel)
            .putExtra(DebugLaunch.EXTRA_SCREEN, "family")
        ActivityScenario.launch<MainActivity>(intent).use { activity ->
            lateinit var model: AppModel
            activity.onActivity { model = it.app.model }
            compose.settleUntil("the entry row") { compose.shows("tunnel.entry.family") }
            compose.onNodeWithTag("tunnel.entry.family").performScrollTo().performClick()
            compose.settleUntil("the page") { compose.shows("tunnel.status") || compose.shows("tunnel.upload") }
            body(activity, model, (model.env as FakeAppEnvironment).hubs.first())
        }
    }

    @Test
    fun theQuestionBeforeEndingSessionsStaysAndStillWorks() = run("up") { activity, _, fake ->
        compose.onNodeWithTag("tunnel.module.browser").performClick()
        val question = context.resources.getQuantityString(R.plurals.tunnel_confirm_end_title, 2, 2)
        compose.settleUntil("the question") { compose.showsText(question) }

        activity.recreate()

        compose.settleUntil("the question again") { compose.showsText(question) }
        compose.onNodeWithTag("tunnel.confirm").performClick()
        compose.settleUntil("off") { fake.tunnelWrites().isNotEmpty() }
        compose.onNodeWithTag("tunnel.module.browser").assertIsOff()
    }

    @Test
    fun aModulesPageAndTheProfilesStay() = run("up") { activity, _, fake ->
        compose.onNodeWithTag("tunnel.more.browser").performClick()
        compose.settleUntil("the module") { compose.shows("tunnel.override.lan") }
        activity.recreate()
        compose.settleUntil("the module again") { compose.shows("tunnel.override.lan") }
        compose.onNodeWithTag("tunnel.override.lan").performClick()
        compose.settleUntil("the home network") { fake.tunnelState(TunnelScope.Family)!!.modules.first().lan }
        activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }

        compose.settleUntil("the page") { compose.shows("tunnel.profile") }
        compose.onNodeWithTag("tunnel.profile").performClick()
        compose.settleUntil("the profile") { compose.shows("tunnel.remove") }
        compose.onNodeWithTag("tunnel.remove").performClick()
        val remove = context.getString(R.string.tunnel_remove_title)
        compose.settleUntil("the question") { compose.showsText(remove) }
        activity.recreate()
        compose.settleUntil("the question again") { compose.showsText(remove) }
    }

    /** What the hub said of an upload is the hub's model's, not the page's: a rotation keeps it. */
    @Test
    fun theProblemsOfARefusedUploadStay() = run("empty") { activity, model, _ ->
        val card = TunnelModel.of(model.active!!, TunnelScope.Family)
        activity.onActivity { card.upload(FakeHub.BAD_TUNNEL_CONF) }
        compose.settleUntil("the problems") { compose.shows("tunnel.problems") }

        activity.recreate()

        compose.settleUntil("the problems again") { compose.shows("tunnel.problems") }
        assertSame(card, TunnelModel.of(model.active!!, TunnelScope.Family))
        assertEquals(3, card.problems?.size)
        assertTrue(compose.shows("tunnel.upload"))
    }
}
