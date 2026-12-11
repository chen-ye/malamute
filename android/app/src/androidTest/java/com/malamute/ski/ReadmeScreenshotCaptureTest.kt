package com.malamute.ski

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.EdgeKind
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.map.MapLightingMode
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.routing.DestinationSearch
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.QueueWaitPreset
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RiderType
import com.malamute.ski.routing.RouteOrigin
import com.malamute.ski.routing.RouteStepBuilder
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.routing.SkiRouter
import com.malamute.ski.routing.StepKind
import com.malamute.ski.routing.UnitSystem
import com.malamute.ski.settings.MalamutePreferencesStore
import com.malamute.ski.settings.MalamuteSettings
import com.malamute.ski.settings.RoutePreviewMode
import com.malamute.ski.settings.WatchNotificationFormat
import org.junit.AfterClass
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.tile.TileOperation
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Captures 6 deterministic showcase screenshots of the real [MalamuteApp] UI + MapLibre cartography
 * for README embedding and visual regression review.
 *
 * Output directory on device: `/sdcard/Android/data/com.malamute.ski/files/readme_screenshots/`.
 */
@RunWith(AndroidJUnit4::class)
class ReadmeScreenshotCaptureTest {

    companion object {
        private lateinit var mammoth: SkiGraph
        private lateinit var screenshotDir: File
        private var additionalOutputDir: File? = null

        @JvmStatic
        @BeforeClass
        fun setUpClass() {
            val inst = InstrumentationRegistry.getInstrumentation()
            val testCtx = inst.context
            val targetCtx = inst.targetContext

            screenshotDir = File(targetCtx.getExternalFilesDir(null), "readme_screenshots").apply {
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

            val uiAutomation = inst.uiAutomation
            listOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.POST_NOTIFICATIONS
            ).forEach { perm ->
                runCatching { uiAutomation.grantRuntimePermission(targetCtx.packageName, perm) }
            }

            val tmpMammoth = File(targetCtx.cacheDir, "readme-mammoth-pack")
            if (tmpMammoth.exists()) tmpMammoth.deleteRecursively()
            testCtx.assets.open("mammoth.skipack").use { input ->
                PackExtractor.extractZipToDirectory(input, tmpMammoth)
            }
            mammoth = SkiGraphStore.load(tmpMammoth)
        }

        @JvmStatic
        @AfterClass
        fun tearDownClass() {
            val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
            File(targetCtx.cacheDir, "readme-mammoth-pack").deleteRecursively()
        }
    }

    @Test
    fun captureExploreDaylight() {
        runWithCleanPackState("mammoth.skipack") { prefs, baseSettings, baseProfile ->
            prefs.save(
                baseSettings.copy(
                    mapLightingMode = MapLightingMode.DAYLIGHT,
                    worldBasemapEnabled = true
                )
            )
            prefs.saveRiderProfile(baseProfile)

            // Frame Mammoth Main Lodge, Broadway / Stump Alley runs, lifts, and surrounding road context cleanly
            val launchIntent = Intent().apply {
                putExtra("origin_lat", 37.6435)
                putExtra("origin_lon", -119.0315)
                putExtra("center_lat", "37.6445")
                putExtra("center_lon", "-119.031")
                putExtra("map_zoom", "13.5")
                putExtra("north_up", true)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }

            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MalamuteApp(launchIntent = launchIntent)
                    }
                }

                waitForText(scenario, "Mammoth Mountain", timeoutMs = 15_000L)
                waitForText(scenario, "DAY", timeoutMs = 15_000L)
                waitForText(scenario, "Base · Eagle Lodge", timeoutMs = 15_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                capturePng("explore-daylight.png")
            }
        }
    }

    @Test
    fun captureExploreAerial() {
        runWithCleanPackState("whistler.skipack") { prefs, baseSettings, baseProfile ->
            prefs.save(
                baseSettings.copy(
                    mapLightingMode = MapLightingMode.AERIAL,
                    worldBasemapEnabled = true
                )
            )
            prefs.saveRiderProfile(baseProfile)

            // Whistler Peak / The Cirque & Symphony: crisp white-haloed ski runs + amber double-black chutes
            val launchIntent = Intent().apply {
                putExtra("origin_lat", 50.064)
                putExtra("origin_lon", -122.952)
                putExtra("center_lat", "50.064")
                putExtra("center_lon", "-122.952")
                putExtra("map_zoom", "13.6")
                putExtra("north_up", true)
                putExtra("lighting_mode", MapLightingMode.AERIAL.name)
            }

            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MalamuteApp(launchIntent = launchIntent)
                    }
                }

                waitForText(scenario, "Whistler Blackcomb", timeoutMs = 20_000L)
                waitForText(scenario, "AERIAL", timeoutMs = 15_000L)
                waitForText(scenario, "Base ·", prefixMatch = true, timeoutMs = 15_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true, minTileWaitMs = 2_400L)
                capturePng("explore-aerial.png")
            }
        }
    }

    @Test
    fun captureRoutePreview() {
        val spec = findRoutePreviewSpec(mammoth)
        runWithCleanPackState("mammoth.skipack") { prefs, baseSettings, baseProfile ->
            prefs.save(
                baseSettings.copy(
                    mapLightingMode = MapLightingMode.DAYLIGHT,
                    routePreviewMode = RoutePreviewMode.STEP_PREVIEW,
                    worldBasemapEnabled = true
                )
            )
            prefs.saveRiderProfile(baseProfile.copy(maxDifficulty = spec.maxDifficulty))

            val launchIntent = Intent().apply {
                putExtra("route_to", spec.destQuery)
                putExtra("origin_lat", spec.origin.lat)
                putExtra("origin_lon", spec.origin.lon)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }

            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MalamuteApp(launchIntent = launchIntent)
                    }
                }

                val stepsToggleRect = waitForTextBounds(scenario, "Route steps ·", prefixMatch = true, timeoutMs = 15_000L)
                waitForText(scenario, "Preview", timeoutMs = 10_000L)
                waitForText(scenario, "Start Navigation", prefixMatch = true, timeoutMs = 10_000L)
                Thread.sleep(500L)

                tapRect(stepsToggleRect)
                waitForContentDescription(scenario, "Hide steps", timeoutMs = 6_000L)
                Thread.sleep(500L)

                val avoidRect = waitForContentDescriptionBounds(scenario, "Avoid ${spec.avoidStepName}", timeoutMs = 8_000L)
                tapRect(avoidRect)

                waitForTextMatching(scenario, timeoutMs = 10_000L) {
                    it.startsWith("Avoiding 1 ") && it.endsWith("Manage")
                }
                Thread.sleep(450L)

                val hideStepsRect = waitForContentDescriptionBounds(scenario, "Hide steps", timeoutMs = 6_000L)
                tapRect(hideStepsRect)
                waitUntilGone(scenario, timeoutMs = 5_000L) { item ->
                    "Hide steps" in item.contentDescriptions
                }

                // Wait for the 5-second AvoidUndoSnackbar to auto-dismiss cleanly before capture
                waitUntilGone(scenario, timeoutMs = 9_000L) { item ->
                    item.texts.any { it.startsWith("UNDO (") }
                }
                waitForText(scenario, "Preview", timeoutMs = 6_000L)
                waitForText(scenario, "Start Navigation", prefixMatch = true, timeoutMs = 6_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                capturePng("route-preview.png")
            }
        }
    }

    @Test
    fun captureNavStepPreview() {
        val spec = findStepPreviewSpec(mammoth)
        runWithCleanPackState("mammoth.skipack") { prefs, baseSettings, baseProfile ->
            prefs.save(
                baseSettings.copy(
                    mapLightingMode = MapLightingMode.DAYLIGHT,
                    routePreviewMode = RoutePreviewMode.STEP_PREVIEW,
                    worldBasemapEnabled = true
                )
            )
            prefs.saveRiderProfile(baseProfile)

            val launchIntent = Intent().apply {
                putExtra("route_to", spec.destQuery)
                putExtra("origin_lat", spec.origin.lat)
                putExtra("origin_lon", spec.origin.lon)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }

            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MalamuteApp(launchIntent = launchIntent)
                    }
                }

                val previewRect = waitForTextBounds(scenario, "Preview", timeoutMs = 15_000L)
                Thread.sleep(450L)
                tapRect(previewRect)

                waitForText(scenario, "Prev", timeoutMs = 10_000L)
                waitForText(scenario, "Step 1 / ", prefixMatch = true, timeoutMs = 10_000L)
                waitForText(scenario, "Next", timeoutMs = 10_000L)
                waitForText(scenario, "START NAV", timeoutMs = 10_000L)
                waitForText(scenario, "DETOUR", timeoutMs = 10_000L)
                waitForText(scenario, "EXIT", timeoutMs = 10_000L)

                waitForMapSettled(scenario, waitForNetworkTiles = true)
                capturePng("nav-step-preview.png")
            }
        }
    }

    @Test
    fun captureNavNight() {
        val spec = findNightRunThenLiftSpec(mammoth)
        runWithCleanPackState("mammoth.skipack") { prefs, baseSettings, baseProfile ->
            prefs.save(
                baseSettings.copy(
                    mapLightingMode = MapLightingMode.FLAT_LIGHT,
                    worldBasemapEnabled = true,
                    watchTurnAlertsEnabled = false
                )
            )
            prefs.saveRiderProfile(baseProfile)

            val launchIntent = Intent().apply {
                putExtra("route_to", spec.destQuery)
                putExtra("origin_lat", spec.origin.lat)
                putExtra("origin_lon", spec.origin.lon)
                putExtra("lighting_mode", MapLightingMode.FLAT_LIGHT.name)
                putExtra("auto_start_nav", true)
                putExtra("simulate_nav", false)
            }

            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MalamuteApp(launchIntent = launchIntent)
                    }
                }

                waitForText(scenario, "NIGHT", timeoutMs = 15_000L)
                waitForText(scenario, "DETOUR", timeoutMs = 15_000L)
                waitForText(scenario, "HOLD TO END", timeoutMs = 15_000L)

                waitForMapSettled(scenario, waitForNetworkTiles = true)
                capturePng("nav-night.png")
            }
        }
    }

    @Test
    fun captureSettingsWatch() {
        runWithCleanPackState("mammoth.skipack") { prefs, baseSettings, baseProfile ->
            prefs.save(
                baseSettings.copy(
                    mapLightingMode = MapLightingMode.DAYLIGHT,
                    routePreviewMode = RoutePreviewMode.STEP_PREVIEW,
                    worldBasemapEnabled = true,
                    watchTurnAlertsEnabled = true,
                    watchFormat = WatchNotificationFormat.CLEAN_TEXT
                )
            )
            prefs.saveRiderProfile(baseProfile)

            val launchIntent = Intent().apply {
                putExtra("open_settings", true)
            }

            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MalamuteApp(launchIntent = launchIntent)
                    }
                }

                waitForText(scenario, "Settings", timeoutMs = 15_000L)
                waitForText(scenario, "Notifications & Watch", timeoutMs = 10_000L)
                waitForText(scenario, "Watch Turn Alerts", timeoutMs = 10_000L)
                waitForText(scenario, "MALAMUTE", timeoutMs = 10_000L)
                waitForText(scenario, "Show Difficulty Symbols", timeoutMs = 10_000L)
                waitForText(scenario, "Notification & DND Settings", timeoutMs = 10_000L)
                waitForText(scenario, "Watch setup tips", timeoutMs = 10_000L)
                waitForText(scenario, "On-Mountain Controls", timeoutMs = 10_000L)
                waitForText(scenario, "Lock-Screen Navigation", timeoutMs = 10_000L)
                waitForText(scenario, "Bluetooth Media Button", timeoutMs = 10_000L)
                waitForText(scenario, "Rider & Routing", timeoutMs = 10_000L)
                val riderPresetBounds = waitForTextBounds(scenario, "Rider Preset", timeoutMs = 10_000L)
                waitForText(scenario, "Skier", timeoutMs = 10_000L)
                waitForText(scenario, "Snowboarder", timeoutMs = 10_000L)
                val screenH = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.heightPixels
                assertTrue(
                    "Sections 1-2 + top of Section 3 (Rider & Routing) must sit cleanly above the fold (${riderPresetBounds.bottom} <= $screenH)",
                    riderPresetBounds.bottom <= screenH
                )

                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                Thread.sleep(600L)
                capturePng("settings-watch.png")
            }
        }
    }

    private fun runWithCleanPackState(
        assetName: String,
        block: (MalamutePreferencesStore, MalamuteSettings, RiderProfile) -> Unit
    ) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val testCtx = inst.context
        val targetCtx = inst.targetContext
        val packsRoot = File(targetCtx.filesDir, "packs")
        val breadcrumbsRoot = File(targetCtx.noBackupFilesDir, "breadcrumbs")
        val prefs = MalamutePreferencesStore(targetCtx)
        val originalSettings = prefs.load()
        val originalProfile = prefs.loadRiderProfile()

        if (packsRoot.exists()) packsRoot.deleteRecursively()
        if (breadcrumbsRoot.exists()) breadcrumbsRoot.deleteRecursively()
        testCtx.assets.open(assetName).use { input ->
            PackExtractor.extractSkipack(targetCtx, input, verifyContentHash = true)
        }

        val showcaseSettings = MalamuteSettings(
            watchTurnAlertsEnabled = true,
            watchFormat = WatchNotificationFormat.CLEAN_TEXT,
            allowLockScreenNav = false,
            captureBtMediaButton = false,
            mapLightingMode = MapLightingMode.DAYLIGHT,
            routePreviewMode = RoutePreviewMode.STEP_PREVIEW,
            defaultSimSpeed = 1.0,
            worldBasemapEnabled = true
        )
        val showcaseProfile = RiderProfile(
            riderType = RiderType.SKIER,
            maxDifficulty = DifficultyTier.BLACK,
            queueWaitPreset = QueueWaitPreset.NORMAL,
            unitSystem = UnitSystem.METRIC
        )

        try {
            block(prefs, showcaseSettings, showcaseProfile)
        } finally {
            runCatching { com.malamute.ski.nav.MalamuteNavService.stop(targetCtx) }
            prefs.save(originalSettings)
            prefs.saveRiderProfile(originalProfile)
            packsRoot.deleteRecursively()
            breadcrumbsRoot.deleteRecursively()
        }
    }

    private data class RoutePreviewSpec(
        val origin: GeoPoint,
        val destQuery: String,
        val avoidStepName: String,
        val maxDifficulty: DifficultyTier = DifficultyTier.BLACK
    )

    private fun findRoutePreviewSpec(graph: SkiGraph): RoutePreviewSpec {
        val seedCandidates = listOf(
            GeoPoint(37.6290862, -119.026564),
            GeoPoint(37.6306485, -119.033229),
            GeoPoint(37.6371221, -119.017134),
            GeoPoint(37.6420321, -119.0357243),
            GeoPoint(37.638658, -119.020076)
        )
        val extraRunOrigins = graph.edges
            .asSequence()
            .filter {
                it.edgeKind == EdgeKind.RUN &&
                    it.lengthM >= 150.0 &&
                    !RouteStepBuilder.isUnnamedEntity(it.name) &&
                    it.coords.size >= 2
            }
            .distinctBy { it.logicalEntityId }
            .take(60)
            .mapNotNull { GeoMath.slicePolyline(it.coords, 0.25, 0.25).firstOrNull() }
            .toList()
        val candidates = seedCandidates + extraRunOrigins
        val queries = listOf("Adventure Center", "Main Lodge", "Eagle Lodge", "Canyon Lodge")

        fun findSpec(tier: DifficultyTier, requireLifts: Boolean): RoutePreviewSpec? {
            val profile = RiderProfile(
                riderType = RiderType.SKIER,
                maxDifficulty = tier,
                queueWaitPreset = QueueWaitPreset.NORMAL
            )
            for (query in queries) {
                val dest = DestinationSearch.search(graph, query, GraphOverlay()).firstOrNull()?.toRouteDestination()
                    ?: continue
                for (orig in candidates) {
                    val initial = SkiRouter.route(
                        graph,
                        RouteOrigin.SurfacePoint(orig.lat, orig.lon),
                        dest,
                        profile,
                        GraphOverlay()
                    )
                    if (initial.routes.size < 3) continue
                    val steps = initial.routes.first().steps
                    for (stepIdx in 0 until minOf(3, steps.size)) {
                        val avoidableStep = steps[stepIdx]
                        if (avoidableStep.kind != StepKind.RUN ||
                            com.malamute.ski.ui.components.isTier2DivergeStep(steps, stepIdx) ||
                            RouteStepBuilder.isUnnamedEntity(avoidableStep.name) ||
                            avoidableStep.primaryEntityId.isBlank()
                        ) {
                            continue
                        }
                        val afterAvoid = SkiRouter.route(
                            graph,
                            RouteOrigin.SurfacePoint(orig.lat, orig.lon),
                            dest,
                            profile,
                            GraphOverlay().withAvoided(avoidableStep.primaryEntityId)
                        )
                        if (afterAvoid.routes.size == 3 &&
                            (!requireLifts || afterAvoid.routes.any { it.liftCount > 0 })
                        ) {
                            val stepDisplayName = RouteStepBuilder.formatStepDisplayName(
                                step = avoidableStep,
                                gradingSystem = graph.manifest.grading_system,
                                includeLookahead = false
                            )
                            return RoutePreviewSpec(orig, query, stepDisplayName, tier)
                        }
                    }
                }
            }
            return null
        }

        return findSpec(DifficultyTier.BLACK, requireLifts = true)
            ?: findSpec(DifficultyTier.BLACK, requireLifts = false)
            ?: findSpec(DifficultyTier.DOUBLE_BLACK, requireLifts = true)
            ?: findSpec(DifficultyTier.DOUBLE_BLACK, requireLifts = false)
            ?: error("Expected Mammoth multi-tradeoff route supporting 3 cards after avoiding 1 run")
    }

    private data class StepPreviewSpec(
        val origin: GeoPoint,
        val destQuery: String,
        val route: SkiRoute
    )

    private fun findStepPreviewSpec(graph: SkiGraph): StepPreviewSpec {
        val profile = RiderProfile(
            riderType = RiderType.SKIER,
            maxDifficulty = DifficultyTier.BLACK,
            queueWaitPreset = QueueWaitPreset.NORMAL
        )
        val queries = listOf("Adventure Center", "Main Lodge")
        val candidateRuns = graph.edges
            .asSequence()
            .filter {
                it.edgeKind == EdgeKind.RUN &&
                    it.lengthM >= 140.0 &&
                    !RouteStepBuilder.isUnnamedEntity(it.name)
            }
            .distinctBy { it.logicalEntityId }
            .take(50)
            .toList()

        for (query in queries) {
            val dest = DestinationSearch.search(graph, query, GraphOverlay()).firstOrNull()?.toRouteDestination()
                ?: continue
            for (edge in candidateRuns) {
                val orig = GeoMath.slicePolyline(edge.coords, 0.35, 0.35).firstOrNull() ?: continue
                val res = SkiRouter.route(
                    graph,
                    RouteOrigin.SurfacePoint(orig.lat, orig.lon),
                    dest,
                    profile,
                    GraphOverlay()
                )
                val firstRoute = res.routes.firstOrNull() ?: continue
                val s0 = firstRoute.steps.firstOrNull() ?: continue
                if (firstRoute.steps.size >= 3 &&
                    s0.kind == StepKind.RUN &&
                    !RouteStepBuilder.isUnnamedEntity(s0.name) &&
                    s0.distanceMeters in 110.0..250.0
                ) {
                    return StepPreviewSpec(orig, query, firstRoute)
                }
            }
        }
        error("Expected Mammoth route with 110..250m RUN first step for Step Preview")
    }

    private fun findNightRunThenLiftSpec(graph: SkiGraph): StepPreviewSpec {
        val profile = RiderProfile(
            riderType = RiderType.SKIER,
            maxDifficulty = DifficultyTier.BLACK,
            queueWaitPreset = QueueWaitPreset.NORMAL
        )
        val destQueries = buildList {
            add("Staging Area")
            add("Main Lodge")
            add("Adventure Center")
            add("Canyon Lodge")
            add("Eagle Lodge")
            graph.edges
                .filter { it.edgeKind == EdgeKind.LIFT_RIDE && it.eleDeltaM > 100.0 && !RouteStepBuilder.isUnnamedEntity(it.name) }
                .distinctBy { it.name }
                .take(10)
                .forEach { add(it.name) }
        }
        val liftStartPoints = graph.edges
            .filter { it.edgeKind == EdgeKind.LIFT_RIDE && it.eleDeltaM > 100.0 && it.coords.isNotEmpty() }
            .map { it.coords.first() }
        val candidateOrigins = buildList {
            add(GeoPoint(37.6487501, -119.0290314))
            add(GeoPoint(37.632772, -119.005200))
            add(GeoPoint(37.640006, -119.037102))
            graph.edges
                .asSequence()
                .filter {
                    it.edgeKind == EdgeKind.RUN &&
                        it.lengthM in 80.0..280.0 &&
                        !RouteStepBuilder.isUnnamedEntity(it.name) &&
                        it.coords.size >= 2
                }
                .sortedBy { edge ->
                    val end = edge.coords.last()
                    liftStartPoints.minOfOrNull { lp ->
                        GeoMath.haversineMeters(end.lat, end.lon, lp.lat, lp.lon)
                    } ?: Double.MAX_VALUE
                }
                .take(120)
                .mapNotNull { GeoMath.slicePolyline(it.coords, 0.25, 0.25).firstOrNull() }
                .forEach { add(it) }
        }

        var fallbackMatch: StepPreviewSpec? = null
        for (query in destQueries) {
            val dest = DestinationSearch.search(graph, query, GraphOverlay()).firstOrNull()?.toRouteDestination()
                ?: continue
            for (orig in candidateOrigins) {
                val res = SkiRouter.route(
                    graph,
                    RouteOrigin.SurfacePoint(orig.lat, orig.lon),
                    dest,
                    profile,
                    GraphOverlay()
                )
                for (r in res.routes) {
                    val liftIdx = r.steps.indexOfFirst { it.kind == StepKind.LIFT }
                    if (r.steps.size < 3 || r.steps[0].kind != StepKind.RUN || liftIdx !in 1..2) continue
                    if (r.steps[0].distanceMeters !in 60.0..260.0) continue
                    val liftStart = r.steps[liftIdx].geometry.firstOrNull() ?: continue
                    if (GeoMath.haversineMeters(orig.lat, orig.lon, liftStart.lat, liftStart.lon) > 280.0) continue
                    if (liftIdx == 1) {
                        return StepPreviewSpec(orig, query, r)
                    } else if (fallbackMatch == null && r.steps[1].kind == StepKind.WALK) {
                        fallbackMatch = StepPreviewSpec(orig, query, r)
                    }
                }
            }
        }
        return fallbackMatch
            ?: error("Expected Mammoth route with short RUN step directly into LIFT step for Night Nav")
    }

    private fun waitForMapSettled(
        scenario: ActivityScenario<DebugMapTestActivity>,
        waitForNetworkTiles: Boolean,
        minTileWaitMs: Long = 1_800L,
        maxTileWaitMs: Long = 7_500L
    ) {
        val inst = InstrumentationRegistry.getInstrumentation()
        inst.waitForIdleSync()

        var mapView: MapView? = null
        val viewDeadline = System.currentTimeMillis() + 8_000L
        while (mapView == null && System.currentTimeMillis() < viewDeadline) {
            scenario.onActivity { activity ->
                mapView = findMapView(activity.window.decorView)
            }
            if (mapView == null) Thread.sleep(100L)
        }
        val mv = mapView ?: error("Could not locate MapView inside MalamuteApp")

        val mapLatch = CountDownLatch(1)
        var mapRef: MapLibreMap? = null
        inst.runOnMainSync {
            mv.getMapAsync { m ->
                mapRef = m
                mapLatch.countDown()
            }
        }
        assertTrue("Timed out waiting for MapLibreMap", mapLatch.await(10, TimeUnit.SECONDS))
        val map = mapRef!!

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
                    val elapsed = now - startMs
                    val quietFor = now - lastTileLoadMs.get()
                    if (elapsed >= maxTileWaitMs) break
                    if (elapsed >= minTileWaitMs && quietFor >= 1_100L) break
                    Thread.sleep(150L)
                }
            } finally {
                inst.runOnMainSync {
                    mv.removeOnTileActionListener(tileListener)
                }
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
        inst.runOnMainSync {
            mv.removeOnDidFinishRenderingFrameListener(frameListener)
        }
        inst.waitForIdleSync()
        Thread.sleep(400L)
    }

    private fun capturePng(fileName: String) {
        val inst = InstrumentationRegistry.getInstrumentation()
        inst.waitForIdleSync()
        val bitmap = inst.uiAutomation.takeScreenshot()
        assertNotNull("UiAutomation.takeScreenshot() returned null for $fileName", bitmap)
        val outFile = File(screenshotDir, fileName)
        FileOutputStream(outFile).use { fos ->
            assertTrue(
                "Failed to compress PNG for $fileName",
                bitmap!!.compress(Bitmap.CompressFormat.PNG, 100, fos)
            )
        }
        additionalOutputDir?.let { utpDir ->
            runCatching {
                outFile.copyTo(File(utpDir, fileName), overwrite = true)
            }
        }
        bitmap?.recycle()
        assertTrue(
            "Captured PNG '$fileName' missing or too small (${outFile.length()} bytes)",
            outFile.isFile && outFile.length() > 20_000L
        )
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

    private data class LiveSemanticsItem(
        val texts: List<String>,
        val contentDescriptions: List<String>,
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
                val texts = node.config.getOrNull(SemanticsProperties.Text)
                    ?.map { it.text }
                    .orEmpty()
                val descs = node.config.getOrNull(SemanticsProperties.ContentDescription)
                    .orEmpty()
                if (texts.isEmpty() && descs.isEmpty()) continue
                val b = node.boundsInWindow
                val rect = Rect(
                    b.left.toInt() + winLoc[0],
                    b.top.toInt() + winLoc[1],
                    b.right.toInt() + winLoc[0],
                    b.bottom.toInt() + winLoc[1]
                )
                out += LiveSemanticsItem(texts, descs, rect)
            }
        }
        return out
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

    private fun waitUntilGone(
        scenario: ActivityScenario<DebugMapTestActivity>,
        timeoutMs: Long = 8_000L,
        predicate: (LiveSemanticsItem) -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val items = readLiveSemantics(scenario)
            if (items.none(predicate)) return
            Thread.sleep(100L)
        }
        val remaining = readLiveSemantics(scenario).flatMap { it.texts + it.contentDescriptions }
        error("Timed out waiting for semantics item to disappear; remaining=$remaining")
    }

    private fun waitForTextMatching(
        scenario: ActivityScenario<DebugMapTestActivity>,
        timeoutMs: Long = 10_000L,
        predicate: (String) -> Boolean
    ): LiveSemanticsItem {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val match = readLiveSemantics(scenario).firstOrNull { item ->
                item.texts.any(predicate)
            }
            if (match != null) return match
            Thread.sleep(100L)
        }
        val visible = readLiveSemantics(scenario).flatMap { it.texts }
        error("Timed out waiting for semantics text matching predicate (visible=$visible)")
    }

    private fun waitForText(
        scenario: ActivityScenario<DebugMapTestActivity>,
        targetText: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 10_000L
    ): LiveSemanticsItem =
        waitForTextMatching(scenario, timeoutMs = timeoutMs) { t ->
            if (prefixMatch) t.startsWith(targetText) else t == targetText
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
        prefixMatch: Boolean = false,
        timeoutMs: Long = 8_000L
    ): LiveSemanticsItem {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val match = readLiveSemantics(scenario).firstOrNull { item ->
                item.contentDescriptions.any { d ->
                    if (prefixMatch) d.startsWith(targetDesc) else d == targetDesc
                }
            }
            if (match != null) return match
            Thread.sleep(100L)
        }
        val descs = readLiveSemantics(scenario).flatMap { it.contentDescriptions }
        error("Expected semantics node with contentDescription '$targetDesc' (found=$descs)")
    }

    private fun waitForContentDescriptionBounds(
        scenario: ActivityScenario<DebugMapTestActivity>,
        targetDesc: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 8_000L
    ): Rect = waitForContentDescription(scenario, targetDesc, prefixMatch = prefixMatch, timeoutMs = timeoutMs).boundsInScreen
}
