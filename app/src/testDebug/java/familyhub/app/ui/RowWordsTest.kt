package familyhub.app.ui

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.ServicesModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.family.Chevron
import familyhub.app.ui.onboarding.HubRow
import familyhub.app.ui.services.ServiceScreen
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.ModuleAccess
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a narrow phone does to the words of a row, measured with the real fonts: Robolectric's own text has no true width. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h1600dp-xhdpi")
class RowWordsTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = scope.cancel()

    private val languages = listOf("en", "uk", "de", "pl", "es", "fr", "it", "pt-BR", "nl", "tr", "ar", "zh-Hans", "zh-Hant")

    private fun configuration(language: String, fontScale: Float) = Configuration(context.resources.configuration).apply {
        setLocales(LocaleList.forLanguageTags(language))
        this.fontScale = fontScale
    }

    private fun layout(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNode(hasTextExactly(text), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single()
    }

    /** A line ends between two letters of one word. Chinese may break anywhere; there a title has at most two lines. */
    private fun TextLayoutResult.breaksAWord(language: String): Boolean {
        if (language.startsWith("zh")) return lineCount > 2
        val text = layoutInput.text.text
        return (0 until lineCount - 1).any { line -> getLineEnd(line).let { text[it - 1].isLetter() && text[it].isLetter() } }
    }

    /** The state of the setup and the people who can use a service are long in some languages and families. */
    @Test
    fun theTitlesOfAServicesRowsStayWhole() {
        val fake = FakeHub(Scenario.Trouble, stepUpFresh = true)
        val client = object : HubApi by fake {
            override suspend fun account(): Account =
                fake.account().let { a -> a.copy(members = a.members.map { if (it.you) it else it.copy(name = "Christopher Alexander") }) }
        }
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }, client = { client }), scope)
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        val services = ServicesModel(model.active!!)
        runBlocking {
            fake.setModuleAccess("school", ModuleAccess.selected(listOf("per_bob")))
            services.load()
        }
        var shown by mutableStateOf("en" to 1f)
        compose.setContent {
            val (language, fontScale) = shown
            val configuration = configuration(language, fontScale)
            CompositionLocalProvider(
                LocalConfiguration provides configuration,
                LocalContext provides context.createConfigurationContext(configuration),
                LocalDensity provides Density(LocalDensity.current.density, fontScale),
            ) {
                key(shown) {
                    FamilyHubTheme(darkTheme = false) {
                        Surface { ServiceScreen(model.active!!, services, id = "school", openScreen = {}, home = {}, back = {}) }
                    }
                }
            }
        }
        val broken = mutableListOf<String>()
        for (language in languages) {
            for (fontScale in listOf(1f, 1.15f, 1.3f)) {
                shown = language to fontScale
                compose.waitForIdle()
                val words = context.createConfigurationContext(configuration(language, fontScale))
                compose.onAllNodesWithText(words.getString(R.string.connect_setup_needed), useUnmergedTree = true).onLast().assertExists()
                for (title in listOf(R.string.connect_setup, R.string.access_title).map(words::getString)) {
                    if (layout(title).breaksAWord(language)) broken += "$language at $fontScale: $title"
                }
            }
        }
        assertEquals(emptyList<String>(), broken)
    }

    /** Cut in silence, «https://familyhub.kovalenko.org.ua» read as another address. */
    @Test
    fun aLongAddressOfAHubIsShownWhole() {
        val origin = "https://familyhub.kovalenko.org.ua"
        compose.setContent {
            FamilyHubTheme(darkTheme = false) {
                Surface(Modifier.fillMaxWidth()) { HubRow(name = "Family Hub", origin = origin, trailing = { Chevron() }) }
            }
        }
        val shown = layout(origin)
        assertFalse(shown.hasVisualOverflow)
        assertEquals(origin.length, shown.getLineEnd(shown.lineCount - 1, visibleEnd = true))
    }
}
