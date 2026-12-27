package familyhub.app.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.ui.family.AppLanguage
import familyhub.fakehub.DemoWords
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * The demo's model for the screens under it, null outside the demo: what would leave the app (a link, a share) is
 * explained instead there.
 */
val LocalDemo = staticCompositionLocalOf<AppModel?> { null }

/** How long the demo's note stays (`explainDemo`'s four seconds on iOS). */
private const val NOTE_MS = 4_000L

/**
 * The sample family's words in the language of [context] (`DemoContent.xcstrings`, generated into
 * the `demo_content.json` of each `raw` folder): looked up by their English text; a word without a translation stays English.
 * The browser module is this app's own: its words are in `demo_browser.json`, written by hand (its tab's are the ones of
 * devXpro/browser v1.5.0, `internal/i18n`).
 */
fun demoWords(context: Context): DemoWords {
    val words = listOf(R.raw.demo_browser, R.raw.demo_content).fold(emptyMap<String, String>()) { words, file ->
        val json = JSONObject(context.resources.openRawResource(file).bufferedReader().use { it.readText() })
        words + json.keys().asSequence().associateWith(json::getString)
    }
    // The dates' language is the one the texts resolved to, not the device's first one (it may be one the app lacks).
    val locale = AppLanguage.resolve(AppLanguage.tags(context), context.resources.configuration.locales)
    return DemoWords(translate = { words[it] ?: it }, locale = locale)
}

/**
 * The demo's screens (`DemoRoot` and `DemoBadge` of `fh:ios/FamilyHub/UI/Demo/DemoViews.swift`): [content] under a
 * strip that says this is the demo and leads out of it. Android: one strip over every screen instead of iOS's badge in
 * each top bar.
 */
@Composable
fun DemoFrame(demo: AppModel, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(topInsets().only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(start = 16.dp, end = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                    Text(stringResource(R.string.demo_badge_label), style = MaterialTheme.typography.labelLarge)
                    Text(stringResource(R.string.demo_note), style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = demo::exitDemo) { Text(stringResource(R.string.demo_leave)) }
            }
        }
        // The strip took the top of the screen: the screens under it must not leave room for the status bar again.
        Box(Modifier.weight(1f).consumeWindowInsets(topInsets().only(WindowInsetsSides.Top))) {
            content()
            demo.demoNote?.let { note ->
                LaunchedEffect(note) {
                    delay(NOTE_MS)
                    demo.consumeDemoNote(note)
                }
                Snackbar(
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(16.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                ) { Text(stringResource(note)) }
            }
        }
    }
}

@Composable
private fun topInsets(): WindowInsets = WindowInsets.statusBars.union(WindowInsets.displayCutout)
