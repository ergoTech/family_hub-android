package familyhub.app.ui.admin

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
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

/**
 * The administrator's pages at font scale 2.0 and right to left. The root has its own two in `AdminScreenshotTest`. The
 * large pages are a phone's width and taller, so the whole page is on the picture.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp-xhdpi")
class AdminAdaptiveScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val timeZone = FixedTimeZone()

    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    @Test
    @Config(qualifiers = "+h2000dp", fontScale = 2f)
    fun alertsLargeType() = capture(AdminPage.Alerts, "admin_alerts_large_type")

    @Test
    @Config(qualifiers = "+ar-ldrtl-h1200dp")
    fun alertsArabic() = capture(AdminPage.Alerts, "admin_alerts_arabic")

    @Test
    @Config(fontScale = 2f)
    fun telegramLargeType() = capture(AdminPage.TelegramFilled, "admin_telegram_large_type")

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun telegramArabic() = capture(AdminPage.TelegramFilled, "admin_telegram_arabic")

    @Test
    @Config(qualifiers = "+h1600dp", fontScale = 2f)
    fun allowlistLargeType() = capture(AdminPage.Allowlist, "admin_allowlist_large_type")

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun allowlistArabic() = capture(AdminPage.Allowlist, "admin_allowlist_arabic")

    @Test
    @Config(fontScale = 2f)
    fun createFamilyLargeType() = capture(AdminPage.CreateFamily, "admin_create_family_large_type")

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun createFamilyArabic() = capture(AdminPage.CreateFamily, "admin_create_family_arabic")

    @Test
    @Config(qualifiers = "+h1600dp", fontScale = 2f)
    fun createdFamilyLargeType() = capture(AdminPage.CreatedFamily, "admin_created_family_large_type")

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun createdFamilyArabic() = capture(AdminPage.CreatedFamily, "admin_created_family_arabic")

    @Test
    @Config(qualifiers = "+h1600dp", fontScale = 2f)
    fun familyLargeType() = capture(AdminPage.Family, "admin_family_large_type")

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun familyArabic() = capture(AdminPage.Family, "admin_family_arabic")

    /** A phone's own height: the pinned buttons must leave room for the field. */
    @Test
    @Config(fontScale = 2f)
    fun keptDataLargeType() = capture(AdminPage.KeptData, "admin_kept_wipe_large_type")

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun keptDataArabic() = capture(AdminPage.KeptData, "admin_kept_wipe_arabic")

    @Test
    @Config(qualifiers = "+h1800dp", fontScale = 2f)
    fun ownerRecoveryLargeType() = capture(AdminPage.OwnerRecovery, "admin_owner_recovery_large_type")

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun ownerRecoveryArabic() = capture(AdminPage.OwnerRecovery, "admin_owner_recovery_arabic")

    @Test
    @Config(qualifiers = "+h1800dp", fontScale = 2f)
    fun ownerRecoveryLinkLargeType() = capture(AdminPage.OwnerRecoveryLink, "admin_owner_recovery_link_large_type")

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun ownerRecoveryLinkArabic() = capture(AdminPage.OwnerRecoveryLink, "admin_owner_recovery_link_arabic")

    @Test
    @Config(qualifiers = "+h2000dp", fontScale = 2f)
    fun hubLogLargeType() = capture(AdminPage.HubLog, "admin_hub_log_large_type")

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun hubLogArabic() = capture(AdminPage.HubLog, "admin_hub_log_arabic")

    private fun capture(page: AdminPage, name: String) {
        val drawn = drawnPage(page, scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { Surface(Modifier.fillMaxSize()) { drawn.content() } } }
        // A title too long for one line wraps only after its first layout.
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/testDebug/screenshots/$name.png")
    }
}
