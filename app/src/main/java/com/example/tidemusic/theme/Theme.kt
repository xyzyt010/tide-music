package com.example.tidemusic.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.example.tidemusic.data.UiStyle
import com.example.tidemusic.di.ServiceLocator

/**
 * App-wide palette exposed via [LocalTidePalette].
 * Components that need raw hex colors (accent fill, divider, accent-pressed)
 * read them here. The Material [darkColorScheme]/[lightColorScheme] is wired
 * to the same source.
 *
 * [gradientStart]/[gradientMid]/[gradientEnd] are style-specific effect colors
 * consumed by the player backdrop, loading screen, and other visual flourishes.
 * [isDark] tells UI code whether to use light-on-dark or dark-on-light overlays.
 */
data class TidePalette(
    val background: Color = Background,
    val surface: Color = Surface,
    val surfaceElevated: Color = SurfaceElevated,
    val outline: Color = Outline,
    val textPrimary: Color = TextPrimary,
    val textSecondary: Color = TextSecondary,
    val accent: Color = Accent,
    val accentPressed: Color = AccentVariant,
    val error: Color = Error,
    // Style-specific gradient / glow colors for rich visual effects
    val gradientStart: Color = Color.Transparent,
    val gradientMid: Color = Color.Transparent,
    val gradientEnd: Color = Color.Transparent,
    // Whether this palette is visually dark (drives overlay tint direction)
    val isDark: Boolean = true,
)

val LocalTidePalette = staticCompositionLocalOf { TidePalette() }

// ── Base Material color schemes (used as starting points, then overridden) ─────

private val DarkColorScheme = darkColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    primaryContainer = AccentVariant,
    onPrimaryContainer = Color.White,
    secondary = Accent,
    onSecondary = Color.White,
    tertiary = Accent,
    background = Background,
    onBackground = TextPrimary,
    surface = Surface,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceElevated,
    onSurfaceVariant = TextSecondary,
    surfaceContainer = Surface,
    surfaceContainerHigh = SurfaceElevated,
    surfaceContainerHighest = SurfaceElevated,
    surfaceContainerLow = Background,
    surfaceContainerLowest = Background,
    inverseSurface = Color.White,
    inverseOnSurface = Background,
    outline = Outline,
    outlineVariant = Outline,
    error = Error,
    onError = Background,
)

private val LightColorScheme = lightColorScheme(
    primary = LightAccent,
    onPrimary = Color.White,
    primaryContainer = LightAccentVariant,
    onPrimaryContainer = Color.White,
    secondary = LightAccent,
    onSecondary = Color.White,
    tertiary = LightAccent,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceElevated,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainer = LightSurface,
    surfaceContainerHigh = LightSurfaceElevated,
    surfaceContainerHighest = LightSurfaceElevated,
    surfaceContainerLow = LightBackground,
    surfaceContainerLowest = LightBackground,
    inverseSurface = Color.Black,
    inverseOnSurface = Color.White,
    outline = LightOutline,
    outlineVariant = LightOutline,
    error = Error,
    onError = LightBackground,
)

// ── Style → base palette mapping ───────────────────────────────────────────────

fun basePaletteFor(style: UiStyle): TidePalette = when (style) {
    UiStyle.AMOLED_DARK -> TidePalette(
        background = Background,
        surface = Surface,
        surfaceElevated = SurfaceElevated,
        outline = Outline,
        textPrimary = TextPrimary,
        textSecondary = TextSecondary,
        accent = Accent,
        accentPressed = AccentVariant,
        error = Error,
        isDark = true,
    )
    UiStyle.AIRY_LIGHT -> TidePalette(
        background = AiryBackground,
        surface = AirySurface,
        surfaceElevated = AirySurfaceElevated,
        outline = AiryOutline,
        textPrimary = AiryTextPrimary,
        textSecondary = AiryTextSecondary,
        accent = AiryAccent,
        accentPressed = AiryAccentVariant,
        error = Error,
        gradientStart = AiryGradientStart,
        gradientEnd = AiryGradientEnd,
        isDark = false,
    )
    UiStyle.MIDNIGHT_AURORA -> TidePalette(
        background = AuroraBackground,
        surface = AuroraSurface,
        surfaceElevated = AuroraSurfaceElevated,
        outline = AuroraOutline,
        textPrimary = AuroraTextPrimary,
        textSecondary = AuroraTextSecondary,
        accent = AuroraAccent,
        accentPressed = AuroraAccentVariant,
        error = Error,
        gradientStart = AuroraGradientStart,
        gradientMid = AuroraGradientMid,
        gradientEnd = AuroraGradientEnd,
        isDark = true,
    )
    UiStyle.WARM_VINYL -> TidePalette(
        background = VinylBackground,
        surface = VinylSurface,
        surfaceElevated = VinylSurfaceElevated,
        outline = VinylOutline,
        textPrimary = VinylTextPrimary,
        textSecondary = VinylTextSecondary,
        accent = VinylAccent,
        accentPressed = VinylAccentVariant,
        error = Error,
        gradientStart = VinylGradientStart,
        gradientEnd = VinylGradientEnd,
        isDark = true,
    )
}

@Composable
fun TideMusicTheme(
    content: @Composable () -> Unit,
) {
    val activeStyle by ServiceLocator.settingsManager.uiStyle.collectAsState()
    val customThemeInt by ServiceLocator.settingsManager.customThemeColor.collectAsState()
    val customHighlightInt by ServiceLocator.settingsManager.customHighlightColor.collectAsState()
    val customTextInt by ServiceLocator.settingsManager.customTextColor.collectAsState()

    // Start from the style's base palette
    val base = basePaletteFor(activeStyle)

    // Apply custom color overrides on top of the style base
    val baseBackground = customThemeInt?.let { Color(it) } ?: base.background

    val isDark = customThemeInt?.let {
        val c = Color(it)
        (0.299f * c.red + 0.587f * c.green + 0.114f * c.blue) < 0.5f
    } ?: base.isDark

    val baseSurface = customThemeInt?.let {
        val c = Color(it)
        if (isDark) {
            Color(
                red = (c.red + 0.05f).coerceAtMost(1f),
                green = (c.green + 0.05f).coerceAtMost(1f),
                blue = (c.blue + 0.05f).coerceAtMost(1f),
                alpha = 1f
            )
        } else {
            Color(
                red = (c.red - 0.04f).coerceAtLeast(0f),
                green = (c.green - 0.04f).coerceAtLeast(0f),
                blue = (c.blue - 0.04f).coerceAtLeast(0f),
                alpha = 1f
            )
        }
    } ?: base.surface

    val baseSurfaceElevated = customThemeInt?.let {
        val c = Color(it)
        if (isDark) {
            Color(
                red = (c.red + 0.09f).coerceAtMost(1f),
                green = (c.green + 0.09f).coerceAtMost(1f),
                blue = (c.blue + 0.09f).coerceAtMost(1f),
                alpha = 1f
            )
        } else {
            Color(
                red = (c.red - 0.08f).coerceAtLeast(0f),
                green = (c.green - 0.08f).coerceAtLeast(0f),
                blue = (c.blue - 0.08f).coerceAtLeast(0f),
                alpha = 1f
            )
        }
    } ?: base.surfaceElevated

    val baseOutline = customThemeInt?.let {
        val c = Color(it)
        if (isDark) {
            Color(
                red = (c.red + 0.14f).coerceAtMost(1f),
                green = (c.green + 0.14f).coerceAtMost(1f),
                blue = (c.blue + 0.14f).coerceAtMost(1f),
                alpha = 1f
            )
        } else {
            Color(
                red = (c.red - 0.14f).coerceAtLeast(0f),
                green = (c.green - 0.14f).coerceAtLeast(0f),
                blue = (c.blue - 0.14f).coerceAtLeast(0f),
                alpha = 1f
            )
        }
    } ?: base.outline

    val baseTextPrimary = customTextInt?.let { Color(it) } ?: base.textPrimary

    val baseTextSecondary = customTextInt?.let {
        Color(it).copy(alpha = 0.65f)
    } ?: base.textSecondary

    val baseAccent = customHighlightInt?.let { Color(it) } ?: base.accent

    val baseAccentPressed = customHighlightInt?.let {
        val c = Color(it)
        Color(
            red = (c.red * 0.82f).coerceIn(0f, 1f),
            green = (c.green * 0.82f).coerceIn(0f, 1f),
            blue = (c.blue * 0.82f).coerceIn(0f, 1f),
            alpha = 1f
        )
    } ?: base.accentPressed

    val palette = TidePalette(
        background = baseBackground,
        surface = baseSurface,
        surfaceElevated = baseSurfaceElevated,
        outline = baseOutline,
        textPrimary = baseTextPrimary,
        textSecondary = baseTextSecondary,
        accent = baseAccent,
        accentPressed = baseAccentPressed,
        error = base.error,
        gradientStart = base.gradientStart,
        gradientMid = base.gradientMid,
        gradientEnd = base.gradientEnd,
        isDark = isDark,
    )

    val colorScheme = if (isDark) {
        DarkColorScheme.copy(
            primary = baseAccent,
            secondary = baseAccent,
            tertiary = baseAccent,
            background = baseBackground,
            onBackground = baseTextPrimary,
            surface = baseSurface,
            onSurface = baseTextPrimary,
            surfaceVariant = baseSurfaceElevated,
            onSurfaceVariant = baseTextSecondary,
            surfaceContainer = baseSurface,
            surfaceContainerHigh = baseSurfaceElevated,
            surfaceContainerHighest = baseSurfaceElevated,
            surfaceContainerLow = baseBackground,
            surfaceContainerLowest = baseBackground,
            outline = baseOutline,
            outlineVariant = baseOutline,
        )
    } else {
        LightColorScheme.copy(
            primary = baseAccent,
            secondary = baseAccent,
            tertiary = baseAccent,
            background = baseBackground,
            onBackground = baseTextPrimary,
            surface = baseSurface,
            onSurface = baseTextPrimary,
            surfaceVariant = baseSurfaceElevated,
            onSurfaceVariant = baseTextSecondary,
            surfaceContainer = baseSurface,
            surfaceContainerHigh = baseSurfaceElevated,
            surfaceContainerHighest = baseSurfaceElevated,
            surfaceContainerLow = baseBackground,
            surfaceContainerLowest = baseBackground,
            outline = baseOutline,
            outlineVariant = baseOutline,
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            var ctx: Context? = view.context
            while (ctx is ContextWrapper && ctx !is Activity) {
                ctx = ctx.baseContext
            }
            val window = (ctx as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !isDark
                controller.isAppearanceLightNavigationBars = !isDark
            }
        }
    }

    CompositionLocalProvider(LocalTidePalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content,
        )
    }
}

/** Convenience accessor for components that want raw hex values instead of Material tokens. */
object TideColors {
    val accent: Color @Composable get() = LocalTidePalette.current.accent
    val accentPressed: Color @Composable get() = LocalTidePalette.current.accentPressed
    val background: Color @Composable get() = LocalTidePalette.current.background
    val surface: Color @Composable get() = LocalTidePalette.current.surface
    val surfaceElevated: Color @Composable get() = LocalTidePalette.current.surfaceElevated
    val outline: Color @Composable get() = LocalTidePalette.current.outline
    val textPrimary: Color @Composable get() = LocalTidePalette.current.textPrimary
    val textSecondary: Color @Composable get() = LocalTidePalette.current.textSecondary
    val error: Color @Composable get() = LocalTidePalette.current.error
    val gradientStart: Color @Composable get() = LocalTidePalette.current.gradientStart
    val gradientMid: Color @Composable get() = LocalTidePalette.current.gradientMid
    val gradientEnd: Color @Composable get() = LocalTidePalette.current.gradientEnd
    val isDark: Boolean @Composable get() = LocalTidePalette.current.isDark
    val style: UiStyle @Composable get() = ServiceLocator.settingsManager.uiStyle.collectAsState().value
}

@Suppress("unused")
private val BuildVersionStub = Build.VERSION.SDK_INT
