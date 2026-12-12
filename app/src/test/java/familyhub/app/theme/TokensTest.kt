package familyhub.app.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TokensTest {
    private val themes = mapOf("light" to LightColors, "dark" to DarkColors)

    /**
     * Status words appear on the grouped background, on cards and on sheets: `--bg`,
     * `--surface-1` and `--surface-2` of the reference `docs/DESIGN.md` §3.1.
     */
    @Test
    fun statusTextHasAaContrastOnEveryBackground() {
        val failures = mutableListOf<String>()
        for ((theme, colors) in themes) {
            val texts = mapOf(
                "DangerText" to colors.dangerText,
                "WarningText" to colors.warningText,
                "SuccessText" to colors.successText,
            )
            val backgrounds = mapOf(
                "bg" to colors.launchBackground,
                "surface-1" to colors.surface1,
                "surface-2" to colors.surface2,
            )
            for ((textName, text) in texts) {
                for ((backgroundName, background) in backgrounds) {
                    val ratio = contrast(text, background)
                    if (ratio < 4.5) failures += "$theme: $textName on $backgroundName is $ratio"
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun assetCatalogColoursAreExact() {
        assertEquals(
            listOf(0xFF0066CC, 0xFF0066CC, 0xFFC4001A, 0xFFC93400, 0xFF1E7B34, 0xFFF2F2F7).map { Color(it) },
            assetColors(LightColors),
        )
        assertEquals(
            listOf(0xFF0A84FF, 0xFF0071E3, 0xFFFF6961, 0xFFFF9F0A, 0xFF30D158, 0xFF000000).map { Color(it) },
            assetColors(DarkColors),
        )
    }

    private fun assetColors(colors: FamilyHubColors) = with(colors) {
        listOf(accent, accentFill, dangerText, warningText, successText, launchBackground)
    }

    /** WCAG 2.x contrast ratio of two opaque colours. */
    private fun contrast(first: Color, second: Color): Double {
        require(first.alpha == 1f && second.alpha == 1f) { "contrast needs opaque colours" }
        val a = first.luminance() + 0.05
        val b = second.luminance() + 0.05
        return maxOf(a, b) / minOf(a, b)
    }
}
