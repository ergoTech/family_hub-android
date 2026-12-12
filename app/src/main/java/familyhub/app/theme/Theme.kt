package familyhub.app.theme

import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver

private val LocalFamilyHubColors = staticCompositionLocalOf { LightColors }

/**
 * Material 3 with the brand colours. There is no dynamic colour on purpose: the app looks
 * like Family Hub, not like the wallpaper.
 */
@Composable
fun FamilyHubTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalFamilyHubColors provides if (darkTheme) DarkColors else LightColors) {
        MaterialTheme(colorScheme = colorScheme(darkTheme), content = content)
    }
}

object FamilyHubTheme {
    /** The tokens that Material 3 has no role for, such as the status text colours. */
    val colors: FamilyHubColors
        @Composable
        @ReadOnlyComposable
        get() = LocalFamilyHubColors.current
}

/**
 * Colours of a filled button, like `accentFilledButton()` on iOS. The default Material
 * button uses `primary`, on which white words have too little contrast in the dark theme.
 */
@Composable
fun accentFilledButtonColors(): ButtonColors = ButtonDefaults.buttonColors(
    containerColor = FamilyHubTheme.colors.accentFill,
    contentColor = Color.White,
)

/** Every role is set, so that nothing falls back to the purple Material baseline. */
internal fun colorScheme(darkTheme: Boolean): ColorScheme {
    val colors = if (darkTheme) DarkColors else LightColors
    val inverse = if (darkTheme) LightColors else DarkColors
    val tinted = colors.accentTint.compositeOver(colors.surface1)
    val base = if (darkTheme) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = colors.accent,
        onPrimary = Color.White,
        primaryContainer = tinted,
        onPrimaryContainer = colors.accentTinted,
        inversePrimary = inverse.accent,
        secondary = colors.accent,
        onSecondary = Color.White,
        secondaryContainer = tinted,
        onSecondaryContainer = colors.accentTinted,
        tertiary = colors.accent,
        onTertiary = Color.White,
        tertiaryContainer = tinted,
        onTertiaryContainer = colors.accentTinted,
        background = colors.launchBackground,
        onBackground = colors.label,
        surface = colors.launchBackground,
        onSurface = colors.label,
        surfaceVariant = colors.surface3,
        onSurfaceVariant = colors.label2,
        // Same as the surface, so tonal elevation does not tint anything.
        surfaceTint = colors.launchBackground,
        inverseSurface = inverse.surface1,
        inverseOnSurface = inverse.label,
        error = colors.dangerText,
        onError = if (darkTheme) Color.Black else Color.White,
        errorContainer = colors.danger.copy(alpha = colors.accentTint.alpha).compositeOver(colors.surface1),
        onErrorContainer = colors.dangerText,
        outline = colors.gray,
        outlineVariant = colors.separator,
        scrim = Color.Black,
        surfaceBright = colors.surface2,
        surfaceDim = colors.launchBackground,
        surfaceContainerLowest = colors.launchBackground,
        surfaceContainerLow = colors.surface1,
        surfaceContainer = colors.surface1,
        surfaceContainerHigh = colors.surface2,
        // The default filled Card: a grouped card, which is `--surface-1`.
        surfaceContainerHighest = colors.surface1,
        primaryFixed = colors.accentFill,
        primaryFixedDim = colors.accentFill,
        onPrimaryFixed = Color.White,
        onPrimaryFixedVariant = Color.White,
        secondaryFixed = colors.accentFill,
        secondaryFixedDim = colors.accentFill,
        onSecondaryFixed = Color.White,
        onSecondaryFixedVariant = Color.White,
        tertiaryFixed = colors.accentFill,
        tertiaryFixedDim = colors.accentFill,
        onTertiaryFixed = Color.White,
        onTertiaryFixedVariant = Color.White,
    )
}
