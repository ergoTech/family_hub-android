package familyhub.app.theme

import androidx.compose.ui.graphics.Color

/**
 * The colour tokens of one theme. Never invent a value here: a new colour comes from the
 * iOS asset catalog or from the web tokens (`docs/DESIGN.md` §3.1 of the reference).
 */
data class FamilyHubColors(
    // The iOS asset catalog (`ios/FamilyHub/Resources/Assets.xcassets/<name>.colorset`).
    val accent: Color,
    /** Fill of a filled button, under white words. */
    val accentFill: Color,
    val dangerText: Color,
    val warningText: Color,
    val successText: Color,
    /** Also the app background (`--bg`); mirrored in `colors.xml` for the launch window. */
    val launchBackground: Color,
    // The web tokens (gatekeeper `ui/src/styles/tokens.css`); iOS takes these from the system.
    val surface1: Color,
    val surface2: Color,
    val surface3: Color,
    val label: Color,
    val label2: Color,
    val separator: Color,
    val gray: Color,
    val accentTint: Color,
    /** Words on [accentTint]. */
    val accentTinted: Color,
    /** The shape colour of an error, not for words: those use [dangerText]. */
    val danger: Color,
    /** The dark theme's tokens: for colours that come with their own two values, such as a person's. */
    val isDark: Boolean,
)

val LightColors = FamilyHubColors(
    accent = Color(0xFF0066CC),
    accentFill = Color(0xFF0066CC),
    dangerText = Color(0xFFC4001A),
    warningText = Color(0xFFC93400),
    successText = Color(0xFF1E7B34),
    launchBackground = Color(0xFFF2F2F7),
    surface1 = Color(0xFFFFFFFF),
    surface2 = Color(0xFFFFFFFF),
    surface3 = Color(0xFFE5E5EA),
    label = Color(0xFF000000),
    label2 = Color(red = 60, green = 60, blue = 67, alpha = 191),
    separator = Color(red = 60, green = 60, blue = 67, alpha = 74),
    gray = Color(0xFF8E8E93),
    accentTint = Color(red = 0, green = 102, blue = 204, alpha = 31),
    accentTinted = Color(0xFF005BB5),
    danger = Color(0xFFFF3B30),
    isDark = false,
)

val DarkColors = FamilyHubColors(
    accent = Color(0xFF0A84FF),
    accentFill = Color(0xFF0071E3),
    dangerText = Color(0xFFFF6961),
    warningText = Color(0xFFFF9F0A),
    successText = Color(0xFF30D158),
    launchBackground = Color(0xFF000000),
    surface1 = Color(0xFF1C1C1E),
    surface2 = Color(0xFF2C2C2E),
    surface3 = Color(0xFF3A3A3C),
    label = Color(0xFFFFFFFF),
    label2 = Color(red = 235, green = 235, blue = 245, alpha = 153),
    separator = Color(red = 84, green = 84, blue = 88, alpha = 153),
    gray = Color(0xFF8E8E93),
    accentTint = Color(red = 10, green = 132, blue = 255, alpha = 46),
    accentTinted = Color(0xFF64B0FF),
    danger = Color(0xFFFF453A),
    isDark = true,
)
