package com.malamute.ski.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Looper
import android.view.ViewGroup
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.malamute.ski.R
import com.malamute.ski.graph.BowlPolygon
import com.malamute.ski.graph.EdgeKind
import com.malamute.ski.graph.GENERIC_POI_NAMES
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.canonicalPoiCategory
import com.malamute.ski.graph.inferDefaultPoiTier
import com.malamute.ski.graph.isSyntheticEntityId
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.NodeKind
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.graph.SkiPoi
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackExtractor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.RouteStepBuilder
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.routing.StepKind
import com.malamute.ski.routing.UnitSystem
import com.malamute.ski.ui.components.poiIconFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.HillshadeLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.RasterDemSource
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.android.style.sources.VectorSource
import org.maplibre.android.tile.TileOperation
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

enum class MapCameraMode {
    FOLLOW_COURSE_UP,
    FOLLOW_NORTH_UP,
    FOLLOW_BASE_DOWN,
    FREE_PAN
}

enum class MapLightingMode {
    DAYLIGHT,
    AERIAL,
    FLAT_LIGHT
}

data class MapCameraPaddingPx(
    val left: Int = 0,
    val top: Int = 0,
    val right: Int = 0,
    val bottom: Int = 0
)

sealed interface MapTapTarget {
    data class Edge(
        val logicalEntityId: String,
        val name: String,
        val difficulty: RawDifficulty,
        val pisteRef: String = "",
        val isLift: Boolean,
        val lat: Double,
        val lon: Double,
        val isMogul: Boolean = false,
        val isGladed: Boolean = false,
        val isLit: Boolean = false
    ) : MapTapTarget

    data class Bowl(
        val bowl: BowlPolygon,
        val lat: Double,
        val lon: Double
    ) : MapTapTarget

    data class Poi(
        val poi: SkiPoi,
        val eleM: Double?,
        val lat: Double,
        val lon: Double
    ) : MapTapTarget

    data class Pin(
        val lat: Double,
        val lon: Double
    ) : MapTapTarget
}

private const val SRC_AERIAL = "aerial-source"
private const val LAYER_AERIAL = "aerial-imagery"
private const val ESRI_WORLD_IMAGERY_TILE_URL =
    "https://services.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"

internal const val MALAMUTE_TILE_USER_AGENT =
    "Malamute/0.1.0 (Android; https://github.com/chen-ye/malamute)"

internal const val SRC_WORLD_VECTOR = "world-basemap-vector"
internal const val SRC_WORLD_DEM = "world-basemap-dem"
internal const val SRC_WORLD_RESORT_MASK = "world-hillshade-resort-mask-source"

internal const val OPENFREEMAP_VECTOR_TILE_URL =
    "https://tiles.openfreemap.org/planet/latest/{z}/{x}/{y}.pbf"
internal const val AWS_TERRARIUM_DEM_TILE_URL =
    "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png"

internal const val LAYER_WORLD_HILLSHADE = "world-hillshade"
internal const val LAYER_WORLD_RESORT_MASK = "world-hillshade-resort-mask"
internal const val LAYER_WORLD_LANDCOVER = "world-landcover"
internal const val LAYER_WORLD_PARK = "world-park"
internal const val LAYER_WORLD_LANDUSE = "world-landuse"
internal const val LAYER_WORLD_WATER = "world-water"
internal const val LAYER_WORLD_WATERWAY = "world-waterway"
internal const val LAYER_WORLD_BOUNDARY = "world-boundary"
internal const val LAYER_WORLD_ROADS_CASING = "world-roads-casing"
internal const val LAYER_WORLD_ROADS = "world-roads"
internal const val LAYER_WORLD_WATER_LABELS = "world-water-labels"
internal const val LAYER_WORLD_ROAD_LABELS = "world-road-labels"
internal const val LAYER_WORLD_PEAK_LABELS = "world-peak-labels"
internal const val LAYER_WORLD_PLACE_LABELS = "world-place-labels"

internal val WORLD_UNDERLAY_LAYER_IDS = listOf(
    LAYER_WORLD_HILLSHADE,
    LAYER_WORLD_RESORT_MASK,
    LAYER_WORLD_LANDCOVER,
    LAYER_WORLD_PARK,
    LAYER_WORLD_LANDUSE,
    LAYER_WORLD_WATER,
    LAYER_WORLD_WATERWAY,
    LAYER_WORLD_BOUNDARY,
    LAYER_WORLD_ROADS_CASING,
    LAYER_WORLD_ROADS
)

internal val WORLD_SYMBOL_LAYER_IDS = listOf(
    LAYER_WORLD_WATER_LABELS,
    LAYER_WORLD_ROAD_LABELS,
    LAYER_WORLD_PEAK_LABELS,
    LAYER_WORLD_PLACE_LABELS
)

internal val WORLD_ALL_LAYER_IDS = WORLD_UNDERLAY_LAYER_IDS + WORLD_SYMBOL_LAYER_IDS
internal val WORLD_ALL_SOURCE_IDS = listOf(
    SRC_WORLD_RESORT_MASK,
    SRC_WORLD_DEM,
    SRC_WORLD_VECTOR
)

private const val SRC_CLOSED_EDGES = "closed-edges-source"
private const val SRC_AVOIDED_EDGES = "avoided-edges-source"
private const val SRC_ALT_ROUTES = "alt-routes-source"
private const val SRC_ACTIVE_ROUTE = "active-route-source"
private const val SRC_ROUTE_PINS = "route-pins-source"
internal const val SRC_BREADCRUMBS = "breadcrumbs-source"

internal const val LAYER_BREADCRUMBS_CASING = "breadcrumbs-casing"
internal const val LAYER_BREADCRUMBS_THREAD = "breadcrumbs-thread"
internal const val LAYER_BREADCRUMBS_BEADS = "breadcrumbs-beads"
private const val LAYER_CLOSED_BACKING = "closed-edges-backing"
private const val LAYER_CLOSED_HATCH = "closed-edges-hatch"
private const val LAYER_CLOSED_BADGE = "closed-edges-badge"
private const val LAYER_AVOIDED_BACKING = "avoided-edges-backing"
private const val LAYER_AVOIDED_HATCH = "avoided-edges-hatch"
private const val LAYER_AVOIDED_BADGE = "avoided-edges-badge"
private const val LAYER_ALT_ROUTES_CASING = "alt-routes-casing"
private const val LAYER_ALT_ROUTES = "alt-routes-line"
private const val LAYER_ACTIVE_WASH = "active-route-wash"
private const val LAYER_ACTIVE_COLLAR = "active-route-collar"
private const val LAYER_ACTIVE_CASING = "active-route-casing"
private const val LAYER_ACTIVE_CORE = "active-route-core"
private const val LAYER_ACTIVE_DOUBLE_BLACK_DASH = "active-route-double-black-dash"
private const val LAYER_ACTIVE_LIFT_CASING = "active-route-lift-casing"
private const val LAYER_ACTIVE_LIFT_CORE = "active-route-lift-core"
private const val LAYER_ACTIVE_CHEVRONS = "active-route-chevrons"
private const val LAYER_ACTIVE_LABELS = "active-route-labels"
private const val LAYER_ORIGIN_PUCK_DIR = "route-origin-dir-layer"
private const val LAYER_ROUTE_PINS = "route-pins-layer"

private const val IMG_DIFF_NA_GREEN = "diff-na-green"
private const val IMG_DIFF_NA_BLUE = "diff-na-blue"
private const val IMG_DIFF_NA_BLACK = "diff-na-black"
private const val IMG_DIFF_NA_DOUBLE_BLACK = "diff-na-double-black"
private const val IMG_DIFF_NA_PARK = "diff-na-park"
private const val IMG_DIFF_EU_GREEN = "diff-eu-green"
private const val IMG_DIFF_EU_BLUE = "diff-eu-blue"
private const val IMG_DIFF_EU_RED = "diff-eu-red"
private const val IMG_DIFF_EU_BLACK = "diff-eu-black"
private const val IMG_DIFF_EU_PARK = "diff-eu-park"

private const val IMG_LIFT_UPHILL_CHEVRON = "lift-uphill-chevron"
private const val IMG_PEAK_TRIANGLE = "peak-triangle"
private const val IMG_LODGE_MARKER = "lodge-marker"
private const val IMG_LIFTS_ARROWS_AERIAL = "lifts-arrows-aerial"
private const val IMG_PEAK_TRIANGLE_AERIAL = "peak-triangle-aerial"
private const val IMG_LODGE_MARKER_AERIAL = "lodge-marker-aerial"

private const val IMG_CLOSED_BADGE = "closed-pill-badge"
private const val IMG_AVOIDED_BADGE = "avoided-pill-badge"
private const val IMG_ROUTE_CHEVRON = "route-chevron"
private const val IMG_DEST_PIN = "dest-pin"
private const val IMG_ORIGIN_PUCK = "origin-puck"
private const val IMG_ORIGIN_PUCK_DIR = "origin-puck-dir"
internal const val IMG_BREADCRUMB_BEAD = "breadcrumb-bead"

private const val IMG_POI_LODGE = "poi-lodge"
private const val IMG_POI_PATROL = "poi-patrol"
private const val IMG_POI_FIRST_AID = "poi-first-aid"
private const val IMG_POI_SHELTER = "poi-shelter"
private const val IMG_POI_RESTAURANT = "poi-restaurant"
private const val IMG_POI_CAFE = "poi-cafe"
private const val IMG_POI_BAR = "poi-bar"
private const val IMG_POI_TICKET = "poi-ticket"
private const val IMG_POI_RENTAL = "poi-rental"
private const val IMG_POI_SKI_SCHOOL = "poi-ski-school"
private const val IMG_POI_SHUTTLE = "poi-shuttle"
private const val IMG_POI_VIEWPOINT = "poi-viewpoint"
private const val IMG_POI_PARKING = "poi-parking"
private const val IMG_POI_INFORMATION = "poi-information"
private const val IMG_POI_TOILETS = "poi-toilets"

private const val IMG_RUN_ATTR_GLADE = "run-attr-glade"
private const val IMG_RUN_ATTR_MOGUL = "run-attr-mogul"
private const val IMG_RUN_ATTR_LIT = "run-attr-lit"

private const val IMG_PATTERN_GLADE = "pattern-glade"
private const val IMG_PATTERN_MOGUL = "pattern-mogul"

internal fun buildMapLibreOkHttpClient(): OkHttpClient =
    OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 8 })
        .addInterceptor { chain ->
            val request = chain.request().newBuilder()
                .header("User-Agent", MALAMUTE_TILE_USER_AGENT)
                .build()
            chain.proceed(request)
        }
        .build()

private val mapLibreOkHttpClient: OkHttpClient by lazy { buildMapLibreOkHttpClient() }

private val mapLibreHttpConfigured = AtomicBoolean(false)

private fun ensureMapLibreOkHttpClient() {
    if (mapLibreHttpConfigured.compareAndSet(false, true)) {
        HttpRequestUtil.setOkHttpClient(mapLibreOkHttpClient)
    }
}

internal fun resolveEffectiveMinZoom(
    packMinZoomFloor: Double,
    worldBasemapEnabled: Boolean,
    lightingMode: MapLightingMode,
    isRoutePreview: Boolean
): Double = when {
    isRoutePreview -> packMinZoomFloor
    worldBasemapEnabled && lightingMode != MapLightingMode.AERIAL -> 5.0
    else -> packMinZoomFloor
}

internal fun computeEffectiveCameraPadding(
    viewH: Int,
    density: Float,
    topOverlayPaddingPx: Int,
    bottomOverlayPaddingPx: Int,
    leftOverlayPaddingPx: Int,
    rightOverlayPaddingPx: Int,
    isNavigating: Boolean,
    cameraMode: MapCameraMode,
    isUphillLift: Boolean
): MapCameraPaddingPx {
    val minClearPx = (64f * density).roundToInt()
    val maxAllowedPadSum = (viewH - minClearPx).coerceAtLeast(0)
    val safeTop = topOverlayPaddingPx.coerceIn(0, maxAllowedPadSum)
    val safeBottom = bottomOverlayPaddingPx.coerceIn(0, (maxAllowedPadSum - safeTop).coerceAtLeast(0))
    val hClear = (viewH - safeTop - safeBottom).coerceAtLeast(0)

    val (rawTop, rawBottom) = when {
        isNavigating && cameraMode == MapCameraMode.FOLLOW_COURSE_UP -> {
            (safeTop + (0.36 * hClear).roundToInt()) to safeBottom
        }
        isNavigating && cameraMode == MapCameraMode.FOLLOW_BASE_DOWN -> {
            if (isUphillLift) {
                (safeTop + (0.12 * hClear).roundToInt()) to safeBottom
            } else {
                safeTop to (safeBottom + (0.16 * hClear).roundToInt())
            }
        }
        else -> safeTop to safeBottom
    }

    val effTop = rawTop.coerceIn(0, maxAllowedPadSum)
    val effBottom = rawBottom.coerceIn(0, (maxAllowedPadSum - effTop).coerceAtLeast(0))

    return MapCameraPaddingPx(
        left = leftOverlayPaddingPx.coerceAtLeast(0),
        top = effTop,
        right = rightOverlayPaddingPx.coerceAtLeast(0),
        bottom = effBottom
    )
}

internal fun computeExploreVisualFocalPointPx(
    viewW: Int,
    viewH: Int,
    pad: MapCameraPaddingPx
): Pair<Float, Float> {
    val cx = (pad.left + (viewW - pad.left - pad.right) * 0.5f).coerceIn(0f, viewW.toFloat())
    val cy = (pad.top + (viewH - pad.top - pad.bottom) * 0.5f).coerceIn(0f, viewH.toFloat())
    return cx to cy
}

internal data class RouteFocusKey(
    val styleGeneration: Int,
    val lightingMode: MapLightingMode,
    val gradingSystem: GradingSystem,
    val showDifficultyOnRoute: Boolean,
    val dimOffRouteTrails: Boolean,
    val isRoutePreview: Boolean,
    val activeEntityIds: Set<String>,
    val forkEntityIds: Set<String>,
    val altEntityIds: Set<String>
)

private data class OverlayGeoJsonKey(
    val styleGeneration: Int,
    val graph: SkiGraph?,
    val overlay: GraphOverlay,
    val candidateRoutes: List<SkiRoute>,
    val selectedRouteIndex: Int,
    val activeStepIndex: Int?,
    val gradingSystem: GradingSystem
)

internal fun isSyntheticFocusEntityId(entityId: String): Boolean =
    entityId.isBlank() ||
        entityId == "arrive" ||
        isSyntheticEntityId(entityId)

internal fun extractRealEntityIds(routes: List<SkiRoute>): Set<String> {
    val out = LinkedHashSet<String>()
    for (route in routes) {
        for (step in route.steps) {
            if (step.kind == StepKind.ARRIVE || step.kind == StepKind.WALK) continue
            for (eid in step.logicalEntityIds) {
                if (!isSyntheticFocusEntityId(eid)) {
                    out.add(eid)
                }
            }
            if (!isSyntheticFocusEntityId(step.primaryEntityId)) {
                out.add(step.primaryEntityId)
            }
        }
    }
    return out
}

internal fun extractForkEntityIds(
    route: SkiRoute?,
    activeStepIndex: Int?,
    activeEntityIds: Set<String>
): Set<String> {
    if (route == null || activeStepIndex == null || route.steps.isEmpty()) return emptySet()
    val startIdx = activeStepIndex.coerceIn(0, route.steps.lastIndex)
    val endIdx = minOf(route.steps.lastIndex, startIdx + 2)
    val out = LinkedHashSet<String>()
    for (i in startIdx..endIdx) {
        val step = route.steps[i]
        for (branch in step.maneuver.divergingBranches) {
            val eid = branch.logicalEntityId
            if (!isSyntheticFocusEntityId(eid) && eid !in activeEntityIds) {
                out.add(eid)
            }
        }
    }
    return out
}

internal fun computeRouteFocusKey(
    styleGeneration: Int,
    lightingMode: MapLightingMode,
    gradingSystem: GradingSystem,
    showDifficultyOnRoute: Boolean,
    dimOffRouteTrails: Boolean,
    isRoutePreview: Boolean,
    candidateRoutes: List<SkiRoute>,
    selectedRouteIndex: Int,
    activeStepIndex: Int?
): RouteFocusKey {
    if (candidateRoutes.isEmpty()) {
        return RouteFocusKey(
            styleGeneration = styleGeneration,
            lightingMode = lightingMode,
            gradingSystem = gradingSystem,
            showDifficultyOnRoute = showDifficultyOnRoute,
            dimOffRouteTrails = dimOffRouteTrails,
            isRoutePreview = isRoutePreview,
            activeEntityIds = emptySet(),
            forkEntityIds = emptySet(),
            altEntityIds = emptySet()
        )
    }
    val safeIdx = selectedRouteIndex.coerceIn(0, candidateRoutes.lastIndex)
    val selectedRoute = candidateRoutes[safeIdx]
    val activeIds = extractRealEntityIds(listOf(selectedRoute))
    val altRoutes = candidateRoutes.filterIndexed { idx, _ -> idx != safeIdx }
    val altIds = if (altRoutes.isNotEmpty()) extractRealEntityIds(altRoutes) - activeIds else emptySet()
    val forkIds = if (!isRoutePreview) {
        extractForkEntityIds(selectedRoute, activeStepIndex, activeIds)
    } else {
        emptySet()
    }
    return RouteFocusKey(
        styleGeneration = styleGeneration,
        lightingMode = lightingMode,
        gradingSystem = gradingSystem,
        showDifficultyOnRoute = showDifficultyOnRoute,
        dimOffRouteTrails = dimOffRouteTrails,
        isRoutePreview = isRoutePreview,
        activeEntityIds = activeIds,
        forkEntityIds = forkIds,
        altEntityIds = altIds
    )
}

@Composable
fun SkiMapView(
    styleUri: String,
    cameraMode: MapCameraMode,
    center: LatLng,
    zoom: Double = 13.0,
    courseBearing: Double = 0.0,
    hillshadeVisible: Boolean = true,
    modifier: Modifier = Modifier,
    onCameraModeChange: (MapCameraMode) -> Unit = {},
    onMapReady: (MapView, MapLibreMap) -> Unit = { _, _ -> },
    graph: SkiGraph? = null,
    graphOverlay: GraphOverlay = GraphOverlay(),
    candidateRoutes: List<SkiRoute> = emptyList(),
    selectedRouteIndex: Int = 0,
    pinnedLocation: GeoPoint? = null,
    userLocation: GeoPoint? = null,
    previewBounds: LatLngBounds? = null,
    previewBottomPaddingPx: Int = 0,
    isNight: Boolean = false,
    onMapFeatureTap: (MapTapTarget) -> Unit = {},
    gesturesLocked: Boolean = false,
    onLockedGestureAttempt: () -> Unit = {},
    baseDownBearing: Double = 0.0,
    previewBearing: Double = 0.0,
    inPlaceBearingTarget: Pair<Int, Double>? = null,
    cameraEaseDurationMs: Int = 0,
    lightingMode: MapLightingMode = if (isNight) MapLightingMode.FLAT_LIGHT else MapLightingMode.DAYLIGHT,
    topOverlayPaddingPx: Int = 0,
    bottomOverlayPaddingPx: Int = 0,
    leftOverlayPaddingPx: Int = 0,
    rightOverlayPaddingPx: Int = 0,
    previewTopPaddingPx: Int = 0,
    isNavigating: Boolean = false,
    isNavShellVisible: Boolean = isNavigating,
    isUphillLift: Boolean = false,
    userBearingDeg: Double? = null,
    centerTriggerNonce: Int = 0,
    isNetworkValidated: Boolean = true,
    worldBasemapEnabled: Boolean = true,
    onAerialTileErrorChanged: (Boolean) -> Unit = {},
    showDifficultyOnRoute: Boolean = true,
    dimOffRouteTrails: Boolean = true,
    activeStepIndex: Int? = null,
    unitSystem: UnitSystem = UnitSystem.METRIC,
    breadcrumbFeatures: FeatureCollection? = null,
    showBreadcrumbs: Boolean = true
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = context.resources.displayMetrics.density
    val fallbackDisplayHeightPx = context.resources.displayMetrics.heightPixels

    val latestHillshadeVisible by rememberUpdatedState(hillshadeVisible)
    val latestGraph by rememberUpdatedState(graph)
    val latestOverlay by rememberUpdatedState(graphOverlay)
    val latestRoutes by rememberUpdatedState(candidateRoutes)
    val latestSelectedRouteIndex by rememberUpdatedState(selectedRouteIndex)
    val latestPinnedLocation by rememberUpdatedState(pinnedLocation)
    val latestUserLocation by rememberUpdatedState(userLocation)
    val latestUserBearingDeg by rememberUpdatedState(userBearingDeg)
    val latestIsNight by rememberUpdatedState(isNight)
    val latestLightingMode by rememberUpdatedState(lightingMode)
    val latestWorldBasemapEnabled by rememberUpdatedState(worldBasemapEnabled)
    val latestIsRoutePreview by rememberUpdatedState(previewBounds != null)
    val latestShowDifficultyOnRoute by rememberUpdatedState(showDifficultyOnRoute)
    val latestDimOffRouteTrails by rememberUpdatedState(dimOffRouteTrails)
    val latestActiveStepIndex by rememberUpdatedState(activeStepIndex)
    val latestUnitSystem by rememberUpdatedState(unitSystem)
    val latestBreadcrumbFeatures by rememberUpdatedState(breadcrumbFeatures)
    val latestShowBreadcrumbs by rememberUpdatedState(showBreadcrumbs)
    val latestOnCameraModeChange by rememberUpdatedState(onCameraModeChange)
    val latestOnFeatureTap by rememberUpdatedState(onMapFeatureTap)
    val latestGesturesLocked by rememberUpdatedState(gesturesLocked)
    val latestOnLockedGestureAttempt by rememberUpdatedState(onLockedGestureAttempt)
    val latestOnAerialTileErrorChanged by rememberUpdatedState(onAerialTileErrorChanged)
    val latestCameraMode by rememberUpdatedState(cameraMode)

    remember(context) {
        val instance = MapLibre.getInstance(context)
        ensureMapLibreOkHttpClient()
        instance
    }

    var mapLibreMap by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyleUri by remember { mutableStateOf<String?>(null) }
    var pendingStyleUri by remember { mutableStateOf<String?>(null) }
    val styleLoadTokenRef = remember { AtomicInteger(0) }
    var loadedStyleLightingMode by remember { mutableStateOf<MapLightingMode?>(null) }
    var styleGeneration by remember { mutableIntStateOf(0) }
    var appliedLightingMode by remember { mutableStateOf<MapLightingMode?>(null) }
    var appliedGradingSystem by remember { mutableStateOf<GradingSystem?>(null) }
    var appliedShowDifficultyOnRoute by remember { mutableStateOf<Boolean?>(null) }
    var lastAppliedFocusKey by remember { mutableStateOf<RouteFocusKey?>(null) }
    var packMinZoomFloor by remember { mutableDoubleStateOf(8.5) }
    var mapViewSize by remember { mutableStateOf(0 to 0) }
    var hasAppliedInitialCamera by remember { mutableStateOf(false) }
    var previousPreviewBounds by remember { mutableStateOf<LatLngBounds?>(previewBounds) }
    var previousNavShellVisible by remember { mutableStateOf(isNavShellVisible) }
    var pendingExplorePaddingSettle by remember { mutableStateOf(false) }
    var lastExploreSyncedPad by remember { mutableStateOf<MapCameraPaddingPx?>(null) }
    val destroyed = remember { AtomicBoolean(false) }
    val lastReportedAerialTileError = remember { AtomicReference(false) }
    var hasAerialTileErrorState by remember { mutableStateOf(false) }
    var hasWorldBasemapTileErrorState by remember { mutableStateOf(false) }

    val effectiveViewH = if (mapViewSize.second > 0) mapViewSize.second else fallbackDisplayHeightPx
    val effectivePadding = remember(
        effectiveViewH,
        density,
        topOverlayPaddingPx,
        bottomOverlayPaddingPx,
        leftOverlayPaddingPx,
        rightOverlayPaddingPx,
        isNavigating,
        cameraMode,
        isUphillLift
    ) {
        computeEffectiveCameraPadding(
            viewH = effectiveViewH,
            density = density,
            topOverlayPaddingPx = topOverlayPaddingPx,
            bottomOverlayPaddingPx = bottomOverlayPaddingPx,
            leftOverlayPaddingPx = leftOverlayPaddingPx,
            rightOverlayPaddingPx = rightOverlayPaddingPx,
            isNavigating = isNavigating,
            cameraMode = cameraMode,
            isUphillLift = isUphillLift
        )
    }
    val latestEffectivePadding by rememberUpdatedState(effectivePadding)

    val mapView = remember {
        ensureMapLibreOkHttpClient()
        val initialBearing = when (cameraMode) {
            MapCameraMode.FOLLOW_COURSE_UP -> normalizeDegrees(courseBearing)
            MapCameraMode.FOLLOW_BASE_DOWN -> normalizeDegrees(baseDownBearing)
            MapCameraMode.FOLLOW_NORTH_UP, MapCameraMode.FREE_PAN -> 0.0
        }
        val initialPad = computeEffectiveCameraPadding(
            viewH = fallbackDisplayHeightPx,
            density = density,
            topOverlayPaddingPx = topOverlayPaddingPx,
            bottomOverlayPaddingPx = bottomOverlayPaddingPx,
            leftOverlayPaddingPx = leftOverlayPaddingPx,
            rightOverlayPaddingPx = rightOverlayPaddingPx,
            isNavigating = isNavigating,
            cameraMode = cameraMode,
            isUphillLift = isUphillLift
        )
        val options = MapLibreMapOptions.createFromAttributes(context).apply {
            camera(
                CameraPosition.Builder()
                    .target(center)
                    .zoom(zoom)
                    .tilt(0.0)
                    .bearing(initialBearing)
                    .padding(
                        initialPad.left.toDouble(),
                        initialPad.top.toDouble(),
                        initialPad.right.toDouble(),
                        initialPad.bottom.toDouble()
                    )
                    .build()
            )
            minPitchPreference(0.0)
            maxPitchPreference(0.0)
            minZoomPreference(
                resolveEffectiveMinZoom(
                    packMinZoomFloor = 8.5,
                    worldBasemapEnabled = worldBasemapEnabled,
                    lightingMode = lightingMode,
                    isRoutePreview = previewBounds != null
                )
            )
            tiltGesturesEnabled(false)
            compassEnabled(false)
            logoEnabled(false)
            attributionEnabled(false)
        }
        MapView(context, options).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            onCreate(null)
        }
    }

    fun reportAerialTileError(hasError: Boolean) {
        val emit = {
            if (!destroyed.get()) {
                hasAerialTileErrorState = hasError
                if (lastReportedAerialTileError.getAndSet(hasError) != hasError) {
                    latestOnAerialTileErrorChanged(hasError)
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            emit()
        } else {
            mapView.post(emit)
        }
    }

    fun reportWorldBasemapTileError(hasError: Boolean) {
        val emit = {
            if (!destroyed.get()) {
                hasWorldBasemapTileErrorState = hasError
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            emit()
        } else {
            mapView.post(emit)
        }
    }

    DisposableEffect(lifecycleOwner, mapView) {
        val tileActionListener = MapView.OnTileActionListener { op, _, _, _, _, _, sourceId ->
            if (latestLightingMode == MapLightingMode.AERIAL && sourceId == SRC_AERIAL) {
                when (op) {
                    TileOperation.Error -> reportAerialTileError(true)
                    TileOperation.LoadFromNetwork -> {
                        reportAerialTileError(false)
                        mapView.post {
                            if (!destroyed.get()) mapLibreMap?.triggerRepaint()
                        }
                    }
                    TileOperation.LoadFromCache -> reportAerialTileError(false)
                    else -> Unit
                }
            } else if (latestWorldBasemapEnabled &&
                latestLightingMode != MapLightingMode.AERIAL &&
                (sourceId == SRC_WORLD_VECTOR || sourceId == SRC_WORLD_DEM)
            ) {
                when (op) {
                    TileOperation.Error -> reportWorldBasemapTileError(true)
                    TileOperation.LoadFromNetwork -> {
                        reportWorldBasemapTileError(false)
                        mapView.post {
                            if (!destroyed.get()) mapLibreMap?.triggerRepaint()
                        }
                    }
                    TileOperation.LoadFromCache -> reportWorldBasemapTileError(false)
                    else -> Unit
                }
            }
        }
        mapView.addOnTileActionListener(tileActionListener)

        val observer = LifecycleEventObserver { _, event ->
            if (destroyed.get()) return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> {
                    if (destroyed.compareAndSet(false, true)) {
                        mapView.removeOnTileActionListener(tileActionListener)
                        mapView.onDestroy()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.removeOnTileActionListener(tileActionListener)
            if (destroyed.compareAndSet(false, true)) {
                mapView.onPause()
                mapView.onStop()
                mapView.onDestroy()
            }
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { map ->
            if (destroyed.get()) return@getMapAsync
            applyMapGestureSettings(map, latestGesturesLocked)
            map.addOnCameraMoveStartedListener { reason ->
                if (!latestGesturesLocked &&
                    reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE
                ) {
                    pendingExplorePaddingSettle = false
                    latestOnCameraModeChange(MapCameraMode.FREE_PAN)
                }
            }
            map.addOnMapClickListener { latLng ->
                if (latestGesturesLocked) {
                    latestOnLockedGestureAttempt()
                    return@addOnMapClickListener true
                }
                val target = resolveMapTapTarget(
                    map = map,
                    latLng = latLng,
                    hitRadiusPx = 24f * density,
                    graph = latestGraph
                )
                latestOnFeatureTap(target)
                true
            }
            mapLibreMap = map
            onMapReady(mapView, map)
        }
    }

    LaunchedEffect(mapLibreMap, gesturesLocked) {
        val map = mapLibreMap ?: return@LaunchedEffect
        applyMapGestureSettings(map, gesturesLocked)
    }

    LaunchedEffect(mapLibreMap, styleUri) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (styleUri.isBlank()) return@LaunchedEffect
        if (styleUri.startsWith("asset://styles/style_aerial")) return@LaunchedEffect
        if (loadedStyleUri == styleUri && pendingStyleUri == styleUri) return@LaunchedEffect

        val lightingAtLoad = latestLightingMode
        val fallbackPackDir = latestGraph?.manifest?.let {
            runCatching { PackExtractor.packDirectory(context.filesDir, it.resort_id, it.pack_hash) }.getOrNull()
        }
        val (baseBuilder, detectedMinZoomFloor) = when {
            styleUri.trimStart().startsWith("{") -> {
                val floor = withContext(Dispatchers.IO) {
                    detectPackMinZoomFloor(
                        styleUri = styleUri,
                        styleJson = styleUri,
                        fallbackPackDir = fallbackPackDir
                    )
                }
                Style.Builder().fromJson(styleUri) to floor
            }
            styleUri.startsWith("file:") -> {
                val (loadedJson, floor) = withContext(Dispatchers.IO) {
                    val jsonText = runCatching { File(URI(styleUri)).readText() }.getOrNull()
                    val detectedFloor = detectPackMinZoomFloor(
                        styleUri = styleUri,
                        styleJson = jsonText,
                        fallbackPackDir = fallbackPackDir
                    )
                    jsonText to detectedFloor
                }
                if (loadedJson != null && !containsStylePlaceholders(loadedJson)) {
                    Style.Builder().fromJson(loadedJson) to floor
                } else if (lightingAtLoad == MapLightingMode.AERIAL) {
                    Style.Builder().fromJson(emptyPackStyleJson(MapLightingMode.AERIAL)) to floor
                } else {
                    Style.Builder().fromJson(emptyPackStyleJson(lightingAtLoad)) to floor
                }
            }
            else -> {
                val floor = withContext(Dispatchers.IO) {
                    detectPackMinZoomFloor(
                        styleUri = styleUri,
                        fallbackPackDir = fallbackPackDir
                    )
                }
                Style.Builder().fromUri(styleUri) to floor
            }
        }
        if (destroyed.get()) return@LaunchedEffect

        packMinZoomFloor = detectedMinZoomFloor
        map.setMinZoomPreference(
            resolveEffectiveMinZoom(
                packMinZoomFloor = detectedMinZoomFloor,
                worldBasemapEnabled = latestWorldBasemapEnabled,
                lightingMode = lightingAtLoad,
                isRoutePreview = latestIsRoutePreview
            )
        )
        pendingStyleUri = styleUri
        val myToken = styleLoadTokenRef.incrementAndGet()
        val builder = registerAllStyleSprites(baseBuilder, context, density, lightingAtLoad)
        map.setStyle(builder) { style ->
            if (destroyed.get() || styleLoadTokenRef.get() != myToken) return@setStyle
            loadedStyleUri = styleUri
            loadedStyleLightingMode = lightingAtLoad
            val activeLighting = latestLightingMode
            val activeGrading = latestGraph?.manifest?.grading_system ?: GradingSystem.NA
            val activeShowDiff = latestShowDifficultyOnRoute
            applyHillshadeVisibility(
                style,
                latestHillshadeVisible && activeLighting != MapLightingMode.AERIAL
            )
            ensureOverlayLayers(style, context, activeLighting, activeGrading, activeShowDiff)
            if (activeLighting != lightingAtLoad) {
                applyOverlayThemeColors(
                    style = style,
                    context = context,
                    lightingMode = activeLighting,
                    gradingSystem = activeGrading,
                    showDifficultyOnRoute = activeShowDiff,
                    updateSprites = true
                )
            }
            appliedLightingMode = activeLighting
            appliedGradingSystem = activeGrading
            appliedShowDifficultyOnRoute = activeShowDiff
            val nextGen = styleGeneration + 1
            val focusKey = computeRouteFocusKey(
                styleGeneration = nextGen,
                lightingMode = activeLighting,
                gradingSystem = activeGrading,
                showDifficultyOnRoute = activeShowDiff,
                dimOffRouteTrails = latestDimOffRouteTrails,
                isRoutePreview = latestIsRoutePreview,
                candidateRoutes = latestRoutes,
                selectedRouteIndex = latestSelectedRouteIndex,
                activeStepIndex = latestActiveStepIndex
            )
            updateOverlaySources(
                style = style,
                graph = latestGraph,
                overlay = latestOverlay,
                candidateRoutes = latestRoutes,
                selectedRouteIndex = latestSelectedRouteIndex,
                activeStepIndex = latestActiveStepIndex,
                gradingSystem = activeGrading
            )
            updateRoutePinsSource(
                style = style,
                candidateRoutes = latestRoutes,
                selectedRouteIndex = latestSelectedRouteIndex,
                pinnedLocation = latestPinnedLocation,
                userLocation = latestUserLocation,
                userBearingDeg = latestUserBearingDeg
            )
            updateBreadcrumbsSource(
                style = style,
                showBreadcrumbs = latestShowBreadcrumbs,
                features = latestBreadcrumbFeatures
            )
            applyRouteFocusToSkiVector(style, focusKey)
            applyLiveUnitSystemToStyle(style, latestUnitSystem)
            lastAppliedFocusKey = focusKey
            styleGeneration = nextGen
        }
    }

    LaunchedEffect(mapLibreMap, styleGeneration, unitSystem) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (styleGeneration == 0) return@LaunchedEffect
        map.getStyle { style ->
            if (destroyed.get() || !style.isFullyLoaded) return@getStyle
            applyLiveUnitSystemToStyle(style, unitSystem)
        }
    }

    val effectiveMinZoom = resolveEffectiveMinZoom(
        packMinZoomFloor = packMinZoomFloor,
        worldBasemapEnabled = worldBasemapEnabled,
        lightingMode = lightingMode,
        isRoutePreview = previewBounds != null
    )
    LaunchedEffect(mapLibreMap, effectiveMinZoom) {
        val map = mapLibreMap ?: return@LaunchedEffect
        map.setMinZoomPreference(effectiveMinZoom)
    }

    LaunchedEffect(mapLibreMap, hillshadeVisible, lightingMode, styleGeneration) {
        val map = mapLibreMap ?: return@LaunchedEffect
        map.getStyle { style ->
            if (destroyed.get() || !style.isFullyLoaded) return@getStyle
            applyHillshadeVisibility(style, hillshadeVisible && lightingMode != MapLightingMode.AERIAL)
        }
    }

    var prevNetworkValidated by remember { mutableStateOf(isNetworkValidated) }
    var lastAerialStyleGen by remember { mutableIntStateOf(-1) }
    var lastAerialBbox by remember { mutableStateOf<List<Double>?>(null) }

    LaunchedEffect(mapLibreMap, styleGeneration, lightingMode, isNetworkValidated, graph) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (styleGeneration == 0) return@LaunchedEffect
        if (lightingMode == MapLightingMode.AERIAL && loadedStyleLightingMode != MapLightingMode.AERIAL) {
            return@LaunchedEffect
        }
        val targetBbox = graph?.manifest?.bbox

        map.getStyle { style ->
            if (destroyed.get() || !style.isFullyLoaded) return@getStyle
            val networkRecovered = !prevNetworkValidated && isNetworkValidated
            if (lightingMode != MapLightingMode.AERIAL) {
                if (style.getLayer(LAYER_AERIAL) != null) {
                    style.removeLayer(LAYER_AERIAL)
                }
                if (style.getSource(SRC_AERIAL) != null) {
                    style.removeSource(SRC_AERIAL)
                }
                lastAerialStyleGen = -1
                lastAerialBbox = null
                reportAerialTileError(false)
                prevNetworkValidated = isNetworkValidated
                return@getStyle
            }

            val missingAerial = style.getLayer(LAYER_AERIAL) == null || style.getSource(SRC_AERIAL) == null
            val styleReloaded = lastAerialStyleGen != styleGeneration
            val bboxChanged = lastAerialBbox != targetBbox
            if (networkRecovered || missingAerial || styleReloaded || bboxChanged) {
                installOrRefreshAerialLayer(style, map, targetBbox)
                lastAerialStyleGen = styleGeneration
                lastAerialBbox = targetBbox
            }
            prevNetworkValidated = isNetworkValidated
        }
    }

    LaunchedEffect(
        mapLibreMap,
        hasAerialTileErrorState,
        isNetworkValidated,
        lightingMode,
        styleGeneration,
        graph
    ) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (lightingMode != MapLightingMode.AERIAL ||
            !hasAerialTileErrorState ||
            !isNetworkValidated ||
            styleGeneration == 0 ||
            loadedStyleLightingMode != MapLightingMode.AERIAL
        ) {
            return@LaunchedEffect
        }
        val targetBbox = graph?.manifest?.bbox
        val retryDelaysMs = longArrayOf(1800L, 3600L)
        for (waitMs in retryDelaysMs) {
            delay(waitMs)
            if (destroyed.get() ||
                !hasAerialTileErrorState ||
                !isNetworkValidated ||
                latestLightingMode != MapLightingMode.AERIAL
            ) {
                break
            }
            map.getStyle { style ->
                if (!destroyed.get() &&
                    style.isFullyLoaded &&
                    latestLightingMode == MapLightingMode.AERIAL
                ) {
                    installOrRefreshAerialLayer(style, map, targetBbox)
                }
            }
        }
    }

    var prevWorldNetworkValidated by remember { mutableStateOf(isNetworkValidated) }
    var lastWorldStyleGen by remember { mutableIntStateOf(-1) }
    var lastWorldNightMode by remember { mutableStateOf<Boolean?>(null) }
    var lastWorldMaskKey by remember { mutableStateOf<Pair<Boolean, List<Double>?>?>(null) }
    var lastWorldMinZoomFloor by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(
        mapLibreMap,
        styleGeneration,
        lightingMode,
        worldBasemapEnabled,
        isNight,
        hillshadeVisible,
        isNetworkValidated,
        graph,
        packMinZoomFloor
    ) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (styleGeneration == 0) return@LaunchedEffect

        map.getStyle { style ->
            if (destroyed.get() || !style.isFullyLoaded) return@getStyle
            val networkRecovered = !prevWorldNetworkValidated && isNetworkValidated
            if (lightingMode == MapLightingMode.AERIAL || !worldBasemapEnabled) {
                val removed = removeWorldBasemapLayersAndSources(style)
                if (removed) {
                    map.triggerRepaint()
                }
                lastWorldStyleGen = -1
                lastWorldNightMode = null
                lastWorldMaskKey = null
                lastWorldMinZoomFloor = null
                reportWorldBasemapTileError(false)
                prevWorldNetworkValidated = isNetworkValidated
                return@getStyle
            }

            if (loadedStyleLightingMode == MapLightingMode.AERIAL) {
                prevWorldNetworkValidated = isNetworkValidated
                return@getStyle
            }

            val hasOfflineDem = style.getSource("terrain-dem") != null
            val currentMaskKey = hasOfflineDem to graph?.manifest?.bbox
            val currentMaskMinZoom = packMinZoomFloor.toFloat().coerceAtLeast(8f)
            val missingWorld = WORLD_ALL_SOURCE_IDS.any { style.getSource(it) == null } ||
                WORLD_ALL_LAYER_IDS.any { style.getLayer(it) == null }
            val styleReloaded = lastWorldStyleGen != styleGeneration

            if (networkRecovered || missingWorld || styleReloaded) {
                installOrRefreshWorldBasemap(
                    style = style,
                    map = map,
                    isNight = isNight,
                    hillshadeVisible = hillshadeVisible,
                    graph = graph,
                    packMinZoomFloor = packMinZoomFloor
                )
                lastWorldStyleGen = styleGeneration
                lastWorldNightMode = isNight
                lastWorldMaskKey = currentMaskKey
                lastWorldMinZoomFloor = currentMaskMinZoom
            } else {
                var needsRepaint = false
                if (lastWorldNightMode != isNight) {
                    applyWorldBasemapThemeColors(style, isNight, hillshadeVisible)
                    lastWorldNightMode = isNight
                    needsRepaint = true
                }
                if (lastWorldMaskKey != currentMaskKey) {
                    style.getSourceAs<GeoJsonSource>(SRC_WORLD_RESORT_MASK)
                        ?.setGeoJson(buildResortMaskFeatureCollection(style, graph))
                    lastWorldMaskKey = currentMaskKey
                    needsRepaint = true
                }
                if (lastWorldMinZoomFloor != currentMaskMinZoom) {
                    style.getLayerAs<FillLayer>(LAYER_WORLD_RESORT_MASK)?.minZoom = currentMaskMinZoom
                    lastWorldMinZoomFloor = currentMaskMinZoom
                    needsRepaint = true
                }
                if (needsRepaint) {
                    map.triggerRepaint()
                }
            }
            prevWorldNetworkValidated = isNetworkValidated
        }
    }

    LaunchedEffect(
        mapLibreMap,
        hasWorldBasemapTileErrorState,
        isNetworkValidated,
        lightingMode,
        worldBasemapEnabled,
        styleGeneration,
        graph,
        packMinZoomFloor
    ) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (lightingMode == MapLightingMode.AERIAL ||
            !worldBasemapEnabled ||
            !hasWorldBasemapTileErrorState ||
            !isNetworkValidated ||
            styleGeneration == 0 ||
            loadedStyleLightingMode == MapLightingMode.AERIAL
        ) {
            return@LaunchedEffect
        }
        val retryDelaysMs = longArrayOf(1800L, 3600L)
        for (waitMs in retryDelaysMs) {
            delay(waitMs)
            if (destroyed.get() ||
                !hasWorldBasemapTileErrorState ||
                !isNetworkValidated ||
                latestLightingMode == MapLightingMode.AERIAL ||
                !latestWorldBasemapEnabled
            ) {
                break
            }
            map.getStyle { style ->
                if (!destroyed.get() &&
                    style.isFullyLoaded &&
                    latestLightingMode != MapLightingMode.AERIAL &&
                    latestWorldBasemapEnabled
                ) {
                    installOrRefreshWorldBasemap(
                        style = style,
                        map = map,
                        isNight = latestIsNight,
                        hillshadeVisible = latestHillshadeVisible,
                        graph = latestGraph,
                        packMinZoomFloor = packMinZoomFloor
                    )
                }
            }
        }
    }

    val activeGradingSystem = graph?.manifest?.grading_system ?: GradingSystem.NA
    val isRoutePreview = previewBounds != null
    val overlayGeoJsonKey = remember(
        styleGeneration,
        graph,
        graphOverlay,
        candidateRoutes,
        selectedRouteIndex,
        activeStepIndex,
        activeGradingSystem
    ) {
        OverlayGeoJsonKey(
            styleGeneration = styleGeneration,
            graph = graph,
            overlay = graphOverlay,
            candidateRoutes = candidateRoutes,
            selectedRouteIndex = selectedRouteIndex,
            activeStepIndex = activeStepIndex,
            gradingSystem = activeGradingSystem
        )
    }

    LaunchedEffect(mapLibreMap, overlayGeoJsonKey) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (overlayGeoJsonKey.styleGeneration == 0) return@LaunchedEffect
        map.getStyle { style ->
            if (destroyed.get() || !style.isFullyLoaded) return@getStyle
            ensureOverlayLayers(
                style = style,
                context = context,
                lightingMode = latestLightingMode,
                gradingSystem = overlayGeoJsonKey.gradingSystem,
                showDifficultyOnRoute = latestShowDifficultyOnRoute
            )
            updateOverlaySources(
                style = style,
                graph = overlayGeoJsonKey.graph,
                overlay = overlayGeoJsonKey.overlay,
                candidateRoutes = overlayGeoJsonKey.candidateRoutes,
                selectedRouteIndex = overlayGeoJsonKey.selectedRouteIndex,
                activeStepIndex = overlayGeoJsonKey.activeStepIndex,
                gradingSystem = overlayGeoJsonKey.gradingSystem
            )
        }
    }

    val routeFocusKey = remember(
        styleGeneration,
        lightingMode,
        activeGradingSystem,
        showDifficultyOnRoute,
        dimOffRouteTrails,
        isRoutePreview,
        candidateRoutes,
        selectedRouteIndex,
        activeStepIndex
    ) {
        computeRouteFocusKey(
            styleGeneration = styleGeneration,
            lightingMode = lightingMode,
            gradingSystem = activeGradingSystem,
            showDifficultyOnRoute = showDifficultyOnRoute,
            dimOffRouteTrails = dimOffRouteTrails,
            isRoutePreview = isRoutePreview,
            candidateRoutes = candidateRoutes,
            selectedRouteIndex = selectedRouteIndex,
            activeStepIndex = activeStepIndex
        )
    }

    LaunchedEffect(mapLibreMap, routeFocusKey) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (routeFocusKey.styleGeneration == 0) return@LaunchedEffect
        map.getStyle { style ->
            if (destroyed.get() || !style.isFullyLoaded) return@getStyle
            ensureOverlayLayers(
                style = style,
                context = context,
                lightingMode = routeFocusKey.lightingMode,
                gradingSystem = routeFocusKey.gradingSystem,
                showDifficultyOnRoute = routeFocusKey.showDifficultyOnRoute
            )
            if (appliedLightingMode != routeFocusKey.lightingMode ||
                appliedGradingSystem != routeFocusKey.gradingSystem ||
                appliedShowDifficultyOnRoute != routeFocusKey.showDifficultyOnRoute
            ) {
                applyOverlayThemeColors(
                    style = style,
                    context = context,
                    lightingMode = routeFocusKey.lightingMode,
                    gradingSystem = routeFocusKey.gradingSystem,
                    showDifficultyOnRoute = routeFocusKey.showDifficultyOnRoute,
                    updateSprites = appliedLightingMode != routeFocusKey.lightingMode
                )
                appliedLightingMode = routeFocusKey.lightingMode
                appliedGradingSystem = routeFocusKey.gradingSystem
                appliedShowDifficultyOnRoute = routeFocusKey.showDifficultyOnRoute
            }
            if (lastAppliedFocusKey != routeFocusKey) {
                applyRouteFocusToSkiVector(style, routeFocusKey)
                lastAppliedFocusKey = routeFocusKey
            }
        }
    }

    LaunchedEffect(
        mapLibreMap,
        styleGeneration,
        candidateRoutes,
        selectedRouteIndex,
        pinnedLocation,
        userLocation,
        userBearingDeg
    ) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (styleGeneration == 0) return@LaunchedEffect
        map.getStyle { style ->
            if (destroyed.get() || !style.isFullyLoaded) return@getStyle
            updateRoutePinsSource(
                style = style,
                candidateRoutes = candidateRoutes,
                selectedRouteIndex = selectedRouteIndex,
                pinnedLocation = pinnedLocation,
                userLocation = userLocation,
                userBearingDeg = userBearingDeg
            )
        }
    }

    LaunchedEffect(mapLibreMap, styleGeneration, showBreadcrumbs, breadcrumbFeatures) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (styleGeneration == 0) return@LaunchedEffect
        map.getStyle { style ->
            if (destroyed.get() || !style.isFullyLoaded) return@getStyle
            ensureOverlayLayers(
                style = style,
                context = context,
                lightingMode = latestLightingMode,
                gradingSystem = activeGradingSystem,
                showDifficultyOnRoute = latestShowDifficultyOnRoute
            )
            updateBreadcrumbsSource(
                style = style,
                showBreadcrumbs = showBreadcrumbs,
                features = breadcrumbFeatures
            )
        }
    }

    var lastFittedPreviewBounds by remember { mutableStateOf<LatLngBounds?>(null) }
    LaunchedEffect(
        mapLibreMap,
        previewBounds,
        previewTopPaddingPx,
        previewBottomPaddingPx,
        previewBearing,
        mapViewSize
    ) {
        val map = mapLibreMap ?: return@LaunchedEffect
        val bounds = previewBounds
        if (bounds == null) {
            lastFittedPreviewBounds = null
            return@LaunchedEffect
        }
        if (latestCameraMode == MapCameraMode.FREE_PAN && lastFittedPreviewBounds == bounds) {
            return@LaunchedEffect
        }
        val viewW = if (mapViewSize.first > 0) mapViewSize.first else mapView.width
        val viewH = if (mapViewSize.second > 0) mapViewSize.second else mapView.height
        if (viewW <= 0 || viewH <= 0) return@LaunchedEffect
        lastFittedPreviewBounds = bounds
        val safeBounds = expandDegenerateBounds(bounds)
        val leftPad = (36f * density).roundToInt().coerceAtMost((viewW / 4).coerceAtLeast(0))
        val rightPad = (68f * density).roundToInt().coerceAtMost((viewW / 4).coerceAtLeast(0))
        val topPad = max(previewTopPaddingPx + (28f * density).roundToInt(), (64f * density).roundToInt())
            .coerceAtMost((viewH / 2).coerceAtLeast(0))
        val maxBottom = (viewH - topPad - (64f * density).roundToInt()).coerceAtLeast(0)
        val bottomPad = max(previewBottomPaddingPx + (24f * density).roundToInt(), (64f * density).roundToInt())
            .coerceAtMost(maxBottom)
        val bearing = normalizeDegrees(previewBearing)
        map.setMinZoomPreference(packMinZoomFloor)
        val fitted = map.getCameraForLatLngBounds(
            safeBounds,
            intArrayOf(leftPad, topPad, rightPad, bottomPad),
            bearing,
            0.0
        )
        if (fitted != null) {
            val flat = CameraPosition.Builder(fitted)
                .zoom(max(fitted.zoom, packMinZoomFloor))
                .tilt(0.0)
                .padding(
                    leftPad.toDouble(),
                    topPad.toDouble(),
                    rightPad.toDouble(),
                    bottomPad.toDouble()
                )
                .build()
            val update = CameraUpdateFactory.newCameraPosition(flat)
            if (hasAppliedInitialCamera && cameraEaseDurationMs > 0) {
                map.easeCamera(update, cameraEaseDurationMs)
            } else {
                map.moveCamera(update)
                hasAppliedInitialCamera = true
            }
        }
    }

    LaunchedEffect(
        mapLibreMap,
        cameraMode,
        center,
        zoom,
        courseBearing,
        baseDownBearing,
        previewBounds,
        mapViewSize,
        effectivePadding,
        centerTriggerNonce
    ) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (previewBounds != null) return@LaunchedEffect
        if (cameraMode == MapCameraMode.FREE_PAN) return@LaunchedEffect
        if (mapViewSize.first <= 0 || mapViewSize.second <= 0) return@LaunchedEffect

        val targetBearing = when (cameraMode) {
            MapCameraMode.FOLLOW_COURSE_UP -> normalizeDegrees(courseBearing)
            MapCameraMode.FOLLOW_NORTH_UP -> 0.0
            MapCameraMode.FOLLOW_BASE_DOWN -> normalizeDegrees(baseDownBearing)
            MapCameraMode.FREE_PAN -> map.cameraPosition.bearing
        }

        val position = CameraPosition.Builder()
            .target(center)
            .zoom(zoom)
            .tilt(0.0)
            .bearing(targetBearing)
            .padding(
                effectivePadding.left.toDouble(),
                effectivePadding.top.toDouble(),
                effectivePadding.right.toDouble(),
                effectivePadding.bottom.toDouble()
            )
            .build()
        val update = CameraUpdateFactory.newCameraPosition(position)
        if (hasAppliedInitialCamera && cameraEaseDurationMs > 0) {
            map.easeCamera(update, cameraEaseDurationMs)
        } else {
            map.moveCamera(update)
            hasAppliedInitialCamera = true
        }
    }

    LaunchedEffect(mapLibreMap, inPlaceBearingTarget) {
        val map = mapLibreMap ?: return@LaunchedEffect
        val req = inPlaceBearingTarget ?: return@LaunchedEffect
        val current = map.cameraPosition
        val rotatedBuilder = CameraPosition.Builder(current)
            .tilt(0.0)
            .bearing(normalizeDegrees(req.second))
        if (previewBounds == null) {
            val pad = latestEffectivePadding
            rotatedBuilder.padding(
                pad.left.toDouble(),
                pad.top.toDouble(),
                pad.right.toDouble(),
                pad.bottom.toDouble()
            )
        }
        val update = CameraUpdateFactory.newCameraPosition(rotatedBuilder.build())
        if (cameraEaseDurationMs > 0) {
            map.easeCamera(update, cameraEaseDurationMs)
        } else {
            map.moveCamera(update)
        }
    }

    fun syncExplorePaddingZeroJump(
        map: MapLibreMap,
        viewW: Int,
        viewH: Int,
        pad: MapCameraPaddingPx
    ) {
        val (cx, cy) = computeExploreVisualFocalPointPx(viewW, viewH, pad)
        val focalTarget = runCatching {
            map.projection.fromScreenLocation(PointF(cx, cy))
        }.getOrNull() ?: map.cameraPosition.target ?: return
        val current = map.cameraPosition
        val resetPos = CameraPosition.Builder(current)
            .target(focalTarget)
            .tilt(0.0)
            .padding(
                pad.left.toDouble(),
                pad.top.toDouble(),
                pad.right.toDouble(),
                pad.bottom.toDouble()
            )
            .build()
        map.moveCamera(CameraUpdateFactory.newCameraPosition(resetPos))
    }

    LaunchedEffect(mapLibreMap, previewBounds, isNavShellVisible, cameraMode, mapViewSize) {
        val transitionedToExplore =
            (previousPreviewBounds != null && previewBounds == null && !isNavShellVisible) ||
                (previousNavShellVisible && !isNavShellVisible && previewBounds == null)
        previousPreviewBounds = previewBounds
        previousNavShellVisible = isNavShellVisible

        if (previewBounds != null || isNavShellVisible || cameraMode != MapCameraMode.FREE_PAN) {
            pendingExplorePaddingSettle = false
            lastExploreSyncedPad = null
            return@LaunchedEffect
        }

        val map = mapLibreMap ?: return@LaunchedEffect
        if (!transitionedToExplore) return@LaunchedEffect

        val viewW = if (mapViewSize.first > 0) mapViewSize.first else mapView.width
        val viewH = if (mapViewSize.second > 0) mapViewSize.second else mapView.height
        if (viewW <= 0 || viewH <= 0) {
            pendingExplorePaddingSettle = true
            return@LaunchedEffect
        }
        val pad = latestEffectivePadding
        syncExplorePaddingZeroJump(map, viewW, viewH, pad)
        lastExploreSyncedPad = pad
        pendingExplorePaddingSettle = true
    }

    LaunchedEffect(
        mapLibreMap,
        effectivePadding,
        pendingExplorePaddingSettle,
        previewBounds,
        isNavShellVisible,
        cameraMode,
        mapViewSize
    ) {
        if (!pendingExplorePaddingSettle) return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        if (previewBounds != null || isNavShellVisible || cameraMode != MapCameraMode.FREE_PAN) {
            pendingExplorePaddingSettle = false
            return@LaunchedEffect
        }
        if (lastExploreSyncedPad == effectivePadding) return@LaunchedEffect
        val viewW = if (mapViewSize.first > 0) mapViewSize.first else mapView.width
        val viewH = if (mapViewSize.second > 0) mapViewSize.second else mapView.height
        if (viewW <= 0 || viewH <= 0) return@LaunchedEffect
        syncExplorePaddingZeroJump(map, viewW, viewH, effectivePadding)
        lastExploreSyncedPad = effectivePadding
    }

    val lockGestureInterceptor = if (gesturesLocked) {
        Modifier.pointerInput(Unit) {
            var lastHintAtMs = 0L
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                var firedForGesture = false
                while (true) {
                    val event = awaitPointerEvent()
                    val activePointers = event.changes.count { it.pressed }
                    event.changes.forEach { it.consume() }
                    val primary = event.changes.firstOrNull { it.id == down.id }
                    val dragDist = primary?.let { (it.position - down.position).getDistance() } ?: 0f
                    if (!firedForGesture && (activePointers > 1 || dragDist > viewConfiguration.touchSlop)) {
                        val now = System.currentTimeMillis()
                        if (now - lastHintAtMs >= 1200L) {
                            lastHintAtMs = now
                            latestOnLockedGestureAttempt()
                        }
                        firedForGesture = true
                    }
                    if (activePointers == 0) break
                }
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier.onSizeChanged { sz ->
            mapViewSize = sz.width to sz.height
        }
    ) {
        AndroidView(
            factory = { mapView },
            modifier = Modifier.fillMaxSize()
        )
        if (gesturesLocked) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(lockGestureInterceptor)
            )
        }
    }
}

internal fun emptyPackStyleJson(lightingMode: MapLightingMode): String {
    val bg = when (lightingMode) {
        MapLightingMode.DAYLIGHT -> "#F2F5F7"
        MapLightingMode.AERIAL -> "#121922"
        MapLightingMode.FLAT_LIGHT -> "#10151C"
    }
    return """{"version":8,"name":"Malamute Empty","glyphs":"asset://glyphs/{fontstack}/{range}.pbf","sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"$bg"}}]}"""
}

private fun containsStylePlaceholders(styleJson: String): Boolean =
    styleJson.contains("__PACK_DIR__") ||
        styleJson.contains("__VECTOR_MBTILES__") ||
        styleJson.contains("__DEM_MBTILES__")

internal fun resolveVectorMbtilesFile(
    styleUri: String,
    styleJson: String? = null,
    fallbackPackDir: File? = null
): File? {
    val jsonContent = styleJson ?: if (styleUri.startsWith("file:")) {
        runCatching { File(URI(styleUri)).readText() }.getOrNull()
    } else {
        null
    }
    if (!jsonContent.isNullOrBlank()) {
        val url = runCatching {
            val root = Json.parseToJsonElement(jsonContent) as? JsonObject
            val sources = root?.get("sources") as? JsonObject
            val skiVec = sources?.get("ski-vector") as? JsonObject
            (skiVec?.get("url") as? JsonPrimitive)?.content
        }.getOrNull()
        if (!url.isNullOrBlank() && url.startsWith("mbtiles:///")) {
            val candidate = File("/" + url.removePrefix("mbtiles:///"))
            if (candidate.isFile) return candidate
        }
    }
    if (styleUri.startsWith("file:")) {
        val packDir = runCatching { File(URI(styleUri)).parentFile }.getOrNull()
        if (packDir != null) {
            val candidate = File(packDir, "vector.mbtiles")
            if (candidate.isFile) return candidate
        }
    }
    if (fallbackPackDir != null) {
        val candidate = File(fallbackPackDir, "vector.mbtiles")
        if (candidate.isFile) return candidate
    }
    return null
}

internal fun detectPackMinZoomFloor(
    styleUri: String,
    styleJson: String? = null,
    fallbackPackDir: File? = null
): Double {
    val vectorFile = resolveVectorMbtilesFile(
        styleUri = styleUri,
        styleJson = styleJson,
        fallbackPackDir = fallbackPackDir
    ) ?: return 8.5
    val packDir = vectorFile.parentFile ?: return 8.5
    if (!File(packDir, "manifest.json").isFile) return 8.5
    var vectorMinZoom: Double? = null
    runCatching {
        SkiGraphStore.defaultDriver().openReadOnly(vectorFile).use { conn ->
            conn.query("SELECT value FROM metadata WHERE name = 'minzoom' LIMIT 1") { row ->
                vectorMinZoom = row.getString(0).trim().toDoubleOrNull()
            }
        }
    }
    val mz = vectorMinZoom ?: return 8.5
    return if (mz >= 10.0) mz + 0.05 else 8.5
}

private fun installOrRefreshAerialLayer(
    style: Style,
    map: MapLibreMap,
    targetBbox: List<Double>?
) {
    if (style.getLayer(LAYER_AERIAL) != null) {
        style.removeLayer(LAYER_AERIAL)
    }
    if (style.getSource(SRC_AERIAL) != null) {
        style.removeSource(SRC_AERIAL)
    }
    val tileSet = TileSet("2.2.0", ESRI_WORLD_IMAGERY_TILE_URL).apply {
        maxZoom = 19f
        if (targetBbox != null && targetBbox.size >= 4) {
            val padDeg = 0.15
            val south = (targetBbox[1] - padDeg).coerceIn(-85.0511, 85.0511)
            val north = (targetBbox[3] + padDeg).coerceIn(-85.0511, 85.0511)
            val west = (targetBbox[0] - padDeg).coerceIn(-180.0, 180.0)
            val east = (targetBbox[2] + padDeg).coerceIn(-180.0, 180.0)
            if (north > south && east > west) {
                setBounds(
                    LatLngBounds.Builder()
                        .include(LatLng(south, west))
                        .include(LatLng(north, east))
                        .build()
                )
            }
        }
    }
    style.addSource(RasterSource(SRC_AERIAL, tileSet, 256))
    val aerialLayer = RasterLayer(LAYER_AERIAL, SRC_AERIAL).withProperties(
        PropertyFactory.rasterSaturation(-0.15f),
        PropertyFactory.rasterContrast(0.08f),
        PropertyFactory.rasterBrightnessMax(0.88f)
    )
    if (style.getLayer("background") != null) {
        style.addLayerAbove(aerialLayer, "background")
    } else {
        style.addLayerAt(aerialLayer, 0)
    }
    map.triggerRepaint()
}

private fun removeWorldBasemapLayersAndSources(style: Style): Boolean {
    var removed = false
    for (layerId in WORLD_ALL_LAYER_IDS.asReversed()) {
        if (style.getLayer(layerId) != null) {
            style.removeLayer(layerId)
            removed = true
        }
    }
    for (sourceId in WORLD_ALL_SOURCE_IDS) {
        if (style.getSource(sourceId) != null) {
            style.removeSource(sourceId)
            removed = true
        }
    }
    return removed
}

private fun buildResortMaskFeatureCollection(style: Style, graph: SkiGraph?): FeatureCollection {
    val hasOfflineDem = style.getSource("terrain-dem") != null
    val bbox = graph?.manifest?.bbox
    if (!hasOfflineDem || bbox == null || bbox.size < 4) {
        return FeatureCollection.fromFeatures(emptyArray())
    }
    val minLon = bbox[0]
    val minLat = bbox[1]
    val maxLon = bbox[2]
    val maxLat = bbox[3]
    if (!minLon.isFinite() || !minLat.isFinite() || !maxLon.isFinite() || !maxLat.isFinite() ||
        maxLon <= minLon || maxLat <= minLat
    ) {
        return FeatureCollection.fromFeatures(emptyArray())
    }
    val ring = listOf(
        Point.fromLngLat(minLon, minLat),
        Point.fromLngLat(maxLon, minLat),
        Point.fromLngLat(maxLon, maxLat),
        Point.fromLngLat(minLon, maxLat),
        Point.fromLngLat(minLon, minLat)
    )
    return FeatureCollection.fromFeature(Feature.fromGeometry(Polygon.fromLngLats(listOf(ring))))
}

private fun installOrRefreshWorldBasemap(
    style: Style,
    map: MapLibreMap,
    isNight: Boolean,
    hillshadeVisible: Boolean,
    graph: SkiGraph?,
    packMinZoomFloor: Double = 8.5
) {
    removeWorldBasemapLayersAndSources(style)

    val vectorTileSet = TileSet("2.2.0", OPENFREEMAP_VECTOR_TILE_URL).apply {
        minZoom = 0f
        maxZoom = 14f
    }
    style.addSource(VectorSource(SRC_WORLD_VECTOR, vectorTileSet))

    val demTileSet = TileSet("2.2.0", AWS_TERRARIUM_DEM_TILE_URL).apply {
        minZoom = 0f
        maxZoom = 15f
        encoding = "terrarium"
    }
    style.addSource(RasterDemSource(SRC_WORLD_DEM, demTileSet, 256))
    style.addSource(GeoJsonSource(SRC_WORLD_RESORT_MASK, buildResortMaskFeatureCollection(style, graph)))

    var prevUnderlayId: String? = null
    fun addUnderlay(layer: Layer) {
        val prev = prevUnderlayId
        when {
            prev != null && style.getLayer(prev) != null -> style.addLayerAbove(layer, prev)
            style.getLayer("background") != null -> style.addLayerAbove(layer, "background")
            style.getLayer("glacier-fill") != null -> style.addLayerBelow(layer, "glacier-fill")
            else -> style.addLayerAt(layer, 0)
        }
        prevUnderlayId = layer.id
    }

    val lineGeomFilter = Expression.any(
        Expression.eq(Expression.geometryType(), "LineString"),
        Expression.eq(Expression.geometryType(), "MultiLineString")
    )
    val polyGeomFilter = Expression.any(
        Expression.eq(Expression.geometryType(), "Polygon"),
        Expression.eq(Expression.geometryType(), "MultiPolygon")
    )
    val vehicularAllClasses = listOf(
        "motorway",
        "trunk",
        "primary",
        "secondary",
        "tertiary",
        "minor",
        "service",
        "rail"
    )
    val vehicularRoadLabelClasses = listOf(
        "motorway",
        "trunk",
        "primary",
        "secondary",
        "tertiary",
        "minor",
        "service"
    )
    val roadsFilter = Expression.all(
        lineGeomFilter,
        Expression.any(*vehicularAllClasses.map { Expression.eq(Expression.get("class"), it) }.toTypedArray())
    )
    val roadLabelsFilter = Expression.all(
        lineGeomFilter,
        Expression.any(*vehicularRoadLabelClasses.map { Expression.eq(Expression.get("class"), it) }.toTypedArray()),
        Expression.any(
            Expression.has("name:latin"),
            Expression.has("name:en"),
            Expression.has("name"),
            Expression.has("ref")
        )
    )

    // 1. Global AWS Terrarium hillshade
    addUnderlay(
        HillshadeLayer(LAYER_WORLD_HILLSHADE, SRC_WORLD_DEM).withProperties(
            PropertyFactory.hillshadeHighlightColor(arrayOf(if (isNight) "#2C3E52" else "#FFFFFF")),
            PropertyFactory.hillshadeShadowColor(arrayOf(if (isNight) "#06090E" else "#B4C4D4")),
            PropertyFactory.hillshadeAccentColor(if (isNight) "#0A1018" else "#7E94AA"),
            PropertyFactory.hillshadeExaggeration(if (isNight) 0.65f else 0.58f),
            PropertyFactory.hillshadeIlluminationDirection(arrayOf(315f)),
            PropertyFactory.visibility(if (hillshadeVisible) Property.VISIBLE else Property.NONE)
        )
    )

    // 2. Resort DEM mask (erases global hillshade inside active pack bbox so .skipack terrain-hillshade never double-darkens)
    addUnderlay(
        FillLayer(LAYER_WORLD_RESORT_MASK, SRC_WORLD_RESORT_MASK).withProperties(
            PropertyFactory.fillColor(if (isNight) "#10151C" else "#F2F5F7"),
            PropertyFactory.fillOpacity(1.0f),
            PropertyFactory.fillAntialias(false)
        ).apply {
            minZoom = packMinZoomFloor.toFloat().coerceAtLeast(8f)
        }
    )

    // 3. World forest / grass landcover + park polygons (translucent so global hillshade relief shows through)
    addUnderlay(
        FillLayer(LAYER_WORLD_LANDCOVER, SRC_WORLD_VECTOR)
            .withSourceLayer("landcover")
            .withFilter(
                Expression.any(
                    Expression.eq(Expression.get("class"), "wood"),
                    Expression.eq(Expression.get("class"), "forest"),
                    Expression.eq(Expression.get("class"), "grass")
                )
            )
            .withProperties(
                PropertyFactory.fillColor(if (isNight) "#152922" else "#DCE8DE"),
                PropertyFactory.fillOpacity(if (isNight) 0.74f else 0.72f),
                PropertyFactory.fillAntialias(false)
            )
    )
    addUnderlay(
        FillLayer(LAYER_WORLD_PARK, SRC_WORLD_VECTOR)
            .withSourceLayer("park")
            .withFilter(polyGeomFilter)
            .withProperties(
                PropertyFactory.fillColor(if (isNight) "#152922" else "#DCE8DE"),
                PropertyFactory.fillOpacity(if (isNight) 0.24f else 0.22f),
                PropertyFactory.fillAntialias(false)
            )
    )

    // 4. World urban / village landuse
    addUnderlay(
        FillLayer(LAYER_WORLD_LANDUSE, SRC_WORLD_VECTOR)
            .withSourceLayer("landuse")
            .withFilter(
                Expression.any(
                    Expression.eq(Expression.get("class"), "residential"),
                    Expression.eq(Expression.get("class"), "suburb"),
                    Expression.eq(Expression.get("class"), "commercial")
                )
            )
            .withProperties(
                PropertyFactory.fillColor(if (isNight) "#151C26" else "#E9EEF2"),
                PropertyFactory.fillOpacity(if (isNight) 0.78f else 0.72f),
                PropertyFactory.fillAntialias(false)
            )
    )

    // 5. World lakes & rivers
    addUnderlay(
        FillLayer(LAYER_WORLD_WATER, SRC_WORLD_VECTOR)
            .withSourceLayer("water")
            .withFilter(Expression.neq(Expression.get("brunnel"), "tunnel"))
            .withProperties(
                PropertyFactory.fillColor(if (isNight) "#13293D" else "#CDE4F5"),
                PropertyFactory.fillOpacity(0.95f),
                PropertyFactory.fillAntialias(true)
            )
    )
    addUnderlay(
        LineLayer(LAYER_WORLD_WATERWAY, SRC_WORLD_VECTOR)
            .withSourceLayer("waterway")
            .withFilter(Expression.neq(Expression.get("brunnel"), "tunnel"))
            .withProperties(
                PropertyFactory.lineColor(if (isNight) "#1D3B56" else "#B5D6EE"),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                PropertyFactory.lineWidth(
                    Expression.interpolate(
                        Expression.linear(),
                        Expression.zoom(),
                        Expression.stop(8, 0.7f),
                        Expression.stop(12, 1.5f),
                        Expression.stop(14, 2.4f)
                    )
                ),
                PropertyFactory.lineOpacity(0.88f)
            )
    )

    // 6. Administrative boundaries (admin_level <= 4)
    addUnderlay(
        LineLayer(LAYER_WORLD_BOUNDARY, SRC_WORLD_VECTOR)
            .withSourceLayer("boundary")
            .withFilter(
                Expression.all(
                    Expression.all(
                        Expression.has("admin_level"),
                        Expression.lte(Expression.get("admin_level"), 4)
                    ),
                    Expression.neq(Expression.get("maritime"), 1)
                )
            )
            .withProperties(
                PropertyFactory.lineColor(if (isNight) "#364659" else "#9EB0C2"),
                PropertyFactory.lineWidth(
                    Expression.interpolate(
                        Expression.linear(),
                        Expression.zoom(),
                        Expression.stop(5, 0.8f),
                        Expression.stop(10, 1.3f)
                    )
                ),
                PropertyFactory.lineDasharray(arrayOf(4.0f, 3.0f)),
                PropertyFactory.lineOpacity(0.65f)
            )
    )

    // 7. Vehicular roads & rail ONLY (never aerialway, piste, or path)
    addUnderlay(
        LineLayer(LAYER_WORLD_ROADS_CASING, SRC_WORLD_VECTOR)
            .withSourceLayer("transportation")
            .withFilter(roadsFilter)
            .withProperties(
                PropertyFactory.lineColor(if (isNight) "#0B1017" else "#B8C4D0"),
                PropertyFactory.lineOpacity(if (isNight) 0.88f else 0.85f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                PropertyFactory.lineWidth(worldRoadCasingWidthExpression())
            ).apply { minZoom = 5f }
    )
    addUnderlay(
        LineLayer(LAYER_WORLD_ROADS, SRC_WORLD_VECTOR)
            .withSourceLayer("transportation")
            .withFilter(roadsFilter)
            .withProperties(
                PropertyFactory.lineColor(worldRoadColorExpression(isNight)),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                PropertyFactory.lineWidth(worldRoadCoreWidthExpression())
            ).apply { minZoom = 5f }
    )

    // 8. Context labels placed STRICTLY BELOW .skipack labels & utility/attribute symbols (and with symbolSortKey=10f so resort labels win collision)
    val firstLabelOrBadgeId: String? = listOf(
        "runs-gladed-icons",
        "runs-moguls-icons",
        "runs-lit-icons",
        "pois-utility-icons",
        "bowls-labels",
        "runs-badges",
        "runs-labels",
        "lifts-labels",
        "pois-secondary-labels",
        "pois-labels",
        "peaks-labels",
        LAYER_CLOSED_BADGE,
        LAYER_AVOIDED_BADGE,
        LAYER_ORIGIN_PUCK_DIR,
        LAYER_ROUTE_PINS
    ).firstOrNull { style.getLayer(it) != null }

    var prevSymbolId: String? = null
    fun addWorldSymbol(layer: Layer) {
        val prev = prevSymbolId
        when {
            prev != null && style.getLayer(prev) != null -> style.addLayerAbove(layer, prev)
            firstLabelOrBadgeId != null && style.getLayer(firstLabelOrBadgeId) != null ->
                style.addLayerBelow(layer, firstLabelOrBadgeId)
            else -> style.addLayer(layer)
        }
        prevSymbolId = layer.id
    }

    val latinOrEnName = Expression.coalesce(
        Expression.get("name:latin"),
        Expression.get("name:en"),
        Expression.get("name")
    )
    val roadNameOrRef = Expression.coalesce(
        Expression.get("name:latin"),
        Expression.get("name:en"),
        Expression.get("name"),
        Expression.get("ref")
    )
    val hasDisplayName = Expression.any(
        Expression.has("name:latin"),
        Expression.has("name:en"),
        Expression.has("name")
    )

    addWorldSymbol(
        SymbolLayer(LAYER_WORLD_WATER_LABELS, SRC_WORLD_VECTOR)
            .withSourceLayer("water_name")
            .withFilter(hasDisplayName)
            .withProperties(
                PropertyFactory.symbolPlacement(Property.SYMBOL_PLACEMENT_POINT),
                PropertyFactory.symbolSortKey(10f),
                PropertyFactory.textField(latinOrEnName),
                PropertyFactory.textFont(arrayOf("Roboto Regular")),
                PropertyFactory.textSize(
                    Expression.interpolate(
                        Expression.linear(),
                        Expression.zoom(),
                        Expression.stop(9, 10.5f),
                        Expression.stop(13, 12.5f)
                    )
                ),
                PropertyFactory.textMaxWidth(9f),
                PropertyFactory.textPadding(8f),
                PropertyFactory.textAllowOverlap(false),
                PropertyFactory.textIgnorePlacement(false),
                PropertyFactory.textColor(if (isNight) "#7EB2DD" else "#3B74A6"),
                PropertyFactory.textHaloColor(if (isNight) "#10151C" else "#F2F5F7"),
                PropertyFactory.textHaloWidth(1.8f)
            ).apply { minZoom = 9f }
    )

    addWorldSymbol(
        SymbolLayer(LAYER_WORLD_ROAD_LABELS, SRC_WORLD_VECTOR)
            .withSourceLayer("transportation_name")
            .withFilter(roadLabelsFilter)
            .withProperties(
                PropertyFactory.symbolPlacement(Property.SYMBOL_PLACEMENT_LINE),
                PropertyFactory.symbolSpacing(320f),
                PropertyFactory.symbolSortKey(10f),
                PropertyFactory.textField(roadNameOrRef),
                PropertyFactory.textFont(arrayOf("Roboto Regular")),
                PropertyFactory.textSize(
                    Expression.interpolate(
                        Expression.linear(),
                        Expression.zoom(),
                        Expression.stop(10, 9.5f),
                        Expression.stop(14, 11.5f)
                    )
                ),
                PropertyFactory.textMaxAngle(28f),
                PropertyFactory.textPadding(10f),
                PropertyFactory.textAllowOverlap(false),
                PropertyFactory.textIgnorePlacement(false),
                PropertyFactory.textColor(if (isNight) "#8D9DB0" else "#4A5868"),
                PropertyFactory.textHaloColor(if (isNight) "#10151C" else "#FFFFFF"),
                PropertyFactory.textHaloWidth(1.8f)
            ).apply { minZoom = 10f }
    )

    addWorldSymbol(
        SymbolLayer(LAYER_WORLD_PEAK_LABELS, SRC_WORLD_VECTOR)
            .withSourceLayer("mountain_peak")
            .withFilter(hasDisplayName)
            .withProperties(
                PropertyFactory.symbolPlacement(Property.SYMBOL_PLACEMENT_POINT),
                PropertyFactory.symbolSortKey(10f),
                PropertyFactory.textField(latinOrEnName),
                PropertyFactory.textFont(arrayOf("Roboto Medium")),
                PropertyFactory.textSize(
                    Expression.interpolate(
                        Expression.linear(),
                        Expression.zoom(),
                        Expression.stop(9, 10.0f),
                        Expression.stop(13, 11.5f)
                    )
                ),
                PropertyFactory.textMaxWidth(9f),
                PropertyFactory.textPadding(8f),
                PropertyFactory.textAllowOverlap(false),
                PropertyFactory.textIgnorePlacement(false),
                PropertyFactory.textColor(if (isNight) "#A5B4C7" else "#475569"),
                PropertyFactory.textHaloColor(if (isNight) "#10151C" else "#F2F5F7"),
                PropertyFactory.textHaloWidth(1.8f)
            ).apply { minZoom = 9f }
    )

    addWorldSymbol(
        SymbolLayer(LAYER_WORLD_PLACE_LABELS, SRC_WORLD_VECTOR)
            .withSourceLayer("place")
            .withFilter(
                Expression.all(
                    Expression.any(
                        Expression.eq(Expression.get("class"), "city"),
                        Expression.eq(Expression.get("class"), "town"),
                        Expression.eq(Expression.get("class"), "village")
                    ),
                    hasDisplayName
                )
            )
            .withProperties(
                PropertyFactory.symbolPlacement(Property.SYMBOL_PLACEMENT_POINT),
                PropertyFactory.symbolSortKey(10f),
                PropertyFactory.textField(latinOrEnName),
                PropertyFactory.textFont(arrayOf("Roboto Medium")),
                PropertyFactory.textSize(
                    Expression.interpolate(
                        Expression.linear(),
                        Expression.zoom(),
                        Expression.stop(
                            6,
                            Expression.match(
                                Expression.get("class"),
                                Expression.literal(10.5f),
                                Expression.stop("city", 13.0f),
                                Expression.stop("town", 11.5f)
                            )
                        ),
                        Expression.stop(
                            12,
                            Expression.match(
                                Expression.get("class"),
                                Expression.literal(12.0f),
                                Expression.stop("city", 16.0f),
                                Expression.stop("town", 14.0f)
                            )
                        )
                    )
                ),
                PropertyFactory.textMaxWidth(9f),
                PropertyFactory.textPadding(8f),
                PropertyFactory.textAllowOverlap(false),
                PropertyFactory.textIgnorePlacement(false),
                PropertyFactory.textColor(if (isNight) "#E2E8F0" else "#1E293B"),
                PropertyFactory.textHaloColor(if (isNight) "#10151C" else "#FFFFFF"),
                PropertyFactory.textHaloWidth(2.0f)
            ).apply { minZoom = 5f }
    )

    map.triggerRepaint()
}

private fun applyWorldBasemapThemeColors(style: Style, isNight: Boolean, hillshadeVisible: Boolean) {
    style.getLayerAs<HillshadeLayer>(LAYER_WORLD_HILLSHADE)?.setProperties(
        PropertyFactory.hillshadeHighlightColor(arrayOf(if (isNight) "#2C3E52" else "#FFFFFF")),
        PropertyFactory.hillshadeShadowColor(arrayOf(if (isNight) "#06090E" else "#B4C4D4")),
        PropertyFactory.hillshadeAccentColor(if (isNight) "#0A1018" else "#7E94AA"),
        PropertyFactory.hillshadeExaggeration(if (isNight) 0.65f else 0.58f),
        PropertyFactory.visibility(if (hillshadeVisible) Property.VISIBLE else Property.NONE)
    )
    style.getLayerAs<FillLayer>(LAYER_WORLD_RESORT_MASK)?.setProperties(
        PropertyFactory.fillColor(if (isNight) "#10151C" else "#F2F5F7")
    )
    style.getLayerAs<FillLayer>(LAYER_WORLD_LANDCOVER)?.setProperties(
        PropertyFactory.fillColor(if (isNight) "#152922" else "#DCE8DE"),
        PropertyFactory.fillOpacity(if (isNight) 0.74f else 0.72f)
    )
    style.getLayerAs<FillLayer>(LAYER_WORLD_PARK)?.setProperties(
        PropertyFactory.fillColor(if (isNight) "#152922" else "#DCE8DE"),
        PropertyFactory.fillOpacity(if (isNight) 0.24f else 0.22f)
    )
    style.getLayerAs<FillLayer>(LAYER_WORLD_LANDUSE)?.setProperties(
        PropertyFactory.fillColor(if (isNight) "#151C26" else "#E9EEF2"),
        PropertyFactory.fillOpacity(if (isNight) 0.78f else 0.72f)
    )
    style.getLayerAs<FillLayer>(LAYER_WORLD_WATER)?.setProperties(
        PropertyFactory.fillColor(if (isNight) "#13293D" else "#CDE4F5")
    )
    style.getLayerAs<LineLayer>(LAYER_WORLD_WATERWAY)?.setProperties(
        PropertyFactory.lineColor(if (isNight) "#1D3B56" else "#B5D6EE")
    )
    style.getLayerAs<LineLayer>(LAYER_WORLD_BOUNDARY)?.setProperties(
        PropertyFactory.lineColor(if (isNight) "#364659" else "#9EB0C2")
    )
    style.getLayerAs<LineLayer>(LAYER_WORLD_ROADS_CASING)?.setProperties(
        PropertyFactory.lineColor(if (isNight) "#0B1017" else "#B8C4D0"),
        PropertyFactory.lineOpacity(if (isNight) 0.88f else 0.85f)
    )
    style.getLayerAs<LineLayer>(LAYER_WORLD_ROADS)?.setProperties(
        PropertyFactory.lineColor(worldRoadColorExpression(isNight))
    )
    style.getLayerAs<SymbolLayer>(LAYER_WORLD_WATER_LABELS)?.setProperties(
        PropertyFactory.textColor(if (isNight) "#7EB2DD" else "#3B74A6"),
        PropertyFactory.textHaloColor(if (isNight) "#10151C" else "#F2F5F7")
    )
    style.getLayerAs<SymbolLayer>(LAYER_WORLD_ROAD_LABELS)?.setProperties(
        PropertyFactory.textColor(if (isNight) "#8D9DB0" else "#4A5868"),
        PropertyFactory.textHaloColor(if (isNight) "#10151C" else "#FFFFFF")
    )
    style.getLayerAs<SymbolLayer>(LAYER_WORLD_PEAK_LABELS)?.setProperties(
        PropertyFactory.textColor(if (isNight) "#A5B4C7" else "#475569"),
        PropertyFactory.textHaloColor(if (isNight) "#10151C" else "#F2F5F7")
    )
    style.getLayerAs<SymbolLayer>(LAYER_WORLD_PLACE_LABELS)?.setProperties(
        PropertyFactory.textColor(if (isNight) "#E2E8F0" else "#1E293B"),
        PropertyFactory.textHaloColor(if (isNight) "#10151C" else "#FFFFFF")
    )
}

private fun worldRoadColorExpression(isNight: Boolean): Expression =
    Expression.match(
        Expression.get("class"),
        Expression.color(AndroidColor.parseColor(if (isNight) "#283240" else "#FFFFFF")),
        Expression.stop("motorway", Expression.color(AndroidColor.parseColor(if (isNight) "#5A4A35" else "#F2C572"))),
        Expression.stop("trunk", Expression.color(AndroidColor.parseColor(if (isNight) "#5A4A35" else "#F2C572"))),
        Expression.stop("primary", Expression.color(AndroidColor.parseColor(if (isNight) "#4B4236" else "#F7E3A4"))),
        Expression.stop("secondary", Expression.color(AndroidColor.parseColor(if (isNight) "#343E4D" else "#FFFFFF"))),
        Expression.stop("tertiary", Expression.color(AndroidColor.parseColor(if (isNight) "#343E4D" else "#FFFFFF"))),
        Expression.stop("minor", Expression.color(AndroidColor.parseColor(if (isNight) "#283240" else "#FFFFFF"))),
        Expression.stop("service", Expression.color(AndroidColor.parseColor(if (isNight) "#283240" else "#FFFFFF"))),
        Expression.stop("rail", Expression.color(AndroidColor.parseColor(if (isNight) "#4A586B" else "#8C9AA8")))
    )

private fun worldRoadCasingWidthExpression(): Expression =
    Expression.interpolate(
        Expression.linear(),
        Expression.zoom(),
        Expression.stop(
            5,
            Expression.match(
                Expression.get("class"),
                Expression.literal(0.0f),
                Expression.stop("motorway", 2.2f),
                Expression.stop("trunk", 2.0f),
                Expression.stop("primary", 1.5f)
            )
        ),
        Expression.stop(
            10,
            Expression.match(
                Expression.get("class"),
                Expression.literal(1.6f),
                Expression.stop("motorway", 4.4f),
                Expression.stop("trunk", 4.0f),
                Expression.stop("primary", 3.4f),
                Expression.stop("secondary", 2.8f),
                Expression.stop("tertiary", 2.2f),
                Expression.stop("minor", 1.6f),
                Expression.stop("service", 1.2f),
                Expression.stop("rail", 1.8f)
            )
        ),
        Expression.stop(
            14,
            Expression.match(
                Expression.get("class"),
                Expression.literal(2.4f),
                Expression.stop("motorway", 8.2f),
                Expression.stop("trunk", 7.6f),
                Expression.stop("primary", 6.8f),
                Expression.stop("secondary", 5.6f),
                Expression.stop("tertiary", 4.6f),
                Expression.stop("minor", 3.4f),
                Expression.stop("service", 2.4f),
                Expression.stop("rail", 2.4f)
            )
        )
    )

private fun worldRoadCoreWidthExpression(): Expression =
    Expression.interpolate(
        Expression.linear(),
        Expression.zoom(),
        Expression.stop(
            5,
            Expression.match(
                Expression.get("class"),
                Expression.literal(0.0f),
                Expression.stop("motorway", 1.3f),
                Expression.stop("trunk", 1.2f),
                Expression.stop("primary", 0.8f)
            )
        ),
        Expression.stop(
            10,
            Expression.match(
                Expression.get("class"),
                Expression.literal(0.9f),
                Expression.stop("motorway", 2.8f),
                Expression.stop("trunk", 2.5f),
                Expression.stop("primary", 2.1f),
                Expression.stop("secondary", 1.7f),
                Expression.stop("tertiary", 1.3f),
                Expression.stop("minor", 0.9f),
                Expression.stop("service", 0.6f),
                Expression.stop("rail", 1.0f)
            )
        ),
        Expression.stop(
            14,
            Expression.match(
                Expression.get("class"),
                Expression.literal(1.4f),
                Expression.stop("motorway", 5.8f),
                Expression.stop("trunk", 5.4f),
                Expression.stop("primary", 4.8f),
                Expression.stop("secondary", 3.8f),
                Expression.stop("tertiary", 2.9f),
                Expression.stop("minor", 2.1f),
                Expression.stop("service", 1.4f),
                Expression.stop("rail", 1.2f)
            )
        )
    )

private fun applyMapGestureSettings(map: MapLibreMap, gesturesLocked: Boolean) {
    map.uiSettings.apply {
        isScrollGesturesEnabled = !gesturesLocked
        isZoomGesturesEnabled = !gesturesLocked
        isRotateGesturesEnabled = !gesturesLocked
        isDoubleTapGesturesEnabled = !gesturesLocked
        isQuickZoomGesturesEnabled = !gesturesLocked
        isTiltGesturesEnabled = false
    }
}

private fun applyHillshadeVisibility(style: Style, visible: Boolean) {
    val vis = PropertyFactory.visibility(if (visible) Property.VISIBLE else Property.NONE)
    (style.getLayer("hillshade") ?: style.getLayer("terrain-hillshade"))?.setProperties(vis)
    style.getLayer(LAYER_WORLD_HILLSHADE)?.setProperties(vis)
}

private fun normalizeDegrees(deg: Double): Double =
    ((deg % 360.0) + 360.0) % 360.0

private fun applyCartographySprites(
    style: Style,
    context: Context,
    density: Float,
    lightingMode: MapLightingMode
) {
    val isNight = lightingMode == MapLightingMode.FLAT_LIGHT
    val isAerial = lightingMode == MapLightingMode.AERIAL
    val greenHex = if (isNight) "#31C274" else "#15844A"
    val blueHex = if (isNight) "#4E9AFF" else "#0E63E5"
    val redHex = if (isNight) "#F25A5A" else "#D92626"
    val blackHex = if (isNight) "#C4CEDB" else "#18202A"
    style.addImage(IMG_DIFF_NA_GREEN, drawDifficultyCircleSprite(density, greenHex, isNight))
    style.addImage(IMG_DIFF_NA_BLUE, drawNaBlueSquareSprite(density, isNight))
    style.addImage(IMG_DIFF_NA_BLACK, drawNaBlackDiamondSprite(density, isNight))
    style.addImage(IMG_DIFF_NA_DOUBLE_BLACK, drawNaDoubleBlackSprite(density, isNight))
    style.addImage(IMG_DIFF_NA_PARK, drawParkOvalSprite(density, isNight))
    style.addImage(IMG_DIFF_EU_GREEN, drawDifficultyCircleSprite(density, greenHex, isNight))
    style.addImage(IMG_DIFF_EU_BLUE, drawDifficultyCircleSprite(density, blueHex, isNight))
    style.addImage(IMG_DIFF_EU_RED, drawDifficultyCircleSprite(density, redHex, isNight))
    style.addImage(IMG_DIFF_EU_BLACK, drawDifficultyCircleSprite(density, blackHex, isNight))
    style.addImage(IMG_DIFF_EU_PARK, drawParkOvalSprite(density, isNight))
    style.addImage(IMG_LIFT_UPHILL_CHEVRON, drawLiftUphillChevronBitmap(density, isNight, isAerial = false))
    style.addImage(IMG_PEAK_TRIANGLE, drawPeakTriangleBitmap(density, isNight, isAerial = false))
    style.addImage(IMG_LODGE_MARKER, drawLodgeMarkerBitmap(density, isNight, isAerial = false))
    style.addImage(IMG_LIFTS_ARROWS_AERIAL, drawLiftUphillChevronBitmap(density, isNight = false, isAerial = true))
    style.addImage(IMG_PEAK_TRIANGLE_AERIAL, drawPeakTriangleBitmap(density, isNight = false, isAerial = true))
    style.addImage(IMG_LODGE_MARKER_AERIAL, drawLodgeMarkerBitmap(density, isNight = false, isAerial = true))
    for ((id, cat) in PLATED_POI_SPRITE_IDS) {
        style.addImage(id, drawPlatedPoiBitmap(context, density, cat, lightingMode))
    }
    style.addImage(IMG_RUN_ATTR_GLADE, drawRunAttrGladeBitmap(density, isNight, isAerial))
    style.addImage(IMG_RUN_ATTR_MOGUL, drawRunAttrMogulBitmap(density, isNight, isAerial))
    style.addImage(IMG_RUN_ATTR_LIT, drawRunAttrLitBitmap(density, isNight, isAerial))
    style.addImage(IMG_PATTERN_GLADE, drawPatternGladeBitmap(density, isNight, isAerial))
    style.addImage(IMG_PATTERN_MOGUL, drawPatternMogulBitmap(density, isNight, isAerial))
}

private val PLATED_POI_SPRITE_IDS = listOf(
    IMG_POI_LODGE to "lodge",
    IMG_POI_PATROL to "patrol",
    IMG_POI_FIRST_AID to "first_aid",
    IMG_POI_SHELTER to "shelter",
    IMG_POI_RESTAURANT to "restaurant",
    IMG_POI_CAFE to "cafe",
    IMG_POI_BAR to "bar",
    IMG_POI_TICKET to "ticket",
    IMG_POI_RENTAL to "rental",
    IMG_POI_SKI_SCHOOL to "ski_school",
    IMG_POI_SHUTTLE to "shuttle",
    IMG_POI_VIEWPOINT to "viewpoint",
    IMG_POI_PARKING to "parking",
    IMG_POI_INFORMATION to "information",
    IMG_POI_TOILETS to "toilets"
)

private fun registerAllStyleSprites(
    builder: Style.Builder,
    context: Context,
    density: Float,
    lightingMode: MapLightingMode
): Style.Builder {
    val sprites = styleSpriteBuilders(context, density, lightingMode)
    var b = builder
    for ((id, makeBmp) in sprites) {
        b = b.withImage(id, makeBmp())
    }
    return b
}

private fun styleSpriteBuilders(
    context: Context,
    density: Float,
    lightingMode: MapLightingMode
): Map<String, () -> Bitmap> {
    val isNight = lightingMode == MapLightingMode.FLAT_LIGHT
    val isAerial = lightingMode == MapLightingMode.AERIAL
    val greenHex = if (isNight) "#31C274" else "#15844A"
    val blueHex = if (isNight) "#4E9AFF" else "#0E63E5"
    val redHex = if (isNight) "#F25A5A" else "#D92626"
    val blackHex = if (isNight) "#C4CEDB" else "#18202A"
    val map = linkedMapOf<String, () -> Bitmap>(
        IMG_DIFF_NA_GREEN to { drawDifficultyCircleSprite(density, greenHex, isNight) },
        IMG_DIFF_NA_BLUE to { drawNaBlueSquareSprite(density, isNight) },
        IMG_DIFF_NA_BLACK to { drawNaBlackDiamondSprite(density, isNight) },
        IMG_DIFF_NA_DOUBLE_BLACK to { drawNaDoubleBlackSprite(density, isNight) },
        IMG_DIFF_NA_PARK to { drawParkOvalSprite(density, isNight) },
        IMG_DIFF_EU_GREEN to { drawDifficultyCircleSprite(density, greenHex, isNight) },
        IMG_DIFF_EU_BLUE to { drawDifficultyCircleSprite(density, blueHex, isNight) },
        IMG_DIFF_EU_RED to { drawDifficultyCircleSprite(density, redHex, isNight) },
        IMG_DIFF_EU_BLACK to { drawDifficultyCircleSprite(density, blackHex, isNight) },
        IMG_DIFF_EU_PARK to { drawParkOvalSprite(density, isNight) },
        IMG_LIFT_UPHILL_CHEVRON to { drawLiftUphillChevronBitmap(density, isNight, isAerial = false) },
        IMG_PEAK_TRIANGLE to { drawPeakTriangleBitmap(density, isNight, isAerial = false) },
        IMG_LODGE_MARKER to { drawLodgeMarkerBitmap(density, isNight, isAerial = false) },
        IMG_LIFTS_ARROWS_AERIAL to { drawLiftUphillChevronBitmap(density, isNight = false, isAerial = true) },
        IMG_PEAK_TRIANGLE_AERIAL to { drawPeakTriangleBitmap(density, isNight = false, isAerial = true) },
        IMG_LODGE_MARKER_AERIAL to { drawLodgeMarkerBitmap(density, isNight = false, isAerial = true) },
        IMG_RUN_ATTR_GLADE to { drawRunAttrGladeBitmap(density, isNight, isAerial) },
        IMG_RUN_ATTR_MOGUL to { drawRunAttrMogulBitmap(density, isNight, isAerial) },
        IMG_RUN_ATTR_LIT to { drawRunAttrLitBitmap(density, isNight, isAerial) },
        IMG_PATTERN_GLADE to { drawPatternGladeBitmap(density, isNight, isAerial) },
        IMG_PATTERN_MOGUL to { drawPatternMogulBitmap(density, isNight, isAerial) },
        IMG_CLOSED_BADGE to { drawClosedPillBadgeBitmap(density) },
        IMG_AVOIDED_BADGE to { drawAvoidedPillBadgeBitmap(density, lightingMode) },
        IMG_ROUTE_CHEVRON to { drawRouteChevronBitmap(density, lightingMode) },
        IMG_DEST_PIN to { drawDestPinBitmap(context, density, lightingMode) },
        IMG_ORIGIN_PUCK to { drawOriginPuckBitmap(density, lightingMode) },
        IMG_ORIGIN_PUCK_DIR to { drawOriginPuckDirBitmap(density, lightingMode) },
        IMG_BREADCRUMB_BEAD to { drawBreadcrumbBeadBitmap(density, lightingMode) }
    )
    for ((id, cat) in PLATED_POI_SPRITE_IDS) {
        map[id] = { drawPlatedPoiBitmap(context, density, cat, lightingMode) }
    }
    return map
}

private val BASE_RUNS_LABELS_FILTER: Expression = Expression.any(
    Expression.neq(
        Expression.coalesce(Expression.get("piste_ref"), Expression.literal("")),
        Expression.literal("")
    ),
    Expression.all(
        Expression.neq(
            Expression.coalesce(Expression.get("name"), Expression.literal("")),
            Expression.literal("")
        ),
        Expression.neq(
            Expression.slice(
                Expression.coalesce(Expression.get("name"), Expression.literal("")),
                Expression.literal(0),
                Expression.literal(4)
            ),
            Expression.literal("Run ")
        )
    )
)

private val BASE_LIFTS_LABELS_FILTER: Expression = Expression.all(
    Expression.neq(
        Expression.coalesce(Expression.get("name"), Expression.literal("")),
        Expression.literal("")
    ),
    Expression.neq(
        Expression.slice(
            Expression.coalesce(Expression.get("name"), Expression.literal("")),
            Expression.literal(0),
            Expression.literal(5)
        ),
        Expression.literal("Lift ")
    )
)

private fun alpenglowHexFor(lightingMode: MapLightingMode): String = when (lightingMode) {
    MapLightingMode.DAYLIGHT -> "#B81D52"
    MapLightingMode.FLAT_LIGHT, MapLightingMode.AERIAL -> "#E5457B"
}

private fun casingHexFor(lightingMode: MapLightingMode): String = when (lightingMode) {
    MapLightingMode.DAYLIGHT -> "#FFFFFF"
    MapLightingMode.FLAT_LIGHT, MapLightingMode.AERIAL -> "#0B1017"
}

private fun collarHexFor(lightingMode: MapLightingMode): String = when (lightingMode) {
    MapLightingMode.DAYLIGHT, MapLightingMode.AERIAL -> "#FFFFFF"
    MapLightingMode.FLAT_LIGHT -> "#0B1017"
}

private fun altRouteLineHexFor(lightingMode: MapLightingMode): String = when (lightingMode) {
    MapLightingMode.DAYLIGHT -> "#7B6674"
    MapLightingMode.FLAT_LIGHT -> "#9E8898"
    MapLightingMode.AERIAL -> "#C4B0BE"
}

private fun activeLiftCoreHexFor(lightingMode: MapLightingMode): String = when (lightingMode) {
    MapLightingMode.DAYLIGHT -> "#4A5968"
    MapLightingMode.FLAT_LIGHT -> "#A8C4E0"
    MapLightingMode.AERIAL -> "#334155"
}

private fun activeLiftLabelHexFor(lightingMode: MapLightingMode): String = when (lightingMode) {
    MapLightingMode.DAYLIGHT -> "#9E1444"
    MapLightingMode.FLAT_LIGHT, MapLightingMode.AERIAL -> "#FFA3C2"
}

private fun breadcrumbTealHexFor(lightingMode: MapLightingMode): String = when (lightingMode) {
    MapLightingMode.DAYLIGHT -> "#006D75"
    MapLightingMode.FLAT_LIGHT -> "#1ED4D8"
    MapLightingMode.AERIAL -> "#2CE6D8"
}

private fun breadcrumbHaloHexFor(lightingMode: MapLightingMode): String = when (lightingMode) {
    MapLightingMode.DAYLIGHT -> "#FFFFFF"
    MapLightingMode.FLAT_LIGHT, MapLightingMode.AERIAL -> "#0B1017"
}

private fun breadcrumbCasingOpacityMultiplier(lightingMode: MapLightingMode): Float = when (lightingMode) {
    MapLightingMode.DAYLIGHT -> 0.72f
    MapLightingMode.FLAT_LIGHT -> 0.85f
    MapLightingMode.AERIAL -> 0.90f
}

private fun buildRouteDifficultyColorExpression(
    lightingMode: MapLightingMode,
    gradingSystem: GradingSystem
): Expression {
    val green: String
    val blue: String
    val red: String
    val black: String
    val park: String
    val walk: String
    when (lightingMode) {
        MapLightingMode.DAYLIGHT -> {
            green = "#15844A"
            blue = "#0E63E5"
            red = if (gradingSystem == GradingSystem.EU) "#D92626" else "#0E63E5"
            black = "#18202A"
            park = "#E86A17"
            walk = "#64748B"
        }
        MapLightingMode.FLAT_LIGHT -> {
            green = "#31C274"
            blue = "#4E9AFF"
            red = if (gradingSystem == GradingSystem.EU) "#F25A5A" else "#4E9AFF"
            black = "#F1F5F9"
            park = "#E86A17"
            walk = "#94A3B8"
        }
        MapLightingMode.AERIAL -> {
            green = "#2EE07D"
            blue = "#3B82F6"
            red = if (gradingSystem == GradingSystem.EU) "#FF4D4D" else "#3B82F6"
            black = "#141B24"
            park = "#FF8533"
            walk = "#CBD5E1"
        }
    }
    return Expression.match(
        Expression.get("difficulty"),
        Expression.color(AndroidColor.parseColor(blue)),
        Expression.stop("green", Expression.color(AndroidColor.parseColor(green))),
        Expression.stop("blue", Expression.color(AndroidColor.parseColor(blue))),
        Expression.stop("red", Expression.color(AndroidColor.parseColor(red))),
        Expression.stop("black", Expression.color(AndroidColor.parseColor(black))),
        Expression.stop("double_black", Expression.color(AndroidColor.parseColor(black))),
        Expression.stop("snow_park", Expression.color(AndroidColor.parseColor(park))),
        Expression.stop("walk", Expression.color(AndroidColor.parseColor(walk)))
    )
}

private fun buildRouteLabelColorExpression(
    lightingMode: MapLightingMode,
    gradingSystem: GradingSystem
): Expression {
    val green: String
    val blue: String
    val red: String
    val black: String
    val park: String
    when (lightingMode) {
        MapLightingMode.DAYLIGHT -> {
            green = "#15844A"
            blue = "#0E63E5"
            red = if (gradingSystem == GradingSystem.EU) "#D92626" else "#0E63E5"
            black = "#18202A"
            park = "#E86A17"
        }
        MapLightingMode.FLAT_LIGHT -> {
            green = "#31C274"
            blue = "#4E9AFF"
            red = if (gradingSystem == GradingSystem.EU) "#F25A5A" else "#4E9AFF"
            black = "#F1F5F9"
            park = "#E86A17"
        }
        MapLightingMode.AERIAL -> {
            green = "#2EE07D"
            blue = "#60A5FA"
            red = if (gradingSystem == GradingSystem.EU) "#FF6B6B" else "#60A5FA"
            black = "#F8FAFC"
            park = "#FF8533"
        }
    }
    val liftColor = Expression.color(AndroidColor.parseColor(activeLiftLabelHexFor(lightingMode)))
    val runColor = Expression.match(
        Expression.get("difficulty"),
        Expression.color(AndroidColor.parseColor(blue)),
        Expression.stop("green", Expression.color(AndroidColor.parseColor(green))),
        Expression.stop("blue", Expression.color(AndroidColor.parseColor(blue))),
        Expression.stop("red", Expression.color(AndroidColor.parseColor(red))),
        Expression.stop("black", Expression.color(AndroidColor.parseColor(black))),
        Expression.stop("double_black", Expression.color(AndroidColor.parseColor(black))),
        Expression.stop("snow_park", Expression.color(AndroidColor.parseColor(park)))
    )
    return Expression.switchCase(
        Expression.eq(Expression.get("leg_kind"), Expression.literal("lift")),
        liftColor,
        runColor
    )
}

private fun buildR3WashWidthExpression(lightingMode: MapLightingMode): Expression {
    val baseW = if (lightingMode == MapLightingMode.DAYLIGHT) 14.5f else 15.0f
    return Expression.interpolate(
        Expression.linear(),
        Expression.zoom(),
        Expression.stop(11.5f, baseW * 0.78f),
        Expression.stop(14.0f, baseW),
        Expression.stop(16.0f, baseW * 1.15f)
    )
}

private fun ensureOverlayLayers(
    style: Style,
    context: Context,
    lightingMode: MapLightingMode,
    gradingSystem: GradingSystem,
    showDifficultyOnRoute: Boolean
) {
    val density = context.resources.displayMetrics.density
    for ((id, makeBmp) in styleSpriteBuilders(context, density, lightingMode)) {
        if (style.getImage(id) == null) {
            style.addImage(id, makeBmp())
        }
    }

    if (style.getSource(SRC_BREADCRUMBS) == null) {
        style.addSource(GeoJsonSource(SRC_BREADCRUMBS, FeatureCollection.fromFeatures(emptyArray())))
    }
    if (style.getSource(SRC_CLOSED_EDGES) == null) {
        style.addSource(GeoJsonSource(SRC_CLOSED_EDGES, FeatureCollection.fromFeatures(emptyArray())))
    }
    if (style.getSource(SRC_AVOIDED_EDGES) == null) {
        style.addSource(GeoJsonSource(SRC_AVOIDED_EDGES, FeatureCollection.fromFeatures(emptyArray())))
    }
    if (style.getSource(SRC_ALT_ROUTES) == null) {
        style.addSource(GeoJsonSource(SRC_ALT_ROUTES, FeatureCollection.fromFeatures(emptyArray())))
    }
    if (style.getSource(SRC_ACTIVE_ROUTE) == null) {
        style.addSource(GeoJsonSource(SRC_ACTIVE_ROUTE, FeatureCollection.fromFeatures(emptyArray())))
    }
    if (style.getSource(SRC_ROUTE_PINS) == null) {
        style.addSource(GeoJsonSource(SRC_ROUTE_PINS, FeatureCollection.fromFeatures(emptyArray())))
    }

    var underLabelAnchorId: String? = listOf(
        "lifts-arrows",
        "lifts-surface",
        "lifts",
        "lifts-gondola",
        "runs-double-black-dash",
        "runs-stroke",
        "contours",
        LAYER_WORLD_ROADS
    ).firstOrNull {
        style.getLayer(it) != null
    }
    val firstLabelLayerId: String? = listOf(
        "runs-gladed-icons",
        "runs-moguls-icons",
        "runs-lit-icons",
        "pois-utility-icons",
        "bowls-labels",
        "runs-badges",
        "runs-labels",
        "lifts-labels",
        "pois-secondary-labels",
        "pois-labels",
        "peaks-labels",
        LAYER_WORLD_WATER_LABELS
    ).firstOrNull {
        style.getLayer(it) != null
    }

    fun addUnderLabelLayer(layer: Layer) {
        if (style.getLayer(layer.id) != null) {
            underLabelAnchorId = layer.id
            return
        }
        val prev = underLabelAnchorId
        when {
            prev != null && style.getLayer(prev) != null -> style.addLayerAbove(layer, prev)
            firstLabelLayerId != null && style.getLayer(firstLabelLayerId) != null ->
                style.addLayerBelow(layer, firstLabelLayerId)
            else -> style.addLayer(layer)
        }
        underLabelAnchorId = layer.id
    }

    var aboveLabelAnchorId: String? = listOf(
        "peaks-labels",
        "pois-labels",
        "pois-secondary-labels",
        "lifts-labels",
        "runs-labels",
        "bowls-labels",
        LAYER_WORLD_PLACE_LABELS
    ).firstOrNull { style.getLayer(it) != null }

    fun addAboveLabelLayer(layer: Layer) {
        if (style.getLayer(layer.id) != null) {
            aboveLabelAnchorId = layer.id
            return
        }
        val prev = aboveLabelAnchorId ?: underLabelAnchorId
        if (prev != null && style.getLayer(prev) != null) {
            style.addLayerAbove(layer, prev)
        } else {
            style.addLayer(layer)
        }
        aboveLabelAnchorId = layer.id
    }

    val isDarkOverlay = lightingMode != MapLightingMode.DAYLIGHT
    val alpenglowHex = alpenglowHexFor(lightingMode)
    val casingHex = casingHexFor(lightingMode)
    val collarHex = collarHexFor(lightingMode)
    val isDaylight = lightingMode == MapLightingMode.DAYLIGHT
    val isAerial = lightingMode == MapLightingMode.AERIAL
    val breadcrumbCasingMul = breadcrumbCasingOpacityMultiplier(lightingMode)

    // 0. Daily location breadcrumbs (strictly above lifts-arrows / runs-stroke, below closed/avoid/route/labels)
    addUnderLabelLayer(
        LineLayer(LAYER_BREADCRUMBS_CASING, SRC_BREADCRUMBS).withProperties(
            PropertyFactory.visibility(Property.NONE),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            PropertyFactory.lineColor(AndroidColor.parseColor(breadcrumbHaloHexFor(lightingMode))),
            PropertyFactory.lineWidth(
                Expression.interpolate(
                    Expression.linear(),
                    Expression.zoom(),
                    Expression.stop(11f, 2.8f),
                    Expression.stop(13f, 3.4f),
                    Expression.stop(15f, 4.2f),
                    Expression.stop(17f, 5.0f)
                )
            ),
            PropertyFactory.lineOpacity(
                Expression.product(
                    Expression.coalesce(Expression.get("thread_opacity"), Expression.literal(0.55f)),
                    Expression.literal(breadcrumbCasingMul)
                )
            )
        )
    )
    addUnderLabelLayer(
        LineLayer(LAYER_BREADCRUMBS_THREAD, SRC_BREADCRUMBS).withProperties(
            PropertyFactory.visibility(Property.NONE),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            PropertyFactory.lineColor(AndroidColor.parseColor(breadcrumbTealHexFor(lightingMode))),
            PropertyFactory.lineWidth(
                Expression.interpolate(
                    Expression.linear(),
                    Expression.zoom(),
                    Expression.stop(11f, 1.2f),
                    Expression.stop(13f, 1.6f),
                    Expression.stop(15f, 2.0f),
                    Expression.stop(17f, 2.5f)
                )
            ),
            PropertyFactory.lineOpacity(
                Expression.coalesce(Expression.get("thread_opacity"), Expression.literal(0.55f))
            )
        )
    )
    addUnderLabelLayer(
        SymbolLayer(LAYER_BREADCRUMBS_BEADS, SRC_BREADCRUMBS).withProperties(
            PropertyFactory.visibility(Property.NONE),
            PropertyFactory.iconImage(IMG_BREADCRUMB_BEAD),
            PropertyFactory.symbolPlacement(Property.SYMBOL_PLACEMENT_LINE),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
            PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_VIEWPORT),
            PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
            PropertyFactory.iconSize(
                Expression.interpolate(
                    Expression.linear(),
                    Expression.zoom(),
                    Expression.stop(11f, 0.54f),
                    Expression.stop(13f, 0.70f),
                    Expression.stop(15f, 0.86f),
                    Expression.stop(17f, 1.00f)
                )
            ),
            PropertyFactory.symbolSpacing(
                Expression.interpolate(
                    Expression.linear(),
                    Expression.zoom(),
                    Expression.stop(11f, 10f),
                    Expression.stop(13f, 13f),
                    Expression.stop(15f, 16f),
                    Expression.stop(17f, 20f)
                )
            ),
            PropertyFactory.iconOpacity(
                Expression.coalesce(Expression.get("recency_opacity"), Expression.literal(1.0f))
            )
        )
    )

    // 1. Live closed edges line layers (below bowls-labels)
    addUnderLabelLayer(
        LineLayer(LAYER_CLOSED_BACKING, SRC_CLOSED_EDGES).withProperties(
            PropertyFactory.lineWidth(10f),
            PropertyFactory.lineColor(AndroidColor.parseColor("#111821")),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        ).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString")))
    )
    addUnderLabelLayer(
        LineLayer(LAYER_CLOSED_HATCH, SRC_CLOSED_EDGES).withProperties(
            PropertyFactory.lineWidth(5.5f),
            PropertyFactory.lineColor(AndroidColor.parseColor(if (isDarkOverlay) "#F25A5A" else "#D92626")),
            PropertyFactory.lineDasharray(arrayOf(1.8f, 1.4f)),
            PropertyFactory.lineCap(Property.LINE_CAP_BUTT),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        ).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString")))
    )

    // 1b. Session avoided edges line layers (Style A: Slate Ink backing + chalk/slate dashed hatch, below bowls-labels)
    addUnderLabelLayer(
        LineLayer(LAYER_AVOIDED_BACKING, SRC_AVOIDED_EDGES).withProperties(
            PropertyFactory.lineWidth(8f),
            PropertyFactory.lineColor(AndroidColor.parseColor(if (isDarkOverlay) "#0B1017" else "#111821")),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        ).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString")))
    )
    addUnderLabelLayer(
        LineLayer(LAYER_AVOIDED_HATCH, SRC_AVOIDED_EDGES).withProperties(
            PropertyFactory.lineWidth(4.5f),
            PropertyFactory.lineColor(AndroidColor.parseColor(if (isDarkOverlay) "#94A3B8" else "#E8EEF3")),
            PropertyFactory.lineDasharray(arrayOf(1.4f, 1.4f)),
            PropertyFactory.lineCap(Property.LINE_CAP_BUTT),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        ).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString")))
    )

    // 2. Alternate (unselected) candidate routes: casing + solid plum-slate line (below bowls-labels)
    addUnderLabelLayer(
        LineLayer(LAYER_ALT_ROUTES_CASING, SRC_ALT_ROUTES).withProperties(
            PropertyFactory.lineWidth(7.2f),
            PropertyFactory.lineColor(AndroidColor.parseColor(casingHex)),
            PropertyFactory.lineOpacity(if (isDaylight) 0.78f else 0.80f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        )
    )
    addUnderLabelLayer(
        LineLayer(LAYER_ALT_ROUTES, SRC_ALT_ROUTES).withProperties(
            PropertyFactory.lineWidth(4.2f),
            PropertyFactory.lineColor(AndroidColor.parseColor(altRouteLineHexFor(lightingMode))),
            PropertyFactory.lineOpacity(0.78f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        )
    )

    // 3. Active selected route R3/R0 polylines + chevrons (strictly below bowls-labels)
    addUnderLabelLayer(
        LineLayer(LAYER_ACTIVE_WASH, SRC_ACTIVE_ROUTE).withProperties(
            PropertyFactory.visibility(if (showDifficultyOnRoute) Property.VISIBLE else Property.NONE),
            PropertyFactory.lineWidth(buildR3WashWidthExpression(lightingMode)),
            PropertyFactory.lineColor(AndroidColor.parseColor(alpenglowHex)),
            PropertyFactory.lineOpacity(
                when (lightingMode) {
                    MapLightingMode.DAYLIGHT -> 0.34f
                    MapLightingMode.FLAT_LIGHT -> 0.42f
                    MapLightingMode.AERIAL -> 0.50f
                }
            ),
            PropertyFactory.lineBlur(0.0f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        ).withFilter(Expression.eq(Expression.get("feature_role"), Expression.literal("spine")))
    )
    addUnderLabelLayer(
        LineLayer(LAYER_ACTIVE_COLLAR, SRC_ACTIVE_ROUTE).withProperties(
            PropertyFactory.visibility(if (showDifficultyOnRoute) Property.VISIBLE else Property.NONE),
            PropertyFactory.lineWidth(if (isDaylight) 6.8f else 7.2f),
            PropertyFactory.lineColor(AndroidColor.parseColor(collarHex)),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        ).withFilter(Expression.eq(Expression.get("feature_role"), Expression.literal("spine")))
    )
    addUnderLabelLayer(
        LineLayer(LAYER_ACTIVE_CASING, SRC_ACTIVE_ROUTE).withProperties(
            PropertyFactory.visibility(if (showDifficultyOnRoute) Property.NONE else Property.VISIBLE),
            PropertyFactory.lineWidth(11.0f),
            PropertyFactory.lineColor(AndroidColor.parseColor(casingHex)),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        ).withFilter(Expression.eq(Expression.get("feature_role"), Expression.literal("spine")))
    )
    addUnderLabelLayer(
        LineLayer(LAYER_ACTIVE_CORE, SRC_ACTIVE_ROUTE).withProperties(
            PropertyFactory.lineWidth(if (showDifficultyOnRoute) 4.4f else 6.5f),
            PropertyFactory.lineColor(
                if (showDifficultyOnRoute) {
                    buildRouteDifficultyColorExpression(lightingMode, gradingSystem)
                } else {
                    Expression.color(AndroidColor.parseColor(alpenglowHex))
                }
            ),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        ).withFilter(
            Expression.all(
                Expression.eq(
                    Expression.get("feature_role"),
                    Expression.literal(if (showDifficultyOnRoute) "segment" else "spine")
                ),
                Expression.eq(Expression.get("leg_kind"), Expression.literal("ski"))
            )
        )
    )
    addUnderLabelLayer(
        LineLayer(LAYER_ACTIVE_DOUBLE_BLACK_DASH, SRC_ACTIVE_ROUTE).withProperties(
            PropertyFactory.visibility(if (showDifficultyOnRoute) Property.VISIBLE else Property.NONE),
            PropertyFactory.lineWidth(1.4f),
            PropertyFactory.lineColor(AndroidColor.parseColor(if (lightingMode == MapLightingMode.FLAT_LIGHT) "#0B1017" else "#FFFFFF")),
            PropertyFactory.lineDasharray(arrayOf(2.0f, 2.5f)),
            PropertyFactory.lineCap(Property.LINE_CAP_BUTT),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        ).withFilter(
            Expression.all(
                Expression.eq(Expression.get("feature_role"), Expression.literal("segment")),
                Expression.eq(Expression.get("leg_kind"), Expression.literal("ski")),
                Expression.eq(Expression.get("difficulty"), Expression.literal("double_black"))
            )
        )
    )
    addUnderLabelLayer(
        LineLayer(LAYER_ACTIVE_LIFT_CASING, SRC_ACTIVE_ROUTE).withProperties(
            PropertyFactory.visibility(if (showDifficultyOnRoute) Property.NONE else Property.VISIBLE),
            PropertyFactory.lineWidth(7.5f),
            PropertyFactory.lineColor(AndroidColor.parseColor(alpenglowHex)),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        ).withFilter(
            Expression.all(
                Expression.eq(Expression.get("feature_role"), Expression.literal("segment")),
                Expression.eq(Expression.get("leg_kind"), Expression.literal("lift"))
            )
        )
    )
    addUnderLabelLayer(
        LineLayer(LAYER_ACTIVE_LIFT_CORE, SRC_ACTIVE_ROUTE).withProperties(
            PropertyFactory.lineWidth(if (showDifficultyOnRoute) 3.2f else 3.5f),
            PropertyFactory.lineColor(
                AndroidColor.parseColor(
                    if (showDifficultyOnRoute) activeLiftCoreHexFor(lightingMode) else casingHex
                )
            ),
            PropertyFactory.lineDasharray(if (showDifficultyOnRoute) arrayOf(2.2f, 1.8f) else arrayOf(2.0f, 1.6f)),
            PropertyFactory.lineCap(Property.LINE_CAP_BUTT),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        ).withFilter(
            Expression.all(
                Expression.eq(Expression.get("feature_role"), Expression.literal("segment")),
                Expression.eq(Expression.get("leg_kind"), Expression.literal("lift"))
            )
        )
    )
    addUnderLabelLayer(
        SymbolLayer(LAYER_ACTIVE_CHEVRONS, SRC_ACTIVE_ROUTE).withProperties(
            PropertyFactory.iconImage(IMG_ROUTE_CHEVRON),
            PropertyFactory.symbolPlacement(Property.SYMBOL_PLACEMENT_LINE),
            PropertyFactory.symbolSpacing(64f),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
            PropertyFactory.iconKeepUpright(false),
            PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP)
        ).withFilter(
            if (showDifficultyOnRoute) {
                Expression.eq(Expression.get("feature_role"), Expression.literal("spine"))
            } else {
                Expression.all(
                    Expression.eq(Expression.get("feature_role"), Expression.literal("spine")),
                    Expression.eq(Expression.get("leg_kind"), Expression.literal("ski"))
                )
            }
        )
    )

    // 3b. L1 Active route priority labels: strictly above pois-labels and below peaks-labels
    if (style.getLayer(LAYER_ACTIVE_LABELS) == null) {
        val activeLabelsLayer = SymbolLayer(LAYER_ACTIVE_LABELS, SRC_ACTIVE_ROUTE).withProperties(
            PropertyFactory.symbolPlacement(Property.SYMBOL_PLACEMENT_LINE),
            PropertyFactory.symbolSpacing(220f),
            PropertyFactory.symbolSortKey(Expression.get("step_priority")),
            PropertyFactory.textField(Expression.get("label")),
            PropertyFactory.textFont(arrayOf("Roboto Bold")),
            PropertyFactory.textSize(
                Expression.interpolate(
                    Expression.linear(),
                    Expression.zoom(),
                    Expression.stop(11.5f, 11.5f),
                    Expression.stop(13.5f, 13.0f),
                    Expression.stop(15.5f, 15.0f)
                )
            ),
            PropertyFactory.textMaxAngle(42f),
            PropertyFactory.textPadding(6f),
            PropertyFactory.textOffset(
                Expression.match(
                    Expression.get("leg_kind"),
                    Expression.literal(arrayOf<Any>(0f, 0f)),
                    Expression.stop("lift", Expression.literal(arrayOf<Any>(0f, -1.35f)))
                )
            ),
            PropertyFactory.textColor(buildRouteLabelColorExpression(lightingMode, gradingSystem)),
            PropertyFactory.textHaloColor(AndroidColor.parseColor(casingHex)),
            PropertyFactory.textHaloWidth(if (isAerial) 2.8f else 2.4f),
            PropertyFactory.textHaloBlur(if (isAerial) 0.35f else 0.0f)
        ).withFilter(Expression.eq(Expression.get("feature_role"), Expression.literal("route_label_line")))

        when {
            style.getLayer("peaks-labels") != null -> style.addLayerBelow(activeLabelsLayer, "peaks-labels")
            style.getLayer("pois-labels") != null -> style.addLayerAbove(activeLabelsLayer, "pois-labels")
            else -> addAboveLabelLayer(activeLabelsLayer)
        }
    }

    // 4. CLOSED / AVOIDED pill badges, directional origin cone/arrow & origin/destination pins ALWAYS render above peaks-labels
    addAboveLabelLayer(
        SymbolLayer(LAYER_CLOSED_BADGE, SRC_CLOSED_EDGES).withProperties(
            PropertyFactory.iconImage(IMG_CLOSED_BADGE),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true)
        ).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("Point")))
    )
    addAboveLabelLayer(
        SymbolLayer(LAYER_AVOIDED_BADGE, SRC_AVOIDED_EDGES).withProperties(
            PropertyFactory.iconImage(IMG_AVOIDED_BADGE),
            PropertyFactory.iconAllowOverlap(false),
            PropertyFactory.iconIgnorePlacement(false)
        ).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("Point")))
    )
    addAboveLabelLayer(
        SymbolLayer(LAYER_ORIGIN_PUCK_DIR, SRC_ROUTE_PINS).withProperties(
            PropertyFactory.iconImage(IMG_ORIGIN_PUCK_DIR),
            PropertyFactory.iconAnchor(Property.ICON_ANCHOR_CENTER),
            PropertyFactory.iconRotate(Expression.get("bearing")),
            PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true)
        ).withFilter(Expression.eq(Expression.get("kind"), Expression.literal("origin_dir")))
    )
    addAboveLabelLayer(
        SymbolLayer(LAYER_ROUTE_PINS, SRC_ROUTE_PINS).withProperties(
            PropertyFactory.iconImage(
                Expression.match(
                    Expression.get("kind"),
                    Expression.literal(IMG_DEST_PIN),
                    Expression.stop("origin", IMG_ORIGIN_PUCK),
                    Expression.stop("dest", IMG_DEST_PIN)
                )
            ),
            PropertyFactory.iconAnchor(
                Expression.match(
                    Expression.get("kind"),
                    Expression.literal(Property.ICON_ANCHOR_BOTTOM),
                    Expression.stop("origin", Property.ICON_ANCHOR_CENTER),
                    Expression.stop("dest", Property.ICON_ANCHOR_BOTTOM)
                )
            ),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(false)
        ).withFilter(Expression.neq(Expression.get("kind"), Expression.literal("origin_dir")))
    )
}

private fun applyOverlayThemeColors(
    style: Style,
    context: Context,
    lightingMode: MapLightingMode,
    gradingSystem: GradingSystem,
    showDifficultyOnRoute: Boolean,
    updateSprites: Boolean = true
) {
    val density = context.resources.displayMetrics.density
    val isDarkOverlay = lightingMode != MapLightingMode.DAYLIGHT
    val isDaylight = lightingMode == MapLightingMode.DAYLIGHT
    val isAerial = lightingMode == MapLightingMode.AERIAL
    val alpenglowHex = alpenglowHexFor(lightingMode)
    val casingHex = casingHexFor(lightingMode)
    val collarHex = collarHexFor(lightingMode)

    if (updateSprites) {
        applyCartographySprites(style, context, density, lightingMode)
        style.addImage(IMG_AVOIDED_BADGE, drawAvoidedPillBadgeBitmap(density, lightingMode))
        style.addImage(IMG_ROUTE_CHEVRON, drawRouteChevronBitmap(density, lightingMode))
        style.addImage(IMG_DEST_PIN, drawDestPinBitmap(context, density, lightingMode))
        style.addImage(IMG_ORIGIN_PUCK, drawOriginPuckBitmap(density, lightingMode))
        style.addImage(IMG_ORIGIN_PUCK_DIR, drawOriginPuckDirBitmap(density, lightingMode))
        style.addImage(IMG_BREADCRUMB_BEAD, drawBreadcrumbBeadBitmap(density, lightingMode))
    }

    style.getLayerAs<LineLayer>(LAYER_BREADCRUMBS_CASING)?.setProperties(
        PropertyFactory.lineColor(AndroidColor.parseColor(breadcrumbHaloHexFor(lightingMode)))
    )
    style.getLayerAs<LineLayer>(LAYER_BREADCRUMBS_THREAD)?.setProperties(
        PropertyFactory.lineColor(AndroidColor.parseColor(breadcrumbTealHexFor(lightingMode)))
    )

    style.getLayerAs<LineLayer>(LAYER_CLOSED_HATCH)?.setProperties(
        PropertyFactory.lineColor(AndroidColor.parseColor(if (isDarkOverlay) "#F25A5A" else "#D92626"))
    )
    style.getLayerAs<LineLayer>(LAYER_AVOIDED_BACKING)?.setProperties(
        PropertyFactory.lineColor(AndroidColor.parseColor(if (isDarkOverlay) "#0B1017" else "#111821"))
    )
    style.getLayerAs<LineLayer>(LAYER_AVOIDED_HATCH)?.setProperties(
        PropertyFactory.lineColor(AndroidColor.parseColor(if (isDarkOverlay) "#94A3B8" else "#E8EEF3"))
    )
    style.getLayerAs<LineLayer>(LAYER_ALT_ROUTES_CASING)?.setProperties(
        PropertyFactory.lineColor(AndroidColor.parseColor(casingHex)),
        PropertyFactory.lineOpacity(if (isDaylight) 0.78f else 0.80f)
    )
    style.getLayerAs<LineLayer>(LAYER_ALT_ROUTES)?.setProperties(
        PropertyFactory.lineColor(AndroidColor.parseColor(altRouteLineHexFor(lightingMode))),
        PropertyFactory.lineOpacity(0.78f)
    )
    style.getLayerAs<LineLayer>(LAYER_ACTIVE_WASH)?.setProperties(
        PropertyFactory.visibility(if (showDifficultyOnRoute) Property.VISIBLE else Property.NONE),
        PropertyFactory.lineWidth(buildR3WashWidthExpression(lightingMode)),
        PropertyFactory.lineColor(AndroidColor.parseColor(alpenglowHex)),
        PropertyFactory.lineOpacity(
            when (lightingMode) {
                MapLightingMode.DAYLIGHT -> 0.34f
                MapLightingMode.FLAT_LIGHT -> 0.42f
                MapLightingMode.AERIAL -> 0.50f
            }
        )
    )
    style.getLayerAs<LineLayer>(LAYER_ACTIVE_COLLAR)?.setProperties(
        PropertyFactory.visibility(if (showDifficultyOnRoute) Property.VISIBLE else Property.NONE),
        PropertyFactory.lineWidth(if (isDaylight) 6.8f else 7.2f),
        PropertyFactory.lineColor(AndroidColor.parseColor(collarHex))
    )
    style.getLayerAs<LineLayer>(LAYER_ACTIVE_CASING)?.setProperties(
        PropertyFactory.visibility(if (showDifficultyOnRoute) Property.NONE else Property.VISIBLE),
        PropertyFactory.lineColor(AndroidColor.parseColor(casingHex))
    )
    style.getLayerAs<LineLayer>(LAYER_ACTIVE_CORE)?.let { coreLayer ->
        coreLayer.setFilter(
            Expression.all(
                Expression.eq(
                    Expression.get("feature_role"),
                    Expression.literal(if (showDifficultyOnRoute) "segment" else "spine")
                ),
                Expression.eq(Expression.get("leg_kind"), Expression.literal("ski"))
            )
        )
        coreLayer.setProperties(
            PropertyFactory.lineWidth(if (showDifficultyOnRoute) 4.4f else 6.5f),
            PropertyFactory.lineColor(
                if (showDifficultyOnRoute) {
                    buildRouteDifficultyColorExpression(lightingMode, gradingSystem)
                } else {
                    Expression.color(AndroidColor.parseColor(alpenglowHex))
                }
            )
        )
    }
    style.getLayerAs<LineLayer>(LAYER_ACTIVE_DOUBLE_BLACK_DASH)?.setProperties(
        PropertyFactory.visibility(if (showDifficultyOnRoute) Property.VISIBLE else Property.NONE),
        PropertyFactory.lineColor(AndroidColor.parseColor(if (lightingMode == MapLightingMode.FLAT_LIGHT) "#0B1017" else "#FFFFFF"))
    )
    style.getLayerAs<LineLayer>(LAYER_ACTIVE_LIFT_CASING)?.setProperties(
        PropertyFactory.visibility(if (showDifficultyOnRoute) Property.NONE else Property.VISIBLE),
        PropertyFactory.lineColor(AndroidColor.parseColor(alpenglowHex))
    )
    style.getLayerAs<LineLayer>(LAYER_ACTIVE_LIFT_CORE)?.setProperties(
        PropertyFactory.lineWidth(if (showDifficultyOnRoute) 3.2f else 3.5f),
        PropertyFactory.lineColor(
            AndroidColor.parseColor(
                if (showDifficultyOnRoute) activeLiftCoreHexFor(lightingMode) else casingHex
            )
        ),
        PropertyFactory.lineDasharray(if (showDifficultyOnRoute) arrayOf(2.2f, 1.8f) else arrayOf(2.0f, 1.6f))
    )
    style.getLayerAs<SymbolLayer>(LAYER_ACTIVE_CHEVRONS)?.setFilter(
        if (showDifficultyOnRoute) {
            Expression.eq(Expression.get("feature_role"), Expression.literal("spine"))
        } else {
            Expression.all(
                Expression.eq(Expression.get("feature_role"), Expression.literal("spine")),
                Expression.eq(Expression.get("leg_kind"), Expression.literal("ski"))
            )
        }
    )
    style.getLayerAs<SymbolLayer>(LAYER_ACTIVE_LABELS)?.setProperties(
        PropertyFactory.textColor(buildRouteLabelColorExpression(lightingMode, gradingSystem)),
        PropertyFactory.textHaloColor(AndroidColor.parseColor(casingHex)),
        PropertyFactory.textHaloWidth(if (isAerial) 2.8f else 2.4f),
        PropertyFactory.textHaloBlur(if (isAerial) 0.35f else 0.0f)
    )
}

private fun buildEntityFloatMatchOrLiteral(
    defaultVal: Float,
    entries: List<Pair<Set<String>, Float>>
): Expression {
    val dedupedStops = LinkedHashMap<String, Float>()
    for ((ids, value) in entries) {
        for (rawId in ids) {
            if (!isSyntheticFocusEntityId(rawId) && rawId !in dedupedStops) {
                dedupedStops[rawId] = value
            }
        }
    }
    if (dedupedStops.isEmpty()) {
        return Expression.literal(defaultVal)
    }
    val stops = dedupedStops.entries.map { (id, v) -> Expression.stop(id, v) }.toTypedArray()
    return Expression.match(
        Expression.coalesce(Expression.get("logical_entity_id"), Expression.literal("")),
        Expression.literal(defaultVal),
        *stops
    )
}

private fun applyRouteFocusToSkiVector(style: Style, key: RouteFocusKey) {
    val activeIds = key.activeEntityIds.filterTo(LinkedHashSet()) { !isSyntheticFocusEntityId(it) }
    val forkIds = key.forkEntityIds.filterTo(LinkedHashSet()) { !isSyntheticFocusEntityId(it) && it !in activeIds }
    val altIds = if (key.isRoutePreview) {
        key.altEntityIds.filterTo(LinkedHashSet()) { !isSyntheticFocusEntityId(it) && it !in activeIds && it !in forkIds }
    } else {
        emptySet()
    }
    val hasActiveRoute = activeIds.isNotEmpty() || altIds.isNotEmpty()
    val isAerial = key.lightingMode == MapLightingMode.AERIAL

    // 1. L1 Label deduplication (activeEntityIds removed from base runs-labels / lifts-labels) + fork symbolSortKey
    style.getLayerAs<SymbolLayer>("runs-labels")?.let { runsLabels ->
        if (activeIds.isNotEmpty()) {
            runsLabels.setFilter(
                Expression.all(
                    BASE_RUNS_LABELS_FILTER,
                    Expression.not(
                        Expression.`in`(
                            Expression.coalesce(Expression.get("logical_entity_id"), Expression.literal("")),
                            Expression.literal(activeIds.toTypedArray())
                        )
                    )
                )
            )
        } else {
            runsLabels.setFilter(BASE_RUNS_LABELS_FILTER)
        }
        val sortKeyExpr = if (forkIds.isNotEmpty()) {
            buildEntityFloatMatchOrLiteral(5.0f, listOf(forkIds to 1.0f))
        } else {
            Expression.literal(0.0f)
        }
        runsLabels.setProperties(PropertyFactory.symbolSortKey(sortKeyExpr))
    }

    style.getLayerAs<SymbolLayer>("lifts-labels")?.let { liftsLabels ->
        if (activeIds.isNotEmpty()) {
            liftsLabels.setFilter(
                Expression.all(
                    BASE_LIFTS_LABELS_FILTER,
                    Expression.not(
                        Expression.`in`(
                            Expression.coalesce(Expression.get("logical_entity_id"), Expression.literal("")),
                            Expression.literal(activeIds.toTypedArray())
                        )
                    )
                )
            )
        } else {
            liftsLabels.setFilter(BASE_LIFTS_LABELS_FILTER)
        }
    }

    style.getLayerAs<SymbolLayer>("runs-badges")?.let { runsBadges ->
        val sortKeyExpr = if (forkIds.isNotEmpty()) {
            buildEntityFloatMatchOrLiteral(5.0f, listOf(forkIds to 1.0f))
        } else {
            Expression.literal(0.0f)
        }
        runsBadges.setProperties(PropertyFactory.symbolSortKey(sortKeyExpr))
    }

    // 2. Q3 (gentle ~55-60%) vs Q1 (100% / baseline) off-route quieting
    val baseLiftCasingOp = when (key.lightingMode) {
        MapLightingMode.DAYLIGHT -> 0.78f
        MapLightingMode.FLAT_LIGHT -> 0.86f
        MapLightingMode.AERIAL -> 0.88f
    }
    val baseLiftSurfaceOp = when (key.lightingMode) {
        MapLightingMode.DAYLIGHT -> 0.68f
        MapLightingMode.FLAT_LIGHT -> 0.72f
        MapLightingMode.AERIAL -> 0.78f
    }
    val baseBowlOutlineOp = when (key.lightingMode) {
        MapLightingMode.DAYLIGHT -> 0.58f
        MapLightingMode.FLAT_LIGHT -> 0.62f
        MapLightingMode.AERIAL -> 0.72f
    }

    if (hasActiveRoute && key.dimOffRouteTrails) {
        val altStrokeStops = if (altIds.isNotEmpty()) listOf(altIds to 0.82f) else emptyList()
        val altHaloStops = if (altIds.isNotEmpty()) listOf(altIds to 0.78f) else emptyList()
        val altLiftStops = if (altIds.isNotEmpty()) listOf(altIds to 0.80f) else emptyList()
        val altLabelStops = if (altIds.isNotEmpty()) listOf(altIds to 0.85f) else emptyList()

        style.getLayerAs<LineLayer>("runs-stroke")?.setProperties(
            PropertyFactory.lineOpacity(
                buildEntityFloatMatchOrLiteral(
                    defaultVal = if (isAerial) 0.58f else 0.56f,
                    entries = listOf(activeIds to 1.0f, forkIds to 0.95f) + altStrokeStops
                )
            )
        )
        style.getLayerAs<LineLayer>("runs-halo")?.setProperties(
            PropertyFactory.lineOpacity(
                buildEntityFloatMatchOrLiteral(
                    defaultVal = if (isAerial) 0.56f else 0.50f,
                    entries = listOf(activeIds to (if (isAerial) 0.94f else 1.0f), forkIds to 0.90f) + altHaloStops
                )
            )
        )
        style.getLayerAs<LineLayer>("runs-double-black-dash")?.setProperties(
            PropertyFactory.lineOpacity(
                buildEntityFloatMatchOrLiteral(
                    defaultVal = if (isAerial) 0.58f else 0.56f,
                    entries = listOf(activeIds to 1.0f, forkIds to 0.95f) + altStrokeStops
                )
            )
        )
        style.getLayerAs<SymbolLayer>("runs-badges")?.setProperties(
            PropertyFactory.iconOpacity(
                buildEntityFloatMatchOrLiteral(
                    defaultVal = 0.55f,
                    entries = listOf(activeIds to 1.0f, forkIds to 0.92f) + altStrokeStops
                )
            )
        )
        style.getLayerAs<SymbolLayer>("runs-labels")?.setProperties(
            PropertyFactory.textOpacity(
                buildEntityFloatMatchOrLiteral(
                    defaultVal = 0.65f,
                    entries = listOf(forkIds to 1.0f) + altLabelStops
                )
            )
        )
        style.getLayerAs<LineLayer>("lifts-casing")?.setProperties(
            PropertyFactory.lineOpacity(
                buildEntityFloatMatchOrLiteral(
                    defaultVal = if (isAerial) 0.58f else 0.55f,
                    entries = listOf(activeIds to baseLiftCasingOp) +
                        if (altIds.isNotEmpty()) listOf(altIds to 0.72f) else emptyList()
                )
            )
        )
        style.getLayerAs<LineLayer>("lifts-gondola")?.setProperties(
            PropertyFactory.lineOpacity(
                buildEntityFloatMatchOrLiteral(
                    defaultVal = if (isAerial) 0.58f else 0.55f,
                    entries = listOf(activeIds to 1.0f) + altLiftStops
                )
            )
        )
        style.getLayerAs<LineLayer>("lifts")?.setProperties(
            PropertyFactory.lineOpacity(
                buildEntityFloatMatchOrLiteral(
                    defaultVal = if (isAerial) 0.58f else 0.55f,
                    entries = listOf(activeIds to 1.0f) + altLiftStops
                )
            )
        )
        style.getLayerAs<LineLayer>("lifts-surface")?.setProperties(
            PropertyFactory.lineOpacity(
                buildEntityFloatMatchOrLiteral(
                    defaultVal = if (isAerial) 0.58f else 0.55f,
                    entries = listOf(activeIds to baseLiftSurfaceOp) +
                        if (altIds.isNotEmpty()) listOf(altIds to 0.65f) else emptyList()
                )
            )
        )
        style.getLayerAs<SymbolLayer>("lifts-arrows")?.setProperties(
            PropertyFactory.iconOpacity(
                buildEntityFloatMatchOrLiteral(
                    defaultVal = if (isAerial) 0.58f else 0.55f,
                    entries = listOf(activeIds to 1.0f) + altLiftStops
                )
            )
        )
        style.getLayerAs<SymbolLayer>("lifts-labels")?.setProperties(
            PropertyFactory.textOpacity(
                buildEntityFloatMatchOrLiteral(
                    defaultVal = 0.65f,
                    entries = altLabelStops
                )
            )
        )
        val baseBowlPatternOp = when (key.lightingMode) {
            MapLightingMode.DAYLIGHT -> 0.50f
            MapLightingMode.FLAT_LIGHT -> 0.55f
            MapLightingMode.AERIAL -> 0.45f
        }
        val bowlPatternOp = buildEntityFloatMatchOrLiteral(
            defaultVal = baseBowlPatternOp * 0.45f,
            entries = listOf(activeIds to baseBowlPatternOp)
        )
        style.getLayerAs<FillLayer>("bowls-gladed-pattern")?.setProperties(PropertyFactory.fillOpacity(bowlPatternOp))
        style.getLayerAs<FillLayer>("bowls-mogul-pattern")?.setProperties(PropertyFactory.fillOpacity(bowlPatternOp))
        style.getLayerAs<LineLayer>("bowls-outline")?.setProperties(
            PropertyFactory.lineOpacity(
                buildEntityFloatMatchOrLiteral(
                    defaultVal = 0.45f,
                    entries = listOf(activeIds to baseBowlOutlineOp)
                )
            )
        )
        style.getLayerAs<LineLayer>("runs-gladed-wash")?.setProperties(
            PropertyFactory.lineOpacity(
                buildEntityFloatMatchOrLiteral(
                    defaultVal = 0.24f,
                    entries = listOf(activeIds to 0.54f, forkIds to 0.45f) +
                        if (altIds.isNotEmpty()) listOf(altIds to 0.42f) else emptyList()
                )
            )
        )
        val baseLitGlowOp = when (key.lightingMode) {
            MapLightingMode.DAYLIGHT -> 0.28f
            MapLightingMode.FLAT_LIGHT -> 0.38f
            MapLightingMode.AERIAL -> 0.34f
        }
        style.getLayerAs<LineLayer>("runs-lit-glow")?.setProperties(
            PropertyFactory.lineOpacity(
                buildEntityFloatMatchOrLiteral(
                    defaultVal = baseLitGlowOp * 0.55f,
                    entries = listOf(activeIds to baseLitGlowOp, forkIds to baseLitGlowOp * 0.90f) +
                        if (altIds.isNotEmpty()) listOf(altIds to baseLitGlowOp * 0.80f) else emptyList()
                )
            )
        )
        val attrIconOpacity = buildEntityFloatMatchOrLiteral(
            defaultVal = 0.52f,
            entries = listOf(activeIds to 1.0f, forkIds to 0.90f) + altStrokeStops
        )
        style.getLayerAs<SymbolLayer>("runs-gladed-icons")?.setProperties(PropertyFactory.iconOpacity(attrIconOpacity))
        style.getLayerAs<SymbolLayer>("runs-moguls-icons")?.setProperties(PropertyFactory.iconOpacity(attrIconOpacity))
        style.getLayerAs<SymbolLayer>("runs-lit-icons")?.setProperties(PropertyFactory.iconOpacity(attrIconOpacity))
    } else {
        style.getLayerAs<LineLayer>("runs-stroke")?.setProperties(PropertyFactory.lineOpacity(1.0f))
        style.getLayerAs<LineLayer>("runs-halo")?.setProperties(
            PropertyFactory.lineOpacity(
                if (isAerial) {
                    Expression.match(
                        Expression.get("difficulty"),
                        Expression.literal(0.94f),
                        Expression.stop("black", 0.92f),
                        Expression.stop("double_black", 0.92f)
                    )
                } else {
                    Expression.literal(1.0f)
                }
            )
        )
        style.getLayerAs<LineLayer>("runs-double-black-dash")?.setProperties(PropertyFactory.lineOpacity(1.0f))
        style.getLayerAs<SymbolLayer>("runs-badges")?.setProperties(PropertyFactory.iconOpacity(1.0f))
        style.getLayerAs<SymbolLayer>("runs-labels")?.setProperties(PropertyFactory.textOpacity(1.0f))
        style.getLayerAs<LineLayer>("lifts-casing")?.setProperties(PropertyFactory.lineOpacity(baseLiftCasingOp))
        style.getLayerAs<LineLayer>("lifts-gondola")?.setProperties(PropertyFactory.lineOpacity(1.0f))
        style.getLayerAs<LineLayer>("lifts")?.setProperties(PropertyFactory.lineOpacity(1.0f))
        style.getLayerAs<LineLayer>("lifts-surface")?.setProperties(PropertyFactory.lineOpacity(baseLiftSurfaceOp))
        style.getLayerAs<SymbolLayer>("lifts-arrows")?.setProperties(PropertyFactory.iconOpacity(1.0f))
        style.getLayerAs<SymbolLayer>("lifts-labels")?.setProperties(PropertyFactory.textOpacity(1.0f))
        val baseBowlPatternOp = when (key.lightingMode) {
            MapLightingMode.DAYLIGHT -> 0.50f
            MapLightingMode.FLAT_LIGHT -> 0.55f
            MapLightingMode.AERIAL -> 0.45f
        }
        style.getLayerAs<FillLayer>("bowls-gladed-pattern")?.setProperties(PropertyFactory.fillOpacity(baseBowlPatternOp))
        style.getLayerAs<FillLayer>("bowls-mogul-pattern")?.setProperties(PropertyFactory.fillOpacity(baseBowlPatternOp))
        style.getLayerAs<LineLayer>("bowls-outline")?.setProperties(PropertyFactory.lineOpacity(baseBowlOutlineOp))
        style.getLayerAs<LineLayer>("runs-gladed-wash")?.setProperties(
            PropertyFactory.lineOpacity(
                Expression.interpolate(
                    Expression.linear(),
                    Expression.zoom(),
                    Expression.stop(11.5f, 0.36f),
                    Expression.stop(13.0f, 0.52f),
                    Expression.stop(15.0f, 0.60f)
                )
            )
        )
        val baseLitGlowOp = when (key.lightingMode) {
            MapLightingMode.DAYLIGHT -> 0.28f
            MapLightingMode.FLAT_LIGHT -> 0.38f
            MapLightingMode.AERIAL -> 0.34f
        }
        style.getLayerAs<LineLayer>("runs-lit-glow")?.setProperties(PropertyFactory.lineOpacity(baseLitGlowOp))
        style.getLayerAs<SymbolLayer>("runs-gladed-icons")?.setProperties(PropertyFactory.iconOpacity(1.0f))
        style.getLayerAs<SymbolLayer>("runs-moguls-icons")?.setProperties(PropertyFactory.iconOpacity(1.0f))
        style.getLayerAs<SymbolLayer>("runs-lit-icons")?.setProperties(PropertyFactory.iconOpacity(1.0f))
    }

    val breadcrumbScale = if (hasActiveRoute && key.dimOffRouteTrails) 0.72f else 1.0f
    val casingMul = breadcrumbCasingOpacityMultiplier(key.lightingMode)
    style.getLayerAs<LineLayer>(LAYER_BREADCRUMBS_CASING)?.setProperties(
        PropertyFactory.lineOpacity(
            Expression.product(
                Expression.coalesce(Expression.get("thread_opacity"), Expression.literal(0.55f)),
                Expression.literal(casingMul * breadcrumbScale)
            )
        )
    )
    style.getLayerAs<LineLayer>(LAYER_BREADCRUMBS_THREAD)?.setProperties(
        PropertyFactory.lineOpacity(
            Expression.product(
                Expression.coalesce(Expression.get("thread_opacity"), Expression.literal(0.55f)),
                Expression.literal(breadcrumbScale)
            )
        )
    )
    style.getLayerAs<SymbolLayer>(LAYER_BREADCRUMBS_BEADS)?.setProperties(
        PropertyFactory.iconOpacity(
            Expression.product(
                Expression.coalesce(Expression.get("recency_opacity"), Expression.literal(1.0f)),
                Expression.literal(breadcrumbScale)
            )
        )
    )
}

internal fun buildContourLabelTextExpression(unitSystem: UnitSystem): Expression = when (unitSystem) {
    UnitSystem.METRIC -> Expression.concat(
        Expression.toString(Expression.get("ele")),
        Expression.literal("m")
    )
    UnitSystem.IMPERIAL -> Expression.concat(
        Expression.toString(
            Expression.round(
                Expression.product(
                    Expression.toNumber(Expression.get("ele")),
                    Expression.literal(3.28084f)
                )
            )
        ),
        Expression.literal("ft")
    )
}

internal fun buildPeakLabelTextExpression(unitSystem: UnitSystem): Expression {
    val eleNumberExpr = when (unitSystem) {
        UnitSystem.METRIC -> Expression.toNumber(Expression.get("ele"))
        UnitSystem.IMPERIAL -> Expression.round(
            Expression.product(
                Expression.toNumber(Expression.get("ele")),
                Expression.literal(3.28084f)
            )
        )
    }
    val unitSuffix = if (unitSystem == UnitSystem.METRIC) " m" else " ft"
    return Expression.format(
        Expression.formatEntry(Expression.get("name")),
        Expression.formatEntry("\n"),
        Expression.formatEntry(
            Expression.concat(
                Expression.numberFormat(
                    eleNumberExpr,
                    Expression.NumberFormatOption.locale("en-US"),
                    Expression.NumberFormatOption.maxFractionDigits(0)
                ),
                Expression.literal(unitSuffix)
            ),
            Expression.FormatOption.formatFontScale(0.84),
            Expression.FormatOption.formatTextFont(arrayOf("Roboto Medium"))
        )
    )
}

internal fun applyLiveUnitSystemToStyle(style: Style, unitSystem: UnitSystem) {
    style.getLayerAs<SymbolLayer>("contours-labels")?.setProperties(
        PropertyFactory.textField(buildContourLabelTextExpression(unitSystem))
    )
    style.getLayerAs<SymbolLayer>("peaks-labels")?.setProperties(
        PropertyFactory.textField(buildPeakLabelTextExpression(unitSystem))
    )
}

internal fun buildActiveRouteFeatures(
    route: SkiRoute?,
    gradingSystem: GradingSystem,
    activeStepIndex: Int?
): List<Feature> {
    if (route == null) return emptyList()
    val features = ArrayList<Feature>()

    // 1. "spine" features: continuous per contiguous leg_kind ("ski" | "lift")
    var currentSpineLegKind: String? = null
    var spineCoords = ArrayList<Point>()

    fun flushSpine() {
        val kind = currentSpineLegKind ?: return
        if (spineCoords.size >= 2) {
            val f = Feature.fromGeometry(LineString.fromLngLats(spineCoords))
            f.addStringProperty("feature_role", "spine")
            f.addStringProperty("leg_kind", kind)
            features += f
        }
        spineCoords = ArrayList()
    }

    // 2. "segment" features: per-difficulty LineString with difficulty + leg_kind
    var currentSegKey: Pair<String, String>? = null
    var segCoords = ArrayList<Point>()

    fun flushSegment() {
        val (kind, diff) = currentSegKey ?: return
        if (segCoords.size >= 2) {
            val f = Feature.fromGeometry(LineString.fromLngLats(segCoords))
            f.addStringProperty("feature_role", "segment")
            f.addStringProperty("leg_kind", kind)
            f.addStringProperty("difficulty", diff)
            features += f
        }
        segCoords = ArrayList()
    }

    // 3. "route_label_line" features: one continuous named LineString per coalesced run/lift leg
    var currentLabelKey: Triple<String, String, String>? = null // (legKind, label, difficulty)
    var currentLabelPriority = Double.MAX_VALUE
    var labelCoords = ArrayList<Point>()

    fun flushLabelLine() {
        val key = currentLabelKey ?: return
        if (labelCoords.size >= 2) {
            val f = Feature.fromGeometry(LineString.fromLngLats(labelCoords))
            f.addStringProperty("feature_role", "route_label_line")
            f.addStringProperty("leg_kind", key.first)
            f.addStringProperty("label", key.second)
            f.addStringProperty("difficulty", key.third)
            f.addNumberProperty("step_priority", currentLabelPriority)
            features += f
        }
        labelCoords = ArrayList()
        currentLabelPriority = Double.MAX_VALUE
    }

    fun appendStepPoints(dest: ArrayList<Point>, step: com.malamute.ski.routing.SkiRouteStep) {
        for (pt in step.geometry) {
            val mapPt = Point.fromLngLat(pt.lon, pt.lat)
            if (dest.isEmpty() || dest.last() != mapPt) {
                dest += mapPt
            }
        }
    }

    for (stepIdx in route.steps.indices) {
        val step = route.steps[stepIdx]
        if (step.kind == StepKind.ARRIVE || step.geometry.size < 2) continue

        val legKind = if (step.kind == StepKind.LIFT) "lift" else "ski"
        val segDiff = when (step.kind) {
            StepKind.LIFT -> "lift"
            StepKind.WALK -> "walk"
            else -> step.difficulty.wireName
        }

        if (legKind != currentSpineLegKind) {
            flushSpine()
            currentSpineLegKind = legKind
        }
        appendStepPoints(spineCoords, step)

        val segKey = legKind to segDiff
        if (segKey != currentSegKey) {
            flushSegment()
            currentSegKey = segKey
        }
        appendStepPoints(segCoords, step)

        val labelText = when (step.kind) {
            StepKind.LIFT -> {
                if (RouteStepBuilder.isUnnamedEntity(step.name)) "" else step.name.trim().uppercase()
            }
            StepKind.RUN, StepKind.BOWL -> {
                val trimmedName = step.name.trim()
                val hasName = !RouteStepBuilder.isUnnamedEntity(trimmedName)
                val ref = step.pisteRef.trim()
                when {
                    ref.isNotEmpty() && hasName && !trimmedName.equals(ref, ignoreCase = true) -> "$ref · $trimmedName"
                    ref.isNotEmpty() -> ref
                    hasName -> trimmedName
                    else -> ""
                }
            }
            else -> ""
        }
        if (labelText.isNotEmpty()) {
            val priority = if (activeStepIndex != null) {
                if (stepIdx >= activeStepIndex) {
                    (stepIdx - activeStepIndex).toDouble()
                } else {
                    (100 + (activeStepIndex - stepIdx)).toDouble()
                }
            } else {
                stepIdx.toDouble()
            }
            val labelDiff = if (step.kind == StepKind.LIFT) {
                "lift"
            } else if (gradingSystem == GradingSystem.NA && step.difficulty == RawDifficulty.RED) {
                RawDifficulty.BLUE.wireName
            } else {
                step.difficulty.wireName
            }
            val lKey = Triple(legKind, labelText, labelDiff)
            if (lKey != currentLabelKey) {
                flushLabelLine()
                currentLabelKey = lKey
            }
            if (priority < currentLabelPriority) {
                currentLabelPriority = priority
            }
            appendStepPoints(labelCoords, step)
        } else {
            flushLabelLine()
            currentLabelKey = null
        }
    }
    flushSpine()
    flushSegment()
    flushLabelLine()

    if (features.none { it.getStringProperty("feature_role") == "spine" } && route.geometry.size >= 2) {
        val pts = route.geometry.map { Point.fromLngLat(it.lon, it.lat) }
        val spineF = Feature.fromGeometry(LineString.fromLngLats(pts))
        spineF.addStringProperty("feature_role", "spine")
        spineF.addStringProperty("leg_kind", "ski")
        features += spineF

        val segF = Feature.fromGeometry(LineString.fromLngLats(pts))
        segF.addStringProperty("feature_role", "segment")
        segF.addStringProperty("leg_kind", "ski")
        segF.addStringProperty("difficulty", route.rawMaxDifficulty.wireName)
        features += segF
    }
    return features
}

private fun updateOverlaySources(
    style: Style,
    graph: SkiGraph?,
    overlay: GraphOverlay,
    candidateRoutes: List<SkiRoute>,
    selectedRouteIndex: Int,
    activeStepIndex: Int?,
    gradingSystem: GradingSystem
) {
    // 1. Live closed edges & bowls (Crimson)
    val closedFeatures = ArrayList<Feature>()
    if (graph != null && overlay.liveClosedEntityIds.isNotEmpty()) {
        for (entityId in overlay.liveClosedEntityIds) {
            appendEntityOverlayFeatures(graph, entityId, closedFeatures)
        }
    }
    style.getSourceAs<GeoJsonSource>(SRC_CLOSED_EDGES)
        ?.setGeoJson(FeatureCollection.fromFeatures(closedFeatures))

    // 1b. Session avoided edges & bowls (Style A Slate Ink + dashed chalk/slate)
    val avoidedFeatures = ArrayList<Feature>()
    val displayAvoidedIds = overlay.avoidedEntityIds - overlay.liveClosedEntityIds
    if (graph != null && displayAvoidedIds.isNotEmpty()) {
        for (entityId in displayAvoidedIds) {
            appendEntityOverlayFeatures(graph, entityId, avoidedFeatures)
        }
    }
    style.getSourceAs<GeoJsonSource>(SRC_AVOIDED_EDGES)
        ?.setGeoJson(FeatureCollection.fromFeatures(avoidedFeatures))

    // 2. Candidate & active routes
    val altFeatures = ArrayList<Feature>()
    val selectedRoute = if (candidateRoutes.isNotEmpty()) {
        val safeIdx = selectedRouteIndex.coerceIn(0, candidateRoutes.lastIndex)
        candidateRoutes.forEachIndexed { idx, route ->
            if (idx != safeIdx && route.geometry.size >= 2) {
                val pts = route.geometry.map { Point.fromLngLat(it.lon, it.lat) }
                altFeatures += Feature.fromGeometry(LineString.fromLngLats(pts))
            }
        }
        candidateRoutes[safeIdx]
    } else {
        null
    }
    val activeFeatures = buildActiveRouteFeatures(selectedRoute, gradingSystem, activeStepIndex)

    style.getSourceAs<GeoJsonSource>(SRC_ALT_ROUTES)
        ?.setGeoJson(FeatureCollection.fromFeatures(altFeatures))
    style.getSourceAs<GeoJsonSource>(SRC_ACTIVE_ROUTE)
        ?.setGeoJson(FeatureCollection.fromFeatures(activeFeatures))
}

private fun updateRoutePinsSource(
    style: Style,
    candidateRoutes: List<SkiRoute>,
    selectedRouteIndex: Int,
    pinnedLocation: GeoPoint?,
    userLocation: GeoPoint?,
    userBearingDeg: Double? = null
) {
    val selectedRoute = if (candidateRoutes.isNotEmpty()) {
        candidateRoutes[selectedRouteIndex.coerceIn(0, candidateRoutes.lastIndex)]
    } else {
        null
    }
    val pinFeatures = ArrayList<Feature>()
    val originPt = userLocation ?: selectedRoute?.geometry?.firstOrNull()
    if (originPt != null) {
        val f = Feature.fromGeometry(Point.fromLngLat(originPt.lon, originPt.lat))
        f.addStringProperty("kind", "origin")
        pinFeatures += f
        if (userBearingDeg != null && userBearingDeg.isFinite()) {
            val dirF = Feature.fromGeometry(Point.fromLngLat(originPt.lon, originPt.lat))
            dirF.addStringProperty("kind", "origin_dir")
            dirF.addNumberProperty("bearing", normalizeDegrees(userBearingDeg))
            pinFeatures += dirF
        }
    }
    val destPt = pinnedLocation ?: selectedRoute?.geometry?.lastOrNull()
    if (destPt != null) {
        val f = Feature.fromGeometry(Point.fromLngLat(destPt.lon, destPt.lat))
        f.addStringProperty("kind", "dest")
        pinFeatures += f
    }
    style.getSourceAs<GeoJsonSource>(SRC_ROUTE_PINS)
        ?.setGeoJson(FeatureCollection.fromFeatures(pinFeatures))
}

private fun updateBreadcrumbsSource(
    style: Style,
    showBreadcrumbs: Boolean,
    features: FeatureCollection?
) {
    val featureList = features?.features().orEmpty()
    val visible = showBreadcrumbs && featureList.isNotEmpty()
    style.getSourceAs<GeoJsonSource>(SRC_BREADCRUMBS)?.setGeoJson(
        if (visible && features != null) features else FeatureCollection.fromFeatures(emptyArray())
    )
    val visProp = PropertyFactory.visibility(if (visible) Property.VISIBLE else Property.NONE)
    style.getLayer(LAYER_BREADCRUMBS_CASING)?.setProperties(visProp)
    style.getLayer(LAYER_BREADCRUMBS_THREAD)?.setProperties(visProp)
    style.getLayer(LAYER_BREADCRUMBS_BEADS)?.setProperties(visProp)
}

private fun appendEntityOverlayFeatures(
    graph: SkiGraph,
    entityId: String,
    outFeatures: MutableList<Feature>
) {
    val edgeIndices = graph.edgesByLogicalEntityId[entityId]
    if (edgeIndices != null && edgeIndices.isNotEmpty()) {
        val drawnEdges = ArrayList<List<GeoPoint>>()
        for (ei in edgeIndices) {
            val edge = graph.edges[ei]
            if (edge.coords.size >= 2 && (edge.edgeKind == EdgeKind.RUN || edge.edgeKind == EdgeKind.LIFT_RIDE || edge.edgeKind == EdgeKind.BOWL_EDGE)) {
                val pts = edge.coords.map { Point.fromLngLat(it.lon, it.lat) }
                outFeatures += Feature.fromGeometry(LineString.fromLngLats(pts))
                drawnEdges += edge.coords
            }
        }
        if (drawnEdges.isEmpty()) {
            for (ei in edgeIndices) {
                val edge = graph.edges[ei]
                if (edge.coords.size >= 2) {
                    val pts = edge.coords.map { Point.fromLngLat(it.lon, it.lat) }
                    outFeatures += Feature.fromGeometry(LineString.fromLngLats(pts))
                    drawnEdges += edge.coords
                }
            }
        }
        if (drawnEdges.isNotEmpty()) {
            val midEdge = drawnEdges[drawnEdges.size / 2]
            val midPt = midEdge[midEdge.size / 2]
            outFeatures += Feature.fromGeometry(Point.fromLngLat(midPt.lon, midPt.lat))
        }
    } else {
        val bowl = graph.bowlsByLogicalEntityId[entityId]
        if (bowl != null) {
            for (poly in bowl.polygons) {
                if (poly.exterior.size >= 2) {
                    val pts = poly.exterior.map { Point.fromLngLat(it.lon, it.lat) }
                    outFeatures += Feature.fromGeometry(LineString.fromLngLats(pts))
                }
            }
            val c = bowl.centroid()
            outFeatures += Feature.fromGeometry(Point.fromLngLat(c.lon, c.lat))
        }
    }
}

private fun Feature.optNonBlankString(key: String): String? {
    if (!hasProperty(key)) return null
    val prop = getProperty(key) ?: return null
    if (prop.isJsonNull) return null
    return runCatching { getStringProperty(key) }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
}

private fun Feature.optDoubleProp(key: String): Double? {
    if (!hasProperty(key)) return null
    val prop = getProperty(key) ?: return null
    if (prop.isJsonNull || !prop.isJsonPrimitive) return null
    val prim = prop.asJsonPrimitive
    return when {
        prim.isNumber -> prim.asDouble.takeIf { it.isFinite() }
        prim.isString -> prim.asString.toDoubleOrNull()?.takeIf { it.isFinite() }
        else -> null
    }
}

private fun Feature.optBooleanProp(key: String): Boolean? {
    if (!hasProperty(key)) return null
    val prop = getProperty(key) ?: return null
    if (prop.isJsonNull || !prop.isJsonPrimitive) return null
    val prim = prop.asJsonPrimitive
    return when {
        prim.isBoolean -> prim.asBoolean
        prim.isNumber -> prim.asInt != 0
        prim.isString -> prim.asString.equals("true", ignoreCase = true) || prim.asString == "1"
        else -> null
    }
}

internal fun resolvePoiFromTileOrGraph(
    graph: SkiGraph?,
    tapLat: Double,
    tapLon: Double,
    featName: String?,
    featCategory: String?,
    featKind: String?,
    featLat: Double?,
    featLon: Double?,
    featEleM: Double?
): MapTapTarget.Poi? {
    val refLat = featLat ?: tapLat
    val refLon = featLon ?: tapLon
    val pois = graph?.pois.orEmpty()
    val matchedPoi = if (pois.isNotEmpty()) {
        val nearbyGeo = pois
            .map { it to GeoMath.haversineMeters(it.lat, it.lon, refLat, refLon) }
            .filter { it.second <= 45.0 }
        if (!featName.isNullOrBlank()) {
            nearbyGeo
                .filter { it.first.name.equals(featName, ignoreCase = true) }
                .minByOrNull { it.second }
                ?.first
                ?: pois
                    .filter { it.name.equals(featName, ignoreCase = true) }
                    .map { it to GeoMath.haversineMeters(it.lat, it.lon, refLat, refLon) }
                    .filter { it.second <= 250.0 }
                    .minByOrNull { it.second }
                    ?.first
        } else {
            val wantedCat = canonicalPoiCategory(featCategory ?: featKind ?: "")
            val catMatch = if (wantedCat.isNotEmpty()) {
                nearbyGeo
                    .filter { canonicalPoiCategory(it.first.category) == wantedCat }
                    .minByOrNull { it.second }
                    ?.first
            } else {
                null
            }
            catMatch ?: nearbyGeo.minByOrNull { it.second }?.first
        }
    } else {
        null
    }

    val poi = matchedPoi ?: if (featName != null || featCategory != null || featKind != null) {
        val fallbackCategory = featCategory ?: featKind ?: "place"
        SkiPoi(
            poiId = -1L,
            name = featName ?: fallbackCategory.replace('_', ' ').replaceFirstChar { it.uppercase() },
            category = fallbackCategory,
            lat = refLat,
            lon = refLon,
            anchorNodeId = -1L
        )
    } else {
        return null
    }

    val anchorNode = graph?.nodeById(poi.anchorNodeId)
    val poiEle = poi.eleM?.takeIf { it.isFinite() && it > 0.0 }
    val poiNodeEle = anchorNode?.takeIf { it.kind == NodeKind.POI }?.eleM?.takeIf { it.isFinite() && it > 0.0 }
    val fallbackNodeEle = anchorNode?.eleM?.takeIf { it.isFinite() && it > 0.0 }
    val resolvedEle = poiEle ?: poiNodeEle ?: featEleM?.takeIf { it.isFinite() && it > 0.0 } ?: fallbackNodeEle
    return MapTapTarget.Poi(
        poi = poi,
        eleM = resolvedEle,
        lat = poi.lat,
        lon = poi.lon
    )
}

internal fun isFallbackPoiVisibleAtZoom(poi: SkiPoi, zoom: Double): Boolean {
    val normName = poi.name.trim().lowercase()
    val cat = canonicalPoiCategory(poi.category)
    if (cat == "peak") {
        return normName.isNotEmpty() && zoom >= 11.0
    }
    if (cat == "station" && normName in GENERIC_POI_NAMES) {
        return false
    }
    val tier = poi.poiTier.takeIf { it in 1..3 } ?: inferDefaultPoiTier(cat, poi.name)
    if (tier == 3 && poi.parentPoiId != null && !poi.isNamed) {
        return false
    }
    return when (tier) {
        1 -> poi.isNamed && normName !in GENERIC_POI_NAMES && zoom >= 11.4
        2 -> zoom >= 13.8
        3 -> zoom >= 14.8
        else -> false
    }
}

internal fun pickPreferredMapTapTarget(
    poiCandidate: MapTapTarget.Poi?,
    hasRenderedPoiHit: Boolean,
    poiScreenDistPx: Float,
    edgeCandidate: MapTapTarget.Edge?,
    edgeScreenDistPx: Float,
    graph: SkiGraph?,
    tapLat: Double,
    tapLon: Double
): MapTapTarget {
    if (poiCandidate != null &&
        hasRenderedPoiHit &&
        (edgeCandidate == null || poiScreenDistPx <= edgeScreenDistPx)
    ) {
        return poiCandidate
    }
    if (edgeCandidate != null) {
        return edgeCandidate
    }

    val bowl = graph?.bowls?.firstOrNull { it.contains(tapLat, tapLon) }
    if (bowl != null) {
        return MapTapTarget.Bowl(
            bowl = bowl,
            lat = tapLat,
            lon = tapLon
        )
    }

    if (poiCandidate != null) {
        return poiCandidate
    }

    return MapTapTarget.Pin(lat = tapLat, lon = tapLon)
}

internal fun resolveMapTapTarget(
    map: MapLibreMap,
    latLng: LatLng,
    hitRadiusPx: Float,
    graph: SkiGraph?
): MapTapTarget {
    val screenPt = map.projection.toScreenLocation(latLng)
    val hitRect = RectF(
        screenPt.x - hitRadiusPx,
        screenPt.y - hitRadiusPx,
        screenPt.x + hitRadiusPx,
        screenPt.y + hitRadiusPx
    )
    val directRadiusPx = (hitRadiusPx * 0.45f).coerceAtLeast(8f)
    val directPoiRect = RectF(
        screenPt.x - directRadiusPx,
        screenPt.y - directRadiusPx,
        screenPt.x + directRadiusPx,
        screenPt.y + directRadiusPx
    )

    val directRenderedPois = map.queryRenderedFeatures(
        directPoiRect,
        "pois-labels",
        "pois-secondary-labels",
        "peaks-labels",
        "pois-utility-icons"
    )
    val renderedPois = if (directRenderedPois.isNotEmpty()) {
        directRenderedPois
    } else {
        map.queryRenderedFeatures(
            hitRect,
            "pois-labels",
            "pois-secondary-labels",
            "peaks-labels",
            "pois-utility-icons"
        )
    }

    var poiCandidate: MapTapTarget.Poi? = null
    var poiScreenDistPx = Float.MAX_VALUE
    val hasDirectPoiHit = directRenderedPois.isNotEmpty()
    if (renderedPois.isNotEmpty()) {
        for (f in renderedPois) {
            val pt = f.geometry() as? Point
            val fLat = pt?.latitude()
            val fLon = pt?.longitude()
            val cand = resolvePoiFromTileOrGraph(
                graph = graph,
                tapLat = latLng.latitude,
                tapLon = latLng.longitude,
                featName = f.optNonBlankString("name"),
                featCategory = f.optNonBlankString("category"),
                featKind = f.optNonBlankString("kind"),
                featLat = fLat,
                featLon = fLon,
                featEleM = f.optDoubleProp("ele")
            ) ?: continue
            val projPx = map.projection.toScreenLocation(LatLng(cand.lat, cand.lon))
            val distPx = hypot(projPx.x - screenPt.x, projPx.y - screenPt.y)
            if (poiCandidate == null || distPx < poiScreenDistPx) {
                poiCandidate = cand
                poiScreenDistPx = distPx
            }
        }
    }

    val hasRenderedPoiHit = renderedPois.isNotEmpty() && poiCandidate != null
    val cameraZoom = map.cameraPosition.zoom
    if (poiCandidate == null && graph != null && graph.pois.isNotEmpty()) {
        for (poi in graph.pois) {
            if (!isFallbackPoiVisibleAtZoom(poi, cameraZoom)) continue
            val projPx = map.projection.toScreenLocation(LatLng(poi.lat, poi.lon))
            val distPx = hypot(projPx.x - screenPt.x, projPx.y - screenPt.y)
            if (distPx <= hitRadiusPx && distPx < poiScreenDistPx) {
                val eleM = poi.eleM?.takeIf { it.isFinite() && it > 0.0 }
                    ?: graph.nodeById(poi.anchorNodeId)?.eleM?.takeIf { it.isFinite() && it > 0.0 }
                poiCandidate = MapTapTarget.Poi(
                    poi = poi,
                    eleM = eleM,
                    lat = poi.lat,
                    lon = poi.lon
                )
                poiScreenDistPx = distPx
            }
        }
    }

    if (hasDirectPoiHit && hasRenderedPoiHit && poiCandidate != null) {
        return poiCandidate
    }

    val rendered = map.queryRenderedFeatures(hitRect, "runs-stroke", "lifts", "lifts-gondola", "lifts-surface")
        .mapNotNull { f -> f.optNonBlankString("logical_entity_id")?.let { eid -> f to eid } }

    var edgeCandidate: MapTapTarget.Edge? = null
    var edgeScreenDistPx = Float.MAX_VALUE
    if (rendered.isNotEmpty()) {
        val ranked = if (graph != null) {
            rendered.map { (feature, eid) ->
                val proj = projectTapOntoEntity(graph, eid, latLng.latitude, latLng.longitude)
                Triple(feature to eid, proj?.first ?: GeoPoint(latLng.latitude, latLng.longitude), proj?.second ?: Double.MAX_VALUE)
            }.minByOrNull { it.third }!!
        } else {
            Triple(rendered.first(), GeoPoint(latLng.latitude, latLng.longitude), 0.0)
        }

        val (bestFeature, entityId) = ranked.first
        val snappedPt = ranked.second
        val layerType = bestFeature.optNonBlankString("layer_type")
        val entityEdges = graph?.edgesByLogicalEntityId?.get(entityId)
            ?.map { graph.edges[it] }
            .orEmpty()
        val graphEdge = entityEdges.firstOrNull()
        val isLift = entityId.startsWith("lift:") ||
            layerType in setOf("lifts", "lifts-gondola", "lifts-surface") ||
            graphEdge?.edgeKind?.isLiftFamily == true
        val rawName = when {
            bestFeature.optNonBlankString("name") != null -> bestFeature.optNonBlankString("name")!!
            graphEdge != null && graphEdge.name.isNotBlank() -> graphEdge.name
            isLift -> "Lift"
            else -> "Trail"
        }
        val pisteRef = bestFeature.optNonBlankString("piste_ref") ?: graphEdge?.pisteRef ?: ""
        val difficulty = when {
            isLift -> RawDifficulty.LIFT
            bestFeature.optNonBlankString("difficulty") != null ->
                RawDifficulty.parse(bestFeature.optNonBlankString("difficulty"))
            graphEdge != null -> graphEdge.difficulty
            else -> RawDifficulty.BLUE
        }
        val isMogul = bestFeature.optBooleanProp("is_mogul") ?: entityEdges.any { it.isMogul }
        val isGladed = bestFeature.optBooleanProp("is_gladed") ?: entityEdges.any { it.isGladed }
        val isLit = bestFeature.optBooleanProp("lit") ?: entityEdges.any { it.isLit }
        val displayName = RouteStepBuilder.formatEntityDisplayName(
            name = rawName,
            difficulty = difficulty,
            isLift = isLift,
            gradingSystem = graph?.manifest?.grading_system ?: GradingSystem.NA
        )
        edgeCandidate = MapTapTarget.Edge(
            logicalEntityId = entityId,
            name = displayName,
            difficulty = difficulty,
            pisteRef = pisteRef,
            isLift = isLift,
            lat = snappedPt.lat,
            lon = snappedPt.lon,
            isMogul = isMogul,
            isGladed = isGladed,
            isLit = isLit
        )
        val edgePx = map.projection.toScreenLocation(LatLng(snappedPt.lat, snappedPt.lon))
        edgeScreenDistPx = hypot(edgePx.x - screenPt.x, edgePx.y - screenPt.y)
    }

    return pickPreferredMapTapTarget(
        poiCandidate = poiCandidate,
        hasRenderedPoiHit = hasRenderedPoiHit,
        poiScreenDistPx = poiScreenDistPx,
        edgeCandidate = edgeCandidate,
        edgeScreenDistPx = edgeScreenDistPx,
        graph = graph,
        tapLat = latLng.latitude,
        tapLon = latLng.longitude
    )
}

/**
 * Projects a raw map tap coordinate onto the nearest point on [entityId]'s graph edge polylines,
 * returning the projected point and its perpendicular distance in meters.
 */
fun projectTapOntoEntity(
    graph: SkiGraph,
    entityId: String,
    lat: Double,
    lon: Double
): Pair<GeoPoint, Double>? {
    val edgeIndices = graph.edgesByLogicalEntityId[entityId] ?: return null
    var bestPt: GeoPoint? = null
    var bestDist = Double.POSITIVE_INFINITY
    for (ei in edgeIndices) {
        val edge = graph.edges[ei]
        if (edge.coords.size < 2) continue
        val proj = GeoMath.projectPointOntoPolyline(lat, lon, edge.coords)
        if (proj.distanceM < bestDist) {
            bestDist = proj.distanceM
            bestPt = proj.projectedPoint
        }
    }
    return bestPt?.let { it to bestDist }
}

private fun expandDegenerateBounds(bounds: LatLngBounds): LatLngBounds {
    val latSpan = bounds.latitudeNorth - bounds.latitudeSouth
    val lonSpan = bounds.longitudeEast - bounds.longitudeWest
    if (latSpan >= 0.0005 && lonSpan >= 0.0005) return bounds
    val padLat = if (latSpan < 0.0005) 0.001 else 0.0
    val padLon = if (lonSpan < 0.0005) 0.001 else 0.0
    return LatLngBounds.Builder()
        .include(LatLng(bounds.latitudeSouth - padLat, bounds.longitudeWest - padLon))
        .include(LatLng(bounds.latitudeNorth + padLat, bounds.longitudeEast + padLon))
        .build()
}

internal fun drawDifficultyCircleSprite(
    density: Float,
    fillHex: String,
    isNight: Boolean = false
): Bitmap {
    val size = (18f * density).roundToInt().coerceAtLeast(18)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val c = size / 2f

    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(if (isNight) "#0B1017" else "#FFFFFF")
        style = Paint.Style.FILL
    }
    canvas.drawCircle(c, c, size * 0.45f, haloPaint)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(fillHex)
        style = Paint.Style.FILL
    }
    canvas.drawCircle(c, c, size * 0.34f, fillPaint)
    return bitmap
}

internal fun drawNaBlueSquareSprite(
    density: Float,
    isNight: Boolean = false
): Bitmap {
    val size = (18f * density).roundToInt().coerceAtLeast(18)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val outerInset = 1.2f * density
    val innerInset = 3.0f * density

    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(if (isNight) "#0B1017" else "#FFFFFF")
        style = Paint.Style.FILL
    }
    canvas.drawRoundRect(
        RectF(outerInset, outerInset, size - outerInset, size - outerInset),
        3.6f * density,
        3.6f * density,
        haloPaint
    )

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(if (isNight) "#4E9AFF" else "#0E63E5")
        style = Paint.Style.FILL
    }
    canvas.drawRoundRect(
        RectF(innerInset, innerInset, size - innerInset, size - innerInset),
        2.2f * density,
        2.2f * density,
        fillPaint
    )
    return bitmap
}

internal fun drawNaBlackDiamondSprite(
    density: Float,
    isNight: Boolean = false
): Bitmap {
    val size = (18f * density).roundToInt().coerceAtLeast(18)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val c = size / 2f
    val r = size * 0.32f

    val diamond = Path().apply {
        moveTo(c, c - r)
        lineTo(c + r, c)
        lineTo(c, c + r)
        lineTo(c - r, c)
        close()
    }
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(if (isNight) "#0B1017" else "#FFFFFF")
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = 3.2f * density
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(diamond, haloPaint)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(if (isNight) "#C4CEDB" else "#18202A")
        style = Paint.Style.FILL
    }
    canvas.drawPath(diamond, fillPaint)
    return bitmap
}

internal fun drawNaDoubleBlackSprite(
    density: Float,
    isNight: Boolean = false
): Bitmap {
    val w = (24f * density).roundToInt().coerceAtLeast(24)
    val h = (18f * density).roundToInt().coerceAtLeast(18)
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cy = h / 2f
    val rx = w * 0.175f
    val ry = h * 0.31f

    fun diamondPath(cx: Float) = Path().apply {
        moveTo(cx, cy - ry)
        lineTo(cx + rx, cy)
        lineTo(cx, cy + ry)
        lineTo(cx - rx, cy)
        close()
    }

    val leftPath = diamondPath(w * 0.31f)
    val rightPath = diamondPath(w * 0.69f)

    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(if (isNight) "#0B1017" else "#FFFFFF")
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = 3.2f * density
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(leftPath, haloPaint)
    canvas.drawPath(rightPath, haloPaint)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(if (isNight) "#C4CEDB" else "#18202A")
        style = Paint.Style.FILL
    }
    canvas.drawPath(leftPath, fillPaint)
    canvas.drawPath(rightPath, fillPaint)
    return bitmap
}

internal fun drawParkOvalSprite(
    density: Float,
    isNight: Boolean = false
): Bitmap {
    val w = (20f * density).roundToInt().coerceAtLeast(20)
    val h = (16f * density).roundToInt().coerceAtLeast(16)
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val outerInset = 1.2f * density
    val innerInset = 3.0f * density

    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(if (isNight) "#0B1017" else "#FFFFFF")
        style = Paint.Style.FILL
    }
    canvas.drawRoundRect(
        RectF(outerInset, outerInset, w - outerInset, h - outerInset),
        h / 2f,
        h / 2f,
        haloPaint
    )

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor("#E86A17")
        style = Paint.Style.FILL
    }
    canvas.drawRoundRect(
        RectF(innerInset, innerInset, w - innerInset, h - innerInset),
        (h - innerInset * 2f) / 2f,
        (h - innerInset * 2f) / 2f,
        fillPaint
    )
    return bitmap
}

/**
 * Draws a crimson (#D92626) capsule pill with bold white "CLOSED" text and a 2dp white keyline halo.
 */
private fun drawClosedPillBadgeBitmap(density: Float): Bitmap {
    val haloPx = 2f * density
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        textSize = 10.5f * density
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        letterSpacing = 0.05f
        textAlign = Paint.Align.CENTER
    }
    val label = "CLOSED"
    val textWidth = textPaint.measureText(label)
    val padH = 8f * density
    val pillW = textWidth + padH * 2f
    val pillH = 20f * density
    val totalW = (pillW + haloPx * 2f).roundToInt().coerceAtLeast(1)
    val totalH = (pillH + haloPx * 2f).roundToInt().coerceAtLeast(1)

    val bitmap = Bitmap.createBitmap(totalW, totalH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val outerRect = RectF(0f, 0f, totalW.toFloat(), totalH.toFloat())
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        style = Paint.Style.FILL
    }
    canvas.drawRoundRect(outerRect, totalH / 2f, totalH / 2f, haloPaint)

    val innerRect = RectF(haloPx, haloPx, totalW - haloPx, totalH - haloPx)
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor("#D92626")
        style = Paint.Style.FILL
    }
    canvas.drawRoundRect(innerRect, pillH / 2f, pillH / 2f, fillPaint)

    val fm = textPaint.fontMetrics
    val baseline = totalH / 2f - (fm.ascent + fm.descent) / 2f
    canvas.drawText(label, totalW / 2f, baseline, textPaint)
    return bitmap
}

/**
 * Draws a Slate Ink (#111821 Day / #253040 Night) capsule pill with bold white "AVOIDED" text
 * and a 2dp slate (#94A3B8) keyline halo.
 */
private fun drawAvoidedPillBadgeBitmap(density: Float, lightingMode: MapLightingMode): Bitmap {
    val isDarkOverlay = lightingMode != MapLightingMode.DAYLIGHT
    val haloPx = 2f * density
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        textSize = 10.5f * density
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        letterSpacing = 0.05f
        textAlign = Paint.Align.CENTER
    }
    val label = "AVOIDED"
    val textWidth = textPaint.measureText(label)
    val padH = 8f * density
    val pillW = textWidth + padH * 2f
    val pillH = 20f * density
    val totalW = (pillW + haloPx * 2f).roundToInt().coerceAtLeast(1)
    val totalH = (pillH + haloPx * 2f).roundToInt().coerceAtLeast(1)

    val bitmap = Bitmap.createBitmap(totalW, totalH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val outerRect = RectF(0f, 0f, totalW.toFloat(), totalH.toFloat())
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor("#94A3B8")
        style = Paint.Style.FILL
    }
    canvas.drawRoundRect(outerRect, totalH / 2f, totalH / 2f, haloPaint)

    val innerRect = RectF(haloPx, haloPx, totalW - haloPx, totalH - haloPx)
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(if (isDarkOverlay) "#253040" else "#111821")
        style = Paint.Style.FILL
    }
    canvas.drawRoundRect(innerRect, pillH / 2f, pillH / 2f, fillPaint)

    val fm = textPaint.fontMetrics
    val baseline = totalH / 2f - (fm.ascent + fm.descent) / 2f
    canvas.drawText(label, totalW / 2f, baseline, textPaint)
    return bitmap
}

/**
 * Draws a haloed directional chevron pointing RIGHT (+X east) with a 1.3dp dark outer stroke
 * beneath a white inner stroke so chevrons never vanish over Night's light Black runs.
 */
private fun drawRouteChevronBitmap(density: Float, lightingMode: MapLightingMode): Bitmap {
    val size = (18f * density).roundToInt().coerceAtLeast(18)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val path = Path().apply {
        moveTo(size * 0.30f, size * 0.22f)
        lineTo(size * 0.72f, size * 0.50f)
        lineTo(size * 0.30f, size * 0.78f)
    }
    val innerWidth = 2.2f * density
    val haloWidth = innerWidth + 2.6f * density // 1.3dp outer stroke around each side
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(
            if (lightingMode == MapLightingMode.DAYLIGHT) "#111821" else "#0B1017"
        )
        style = Paint.Style.STROKE
        strokeWidth = haloWidth
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(path, haloPaint)

    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        style = Paint.Style.STROKE
        strokeWidth = innerWidth
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(path, paint)
    return bitmap
}

/**
 * Renders the 32x40 dp Material `LocationOn` destination pin from VectorDrawables:
 * optional daylight contact shadow ellipse, uniform 2dp white keyline halo, and
 * Alpenglow Magenta tinted body with evenOdd center cutout.
 */
private fun drawDestPinBitmap(context: Context, density: Float, lightingMode: MapLightingMode): Bitmap {
    val w = (32f * density).roundToInt().coerceAtLeast(32)
    val h = (40f * density).roundToInt().coerceAtLeast(40)
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    if (lightingMode == MapLightingMode.DAYLIGHT) {
        val cx = w / 2f
        val cy = 38.4f * density
        val outerShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.argb(38, 17, 24, 33)
            style = Paint.Style.FILL
        }
        canvas.drawOval(
            RectF(cx - 5.4f * density, cy - 1.6f * density, cx + 5.4f * density, cy + 1.6f * density),
            outerShadow
        )
        val innerShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.argb(52, 17, 24, 33)
            style = Paint.Style.FILL
        }
        canvas.drawOval(
            RectF(cx - 3.0f * density, cy - 1.0f * density, cx + 3.0f * density, cy + 1.0f * density),
            innerShadow
        )
    }

    val haloDrawable = ContextCompat.getDrawable(context, R.drawable.ic_map_dest_pin_halo)?.mutate()
    if (haloDrawable != null) {
        haloDrawable.setBounds(0, 0, w, h)
        haloDrawable.draw(canvas)
    }

    val bodyDrawable = ContextCompat.getDrawable(context, R.drawable.ic_map_dest_pin_body)?.mutate()
    if (bodyDrawable != null) {
        bodyDrawable.setTint(AndroidColor.parseColor(alpenglowHexFor(lightingMode)))
        bodyDrawable.setBounds(0, 0, w, h)
        bodyDrawable.draw(canvas)
    }
    return bitmap
}

/**
 * Draws the declarative `lift-uphill-chevron` / `lifts-arrows-aerial` sprite pointing +X
 * (along uphill lift line direction) with a crisp ground halo.
 */
private fun drawLiftUphillChevronBitmap(
    density: Float,
    isNight: Boolean,
    isAerial: Boolean = false
): Bitmap {
    val size = (12f * density).roundToInt().coerceAtLeast(12)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val path = Path().apply {
        moveTo(size * 0.28f, size * 0.22f)
        lineTo(size * 0.72f, size * 0.50f)
        lineTo(size * 0.28f, size * 0.78f)
    }
    val haloColor = when {
        isAerial -> "#0B1017"
        isNight -> "#10151C"
        else -> "#FFFFFF"
    }
    val strokeColor = when {
        isAerial -> "#F8FAFC"
        isNight -> "#90A4B8"
        else -> "#4A5968"
    }
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(haloColor)
        style = Paint.Style.STROKE
        strokeWidth = (if (isAerial) 3.6f else 3.4f) * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(path, haloPaint)

    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(strokeColor)
        style = Paint.Style.STROKE
        strokeWidth = 1.7f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(path, strokePaint)
    return bitmap
}

/**
 * Draws the declarative `peak-triangle` / `peak-triangle-aerial` alpine summit marker
 * matching the official Material Symbols `change_history` Filled path (`m80-160 400-640 400 640H80Z`)
 * with a crisp keyline halo.
 */
internal fun drawPeakTriangleBitmap(
    density: Float,
    isNight: Boolean,
    isAerial: Boolean = false
): Bitmap {
    val size = (15f * density).roundToInt().coerceAtLeast(15)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val pad = 1.0f * density
    val s = (size - pad * 2f) / 960f
    val triangle = Path().apply {
        moveTo(pad + 80f * s, pad + 800f * s)
        lineTo(pad + 480f * s, pad + 160f * s)
        lineTo(pad + 880f * s, pad + 800f * s)
        close()
    }
    val haloColor = when {
        isAerial -> "#0B1017"
        isNight -> "#10151C"
        else -> "#FFFFFF"
    }
    val fillColor = when {
        isAerial -> "#F8FAFC"
        isNight -> "#CBD5E1"
        else -> "#364152"
    }
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(haloColor)
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = (if (isAerial) 3.4f else 3.2f) * density
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(triangle, haloPaint)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(fillColor)
        style = Paint.Style.FILL
    }
    canvas.drawPath(triangle, fillPaint)
    return bitmap
}

/**
 * Draws the declarative `lodge-marker` / `lodge-marker-aerial` emblem matching the official
 * Material Symbols `home` Filled path (`M160-120v-480l320-240 320 240v480H560v-280H400v280H160Z`)
 * with a crisp keyline halo.
 */
internal fun drawLodgeMarkerBitmap(
    density: Float,
    isNight: Boolean,
    isAerial: Boolean = false
): Bitmap {
    val size = (16f * density).roundToInt().coerceAtLeast(16)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val s = size / 960f
    val house = Path().apply {
        moveTo(160f * s, 840f * s)
        lineTo(160f * s, 360f * s)
        lineTo(480f * s, 120f * s)
        lineTo(800f * s, 360f * s)
        lineTo(800f * s, 840f * s)
        lineTo(560f * s, 840f * s)
        lineTo(560f * s, 560f * s)
        lineTo(400f * s, 560f * s)
        lineTo(400f * s, 840f * s)
        close()
    }
    val haloColor = when {
        isAerial -> "#0B1017"
        isNight -> "#10151C"
        else -> "#FFFFFF"
    }
    val fillColor = when {
        isAerial -> "#F8FAFC"
        isNight -> "#E2E8F0"
        else -> "#111821"
    }
    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(haloColor)
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = (if (isAerial) 3.4f else 3.2f) * density
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(house, haloPaint)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(fillColor)
        style = Paint.Style.FILL
    }
    canvas.drawPath(house, fillPaint)
    return bitmap
}

/**
 * Draws a white-haloed rider origin puck with Slate Ink ring and Alpenglow core.
 */
private fun drawOriginPuckBitmap(density: Float, lightingMode: MapLightingMode): Bitmap {
    val size = (24f * density).roundToInt().coerceAtLeast(24)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val c = size / 2f

    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        style = Paint.Style.FILL
    }
    canvas.drawCircle(c, c, size * 0.46f, haloPaint)

    val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor("#111821")
        style = Paint.Style.FILL
    }
    canvas.drawCircle(c, c, size * 0.36f, ringPaint)

    val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(alpenglowHexFor(lightingMode))
        style = Paint.Style.FILL
    }
    canvas.drawCircle(c, c, size * 0.24f, corePaint)
    return bitmap
}

/**
 * Draws a 20% Alpenglow heading cone + directional arrow pointing UP (0 deg North)
 * around the origin puck for map-aligned bearing rotation.
 */
private fun drawOriginPuckDirBitmap(density: Float, lightingMode: MapLightingMode): Bitmap {
    val size = (56f * density).roundToInt().coerceAtLeast(56)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val c = size / 2f

    val coneR = 26f * density
    val conePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (lightingMode != MapLightingMode.DAYLIGHT) {
            AndroidColor.argb(76, 229, 69, 123)
        } else {
            AndroidColor.argb(51, 184, 29, 82)
        }
        style = Paint.Style.FILL
    }
    canvas.drawArc(
        RectF(c - coneR, c - coneR, c + coneR, c + coneR),
        -122f,
        64f,
        true,
        conePaint
    )

    val arrow = Path().apply {
        moveTo(c, c - 20.5f * density)
        lineTo(c - 5.2f * density, c - 13.0f * density)
        lineTo(c, c - 14.8f * density)
        lineTo(c + 5.2f * density, c - 13.0f * density)
        close()
    }
    val arrowHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(arrow, arrowHaloPaint)

    val arrowFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(alpenglowHexFor(lightingMode))
        style = Paint.Style.FILL
    }
    canvas.drawPath(arrow, arrowFillPaint)
    return bitmap
}

/**
 * Draws a 10x10 dp circular breadcrumb bead sprite: 5.0 dp outer keyline halo (#FFFFFF / #0B1017)
 * framing a 2.9 dp inner Glacier Teal circle.
 */
internal fun drawBreadcrumbBeadBitmap(density: Float, lightingMode: MapLightingMode): Bitmap {
    val size = (10f * density).roundToInt().coerceAtLeast(10)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val c = size / 2f

    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(breadcrumbHaloHexFor(lightingMode))
        style = Paint.Style.FILL
    }
    canvas.drawCircle(c, c, size * 0.5f, haloPaint)

    val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(breadcrumbTealHexFor(lightingMode))
        style = Paint.Style.FILL
    }
    canvas.drawCircle(c, c, (2.9f * density).coerceAtMost(size * 0.42f), corePaint)
    return bitmap
}

internal fun drawPlatedPoiBitmap(
    context: Context,
    density: Float,
    category: String,
    lightingMode: MapLightingMode
): Bitmap {
    val cat = canonicalPoiCategory(category)
    val isNight = lightingMode == MapLightingMode.FLAT_LIGHT
    val isAerial = lightingMode == MapLightingMode.AERIAL

    val plateDp: Float
    val cornerDp: Float
    val glyphDp: Float
    when (cat) {
        "lodge", "patrol", "first_aid" -> {
            plateDp = 22f
            cornerDp = 5.5f
            glyphDp = 13.5f
        }
        "toilets" -> {
            plateDp = 17f
            cornerDp = 4.25f
            glyphDp = 10.5f
        }
        else -> {
            plateDp = 20f
            cornerDp = 5.0f
            glyphDp = 12.0f
        }
    }

    val fillHex: String
    val borderHex: String
    val glyphHex: String
    val outerHaloHex: String?
    val borderDp: Float
    when (cat) {
        "lodge", "shelter" -> {
            fillHex = if (isNight) "#DCE5F0" else "#2C3A47"
            glyphHex = if (isNight) "#111821" else "#FFFFFF"
            borderHex = when {
                isNight -> "#0B1017"
                isAerial -> "#F8FAFC"
                else -> "#FFFFFF"
            }
            outerHaloHex = null
            borderDp = if (isAerial) 1.35f else 1.25f
        }
        "patrol", "first_aid" -> {
            fillHex = if (isNight) "#1E293B" else "#FFFFFF"
            borderHex = if (isNight) "#F87171" else "#C81E1E"
            glyphHex = borderHex
            outerHaloHex = if (isNight) "#0B1017" else "#FFFFFF"
            borderDp = 1.5f
        }
        "restaurant", "cafe", "bar" -> {
            fillHex = if (isNight) "#D98245" else "#9A4D1C"
            glyphHex = if (isNight) "#111821" else "#FFFFFF"
            borderHex = when {
                isNight -> "#0B1017"
                isAerial -> "#F8FAFC"
                else -> "#FFFFFF"
            }
            outerHaloHex = null
            borderDp = if (isAerial) 1.35f else 1.25f
        }
        "toilets" -> {
            fillHex = if (isNight) "#1E293B" else "#EEF3F7"
            borderHex = "#64748B"
            glyphHex = if (isNight) "#CBD5E1" else "#334155"
            outerHaloHex = if (isNight) "#0B1017" else "#FFFFFF"
            borderDp = 1.25f
        }
        else -> {
            // Services: ticket, rental, ski_school, shuttle, viewpoint, parking, information
            fillHex = if (isNight) "#6488AD" else "#334E68"
            glyphHex = if (isNight) "#0B1017" else "#FFFFFF"
            borderHex = when {
                isNight -> "#0B1017"
                isAerial -> "#F8FAFC"
                else -> "#FFFFFF"
            }
            outerHaloHex = null
            borderDp = if (isAerial) 1.35f else 1.25f
        }
    }

    val size = (plateDp * density).roundToInt().coerceAtLeast(17)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cornerPx = cornerDp * density
    val borderPx = borderDp * density

    if (outerHaloHex != null) {
        val outerHaloPx = 0.7f * density
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.parseColor(outerHaloHex)
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(
            RectF(0f, 0f, size.toFloat(), size.toFloat()),
            cornerPx,
            cornerPx,
            haloPaint
        )
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.parseColor(borderHex)
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(
            RectF(outerHaloPx, outerHaloPx, size - outerHaloPx, size - outerHaloPx),
            (cornerPx - outerHaloPx).coerceAtLeast(2f),
            (cornerPx - outerHaloPx).coerceAtLeast(2f),
            borderPaint
        )
        val totalInset = outerHaloPx + borderPx
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.parseColor(fillHex)
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(
            RectF(totalInset, totalInset, size - totalInset, size - totalInset),
            (cornerPx - totalInset).coerceAtLeast(1.5f),
            (cornerPx - totalInset).coerceAtLeast(1.5f),
            fillPaint
        )
    } else {
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.parseColor(borderHex)
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(
            RectF(0f, 0f, size.toFloat(), size.toFloat()),
            cornerPx,
            cornerPx,
            borderPaint
        )
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.parseColor(fillHex)
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(
            RectF(borderPx, borderPx, size - borderPx, size - borderPx),
            (cornerPx - borderPx).coerceAtLeast(2f),
            (cornerPx - borderPx).coerceAtLeast(2f),
            fillPaint
        )
    }

    val glyphColor = AndroidColor.parseColor(glyphHex)
    val glyphPx = glyphDp * density
    val half = glyphPx * 0.5f
    val cx = size * 0.5f
    val cy = size * 0.5f
    val glyphRect = RectF(cx - half, cy - half, cx + half, cy + half)

    if (cat == "lodge") {
        val drawable = ContextCompat.getDrawable(context, R.drawable.ms_home)?.mutate()
        if (drawable != null) {
            drawable.setTint(glyphColor)
            drawable.setBounds(
                glyphRect.left.roundToInt(),
                glyphRect.top.roundToInt(),
                glyphRect.right.roundToInt(),
                glyphRect.bottom.roundToInt()
            )
            drawable.draw(canvas)
        }
    } else {
        drawImageVectorOntoCanvas(poiIconFor(cat), canvas, glyphRect, glyphColor)
    }
    return bitmap
}

private fun drawImageVectorOntoCanvas(
    vector: ImageVector,
    canvas: Canvas,
    destRect: RectF,
    color: Int
) {
    val vw = vector.viewportWidth.takeIf { it > 0f } ?: 24f
    val vh = vector.viewportHeight.takeIf { it > 0f } ?: 24f
    val scale = minOf(destRect.width() / vw, destRect.height() / vh)
    val offsetX = destRect.left + (destRect.width() - vw * scale) * 0.5f
    val offsetY = destRect.top + (destRect.height() - vh * scale) * 0.5f
    canvas.save()
    canvas.translate(offsetX, offsetY)
    canvas.scale(scale, scale)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.FILL
    }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
    }

    fun drawGroup(group: VectorGroup) {
        canvas.save()
        val hasTransform = group.translationX != 0f ||
            group.translationY != 0f ||
            group.rotation != 0f ||
            group.scaleX != 1f ||
            group.scaleY != 1f
        if (hasTransform) {
            canvas.translate(group.translationX, group.translationY)
            canvas.translate(group.pivotX, group.pivotY)
            canvas.rotate(group.rotation)
            canvas.scale(group.scaleX, group.scaleY)
            canvas.translate(-group.pivotX, -group.pivotY)
        }
        for (i in 0 until group.size) {
            when (val node = group[i]) {
                is VectorGroup -> drawGroup(node)
                is VectorPath -> {
                    val path = PathParser().addPathNodes(node.pathData).toPath().asAndroidPath()
                    path.fillType = if (node.pathFillType == PathFillType.EvenOdd) {
                        Path.FillType.EVEN_ODD
                    } else {
                        Path.FillType.WINDING
                    }
                    if (node.fill != null && node.fillAlpha > 0f) {
                        fillPaint.alpha = (node.fillAlpha * 255f).roundToInt().coerceIn(0, 255)
                        canvas.drawPath(path, fillPaint)
                    }
                    if (node.stroke != null && node.strokeAlpha > 0f && node.strokeLineWidth > 0f) {
                        strokePaint.alpha = (node.strokeAlpha * 255f).roundToInt().coerceIn(0, 255)
                        strokePaint.strokeWidth = node.strokeLineWidth
                        canvas.drawPath(path, strokePaint)
                    }
                }
            }
        }
        canvas.restore()
    }

    drawGroup(vector.root)
    canvas.restore()
}

private fun buildTwinPinePath(cx: Float, cy: Float, span: Float): Path = Path().apply {
    // Primary taller pine on left, secondary pine slightly right/back
    val x1 = cx - span * 0.16f
    val yTop1 = cy - span * 0.44f
    val yBot1 = cy + span * 0.34f
    moveTo(x1, yTop1)
    lineTo(x1 + span * 0.24f, cy - span * 0.04f)
    lineTo(x1 + span * 0.11f, cy - span * 0.04f)
    lineTo(x1 + span * 0.30f, yBot1)
    lineTo(x1 - span * 0.30f, yBot1)
    lineTo(x1 - span * 0.11f, cy - span * 0.04f)
    lineTo(x1 - span * 0.24f, cy - span * 0.04f)
    close()

    val tw = span * 0.06f
    addRect(x1 - tw, yBot1 - 0.5f, x1 + tw, cy + span * 0.46f, Path.Direction.CW)

    val x2 = cx + span * 0.22f
    val yTop2 = cy - span * 0.26f
    val yBot2 = cy + span * 0.36f
    moveTo(x2, yTop2)
    lineTo(x2 + span * 0.22f, yBot2)
    lineTo(x2 - span * 0.22f, yBot2)
    close()
    addRect(x2 - tw * 0.85f, yBot2 - 0.5f, x2 + tw * 0.85f, cy + span * 0.46f, Path.Direction.CW)
}

private fun buildMogulWavePath(destRect: RectF): Path {
    // Exact 24x24 twin-mound curve matching R.drawable.ms_moguls
    val raw = PathParser()
        .parsePathString(
            "M2.2,16.2C3.8,9.5 5.2,7.5 7.2,7.5C9.0,7.5 10.4,12.5 12.0,12.5C13.6,12.5 15.0,7.5 16.8,7.5C18.8,7.5 20.2,9.5 21.8,16.2A1.25,1.25 0 0,1 19.4,16.9C18.2,12.2 17.5,10.2 16.8,10.2C15.8,10.2 14.3,15.2 12.0,15.2C9.7,15.2 8.2,10.2 7.2,10.2C6.5,10.2 5.8,12.2 4.6,16.9A1.25,1.25 0 0,1 2.2,16.2Z"
        )
        .toPath()
        .asAndroidPath()
    val scale = minOf(destRect.width() / 24f, destRect.height() / 24f)
    val dx = destRect.left + (destRect.width() - 24f * scale) * 0.5f
    val dy = destRect.top + (destRect.height() - 24f * scale) * 0.5f
    val m = Matrix().apply {
        postScale(scale, scale)
        postTranslate(dx, dy)
    }
    raw.transform(m)
    return raw
}

internal fun drawRunAttrGladeBitmap(
    density: Float,
    isNight: Boolean,
    isAerial: Boolean = false
): Bitmap {
    val size = (17f * density).roundToInt().coerceAtLeast(17)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val path = buildTwinPinePath(size * 0.5f, size * 0.5f, size - 4.2f * density)

    val haloHex = if (isNight || isAerial) "#0B1017" else "#FFFFFF"
    val fillHex = when {
        isAerial -> "#2EE07D"
        isNight -> "#4ADE80"
        else -> "#1E5E3A"
    }
    canvas.drawPath(
        path,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.parseColor(haloHex)
            style = Paint.Style.FILL_AND_STROKE
            strokeWidth = 3.2f * density
            strokeJoin = Paint.Join.ROUND
        }
    )
    canvas.drawPath(
        path,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.parseColor(fillHex)
            style = Paint.Style.FILL
        }
    )
    return bitmap
}

internal fun drawRunAttrMogulBitmap(
    density: Float,
    isNight: Boolean,
    isAerial: Boolean = false
): Bitmap {
    val size = (17f * density).roundToInt().coerceAtLeast(17)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val inset = 2.0f * density
    val path = buildMogulWavePath(RectF(inset, inset, size - inset, size - inset))

    val haloHex = if (isNight || isAerial) "#0B1017" else "#FFFFFF"
    val fillHex = when {
        isAerial -> "#F8FAFC"
        isNight -> "#CBD5E1"
        else -> "#4A5968"
    }
    canvas.drawPath(
        path,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.parseColor(haloHex)
            style = Paint.Style.FILL_AND_STROKE
            strokeWidth = 3.2f * density
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
    )
    canvas.drawPath(
        path,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.parseColor(fillHex)
            style = Paint.Style.FILL
        }
    )
    return bitmap
}

internal fun drawRunAttrLitBitmap(
    density: Float,
    isNight: Boolean,
    isAerial: Boolean = false
): Bitmap {
    val size = (17f * density).roundToInt().coerceAtLeast(17)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val cx = size * 0.5f
    val cy = size * 0.44f
    val r = size * 0.22f
    val bulbPath = Path().apply {
        addCircle(cx, cy, r, Path.Direction.CW)
        addRoundRect(
            RectF(cx - r * 0.56f, cy + r * 0.65f, cx + r * 0.56f, cy + r * 1.48f),
            1.4f * density,
            1.4f * density,
            Path.Direction.CW
        )
    }

    val haloHex = if (isNight || isAerial) "#0B1017" else "#FFFFFF"
    val fillHex = if (isNight || isAerial) "#FBBF24" else "#D97706"
    canvas.drawPath(
        bulbPath,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.parseColor(haloHex)
            style = Paint.Style.FILL_AND_STROKE
            strokeWidth = 3.2f * density
            strokeJoin = Paint.Join.ROUND
        }
    )
    canvas.drawPath(
        bulbPath,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.parseColor(fillHex)
            style = Paint.Style.FILL
        }
    )
    return bitmap
}

internal fun drawPatternGladeBitmap(
    density: Float,
    isNight: Boolean,
    isAerial: Boolean = false
): Bitmap {
    val size = (36f * density).roundToInt().coerceAtLeast(36)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val fillHex = when {
        isAerial -> "#2EE07D"
        isNight -> "#4ADE80"
        else -> "#1E5E3A"
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(fillHex)
        alpha = 165
        style = Paint.Style.FILL
    }
    val span = 11.5f * density
    canvas.drawPath(buildTwinPinePath(size * 0.25f, size * 0.25f, span), paint)
    canvas.drawPath(buildTwinPinePath(size * 0.75f, size * 0.75f, span), paint)
    return bitmap
}

internal fun drawPatternMogulBitmap(
    density: Float,
    isNight: Boolean,
    isAerial: Boolean = false
): Bitmap {
    val size = (32f * density).roundToInt().coerceAtLeast(32)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val fillHex = when {
        isAerial -> "#F8FAFC"
        isNight -> "#CBD5E1"
        else -> "#475569"
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(fillHex)
        alpha = 165
        style = Paint.Style.FILL
    }
    val glyphW = 12f * density
    val half = glyphW * 0.5f
    val centers = listOf(size * 0.25f to size * 0.28f, size * 0.75f to size * 0.78f)
    for ((cx, cy) in centers) {
        canvas.drawPath(buildMogulWavePath(RectF(cx - half, cy - half, cx + half, cy + half)), paint)
    }
    return bitmap
}
