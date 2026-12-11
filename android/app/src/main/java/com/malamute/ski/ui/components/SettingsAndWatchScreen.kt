package com.malamute.ski.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.malamute.ski.diag.NavDiagEntry
import com.malamute.ski.diag.NavDiagEventType
import com.malamute.ski.diag.NavDiagSummary
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.nav.CueEvent
import com.malamute.ski.nav.CueType
import com.malamute.ski.nav.FormattedWatchAlert
import com.malamute.ski.nav.GarminAlertFormatter
import com.malamute.ski.pack.ExtractedPack
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackDownloadQueueState
import com.malamute.ski.pack.RemotePackEntry
import com.malamute.ski.routing.QueueWaitPreset
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RiderType
import com.malamute.ski.routing.UnitSystem
import com.malamute.ski.settings.MalamuteSettings
import com.malamute.ski.settings.RoutePreviewMode
import com.malamute.ski.settings.WatchNotificationFormat
import com.malamute.ski.ui.theme.MalamuteColors
import com.malamute.ski.ui.theme.MalamuteMotion
import com.malamute.ski.ui.theme.MalamuteTheme
import com.malamute.ski.ui.theme.malamuteSwitchColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

private enum class WatchPreviewSample(val label: String) {
    TURN("Turn"),
    LIFT_UNLOAD("Unload"),
    REROUTED("Avoid")
}

/**
 * Screen 5 — OS-themed Settings screen with distilled 5-section IA:
 * 1. Notifications & Watch
 * 2. On-Mountain Controls
 * 3. Rider & Routing
 * 4. Maps & Resort Packs
 * 5. Preview & Desk Testing
 * + unboxed Map & Imagery Attribution footer.
 *
 * Strictly honors Android System Light/Dark theme (`followSystemTheme = true`).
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
    downloadQueueState: PackDownloadQueueState = PackDownloadQueueState(),
    importError: String?,
    onSettingsChange: (MalamuteSettings) -> Unit,
    onRiderProfileChange: (RiderProfile) -> Unit = {},
    onSelectPack: (ExtractedPack) -> Unit,
    onRemovePack: ((ExtractedPack) -> Unit)? = null,
    onDownloadRemotePack: (RemotePackEntry) -> Unit,
    onCancelDownload: (String) -> Unit = {},
    onSyncCatalogClick: () -> Unit,
    onImportClick: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    gpxReplayError: String? = null,
    onReplayGpxClick: (() -> Unit)? = null,
    backHandlerEnabled: Boolean = true,
    hasBreadcrumbsToday: Boolean = false,
    onClearBreadcrumbsClick: () -> Unit = {},
    navDiagSummary: NavDiagSummary? = null,
    navDiagRecentFailures: List<NavDiagEntry> = emptyList(),
    onShareDiagnosticsClick: (() -> Unit)? = null,
    onClearDiagnosticsClick: (() -> Unit)? = null
) {
    BackHandler(enabled = backHandlerEnabled, onBack = onDismiss)
    val context = LocalContext.current

    MalamuteTheme(followSystemTheme = true) {
        val isDark = isSystemInDarkTheme()
        val scrollState = rememberScrollState()
        val reduceMotion = MalamuteMotion.rememberReduceMotion()
        val isScrolled by remember { derivedStateOf { scrollState.value > 0 } }
        val topBarBg by animateColorAsState(
            targetValue = if (isScrolled) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.background,
            animationSpec = tween(MalamuteMotion.durationMs(160, reduceMotion)),
            label = "settingsTopBarBackground"
        )
        val topBarDividerAlpha by animateFloatAsState(
            targetValue = if (isScrolled) 1f else 0f,
            animationSpec = tween(MalamuteMotion.durationMs(160, reduceMotion)),
            label = "settingsTopBarHairline"
        )

        var sampleKind by remember { mutableStateOf(WatchPreviewSample.TURN) }
        var watchTipsExpanded by remember { mutableStateOf(false) }
        var diagnosticsExpanded by remember { mutableStateOf(false) }
        var deskTestingExpanded by remember { mutableStateOf(false) }
        var showClearBreadcrumbsDialog by remember { mutableStateOf(false) }
        var showClearDiagnosticsDialog by remember { mutableStateOf(false) }
        var draftManifestUrl by remember(settings.manifestUrl) { mutableStateOf(settings.manifestUrl) }

        val isImperial = riderProfile.unitSystem == UnitSystem.IMPERIAL
        val sampleEvent = remember(sampleKind, isImperial) {
            buildPreviewCueEvent(sampleKind, isImperial)
        }
        val formattedWatch = remember(
            sampleEvent,
            settings.watchFormat,
            gradingSystem,
            settings.watchTurnAlertsEnabled
        ) {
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
            Column(modifier = Modifier.fillMaxSize()) {
                // Sticky Header Bar
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = topBarBg
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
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
                                text = "Settings",
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onDismiss,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            ) {
                                Text(
                                    text = "Done",
                                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outline.copy(alpha = topBarDividerAlpha)
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(scrollState)
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)
                        .navigationBarsPadding(),
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    // Section 1: Notifications & Watch
                    SettingsSection(title = "Notifications & Watch") {
                        NotificationsAndWatchCard(
                            settings = settings,
                            sampleKind = sampleKind,
                            formattedAlert = formattedWatch,
                            watchTipsExpanded = watchTipsExpanded,
                            reduceMotion = reduceMotion,
                            onSampleKindChange = { sampleKind = it },
                            onWatchAlertsToggle = { enabled ->
                                onSettingsChange(settings.copy(watchTurnAlertsEnabled = enabled))
                            },
                            onWatchFormatChange = { fmt ->
                                onSettingsChange(settings.copy(watchFormat = fmt))
                            },
                            onOpenNotificationSettings = { openNotificationAndDndSettings(context) },
                            onToggleWatchTips = { watchTipsExpanded = !watchTipsExpanded }
                        )
                    }

                    // Section 2: On-Mountain Controls
                    SettingsSection(title = "On-Mountain Controls") {
                        SettingsCard {
                            SettingsSwitchRow(
                                title = "Lock-Screen Navigation",
                                subtitle = "Show turn banner while locked (map pan disabled)",
                                checked = settings.allowLockScreenNav,
                                onCheckedChange = { enabled ->
                                    onSettingsChange(settings.copy(allowLockScreenNav = enabled))
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            SettingsSwitchRow(
                                title = "Bluetooth Media Button",
                                subtitle = "Use headset button to repeat or mute cues (off keeps music)",
                                checked = settings.captureBtMediaButton,
                                onCheckedChange = { enabled ->
                                    onSettingsChange(settings.copy(captureBtMediaButton = enabled))
                                }
                            )
                        }
                    }

                    // Section 3: Rider & Routing
                    SettingsSection(title = "Rider & Routing") {
                        SettingsCard(
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 2.dp,
                                bottom = 16.dp
                            ),
                            verticalArrangement = Arrangement.Top
                        ) {
                            val isCustomised = riderProfile.isCustomisedFromPreset
                            val resetAlpha by animateFloatAsState(
                                targetValue = if (isCustomised) 1f else 0f,
                                animationSpec = if (reduceMotion) snap() else tween(120),
                                label = "settingsResetAlpha"
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Rider Preset",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = { onRiderProfileChange(riderProfile.resetToPreset()) },
                                    enabled = isCustomised,
                                    contentPadding = PaddingValues(horizontal = 4.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .alpha(resetAlpha)
                                        .then(if (isCustomised) Modifier else Modifier.clearAndSetSemantics { hideFromAccessibility() })
                                ) {
                                    Text(
                                        text = "Reset",
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                            MalamuteSegmentedControl(
                                options = listOf(
                                    SegmentedOption(RiderType.SKIER, "Skier"),
                                    SegmentedOption(RiderType.SNOWBOARDER, "Snowboarder")
                                ),
                                selected = riderProfile.riderType,
                                onSelect = { type -> onRiderProfileChange(riderProfile.applyPreset(type)) }
                            )

                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 14.dp),
                                color = MaterialTheme.colorScheme.outline
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Max Difficulty",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = if (gradingSystem == GradingSystem.EU) "EU Piste Scale" else "NA Trail Scale",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            MaxDifficultySegmentedBar(
                                selected = riderProfile.maxDifficulty,
                                gradingSystem = gradingSystem,
                                onSelect = { tier -> onRiderProfileChange(riderProfile.copy(maxDifficulty = tier)) },
                                isNight = isDark
                            )

                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 14.dp),
                                color = MaterialTheme.colorScheme.outline
                            )

                            SettingsSwitchRow(
                                title = "Avoid Flats / Catwalks",
                                subtitle = "Skip flat traverses & run-outs",
                                checked = riderProfile.avoidCatwalks,
                                onCheckedChange = { checked ->
                                    onRiderProfileChange(riderProfile.copy(avoidCatwalks = checked))
                                },
                                verticalPadding = 6.dp
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 2.dp),
                                color = MaterialTheme.colorScheme.outline
                            )
                            SettingsSwitchRow(
                                title = "Avoid T-Bars & Surface Lifts",
                                subtitle = "Skip platters & rope tows",
                                checked = riderProfile.avoidSurfaceLifts,
                                onCheckedChange = { checked ->
                                    onRiderProfileChange(riderProfile.copy(avoidSurfaceLifts = checked))
                                },
                                verticalPadding = 6.dp
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 2.dp),
                                color = MaterialTheme.colorScheme.outline
                            )
                            SettingsSwitchRow(
                                title = "Avoid Mapped Moguls",
                                subtitle = "Prefer groomed slopes",
                                checked = riderProfile.avoidMoguls,
                                onCheckedChange = { checked ->
                                    onRiderProfileChange(riderProfile.copy(avoidMoguls = checked))
                                },
                                verticalPadding = 6.dp
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 2.dp),
                                color = MaterialTheme.colorScheme.outline
                            )
                            SettingsSwitchRow(
                                title = "Avoid Glades",
                                subtitle = "Skip tree runs",
                                checked = riderProfile.avoidGlades,
                                onCheckedChange = { checked ->
                                    onRiderProfileChange(riderProfile.copy(avoidGlades = checked))
                                },
                                verticalPadding = 6.dp
                            )

                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 14.dp),
                                color = MaterialTheme.colorScheme.outline
                            )

                            Text(
                                text = "Default Lift Wait",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            MalamuteSegmentedControl(
                                options = QueueWaitPreset.entries.map { SegmentedOption(it, it.shortLabel) },
                                selected = riderProfile.queueWaitPreset,
                                onSelect = { preset ->
                                    onRiderProfileChange(riderProfile.copy(queueWaitPreset = preset))
                                }
                            )

                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 14.dp),
                                color = MaterialTheme.colorScheme.outline
                            )

                            Text(
                                text = "Units",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            MalamuteSegmentedControl(
                                options = listOf(
                                    SegmentedOption(UnitSystem.METRIC, "Metric (m, km)"),
                                    SegmentedOption(UnitSystem.IMPERIAL, "Imperial (ft, mi)")
                                ),
                                selected = riderProfile.unitSystem,
                                onSelect = { unit ->
                                    onRiderProfileChange(riderProfile.copy(unitSystem = unit))
                                }
                            )
                        }
                    }

                    // Section 4: Maps & Resort Packs
                    SettingsSection(title = "Maps & Resort Packs") {
                        SettingsCard {
                            PackManagerSection(
                                installedPacks = installedPacks,
                                activePack = activePack,
                                remoteCatalog = remoteCatalog,
                                manifestUrl = settings.manifestUrl,
                                isSyncingCatalog = isSyncingCatalog,
                                downloadQueueState = downloadQueueState,
                                importError = importError,
                                onSelectPack = onSelectPack,
                                onRemovePack = onRemovePack,
                                onDownloadRemotePack = onDownloadRemotePack,
                                onCancelDownload = onCancelDownload,
                                onSyncCatalogClick = onSyncCatalogClick,
                                onManifestUrlChange = { url ->
                                    onSettingsChange(settings.copy(manifestUrl = url))
                                },
                                onImportClick = onImportClick,
                                embeddedInCard = true,
                                maxVisiblePacks = 3
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            SettingsSwitchRow(
                                title = "Out-of-Resort World Map",
                                subtitle = "Stream roads, lakes, towns & relief outside resort packs",
                                checked = settings.worldBasemapEnabled,
                                onCheckedChange = { enabled ->
                                    onSettingsChange(settings.copy(worldBasemapEnabled = enabled))
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            SettingsSwitchRow(
                                title = "Show Trail Color on Route",
                                subtitle = "Show difficulty colors along your route; turn off for a solid route line",
                                checked = settings.showDifficultyOnRoute,
                                onCheckedChange = { enabled ->
                                    onSettingsChange(settings.copy(showDifficultyOnRoute = enabled))
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            SettingsSwitchRow(
                                title = "Dim Off-Route Trails",
                                subtitle = "Soften unrelated runs and lifts while previewing or navigating",
                                checked = settings.dimOffRouteTrails,
                                onCheckedChange = { enabled ->
                                    onSettingsChange(settings.copy(dimOffRouteTrails = enabled))
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            SettingsSwitchRow(
                                title = "Location Breadcrumbs",
                                subtitle = "Show today's GPS track on the map",
                                checked = settings.showBreadcrumbs,
                                onCheckedChange = { enabled ->
                                    onSettingsChange(
                                        if (enabled) {
                                            settings.copy(showBreadcrumbs = true)
                                        } else {
                                            settings.copy(showBreadcrumbs = false, pocketTrackingEnabled = false)
                                        }
                                    )
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            ClearTodayBreadcrumbsRow(
                                hasBreadcrumbsToday = hasBreadcrumbsToday,
                                onClearClick = { showClearBreadcrumbsDialog = true }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            SettingsSwitchRow(
                                title = "Track Location in Pocket",
                                subtitle = if (settings.showBreadcrumbs) {
                                    "Track GPS off-screen via silent notification"
                                } else {
                                    "Enable Location Breadcrumbs to record off-screen"
                                },
                                checked = settings.showBreadcrumbs && settings.pocketTrackingEnabled,
                                enabled = settings.showBreadcrumbs,
                                onCheckedChange = { enabled ->
                                    onSettingsChange(settings.copy(pocketTrackingEnabled = enabled))
                                }
                            )
                            AnimatedVisibility(
                                visible = settings.showBreadcrumbs && settings.pocketTrackingEnabled,
                                enter = if (reduceMotion) EnterTransition.None else expandVertically() + fadeIn(),
                                exit = if (reduceMotion) ExitTransition.None else shrinkVertically() + fadeOut()
                            ) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.background,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                                ) {
                                    Text(
                                        text = "Keeps a static silent notification in your status bar outside navigation so breadcrumbs record in your pocket. Uses extra battery.",
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontSize = 12.sp,
                                            lineHeight = 16.sp
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Section 5: Preview & Desk Testing
                    SettingsSection(title = "Preview & Desk Testing") {
                        SettingsCard {
                            Text(
                                text = "Route Preview & Simulation",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            MalamuteSegmentedControl(
                                options = listOf(
                                    SegmentedOption(RoutePreviewMode.STEP_PREVIEW, RoutePreviewMode.STEP_PREVIEW.label),
                                    SegmentedOption(RoutePreviewMode.HIGH_FIDELITY_SIM, RoutePreviewMode.HIGH_FIDELITY_SIM.label)
                                ),
                                selected = settings.routePreviewMode,
                                onSelect = { mode ->
                                    onSettingsChange(settings.copy(routePreviewMode = mode))
                                }
                            )
                            Text(
                                text = when (settings.routePreviewMode) {
                                    RoutePreviewMode.STEP_PREVIEW ->
                                        "Step through turns manually — no GPS or audio"
                                    RoutePreviewMode.HIGH_FIDELITY_SIM ->
                                        "Simulated GPS movement, audio cues & watch alerts"
                                },
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )

                            AnimatedVisibility(
                                visible = settings.routePreviewMode == RoutePreviewMode.HIGH_FIDELITY_SIM,
                                enter = if (reduceMotion) EnterTransition.None else expandVertically() + fadeIn(),
                                exit = if (reduceMotion) ExitTransition.None else shrinkVertically() + fadeOut()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = "Default Speed",
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    val normalizedSpeed = MalamuteSettings.normalizeSimSpeed(settings.defaultSimSpeed)
                                    MalamuteSegmentedControl(
                                        options = MalamuteSettings.SIM_SPEED_PRESETS.map { speed ->
                                            SegmentedOption(speed, "${speed.toInt()}x")
                                        },
                                        selected = normalizedSpeed,
                                        onSelect = { speed ->
                                            onSettingsChange(settings.copy(defaultSimSpeed = speed))
                                        }
                                    )
                                }
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                            RoutingDiagnosticsDisclosureRow(
                                summary = navDiagSummary,
                                expanded = diagnosticsExpanded,
                                isDark = isDark,
                                onClick = { diagnosticsExpanded = !diagnosticsExpanded }
                            )

                            AnimatedVisibility(
                                visible = diagnosticsExpanded,
                                enter = if (reduceMotion) EnterTransition.None else expandVertically() + fadeIn(),
                                exit = if (reduceMotion) ExitTransition.None else shrinkVertically() + fadeOut()
                            ) {
                                RoutingDiagnosticsBody(
                                    summary = navDiagSummary,
                                    recentFailures = navDiagRecentFailures,
                                    onShareClick = onShareDiagnosticsClick,
                                    onClearClick = { showClearDiagnosticsDialog = true }
                                )
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                            SettingsDisclosureRow(
                                title = "Desk Testing & Custom Feed",
                                expanded = deskTestingExpanded,
                                onClick = { deskTestingExpanded = !deskTestingExpanded }
                            )

                            AnimatedVisibility(
                                visible = deskTestingExpanded,
                                enter = if (reduceMotion) EnterTransition.None else expandVertically() + fadeIn(),
                                exit = if (reduceMotion) ExitTransition.None else shrinkVertically() + fadeOut()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    val gpxEnabled = activePack != null && onReplayGpxClick != null
                                    Text(
                                        text = if (activePack != null) {
                                            "Replay a .gpx track on ${activePack.manifest?.name ?: activePack.resortId} to test cues & watch alerts."
                                        } else {
                                            "Load a resort pack first to replay a .gpx track."
                                        },
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontSize = 13.sp,
                                            lineHeight = 18.sp
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (!gpxReplayError.isNullOrBlank()) {
                                        Text(
                                            text = gpxReplayError,
                                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { onReplayGpxClick?.invoke() },
                                        enabled = gpxEnabled,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(
                                            1.dp,
                                            if (gpxEnabled) {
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
                                            tint = if (gpxEnabled) {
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

                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                                    Text(
                                        text = "Custom Pack Feed URL",
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    ManifestUrlEditorCard(
                                        draftUrl = draftManifestUrl,
                                        onDraftUrlChange = { draftManifestUrl = it },
                                        onReset = {
                                            draftManifestUrl = MalamuteSettings.DEFAULT_MANIFEST_URL
                                            onSettingsChange(settings.copy(manifestUrl = draftManifestUrl))
                                        },
                                        onSave = {
                                            val cleaned = draftManifestUrl.trim()
                                                .ifEmpty { MalamuteSettings.DEFAULT_MANIFEST_URL }
                                            draftManifestUrl = cleaned
                                            onSettingsChange(settings.copy(manifestUrl = cleaned))
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Unboxed Attribution Footer
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Map & Imagery Attribution",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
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

            if (showClearBreadcrumbsDialog) {
                AlertDialog(
                    onDismissRequest = { showClearBreadcrumbsDialog = false },
                    shape = RoundedCornerShape(28.dp),
                    containerColor = if (isDark) MalamuteColors.PillBgNight else MaterialTheme.colorScheme.surface,
                    title = {
                        Text(
                            text = "Clear today's breadcrumbs?",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    },
                    text = {
                        Text(
                            text = "Removes today's GPS breadcrumb dots from the map. This can't be undone.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { showClearBreadcrumbsDialog = false },
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        ) {
                            Text(
                                text = "Cancel",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                showClearBreadcrumbsDialog = false
                                onClearBreadcrumbsClick()
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        ) {
                            Text(
                                text = "Clear",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                )
            }

            if (showClearDiagnosticsDialog) {
                AlertDialog(
                    onDismissRequest = { showClearDiagnosticsDialog = false },
                    shape = RoundedCornerShape(28.dp),
                    containerColor = if (isDark) MalamuteColors.PillBgNight else MaterialTheme.colorScheme.surface,
                    title = {
                        Text(
                            text = "Clear routing diagnostics?",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    },
                    text = {
                        Text(
                            text = "Deletes the local .jsonl diagnostic log from this device.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { showClearDiagnosticsDialog = false },
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        ) {
                            Text(
                                text = "Cancel",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                showClearDiagnosticsDialog = false
                                onClearDiagnosticsClick?.invoke()
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        ) {
                            Text(
                                text = "Clear",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.01.em
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        content()
    }
}

@Composable
private fun SettingsCard(
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(8.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalArrangement = verticalArrangement,
            content = content
        )
    }
}

@Composable
private fun NotificationsAndWatchCard(
    settings: MalamuteSettings,
    sampleKind: WatchPreviewSample,
    formattedAlert: FormattedWatchAlert?,
    watchTipsExpanded: Boolean,
    reduceMotion: Boolean,
    onSampleKindChange: (WatchPreviewSample) -> Unit,
    onWatchAlertsToggle: (Boolean) -> Unit,
    onWatchFormatChange: (WatchNotificationFormat) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onToggleWatchTips: () -> Unit
) {
    val density = LocalDensity.current

    SettingsCard {
        SettingsSwitchRow(
            title = "Watch Turn Alerts",
            subtitle = "Smartwatch-friendly alerts for turns, lift unloads & reroutes",
            checked = settings.watchTurnAlertsEnabled,
            onCheckedChange = onWatchAlertsToggle
        )

        AnimatedVisibility(
            visible = settings.watchTurnAlertsEnabled,
            enter = if (reduceMotion) EnterTransition.None else expandVertically() + fadeIn(),
            exit = if (reduceMotion) ExitTransition.None else shrinkVertically() + fadeOut()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (density.fontScale >= 1.2f) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        WatchBezelPreview(
                            alertsEnabled = settings.watchTurnAlertsEnabled,
                            formattedAlert = formattedAlert
                        )
                        WatchSampleSegmentedControl(
                            sampleKind = sampleKind,
                            onSampleKindChange = onSampleKindChange,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        WatchBezelPreview(
                            alertsEnabled = settings.watchTurnAlertsEnabled,
                            formattedAlert = formattedAlert
                        )
                        WatchSampleSegmentedControl(
                            sampleKind = sampleKind,
                            onSampleKindChange = onSampleKindChange,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                SettingsSwitchRow(
                    title = "Show Difficulty Symbols",
                    subtitle = "Might not work on all watches",
                    checked = settings.watchFormat == WatchNotificationFormat.EMOJI_DIFFICULTY,
                    onCheckedChange = { enabled ->
                        onWatchFormatChange(
                            if (enabled) WatchNotificationFormat.EMOJI_DIFFICULTY else WatchNotificationFormat.CLEAN_TEXT
                        )
                    }
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(role = Role.Button, onClick = onOpenNotificationSettings)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.NotificationsActive,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = "Notification & DND Settings",
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        SettingsDisclosureRow(
            title = "Watch setup tips",
            expanded = watchTipsExpanded,
            onClick = onToggleWatchTips
        )

        AnimatedVisibility(
            visible = watchTipsExpanded,
            enter = if (reduceMotion) EnterTransition.None else expandVertically() + fadeIn(),
            exit = if (reduceMotion) ExitTransition.None else shrinkVertically() + fadeOut()
        ) {
            Text(
                text = "Enable app notifications during activities in your watch or companion app (not calls & texts only), and allow Malamute to bypass Do Not Disturb.",
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun WatchBezelPreview(
    alertsEnabled: Boolean,
    formattedAlert: FormattedWatchAlert?
) {
    val baseDensity = LocalDensity.current
    val watchA11yDesc = if (!alertsEnabled || formattedAlert == null) {
        "Watch preview: Alerts muted"
    } else {
        "Watch preview: ${formattedAlert.title}, ${formattedAlert.body}"
    }

    CompositionLocalProvider(
        LocalDensity provides Density(
            density = baseDensity.density,
            fontScale = baseDensity.fontScale.coerceAtMost(1.15f)
        )
    ) {
        Box(
            modifier = Modifier
                .size(112.dp)
                .clip(CircleShape)
                .background(MalamuteColors.WatchBezelOuter)
                .border(2.dp, MalamuteColors.WatchBezelBorder, CircleShape)
                .semantics(mergeDescendants = true) {
                    contentDescription = watchA11yDesc
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val rOuter = size.minDimension / 2f
                val rInner = rOuter - 5.5.dp.toPx()
                drawCircle(
                    color = MalamuteColors.WatchBezelInner,
                    radius = rInner,
                    style = Stroke(width = 3.dp.toPx())
                )
                for (i in 0 until 12) {
                    val angle = Math.toRadians(i * 30.0)
                    val p1 = Offset(
                        x = center.x + (rOuter - 2.dp.toPx()) * cos(angle).toFloat(),
                        y = center.y + (rOuter - 2.dp.toPx()) * sin(angle).toFloat()
                    )
                    val p2 = Offset(
                        x = center.x + (rOuter - 5.5.dp.toPx()) * cos(angle).toFloat(),
                        y = center.y + (rOuter - 5.5.dp.toPx()) * sin(angle).toFloat()
                    )
                    drawLine(
                        color = if (i % 3 == 0) MalamuteColors.WatchTextMuted else MalamuteColors.WatchTickMuted,
                        start = p1,
                        end = p2,
                        strokeWidth = if (i % 3 == 0) 1.5.dp.toPx() else 1.dp.toPx()
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(96.dp)
                    .clip(CircleShape)
                    .background(MalamuteColors.WatchMipScreen)
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                if (!alertsEnabled || formattedAlert == null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "WATCH OFF",
                            color = MalamuteColors.WatchTextMuted,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Alerts muted",
                            color = MalamuteColors.WatchTextDim,
                            fontSize = 8.5.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "MALAMUTE",
                            color = MalamuteColors.AlpenglowNight,
                            fontSize = 7.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.08.em,
                            maxLines = 1
                        )
                        Text(
                            text = formattedAlert.title,
                            color = Color.White,
                            fontSize = 10.sp,
                            lineHeight = 11.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.SansSerif,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 10.sp,
                                lineHeight = 11.5.sp,
                                fontFeatureSettings = "tnum"
                            )
                        )
                        Text(
                            text = formattedAlert.body,
                            color = MalamuteColors.WatchTextSecondary,
                            fontSize = 8.5.sp,
                            lineHeight = 10.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 8.5.sp,
                                lineHeight = 10.sp,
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
private fun WatchSampleSegmentedControl(
    sampleKind: WatchPreviewSample,
    onSampleKindChange: (WatchPreviewSample) -> Unit,
    modifier: Modifier = Modifier
) {
    MalamuteSegmentedControl(
        options = WatchPreviewSample.entries.map { SegmentedOption(it, it.label) },
        selected = sampleKind,
        onSelect = onSampleKindChange,
        modifier = modifier,
        compact = true
    )
}

@Composable
private fun SettingsDisclosureRow(
    title: String,
    expanded: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = if (expanded) "Collapse $title" else "Expand $title",
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    verticalPadding: Dp = 2.dp,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .toggleable(
                value = checked,
                enabled = enabled,
                onValueChange = onCheckedChange,
                role = Role.Switch
            )
            .padding(vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                ),
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                }
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                ),
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                },
                maxLines = if (LocalDensity.current.fontScale >= 1.2f) 3 else 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = null,
            colors = malamuteSwitchColors()
        )
    }
}

@Composable
private fun ClearTodayBreadcrumbsRow(
    hasBreadcrumbsToday: Boolean,
    onClearClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = "Clear Today's Breadcrumbs",
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                ),
                color = if (hasBreadcrumbsToday) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                }
            )
            Text(
                text = if (hasBreadcrumbsToday) {
                    "Recorded today · resets automatically overnight"
                } else {
                    "No breadcrumbs recorded today"
                },
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                ),
                color = if (hasBreadcrumbsToday) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                },
                maxLines = if (LocalDensity.current.fontScale >= 1.2f) 3 else 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        OutlinedButton(
            onClick = onClearClick,
            enabled = hasBreadcrumbsToday,
            modifier = Modifier.defaultMinSize(minWidth = 68.dp, minHeight = 48.dp),
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(
                1.dp,
                if (hasBreadcrumbsToday) {
                    MaterialTheme.colorScheme.outline
                } else {
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                }
            ),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.error,
                disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text(
                text = "Clear",
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                ),
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun RoutingDiagnosticsDisclosureRow(
    summary: NavDiagSummary?,
    expanded: Boolean,
    isDark: Boolean,
    onClick: () -> Unit
) {
    val totalEvents = summary?.totalEvents ?: 0
    val failureCount = summary?.failureCount ?: 0
    val totalBytes = summary?.totalBytes ?: 0L
    val summarySubtitle = if (totalEvents == 0) {
        "No routing or navigation events recorded"
    } else {
        val evLabel = if (totalEvents == 1) "event" else "events"
        val failLabel = if (failureCount == 1) "failure" else "failures"
        "$totalEvents $evLabel · $failureCount $failLabel · ${formatDiagBytes(totalBytes)}"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Routing Diagnostics",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
                if (failureCount > 0) {
                    Surface(
                        modifier = Modifier.align(Alignment.CenterVertically),
                        shape = CircleShape,
                        color = if (isDark) MalamuteColors.ChipSafetyBgNight else MalamuteColors.ChipSafetyBgDay,
                        border = BorderStroke(
                            1.dp,
                            if (isDark) MalamuteColors.ChipSafetyBorderNight else MalamuteColors.ChipSafetyBorderDay
                        )
                    ) {
                        Text(
                            text = "$failureCount failed",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = if (isDark) MalamuteColors.ChipSafetyInkNight else MalamuteColors.ChipSafetyInkDay,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Text(
                text = summarySubtitle,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (LocalDensity.current.fontScale >= 1.2f) 3 else 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = if (expanded) "Collapse Routing Diagnostics" else "Expand Routing Diagnostics",
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun RoutingDiagnosticsBody(
    summary: NavDiagSummary?,
    recentFailures: List<NavDiagEntry>,
    onShareClick: (() -> Unit)?,
    onClearClick: () -> Unit
) {
    val totalEvents = summary?.totalEvents ?: 0
    val shownFailures = remember(recentFailures) { recentFailures.take(5) }
    val fontScale = LocalDensity.current.fontScale
    val hasLogs = totalEvents > 0

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.background,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Recent Failures",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (shownFailures.isNotEmpty()) {
                        Text(
                            text = "Latest ${shownFailures.size}",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 11.5.sp,
                                fontFeatureSettings = "tnum"
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                when {
                    totalEvents == 0 -> {
                        Text(
                            text = "Local .jsonl ring buffer is empty. Captures route requests, reroutes, and errors on-device.",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    shownFailures.isEmpty() -> {
                        Text(
                            text = "No recent routing or navigation failures.",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    else -> {
                        shownFailures.forEachIndexed { idx, entry ->
                            if (idx > 0) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = formatDiagFailureTitle(entry),
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = formatDiagTime(entry.timestampMs),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                                Text(
                                    text = formatDiagFailureContext(entry),
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        if (fontScale >= 1.2f) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DiagnosticsShareButton(
                    enabled = hasLogs && onShareClick != null,
                    onClick = { onShareClick?.invoke() },
                    modifier = Modifier.fillMaxWidth()
                )
                DiagnosticsClearButton(
                    label = "Clear Log",
                    enabled = hasLogs,
                    onClick = onClearClick,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DiagnosticsShareButton(
                    enabled = hasLogs && onShareClick != null,
                    onClick = { onShareClick?.invoke() },
                    modifier = Modifier.weight(1f)
                )
                DiagnosticsClearButton(
                    label = "Clear",
                    enabled = hasLogs,
                    onClick = onClearClick,
                    modifier = Modifier.defaultMinSize(minWidth = 88.dp)
                )
            }
        }
    }
}

@Composable
private fun DiagnosticsShareButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.defaultMinSize(minHeight = 48.dp),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            1.dp,
            if (enabled) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.onSurface,
            disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Icon(
            imageVector = Icons.Default.Share,
            contentDescription = null,
            tint = if (enabled) MaterialTheme.colorScheme.primary else LocalContentColor.current,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = "Share Log (.jsonl)",
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DiagnosticsClearButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.defaultMinSize(minHeight = 48.dp),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            1.dp,
            if (enabled) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.error,
            disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.Delete,
            contentDescription = null,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            ),
            maxLines = 1,
            softWrap = false
        )
    }
}

private fun formatDiagBytes(bytes: Long): String = if (bytes < 1024L) {
    "$bytes B"
} else {
    String.format(Locale.US, "%.1f KB", bytes / 1024.0)
}

private fun formatDiagTime(timestampMs: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(timestampMs))

private fun formatDiagFailureTitle(entry: NavDiagEntry): String = when (entry.eventType) {
    NavDiagEventType.PREVIEW_NO_ROUTE -> "No route found"
    NavDiagEventType.AUTO_REROUTE_FAILED -> "Off-route reroute failed"
    NavDiagEventType.MANUAL_DETOUR_FAILED -> "Detour failed"
    else -> entry.eventType.name
}

private fun formatDiagFailureContext(entry: NavDiagEntry): String =
    listOfNotNull(
        entry.resortId?.takeIf { it.isNotBlank() },
        entry.destinationLabel?.takeIf { it.isNotBlank() },
        entry.failureReason?.takeIf { it.isNotBlank() }
    ).joinToString(" · ").ifBlank { entry.detail ?: "Diagnostic failure" }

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
