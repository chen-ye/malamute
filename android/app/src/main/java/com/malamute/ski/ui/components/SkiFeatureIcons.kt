package com.malamute.ski.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.outlined.Cabin
import androidx.compose.material.icons.outlined.ChangeHistory
import androidx.compose.material.icons.outlined.ConfirmationNumber
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocalBar
import androidx.compose.material.icons.outlined.LocalCafe
import androidx.compose.material.icons.outlined.LocalParking
import androidx.compose.material.icons.outlined.MedicalServices
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material.icons.outlined.Wc
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

fun isLodgePoiCategory(category: String): Boolean =
    category.trim().lowercase() in setOf("lodge", "alpine_hut", "chalet", "station", "building")

fun isSafetyPoiCategory(category: String): Boolean =
    category.trim().lowercase() in setOf("patrol", "mountain_rescue", "first_aid", "clinic", "ambulance_station")

fun poiIconFor(category: String): ImageVector = when (category.trim().lowercase()) {
    "peak" -> Icons.Outlined.ChangeHistory
    "lodge", "alpine_hut", "chalet", "station", "building" -> Icons.Outlined.Home
    "patrol", "mountain_rescue" -> Icons.Outlined.HealthAndSafety
    "first_aid", "clinic", "ambulance_station" -> Icons.Outlined.MedicalServices
    "shelter" -> Icons.Outlined.Cabin
    "restaurant", "fast_food", "food_court" -> Icons.Outlined.Restaurant
    "cafe" -> Icons.Outlined.LocalCafe
    "bar", "pub" -> Icons.Outlined.LocalBar
    "ticket", "ticket_office" -> Icons.Outlined.ConfirmationNumber
    "rental", "ski_rental" -> Icons.Outlined.Storefront
    "ski_school" -> Icons.Outlined.School
    "shuttle", "bus_stop", "bus_station" -> Icons.Outlined.DirectionsBus
    "viewpoint" -> Icons.Outlined.PhotoCamera
    "parking" -> Icons.Outlined.LocalParking
    "information", "info", "ranger_station" -> Icons.Outlined.Info
    "toilets", "restroom", "restrooms", "wc" -> Icons.Outlined.Wc
    else -> Icons.Outlined.Place
}

@Composable
fun SkiPoiIcon(
    category: String,
    contentDescription: String?,
    tint: Color,
    modifier: Modifier = Modifier
) {
    if (isLodgePoiCategory(category)) {
        Icon(
            painter = painterResource(R.drawable.ms_home),
            contentDescription = contentDescription,
            tint = tint,
            modifier = modifier
        )
    } else {
        Icon(
            imageVector = poiIconFor(category),
            contentDescription = contentDescription,
            tint = tint,
            modifier = modifier
        )
    }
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

fun formatPoiCategoryLabel(category: String): String = when (category.trim().lowercase()) {
    "peak" -> "Peak"
    "lodge", "alpine_hut", "chalet" -> "Lodge"
    "patrol", "mountain_rescue" -> "Ski Patrol"
    "first_aid", "clinic", "ambulance_station" -> "First Aid"
    "shelter" -> "Shelter"
    "restaurant", "fast_food", "food_court" -> "Restaurant"
    "cafe" -> "Cafe"
    "bar", "pub" -> "Bar"
    "ticket", "ticket_office" -> "Tickets"
    "rental", "ski_rental" -> "Ski Shop"
    "ski_school" -> "Ski School"
    "shuttle", "bus_stop", "bus_station" -> "Shuttle"
    "viewpoint" -> "Viewpoint"
    "parking" -> "Parking"
    "information", "info", "ranger_station" -> "Information"
    "toilets", "restroom", "restrooms", "wc" -> "Restrooms"
    else -> {
        val clean = category.trim().replace('_', ' ')
        if (clean.isEmpty()) "Point of Interest" else clean.replaceFirstChar { it.uppercase() }
    }
}

@Composable
fun DestinationHeaderIcon(
    badge: DestinationBadgeMeta,
    gradingSystem: GradingSystem,
    isNight: Boolean,
    modifier: Modifier = Modifier,
    isLapMode: Boolean = false
) {
    val alpenglowTint = if (isNight) MalamuteColors.AlpenglowNight else MalamuteColors.AlpenglowPrimary
    val liftTint = if (isNight) MalamuteColors.LiftSlateNight else MalamuteColors.LiftSlate
    when (badge) {
        is DestinationBadgeMeta.Poi -> {
            val safetyTint = if (isSafetyPoiCategory(badge.category)) {
                if (isNight) Color(0xFFFCA5A5) else Color(0xFFC81E1E)
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
            SkiPoiIcon(
                category = badge.category,
                contentDescription = formatPoiCategoryLabel(badge.category),
                tint = safetyTint,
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
                tint = if (isLapMode) alpenglowTint else liftTint,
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

private fun capabilityChipIconFor(label: String): ImageVector? = when (label) {
    "Restrooms" -> Icons.Outlined.Wc
    "Dining" -> Icons.Outlined.Restaurant
    "Cafe" -> Icons.Outlined.LocalCafe
    "Bar" -> Icons.Outlined.LocalBar
    "Ski Patrol" -> Icons.Outlined.HealthAndSafety
    "First Aid" -> Icons.Outlined.MedicalServices
    "Parking" -> Icons.Outlined.LocalParking
    "Tickets" -> Icons.Outlined.ConfirmationNumber
    "Ski Shop" -> Icons.Outlined.Storefront
    "Ski School" -> Icons.Outlined.School
    "Shuttle" -> Icons.Outlined.DirectionsBus
    "Info" -> Icons.Outlined.Info
    "Shelter" -> Icons.Outlined.Cabin
    else -> null
}

@Composable
fun PoiCapabilityChip(
    label: String,
    isDark: Boolean,
    compact: Boolean = false
) {
    val bg: Color
    val border: Color
    val fg: Color
    when (label) {
        "Restrooms" -> {
            bg = if (isDark) MalamuteColors.ChipRestroomsBgNight else MalamuteColors.ChipRestroomsBgDay
            border = if (isDark) MalamuteColors.ChipRestroomsBorderNight else MalamuteColors.ChipRestroomsBorderDay
            fg = if (isDark) MalamuteColors.ChipRestroomsInkNight else MalamuteColors.ChipRestroomsInkDay
        }
        "Dining", "Cafe", "Bar" -> {
            bg = if (isDark) MalamuteColors.ChipHospitalityBgNight else MalamuteColors.ChipHospitalityBgDay
            border = if (isDark) MalamuteColors.ChipHospitalityBorderNight else MalamuteColors.ChipHospitalityBorderDay
            fg = if (isDark) MalamuteColors.ChipHospitalityInkNight else MalamuteColors.ChipHospitalityInkDay
        }
        "Ski Patrol", "First Aid" -> {
            bg = if (isDark) MalamuteColors.ChipSafetyBgNight else MalamuteColors.ChipSafetyBgDay
            border = if (isDark) MalamuteColors.ChipSafetyBorderNight else MalamuteColors.ChipSafetyBorderDay
            fg = if (isDark) MalamuteColors.ChipSafetyInkNight else MalamuteColors.ChipSafetyInkDay
        }
        else -> {
            bg = MaterialTheme.colorScheme.surfaceVariant
            border = MaterialTheme.colorScheme.outline
            fg = MaterialTheme.colorScheme.onSurfaceVariant
        }
    }
    val icon = capabilityChipIconFor(label)
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = bg,
        border = BorderStroke(1.dp, border)
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 7.dp else 8.dp,
                vertical = if (compact) 3.dp else 4.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = if (compact) 11.sp else 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.sp
                ),
                color = fg,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}
