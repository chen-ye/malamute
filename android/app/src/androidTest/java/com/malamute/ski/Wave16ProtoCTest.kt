package com.malamute.ski

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
import com.malamute.ski.graph.SkiPoi
import com.malamute.ski.map.MapLightingMode
import com.malamute.ski.map.MapTapTarget
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.routing.DestinationSearch
import com.malamute.ski.routing.QueueWaitPreset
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
import com.malamute.ski.ui.components.DestinationBadgeMeta
import com.malamute.ski.ui.components.DifficultyBadge
import com.malamute.ski.ui.components.MaxDifficultySegmentedBar
import com.malamute.ski.ui.components.RoutePreviewSheet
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
import org.maplibre.android.tile.TileOperation
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(AndroidJUnit4::class)
class Wave16ProtoCTest {

    companion object {
        private lateinit var mammoth: SkiGraph
        private lateinit var heavenly: SkiGraph

        @JvmStatic
        @BeforeClass
        fun setUpClass() {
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

            fun unpackCache(assetName: String, dirName: String): SkiGraph {
                val out = File(targetCtx.cacheDir, dirName)
                if (out.exists()) out.deleteRecursively()
                testCtx.assets.open(assetName).use { PackExtractor.extractZipToDirectory(it, out) }
                return SkiGraphStore.load(out)
            }
            mammoth = unpackCache("mammoth.skipack", "w16-mammoth-pack")
            heavenly = unpackCache("heavenly.skipack", "w16-heavenly-pack")
        }

        @JvmStatic
        @AfterClass
        fun tearDownClass() {
            val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
            File(targetCtx.cacheDir, "w16-mammoth-pack").deleteRecursively()
            File(targetCtx.cacheDir, "w16-heavenly-pack").deleteRecursively()
        }
    }

    @Test
    fun protoCSegmentedMaxBarNaAndEuTouchTargetsAt360DpAndFontScales() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val densityPx = inst.targetContext.resources.displayMetrics.density
        val minTouchPx = (47f * densityPx).toInt()
        val min52Px = (51f * densityPx).toInt()
        val min56Px = (55f * densityPx).toInt()

        var gradingState by mutableStateOf(GradingSystem.NA)
        var fontScaleState by mutableStateOf(1.0f)
        var profileState by mutableStateOf(RiderProfile(maxDifficulty = DifficultyTier.BLACK))

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val baseDensity = LocalDensity.current
                    MalamuteTheme(forceNightMode = false) {
                        CompositionLocalProvider(
                            LocalDensity provides Density(baseDensity.density, fontScale = fontScaleState)
                        ) {
                            Box(modifier = Modifier.width(360.dp).fillMaxSize()) {
                                RoutePreviewSheet(
                                    destinationTitle = "Eagle Lodge",
                                    destinationBadge = DestinationBadgeMeta.Poi("lodge"),
                                    routes = emptyList(),
                                    selectedRouteIndex = 0,
                                    riderProfile = profileState,
                                    gradingSystem = gradingState,
                                    isNight = false,
                                    failureReason = "No open route within ${profileState.maxDifficulty.displayLabel} difficulty cap",
                                    onSelectRoute = {},
                                    onQueueWaitChange = {},
                                    onRiderProfileChange = { profileState = it },
                                    onAvoidEntity = { _, _ -> },
                                    onStartNavigation = {},
                                    onBack = {},
                                    backHandlerEnabled = false
                                )
                            }
                        }
                    }
                }
            }

            inst.waitForIdleSync()
            Thread.sleep(200L)

            fun assertAllTierCellsSingleRowAndMin52Dp(system: GradingSystem, scale: Float) {
                val tiers = DifficultyTier.selectableFor(system)
                val tuneNode = waitForAccessibilityContentDescription("Routing rules", prefixMatch = true)
                val tuneRect = Rect().also { tuneNode.getBoundsInScreen(it) }
                assertTrue("Tune button width >= 52dp at $system/$scale (${tuneRect.width()}px vs $min52Px)", tuneRect.width() >= min52Px)
                assertTrue("Tune button height >= 52dp at $system/$scale (${tuneRect.height()}px vs $min52Px)", tuneRect.height() >= min52Px)

                val tops = mutableListOf<Int>()
                for (tier in tiers) {
                    val cellNode = waitForAccessibilityContentDescription("Max difficulty ${tier.displayLabel}", prefixMatch = true)
                    val r = Rect().also { cellNode.getBoundsInScreen(it) }
                    tops += r.top
                    assertTrue(
                        "$system/$scale cell ${tier.displayLabel} width ${r.width()}px must be >= $minTouchPx",
                        r.width() >= minTouchPx
                    )
                    assertTrue(
                        "$system/$scale cell ${tier.displayLabel} height ${r.height()}px must be >= $min52Px (52dp)",
                        r.height() >= min52Px
                    )
                    assertTrue(
                        "$system/$scale cell ${tier.displayLabel} height (${r.height()}px) must match Tune (${tuneRect.height()}px)",
                        kotlin.math.abs(r.height() - tuneRect.height()) <= 3
                    )
                    assertTrue(
                        "$system/$scale cell ${tier.displayLabel} top (${r.top}) must align with Tune top (${tuneRect.top})",
                        kotlin.math.abs(r.top - tuneRect.top) <= 3
                    )
                    assertTrue(
                        "$system/$scale cell ${tier.displayLabel} must sit left of Tune (${r.right} <= ${tuneRect.left})",
                        r.right <= tuneRect.left
                    )
                }
                assertTrue("All tier cells must sit on 1 horizontal row: $tops", tops.max() - tops.min() <= 6)
                waitForAccessibilityBounds("MAX")
            }

            // Verify Top Destination Pill >= 56dp height (bounded)
            scenario.onActivity { act ->
                val rootView = act.window.decorView.findViewById<ViewGroup>(android.R.id.content)
                val composeRoot = findRootForTest(rootView)!!
                val topPill = composeRoot.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
                    .first { it.config.getOrNull(SemanticsProperties.TestTag) == "route_preview_top_pill" }
                val h = topPill.boundsInWindow.height
                assertTrue("Top destination pill height >= 56dp (${h}px vs $min56Px)", h >= min56Px)
            }

            // 1. NA 4-tier @ 1.0x and 1.3x
            assertAllTierCellsSingleRowAndMin52Dp(GradingSystem.NA, 1.0f)
            inst.runOnMainSync { fontScaleState = 1.3f }
            inst.waitForIdleSync()
            Thread.sleep(150L)
            assertAllTierCellsSingleRowAndMin52Dp(GradingSystem.NA, 1.3f)

            // 2. EU 5-tier @ 1.3x and 1.0x (52.0 dp/cell >= 48dp!)
            inst.runOnMainSync {
                gradingState = GradingSystem.EU
                profileState = profileState.copy(maxDifficulty = DifficultyTier.RED)
            }
            inst.waitForIdleSync()
            Thread.sleep(150L)
            assertAllTierCellsSingleRowAndMin52Dp(GradingSystem.EU, 1.3f)

            inst.runOnMainSync { fontScaleState = 1.0f }
            inst.waitForIdleSync()
            Thread.sleep(150L)
            assertAllTierCellsSingleRowAndMin52Dp(GradingSystem.EU, 1.0f)

            // 3. Actionable No-Route recovery CTA: "Raise cap to 2x Black"
            val raiseNode = waitForAccessibilityNode("Raise cap to 2x Black")
            var raiseClickable: AccessibilityNodeInfo? = raiseNode
            while (raiseClickable != null && !raiseClickable.isClickable) {
                raiseClickable = raiseClickable.parent
            }
            val raiseCta = Rect().also { (raiseClickable ?: raiseNode).getBoundsInScreen(it) }
            assertTrue("Recovery CTA height >= 48dp (${raiseCta.height()}px vs $minTouchPx)", raiseCta.height() >= minTouchPx)
            tapRect(raiseCta)
            assertEquals(DifficultyTier.DOUBLE_BLACK, profileState.maxDifficulty)
        }
    }

    @Test
    fun protoCCompact360x640At13xFontScaleKeepsTopPillUnoccludedStartNavPinnedAnd3ColEtaReadable() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val densityPx = inst.targetContext.resources.displayMetrics.density
        val compactMaxHeightPx = (640f * densityPx)
        val geom = listOf(GeoPoint(37.642, -119.035), GeoPoint(37.644, -119.037))

        fun step(id: String, kind: StepKind, name: String, diff: RawDifficulty, durS: Double) = SkiRouteStep(
            stepId = id,
            kind = kind,
            logicalEntityIds = listOf(id),
            primaryEntityId = id,
            name = name,
            pisteRef = "",
            difficulty = diff,
            distanceMeters = 600.0,
            durationSeconds = durS,
            eleDeltaMeters = if (kind == StepKind.LIFT) 220.0 else -180.0,
            geometry = geom,
            annotationsPerVertex = listOf(id, id),
            maneuver = SkiManeuver(
                type = SkiManeuverType.TURN,
                modifier = SkiManeuverModifier.RIGHT,
                turnAngleDeg = 45.0,
                bearingBeforeDeg = 0.0,
                bearingAfterDeg = 45.0,
                nextTitle = name,
                nextDifficulty = diff,
                nextIsLift = kind == StepKind.LIFT
            )
        )

        fun makeRoute(tradeOff: RouteTradeOff, durS: Double, diff: RawDifficulty, tier: DifficultyTier): SkiRoute =
            SkiRoute(
                tradeOff = tradeOff,
                destinationLabel = "Main Lodge · Summit Base",
                steps = listOf(
                    step("l1_${tradeOff.name}", StepKind.LIFT, "Chair 1", RawDifficulty.LIFT, durS * 0.4),
                    step("r1_${tradeOff.name}", StepKind.RUN, "Broadway", diff, durS * 0.6),
                    step("arr_${tradeOff.name}", StepKind.ARRIVE, "Main Lodge", RawDifficulty.WALK, 0.0)
                ),
                geometry = geom,
                canonicalEntitySignature = listOf("l1_${tradeOff.name}", "r1_${tradeOff.name}"),
                totalDurationSeconds = durS,
                totalDistanceMeters = 3200.0,
                verticalDropMeters = 1480.0,
                liftCount = 1,
                maxDifficulty = tier,
                rawMaxDifficulty = diff,
                legRibbons = listOf(
                    RouteLegRibbon("l1", isLift = true, difficulty = RawDifficulty.LIFT, fraction = 0.45f),
                    RouteLegRibbon("r1", isLift = false, difficulty = diff, fraction = 0.55f)
                ),
                edgeIdsUsed = listOf(1L, 2L)
            )

        val routes = listOf(
            makeRoute(RouteTradeOff.FASTEST, 4320.0, RawDifficulty.BLACK, DifficultyTier.BLACK),
            makeRoute(RouteTradeOff.EASIER, 4680.0, RawDifficulty.BLUE, DifficultyTier.BLUE),
            makeRoute(RouteTradeOff.FEWEST_LIFTS, 5100.0, RawDifficulty.DOUBLE_BLACK, DifficultyTier.DOUBLE_BLACK)
        )
        var profileState by mutableStateOf(
            RiderProfile().applyPreset(RiderType.SNOWBOARDER).copy(
                maxDifficulty = DifficultyTier.DOUBLE_BLACK,
                avoidMoguls = true
            )
        )
        var selectedIdx by mutableIntStateOf(0)

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val baseDensity = LocalDensity.current
                    MalamuteTheme(forceNightMode = false) {
                        CompositionLocalProvider(
                            LocalDensity provides Density(baseDensity.density, fontScale = 1.3f)
                        ) {
                            Box(modifier = Modifier.width(360.dp).height(640.dp)) {
                                RoutePreviewSheet(
                                    destinationTitle = "Main Lodge · Summit Base",
                                    destinationBadge = DestinationBadgeMeta.Poi("lodge"),
                                    routes = routes,
                                    selectedRouteIndex = selectedIdx,
                                    riderProfile = profileState,
                                    gradingSystem = GradingSystem.NA,
                                    isNight = false,
                                    onSelectRoute = { selectedIdx = it },
                                    onQueueWaitChange = {},
                                    onRiderProfileChange = { profileState = it },
                                    onAvoidEntity = { _, _ -> },
                                    onStartNavigation = {},
                                    avoidedRunCount = 2,
                                    avoidedLiftCount = 1,
                                    onManageAvoidsClick = {},
                                    hasLiveLiftWaitData = false,
                                    onBack = {},
                                    backHandlerEnabled = false
                                )
                            }
                        }
                    }
                }
            }

            inst.waitForIdleSync()
            Thread.sleep(200L)

            fun assertBoundsUnoccludedAndPinned(
                phase: String,
                requireTuneVisible: Boolean = true,
                requireEtaVisible: Boolean = true
            ): Pair<androidx.compose.ui.geometry.Rect, androidx.compose.ui.geometry.Rect> {
                lateinit var outTopPill: androidx.compose.ui.geometry.Rect
                lateinit var outStartNav: androidx.compose.ui.geometry.Rect
                scenario.onActivity { act ->
                    val contentView = act.window.decorView.findViewById<ViewGroup>(android.R.id.content)
                    val contentLoc = IntArray(2)
                    contentView.getLocationInWindow(contentLoc)
                    val containerBottomInWindow = contentLoc[1] + compactMaxHeightPx
                    val composeRoot = findRootForTest(contentView)!!
                    val nodes = composeRoot.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)

                    val topPill = nodes.firstOrNull {
                        it.config.getOrNull(SemanticsProperties.TestTag) == "route_preview_top_pill"
                    } ?: error("[$phase] Missing route_preview_top_pill")

                    val tuneNode = nodes.firstOrNull { n ->
                        n.config.getOrNull(SemanticsProperties.ContentDescription)
                            ?.any { it.startsWith("Routing rules") } == true
                    } ?: error("[$phase] Missing Routing rules button")

                    val startNavText = nodes.firstOrNull { n ->
                        n.config.getOrNull(SemanticsProperties.Text)
                            ?.any { it.text.startsWith("Start Navigation") } == true
                    } ?: error("[$phase] Missing Start Navigation CTA")

                    val etaNode = nodes.firstOrNull { n ->
                        n.config.getOrNull(SemanticsProperties.Text)
                            ?.any { it.text == "1h 12m" } == true
                    } ?: error("[$phase] Missing 3-col 1h 12m ETA node")

                    val topPillRect = topPill.boundsInWindow
                    val tuneRect = tuneNode.boundsInWindow
                    val startNavRect = startNavText.boundsInWindow
                    val winLoc = IntArray(2)
                    act.window.decorView.getLocationOnScreen(winLoc)
                    outTopPill = topPillRect.translate(winLoc[0].toFloat(), winLoc[1].toFloat())
                    outStartNav = startNavRect.translate(winLoc[0].toFloat(), winLoc[1].toFloat())

                    if (requireTuneVisible) {
                        assertTrue(
                            "[$phase] Top pill bottom (${topPillRect.bottom}) must stay strictly above Tune (${tuneRect.top})",
                            topPillRect.bottom <= tuneRect.top
                        )
                    }
                    assertTrue(
                        "[$phase] Top pill bottom (${topPillRect.bottom}) must stay above Start Navigation (${startNavRect.top})",
                        topPillRect.bottom < startNavRect.top
                    )
                    assertTrue(
                        "[$phase] Pinned Start Navigation bottom (${startNavRect.bottom}) must fit inside 640dp ($containerBottomInWindow)",
                        startNavRect.bottom <= containerBottomInWindow + 4f
                    )
                    assertTrue(
                        "[$phase] Start Navigation height (${startNavRect.height}) must remain visible",
                        startNavRect.height >= 16f
                    )
                    if (requireEtaVisible) {
                        assertTrue(
                            "[$phase] 3-col 1.3x ETA node must remain bounded and visible (${etaNode.boundsInWindow})",
                            etaNode.boundsInWindow.width > 0f &&
                                etaNode.boundsInWindow.height > 0f &&
                                etaNode.boundsInWindow.bottom <= startNavRect.top
                        )
                    }
                }
                return outTopPill to outStartNav
            }

            // 1. Collapsed at 360x640 @ 1.3x with M1 active avoids + 3-col cards
            assertBoundsUnoccludedAndPinned("collapsed-360x640-1.3x")

            // 2. Expand Routing Tray + M1 + 3-col cards -> sheet bounds stay strictly below top pill & Start Nav stays pinned
            val tuneRect = Rect().also {
                waitForAccessibilityContentDescription("Routing rules", prefixMatch = true).getBoundsInScreen(it)
            }
            tapRect(tuneRect)
            waitForAccessibilityBounds("Avoid Moguls")
            waitForAccessibilityBounds("Reset")
            inst.waitForIdleSync()
            Thread.sleep(250L)
            val (topRectWin, startRectWin) = assertBoundsUnoccludedAndPinned(
                phase = "tray-expanded-360x640-1.3x",
                requireTuneVisible = true,
                requireEtaVisible = false
            )

            // 3. Scroll scrollable middle content down to reveal 3-col cards while top pill & Start Nav stay fixed
            val scrollX = (180f * densityPx)
            val scrollY1 = (startRectWin.top - 40f * densityPx).coerceAtLeast(topRectWin.bottom + 80f * densityPx)
            val scrollY2 = topRectWin.bottom + 40f * densityPx
            val down = SystemClock.uptimeMillis()
            inst.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, scrollX, scrollY1, 0))
            for (step in 1..10) {
                Thread.sleep(20L)
                val t = SystemClock.uptimeMillis()
                val y = scrollY1 + (scrollY2 - scrollY1) * (step / 10f)
                inst.sendPointerSync(MotionEvent.obtain(down, t, MotionEvent.ACTION_MOVE, scrollX, y, 0))
            }
            Thread.sleep(20L)
            inst.sendPointerSync(MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, scrollX, scrollY2, 0))
            inst.waitForIdleSync()
            Thread.sleep(200L)
            assertBoundsUnoccludedAndPinned(
                phase = "tray-expanded-scrolled-360x640-1.3x",
                requireTuneVisible = false,
                requireEtaVisible = true
            )
        }
    }

    @Test
    fun protoCTrayMutualExclusionPredictiveBackNoRouteAndSelfHidingLiftWait() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val geom = listOf(GeoPoint(37.642, -119.035), GeoPoint(37.644, -119.037))
        fun step(id: String, kind: StepKind, name: String, diff: RawDifficulty, durS: Double) = SkiRouteStep(
            stepId = id,
            kind = kind,
            logicalEntityIds = listOf(id),
            primaryEntityId = id,
            name = name,
            pisteRef = "",
            difficulty = diff,
            distanceMeters = 300.0,
            durationSeconds = durS,
            eleDeltaMeters = if (kind == StepKind.LIFT) 150.0 else -80.0,
            geometry = geom,
            annotationsPerVertex = listOf(id, id),
            maneuver = SkiManeuver(
                type = SkiManeuverType.TURN,
                modifier = SkiManeuverModifier.RIGHT,
                turnAngleDeg = 45.0,
                bearingBeforeDeg = 0.0,
                bearingAfterDeg = 45.0,
                nextTitle = name,
                nextDifficulty = diff,
                nextIsLift = kind == StepKind.LIFT
            )
        )
        fun routeWithLifts(waitS: Int): SkiRoute {
            val liftDur = 240.0 + waitS
            val steps = listOf(
                step("p1", StepKind.RUN, "Broadway", RawDifficulty.BLUE, 120.0),
                step("l1", StepKind.LIFT, "Chair 1", RawDifficulty.LIFT, liftDur),
                step("l2", StepKind.LIFT, "Chair 2", RawDifficulty.LIFT, liftDur),
                step("p2", StepKind.RUN, "Cornice", RawDifficulty.DOUBLE_BLACK, 180.0),
                step("arr", StepKind.ARRIVE, "Summit", RawDifficulty.WALK, 0.0)
            )
            return SkiRoute(
                tradeOff = RouteTradeOff.FASTEST,
                destinationLabel = "Summit",
                steps = steps,
                geometry = geom,
                canonicalEntitySignature = listOf("p1", "l1", "l2", "p2"),
                totalDurationSeconds = 300.0 + 2 * liftDur,
                totalDistanceMeters = 1200.0,
                verticalDropMeters = 160.0,
                liftCount = 2,
                maxDifficulty = DifficultyTier.DOUBLE_BLACK,
                rawMaxDifficulty = RawDifficulty.DOUBLE_BLACK,
                legRibbons = listOf(
                    RouteLegRibbon("p1", isLift = false, difficulty = RawDifficulty.BLUE, fraction = 0.2f),
                    RouteLegRibbon("l1", isLift = true, difficulty = RawDifficulty.LIFT, fraction = 0.25f),
                    RouteLegRibbon("l2", isLift = true, difficulty = RawDifficulty.LIFT, fraction = 0.25f),
                    RouteLegRibbon("p2", isLift = false, difficulty = RawDifficulty.DOUBLE_BLACK, fraction = 0.2f),
                    RouteLegRibbon("w1", isLift = false, difficulty = RawDifficulty.WALK, fraction = 0.1f)
                ),
                edgeIdsUsed = listOf(1L, 2L)
            )
        }
        val zeroLiftRoute = routeWithLifts(0).copy(
            steps = listOf(
                step("p1", StepKind.RUN, "Broadway", RawDifficulty.BLUE, 240.0),
                step("arr", StepKind.ARRIVE, "Base", RawDifficulty.WALK, 0.0)
            ),
            totalDurationSeconds = 240.0,
            liftCount = 0,
            legRibbons = listOf(RouteLegRibbon("p1", isLift = false, difficulty = RawDifficulty.BLUE, fraction = 1.0f))
        )

        var profileState by mutableStateOf(RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK))
        var routesState by mutableStateOf(listOf(routeWithLifts(QueueWaitPreset.NORMAL.waitSeconds)))
        var selectedIdxState by mutableIntStateOf(0)
        var hasLiveWait by mutableStateOf(false)
        var failureReasonState by mutableStateOf<String?>(null)
        var avoidedRunCountState by mutableIntStateOf(0)
        val backCalls = AtomicInteger(0)
        val manageAvoidsCalls = AtomicInteger(0)
        val densityPx = inst.targetContext.resources.displayMetrics.density

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MalamuteTheme(forceNightMode = false) {
                        RoutePreviewSheet(
                            destinationTitle = "Summit",
                            destinationBadge = DestinationBadgeMeta.Lift,
                            routes = routesState,
                            selectedRouteIndex = selectedIdxState,
                            riderProfile = profileState,
                            gradingSystem = GradingSystem.NA,
                            isNight = false,
                            failureReason = failureReasonState,
                            onSelectRoute = { selectedIdxState = it },
                            onQueueWaitChange = { preset ->
                                profileState = profileState.copy(queueWaitPreset = preset)
                                routesState = listOf(routeWithLifts(preset.waitSeconds))
                            },
                            onRiderProfileChange = { profileState = it },
                            onAvoidEntity = { _, _ -> },
                            onStartNavigation = {},
                            avoidedRunCount = avoidedRunCountState,
                            onManageAvoidsClick = { manageAvoidsCalls.incrementAndGet() },
                            hasLiveLiftWaitData = hasLiveWait,
                            onBack = { backCalls.incrementAndGet() }
                        )
                    }
                }
            }

            inst.waitForIdleSync()
            Thread.sleep(200L)

            // 1. Header is pure (no [◆ Ski] / Board pill), ribbon semantics present, Assumed lift wait visible, Start Nav >= 60dp
            val visibleTexts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
            assertFalse("Header must NOT render 'Ski' rider pill: $visibleTexts", "Ski" in visibleTexts)
            assertFalse("Top QUEUE WAIT bar must be removed: $visibleTexts", "QUEUE WAIT" in visibleTexts)
            waitForAccessibilityContentDescription("Route legs: Blue, Lift, Lift, 2x Black, Walk")
            val waitFootnoteRect = waitForAccessibilityBounds("Assumed lift wait: Normal (5m)", prefixMatch = true)

            val startNavNode = waitForAccessibilityNode("Start Navigation", prefixMatch = true)
            var startNavClickable: AccessibilityNodeInfo? = startNavNode
            while (startNavClickable != null && !startNavClickable.isClickable) {
                startNavClickable = startNavClickable.parent
            }
            val startNavRect = Rect().also { (startNavClickable ?: startNavNode).getBoundsInScreen(it) }
            assertTrue("Start Navigation CTA >= 60dp (${startNavRect.height()}px)", startNavRect.height() >= (59f * densityPx).toInt())

            // 2. Tap Assumed lift wait -> expands compact MalamuteSegmentedControl (>= 48dp RadioButtons); tap Busy 12m -> ETA recalculates live (23m -> 37m)
            waitForAccessibilityBounds("23m")
            tapRect(waitFootnoteRect)
            val busyRect = waitForAccessibilityBounds("Busy 12m")
            val min48Px = (47f * densityPx).toInt()
            val animDeadline = System.currentTimeMillis() + 2_000L
            var busyRadioHeightPx = 0
            var foundBusyRadio = false
            while (System.currentTimeMillis() < animDeadline) {
                scenario.onActivity { act ->
                    val rootView = act.window.decorView.findViewById<ViewGroup>(android.R.id.content)
                    val composeRoot = findRootForTest(rootView)!!
                    val semNodes = composeRoot.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
                    fun hasTextDesc(node: androidx.compose.ui.semantics.SemanticsNode, t: String): Boolean {
                        if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == t } == true) return true
                        return node.children.any { hasTextDesc(it, t) }
                    }
                    val busyRadio = semNodes.firstOrNull { n ->
                        n.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton &&
                            hasTextDesc(n, "Busy 12m")
                    }
                    foundBusyRadio = busyRadio != null
                    busyRadioHeightPx = busyRadio?.boundsInWindow?.height?.toInt() ?: 0
                }
                if (foundBusyRadio && busyRadioHeightPx >= min48Px) break
                Thread.sleep(60L)
            }
            assertTrue("Assumed lift wait expanded control must expose Role.RadioButton via MalamuteSegmentedControl", foundBusyRadio)
            assertTrue("Compact lift wait option >= 48dp ($busyRadioHeightPx px vs $min48Px)", busyRadioHeightPx >= min48Px)
            val settledBusyRect = waitForAccessibilityBounds("Busy 12m")
            tapRect(settledBusyRect)
            waitForAccessibilityBounds("37m")
            waitForAccessibilityBounds("Assumed lift wait: Busy (12m)", prefixMatch = true)

            // 3. Tap [Tune] -> opens Routing Tray & auto-collapses Lift Wait!
            val tuneRect = Rect().also {
                waitForAccessibilityContentDescription("Routing rules", prefixMatch = true).getBoundsInScreen(it)
            }
            tapRect(tuneRect)
            waitForAccessibilityBounds("Snowboarder")
            waitForAccessibilityBounds("Avoid Moguls")
            waitForAccessibilityBounds("Avoid Glades")
            waitUntilAccessibilityGone(timeoutMs = 3_000L) { it == "Busy 12m" }

            // 4. Snowboarder preset sets Avoid Flats + Avoid T-Bars while preserving Avoid Moguls; Reset restores
            tapRect(waitForAccessibilityBounds("Avoid Moguls"))
            assertTrue(profileState.avoidMoguls)
            waitForAccessibilityBounds("Customised · 1 rule")

            tapRect(waitForAccessibilityBounds("Snowboarder"))
            assertTrue(profileState.avoidCatwalks)
            assertTrue(profileState.avoidSurfaceLifts)
            assertTrue("Preset switch must preserve Avoid Moguls", profileState.avoidMoguls)
            waitForAccessibilityBounds("Customised · 3 rules")

            // Unchecking Avoid T-Bars updates profile honestly
            tapRect(waitForAccessibilityBounds("Avoid T-Bars"))
            assertFalse(profileState.avoidSurfaceLifts)
            waitForAccessibilityBounds("Customised · 2 rules")

            tapRect(waitForAccessibilityBounds("Reset"))
            assertEquals(RiderType.SNOWBOARDER, profileState.riderType)
            assertTrue(profileState.avoidCatwalks)
            assertTrue(profileState.avoidSurfaceLifts)
            assertFalse(profileState.avoidMoguls)
            waitForAccessibilityBounds("Snowboarder defaults")

            // 5. Predictive Back collapses Routing Tray FIRST without calling onBack!
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            inst.waitForIdleSync()
            waitUntilAccessibilityGone(timeoutMs = 3_000L) { it == "Avoid Moguls" }
            assertEquals("Predictive Back must collapse tray first before exiting sheet", 0, backCalls.get())

            // Second Predictive Back exits sheet
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            inst.waitForIdleSync()
            assertEquals(1, backCalls.get())

        // 6. 0-lift route hides Assumed lift wait completely (0dp); live wait data hides it too
            inst.runOnMainSync { routesState = listOf(zeroLiftRoute) }
            inst.waitForIdleSync()
            waitUntilAccessibilityGone(timeoutMs = 3_000L) { it.startsWith("Assumed lift wait") }

            // 6b. Bulleted route card titles ("Fastest\u00A0• No\u00A0Flats", "Best overall"), Role.RadioButton + selectableGroup when > 1, non-clickable status Surface when == 1
            val fastNoFlats = routeWithLifts(QueueWaitPreset.NORMAL.waitSeconds).copy(
                tradeOff = RouteTradeOff.FASTEST,
                matchedTradeOffs = listOf(RouteTradeOff.FASTEST, RouteTradeOff.FEWEST_LIFTS)
            )
            val easierOnly = zeroLiftRoute.copy(
                tradeOff = RouteTradeOff.EASIER,
                matchedTradeOffs = listOf(RouteTradeOff.EASIER)
            )
            inst.runOnMainSync {
                selectedIdxState = 0
                routesState = listOf(fastNoFlats, easierOnly)
                profileState = profileState.applyPreset(RiderType.SNOWBOARDER)
            }
            inst.waitForIdleSync()
            waitForAccessibilityBounds("Fastest\u00A0• No\u00A0Flats")
            val easierCardBounds = waitForAccessibilityBounds("Easier")
            waitForAccessibilityBounds("2 lifts · 1.2 km")
            waitForAccessibilityBounds("-160 m vert")
            val twoCardTexts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
            assertFalse("RoutePreviewSheet must not render 'Also ...': $twoCardTexts", twoCardTexts.any { it.startsWith("Also ") })

            scenario.onActivity { act ->
                val rootView = act.window.decorView.findViewById<ViewGroup>(android.R.id.content)
                val composeRoot = findRootForTest(rootView)!!
                val semNodes = composeRoot.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
                fun hasTextDesc(node: androidx.compose.ui.semantics.SemanticsNode, t: String): Boolean {
                    if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == t } == true) return true
                    return node.children.any { hasTextDesc(it, t) }
                }
                val radioCards = semNodes.filter { n ->
                    n.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton &&
                        (hasTextDesc(n, "Fastest\u00A0• No\u00A0Flats") || hasTextDesc(n, "Easier"))
                }
                assertEquals("Expected 2 Role.RadioButton route cards", 2, radioCards.size)
                assertTrue(
                    "Multi-card parent row must expose SelectableGroup",
                    radioCards.all { rc ->
                        var p = rc.parent
                        var foundGroup = false
                        while (p != null) {
                            if (p.config.getOrNull(SemanticsProperties.SelectableGroup) != null) {
                                foundGroup = true
                                break
                            }
                            p = p.parent
                        }
                        foundGroup
                    }
                )
            }
            tapRect(easierCardBounds)
            assertEquals("Tapping second RouteTradeOffCard must select index 1", 1, selectedIdxState)

            val bestOverall = fastNoFlats.copy(
                matchedTradeOffs = listOf(RouteTradeOff.FASTEST, RouteTradeOff.EASIER, RouteTradeOff.FEWEST_LIFTS)
            )
            inst.runOnMainSync {
                selectedIdxState = 0
                routesState = listOf(bestOverall)
            }
            inst.waitForIdleSync()
            waitForAccessibilityBounds("Best overall")
            waitForAccessibilityBounds("2 lifts · 1.2 km · -160 m vert")
            val bestTexts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
            assertFalse("RoutePreviewSheet must not render 'Also ...': $bestTexts", bestTexts.any { it.startsWith("Also ") })
            scenario.onActivity { act ->
                val rootView = act.window.decorView.findViewById<ViewGroup>(android.R.id.content)
                val composeRoot = findRootForTest(rootView)!!
                val semNodes = composeRoot.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
                fun hasTextDesc(node: androidx.compose.ui.semantics.SemanticsNode, t: String): Boolean {
                    if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == t } == true) return true
                    return node.children.any { hasTextDesc(it, t) }
                }
                val bestCardRadio = semNodes.firstOrNull { n ->
                    n.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton &&
                        hasTextDesc(n, "Best overall")
                }
                assertTrue("1-card 'Best overall' must NOT expose Role.RadioButton", bestCardRadio == null)
                val bestTextNode = semNodes.first { n ->
                    n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Best overall" } == true
                }
                var cur: androidx.compose.ui.semantics.SemanticsNode? = bestTextNode
                var foundClick = false
                while (cur != null) {
                    if (cur.config.getOrNull(SemanticsActions.OnClick) != null) {
                        foundClick = true
                        break
                    }
                    cur = cur.parent
                }
                assertFalse("1-card 'Best overall' must be non-clickable status Surface", foundClick)
            }

            inst.runOnMainSync {
                routesState = listOf(routeWithLifts(QueueWaitPreset.NORMAL.waitSeconds))
                hasLiveWait = true
            }
            inst.waitForIdleSync()
            waitUntilAccessibilityGone(timeoutMs = 3_000L) { it.startsWith("Assumed lift wait") }

            // 7. M1 Active Avoids Banner (>= 48dp) + Actionable No-Route CTA ("Manage avoids", "Adjust routing rules")
            inst.runOnMainSync {
                routesState = emptyList()
                avoidedRunCountState = 1
                failureReasonState = "No open route with current avoided runs"
            }
            inst.waitForIdleSync()
            val m1Banner = waitForAccessibilityNode("Avoiding 1 run · Manage", prefixMatch = true)
            var m1Clickable: AccessibilityNodeInfo? = m1Banner
            while (m1Clickable != null && !m1Clickable.isClickable) {
                m1Clickable = m1Clickable.parent
            }
            val m1Rect = Rect().also { (m1Clickable ?: m1Banner).getBoundsInScreen(it) }
            assertTrue("M1 Active Avoids banner height >= 48dp (${m1Rect.height()}px)", m1Rect.height() >= (47f * densityPx).toInt())

            val manageAvoidsRect = waitForAccessibilityBounds("Manage avoids")
            tapRect(manageAvoidsRect)
            assertEquals(1, manageAvoidsCalls.get())

            inst.runOnMainSync {
                avoidedRunCountState = 0
                failureReasonState = "No connected route available to Summit"
            }
            inst.waitForIdleSync()
            val adjustRulesRect = waitForAccessibilityBounds("Adjust routing rules")
            tapRect(adjustRulesRect)
            waitForAccessibilityBounds("Avoid Glades")
        }
    }

    @Test
    fun captureWave16ShowcaseAndVerifyPoiTapSettingsRoutingAndHeavenlyBobsBlvd() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val testCtx = inst.context
        val targetCtx = inst.targetContext
        val packsRoot = File(targetCtx.filesDir, "packs")
        val prefs = MalamutePreferencesStore(targetCtx)
        val originalSettings = prefs.load()
        val originalProfile = prefs.loadRiderProfile()

        val outDir = File(targetCtx.getExternalFilesDir(null), "w16_screenshots").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val additionalOutputDir = InstrumentationRegistry.getArguments()
            .getString("additionalTestOutputDir")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw -> File(raw).apply { mkdirs() }.takeIf { it.isDirectory && it.canWrite() } }

        fun saveW16Png(fileName: String) {
            inst.waitForIdleSync()
            Thread.sleep(350L)
            val bmp = inst.uiAutomation.takeScreenshot()
            assertNotNull("takeScreenshot returned null for $fileName", bmp)
            val file = File(outDir, fileName)
            FileOutputStream(file).use { fos ->
                assertTrue(bmp!!.compress(Bitmap.CompressFormat.PNG, 100, fos))
            }
            additionalOutputDir?.let { utpDir ->
                runCatching { file.copyTo(File(utpDir, fileName), overwrite = true) }
            }
            bmp?.recycle()
            assertTrue("W16 screenshot missing or small: ${file.absolutePath}", file.isFile && file.length() > 20_000L)
        }

        try {
            // 1. Capture w16_route_preview_tray_light.png & w16_route_preview_tray_dark.png on real Mammoth multi-leg route
            if (packsRoot.exists()) packsRoot.deleteRecursively()
            testCtx.assets.open("mammoth.skipack").use { PackExtractor.extractSkipack(targetCtx, it, verifyContentHash = true) }
            val spec = findMultiLegOrRichMammothRoute(mammoth)

            prefs.save(
                MalamuteSettings(
                    mapLightingMode = MapLightingMode.DAYLIGHT,
                    routePreviewMode = RoutePreviewMode.STEP_PREVIEW,
                    worldBasemapEnabled = true
                )
            )
            prefs.saveRiderProfile(
                RiderProfile().applyPreset(RiderType.SNOWBOARDER).copy(
                    maxDifficulty = DifficultyTier.BLACK,
                    avoidMoguls = true,
                    queueWaitPreset = QueueWaitPreset.NORMAL
                )
            )
            val lightPreviewIntent = Intent().apply {
                putExtra("route_to", spec.destQuery)
                putExtra("origin_lat", spec.origin.lat)
                putExtra("origin_lon", spec.origin.lon)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = lightPreviewIntent) } }
                waitForText(scenario, "Start Navigation", prefixMatch = true, timeoutMs = 15_000L)
                inst.waitForIdleSync()
                Thread.sleep(350L)
                val tuneRect = waitForContentDescriptionBounds(scenario, "Routing rules", prefixMatch = true)
                tapRect(tuneRect)
                waitForText(scenario, "Avoid Moguls", timeoutMs = 6_000L)
                waitForText(scenario, "Reset", timeoutMs = 6_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                saveW16Png("w16_route_preview_tray_light.png")
            }

            // Night mode capture with expanded Routing Tray + H1 ribbons
            prefs.save(
                MalamuteSettings(
                    mapLightingMode = MapLightingMode.FLAT_LIGHT,
                    routePreviewMode = RoutePreviewMode.STEP_PREVIEW,
                    worldBasemapEnabled = true
                )
            )
            prefs.saveRiderProfile(
                RiderProfile(
                    riderType = RiderType.SKIER,
                    maxDifficulty = DifficultyTier.DOUBLE_BLACK,
                    avoidGlades = true,
                    queueWaitPreset = QueueWaitPreset.NORMAL
                )
            )
            val nightPreviewIntent = Intent().apply {
                putExtra("route_to", spec.destQuery)
                putExtra("origin_lat", spec.origin.lat)
                putExtra("origin_lon", spec.origin.lon)
                putExtra("lighting_mode", MapLightingMode.FLAT_LIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = nightPreviewIntent) } }
                waitForText(scenario, "Start Navigation", prefixMatch = true, timeoutMs = 15_000L)
                inst.waitForIdleSync()
                Thread.sleep(350L)
                val tuneRect = waitForContentDescriptionBounds(scenario, "Routing rules", prefixMatch = true)
                tapRect(tuneRect)
                waitForText(scenario, "Avoid Glades", timeoutMs = 6_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                saveW16Png("w16_route_preview_tray_dark.png")
            }

            // 2. Capture w16_poi_tap_card.png + verify MapTapTarget.Poi, SelectedFeatureCard, Explore Row 2 (no rider pill) -> Settings -> Rider & Routing + w16_settings_rider_routing.png
            val targetPoi: SkiPoi = mammoth.pois.firstOrNull {
                it.name == "Main Lodge"
            } ?: mammoth.pois.first { it.category == "lodge" }
            prefs.save(
                MalamuteSettings(
                    mapLightingMode = MapLightingMode.DAYLIGHT,
                    worldBasemapEnabled = true
                )
            )
            prefs.saveRiderProfile(
                RiderProfile().applyPreset(RiderType.SNOWBOARDER).copy(
                    maxDifficulty = DifficultyTier.BLACK
                )
            )
            val explorePoiIntent = Intent().apply {
                putExtra("origin_lat", 37.6435)
                putExtra("origin_lon", -119.0315)
                putExtra("center_lat", targetPoi.lat.toString())
                putExtra("center_lon", targetPoi.lon.toString())
                putExtra("map_zoom", "14.5")
                putExtra("north_up", true)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = explorePoiIntent) } }
                waitForText(scenario, "Mammoth Mountain", timeoutMs = 15_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)

                // Verify Explore Row 2 omits the compact Rider Chip and aligns Pack Pill + Settings gear cleanly
                val exploreDescs = readLiveSemantics(scenario).flatMap { it.contentDescriptions }
                assertFalse(
                    "Explore Row 2 must NOT render compact Rider Chip: $exploreDescs",
                    exploreDescs.any { it.startsWith("Rider & Routing:") }
                )
                val packBounds = waitForTextBounds(scenario, "Mammoth Mountain")
                val settingsBounds = waitForContentDescriptionBounds(scenario, "Settings")
                assertTrue(
                    "Pack pill (${packBounds.centerY()}) and Settings gear (${settingsBounds.centerY()}) must align on Row 2",
                    kotlin.math.abs(packBounds.centerY() - settingsBounds.centerY()) <= 30
                )
                assertTrue(
                    "Pack pill (${packBounds.right}) must fit left of Settings gear (${settingsBounds.left})",
                    packBounds.right <= settingsBounds.left
                )

                // Project POI LatLng onto screen pixel & tap it
                val (mv, map) = locateMapViewAndMap(scenario)
                lateinit var tapPx: PointF
                val viewLoc = IntArray(2)
                inst.runOnMainSync {
                    mv.getLocationOnScreen(viewLoc)
                    tapPx = map.projection.toScreenLocation(LatLng(targetPoi.lat, targetPoi.lon))
                }
                tapScreenPoint(viewLoc[0] + tapPx.x, viewLoc[1] + tapPx.y)

                // Verify POI SelectedFeatureCard: name, category · elevation, NO Avoid/status pills, full-width Route here
                waitForText(scenario, targetPoi.name, timeoutMs = 8_000L)
                waitForTextMatching(scenario, timeoutMs = 5_000L) { txt ->
                    txt.startsWith("Lodge") && txt.contains("m")
                }
                waitForText(scenario, "Route here", timeoutMs = 5_000L)
                val cardTexts = readLiveSemantics(scenario).flatMap { it.texts }
                assertFalse("POI SelectedFeatureCard must hide Avoid button: $cardTexts", "Avoid" in cardTexts)
                assertFalse("POI SelectedFeatureCard must hide AVOIDED pill: $cardTexts", "AVOIDED" in cardTexts)
                assertFalse("POI SelectedFeatureCard must hide CLOSED pill: $cardTexts", "CLOSED" in cardTexts)

                saveW16Png("w16_poi_tap_card.png")

                // Tap Route here -> verify pure RoutePreviewSheet header has POI name & no right-hand Ski/Board pill
                tapRect(waitForTextBounds(scenario, "Route here"))
                waitForText(scenario, targetPoi.name, timeoutMs = 10_000L)
                waitForText(scenario, "Start Navigation", prefixMatch = true, timeoutMs = 10_000L)
                val previewTexts = readLiveSemantics(scenario).flatMap { it.texts }
                assertFalse("RoutePreview header must not have 'Board' rider pill", "Board" in previewTexts)

                // Back to Explore -> open Settings via [⚙] and scroll to Rider & Routing
                tapRect(waitForContentDescriptionBounds(scenario, "Back to explore"))
                waitForText(scenario, "Mammoth Mountain", timeoutMs = 8_000L)
                tapRect(waitForContentDescriptionBounds(scenario, "Settings"))

                waitForText(scenario, "Settings", timeoutMs = 8_000L)
                val dm = targetCtx.resources.displayMetrics
                repeat(10) {
                    val visible = readLiveSemantics(scenario).flatMap { it.texts }
                    if ("Rider & Routing" in visible && "Avoid Glades" in visible) return@repeat
                    val down = SystemClock.uptimeMillis()
                    val sx = dm.widthPixels * 0.5f
                    val y1 = dm.heightPixels * 0.72f
                    val y2 = dm.heightPixels * 0.42f
                    inst.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, sx, y1, 0))
                    for (step in 1..6) {
                        inst.sendPointerSync(MotionEvent.obtain(down, down + step * 30L, MotionEvent.ACTION_MOVE, sx, y1 + (y2 - y1) * (step / 6f), 0))
                    }
                    inst.sendPointerSync(MotionEvent.obtain(down, down + 210L, MotionEvent.ACTION_UP, sx, y2, 0))
                    inst.waitForIdleSync()
                    Thread.sleep(150L)
                }
                waitForText(scenario, "Rider & Routing", timeoutMs = 8_000L)
                waitForText(scenario, "Rider Preset", timeoutMs = 6_000L)
                waitForText(scenario, "Avoid Flats / Catwalks", timeoutMs = 6_000L)
                waitForText(scenario, "Avoid T-Bars & Surface Lifts", timeoutMs = 6_000L)
                waitForText(scenario, "Avoid Mapped Moguls", timeoutMs = 6_000L)
                waitForText(scenario, "Avoid Glades", timeoutMs = 6_000L)
                saveW16Png("w16_settings_rider_routing.png")

                // Tap Done -> returns cleanly to Explore
                tapRect(waitForTextBounds(scenario, "Done"))
                waitForText(scenario, "Mammoth Mountain", timeoutMs = 8_000L)
            }

            // 3. Heavenly Mott Canyon (Bobs Boulevard) end-to-end routing + w16_heavenly_bobs_blvd.png
            if (packsRoot.exists()) packsRoot.deleteRecursively()
            testCtx.assets.open("heavenly.skipack").use { PackExtractor.extractSkipack(targetCtx, it, verifyContentHash = true) }
            val dipperTopNode = heavenly.edgesByLogicalEntityId["lift:313466538"]!!
                .map { heavenly.edges[it] }
                .first { it.edgeKind == EdgeKind.LIFT_ALIGHT }
                .toNode
                .let { heavenly.nodeById(it)!! }

            prefs.save(
                MalamuteSettings(
                    mapLightingMode = MapLightingMode.DAYLIGHT,
                    routePreviewMode = RoutePreviewMode.STEP_PREVIEW,
                    worldBasemapEnabled = true
                )
            )
            prefs.saveRiderProfile(
                RiderProfile(
                    riderType = RiderType.SKIER,
                    maxDifficulty = DifficultyTier.DOUBLE_BLACK,
                    queueWaitPreset = QueueWaitPreset.NORMAL
                )
            )
            val heavenlyIntent = Intent().apply {
                putExtra("route_to", "Bobs Boulevard")
                putExtra("origin_lat", dipperTopNode.lat)
                putExtra("origin_lon", dipperTopNode.lon)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = heavenlyIntent) } }
                waitForText(scenario, "Bobs Boulevard", timeoutMs = 15_000L)
                waitForText(scenario, "Start Navigation", prefixMatch = true, timeoutMs = 15_000L)
                waitForText(scenario, "Route steps ·", prefixMatch = true, timeoutMs = 10_000L)
                val bobsTexts = readLiveSemantics(scenario).flatMap { it.texts }
                assertFalse("Heavenly route must not fail with No route available: $bobsTexts", "No route available" in bobsTexts)
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                saveW16Png("w16_heavenly_bobs_blvd.png")
            }

            // 4. Wave 16E verification showcase PNGs + UI/Badge/Bowl parity checks
            val w16eDir = File(targetCtx.getExternalFilesDir(null), "w16e_screenshots").apply {
                if (exists()) deleteRecursively()
                mkdirs()
            }
            fun saveW16ePng(fileName: String) {
                inst.waitForIdleSync()
                Thread.sleep(350L)
                val bmp = inst.uiAutomation.takeScreenshot()
                assertNotNull("takeScreenshot returned null for $fileName", bmp)
                val file = File(w16eDir, fileName)
                FileOutputStream(file).use { fos ->
                    assertTrue(bmp!!.compress(Bitmap.CompressFormat.PNG, 100, fos))
                }
                additionalOutputDir?.let { utpDir ->
                    runCatching { file.copyTo(File(utpDir, fileName), overwrite = true) }
                }
                bmp?.recycle()
                assertTrue("W16E screenshot missing or small: ${file.absolutePath}", file.isFile && file.length() > 20_000L)
            }

            // 4a. Verify EU SNOW_PARK orange oval (no "P" text) + SelectedFeatureCard Bowl subtitle
            val sampleBowl = com.malamute.ski.graph.BowlPolygon(
                bowlId = 1L,
                logicalEntityId = "bowl:test",
                name = "Cornice Bowl",
                difficulty = RawDifficulty.DOUBLE_BLACK,
                polygons = emptyList()
            )
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { act ->
                    act.setContent {
                        MalamuteTheme(forceNightMode = false) {
                            androidx.compose.foundation.layout.Column {
                                DifficultyBadge(
                                    difficulty = RawDifficulty.SNOW_PARK,
                                    gradingSystem = GradingSystem.EU,
                                    size = 24.dp
                                )
                                SelectedFeatureCard(
                                    tapTarget = MapTapTarget.Bowl(sampleBowl, 37.64, -119.03),
                                    gradingSystem = GradingSystem.NA,
                                    overlay = GraphOverlay(),
                                    isNight = false,
                                    onAvoid = { _, _, _, _ -> },
                                    onAllow = {},
                                    onRoute = {},
                                    onDismiss = {}
                                )
                            }
                        }
                    }
                }
                inst.waitForIdleSync()
                val texts = readLiveSemantics(scenario).flatMap { it.texts }
                assertFalse("EU SNOW_PARK DifficultyBadge must render orange oval without 'P' text: $texts", "P" in texts)
                waitForText(scenario, "Cornice Bowl")
                waitForText(scenario, "2x Black · Bowl / Area")
            }

            // 4b. Restore Mammoth pack for w16e_explore_clean.png, w16e_poi_lodge_card.png, w16e_route_cards_bullet.png, w16e_lift_header_card.png, w16e_night_badges.png
            if (packsRoot.exists()) packsRoot.deleteRecursively()
            testCtx.assets.open("mammoth.skipack").use { PackExtractor.extractSkipack(targetCtx, it, verifyContentHash = true) }
            val mainLodgePoi = mammoth.pois.firstOrNull { it.name == "Main Lodge" }
                ?: mammoth.pois.first { it.category == "lodge" }

            // w16e_explore_clean.png + w16e_poi_lodge_card.png
            prefs.save(MalamuteSettings(mapLightingMode = MapLightingMode.DAYLIGHT, worldBasemapEnabled = true))
            prefs.saveRiderProfile(RiderProfile())
            val w16eExploreIntent = Intent().apply {
                putExtra("origin_lat", 37.6435)
                putExtra("origin_lon", -119.0315)
                putExtra("center_lat", mainLodgePoi.lat.toString())
                putExtra("center_lon", mainLodgePoi.lon.toString())
                putExtra("map_zoom", "14.5")
                putExtra("north_up", true)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = w16eExploreIntent) } }
                waitForText(scenario, "Mammoth Mountain", timeoutMs = 15_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                saveW16ePng("w16e_explore_clean.png")

                val (mv, map) = locateMapViewAndMap(scenario)
                lateinit var tapPx: PointF
                val viewLoc = IntArray(2)
                inst.runOnMainSync {
                    mv.getLocationOnScreen(viewLoc)
                    tapPx = map.projection.toScreenLocation(LatLng(mainLodgePoi.lat, mainLodgePoi.lon))
                }
                tapScreenPoint(viewLoc[0] + tapPx.x, viewLoc[1] + tapPx.y)
                waitForText(scenario, mainLodgePoi.name, timeoutMs = 8_000L)
                waitForText(scenario, "Route here", timeoutMs = 5_000L)
                saveW16ePng("w16e_poi_lodge_card.png")
            }

            // w16e_route_cards_bullet.png (Snowboarder route with bulleted card title like "Fastest\u00A0• No\u00A0Flats" / "Easier\u00A0• No\u00A0Flats" / "Best overall")
            val bulletSpec = findBulletedTradeOffMammothRoute(mammoth)
            prefs.save(MalamuteSettings(mapLightingMode = MapLightingMode.DAYLIGHT, routePreviewMode = RoutePreviewMode.STEP_PREVIEW, worldBasemapEnabled = true))
            prefs.saveRiderProfile(RiderProfile().applyPreset(RiderType.SNOWBOARDER).copy(maxDifficulty = DifficultyTier.BLACK))
            val bulletIntent = Intent().apply {
                putExtra("route_to", bulletSpec.destQuery)
                putExtra("origin_lat", bulletSpec.origin.lat)
                putExtra("origin_lon", bulletSpec.origin.lon)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = bulletIntent) } }
                waitForText(scenario, "Start Navigation", prefixMatch = true, timeoutMs = 15_000L)
                val visibleTexts = readLiveSemantics(scenario).flatMap { it.texts }
                assertTrue(
                    "Expected bulleted or 'Best overall' title in w16e_route_cards_bullet: $visibleTexts",
                    visibleTexts.any { it.contains("\u00A0• ") || it == "Best overall" }
                )
                assertFalse("Must not render legacy 'Also ...' sublines: $visibleTexts", visibleTexts.any { it.startsWith("Also ") })
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                saveW16ePng("w16e_route_cards_bullet.png")
            }

            // w16e_lift_header_card.png (Lift destination with ms_gondola_lift header + BOARD_LIFT spine chip + DifficultyBadge(LIFT) inline)
            val liftSpec = findLiftHeaderMammothRoute(mammoth)
            prefs.saveRiderProfile(RiderProfile(maxDifficulty = DifficultyTier.BLACK))
            val liftIntent = Intent().apply {
                putExtra("route_to", liftSpec.destQuery)
                putExtra("origin_lat", liftSpec.origin.lat)
                putExtra("origin_lon", liftSpec.origin.lon)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = liftIntent) } }
                val stepsToggle = waitForTextBounds(scenario, "Route steps ·", prefixMatch = true, timeoutMs = 15_000L)
                tapRect(stepsToggle)
                waitForContentDescriptionBounds(scenario, "Hide steps", timeoutMs = 6_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                saveW16ePng("w16e_lift_header_card.png")
            }

            // w16e_night_badges.png (Night FLAT_LIGHT Explore map zoomed in >= 14.0 showing Night runs-badges + lodge/peak sprites)
            prefs.save(MalamuteSettings(mapLightingMode = MapLightingMode.FLAT_LIGHT, worldBasemapEnabled = true))
            val nightBadgesIntent = Intent().apply {
                putExtra("origin_lat", 37.6435)
                putExtra("origin_lon", -119.0315)
                putExtra("center_lat", "37.6445")
                putExtra("center_lon", "-119.031")
                putExtra("map_zoom", "14.2")
                putExtra("north_up", true)
                putExtra("lighting_mode", MapLightingMode.FLAT_LIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = nightBadgesIntent) } }
                waitForText(scenario, "Mammoth Mountain", timeoutMs = 15_000L)
                waitForText(scenario, "NIGHT", timeoutMs = 10_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                saveW16ePng("w16e_night_badges.png")
            }
        } finally {
            runCatching { com.malamute.ski.nav.MalamuteNavService.stop(targetCtx) }
            prefs.save(originalSettings)
            prefs.saveRiderProfile(originalProfile)
            packsRoot.deleteRecursively()
        }
    }

    @Test
    fun captureWave16HExpressiveShowcase() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val testCtx = inst.context
        val targetCtx = inst.targetContext
        val packsRoot = File(targetCtx.filesDir, "packs")
        val prefs = MalamutePreferencesStore(targetCtx)
        val originalSettings = prefs.load()
        val originalProfile = prefs.loadRiderProfile()

        val outDir = File(targetCtx.getExternalFilesDir(null), "w16h_screenshots").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val additionalOutputDir = InstrumentationRegistry.getArguments()
            .getString("additionalTestOutputDir")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw -> File(raw).apply { mkdirs() }.takeIf { it.isDirectory && it.canWrite() } }

        fun saveW16hPng(fileName: String) {
            inst.waitForIdleSync()
            Thread.sleep(350L)
            val bmp = inst.uiAutomation.takeScreenshot()
            assertNotNull("takeScreenshot returned null for $fileName", bmp)
            val file = File(outDir, fileName)
            FileOutputStream(file).use { fos ->
                assertTrue(bmp!!.compress(Bitmap.CompressFormat.PNG, 100, fos))
            }
            additionalOutputDir?.let { utpDir ->
                runCatching { file.copyTo(File(utpDir, fileName), overwrite = true) }
            }
            bmp?.recycle()
            assertTrue("W16H screenshot missing or small: ${file.absolutePath}", file.isFile && file.length() > 20_000L)
        }

        try {
            if (packsRoot.exists()) packsRoot.deleteRecursively()
            testCtx.assets.open("mammoth.skipack").use { PackExtractor.extractSkipack(targetCtx, it, verifyContentHash = true) }

            // 1. w16h_route_cards_2col.png (2-column unified RouteTradeOffCard)
            val twoColSpec = findTwoColumnMammothRoute(mammoth)
            prefs.save(
                MalamuteSettings(
                    mapLightingMode = MapLightingMode.DAYLIGHT,
                    routePreviewMode = RoutePreviewMode.STEP_PREVIEW,
                    worldBasemapEnabled = true
                )
            )
            prefs.saveRiderProfile(
                RiderProfile(
                    riderType = RiderType.SKIER,
                    maxDifficulty = DifficultyTier.BLACK,
                    queueWaitPreset = QueueWaitPreset.NORMAL
                )
            )
            val twoColIntent = Intent().apply {
                putExtra("route_to", twoColSpec.destQuery)
                putExtra("origin_lat", twoColSpec.origin.lat)
                putExtra("origin_lon", twoColSpec.origin.lon)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = twoColIntent) } }
                waitForText(scenario, "Start Navigation", prefixMatch = true, timeoutMs = 15_000L)
                waitForText(scenario, "Route steps ·", prefixMatch = true, timeoutMs = 10_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                saveW16hPng("w16h_route_cards_2col.png")
            }

            // 2. w16h_best_overall_unified.png (1-card "Best overall" unified RouteTradeOffCard)
            val bestSpec = findBestOverallSingleCardMammothRoute(mammoth)
            val bestIntent = Intent().apply {
                putExtra("route_to", bestSpec.destQuery)
                putExtra("origin_lat", bestSpec.origin.lat)
                putExtra("origin_lon", bestSpec.origin.lon)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = bestIntent) } }
                waitForText(scenario, "Best overall", timeoutMs = 15_000L)
                waitForText(scenario, "Start Navigation", prefixMatch = true, timeoutMs = 10_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                saveW16hPng("w16h_best_overall_unified.png")
            }

            // 3. w16h_tray_morph_light.png (Daylight RoutePreviewSheet with expanded RoutingRulesTray & CircleShape [Tune])
            val richSpec = findMultiLegOrRichMammothRoute(mammoth)
            prefs.saveRiderProfile(
                RiderProfile().applyPreset(RiderType.SNOWBOARDER).copy(
                    maxDifficulty = DifficultyTier.BLACK,
                    avoidMoguls = true,
                    queueWaitPreset = QueueWaitPreset.NORMAL
                )
            )
            val trayLightIntent = Intent().apply {
                putExtra("route_to", richSpec.destQuery)
                putExtra("origin_lat", richSpec.origin.lat)
                putExtra("origin_lon", richSpec.origin.lon)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = trayLightIntent) } }
                waitForText(scenario, "Start Navigation", prefixMatch = true, timeoutMs = 15_000L)
                inst.waitForIdleSync()
                Thread.sleep(350L)
                val tuneRect = waitForContentDescriptionBounds(scenario, "Routing rules", prefixMatch = true)
                tapRect(tuneRect)
                waitForText(scenario, "Avoid Moguls", timeoutMs = 6_000L)
                waitForText(scenario, "Reset", timeoutMs = 6_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                saveW16hPng("w16h_tray_morph_light.png")
            }

            // 4. w16h_tray_morph_dark.png (Night FLAT_LIGHT RoutePreviewSheet with expanded RoutingRulesTray)
            prefs.save(
                MalamuteSettings(
                    mapLightingMode = MapLightingMode.FLAT_LIGHT,
                    routePreviewMode = RoutePreviewMode.STEP_PREVIEW,
                    worldBasemapEnabled = true
                )
            )
            prefs.saveRiderProfile(
                RiderProfile(
                    riderType = RiderType.SKIER,
                    maxDifficulty = DifficultyTier.DOUBLE_BLACK,
                    avoidGlades = true,
                    queueWaitPreset = QueueWaitPreset.NORMAL
                )
            )
            val trayDarkIntent = Intent().apply {
                putExtra("route_to", richSpec.destQuery)
                putExtra("origin_lat", richSpec.origin.lat)
                putExtra("origin_lon", richSpec.origin.lon)
                putExtra("lighting_mode", MapLightingMode.FLAT_LIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = trayDarkIntent) } }
                waitForText(scenario, "Start Navigation", prefixMatch = true, timeoutMs = 15_000L)
                inst.waitForIdleSync()
                Thread.sleep(350L)
                val tuneRect = waitForContentDescriptionBounds(scenario, "Routing rules", prefixMatch = true)
                tapRect(tuneRect)
                waitForText(scenario, "Avoid Glades", timeoutMs = 6_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                saveW16hPng("w16h_tray_morph_dark.png")
            }

            // 5. w16h_settings_expressive.png (M3 Expressive SettingsCards, 52dp & 48dp MalamuteSegmentedControl, MaxDifficultySegmentedBar)
            prefs.save(
                MalamuteSettings(
                    mapLightingMode = MapLightingMode.DAYLIGHT,
                    routePreviewMode = RoutePreviewMode.STEP_PREVIEW,
                    worldBasemapEnabled = true,
                    watchTurnAlertsEnabled = true
                )
            )
            prefs.saveRiderProfile(
                RiderProfile(
                    riderType = RiderType.SKIER,
                    maxDifficulty = DifficultyTier.BLACK,
                    avoidMoguls = true,
                    queueWaitPreset = QueueWaitPreset.NORMAL
                )
            )
            val settingsIntent = Intent().apply {
                putExtra("open_settings", true)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = settingsIntent) } }
                waitForText(scenario, "Settings", timeoutMs = 15_000L)
                waitForText(scenario, "Notifications & Watch", timeoutMs = 10_000L)
                val dm = targetCtx.resources.displayMetrics
                val safeBottom = dm.heightPixels - (80f * dm.density).toInt()
                val minVisibleTop = (120f * dm.density).toInt()
                Thread.sleep(300L)
                var maxDifficultyVisible = false
                for (attempt in 0 until 20) {
                    val items = readLiveSemantics(scenario)
                    val maxItem = items.firstOrNull { "Max Difficulty" in it.texts }
                    val waitItem = items.firstOrNull { "Default Lift Wait" in it.texts }
                    if (maxItem != null &&
                        maxItem.boundsInScreen.height() > 0 &&
                        maxItem.boundsInScreen.top in minVisibleTop..safeBottom &&
                        waitItem != null &&
                        waitItem.boundsInScreen.height() > 0 &&
                        waitItem.boundsInScreen.bottom in minVisibleTop..safeBottom
                    ) {
                        maxDifficultyVisible = true
                        break
                    }
                    val sx = dm.widthPixels * 0.5f
                    val (y1, y2) = if (maxItem != null && maxItem.boundsInScreen.height() > 0 && maxItem.boundsInScreen.top < minVisibleTop) {
                        dm.heightPixels * 0.45f to dm.heightPixels * 0.58f
                    } else {
                        dm.heightPixels * 0.64f to dm.heightPixels * 0.44f
                    }
                    val down = SystemClock.uptimeMillis()
                    inst.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, sx, y1, 0))
                    for (step in 1..8) {
                        val y = y1 + (y2 - y1) * (step / 8f)
                        inst.sendPointerSync(MotionEvent.obtain(down, down + step * 25L, MotionEvent.ACTION_MOVE, sx, y, 0))
                    }
                    val settleTime = down + 8 * 25L + 120L
                    inst.sendPointerSync(MotionEvent.obtain(down, settleTime, MotionEvent.ACTION_MOVE, sx, y2, 0))
                    inst.sendPointerSync(MotionEvent.obtain(down, settleTime + 20L, MotionEvent.ACTION_UP, sx, y2, 0))
                    inst.waitForIdleSync()
                    Thread.sleep(150L)
                }
                assertTrue("Expected Max Difficulty and Default Lift Wait scrolled cleanly into viewport", maxDifficultyVisible)
                waitForText(scenario, "Rider & Routing", timeoutMs = 8_000L)
                waitForText(scenario, "Max Difficulty", timeoutMs = 8_000L)
                saveW16hPng("w16h_settings_expressive.png")
            }
        } finally {
            runCatching { com.malamute.ski.nav.MalamuteNavService.stop(targetCtx) }
            prefs.save(originalSettings)
            prefs.saveRiderProfile(originalProfile)
            packsRoot.deleteRecursively()
        }
    }

    @Test
    fun resolveMapTapTargetDoesNotHijackAtZoom9OrOnTier3Pois() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val testCtx = inst.context
        val targetCtx = inst.targetContext
        val packsRoot = File(targetCtx.filesDir, "packs")
        val prefs = MalamutePreferencesStore(targetCtx)
        val originalSettings = prefs.load()

        try {
            if (packsRoot.exists()) packsRoot.deleteRecursively()
            testCtx.assets.open("mammoth.skipack").use { PackExtractor.extractSkipack(targetCtx, it, verifyContentHash = true) }

            val mainLodge = mammoth.pois.firstOrNull { it.name == "Main Lodge" }
                ?: mammoth.pois.first { it.category == "lodge" }
            val runEdge = mammoth.edges.first { it.edgeKind == EdgeKind.RUN && it.coords.size >= 2 }
            val runMid = runEdge.coords[runEdge.coords.size / 2]

            prefs.save(
                MalamuteSettings(
                    mapLightingMode = MapLightingMode.DAYLIGHT,
                    worldBasemapEnabled = true
                )
            )
            val zoomedOutIntent = Intent().apply {
                putExtra("center_lat", mainLodge.lat.toString())
                putExtra("center_lon", mainLodge.lon.toString())
                putExtra("map_zoom", "9.0")
                putExtra("north_up", true)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = zoomedOutIntent) } }
                waitForText(scenario, "Mammoth Mountain", timeoutMs = 15_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = false)

                val density = targetCtx.resources.displayMetrics.density
                val hitRadiusPx = 24f * density
                val (_, map) = locateMapViewAndMap(scenario)

                // 1. At z9.0 directly over Main Lodge, POI fallback MUST NOT hijack tap
                lateinit var zoomOutTarget: MapTapTarget
                inst.runOnMainSync {
                    assertTrue("Expected camera zoom < 11.0, was ${map.cameraPosition.zoom}", map.cameraPosition.zoom < 11.0)
                    zoomOutTarget = com.malamute.ski.map.resolveMapTapTarget(
                        map = map,
                        latLng = LatLng(mainLodge.lat, mainLodge.lon),
                        hitRadiusPx = hitRadiusPx,
                        graph = mammoth
                    )
                }
                assertFalse(
                    "Zoomed-out z9 tap must NOT hijack into hidden Main Lodge POI (got $zoomOutTarget)",
                    zoomOutTarget is MapTapTarget.Poi
                )

                // 2. At z13.5 directly over a synthetic non-generic Tier-3 Toilets POI placed on a trail, it MUST NOT hijack
                val toiletsPoi = SkiPoi(999_001L, "Summit Restrooms", "toilets", runMid.lat, runMid.lon, -1L)
                val tier3Graph = SkiGraph(
                    manifest = mammoth.manifest,
                    nodes = mammoth.nodes,
                    edges = mammoth.edges,
                    bowls = mammoth.bowls,
                    pois = listOf(toiletsPoi)
                )
                lateinit var tier3Target: MapTapTarget
                inst.runOnMainSync {
                    map.moveCamera(
                        org.maplibre.android.camera.CameraUpdateFactory.newLatLngZoom(
                            LatLng(runMid.lat, runMid.lon),
                            13.5
                        )
                    )
                    tier3Target = com.malamute.ski.map.resolveMapTapTarget(
                        map = map,
                        latLng = LatLng(runMid.lat, runMid.lon),
                        hitRadiusPx = hitRadiusPx,
                        graph = tier3Graph
                    )
                }
                assertFalse(
                    "Unrendered Tier-3 Toilets POI must NEVER match fallback (got $tier3Target)",
                    (tier3Target as? MapTapTarget.Poi)?.poi?.name == "Summit Restrooms"
                )
            }
        } finally {
            prefs.save(originalSettings)
            packsRoot.deleteRecursively()
        }
    }

    private data class RouteSpec(val origin: GeoPoint, val destQuery: String)

    private fun findTwoColumnMammothRoute(graph: SkiGraph): RouteSpec {
        val profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK, queueWaitPreset = QueueWaitPreset.NORMAL)
        val candidates = listOf(
            GeoPoint(37.6290862, -119.026564),
            GeoPoint(37.6306485, -119.033229),
            GeoPoint(37.6420321, -119.0357243),
            GeoPoint(37.638658, -119.020076)
        ) + graph.edges.asSequence()
            .filter { it.edgeKind == EdgeKind.RUN && it.lengthM >= 150.0 && !RouteStepBuilder.isUnnamedEntity(it.name) && it.coords.size >= 2 }
            .distinctBy { it.logicalEntityId }
            .take(50)
            .mapNotNull { it.coords.firstOrNull() }
            .toList()
        for (query in listOf("Adventure Center", "Main Lodge", "Eagle Lodge", "Canyon Lodge")) {
            val dest = DestinationSearch.search(graph, query, GraphOverlay()).firstOrNull()?.toRouteDestination() ?: continue
            for (orig in candidates) {
                val res = SkiRouter.route(graph, RouteOrigin.SurfacePoint(orig.lat, orig.lon), dest, profile)
                if (res.routes.size == 2 && res.routes.any { it.liftCount > 0 }) {
                    return RouteSpec(orig, query)
                }
            }
        }
        for (query in listOf("Adventure Center", "Main Lodge", "Eagle Lodge", "Canyon Lodge")) {
            val dest = DestinationSearch.search(graph, query, GraphOverlay()).firstOrNull()?.toRouteDestination() ?: continue
            for (orig in candidates) {
                val res = SkiRouter.route(graph, RouteOrigin.SurfacePoint(orig.lat, orig.lon), dest, profile)
                if (res.routes.size == 2) {
                    return RouteSpec(orig, query)
                }
            }
        }
        error("Expected Mammoth 2-column route for w16h_route_cards_2col")
    }

    private fun findBestOverallSingleCardMammothRoute(graph: SkiGraph): RouteSpec {
        val profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK, queueWaitPreset = QueueWaitPreset.NORMAL)
        val candidates = listOf(
            GeoPoint(37.6420321, -119.0357243),
            GeoPoint(37.638658, -119.020076),
            GeoPoint(37.6306485, -119.033229)
        ) + graph.edges.asSequence()
            .filter { it.edgeKind == EdgeKind.RUN && it.lengthM >= 120.0 && !RouteStepBuilder.isUnnamedEntity(it.name) && it.coords.size >= 2 }
            .distinctBy { it.logicalEntityId }
            .take(60)
            .mapNotNull { it.coords.firstOrNull() }
            .toList()
        for (query in listOf("Main Lodge", "Eagle Lodge", "Canyon Lodge", "Adventure Center")) {
            val dest = DestinationSearch.search(graph, query, GraphOverlay()).firstOrNull()?.toRouteDestination() ?: continue
            for (orig in candidates) {
                val res = SkiRouter.route(graph, RouteOrigin.SurfacePoint(orig.lat, orig.lon), dest, profile)
                if (res.routes.size == 1 && res.routes.first().matchedTradeOffs.size == 3) {
                    return RouteSpec(orig, query)
                }
            }
        }
        error("Expected Mammoth 1-card 'Best overall' route for w16h_best_overall_unified")
    }

    private fun findMultiLegOrRichMammothRoute(graph: SkiGraph): RouteSpec {
        val profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK, queueWaitPreset = QueueWaitPreset.NORMAL)
        val candidates = listOf(
            GeoPoint(37.6290862, -119.026564),
            GeoPoint(37.6306485, -119.033229),
            GeoPoint(37.6420321, -119.0357243),
            GeoPoint(37.638658, -119.020076)
        )
        for (query in listOf("Adventure Center", "Main Lodge", "Eagle Lodge")) {
            val dest = DestinationSearch.search(graph, query, GraphOverlay()).firstOrNull()?.toRouteDestination() ?: continue
            for (orig in candidates) {
                val res = SkiRouter.route(graph, RouteOrigin.SurfacePoint(orig.lat, orig.lon), dest, profile)
                if (res.routes.size >= 2 && res.routes.any { it.liftCount > 0 }) {
                    return RouteSpec(orig, query)
                }
            }
        }
        return RouteSpec(GeoPoint(37.6420321, -119.0357243), "Adventure Center")
    }

    private fun findBulletedTradeOffMammothRoute(graph: SkiGraph): RouteSpec {
        val profile = RiderProfile().applyPreset(RiderType.SNOWBOARDER).copy(
            maxDifficulty = DifficultyTier.BLACK,
            queueWaitPreset = QueueWaitPreset.NORMAL
        )
        val candidates = listOf(
            GeoPoint(37.6290862, -119.026564),
            GeoPoint(37.6306485, -119.033229),
            GeoPoint(37.6420321, -119.0357243),
            GeoPoint(37.638658, -119.020076)
        ) + graph.edges.asSequence()
            .filter { it.edgeKind == EdgeKind.RUN && it.lengthM >= 150.0 && !RouteStepBuilder.isUnnamedEntity(it.name) && it.coords.size >= 2 }
            .distinctBy { it.logicalEntityId }
            .take(40)
            .mapNotNull { it.coords.firstOrNull() }
            .toList()
        for (query in listOf("Adventure Center", "Main Lodge", "Eagle Lodge")) {
            val dest = DestinationSearch.search(graph, query, GraphOverlay()).firstOrNull()?.toRouteDestination() ?: continue
            for (orig in candidates) {
                val res = SkiRouter.route(graph, RouteOrigin.SurfacePoint(orig.lat, orig.lon), dest, profile)
                if (res.routes.size >= 2 && res.routes.any { it.matchedTradeOffs.size == 2 }) {
                    return RouteSpec(orig, query)
                }
            }
        }
        for (query in listOf("Adventure Center", "Main Lodge", "Eagle Lodge")) {
            val dest = DestinationSearch.search(graph, query, GraphOverlay()).firstOrNull()?.toRouteDestination() ?: continue
            for (orig in candidates) {
                val res = SkiRouter.route(graph, RouteOrigin.SurfacePoint(orig.lat, orig.lon), dest, profile)
                if (res.routes.isNotEmpty() && res.routes.any { it.matchedTradeOffs.size >= 2 }) {
                    return RouteSpec(orig, query)
                }
            }
        }
        return findMultiLegOrRichMammothRoute(graph)
    }

    private fun findLiftHeaderMammothRoute(graph: SkiGraph): RouteSpec {
        val profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK, queueWaitPreset = QueueWaitPreset.NORMAL)
        val liftNames = graph.edges
            .asSequence()
            .filter { it.edgeKind == EdgeKind.LIFT_RIDE && !RouteStepBuilder.isUnnamedEntity(it.name) }
            .map { it.name }
            .distinct()
            .take(15)
            .toList()
        val origins = listOf(
            GeoPoint(37.6420321, -119.0357243),
            GeoPoint(37.6306485, -119.033229),
            GeoPoint(37.6290862, -119.026564)
        ) + graph.edges.asSequence()
            .filter { it.edgeKind == EdgeKind.RUN && it.lengthM >= 150.0 && !RouteStepBuilder.isUnnamedEntity(it.name) && it.coords.size >= 2 }
            .distinctBy { it.logicalEntityId }
            .take(25)
            .mapNotNull { it.coords.firstOrNull() }
            .toList()
        for (liftName in liftNames) {
            val match = DestinationSearch.search(graph, liftName, GraphOverlay())
                .filterIsInstance<com.malamute.ski.routing.SearchDestination.Lift>()
                .firstOrNull() ?: continue
            val dest = match.toRouteDestination()
            for (orig in origins) {
                val res = SkiRouter.route(graph, RouteOrigin.SurfacePoint(orig.lat, orig.lon), dest, profile)
                if (res.routes.isNotEmpty() && res.routes.first().steps.take(3).any { it.kind == StepKind.LIFT }) {
                    return RouteSpec(orig, match.title)
                }
            }
        }
        for (liftName in liftNames) {
            val match = DestinationSearch.search(graph, liftName, GraphOverlay())
                .filterIsInstance<com.malamute.ski.routing.SearchDestination.Lift>()
                .firstOrNull() ?: continue
            val dest = match.toRouteDestination()
            for (orig in origins) {
                val res = SkiRouter.route(graph, RouteOrigin.SurfacePoint(orig.lat, orig.lon), dest, profile)
                if (res.routes.any { r -> r.steps.any { it.kind == StepKind.LIFT } }) {
                    return RouteSpec(orig, match.title)
                }
            }
        }
        return RouteSpec(GeoPoint(37.6420321, -119.0357243), "Panorama Gondola")
    }

    private fun locateMapViewAndMap(scenario: ActivityScenario<DebugMapTestActivity>): Pair<MapView, MapLibreMap> {
        val inst = InstrumentationRegistry.getInstrumentation()
        var mv: MapView? = null
        val deadline = System.currentTimeMillis() + 8_000L
        while (mv == null && System.currentTimeMillis() < deadline) {
            scenario.onActivity { act -> mv = findMapView(act.window.decorView) }
            if (mv == null) Thread.sleep(100L)
        }
        val mapView = mv ?: error("Could not locate MapView")
        val latch = CountDownLatch(1)
        var mapRef: MapLibreMap? = null
        inst.runOnMainSync {
            mapView.getMapAsync { m ->
                mapRef = m
                latch.countDown()
            }
        }
        assertTrue("Timed out waiting for MapLibreMap", latch.await(10, TimeUnit.SECONDS))
        return mapView to mapRef!!
    }

    private fun waitForMapSettled(
        scenario: ActivityScenario<DebugMapTestActivity>,
        waitForNetworkTiles: Boolean,
        minTileWaitMs: Long = 1_500L,
        maxTileWaitMs: Long = 6_500L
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
            val listener = MapView.OnTileActionListener { op, _, _, _, _, _, _ ->
                if (op == TileOperation.LoadFromNetwork || op == TileOperation.LoadFromCache) {
                    lastTileLoadMs.set(System.currentTimeMillis())
                }
            }
            inst.runOnMainSync {
                mv.addOnTileActionListener(listener)
                map.triggerRepaint()
            }
            try {
                while (true) {
                    val now = System.currentTimeMillis()
                    val elapsed = now - startMs
                    val quietFor = now - lastTileLoadMs.get()
                    if (elapsed >= maxTileWaitMs) break
                    if (elapsed >= minTileWaitMs && quietFor >= 1_000L) break
                    Thread.sleep(150L)
                }
            } finally {
                inst.runOnMainSync { mv.removeOnTileActionListener(listener) }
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

    private fun tapScreenPoint(x: Float, y: Float) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val down = SystemClock.uptimeMillis()
        inst.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0))
        inst.sendPointerSync(MotionEvent.obtain(down, down + 40L, MotionEvent.ACTION_UP, x, y, 0))
        inst.waitForIdleSync()
    }

    private fun tapRect(rect: Rect) {
        tapScreenPoint(rect.centerX().toFloat(), rect.centerY().toFloat())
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
                val texts = node.config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()
                val descs = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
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

    private fun waitForTextMatching(
        scenario: ActivityScenario<DebugMapTestActivity>,
        timeoutMs: Long = 10_000L,
        predicate: (String) -> Boolean
    ): LiveSemanticsItem {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val match = readLiveSemantics(scenario).firstOrNull { item -> item.texts.any(predicate) }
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
    ): LiveSemanticsItem = waitForTextMatching(scenario, timeoutMs = timeoutMs) { t ->
        if (prefixMatch) t.startsWith(targetText) else t == targetText
    }

    private fun waitForTextBounds(
        scenario: ActivityScenario<DebugMapTestActivity>,
        targetText: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 10_000L
    ): Rect = waitForText(scenario, targetText, prefixMatch = prefixMatch, timeoutMs = timeoutMs).boundsInScreen

    private fun waitForContentDescriptionBounds(
        scenario: ActivityScenario<DebugMapTestActivity>,
        targetDesc: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 8_000L
    ): Rect {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val match = readLiveSemantics(scenario).firstOrNull { item ->
                item.contentDescriptions.any { d -> if (prefixMatch) d.startsWith(targetDesc) else d == targetDesc }
            }
            if (match != null) return match.boundsInScreen
            Thread.sleep(100L)
        }
        val descs = readLiveSemantics(scenario).flatMap { it.contentDescriptions }
        error("Expected semantics node with contentDescription '$targetDesc' (found=$descs)")
    }

    private fun waitUntilAccessibilityGone(timeoutMs: Long = 5_000L, predicate: (String) -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val texts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
            if (texts.none(predicate)) return
            Thread.sleep(80L)
        }
        val remaining = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
        error("Timed out waiting for accessibility node to disappear; remaining=$remaining")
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
            if (match != null) return match
            Thread.sleep(100L)
        }
        val visible = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
        error("Expected accessibility node with text '$targetText' (visible=$visible)")
    }

    private fun waitForAccessibilityBounds(
        targetText: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 5_000L
    ): Rect = Rect().also {
        waitForAccessibilityNode(targetText, prefixMatch = prefixMatch, timeoutMs = timeoutMs).getBoundsInScreen(it)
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
        val descs = findAllAccessibilityNodes().mapNotNull { it.contentDescription?.toString() }
        error("Expected accessibility node with contentDescription '$targetDesc' (found=$descs)")
    }

    private fun findAllAccessibilityNodes(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            uiAutomation.clearCache()
        }
        val rootNode = uiAutomation.rootInActiveWindow ?: return out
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
