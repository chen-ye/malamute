package com.malamute.ski.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Path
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
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.RouteStepBuilder
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.routing.StepKind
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
        val lon: Double
    ) : MapTapTarget

    data class Bowl(
        val bowl: BowlPolygon,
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

private const val LAYER_CLOSED_BACKING = "closed-edges-backing"
private const val LAYER_CLOSED_HATCH = "closed-edges-hatch"
private const val LAYER_CLOSED_BADGE = "closed-edges-badge"
private const val LAYER_AVOIDED_BACKING = "avoided-edges-backing"
private const val LAYER_AVOIDED_HATCH = "avoided-edges-hatch"
private const val LAYER_AVOIDED_BADGE = "avoided-edges-badge"
private const val LAYER_ALT_ROUTES = "alt-routes-line"
private const val LAYER_ACTIVE_CASING = "active-route-casing"
private const val LAYER_ACTIVE_CORE = "active-route-core"
private const val LAYER_ACTIVE_LIFT_CASING = "active-route-lift-casing"
private const val LAYER_ACTIVE_LIFT_CORE = "active-route-lift-core"
private const val LAYER_ACTIVE_CHEVRONS = "active-route-chevrons"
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
    isUphillLift: Boolean = false,
    userBearingDeg: Double? = null,
    centerTriggerNonce: Int = 0,
    isNetworkValidated: Boolean = true,
    worldBasemapEnabled: Boolean = true,
    onAerialTileErrorChanged: (Boolean) -> Unit = {}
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
    var appliedNightMode by remember { mutableStateOf<Boolean?>(null) }
    var packMinZoomFloor by remember { mutableDoubleStateOf(8.5) }
    var mapViewSize by remember { mutableStateOf(0 to 0) }
    var hasAppliedInitialCamera by remember { mutableStateOf(false) }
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

        val nightAtLoad = latestIsNight
        val lightingAtLoad = latestLightingMode
        val (baseBuilder, detectedMinZoomFloor) = when {
            styleUri.trimStart().startsWith("{") -> {
                Style.Builder().fromJson(styleUri) to 8.5
            }
            styleUri.startsWith("file:") -> {
                val (loadedJson, floor) = withContext(Dispatchers.IO) {
                    val jsonText = runCatching { File(URI(styleUri)).readText() }.getOrNull()
                    val detectedFloor = detectPackMinZoomFloor(styleUri)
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
                Style.Builder().fromUri(styleUri) to 8.5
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
        val builder = registerAllStyleSprites(baseBuilder, context, density, nightAtLoad)
        map.setStyle(builder) { style ->
            if (destroyed.get() || styleLoadTokenRef.get() != myToken) return@setStyle
            loadedStyleUri = styleUri
            loadedStyleLightingMode = lightingAtLoad
            applyHillshadeVisibility(
                style,
                latestHillshadeVisible && latestLightingMode != MapLightingMode.AERIAL
            )
            ensureOverlayLayers(style, context, latestIsNight)
            if (latestIsNight != nightAtLoad) {
                applyOverlayThemeColors(style, context, latestIsNight)
            }
            appliedNightMode = latestIsNight
            updateOverlaySources(
                style = style,
                graph = latestGraph,
                overlay = latestOverlay,
                candidateRoutes = latestRoutes,
                selectedRouteIndex = latestSelectedRouteIndex,
                pinnedLocation = latestPinnedLocation,
                userLocation = latestUserLocation,
                userBearingDeg = latestUserBearingDeg
            )
            styleGeneration++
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

    LaunchedEffect(
        mapLibreMap,
        styleGeneration,
        graph,
        graphOverlay,
        candidateRoutes,
        selectedRouteIndex,
        pinnedLocation,
        userLocation,
        userBearingDeg,
        isNight
    ) {
        val map = mapLibreMap ?: return@LaunchedEffect
        map.getStyle { style ->
            if (destroyed.get() || !style.isFullyLoaded) return@getStyle
            ensureOverlayLayers(style, context, isNight)
            if (appliedNightMode != isNight) {
                applyOverlayThemeColors(style, context, isNight)
                appliedNightMode = isNight
            }
            updateOverlaySources(
                style = style,
                graph = graph,
                overlay = graphOverlay,
                candidateRoutes = candidateRoutes,
                selectedRouteIndex = selectedRouteIndex,
                pinnedLocation = pinnedLocation,
                userLocation = userLocation,
                userBearingDeg = userBearingDeg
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

private fun detectPackMinZoomFloor(styleUri: String): Double {
    if (!styleUri.startsWith("file:")) return 8.5
    val packDir = runCatching { File(URI(styleUri)).parentFile }.getOrNull() ?: return 8.5
    if (!File(packDir, "manifest.json").isFile) return 8.5
    val vectorFile = File(packDir, "vector.mbtiles")
    if (!vectorFile.isFile) return 8.5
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

    // 8. Context labels placed STRICTLY BELOW .skipack labels (and with symbolSortKey=10f so resort labels win collision)
    val firstLabelOrBadgeId: String? = listOf(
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

private fun applyCartographySprites(style: Style, density: Float, isNight: Boolean) {
    style.addImage(IMG_LIFT_UPHILL_CHEVRON, drawLiftUphillChevronBitmap(density, isNight, isAerial = false))
    style.addImage(IMG_PEAK_TRIANGLE, drawPeakTriangleBitmap(density, isNight, isAerial = false))
    style.addImage(IMG_LODGE_MARKER, drawLodgeMarkerBitmap(density, isNight, isAerial = false))
}

private fun registerAllStyleSprites(
    builder: Style.Builder,
    context: Context,
    density: Float,
    isNight: Boolean
): Style.Builder {
    val sprites = buildAllStyleSpritesMap(context, density, isNight)
    var b = builder
    for ((id, bmp) in sprites) {
        b = b.withImage(id, bmp)
    }
    return b
}

private fun buildAllStyleSpritesMap(
    context: Context,
    density: Float,
    isNight: Boolean
): Map<String, Bitmap> = linkedMapOf(
    IMG_DIFF_NA_GREEN to drawDifficultyCircleSprite(density, "#15844A"),
    IMG_DIFF_NA_BLUE to drawNaBlueSquareSprite(density),
    IMG_DIFF_NA_BLACK to drawNaBlackDiamondSprite(density),
    IMG_DIFF_NA_DOUBLE_BLACK to drawNaDoubleBlackSprite(density),
    IMG_DIFF_NA_PARK to drawParkOvalSprite(density),
    IMG_DIFF_EU_GREEN to drawDifficultyCircleSprite(density, "#15844A"),
    IMG_DIFF_EU_BLUE to drawDifficultyCircleSprite(density, "#0E63E5"),
    IMG_DIFF_EU_RED to drawDifficultyCircleSprite(density, "#D92626"),
    IMG_DIFF_EU_BLACK to drawDifficultyCircleSprite(density, "#18202A"),
    IMG_DIFF_EU_PARK to drawParkOvalSprite(density),
    IMG_LIFT_UPHILL_CHEVRON to drawLiftUphillChevronBitmap(density, isNight, isAerial = false),
    IMG_PEAK_TRIANGLE to drawPeakTriangleBitmap(density, isNight, isAerial = false),
    IMG_LODGE_MARKER to drawLodgeMarkerBitmap(density, isNight, isAerial = false),
    IMG_LIFTS_ARROWS_AERIAL to drawLiftUphillChevronBitmap(density, isNight = false, isAerial = true),
    IMG_PEAK_TRIANGLE_AERIAL to drawPeakTriangleBitmap(density, isNight = false, isAerial = true),
    IMG_LODGE_MARKER_AERIAL to drawLodgeMarkerBitmap(density, isNight = false, isAerial = true),
    IMG_CLOSED_BADGE to drawClosedPillBadgeBitmap(density),
    IMG_AVOIDED_BADGE to drawAvoidedPillBadgeBitmap(density, isNight),
    IMG_ROUTE_CHEVRON to drawRouteChevronBitmap(density),
    IMG_DEST_PIN to drawDestPinBitmap(context, density, isNight),
    IMG_ORIGIN_PUCK to drawOriginPuckBitmap(density, isNight),
    IMG_ORIGIN_PUCK_DIR to drawOriginPuckDirBitmap(density, isNight)
)

private fun ensureOverlayLayers(style: Style, context: Context, isNight: Boolean) {
    val density = context.resources.displayMetrics.density
    for ((id, bmp) in buildAllStyleSpritesMap(context, density, isNight)) {
        if (style.getImage(id) == null) {
            style.addImage(id, bmp)
        }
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
            PropertyFactory.lineColor(AndroidColor.parseColor(if (isNight) "#F25A5A" else "#D92626")),
            PropertyFactory.lineDasharray(arrayOf(1.8f, 1.4f)),
            PropertyFactory.lineCap(Property.LINE_CAP_BUTT),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        ).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString")))
    )

    // 1b. Session avoided edges line layers (Style A: Slate Ink backing + chalk/slate dashed hatch, below bowls-labels)
    addUnderLabelLayer(
        LineLayer(LAYER_AVOIDED_BACKING, SRC_AVOIDED_EDGES).withProperties(
            PropertyFactory.lineWidth(8f),
            PropertyFactory.lineColor(AndroidColor.parseColor(if (isNight) "#0B1017" else "#111821")),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        ).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString")))
    )
    addUnderLabelLayer(
        LineLayer(LAYER_AVOIDED_HATCH, SRC_AVOIDED_EDGES).withProperties(
            PropertyFactory.lineWidth(4.5f),
            PropertyFactory.lineColor(AndroidColor.parseColor(if (isNight) "#94A3B8" else "#E8EEF3")),
            PropertyFactory.lineDasharray(arrayOf(1.4f, 1.4f)),
            PropertyFactory.lineCap(Property.LINE_CAP_BUTT),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        ).withFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString")))
    )

    // 2. Alternate (unselected) candidate routes (below bowls-labels)
    addUnderLabelLayer(
        LineLayer(LAYER_ALT_ROUTES, SRC_ALT_ROUTES).withProperties(
            PropertyFactory.lineWidth(4.0f),
            PropertyFactory.lineColor(AndroidColor.parseColor(if (isNight) "#8B99AA" else "#586675")),
            PropertyFactory.lineOpacity(0.65f),
            PropertyFactory.lineDasharray(arrayOf(2.0f, 1.5f)),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        )
    )

    // 3. Active selected route casing + ski core + lift hollow dashed styling + chevrons
    //    Strictly below bowls-labels / runs-badges / runs-labels / lifts-labels (DESIGN.md §390)
    addUnderLabelLayer(
        LineLayer(LAYER_ACTIVE_CASING, SRC_ACTIVE_ROUTE).withProperties(
            PropertyFactory.lineWidth(11.0f),
            PropertyFactory.lineColor(AndroidColor.parseColor(if (isNight) "#10151C" else "#FFFFFF")),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        )
    )
    addUnderLabelLayer(
        LineLayer(LAYER_ACTIVE_CORE, SRC_ACTIVE_ROUTE).withProperties(
            PropertyFactory.lineWidth(6.5f),
            PropertyFactory.lineColor(AndroidColor.parseColor(if (isNight) "#E5457B" else "#B81D52")),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        ).withFilter(Expression.eq(Expression.get("leg_kind"), Expression.literal("ski")))
    )
    addUnderLabelLayer(
        LineLayer(LAYER_ACTIVE_LIFT_CASING, SRC_ACTIVE_ROUTE).withProperties(
            PropertyFactory.lineWidth(7.5f),
            PropertyFactory.lineColor(AndroidColor.parseColor(if (isNight) "#E5457B" else "#B81D52")),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        ).withFilter(Expression.eq(Expression.get("leg_kind"), Expression.literal("lift")))
    )
    addUnderLabelLayer(
        LineLayer(LAYER_ACTIVE_LIFT_CORE, SRC_ACTIVE_ROUTE).withProperties(
            PropertyFactory.lineWidth(3.5f),
            PropertyFactory.lineColor(AndroidColor.parseColor(if (isNight) "#10151C" else "#FFFFFF")),
            PropertyFactory.lineDasharray(arrayOf(2.0f, 1.6f)),
            PropertyFactory.lineCap(Property.LINE_CAP_BUTT),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        ).withFilter(Expression.eq(Expression.get("leg_kind"), Expression.literal("lift")))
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
        ).withFilter(Expression.eq(Expression.get("leg_kind"), Expression.literal("ski")))
    )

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

private fun applyOverlayThemeColors(style: Style, context: Context, isNight: Boolean) {
    val density = context.resources.displayMetrics.density
    applyCartographySprites(style, density, isNight)
    style.addImage(IMG_AVOIDED_BADGE, drawAvoidedPillBadgeBitmap(density, isNight))
    style.addImage(IMG_DEST_PIN, drawDestPinBitmap(context, density, isNight))
    style.addImage(IMG_ORIGIN_PUCK, drawOriginPuckBitmap(density, isNight))
    style.addImage(IMG_ORIGIN_PUCK_DIR, drawOriginPuckDirBitmap(density, isNight))
    style.getLayerAs<LineLayer>(LAYER_CLOSED_HATCH)?.setProperties(
        PropertyFactory.lineColor(AndroidColor.parseColor(if (isNight) "#F25A5A" else "#D92626"))
    )
    style.getLayerAs<LineLayer>(LAYER_AVOIDED_BACKING)?.setProperties(
        PropertyFactory.lineColor(AndroidColor.parseColor(if (isNight) "#0B1017" else "#111821"))
    )
    style.getLayerAs<LineLayer>(LAYER_AVOIDED_HATCH)?.setProperties(
        PropertyFactory.lineColor(AndroidColor.parseColor(if (isNight) "#94A3B8" else "#E8EEF3"))
    )
    style.getLayerAs<LineLayer>(LAYER_ALT_ROUTES)?.setProperties(
        PropertyFactory.lineColor(AndroidColor.parseColor(if (isNight) "#8B99AA" else "#586675"))
    )
    style.getLayerAs<LineLayer>(LAYER_ACTIVE_CASING)?.setProperties(
        PropertyFactory.lineColor(AndroidColor.parseColor(if (isNight) "#10151C" else "#FFFFFF"))
    )
    style.getLayerAs<LineLayer>(LAYER_ACTIVE_CORE)?.setProperties(
        PropertyFactory.lineColor(AndroidColor.parseColor(if (isNight) "#E5457B" else "#B81D52"))
    )
    style.getLayerAs<LineLayer>(LAYER_ACTIVE_LIFT_CASING)?.setProperties(
        PropertyFactory.lineColor(AndroidColor.parseColor(if (isNight) "#E5457B" else "#B81D52"))
    )
    style.getLayerAs<LineLayer>(LAYER_ACTIVE_LIFT_CORE)?.setProperties(
        PropertyFactory.lineColor(AndroidColor.parseColor(if (isNight) "#10151C" else "#FFFFFF"))
    )
}

private fun updateOverlaySources(
    style: Style,
    graph: SkiGraph?,
    overlay: GraphOverlay,
    candidateRoutes: List<SkiRoute>,
    selectedRouteIndex: Int,
    pinnedLocation: GeoPoint?,
    userLocation: GeoPoint?,
    userBearingDeg: Double? = null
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

    // 2. Candidate & active routes (split selected route per step into leg_kind = "lift" | "ski")
    val altFeatures = ArrayList<Feature>()
    val activeFeatures = ArrayList<Feature>()
    val selectedRoute = if (candidateRoutes.isNotEmpty()) {
        val safeIdx = selectedRouteIndex.coerceIn(0, candidateRoutes.lastIndex)
        candidateRoutes.forEachIndexed { idx, route ->
            if (idx == safeIdx) {
                var currentLegKind: String? = null
                var currentCoords = ArrayList<Point>()

                fun flushActiveLeg() {
                    val kind = currentLegKind ?: return
                    if (currentCoords.size >= 2) {
                        val f = Feature.fromGeometry(LineString.fromLngLats(currentCoords))
                        f.addStringProperty("leg_kind", kind)
                        activeFeatures += f
                    }
                    currentCoords = ArrayList()
                }

                for (step in route.steps) {
                    if (step.kind == StepKind.ARRIVE || step.geometry.size < 2) continue
                    val legKind = if (step.kind == StepKind.LIFT) "lift" else "ski"
                    if (legKind != currentLegKind) {
                        flushActiveLeg()
                        currentLegKind = legKind
                    }
                    for (pt in step.geometry) {
                        val mapPt = Point.fromLngLat(pt.lon, pt.lat)
                        if (currentCoords.isEmpty() || currentCoords.last() != mapPt) {
                            currentCoords += mapPt
                        }
                    }
                }
                flushActiveLeg()

                if (activeFeatures.isEmpty() && route.geometry.size >= 2) {
                    val pts = route.geometry.map { Point.fromLngLat(it.lon, it.lat) }
                    val f = Feature.fromGeometry(LineString.fromLngLats(pts))
                    f.addStringProperty("leg_kind", "ski")
                    activeFeatures += f
                }
            } else if (route.geometry.size >= 2) {
                val pts = route.geometry.map { Point.fromLngLat(it.lon, it.lat) }
                altFeatures += Feature.fromGeometry(LineString.fromLngLats(pts))
            }
        }
        candidateRoutes[safeIdx]
    } else {
        null
    }
    style.getSourceAs<GeoJsonSource>(SRC_ALT_ROUTES)
        ?.setGeoJson(FeatureCollection.fromFeatures(altFeatures))
    style.getSourceAs<GeoJsonSource>(SRC_ACTIVE_ROUTE)
        ?.setGeoJson(FeatureCollection.fromFeatures(activeFeatures))

    // 3. Origin & destination pins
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

private fun resolveMapTapTarget(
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
    val rendered = map.queryRenderedFeatures(hitRect, "runs-stroke", "lifts", "lifts-gondola", "lifts-surface")
        .filter { f -> f.hasProperty("logical_entity_id") && !f.getStringProperty("logical_entity_id").isNullOrBlank() }

    if (rendered.isNotEmpty()) {
        val ranked = if (graph != null) {
            rendered.map { feature ->
                val eid = feature.getStringProperty("logical_entity_id")
                val proj = projectTapOntoEntity(graph, eid, latLng.latitude, latLng.longitude)
                Triple(feature, proj?.first ?: GeoPoint(latLng.latitude, latLng.longitude), proj?.second ?: Double.MAX_VALUE)
            }.minByOrNull { it.third }!!
        } else {
            Triple(rendered.first(), GeoPoint(latLng.latitude, latLng.longitude), 0.0)
        }

        val bestFeature = ranked.first
        val snappedPt = ranked.second
        val entityId = bestFeature.getStringProperty("logical_entity_id")
        val layerType = if (bestFeature.hasProperty("layer_type")) {
            bestFeature.getStringProperty("layer_type")
        } else {
            null
        }
        val graphEdge = graph?.edgesByLogicalEntityId?.get(entityId)
            ?.firstOrNull()
            ?.let { graph.edges[it] }
        val isLift = entityId.startsWith("lift:") ||
            layerType in setOf("lifts", "lifts-gondola", "lifts-surface") ||
            graphEdge?.edgeKind?.isLiftFamily == true
        val rawName = when {
            bestFeature.hasProperty("name") && !bestFeature.getStringProperty("name").isNullOrBlank() ->
                bestFeature.getStringProperty("name")
            graphEdge != null && graphEdge.name.isNotBlank() -> graphEdge.name
            isLift -> "Lift"
            else -> "Trail"
        }
        val pisteRef = when {
            bestFeature.hasProperty("piste_ref") && !bestFeature.getStringProperty("piste_ref").isNullOrBlank() ->
                bestFeature.getStringProperty("piste_ref")
            graphEdge != null -> graphEdge.pisteRef
            else -> ""
        }
        val difficulty = when {
            isLift -> RawDifficulty.LIFT
            bestFeature.hasProperty("difficulty") && !bestFeature.getStringProperty("difficulty").isNullOrBlank() ->
                RawDifficulty.parse(bestFeature.getStringProperty("difficulty"))
            graphEdge != null -> graphEdge.difficulty
            else -> RawDifficulty.BLUE
        }
        val displayName = RouteStepBuilder.formatEntityDisplayName(
            name = rawName,
            difficulty = difficulty,
            isLift = isLift,
            gradingSystem = graph?.manifest?.grading_system ?: GradingSystem.NA
        )
        return MapTapTarget.Edge(
            logicalEntityId = entityId,
            name = displayName,
            difficulty = difficulty,
            pisteRef = pisteRef,
            isLift = isLift,
            lat = snappedPt.lat,
            lon = snappedPt.lon
        )
    }

    val bowl = graph?.bowls?.firstOrNull { it.contains(latLng.latitude, latLng.longitude) }
    if (bowl != null) {
        return MapTapTarget.Bowl(
            bowl = bowl,
            lat = latLng.latitude,
            lon = latLng.longitude
        )
    }

    return MapTapTarget.Pin(lat = latLng.latitude, lon = latLng.longitude)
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

private fun drawDifficultyCircleSprite(density: Float, fillHex: String): Bitmap {
    val size = (18f * density).roundToInt().coerceAtLeast(18)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val c = size / 2f

    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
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

private fun drawNaBlueSquareSprite(density: Float): Bitmap {
    val size = (18f * density).roundToInt().coerceAtLeast(18)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val outerInset = 1.2f * density
    val innerInset = 3.0f * density

    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        style = Paint.Style.FILL
    }
    canvas.drawRoundRect(
        RectF(outerInset, outerInset, size - outerInset, size - outerInset),
        3.6f * density,
        3.6f * density,
        haloPaint
    )

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor("#0E63E5")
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

private fun drawNaBlackDiamondSprite(density: Float): Bitmap {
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
        color = AndroidColor.WHITE
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = 3.2f * density
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(diamond, haloPaint)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor("#18202A")
        style = Paint.Style.FILL
    }
    canvas.drawPath(diamond, fillPaint)
    return bitmap
}

private fun drawNaDoubleBlackSprite(density: Float): Bitmap {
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
        color = AndroidColor.WHITE
        style = Paint.Style.FILL_AND_STROKE
        strokeWidth = 3.2f * density
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(leftPath, haloPaint)
    canvas.drawPath(rightPath, haloPaint)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor("#18202A")
        style = Paint.Style.FILL
    }
    canvas.drawPath(leftPath, fillPaint)
    canvas.drawPath(rightPath, fillPaint)
    return bitmap
}

private fun drawParkOvalSprite(density: Float): Bitmap {
    val w = (20f * density).roundToInt().coerceAtLeast(20)
    val h = (16f * density).roundToInt().coerceAtLeast(16)
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val outerInset = 1.2f * density
    val innerInset = 3.0f * density

    val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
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
private fun drawAvoidedPillBadgeBitmap(density: Float, isNight: Boolean): Bitmap {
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
        color = AndroidColor.parseColor(if (isNight) "#253040" else "#111821")
        style = Paint.Style.FILL
    }
    canvas.drawRoundRect(innerRect, pillH / 2f, pillH / 2f, fillPaint)

    val fm = textPaint.fontMetrics
    val baseline = totalH / 2f - (fm.ascent + fm.descent) / 2f
    canvas.drawText(label, totalW / 2f, baseline, textPaint)
    return bitmap
}

/**
 * Draws a crisp white forward chevron pointing RIGHT (+X east) so MapLibre
 * SYMBOL_PLACEMENT_LINE + ICON_ROTATION_ALIGNMENT_MAP aligns it along polyline direction.
 */
private fun drawRouteChevronBitmap(density: Float): Bitmap {
    val size = (16f * density).roundToInt().coerceAtLeast(16)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val path = Path().apply {
        moveTo(size * 0.30f, size * 0.22f)
        lineTo(size * 0.72f, size * 0.50f)
        lineTo(size * 0.30f, size * 0.78f)
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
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
private fun drawDestPinBitmap(context: Context, density: Float, isNight: Boolean): Bitmap {
    val w = (32f * density).roundToInt().coerceAtLeast(32)
    val h = (40f * density).roundToInt().coerceAtLeast(40)
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    if (!isNight) {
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
        bodyDrawable.setTint(AndroidColor.parseColor(if (isNight) "#E5457B" else "#B81D52"))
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
 * Draws the declarative `peak-triangle` / `peak-triangle-aerial` alpine summit marker with a 2dp halo.
 */
private fun drawPeakTriangleBitmap(
    density: Float,
    isNight: Boolean,
    isAerial: Boolean = false
): Bitmap {
    val size = (14f * density).roundToInt().coerceAtLeast(14)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val triangle = Path().apply {
        moveTo(size * 0.50f, size * 0.18f)
        lineTo(size * 0.84f, size * 0.80f)
        lineTo(size * 0.16f, size * 0.80f)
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
        style = Paint.Style.STROKE
        strokeWidth = (if (isAerial) 3.4f else 3.2f) * density
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(triangle, haloPaint)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(fillColor)
        style = Paint.Style.FILL
    }
    canvas.drawPath(triangle, fillPaint)

    val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(haloColor)
        style = Paint.Style.FILL
    }
    canvas.drawCircle(size * 0.50f, size * 0.61f, 1.15f * density, dotPaint)
    return bitmap
}

/**
 * Draws the declarative `lodge-marker` / `lodge-marker-aerial` pitched-roof alpine chalet emblem with a 2dp halo.
 */
private fun drawLodgeMarkerBitmap(
    density: Float,
    isNight: Boolean,
    isAerial: Boolean = false
): Bitmap {
    val size = (16f * density).roundToInt().coerceAtLeast(16)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    val house = Path().apply {
        moveTo(size * 0.50f, size * 0.18f)
        lineTo(size * 0.86f, size * 0.48f)
        lineTo(size * 0.76f, size * 0.48f)
        lineTo(size * 0.76f, size * 0.82f)
        lineTo(size * 0.24f, size * 0.82f)
        lineTo(size * 0.24f, size * 0.48f)
        lineTo(size * 0.14f, size * 0.48f)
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
        style = Paint.Style.STROKE
        strokeWidth = (if (isAerial) 3.4f else 3.2f) * density
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(house, haloPaint)

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(fillColor)
        style = Paint.Style.FILL
    }
    canvas.drawPath(house, fillPaint)

    val doorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AndroidColor.parseColor(haloColor)
        style = Paint.Style.FILL
    }
    canvas.drawRect(
        size * 0.43f,
        size * 0.56f,
        size * 0.57f,
        size * 0.82f,
        doorPaint
    )
    return bitmap
}

/**
 * Draws a white-haloed rider origin puck with Slate Ink ring and Alpenglow core.
 */
private fun drawOriginPuckBitmap(density: Float, isNight: Boolean): Bitmap {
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
        color = AndroidColor.parseColor(if (isNight) "#E5457B" else "#B81D52")
        style = Paint.Style.FILL
    }
    canvas.drawCircle(c, c, size * 0.24f, corePaint)
    return bitmap
}

/**
 * Draws a 20% Alpenglow heading cone + directional arrow pointing UP (0 deg North)
 * around the origin puck for map-aligned bearing rotation.
 */
private fun drawOriginPuckDirBitmap(density: Float, isNight: Boolean): Bitmap {
    val size = (56f * density).roundToInt().coerceAtLeast(56)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val c = size / 2f

    val coneR = 26f * density
    val conePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (isNight) {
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
        color = AndroidColor.parseColor(if (isNight) "#E5457B" else "#B81D52")
        style = Paint.Style.FILL
    }
    canvas.drawPath(arrow, arrowFillPaint)
    return bitmap
}
