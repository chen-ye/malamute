package com.malamute.ski.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.outlined.ChangeHistory
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocalBar
import androidx.compose.material.icons.outlined.LocalCafe
import androidx.compose.material.icons.outlined.LocalParking
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Wc
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.malamute.ski.R
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.ui.theme.MalamuteColors

sealed interface DestinationBadgeMeta {
    data class Poi(val category: String) : DestinationBadgeMeta
    data class RunOrBowl(val difficulty: RawDifficulty, val pisteRef: String = "") : DestinationBadgeMeta
    data object Lift : DestinationBadgeMeta
    data object BaseCar : DestinationBadgeMeta
    data object Pin : DestinationBadgeMeta
    data object Coordinates : DestinationBadgeMeta
}

fun poiIconFor(category: String): ImageVector = when (category.trim().lowercase()) {
    "lodge", "alpine_hut", "chalet", "station", "building" -> Icons.Outlined.Home
    "peak" -> Icons.Outlined.ChangeHistory
    "cafe" -> Icons.Outlined.LocalCafe
    "bar" -> Icons.Outlined.LocalBar
    "toilets", "restroom", "restrooms" -> Icons.Outlined.Wc
    "restaurant", "fast_food", "food_court" -> Icons.Outlined.Restaurant
    "parking" -> Icons.Outlined.LocalParking
    "information", "info" -> Icons.Outlined.Info
    else -> Icons.Outlined.Place
}

@Composable
fun SkiLiftIcon(
    contentDescription: String?,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Icon(
        painter = painterResource(R.drawable.ms_gondola_lift),
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier
    )
}

fun formatPoiCategoryLabel(category: String): String {
    val clean = category.trim().replace('_', ' ')
    return if (clean.isEmpty()) "Point of Interest" else clean.replaceFirstChar { it.uppercase() }
}

@Composable
fun DestinationHeaderIcon(
    badge: DestinationBadgeMeta,
    gradingSystem: GradingSystem,
    isNight: Boolean,
    modifier: Modifier = Modifier
) {
    val alpenglowTint = if (isNight) MalamuteColors.AlpenglowNight else MalamuteColors.AlpenglowPrimary
    val liftTint = if (isNight) MalamuteColors.LiftSlateNight else MalamuteColors.LiftSlate
    when (badge) {
        is DestinationBadgeMeta.Poi -> {
            Icon(
                imageVector = poiIconFor(badge.category),
                contentDescription = formatPoiCategoryLabel(badge.category),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = modifier.size(20.dp)
            )
        }
        is DestinationBadgeMeta.RunOrBowl -> {
            DifficultyBadge(
                difficulty = badge.difficulty,
                gradingSystem = gradingSystem,
                pisteRef = badge.pisteRef,
                size = 20.dp,
                haloColor = MaterialTheme.colorScheme.surface,
                isNight = isNight,
                modifier = modifier
            )
        }
        DestinationBadgeMeta.Lift -> {
            SkiLiftIcon(
                contentDescription = "Lift",
                tint = liftTint,
                modifier = modifier.size(20.dp)
            )
        }
        DestinationBadgeMeta.BaseCar -> {
            Icon(
                imageVector = Icons.Default.DirectionsCar,
                contentDescription = "Base",
                tint = alpenglowTint,
                modifier = modifier.size(20.dp)
            )
        }
        DestinationBadgeMeta.Pin -> {
            Icon(
                imageVector = Icons.Default.LocationOn,
                contentDescription = "Pinned location",
                tint = alpenglowTint,
                modifier = modifier.size(20.dp)
            )
        }
        DestinationBadgeMeta.Coordinates -> {
            Icon(
                imageVector = Icons.Default.MyLocation,
                contentDescription = "GPS coordinates",
                tint = alpenglowTint,
                modifier = modifier.size(20.dp)
            )
        }
    }
}
