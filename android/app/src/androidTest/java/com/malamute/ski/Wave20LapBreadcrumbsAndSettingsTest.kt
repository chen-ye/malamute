package com.malamute.ski

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.malamute.ski.diag.NavDiagEntry
import com.malamute.ski.diag.NavDiagEventType
import com.malamute.ski.diag.NavDiagSummary
import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.EdgeKind
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.map.IMG_BREADCRUMB_BEAD
import com.malamute.ski.map.LAYER_BREADCRUMBS_BEADS
import com.malamute.ski.map.LAYER_BREADCRUMBS_CASING
import com.malamute.ski.map.LAYER_BREADCRUMBS_THREAD
import com.malamute.ski.map.MapCameraMode
import com.malamute.ski.map.MapLightingMode
import com.malamute.ski.map.MapTapTarget
import com.malamute.ski.map.SRC_BREADCRUMBS
import com.malamute.ski.map.SkiMapView
import com.malamute.ski.map.drawBreadcrumbBeadBitmap
import com.malamute.ski.nav.ActiveNavUiSnapshot
import com.malamute.ski.nav.BreadcrumbTracker
import com.malamute.ski.nav.NavSessionMode
import com.malamute.ski.nav.SkiRouteAdapter
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.QueueWaitPreset
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RouteDestination
import com.malamute.ski.routing.RouteOrigin
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.routing.SkiRouter
import com.malamute.ski.routing.StepKind
import com.malamute.ski.routing.UnitSystem
import com.malamute.ski.settings.MalamutePreferencesStore
import com.malamute.ski.settings.MalamuteSettings
import com.malamute.ski.ui.components.DestinationBadgeMeta
import com.malamute.ski.ui.components.NavigationScreen
import com.malamute.ski.ui.components.RoutePreviewSheet
import com.malamute.ski.ui.components.SettingsAndWatchScreen
import com.malamute.ski.ui.theme.MalamuteColors
import com.malamute.ski.ui.theme.MalamuteTheme
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.tile.TileOperation
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class Wave20LapBreadcrumbsAndSettingsTest {

    companion object {
        private lateinit var mammoth: SkiGraph
        private lateinit var w20Dir: File
        private var additionalOutputDir: File? = null

        @JvmStatic
        @BeforeClass
        fun setUpClass() {
            val inst = InstrumentationRegistry.getInstrumentation()
            val testCtx = inst.context
            val targetCtx = inst.targetContext

            w20Dir = File(targetCtx.getExternalFilesDir(null), "w20_screenshots").apply {
                if (exists()) deleteRecursively()
                mkdirs()
            }
            additionalOutputDir = InstrumentationRegistry.getArguments()
                .getString("additionalTestOutputDir")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { raw ->
                    File(raw).apply { mkdirs() }.takeIf { it.isDirectory && it.canWrite() }
                }

            listOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.POST_NOTIFICATIONS
            ).forEach { perm ->
                runCatching { inst.uiAutomation.grantRuntimePermission(targetCtx.packageName, perm) }
            }

            val out = File(targetCtx.cacheDir, "w20-mammoth")
            if (out.exists()) out.deleteRecursively()
            testCtx.assets.open("mammoth.skipack").use { PackExtractor.extractZipToDirectory(it, out) }
            mammoth = SkiGraphStore.load(out)
        }

        @JvmStatic
        @AfterClass
        fun tearDownClass() {
            val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
            File(targetCtx.cacheDir, "w20-mammoth").deleteRecursively()
            File(targetCtx.noBackupFilesDir, "breadcrumbs").deleteRecursively()
        }
    }

    @Test
    fun verifyBreadcrumbsCartographyDayNightAerialVisibilityAndRouteFocus() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val testCtx = inst.context
        val targetCtx = inst.targetContext
        val packsRoot = File(targetCtx.filesDir, "packs")
        val breadcrumbsRoot = File(targetCtx.noBackupFilesDir, "breadcrumbs")
        val prefs = MalamutePreferencesStore(targetCtx)
        val origSettings = prefs.load()
        val origProfile = prefs.loadRiderProfile()

        try {
            if (packsRoot.exists()) packsRoot.deleteRecursively()
            if (breadcrumbsRoot.exists()) breadcrumbsRoot.deleteRecursively()

            val extracted = testCtx.assets.open("mammoth.skipack").use { input ->
                PackExtractor.extractSkipack(targetCtx, input, verifyContentHash = true)
            }

            // Build realistic multi-leg ski-day breadcrumbs near Mammoth Main Lodge / Stump Alley
            val stumpLift = mammoth.edges.first {
                it.edgeKind == EdgeKind.LIFT_RIDE && it.name.contains("Stump Alley")
            }
            val lapRes = SkiRouter.route(
                mammoth,
                RouteOrigin.SurfacePoint(stumpLift.coords.first().lat, stumpLift.coords.first().lon),
                RouteDestination.LiftLapTarget(stumpLift.logicalEntityId, stumpLift.name),
                RiderProfile(maxDifficulty = DifficultyTier.BLACK)
            )
            val lapRoute = lapRes.routes.first()
            val runPoints = samplePolylineEveryMeters(
                lapRoute.steps.filter { it.kind == StepKind.RUN }.flatMap { it.geometry },
                stepMeters = 22.0
            ).ifEmpty { samplePolylineEveryMeters(lapRoute.geometry, 22.0) }
            val earlierRunPts = mammoth.edges
                .filter {
                    it.edgeKind == EdgeKind.RUN &&
                        it.name.equals("Main Park", ignoreCase = true) &&
                        it.coords.size >= 2
                }
                .flatMap { interpolatePolylineEveryMeters(it.coords, stepMeters = 28.0) }
                .take(22)
            val liftPoints = samplePolylineEveryMeters(stumpLift.coords, stepMeters = 25.0)
            val allPts = (liftPoints + runPoints).take(55)
            assertTrue("Expected breadcrumb points along Mammoth Stump Alley lap", allPts.size >= 12)

            val centerLat = allPts[allPts.size / 2].lat
            val centerLon = allPts[allPts.size / 2].lon

            // 1. Direct SkiMapView verification: sprite, z-order, showBreadcrumbs toggle, and active-route 0.72f attenuation
            val tracker = BreadcrumbTracker(targetCtx)
            val stepMonoNanos = 180_000_000L // 180ms * <=85 pts <= 15.3s (keep well inside LocationJumpGuard 15s max age)
            val totalFixes = earlierRunPts.size + allPts.size
            val baseMono = SystemClock.elapsedRealtimeNanos() - (totalFixes + 4) * stepMonoNanos
            val nowMs = System.currentTimeMillis()
            var fixIdx = 0
            earlierRunPts.forEachIndexed { idx, pt ->
                val loc = Location(LocationManager.GPS_PROVIDER).apply {
                    latitude = pt.lat
                    longitude = pt.lon
                    accuracy = 5.0f
                    elapsedRealtimeNanos = baseMono + fixIdx * stepMonoNanos
                    time = nowMs - 110 * 60_000L + idx * 2_000L
                }
                tracker.recordLocation("mammoth", loc, alreadyGuarded = true, resortBbox = mammoth.manifest.bbox)
                fixIdx++
            }
            val liftCount = liftPoints.size.coerceAtMost(allPts.size)
            allPts.forEachIndexed { idx, pt ->
                val isLiftLeg = idx < liftCount
                val wallBase = if (isLiftLeg) nowMs - 45 * 60_000L else nowMs - 5 * 60_000L
                val wallOffset = if (isLiftLeg) idx * 2_000L else (idx - liftCount) * 2_000L
                val loc = Location(LocationManager.GPS_PROVIDER).apply {
                    latitude = pt.lat
                    longitude = pt.lon
                    accuracy = 5.0f
                    elapsedRealtimeNanos = baseMono + fixIdx * stepMonoNanos
                    time = wallBase + wallOffset
                }
                tracker.recordLocation("mammoth", loc, alreadyGuarded = true, resortBbox = mammoth.manifest.bbox)
                fixIdx++
            }
            assertTrue("BreadcrumbTracker must record >= 10 points, got ${tracker.snapshot.value.totalPointCount}", tracker.snapshot.value.totalPointCount >= 10)
            val fc = tracker.toFeatureCollection(nowMs = nowMs)
            assertTrue("Expected GeoJSON LineString features", fc.features()?.isNotEmpty() == true)

            val density = targetCtx.resources.displayMetrics.density
            val haloY = (1.2f * density).roundToInt().coerceAtLeast(1)
            val dayBead = drawBreadcrumbBeadBitmap(density, MapLightingMode.DAYLIGHT)
            assertEquals(Color.parseColor("#006D75"), dayBead.getPixel(dayBead.width / 2, dayBead.height / 2))
            assertEquals(Color.parseColor("#FFFFFF"), dayBead.getPixel(dayBead.width / 2, haloY))
            val nightBead = drawBreadcrumbBeadBitmap(density, MapLightingMode.FLAT_LIGHT)
            assertEquals(Color.parseColor("#1ED4D8"), nightBead.getPixel(nightBead.width / 2, nightBead.height / 2))
            assertEquals(Color.parseColor("#0B1017"), nightBead.getPixel(nightBead.width / 2, haloY))
            val aerialBead = drawBreadcrumbBeadBitmap(density, MapLightingMode.AERIAL)
            assertEquals(Color.parseColor("#2CE6D8"), aerialBead.getPixel(aerialBead.width / 2, aerialBead.height / 2))
            assertEquals(Color.parseColor("#0B1017"), aerialBead.getPixel(aerialBead.width / 2, haloY))

            var showBc by mutableStateOf(true)
            var activeRoutes by mutableStateOf<List<SkiRoute>>(emptyList())
            var mapViewRef: MapView? = null
            var mapRef: MapLibreMap? = null
            val readyLatch = CountDownLatch(1)

            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { act ->
                    act.setContent {
                        SkiMapView(
                            styleUri = android.net.Uri.fromFile(extracted.daylightStyleFile).toString(),
                            cameraMode = MapCameraMode.FOLLOW_NORTH_UP,
                            center = LatLng(centerLat, centerLon),
                            zoom = 14.2,
                            graph = mammoth,
                            candidateRoutes = activeRoutes,
                            dimOffRouteTrails = true,
                            breadcrumbFeatures = fc,
                            showBreadcrumbs = showBc,
                            onMapReady = { mv, m ->
                                mapViewRef = mv
                                mapRef = m
                                readyLatch.countDown()
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                assertTrue(readyLatch.await(15, TimeUnit.SECONDS))
                val mv = mapViewRef!!
                val map = mapRef!!
                waitForMapStyleCondition(mv, map) { style ->
                    style.getSourceAs<GeoJsonSource>(SRC_BREADCRUMBS)
                        ?.querySourceFeatures(null)?.isNotEmpty() == true &&
                        style.getLayer(LAYER_BREADCRUMBS_BEADS)?.visibility?.value == Property.VISIBLE
                }

                inst.runOnMainSync {
                    val style = map.style!!
                    assertNotNull("Missing breadcrumb-bead sprite", style.getImage(IMG_BREADCRUMB_BEAD))
                    val ids = style.layers.map { it.id }
                    val liftsArrowsIdx = ids.indexOf("lifts-arrows")
                    val casingIdx = ids.indexOf(LAYER_BREADCRUMBS_CASING)
                    val threadIdx = ids.indexOf(LAYER_BREADCRUMBS_THREAD)
                    val beadsIdx = ids.indexOf(LAYER_BREADCRUMBS_BEADS)
                    val closedBackingIdx = ids.indexOf("closed-edges-backing")
                    val activeWashIdx = ids.indexOf("active-route-wash")
                    val runsLabelsIdx = ids.indexOf("runs-labels")
                    val pinsIdx = ids.indexOf("route-pins-layer")

                    assertTrue("Breadcrumbs casing must sit above lifts-arrows", casingIdx > liftsArrowsIdx)
                    assertTrue("Casing -> Thread -> Beads ordering", casingIdx < threadIdx && threadIdx < beadsIdx)
                    assertTrue("Breadcrumbs must sit below closed-edges-backing", beadsIdx < closedBackingIdx)
                    assertTrue("Breadcrumbs must sit below active-route-wash", beadsIdx < activeWashIdx)
                    assertTrue("Breadcrumbs must sit below runs-labels", beadsIdx < runsLabelsIdx)
                    assertTrue("Breadcrumbs must sit below route-pins-layer", beadsIdx < pinsIdx)
                }

                // Active route dims breadcrumb opacity by 0.72 and renders Glacier Teal breadcrumbs beneath active Alpenglow Lap route
                inst.runOnMainSync { activeRoutes = listOf(lapRoute) }
                waitForMapStyleCondition(mv, map) { style ->
                    val beadsLayer = style.getLayerAs<org.maplibre.android.style.layers.SymbolLayer>(LAYER_BREADCRUMBS_BEADS)
                    val activeWashFeats = style.getSourceAs<GeoJsonSource>("active-route-source")
                        ?.querySourceFeatures(null).orEmpty()
                    beadsLayer?.iconOpacity?.expression?.toString()?.contains("0.72") == true &&
                        activeWashFeats.isNotEmpty()
                }
                waitForAppMapSettled(scenario, waitForNetworkTiles = false)
                captureW20Png("w20_breadcrumbs_active_lap_day.png")

                // Toggling showBreadcrumbs = false clears source & sets Property.NONE
                inst.runOnMainSync {
                    activeRoutes = emptyList()
                    showBc = false
                }
                waitForMapStyleCondition(mv, map) { style ->
                    val feats = style.getSourceAs<GeoJsonSource>(SRC_BREADCRUMBS)
                        ?.querySourceFeatures(null).orEmpty()
                    feats.isEmpty() &&
                        style.getLayer(LAYER_BREADCRUMBS_CASING)?.visibility?.value == Property.NONE &&
                        style.getLayer(LAYER_BREADCRUMBS_THREAD)?.visibility?.value == Property.NONE &&
                        style.getLayer(LAYER_BREADCRUMBS_BEADS)?.visibility?.value == Property.NONE
                }
            }

            // 2. Capture real MalamuteApp Explore screenshots with persisted Mammoth breadcrumbs across Day, Night, Aerial
            for ((lighting, fileName) in listOf(
                MapLightingMode.DAYLIGHT to "w20_breadcrumbs_day.png",
                MapLightingMode.FLAT_LIGHT to "w20_breadcrumbs_night.png",
                MapLightingMode.AERIAL to "w20_breadcrumbs_aerial.png"
            )) {
                prefs.save(
                    MalamuteSettings(
                        mapLightingMode = lighting,
                        worldBasemapEnabled = true,
                        showBreadcrumbs = true
                    )
                )
                prefs.saveRiderProfile(RiderProfile(unitSystem = UnitSystem.METRIC))
                val intent = Intent().apply {
                    putExtra("origin_lat", allPts.last().lat)
                    putExtra("origin_lon", allPts.last().lon)
                    putExtra("center_lat", centerLat.toString())
                    putExtra("center_lon", centerLon.toString())
                    putExtra("map_zoom", "14.2")
                    putExtra("north_up", true)
                    putExtra("lighting_mode", lighting.name)
                }
                ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                    scenario.onActivity { it.setContent { MalamuteApp(launchIntent = intent) } }
                    waitForText(scenario, "Mammoth Mountain", timeoutMs = 15_000L)
                    val (mv, map) = locateMapViewAndMap(scenario)
                    waitForMapStyleCondition(mv, map) { style ->
                        style.getSourceAs<GeoJsonSource>(SRC_BREADCRUMBS)
                            ?.querySourceFeatures(null)?.isNotEmpty() == true &&
                            style.getLayer(LAYER_BREADCRUMBS_BEADS)?.visibility?.value == Property.VISIBLE
                    }
                    waitForAppMapSettled(scenario, waitForNetworkTiles = true)
                    captureW20Png(fileName)
                }
            }
        } finally {
            prefs.save(origSettings)
            prefs.saveRiderProfile(origProfile)
            packsRoot.deleteRecursively()
            breadcrumbsRoot.deleteRecursively()
        }
    }

    @Test
    fun verifyLiftSelectedFeatureCardAndLapRoutePreviewAtNormalAnd13x() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val dm = inst.targetContext.resources.displayMetrics
        val stumpLift = mammoth.edges.first {
            it.edgeKind == EdgeKind.LIFT_RIDE && it.name.contains("Stump Alley")
        }
        val liftTarget = MapTapTarget.Edge(
            logicalEntityId = stumpLift.logicalEntityId,
            name = stumpLift.name,
            difficulty = RawDifficulty.LIFT,
            isLift = true,
            lat = stumpLift.coords.first().lat,
            lon = stumpLift.coords.first().lon
        )

        // 1. SelectedFeatureCard for Lift: [Route to Lift] + [Lap Lift] on Row 1, [Avoid] on Row 2, plus 360dp @ 1.3x + closed/avoided states
        var cardOverlay by mutableStateOf(GraphOverlay())
        var fontScaleState by mutableStateOf(1.0f)
        var cardWidthDp by mutableStateOf(412.dp)
        val routedTargets = ArrayList<ActiveRouteTarget>()

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { act ->
                WindowCompat.getInsetsController(act.window, act.window.decorView).isAppearanceLightStatusBars = true
                act.setContent {
                    val baseDensity = LocalDensity.current
                    CompositionLocalProvider(
                        LocalDensity provides Density(baseDensity.density, fontScale = fontScaleState)
                    ) {
                        MalamuteTheme(forceNightMode = false) {
                            Box(
                                modifier = Modifier
                                    .width(cardWidthDp)
                                    .fillMaxSize()
                                    .background(MalamuteColors.LimestoneSnow)
                                    .padding(horizontal = 12.dp, vertical = 24.dp),
                                contentAlignment = Alignment.BottomCenter
                            ) {
                                SelectedFeatureCard(
                                    tapTarget = liftTarget,
                                    gradingSystem = GradingSystem.NA,
                                    overlay = cardOverlay,
                                    isNight = false,
                                    unitSystem = UnitSystem.METRIC,
                                    onAvoid = { id, _, _, _ -> cardOverlay = cardOverlay.withAvoided(id) },
                                    onAllow = { id -> cardOverlay = cardOverlay.withoutAvoided(id) },
                                    onRoute = { routedTargets += it },
                                    onDismiss = {},
                                    graph = mammoth
                                )
                            }
                        }
                    }
                }
            }

            waitForText(scenario, "Route to Lift", timeoutMs = 6_000L)
            waitForText(scenario, "Lap Lift", timeoutMs = 6_000L)
            waitForText(scenario, "Avoid", timeoutMs = 6_000L)

            val routeBtnBounds = waitForTextBounds(scenario, "Route to Lift")
            val lapBtnBounds = waitForTextBounds(scenario, "Lap Lift")
            val avoidBtnBounds = waitForTextBounds(scenario, "Avoid")
            assertTrue("Route to Lift and Lap Lift must sit on Row 1", kotlin.math.abs(routeBtnBounds.centerY() - lapBtnBounds.centerY()) < 24)
            assertTrue("Avoid must sit on Row 2 below Route/Lap", avoidBtnBounds.top > routeBtnBounds.bottom)

            inst.waitForIdleSync()
            Thread.sleep(250L)
            captureW20Png("w20_lap_card_day.png")

            // Tapping Lap Lift emits RouteDestination.LiftLapTarget
            tapRect(lapBtnBounds)
            assertEquals(1, routedTargets.size)
            assertTrue("Tapping Lap Lift must produce LiftLapTarget", routedTargets.last().destination is RouteDestination.LiftLapTarget)

            // Tapping Route to Lift emits RouteDestination.LogicalEntityTarget
            tapRect(routeBtnBounds)
            assertEquals(2, routedTargets.size)
            assertTrue("Tapping Route to Lift must produce LogicalEntityTarget", routedTargets.last().destination is RouteDestination.LogicalEntityTarget)

            // Test 360dp @ 1.3x zero clipping
            inst.runOnMainSync {
                cardWidthDp = 360.dp
                fontScaleState = 1.3f
            }
            inst.waitForIdleSync()
            val maxRightPx = (360f * dm.density).roundToInt() + 2
            val routeBounds13 = waitForTextBounds(scenario, "Route to Lift")
            val lapBounds13 = waitForTextBounds(scenario, "Lap Lift")
            assertTrue("Route to Lift clipped at 360dp 1.3x: $routeBounds13", routeBounds13.right <= maxRightPx && routeBounds13.height() > 0)
            assertTrue("Lap Lift clipped at 360dp 1.3x: $lapBounds13", lapBounds13.right <= maxRightPx && lapBounds13.height() > 0)

            // Test avoided -> Stop avoiding + Route anyway, and liveClosed -> disabled Lap Lift + Closed by resort
            inst.runOnMainSync {
                fontScaleState = 1.0f
                cardOverlay = GraphOverlay(avoidedEntityIds = setOf(stumpLift.logicalEntityId))
            }
            waitForText(scenario, "Stop avoiding", timeoutMs = 4_000L)
            waitForText(scenario, "Route anyway", timeoutMs = 4_000L)

            inst.runOnMainSync {
                cardOverlay = GraphOverlay(liveClosedEntityIds = setOf(stumpLift.logicalEntityId))
            }
            waitForText(scenario, "Closed by resort", timeoutMs = 4_000L)
            val lapDisabledNode = readClickableNodeForText(scenario, "Lap Lift")
            assertTrue(
                "Lap Lift must be disabled when lift is liveClosed",
                SemanticsProperties.Disabled in lapDisabledNode.config
            )
        }

        // 2. RoutePreviewSheet with LiftModeSegmentedPill in Top Row 2 & Start Lap CTA
        val origPt = stumpLift.coords.first()
        val lapRoutes = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(origPt.lat, origPt.lon),
            RouteDestination.LiftLapTarget(stumpLift.logicalEntityId, stumpLift.name),
            RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        ).routes
        val routeToLiftRoutes = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(origPt.lat, origPt.lon),
            RouteDestination.LogicalEntityTarget(stumpLift.logicalEntityId, stumpLift.name, preferTop = false),
            RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        ).routes
        assertTrue(lapRoutes.isNotEmpty() && routeToLiftRoutes.isNotEmpty())

        var previewIsLap by mutableStateOf(true)
        var previewSelectedIdx by mutableStateOf(0)
        var previewFontScale by mutableStateOf(1.0f)
        var previewWidthDp by mutableStateOf(412.dp)
        val startedLap = AtomicBoolean(false)

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { act ->
                WindowCompat.getInsetsController(act.window, act.window.decorView).isAppearanceLightStatusBars = true
                act.setContent {
                    val baseDensity = LocalDensity.current
                    CompositionLocalProvider(
                        LocalDensity provides Density(baseDensity.density, fontScale = previewFontScale)
                    ) {
                        MalamuteTheme(forceNightMode = false) {
                            Box(
                                modifier = Modifier
                                    .width(previewWidthDp)
                                    .fillMaxSize()
                                    .background(MalamuteColors.LimestoneSnow)
                            ) {
                                RoutePreviewSheet(
                                    destinationTitle = stumpLift.name,
                                    destinationBadge = DestinationBadgeMeta.Lift,
                                    routes = if (previewIsLap) lapRoutes else routeToLiftRoutes,
                                    selectedRouteIndex = previewSelectedIdx,
                                    riderProfile = RiderProfile(maxDifficulty = DifficultyTier.BLACK),
                                    gradingSystem = GradingSystem.NA,
                                    isNight = false,
                                    onSelectRoute = { previewSelectedIdx = it },
                                    onQueueWaitChange = {},
                                    onAvoidEntity = { _, _ -> },
                                    onStartNavigation = { startedLap.set(previewIsLap) },
                                    onBack = {},
                                    orientationMode = MapCameraMode.FOLLOW_BASE_DOWN,
                                    lightingMode = MapLightingMode.DAYLIGHT,
                                    onToggleOrientationMode = {},
                                    onToggleLightingMode = {},
                                    isLapMode = previewIsLap,
                                    onLapModeChange = {
                                        previewIsLap = it
                                        previewSelectedIdx = 0
                                    }
                                )
                            }
                        }
                    }
                }
            }

            waitForText(scenario, "Route to Lift", timeoutMs = 6_000L)
            waitForText(scenario, "Lap Lift", timeoutMs = 6_000L)
            waitForText(scenario, "Start Lap ·", prefixMatch = true, timeoutMs = 6_000L)

            val topPill = waitForTestTagBounds(scenario, "route_preview_top_pill")
            val pillRouteBounds = waitForTextBounds(scenario, "Route to Lift")
            val pillLapBounds = waitForTextBounds(scenario, "Lap Lift")
            val baseRailBounds = waitForTextBounds(scenario, "BASE")
            assertTrue("LiftModeSegmentedPill must sit below top pill", pillRouteBounds.top >= topPill.bottom)
            assertTrue("LiftModeSegmentedPill must sit beside BASE rail button", pillLapBounds.right <= baseRailBounds.left)

            inst.waitForIdleSync()
            Thread.sleep(250L)
            captureW20Png("w20_lap_preview_day.png")

            // Switch to Route to Lift -> CTA switches to "Start Navigation · ..."
            tapRect(pillRouteBounds)
            waitForText(scenario, "Start Navigation ·", prefixMatch = true, timeoutMs = 5_000L)

            // Switch back to Lap Lift at 360dp @ 1.3x -> zero clipping
            tapRect(pillLapBounds)
            waitForText(scenario, "Start Lap ·", prefixMatch = true, timeoutMs = 5_000L)

            inst.runOnMainSync {
                previewWidthDp = 360.dp
                previewFontScale = 1.3f
            }
            inst.waitForIdleSync()
            val route13 = waitForTextBounds(scenario, "Route to Lift")
            val lap13 = waitForTextBounds(scenario, "Lap Lift")
            val base13 = waitForTextBounds(scenario, "BASE")
            assertTrue("At 360dp 1.3x, Lap Lift ($lap13) must not overlap BASE rail ($base13)", lap13.right <= base13.left)
            assertTrue("At 360dp 1.3x, Route to Lift height must be > 0", route13.height() > 0 && lap13.height() > 0)
        }
    }

    @Test
    fun verifyNavigationScreenLapQuietActiveAndQuietLineSwitchChrome() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val stumpLift = mammoth.edges.first {
            it.edgeKind == EdgeKind.LIFT_RIDE && it.name.contains("Stump Alley")
        }
        val origPt = stumpLift.coords.first()
        val lapRoute = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(origPt.lat, origPt.lon),
            RouteDestination.LiftLapTarget(stumpLift.logicalEntityId, stumpLift.name),
            RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        ).routes.first()

        val adapter = SkiRouteAdapter()
        val adapted = adapter.toFerrostarRoute(lapRoute)
        val liftStepIdx = lapRoute.steps.indexOfFirst { it.kind == StepKind.LIFT }
        val runStepIdx = lapRoute.steps.indexOfFirst { it.kind == StepKind.RUN }
        assertTrue(liftStepIdx >= 0 && runStepIdx > liftStepIdx)

        val liftMeta = adapter.metaForStep(adapted.ferrostarRoute.steps[liftStepIdx])!!
        val afterLiftMeta = adapter.metaForStep(adapted.ferrostarRoute.steps[liftStepIdx + 1])
        val runMeta = adapter.metaForStep(adapted.ferrostarRoute.steps[runStepIdx])!!
        val afterRunMeta = adapter.metaForStep(adapted.ferrostarRoute.steps[runStepIdx + 1])

        // 1. Chairlift Quiet Mode (Daylight) with LAP badge, Returning caption toggle, and "Hold 0.7s to end lap" hint
        var quietSnap by mutableStateOf(
            ActiveNavUiSnapshot(
                isNavigating = true,
                routeUuid = adapted.routeUuid,
                activeSkiRoute = lapRoute,
                currentStepMeta = liftMeta,
                nextStepMeta = afterLiftMeta,
                visualInstruction = adapted.ferrostarRoute.steps[liftStepIdx].visualInstructions.first(),
                remainingFerrostarSteps = adapted.ferrostarRoute.steps.drop(liftStepIdx),
                distanceToNextManeuverM = 420.0,
                durationToNextManeuverS = 140.0,
                distanceRemainingM = lapRoute.totalDistanceMeters,
                durationRemainingS = lapRoute.totalDurationSeconds,
                isChairliftQuietMode = true,
                destinationLabel = stumpLift.name,
                isLapMode = true,
                lapLiftName = stumpLift.name,
                isOnLappedLiftChain = true,
                isQuietLineSwitchActive = false
            )
        )

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { act ->
                WindowCompat.getInsetsController(act.window, act.window.decorView).isAppearanceLightStatusBars = true
                act.setContent {
                    MalamuteTheme(forceNightMode = false) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MalamuteColors.LimestoneSnow)
                        ) {
                            NavigationScreen(
                            snapshot = quietSnap,
                            gradingSystem = GradingSystem.NA,
                            unitSystem = UnitSystem.METRIC,
                            cameraMode = MapCameraMode.FOLLOW_COURSE_UP,
                            lightingMode = MapLightingMode.DAYLIGHT,
                            isNight = false,
                            showRecenter = false,
                            pendingUndoTrailName = null,
                            pendingUndoSubtitle = null,
                            pendingUndoSeconds = 0,
                            externalHintMessage = null,
                            onToggleCameraMode = {},
                            onToggleLightingMode = {},
                            onRecenter = {},
                            onRepeatCue = {},
                            onToggleMute = {},
                            onDetour = {},
                            onUndoClosure = {},
                            onEndNavigation = {}
                        )
                        }
                    }
                }
            }

            waitForText(scenario, "LAP", timeoutMs = 6_000L)
            waitForText(scenario, "Quiet mode · Unload alert ready", timeoutMs = 6_000L)
            waitForContentDescription(scenario, "Lap mode active on ${stumpLift.name}", timeoutMs = 4_000L)
            val expectedUnload = com.malamute.ski.ui.components.resolveChairliftQuietUnloadTarget(
                liftMeta = liftMeta,
                nextMeta = afterLiftMeta,
                activeSkiRoute = lapRoute,
                destinationLabel = stumpLift.name,
                gradingSystem = GradingSystem.NA,
                isLapMode = true,
                lapLiftName = stumpLift.name
            )
            assertFalse(
                "Resolved unload target must never equal lapped lift name '${stumpLift.name}'",
                expectedUnload.targetName.equals(stumpLift.name, ignoreCase = true)
            )
            waitForText(scenario, expectedUnload.targetName, timeoutMs = 4_000L)
            val texts = readLiveSemantics(scenario).flatMap { it.texts }
            assertFalse("QUIET MODE pill must be replaced by LAP badge in Lap Mode: $texts", "QUIET MODE" in texts)
            assertEquals(
                "Lapped lift name '${stumpLift.name}' must appear only once (in lift header, never as unload target): $texts",
                1,
                texts.count { it == stumpLift.name }
            )

            inst.waitForIdleSync()
            Thread.sleep(250L)
            captureW20Png("w20_lap_quiet_day.png")

            // Transfer lift state -> "Quiet mode · Returning to <Lift>"
            inst.runOnMainSync {
                quietSnap = quietSnap.copy(isOnLappedLiftChain = false)
            }
            waitForText(scenario, "Quiet mode · Returning to ${stumpLift.name}", timeoutMs = 4_000L)

            // Short tap HOLD TO END -> "Hold 0.7s to end lap"
            val holdBounds = waitForTextBounds(scenario, "HOLD TO END")
            tapRect(holdBounds)
            waitForText(scenario, "Hold 0.7s to end lap", timeoutMs = 4_000L)
        }

        // 2. Active Downhill Turn Banner (Night) with LAP badge + Quiet Line Switch notice + diverging priority test
        val runFsStep = adapted.ferrostarRoute.steps[runStepIdx]
        val baseVis = runFsStep.visualInstructions.first()
        val visNoSecondary = uniffi.ferrostar.VisualInstruction(
            primaryContent = baseVis.primaryContent,
            secondaryContent = null,
            subContent = null,
            triggerDistanceBeforeManeuver = baseVis.triggerDistanceBeforeManeuver
        )
        val visWithSecondary = uniffi.ferrostar.VisualInstruction(
            primaryContent = baseVis.primaryContent,
            secondaryContent = uniffi.ferrostar.VisualInstructionContent(
                text = "Past Burnt Stew",
                maneuverType = null,
                maneuverModifier = null,
                roundaboutExitDegrees = null,
                laneInfo = null,
                exitNumbers = emptyList()
            ),
            subContent = null,
            triggerDistanceBeforeManeuver = baseVis.triggerDistanceBeforeManeuver
        )
        var activeSnap by mutableStateOf(
            ActiveNavUiSnapshot(
                isNavigating = true,
                routeUuid = adapted.routeUuid,
                activeSkiRoute = lapRoute,
                currentStepMeta = runMeta,
                nextStepMeta = afterRunMeta,
                visualInstruction = visNoSecondary,
                remainingFerrostarSteps = adapted.ferrostarRoute.steps.drop(runStepIdx),
                distanceToNextManeuverM = 160.0,
                durationToNextManeuverS = 22.0,
                distanceRemainingM = 840.0,
                durationRemainingS = 180.0,
                isChairliftQuietMode = false,
                destinationLabel = stumpLift.name,
                isLapMode = true,
                lapLiftName = stumpLift.name,
                isOnLappedLiftChain = false,
                isQuietLineSwitchActive = true
            )
        )

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { act ->
                WindowCompat.getInsetsController(act.window, act.window.decorView).isAppearanceLightStatusBars = false
                act.setContent {
                    MalamuteTheme(forceNightMode = true) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MalamuteColors.NightCanvas)
                        ) {
                            NavigationScreen(
                            snapshot = activeSnap,
                            gradingSystem = GradingSystem.NA,
                            unitSystem = UnitSystem.METRIC,
                            cameraMode = MapCameraMode.FOLLOW_COURSE_UP,
                            lightingMode = MapLightingMode.FLAT_LIGHT,
                            isNight = true,
                            showRecenter = false,
                            pendingUndoTrailName = null,
                            pendingUndoSubtitle = null,
                            pendingUndoSeconds = 0,
                            externalHintMessage = null,
                            onToggleCameraMode = {},
                            onToggleLightingMode = {},
                            onRecenter = {},
                            onRepeatCue = {},
                            onToggleMute = {},
                            onDetour = {},
                            onUndoClosure = {},
                            onEndNavigation = {}
                        )
                        }
                    }
                }
            }

            waitForText(scenario, "LAP", timeoutMs = 6_000L)
            waitForText(scenario, "Line updated · back to ${stumpLift.name}", timeoutMs = 6_000L)
            inst.waitForIdleSync()
            Thread.sleep(250L)
            captureW20Png("w20_lap_active_night.png")

            // Diverging-branch secondaryText takes precedence over Quiet Line Switch notice
            inst.runOnMainSync {
                activeSnap = activeSnap.copy(visualInstruction = visWithSecondary)
            }
            waitForText(scenario, "Past Burnt Stew", timeoutMs = 4_000L)
            val texts = readLiveSemantics(scenario).flatMap { it.texts }
            assertFalse(
                "Diverging branch must override Quiet Line Switch notice: $texts",
                texts.any { it.startsWith("Line updated") }
            )
        }

        // 3. STEP_PREVIEW in Lap Mode renders "START LAP" pad
        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { act ->
                act.setContent {
                    MalamuteTheme(forceNightMode = false) {
                        Box(modifier = Modifier.fillMaxSize().background(MalamuteColors.LimestoneSnow)) {
                            NavigationScreen(
                                snapshot = ActiveNavUiSnapshot(
                                    isNavigating = true,
                                    routeUuid = adapted.routeUuid,
                                    activeSkiRoute = lapRoute,
                                    currentStepMeta = runMeta,
                                    nextStepMeta = afterRunMeta,
                                    visualInstruction = visNoSecondary,
                                    remainingFerrostarSteps = adapted.ferrostarRoute.steps.drop(runStepIdx),
                                    distanceToNextManeuverM = 160.0,
                                    durationToNextManeuverS = 22.0,
                                    distanceRemainingM = 840.0,
                                    durationRemainingS = 180.0,
                                    isChairliftQuietMode = false,
                                    destinationLabel = stumpLift.name,
                                    isLapMode = true,
                                    lapLiftName = stumpLift.name
                                ),
                                gradingSystem = GradingSystem.NA,
                                unitSystem = UnitSystem.METRIC,
                                cameraMode = MapCameraMode.FOLLOW_COURSE_UP,
                                lightingMode = MapLightingMode.DAYLIGHT,
                                isNight = false,
                                showRecenter = false,
                                pendingUndoTrailName = null,
                                pendingUndoSubtitle = null,
                                pendingUndoSeconds = 0,
                                externalHintMessage = null,
                                navSessionMode = NavSessionMode.STEP_PREVIEW,
                                stepPreviewStepIndex = runStepIdx,
                                stepPreviewTotalSteps = lapRoute.steps.size,
                                onToggleCameraMode = {},
                                onToggleLightingMode = {},
                                onRecenter = {},
                                onRepeatCue = {},
                                onToggleMute = {},
                                onDetour = {},
                                onUndoClosure = {},
                                onEndNavigation = {}
                            )
                        }
                    }
                }
            }
            waitForText(scenario, "START LAP", timeoutMs = 6_000L)
            waitForText(scenario, "EXIT", timeoutMs = 4_000L)
        }
    }

    @Test
    fun verifySettingsSections4And5LightDarkInteractionsAnd13x() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val dm = inst.targetContext.resources.displayMetrics
        val nowMs = System.currentTimeMillis()
        val sampleFailures = listOf(
            NavDiagEntry(
                timestampMs = nowMs - 45_000L,
                eventType = NavDiagEventType.PREVIEW_NO_ROUTE,
                resortId = "mammoth",
                destinationLabel = "Lincoln Express (Lap)",
                failureReason = "No open route within Green difficulty cap",
                isFailure = true
            ),
            NavDiagEntry(
                timestampMs = nowMs - 180_000L,
                eventType = NavDiagEventType.AUTO_REROUTE_FAILED,
                resortId = "mammoth",
                destinationLabel = "Main Lodge",
                failureReason = "All alternates avoided",
                isFailure = true
            )
        )
        val populatedSummary = NavDiagSummary(
            totalEvents = 14,
            failureCount = 2,
            gpsJumpRejectedCount = 1,
            totalBytes = 4_320L,
            countsByType = mapOf(NavDiagEventType.PREVIEW_ROUTE to 10, NavDiagEventType.PREVIEW_NO_ROUTE to 2),
            lastEventTimestampMs = nowMs - 10_000L,
            lastFailureTimestampMs = nowMs - 45_000L
        )

        var settingsState by mutableStateOf(
            MalamuteSettings(
                showBreadcrumbs = true,
                pocketTrackingEnabled = true
            )
        )
        var hasBcToday by mutableStateOf(true)
        var diagSummaryState by mutableStateOf<NavDiagSummary?>(populatedSummary)
        var diagFailuresState by mutableStateOf(sampleFailures)
        val sharedCount = AtomicInteger(0)

        for ((isDarkTheme, shotName) in listOf(
            false to "w20_settings_s4_s5_light.png",
            true to "w20_settings_s4_s5_dark.png"
        )) {
            inst.runOnMainSync {
                settingsState = MalamuteSettings(showBreadcrumbs = true, pocketTrackingEnabled = true)
                hasBcToday = true
                diagSummaryState = populatedSummary
                diagFailuresState = sampleFailures
            }

            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { act ->
                    WindowCompat.getInsetsController(act.window, act.window.decorView).apply {
                        isAppearanceLightStatusBars = !isDarkTheme
                        isAppearanceLightNavigationBars = !isDarkTheme
                    }
                    act.setContent {
                        val themedConfig = Configuration(LocalConfiguration.current).apply {
                            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                                if (isDarkTheme) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                        }
                        CompositionLocalProvider(LocalConfiguration provides themedConfig) {
                            SettingsAndWatchScreen(
                                settings = settingsState,
                                riderProfile = RiderProfile(
                                    maxDifficulty = DifficultyTier.BLACK,
                                    queueWaitPreset = QueueWaitPreset.NORMAL
                                ),
                                gradingSystem = GradingSystem.NA,
                                installedPacks = emptyList(),
                                activePack = null,
                                remoteCatalog = emptyList(),
                                isSyncingCatalog = false,
                                importError = null,
                                onSettingsChange = { updated ->
                                    settingsState = if (!updated.showBreadcrumbs && updated.pocketTrackingEnabled) {
                                        updated.copy(pocketTrackingEnabled = false)
                                    } else {
                                        updated
                                    }
                                },
                                onSelectPack = {},
                                onDownloadRemotePack = {},
                                onSyncCatalogClick = {},
                                onImportClick = {},
                                onDismiss = {},
                                backHandlerEnabled = false,
                                hasBreadcrumbsToday = hasBcToday,
                                onClearBreadcrumbsClick = { hasBcToday = false },
                                navDiagSummary = diagSummaryState,
                                navDiagRecentFailures = diagFailuresState,
                                onShareDiagnosticsClick = { sharedCount.incrementAndGet() },
                                onClearDiagnosticsClick = {
                                    diagSummaryState = NavDiagSummary(0, 0, 0, 0L, emptyMap(), null, null)
                                    diagFailuresState = emptyList()
                                }
                            )
                        }
                    }
                }

                // Scroll down to Sections 4 & 5 and expand Routing Diagnostics
                scrollDownUntilTextVisible(scenario, "Routing Diagnostics", dm.widthPixels, dm.heightPixels)
                val diagHeaderBounds = waitForTextBounds(scenario, "Routing Diagnostics")
                tapRect(diagHeaderBounds)
                waitForText(scenario, "Recent Failures", timeoutMs = 5_000L)
                waitForText(scenario, "Share Log (.jsonl)", timeoutMs = 5_000L)
                // Frame both Section 4 (Location Breadcrumbs / Clear / Pocket) and Section 5 (Routing Diagnostics) cleanly
                scrollTextIntoSafeBand(scenario, "Location Breadcrumbs", dm.widthPixels, dm.heightPixels)

                waitForText(scenario, "Location Breadcrumbs", timeoutMs = 5_000L)
                waitForText(scenario, "Clear Today's Breadcrumbs", timeoutMs = 5_000L)
                waitForText(scenario, "Track Location in Pocket", timeoutMs = 5_000L)
                waitForText(scenario, "2 failed", timeoutMs = 5_000L)
                waitForText(scenario, "No route found", timeoutMs = 5_000L)

                inst.waitForIdleSync()
                // Wait past Material ripple fade-out so no stray click ripple lingers on Routing Diagnostics header
                Thread.sleep(750L)
                inst.waitForIdleSync()
                captureW20Png(shotName)

                if (!isDarkTheme) {
                    // Verify Share button callback
                    scrollDownUntilTextVisible(scenario, "Share Log (.jsonl)", dm.widthPixels, dm.heightPixels)
                    tapRect(waitForTextBounds(scenario, "Share Log (.jsonl)"))
                    assertEquals(1, sharedCount.get())

                    // Verify Clear Today's Breadcrumbs AlertDialog -> Clear
                    scrollTextIntoSafeBand(scenario, "Clear Today's Breadcrumbs", dm.widthPixels, dm.heightPixels)
                    val clearButtons = findAllTextsWithBounds(scenario, "Clear")
                    assertTrue("Expected Clear button for breadcrumbs", clearButtons.isNotEmpty())
                    tapRect(clearButtons.first())
                    waitForAccessibilityTextBounds("Clear today's breadcrumbs?", timeoutMs = 5_000L)
                    tapRect(waitForAccessibilityTextBounds("Clear", timeoutMs = 5_000L))
                    waitForText(scenario, "No breadcrumbs recorded today", timeoutMs = 4_000L)
                    assertFalse(hasBcToday)

                    // Verify turning Location Breadcrumbs OFF auto-disables Track Location in Pocket
                    scrollTextIntoSafeBand(scenario, "Location Breadcrumbs", dm.widthPixels, dm.heightPixels)
                    tapRect(waitForTextBounds(scenario, "Location Breadcrumbs"))
                    waitForText(scenario, "Enable Location Breadcrumbs to record off-screen", timeoutMs = 4_000L)
                    assertFalse(settingsState.showBreadcrumbs)
                    assertFalse(settingsState.pocketTrackingEnabled)

                    // Verify Routing Diagnostics Clear AlertDialog -> Clear
                    scrollDownUntilTextVisible(scenario, "Share Log (.jsonl)", dm.widthPixels, dm.heightPixels)
                    val diagClearBounds = findAllTextsWithBounds(scenario, "Clear").last()
                    tapRect(diagClearBounds)
                    waitForAccessibilityTextBounds("Clear routing diagnostics?", timeoutMs = 5_000L)
                    tapRect(waitForAccessibilityTextBounds("Clear", timeoutMs = 5_000L))
                    waitForText(scenario, "No routing or navigation events recorded", timeoutMs = 4_000L)
                }
            }
        }

        // Verify 360dp @ 1.3x stacked Share Log (.jsonl) + Clear Log in Routing Diagnostics
        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { act ->
                act.setContent {
                    val baseDensity = LocalDensity.current
                    val lightConfig = Configuration(LocalConfiguration.current).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
                    }
                    CompositionLocalProvider(
                        LocalConfiguration provides lightConfig,
                        LocalDensity provides Density(baseDensity.density, fontScale = 1.3f)
                    ) {
                        Box(modifier = Modifier.width(360.dp).fillMaxSize()) {
                            SettingsAndWatchScreen(
                                settings = MalamuteSettings(showBreadcrumbs = true, pocketTrackingEnabled = false),
                                riderProfile = RiderProfile(),
                                gradingSystem = GradingSystem.NA,
                                installedPacks = emptyList(),
                                activePack = null,
                                remoteCatalog = emptyList(),
                                isSyncingCatalog = false,
                                importError = null,
                                onSettingsChange = {},
                                onSelectPack = {},
                                onDownloadRemotePack = {},
                                onSyncCatalogClick = {},
                                onImportClick = {},
                                onDismiss = {},
                                backHandlerEnabled = false,
                                hasBreadcrumbsToday = true,
                                navDiagSummary = populatedSummary,
                                navDiagRecentFailures = sampleFailures,
                                onShareDiagnosticsClick = {},
                                onClearDiagnosticsClick = {}
                            )
                        }
                    }
                }
            }

            scrollDownUntilTextVisible(scenario, "Routing Diagnostics", dm.widthPixels, dm.heightPixels)
            val diagBounds13 = waitForTextBounds(scenario, "Routing Diagnostics")
            val failedBounds13 = waitForTextBounds(scenario, "2 failed")
            val maxRight13 = (360f * dm.density).roundToInt() + 2
            assertTrue("Routing Diagnostics must not clip at 360dp 1.3x: $diagBounds13", diagBounds13.right <= maxRight13 && diagBounds13.height() > 0)
            assertTrue("2 failed badge must not clip at 360dp 1.3x: $failedBounds13", failedBounds13.right <= maxRight13 && failedBounds13.height() > 0)
            tapRect(diagBounds13)
            scrollDownUntilTextVisible(scenario, "Clear Log", dm.widthPixels, dm.heightPixels)
            val shareBounds = waitForTextBounds(scenario, "Share Log (.jsonl)")
            val clearLogBounds = waitForTextBounds(scenario, "Clear Log")
            assertTrue("At 1.3x font scale, Clear Log ($clearLogBounds) must stack below Share Log ($shareBounds)", clearLogBounds.top >= shareBounds.bottom)
        }
    }

    private fun samplePolylineEveryMeters(pts: List<GeoPoint>, stepMeters: Double): List<GeoPoint> {
        if (pts.size < 2) return pts
        val out = ArrayList<GeoPoint>()
        out.add(pts.first())
        var lastKept = pts.first()
        for (i in 1 until pts.size) {
            val pt = pts[i]
            if (GeoMath.haversineMeters(lastKept.lat, lastKept.lon, pt.lat, pt.lon) >= stepMeters) {
                out.add(pt)
                lastKept = pt
            }
        }
        return out
    }

    private fun interpolatePolylineEveryMeters(pts: List<GeoPoint>, stepMeters: Double): List<GeoPoint> {
        if (pts.size < 2) return pts
        val out = ArrayList<GeoPoint>()
        out.add(pts.first())
        for (i in 0 until pts.size - 1) {
            val a = pts[i]
            val b = pts[i + 1]
            val dist = GeoMath.haversineMeters(a.lat, a.lon, b.lat, b.lon)
            if (dist < 1.0) continue
            val segCount = kotlin.math.ceil(dist / stepMeters).toInt().coerceAtLeast(1)
            for (k in 1..segCount) {
                val frac = k.toDouble() / segCount.toDouble()
                out.add(
                    GeoPoint(
                        a.lat + frac * (b.lat - a.lat),
                        a.lon + frac * (b.lon - a.lon)
                    )
                )
            }
        }
        return out
    }

    private fun locateMapViewAndMap(scenario: ActivityScenario<DebugMapTestActivity>): Pair<MapView, MapLibreMap> {
        val inst = InstrumentationRegistry.getInstrumentation()
        var mv: MapView? = null
        val deadline = System.currentTimeMillis() + 8_000L
        while (mv == null && System.currentTimeMillis() < deadline) {
            scenario.onActivity { mv = findMapView(it.window.decorView) }
            if (mv == null) Thread.sleep(100L)
        }
        val mapView = mv!!
        val latch = CountDownLatch(1)
        var mapRef: MapLibreMap? = null
        inst.runOnMainSync {
            mapView.getMapAsync { m ->
                mapRef = m
                latch.countDown()
            }
        }
        assertTrue(latch.await(10, TimeUnit.SECONDS))
        return mapView to mapRef!!
    }

    private fun waitForMapStyleCondition(
        mv: MapView,
        map: MapLibreMap,
        timeoutMs: Long = 10_000L,
        predicate: (org.maplibre.android.maps.Style) -> Boolean
    ) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            var matched = false
            inst.runOnMainSync {
                val style = map.style
                if (style != null && style.isFullyLoaded) {
                    matched = predicate(style)
                }
            }
            if (matched) return
            Thread.sleep(100L)
        }
        error("Timed out waiting for MapLibre style condition")
    }

    private fun waitForAppMapSettled(
        scenario: ActivityScenario<DebugMapTestActivity>,
        waitForNetworkTiles: Boolean,
        minTileWaitMs: Long = 1_500L,
        maxTileWaitMs: Long = 6_000L
    ) {
        val inst = InstrumentationRegistry.getInstrumentation()
        inst.waitForIdleSync()
        val (mv, map) = locateMapViewAndMap(scenario)

        val styleDeadline = System.currentTimeMillis() + 10_000L
        while (System.currentTimeMillis() < styleDeadline) {
            var loaded = false
            inst.runOnMainSync {
                val s = map.style
                loaded = s != null && s.isFullyLoaded
            }
            if (loaded) break
            Thread.sleep(100L)
        }

        if (waitForNetworkTiles) {
            val startMs = System.currentTimeMillis()
            val lastTileLoadMs = AtomicLong(startMs)
            val tileListener = MapView.OnTileActionListener { op, _, _, _, _, _, _ ->
                if (op == TileOperation.LoadFromNetwork || op == TileOperation.LoadFromCache) {
                    lastTileLoadMs.set(System.currentTimeMillis())
                }
            }
            inst.runOnMainSync {
                mv.addOnTileActionListener(tileListener)
                map.triggerRepaint()
            }
            try {
                while (true) {
                    val now = System.currentTimeMillis()
                    if (now - startMs >= maxTileWaitMs) break
                    if (now - startMs >= minTileWaitMs && now - lastTileLoadMs.get() >= 1_000L) break
                    Thread.sleep(150L)
                }
            } finally {
                inst.runOnMainSync { mv.removeOnTileActionListener(tileListener) }
            }
        }

        val frameLatch = CountDownLatch(1)
        val frameListener = MapView.OnDidFinishRenderingFrameListener { fully, _, _ ->
            if (fully) frameLatch.countDown()
        }
        inst.runOnMainSync {
            mv.addOnDidFinishRenderingFrameListener(frameListener)
            map.triggerRepaint()
        }
        frameLatch.await(4, TimeUnit.SECONDS)
        inst.runOnMainSync { mv.removeOnDidFinishRenderingFrameListener(frameListener) }
        inst.waitForIdleSync()
        Thread.sleep(400L)
    }

    private fun captureW20Png(fileName: String) {
        val inst = InstrumentationRegistry.getInstrumentation()
        inst.waitForIdleSync()
        val bitmap = inst.uiAutomation.takeScreenshot()
        assertNotNull("takeScreenshot returned null for $fileName", bitmap)
        val outFile = File(w20Dir, fileName)
        FileOutputStream(outFile).use { fos ->
            assertTrue(bitmap!!.compress(Bitmap.CompressFormat.PNG, 100, fos))
        }
        additionalOutputDir?.let { utpDir ->
            runCatching { outFile.copyTo(File(utpDir, fileName), overwrite = true) }
        }
        bitmap?.recycle()
        assertTrue("Screenshot $fileName missing or too small", outFile.isFile && outFile.length() > 20_000L)
    }

    private fun scrollDownUntilTextVisible(
        scenario: ActivityScenario<DebugMapTestActivity>,
        targetText: String,
        screenW: Int,
        screenH: Int
    ) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val safeTop = (screenH * 0.14f).toInt()
        val safeBottom = (screenH * 0.86f).toInt()
        repeat(28) {
            val match = readLiveSemantics(scenario).firstOrNull { item ->
                targetText in item.texts &&
                    item.boundsInScreen.top >= safeTop &&
                    item.boundsInScreen.bottom <= safeBottom
            }
            if (match != null) return
            val down = SystemClock.uptimeMillis()
            val x = screenW * 0.5f
            val yStart = screenH * 0.68f
            val yEnd = screenH * 0.46f
            inst.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, yStart, 0))
            for (step in 1..6) {
                val frac = step / 6f
                inst.sendPointerSync(
                    MotionEvent.obtain(
                        down,
                        down + step * 35L,
                        MotionEvent.ACTION_MOVE,
                        x,
                        yStart + (yEnd - yStart) * frac,
                        0
                    )
                )
            }
            // Hold briefly before lifting so VelocityTracker velocity stays zero (no accidental fling past target)
            inst.sendPointerSync(MotionEvent.obtain(down, down + 270L, MotionEvent.ACTION_MOVE, x, yEnd, 0))
            inst.sendPointerSync(MotionEvent.obtain(down, down + 290L, MotionEvent.ACTION_UP, x, yEnd, 0))
            inst.waitForIdleSync()
            Thread.sleep(100L)
        }
    }

    private fun scrollTextIntoSafeBand(
        scenario: ActivityScenario<DebugMapTestActivity>,
        targetText: String,
        screenW: Int,
        screenH: Int
    ) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val safeTop = (screenH * 0.14f).toInt()
        val safeBottom = (screenH * 0.86f).toInt()
        repeat(16) {
            val match = readLiveSemantics(scenario).firstOrNull { targetText in it.texts }
            if (match != null) {
                val b = match.boundsInScreen
                if (b.top >= safeTop && b.bottom <= safeBottom) return
                val scrollingUpToRevealTop = b.top < safeTop
                val yStart = if (scrollingUpToRevealTop) screenH * 0.42f else screenH * 0.68f
                val yEnd = if (scrollingUpToRevealTop) screenH * 0.62f else screenH * 0.48f
                val down = SystemClock.uptimeMillis()
                val x = screenW * 0.5f
                inst.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, yStart, 0))
                for (step in 1..6) {
                    val frac = step / 6f
                    inst.sendPointerSync(
                        MotionEvent.obtain(
                            down,
                            down + step * 35L,
                            MotionEvent.ACTION_MOVE,
                            x,
                            yStart + (yEnd - yStart) * frac,
                            0
                        )
                    )
                }
                inst.sendPointerSync(MotionEvent.obtain(down, down + 270L, MotionEvent.ACTION_MOVE, x, yEnd, 0))
                inst.sendPointerSync(MotionEvent.obtain(down, down + 290L, MotionEvent.ACTION_UP, x, yEnd, 0))
                inst.waitForIdleSync()
                Thread.sleep(100L)
            } else {
                Thread.sleep(100L)
            }
        }
    }

    private fun findAllTextsWithBounds(
        scenario: ActivityScenario<DebugMapTestActivity>,
        targetText: String
    ): List<Rect> = readLiveSemantics(scenario)
        .filter { targetText in it.texts }
        .map { it.boundsInScreen }
        .sortedBy { it.top }

    private fun readClickableNodeForText(
        scenario: ActivityScenario<DebugMapTestActivity>,
        targetText: String
    ): androidx.compose.ui.semantics.SemanticsNode {
        var found: androidx.compose.ui.semantics.SemanticsNode? = null
        scenario.onActivity { activity ->
            val contentView = activity.window.decorView.findViewById<ViewGroup>(android.R.id.content) ?: return@onActivity
            val composeRoot = findRootForTest(contentView) ?: return@onActivity
            val nodes = composeRoot.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
            found = nodes.firstOrNull { node ->
                val texts = node.config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()
                targetText in texts && node.config.getOrNull(SemanticsActions.OnClick) != null
            }
        }
        return found ?: error("Clickable node for '$targetText' not found")
    }

    private data class LiveSemanticsItem(
        val texts: List<String>,
        val contentDescriptions: List<String>,
        val testTags: List<String>,
        val boundsInScreen: Rect
    )

    private fun readLiveSemantics(scenario: ActivityScenario<DebugMapTestActivity>): List<LiveSemanticsItem> {
        val out = ArrayList<LiveSemanticsItem>()
        scenario.onActivity { activity ->
            val decor = activity.window.decorView
            val winLoc = IntArray(2)
            decor.getLocationOnScreen(winLoc)
            val contentView = decor.findViewById<ViewGroup>(android.R.id.content) ?: return@onActivity
            val composeRoot = findRootForTest(contentView) ?: return@onActivity
            val nodes = composeRoot.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
            for (node in nodes) {
                val texts = node.config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()
                val descs = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                val tag = node.config.getOrNull(SemanticsProperties.TestTag)?.let(::listOf).orEmpty()
                if (texts.isEmpty() && descs.isEmpty() && tag.isEmpty()) continue
                val b = node.boundsInWindow
                out += LiveSemanticsItem(
                    texts = texts,
                    contentDescriptions = descs,
                    testTags = tag,
                    boundsInScreen = Rect(
                        b.left.toInt() + winLoc[0],
                        b.top.toInt() + winLoc[1],
                        b.right.toInt() + winLoc[0],
                        b.bottom.toInt() + winLoc[1]
                    )
                )
            }
        }
        return out
    }

    private fun findMapView(view: View): MapView? {
        if (view is MapView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findMapView(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun findRootForTest(view: View): RootForTest? {
        if (view is RootForTest) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findRootForTest(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun tapRect(rect: Rect) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val down = SystemClock.uptimeMillis()
        val cx = rect.centerX().toFloat()
        val cy = rect.centerY().toFloat()
        inst.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, cx, cy, 0))
        inst.sendPointerSync(MotionEvent.obtain(down, down + 40L, MotionEvent.ACTION_UP, cx, cy, 0))
        inst.waitForIdleSync()
    }

    private fun waitForText(
        scenario: ActivityScenario<DebugMapTestActivity>,
        targetText: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 10_000L
    ): LiveSemanticsItem {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val match = readLiveSemantics(scenario).firstOrNull { item ->
                item.texts.any { if (prefixMatch) it.startsWith(targetText) else it == targetText }
            }
            if (match != null) return match
            Thread.sleep(100L)
        }
        val visible = readLiveSemantics(scenario).flatMap { it.texts }
        error("Timed out waiting for text '$targetText' (visible=$visible)")
    }

    private fun waitForTextBounds(
        scenario: ActivityScenario<DebugMapTestActivity>,
        targetText: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 10_000L
    ): Rect = waitForText(scenario, targetText, prefixMatch = prefixMatch, timeoutMs = timeoutMs).boundsInScreen

    private fun waitForContentDescription(
        scenario: ActivityScenario<DebugMapTestActivity>,
        targetDesc: String,
        timeoutMs: Long = 6_000L
    ): LiveSemanticsItem {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val match = readLiveSemantics(scenario).firstOrNull { targetDesc in it.contentDescriptions }
            if (match != null) return match
            Thread.sleep(100L)
        }
        val descs = readLiveSemantics(scenario).flatMap { it.contentDescriptions }
        error("Timed out waiting for contentDescription '$targetDesc' (found=$descs)")
    }

    private fun waitForTestTagBounds(
        scenario: ActivityScenario<DebugMapTestActivity>,
        tag: String,
        timeoutMs: Long = 6_000L
    ): Rect {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val match = readLiveSemantics(scenario).firstOrNull { tag in it.testTags }
            if (match != null) return match.boundsInScreen
            Thread.sleep(100L)
        }
        error("Timed out waiting for testTag '$tag'")
    }

    private fun findAllAccessibilityNodes(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        val rootNode = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow
            ?: return out
        fun dfs(node: AccessibilityNodeInfo) {
            out.add(node)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                dfs(child)
            }
        }
        dfs(rootNode)
        return out
    }

    private fun waitForAccessibilityTextBounds(
        targetText: String,
        timeoutMs: Long = 5_000L
    ): Rect {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val match = findAllAccessibilityNodes().firstOrNull { node ->
                node.text?.toString() == targetText
            }
            if (match != null) {
                return Rect().also { match.getBoundsInScreen(it) }
            }
            Thread.sleep(100L)
        }
        val visible = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
        error("Timed out waiting for accessibility text '$targetText' (visible=$visible)")
    }
}
