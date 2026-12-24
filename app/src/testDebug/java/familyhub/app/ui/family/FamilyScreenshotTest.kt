package familyhub.app.ui.family

import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.model.ActiveHub
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.FamilyModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.icons.PeoplePalette
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/**
 * F1 in its three states: loading (the people not read yet), data (the owner, then a member) and the people read
 * failing. The clock is fixed, so the dates of the rows are the same on every run.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h1600dp-xhdpi")
class FamilyScreenshotTest {
    private val scope = MainScope()
    private val clock = Instant.parse("2026-12-12T12:00:00Z")

    /** A build with both pages, and a version the next release does not change. */
    private val about = About("1.0.0 (7)", "https://example.org/privacy/", "https://example.org/support/")

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun loading() = capture("family_loading", darkTheme = false) { _, _ -> }

    @Test
    fun data() = capture("family_data", darkTheme = false) { _, family -> runBlocking { family.load() } }

    @Test
    fun dataDark() = capture("family_data_dark", darkTheme = true) { _, family -> runBlocking { family.load() } }

    @Test
    fun member() = capture("family_member", darkTheme = false, scenario = Scenario.Member) { _, family ->
        runBlocking { family.load() }
    }

    @Test
    fun error() = capture("family_error", darkTheme = false) { fake, family ->
        fake.setConditions(FakeHub.Conditions(unreachable = true))
        runBlocking { family.load() }
    }

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun arabic() = capture("family_arabic", darkTheme = false) { _, family -> runBlocking { family.load() } }

    @Test
    @Config(qualifiers = "+h2900dp", fontScale = 2f)
    fun largeType() = capture("family_large_type", darkTheme = false) { _, family -> runBlocking { family.load() } }

    /** The person's page takes the hub's colour: Bob joined second, so teal, not the colour of their id. */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun person() {
        val (_, hub) = signedIn(Scenario.Default)
        val family = FamilyModel(hub)
        runBlocking { family.load() }
        captureRoboImage("src/testDebug/screenshots/family_person.png") {
            FamilyHubTheme(darkTheme = false) {
                Surface(Modifier.fillMaxSize()) { PersonScreen(family, "per_bob", "Боб", openRecovery = {}, close = {}) }
            }
        }
    }

    /** All eight people's colours with their white initials, the light theme above the dark one. */
    @Test
    @Config(qualifiers = "w360dp-h120dp-xhdpi")
    fun avatars() = captureRoboImage("src/testDebug/screenshots/family_avatars.png") {
        Column {
            for (darkTheme in listOf(false, true)) {
                FamilyHubTheme(darkTheme = darkTheme) {
                    Surface(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PeoplePalette.entries.indices.forEach { AvatarTile("p$it", "Ann Bo", colorIndex = it) }
                        }
                    }
                }
            }
        }
    }

    private fun signedIn(scenario: Scenario): Pair<FakeHub, ActiveHub> {
        val fake = FakeHub(scenario, now = { clock })
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
        model.start()
        shadowOf(Looper.getMainLooper()).idle()
        return fake to model.active!!
    }

    private fun capture(
        name: String,
        darkTheme: Boolean,
        scenario: Scenario = Scenario.Default,
        prepare: (FakeHub, FamilyModel) -> Unit,
    ) {
        val (fake, hub) = signedIn(scenario)
        val family = FamilyModel(hub)
        prepare(fake, family)
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = darkTheme) {
                Surface(Modifier.fillMaxSize()) { FamilyScreen(hub, family, now = clock, open = {}, about = about) }
            }
        }
    }
}
