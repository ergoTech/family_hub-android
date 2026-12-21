package familyhub.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.model.ConfirmSheetModel
import familyhub.app.model.FamilyApp
import familyhub.app.theme.FamilyHubTheme
import familyhub.fakehub.FakeHub
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/** The confirmation's sheet: the request, one only the iPhone approves, large type, right to left, and how it ends. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h720dp-xhdpi")
class ConfirmSheetScreenshotTest {
    private val app = FamilyApp.make(stepUpFresh = true, conditions = FakeHub.Conditions(confirm = true))

    @After
    fun tearDown() = app.close()

    @Test
    fun requestLight() = capture("confirm_sheet_light", sheet())

    @Test
    fun requestDark() = capture("confirm_sheet_dark", sheet(), darkTheme = true)

    @Test
    fun iphoneOnly() = capture("confirm_sheet_iphone_only", sheet(iphoneOnly = true))

    /** The longest code there is stays on one line, on a narrow screen that is tall enough to show it. */
    @Test
    @Config(qualifiers = "+w320dp-h1100dp", fontScale = 2f)
    fun largeType() = capture("confirm_sheet_large_type", sheet(code = "W8M4Q2ZK", secondsLeft = 9))

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun arabic() = capture("confirm_sheet_arabic", sheet(iphoneOnly = true))

    @Test
    fun approved() = capture("confirm_sheet_approved", sheet().also { runBlocking { it.approve() } })

    @Test
    fun decidedElsewhere() {
        val sheet = sheet()
        app.fake.settleConfirm("cf_1", "denied")
        runBlocking { sheet.approve() }
        capture("confirm_sheet_decided", sheet)
    }

    @Test
    fun notSent() {
        val sheet = sheet()
        app.fake.update { it.copy(unreachable = true) }
        runBlocking { sheet.approve() }
        capture("confirm_sheet_not_sent", sheet)
    }

    private fun sheet(iphoneOnly: Boolean = false, code: String = "4821", secondsLeft: Long = 102): ConfirmSheetModel {
        app.fake.addConfirm(
            "cf_1", "Log in to example.com?", moduleId = "vault", moduleName = "Vault",
            lines = listOf("Site: https://login.example.com", "Asked by Zoë's agent"), code = code,
            requires = if (iphoneOnly) "device" else "any",
            receiver = if (iphoneOnly) "Mac (Paseo)" to "YWKM KTLR HZN7 PWC2" else null,
            expiresIn = Duration.ofMinutes(10),
        )
        val request = runBlocking { app.fake.pendingConfirms().single() }
        val now = request.expires!!.minusSeconds(secondsLeft)
        return ConfirmSheetModel(request, app.hub, { now }) {}
    }

    private fun capture(name: String, sheet: ConfirmSheetModel, darkTheme: Boolean = false) {
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = darkTheme) {
                Surface(Modifier.fillMaxWidth()) { ConfirmSheetContent(sheet, launch = {}, close = {}) }
            }
        }
    }
}
