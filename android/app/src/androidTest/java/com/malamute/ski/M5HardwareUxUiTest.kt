package com.malamute.ski

import android.Manifest
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.map.MapCameraMode
import com.malamute.ski.map.MapLightingMode
import com.malamute.ski.map.SkiMapView
import com.malamute.ski.nav.ActiveNavUiSnapshot
import com.malamute.ski.nav.NavSessionMode
import com.malamute.ski.nav.SkiRouteAdapter
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RouteDestination
import com.malamute.ski.routing.RouteLegRibbon
import com.malamute.ski.routing.RouteOrigin
import com.malamute.ski.routing.RouteTradeOff
import com.malamute.ski.routing.SkiManeuver
import com.malamute.ski.routing.SkiManeuverModifier
import com.malamute.ski.routing.SkiManeuverType
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.routing.SkiRouteStep
import com.malamute.ski.routing.SkiRouter
import com.malamute.ski.routing.StepKind
import com.malamute.ski.routing.UnitSystem
import com.malamute.ski.settings.MalamutePreferencesStore
import com.malamute.ski.settings.RoutePreviewMode
import com.malamute.ski.ui.components.MapLightingRailButton
import com.malamute.ski.ui.components.MapOrientationRailButton
import com.malamute.ski.ui.components.NavigationScreen
import com.malamute.ski.ui.components.RoutePreviewSheet
import com.malamute.ski.ui.components.SearchOverlay
import com.malamute.ski.ui.theme.MalamuteTheme
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class M5HardwareUxUiTest {

    companion object {
        private lateinit var mammoth: SkiGraph

        @JvmStatic
        @BeforeClass
        fun setUp() {
            val inst = InstrumentationRegistry.getInstrumentation()
            val testCtx = inst.context
            val targetCtx = inst.targetContext
            listOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.POST_NOTIFICATIONS
            ).forEach { perm ->
                runCatching { inst.uiAutomation.grantRuntimePermission(targetCtx.packageName, perm) }
            }
            val outDir = File(targetCtx.cacheDir, "m5-ux-pack")
            if (outDir.exists()) outDir.deleteRecursively()
            testCtx.assets.open("mammoth.skipack").use { input ->
                PackExtractor.extractZipToDirectory(input, outDir)
            }
            mammoth = SkiGraphStore.load(outDir)
        }

        @JvmStatic
        @AfterClass
        fun tearDown() {
            val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
            File(targetCtx.cacheDir, "m5-ux-pack").deleteRecursively()
        }
    }

    @Test
    fun holdToEndRequires700msAndEarlyReleaseShowsHint() {
        val snapshot = buildSampleNavSnapshot()
        val endCalls = AtomicInteger(0)

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MalamuteTheme(forceNightMode = false) {
                        NavigationScreen(
                            snapshot = snapshot,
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
                            onEndNavigation = { endCalls.incrementAndGet() }
                        )
                    }
                }
            }

            val inst = InstrumentationRegistry.getInstrumentation()
            inst.waitForIdleSync()
            Thread.sleep(250L)

            val holdRect = waitForAccessibilityBounds("HOLD TO END")
            val cx = holdRect.centerX().toFloat()
            val cy = holdRect.centerY().toFloat()

            // 1. Short tap (< 700ms): release at ~250ms -> shows hint and stays in navigation
            val shortDown = SystemClock.uptimeMillis()
            inst.sendPointerSync(MotionEvent.obtain(shortDown, shortDown, MotionEvent.ACTION_DOWN, cx, cy, 0))
            Thread.sleep(250L)
            inst.sendPointerSync(MotionEvent.obtain(shortDown, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, cx, cy, 0))
            inst.waitForIdleSync()
            Thread.sleep(200L)

            assertEquals("Early release (<700ms) must NOT end navigation", 0, endCalls.get())
            val textsAfterShort = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
            assertTrue(
                "Expected early release hint 'Hold 0.7s to end navigation' in $textsAfterShort",
                "Hold 0.7s to end navigation" in textsAfterShort
            )
            assertTrue("HOLD TO END must remain visible", "HOLD TO END" in textsAfterShort)

            // 2. Continuous hold (>= 700ms): hold ~950ms -> confirms exit
            val longDown = SystemClock.uptimeMillis()
            inst.sendPointerSync(MotionEvent.obtain(longDown, longDown, MotionEvent.ACTION_DOWN, cx, cy, 0))
            Thread.sleep(950L)
            inst.sendPointerSync(MotionEvent.obtain(longDown, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, cx, cy, 0))
            inst.waitForIdleSync()
            Thread.sleep(200L)

            assertEquals("700ms continuous hold must complete end navigation", 1, endCalls.get())
        }
    }

    @Test
    fun showWhenLockedActiveNavLocksMapGesturesAndUses36SpDistance() {
        val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
        val packDir = PackExtractor.packDirectory(targetCtx.filesDir, "fixture-resort", "m5-lock-test")
        if (packDir.exists()) packDir.deleteRecursively()
        packDir.mkdirs()

        FixtureMbtilesBuilder.buildVectorMbtiles(File(packDir, "vector.mbtiles"))
        FixtureMbtilesBuilder.buildDemMbtiles(File(packDir, "terrain_dem.mbtiles"))
        val extracted = PackExtractor.finalizeStyles(targetCtx, "fixture-resort", "m5-lock-test", packDir)
        val styleUri = Uri.fromFile(extracted.daylightStyleFile).toString()

        val snapshot = buildSampleNavSnapshot()
        var lockModeState by mutableStateOf(false)
        var lockedAttemptHint by mutableStateOf<String?>(null)
        var mapRef: MapLibreMap? = null
        val mapReadyLatch = CountDownLatch(1)

        try {
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MalamuteTheme(forceNightMode = false) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                SkiMapView(
                                    styleUri = styleUri,
                                    cameraMode = MapCameraMode.FOLLOW_NORTH_UP,
                                    center = LatLng(FixtureMbtilesBuilder.CENTER_LAT, FixtureMbtilesBuilder.CENTER_LON),
                                    zoom = 13.0,
                                    gesturesLocked = lockModeState,
                                    onLockedGestureAttempt = { lockedAttemptHint = "Unlock phone to pan map" },
                                    onMapReady = { _, map ->
                                        mapRef = map
                                        mapReadyLatch.countDown()
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                                NavigationScreen(
                                    snapshot = snapshot,
                                    gradingSystem = GradingSystem.NA,
                                    unitSystem = UnitSystem.METRIC,
                                    cameraMode = MapCameraMode.FOLLOW_COURSE_UP,
                                    lightingMode = MapLightingMode.DAYLIGHT,
                                    isNight = false,
                                    showRecenter = false,
                                    pendingUndoTrailName = null,
                                    pendingUndoSubtitle = null,
                                    pendingUndoSeconds = 0,
                                    externalHintMessage = lockedAttemptHint,
                                    onToggleCameraMode = {},
                                    onToggleLightingMode = {},
                                    onRecenter = {},
                                    onRepeatCue = {},
                                    onToggleMute = {},
                                    onDetour = {},
                                    onUndoClosure = {},
                                    onEndNavigation = {},
                                    isLockScreenMode = lockModeState
                                )
                            }
                        }
                    }
                }

                assertTrue("Timed out waiting for MapLibreMap", mapReadyLatch.await(15, TimeUnit.SECONDS))
                val map = mapRef!!
                val inst = InstrumentationRegistry.getInstrumentation()
                inst.waitForIdleSync()
                Thread.sleep(300L)

                // 1. Standard unlocked nav -> gestures enabled, distance font = 32.sp
                inst.runOnMainSync {
                    assertTrue(map.uiSettings.isScrollGesturesEnabled)
                    assertTrue(map.uiSettings.isZoomGesturesEnabled)
                    assertTrue(map.uiSettings.isRotateGesturesEnabled)
                }
                assertEquals(32f, readDistanceFontSizeSp(scenario, "180 m"), 0.1f)

                // 2. Activate lock-screen nav mode -> gestures locked, badge visible, distance font = 36.sp
                inst.runOnMainSync { lockModeState = true }
                inst.waitForIdleSync()

                waitForAccessibilityBounds("LOCK SCREEN · MAP PAN LOCKED")
                inst.runOnMainSync {
                    assertFalse("Scroll gestures must be disabled on lock screen", map.uiSettings.isScrollGesturesEnabled)
                    assertFalse("Zoom gestures must be disabled on lock screen", map.uiSettings.isZoomGesturesEnabled)
                    assertFalse("Rotate gestures must be disabled on lock screen", map.uiSettings.isRotateGesturesEnabled)
                    assertFalse("Double-tap zoom must be disabled on lock screen", map.uiSettings.isDoubleTapGesturesEnabled)
                    assertFalse("Quick-zoom must be disabled on lock screen", map.uiSettings.isQuickZoomGesturesEnabled)
                }

                assertEquals(36f, readDistanceFontSizeSp(scenario, "180 m"), 0.1f)

                // 3. Attempt pan drag on center map -> camera does NOT move & "Unlock phone to pan map" toast shows
                var initialTarget: LatLng? = null
                inst.runOnMainSync { initialTarget = map.cameraPosition.target }
                val dm = targetCtx.resources.displayMetrics
                val cx = dm.widthPixels * 0.5f
                val cy = dm.heightPixels * 0.55f
                val downTime = SystemClock.uptimeMillis()
                inst.sendPointerSync(MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, cx, cy, 0))
                Thread.sleep(30L)
                inst.sendPointerSync(MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, cx + 140f, cy + 140f, 0))
                Thread.sleep(30L)
                inst.sendPointerSync(MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, cx + 140f, cy + 140f, 0))
                inst.waitForIdleSync()

                var afterTarget: LatLng? = null
                inst.runOnMainSync { afterTarget = map.cameraPosition.target }
                assertEquals(initialTarget!!.latitude, afterTarget!!.latitude, 1e-6)
                assertEquals(initialTarget!!.longitude, afterTarget!!.longitude, 1e-6)

                waitForAccessibilityBounds("Unlock phone to pan map")
            }
        } finally {
            packDir.deleteRecursively()
        }
    }

    @Test
    fun routePreviewSimulateVisibleAt13xFontScaleAndSimNavPillCyclesSpeeds() {
        val hub = GeoPoint(37.6420321, -119.0357243)
        val advCenter = mammoth.pois.first { it.name == "Adventure Center" }
        val profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        val routes = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(hub.lat, hub.lon),
            RouteDestination.PoiTarget(advCenter),
            profile
        ).routes
        assertTrue(routes.isNotEmpty())

        val launchedSteps = mutableListOf<Int>()
        val skipCalls = AtomicInteger(0)
        var previewModeState by mutableStateOf(RoutePreviewMode.STEP_PREVIEW)
        var avoidedCountState by mutableStateOf(0)
        var simSpeed by mutableDoubleStateOf(1.0)
        var simPaused by mutableStateOf(false)
        var showNavScreen by mutableStateOf(false)
        val snapshot = buildSampleNavSnapshot()

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val baseDensity = LocalDensity.current
                    MalamuteTheme(forceNightMode = false) {
                        if (!showNavScreen) {
                            CompositionLocalProvider(
                                LocalDensity provides Density(baseDensity.density, fontScale = 1.3f)
                            ) {
                                Box(modifier = Modifier.width(360.dp).fillMaxSize()) {
                                    RoutePreviewSheet(
                                        destinationTitle = "Adventure Center",
                                        routes = routes,
                                        selectedRouteIndex = 0,
                                        riderProfile = profile,
                                        gradingSystem = GradingSystem.NA,
                                        isNight = false,
                                        onSelectRoute = {},
                                        onQueueWaitChange = {},
                                        onAvoidEntity = { _, _ -> },
                                        onStartNavigation = {},
                                        routePreviewMode = previewModeState,
                                        onLaunchPreviewOrSim = { _, stepIdx -> launchedSteps += stepIdx },
                                        avoidedRunCount = avoidedCountState,
                                        onBack = {}
                                    )
                                }
                            }
                        } else {
                            NavigationScreen(
                                snapshot = snapshot,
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
                                onEndNavigation = {},
                                navSessionMode = NavSessionMode.HIGH_FIDELITY_SIM,
                                isSimulationPaused = simPaused,
                                simulationSpeedMultiplier = simSpeed,
                                onCycleSimulationSpeed = {
                                    simSpeed = when {
                                        simSpeed < 2.0 -> 3.0
                                        simSpeed < 4.0 -> 5.0
                                        else -> 1.0
                                    }
                                },
                                onToggleSimulationPause = { simPaused = !simPaused },
                                onSkipToNextStep = { skipCalls.incrementAndGet() }
                            )
                        }
                    }
                }
            }

            val inst = InstrumentationRegistry.getInstrumentation()
            inst.waitForIdleSync()
            Thread.sleep(250L)

            // 1. Wave 5 STEP_PREVIEW at 1.3x font scale: single Start Navigation CTA, NO Simulate, NO Close, Preview pill >= 48dp
            waitForAccessibilityBounds("Start Navigation", prefixMatch = true)
            val stepPreviewTexts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
            assertFalse(
                "RoutePreviewSheet must NOT render legacy Simulate button: $stepPreviewTexts",
                stepPreviewTexts.any { it.contains("Simulate", ignoreCase = true) }
            )
            assertFalse(
                "RoutePreviewSheet must NOT render legacy Close button: $stepPreviewTexts",
                stepPreviewTexts.any { it.startsWith("Close ") }
            )
            val previewTextNode = waitForAccessibilityNode("Preview")
            var previewClickable: AccessibilityNodeInfo? = previewTextNode
            while (previewClickable != null && !previewClickable.isClickable) {
                previewClickable = previewClickable.parent
            }
            val previewBtnRect = Rect().also { (previewClickable ?: previewTextNode).getBoundsInScreen(it) }
            val densityPx = inst.targetContext.resources.displayMetrics.density
            assertTrue(
                "Expected Preview pill height >= 48dp (${previewBtnRect.height()}px vs ${48f * densityPx}px)",
                previewBtnRect.height() >= (47f * densityPx).toInt()
            )
            tapRect(previewBtnRect)
            assertEquals("Tapping Preview pill must launch step 0", listOf(0), launchedSteps)

            // 2. HIGH_FIDELITY_SIM mode + M1 active avoids banner ("Avoiding 1 run · Manage")
            inst.runOnMainSync {
                previewModeState = RoutePreviewMode.HIGH_FIDELITY_SIM
                avoidedCountState = 1
            }
            inst.waitForIdleSync()
            Thread.sleep(200L)
            val simPillRect = waitForAccessibilityBounds("Sim")
            waitForAccessibilityBounds("Avoiding 1 run · Manage")
            tapRect(simPillRect)
            assertEquals("Tapping Sim pill must launch step 0", listOf(0, 0), launchedSteps)

            // 3. Switch to HIGH_FIDELITY_SIM NavigationScreen and verify flush transport footer + DETOUR pad
            inst.runOnMainSync { showNavScreen = true }
            inst.waitForIdleSync()
            Thread.sleep(200L)

            val sim1xRect = waitForAccessibilityBounds("SIM 1x")
            val pauseNode = waitForAccessibilityContentDescription("Pause simulation")
            val pauseRect = Rect().also { pauseNode.getBoundsInScreen(it) }
            val skipNode = waitForAccessibilityContentDescription("Skip to next step")
            val skipRect = Rect().also { skipNode.getBoundsInScreen(it) }
            waitForAccessibilityBounds("Next")
            val detourRect = waitForAccessibilityBounds("DETOUR")
            val crsRect = waitForAccessibilityBounds("CRS")
            assertTrue(
                "Flush SimTransportFooter (${sim1xRect.bottom}px) must stay above right-edge CRS rail (${crsRect.top}px)",
                sim1xRect.bottom <= crsRect.top
            )
            assertTrue("DETOUR pad must be visible", detourRect.height() > 0)

            // Tap SIM 1x -> SIM 3x -> SIM 5x
            tapRect(sim1xRect)
            waitForAccessibilityBounds("SIM 3x")
            tapRect(sim1xRect)
            waitForAccessibilityBounds("SIM 5x")

            // Tap Pause simulation -> Resume simulation
            tapRect(pauseRect)
            waitForAccessibilityContentDescription("Resume simulation")

            // Tap Skip to next step ("Next")
            tapRect(skipRect)
            assertEquals("Skip to next step button must invoke callback", 1, skipCalls.get())
        }
    }

    @Test
    fun baseOrientationRailAndSearchOverlayFocusWork() {
        var mode by mutableStateOf(MapCameraMode.FOLLOW_BASE_DOWN)
        var showSearch by mutableStateOf(false)
        var query by mutableStateOf("")

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MalamuteTheme(forceNightMode = false) {
                        if (!showSearch) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(top = 72.dp, start = 24.dp),
                                contentAlignment = androidx.compose.ui.Alignment.TopStart
                            ) {
                                MapOrientationRailButton(
                                    displayMode = mode,
                                    isNight = false,
                                    onClick = {
                                        mode = when (mode) {
                                            MapCameraMode.FOLLOW_BASE_DOWN -> MapCameraMode.FOLLOW_COURSE_UP
                                            MapCameraMode.FOLLOW_COURSE_UP -> MapCameraMode.FOLLOW_NORTH_UP
                                            else -> MapCameraMode.FOLLOW_BASE_DOWN
                                        }
                                    }
                                )
                            }
                        } else {
                            SearchOverlay(
                                query = query,
                                onQueryChange = { query = it },
                                items = emptyList(),
                                parsedGpsMatch = null,
                                baseDestination = null,
                                gradingSystem = GradingSystem.NA,
                                overlay = GraphOverlay(),
                                onSelectDestination = {},
                                onPickPinOnMap = {},
                                onDismiss = { showSearch = false },
                                backHandlerEnabled = false
                            )
                        }
                    }
                }
            }

            val inst = InstrumentationRegistry.getInstrumentation()
            inst.waitForIdleSync()
            Thread.sleep(200L)

            // 1. Verify BASE rail button label & contentDescription, then tap through CRS -> N-UP
            val baseRect = waitForAccessibilityBounds("BASE")
            assertTrue(
                "Expected contentDescription 'Orientation: Base Down'",
                findAllAccessibilityNodes().any { it.contentDescription?.toString() == "Orientation: Base Down" }
            )
            val t1 = SystemClock.uptimeMillis()
            inst.sendPointerSync(MotionEvent.obtain(t1, t1, MotionEvent.ACTION_DOWN, baseRect.centerX().toFloat(), baseRect.centerY().toFloat(), 0))
            inst.sendPointerSync(MotionEvent.obtain(t1, t1 + 40, MotionEvent.ACTION_UP, baseRect.centerX().toFloat(), baseRect.centerY().toFloat(), 0))
            inst.waitForIdleSync()
            waitForAccessibilityBounds("CRS")

            val t2 = SystemClock.uptimeMillis()
            inst.sendPointerSync(MotionEvent.obtain(t2, t2, MotionEvent.ACTION_DOWN, baseRect.centerX().toFloat(), baseRect.centerY().toFloat(), 0))
            inst.sendPointerSync(MotionEvent.obtain(t2, t2 + 40, MotionEvent.ACTION_UP, baseRect.centerX().toFloat(), baseRect.centerY().toFloat(), 0))
            inst.waitForIdleSync()
            waitForAccessibilityBounds("N-UP")

            // 2. Open SearchOverlay and assert OutlinedTextField receives focus automatically
            inst.runOnMainSync { showSearch = true }
            inst.waitForIdleSync()
            Thread.sleep(250L)

            var focused = false
            val deadline = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < deadline && !focused) {
                scenario.onActivity { activity ->
                    val rootView = activity.window.decorView.findViewById<ViewGroup>(android.R.id.content)
                    val composeRoot = findRootForTest(rootView) ?: return@onActivity
                    val nodes = composeRoot.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
                    focused = nodes.any { n ->
                        n.config.getOrNull(SemanticsProperties.EditableText) != null &&
                            n.config.getOrNull(SemanticsProperties.Focused) == true
                    }
                }
                if (!focused) Thread.sleep(100L)
            }
            assertTrue("Expected SearchOverlay OutlinedTextField to receive focus", focused)
        }
    }

    @Test
    fun unifiedTurnCardTapToExpandTogglesTimelineAndKeepsDistance32SpUnlocked36SpLocked() {
        val snapshot = buildSampleNavSnapshot()
        var lockModeState by mutableStateOf(false)

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MalamuteTheme(forceNightMode = false) {
                        NavigationScreen(
                            snapshot = snapshot,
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
                            onEndNavigation = {},
                            isLockScreenMode = lockModeState,
                            onAvoidEntity = { _, _ -> }
                        )
                    }
                }
            }

            val inst = InstrumentationRegistry.getInstrumentation()
            inst.waitForIdleSync()
            Thread.sleep(250L)

            val distRect = waitForAccessibilityBounds("180 m")
            assertEquals(32f, readDistanceFontSizeSp(scenario, "180 m"), 0.1f)
            waitForAccessibilityContentDescription("Expand route steps")
            assertFalse(
                "Timeline Avoid action must be hidden while collapsed",
                findAllAccessibilityNodes().any {
                    it.contentDescription?.toString()?.startsWith("Avoid ") == true
                }
            )

            // 1. First tap on InstructionsView distance/turn card expands RouteTimelineStepList
            tapRect(distRect)
            Thread.sleep(300L)
            waitForAccessibilityContentDescription("Collapse route steps")
            waitForAccessibilityContentDescription("Avoid ", prefixMatch = true)
            assertEquals(32f, readDistanceFontSizeSp(scenario, "180 m"), 0.1f)

            // 2. Second tap collapses RouteTimelineStepList while preserving 32.sp unlocked size
            tapRect(distRect)
            Thread.sleep(300L)
            waitForAccessibilityContentDescription("Expand route steps")
            assertFalse(
                "Timeline must collapse on second tap",
                findAllAccessibilityNodes().any {
                    it.contentDescription?.toString() == "Collapse route steps" ||
                        it.contentDescription?.toString()?.startsWith("Avoid ") == true
                }
            )
            assertEquals(32f, readDistanceFontSizeSp(scenario, "180 m"), 0.1f)

            // 3. Lock screen mode scales distance to 36.sp
            inst.runOnMainSync { lockModeState = true }
            inst.waitForIdleSync()
            waitForAccessibilityBounds("LOCK SCREEN · MAP PAN LOCKED")
            assertEquals(36f, readDistanceFontSizeSp(scenario, "180 m"), 0.1f)
        }
    }

    @Test
    fun mapLightingRailButtonCyclesDayAerialNight() {
        var mode by mutableStateOf(MapLightingMode.DAYLIGHT)

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MalamuteTheme(forceNightMode = mode == MapLightingMode.FLAT_LIGHT) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = 72.dp, start = 24.dp),
                            contentAlignment = androidx.compose.ui.Alignment.TopStart
                        ) {
                            MapLightingRailButton(
                                lightingMode = mode,
                                isNight = mode == MapLightingMode.FLAT_LIGHT,
                                onClick = {
                                    mode = when (mode) {
                                        MapLightingMode.DAYLIGHT -> MapLightingMode.AERIAL
                                        MapLightingMode.AERIAL -> MapLightingMode.FLAT_LIGHT
                                        MapLightingMode.FLAT_LIGHT -> MapLightingMode.DAYLIGHT
                                    }
                                }
                            )
                        }
                    }
                }
            }

            val inst = InstrumentationRegistry.getInstrumentation()
            inst.waitForIdleSync()
            Thread.sleep(200L)

            val dayRect = waitForAccessibilityBounds("DAY")
            waitForAccessibilityContentDescription("Toggle Map Lighting: Daylight")

            tapRect(dayRect)
            Thread.sleep(200L)
            val aerialRect = waitForAccessibilityBounds("AERIAL")
            waitForAccessibilityContentDescription("Toggle Map Lighting: Aerial")

            tapRect(aerialRect)
            Thread.sleep(200L)
            val nightRect = waitForAccessibilityBounds("NIGHT")
            waitForAccessibilityContentDescription("Toggle Map Lighting: Night")

            tapRect(nightRect)
            Thread.sleep(200L)
            waitForAccessibilityBounds("DAY")
            waitForAccessibilityContentDescription("Toggle Map Lighting: Daylight")
        }
    }

    @Test
    fun routePreviewSingleRouteCompactCardAndDeduplicatedMarkClosed() {
        fun makeStep(
            stepId: String,
            kind: StepKind,
            entityId: String,
            name: String,
            difficulty: RawDifficulty,
            distM: Double,
            durS: Double
        ): SkiRouteStep {
            val pts = listOf(GeoPoint(37.642, -119.035), GeoPoint(37.644, -119.037))
            return SkiRouteStep(
                stepId = stepId,
                kind = kind,
                logicalEntityIds = if (entityId.isBlank()) emptyList() else listOf(entityId),
                primaryEntityId = entityId,
                name = name,
                pisteRef = "",
                difficulty = difficulty,
                distanceMeters = distM,
                durationSeconds = durS,
                eleDeltaMeters = if (kind == StepKind.LIFT) 200.0 else -125.0,
                geometry = pts,
                annotationsPerVertex = listOf("groomed", "groomed"),
                maneuver = SkiManeuver(
                    type = if (kind == StepKind.ARRIVE) SkiManeuverType.ARRIVE else SkiManeuverType.CONTINUE,
                    modifier = SkiManeuverModifier.STRAIGHT,
                    turnAngleDeg = 0.0,
                    bearingBeforeDeg = 0.0,
                    bearingAfterDeg = 0.0,
                    nextTitle = name,
                    nextDifficulty = difficulty,
                    nextIsLift = kind == StepKind.LIFT
                )
            )
        }

        val steps = listOf(
            makeStep("s0", StepKind.RUN, "run:broadway", "Broadway", RawDifficulty.BLUE, 450.0, 90.0),
            makeStep("s1", StepKind.LIFT, "lift:stump", "Stump Alley Express", RawDifficulty.LIFT, 400.0, 180.0),
            makeStep("s2", StepKind.RUN, "run:broadway", "Broadway", RawDifficulty.BLUE, 350.0, 90.0),
            makeStep("s3", StepKind.ARRIVE, "", "Adventure Center", RawDifficulty.WALK, 0.0, 0.0)
        )
        val singleRoute = SkiRoute(
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Adventure Center",
            steps = steps,
            geometry = steps.flatMap { it.geometry },
            canonicalEntitySignature = listOf("run:broadway", "lift:stump", "run:broadway"),
            totalDurationSeconds = 360.0,
            totalDistanceMeters = 1200.0,
            verticalDropMeters = 250.0,
            liftCount = 1,
            maxDifficulty = DifficultyTier.BLUE,
            rawMaxDifficulty = RawDifficulty.BLUE,
            legRibbons = listOf(
                RouteLegRibbon("run:broadway", isLift = false, difficulty = RawDifficulty.BLUE, fraction = 0.4f),
                RouteLegRibbon("lift:stump", isLift = true, difficulty = RawDifficulty.LIFT, fraction = 0.3f),
                RouteLegRibbon("run:broadway", isLift = false, difficulty = RawDifficulty.BLUE, fraction = 0.3f)
            ),
            edgeIdsUsed = listOf(1L, 2L, 3L)
        )
        val profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK, unitSystem = UnitSystem.METRIC)
        val avoidedCalls = mutableListOf<Pair<String, String>>()
        val launchedSteps = mutableListOf<Int>()

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MalamuteTheme(forceNightMode = false) {
                        RoutePreviewSheet(
                            destinationTitle = "Adventure Center",
                            routes = listOf(singleRoute),
                            selectedRouteIndex = 0,
                            riderProfile = profile,
                            gradingSystem = GradingSystem.NA,
                            isNight = false,
                            onSelectRoute = {},
                            onQueueWaitChange = {},
                            onAvoidEntity = { id, name -> avoidedCalls += id to name },
                            onStartNavigation = {},
                            onLaunchPreviewOrSim = { _, stepIdx -> launchedSteps += stepIdx },
                            onBack = {},
                            backHandlerEnabled = false
                        )
                    }
                }
            }

            val inst = InstrumentationRegistry.getInstrumentation()
            inst.waitForIdleSync()
            Thread.sleep(250L)

            // 1. Unified RouteTradeOffCard (columnCount = 1) renders single middot metrics + trade-off label (no multi-card siblings) and is non-clickable
            val fastestNode = waitForAccessibilityNode("Fastest")
            var fastestClickable: AccessibilityNodeInfo? = fastestNode
            while (fastestClickable != null && !fastestClickable.isClickable) {
                fastestClickable = fastestClickable.parent
            }
            assertTrue(
                "Single-route unified RouteTradeOffCard must be non-clickable status Surface",
                fastestClickable == null
            )
            waitForAccessibilityBounds("1 lift · 1.2 km · -250 m vert")
            val initialTexts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
            assertFalse("Single route should not render Easier card", "Easier" in initialTexts)
            assertFalse("Single route should not render Fewest Lifts card", "Fewest Lifts" in initialTexts)
            assertFalse(
                "RoutePreviewSheet must have zero 'Close ' pills: $initialTexts",
                initialTexts.any { it.startsWith("Close ") }
            )

            // 2. Tap "Route steps ·" toggle to expand RouteTimelineStepList & verify M3 Expressive matched pill heights + 60dp CTA
            val stepsToggleNode = waitForAccessibilityNode("Route steps ·", prefixMatch = true)
            var stepsClickable: AccessibilityNodeInfo? = stepsToggleNode
            while (stepsClickable != null && !stepsClickable.isClickable) {
                stepsClickable = stepsClickable.parent
            }
            val stepsPillRect = Rect().also { (stepsClickable ?: stepsToggleNode).getBoundsInScreen(it) }
            val previewNodeForHeight = waitForAccessibilityNode("Preview")
            var previewClickableForHeight: AccessibilityNodeInfo? = previewNodeForHeight
            while (previewClickableForHeight != null && !previewClickableForHeight.isClickable) {
                previewClickableForHeight = previewClickableForHeight.parent
            }
            val previewPillRect = Rect().also { (previewClickableForHeight ?: previewNodeForHeight).getBoundsInScreen(it) }
            val densityPx = inst.targetContext.resources.displayMetrics.density
            assertTrue(
                "Route steps pill (${stepsPillRect.height()}px) must match Preview pill (${previewPillRect.height()}px) via IntrinsicSize.Max",
                kotlin.math.abs(stepsPillRect.height() - previewPillRect.height()) <= 3
            )
            assertTrue(
                "Route steps pill height >= 48dp (${stepsPillRect.height()}px)",
                stepsPillRect.height() >= (47f * densityPx).toInt()
            )
            val startNavNode = waitForAccessibilityNode("Start Navigation", prefixMatch = true)
            var startNavClickable: AccessibilityNodeInfo? = startNavNode
            while (startNavClickable != null && !startNavClickable.isClickable) {
                startNavClickable = startNavClickable.parent
            }
            val startNavRect = Rect().also { (startNavClickable ?: startNavNode).getBoundsInScreen(it) }
            assertTrue(
                "Start Navigation CTA height >= 60dp (${startNavRect.height()}px)",
                startNavRect.height() >= (59f * densityPx).toInt()
            )
            val stepsToggleRect = waitForAccessibilityBounds("Route steps ·", prefixMatch = true)
            tapRect(stepsToggleRect)
            Thread.sleep(300L)
            waitForAccessibilityContentDescription("Hide steps")
            val stumpRowRect = waitForAccessibilityBounds("Stump Alley Express")

            // 3. Verify Avoid buttons are deduplicated per logicalEntityId
            val nodes = findAllAccessibilityNodes()
            val broadwayAvoidNodes = nodes.filter { it.contentDescription?.toString() == "Avoid Broadway" }
            val stumpAvoidNodes = nodes.filter { it.contentDescription?.toString() == "Avoid Stump Alley Express" }
            val allTimelineAvoidNodes = nodes.filter { it.contentDescription?.toString()?.startsWith("Avoid ") == true }
            assertEquals("Duplicate logicalEntityId 'run:broadway' must emit only 1 Avoid button", 1, broadwayAvoidNodes.size)
            assertEquals("Unique logicalEntityId 'lift:stump' must emit 1 Avoid button", 1, stumpAvoidNodes.size)
            assertEquals("Expected exactly 2 deduplicated timeline Avoid buttons", 2, allTimelineAvoidNodes.size)

            val broadwayBtnRect = Rect().also { broadwayAvoidNodes.first().getBoundsInScreen(it) }
            tapRect(broadwayBtnRect)
            assertEquals(listOf("run:broadway" to "Broadway"), avoidedCalls)

            // 4. Tapping a step row launches onLaunchPreviewOrSim at that step index
            tapRect(stumpRowRect)
            assertEquals("Tapping step index 1 ('Stump Alley Express') must invoke onLaunchPreviewOrSim(..., 1)", listOf(1), launchedSteps)

            // 4. Scroll the 168dp-bounded step list to confirm Destination row scrolls cleanly into view
            val swipeDown = SystemClock.uptimeMillis()
            val sx = stumpRowRect.centerX().toFloat()
            val sy = stumpRowRect.centerY().toFloat()
            inst.sendPointerSync(MotionEvent.obtain(swipeDown, swipeDown, MotionEvent.ACTION_DOWN, sx, sy, 0))
            inst.sendPointerSync(MotionEvent.obtain(swipeDown, swipeDown + 60L, MotionEvent.ACTION_MOVE, sx, sy - 140f, 0))
            inst.sendPointerSync(MotionEvent.obtain(swipeDown, swipeDown + 120L, MotionEvent.ACTION_MOVE, sx, sy - 260f, 0))
            inst.sendPointerSync(MotionEvent.obtain(swipeDown, swipeDown + 160L, MotionEvent.ACTION_UP, sx, sy - 260f, 0))
            inst.waitForIdleSync()
            waitForAccessibilityBounds("Destination")
        }
    }

    @Test
    fun malamuteAppPersistedAerialAndRealWhistlerRouteShowsZeroRawRunIds() {
        val testCtx = InstrumentationRegistry.getInstrumentation().context
        val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
        val packsRoot = File(targetCtx.filesDir, "packs")
        val prefs = MalamutePreferencesStore(targetCtx)
        val originalSettings = prefs.load()
        if (packsRoot.exists()) packsRoot.deleteRecursively()

        val extracted = testCtx.assets.open("whistler.skipack").use { input ->
            PackExtractor.extractSkipack(targetCtx, input, verifyContentHash = true)
        }
        val whistler = SkiGraphStore.load(extracted.rootDir)
        val adagioStart = whistler.edges.first {
            it.edgeKind == com.malamute.ski.graph.EdgeKind.RUN && it.name == "Adagio - Lower"
        }.coords.first()
        prefs.save(originalSettings.copy(mapLightingMode = MapLightingMode.AERIAL))

        val launchIntent = Intent().apply {
            putExtra("route_to", "Lot 3")
            putExtra("origin_lat", adagioStart.lat)
            putExtra("origin_lon", adagioStart.lon)
        }

        try {
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MalamuteApp(launchIntent = launchIntent)
                    }
                }

                val inst = InstrumentationRegistry.getInstrumentation()
                inst.waitForIdleSync()

                // 1. Verify persisted AERIAL lighting mode & real route preview appear without crashing
                waitForAccessibilityBounds("AERIAL", timeoutMs = 10_000L)
                val stepsToggleRect = waitForAccessibilityBounds("Route steps ·", prefixMatch = true, timeoutMs = 10_000L)
                waitForAccessibilityBounds("Preview", timeoutMs = 10_000L)

                // 2. Expand timeline and verify zero raw Run/Lift OSM IDs or "1 m · 1m" in accessibility tree
                tapRect(stepsToggleRect)
                Thread.sleep(350L)
                waitForAccessibilityContentDescription("Hide steps")

                val allNodes = findAllAccessibilityNodes()
                val allTexts = allNodes.mapNotNull { it.text?.toString() }
                val allDescs = allNodes.mapNotNull { it.contentDescription?.toString() }
                val combined = allTexts + allDescs
                val rawOsmIdPattern = Regex("\\b(Run|Lift) \\d+\\b")
                assertFalse(
                    "Found raw OSM Run/Lift ID in accessibility nodes: ${combined.filter { rawOsmIdPattern.containsMatchIn(it) }}",
                    combined.any { rawOsmIdPattern.containsMatchIn(it) }
                )
                assertFalse(
                    "Found '1 m · 1m' metric noise in accessibility nodes: $combined",
                    combined.any { it.contains("1 m · 1m") }
                )
            }
        } finally {
            prefs.save(originalSettings)
            packsRoot.deleteRecursively()
        }
    }

    private fun tapRect(rect: Rect) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val down = SystemClock.uptimeMillis()
        inst.sendPointerSync(
            MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, rect.centerX().toFloat(), rect.centerY().toFloat(), 0)
        )
        inst.sendPointerSync(
            MotionEvent.obtain(down, down + 40L, MotionEvent.ACTION_UP, rect.centerX().toFloat(), rect.centerY().toFloat(), 0)
        )
        inst.waitForIdleSync()
    }

    private fun waitForAccessibilityContentDescription(
        targetDesc: String,
        prefixMatch: Boolean = false
    ): AccessibilityNodeInfo {
        val deadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline) {
            val match = findAllAccessibilityNodes().firstOrNull { node ->
                val d = node.contentDescription?.toString() ?: return@firstOrNull false
                if (prefixMatch) d.startsWith(targetDesc) else d == targetDesc
            }
            if (match != null) {
                return match
            }
            Thread.sleep(100L)
        }
        error("Expected accessibility node with contentDescription '$targetDesc'")
    }

    private fun readDistanceFontSizeSp(
        scenario: ActivityScenario<DebugMapTestActivity>,
        distanceText: String
    ): Float {
        var fontSp = -1f
        scenario.onActivity { activity ->
            val rootView = activity.window.decorView.findViewById<ViewGroup>(android.R.id.content)
            val composeRoot = findRootForTest(rootView)
                ?: error("Could not find Compose RootForTest in activity view hierarchy")
            val nodes = composeRoot.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
            val distNode = nodes.firstOrNull { node ->
                node.config.getOrNull(SemanticsProperties.Text)
                    ?.any { it.text == distanceText } == true
            } ?: error("Semantics node with text '$distanceText' not found")
            val layouts = mutableListOf<TextLayoutResult>()
            distNode.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                ?: error("Semantics node '$distanceText' missing GetTextLayoutResult")
            fontSp = layouts.first().layoutInput.style.fontSize.value
        }
        return fontSp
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

    private fun buildSampleNavSnapshot(): ActiveNavUiSnapshot {
        val hub = GeoPoint(37.6420321, -119.0357243)
        val advCenter = mammoth.pois.first { it.name == "Adventure Center" }
        val skiRoute = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(hub.lat, hub.lon),
            RouteDestination.PoiTarget(advCenter),
            RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        ).routes.first { it.steps.size >= 4 }

        val adapter = SkiRouteAdapter()
        val adapted = adapter.toFerrostarRoute(skiRoute)
        val curMeta = adapter.metaForStep(adapted.ferrostarRoute.steps[0])!!
        val nextMeta = adapter.metaForStep(adapted.ferrostarRoute.steps[1])!!
        return ActiveNavUiSnapshot(
            isNavigating = true,
            routeUuid = adapted.routeUuid,
            activeSkiRoute = skiRoute,
            currentStepMeta = curMeta,
            nextStepMeta = nextMeta,
            visualInstruction = adapted.ferrostarRoute.steps[0].visualInstructions.first(),
            remainingFerrostarSteps = adapted.ferrostarRoute.steps,
            distanceToNextManeuverM = 180.0,
            durationToNextManeuverS = 25.0,
            distanceRemainingM = skiRoute.totalDistanceMeters,
            durationRemainingS = skiRoute.totalDurationSeconds,
            destinationLabel = skiRoute.destinationLabel
        )
    }

    private fun waitForAccessibilityNode(
        targetText: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 5_000L
    ): AccessibilityNodeInfo {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val match = findAllAccessibilityNodes().firstOrNull { node ->
                val t = node.text?.toString() ?: return@firstOrNull false
                if (prefixMatch) t.startsWith(targetText) else t == targetText
            }
            if (match != null) {
                return match
            }
            Thread.sleep(100L)
        }
        val visible = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
        error("Expected accessibility node with text '$targetText' (visible=$visible)")
    }

    private fun waitForAccessibilityBounds(
        targetText: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 5_000L
    ): Rect {
        return Rect().also { waitForAccessibilityNode(targetText, prefixMatch, timeoutMs).getBoundsInScreen(it) }
    }

    private fun findAllAccessibilityNodes(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            uiAutomation.clearCache()
        }
        val rootNode = uiAutomation.rootInActiveWindow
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
}
