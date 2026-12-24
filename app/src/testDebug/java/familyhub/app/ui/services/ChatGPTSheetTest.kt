package familyhub.app.ui.services

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.ChatGPTSheetModel
import familyhub.app.theme.FamilyHubTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What ChatGPT's sheet holds, measured with the real fonts: Robolectric's own text has no true width. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h900dp-xhdpi")
class ChatGPTSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val languages = listOf("en", "uk", "de", "pl", "es", "fr", "it", "pt-BR", "nl", "tr", "ar", "zh-Hans", "zh-Hant")

    private fun configuration(language: String, fontScale: Float) = Configuration(context.resources.configuration).apply {
        setLocales(LocaleList.forLanguageTags(language))
        this.fontScale = fontScale
    }

    /**
     * On a narrow phone, at the default text size and larger: where the words do not fit side by side, the two buttons
     * stand one under the other.
     */
    @Test
    fun theButtonsWordsStayOnOneLineInEveryLanguage() {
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
                    val sheet = ChatGPTSheetModel("https://hub.example.org/mcp/school") {}
                    FamilyHubTheme(darkTheme = false) { Surface { ChatGPTSteps(sheet, close = {}) } }
                }
            }
        }
        val broken = mutableListOf<String>()
        for (language in languages) {
            for (fontScale in listOf(1f, 1.3f)) {
                shown = language to fontScale
                compose.waitForIdle()
                val words = context.createConfigurationContext(configuration(language, fontScale))
                fun check(label: String) {
                    val results = mutableListOf<TextLayoutResult>()
                    compose.onNode(hasTextExactly(label), useUnmergedTree = true)
                        .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                    if (results.single().lineCount != 1) broken += "$language at $fontScale: $label"
                }
                check(words.getString(R.string.common_copy))
                check(words.getString(R.string.connect_chatgpt_sheet_share))
                compose.onNode(hasText(words.getString(R.string.common_copy)) and hasClickAction()).performScrollTo().performClick()
                compose.mainClock.advanceTimeByFrame()
                check(words.getString(R.string.common_copied))
            }
        }
        assertEquals(emptyList<String>(), broken)
    }
}
