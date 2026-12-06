package com.malamute.ski

import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.EdgeKind
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.map.MapCameraMode
import com.malamute.ski.map.MapLightingMode
import com.malamute.ski.map.MapTapTarget
import com.malamute.ski.nav.ActiveNavUiSnapshot
import com.malamute.ski.nav.NavSessionMode
import com.malamute.ski.nav.SkiRouteAdapter
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.routing.BranchSide
import com.malamute.ski.routing.DestinationSearch
import com.malamute.ski.routing.DivergingBranch
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RouteDestination
import com.malamute.ski.routing.RouteOrigin
import com.malamute.ski.routing.RouteStepBuilder
import com.malamute.ski.routing.SkiManeuver
import com.malamute.ski.routing.SkiManeuverModifier
import com.malamute.ski.routing.SkiManeuverType
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.routing.SkiRouteStep
import com.malamute.ski.routing.SkiRouter
import com.malamute.ski.routing.StepKind
import com.malamute.ski.routing.UnitSystem
import com.malamute.ski.settings.MalamutePreferencesStore
import com.malamute.ski.settings.MalamuteSettings
import com.malamute.ski.settings.RoutePreviewMode
import com.malamute.ski.ui.components.AvoidedEntityDisplayItem
import com.malamute.ski.ui.components.AvoidedItemsSheet
import com.malamute.ski.ui.components.NavigationScreen
import com.malamute.ski.ui.components.PackDownloadState
import com.malamute.ski.ui.components.RouteTimelineStepList
import com.malamute.ski.ui.components.SearchOverlay
import com.malamute.ski.ui.components.SettingsAndWatchScreen
import com.malamute.ski.ui.theme.MalamuteTheme
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class Wave5UxAndVoiceTest {

    companion object {
        private lateinit var mammoth: SkiGraph

        @JvmStatic
        @BeforeClass
        fun setUp() {
            val testCtx = InstrumentationRegistry.getInstrumentation().context
            val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
            val outDir = File(targetCtx.cacheDir, "wave5-ux-pack")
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
            File(targetCtx.cacheDir, "wave5-ux-pack").deleteRecursively()
        }
    }

    @Test
    fun base1aQuietPillAndExclusivePinReplacementAndBack() {
        val testCtx = InstrumentationRegistry.getInstrumentation().context
        val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
        val packsRoot = File(targetCtx.filesDir, "packs")
        val prefs = MalamutePreferencesStore(targetCtx)
        val originalSettings = prefs.load()
        if (packsRoot.exists()) packsRoot.deleteRecursively()

        testCtx.assets.open("mammoth.skipack").use { input ->
            PackExtractor.extractSkipack(targetCtx, input, verifyContentHash = true)
        }
        prefs.save(originalSettings.copy(mapLightingMode = MapLightingMode.DAYLIGHT))

        try {
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MalamuteApp()
                    }
                }

                val inst = InstrumentationRegistry.getInstrumentation()
                inst.waitForIdleSync()

                // 1. Verify Base 1A quiet capsule anchored bottom-right (>= 48dp, NO full-width "Back to Base / Car")
                val baseNode = waitForAccessibilityNodeMatching(timeoutMs = 15_000L) { text ->
                    text.startsWith("Base ·")
                }
                val baseClickable = findClickableAncestor(baseNode)
                val baseRect = Rect().also { baseClickable.getBoundsInScreen(it) }
                val dm = targetCtx.resources.displayMetrics
                val screenWidth = dm.widthPixels
                val screenHeight = dm.heightPixels
                val density = dm.density

                assertTrue(
                    "Base 1A quiet pill must be anchored bottom-right (left=${baseRect.left}, screenW=$screenWidth)",
                    baseRect.left > screenWidth / 3
                )
                assertTrue(
                    "Base 1A quiet pill height must be >= 48dp (${baseRect.height()}px vs ${48f * density}px)",
                    baseRect.height() >= (47f * density).toInt()
                )
                val initialTexts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
                assertFalse(
                    "Must NOT render legacy full-width 'Back to Base / Car' button: $initialTexts",
                    initialTexts.any { it.contains("Back to Base", ignoreCase = true) }
                )

                // 2. Tap the map -> SelectedFeatureCard exclusively replaces the Base 1A quiet pill
                Thread.sleep(500L)
                tapPoint(screenWidth * 0.5f, screenHeight * 0.45f)
                waitForAccessibilityNodeMatching(timeoutMs = 8_000L) { text ->
                    text == "Route here" || text == "Route anyway"
                }
                waitUntilAccessibilityGone(timeoutMs = 2_500L) { text ->
                    text.startsWith("Base ·") || text == "Base / Car"
                }

                // 3. Predictive Back dismisses SelectedFeatureCard back to Base 1A quiet pill
                scenario.onActivity { activity ->
                    activity.onBackPressedDispatcher.onBackPressed()
                }
                inst.waitForIdleSync()
                waitForAccessibilityNodeMatching(timeoutMs = 5_000L) { text ->
                    text.startsWith("Base ·") || text == "Base / Car"
                }
                waitUntilAccessibilityGone(timeoutMs = 2_500L) { text ->
                    text == "Route here" || text == "Route anyway"
                }

                // 4. Tap map and trigger Avoid -> AvoidUndoSnackbar (UNDO 5s) exclusively replaces Base 1A pill
                tapPoint(screenWidth * 0.5f, screenHeight * 0.45f)
                waitForAccessibilityNodeMatching(timeoutMs = 8_000L) { text ->
                    text == "Route here" || text == "Route anyway"
                }
                val avoidBtn = findAllAccessibilityNodes().firstOrNull { it.text?.toString() == "Avoid" }
                if (avoidBtn != null) {
                    tapRect(Rect().also { findClickableAncestor(avoidBtn).getBoundsInScreen(it) })
                    waitForAccessibilityBounds("UNDO (", prefixMatch = true)
                    waitUntilAccessibilityGone(timeoutMs = 2_500L) { text ->
                        text.startsWith("Base ·") || text == "Base / Car"
                    }
                    tapRect(waitForAccessibilityBounds("UNDO (", prefixMatch = true))
                    waitForAccessibilityNodeMatching(timeoutMs = 5_000L) { text ->
                        text.startsWith("Base ·") || text == "Base / Car"
                    }
                }
            }
        } finally {
            prefs.save(originalSettings)
            packsRoot.deleteRecursively()
        }
    }

    @Test
    fun selectedFeatureCardAvoidAllowLiveClosedAndManageSheet() {
        val testCtx = InstrumentationRegistry.getInstrumentation().context
        val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
        val packsRoot = File(targetCtx.filesDir, "packs")
        val prefs = MalamutePreferencesStore(targetCtx)
        val originalSettings = prefs.load()
        if (packsRoot.exists()) packsRoot.deleteRecursively()

        testCtx.assets.open("mammoth.skipack").use { input ->
            PackExtractor.extractSkipack(targetCtx, input, verifyContentHash = true)
        }
        prefs.save(originalSettings.copy(mapLightingMode = MapLightingMode.DAYLIGHT))

        val launchIntent = Intent().apply {
            putExtra("route_to", "Main Lodge")
        }

        try {
            // 1. End-to-end MalamuteApp: avoid a step -> M1 banner + AvoidUndoSnackbar -> Explore "1 avoided" chip -> AvoidedItemsSheet
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MalamuteApp(launchIntent = launchIntent)
                    }
                }

                val inst = InstrumentationRegistry.getInstrumentation()
                inst.waitForIdleSync()

                val stepsToggleRect = waitForAccessibilityBounds("Route steps ·", prefixMatch = true, timeoutMs = 10_000L)
                tapRect(stepsToggleRect)
                Thread.sleep(300L)

                val avoidAction = waitForAccessibilityContentDescription("Avoid ", prefixMatch = true)
                tapRect(Rect().also { avoidAction.getBoundsInScreen(it) })

                waitForAccessibilityBounds("Avoiding ", prefixMatch = true)
                waitForAccessibilityBounds("UNDO (", prefixMatch = true)
                waitForAccessibilityNodeMatching { it.startsWith("Avoiding 1 ") && it.endsWith("Manage") }

                val backBtn = waitForAccessibilityContentDescription("Back to explore")
                tapRect(Rect().also { backBtn.getBoundsInScreen(it) })
                Thread.sleep(300L)

                val avoidedChipRect = waitForAccessibilityBounds("1 avoided")
                tapRect(avoidedChipRect)

                waitForAccessibilityBounds("Avoided This Session")
                waitForAccessibilityBounds("Clear all")
                Thread.sleep(450L)
                val allowRect = waitForAccessibilityBounds("Allow")
                tapRect(allowRect)
                Thread.sleep(450L)

                val textsAfterAllow = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
                assertFalse(
                    "Allowing the sole avoided item must close AvoidedItemsSheet and clear '1 avoided' chip: $textsAfterAllow",
                    "1 avoided" in textsAfterAllow || "Avoided This Session" in textsAfterAllow
                )
            }

            // 2. AvoidedItemsSheet multi-item Allow + Clear all interactions
            val sampleItems = listOf(
                AvoidedEntityDisplayItem(
                    entityId = "run:broadway",
                    name = "Broadway",
                    difficulty = RawDifficulty.BLUE,
                    pisteRef = "",
                    isLift = false
                ),
                AvoidedEntityDisplayItem(
                    entityId = "lift:stump",
                    name = "Stump Alley Express",
                    difficulty = RawDifficulty.LIFT,
                    pisteRef = "",
                    isLift = true
                )
            )
            var sheetItems by mutableStateOf(sampleItems)
            val allowCalls = mutableListOf<String>()
            val clearAllCalls = AtomicInteger(0)

            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MalamuteTheme(forceNightMode = false) {
                            AvoidedItemsSheet(
                                items = sheetItems,
                                gradingSystem = GradingSystem.NA,
                                onAllowItem = { id ->
                                    allowCalls += id
                                    sheetItems = sheetItems.filterNot { it.entityId == id }
                                },
                                onClearAll = {
                                    clearAllCalls.incrementAndGet()
                                    sheetItems = emptyList()
                                },
                                onDismiss = {}
                            )
                        }
                    }
                }

                val inst = InstrumentationRegistry.getInstrumentation()
                inst.waitForIdleSync()
                Thread.sleep(250L)

                waitForAccessibilityBounds("Avoided This Session")
                waitForAccessibilityBounds("Broadway")
                waitForAccessibilityBounds("Stump Alley Express")
                val firstAllowRect = waitForAccessibilityBounds("Allow")
                tapRect(firstAllowRect)
                assertEquals(listOf("run:broadway"), allowCalls)

                val clearRect = waitForAccessibilityBounds("Clear all")
                tapRect(clearRect)
                assertEquals(1, clearAllCalls.get())
                waitForAccessibilityBounds("No avoided trails or lifts this session.")
            }

            // 3. SearchOverlay live-hold / live-closed / avoided badge states from GraphOverlay
            val runIds = mammoth.edges
                .filter { it.edgeKind == EdgeKind.RUN && !RouteStepBuilder.isUnnamedEntity(it.name) }
                .map { it.logicalEntityId }
                .distinct()
                .take(3)
            val overlay = GraphOverlay(
                avoidedEntityIds = setOf(runIds[0]),
                liveHoldEntityIds = setOf(runIds[1]),
                liveClosedEntityIds = setOf(runIds[2])
            )
            val allSearchItems = DestinationSearch.search(mammoth, "", overlay, limit = 1000)
            val searchItems = allSearchItems.filter {
                it is com.malamute.ski.routing.SearchDestination.RunOrBowl && it.logicalEntityId in runIds
            }
            assertEquals("Expected all 3 badged runs from DestinationSearch", 3, searchItems.size)

            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MalamuteTheme(forceNightMode = false) {
                            SearchOverlay(
                                query = "",
                                onQueryChange = {},
                                items = searchItems,
                                parsedGpsMatch = null,
                                baseDestination = mammoth.baseDestination,
                                gradingSystem = GradingSystem.NA,
                                overlay = overlay,
                                onSelectDestination = {},
                                onPickPinOnMap = {},
                                onDismiss = {},
                                backHandlerEnabled = false
                            )
                        }
                    }
                }

                val inst = InstrumentationRegistry.getInstrumentation()
                inst.waitForIdleSync()
                Thread.sleep(250L)

                val foundBadges = mutableSetOf<String>()
                val dm = targetCtx.resources.displayMetrics
                repeat(4) {
                    val texts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
                    for (badge in listOf("AVOIDED", "ON HOLD", "CLOSED")) {
                        if (badge in texts) foundBadges += badge
                    }
                    if (foundBadges.size < 3) {
                        swipeVertical(dm.widthPixels * 0.5f, dm.heightPixels * 0.45f, dm.heightPixels * 0.22f)
                    }
                }
                assertTrue(
                    "Expected AVOIDED, ON HOLD, and CLOSED badges in SearchOverlay, found $foundBadges",
                    foundBadges.containsAll(listOf("AVOIDED", "ON HOLD", "CLOSED"))
                )
            }
        } finally {
            prefs.save(originalSettings)
            packsRoot.deleteRecursively()
        }
    }

    @Test
    fun stepPreviewModeDockSwipeQuietCardAndControls() {
        val route = findRunThenLiftRoute(mammoth)
        val liftStepIdx = route.steps.indexOfFirst { it.kind == StepKind.LIFT }
        assertTrue("Expected lift step index >= 1", liftStepIdx >= 1)

        val adapter = SkiRouteAdapter()
        val adapted = adapter.toFerrostarRoute(route, "step-preview", GradingSystem.NA)

        fun snapshotForStep(idx: Int): ActiveNavUiSnapshot {
            val safeIdx = idx.coerceIn(0, route.steps.lastIndex)
            val curStep = route.steps[safeIdx]
            val nextStep = route.steps.getOrNull(safeIdx + 1)
            val curMeta = adapter.metaForStepId(curStep.stepId)
            val nextMeta = nextStep?.let { adapter.metaForStepId(it.stepId) }
            val curFsStep = adapted.ferrostarRoute.steps.getOrNull(safeIdx)
            val remFsSteps = if (safeIdx < adapted.ferrostarRoute.steps.size) {
                adapted.ferrostarRoute.steps.subList(safeIdx, adapted.ferrostarRoute.steps.size)
            } else {
                emptyList()
            }
            return ActiveNavUiSnapshot(
                isNavigating = curStep.kind != StepKind.ARRIVE,
                isComplete = curStep.kind == StepKind.ARRIVE,
                routeUuid = adapted.routeUuid,
                activeSkiRoute = route,
                currentStepMeta = curMeta,
                nextStepMeta = nextMeta,
                visualInstruction = curFsStep?.visualInstructions?.firstOrNull(),
                remainingFerrostarSteps = remFsSteps,
                distanceToNextManeuverM = curStep.distanceMeters,
                durationToNextManeuverS = curStep.durationSeconds,
                distanceRemainingM = route.steps.drop(safeIdx).sumOf { it.distanceMeters },
                durationRemainingS = route.steps.drop(safeIdx).sumOf { it.durationSeconds },
                isChairliftQuietMode = curStep.kind == StepKind.LIFT,
                userGeoPoint = curStep.geometry.firstOrNull(),
                destinationLabel = route.destinationLabel
            )
        }

        var stepIdx by mutableIntStateOf(0)
        var showSettings by mutableStateOf(false)
        var settingsState by mutableStateOf(MalamuteSettings())
        val riderProfile = RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK)
        val startNavCalls = AtomicInteger(0)
        val detourCalls = AtomicInteger(0)
        val exitCalls = AtomicInteger(0)

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MalamuteTheme(forceNightMode = false) {
                        if (!showSettings) {
                            NavigationScreen(
                                snapshot = snapshotForStep(stepIdx),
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
                                onDetour = { detourCalls.incrementAndGet() },
                                onUndoClosure = {},
                                onEndNavigation = {},
                                navSessionMode = NavSessionMode.STEP_PREVIEW,
                                stepPreviewStepIndex = stepIdx,
                                stepPreviewTotalSteps = route.steps.size,
                                onStepPreviewPrev = { if (stepIdx > 0) stepIdx-- },
                                onStepPreviewNext = { if (stepIdx < route.steps.lastIndex) stepIdx++ },
                                onStepPreviewJumpToIndex = { stepIdx = it.coerceIn(0, route.steps.lastIndex) },
                                onStartNavFromStepPreview = { startNavCalls.incrementAndGet() },
                                onExitStepPreview = { exitCalls.incrementAndGet() }
                            )
                        } else {
                            SettingsAndWatchScreen(
                                settings = settingsState,
                                riderProfile = riderProfile,
                                gradingSystem = GradingSystem.NA,
                                installedPacks = emptyList(),
                                activePack = null,
                                remoteCatalog = emptyList(),
                                isSyncingCatalog = false,
                                downloadState = PackDownloadState(),
                                importError = null,
                                onSettingsChange = { settingsState = it },
                                onUnitSystemChange = {},
                                onOpenRiderProfile = {},
                                onSelectPack = {},
                                onDownloadRemotePack = {},
                                onSyncCatalogClick = {},
                                onImportClick = {},
                                onDismiss = {},
                                backHandlerEnabled = false
                            )
                        }
                    }
                }
            }

            val inst = InstrumentationRegistry.getInstrumentation()
            inst.waitForIdleSync()
            Thread.sleep(250L)

            // 1. Verify Step Preview 2-tier Turn Banner + flush dock + absence of THEN / SIM pill
            val prevRect = waitForAccessibilityBounds("Prev")
            val stepCounterRect = waitForAccessibilityBounds("Step 1 / ${route.steps.size}")
            val nextRect = waitForAccessibilityBounds("Next")
            val startNavRect = waitForAccessibilityBounds("START NAV")
            val detourRect = waitForAccessibilityBounds("DETOUR")
            val exitRect = waitForAccessibilityBounds("EXIT")

            val initialTexts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
            assertFalse("Step Preview must NOT render THEN bar: $initialTexts", "THEN" in initialTexts)
            assertFalse("Step Preview must NOT render SIM pill: $initialTexts", initialTexts.any { it.startsWith("SIM ") })

            // 2. Tap Next -> Step 2 / N; tap Prev -> Step 1 / N
            tapRect(nextRect)
            waitForAccessibilityBounds("Step 2 / ${route.steps.size}")
            tapRect(prevRect)
            waitForAccessibilityBounds("Step 1 / ${route.steps.size}")

            // 3. Horizontal swipe left -> advances step; horizontal swipe right -> steps back
            val swipeY = (stepCounterRect.top - 40f).coerceAtLeast(160f)
            val leftSwipeStartX = (nextRect.right - 24f).coerceAtLeast(stepCounterRect.centerX() + 180f)
            val leftSwipeEndX = (prevRect.left + 24f).coerceAtMost(stepCounterRect.centerX() - 180f)
            swipeHorizontal(leftSwipeStartX, leftSwipeEndX, swipeY)
            waitForAccessibilityBounds("Step 2 / ${route.steps.size}")

            swipeHorizontal(leftSwipeEndX, leftSwipeStartX, swipeY)
            waitForAccessibilityBounds("Step 1 / ${route.steps.size}")

            // 4. Advance to LIFT step and verify Chairlift Quiet Mode card ("QUIET MODE" + "Unload alert ready")
            for (targetStep in 1..liftStepIdx) {
                tapRect(waitForAccessibilityBounds("Next"))
                waitForAccessibilityBounds("Step ${targetStep + 1} / ${route.steps.size}")
            }
            waitForAccessibilityBounds("QUIET MODE")
            waitForAccessibilityBounds("Unload alert ready")

            // 5. Verify corner pads START NAV, DETOUR, EXIT invoke callbacks
            tapRect(waitForAccessibilityBounds("START NAV"))
            tapRect(waitForAccessibilityBounds("DETOUR"))
            tapRect(waitForAccessibilityBounds("EXIT"))
            assertEquals(1, startNavCalls.get())
            assertEquals(1, detourCalls.get())
            assertEquals(1, exitCalls.get())

            // 6. Verify SettingsAndWatchScreen Card #3 ("Route Preview & Simulation")
            inst.runOnMainSync { showSettings = true }
            inst.waitForIdleSync()
            Thread.sleep(250L)

            val dm = inst.targetContext.resources.displayMetrics
            repeat(4) {
                val texts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
                if ("Route Preview & Simulation" in texts && "High-Fidelity Sim" in texts) return@repeat
                swipeVertical(dm.widthPixels * 0.5f, dm.heightPixels * 0.78f, dm.heightPixels * 0.30f)
            }

            waitForAccessibilityBounds("Route Preview & Simulation")
            val stepPreviewPillRect = waitForAccessibilityBounds("Step Preview")
            val highFiSimPillRect = waitForAccessibilityBounds("High-Fidelity Sim")
            waitForAccessibilityBounds("Google Maps-style turn stepping, no GPS or audio")

            tapRect(highFiSimPillRect)
            assertEquals(RoutePreviewMode.HIGH_FIDELITY_SIM, settingsState.routePreviewMode)
            waitForAccessibilityBounds("Default Speed")
            waitForAccessibilityBounds("1x")
            val speed3xRect = waitForAccessibilityBounds("3x")
            val speed5xRect = waitForAccessibilityBounds("5x")

            tapRect(speed3xRect)
            assertEquals(3.0, settingsState.defaultSimSpeed, 0.01)
            tapRect(speed5xRect)
            assertEquals(5.0, settingsState.defaultSimSpeed, 0.01)

            tapRect(stepPreviewPillRect)
            assertEquals(RoutePreviewMode.STEP_PREVIEW, settingsState.routePreviewMode)

            val settingsTexts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
            assertFalse(
                "SettingsAndWatchScreen must contain zero '36sp' developer jargon: $settingsTexts",
                settingsTexts.any { it.contains("36sp", ignoreCase = true) }
            )

            // 7. Scroll to Card #5 and verify Out-of-Resort World Map switch + OpenFreeMap attribution
            repeat(5) {
                val texts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
                if ("Out-of-Resort World Map" in texts && "Map & Imagery Attribution" in texts) return@repeat
                swipeVertical(dm.widthPixels * 0.5f, dm.heightPixels * 0.78f, dm.heightPixels * 0.25f)
            }
            val worldToggleRect = waitForAccessibilityBounds("Out-of-Resort World Map")
            waitForAccessibilityBounds("Stream roads, lakes, towns & relief outside resort packs")
            waitForAccessibilityNodeMatching {
                it.contains("Basemap: OpenFreeMap © OpenMapTiles · OSM · Terrain Tiles by Mapzen")
            }
            assertTrue(settingsState.worldBasemapEnabled)
            tapRect(worldToggleRect)
            assertFalse(settingsState.worldBasemapEnabled)
            tapRect(worldToggleRect)
            assertTrue(settingsState.worldBasemapEnabled)
        }
    }

    @Test
    fun selectedFeatureCardAllStatesAndFontScaleWork() {
        val target = MapTapTarget.Edge(
            logicalEntityId = "piste:broadway",
            name = "Broadway",
            difficulty = RawDifficulty.BLUE,
            pisteRef = "",
            isLift = false,
            lat = 37.642,
            lon = -119.035
        )
        var overlayState by mutableStateOf(GraphOverlay())
        var fontScaleState by mutableStateOf(1.0f)
        val routedCalls = AtomicInteger(0)

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val baseDensity = LocalDensity.current
                    MalamuteTheme(forceNightMode = false) {
                        CompositionLocalProvider(
                            LocalDensity provides Density(baseDensity.density, fontScale = fontScaleState)
                        ) {
                            SelectedFeatureCard(
                                tapTarget = target,
                                gradingSystem = GradingSystem.NA,
                                overlay = overlayState,
                                isNight = false,
                                onAvoid = { id, _, _, _ -> overlayState = overlayState.withAvoided(id) },
                                onAllow = { id -> overlayState = overlayState.withoutAvoided(id) },
                                onRoute = { routedCalls.incrementAndGet() },
                                onDismiss = {}
                            )
                        }
                    }
                }
            }

            val inst = InstrumentationRegistry.getInstrumentation()
            inst.waitForIdleSync()

            // 1. Open state: Avoid + Route here
            val avoidRect = waitForAccessibilityBounds("Avoid")
            waitForAccessibilityBounds("Route here")
            tapRect(avoidRect)

            // 2. Avoided state: AVOIDED pill + Stop avoiding + Route anyway
            waitForAccessibilityBounds("AVOIDED")
            waitForAccessibilityBounds("Stop avoiding")
            val routeAnywayRect = waitForAccessibilityBounds("Route anyway")

            // 3. 1.3x font scale abbreviates "Stop avoiding" -> "Allow"
            inst.runOnMainSync { fontScaleState = 1.3f }
            inst.waitForIdleSync()
            waitForAccessibilityBounds("Allow")

            // 4. Route anyway clears avoid and invokes onRoute
            tapRect(routeAnywayRect)
            assertEquals(1, routedCalls.get())
            assertFalse(overlayState.isAvoided("piste:broadway"))

            // 5. Live hold -> ON HOLD badge + Route anyway CTA
            inst.runOnMainSync {
                fontScaleState = 1.0f
                overlayState = GraphOverlay(liveHoldEntityIds = setOf("piste:broadway"))
            }
            inst.waitForIdleSync()
            waitForAccessibilityBounds("ON HOLD")
            waitForAccessibilityBounds("Route anyway")

            // 6. Live closed -> CLOSED badge + disabled Closed by resort
            inst.runOnMainSync {
                overlayState = GraphOverlay(liveClosedEntityIds = setOf("piste:broadway"))
            }
            inst.waitForIdleSync()
            waitForAccessibilityBounds("CLOSED")
            val closedNode = waitForAccessibilityNode("Closed by resort")
            assertFalse(findClickableAncestor(closedNode).isEnabled)
        }
    }

    @Test
    fun tier2DivergeRowInvokesStepClickCallback() {
        val geom = listOf(GeoPoint(37.64, -119.03), GeoPoint(37.63, -119.03))
        fun makeDivergeStep(
            id: String,
            name: String,
            isSameRun: Boolean,
            branches: List<DivergingBranch> = emptyList()
        ) = SkiRouteStep(
            stepId = id,
            kind = StepKind.RUN,
            logicalEntityIds = listOf("piste:main"),
            primaryEntityId = "piste:main",
            name = name,
            pisteRef = "",
            difficulty = RawDifficulty.BLUE,
            distanceMeters = 180.0,
            durationSeconds = 20.0,
            eleDeltaMeters = -30.0,
            geometry = geom,
            annotationsPerVertex = listOf(id, id),
            maneuver = SkiManeuver(
                type = SkiManeuverType.FORK,
                modifier = SkiManeuverModifier.SLIGHT_RIGHT,
                turnAngleDeg = 15.0,
                bearingBeforeDeg = 180.0,
                bearingAfterDeg = 195.0,
                nextTitle = name,
                nextDifficulty = RawDifficulty.BLUE,
                nextIsLift = false,
                divergingBranches = branches,
                isSameRunContinuation = isSameRun
            )
        )

        val steps = listOf(
            makeDivergeStep(
                id = "s0",
                name = "Stump Alley",
                isSameRun = true,
                branches = listOf(
                    DivergingBranch(
                        name = "Highway 86",
                        difficulty = RawDifficulty.BLUE,
                        isLift = false,
                        side = BranchSide.LEFT
                    )
                )
            ),
            makeDivergeStep(
                id = "s1-tier2",
                name = "Stump Alley",
                isSameRun = false
            )
        )
        val clickedSteps = mutableListOf<String>()

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MalamuteTheme(forceNightMode = false) {
                        RouteTimelineStepList(
                            steps = steps,
                            unitSystem = UnitSystem.METRIC,
                            gradingSystem = GradingSystem.NA,
                            isNight = false,
                            onStepClick = { clickedSteps += it.stepId }
                        )
                    }
                }
            }

            val inst = InstrumentationRegistry.getInstrumentation()
            inst.waitForIdleSync()
            Thread.sleep(200L)

            val tier2Node = waitForAccessibilityNode("Keep right", prefixMatch = true)
            tapRect(Rect().also { findClickableAncestor(tier2Node).getBoundsInScreen(it) })
            assertEquals(listOf("s1-tier2"), clickedSteps)
        }
    }

    private fun findRunThenLiftRoute(graph: SkiGraph): SkiRoute {
        val baseDest = graph.baseDestination?.toRouteDestination()
        val targets = buildList {
            if (baseDest != null) add(baseDest)
            graph.edges
                .filter { it.edgeKind == EdgeKind.LIFT_RIDE && it.eleDeltaM > 100.0 }
                .distinctBy { it.logicalEntityId }
                .take(8)
                .forEach { add(RouteDestination.LogicalEntityTarget(it.logicalEntityId, it.name, preferTop = true)) }
        }
        val candidateRuns = graph.edges
            .filter {
                it.edgeKind == EdgeKind.RUN &&
                    it.lengthM >= 120.0 &&
                    !RouteStepBuilder.isUnnamedEntity(it.name)
            }
            .distinctBy { it.logicalEntityId }
            .take(40)
        for (runEdge in candidateRuns) {
            val originPt = GeoMath.slicePolyline(runEdge.coords, 0.2, 0.2).firstOrNull() ?: continue
            for (dest in targets) {
                val res = SkiRouter.route(
                    graph,
                    RouteOrigin.SurfacePoint(originPt.lat, originPt.lon),
                    dest,
                    RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK)
                )
                val match = res.routes.firstOrNull { r ->
                    val liftIdx = r.steps.indexOfFirst { it.kind == StepKind.LIFT }
                    r.steps.size >= 3 && r.steps[0].kind == StepKind.RUN && liftIdx in 1..4
                }
                if (match != null) return match
            }
        }
        error("Expected Mammoth route starting on RUN and reaching a LIFT step within 4 steps")
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo {
        var cur: AccessibilityNodeInfo? = node
        while (cur != null && !cur.isClickable) {
            cur = cur.parent
        }
        return cur ?: node
    }

    private fun tapRect(rect: Rect) {
        tapPoint(rect.centerX().toFloat(), rect.centerY().toFloat())
    }

    private fun tapPoint(x: Float, y: Float) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val down = SystemClock.uptimeMillis()
        inst.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0))
        inst.sendPointerSync(MotionEvent.obtain(down, down + 40L, MotionEvent.ACTION_UP, x, y, 0))
        inst.waitForIdleSync()
    }

    private fun swipeHorizontal(startX: Float, endX: Float, y: Float) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val down = SystemClock.uptimeMillis()
        inst.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, startX, y, 0))
        val steps = 4
        for (i in 1..steps) {
            val frac = i.toFloat() / steps.toFloat()
            val x = startX + (endX - startX) * frac
            inst.sendPointerSync(MotionEvent.obtain(down, down + i * 35L, MotionEvent.ACTION_MOVE, x, y, 0))
        }
        inst.sendPointerSync(MotionEvent.obtain(down, down + (steps + 1) * 35L, MotionEvent.ACTION_UP, endX, y, 0))
        inst.waitForIdleSync()
        Thread.sleep(200L)
    }

    private fun swipeVertical(x: Float, startY: Float, endY: Float) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val down = SystemClock.uptimeMillis()
        inst.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, startY, 0))
        val steps = 4
        for (i in 1..steps) {
            val frac = i.toFloat() / steps.toFloat()
            val y = startY + (endY - startY) * frac
            inst.sendPointerSync(MotionEvent.obtain(down, down + i * 35L, MotionEvent.ACTION_MOVE, x, y, 0))
        }
        inst.sendPointerSync(MotionEvent.obtain(down, down + (steps + 1) * 35L, MotionEvent.ACTION_UP, x, endY, 0))
        inst.waitForIdleSync()
        Thread.sleep(200L)
    }

    private fun waitUntilAccessibilityGone(
        timeoutMs: Long = 2_500L,
        predicate: (String) -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val texts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
            if (texts.none(predicate)) return
            Thread.sleep(80L)
        }
        val remaining = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
        error("Timed out waiting for accessibility node to disappear; remaining=$remaining")
    }

    private fun waitForAccessibilityNodeMatching(
        timeoutMs: Long = 5_000L,
        predicate: (String) -> Boolean
    ): AccessibilityNodeInfo {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val match = findAllAccessibilityNodes().firstOrNull { node ->
                val t = node.text?.toString() ?: return@firstOrNull false
                predicate(t)
            }
            if (match != null) return match
            Thread.sleep(100L)
        }
        val visible = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
        error("Timed out waiting for accessibility node matching predicate (visible=$visible)")
    }

    private fun waitForAccessibilityNode(
        targetText: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 5_000L
    ): AccessibilityNodeInfo =
        waitForAccessibilityNodeMatching(timeoutMs = timeoutMs) { t ->
            if (prefixMatch) t.startsWith(targetText) else t == targetText
        }

    private fun waitForAccessibilityBounds(
        targetText: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 5_000L
    ): Rect = Rect().also {
        waitForAccessibilityNode(targetText, prefixMatch = prefixMatch, timeoutMs = timeoutMs)
            .getBoundsInScreen(it)
    }

    private fun waitForAccessibilityContentDescription(
        targetDesc: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 5_000L
    ): AccessibilityNodeInfo {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val match = findAllAccessibilityNodes().firstOrNull { node ->
                val d = node.contentDescription?.toString() ?: return@firstOrNull false
                if (prefixMatch) d.startsWith(targetDesc) else d == targetDesc
            }
            if (match != null) return match
            Thread.sleep(100L)
        }
        error("Expected accessibility node with contentDescription '$targetDesc'")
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
}
