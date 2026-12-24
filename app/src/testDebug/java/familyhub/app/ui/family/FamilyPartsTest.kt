package familyhub.app.ui.family

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.test.core.app.ApplicationProvider
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import familyhub.app.R
import familyhub.app.ui.AppFormat
import familyhub.hubkit.icons.PeoplePalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

/** The small parts of the Family tab (`NoticeAndPartsTests` of the iPhone app): initials, the QR code, durations, words. */
@RunWith(RobolectricTestRunner::class)
class FamilyPartsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun initialsAreTheFirstLettersOfTheFirstTwoWords() {
        assertEquals("A", initials("Alice"))
        assertEquals("AR", initials("alice rivera"))
        assertEquals("other letters have capitals too", "ОК", initials("оля коваль"))
        assertEquals("MA", initials("  Mary  Ann Smith "))
        assertEquals("?", initials("   "))
        assertEquals("?", initials(""))
    }

    @Test
    fun aPersonsCircleIsLightInTheLightThemeAndDarkSolidInTheDarkOne() {
        val blue = PeoplePalette.entries.first()
        assertEquals(Color(0xFF007AFF), blue.circle(darkTheme = false))
        assertEquals(Color(0xFF2F6FC4), blue.circle(darkTheme = true))
    }

    // The initial is white on the contract's fill (`fh:docs/CONTRACT.md`), so the contrast is the contract's. WCAG asks
    // 4.5:1 for text as small as a list's initials, which most light fills do not reach; this pins which are under even
    // 3:1, the least for large text, so a palette change that adds one fails.
    @Test
    fun theWhiteInitialsContrastOnEveryPersonsColour() {
        fun below(darkTheme: Boolean) =
            PeoplePalette.entries.filter { 1.05f / (it.circle(darkTheme).luminance() + 0.05f) < 3f }.map { it.name }
        assertEquals(listOf("orange", "teal", "green"), below(darkTheme = false))
        assertEquals(emptyList<String>(), below(darkTheme = true))
    }

    @Test
    fun aQrCodeReadsBackToTheTextItWasMadeFrom() {
        val url = "https://hub.example.org/join#t=0mY6UWGIXVv93bwK5QF0RvI_GYrloYEtrCW_7ExIHVM"
        val modules = QrCode.modules(url)!!
        // A quiet zone of four modules and a scale, as the screen draws it.
        val scale = 4
        val quiet = 4
        val side = (modules.size + 2 * quiet) * scale
        val pixels = IntArray(side * side) { 0xFFFFFFFF.toInt() }
        for (y in 0 until modules.size) for (x in 0 until modules.size) {
            if (!modules[x, y]) continue
            for (dy in 0 until scale) for (dx in 0 until scale) {
                pixels[((y + quiet) * scale + dy) * side + (x + quiet) * scale + dx] = 0xFF000000.toInt()
            }
        }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(side, side, pixels)))
        assertEquals(url, QRCodeReader().decode(bitmap).text)
    }

    @Test
    fun aLongerTextMakesABiggerCodeAndATextThatDoesNotFitMakesNone() {
        val short = QrCode.modules("https://hub.example.org/join#t=a")!!
        val long = QrCode.modules("https://hub.example.org/join#t=" + "a".repeat(300))!!
        assertTrue(long.size > short.size)
        assertNull(QrCode.modules("a".repeat(10_000)))
        assertNotNull(QrCode.modules("Our Family"))
    }

    @Test
    fun aTimeLeftIsInHoursAndMinutesAndNeverUnderAMinute() {
        assertEquals("23 hr 59 min", left(23 * 3600L + 59 * 60))
        assertEquals("1 min", left(0))
        assertEquals("1 min", left(5))
        assertEquals("2 hr", left(2 * 3600L))
        // Seconds round up to the next minute.
        assertEquals("1 hr 1 min", left(3600L + 1))
    }

    /** ICU separates the units with a comma in some versions and a space in others. */
    private fun left(seconds: Long) = AppFormat.duration(seconds, Locale.ENGLISH).replace(",", "")

    @Test
    fun aSubtitleKeepsOnlyTheParts() {
        assertEquals("a · b", AppFormat.join("a", null, "", "b"))
        assertEquals("", AppFormat.join(null, ""))
    }

    @Test
    fun theNoticeWordsNameWhoMadeTheLinkAndWho() {
        assertEquals(
            "Alice created a link to restore your access (until tomorrow). If you didn't ask for it, tell Alice.",
            context.getString(R.string.recovery_pending_text, "Alice", "tomorrow", "Alice"),
        )
        assertEquals(
            "Alice restored your access on Dec 10, 2026. Your old passkeys and sessions were removed.",
            context.getString(R.string.recovery_notice_text, "Alice", "Dec 10, 2026"),
        )
    }
}
