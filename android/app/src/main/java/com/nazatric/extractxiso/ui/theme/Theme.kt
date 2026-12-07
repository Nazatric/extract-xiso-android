package com.nazatric.extractxiso.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.nazatric.extractxiso.core.AppSettings
import com.nazatric.extractxiso.core.ThemeMode

/**
 * Brand palette taken from the launcher artwork: deep green, warm neutral
 * surfaces.  The tonal roles are spelled out instead of being generated at
 * runtime so contrast stays predictable without dynamic color.
 */
private val GreenPrimaryLight = Color(0xFF2E6B0C)
private val GreenOnPrimaryLight = Color(0xFFFFFFFF)
private val GreenPrimaryContainerLight = Color(0xFFA9F57C)
private val GreenOnPrimaryContainerLight = Color(0xFF0A2000)
private val GreenSecondaryLight = Color(0xFF55624A)
private val GreenSecondaryContainerLight = Color(0xFFD8E7C7)
private val GreenOnSecondaryContainerLight = Color(0xFF131F0B)
private val GreenTertiaryLight = Color(0xFF386667)
private val GreenTertiaryContainerLight = Color(0xFFBCEBEC)
private val GreenOnTertiaryContainerLight = Color(0xFF002020)
private val SurfaceLight = Color(0xFFFCFDF6)
private val SurfaceContainerLowLight = Color(0xFFF6F8EE)
private val SurfaceContainerLight = Color(0xFFF0F2E8)
private val SurfaceContainerHighLight = Color(0xFFEAECE2)
private val SurfaceContainerHighestLight = Color(0xFFE4E7DD)
private val OnSurfaceLight = Color(0xFF1A1C17)
private val OnSurfaceVariantLight = Color(0xFF43483D)
private val OutlineLight = Color(0xFF73796C)
private val OutlineVariantLight = Color(0xFFC3C8B8)
private val ErrorLight = Color(0xFFBA1A1A)
private val OnErrorLight = Color(0xFFFFFFFF)
private val ErrorContainerLight = Color(0xFFFFDAD6)
private val OnErrorContainerLight = Color(0xFF410002)

private val GreenPrimaryDark = Color(0xFF8EDA63)
private val GreenOnPrimaryDark = Color(0xFF123800)
private val GreenPrimaryContainerDark = Color(0xFF215100)
private val GreenOnPrimaryContainerDark = Color(0xFFA9F57C)
private val GreenSecondaryDark = Color(0xFFBCCBB0)
private val GreenSecondaryContainerDark = Color(0xFF3E4A34)
private val GreenOnSecondaryContainerDark = Color(0xFFD8E7C7)
private val GreenTertiaryDark = Color(0xFFA0CFD0)
private val GreenTertiaryContainerDark = Color(0xFF1F4E4F)
private val GreenOnTertiaryContainerDark = Color(0xFFBCEBEC)
private val SurfaceDark = Color(0xFF12140E)
private val SurfaceContainerLowDark = Color(0xFF1A1C16)
private val SurfaceContainerDark = Color(0xFF1E201A)
private val SurfaceContainerHighDark = Color(0xFF282B24)
private val SurfaceContainerHighestDark = Color(0xFF33362E)
private val OnSurfaceDark = Color(0xFFE2E4DB)
private val OnSurfaceVariantDark = Color(0xFFC3C8B8)
private val OutlineDark = Color(0xFF8D9384)
private val OutlineVariantDark = Color(0xFF43483D)
private val ErrorDark = Color(0xFFFFB4AB)
private val OnErrorDark = Color(0xFF690005)
private val ErrorContainerDark = Color(0xFF93000A)
private val OnErrorContainerDark = Color(0xFFFFDAD6)

private fun lightScheme(): ColorScheme = lightColorScheme(
    primary = GreenPrimaryLight,
    onPrimary = GreenOnPrimaryLight,
    primaryContainer = GreenPrimaryContainerLight,
    onPrimaryContainer = GreenOnPrimaryContainerLight,
    inversePrimary = GreenPrimaryDark,
    secondary = GreenSecondaryLight,
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = GreenSecondaryContainerLight,
    onSecondaryContainer = GreenOnSecondaryContainerLight,
    tertiary = GreenTertiaryLight,
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = GreenTertiaryContainerLight,
    onTertiaryContainer = GreenOnTertiaryContainerLight,
    background = SurfaceLight,
    onBackground = OnSurfaceLight,
    surface = SurfaceLight,
    onSurface = OnSurfaceLight,
    surfaceVariant = SurfaceContainerHighestLight,
    onSurfaceVariant = OnSurfaceVariantLight,
    surfaceTint = GreenPrimaryLight,
    inverseSurface = Color(0xFF2F312B),
    inverseOnSurface = Color(0xFFF1F2E9),
    error = ErrorLight,
    onError = OnErrorLight,
    errorContainer = ErrorContainerLight,
    onErrorContainer = OnErrorContainerLight,
    outline = OutlineLight,
    outlineVariant = OutlineVariantLight,
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainer = SurfaceContainerLight,
    surfaceContainerHigh = SurfaceContainerHighLight,
    surfaceContainerHighest = SurfaceContainerHighestLight,
    surfaceContainerLow = SurfaceContainerLowLight,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFDDDFD5),
)

private fun darkScheme(): ColorScheme = darkColorScheme(
    primary = GreenPrimaryDark,
    onPrimary = GreenOnPrimaryDark,
    primaryContainer = GreenPrimaryContainerDark,
    onPrimaryContainer = GreenOnPrimaryContainerDark,
    inversePrimary = GreenPrimaryLight,
    secondary = GreenSecondaryDark,
    onSecondary = Color(0xFF273420),
    secondaryContainer = GreenSecondaryContainerDark,
    onSecondaryContainer = GreenOnSecondaryContainerDark,
    tertiary = GreenTertiaryDark,
    onTertiary = Color(0xFF003738),
    tertiaryContainer = GreenTertiaryContainerDark,
    onTertiaryContainer = GreenOnTertiaryContainerDark,
    background = SurfaceDark,
    onBackground = OnSurfaceDark,
    surface = SurfaceDark,
    onSurface = OnSurfaceDark,
    surfaceVariant = SurfaceContainerHighestDark,
    onSurfaceVariant = OnSurfaceVariantDark,
    surfaceTint = GreenPrimaryDark,
    inverseSurface = Color(0xFFE2E4DB),
    inverseOnSurface = Color(0xFF2F312B),
    error = ErrorDark,
    onError = OnErrorDark,
    errorContainer = ErrorContainerDark,
    onErrorContainer = OnErrorContainerDark,
    outline = OutlineDark,
    outlineVariant = OutlineVariantDark,
    surfaceBright = Color(0xFF383B33),
    surfaceContainer = SurfaceContainerDark,
    surfaceContainerHigh = SurfaceContainerHighDark,
    surfaceContainerHighest = SurfaceContainerHighestDark,
    surfaceContainerLow = SurfaceContainerLowDark,
    surfaceContainerLowest = Color(0xFF0D0F09),
    surfaceDim = Color(0xFF12140E),
)

/** Content never stretches past a comfortable reading width on tablets. */
val LocalContentMaxWidth = staticCompositionLocalOf<Dp> { 640.dp }

@Composable
fun ExtractXisoTheme(
    settings: AppSettings,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val dark = when (settings.themeMode) {
        ThemeMode.System -> systemDark
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val context = LocalContext.current
    val dynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val scheme = when {
        settings.dynamicColor && dynamicSupported && dark -> dynamicDarkColorScheme(context)
        settings.dynamicColor && dynamicSupported -> dynamicLightColorScheme(context)
        dark -> darkScheme()
        else -> lightScheme()
    }
    // OLED/AMOLED: pitch black backgrounds with the container tones stepped up
    // just enough to keep cards distinguishable.  Accent and onSurface tokens
    // are left untouched so text and controls keep their contrast.
    val finalScheme = if (dark && settings.oledBlack) {
        scheme.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color(0xFF0A0A0A),
            surfaceContainer = Color(0xFF121212),
            surfaceContainerHigh = Color(0xFF1A1A1A),
            surfaceContainerHighest = Color(0xFF222222),
        )
    } else {
        scheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }

    MaterialExpressiveTheme(
        colorScheme = finalScheme,
        motionScheme = MotionScheme.expressive(),
    ) {
        CompositionLocalProvider(LocalContentMaxWidth provides 640.dp, content = content)
    }
}
