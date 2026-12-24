package familyhub.app.ui.admin

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import familyhub.app.R
import familyhub.app.theme.FamilyHubTheme
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What lies over an administrator's page, at font scale 2.0: the question before a revocation and a log entry. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp-xhdpi", fontScale = 2f)
class AdminDialogScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val timeZone = FixedTimeZone()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun revokeQuestion() {
        show(AdminPage.Family)
        compose.onNodeWithContentDescription(context.getString(R.string.recovery_revoke_label, "Marek")).performClick()
        capture("admin_family_revoke_large_type")
    }

    @Test
    fun logEntry() {
        show(AdminPage.HubLog)
        compose.onNodeWithText(context.getString(R.string.audit_action_account_create)).performClick()
        capture("admin_hub_log_entry_large_type")
    }

    private fun show(page: AdminPage) {
        val drawn = drawnPage(page, scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { Surface(Modifier.fillMaxSize()) { drawn.content() } } }
        compose.waitForIdle()
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        captureScreenRoboImage("src/testDebug/screenshots/$name.png")
    }
}
