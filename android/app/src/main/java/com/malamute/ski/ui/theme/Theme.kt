package com.malamute.ski.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DaylightColorScheme = lightColorScheme(
    primary = MalamuteColors.AlpenglowPrimary,
    onPrimary = MalamuteColors.PorcelainSurface,
    primaryContainer = MalamuteColors.AlpenglowContainer,
    onPrimaryContainer = MalamuteColors.AlpenglowOnContainer,
    secondary = MalamuteColors.TrailBlue,
    onSecondary = MalamuteColors.PorcelainSurface,
    background = MalamuteColors.LimestoneSnow,
    onBackground = MalamuteColors.SlateInk,
    surface = MalamuteColors.PorcelainSurface,
    onSurface = MalamuteColors.SlateInk,
    surfaceVariant = MalamuteColors.PorcelainSubbar,
    onSurfaceVariant = MalamuteColors.SlateInkSecondary,
    outline = MalamuteColors.SlateOutline,
    error = MalamuteColors.ClosureCrimson,
    onError = MalamuteColors.PorcelainSurface
)

private val NightColorScheme = darkColorScheme(
    primary = MalamuteColors.AlpenglowNight,
    onPrimary = MalamuteColors.NightCanvas,
    primaryContainer = MalamuteColors.AlpenglowContainerNight,
    onPrimaryContainer = MalamuteColors.AlpenglowOnContainerNight,
    secondary = MalamuteColors.TrailBlueNight,
    onSecondary = MalamuteColors.NightCanvas,
    background = MalamuteColors.NightCanvas,
    onBackground = MalamuteColors.NightInk,
    surface = MalamuteColors.NightSurface,
    onSurface = MalamuteColors.NightInk,
    surfaceVariant = MalamuteColors.NightSubbar,
    onSurfaceVariant = MalamuteColors.NightInkSecondary,
    outline = MalamuteColors.NightOutline,
    error = MalamuteColors.TrailRedEuNight,
    onError = MalamuteColors.NightCanvas
)

private val UtilityLightColorScheme = DaylightColorScheme.copy(
    background = MalamuteColors.UtilityLightBg,
    surface = MalamuteColors.PorcelainSurface
)

private val UtilityDarkColorScheme = NightColorScheme.copy(
    background = MalamuteColors.UtilityDarkBg,
    surface = MalamuteColors.UtilityDarkCard
)

val MalamuteShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

/**
 * Applies the Dolomiti Alpenglow theme over the Material 3 Expressive baseline.
 *
 * Map & Active Navigation screens default to Alpine Daylight regardless of system dark mode
 * unless [forceNightMode] is explicitly toggled by the user.
 * Utility screens pass [followSystemTheme] = true to honor Android system Light/Dark mode.
 */
@Composable
fun MalamuteTheme(
    forceNightMode: Boolean = false,
    followSystemTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        followSystemTheme -> if (isSystemInDarkTheme()) UtilityDarkColorScheme else UtilityLightColorScheme
        forceNightMode -> NightColorScheme
        else -> DaylightColorScheme
    }

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        shapes = MalamuteShapes,
        typography = MalamuteTypography,
        content = content
    )
}

@Composable
fun malamuteSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = Color.White,
    checkedTrackColor = MaterialTheme.colorScheme.primary,
    checkedBorderColor = MaterialTheme.colorScheme.primary,
    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
    uncheckedBorderColor = MaterialTheme.colorScheme.outline
)
