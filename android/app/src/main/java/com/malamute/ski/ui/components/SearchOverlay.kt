package com.malamute.ski.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.routing.SearchDestination
import com.malamute.ski.ui.theme.MalamuteColors
import com.malamute.ski.ui.theme.MalamuteTheme
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * Full-screen OS-themed (Android System Light/Dark) destination search overlay.
 *
 * Accepts pre-filtered [items] and optional [parsedGpsMatch] so search indexing and GPS parsing
 * remain decoupled from UI rendering.
 */
@Composable
fun SearchOverlay(
    query: String,
    onQueryChange: (String) -> Unit,
    items: List<SearchDestination>,
    parsedGpsMatch: SearchDestination.Coordinates?,
    baseDestination: SearchDestination?,
    gradingSystem: GradingSystem,
    overlay: GraphOverlay,
    onSelectDestination: (SearchDestination) -> Unit,
    onPickPinOnMap: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    backHandlerEnabled: Boolean = true
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        delay(80L)
        runCatching { focusRequester.requestFocus() }
        keyboardController?.show()
    }

    val clearFocusAndHideKeyboard = {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }
    val dismissAndHideKeyboard = {
        clearFocusAndHideKeyboard()
        onDismiss()
    }
    val selectAndHideKeyboard: (SearchDestination) -> Unit = { dest ->
        clearFocusAndHideKeyboard()
        onSelectDestination(dest)
    }
    val pickPinAndHideKeyboard = {
        clearFocusAndHideKeyboard()
        onPickPinOnMap()
    }
    BackHandler(enabled = backHandlerEnabled, onBack = dismissAndHideKeyboard)

    MalamuteTheme(followSystemTheme = true) {
        val isDark = isSystemInDarkTheme()
        val lifts = remember(items) { items.filterIsInstance<SearchDestination.Lift>() }
        val runs = remember(items) { items.filterIsInstance<SearchDestination.RunOrBowl>() }
        val pois = remember(items) { items.filterIsInstance<SearchDestination.Poi>() }

        Surface(
            modifier = modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
            ) {
                // Top search input bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        IconButton(
                            onClick = dismissAndHideKeyboard,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    OutlinedTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 56.dp)
                            .focusRequester(focusRequester),
                        placeholder = {
                            Text(
                                text = "Search lifts, runs, lodges, GPS...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        trailingIcon = if (query.isNotEmpty()) {
                            {
                                IconButton(
                                    onClick = { onQueryChange("") },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Clear search",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(28.dp),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                val first = parsedGpsMatch
                                    ?: lifts.firstOrNull()
                                    ?: runs.firstOrNull()
                                    ?: pois.firstOrNull()
                                if (first != null) {
                                    selectAndHideKeyboard(first)
                                }
                            }
                        )
                    )
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 4.dp,
                        bottom = 24.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Instant GPS coordinate match card
                    if (parsedGpsMatch != null) {
                        item(key = "gps_match") {
                            GpsMatchCard(
                                match = parsedGpsMatch,
                                onClick = { selectAndHideKeyboard(parsedGpsMatch) }
                            )
                        }
                    }

                    // Quick action cards: Back to Base / Car + Pick Pin on Map
                    item(key = "quick_actions") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Max),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            QuickDestinationCard(
                                title = "Back to Base / Car",
                                subtitle = baseDestination?.title ?: "No base point",
                                icon = Icons.Default.DirectionsCar,
                                emphasized = baseDestination != null,
                                enabled = baseDestination != null,
                                onClick = {
                                    baseDestination?.let(selectAndHideKeyboard)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            )
                            QuickDestinationCard(
                                title = "Pick Pin on Map",
                                subtitle = "Tap any trail or spot",
                                icon = Icons.Default.LocationOn,
                                emphasized = false,
                                enabled = true,
                                onClick = pickPinAndHideKeyboard,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                            )
                        }
                    }

                    if (lifts.isNotEmpty()) {
                        item(key = "hdr_lifts") {
                            SearchSectionHeader(title = "Lifts", count = lifts.size)
                        }
                        items(lifts, key = { "lift_${it.id}" }) { lift ->
                            SearchDestinationRow(
                                item = lift,
                                gradingSystem = gradingSystem,
                                isAvoided = overlay.isAvoided(lift.logicalEntityId),
                                isLiveHold = overlay.isLiveHold(lift.logicalEntityId),
                                isLiveClosed = overlay.isLiveClosed(lift.logicalEntityId),
                                isDark = isDark,
                                onClick = { selectAndHideKeyboard(lift) }
                            )
                        }
                    }

                    if (runs.isNotEmpty()) {
                        item(key = "hdr_runs") {
                            SearchSectionHeader(title = "Runs & Bowls", count = runs.size)
                        }
                        items(runs, key = { "run_${it.id}" }) { run ->
                            SearchDestinationRow(
                                item = run,
                                gradingSystem = gradingSystem,
                                isAvoided = overlay.isAvoided(run.logicalEntityId),
                                isLiveHold = overlay.isLiveHold(run.logicalEntityId),
                                isLiveClosed = overlay.isLiveClosed(run.logicalEntityId),
                                isDark = isDark,
                                onClick = { selectAndHideKeyboard(run) }
                            )
                        }
                    }

                    if (pois.isNotEmpty()) {
                        item(key = "hdr_pois") {
                            SearchSectionHeader(title = "Lodges & POIs", count = pois.size)
                        }
                        items(pois, key = { "poi_${it.id}" }) { poi ->
                            SearchDestinationRow(
                                item = poi,
                                gradingSystem = gradingSystem,
                                isDark = isDark,
                                onClick = { selectAndHideKeyboard(poi) }
                            )
                        }
                    }

                    if (items.isEmpty() && parsedGpsMatch == null && query.isNotBlank()) {
                        item(key = "empty_search") {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 12.dp),
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "No matching lifts, runs, or lodges",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "Try another trail name or paste GPS coordinates such as 50.1163, -122.9574.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GpsMatchCard(
    match: SearchDestination.Coordinates,
    onClick: () -> Unit
) {
    val coordLine = String.format(Locale.US, "%.5f, %.5f", match.lat, match.lon)
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                modifier = Modifier.size(40.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primary
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.MyLocation,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = match.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = coordLine,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                )
            }
            Text(
                text = "ROUTE",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun QuickDestinationCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    emphasized: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val containerColor = when {
        !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        emphasized -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surface
    }
    val borderColor = when {
        !enabled -> MaterialTheme.colorScheme.outline
        emphasized -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline
    }
    val contentTint = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
        emphasized -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }

    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.defaultMinSize(minHeight = 68.dp),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(if (emphasized && enabled) 1.5.dp else 1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (emphasized && enabled) MaterialTheme.colorScheme.primary else contentTint,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                    color = contentTint,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                color = contentTint.copy(alpha = 0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SearchSectionHeader(
    title: String,
    count: Int
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
            color = MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = "$count",
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SearchDestinationRow(
    item: SearchDestination,
    gradingSystem: GradingSystem,
    isAvoided: Boolean = false,
    isLiveHold: Boolean = false,
    isLiveClosed: Boolean = false,
    isDark: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 60.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (item) {
                is SearchDestination.RunOrBowl -> {
                    Box(
                        modifier = Modifier.size(36.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        DifficultyBadge(
                            difficulty = item.difficulty,
                            gradingSystem = gradingSystem,
                            pisteRef = item.pisteRef,
                            size = 24.dp,
                            haloColor = MaterialTheme.colorScheme.surface,
                            isNight = isDark
                        )
                    }
                }
                is SearchDestination.Lift -> {
                    Surface(
                        modifier = Modifier.size(36.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Terrain,
                                contentDescription = "Lift",
                                tint = if (isDark) MalamuteColors.LiftSlateNight else MalamuteColors.LiftSlate,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
                is SearchDestination.Poi -> {
                    Surface(
                        modifier = Modifier.size(36.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = poiIconFor(item.poi.category),
                                contentDescription = item.subtitle,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
                is SearchDestination.Coordinates -> {
                    Surface(
                        modifier = Modifier.size(36.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.MyLocation,
                                contentDescription = "Coordinates",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            when {
                isLiveClosed -> {
                    Surface(
                        shape = CircleShape,
                        color = MalamuteColors.ClosureCrimson
                    ) {
                        Text(
                            text = "CLOSED",
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                isLiveHold -> {
                    Surface(
                        shape = CircleShape,
                        color = if (isDark) {
                            MalamuteColors.HoldAmberContainerNight
                        } else {
                            MalamuteColors.HoldAmberContainer
                        }
                    ) {
                        Text(
                            text = "ON HOLD",
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                            color = if (isDark) {
                                MalamuteColors.HoldAmberOnContainerNight
                            } else {
                                MalamuteColors.HoldAmberOnContainer
                            },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                isAvoided -> {
                    Surface(
                        shape = CircleShape,
                        color = if (isDark) MalamuteColors.HoldToEndNightBg else MalamuteColors.SlateInk
                    ) {
                        Text(
                            text = "AVOIDED",
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun poiIconFor(category: String): ImageVector = when (category.lowercase()) {
    "parking" -> Icons.Default.LocalParking
    "restaurant", "cafe", "bar", "lodge" -> Icons.Default.Restaurant
    "information" -> Icons.Default.Info
    else -> Icons.Default.Place
}
