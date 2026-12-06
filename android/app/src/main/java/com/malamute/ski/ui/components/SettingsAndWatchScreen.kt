package com.malamute.ski.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.nav.CueEvent
import com.malamute.ski.nav.CueType
import com.malamute.ski.nav.GarminAlertFormatter
import com.malamute.ski.pack.ExtractedPack
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.RemotePackEntry
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.UnitSystem
import com.malamute.ski.settings.MalamuteSettings
import com.malamute.ski.settings.RoutePreviewMode
import com.malamute.ski.settings.WatchNotificationFormat
import com.malamute.ski.ui.theme.MalamuteColors
import com.malamute.ski.ui.theme.MalamuteTheme
import com.malamute.ski.ui.theme.malamuteSwitchColors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private enum class WatchPreviewSample(val label: String) {
    TURN("Turn"),
    LIFT_UNLOAD("Unload"),
    REROUTED("Avoid")
}

/**
 * Screen 5 — OS-themed Garmin Watch Preview, Hardware Settings, and Resort Pack Manager.
 *
 * Strictly honors Android System Light/Dark theme (`followSystemTheme = true`) independently
 * of the 2D map Daylight/Night mode.
 */
@Composable
fun SettingsAndWatchScreen(
    settings: MalamuteSettings,
    riderProfile: RiderProfile,
    gradingSystem: GradingSystem,
    installedPacks: List<ExtractedPack>,
    activePack: ExtractedPack?,
    remoteCatalog: List<RemotePackEntry>,
    isSyncingCatalog: Boolean,
    downloadState: PackDownloadState,
    importError: String?,
    onSettingsChange: (MalamuteSettings) -> Unit,
    onUnitSystemChange: (UnitSystem) -> Unit,
    onOpenRiderProfile: () -> Unit,
    onSelectPack: (ExtractedPack) -> Unit,
    onDownloadRemotePack: (RemotePackEntry) -> Unit,
    onSyncCatalogClick: () -> Unit,
    onImportClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    gpxReplayError: String? = null,
    onReplayGpxClick: (() -> Unit)? = null,
    backHandlerEnabled: Boolean = true
) {
    BackHandler(enabled = backHandlerEnabled, onBack = onDismiss)
    val context = LocalContext.current

    MalamuteTheme(followSystemTheme = true) {
        var sampleKind by remember { mutableStateOf(WatchPreviewSample.TURN) }
        val isImperial = riderProfile.unitSystem == UnitSystem.IMPERIAL
        val sampleEvent = remember(sampleKind, isImperial) {
            buildPreviewCueEvent(sampleKind, isImperial)
        }
        val formattedWatch = remember(sampleEvent, settings.watchFormat, gradingSystem, settings.watchTurnAlertsEnabled) {
            if (!settings.watchTurnAlertsEnabled) {
                null
            } else {
                GarminAlertFormatter.format(
                    event = sampleEvent,
                    format = settings.watchFormat,
                    gradingSystem = gradingSystem
                )
            }
        }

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
                // Header bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = "Watch, Packs & Settings",
                        style = MaterialTheme.typography.headlineMedium.copy(fontSize = 21.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp)
                        .navigationBarsPadding(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 1. Live Garmin Watch Preview & Controls Card
                    GarminWatchPreviewCard(
                        settings = settings,
                        sampleKind = sampleKind,
                        formattedAlert = formattedWatch,
                        onSampleKindChange = { sampleKind = it },
                        onWatchAlertsToggle = { enabled ->
                            onSettingsChange(settings.copy(watchTurnAlertsEnabled = enabled))
                        },
                        onWatchFormatChange = { fmt ->
                            onSettingsChange(settings.copy(watchFormat = fmt))
                        },
                        onOpenNotificationSettings = { openNotificationAndDndSettings(context) }
                    )

                    // 2. Navigation, Lock Screen, BT Media Button & Units Card
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SettingsSwitchRow(
                                title = "Allow Lock-Screen Nav",
                                subtitle = "Show banner on lock screen (pan locked)",
                                checked = settings.allowLockScreenNav,
                                onCheckedChange = { enabled ->
                                    onSettingsChange(settings.copy(allowLockScreenNav = enabled))
                                }
                            )

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                            SettingsSwitchRow(
                                title = "Capture BT Media Button",
                                subtitle = "Headset repeats/mutes cues (off keeps music)",
                                checked = settings.captureBtMediaButton,
                                onCheckedChange = { enabled ->
                                    onSettingsChange(settings.copy(captureBtMediaButton = enabled))
                                }
                            )

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(IntrinsicSize.Max),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    SettingsSegmentPill(
                                        label = "Metric (m, km)",
                                        selected = riderProfile.unitSystem == UnitSystem.METRIC,
                                        onClick = { onUnitSystemChange(UnitSystem.METRIC) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                    )
                                    SettingsSegmentPill(
                                        label = "Imperial (ft, mi)",
                                        selected = riderProfile.unitSystem == UnitSystem.IMPERIAL,
                                        onClick = { onUnitSystemChange(UnitSystem.IMPERIAL) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                    )
                                }
                                RiderProfileLinkRow(riderProfile = riderProfile, onClick = onOpenRiderProfile)
                            }
                        }
                    }

                    // 3. Route Preview & Simulation Card
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Route Preview & Simulation",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(IntrinsicSize.Max),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SettingsSegmentPill(
                                    label = RoutePreviewMode.STEP_PREVIEW.label,
                                    selected = settings.routePreviewMode == RoutePreviewMode.STEP_PREVIEW,
                                    onClick = {
                                        onSettingsChange(settings.copy(routePreviewMode = RoutePreviewMode.STEP_PREVIEW))
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                )
                                SettingsSegmentPill(
                                    label = RoutePreviewMode.HIGH_FIDELITY_SIM.label,
                                    selected = settings.routePreviewMode == RoutePreviewMode.HIGH_FIDELITY_SIM,
                                    onClick = {
                                        onSettingsChange(settings.copy(routePreviewMode = RoutePreviewMode.HIGH_FIDELITY_SIM))
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                )
                            }
                            Text(
                                text = when (settings.routePreviewMode) {
                                    RoutePreviewMode.STEP_PREVIEW ->
                                        "Google Maps-style turn stepping, no GPS or audio"
                                    RoutePreviewMode.HIGH_FIDELITY_SIM ->
                                        "Live GPS stream, audio cues & Garmin watch alerts"
                                },
                                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            if (settings.routePreviewMode == RoutePreviewMode.HIGH_FIDELITY_SIM) {
                                Text(
                                    text = "Default Speed",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(IntrinsicSize.Max),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    for (speed in MalamuteSettings.SIM_SPEED_PRESETS) {
                                        val isSelected = abs(
                                            MalamuteSettings.normalizeSimSpeed(settings.defaultSimSpeed) - speed
                                        ) < 0.01
                                        SettingsSegmentPill(
                                            label = "${speed.toInt()}x",
                                            selected = isSelected,
                                            onClick = {
                                                onSettingsChange(settings.copy(defaultSimSpeed = speed))
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                        )
                                    }
                                }

                                if (onReplayGpxClick != null) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                    Text(
                                        text = if (activePack != null) {
                                            "Desk-test cues & watch alerts on ${activePack.manifest?.name ?: activePack.resortId} using a .gpx track."
                                        } else {
                                            "Load a resort pack first to replay a .gpx track."
                                        },
                                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (!gpxReplayError.isNullOrBlank()) {
                                        Text(
                                            text = gpxReplayError,
                                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = onReplayGpxClick,
                                        enabled = activePack != null,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(
                                            1.dp,
                                            if (activePack != null) {
                                                MaterialTheme.colorScheme.outline
                                            } else {
                                                MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                                            }
                                        ),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            contentColor = MaterialTheme.colorScheme.onSurface,
                                            disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                        ),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = null,
                                            tint = if (activePack != null) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                LocalContentColor.current
                                            },
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Replay .gpx Track",
                                            style = MaterialTheme.typography.labelLarge.copy(
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 4. Resort Pack Manager & GitHub Releases Card
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        PackManagerSection(
                            installedPacks = installedPacks,
                            activePack = activePack,
                            remoteCatalog = remoteCatalog,
                            manifestUrl = settings.manifestUrl,
                            isSyncingCatalog = isSyncingCatalog,
                            downloadState = downloadState,
                            importError = importError,
                            onSelectPack = onSelectPack,
                            onDownloadRemotePack = onDownloadRemotePack,
                            onSyncCatalogClick = onSyncCatalogClick,
                            onManifestUrlChange = { url ->
                                onSettingsChange(settings.copy(manifestUrl = url))
                            },
                            onImportClick = onImportClick,
                            modifier = Modifier.padding(14.dp)
                        )
                    }

                    // 5. Out-of-Resort World Map Toggle & Attribution
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SettingsSwitchRow(
                                title = "Out-of-Resort World Map",
                                subtitle = "Stream roads, lakes, towns & relief outside resort packs",
                                checked = settings.worldBasemapEnabled,
                                onCheckedChange = { enabled ->
                                    onSettingsChange(settings.copy(worldBasemapEnabled = enabled))
                                }
                            )

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Map & Imagery Attribution",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Basemap: OpenFreeMap © OpenMapTiles · OSM · Terrain Tiles by Mapzen. Online Aerial View tiles: Esri, Maxar, Earthstar Geographics, and the GIS User Community. Offline ski trails, lifts, and routing: OpenStreetMap contributors.",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun GarminWatchPreviewCard(
    settings: MalamuteSettings,
    sampleKind: WatchPreviewSample,
    formattedAlert: com.malamute.ski.nav.FormattedWatchAlert?,
    onSampleKindChange: (WatchPreviewSample) -> Unit,
    onWatchAlertsToggle: (Boolean) -> Unit,
    onWatchFormatChange: (WatchNotificationFormat) -> Unit,
    onOpenNotificationSettings: () -> Unit
) {
    val density = LocalDensity.current
    val isDark = isSystemInDarkTheme()

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Watch Turn Alerts",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Garmin fēnix 7 buzz on Turns, Unload & Reroute",
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(
                    checked = settings.watchTurnAlertsEnabled,
                    onCheckedChange = onWatchAlertsToggle,
                    colors = malamuteSwitchColors()
                )
            }

            if (density.fontScale >= 1.2f) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Fenix7WatchBezelPreview(
                        alertsEnabled = settings.watchTurnAlertsEnabled,
                        formattedAlert = formattedAlert
                    )
                    WatchSampleAndFormatColumn(
                        sampleKind = sampleKind,
                        formattedAlert = formattedAlert,
                        alertsEnabled = settings.watchTurnAlertsEnabled,
                        watchFormat = settings.watchFormat,
                        onSampleKindChange = onSampleKindChange,
                        onWatchFormatChange = onWatchFormatChange
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Fenix7WatchBezelPreview(
                        alertsEnabled = settings.watchTurnAlertsEnabled,
                        formattedAlert = formattedAlert
                    )
                    WatchSampleAndFormatColumn(
                        sampleKind = sampleKind,
                        formattedAlert = formattedAlert,
                        alertsEnabled = settings.watchTurnAlertsEnabled,
                        watchFormat = settings.watchFormat,
                        onSampleKindChange = onSampleKindChange,
                        onWatchFormatChange = onWatchFormatChange,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 2-line Fenix 7 Setup Checklist (matching DESIGN.md §5) + DND helper
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = if (isDark) MalamuteColors.NightSubbar else MalamuteColors.PorcelainSubbar
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Fenix 7: enable Smart Notifications > During Activity > Apps (not Calls & Texts only), and allow Malamute to bypass phone Do Not Disturb.",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = onOpenNotificationSettings,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.NotificationsActive,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Notification & DND Settings",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Fenix7WatchBezelPreview(
    alertsEnabled: Boolean,
    formattedAlert: com.malamute.ski.nav.FormattedWatchAlert?
) {
    val baseDensity = LocalDensity.current

    CompositionLocalProvider(
        LocalDensity provides Density(
            density = baseDensity.density,
            fontScale = baseDensity.fontScale.coerceAtMost(1.15f)
        )
    ) {
        Box(
            modifier = Modifier
                .size(136.dp)
                .clip(CircleShape)
                .background(MalamuteColors.WatchBezelOuter)
                .border(2.dp, MalamuteColors.WatchBezelBorder, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val rOuter = size.minDimension / 2f
                val rInner = rOuter - 7.dp.toPx()
                drawCircle(
                    color = MalamuteColors.WatchBezelInner,
                    radius = rInner,
                    style = Stroke(width = 3.5.dp.toPx())
                )
                for (i in 0 until 12) {
                    val angle = Math.toRadians(i * 30.0)
                    val p1 = Offset(
                        x = center.x + (rOuter - 2.5.dp.toPx()) * cos(angle).toFloat(),
                        y = center.y + (rOuter - 2.5.dp.toPx()) * sin(angle).toFloat()
                    )
                    val p2 = Offset(
                        x = center.x + (rOuter - 7.dp.toPx()) * cos(angle).toFloat(),
                        y = center.y + (rOuter - 7.dp.toPx()) * sin(angle).toFloat()
                    )
                    drawLine(
                        color = if (i % 3 == 0) MalamuteColors.WatchTextMuted else MalamuteColors.WatchTickMuted,
                        start = p1,
                        end = p2,
                        strokeWidth = if (i % 3 == 0) 2.dp.toPx() else 1.dp.toPx()
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(116.dp)
                    .clip(CircleShape)
                    .background(MalamuteColors.WatchMipScreen)
                    .padding(horizontal = 12.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                if (!alertsEnabled || formattedAlert == null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "WATCH OFF",
                            color = MalamuteColors.WatchTextMuted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Alerts muted",
                            color = MalamuteColors.WatchTextDim,
                            fontSize = 9.5.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "MALAMUTE",
                            color = MalamuteColors.AlpenglowNight,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.08.em,
                            maxLines = 1
                        )
                        Text(
                            text = formattedAlert.title,
                            color = Color.White,
                            fontSize = 11.5.sp,
                            lineHeight = 13.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.SansSerif,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 11.5.sp,
                                fontFeatureSettings = "tnum"
                            )
                        )
                        Text(
                            text = formattedAlert.body,
                            color = MalamuteColors.WatchTextSecondary,
                            fontSize = 9.5.sp,
                            lineHeight = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 9.5.sp,
                                fontFeatureSettings = "tnum"
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WatchSampleAndFormatColumn(
    sampleKind: WatchPreviewSample,
    formattedAlert: com.malamute.ski.nav.FormattedWatchAlert?,
    alertsEnabled: Boolean,
    watchFormat: WatchNotificationFormat,
    onSampleKindChange: (WatchPreviewSample) -> Unit,
    onWatchFormatChange: (WatchNotificationFormat) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            for (sample in WatchPreviewSample.entries) {
                val selected = sample == sampleKind
                // 48dp touch envelope wrapping 36dp visual capsule
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable { onSampleKindChange(sample) },
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 36.dp),
                        shape = CircleShape,
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.background,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                        )
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = sample.label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = 10.5.sp,
                                    fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold
                                ),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (fmt in WatchNotificationFormat.entries) {
                val selected = watchFormat == fmt
                Surface(
                    onClick = { onWatchFormatChange(fmt) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.background,
                    border = BorderStroke(
                        width = if (selected) 1.5.dp else 1.dp,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                    )
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = fmt.label,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (selected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        val countSummary = if (alertsEnabled && formattedAlert != null) {
            "${formattedAlert.title.length}/26 title · ${formattedAlert.body.length}/55 body"
        } else {
            "Channel 2 suppressed"
        }
        Text(
            text = countSummary,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontFeatureSettings = "tnum"
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RiderProfileLinkRow(
    riderProfile: RiderProfile,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.background,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Rider Profile",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${riderProfile.riderType.displayLabel} · Max ${riderProfile.maxDifficulty.displayLabel} · ${riderProfile.queueWaitPreset.shortLabel}",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 12.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Open Rider Profile",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .toggleable(
                value = checked,
                onValueChange = onCheckedChange,
                role = Role.Switch
            )
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.5.sp
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 12.sp,
                    lineHeight = 15.sp
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = malamuteSwitchColors()
        )
    }
}

@Composable
private fun SettingsSegmentPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = 48.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.background,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        )
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    fontFeatureSettings = "tnum"
                ),
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun buildPreviewCueEvent(sample: WatchPreviewSample, isImperial: Boolean): CueEvent {
    val distLabel = if (isImperial) "390ft" else "120m"
    return when (sample) {
        WatchPreviewSample.TURN -> CueEvent(
            routeUuid = "preview",
            stepUuid = "preview-turn",
            type = CueType.ACTION,
            spokenText = "Turn right onto Meadowlark",
            garminTitle = "RIGHT · $distLabel",
            garminBody = "Meadowlark (Blue) · Next: Panorama Exp",
            distanceMeters = 120.0,
            targetName = "Meadowlark",
            timestampMs = 0L,
            targetDifficulty = RawDifficulty.BLUE,
            nextAfterName = "Panorama Exp"
        )

        WatchPreviewSample.LIFT_UNLOAD -> CueEvent(
            routeUuid = "preview",
            stepUuid = "preview-unload",
            type = CueType.LIFT_UNLOAD,
            spokenText = "Approaching summit. Unload left onto Meadowlark.",
            garminTitle = "UNLOAD LEFT · $distLabel",
            garminBody = "Meadowlark (Blue) · Summit ahead",
            distanceMeters = 120.0,
            targetName = "Meadowlark",
            timestampMs = 0L,
            targetDifficulty = RawDifficulty.BLUE
        )

        WatchPreviewSample.REROUTED -> CueEvent(
            routeUuid = "preview",
            stepUuid = "preview-reroute",
            type = CueType.REROUTED,
            spokenText = "Avoiding Meadowlark. Rerouted via Timberline.",
            garminTitle = "AVOID: Meadowlark",
            garminBody = "Via Timberline (+2m)",
            distanceMeters = 0.0,
            targetName = "Timberline",
            timestampMs = 0L,
            closedTrailName = "Meadowlark",
            bypassTrailName = "Timberline",
            rerouteDeltaMinutes = 2
        )
    }
}

private fun openNotificationAndDndSettings(context: Context) {
    val appSettingsIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val dndFallback = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val genericFallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(appSettingsIntent) }
        .onFailure {
            runCatching { context.startActivity(dndFallback) }
                .onFailure { runCatching { context.startActivity(genericFallback) } }
        }
}
