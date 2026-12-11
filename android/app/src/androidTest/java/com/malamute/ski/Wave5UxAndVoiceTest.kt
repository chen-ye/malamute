package com.malamute.ski

import android.Manifest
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
import com.malamute.ski.pack.ExtractedPack
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.pack.PackManifest
import com.malamute.ski.pack.PackStats
import com.malamute.ski.pack.RemotePackEntry
import com.malamute.ski.routing.BranchSide
import com.malamute.ski.routing.DestinationSearch
import com.malamute.ski.routing.DivergingBranch
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RiderType
import com.malamute.ski.routing.RouteDestination
import com.malamute.ski.routing.RouteLegRibbon
import com.malamute.ski.routing.RouteOrigin
import com.malamute.ski.routing.RouteStepBuilder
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
import com.malamute.ski.settings.MalamuteSettings
import com.malamute.ski.settings.RoutePreviewMode
import com.malamute.ski.pack.PackDownloadQueueState
import com.malamute.ski.ui.components.AvoidedEntityDisplayItem
import com.malamute.ski.ui.components.AvoidedItemsSheet
import com.malamute.ski.ui.components.NavigationScreen
import com.malamute.ski.ui.components.RoutePreviewSheet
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
                    text == "Route here" || text == "Route to Lift" || text == "Route anyway"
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
                    text == "Route here" || text == "Route to Lift" || text == "Route anyway"
                }

                // 4. Tap map and trigger Avoid -> AvoidUndoSnackbar (UNDO 5s) exclusively replaces Base 1A pill
                tapPoint(screenWidth * 0.5f, screenHeight * 0.45f)
                waitForAccessibilityNodeMatching(timeoutMs = 8_000L) { text ->
                    text == "Route here" || text == "Route to Lift" || text == "Route anyway"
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

                val avoidedChipRect = waitForStableAccessibilityBounds("1 avoided")
                tapRect(avoidedChipRect)

                waitForAccessibilityBounds("Avoided This Session")
                waitForAccessibilityBounds("Clear all")
                val allowRect = waitForStableAccessibilityBounds("Allow", settleMs = 500L)
                tapRect(allowRect)
                waitUntilAccessibilityGone(timeoutMs = 5_000L) { text ->
                    text == "1 avoided" || text == "Avoided This Session"
                }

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

                waitForAccessibilityBounds("Avoided This Session")
                waitForAccessibilityBounds("Broadway")
                waitForAccessibilityBounds("Stump Alley Express")
                val firstAllowRect = waitForStableAccessibilityBounds("Allow", settleMs = 500L)
                tapRect(firstAllowRect)
                waitUntilAccessibilityGone(timeoutMs = 5_000L) { it == "Broadway" }
                assertEquals(listOf("run:broadway"), allowCalls)

                val clearRect = waitForStableAccessibilityBounds("Clear all", settleMs = 500L)
                tapRect(clearRect)
                waitForAccessibilityBounds("No avoided trails or lifts this session.", timeoutMs = 5_000L)
                assertEquals(1, clearAllCalls.get())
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
                                downloadQueueState = PackDownloadQueueState(),
                                importError = null,
                                onSettingsChange = { settingsState = it },
                                onRiderProfileChange = {},
                                onSelectPack = {},
                                onDownloadRemotePack = {},
                                onSyncCatalogClick = {},
                                onImportClick = {},
                                onDismiss = {},
                                onReplayGpxClick = {},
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

            // 6. Verify distilled 5-section SettingsAndWatchScreen
            inst.runOnMainSync { showSettings = true }
            inst.waitForIdleSync()
            Thread.sleep(250L)

            val dm = inst.targetContext.resources.displayMetrics
            fun assertNoDisallowedSettingsStrings() {
                val nodes = findAllAccessibilityNodes()
                val allTextAndDescs = nodes.mapNotNull { it.text?.toString() } +
                    nodes.mapNotNull { it.contentDescription?.toString() }
                for (bad in listOf("fēnix", "Fenix 7", "12/26", "Channel 2", "36sp", "Watch, Packs & Settings")) {
                    assertFalse(
                        "Settings must not contain '$bad': $allTextAndDescs",
                        allTextAndDescs.any { it.contains(bad, ignoreCase = true) }
                    )
                }
            }

            // Section 1-2 + top of Section 3 (Rider & Routing) visible above fold
            waitForAccessibilityBounds("Settings")
            waitForAccessibilityBounds("Notifications & Watch")
            val watchToggleRect = waitForAccessibilityBounds("Watch Turn Alerts")
            val symbolsToggleRect = waitForAccessibilityBounds("Show Difficulty Symbols")
            waitForAccessibilityBounds("Might not work on all watches")
            waitForAccessibilityBounds("Notification & DND Settings")
            val tipsRowRect = waitForAccessibilityBounds("Watch setup tips")
            waitForAccessibilityBounds("On-Mountain Controls")
            waitForAccessibilityBounds("Lock-Screen Navigation")
            waitForAccessibilityBounds("Bluetooth Media Button")
            waitForAccessibilityBounds("Rider & Routing")
            waitForAccessibilityBounds("Rider Preset")
            assertNoDisallowedSettingsStrings()

            // Watch sample switcher & Show Difficulty Symbols toggle + Watch setup tips disclosure + collapse on OFF
            waitForAccessibilityContentDescription("Watch preview: RIGHT · 120m, Meadowlark (Blue)", prefixMatch = true)
            tapRect(waitForAccessibilityBounds("Unload"))
            waitForAccessibilityContentDescription("Watch preview: UNLOAD LEFT · 120m", prefixMatch = true)
            tapRect(waitForAccessibilityBounds("Avoid"))
            waitForAccessibilityContentDescription("Watch preview: AVOID: Meadowlark", prefixMatch = true)
            tapRect(waitForAccessibilityBounds("Turn"))
            tapRect(symbolsToggleRect)
            waitForAccessibilityContentDescription("Watch preview: RIGHT · 120m, Meadowlark 🟦", prefixMatch = true)
            tapRect(symbolsToggleRect)
            waitForAccessibilityContentDescription("Watch preview: RIGHT · 120m, Meadowlark (Blue)", prefixMatch = true)

            tapRect(tipsRowRect)
            waitForAccessibilityBounds(
                "Enable app notifications during activities in your watch or companion app (not calls & texts only), and allow Malamute to bypass Do Not Disturb."
            )
            tapRect(waitForAccessibilityBounds("Watch setup tips"))

            tapRect(watchToggleRect)
            waitUntilAccessibilityGone(timeoutMs = 3_000L) { it == "Show Difficulty Symbols" }
            assertFalse(settingsState.watchTurnAlertsEnabled)
            tapRect(waitForAccessibilityBounds("Watch Turn Alerts"))
            waitForAccessibilityBounds("Show Difficulty Symbols")
            assertTrue(settingsState.watchTurnAlertsEnabled)

            // 7. Scroll through Section 3 (Rider & Routing) & Section 4 (Maps & Resort Packs)
            repeat(12) {
                val texts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
                if ("Max Difficulty" in texts && "Metric (m, km)" in texts) return@repeat
                swipeVertical(dm.widthPixels * 0.5f, dm.heightPixels * 0.68f, dm.heightPixels * 0.50f)
            }
            waitForAccessibilityBounds("Max Difficulty")
            waitForAccessibilityBounds("Avoid Flats / Catwalks")
            waitForAccessibilityBounds("Avoid T-Bars & Surface Lifts")
            waitForAccessibilityBounds("Avoid Mapped Moguls")
            waitForAccessibilityBounds("Avoid Glades")
            waitForAccessibilityBounds("Default Lift Wait")
            waitForAccessibilityBounds("Metric (m, km)")
            waitForAccessibilityBounds("Imperial (ft, mi)")

            repeat(14) {
                val texts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
                if ("Maps & Resort Packs" in texts &&
                    "Stream roads, lakes, towns & relief outside resort packs" in texts
                ) {
                    return@repeat
                }
                swipeVertical(dm.widthPixels * 0.5f, dm.heightPixels * 0.68f, dm.heightPixels * 0.50f)
            }
            assertNoDisallowedSettingsStrings()
            waitForAccessibilityBounds("Maps & Resort Packs")
            waitForAccessibilityBounds("Import file")
            waitForAccessibilityBounds("Sync catalog")
            val worldToggleRect = waitForAccessibilityBounds("Out-of-Resort World Map")
            waitForAccessibilityBounds("Stream roads, lakes, towns & relief outside resort packs")
            assertTrue(settingsState.worldBasemapEnabled)
            tapRect(worldToggleRect)
            assertFalse(settingsState.worldBasemapEnabled)
            tapRect(worldToggleRect)
            assertTrue(settingsState.worldBasemapEnabled)

            repeat(6) {
                val texts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
                if ("Show Trail Color on Route" in texts &&
                    "Soften unrelated runs and lifts while previewing or navigating" in texts
                ) {
                    return@repeat
                }
                swipeVertical(dm.widthPixels * 0.5f, dm.heightPixels * 0.68f, dm.heightPixels * 0.50f)
            }
            val showColorToggleRect = waitForAccessibilityBounds("Show Trail Color on Route")
            waitForAccessibilityBounds("Show difficulty colors along your route; turn off for a solid route line")
            assertTrue(settingsState.showDifficultyOnRoute)
            tapRect(showColorToggleRect)
            assertFalse(settingsState.showDifficultyOnRoute)
            tapRect(showColorToggleRect)
            assertTrue(settingsState.showDifficultyOnRoute)

            val dimOffRouteToggleRect = waitForAccessibilityBounds("Dim Off-Route Trails")
            waitForAccessibilityBounds("Soften unrelated runs and lifts while previewing or navigating")
            assertTrue(settingsState.dimOffRouteTrails)
            tapRect(dimOffRouteToggleRect)
            assertFalse(settingsState.dimOffRouteTrails)
            tapRect(dimOffRouteToggleRect)
            assertTrue(settingsState.dimOffRouteTrails)

            // 8. Scroll to Section 5 (Preview & Desk Testing) + Unboxed Map & Imagery Attribution
            repeat(6) {
                val texts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
                if ("Preview & Desk Testing" in texts && "Desk Testing & Custom Feed" in texts) return@repeat
                swipeVertical(dm.widthPixels * 0.5f, dm.heightPixels * 0.78f, dm.heightPixels * 0.25f)
            }
            assertNoDisallowedSettingsStrings()
            waitForAccessibilityBounds("Preview & Desk Testing")
            waitForAccessibilityBounds("Route Preview & Simulation")
            val stepPreviewPillRect = waitForAccessibilityBounds("Step Preview")
            val highFiSimPillRect = waitForAccessibilityBounds("High-Fidelity Sim")
            waitForAccessibilityBounds("Step through turns manually — no GPS or audio")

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
            waitUntilAccessibilityGone(timeoutMs = 3_000L) { it == "Default Speed" }

            // Replay .gpx Track & Custom Pack Feed URL remain reachable inside Desk Testing & Custom Feed regardless of mode
            var deskTestingRect = waitForStableAccessibilityBounds("Desk Testing & Custom Feed", settleMs = 300L)
            if (deskTestingRect.bottom > dm.heightPixels - (72f * dm.density).toInt()) {
                swipeVertical(dm.widthPixels * 0.5f, dm.heightPixels * 0.72f, dm.heightPixels * 0.48f)
                deskTestingRect = waitForStableAccessibilityBounds("Desk Testing & Custom Feed", settleMs = 250L)
            }
            tapRect(deskTestingRect)
            repeat(4) {
                val texts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
                if ("Replay .gpx Track" in texts && "Map & Imagery Attribution" in texts) return@repeat
                swipeVertical(dm.widthPixels * 0.5f, dm.heightPixels * 0.78f, dm.heightPixels * 0.25f)
            }
            assertNoDisallowedSettingsStrings()
            waitForAccessibilityBounds("Replay .gpx Track")
            waitForAccessibilityBounds("Custom Pack Feed URL")
            waitForAccessibilityBounds("Map & Imagery Attribution")
            waitForAccessibilityNodeMatching {
                it.contains("Basemap: OpenFreeMap © OpenMapTiles · OSM · Terrain Tiles by Mapzen")
            }
        }
    }

    @Test
    fun settingsEmbeddedPackManagerCollapseAndUpdateAlignmentWork() {
        val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
        val packDir = File(targetCtx.cacheDir, "wave5-ux-pack")
        fun fakePack(id: String, name: String, hash: String): ExtractedPack = ExtractedPack(
            resortId = id,
            packHash = hash,
            rootDir = packDir,
            vectorMbtiles = File(packDir, "vector.mbtiles"),
            demMbtiles = File(packDir, "terrain_dem.mbtiles"),
            daylightStyleFile = File(packDir, "style_daylight.json"),
            flatlightStyleFile = File(packDir, "style_flatlight.json"),
            manifest = PackManifest(
                resort_id = id,
                name = name,
                pack_hash = hash,
                grading_system = GradingSystem.NA,
                stats = PackStats(nodes = 100, edges = 200, runs = 45, lifts = 10)
            )
        )
        val packs = listOf(
            fakePack("alpental", "Alpental", "h1"),
            fakePack("mammoth", "Mammoth Mountain", "h2"),
            fakePack("palisades", "Palisades Tahoe", "h3"),
            fakePack("whistler", "Whistler Blackcomb", "h4")
        )
        val remote = listOf(
            RemotePackEntry(
                resort_id = "palisades",
                name = "Palisades Tahoe",
                pack_hash = "h3-new",
                grading_system = GradingSystem.NA,
                stats = PackStats(nodes = 100, edges = 200, runs = 50, lifts = 11),
                file = "palisades.skipack",
                size_bytes = 3_500_000L
            )
        )
        val selected = mutableListOf<String>()

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    SettingsAndWatchScreen(
                        settings = MalamuteSettings(),
                        riderProfile = RiderProfile(maxDifficulty = DifficultyTier.BLACK),
                        gradingSystem = GradingSystem.NA,
                        installedPacks = packs,
                        activePack = packs[1], // Mammoth Mountain
                        remoteCatalog = remote,
                        isSyncingCatalog = false,
                        downloadQueueState = PackDownloadQueueState(),
                        importError = null,
                        onSettingsChange = {},
                        onRiderProfileChange = {},
                        onSelectPack = { selected += it.resortId },
                        onDownloadRemotePack = {},
                        onSyncCatalogClick = {},
                        onImportClick = {},
                        onDismiss = {},
                        onReplayGpxClick = {},
                        backHandlerEnabled = false
                    )
                }
            }

            val inst = InstrumentationRegistry.getInstrumentation()
            inst.waitForIdleSync()
            val dm = targetCtx.resources.displayMetrics
            repeat(20) {
                val texts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
                if ("Mammoth Mountain" in texts && "Show all 4 packs" in texts) return@repeat
                swipeVertical(dm.widthPixels * 0.5f, dm.heightPixels * 0.68f, dm.heightPixels * 0.50f)
            }

            waitForAccessibilityBounds("Mammoth Mountain")
            waitForAccessibilityBounds("Active · ", prefixMatch = true)
            waitForAccessibilityBounds("Update")
            assertFalse(
                "Up-to-date/inactive pack rows must not render legacy 'Offline' pills",
                findAllAccessibilityNodes().any { it.text?.toString() == "Offline" }
            )
            val showAllRect = waitForAccessibilityBounds("Show all 4 packs")
            assertFalse(
                "Whistler Blackcomb should be collapsed behind Show all 4 packs initially",
                findAllAccessibilityNodes().any { it.text?.toString() == "Whistler Blackcomb" }
            )

            tapRect(showAllRect)
            waitForAccessibilityBounds("Whistler Blackcomb")
            val showFewerRect = waitForAccessibilityBounds("Show fewer")
            tapRect(showFewerRect)
            waitForAccessibilityBounds("Show all 4 packs")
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

    @Test
    fun routePreviewAgreementBadgesRenderCleanlyForDeduplicatedRoutes() {
        val geom = listOf(GeoPoint(37.64, -119.03), GeoPoint(37.63, -119.03))
        val step = SkiRouteStep(
            stepId = "s0",
            kind = StepKind.RUN,
            logicalEntityIds = listOf("piste:broadway"),
            primaryEntityId = "piste:broadway",
            name = "Broadway",
            pisteRef = "",
            difficulty = RawDifficulty.BLUE,
            distanceMeters = 800.0,
            durationSeconds = 300.0,
            eleDeltaMeters = -150.0,
            geometry = geom,
            annotationsPerVertex = listOf("s0", "s0"),
            maneuver = SkiManeuver(
                type = SkiManeuverType.DEPART,
                modifier = SkiManeuverModifier.STRAIGHT,
                turnAngleDeg = 0.0,
                bearingBeforeDeg = 180.0,
                bearingAfterDeg = 180.0,
                nextTitle = "Base",
                nextDifficulty = RawDifficulty.BLUE,
                nextIsLift = false
            )
        )
        val allAgreed = SkiRoute(
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Base",
            steps = listOf(step),
            geometry = geom,
            canonicalEntitySignature = listOf("piste:broadway"),
            totalDurationSeconds = 300.0,
            totalDistanceMeters = 800.0,
            verticalDropMeters = 150.0,
            liftCount = 0,
            maxDifficulty = DifficultyTier.BLUE,
            rawMaxDifficulty = RawDifficulty.BLUE,
            legRibbons = listOf(RouteLegRibbon("piste:broadway", false, RawDifficulty.BLUE, 1f)),
            edgeIdsUsed = listOf(1L),
            matchedTradeOffs = listOf(RouteTradeOff.FASTEST, RouteTradeOff.EASIER, RouteTradeOff.FEWEST_LIFTS)
        )
        val fastOnly = allAgreed.copy(
            tradeOff = RouteTradeOff.FASTEST,
            maxDifficulty = DifficultyTier.BLACK,
            rawMaxDifficulty = RawDifficulty.BLACK,
            totalDurationSeconds = 240.0,
            matchedTradeOffs = listOf(RouteTradeOff.FASTEST)
        )
        val easierAndFewest = allAgreed.copy(
            tradeOff = RouteTradeOff.EASIER,
            totalDurationSeconds = 360.0,
            matchedTradeOffs = listOf(RouteTradeOff.EASIER, RouteTradeOff.FEWEST_LIFTS)
        )

        var routesState by mutableStateOf(listOf(allAgreed))
        var riderState by mutableStateOf(RiderProfile(riderType = RiderType.SKIER, maxDifficulty = DifficultyTier.BLACK))

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MalamuteTheme(forceNightMode = false) {
                        RoutePreviewSheet(
                            destinationTitle = "Base",
                            routes = routesState,
                            selectedRouteIndex = 0,
                            riderProfile = riderState,
                            gradingSystem = GradingSystem.NA,
                            isNight = false,
                            onSelectRoute = {},
                            onQueueWaitChange = {},
                            onAvoidEntity = { _, _ -> },
                            onStartNavigation = {},
                            onBack = {},
                            backHandlerEnabled = false
                        )
                    }
                }
            }

            val inst = InstrumentationRegistry.getInstrumentation()
            inst.waitForIdleSync()
            val bestNode = waitForAccessibilityNode("Best overall")
            var bestInteractive: AccessibilityNodeInfo? = bestNode
            while (bestInteractive != null && !bestInteractive.isClickable && !bestInteractive.isCheckable) {
                bestInteractive = bestInteractive.parent
            }
            assertTrue(
                "1-card 'Best overall' unified RouteTradeOffCard must be non-clickable/non-checkable status Surface",
                bestInteractive == null
            )
            waitForAccessibilityBounds("0 lifts · 800 m · -150 m vert")
            val allAgreedTexts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
            assertFalse("Three-way deduplicated card must render 'Best overall' instead of 'Fastest': $allAgreedTexts", "Fastest" in allAgreedTexts)
            assertFalse("Must not render legacy 'Also ...' sublines: $allAgreedTexts", allAgreedTexts.any { it.startsWith("Also ") })

            inst.runOnMainSync {
                routesState = listOf(fastOnly, easierAndFewest)
            }
            inst.waitForIdleSync()
            var fastRadio: AccessibilityNodeInfo? = waitForAccessibilityNode("Fastest")
            while (fastRadio != null && !fastRadio.isCheckable) {
                fastRadio = fastRadio.parent
            }
            assertTrue(
                "Selected 2-card RouteTradeOffCard must expose checkable RadioButton semantics",
                fastRadio?.isCheckable == true && !fastRadio.isClickable
            )
            var easierRadio: AccessibilityNodeInfo? = waitForAccessibilityNode("Easier\u00A0• Fewest\u00A0Lifts")
            while (easierRadio != null && !easierRadio.isCheckable) {
                easierRadio = easierRadio.parent
            }
            assertTrue(
                "Unselected 2-card RouteTradeOffCard must be checkable + clickable",
                easierRadio?.isCheckable == true && easierRadio.isClickable
            )
            waitForAccessibilityBounds("0 lifts · 800 m")
            waitForAccessibilityBounds("-150 m vert")
            val skierTwoCardTexts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
            assertFalse("Must not render legacy 'Also ...' sublines: $skierTwoCardTexts", skierTwoCardTexts.any { it.startsWith("Also ") })

            inst.runOnMainSync {
                riderState = riderState.copy(riderType = RiderType.SNOWBOARDER)
            }
            inst.waitForIdleSync()
            waitForAccessibilityBounds("Easier\u00A0• No\u00A0Flats")
            val boardTwoCardTexts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
            assertFalse("Must not render legacy 'Also ...' sublines: $boardTwoCardTexts", boardTwoCardTexts.any { it.startsWith("Also ") })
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
        val steps = 8
        for (i in 1..steps) {
            val frac = i.toFloat() / steps.toFloat()
            val y = startY + (endY - startY) * frac
            inst.sendPointerSync(MotionEvent.obtain(down, down + i * 30L, MotionEvent.ACTION_MOVE, x, y, 0))
        }
        inst.sendPointerSync(MotionEvent.obtain(down, down + (steps + 1) * 30L, MotionEvent.ACTION_UP, x, endY, 0))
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

    private fun waitForStableAccessibilityBounds(
        targetText: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 5_000L,
        settleMs: Long = 180L
    ): Rect {
        val deadline = System.currentTimeMillis() + timeoutMs
        var prevRect: Rect? = null
        var stableSinceMs = 0L
        while (System.currentTimeMillis() < deadline) {
            val rect = Rect()
            val node = findAllAccessibilityNodes().firstOrNull { n ->
                val t = n.text?.toString() ?: return@firstOrNull false
                if (prefixMatch) t.startsWith(targetText) else t == targetText
            }
            val now = System.currentTimeMillis()
            if (node != null) {
                node.getBoundsInScreen(rect)
                if (!rect.isEmpty && prevRect == rect) {
                    if (now - stableSinceMs >= settleMs) {
                        return rect
                    }
                } else {
                    prevRect = rect
                    stableSinceMs = now
                }
            } else {
                prevRect = null
                stableSinceMs = now
            }
            Thread.sleep(90L)
        }
        return waitForAccessibilityBounds(targetText, prefixMatch = prefixMatch, timeoutMs = 500L)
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
