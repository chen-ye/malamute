package com.malamute.ski.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.SatelliteAlt
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.malamute.ski.R
import com.malamute.ski.map.MapCameraMode
import com.malamute.ski.map.MapLightingMode
import com.malamute.ski.ui.theme.MalamuteColors
import com.malamute.ski.ui.theme.MalamuteMotion

/**
 * Unified 60x58 dp right-edge map control rail button shared by Explore, Route Preview,
 * and Active Navigation. Features crisp 1dp daylight hairline separation, 90ms 0.96f tactile
 * press scale, and AnimatedContent transitions honoring system Reduce Motion.
 */
@Composable
fun <T> MapControlRailButton(
    label: String,
    isNight: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentKey: T,
    footer: (@Composable (T) -> Unit)? = null,
    badge: (@Composable (T) -> Unit)? = null,
    icon: @Composable (T) -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val reduceMotion = MalamuteMotion.rememberReduceMotion()
    val pressDurationMs = MalamuteMotion.durationMs(MalamuteMotion.PRESS_FEEDBACK_MS, reduceMotion)
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) MalamuteMotion.PRESS_SCALE else 1.0f,
        animationSpec = tween(durationMillis = pressDurationMs),
        label = "railButtonScale"
    )
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(15.dp)

    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        modifier = modifier
            .scale(scale)
            .defaultMinSize(minWidth = 60.dp, minHeight = 58.dp),
        shape = shape,
        color = if (isNight) {
            MalamuteColors.NightSurface
        } else {
            MalamuteColors.PorcelainSurface.copy(alpha = 0.96f)
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (isNight) MalamuteColors.NightOutline else MalamuteColors.DaylightHairline
        ),
        shadowElevation = if (isNight) 0.dp else 4.dp,
        interactionSource = interactionSource
    ) {
        Box(
            modifier = Modifier.defaultMinSize(minWidth = 60.dp, minHeight = 58.dp),
            contentAlignment = Alignment.Center
        ) {
            val enterMs = MalamuteMotion.durationMs(140, reduceMotion)
            val exitMs = MalamuteMotion.durationMs(100, reduceMotion)
            AnimatedContent(
                targetState = contentKey to label,
                transitionSpec = {
                    if (reduceMotion) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        (fadeIn(tween(enterMs, easing = MalamuteMotion.StandardEasing)) +
                            scaleIn(tween(enterMs, easing = MalamuteMotion.StandardEasing), initialScale = 0.88f))
                            .togetherWith(fadeOut(tween(exitMs, easing = MalamuteMotion.ExitEasing)))
                    }
                },
                label = "railButtonContent"
            ) { (currentKey, currentLabel) ->
                Column(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    icon(currentKey)
                    Text(
                        text = currentLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false
                    )
                    footer?.invoke(currentKey)
                }
            }

            if (badge != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 3.dp, end = 3.dp)
                ) {
                    badge(contentKey)
                }
            }
        }
    }
}

/**
 * Shared map orientation toggle button rendering distinct icons for Course-Up (`CRS`),
 * Base Down (`BASE`), and North-Up (`N-UP`).
 */
@Composable
fun MapOrientationRailButton(
    displayMode: MapCameraMode,
    isNight: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isTrackingActive: Boolean = displayMode != MapCameraMode.FREE_PAN
) {
    val normalizedMode = when (displayMode) {
        MapCameraMode.FOLLOW_COURSE_UP -> MapCameraMode.FOLLOW_COURSE_UP
        MapCameraMode.FOLLOW_BASE_DOWN -> MapCameraMode.FOLLOW_BASE_DOWN
        MapCameraMode.FOLLOW_NORTH_UP, MapCameraMode.FREE_PAN -> MapCameraMode.FOLLOW_NORTH_UP
    }
    val label = when (normalizedMode) {
        MapCameraMode.FOLLOW_COURSE_UP -> "CRS"
        MapCameraMode.FOLLOW_BASE_DOWN -> "BASE"
        MapCameraMode.FOLLOW_NORTH_UP, MapCameraMode.FREE_PAN -> "N-UP"
    }
    val activeAccent = MaterialTheme.colorScheme.primary
    val neutralInk = MaterialTheme.colorScheme.onSurface
    val iconTint = if (isTrackingActive && normalizedMode != MapCameraMode.FOLLOW_NORTH_UP) {
        activeAccent
    } else {
        neutralInk
    }

    MapControlRailButton(
        label = label,
        isNight = isNight,
        onClick = onClick,
        modifier = modifier.semantics {
            stateDescription = if (isTrackingActive) "Orientation tracking active" else "Free pan"
        },
        contentKey = normalizedMode
    ) { mode ->
        when (mode) {
            MapCameraMode.FOLLOW_COURSE_UP -> {
                Icon(
                    imageVector = Icons.Default.Navigation,
                    contentDescription = "Orientation: Course-Up",
                    tint = iconTint,
                    modifier = Modifier.size(22.dp)
                )
            }
            MapCameraMode.FOLLOW_BASE_DOWN -> {
                Icon(
                    painter = painterResource(R.drawable.ic_orient_base_down),
                    contentDescription = "Orientation: Base Down",
                    tint = iconTint,
                    modifier = Modifier.size(22.dp)
                )
            }
            MapCameraMode.FOLLOW_NORTH_UP, MapCameraMode.FREE_PAN -> {
                Icon(
                    painter = painterResource(R.drawable.ic_orient_north_up),
                    contentDescription = "Orientation: North-Up",
                    tint = neutralInk,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
fun MapLightingRailButton(
    lightingMode: MapLightingMode,
    isNight: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isOffline: Boolean = false
) {
    val label = when (lightingMode) {
        MapLightingMode.DAYLIGHT -> "DAY"
        MapLightingMode.AERIAL -> "AERIAL"
        MapLightingMode.FLAT_LIGHT -> "NIGHT"
    }
    val activeDotColor = MaterialTheme.colorScheme.primary
    val inactiveDotColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)

    MapControlRailButton(
        label = label,
        isNight = isNight,
        onClick = onClick,
        modifier = modifier,
        contentKey = lightingMode,
        footer = { mode ->
            val activeIndex = when (mode) {
                MapLightingMode.DAYLIGHT -> 0
                MapLightingMode.AERIAL -> 1
                MapLightingMode.FLAT_LIGHT -> 2
            }
            Spacer(modifier = Modifier.height(3.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (dotIdx in 0..2) {
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .clip(CircleShape)
                            .background(if (dotIdx == activeIndex) activeDotColor else inactiveDotColor)
                    )
                }
            }
        },
        badge = if (lightingMode == MapLightingMode.AERIAL && isOffline) {
            {
                Icon(
                    imageVector = Icons.Default.CloudOff,
                    contentDescription = "Aerial imagery offline",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp)
                )
            }
        } else {
            null
        }
    ) { mode ->
        when (mode) {
            MapLightingMode.DAYLIGHT -> {
                Icon(
                    imageVector = Icons.Default.WbSunny,
                    contentDescription = "Toggle Map Lighting: Daylight",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
                )
            }
            MapLightingMode.AERIAL -> {
                Icon(
                    imageVector = Icons.Default.SatelliteAlt,
                    contentDescription = "Toggle Map Lighting: Aerial",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
            MapLightingMode.FLAT_LIGHT -> {
                Icon(
                    imageVector = Icons.Default.NightsStay,
                    contentDescription = "Toggle Map Lighting: Night",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
fun MapRecenterRailButton(
    isNight: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    MapControlRailButton(
        label = "CENTER",
        isNight = isNight,
        onClick = onClick,
        modifier = modifier,
        contentKey = "CENTER"
    ) {
        Icon(
            imageVector = Icons.Default.MyLocation,
            contentDescription = "Re-center",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp)
        )
    }
}
