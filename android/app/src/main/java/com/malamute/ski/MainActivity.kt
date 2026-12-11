package com.malamute.ski

import android.Manifest
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.graphics.Color as AndroidColor
import android.location.Location
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Loop
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Forest
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.malamute.ski.diag.NavDiagEntry
import com.malamute.ski.diag.NavDiagSummary
import com.malamute.ski.diag.NavDiagnosticsLogger
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.NodeKind
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.graph.canonicalPoiCategory
import com.malamute.ski.graph.isSyntheticEntityId
import com.malamute.ski.map.DemSample
import com.malamute.ski.map.MapCameraMode
import com.malamute.ski.map.MapLightingMode
import com.malamute.ski.map.MapTapTarget
import com.malamute.ski.map.SkiMapView
import com.malamute.ski.map.TerrainDemSampler
import com.malamute.ski.map.emptyPackStyleJson
import com.malamute.ski.nav.ActiveNavUiSnapshot
import com.malamute.ski.nav.AndroidCueSpeaker
import com.malamute.ski.nav.BreadcrumbTracker
import com.malamute.ski.nav.BtMediaButtonController
import com.malamute.ski.nav.GarminNotificationManager
import com.malamute.ski.nav.GpxParser
import com.malamute.ski.nav.HardwareLocationDataSource
import com.malamute.ski.nav.MalamuteNavService
import com.malamute.ski.nav.NavServiceCommand
import com.malamute.ski.nav.NavServiceCommandBus
import com.malamute.ski.nav.NavSessionMode
import com.malamute.ski.nav.ResortBoundedLocationSource
import com.malamute.ski.nav.RiderMotionTracker
import com.malamute.ski.nav.ServiceMode
import com.malamute.ski.nav.SkiCueScheduler
import com.malamute.ski.nav.SkiLocationProvider
import com.malamute.ski.nav.SkiNavigationSession
import com.malamute.ski.nav.SkiRouteAdapter
import com.malamute.ski.nav.SkiRouteSimulationController
import com.malamute.ski.nav.SkiStepMeta
import com.malamute.ski.nav.normalizeBearing
import com.malamute.ski.nav.withSynthesizedSpeedAccuracy
import com.malamute.ski.pack.ExtractedPack
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackDownloadQueueController
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.pack.PackRepository
import com.malamute.ski.pack.RemotePackEntry
import com.malamute.ski.routing.DestinationSearch
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.PoiSearchFilter
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RouteDestination
import com.malamute.ski.routing.RouteOrigin
import com.malamute.ski.routing.RouteSearchResult
import com.malamute.ski.routing.RouteStepBuilder
import com.malamute.ski.routing.SearchDestination
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.routing.SkiRouter
import com.malamute.ski.routing.StepKind
import com.malamute.ski.routing.UnitSystem
import com.malamute.ski.routing.VirtualEdgeSplitter
import com.malamute.ski.settings.MalamutePreferencesStore
import com.malamute.ski.settings.MalamuteSettings
import com.malamute.ski.settings.RoutePreviewMode
import com.malamute.ski.ui.components.AvoidUndoSnackbar
import com.malamute.ski.ui.components.AvoidedEntityDisplayItem
import com.malamute.ski.ui.components.AvoidedItemsSheet
import com.malamute.ski.ui.components.DestinationBadgeMeta
import com.malamute.ski.ui.components.DifficultyBadge
import com.malamute.ski.ui.components.MapLightingRailButton
import com.malamute.ski.ui.components.MapOrientationRailButton
import com.malamute.ski.ui.components.MapRecenterRailButton
import com.malamute.ski.ui.components.NavigationScreen
import com.malamute.ski.ui.components.PackManagerSheet
import com.malamute.ski.ui.components.PoiCapabilityChip
import com.malamute.ski.ui.components.RoutePreviewSheet
import com.malamute.ski.ui.components.SearchOverlay
import com.malamute.ski.ui.components.SettingsAndWatchScreen
import com.malamute.ski.ui.components.SkiLiftIcon
import com.malamute.ski.ui.components.SkiPoiIcon
import com.malamute.ski.ui.components.UnitFormatter
import com.malamute.ski.ui.components.formatPoiCategoryLabel
import com.malamute.ski.ui.components.isSafetyPoiCategory
import com.malamute.ski.ui.theme.MalamuteColors
import com.malamute.ski.ui.theme.MalamuteMotion
import com.malamute.ski.ui.theme.MalamuteTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import java.io.File
import java.io.InputStream
import kotlin.math.roundToInt

internal data class ActiveRouteTarget(
    val title: String,
    val destination: RouteDestination,
    val pinPoint: GeoPoint? = null,
    val badgeMeta: DestinationBadgeMeta = DestinationBadgeMeta.Pin
)

internal fun SearchDestination.toDestinationBadgeMeta(): DestinationBadgeMeta = when (this) {
    is SearchDestination.Poi -> if (id.startsWith("base_poi:")) {
        DestinationBadgeMeta.BaseCar
    } else {
        DestinationBadgeMeta.Poi(poi.category)
    }
    is SearchDestination.RunOrBowl -> DestinationBadgeMeta.RunOrBowl(difficulty, pisteRef)
    is SearchDestination.Lift -> DestinationBadgeMeta.Lift
    is SearchDestination.Coordinates -> DestinationBadgeMeta.Coordinates
}

internal fun MapTapTarget.Poi.toRouteDestination(title: String): RouteDestination =
    if (poi.anchorNodeId >= 0L) {
        RouteDestination.PoiTarget(poi)
    } else {
        RouteDestination.SurfacePoint(poi.lat, poi.lon, title)
    }

private data class PendingAvoidUndo(
    val token: Long,
    val entityId: String,
    val name: String,
    val previousOverlay: GraphOverlay,
    val previousFastDurationS: Double?,
    val statusSubtitle: String,
    val secondsRemaining: Int,
    val previousSkiRoute: SkiRoute? = null,
    val previousPreviewRoute: SkiRoute? = null
)

private sealed interface ExploreBottomSlotState {
    data object BaseQuiet : ExploreBottomSlotState
    data class SelectedFeature(val tap: MapTapTarget) : ExploreBottomSlotState
    data class AvoidUndo(val undo: PendingAvoidUndo) : ExploreBottomSlotState
}

class MainActivity : ComponentActivity() {
    private var latestIntentState by mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        latestIntentState = intent
        enableEdgeToEdge()
        setContent {
            MalamuteApp(launchIntent = latestIntentState)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        latestIntentState = intent
    }
}

@Composable
fun MalamuteApp(
    initialStyleDaylightUri: String? = null,
    initialStyleFlatlightUri: String? = null,
    initialCenter: LatLng = LatLng(37.6308, -119.0326),
    initialZoom: Double = 13.0,
    launchIntent: Intent? = null
) {
    val context = LocalContext.current
    val activity = context as? ComponentActivity
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val prefsStore = remember(context) { MalamutePreferencesStore(context) }
    var appSettings by remember { mutableStateOf(prefsStore.load()) }
    val latestSettings by rememberUpdatedState(appSettings)
    val reduceMotion = MalamuteMotion.rememberReduceMotion()

    var cameraMode by remember { mutableStateOf(MapCameraMode.FOLLOW_NORTH_UP) }
    var exploreOrientationMode by remember { mutableStateOf(MapCameraMode.FOLLOW_NORTH_UP) }
    var lastNavOrientationMode by remember { mutableStateOf(MapCameraMode.FOLLOW_COURSE_UP) }
    var inPlaceBearingSeq by remember { mutableIntStateOf(0) }
    var inPlaceBearingTarget by remember { mutableStateOf<Pair<Int, Double>?>(null) }
    var centerTriggerNonce by remember { mutableIntStateOf(0) }
    var lightingMode by remember { mutableStateOf(appSettings.mapLightingMode) }
    var mapCenter by remember { mutableStateOf(initialCenter) }
    var mapZoom by remember { mutableStateOf(initialZoom) }

    val connectivityManager = remember(context) {
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }
    var isNetworkValidated by remember(connectivityManager) {
        mutableStateOf(checkNetworkValidated(connectivityManager))
    }
    var hasAerialTileError by remember { mutableStateOf(false) }
    var showAerialOfflinePill by remember { mutableStateOf(false) }

    DisposableEffect(connectivityManager) {
        val cm = connectivityManager ?: return@DisposableEffect onDispose {}
        val mainHandler = Handler(Looper.getMainLooper())
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                mainHandler.post { isNetworkValidated = checkNetworkValidated(cm) }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                val validated = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                mainHandler.post { isNetworkValidated = validated }
            }

            override fun onLost(network: Network) {
                mainHandler.post { isNetworkValidated = false }
            }
        }
        val registered = runCatching {
            cm.registerDefaultNetworkCallback(callback)
            true
        }.getOrDefault(false)
        onDispose {
            if (registered) {
                runCatching { cm.unregisterNetworkCallback(callback) }
            }
            mainHandler.removeCallbacksAndMessages(null)
        }
    }

    var installedPacks by remember { mutableStateOf<List<ExtractedPack>>(emptyList()) }
    val latestInstalledPacks by rememberUpdatedState(installedPacks)
    var activePack by remember { mutableStateOf<ExtractedPack?>(null) }
    val latestActivePack by rememberUpdatedState(activePack)
    var latestDownloadedPack by remember { mutableStateOf<ExtractedPack?>(null) }
    var skiGraph by remember { mutableStateOf<SkiGraph?>(null) }
    var aerialStyleUri by remember { mutableStateOf<String?>(null) }
    var packImportError by remember { mutableStateOf<String?>(null) }
    var remoteCatalog by remember { mutableStateOf<List<RemotePackEntry>>(emptyList()) }
    var isSyncingCatalog by remember { mutableStateOf(false) }
    val packDownloadQueue = remember(context, scope) {
        PackDownloadQueueController(
            scope = scope,
            installer = { entry, onInstalling, onProgress ->
                PackRepository.downloadAndInstall(
                    context = context,
                    manifestUrl = latestSettings.manifestUrl,
                    entry = entry,
                    onInstalling = onInstalling,
                    onProgress = onProgress
                )
            },
            isResortInstalled = { resortId ->
                latestInstalledPacks.any { it.resortId == resortId }
            },
            onCompleted = { pack, _ ->
                val wasActiveResort = latestActivePack?.resortId == pack.resortId
                if (!wasActiveResort) {
                    withContext(Dispatchers.IO) {
                        PackExtractor.pruneSupersededPacks(context.filesDir, pack.resortId, pack.packHash)
                    }
                }
                val refreshed = withContext(Dispatchers.IO) {
                    PackExtractor.listInstalledPacks(context.filesDir)
                }
                installedPacks = refreshed
                latestDownloadedPack = pack
                if (wasActiveResort) {
                    activePack = pack
                }
            },
            onError = { entry, err ->
                packImportError = err.message ?: "Failed to download ${entry.name}"
            }
        )
    }
    val downloadQueueState by packDownloadQueue.state.collectAsState()
    var consumedAutomationIntent by remember { mutableStateOf<Intent?>(null) }
    var activeDetourJob by remember { mutableStateOf<Job?>(null) }

    var riderProfile by remember { mutableStateOf(prefsStore.loadRiderProfile()) }
    fun updateRiderProfile(updated: RiderProfile) {
        riderProfile = updated
        prefsStore.saveRiderProfile(updated)
    }
    var graphOverlay by remember { mutableStateOf(GraphOverlay()) }
    var userOriginPoint by remember { mutableStateOf<GeoPoint?>(null) }

    var selectedTapTarget by remember { mutableStateOf<MapTapTarget?>(null) }
    var pinDemSampleState by remember {
        mutableStateOf<Pair<Pair<String?, MapTapTarget.Pin>, DemSample?>?>(null)
    }
    var pickPinMode by remember { mutableStateOf(false) }

    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedPoiFilter by remember { mutableStateOf<PoiSearchFilter?>(null) }
    val demSampler = remember(activePack) {
        activePack?.demMbtiles?.takeIf { it.isFile }?.let { TerrainDemSampler(it) }
    }
    var showPackManager by remember { mutableStateOf(false) }
    var showSettingsScreen by remember { mutableStateOf(false) }
    var showAvoidedSheet by remember { mutableStateOf(false) }

    var activeTarget by remember { mutableStateOf<ActiveRouteTarget?>(null) }
    val latestActiveTarget by rememberUpdatedState(activeTarget)
    var routeResult by remember { mutableStateOf(RouteSearchResult(emptyList())) }
    var selectedRouteIndex by remember { mutableIntStateOf(0) }
    var exploreTopOverlayPx by remember { mutableIntStateOf(0) }
    var exploreBottomOverlayPx by remember { mutableIntStateOf(0) }
    var previewTopOverlayPx by remember { mutableIntStateOf(0) }
    var previewSheetHeightPx by remember { mutableIntStateOf(0) }
    var navTopOverlayPx by remember { mutableIntStateOf(0) }
    var navBottomCenterPx by remember { mutableIntStateOf(0) }
    var baseEtaSeconds by remember { mutableStateOf<Double?>(null) }

    var pendingAvoidUndo by remember { mutableStateOf<PendingAvoidUndo?>(null) }
    var navSessionMode by remember { mutableStateOf<NavSessionMode?>(null) }
    val latestNavSessionMode by rememberUpdatedState(navSessionMode)
    var stepPreviewRoute by remember { mutableStateOf<SkiRoute?>(null) }
    var stepPreviewIndex by remember { mutableIntStateOf(0) }
    val isNavShellVisible = navSessionMode != null
    val isActiveLiveOrSim = navSessionMode == NavSessionMode.LIVE || navSessionMode == NavSessionMode.HIGH_FIDELITY_SIM
    val latestIsActiveLiveOrSim by rememberUpdatedState(isActiveLiveOrSim)
    var navHintMessage by remember { mutableStateOf<String?>(null) }

    val keyguardManager = remember(context) {
        context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
    }
    var isKeyguardLocked by remember {
        mutableStateOf(keyguardManager?.isKeyguardLocked == true)
    }

    val diagnosticsLogger = remember(context) { NavDiagnosticsLogger(context) }
    val motionTracker = remember { RiderMotionTracker() }
    val breadcrumbTracker = remember(context) { BreadcrumbTracker(context) }
    val breadcrumbSnapshot by breadcrumbTracker.snapshot.collectAsState()
    var breadcrumbAgeTick by remember { mutableIntStateOf(0) }
    var diagRefreshNonce by remember { mutableIntStateOf(0) }
    var navDiagSummary by remember { mutableStateOf<NavDiagSummary?>(null) }
    var navDiagRecentFailures by remember { mutableStateOf<List<NavDiagEntry>>(emptyList()) }
    var hasOriginAnchorOverride by remember { mutableStateOf(false) }
    val latestHasOriginAnchorOverride by rememberUpdatedState(hasOriginAnchorOverride)
    var lastLoggedPreviewKey by remember { mutableStateOf<String?>(null) }
    val latestSkiGraph by rememberUpdatedState(skiGraph)

    LaunchedEffect(demSampler) {
        motionTracker.setDemSampler(demSampler)
    }

    val hardwareLocationSource = remember(context) {
        ResortBoundedLocationSource(
            upstream = HardwareLocationDataSource(context),
            bboxProvider = { skiGraph?.manifest?.bbox }
        )
    }
    val navLocationProvider = remember(hardwareLocationSource) {
        SkiLocationProvider(upstream = hardwareLocationSource)
    }
    val cueSpeaker = remember(context) {
        AndroidCueSpeaker(context = context, scope = scope)
    }
    val cueScheduler = remember(cueSpeaker) {
        SkiCueScheduler(cueSpeaker = cueSpeaker)
    }
    val garminNotificationManager = remember(context) {
        GarminNotificationManager(context = context) { latestSettings }
    }
    val navSession = remember(
        navLocationProvider,
        cueScheduler,
        garminNotificationManager,
        motionTracker,
        diagnosticsLogger
    ) {
        SkiNavigationSession(
            locationProvider = navLocationProvider,
            cueScheduler = cueScheduler,
            graphProvider = { skiGraph },
            scope = scope,
            garminNotificationManager = garminNotificationManager,
            motionTracker = motionTracker,
            diagnosticsLogger = diagnosticsLogger
        )
    }
    val navUiState by navSession.uiState.collectAsState()
    val routeSimulator = remember(navLocationProvider, scope) {
        SkiRouteSimulationController(
            locationProvider = navLocationProvider,
            scope = scope
        )
    }
    val isSimulating by routeSimulator.isSimulating.collectAsState()
    val latestIsSimulating by rememberUpdatedState(isSimulating)
    val isSimulationPaused by routeSimulator.isPaused.collectAsState()
    val simulationSpeedMultiplier by routeSimulator.speedMultiplier.collectAsState()
    var gpxReplayError by remember { mutableStateOf<String?>(null) }

    var isLifecycleStarted by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    var pendingPocketPermissionPrompt by remember { mutableStateOf(false) }
    var permissionGrantEpoch by remember { mutableIntStateOf(0) }

    DisposableEffect(navLocationProvider, diagnosticsLogger) {
        navLocationProvider.jumpGuard.setOnJumpRejectedListener { jumpEvent ->
            diagnosticsLogger.logGpsJumpRejected(latestSkiGraph?.manifest?.resort_id, jumpEvent)
            diagRefreshNonce++
        }
        onDispose {
            navLocationProvider.jumpGuard.setOnJumpRejectedListener(null)
        }
    }

    val shouldCollectLocationUpdates = shouldCollectLocationUpdates(
        isLifecycleStarted = isLifecycleStarted,
        showBreadcrumbs = appSettings.showBreadcrumbs,
        isActiveLiveOrSim = isActiveLiveOrSim,
        pocketTrackingEnabled = appSettings.pocketTrackingEnabled
    )
    LaunchedEffect(shouldCollectLocationUpdates) {
        if (!shouldCollectLocationUpdates) return@LaunchedEffect
        navLocationProvider.rawLocationUpdates.collect { loc ->
            val isSimulatedOrAnchor = latestIsSimulating ||
                navLocationProvider.isUpstreamSuppressed.value ||
                loc.provider == "malamute-anchor" ||
                loc.provider == "gpx-replay" ||
                loc.provider == "malamute-step-skip"
            if (!isSimulatedOrAnchor) {
                val mode = latestNavSessionMode
                if (!latestHasOriginAnchorOverride) {
                    userOriginPoint = GeoPoint(loc.latitude, loc.longitude)
                }
                val g = latestSkiGraph
                val updateMotion = mode == null || mode == NavSessionMode.STEP_PREVIEW
                val recordBc = latestSettings.showBreadcrumbs && g != null
                if (updateMotion || recordBc) {
                    withContext(Dispatchers.IO) {
                        if (updateMotion) {
                            motionTracker.onLocation(loc, g)
                        }
                        if (g != null && latestSettings.showBreadcrumbs) {
                            breadcrumbTracker.recordLocation(
                                resortId = g.manifest.resort_id,
                                location = loc,
                                alreadyGuarded = true,
                                resortBbox = g.manifest.bbox
                            )
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(isLifecycleStarted, appSettings.showBreadcrumbs, breadcrumbSnapshot.totalPointCount) {
        if (!isLifecycleStarted || !appSettings.showBreadcrumbs || breadcrumbSnapshot.totalPointCount < 2) {
            return@LaunchedEffect
        }
        while (true) {
            delay(60_000L)
            breadcrumbAgeTick++
        }
    }

    LaunchedEffect(showSettingsScreen, diagRefreshNonce) {
        if (showSettingsScreen) {
            val (sum, failures) = withContext(Dispatchers.IO) {
                diagnosticsLogger.summary() to diagnosticsLogger.recentFailures(5)
            }
            navDiagSummary = sum
            navDiagRecentFailures = failures
        }
    }

    val btMediaController = remember(context, navSession) {
        BtMediaButtonController(
            context = context,
            onRepeatCue = {
                navSession.repeatCue()?.let { cue ->
                    navHintMessage = cue.spokenText
                }
            },
            onToggleMute = {
                navSession.toggleMute(playEarcon = true)
            }
        )
    }

    val navPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        navLocationProvider.refreshPermissions()
        permissionGrantEpoch++
        val hasLoc = HardwareLocationDataSource.hasLocationPermission(context)
        if (pendingPocketPermissionPrompt) {
            pendingPocketPermissionPrompt = false
            if (!hasLoc && latestSettings.pocketTrackingEnabled) {
                val reverted = latestSettings.copy(pocketTrackingEnabled = false)
                appSettings = reverted
                prefsStore.save(reverted)
            }
        }
        val isForeground = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        when {
            latestIsActiveLiveOrSim -> {
                val isLap = latestActiveTarget?.destination is RouteDestination.LiftLapTarget
                MalamuteNavService.startIfPermitted(
                    context = context,
                    isForeground = isForeground,
                    mode = ServiceMode.ACTIVE_NAVIGATION,
                    isLapMode = isLap
                )
            }
            latestSettings.showBreadcrumbs && latestSettings.pocketTrackingEnabled -> {
                MalamuteNavService.startIfPermitted(
                    context = context,
                    isForeground = isForeground,
                    mode = ServiceMode.PASSIVE_POCKET
                )
            }
        }
    }

    DisposableEffect(lifecycleOwner, context, keyguardManager) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    isLifecycleStarted = true
                    isKeyguardLocked = keyguardManager?.isKeyguardLocked == true
                    if (!prefsStore.hasPromptedLocationOnStart() &&
                        !HardwareLocationDataSource.hasLocationPermission(context)
                    ) {
                        prefsStore.markLocationPromptedOnStart()
                        navPermissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    isLifecycleStarted = true
                    isKeyguardLocked = keyguardManager?.isKeyguardLocked == true
                    navLocationProvider.refreshPermissions()
                    val persistedPocket = prefsStore.load().pocketTrackingEnabled
                    if (latestSettings.pocketTrackingEnabled != persistedPocket) {
                        appSettings = latestSettings.copy(pocketTrackingEnabled = persistedPocket)
                    }
                    when (
                        resolveResumeServiceReconciliationMode(
                            isActiveLiveOrSim = latestIsActiveLiveOrSim,
                            showBreadcrumbs = latestSettings.showBreadcrumbs,
                            pocketTrackingEnabled = persistedPocket,
                            isServiceRunning = MalamuteNavService.isServiceRunning
                        )
                    ) {
                        ServiceMode.ACTIVE_NAVIGATION -> {
                            val isLap = latestActiveTarget?.destination is RouteDestination.LiftLapTarget
                            MalamuteNavService.startIfPermitted(
                                context = context,
                                isForeground = true,
                                mode = ServiceMode.ACTIVE_NAVIGATION,
                                isLapMode = isLap
                            )
                        }
                        ServiceMode.PASSIVE_POCKET -> {
                            MalamuteNavService.startIfPermitted(
                                context = context,
                                isForeground = true,
                                mode = ServiceMode.PASSIVE_POCKET
                            )
                        }
                        null -> Unit
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    isLifecycleStarted = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                isKeyguardLocked = keyguardManager?.isKeyguardLocked == true
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    LaunchedEffect(Unit) {
        MalamuteNavService.passiveStopEvents.collect {
            if (latestSettings.pocketTrackingEnabled) {
                val updated = latestSettings.copy(pocketTrackingEnabled = false)
                appSettings = updated
                prefsStore.save(updated)
            }
            MalamuteNavService.stop(context)
        }
    }

    val isActiveLapNav = isActiveLiveOrSim && activeTarget?.destination is RouteDestination.LiftLapTarget
    LaunchedEffect(
        isActiveLiveOrSim,
        isActiveLapNav,
        appSettings.showBreadcrumbs,
        appSettings.pocketTrackingEnabled,
        isLifecycleStarted,
        permissionGrantEpoch
    ) {
        val shouldPassivePocket = !isActiveLiveOrSim &&
            appSettings.showBreadcrumbs &&
            appSettings.pocketTrackingEnabled
        when {
            isActiveLiveOrSim -> {
                MalamuteNavService.startIfPermitted(
                    context = context,
                    isForeground = isLifecycleStarted,
                    mode = ServiceMode.ACTIVE_NAVIGATION,
                    isLapMode = isActiveLapNav
                )
            }
            shouldPassivePocket -> {
                MalamuteNavService.startIfPermitted(
                    context = context,
                    isForeground = isLifecycleStarted,
                    mode = ServiceMode.PASSIVE_POCKET
                )
            }
            else -> {
                MalamuteNavService.stop(context)
            }
        }
    }

    LaunchedEffect(navSession) {
        NavServiceCommandBus.commands.collect { cmd ->
            when (cmd) {
                NavServiceCommand.REPEAT_CUE -> {
                    navSession.repeatCue()?.let { cue ->
                        navHintMessage = cue.spokenText
                    }
                }
                NavServiceCommand.TOGGLE_MUTE -> {
                    navSession.toggleMute(playEarcon = false)
                }
            }
        }
    }

    LaunchedEffect(isActiveLiveOrSim, appSettings.captureBtMediaButton) {
        btMediaController.setEnabled(isActiveLiveOrSim && appSettings.captureBtMediaButton)
    }

    DisposableEffect(navSession, btMediaController, cueSpeaker, routeSimulator) {
        onDispose {
            routeSimulator.stop()
            navSession.stopNavigation(reason = "DISPOSED")
            MalamuteNavService.stop(context)
            btMediaController.release()
            cueSpeaker.shutdown()
            navLocationProvider.close()
        }
    }

    LaunchedEffect(isSimulating, navUiState.routeUuid, navUiState.activeSkiRoute, navUiState.lapRolloverCount) {
        if (isSimulating) {
            routeSimulator.onActiveRouteUpdated(
                newRoute = navUiState.activeSkiRoute,
                newRouteUuid = navUiState.routeUuid,
                lapRolloverCount = navUiState.lapRolloverCount
            )
        }
    }

    LaunchedEffect(navHintMessage) {
        if (!navHintMessage.isNullOrBlank()) {
            delay(1800L)
            navHintMessage = null
        }
    }

    fun resolveUserOrigin(graph: SkiGraph, fallback: GeoPoint): RouteOrigin =
        if (hasOriginAnchorOverride) {
            RouteOrigin.SurfacePoint(fallback.lat, fallback.lon)
        } else {
            VirtualEdgeSplitter.resolveRouteOrigin(
                graph = graph,
                motionTracker = motionTracker,
                fallbackLat = fallback.lat,
                fallbackLon = fallback.lon
            )
        }

    fun startActiveNavigation(
        graph: SkiGraph,
        target: ActiveRouteTarget,
        route: SkiRoute,
        simulate: Boolean = false,
        gpxReplayPoints: List<com.malamute.ski.nav.GpxTrackPoint>? = null,
        startStepIndex: Int = 0
    ) {
        routeSimulator.stop()
        val isReplay = simulate || !gpxReplayPoints.isNullOrEmpty()
        navLocationProvider.setUpstreamSuppressed(isReplay)
        val clampedStepIdx = if (route.steps.isNotEmpty()) {
            startStepIndex.coerceIn(0, route.steps.lastIndex)
        } else {
            0
        }
        val stepStartPt = if (simulate && clampedStepIdx > 0) {
            route.steps.getOrNull(clampedStepIdx)?.geometry?.firstOrNull()
        } else {
            null
        }
        val startPt = when {
            !gpxReplayPoints.isNullOrEmpty() -> GeoPoint(gpxReplayPoints.first().lat, gpxReplayPoints.first().lon)
            simulate -> stepStartPt
                ?: route.geometry.firstOrNull()
                ?: userOriginPoint
                ?: GeoPoint(graph.manifest.centerLat, graph.manifest.centerLon)
            else -> userOriginPoint
                ?: route.geometry.firstOrNull()
                ?: GeoPoint(graph.manifest.centerLat, graph.manifest.centerLon)
        }
        val stepGeomForBearing = if (simulate && clampedStepIdx > 0) {
            route.steps.getOrNull(clampedStepIdx)?.geometry?.takeIf { it.size >= 2 } ?: route.geometry
        } else {
            route.geometry
        }
        val nextPt = stepGeomForBearing.firstOrNull {
            GeoMath.haversineMeters(startPt.lat, startPt.lon, it.lat, it.lon) > 1.0
        }
        val initialBearing = if (nextPt != null) {
            normalizeBearing(GeoMath.bearingDegrees(startPt.lat, startPt.lon, nextPt.lat, nextPt.lon).toFloat())
        } else {
            0f
        }
        val startLoc = Location("malamute-anchor").apply {
            latitude = startPt.lat
            longitude = startPt.lon
            time = gpxReplayPoints?.firstOrNull()?.timeMs ?: System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            accuracy = 5.0f
            bearing = initialBearing
            speed = 0.0f
            withSynthesizedSpeedAccuracy(0.5f)
        }
        navLocationProvider.emitLocation(startLoc)
        lastNavOrientationMode = MapCameraMode.FOLLOW_COURSE_UP
        cameraMode = MapCameraMode.FOLLOW_COURSE_UP
        pendingAvoidUndo = null
        stepPreviewRoute = null
        stepPreviewIndex = 0
        if (simulate) {
            routeSimulator.setSpeedMultiplier(latestSettings.defaultSimSpeed)
        }
        val routeUuid = navSession.startNavigation(
            graph = graph,
            route = route,
            destination = target.destination,
            profile = riderProfile,
            overlay = graphOverlay
        )
        if (simulate && clampedStepIdx > 0) {
            navSession.advanceStepsFromStart(clampedStepIdx)
        }
        navSessionMode = if (isReplay) NavSessionMode.HIGH_FIDELITY_SIM else NavSessionMode.LIVE
        if (!gpxReplayPoints.isNullOrEmpty()) {
            routeSimulator.startGpxReplay(gpxReplayPoints)
        } else if (simulate) {
            routeSimulator.startRouteSimulation(route, routeUuid, startStepIndex = clampedStepIdx)
        }

        val isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        val hasLocation = HardwareLocationDataSource.hasLocationPermission(context)
        val hasNotif = GarminNotificationManager.hasPostNotificationsPermission(context)
        val isLapNav = target.destination is RouteDestination.LiftLapTarget
        if (hasLocation) {
            MalamuteNavService.startIfPermitted(
                context = context,
                isForeground = isResumed,
                mode = ServiceMode.ACTIVE_NAVIGATION,
                isLapMode = isLapNav
            )
        }
        val needLocationPrompt = !isReplay && !hasLocation
        val needNotifPrompt = !hasNotif && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            (!isReplay || latestSettings.watchTurnAlertsEnabled)
        if (needLocationPrompt || needNotifPrompt) {
            val missing = buildList {
                if (needLocationPrompt) {
                    add(Manifest.permission.ACCESS_FINE_LOCATION)
                    add(Manifest.permission.ACCESS_COARSE_LOCATION)
                }
                if (needNotifPrompt) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }.toTypedArray()
            if (missing.isNotEmpty()) {
                navPermissionLauncher.launch(missing)
            }
        }
    }

    fun endActiveNavigation(
        returnToRoutePreview: Boolean = false,
        endReason: String? = null
    ) {
        val reason = endReason ?: when {
            navUiState.isComplete -> "ARRIVED"
            navSessionMode == NavSessionMode.HIGH_FIDELITY_SIM && returnToRoutePreview -> "SIM_EXIT"
            else -> "USER_HOLD_END"
        }
        activeDetourJob?.cancel()
        routeSimulator.stop()
        navSession.stopNavigation(reason = reason)
        if (latestSettings.showBreadcrumbs && latestSettings.pocketTrackingEnabled) {
            MalamuteNavService.startIfPermitted(
                context = context,
                isForeground = isLifecycleStarted,
                mode = ServiceMode.PASSIVE_POCKET
            )
        } else {
            MalamuteNavService.stop(context)
        }
        btMediaController.setEnabled(false)
        navSessionMode = null
        stepPreviewRoute = null
        stepPreviewIndex = 0
        pendingAvoidUndo = null
        if (!returnToRoutePreview) {
            activeTarget = null
            selectedRouteIndex = 0
        }
        cameraMode = if (returnToRoutePreview) exploreOrientationMode else MapCameraMode.FREE_PAN
    }

    fun enterStepPreview(route: SkiRoute, startStepIndex: Int = 0) {
        activeDetourJob?.cancel()
        val maxIdx = (route.steps.size - 1).coerceAtLeast(0)
        stepPreviewRoute = route
        stepPreviewIndex = startStepIndex.coerceIn(0, maxIdx)
        lastNavOrientationMode = MapCameraMode.FOLLOW_COURSE_UP
        cameraMode = MapCameraMode.FOLLOW_COURSE_UP
        pendingAvoidUndo = null
        navSessionMode = NavSessionMode.STEP_PREVIEW
    }

    fun exitStepPreview() {
        activeDetourJob?.cancel()
        stepPreviewRoute = null
        stepPreviewIndex = 0
        pendingAvoidUndo = null
        navSessionMode = null
        cameraMode = exploreOrientationMode
    }

    fun openRoutePreview(target: ActiveRouteTarget) {
        pickPinMode = false
        selectedTapTarget = null
        showSearch = false
        activeTarget = target
        selectedRouteIndex = 0
        cameraMode = exploreOrientationMode
    }

    // Discover & auto-import any .skipack in app files, external files dir, debug assets, or debuggable launch intent
    LaunchedEffect(launchIntent) {
        val currentActive = activePack
        val allowPruneAtStartup = currentActive == null
        val (packs, chosen) = withContext(Dispatchers.IO) {
            PackExtractor.cleanupTrash(context.filesDir)
            val newlyImported = autoImportAvailableSkipacks(context, launchIntent, allowPruneAtStartup)
            val all = PackExtractor.listInstalledPacks(context.filesDir)
            val currentStillInstalled = currentActive?.let { cur ->
                all.firstOrNull { it.resortId == cur.resortId && it.packHash == cur.packHash }
            }
            val preferred = newlyImported.lastOrNull()
                ?: currentStillInstalled
                ?: all.firstOrNull { it.resortId == "mammoth" }
                ?: all.firstOrNull()
            all to preferred
        }
        installedPacks = packs
        if (chosen != null && chosen != activePack) {
            activePack = chosen
        }
    }

    // Load SkiGraph and resolved aerial style whenever activePack changes
    LaunchedEffect(activePack) {
        activeDetourJob?.cancel()
        selectedTapTarget = null
        pinDemSampleState = null
        lastLoggedPreviewKey = null
        val pack = activePack
        if (pack == null) {
            routeSimulator.stop()
            navSession.stopNavigation(reason = "PACK_SWITCH")
            if (latestSettings.showBreadcrumbs && latestSettings.pocketTrackingEnabled) {
                MalamuteNavService.startIfPermitted(
                    context = context,
                    isForeground = isLifecycleStarted,
                    mode = ServiceMode.PASSIVE_POCKET
                )
            } else {
                MalamuteNavService.stop(context)
            }
            btMediaController.setEnabled(false)
            navSessionMode = null
            stepPreviewRoute = null
            stepPreviewIndex = 0
            skiGraph = null
            graphOverlay = GraphOverlay()
            activeTarget = null
            routeResult = RouteSearchResult(emptyList())
            selectedRouteIndex = 0
            selectedTapTarget = null
            pinDemSampleState = null
            pickPinMode = false
            pendingAvoidUndo = null
            showAvoidedSheet = false
            baseEtaSeconds = null
            hasOriginAnchorOverride = false
            motionTracker.reset()
            val fixtureAerial = withContext(Dispatchers.IO) {
                PackExtractor.resolveAerialStyleFile(context, null)
            }
            aerialStyleUri = fixtureAerial?.let { Uri.fromFile(it).toString() }
            return@LaunchedEffect
        }
        val loadedPair = withContext(Dispatchers.IO) {
            val g = runCatching { SkiGraphStore.load(pack.rootDir) }.getOrNull() ?: return@withContext null
            val aerialFile = PackExtractor.resolveAerialStyleFile(context, pack)
            breadcrumbTracker.setActiveResort(g.manifest.resort_id, g.manifest.bbox)
            g to aerialFile
        } ?: return@LaunchedEffect
        val (loaded, resolvedAerialFile) = loadedPair
        aerialStyleUri = resolvedAerialFile?.let { Uri.fromFile(it).toString() }

        routeSimulator.stop()
        navSession.stopNavigation(reason = "PACK_SWITCH")
        if (latestSettings.showBreadcrumbs && latestSettings.pocketTrackingEnabled) {
            MalamuteNavService.startIfPermitted(
                context = context,
                isForeground = isLifecycleStarted,
                mode = ServiceMode.PASSIVE_POCKET
            )
        } else {
            MalamuteNavService.stop(context)
        }
        motionTracker.reset()
        navSessionMode = null
        stepPreviewRoute = null
        stepPreviewIndex = 0
        skiGraph = loaded
        graphOverlay = GraphOverlay()
        activeTarget = null
        routeResult = RouteSearchResult(emptyList())
        selectedTapTarget = null
        pinDemSampleState = null
        selectedPoiFilter = null
        pendingAvoidUndo = null
        showAvoidedSheet = false

        val pendingDebugIntent = launchIntent?.takeIf {
            isDebuggableApp(context) && it !== consumedAutomationIntent
        }
        val intentOrigLat = pendingDebugIntent?.getDoubleExtra("origin_lat", Double.NaN) ?: Double.NaN
        val intentOrigLon = pendingDebugIntent?.getDoubleExtra("origin_lon", Double.NaN) ?: Double.NaN
        val hasIntentOrigin = !intentOrigLat.isNaN() && !intentOrigLon.isNaN()
        hasOriginAnchorOverride = hasIntentOrigin

        val defaultAnchor = if (hasIntentOrigin) {
            GeoPoint(intentOrigLat, intentOrigLon)
        } else {
            val hwLoc = withContext(Dispatchers.IO) { hardwareLocationSource.lastLocation() }
            hwLoc?.let { GeoPoint(it.latitude, it.longitude) }
                ?: withContext(Dispatchers.Default) {
                    chooseDefaultExploreAnchor(loaded)
                }
        }
        val intentCenterLat = pendingDebugIntent?.getStringExtra("center_lat")?.toDoubleOrNull()
        val intentCenterLon = pendingDebugIntent?.getStringExtra("center_lon")?.toDoubleOrNull()
        val intentZoom = pendingDebugIntent?.getStringExtra("map_zoom")?.toDoubleOrNull()
        val intentNorthUp = pendingDebugIntent?.getBooleanExtra("north_up", false) == true
        val intentLighting = pendingDebugIntent?.getStringExtra("lighting_mode")?.let { raw ->
            MapLightingMode.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        }
        val intentOpenSettings = pendingDebugIntent?.getBooleanExtra("open_settings", false) == true

        userOriginPoint = defaultAnchor
        mapCenter = if (intentCenterLat != null && intentCenterLon != null) {
            LatLng(intentCenterLat, intentCenterLon)
        } else {
            val hint = loaded.manifest.viewport_hint?.takeIf { it.isValid }
            if (hint != null) {
                LatLng(hint.center_lat, hint.center_lon)
            } else {
                LatLng(loaded.manifest.centerLat, loaded.manifest.centerLon)
            }
        }
        mapZoom = intentZoom ?: 13.0
        val defaultOrientation = if (intentNorthUp) {
            MapCameraMode.FOLLOW_NORTH_UP
        } else if (loaded.hasVerticalRelief) {
            MapCameraMode.FOLLOW_BASE_DOWN
        } else {
            MapCameraMode.FOLLOW_NORTH_UP
        }
        exploreOrientationMode = defaultOrientation
        cameraMode = defaultOrientation
        if (intentLighting != null) {
            lightingMode = intentLighting
        }
        if (intentOpenSettings) {
            showSettingsScreen = true
        }

        // Support optional debug/automation route launch via intent extras in debuggable builds only (consumed once)
        if (pendingDebugIntent != null) {
            consumedAutomationIntent = pendingDebugIntent
            val routeQueryExtra = pendingDebugIntent.getStringExtra("route_to")
            if (hasIntentOrigin) {
                userOriginPoint = GeoPoint(intentOrigLat, intentOrigLon)
            }
            val autoStartNav = pendingDebugIntent.getBooleanExtra("auto_start_nav", false)
            val simulateNav = pendingDebugIntent.getBooleanExtra("simulate_nav", false)
            if (!routeQueryExtra.isNullOrBlank()) {
                val destMatch = DestinationSearch.search(loaded, routeQueryExtra, GraphOverlay()).firstOrNull()
                    ?: loaded.baseDestination
                if (destMatch != null) {
                    val target = ActiveRouteTarget(
                        title = destMatch.title,
                        destination = destMatch.toRouteDestination(),
                        pinPoint = GeoPoint(destMatch.lat, destMatch.lon),
                        badgeMeta = if (destMatch === loaded.baseDestination) {
                            DestinationBadgeMeta.BaseCar
                        } else {
                            destMatch.toDestinationBadgeMeta()
                        }
                    )
                    activeTarget = target
                    if (autoStartNav) {
                        val orig = userOriginPoint ?: GeoPoint(loaded.manifest.centerLat, loaded.manifest.centerLon)
                        val routeOrig = resolveUserOrigin(loaded, orig)
                        val computed = withContext(Dispatchers.Default) {
                            SkiRouter.route(
                                loaded,
                                routeOrig,
                                target.destination,
                                riderProfile,
                                GraphOverlay()
                            )
                        }
                        routeResult = computed
                        computed.routes.firstOrNull()?.let { startActiveNavigation(loaded, target, it, simulate = simulateNav) }
                    }
                }
            } else if (autoStartNav) {
                val base = loaded.baseDestination
                if (base != null) {
                    val target = ActiveRouteTarget(
                        title = base.title,
                        destination = base.toRouteDestination(),
                        pinPoint = GeoPoint(base.lat, base.lon),
                        badgeMeta = DestinationBadgeMeta.BaseCar
                    )
                    activeTarget = target
                    val orig = userOriginPoint ?: GeoPoint(loaded.manifest.centerLat, loaded.manifest.centerLon)
                    val routeOrig = resolveUserOrigin(loaded, orig)
                    val computed = withContext(Dispatchers.Default) {
                        SkiRouter.route(
                            loaded,
                            routeOrig,
                            target.destination,
                            riderProfile,
                            GraphOverlay()
                        )
                    }
                    routeResult = computed
                    computed.routes.firstOrNull()?.let { startActiveNavigation(loaded, target, it, simulate = simulateNav) }
                }
            }
        }

        // Defer pruning older pack hashes until after MapLibre switches away from any superseded directory
        delay(1500L)
        val pruned = withContext(Dispatchers.IO) {
            PackExtractor.pruneSupersededPacks(context.filesDir, pack.resortId, pack.packHash)
        }
        if (pruned > 0) {
            installedPacks = withContext(Dispatchers.IO) {
                PackExtractor.listInstalledPacks(context.filesDir)
            }
        }
    }

    // Sample offline Terrarium DEM for Pin taps asynchronously, keyed by (packHash, Pin)
    val activePackHash = activePack?.packHash
    LaunchedEffect(activePackHash, selectedTapTarget, demSampler) {
        val tap = selectedTapTarget
        if (tap is MapTapTarget.Pin && demSampler != null) {
            pinDemSampleState = null
            val sampled = demSampler.sample(tap.lat, tap.lon)
            if (activePack?.packHash == activePackHash && selectedTapTarget === tap) {
                pinDemSampleState = (activePackHash to tap) to sampled
            }
        } else {
            pinDemSampleState = null
        }
    }

    // Recompute active preview routes whenever target, graph, origin, profile, or overlay changes
    LaunchedEffect(skiGraph, userOriginPoint, activeTarget, riderProfile, graphOverlay, navSessionMode) {
        val g = skiGraph ?: return@LaunchedEffect
        if (isActiveLiveOrSim) {
            navSession.updateProfilePreferences(g, riderProfile)
            return@LaunchedEffect
        }
        if (navSessionMode == NavSessionMode.STEP_PREVIEW) {
            return@LaunchedEffect
        }
        val orig = userOriginPoint ?: GeoPoint(g.manifest.centerLat, g.manifest.centerLon)
        val target = activeTarget
        if (target == null) {
            lastLoggedPreviewKey = null
            routeResult = RouteSearchResult(emptyList())
            val baseDest = g.baseDestination
            baseEtaSeconds = if (baseDest != null) {
                val baseOrig = resolveUserOrigin(g, orig)
                withContext(Dispatchers.Default) {
                    SkiRouter.route(
                        g,
                        baseOrig,
                        baseDest.toRouteDestination(),
                        riderProfile,
                        graphOverlay
                    ).routes.firstOrNull()?.totalDurationSeconds
                }
            } else {
                null
            }
            return@LaunchedEffect
        }

        val routeOrig = resolveUserOrigin(g, orig)
        val computed = withContext(Dispatchers.Default) {
            SkiRouter.route(
                g,
                routeOrig,
                target.destination,
                riderProfile,
                graphOverlay
            )
        }
        val (origLat, origLon) = when (routeOrig) {
            is RouteOrigin.SurfacePoint -> routeOrig.lat to routeOrig.lon
            is RouteOrigin.MidLift -> (routeOrig.lat ?: orig.lat) to (routeOrig.lon ?: orig.lon)
            is RouteOrigin.GraphNodeOrigin -> {
                val node = g.nodeById(routeOrig.nodeId)
                (node?.lat ?: orig.lat) to (node?.lon ?: orig.lon)
            }
        }
        val originBucket10m = "${kotlin.math.round(origLat * 10000.0).toLong()},${kotlin.math.round(origLon * 10000.0).toLong()}"
        val overlaySig = buildString {
            append(graphOverlay.avoidedEntityIds.sorted().joinToString(","))
            append("|")
            append(graphOverlay.liveClosedEntityIds.sorted().joinToString(","))
            append("|")
            append(graphOverlay.liveHoldEntityIds.sorted().joinToString(","))
        }
        val previewKey = "${g.manifest.resort_id}|$originBucket10m|${target.destination}|$riderProfile|$overlaySig|${computed.failureReason.orEmpty()}"
        if (previewKey != lastLoggedPreviewKey) {
            lastLoggedPreviewKey = previewKey
            withContext(Dispatchers.IO) {
                diagnosticsLogger.logPreviewResult(
                    resortId = g.manifest.resort_id,
                    destinationLabel = target.title,
                    result = computed,
                    isBackgroundProbe = false,
                    lat = origLat,
                    lon = origLon
                )
            }
            diagRefreshNonce++
        }
        routeResult = computed
        if (selectedRouteIndex >= computed.routes.size) {
            selectedRouteIndex = 0
        }
        val undo = pendingAvoidUndo
        if (undo != null && undo.entityId in graphOverlay.avoidedEntityIds) {
            val nextFast = computed.routes.firstOrNull()
            val subtitle = if (nextFast != null) {
                val nextTrail = nextFast.steps.firstOrNull {
                    it.kind != StepKind.ARRIVE &&
                        !RouteStepBuilder.isUnnamedEntity(it.name) &&
                        it.name != undo.name
                }?.name ?: "alternate path"
                val deltaMin = if (undo.previousFastDurationS != null) {
                    ((nextFast.totalDurationSeconds - undo.previousFastDurationS) / 60.0).toInt()
                } else {
                    0
                }
                val deltaText = when {
                    deltaMin > 0 -> " (+${deltaMin}m)"
                    deltaMin < 0 -> " (${deltaMin}m)"
                    else -> ""
                }
                "Rerouted via $nextTrail$deltaText"
            } else {
                "No alternate open route"
            }
            pendingAvoidUndo = undo.copy(statusSubtitle = subtitle)
        }
    }

    // 5-second Undo countdown timer
    LaunchedEffect(pendingAvoidUndo?.token) {
        val current = pendingAvoidUndo ?: return@LaunchedEffect
        var rem = current.secondsRemaining
        while (rem > 1) {
            delay(1000L)
            rem--
            pendingAvoidUndo = pendingAvoidUndo?.let {
                if (it.token == current.token) it.copy(secondsRemaining = rem) else it
            }
        }
        delay(1000L)
        if (pendingAvoidUndo?.token == current.token) {
            pendingAvoidUndo = null
        }
    }

    LaunchedEffect(showAvoidedSheet, graphOverlay.avoidedEntityIds) {
        if (showAvoidedSheet && graphOverlay.avoidedEntityIds.isEmpty()) {
            showAvoidedSheet = false
        }
    }

    val safImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            packImportError = null
            val imported = withContext(Dispatchers.IO) {
                runCatching {
                    val pack = context.contentResolver.openInputStream(uri)?.use { stream ->
                        PackExtractor.extractSkipack(context, stream, verifyContentHash = true)
                    } ?: error("Unable to open selected .skipack")
                    pack to PackExtractor.listInstalledPacks(context.filesDir)
                }
            }
            imported.onSuccess { (pack, allPacks) ->
                installedPacks = allPacks
                latestDownloadedPack = pack
                packDownloadQueue.clearCompletionBanner()
                activePack = pack
                showPackManager = false
            }.onFailure { err ->
                packImportError = err.message ?: "Failed to import .skipack"
            }
        }
    }

    val gpxReplayLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val g = skiGraph
        if (g == null) {
            gpxReplayError = "Load a resort pack before replaying a GPX track"
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            gpxReplayError = null
            val parsed = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        GpxParser.parse(stream)
                    } ?: error("Unable to open selected .gpx file")
                }
            }
            parsed.onSuccess { pts ->
                if (pts.isEmpty()) {
                    gpxReplayError = "No <trkpt> or <wpt> coordinates found in GPX file"
                    return@onSuccess
                }
                val first = pts.first()
                val last = pts.last()
                val endDest = RouteDestination.SurfacePoint(last.lat, last.lon, "GPX Track End")
                val computed = withContext(Dispatchers.Default) {
                    val direct = SkiRouter.route(
                        g,
                        RouteOrigin.SurfacePoint(first.lat, first.lon),
                        endDest,
                        riderProfile,
                        graphOverlay
                    )
                    if (direct.routes.isNotEmpty()) {
                        endDest to direct
                    } else {
                        val base = g.baseDestination?.toRouteDestination()
                        if (base != null) {
                            base to SkiRouter.route(
                                g,
                                RouteOrigin.SurfacePoint(first.lat, first.lon),
                                base,
                                riderProfile,
                                graphOverlay
                            )
                        } else {
                            endDest to direct
                        }
                    }
                }
                val (dest, res) = computed
                val route = res.routes.firstOrNull()
                if (route == null) {
                    gpxReplayError = res.failureReason ?: "GPX track could not be matched to ${g.manifest.name}"
                    return@onSuccess
                }
                val targetTitle = when (dest) {
                    is RouteDestination.SurfacePoint -> dest.label
                    is RouteDestination.PoiTarget -> dest.poi.name
                    is RouteDestination.LogicalEntityTarget -> dest.label
                    is RouteDestination.LiftLapTarget -> dest.label
                }
                val pinPt = if (dest === endDest) {
                    GeoPoint(last.lat, last.lon)
                } else {
                    g.baseDestination?.let { GeoPoint(it.lat, it.lon) } ?: GeoPoint(last.lat, last.lon)
                }
                val target = ActiveRouteTarget(
                    title = targetTitle,
                    destination = dest,
                    pinPoint = pinPt,
                    badgeMeta = if (dest === endDest) DestinationBadgeMeta.Pin else DestinationBadgeMeta.BaseCar
                )
                activeTarget = target
                routeResult = res
                selectedRouteIndex = 0
                showSettingsScreen = false
                startActiveNavigation(g, target, route, simulate = true, gpxReplayPoints = pts)
            }.onFailure { err ->
                gpxReplayError = err.message ?: "Failed to parse GPX track"
            }
        }
    }

    val (daylightUri, flatlightUri) = remember(initialStyleDaylightUri, initialStyleFlatlightUri, activePack) {
        when {
            initialStyleDaylightUri != null && initialStyleFlatlightUri != null ->
                initialStyleDaylightUri to initialStyleFlatlightUri
            activePack != null -> {
                val p = activePack!!
                Uri.fromFile(p.daylightStyleFile).toString() to Uri.fromFile(p.flatlightStyleFile).toString()
            }
            else -> {
                val fixtureDir = PackExtractor.packDirectory(context.filesDir, "fixture-resort", "m1-test")
                val dayFile = File(fixtureDir, "style_daylight.json")
                val nightFile = File(fixtureDir, "style_flatlight.json")
                if (dayFile.exists() && nightFile.exists()) {
                    Uri.fromFile(dayFile).toString() to Uri.fromFile(nightFile).toString()
                } else {
                    emptyPackStyleJson(MapLightingMode.DAYLIGHT) to emptyPackStyleJson(MapLightingMode.FLAT_LIGHT)
                }
            }
        }
    }

    val activeStyleUri = when (lightingMode) {
        MapLightingMode.DAYLIGHT -> daylightUri
        MapLightingMode.AERIAL -> aerialStyleUri ?: emptyPackStyleJson(MapLightingMode.AERIAL)
        MapLightingMode.FLAT_LIGHT -> flatlightUri
    }
    val isNight = lightingMode == MapLightingMode.FLAT_LIGHT
    val isAerial = lightingMode == MapLightingMode.AERIAL
    val isAerialOffline = isAerial && (!isNetworkValidated || hasAerialTileError)
    val gradingSystem = skiGraph?.manifest?.grading_system ?: GradingSystem.NA
    val systemDark = isSystemInDarkTheme()
    val view = LocalView.current
    val isLockScreenMode = isActiveLiveOrSim && appSettings.allowLockScreenNav && isKeyguardLocked
    val shouldShowWhenLocked = isActiveLiveOrSim && appSettings.allowLockScreenNav
    val barDarkFlags = computeSystemBarDarkFlags(
        lightingMode = lightingMode,
        systemDark = systemDark,
        showSearch = showSearch,
        showSettingsScreen = showSettingsScreen,
        showPackManager = showPackManager,
        showAvoidedSheet = showAvoidedSheet
    )
    val isDarkStatusBar = barDarkFlags.darkStatusBar
    val isDarkNavigationBar = barDarkFlags.darkNavigationBar

    LaunchedEffect(isAerial, isAerialOffline) {
        if (isAerial && isAerialOffline) {
            showAerialOfflinePill = true
        } else {
            showAerialOfflinePill = false
        }
    }

    LaunchedEffect(showAerialOfflinePill, isAerial, isAerialOffline) {
        if (showAerialOfflinePill && isAerial && isAerialOffline) {
            delay(6000L)
            showAerialOfflinePill = false
        }
    }

    LaunchedEffect(activity, shouldShowWhenLocked) {
        activity?.setShowWhenLocked(shouldShowWhenLocked)
        activity?.setTurnScreenOn(shouldShowWhenLocked)
    }

    val latestBarDarkFlags by rememberUpdatedState(barDarkFlags)

    LaunchedEffect(activity, view, isDarkStatusBar, isDarkNavigationBar) {
        applySystemBarsAppearance(activity, view, isDarkStatusBar, isDarkNavigationBar)
    }

    DisposableEffect(lifecycleOwner, activity, view) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val flags = latestBarDarkFlags
                applySystemBarsAppearance(activity, view, flags.darkStatusBar, flags.darkNavigationBar)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    fun syncRemoteCatalog() {
        if (isSyncingCatalog) return
        scope.launch {
            isSyncingCatalog = true
            packImportError = null
            val res = runCatching { PackRepository.fetchCatalog(appSettings.manifestUrl) }
            res.onSuccess { entries ->
                remoteCatalog = entries
            }.onFailure { err ->
                packImportError = err.message ?: "Failed to sync GitHub Releases manifest"
            }
            isSyncingCatalog = false
        }
    }

    fun downloadRemotePack(entry: RemotePackEntry) {
        packImportError = null
        packDownloadQueue.enqueue(entry)
    }

    fun removeInstalledPack(pack: ExtractedPack) {
        packDownloadQueue.cancel(pack.resortId)
        packDownloadQueue.onPackRemoved(pack.resortId)
        packImportError = null
        val wasActive = activePack?.resortId == pack.resortId
        scope.launch {
            val (remaining, trashedDir) = withContext(Dispatchers.IO) {
                val trashed = if (wasActive) {
                    PackExtractor.movePackToTrash(context.filesDir, pack.resortId)
                } else {
                    PackExtractor.deletePack(context.filesDir, pack.resortId)
                    null
                }
                PackExtractor.listInstalledPacks(context.filesDir) to trashed
            }
            installedPacks = remaining
            if (latestDownloadedPack?.resortId == pack.resortId) {
                latestDownloadedPack = null
            }
            if (wasActive) {
                val fallback = remaining.firstOrNull { it.resortId == "mammoth" }
                    ?: remaining.firstOrNull()
                activePack = fallback
                if (trashedDir != null) {
                    delay(1500L)
                    withContext(Dispatchers.IO) {
                        PackExtractor.cleanupTrash(context.filesDir)
                    }
                }
            }
        }
    }

    fun activateMostRecentDownloadedPackIfNoneActive() {
        if (activePack == null && installedPacks.isNotEmpty()) {
            val preferred = latestDownloadedPack?.let { latest ->
                installedPacks.firstOrNull {
                    it.resortId == latest.resortId && it.packHash == latest.packHash
                }
            } ?: installedPacks.maxByOrNull { it.manifestFile.lastModified() }
                ?: installedPacks.firstOrNull()
            if (preferred != null) {
                activePack = preferred
            }
        }
    }

    fun recomputeStepPreviewIfActive(nextOverlay: GraphOverlay) {
        val g = skiGraph ?: return
        val target = activeTarget ?: return
        if (navSessionMode != NavSessionMode.STEP_PREVIEW) return
        val prevTradeOff = stepPreviewRoute?.tradeOff
        val orig = userOriginPoint ?: GeoPoint(g.manifest.centerLat, g.manifest.centerLon)
        val routeOrig = resolveUserOrigin(g, orig)
        scope.launch {
            val computed = withContext(Dispatchers.Default) {
                SkiRouter.route(
                    g,
                    routeOrig,
                    target.destination,
                    riderProfile,
                    nextOverlay
                )
            }
            if (navSessionMode == NavSessionMode.STEP_PREVIEW && graphOverlay == nextOverlay) {
                routeResult = computed
                val nextPreview = computed.routes.firstOrNull { it.tradeOff == prevTradeOff }
                    ?: computed.routes.firstOrNull()
                if (nextPreview != null) {
                    stepPreviewRoute = nextPreview
                    stepPreviewIndex = stepPreviewIndex.coerceIn(0, (nextPreview.steps.size - 1).coerceAtLeast(0))
                    selectedRouteIndex = computed.routes.indexOf(nextPreview).coerceAtLeast(0)
                }
            }
        }
    }

    fun triggerAvoidEntity(
        entityId: String,
        name: String,
        difficulty: RawDifficulty = RawDifficulty.BLUE,
        isLift: Boolean = entityId.startsWith("lift:")
    ) {
        val displayName = RouteStepBuilder.formatEntityDisplayName(
            name = name,
            difficulty = difficulty,
            isLift = isLift,
            gradingSystem = skiGraph?.manifest?.grading_system ?: GradingSystem.NA
        )
        val prevOverlay = graphOverlay
        val nextOverlay = prevOverlay.withAvoided(entityId)
        graphOverlay = nextOverlay
        if (selectedTapTarget is MapTapTarget.Edge && (selectedTapTarget as MapTapTarget.Edge).logicalEntityId == entityId) {
            selectedTapTarget = null
        }
        if (selectedTapTarget is MapTapTarget.Bowl && (selectedTapTarget as MapTapTarget.Bowl).bowl.logicalEntityId == entityId) {
            selectedTapTarget = null
        }

        val hasActiveRoute = activeTarget != null
        val prevFastDurationS = if (hasActiveRoute) routeResult.routes.firstOrNull()?.totalDurationSeconds else null
        pendingAvoidUndo = PendingAvoidUndo(
            token = System.nanoTime(),
            entityId = entityId,
            name = displayName,
            previousOverlay = prevOverlay,
            previousFastDurationS = prevFastDurationS,
            statusSubtitle = if (hasActiveRoute) "Recomputing bypass..." else "Excluded from routing",
            secondsRemaining = 5
        )
    }

    fun triggerAllowEntity(entityId: String) {
        val nextOverlay = graphOverlay.withoutAvoided(entityId)
        graphOverlay = nextOverlay
        if (pendingAvoidUndo?.entityId == entityId) {
            pendingAvoidUndo = null
        }
        recomputeStepPreviewIfActive(nextOverlay)
    }

    val avoidedItems = remember(graphOverlay.avoidedEntityIds, skiGraph, gradingSystem) {
        buildAvoidedDisplayItems(skiGraph, graphOverlay.avoidedEntityIds, gradingSystem)
    }
    val avoidedLiftCount = avoidedItems.count { it.isLift }
    val avoidedRunCount = avoidedItems.size - avoidedLiftCount

    val stepPreviewContext = remember(stepPreviewRoute, gradingSystem) {
        val route = stepPreviewRoute ?: return@remember null
        val adapter = SkiRouteAdapter()
        val adapted = adapter.toFerrostarRoute(route, "step-preview", gradingSystem)
        adapter to adapted
    }
    val stepPreviewLapTarget = activeTarget?.destination as? RouteDestination.LiftLapTarget
    val stepPreviewLapChainIds = remember(skiGraph, stepPreviewLapTarget) {
        val g = skiGraph
        if (g != null && stepPreviewLapTarget != null) {
            VirtualEdgeSplitter.resolveLiftLapEndpoints(g, stepPreviewLapTarget.liftEntityId)?.chainEntityIds
                ?: setOf(stepPreviewLapTarget.liftEntityId)
        } else {
            emptySet()
        }
    }
    val stepPreviewSnapshot = remember(stepPreviewContext, stepPreviewIndex, stepPreviewLapTarget, stepPreviewLapChainIds) {
        val pair = stepPreviewContext ?: return@remember ActiveNavUiSnapshot()
        val (adapter, adapted) = pair
        val route = adapted.skiRoute
        val steps = route.steps
        val fsSteps = adapted.ferrostarRoute.steps
        if (steps.isEmpty()) return@remember ActiveNavUiSnapshot(destinationLabel = route.destinationLabel)
        val safeIdx = stepPreviewIndex.coerceIn(0, steps.lastIndex)
        val curStep = steps[safeIdx]
        val nextStep = steps.getOrNull(safeIdx + 1)
        val curMeta = adapter.metaForStepId(curStep.stepId)
        val nextMeta = nextStep?.let { adapter.metaForStepId(it.stepId) }
        val curFsStep = fsSteps.getOrNull(safeIdx)
        val remFsSteps = if (safeIdx < fsSteps.size) fsSteps.subList(safeIdx, fsSteps.size) else emptyList()
        val remDistanceM = steps.drop(safeIdx).sumOf { it.distanceMeters }
        val remDurationS = steps.drop(safeIdx).sumOf { it.durationSeconds }
        val isArrive = curStep.kind == StepKind.ARRIVE
        val isLift = curStep.kind == StepKind.LIFT
        val isLap = stepPreviewLapTarget != null
        val onLappedChain = isLap && isLift && (
            curStep.primaryEntityId in stepPreviewLapChainIds ||
                curStep.logicalEntityIds.any { it in stepPreviewLapChainIds }
            )

        ActiveNavUiSnapshot(
            isNavigating = !isArrive,
            isComplete = isArrive,
            routeUuid = adapted.routeUuid,
            activeSkiRoute = route,
            currentStepMeta = curMeta,
            nextStepMeta = nextMeta,
            visualInstruction = curFsStep?.visualInstructions?.firstOrNull(),
            remainingFerrostarSteps = remFsSteps,
            distanceToNextManeuverM = curStep.distanceMeters,
            durationToNextManeuverS = curStep.durationSeconds,
            distanceRemainingM = remDistanceM,
            durationRemainingS = remDurationS,
            isChairliftQuietMode = isLift,
            isOffRoute = false,
            isRecalculating = false,
            isMuted = false,
            userGeoPoint = curStep.geometry.firstOrNull(),
            userBearingDeg = null,
            lastCue = null,
            destinationLabel = route.destinationLabel,
            isLapMode = isLap,
            lapLiftName = stepPreviewLapTarget?.label ?: route.destinationLabel,
            isOnLappedLiftChain = onLappedChain,
            isQuietLineSwitchActive = false
        )
    }

    val previewBounds = remember(activeTarget, routeResult.routes, userOriginPoint, isNavShellVisible) {
        if (activeTarget == null || isNavShellVisible) return@remember null
        val builder = LatLngBounds.Builder()
        var count = 0
        userOriginPoint?.let {
            builder.include(LatLng(it.lat, it.lon))
            count++
        }
        activeTarget?.pinPoint?.let {
            builder.include(LatLng(it.lat, it.lon))
            count++
        }
        for (route in routeResult.routes) {
            for (pt in route.geometry) {
                builder.include(LatLng(pt.lat, pt.lon))
                count++
            }
        }
        if (count >= 2) builder.build() else null
    }

    val navCandidateRoutes = remember(
        navSessionMode,
        navUiState.activeSkiRoute,
        stepPreviewRoute,
        activeTarget,
        routeResult.routes
    ) {
        when (navSessionMode) {
            NavSessionMode.LIVE, NavSessionMode.HIGH_FIDELITY_SIM -> listOfNotNull(navUiState.activeSkiRoute)
            NavSessionMode.STEP_PREVIEW -> listOfNotNull(stepPreviewRoute)
            null -> if (activeTarget != null) routeResult.routes else emptyList()
        }
    }
    val activeUserPoint = if (isActiveLiveOrSim) {
        navUiState.userGeoPoint ?: userOriginPoint
    } else {
        userOriginPoint
    }
    fun toggleExploreOrientation() {
        val hasRelief = skiGraph?.hasVerticalRelief == true
        val nextOrientation = if (exploreOrientationMode == MapCameraMode.FOLLOW_BASE_DOWN) {
            MapCameraMode.FOLLOW_NORTH_UP
        } else if (hasRelief) {
            MapCameraMode.FOLLOW_BASE_DOWN
        } else {
            MapCameraMode.FOLLOW_NORTH_UP
        }
        exploreOrientationMode = nextOrientation
        val targetBearing = if (nextOrientation == MapCameraMode.FOLLOW_BASE_DOWN) {
            skiGraph?.baseDownBearingDeg ?: 0.0
        } else {
            0.0
        }
        if (!isNavShellVisible) {
            if (cameraMode == MapCameraMode.FREE_PAN) {
                inPlaceBearingSeq++
                inPlaceBearingTarget = inPlaceBearingSeq to targetBearing
            } else if (activeTarget == null) {
                cameraMode = nextOrientation
            }
        }
    }

    fun cycleNavigationOrientation() {
        val currentRef = if (cameraMode == MapCameraMode.FREE_PAN) lastNavOrientationMode else cameraMode
        val nextMode = when (currentRef) {
            MapCameraMode.FOLLOW_COURSE_UP -> MapCameraMode.FOLLOW_NORTH_UP
            MapCameraMode.FOLLOW_NORTH_UP -> MapCameraMode.FOLLOW_BASE_DOWN
            MapCameraMode.FOLLOW_BASE_DOWN, MapCameraMode.FREE_PAN -> MapCameraMode.FOLLOW_COURSE_UP
        }
        lastNavOrientationMode = nextMode
        cameraMode = nextMode
    }

    fun toggleLightingMode() {
        val nextMode = when (lightingMode) {
            MapLightingMode.DAYLIGHT -> MapLightingMode.AERIAL
            MapLightingMode.AERIAL -> MapLightingMode.FLAT_LIGHT
            MapLightingMode.FLAT_LIGHT -> MapLightingMode.DAYLIGHT
        }
        lightingMode = nextMode
        val updated = appSettings.copy(mapLightingMode = nextMode)
        appSettings = updated
        prefsStore.save(updated)
    }

    val stepPreviewAnchorAndBearing = remember(navSessionMode, stepPreviewRoute, stepPreviewIndex) {
        val route = stepPreviewRoute
        if (navSessionMode == NavSessionMode.STEP_PREVIEW && route != null) {
            resolveStepPreviewAnchorAndBearing(route, stepPreviewIndex)
        } else {
            null
        }
    }
    val stepPreviewPuckBearing = remember(navSessionMode, stepPreviewRoute) {
        val firstStep = stepPreviewRoute?.steps?.firstOrNull()
        if (navSessionMode == NavSessionMode.STEP_PREVIEW && firstStep != null) {
            val p0 = firstStep.geometry.firstOrNull()
            val p1 = if (p0 != null) {
                firstStep.geometry.firstOrNull { GeoMath.haversineMeters(p0.lat, p0.lon, it.lat, it.lon) > 1.0 }
            } else {
                null
            }
            if (p0 != null && p1 != null) {
                GeoMath.bearingDegrees(p0.lat, p0.lon, p1.lat, p1.lon)
            } else {
                firstStep.maneuver.bearingBeforeDeg
            }
        } else {
            null
        }
    }
    val effectiveCenter = when {
        navSessionMode == NavSessionMode.STEP_PREVIEW && stepPreviewAnchorAndBearing != null ->
            LatLng(stepPreviewAnchorAndBearing.first.lat, stepPreviewAnchorAndBearing.first.lon)
        isActiveLiveOrSim && activeUserPoint != null ->
            LatLng(activeUserPoint.lat, activeUserPoint.lon)
        else -> mapCenter
    }
    val effectiveZoom = when (navSessionMode) {
        NavSessionMode.STEP_PREVIEW -> 15.4
        NavSessionMode.LIVE, NavSessionMode.HIGH_FIDELITY_SIM -> 15.0
        null -> mapZoom
    }
    val baseDownBearingDeg = skiGraph?.baseDownBearingDeg ?: 0.0
    val effectiveCourseBearing = when (navSessionMode) {
        NavSessionMode.STEP_PREVIEW -> stepPreviewAnchorAndBearing?.second ?: 0.0
        NavSessionMode.LIVE, NavSessionMode.HIGH_FIDELITY_SIM -> navUiState.userBearingDeg ?: 0.0
        null -> 0.0
    }
    var previewBearingDeg by remember(activeTarget, isNavShellVisible) {
        mutableDoubleStateOf(
            if (exploreOrientationMode == MapCameraMode.FOLLOW_BASE_DOWN) baseDownBearingDeg else 0.0
        )
    }
    LaunchedEffect(exploreOrientationMode, baseDownBearingDeg, cameraMode, activeTarget, isNavShellVisible) {
        if (!isNavShellVisible && activeTarget != null && cameraMode != MapCameraMode.FREE_PAN) {
            previewBearingDeg = if (exploreOrientationMode == MapCameraMode.FOLLOW_BASE_DOWN) {
                baseDownBearingDeg
            } else {
                0.0
            }
        }
    }

    // Retained content snapshots so exit AnimatedVisibility transitions remain populated
    val lastUndoHolder = remember { object { var value: PendingAvoidUndo? = null } }
    if (pendingAvoidUndo != null) {
        lastUndoHolder.value = pendingAvoidUndo
    }
    val lastRouteTargetHolder = remember { object { var value: ActiveRouteTarget? = null } }
    if (activeTarget != null) {
        lastRouteTargetHolder.value = activeTarget
    }
    val lastNavModeHolder = remember { object { var value: NavSessionMode = NavSessionMode.LIVE } }
    if (navSessionMode != null) {
        lastNavModeHolder.value = navSessionMode!!
    }
    val lastStepPreviewSnapshotHolder = remember { object { var value: ActiveNavUiSnapshot = ActiveNavUiSnapshot() } }
    if (navSessionMode == NavSessionMode.STEP_PREVIEW) {
        lastStepPreviewSnapshotHolder.value = stepPreviewSnapshot
    }
    val lastStepPreviewTotalStepsHolder = remember { object { var value: Int = 0 } }
    if (navSessionMode == NavSessionMode.STEP_PREVIEW) {
        lastStepPreviewTotalStepsHolder.value = stepPreviewRoute?.steps?.size ?: 0
    }

    val showExploreChrome = !isNavShellVisible && activeTarget == null
    val showRoutePreview = !isNavShellVisible && activeTarget != null
    val density = LocalDensity.current
    val safeTopInsetPx = WindowInsets.safeDrawing.getTop(density)
    val safeBottomInsetPx = WindowInsets.safeDrawing.getBottom(density)
    val activeTopOverlayPx = when {
        isNavShellVisible -> maxOf(safeTopInsetPx, navTopOverlayPx)
        showRoutePreview -> maxOf(safeTopInsetPx, previewTopOverlayPx)
        else -> maxOf(safeTopInsetPx, exploreTopOverlayPx)
    }
    val activeBottomOverlayPx = when {
        isNavShellVisible -> maxOf(safeBottomInsetPx, navBottomCenterPx)
        showRoutePreview -> maxOf(safeBottomInsetPx, previewSheetHeightPx)
        else -> maxOf(safeBottomInsetPx, exploreBottomOverlayPx)
    }

    BackHandler(
        enabled = showExploreChrome &&
            selectedTapTarget != null &&
            !showSearch &&
            !showSettingsScreen &&
            !showPackManager &&
            !showAvoidedSheet
    ) {
        selectedTapTarget = null
    }

    BackHandler(enabled = isNavShellVisible && !showSearch && !showSettingsScreen) {
        when (navSessionMode) {
            NavSessionMode.STEP_PREVIEW -> exitStepPreview()
            NavSessionMode.HIGH_FIDELITY_SIM -> endActiveNavigation(returnToRoutePreview = true, endReason = "SIM_EXIT")
            NavSessionMode.LIVE -> {
                if (navUiState.isComplete) {
                    endActiveNavigation(returnToRoutePreview = false, endReason = "ARRIVED")
                } else {
                    val isLap = activeTarget?.destination is RouteDestination.LiftLapTarget
                    navHintMessage = if (isLap) "Hold 0.7s to end lap" else "Hold 0.7s to end navigation"
                }
            }
            null -> Unit
        }
    }

    val breadcrumbFeatures = remember(breadcrumbSnapshot, appSettings.showBreadcrumbs, breadcrumbAgeTick) {
        if (appSettings.showBreadcrumbs && breadcrumbSnapshot.totalPointCount >= 2) {
            breadcrumbTracker.toFeatureCollection(breadcrumbSnapshot)
        } else {
            null
        }
    }

    val activeMapStepIndex = remember(
        navSessionMode,
        stepPreviewIndex,
        navUiState.activeSkiRoute,
        navUiState.currentStepMeta?.stepId
    ) {
        when (navSessionMode) {
            NavSessionMode.STEP_PREVIEW -> stepPreviewIndex
            NavSessionMode.LIVE, NavSessionMode.HIGH_FIDELITY_SIM -> {
                val route = navUiState.activeSkiRoute
                val curId = navUiState.currentStepMeta?.stepId
                if (route != null && curId != null) {
                    route.steps.indexOfFirst { it.stepId == curId }.takeIf { it >= 0 }
                } else {
                    null
                }
            }
            null -> null
        }
    }

    MalamuteTheme(forceNightMode = isNight) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Continuously mounted MapLibre surface at index 0
            SkiMapView(
                styleUri = activeStyleUri,
                cameraMode = cameraMode,
                center = effectiveCenter,
                zoom = effectiveZoom,
                courseBearing = effectiveCourseBearing,
                modifier = Modifier.fillMaxSize(),
                onCameraModeChange = { cameraMode = it },
                graph = skiGraph,
                graphOverlay = graphOverlay,
                candidateRoutes = navCandidateRoutes,
                selectedRouteIndex = if (isNavShellVisible) 0 else selectedRouteIndex,
                pinnedLocation = activeTarget?.pinPoint ?: when (val t = selectedTapTarget) {
                    is MapTapTarget.Edge -> GeoPoint(t.lat, t.lon)
                    is MapTapTarget.Bowl -> GeoPoint(t.lat, t.lon)
                    is MapTapTarget.Poi -> GeoPoint(t.lat, t.lon)
                    is MapTapTarget.Pin -> GeoPoint(t.lat, t.lon)
                    null -> null
                },
                userLocation = if (isActiveLiveOrSim) activeUserPoint else userOriginPoint,
                previewBounds = previewBounds,
                previewTopPaddingPx = if (isNavShellVisible) 0 else previewTopOverlayPx,
                previewBottomPaddingPx = if (isNavShellVisible) 0 else previewSheetHeightPx,
                isNight = isNight,
                lightingMode = lightingMode,
                topOverlayPaddingPx = activeTopOverlayPx,
                bottomOverlayPaddingPx = activeBottomOverlayPx,
                isNavigating = isActiveLiveOrSim,
                isNavShellVisible = isNavShellVisible,
                isUphillLift = if (isActiveLiveOrSim) navUiState.isChairliftQuietMode else false,
                userBearingDeg = when {
                    isActiveLiveOrSim -> navUiState.userBearingDeg
                    navSessionMode == NavSessionMode.STEP_PREVIEW -> stepPreviewPuckBearing
                    else -> null
                },
                centerTriggerNonce = centerTriggerNonce,
                isNetworkValidated = isNetworkValidated,
                worldBasemapEnabled = appSettings.worldBasemapEnabled,
                onAerialTileErrorChanged = { hasError -> hasAerialTileError = hasError },
                showDifficultyOnRoute = appSettings.showDifficultyOnRoute,
                dimOffRouteTrails = appSettings.dimOffRouteTrails,
                activeStepIndex = activeMapStepIndex,
                unitSystem = riderProfile.unitSystem,
                breadcrumbFeatures = breadcrumbFeatures,
                showBreadcrumbs = appSettings.showBreadcrumbs,
                gesturesLocked = isLockScreenMode,
                onLockedGestureAttempt = {
                    navHintMessage = "Unlock phone to pan map"
                },
                onMapFeatureTap = { tap ->
                    if (isNavShellVisible) {
                        return@SkiMapView
                    }
                    if (pickPinMode) {
                        val destPoint = when (tap) {
                            is MapTapTarget.Edge -> GeoPoint(tap.lat, tap.lon)
                            is MapTapTarget.Bowl -> GeoPoint(tap.lat, tap.lon)
                            is MapTapTarget.Poi -> GeoPoint(tap.lat, tap.lon)
                            is MapTapTarget.Pin -> GeoPoint(tap.lat, tap.lon)
                        }
                        val title = when (tap) {
                            is MapTapTarget.Edge -> RouteStepBuilder.formatEntityDisplayName(
                                tap.name,
                                tap.difficulty,
                                tap.isLift,
                                gradingSystem
                            )
                            is MapTapTarget.Bowl -> tap.bowl.name
                            is MapTapTarget.Poi -> tap.poi.name.ifBlank { formatPoiCategoryLabel(tap.poi.category) }
                            is MapTapTarget.Pin -> String.format(java.util.Locale.US, "%.4f, %.4f", tap.lat, tap.lon)
                        }
                        val dest = when (tap) {
                            is MapTapTarget.Edge -> if (tap.isLift) {
                                RouteDestination.LogicalEntityTarget(tap.logicalEntityId, title, preferTop = false)
                            } else {
                                RouteDestination.SurfacePoint(tap.lat, tap.lon, title)
                            }
                            is MapTapTarget.Bowl -> RouteDestination.SurfacePoint(tap.lat, tap.lon, tap.bowl.name)
                            is MapTapTarget.Poi -> tap.toRouteDestination(title)
                            is MapTapTarget.Pin -> RouteDestination.SurfacePoint(tap.lat, tap.lon, title)
                        }
                        val badgeMeta = when (tap) {
                            is MapTapTarget.Edge -> if (tap.isLift) {
                                DestinationBadgeMeta.Lift
                            } else {
                                DestinationBadgeMeta.RunOrBowl(tap.difficulty, tap.pisteRef)
                            }
                            is MapTapTarget.Bowl -> DestinationBadgeMeta.RunOrBowl(tap.bowl.difficulty)
                            is MapTapTarget.Poi -> DestinationBadgeMeta.Poi(tap.poi.category)
                            is MapTapTarget.Pin -> DestinationBadgeMeta.Pin
                        }
                        openRoutePreview(
                            ActiveRouteTarget(
                                title = title,
                                destination = dest,
                                pinPoint = destPoint,
                                badgeMeta = badgeMeta
                            )
                        )
                    } else if (activeTarget == null) {
                        selectedTapTarget = tap
                    }
                },
                baseDownBearing = baseDownBearingDeg,
                previewBearing = previewBearingDeg,
                inPlaceBearingTarget = inPlaceBearingTarget,
                cameraEaseDurationMs = MalamuteMotion.durationMs(MalamuteMotion.CAMERA_EASE_MS, reduceMotion)
            )

            // Status-bar scrim keeping system icons crisp over map trails, trees, and aerial tiles
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = when {
                                isAerial -> listOf(
                                    MalamuteColors.AerialScrimDark.copy(alpha = 0.68f),
                                    MalamuteColors.AerialScrimDark.copy(alpha = 0.26f),
                                    Color.Transparent
                                )
                                isNight -> listOf(
                                    MalamuteColors.NightCanvas.copy(alpha = 0.82f),
                                    MalamuteColors.NightCanvas.copy(alpha = 0.34f),
                                    Color.Transparent
                                )
                                else -> listOf(
                                    MalamuteColors.LimestoneSnow.copy(alpha = 0.82f),
                                    MalamuteColors.LimestoneSnow.copy(alpha = 0.34f),
                                    Color.Transparent
                                )
                            }
                        )
                    )
                    .statusBarsPadding()
                    .height(24.dp)
            )

            // Explore Top Stack: Header (Search Pill + Chips + PickPinBanner) measured independently of Right Rail
            AnimatedVisibility(
                visible = showExploreChrome,
                enter = MalamuteMotion.topChromeEnter(reduceMotion),
                exit = MalamuteMotion.topChromeExit(reduceMotion),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { exploreTopOverlayPx = it.height }
                            .statusBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // 56dp Search Pill
                        Surface(
                            onClick = {
                                searchQuery = ""
                                selectedPoiFilter = null
                                showSearch = true
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 56.dp),
                            shape = RoundedCornerShape(28.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, if (isNight) MalamuteColors.NightOutline else MalamuteColors.DaylightHairline),
                            shadowElevation = if (isNight) 0.dp else 6.dp
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 56.dp)
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = "Search",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Search lifts, runs, lodges, restrooms, GPS...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        // Status & Avoid Chip Row (48dp touch targets; evenly sized 38dp pills; Settings aligned over 60dp right rail)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            @OptIn(ExperimentalLayoutApi::class)
                            FlowRow(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    Surface(
                                        onClick = { showPackManager = true },
                                        modifier = Modifier
                                            .widthIn(max = 220.dp)
                                            .defaultMinSize(minHeight = 38.dp)
                                            .clip(CircleShape),
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(1.dp, if (isNight) MalamuteColors.NightOutline else MalamuteColors.DaylightHairline),
                                        shadowElevation = if (isNight) 0.dp else 4.dp
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(8.dp)
                                                    .background(MaterialTheme.colorScheme.primary, CircleShape)
                                            )
                                            Text(
                                                text = skiGraph?.manifest?.name ?: "No Pack Loaded",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }

                                val avoidedCount = graphOverlay.avoidedEntityIds.size
                                if (avoidedCount > 0) {
                                    Box(
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        Surface(
                                            onClick = { showAvoidedSheet = true },
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 38.dp)
                                                .clip(CircleShape),
                                            shape = CircleShape,
                                            color = if (isNight) MalamuteColors.HoldToEndNightBg else MalamuteColors.SlateInk,
                                            border = if (isNight) BorderStroke(1.dp, MalamuteColors.NightOutline) else null,
                                            shadowElevation = if (isNight) 0.dp else 4.dp
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.AltRoute,
                                                    contentDescription = null,
                                                    tint = Color.White,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Text(
                                                    text = "$avoidedCount avoided",
                                                    style = MaterialTheme.typography.labelMedium.copy(
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFeatureSettings = "tnum"
                                                    ),
                                                    color = Color.White,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .width(60.dp)
                                    .defaultMinSize(minHeight = 48.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    onClick = {
                                        showSettingsScreen = true
                                    },
                                    modifier = Modifier.clip(CircleShape),
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, if (isNight) MalamuteColors.NightOutline else MalamuteColors.DaylightHairline),
                                    shadowElevation = if (isNight) 0.dp else 4.dp
                                ) {
                                    Box(
                                        modifier = Modifier.size(38.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Settings,
                                            contentDescription = "Settings",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = pickPinMode,
                            enter = MalamuteMotion.topChromeEnter(reduceMotion),
                            exit = MalamuteMotion.topChromeExit(reduceMotion)
                        ) {
                            PickPinBanner(
                                isNight = isNight,
                                onCancel = { pickPinMode = false }
                            )
                        }
                    }

                    // Decoupled Explore Right-Edge Control Rail (never inflates top header camera padding)
                    Column(
                        modifier = Modifier
                            .align(Alignment.End)
                            .padding(end = 12.dp, top = 4.dp)
                            .width(IntrinsicSize.Max),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        MapOrientationRailButton(
                            displayMode = exploreOrientationMode,
                            isNight = isNight,
                            onClick = { toggleExploreOrientation() },
                            modifier = Modifier.fillMaxWidth(),
                            isTrackingActive = cameraMode != MapCameraMode.FREE_PAN
                        )

                        MapLightingRailButton(
                            lightingMode = lightingMode,
                            isNight = isNight,
                            onClick = { toggleLightingMode() },
                            modifier = Modifier.fillMaxWidth(),
                            isOffline = isAerialOffline
                        )

                        AnimatedVisibility(
                            visible = cameraMode == MapCameraMode.FREE_PAN,
                            enter = MalamuteMotion.fabEnter(reduceMotion),
                            exit = MalamuteMotion.fabExit(reduceMotion)
                        ) {
                            MapRecenterRailButton(
                                isNight = isNight,
                                onClick = {
                                    userOriginPoint?.let { mapCenter = LatLng(it.lat, it.lon) }
                                    cameraMode = exploreOrientationMode
                                    centerTriggerNonce++
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            // Explore Bottom Stack: Strict Exclusive Slot (Base 1A Quiet Pill <-> AvoidUndoSnackbar <-> SelectedFeatureCard)
            AnimatedVisibility(
                visible = showExploreChrome,
                enter = MalamuteMotion.bottomChromeEnter(reduceMotion),
                exit = MalamuteMotion.bottomChromeExit(reduceMotion),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                val bottomSlotState: ExploreBottomSlotState = when {
                    selectedTapTarget != null -> ExploreBottomSlotState.SelectedFeature(selectedTapTarget!!)
                    pendingAvoidUndo != null -> ExploreBottomSlotState.AvoidUndo(pendingAvoidUndo!!)
                    else -> ExploreBottomSlotState.BaseQuiet
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { exploreBottomOverlayPx = it.height }
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                ) {
                    AnimatedContent(
                        targetState = bottomSlotState,
                        modifier = Modifier.fillMaxWidth(),
                        contentKey = { state ->
                            when (state) {
                                ExploreBottomSlotState.BaseQuiet -> 0
                                is ExploreBottomSlotState.SelectedFeature -> 1
                                is ExploreBottomSlotState.AvoidUndo -> 2
                            }
                        },
                        transitionSpec = {
                            ContentTransform(
                                targetContentEnter = MalamuteMotion.bottomChromeEnter(reduceMotion),
                                initialContentExit = MalamuteMotion.bottomChromeExit(reduceMotion),
                                sizeTransform = SizeTransform(clip = false) { _, _ ->
                                    tween(
                                        durationMillis = MalamuteMotion.durationMs(
                                            MalamuteMotion.STATE_SWAP_EXIT_MS,
                                            reduceMotion
                                        ),
                                        easing = MalamuteMotion.StandardEasing
                                    )
                                }
                            )
                        },
                        contentAlignment = Alignment.BottomEnd,
                        label = "exploreBottomExclusiveSlot"
                    ) { slot ->
                        when (slot) {
                            ExploreBottomSlotState.BaseQuiet -> {
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.BottomEnd
                                ) {
                                    val baseDest = skiGraph?.baseDestination
                                    BaseCarQuietPill(
                                        baseTitle = baseDest?.title,
                                        etaSeconds = baseEtaSeconds,
                                        isNight = isNight,
                                        onClick = {
                                            if (baseDest != null) {
                                                openRoutePreview(
                                                    ActiveRouteTarget(
                                                        title = baseDest.title,
                                                        destination = baseDest.toRouteDestination(),
                                                        pinPoint = GeoPoint(baseDest.lat, baseDest.lon),
                                                        badgeMeta = DestinationBadgeMeta.BaseCar
                                                    )
                                                )
                                            } else {
                                                Toast.makeText(context, "Load a .skipack to route back to base", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    )
                                }
                            }
                            is ExploreBottomSlotState.AvoidUndo -> {
                                val undo = slot.undo
                                AvoidUndoSnackbar(
                                    trailName = undo.name,
                                    statusSubtitle = undo.statusSubtitle,
                                    secondsRemaining = undo.secondsRemaining,
                                    isNight = isNight,
                                    onUndo = {
                                        graphOverlay = undo.previousOverlay
                                        pendingAvoidUndo = null
                                    }
                                )
                            }
                            is ExploreBottomSlotState.SelectedFeature -> {
                                Crossfade(
                                    targetState = slot.tap,
                                    modifier = Modifier.fillMaxWidth(),
                                    animationSpec = tween(
                                        durationMillis = MalamuteMotion.durationMs(MalamuteMotion.STATE_SWAP_ENTER_MS, reduceMotion)
                                    ),
                                    label = "selectedFeatureCrossfade"
                                ) { currentTap ->
                                    SelectedFeatureCard(
                                        tapTarget = currentTap,
                                        gradingSystem = gradingSystem,
                                        overlay = graphOverlay,
                                        isNight = isNight,
                                        unitSystem = riderProfile.unitSystem,
                                        onAvoid = { id, name, difficulty, isLift ->
                                            triggerAvoidEntity(id, name, difficulty, isLift)
                                        },
                                        onAllow = { id ->
                                            triggerAllowEntity(id)
                                        },
                                        onRoute = { dest ->
                                            openRoutePreview(dest)
                                        },
                                        onDismiss = { selectedTapTarget = null },
                                        graph = skiGraph,
                                        pinDemSample = if (currentTap is MapTapTarget.Pin &&
                                            pinDemSampleState?.first == (activePackHash to currentTap)
                                        ) {
                                            pinDemSampleState?.second
                                        } else {
                                            null
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Route Preview & 3-Trade-Off Sheet
            AnimatedVisibility(
                visible = showRoutePreview,
                enter = fadeIn(tween(MalamuteMotion.durationMs(MalamuteMotion.SHEET_ENTER_MS, reduceMotion), easing = MalamuteMotion.StandardEasing)),
                exit = fadeOut(tween(MalamuteMotion.durationMs(MalamuteMotion.SHEET_EXIT_MS, reduceMotion), easing = MalamuteMotion.ExitEasing))
            ) {
                val target = activeTarget ?: lastRouteTargetHolder.value
                if (target != null) {
                    val liftIdAndLabel = when (val d = target.destination) {
                        is RouteDestination.LiftLapTarget -> d.liftEntityId to d.label
                        is RouteDestination.LogicalEntityTarget -> if (target.badgeMeta == DestinationBadgeMeta.Lift) {
                            d.logicalEntityId to d.label
                        } else {
                            null
                        }
                        else -> null
                    }
                    val isLapPreview = target.destination is RouteDestination.LiftLapTarget
                    RoutePreviewSheet(
                        destinationTitle = target.title,
                        destinationBadge = target.badgeMeta,
                        routes = routeResult.routes,
                        selectedRouteIndex = selectedRouteIndex,
                        riderProfile = riderProfile,
                        gradingSystem = gradingSystem,
                        isNight = isNight,
                        failureReason = routeResult.failureReason,
                        onSelectRoute = { selectedRouteIndex = it },
                        isLapMode = isLapPreview,
                        onLapModeChange = liftIdAndLabel?.let { (liftId, liftLabel) ->
                            { wantLap ->
                                if (wantLap != isLapPreview) {
                                    val nextDest = if (wantLap) {
                                        RouteDestination.LiftLapTarget(liftId, liftLabel)
                                    } else {
                                        RouteDestination.LogicalEntityTarget(liftId, liftLabel, preferTop = false)
                                    }
                                    activeTarget = target.copy(destination = nextDest)
                                    selectedRouteIndex = 0
                                }
                            }
                        },
                        onQueueWaitChange = { preset ->
                            updateRiderProfile(riderProfile.copy(queueWaitPreset = preset))
                        },
                        onRiderProfileChange = { updated -> updateRiderProfile(updated) },
                        onAvoidEntity = { id, name -> triggerAvoidEntity(id, name) },
                        onStartNavigation = { route ->
                            val g = skiGraph
                            if (g != null) {
                                startActiveNavigation(g, target, route, simulate = false)
                            }
                        },
                        routePreviewMode = appSettings.routePreviewMode,
                        onLaunchPreviewOrSim = { route, startStepIndex ->
                            when (appSettings.routePreviewMode) {
                                RoutePreviewMode.STEP_PREVIEW -> enterStepPreview(route, startStepIndex)
                                RoutePreviewMode.HIGH_FIDELITY_SIM -> {
                                    val g = skiGraph
                                    if (g != null) {
                                        startActiveNavigation(
                                            g,
                                            target,
                                            route,
                                            simulate = true,
                                            startStepIndex = startStepIndex
                                        )
                                    }
                                }
                            }
                        },
                        avoidedRunCount = avoidedRunCount,
                        avoidedLiftCount = avoidedLiftCount,
                        onManageAvoidsClick = { showAvoidedSheet = true },
                        onBack = {
                            activeTarget = null
                            selectedRouteIndex = 0
                            cameraMode = MapCameraMode.FREE_PAN
                        },
                        onSheetHeightChanged = { previewSheetHeightPx = it },
                        onTopBarHeightChanged = { previewTopOverlayPx = it },
                        isAerialOffline = isAerialOffline,
                        topBarModifier = Modifier.animateEnterExit(
                            enter = MalamuteMotion.topChromeEnter(reduceMotion),
                            exit = MalamuteMotion.topChromeExit(reduceMotion)
                        ),
                        bottomSheetModifier = Modifier.animateEnterExit(
                            enter = MalamuteMotion.sheetEnter(reduceMotion),
                            exit = MalamuteMotion.sheetExit(reduceMotion)
                        ),
                        orientationMode = exploreOrientationMode,
                        lightingMode = lightingMode,
                        onToggleOrientationMode = { toggleExploreOrientation() },
                        onToggleLightingMode = { toggleLightingMode() },
                        backHandlerEnabled = showRoutePreview &&
                            !showSearch &&
                            !showSettingsScreen &&
                            !showPackManager &&
                            !showAvoidedSheet,
                        isOrientationTrackingActive = cameraMode != MapCameraMode.FREE_PAN,
                        undoSnackbarContent = {
                            AnimatedVisibility(
                                visible = pendingAvoidUndo != null,
                                enter = MalamuteMotion.snackbarEnter(reduceMotion),
                                exit = MalamuteMotion.snackbarExit(reduceMotion)
                            ) {
                                lastUndoHolder.value?.let { undo ->
                                    AvoidUndoSnackbar(
                                        trailName = undo.name,
                                        statusSubtitle = undo.statusSubtitle,
                                        secondsRemaining = undo.secondsRemaining,
                                        isNight = isNight,
                                        onUndo = {
                                            graphOverlay = undo.previousOverlay
                                            pendingAvoidUndo = null
                                        }
                                    )
                                }
                            }
                        }
                    )
                }
            }

            fun executeActiveNavDetour(candidates: List<DetourCandidate>) {
                val g = skiGraph ?: return
                val target = activeTarget ?: return
                val prevOverlay = graphOverlay
                val prevRoute = navUiState.activeSkiRoute
                val startMode = navSessionMode
                if (startMode != NavSessionMode.LIVE && startMode != NavSessionMode.HIGH_FIDELITY_SIM) return

                activeDetourJob?.cancel()
                activeDetourJob = scope.launch {
                    val winner = withContext(Dispatchers.Default) {
                        for (cand in candidates) {
                            val cleanIds = filterAvoidableEntityIds(cand.idsToAvoid, cand.primaryEntityId)
                            var testOverlay = prevOverlay
                            for (eid in cleanIds) {
                                testOverlay = testOverlay.withAvoided(eid)
                            }
                            val rerouted = navSession.computeRouteForOverlayChange(
                                graph = g,
                                destination = target.destination,
                                profile = riderProfile,
                                overlay = testOverlay
                            )
                            if (rerouted != null) {
                                return@withContext Triple(cand, testOverlay, rerouted)
                            }
                        }
                        null
                    }

                    if (navSessionMode != startMode || graphOverlay != prevOverlay) {
                        return@launch
                    }

                    if (winner == null) {
                        navHintMessage = "No alternate open route"
                        return@launch
                    }

                    val (cand, nextOverlay, rerouted) = winner
                    val displayEntityName = RouteStepBuilder.formatEntityDisplayName(
                        name = cand.name,
                        difficulty = cand.difficulty,
                        isLift = cand.isLift,
                        gradingSystem = g.manifest.grading_system
                    )
                    graphOverlay = nextOverlay
                    navSession.applyOverlayReroute(
                        graph = g,
                        destination = target.destination,
                        profile = riderProfile,
                        overlay = nextOverlay,
                        newRoute = rerouted,
                        closedTrailName = displayEntityName
                    )
                    val nextTrail = rerouted.steps.firstOrNull {
                        it.kind != StepKind.ARRIVE &&
                            !RouteStepBuilder.isUnnamedEntity(it.name) &&
                            it.name != displayEntityName
                    }?.name ?: "alternate path"
                    val deltaMin = if (prevRoute != null) {
                        ((rerouted.totalDurationSeconds - prevRoute.totalDurationSeconds) / 60.0).toInt()
                    } else {
                        0
                    }
                    val deltaText = when {
                        deltaMin > 0 -> " (+${deltaMin}m)"
                        deltaMin < 0 -> " (${deltaMin}m)"
                        else -> ""
                    }
                    pendingAvoidUndo = PendingAvoidUndo(
                        token = System.nanoTime(),
                        entityId = cand.primaryEntityId,
                        name = displayEntityName,
                        previousOverlay = prevOverlay,
                        previousFastDurationS = prevRoute?.totalDurationSeconds,
                        statusSubtitle = "Rerouted via $nextTrail$deltaText",
                        secondsRemaining = 5,
                        previousSkiRoute = prevRoute
                    )
                }
            }

            fun executeStepPreviewDetour(candidates: List<DetourCandidate>) {
                val g = skiGraph ?: return
                val target = activeTarget ?: return
                val prevPreview = stepPreviewRoute ?: return
                val prevOverlay = graphOverlay
                val orig = userOriginPoint ?: GeoPoint(g.manifest.centerLat, g.manifest.centerLon)
                val routeOrig = resolveUserOrigin(g, orig)

                activeDetourJob?.cancel()
                activeDetourJob = scope.launch {
                    val winner = withContext(Dispatchers.Default) {
                        for (cand in candidates) {
                            val cleanIds = filterAvoidableEntityIds(cand.idsToAvoid, cand.primaryEntityId)
                            var testOverlay = prevOverlay
                            for (eid in cleanIds) {
                                testOverlay = testOverlay.withAvoided(eid)
                            }
                            val computed = SkiRouter.route(
                                g,
                                routeOrig,
                                target.destination,
                                riderProfile,
                                testOverlay
                            )
                            val bypass = computed.routes.firstOrNull { it.tradeOff == prevPreview.tradeOff }
                                ?: computed.routes.firstOrNull()
                            if (bypass != null) {
                                return@withContext StepPreviewDetourResult(cand, testOverlay, computed, bypass)
                            }
                        }
                        null
                    }

                    if (navSessionMode != NavSessionMode.STEP_PREVIEW ||
                        stepPreviewRoute !== prevPreview ||
                        graphOverlay != prevOverlay
                    ) {
                        return@launch
                    }

                    if (winner == null) {
                        navHintMessage = "No alternate open route"
                        return@launch
                    }

                    val (cand, nextOverlay, computed, bypass) = winner
                    val displayEntityName = RouteStepBuilder.formatEntityDisplayName(
                        name = cand.name,
                        difficulty = cand.difficulty,
                        isLift = cand.isLift,
                        gradingSystem = g.manifest.grading_system
                    )
                    graphOverlay = nextOverlay
                    routeResult = computed
                    selectedRouteIndex = computed.routes.indexOf(bypass).coerceAtLeast(0)
                    stepPreviewRoute = bypass
                    stepPreviewIndex = stepPreviewIndex.coerceIn(0, (bypass.steps.size - 1).coerceAtLeast(0))
                    if (cameraMode == MapCameraMode.FREE_PAN) {
                        cameraMode = lastNavOrientationMode
                    }
                    val nextTrail = bypass.steps.firstOrNull {
                        it.kind != StepKind.ARRIVE &&
                            !RouteStepBuilder.isUnnamedEntity(it.name) &&
                            it.name != displayEntityName
                    }?.name ?: "alternate path"
                    val deltaMin = ((bypass.totalDurationSeconds - prevPreview.totalDurationSeconds) / 60.0).toInt()
                    val deltaText = when {
                        deltaMin > 0 -> " (+${deltaMin}m)"
                        deltaMin < 0 -> " (${deltaMin}m)"
                        else -> ""
                    }
                    pendingAvoidUndo = PendingAvoidUndo(
                        token = System.nanoTime(),
                        entityId = cand.primaryEntityId,
                        name = displayEntityName,
                        previousOverlay = prevOverlay,
                        previousFastDurationS = prevPreview.totalDurationSeconds,
                        statusSubtitle = "Rerouted via $nextTrail$deltaText",
                        secondsRemaining = 5,
                        previousPreviewRoute = prevPreview
                    )
                }
            }

            // Unified 3-Mode Turn-by-Turn Navigation Overlay (LIVE, STEP_PREVIEW, HIGH_FIDELITY_SIM)
            AnimatedVisibility(
                visible = isNavShellVisible,
                enter = fadeIn(tween(MalamuteMotion.durationMs(MalamuteMotion.STATE_SWAP_ENTER_MS, reduceMotion), easing = MalamuteMotion.StandardEasing)),
                exit = fadeOut(tween(MalamuteMotion.durationMs(MalamuteMotion.STATE_SWAP_EXIT_MS, reduceMotion), easing = MalamuteMotion.ExitEasing))
            ) {
                val displayNavMode = navSessionMode ?: lastNavModeHolder.value
                val activeNavSnapshot = if (displayNavMode == NavSessionMode.STEP_PREVIEW) {
                    if (navSessionMode == NavSessionMode.STEP_PREVIEW) {
                        stepPreviewSnapshot
                    } else {
                        lastStepPreviewSnapshotHolder.value
                    }
                } else {
                    navUiState
                }
                val displayTotalSteps = if (navSessionMode == NavSessionMode.STEP_PREVIEW) {
                    stepPreviewRoute?.steps?.size ?: 0
                } else {
                    lastStepPreviewTotalStepsHolder.value
                }
                NavigationScreen(
                    snapshot = activeNavSnapshot,
                    gradingSystem = gradingSystem,
                    unitSystem = riderProfile.unitSystem,
                    cameraMode = cameraMode,
                    lightingMode = lightingMode,
                    isNight = isNight,
                    showRecenter = cameraMode == MapCameraMode.FREE_PAN,
                    pendingUndoTrailName = pendingAvoidUndo?.name,
                    pendingUndoSubtitle = pendingAvoidUndo?.statusSubtitle,
                    pendingUndoSeconds = pendingAvoidUndo?.secondsRemaining ?: 0,
                    externalHintMessage = navHintMessage,
                    onToggleCameraMode = { cycleNavigationOrientation() },
                    onToggleLightingMode = { toggleLightingMode() },
                    onRecenter = {
                        cameraMode = lastNavOrientationMode
                        centerTriggerNonce++
                    },
                    onRepeatCue = {
                        navSession.repeatCue()?.let { cue ->
                            navHintMessage = cue.spokenText
                        }
                    },
                    onToggleMute = {
                        navSession.toggleMute(playEarcon = false)
                    },
                    onDetour = {
                        if (navSessionMode == NavSessionMode.STEP_PREVIEW) {
                            val route = stepPreviewRoute
                            if (route == null || route.steps.isEmpty()) {
                                navHintMessage = "No avoidable trail or lift ahead"
                                return@NavigationScreen
                            }
                            val safeIdx = stepPreviewIndex.coerceIn(0, route.steps.lastIndex)
                            val curStep = route.steps[safeIdx]
                            val plan = selectDetourCandidates(
                                currentKind = curStep.kind,
                                currentCandidate = curStep.toDetourCandidateOrNull(),
                                downstreamCandidates = route.steps.drop(safeIdx + 1).mapNotNull { it.toDetourCandidateOrNull() }
                            )
                            when (plan) {
                                DetourCandidatePlan.Disabled -> Unit
                                is DetourCandidatePlan.NoCandidate -> navHintMessage = plan.hintMessage
                                is DetourCandidatePlan.Candidates -> executeStepPreviewDetour(plan.items)
                            }
                        } else {
                            val curMeta = navUiState.currentStepMeta
                            val route = navUiState.activeSkiRoute
                            val remMetas = navUiState.remainingFerrostarSteps.mapNotNull {
                                navSession.routeAdapter.metaForStep(it)
                            }
                            val curIdx = if (route != null && curMeta != null) {
                                route.steps.indexOfFirst { it.stepId == curMeta.stepId }
                            } else {
                                -1
                            }
                            val currentCand = if (route != null && curIdx >= 0) {
                                route.steps[curIdx].toDetourCandidateOrNull()
                            } else {
                                curMeta?.toDetourCandidateOrNull()
                            }
                            val downstreamCands = if (route != null && curIdx >= 0) {
                                route.steps.drop(curIdx + 1).mapNotNull { it.toDetourCandidateOrNull() }
                            } else {
                                val metaCands = (listOfNotNull(navUiState.nextStepMeta) + remMetas.drop(1))
                                    .distinctBy { it.stepId }
                                    .mapNotNull { it.toDetourCandidateOrNull() }
                                metaCands
                            }
                            val plan = selectDetourCandidates(
                                currentKind = curMeta?.kind,
                                currentCandidate = currentCand,
                                downstreamCandidates = downstreamCands
                            )
                            when (plan) {
                                DetourCandidatePlan.Disabled -> Unit
                                is DetourCandidatePlan.NoCandidate -> navHintMessage = plan.hintMessage
                                is DetourCandidatePlan.Candidates -> executeActiveNavDetour(plan.items)
                            }
                        }
                    },
                    onUndoClosure = {
                        val undo = pendingAvoidUndo ?: return@NavigationScreen
                        graphOverlay = undo.previousOverlay
                        if (navSessionMode == NavSessionMode.STEP_PREVIEW) {
                            undo.previousPreviewRoute?.let { prevPreview ->
                                stepPreviewRoute = prevPreview
                                stepPreviewIndex = stepPreviewIndex.coerceIn(0, (prevPreview.steps.size - 1).coerceAtLeast(0))
                                val g = skiGraph
                                val target = activeTarget
                                if (g != null && target != null) {
                                    val orig = userOriginPoint ?: GeoPoint(g.manifest.centerLat, g.manifest.centerLon)
                                    val routeOrig = resolveUserOrigin(g, orig)
                                    scope.launch {
                                        val computed = withContext(Dispatchers.Default) {
                                            SkiRouter.route(
                                                g,
                                                routeOrig,
                                                target.destination,
                                                riderProfile,
                                                undo.previousOverlay
                                            )
                                        }
                                        routeResult = computed
                                        val restoredIdx = computed.routes.indexOfFirst { it.tradeOff == prevPreview.tradeOff }
                                        if (restoredIdx >= 0) {
                                            selectedRouteIndex = restoredIdx
                                        }
                                    }
                                }
                            }
                            pendingAvoidUndo = null
                        } else {
                            val g = skiGraph
                            val target = activeTarget
                            val restored = if (g != null && target != null) {
                                navSession.rerouteForOverlayChange(
                                    graph = g,
                                    destination = target.destination,
                                    profile = riderProfile,
                                    overlay = undo.previousOverlay,
                                    emitRerouteCue = false
                                )
                            } else {
                                null
                            }
                            if (restored == null) {
                                undo.previousSkiRoute?.let { prev ->
                                    navSession.replaceWithSkiRoute(prev, undo.previousOverlay, emitRerouteCue = false)
                                }
                            }
                            pendingAvoidUndo = null
                        }
                    },
                    onEndNavigation = {
                        endActiveNavigation(
                            returnToRoutePreview = false,
                            endReason = if (navUiState.isComplete) "ARRIVED" else "USER_HOLD_END"
                        )
                    },
                    isLockScreenMode = isLockScreenMode,
                    navSessionMode = displayNavMode,
                    isSimulationPaused = isSimulationPaused,
                    simulationSpeedMultiplier = simulationSpeedMultiplier,
                    onCycleSimulationSpeed = {
                        routeSimulator.cycleSpeedMultiplier()
                    },
                    onToggleSimulationPause = {
                        routeSimulator.togglePause()
                    },
                    onSkipToNextStep = {
                        navSession.skipToNextStep(routeSimulator)
                    },
                    stepPreviewStepIndex = stepPreviewIndex,
                    stepPreviewTotalSteps = displayTotalSteps,
                    onStepPreviewPrev = {
                        if (stepPreviewIndex > 0) {
                            stepPreviewIndex--
                            if (cameraMode == MapCameraMode.FREE_PAN) {
                                cameraMode = lastNavOrientationMode
                            }
                        }
                    },
                    onStepPreviewNext = {
                        val maxIdx = ((stepPreviewRoute?.steps?.size ?: 1) - 1).coerceAtLeast(0)
                        if (stepPreviewIndex < maxIdx) {
                            stepPreviewIndex++
                            if (cameraMode == MapCameraMode.FREE_PAN) {
                                cameraMode = lastNavOrientationMode
                            }
                        }
                    },
                    onStepPreviewJumpToIndex = { idx ->
                        val maxIdx = ((stepPreviewRoute?.steps?.size ?: 1) - 1).coerceAtLeast(0)
                        stepPreviewIndex = idx.coerceIn(0, maxIdx)
                        if (cameraMode == MapCameraMode.FREE_PAN) {
                            cameraMode = lastNavOrientationMode
                        }
                    },
                    onStartNavFromStepPreview = {
                        val g = skiGraph
                        val target = activeTarget
                        val currentRoute = stepPreviewRoute
                        if (g != null && target != null && currentRoute != null) {
                            startActiveNavigation(g, target, currentRoute, simulate = false)
                        }
                    },
                    onExitStepPreview = {
                        exitStepPreview()
                    },
                    topChromeModifier = Modifier.animateEnterExit(
                        enter = MalamuteMotion.topChromeEnter(reduceMotion),
                        exit = MalamuteMotion.topChromeExit(reduceMotion)
                    ),
                    bottomChromeModifier = Modifier.animateEnterExit(
                        enter = MalamuteMotion.bottomChromeEnter(reduceMotion),
                        exit = MalamuteMotion.bottomChromeExit(reduceMotion)
                    ),
                    orientationDisplayMode = if (cameraMode == MapCameraMode.FREE_PAN) {
                        lastNavOrientationMode
                    } else {
                        cameraMode
                    },
                    onTopOverlayHeightChanged = { navTopOverlayPx = it },
                    onBottomCenterHeightChanged = { navBottomCenterPx = it },
                    isAerialOffline = isAerialOffline,
                    onAvoidEntity = { entityId, entityName ->
                        if (navSessionMode == NavSessionMode.STEP_PREVIEW) {
                            val matchedStep = stepPreviewRoute?.steps?.firstOrNull { it.primaryEntityId == entityId }
                            executeStepPreviewDetour(
                                listOf(
                                    DetourCandidate(
                                        idsToAvoid = matchedStep?.logicalEntityIds ?: listOf(entityId),
                                        primaryEntityId = entityId,
                                        name = entityName,
                                        difficulty = matchedStep?.difficulty ?: RawDifficulty.BLUE,
                                        isLift = matchedStep?.kind == StepKind.LIFT || entityId.startsWith("lift:")
                                    )
                                )
                            )
                        } else {
                            val matchedStep = navUiState.activeSkiRoute?.steps?.firstOrNull { it.primaryEntityId == entityId }
                            executeActiveNavDetour(
                                listOf(
                                    DetourCandidate(
                                        idsToAvoid = matchedStep?.logicalEntityIds ?: listOf(entityId),
                                        primaryEntityId = entityId,
                                        name = entityName,
                                        difficulty = matchedStep?.difficulty ?: RawDifficulty.BLUE,
                                        isLift = matchedStep?.kind == StepKind.LIFT || entityId.startsWith("lift:")
                                    )
                                )
                            )
                        }
                    },
                    isOrientationTrackingActive = cameraMode != MapCameraMode.FREE_PAN
                )
            }

            // Dismissible / auto-hiding Aerial Offline notification pill with inline DAY switch
            AnimatedVisibility(
                visible = showAerialOfflinePill && isAerialOffline && !showSearch && !showSettingsScreen,
                enter = MalamuteMotion.snackbarEnter(reduceMotion),
                exit = MalamuteMotion.snackbarExit(reduceMotion),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(
                        top = with(density) { activeTopOverlayPx.toDp() } + 6.dp,
                        start = 12.dp,
                        end = 80.dp
                    )
            ) {
                AerialOfflineBannerPill(
                    onSwitchToDay = {
                        lightingMode = MapLightingMode.DAYLIGHT
                        val updated = appSettings.copy(mapLightingMode = MapLightingMode.DAYLIGHT)
                        appSettings = updated
                        prefsStore.save(updated)
                        showAerialOfflinePill = false
                    },
                    onDismiss = { showAerialOfflinePill = false }
                )
            }

            // Full-screen OS-themed Search Overlay
            AnimatedVisibility(
                visible = showSearch,
                enter = MalamuteMotion.overlayEnter(MalamuteMotion.STATE_SWAP_ENTER_MS, reduceMotion),
                exit = MalamuteMotion.overlayExit(MalamuteMotion.STATE_SWAP_EXIT_MS, reduceMotion)
            ) {
                val parsedCoord = remember(searchQuery) {
                    DestinationSearch.parseCoordinates(searchQuery)?.let { pt ->
                        SearchDestination.Coordinates(
                            title = String.format(java.util.Locale.US, "%.5f, %.5f", pt.lat, pt.lon),
                            subtitle = "Pasted GPS Coordinates",
                            lat = pt.lat,
                            lon = pt.lon
                        )
                    }
                }
                val availablePoiFilters = remember(skiGraph) {
                    skiGraph?.let { DestinationSearch.availablePoiFilters(it) }.orEmpty()
                }
                val searchResult = remember(
                    skiGraph,
                    searchQuery,
                    graphOverlay,
                    selectedPoiFilter,
                    userOriginPoint,
                    riderProfile.unitSystem
                ) {
                    val g = skiGraph ?: return@remember null
                    val browseLimit = if (searchQuery.isBlank() && selectedPoiFilter == null) 120 else 60
                    DestinationSearch.searchWithTotals(
                        graph = g,
                        query = searchQuery,
                        overlay = graphOverlay,
                        poiFilter = selectedPoiFilter,
                        originPoint = userOriginPoint,
                        unitSystem = riderProfile.unitSystem,
                        limit = browseLimit
                    )
                }
                val filteredItems = remember(searchResult) {
                    searchResult?.items?.filter { it !is SearchDestination.Coordinates }.orEmpty()
                }
                SearchOverlay(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    items = filteredItems,
                    parsedGpsMatch = parsedCoord,
                    baseDestination = skiGraph?.baseDestination,
                    gradingSystem = gradingSystem,
                    overlay = graphOverlay,
                    onSelectDestination = { dest ->
                        openRoutePreview(
                            ActiveRouteTarget(
                                title = dest.title,
                                destination = dest.toRouteDestination(),
                                pinPoint = GeoPoint(dest.lat, dest.lon),
                                badgeMeta = dest.toDestinationBadgeMeta()
                            )
                        )
                    },
                    onSelectBaseDestination = { baseDest ->
                        openRoutePreview(
                            ActiveRouteTarget(
                                title = baseDest.title,
                                destination = baseDest.toRouteDestination(),
                                pinPoint = GeoPoint(baseDest.lat, baseDest.lon),
                                badgeMeta = DestinationBadgeMeta.BaseCar
                            )
                        )
                    },
                    onPickPinOnMap = {
                        showSearch = false
                        selectedTapTarget = null
                        activeTarget = null
                        pickPinMode = true
                    },
                    onDismiss = { showSearch = false },
                    backHandlerEnabled = showSearch,
                    availablePoiFilters = availablePoiFilters,
                    selectedPoiFilter = selectedPoiFilter,
                    onSelectPoiFilter = { nextFilter ->
                        if (nextFilter != null && searchQuery.isNotBlank()) {
                            searchQuery = ""
                        }
                        selectedPoiFilter = nextFilter
                    },
                    sectionTotals = searchResult?.totals,
                    isVisible = showSearch
                )
            }

            AnimatedVisibility(
                visible = showSettingsScreen,
                enter = MalamuteMotion.overlayEnter(MalamuteMotion.SHEET_ENTER_MS, reduceMotion),
                exit = MalamuteMotion.overlayExit(MalamuteMotion.SHEET_EXIT_MS, reduceMotion)
            ) {
                SettingsAndWatchScreen(
                    settings = appSettings,
                    riderProfile = riderProfile,
                    gradingSystem = gradingSystem,
                    installedPacks = installedPacks,
                    activePack = activePack,
                    remoteCatalog = remoteCatalog,
                    isSyncingCatalog = isSyncingCatalog,
                    downloadQueueState = downloadQueueState,
                    importError = packImportError,
                    onSettingsChange = { updated ->
                        val normalized = if (!updated.showBreadcrumbs && updated.pocketTrackingEnabled) {
                            updated.copy(pocketTrackingEnabled = false)
                        } else {
                            updated
                        }
                        val turnedOnBreadcrumbs = normalized.showBreadcrumbs && !appSettings.showBreadcrumbs
                        val turnedOnPocket = normalized.pocketTrackingEnabled && !appSettings.pocketTrackingEnabled
                        appSettings = normalized
                        prefsStore.save(normalized)
                        if (!normalized.watchTurnAlertsEnabled) {
                            garminNotificationManager.cancelActiveTurnNotification()
                        }
                        if (turnedOnBreadcrumbs || turnedOnPocket) {
                            val hasLocation = HardwareLocationDataSource.hasLocationPermission(context)
                            val needNotif = turnedOnPocket &&
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                !GarminNotificationManager.hasPostNotificationsPermission(context)
                            if (!hasLocation || needNotif) {
                                if (!hasLocation && turnedOnPocket) {
                                    pendingPocketPermissionPrompt = true
                                }
                                val missing = buildList {
                                    if (!hasLocation) {
                                        add(Manifest.permission.ACCESS_FINE_LOCATION)
                                        add(Manifest.permission.ACCESS_COARSE_LOCATION)
                                    }
                                    if (needNotif) {
                                        add(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                }.toTypedArray()
                                if (missing.isNotEmpty()) {
                                    navPermissionLauncher.launch(missing)
                                }
                            }
                        }
                    },
                    onRiderProfileChange = { updated -> updateRiderProfile(updated) },
                    onSelectPack = { pack ->
                        activePack = pack
                        packDownloadQueue.clearCompletionBanner()
                        showSettingsScreen = false
                    },
                    onRemovePack = { pack -> removeInstalledPack(pack) },
                    onDownloadRemotePack = { entry -> downloadRemotePack(entry) },
                    onCancelDownload = { resortId -> packDownloadQueue.cancel(resortId) },
                    onSyncCatalogClick = { syncRemoteCatalog() },
                    onImportClick = { safImportLauncher.launch(arrayOf("*/*")) },
                    onDismiss = {
                        activateMostRecentDownloadedPackIfNoneActive()
                        packDownloadQueue.clearCompletionBanner()
                        showSettingsScreen = false
                    },
                    gpxReplayError = gpxReplayError,
                    onReplayGpxClick = {
                        gpxReplayError = null
                        gpxReplayLauncher.launch(arrayOf("*/*"))
                    },
                    backHandlerEnabled = showSettingsScreen,
                    hasBreadcrumbsToday = breadcrumbSnapshot.totalPointCount > 0,
                    onClearBreadcrumbsClick = {
                        scope.launch {
                            val resortId = skiGraph?.manifest?.resort_id
                            if (!resortId.isNullOrBlank()) {
                                withContext(Dispatchers.IO) {
                                    breadcrumbTracker.clearToday(resortId)
                                }
                            }
                        }
                    },
                    navDiagSummary = navDiagSummary,
                    navDiagRecentFailures = navDiagRecentFailures,
                    onShareDiagnosticsClick = {
                        scope.launch {
                            val exported = withContext(Dispatchers.IO) {
                                diagnosticsLogger.exportLogToCache(context.cacheDir)
                            }
                            runCatching {
                                val uri = FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.fileprovider",
                                    exported
                                )
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    putExtra(Intent.EXTRA_SUBJECT, "Malamute Routing Diagnostics (.jsonl)")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                val chooser = Intent.createChooser(sendIntent, "Share Routing Diagnostics").apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(chooser)
                            }
                        }
                    },
                    onClearDiagnosticsClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                diagnosticsLogger.clear()
                            }
                            diagRefreshNonce++
                        }
                    }
                )
            }

            if (showPackManager) {
                PackManagerSheet(
                    installedPacks = installedPacks,
                    activePack = activePack,
                    remoteCatalog = remoteCatalog,
                    manifestUrl = appSettings.manifestUrl,
                    isSyncingCatalog = isSyncingCatalog,
                    downloadQueueState = downloadQueueState,
                    onSelectPack = { pack ->
                        activePack = pack
                        packDownloadQueue.clearCompletionBanner()
                        showPackManager = false
                    },
                    onRemovePack = { pack -> removeInstalledPack(pack) },
                    onDownloadRemotePack = { entry -> downloadRemotePack(entry) },
                    onCancelDownload = { resortId -> packDownloadQueue.cancel(resortId) },
                    onDismissCompletionBanner = { packDownloadQueue.clearCompletionBanner() },
                    onSyncCatalogClick = { syncRemoteCatalog() },
                    onManifestUrlChange = { url ->
                        val updated = appSettings.copy(manifestUrl = url)
                        appSettings = updated
                        prefsStore.save(updated)
                    },
                    onImportClick = { safImportLauncher.launch(arrayOf("*/*")) },
                    onOpenSettingsClick = {
                        packDownloadQueue.clearCompletionBanner()
                        showPackManager = false
                        showSettingsScreen = true
                    },
                    onDismiss = {
                        activateMostRecentDownloadedPackIfNoneActive()
                        packDownloadQueue.clearCompletionBanner()
                        showPackManager = false
                    },
                    importError = packImportError,
                    isLightStatusBar = !isDarkStatusBar
                )
            }

            if (showAvoidedSheet) {
                AvoidedItemsSheet(
                    items = avoidedItems,
                    gradingSystem = gradingSystem,
                    onAllowItem = { entityId ->
                        val willBeEmpty = (graphOverlay.avoidedEntityIds - entityId).isEmpty()
                        triggerAllowEntity(entityId)
                        if (willBeEmpty) {
                            showAvoidedSheet = false
                        }
                    },
                    onClearAll = {
                        val clearedOverlay = graphOverlay.withoutAllAvoided()
                        graphOverlay = clearedOverlay
                        pendingAvoidUndo = null
                        showAvoidedSheet = false
                        recomputeStepPreviewIfActive(clearedOverlay)
                    },
                    onDismiss = { showAvoidedSheet = false },
                    isLightStatusBar = !isDarkStatusBar
                )
            }
        }
    }
}

@Composable
private fun PickPinBanner(
    isNight: Boolean,
    onCancel: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MalamuteColors.SlateInk,
        contentColor = Color.White,
        border = if (isNight) BorderStroke(1.dp, MalamuteColors.NightOutline) else null,
        shadowElevation = if (isNight) 0.dp else 4.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Tap any trail, lift, or spot on the map",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clickable(onClick = onCancel)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Cancel",
                    style = MaterialTheme.typography.labelMedium,
                    color = MalamuteColors.AlpenglowNight
                )
            }
        }
    }
}

private fun formatBasePillLabel(baseTitle: String?): String {
    val trimmed = baseTitle?.trim().orEmpty()
    if (trimmed.isEmpty() ||
        trimmed.equals("Base / Car", ignoreCase = true) ||
        trimmed.equals("Base", ignoreCase = true)
    ) {
        return "Base / Car"
    }
    if (trimmed.contains(" · ")) {
        val tail = trimmed.substringAfterLast(" · ").trim()
        if (tail.isNotEmpty()) {
            return "Base · $tail"
        }
    }
    return "Base · $trimmed"
}

@Composable
private fun BaseCarQuietPill(
    baseTitle: String?,
    etaSeconds: Double?,
    isNight: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val inkColor = if (isNight) MalamuteColors.NightInk else MalamuteColors.SlateInk
    val iconTint = if (isNight) MalamuteColors.AlpenglowNight else MalamuteColors.AlpenglowPrimary
    Surface(
        onClick = onClick,
        modifier = modifier
            .defaultMinSize(minHeight = 50.dp)
            .widthIn(max = 260.dp),
        shape = CircleShape,
        color = if (isNight) MalamuteColors.NightSurface else MalamuteColors.PorcelainSurface.copy(alpha = 0.96f),
        border = BorderStroke(
            width = 1.dp,
            color = if (isNight) MalamuteColors.NightOutline else MalamuteColors.DaylightHairline
        ),
        shadowElevation = if (isNight) 0.dp else 4.dp
    ) {
        Row(
            modifier = Modifier.padding(
                start = 14.dp,
                end = if (etaSeconds != null) 8.dp else 14.dp,
                top = 8.dp,
                bottom = 8.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.DirectionsCar,
                contentDescription = "Back to base",
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = formatBasePillLabel(baseTitle),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = inkColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            etaSeconds?.let { eta ->
                Surface(
                    shape = CircleShape,
                    color = if (isNight) MalamuteColors.PillBgNight else MalamuteColors.PorcelainSubbar
                ) {
                    Text(
                        text = UnitFormatter.formatEtaMinutesShort(eta),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = inkColor,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SelectedFeatureCard(
    tapTarget: MapTapTarget,
    gradingSystem: GradingSystem,
    overlay: GraphOverlay,
    isNight: Boolean,
    unitSystem: UnitSystem = UnitSystem.METRIC,
    onAvoid: (logicalEntityId: String, name: String, difficulty: RawDifficulty, isLift: Boolean) -> Unit,
    onAllow: (logicalEntityId: String) -> Unit,
    onRoute: (ActiveRouteTarget) -> Unit,
    onDismiss: () -> Unit,
    graph: SkiGraph? = null,
    pinDemSample: DemSample? = null
) {
    val fontScale = LocalDensity.current.fontScale
    val surfaceColor = if (isNight) MalamuteColors.NightSurface else MalamuteColors.PorcelainSurface
    val entityId = when (tapTarget) {
        is MapTapTarget.Edge -> tapTarget.logicalEntityId
        is MapTapTarget.Bowl -> tapTarget.bowl.logicalEntityId
        is MapTapTarget.Poi -> null
        is MapTapTarget.Pin -> null
    }
    val poiChildren = if (tapTarget is MapTapTarget.Poi && tapTarget.poi.poiId > 0L) {
        graph?.childPoisFor(tapTarget.poi.poiId).orEmpty()
    } else {
        emptyList()
    }
    val poiCapabilities = if (tapTarget is MapTapTarget.Poi) {
        tapTarget.poi.capabilityLabels(poiChildren)
    } else {
        emptyList()
    }
    val hostedVenueNames = remember(poiChildren) {
        poiChildren.filter { it.isNamed && it.name.isNotBlank() }.map { it.name }.distinct()
    }
    val nearestLandmark = remember(tapTarget, graph) {
        if (tapTarget is MapTapTarget.Poi &&
            (!tapTarget.poi.isNamed || tapTarget.poi.name.isBlank()) &&
            tapTarget.poi.parentPoiId == null
        ) {
            graph?.nearestLandmarkName(
                tapTarget.poi.lat,
                tapTarget.poi.lon,
                excludePoiId = tapTarget.poi.poiId,
                maxMeters = 250.0
            )
        } else {
            null
        }
    }
    val title = when (tapTarget) {
        is MapTapTarget.Edge -> RouteStepBuilder.formatEntityDisplayName(
            tapTarget.name,
            tapTarget.difficulty,
            tapTarget.isLift,
            gradingSystem
        )
        is MapTapTarget.Bowl -> tapTarget.bowl.name
        is MapTapTarget.Poi -> {
            val poi = tapTarget.poi
            val catLabel = formatPoiCategoryLabel(poi.category)
            if (poi.isNamed && poi.name.isNotBlank()) {
                poi.name
            } else if (nearestLandmark != null) {
                "$catLabel · near $nearestLandmark"
            } else {
                catLabel
            }
        }
        is MapTapTarget.Pin -> "Pinned Location"
    }
    val subtitle = when (tapTarget) {
        is MapTapTarget.Poi -> {
            val catLabel = formatPoiCategoryLabel(tapTarget.poi.category)
            val parentName = tapTarget.poi.parentPoiId?.let { pid ->
                graph?.poisById?.get(pid)?.name?.takeIf { it.isNotBlank() }
            }
            val eleLabel = tapTarget.eleM?.takeIf { it.isFinite() && it > 0.0 }?.let {
                UnitFormatter.formatElevation(it, unitSystem)
            }
            val isUnnamed = !tapTarget.poi.isNamed || tapTarget.poi.name.isBlank()
            val isStandaloneUnnamed = isUnnamed && tapTarget.poi.parentPoiId == null
            buildString {
                if (isStandaloneUnnamed) {
                    append("Standalone")
                } else if (!(isUnnamed && parentName != null)) {
                    append(catLabel)
                }
                if (parentName != null) {
                    if (isNotEmpty()) append(" · ")
                    append("inside $parentName")
                }
                if (eleLabel != null) {
                    if (isNotEmpty()) append(" · ")
                    append(eleLabel)
                }
            }
        }
        is MapTapTarget.Bowl -> {
            "${tapTarget.bowl.difficulty.toRiderTier(gradingSystem).displayLabel} · Bowl / Area"
        }
        is MapTapTarget.Pin -> {
            String.format(java.util.Locale.US, "%.5f, %.5f", tapTarget.lat, tapTarget.lon)
        }
        else -> null
    }
    val isLift = tapTarget is MapTapTarget.Edge && tapTarget.isLift
    val difficulty = when (tapTarget) {
        is MapTapTarget.Edge -> tapTarget.difficulty
        is MapTapTarget.Bowl -> tapTarget.bowl.difficulty
        is MapTapTarget.Poi, is MapTapTarget.Pin -> RawDifficulty.BLUE
    }
    val isAvoided = entityId != null && overlay.isAvoided(entityId)
    val isLiveHold = entityId != null && overlay.isLiveHold(entityId)
    val isLiveClosed = entityId != null && overlay.isLiveClosed(entityId)

    val dest = when (tapTarget) {
        is MapTapTarget.Edge -> {
            val pt = GeoPoint(tapTarget.lat, tapTarget.lon)
            if (tapTarget.isLift) {
                ActiveRouteTarget(
                    title = title,
                    destination = RouteDestination.LogicalEntityTarget(tapTarget.logicalEntityId, title, preferTop = false),
                    pinPoint = pt,
                    badgeMeta = DestinationBadgeMeta.Lift
                )
            } else {
                ActiveRouteTarget(
                    title = title,
                    destination = RouteDestination.SurfacePoint(tapTarget.lat, tapTarget.lon, title),
                    pinPoint = pt,
                    badgeMeta = DestinationBadgeMeta.RunOrBowl(tapTarget.difficulty, tapTarget.pisteRef)
                )
            }
        }
        is MapTapTarget.Bowl -> ActiveRouteTarget(
            title = tapTarget.bowl.name,
            destination = RouteDestination.SurfacePoint(tapTarget.lat, tapTarget.lon, tapTarget.bowl.name),
            pinPoint = GeoPoint(tapTarget.lat, tapTarget.lon),
            badgeMeta = DestinationBadgeMeta.RunOrBowl(tapTarget.bowl.difficulty)
        )
        is MapTapTarget.Poi -> ActiveRouteTarget(
            title = title,
            destination = tapTarget.toRouteDestination(title),
            pinPoint = GeoPoint(tapTarget.lat, tapTarget.lon),
            badgeMeta = DestinationBadgeMeta.Poi(tapTarget.poi.category)
        )
        is MapTapTarget.Pin -> ActiveRouteTarget(
            title = title,
            destination = RouteDestination.SurfacePoint(tapTarget.lat, tapTarget.lon, title),
            pinPoint = GeoPoint(tapTarget.lat, tapTarget.lon),
            badgeMeta = DestinationBadgeMeta.Pin
        )
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = surfaceColor,
        border = BorderStroke(1.dp, if (isNight) MalamuteColors.NightOutline else MalamuteColors.DaylightHairline),
        shadowElevation = if (isNight) 0.dp else 6.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(start = 14.dp, end = 4.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (tapTarget) {
                    is MapTapTarget.Edge -> {
                        if (tapTarget.isLift) {
                            SkiLiftIcon(
                                contentDescription = "Lift",
                                tint = if (isNight) MalamuteColors.LiftSlateNight else MalamuteColors.LiftSlate,
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            DifficultyBadge(
                                difficulty = tapTarget.difficulty,
                                gradingSystem = gradingSystem,
                                pisteRef = tapTarget.pisteRef,
                                size = 20.dp,
                                haloColor = surfaceColor,
                                isNight = isNight
                            )
                        }
                    }
                    is MapTapTarget.Bowl -> {
                        DifficultyBadge(
                            difficulty = tapTarget.bowl.difficulty,
                            gradingSystem = gradingSystem,
                            size = 20.dp,
                            haloColor = surfaceColor,
                            isNight = isNight
                        )
                    }
                    is MapTapTarget.Poi -> {
                        if (isSafetyPoiCategory(tapTarget.poi.category)) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isNight) Color(0xFF3F161D) else Color(0xFFFEE2E2),
                                border = BorderStroke(
                                    1.dp,
                                    if (isNight) Color(0xFFFCA5A5) else Color(0xFFC81E1E)
                                )
                            ) {
                                Box(
                                    modifier = Modifier.padding(4.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    SkiPoiIcon(
                                        category = tapTarget.poi.category,
                                        contentDescription = formatPoiCategoryLabel(tapTarget.poi.category),
                                        tint = if (isNight) Color(0xFFFCA5A5) else Color(0xFFC81E1E),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        } else {
                            SkiPoiIcon(
                                category = tapTarget.poi.category,
                                contentDescription = formatPoiCategoryLabel(tapTarget.poi.category),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    is MapTapTarget.Pin -> {
                        Icon(
                            imageVector = Icons.Default.LocationOn,
                            contentDescription = "Pin",
                            tint = if (isNight) MalamuteColors.AlpenglowNight else MalamuteColors.AlpenglowPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = if (fontScale >= 1.2f) 2 else 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            style = if (tapTarget is MapTapTarget.Pin) {
                                MaterialTheme.typography.labelSmall
                            } else {
                                MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 13.sp,
                                    fontFeatureSettings = "tnum"
                                )
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (fontScale >= 1.2f) 2 else 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                when {
                    isLiveClosed -> {
                        Surface(
                            shape = CircleShape,
                            color = MalamuteColors.ClosureCrimson
                        ) {
                            Text(
                                text = "CLOSED",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold
                                ),
                                color = Color.White,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    isLiveHold -> {
                        Surface(
                            shape = CircleShape,
                            color = if (isNight) MalamuteColors.HoldAmberContainerNight else MalamuteColors.HoldAmberContainer
                        ) {
                            Text(
                                text = "ON HOLD",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold
                                ),
                                color = if (isNight) MalamuteColors.HoldAmberOnContainerNight else MalamuteColors.HoldAmberOnContainer,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    isAvoided -> {
                        Surface(
                            shape = CircleShape,
                            color = if (isNight) MalamuteColors.HoldToEndNightBg else MalamuteColors.SlateInk
                        ) {
                            Text(
                                text = "AVOIDED",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold
                                ),
                                color = Color.White,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Dismiss",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Row 2: Run/Bowl attribute chips, Consolidated Lodge capabilities / hosted venues, or Pin DEM instrument strip
            when (tapTarget) {
                is MapTapTarget.Edge -> {
                    if (!tapTarget.isLift && (tapTarget.isGladed || tapTarget.isMogul || tapTarget.isLit)) {
                        RunAttributeChipRow(
                            isGladed = tapTarget.isGladed,
                            isMogul = tapTarget.isMogul,
                            isLit = tapTarget.isLit,
                            isNight = isNight
                        )
                    }
                }
                is MapTapTarget.Bowl -> {
                    val b = tapTarget.bowl
                    if (b.isGladed || b.isMogul || b.isLit) {
                        RunAttributeChipRow(
                            isGladed = b.isGladed,
                            isMogul = b.isMogul,
                            isLit = b.isLit,
                            isNight = isNight
                        )
                    }
                }
                is MapTapTarget.Poi -> {
                    if (poiCapabilities.isNotEmpty()) {
                        val visible = poiCapabilities.take(5)
                        val extra = poiCapabilities.size - visible.size
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            for (label in visible) {
                                PoiCapabilityChip(
                                    label = label,
                                    isDark = isNight,
                                    compact = false
                                )
                            }
                            if (extra > 0) {
                                PoiCapabilityChip(
                                    label = "+$extra",
                                    isDark = isNight,
                                    compact = false
                                )
                            }
                        }
                    }
                    if (hostedVenueNames.isNotEmpty()) {
                        Text(
                            text = "Inside: ${hostedVenueNames.joinToString(", ")}",
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.5.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        )
                    }
                }
                is MapTapTarget.Pin -> {
                    PinDemInstrumentStrip(
                        sample = pinDemSample,
                        unitSystem = unitSystem,
                        isNight = isNight,
                        fontScale = fontScale,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                    )
                }
            }

            if (entityId != null && tapTarget is MapTapTarget.Edge && tapTarget.isLift) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                ) {
                    val useCompactWeights = fontScale >= 1.2f && maxWidth < 340.dp
                    val routeWeight = if (useCompactWeights) 1.18f else 1f
                    val lapWeight = if (useCompactWeights) 0.82f else 1f

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (isAvoided) {
                                    onAllow(entityId)
                                }
                                onRoute(dest)
                            },
                            modifier = Modifier
                                .weight(routeWeight)
                                .defaultMinSize(minHeight = 48.dp),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Route,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isAvoided || isLiveHold) "Route anyway" else "Route to Lift",
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                if (isAvoided) {
                                    onAllow(entityId)
                                }
                                onRoute(
                                    dest.copy(
                                        destination = RouteDestination.LiftLapTarget(
                                            liftEntityId = tapTarget.logicalEntityId,
                                            label = title
                                        )
                                    )
                                )
                            },
                            enabled = !isLiveClosed,
                            modifier = Modifier
                                .weight(lapWeight)
                                .defaultMinSize(minHeight = 48.dp),
                            shape = CircleShape,
                            border = BorderStroke(
                                width = if (!isLiveClosed) 1.5.dp else 1.dp,
                                color = if (!isLiveClosed) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline
                                }
                            ),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Loop,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Lap Lift",
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = {
                        if (isAvoided) {
                            onAllow(entityId)
                        } else {
                            onAvoid(entityId, title, difficulty, isLift)
                        }
                    },
                    enabled = !isLiveClosed,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .defaultMinSize(minHeight = 48.dp),
                    shape = CircleShape,
                    border = BorderStroke(
                        width = 1.5.dp,
                        color = if (isNight) MalamuteColors.NightOutline else MalamuteColors.SlateOutline
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = when {
                            isLiveClosed -> Icons.Default.Block
                            isAvoided -> Icons.Default.Replay
                            else -> Icons.AutoMirrored.Filled.AltRoute
                        },
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = when {
                            isLiveClosed -> "Closed by resort"
                            isAvoided -> "Stop avoiding"
                            else -> "Avoid"
                        },
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else if (entityId != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            if (isAvoided) {
                                onAllow(entityId)
                            } else {
                                onAvoid(entityId, title, difficulty, isLift)
                            }
                        },
                        enabled = !isLiveClosed,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp),
                        shape = CircleShape,
                        border = BorderStroke(
                            width = 1.5.dp,
                            color = if (isNight) MalamuteColors.NightOutline else MalamuteColors.SlateOutline
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = when {
                                isLiveClosed -> Icons.Default.Block
                                isAvoided -> Icons.Default.Replay
                                else -> Icons.AutoMirrored.Filled.AltRoute
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = when {
                                isLiveClosed -> "Closed by resort"
                                isAvoided -> if (fontScale >= 1.3f) "Allow" else "Stop avoiding"
                                else -> "Avoid"
                            },
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Button(
                        onClick = {
                            if (isAvoided) {
                                onAllow(entityId)
                            }
                            onRoute(dest)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Route,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isAvoided || isLiveHold) "Route anyway" else "Route here",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                Button(
                    onClick = { onRoute(dest) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .defaultMinSize(minHeight = 48.dp),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Route,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Route here",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RunAttributeChipRow(
    isGladed: Boolean,
    isMogul: Boolean,
    isLit: Boolean,
    isNight: Boolean
) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (isGladed) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (isNight) Color(0xFF142921) else Color(0xFFEAF5EE),
                border = BorderStroke(1.dp, if (isNight) Color(0xFF285943) else Color(0xFFB7DEC4))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Forest,
                        contentDescription = null,
                        tint = if (isNight) Color(0xFF4ADE80) else Color(0xFF15844A),
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Gladed",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.sp
                        ),
                        color = if (isNight) Color(0xFFA7F3D0) else Color(0xFF14532D),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
        if (isMogul) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ms_moguls),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Moguls",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
        if (isLit) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (isNight) MalamuteColors.HoldAmberContainerNight else MalamuteColors.HoldAmberContainer,
                border = BorderStroke(
                    1.dp,
                    if (isNight) Color(0xFF92400E) else Color(0xFFFCD34D)
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Lightbulb,
                        contentDescription = null,
                        tint = if (isNight) MalamuteColors.HoldAmberOnContainerNight else MalamuteColors.HoldAmberOnContainer,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Lit",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.sp
                        ),
                        color = if (isNight) MalamuteColors.HoldAmberOnContainerNight else MalamuteColors.HoldAmberOnContainer,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun PinDemInstrumentStrip(
    sample: DemSample?,
    unitSystem: UnitSystem,
    isNight: Boolean,
    fontScale: Float,
    modifier: Modifier = Modifier
) {
    val elevText = sample?.let { UnitFormatter.formatElevation(it.elevationM, unitSystem) } ?: "—"
    val slopeText = sample?.let { "${it.slopeDeg.roundToInt()}° · ${it.slopePct.roundToInt()}%" } ?: "—"
    val aspectText = sample?.let {
        if (it.aspectLabel == "Flat") {
            "Flat"
        } else {
            val roundedDeg = ((it.aspectDeg.roundToInt() % 360) + 360) % 360
            "${it.aspectLabel} · ${roundedDeg}°"
        }
    } ?: "—"
    val borderColor = if (isNight) MalamuteColors.NightOutline else MalamuteColors.DaylightHairline
    val dividerColor = if (isNight) MalamuteColors.NightOutline else Color(0xFFCBD5E1)

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, borderColor)
    ) {
        if (fontScale < 1.1f) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DemInstrumentCell("ELEV", elevText, Modifier.weight(1f))
                VerticalDivider(
                    thickness = 1.dp,
                    color = dividerColor,
                    modifier = Modifier.fillMaxHeight()
                )
                DemInstrumentCell("SLOPE", slopeText, Modifier.weight(1f))
                VerticalDivider(
                    thickness = 1.dp,
                    color = dividerColor,
                    modifier = Modifier.fillMaxHeight()
                )
                DemInstrumentCell("ASPECT", aspectText, Modifier.weight(1f))
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    DemInstrumentCell("ELEV", elevText, Modifier.weight(1f))
                    VerticalDivider(
                        thickness = 1.dp,
                        color = dividerColor,
                        modifier = Modifier.fillMaxHeight()
                    )
                    DemInstrumentCell("ASPECT", aspectText, Modifier.weight(1f))
                }
                HorizontalDivider(thickness = 1.dp, color = dividerColor)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                        .semantics(mergeDescendants = true) {
                            contentDescription = "SLOPE $slopeText"
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "SLOPE",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.05.em
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = slopeText,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun DemInstrumentCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = "$label $value"
        },
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.05.em
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum"
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun resolveStepPreviewAnchorAndBearing(route: SkiRoute, stepIndex: Int): Pair<GeoPoint, Double> {
    val steps = route.steps
    if (steps.isEmpty()) {
        val fallback = route.geometry.firstOrNull() ?: GeoPoint(0.0, 0.0)
        return fallback to 0.0
    }
    val safeIdx = stepIndex.coerceIn(0, steps.lastIndex)
    val step = steps[safeIdx]
    val anchor = step.geometry.lastOrNull()
        ?: step.geometry.firstOrNull()
        ?: route.geometry.lastOrNull()
        ?: GeoPoint(0.0, 0.0)
    val bearing = if (step.kind == StepKind.ARRIVE) {
        steps.getOrNull(safeIdx - 1)?.maneuver?.bearingBeforeDeg ?: step.maneuver.bearingBeforeDeg
    } else {
        step.maneuver.bearingBeforeDeg
    }
    return anchor to bearing
}

private fun buildAvoidedDisplayItems(
    graph: SkiGraph?,
    avoidedEntityIds: Set<String>,
    gradingSystem: GradingSystem
): List<AvoidedEntityDisplayItem> {
    if (avoidedEntityIds.isEmpty()) return emptyList()
    return avoidedEntityIds.map { entityId ->
        val edgeIndices = graph?.edgesByLogicalEntityId?.get(entityId)
        val edges = edgeIndices?.asList()?.mapNotNull { idx -> graph.edges.getOrNull(idx) }.orEmpty()
        val repEdge = edges.firstOrNull { !RouteStepBuilder.isUnnamedEntity(it.name) }
            ?: edges.firstOrNull()
        val bowl = graph?.bowlsByLogicalEntityId?.get(entityId)
        val isLift = entityId.startsWith("lift:") || repEdge?.edgeKind?.isLiftFamily == true
        val difficulty = when {
            isLift -> RawDifficulty.LIFT
            repEdge != null -> repEdge.difficulty
            bowl != null -> bowl.difficulty
            else -> RawDifficulty.BLUE
        }
        val pisteRef = repEdge?.pisteRef ?: ""
        val rawName = repEdge?.name?.takeIf { it.isNotBlank() }
            ?: bowl?.name?.takeIf { it.isNotBlank() }
            ?: entityId
        val displayName = RouteStepBuilder.formatEntityDisplayName(
            name = rawName,
            difficulty = difficulty,
            isLift = isLift,
            gradingSystem = gradingSystem
        )
        AvoidedEntityDisplayItem(
            entityId = entityId,
            name = displayName,
            difficulty = difficulty,
            pisteRef = pisteRef,
            isLift = isLift
        )
    }.sortedWith(compareBy<AvoidedEntityDisplayItem> { it.isLift }.thenBy { it.name.lowercase() })
}

private data class StepPreviewDetourResult(
    val candidate: DetourCandidate,
    val overlay: GraphOverlay,
    val routeResult: RouteSearchResult,
    val selectedRoute: SkiRoute
)

internal data class DetourCandidate(
    val idsToAvoid: List<String>,
    val primaryEntityId: String,
    val name: String,
    val difficulty: RawDifficulty,
    val isLift: Boolean
)

internal sealed interface DetourCandidatePlan {
    data object Disabled : DetourCandidatePlan
    data class NoCandidate(val hintMessage: String) : DetourCandidatePlan
    data class Candidates(val items: List<DetourCandidate>) : DetourCandidatePlan
}

internal fun filterAvoidableEntityIds(ids: List<String>, fallbackPrimaryId: String): List<String> =
    ids.filter(::isAvoidablePrimaryId).ifEmpty { listOf(fallbackPrimaryId) }

private fun isAvoidablePrimaryId(entityId: String): Boolean =
    entityId.isNotBlank() && !isSyntheticEntityId(entityId)

private fun com.malamute.ski.routing.SkiRouteStep.toDetourCandidateOrNull(): DetourCandidate? {
    if (kind == StepKind.ARRIVE || kind == StepKind.WALK || !isAvoidablePrimaryId(primaryEntityId)) {
        return null
    }
    return DetourCandidate(
        idsToAvoid = logicalEntityIds,
        primaryEntityId = primaryEntityId,
        name = name,
        difficulty = difficulty,
        isLift = kind == StepKind.LIFT
    )
}

private fun SkiStepMeta.toDetourCandidateOrNull(): DetourCandidate? {
    if (kind == StepKind.ARRIVE || kind == StepKind.WALK || !isAvoidablePrimaryId(primaryEntityId)) {
        return null
    }
    return DetourCandidate(
        idsToAvoid = logicalEntityIds,
        primaryEntityId = primaryEntityId,
        name = name,
        difficulty = difficulty,
        isLift = kind == StepKind.LIFT
    )
}

internal fun selectDetourCandidates(
    currentKind: StepKind?,
    currentCandidate: DetourCandidate?,
    downstreamCandidates: List<DetourCandidate>
): DetourCandidatePlan = when (currentKind) {
    StepKind.ARRIVE -> DetourCandidatePlan.Disabled
    StepKind.LIFT -> {
        val deduped = downstreamCandidates.distinctBy { it.primaryEntityId }
        if (deduped.isEmpty()) {
            DetourCandidatePlan.NoCandidate("No avoidable trail ahead after lift")
        } else {
            DetourCandidatePlan.Candidates(deduped)
        }
    }
    StepKind.RUN, StepKind.BOWL -> {
        val deduped = (listOfNotNull(currentCandidate) + downstreamCandidates)
            .distinctBy { it.primaryEntityId }
        if (deduped.isEmpty()) {
            DetourCandidatePlan.NoCandidate("No avoidable trail or lift ahead")
        } else {
            DetourCandidatePlan.Candidates(deduped)
        }
    }
    StepKind.WALK, null -> {
        val deduped = downstreamCandidates.distinctBy { it.primaryEntityId }
        if (deduped.isEmpty()) {
            DetourCandidatePlan.NoCandidate("No avoidable trail or lift ahead")
        } else {
            DetourCandidatePlan.Candidates(deduped)
        }
    }
}

private fun isDebuggableApp(context: Context): Boolean =
    (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

private fun autoImportAvailableSkipacks(
    context: Context,
    launchIntent: Intent?,
    pruneSuperseded: Boolean = false
): List<ExtractedPack> {
    val imported = mutableListOf<ExtractedPack>()

    fun importFileIfNeeded(file: File, allowSuppressed: Boolean = false) {
        if (!file.exists() || !file.isFile || !file.canRead()) return
        val peeked = PackExtractor.peekManifest(file)
        if (peeked != null) {
            if (PackExtractor.isPackInstalled(context.filesDir, peeked.resort_id, peeked.pack_hash)) {
                if (pruneSuperseded) {
                    PackExtractor.pruneSupersededPacks(context.filesDir, peeked.resort_id, peeked.pack_hash)
                }
                return
            }
            if (!allowSuppressed &&
                PackExtractor.isAutoImportSuppressed(context.filesDir, peeked.resort_id, peeked.pack_hash)
            ) {
                return
            }
        }
        runCatching {
            file.inputStream().use { PackExtractor.extractSkipack(context, it, verifyContentHash = true) }
        }.onSuccess { pack ->
            if (pruneSuperseded) {
                PackExtractor.pruneSupersededPacks(context.filesDir, pack.resortId, pack.packHash)
            }
            imported += pack
        }
    }

    fun importStreamIfNeeded(openStream: () -> InputStream?) {
        val peeked = runCatching { openStream()?.use { PackExtractor.peekManifest(it) } }.getOrNull()
        if (peeked != null) {
            if (PackExtractor.isPackInstalled(context.filesDir, peeked.resort_id, peeked.pack_hash)) {
                if (pruneSuperseded) {
                    PackExtractor.pruneSupersededPacks(context.filesDir, peeked.resort_id, peeked.pack_hash)
                }
                return
            }
            if (PackExtractor.isAutoImportSuppressed(context.filesDir, peeked.resort_id, peeked.pack_hash)) {
                return
            }
        }
        runCatching {
            openStream()?.use { PackExtractor.extractSkipack(context, it, verifyContentHash = true) }
        }.onSuccess { pack ->
            if (pack != null) {
                if (pruneSuperseded) {
                    PackExtractor.pruneSupersededPacks(context.filesDir, pack.resortId, pack.packHash)
                }
                imported += pack
            }
        }
    }

    val candidateDirs = listOfNotNull(
        File(context.filesDir, "import"),
        context.getExternalFilesDir(null)
    )
    for (dir in candidateDirs) {
        if (!dir.exists() || !dir.isDirectory) continue
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".skipack", ignoreCase = true) }
            ?.sortedBy { it.lastModified() }
            ?: continue
        for (f in files) {
            importFileIfNeeded(f, allowSuppressed = false)
        }
    }

    // Check assets/packs/*.skipack if bundled in debug fixture
    runCatching {
        val assetPacks = context.assets.list("packs").orEmpty()
        for (name in assetPacks) {
            if (name.endsWith(".skipack", ignoreCase = true)) {
                importStreamIfNeeded { context.assets.open("packs/$name") }
            }
        }
    }

    // Check explicit intent path in debuggable builds only
    if (isDebuggableApp(context)) {
        launchIntent?.getStringExtra("skipack_path")?.let { path ->
            importFileIfNeeded(File(path), allowSuppressed = true)
        }
    }

    return imported
}

/**
 * Selects a real upper-mountain chairlift/surface anchor that routes cleanly to the resort base
 * so Explore mode's default origin puck & "Back to Base / Car" work immediately offline.
 */
private fun chooseDefaultExploreAnchor(graph: SkiGraph): GeoPoint {
    val baseDest = graph.baseDestination
    val groundStations = graph.nodes
        .filter { it.kind == NodeKind.GROUND_STATION }
        .sortedByDescending { it.eleM }

    if (baseDest != null && groundStations.isNotEmpty()) {
        val minEle = groundStations.last().eleM
        val maxEle = groundStations.first().eleM
        val span = (maxEle - minEle).coerceAtLeast(1.0)

        // Prefer an upper-mountain named ski run segment (60..92% vertical, >= 180m long)
        // so Explore & Active Navigation open directly on a named run with non-zero maneuver distance.
        val upperRunCandidates = graph.edges
            .asSequence()
            .filter { e ->
                e.edgeKind == com.malamute.ski.graph.EdgeKind.RUN &&
                    e.lengthM >= 180.0 &&
                    !RouteStepBuilder.isUnnamedEntity(e.name) &&
                    e.fromIndex in graph.nodes.indices &&
                    (graph.nodes[e.fromIndex].eleM - minEle) / span in 0.60..0.92
            }
            .sortedByDescending { it.lengthM }
            .take(12)
            .toList()

        var bestRunPoint: GeoPoint? = null
        var bestRunCount = 0
        for (edge in upperRunCandidates) {
            val pt = GeoMath.slicePolyline(edge.coords, 0.15, 0.15).firstOrNull() ?: continue
            val res = SkiRouter.route(
                graph,
                RouteOrigin.SurfacePoint(pt.lat, pt.lon),
                baseDest.toRouteDestination(),
                RiderProfile(),
                GraphOverlay()
            )
            val firstStep = res.routes.firstOrNull()?.steps?.firstOrNull()
            if (res.routes.size > bestRunCount && firstStep != null && firstStep.kind == StepKind.RUN && firstStep.distanceMeters >= 80.0) {
                bestRunCount = res.routes.size
                bestRunPoint = pt
                if (bestRunCount == 3) return bestRunPoint
            }
        }
        if (bestRunPoint != null) return bestRunPoint

        // Fallback: upper-mountain stations (60..96% vertical) maximizing distinct trade-off cards
        val upperCandidates = groundStations
            .filter { (it.eleM - minEle) / span in 0.60..0.96 }
            .take(12)
        var bestPoint: GeoPoint? = null
        var bestCount = 0
        for (st in upperCandidates) {
            val res = SkiRouter.route(
                graph,
                RouteOrigin.SurfacePoint(st.lat, st.lon),
                baseDest.toRouteDestination(),
                RiderProfile(),
                GraphOverlay()
            )
            if (res.routes.size > bestCount) {
                bestCount = res.routes.size
                bestPoint = GeoPoint(st.lat, st.lon)
                if (bestCount == 3) return bestPoint
            }
        }
        if (bestPoint != null) return bestPoint
    }
    return GeoPoint(graph.manifest.centerLat, graph.manifest.centerLon)
}

private fun checkNetworkValidated(cm: ConnectivityManager?): Boolean {
    val network = cm?.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(network) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

@Composable
private fun AerialOfflineBannerPill(
    onSwitchToDay: () -> Unit,
    onDismiss: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = MalamuteColors.SlateInk,
        contentColor = Color.White,
        border = BorderStroke(1.dp, MalamuteColors.NightOutline),
        shadowElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Default.CloudOff,
                contentDescription = null,
                tint = MalamuteColors.AlpenglowNight,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "Offline · Cached & vector shown",
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.5.sp),
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clickable(onClick = onSwitchToDay),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = CircleShape,
                    color = MalamuteColors.AlpenglowNight,
                    contentColor = MalamuteColors.NightCanvas
                ) {
                    Text(
                        text = "DAY",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold
                        ),
                        color = MalamuteColors.NightCanvas,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Dismiss offline notice",
                    tint = Color.White.copy(alpha = 0.8f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

internal data class SystemBarDarkFlags(
    val darkStatusBar: Boolean,
    val darkNavigationBar: Boolean
)

internal fun computeSystemBarDarkFlags(
    lightingMode: MapLightingMode,
    systemDark: Boolean,
    showSearch: Boolean,
    showSettingsScreen: Boolean,
    showPackManager: Boolean,
    showAvoidedSheet: Boolean = false
): SystemBarDarkFlags {
    val isNight = lightingMode == MapLightingMode.FLAT_LIGHT
    val isAerial = lightingMode == MapLightingMode.AERIAL
    val hasFullScreenUtilityOverlay = showSearch || showSettingsScreen
    val hasSheetOverlay = showPackManager || showAvoidedSheet
    val darkStatusBar = when {
        hasFullScreenUtilityOverlay -> systemDark
        hasSheetOverlay -> systemDark || isNight || isAerial
        else -> isNight || isAerial
    }
    val darkNavigationBar = when {
        hasFullScreenUtilityOverlay || hasSheetOverlay -> systemDark
        else -> isNight || isAerial
    }
    return SystemBarDarkFlags(
        darkStatusBar = darkStatusBar,
        darkNavigationBar = darkNavigationBar
    )
}

private fun applySystemBarsAppearance(
    activity: ComponentActivity?,
    view: android.view.View,
    darkStatusBar: Boolean,
    darkNavigationBar: Boolean
) {
    val act = activity ?: return
    val win = act.window ?: return
    val statusBarStyle = if (darkStatusBar) {
        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
    } else {
        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
    }
    val navigationBarStyle = if (darkNavigationBar) {
        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
    } else {
        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
    }
    act.enableEdgeToEdge(
        statusBarStyle = statusBarStyle,
        navigationBarStyle = navigationBarStyle
    )
    WindowCompat.getInsetsController(win, win.decorView).apply {
        isAppearanceLightStatusBars = !darkStatusBar
        isAppearanceLightNavigationBars = !darkNavigationBar
    }
    WindowCompat.getInsetsController(win, view).apply {
        isAppearanceLightStatusBars = !darkStatusBar
        isAppearanceLightNavigationBars = !darkNavigationBar
    }
    view.requestApplyInsets()
}

internal fun shouldCollectLocationUpdates(
    isLifecycleStarted: Boolean,
    showBreadcrumbs: Boolean,
    isActiveLiveOrSim: Boolean,
    pocketTrackingEnabled: Boolean
): Boolean = isLifecycleStarted ||
    (showBreadcrumbs && (isActiveLiveOrSim || pocketTrackingEnabled))

internal fun resolveResumeServiceReconciliationMode(
    isActiveLiveOrSim: Boolean,
    showBreadcrumbs: Boolean,
    pocketTrackingEnabled: Boolean,
    isServiceRunning: Boolean
): ServiceMode? {
    if (isServiceRunning) return null
    return when {
        isActiveLiveOrSim -> ServiceMode.ACTIVE_NAVIGATION
        showBreadcrumbs && pocketTrackingEnabled -> ServiceMode.PASSIVE_POCKET
        else -> null
    }
}
