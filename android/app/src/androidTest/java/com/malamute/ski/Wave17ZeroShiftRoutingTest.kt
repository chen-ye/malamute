package com.malamute.ski

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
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
import com.malamute.ski.map.MapLightingMode
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackDownloadQueueState
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.routing.DestinationSearch
import com.malamute.ski.routing.QueueWaitPreset
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RiderType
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
import com.malamute.ski.ui.components.RoutePreviewSheet
import com.malamute.ski.ui.components.SettingsAndWatchScreen
import com.malamute.ski.ui.theme.MalamuteTheme
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class Wave17ZeroShiftRoutingTest {

    companion object {
        private lateinit var mammoth: SkiGraph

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
            val out = File(targetCtx.cacheDir, "w17-mammoth-pack")
            if (out.exists()) out.deleteRecursively()
            testCtx.assets.open("mammoth.skipack").use { PackExtractor.extractZipToDirectory(it, out) }
            mammoth = SkiGraphStore.load(out)
        }

        @JvmStatic
        @AfterClass
        fun tearDownClass() {
            val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
            File(targetCtx.cacheDir, "w17-mammoth-pack").deleteRecursively()
        }
    }

    @Test
    fun settingsZeroShiftAndReservedResetAt10xAnd13x() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val targetCtx = inst.targetContext
        val dm = targetCtx.resources.displayMetrics
        val densityPx = dm.density
        val min48Px = (47f * densityPx).toInt()

        for (fontScale in listOf(1.0f, 1.3f)) {
            var profileState by mutableStateOf(RiderProfile())
            val profileChanges = AtomicInteger(0)

            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        val baseDensity = LocalDensity.current
                        val lightConfig = Configuration(LocalConfiguration.current).apply {
                            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
                        }
                        CompositionLocalProvider(
                            LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
                            LocalConfiguration provides lightConfig
                        ) {
                            Box(modifier = Modifier.width(360.dp).fillMaxSize()) {
                                SettingsAndWatchScreen(
                                    settings = MalamuteSettings(watchTurnAlertsEnabled = false),
                                    riderProfile = profileState,
                                    gradingSystem = GradingSystem.NA,
                                    installedPacks = emptyList(),
                                    activePack = null,
                                    remoteCatalog = emptyList(),
                                    isSyncingCatalog = false,
                                    downloadQueueState = PackDownloadQueueState(),
                                    importError = null,
                                    onSettingsChange = {},
                                    onRiderProfileChange = { updated ->
                                        profileChanges.incrementAndGet()
                                        profileState = updated
                                    },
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

                inst.waitForIdleSync()
                Thread.sleep(200L)

                // Scroll Rider & Routing section cleanly into view below the sticky Settings top bar
                val settingsTitleBounds = waitForTextBounds(scenario, "Settings")
                val stickyHeaderBottom = settingsTitleBounds.bottom + (16f * densityPx).toInt()
                val trackedLabels = listOf(
                    "Max Difficulty",
                    "Avoid Flats / Catwalks",
                    "Avoid T-Bars & Surface Lifts",
                    "Skip flat traverses & run-outs",
                    "Avoid Mapped Moguls",
                    "Default Lift Wait",
                    "Normal 5m",
                    "Units",
                    "Metric (m, km)",
                    "Imperial (ft, mi)"
                )
                val targetHeadingMin = stickyHeaderBottom + (6f * densityPx).toInt()
                val targetHeadingMax = stickyHeaderBottom + (48f * densityPx).toInt()
                repeat(24) {
                    val nodes = snapshotComposeNodes(scenario, mergingEnabled = false)
                    val headingNode = nodes.firstOrNull { "Rider & Routing" in it.texts }
                    val top = headingNode?.boundsInScreen?.top ?: 0
                    val h = headingNode?.boundsInScreen?.height() ?: 0
                    if (h > 0 && top in targetHeadingMin..targetHeadingMax) {
                        return@repeat
                    }
                    if (headingNode == null || h == 0 || top < targetHeadingMin) {
                        val earlierNode = nodes.firstOrNull { "Notifications & Watch" in it.texts || "On-Mountain Controls" in it.texts }
                        if (earlierNode != null && earlierNode.boundsInScreen.height() > 0 && earlierNode.boundsInScreen.top > stickyHeaderBottom) {
                            swipeVertical(180f * densityPx, dm.heightPixels * 0.60f, dm.heightPixels * 0.48f)
                        } else {
                            swipeVertical(180f * densityPx, dm.heightPixels * 0.48f, dm.heightPixels * 0.55f)
                        }
                    } else {
                        val deltaPx = ((top - targetHeadingMin) * 0.85f).toInt().coerceIn((28f * densityPx).toInt(), (180f * densityPx).toInt())
                        val startY = dm.heightPixels * 0.64f
                        swipeVertical(180f * densityPx, startY, startY - deltaPx)
                    }
                }

                val riderPresetBounds = waitForTextBounds(scenario, "Rider Preset")
                assertTrue(
                    "[$fontScale] 'Rider Preset' must sit cleanly below sticky header ($stickyHeaderBottom): $riderPresetBounds",
                    riderPresetBounds.height() > 0 && riderPresetBounds.top >= stickyHeaderBottom + (20f * densityPx).toInt()
                )

                for (label in trackedLabels) {
                    val b = waitForTextBounds(scenario, label)
                    assertTrue(
                        "[$fontScale] '$label' must be visible in viewport: $b (screenH=${dm.heightPixels})",
                        b.height() > 0 && b.bottom <= dm.heightPixels
                    )
                }

                val naScaleBounds = waitForTextBounds(scenario, "NA Trail Scale")
                val cardContentRight = naScaleBounds.right
                val slotCenterX = cardContentRight - (24f * densityPx)
                val slotCenterY = riderPresetBounds.centerY().toFloat()
                val defaultSlotRect = Rect(
                    (cardContentRight - (48f * densityPx)).toInt(),
                    (riderPresetBounds.centerY() - (16f * densityPx)).toInt(),
                    cardContentRight,
                    (riderPresetBounds.centerY() + (16f * densityPx)).toInt()
                )

                // 1. Default state: Reset absent from merged, unmerged, and UIAutomator semantics
                assertResetAbsentFromAllSemantics(scenario, defaultSlotRect, "Settings@$fontScale default")

                // 2. Verify reserved 48x48dp Reset slot is unclickable and visually invisible (alpha == 0f)
                val beforeChanges = profileChanges.get()
                tapScreenPoint(slotCenterX, slotCenterY)
                Thread.sleep(120L)
                assertEquals(
                    "[$fontScale] Tapping invisible Reset slot when default must not invoke onRiderProfileChange",
                    beforeChanges,
                    profileChanges.get()
                )

                assertRegionUniformColor(
                    rect = defaultSlotRect,
                    expectedColor = Color.WHITE,
                    tolerance = 6,
                    label = "Settings@$fontScale Reset slot alpha==0f when default"
                )

                fun captureTrackedBounds(): Map<String, Rect> = trackedLabels.associateWith { label ->
                    waitForTextBounds(scenario, label)
                }

                fun assertZeroVerticalDelta(phase: String, baseline: Map<String, Rect>) {
                    val current = captureTrackedBounds()
                    for (label in trackedLabels) {
                        val b = baseline.getValue(label)
                        val c = current.getValue(label)
                        assertEquals(
                            "[$fontScale][$phase] '$label' top shifted (${b.top} -> ${c.top})",
                            b.top,
                            c.top
                        )
                        assertEquals(
                            "[$fontScale][$phase] '$label' bottom shifted (${b.bottom} -> ${c.bottom})",
                            b.bottom,
                            c.bottom
                        )
                    }
                }

                val baseline = captureTrackedBounds()

                // 3. Toggle Avoid Mapped Moguls -> Reset fades in (alpha == 1f, >= 48x48dp, Alpenglow ink), 0 px shift
                tapRect(baseline.getValue("Avoid Mapped Moguls"))
                assertTrue(profileState.avoidMoguls)
                waitForText(scenario, "Reset", timeoutMs = 3_000L)
                Thread.sleep(180L)
                val resetBtnBounds = waitForClickableBoundsForText(scenario, "Reset")
                assertTrue("[$fontScale] Settings Reset width >= 48dp (${resetBtnBounds.width()})", resetBtnBounds.width() >= min48Px)
                assertTrue("[$fontScale] Settings Reset height >= 48dp (${resetBtnBounds.height()})", resetBtnBounds.height() >= min48Px)
                assertRegionHasNonWhiteInk(
                    rect = resetBtnBounds,
                    label = "Settings@$fontScale Reset visible when customised"
                )
                assertZeroVerticalDelta("after-avoid-moguls", baseline)

                // 4. Switch Skier -> Snowboarder -> Skier -> Snowboarder: 0 px vertical shift
                tapRect(waitForTextBounds(scenario, "Snowboarder"))
                assertEquals(RiderType.SNOWBOARDER, profileState.riderType)
                assertTrue(profileState.avoidCatwalks)
                assertTrue(profileState.avoidSurfaceLifts)
                assertTrue(profileState.avoidMoguls)
                assertZeroVerticalDelta("after-snowboarder-preset", baseline)

                // Exercise Busy 12m & Imperial at 1.3x to confirm constant SemiBold avoids segmented-control wrap jump
                tapRect(waitForTextBounds(scenario, "Busy 12m"))
                assertEquals(QueueWaitPreset.BUSY, profileState.queueWaitPreset)
                assertZeroVerticalDelta("after-busy-wait", baseline)

                tapRect(waitForTextBounds(scenario, "Imperial (ft, mi)"))
                assertEquals(UnitSystem.IMPERIAL, profileState.unitSystem)
                assertZeroVerticalDelta("after-imperial-units", baseline)

                tapRect(waitForTextBounds(scenario, "Metric (m, km)"))
                assertEquals(UnitSystem.METRIC, profileState.unitSystem)
                assertZeroVerticalDelta("after-metric-units", baseline)

                tapRect(waitForTextBounds(scenario, "Skier"))
                assertEquals(RiderType.SKIER, profileState.riderType)
                assertZeroVerticalDelta("after-skier-preset", baseline)

                // 5. Tap Reset -> Reset disappears cleanly back to alpha == 0f & 0 px vertical shift
                tapRect(waitForTextBounds(scenario, "Reset"))
                assertFalse(profileState.isCustomisedFromPreset)
                Thread.sleep(200L)
                assertResetAbsentFromAllSemantics(scenario, defaultSlotRect, "Settings@$fontScale after-reset")
                assertRegionUniformColor(
                    rect = defaultSlotRect,
                    expectedColor = Color.WHITE,
                    tolerance = 6,
                    label = "Settings@$fontScale Reset slot alpha==0f after reset"
                )
                assertZeroVerticalDelta("after-reset", baseline)
                assertKeyTabSkipsResetSlot(
                    scenario = scenario,
                    rowAnchorText = "Rider Preset",
                    slotRightOffsetFromAnchor = cardContentRight,
                    phase = "Settings@$fontScale after-reset"
                )
            }
        }
    }

    @Test
    fun routingTrayZeroShiftAndTradeOffCardFloorAt10xAnd13x() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val densityPx = inst.targetContext.resources.displayMetrics.density
        val min48Px = (47f * densityPx).toInt()
        val minCardFloorPx = (127f * densityPx).toInt()
        val geom = listOf(GeoPoint(37.642, -119.035), GeoPoint(37.644, -119.037))

        fun step(id: String, kind: StepKind, name: String, diff: RawDifficulty, durS: Double) = SkiRouteStep(
            stepId = id,
            kind = kind,
            logicalEntityIds = listOf(id),
            primaryEntityId = id,
            name = name,
            pisteRef = "",
            difficulty = diff,
            distanceMeters = 500.0,
            durationSeconds = durS,
            eleDeltaMeters = if (kind == StepKind.LIFT) 200.0 else -160.0,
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

        fun makeRoute(
            tradeOff: RouteTradeOff,
            durS: Double,
            diff: RawDifficulty,
            tier: DifficultyTier,
            matched: List<RouteTradeOff> = listOf(tradeOff),
            liftCount: Int = 1,
            distM: Double = 6_200.0,
            vertM: Double = 601.0
        ) = SkiRoute(
            tradeOff = tradeOff,
            destinationLabel = "Main Lodge",
            steps = listOf(
                step("l1_${tradeOff.name}", StepKind.LIFT, "Chair 1", RawDifficulty.LIFT, durS * 0.4),
                step("r1_${tradeOff.name}", StepKind.RUN, "Broadway", diff, durS * 0.6),
                step("arr_${tradeOff.name}", StepKind.ARRIVE, "Main Lodge", RawDifficulty.WALK, 0.0)
            ),
            geometry = geom,
            canonicalEntitySignature = listOf("l1_${tradeOff.name}", "r1_${tradeOff.name}"),
            totalDurationSeconds = durS,
            totalDistanceMeters = distM,
            verticalDropMeters = vertM,
            liftCount = liftCount,
            maxDifficulty = tier,
            rawMaxDifficulty = diff,
            legRibbons = listOf(
                RouteLegRibbon("l1", isLift = true, difficulty = RawDifficulty.LIFT, fraction = 0.45f),
                RouteLegRibbon("r1", isLift = false, difficulty = diff, fraction = 0.55f)
            ),
            edgeIdsUsed = listOf(1L, 2L),
            matchedTradeOffs = matched
        )

        val threeRoutes = listOf(
            makeRoute(
                RouteTradeOff.FASTEST,
                840.0,
                RawDifficulty.BLACK,
                DifficultyTier.BLACK,
                liftCount = 2,
                distM = 9_300.0,
                vertM = 1165.0
            ),
            makeRoute(
                RouteTradeOff.EASIER,
                960.0,
                RawDifficulty.BLUE,
                DifficultyTier.BLUE,
                liftCount = 3,
                distM = 13_500.0,
                vertM = 1410.0
            ),
            makeRoute(
                RouteTradeOff.FEWEST_LIFTS,
                1020.0,
                RawDifficulty.BLUE,
                DifficultyTier.BLUE,
                liftCount = 1,
                distM = 6_200.0,
                vertM = 601.0
            )
        )
        val twoCombinedRoutes = listOf(
            makeRoute(
                RouteTradeOff.FASTEST,
                840.0,
                RawDifficulty.BLACK,
                DifficultyTier.BLACK,
                matched = listOf(RouteTradeOff.FASTEST, RouteTradeOff.FEWEST_LIFTS),
                liftCount = 2,
                distM = 9_300.0,
                vertM = 1165.0
            ),
            makeRoute(
                RouteTradeOff.EASIER,
                960.0,
                RawDifficulty.BLUE,
                DifficultyTier.BLUE,
                liftCount = 3,
                distM = 13_500.0,
                vertM = 1410.0
            )
        )
        val oneRouteBestOverall = listOf(
            makeRoute(
                RouteTradeOff.FASTEST,
                840.0,
                RawDifficulty.BLUE,
                DifficultyTier.BLUE,
                matched = listOf(RouteTradeOff.FASTEST, RouteTradeOff.EASIER, RouteTradeOff.FEWEST_LIFTS),
                liftCount = 2,
                distM = 9_300.0,
                vertM = 1165.0
            )
        )

        for (fontScale in listOf(1.0f, 1.3f)) {
            var profileState by mutableStateOf(RiderProfile())
            var routesState by mutableStateOf(threeRoutes)
            var failureReasonState by mutableStateOf<String?>(null)
            val profileChanges = AtomicInteger(0)

            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        val baseDensity = LocalDensity.current
                        MalamuteTheme(forceNightMode = false) {
                            CompositionLocalProvider(
                                LocalDensity provides Density(baseDensity.density, fontScale = fontScale)
                            ) {
                                Box(modifier = Modifier.width(360.dp).fillMaxSize()) {
                                    RoutePreviewSheet(
                                        destinationTitle = "Main Lodge",
                                        destinationBadge = DestinationBadgeMeta.Poi("lodge"),
                                        routes = routesState,
                                        selectedRouteIndex = 0,
                                        riderProfile = profileState,
                                        gradingSystem = GradingSystem.NA,
                                        isNight = false,
                                        failureReason = failureReasonState,
                                        onSelectRoute = {},
                                        onQueueWaitChange = {},
                                        onRiderProfileChange = { updated ->
                                            profileChanges.incrementAndGet()
                                            profileState = updated
                                        },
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

                // Expand RoutingRulesTray
                tapRect(waitForContentDescriptionBounds(scenario, "Routing rules", prefixMatch = true))
                waitForText(scenario, "Avoid Flats")
                waitForText(scenario, "Skier defaults")
                Thread.sleep(250L)

                // 1. Default Reset slot: absent from semantics, unclickable, alpha == 0f
                val captionBounds = waitForTextBounds(scenario, "Skier defaults")
                val tBarsChipBounds = waitForClickableBoundsForText(scenario, "Avoid T-Bars")
                val traySlotCenterX = tBarsChipBounds.right - (24f * densityPx)
                val traySlotCenterY = captionBounds.centerY().toFloat()
                val trayDefaultSlotRect = Rect(
                    (tBarsChipBounds.right - (48f * densityPx)).toInt(),
                    (captionBounds.centerY() - (16f * densityPx)).toInt(),
                    tBarsChipBounds.right,
                    (captionBounds.centerY() + (16f * densityPx)).toInt()
                )
                assertResetAbsentFromAllSemantics(scenario, trayDefaultSlotRect, "Tray@$fontScale default")

                val beforeChanges = profileChanges.get()
                tapScreenPoint(traySlotCenterX, traySlotCenterY)
                Thread.sleep(120L)
                assertEquals(
                    "[$fontScale] Tapping invisible tray Reset slot when default must not fire callback",
                    beforeChanges,
                    profileChanges.get()
                )
                assertRegionUniformColor(
                    rect = trayDefaultSlotRect,
                    expectedColor = Color.rgb(0xF5, 0xF8, 0xFA),
                    tolerance = 6,
                    label = "Tray@$fontScale Reset slot alpha==0f when default"
                )

                // Capture full 4D baseline bounds for tray controls AND downstream 3-col cards, Assumed lift wait, Route steps
                val chipLabels = listOf("Avoid Flats", "Avoid T-Bars", "Avoid Moguls", "Avoid Glades")
                data class TraySnapshot(
                    val chipSurfaces: Map<String, Rect>,
                    val chipTexts: Map<String, Rect>,
                    val skierBounds: Rect,
                    val boardBounds: Rect,
                    val maxBarGreenBounds: Rect,
                    val maxBarDoubleBlackBounds: Rect,
                    val card1Bounds: Rect,
                    val card2Bounds: Rect,
                    val card3Bounds: Rect,
                    val assumedLiftWaitBounds: Rect,
                    val routeStepsBounds: Rect
                )

                fun captureTraySnapshot(riderType: RiderType): TraySnapshot = TraySnapshot(
                    chipSurfaces = chipLabels.associateWith { waitForClickableBoundsForText(scenario, it) },
                    chipTexts = chipLabels.associateWith { waitForTextBounds(scenario, it) },
                    skierBounds = waitForTextBounds(scenario, "Skier"),
                    boardBounds = waitForTextBounds(scenario, "Snowboarder"),
                    maxBarGreenBounds = waitForContentDescriptionBounds(scenario, "Max difficulty Green"),
                    maxBarDoubleBlackBounds = waitForContentDescriptionBounds(scenario, "Max difficulty 2x Black"),
                    card1Bounds = waitForCardContainerBounds(scenario, "Fastest"),
                    card2Bounds = waitForCardContainerBounds(scenario, "Easier"),
                    card3Bounds = waitForCardContainerBounds(scenario, RouteTradeOff.FEWEST_LIFTS.labelFor(riderType)),
                    assumedLiftWaitBounds = waitForTextBounds(scenario, "Assumed lift wait", prefixMatch = true),
                    routeStepsBounds = waitForTextBounds(scenario, "Route steps", prefixMatch = true)
                )

                fun assertZeroTrayShift(phase: String, base: TraySnapshot, riderType: RiderType) {
                    val cur = captureTraySnapshot(riderType)
                    for (label in chipLabels) {
                        assertEquals("[$fontScale][$phase] chip surface '$label' shifted", base.chipSurfaces.getValue(label), cur.chipSurfaces.getValue(label))
                        assertEquals("[$fontScale][$phase] chip label text '$label' shifted", base.chipTexts.getValue(label), cur.chipTexts.getValue(label))
                    }
                    assertEquals("[$fontScale][$phase] Skier segment shifted", base.skierBounds, cur.skierBounds)
                    assertEquals("[$fontScale][$phase] Snowboarder segment shifted", base.boardBounds, cur.boardBounds)
                    assertEquals("[$fontScale][$phase] MaxDifficultySegmentedBar Green shifted", base.maxBarGreenBounds, cur.maxBarGreenBounds)
                    assertEquals("[$fontScale][$phase] MaxDifficultySegmentedBar 2x Black shifted", base.maxBarDoubleBlackBounds, cur.maxBarDoubleBlackBounds)
                    assertEquals("[$fontScale][$phase] Fastest RouteTradeOffCard shifted", base.card1Bounds, cur.card1Bounds)
                    assertEquals("[$fontScale][$phase] Easier RouteTradeOffCard shifted", base.card2Bounds, cur.card2Bounds)
                    assertEquals("[$fontScale][$phase] 3rd RouteTradeOffCard shifted", base.card3Bounds, cur.card3Bounds)
                    assertEquals("[$fontScale][$phase] Assumed lift wait shifted", base.assumedLiftWaitBounds, cur.assumedLiftWaitBounds)
                    assertEquals("[$fontScale][$phase] Route steps shifted", base.routeStepsBounds, cur.routeStepsBounds)
                }

                val trayBaseline = captureTraySnapshot(RiderType.SKIER)

                // Toggle each of the 4 chips -> 0 px vertical & horizontal delta on tray AND downstream controls
                for (label in chipLabels) {
                    tapRect(trayBaseline.chipSurfaces.getValue(label))
                    Thread.sleep(160L)
                    assertZeroTrayShift("toggle-$label", trayBaseline, RiderType.SKIER)
                }
                waitForText(scenario, "Customised · 4 rules")
                val trayResetBounds = waitForClickableBoundsForText(scenario, "Reset")
                assertTrue("[$fontScale] Tray Reset width >= 48dp", trayResetBounds.width() >= min48Px)
                assertTrue("[$fontScale] Tray Reset height >= 48dp", trayResetBounds.height() >= min48Px)

                // Switch Snowboarder -> uncheck Moguls & Glades -> Snowboarder defaults -> uncheck Flats & T-Bars -> 0-rule "Customised" + visible Reset
                tapRect(trayBaseline.boardBounds)
                waitForText(scenario, "Customised · 4 rules")
                assertZeroTrayShift("preset-snowboarder-4rules", trayBaseline, RiderType.SNOWBOARDER)

                tapRect(trayBaseline.chipSurfaces.getValue("Avoid Moguls"))
                waitForText(scenario, "Customised · 3 rules")
                assertZeroTrayShift("board-uncheck-moguls", trayBaseline, RiderType.SNOWBOARDER)

                tapRect(trayBaseline.chipSurfaces.getValue("Avoid Glades"))
                waitForText(scenario, "Snowboarder defaults")
                Thread.sleep(160L)
                assertResetAbsentFromAllSemantics(scenario, trayDefaultSlotRect, "Tray@$fontScale board-defaults")
                assertZeroTrayShift("board-defaults", trayBaseline, RiderType.SNOWBOARDER)

                tapRect(trayBaseline.chipSurfaces.getValue("Avoid Flats"))
                waitForText(scenario, "Customised · 1 rule")
                assertZeroTrayShift("board-uncheck-flats", trayBaseline, RiderType.SNOWBOARDER)

                tapRect(trayBaseline.chipSurfaces.getValue("Avoid T-Bars"))
                waitForText(scenario, "Customised")
                Thread.sleep(180L)
                assertFalse(profileState.avoidCatwalks)
                assertFalse(profileState.avoidSurfaceLifts)
                assertFalse(profileState.avoidMoguls)
                assertFalse(profileState.avoidGlades)
                val zeroRuleResetBounds = waitForClickableBoundsForText(scenario, "Reset")
                assertTrue("[$fontScale] 0-rule Snowboarder Customised Reset width >= 48dp", zeroRuleResetBounds.width() >= min48Px)
                assertTrue("[$fontScale] 0-rule Snowboarder Customised Reset height >= 48dp", zeroRuleResetBounds.height() >= min48Px)
                assertZeroTrayShift("board-zero-rule-customised", trayBaseline, RiderType.SNOWBOARDER)

                // Switch Skier -> Skier defaults, re-dirty 1 rule -> tap Reset -> back to Skier defaults + 0 px shift
                tapRect(trayBaseline.skierBounds)
                waitForText(scenario, "Skier defaults")
                assertZeroTrayShift("preset-skier", trayBaseline, RiderType.SKIER)

                tapRect(trayBaseline.chipSurfaces.getValue("Avoid Glades"))
                waitForText(scenario, "Customised · 1 rule")
                assertZeroTrayShift("skier-1rule", trayBaseline, RiderType.SKIER)

                tapRect(waitForClickableBoundsForText(scenario, "Reset"))
                waitForText(scenario, "Skier defaults")
                Thread.sleep(180L)
                assertResetAbsentFromAllSemantics(scenario, trayDefaultSlotRect, "Tray@$fontScale after-reset")
                assertRegionUniformColor(
                    rect = trayDefaultSlotRect,
                    expectedColor = Color.rgb(0xF5, 0xF8, 0xFA),
                    tolerance = 6,
                    label = "Tray@$fontScale Reset slot alpha==0f after reset"
                )
                assertZeroTrayShift("after-reset", trayBaseline, RiderType.SKIER)
                assertKeyTabSkipsResetSlot(
                    scenario = scenario,
                    rowAnchorText = "Skier defaults",
                    slotRightOffsetFromAnchor = tBarsChipBounds.right,
                    phase = "Tray@$fontScale after-reset"
                )

                // Collapse tray before checking RouteTradeOffCard height floor & 1 <-> 2 <-> 3 column parity
                tapRect(waitForContentDescriptionBounds(scenario, "Routing rules", prefixMatch = true))
                Thread.sleep(220L)

                inst.runOnMainSync { routesState = threeRoutes }
                inst.waitForIdleSync()
                Thread.sleep(120L)
                val threeColCardBounds = waitForCardContainerBounds(scenario, "Fastest")
                val threeColEtaBounds = waitForTextBounds(scenario, "14m")
                val threeColMetaBounds = waitForTextBounds(scenario, "3 lifts · 13.5 km")

                inst.runOnMainSync { routesState = twoCombinedRoutes }
                inst.waitForIdleSync()
                Thread.sleep(120L)
                val twoColCardBounds = waitForCardContainerBounds(scenario, "Fastest\u00A0• Fewest\u00A0Lifts")
                val twoColEtaBounds = waitForTextBounds(scenario, "14m")

                inst.runOnMainSync { routesState = oneRouteBestOverall }
                inst.waitForIdleSync()
                Thread.sleep(120L)
                val oneColCardBounds = waitForCardContainerBounds(scenario, "Best overall")
                val oneColEtaBounds = waitForTextBounds(scenario, "14m")

                assertTrue(
                    "[$fontScale] 3-col RouteTradeOffCard height (${threeColCardBounds.height()}px) must be >= 128dp ($minCardFloorPx px)",
                    threeColCardBounds.height() >= minCardFloorPx
                )
                assertTrue(
                    "[$fontScale] 1-col RouteTradeOffCard height (${oneColCardBounds.height()}px) must be >= 128dp ($minCardFloorPx px)",
                    oneColCardBounds.height() >= minCardFloorPx
                )
                assertTrue(
                    "[$fontScale] 2-col RouteTradeOffCard height (${twoColCardBounds.height()}px) must be >= 128dp ($minCardFloorPx px)",
                    twoColCardBounds.height() >= minCardFloorPx
                )
                if (fontScale < 1.2f) {
                    assertTrue(
                        "[$fontScale] 3-col '3 lifts · 13.5 km' must stay single-line without wrapping (height=${threeColMetaBounds.height()}px)",
                        threeColMetaBounds.height() <= (20f * densityPx).toInt()
                    )
                    assertTrue(
                        "[$fontScale] 1-col (${oneColCardBounds.height()}px), 2-col (${twoColCardBounds.height()}px), and 3-col (${threeColCardBounds.height()}px) heights must match (<= 2px)",
                        abs(oneColCardBounds.height() - twoColCardBounds.height()) <= 2 &&
                            abs(oneColCardBounds.height() - threeColCardBounds.height()) <= 2 &&
                            abs(twoColCardBounds.height() - threeColCardBounds.height()) <= 2
                    )
                } else {
                    assertTrue(
                        "[1.3x] 3-col card (${threeColCardBounds.height()}px) must grow cleanly above 1.0x floor ($minCardFloorPx px) without clipping",
                        threeColCardBounds.height() > minCardFloorPx
                    )
                    assertTrue(
                        "[1.3x] ETA height must remain consistent across 1/2/3 cols (${oneColEtaBounds.height()} vs ${twoColEtaBounds.height()} vs ${threeColEtaBounds.height()})",
                        abs(oneColEtaBounds.height() - threeColEtaBounds.height()) <= 2 &&
                            abs(twoColEtaBounds.height() - threeColEtaBounds.height()) <= 2
                    )
                }

                // No route available card: both WITH recoveryAction and WITHOUT recoveryAction
                inst.runOnMainSync {
                    profileState = RiderProfile(maxDifficulty = DifficultyTier.BLACK)
                    routesState = emptyList()
                    failureReasonState = "No route within difficulty cap"
                }
                inst.waitForIdleSync()
                Thread.sleep(120L)
                waitForText(scenario, "Raise cap to 2x Black")
                val noRouteWithActionBounds = waitForCardContainerBounds(scenario, "No route available")
                assertTrue(
                    "[$fontScale] No route available (with recoveryAction) height (${noRouteWithActionBounds.height()}px) must be >= 128dp ($minCardFloorPx px)",
                    noRouteWithActionBounds.height() >= minCardFloorPx
                )

                inst.runOnMainSync {
                    profileState = RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK)
                    routesState = emptyList()
                    failureReasonState = "No open route"
                }
                inst.waitForIdleSync()
                Thread.sleep(120L)
                assertTrue(
                    "[$fontScale] No route available without recoveryAction must omit 'Raise cap' CTA",
                    snapshotComposeNodes(scenario, mergingEnabled = false).none { n ->
                        n.texts.any { it.startsWith("Raise cap") }
                    }
                )
                val noRouteWithoutActionBounds = waitForCardContainerBounds(scenario, "No route available")
                assertTrue(
                    "[$fontScale] No route available (without recoveryAction) height (${noRouteWithoutActionBounds.height()}px) must be >= 128dp ($minCardFloorPx px)",
                    noRouteWithoutActionBounds.height() >= minCardFloorPx
                )
                if (fontScale < 1.2f) {
                    assertTrue(
                        "[$fontScale] No route available (without recoveryAction: ${noRouteWithoutActionBounds.height()}px) must match RouteTradeOffCard floor (${oneColCardBounds.height()}px)",
                        abs(noRouteWithoutActionBounds.height() - oneColCardBounds.height()) <= 2
                    )
                }
            }
        }
    }

    @Test
    fun captureWave17VisualSignOffScreenshots() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val testCtx = inst.context
        val targetCtx = inst.targetContext
        val packsRoot = File(targetCtx.filesDir, "packs")
        val prefs = MalamutePreferencesStore(targetCtx)
        val originalSettings = prefs.load()
        val originalProfile = prefs.loadRiderProfile()

        val outDir = File(targetCtx.getExternalFilesDir(null), "w17_screenshots").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val additionalOutputDir = InstrumentationRegistry.getArguments()
            .getString("additionalTestOutputDir")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw -> File(raw).apply { mkdirs() }.takeIf { it.isDirectory && it.canWrite() } }

        fun saveW17Png(fileName: String) {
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
            assertTrue("W17 screenshot missing or small: ${file.absolutePath}", file.isFile && file.length() > 20_000L)
        }

        try {
            val dm = targetCtx.resources.displayMetrics

            // 1. w17_settings_routing_light.png (Settings Section 3 Rider & Routing in Day mode, default Skier)
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                        .isAppearanceLightStatusBars = true
                    activity.setContent {
                        val lightConfig = Configuration(LocalConfiguration.current).apply {
                            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
                        }
                        CompositionLocalProvider(LocalConfiguration provides lightConfig) {
                            SettingsAndWatchScreen(
                                settings = MalamuteSettings(watchTurnAlertsEnabled = false),
                                riderProfile = RiderProfile(),
                                gradingSystem = GradingSystem.NA,
                                installedPacks = emptyList(),
                                activePack = null,
                                remoteCatalog = emptyList(),
                                isSyncingCatalog = false,
                                downloadQueueState = PackDownloadQueueState(),
                                importError = null,
                                onSettingsChange = {},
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
                inst.waitForIdleSync()
                val densityPx = dm.density
                val settingsTitleBounds = waitForTextBounds(scenario, "Settings")
                val stickyHeaderBottom = settingsTitleBounds.bottom + (14f * densityPx).toInt()
                val targetHeadingMin = stickyHeaderBottom + (12f * densityPx).toInt()
                val targetHeadingMax = stickyHeaderBottom + (56f * densityPx).toInt()
                repeat(24) {
                    val nodes = snapshotComposeNodes(scenario, mergingEnabled = false)
                    val hNode = nodes.firstOrNull { "Rider & Routing" in it.texts }
                    val top = hNode?.boundsInScreen?.top ?: 0
                    val h = hNode?.boundsInScreen?.height() ?: 0
                    if (h > 0 && top in targetHeadingMin..targetHeadingMax) return@repeat
                    if (hNode == null || h == 0 || top < targetHeadingMin) {
                        val onMtn = nodes.firstOrNull { "On-Mountain Controls" in it.texts || "Notifications & Watch" in it.texts }
                        if (onMtn != null && onMtn.boundsInScreen.height() > 0 && onMtn.boundsInScreen.top > stickyHeaderBottom) {
                            swipeVertical(dm.widthPixels * 0.5f, dm.heightPixels * 0.60f, dm.heightPixels * 0.48f)
                        } else {
                            swipeVertical(dm.widthPixels * 0.5f, dm.heightPixels * 0.48f, dm.heightPixels * 0.54f)
                        }
                    } else {
                        val deltaPx = ((top - targetHeadingMin) * 0.8f).toInt().coerceIn((28f * densityPx).toInt(), (180f * densityPx).toInt())
                        val startY = dm.heightPixels * 0.64f
                        swipeVertical(dm.widthPixels * 0.5f, startY, startY - deltaPx)
                    }
                }
                val headingNode = waitForText(scenario, "Rider & Routing")
                assertTrue(
                    "Rider & Routing heading must be visible below sticky header ($stickyHeaderBottom): ${headingNode.boundsInScreen}",
                    headingNode.boundsInScreen.height() > 0 && headingNode.boundsInScreen.top >= stickyHeaderBottom
                )
                waitForText(scenario, "Rider Preset")
                waitForText(scenario, "Skip flat traverses & run-outs")
                saveW17Png("w17_settings_routing_light.png")
            }

            // 2. w17_settings_routing_dark.png (Settings Section 3 Rider & Routing in Night mode, customised with Reset)
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    WindowCompat.getInsetsController(activity.window, activity.window.decorView).apply {
                        isAppearanceLightStatusBars = false
                        isAppearanceLightNavigationBars = false
                    }
                    activity.setContent {
                        val darkConfig = Configuration(LocalConfiguration.current).apply {
                            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
                        }
                        CompositionLocalProvider(LocalConfiguration provides darkConfig) {
                            SettingsAndWatchScreen(
                                settings = MalamuteSettings(watchTurnAlertsEnabled = false),
                                riderProfile = RiderProfile().applyPreset(RiderType.SNOWBOARDER).copy(avoidMoguls = true),
                                gradingSystem = GradingSystem.NA,
                                installedPacks = emptyList(),
                                activePack = null,
                                remoteCatalog = emptyList(),
                                isSyncingCatalog = false,
                                downloadQueueState = PackDownloadQueueState(),
                                importError = null,
                                onSettingsChange = {},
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
                inst.waitForIdleSync()
                val densityPx = dm.density
                val settingsTitleBounds = waitForTextBounds(scenario, "Settings")
                val stickyHeaderBottom = settingsTitleBounds.bottom + (14f * densityPx).toInt()
                val targetHeadingMin = stickyHeaderBottom + (12f * densityPx).toInt()
                val targetHeadingMax = stickyHeaderBottom + (56f * densityPx).toInt()
                repeat(24) {
                    val nodes = snapshotComposeNodes(scenario, mergingEnabled = false)
                    val hNode = nodes.firstOrNull { "Rider & Routing" in it.texts }
                    val top = hNode?.boundsInScreen?.top ?: 0
                    val h = hNode?.boundsInScreen?.height() ?: 0
                    if (h > 0 && top in targetHeadingMin..targetHeadingMax) return@repeat
                    if (hNode == null || h == 0 || top < targetHeadingMin) {
                        val onMtn = nodes.firstOrNull { "On-Mountain Controls" in it.texts || "Notifications & Watch" in it.texts }
                        if (onMtn != null && onMtn.boundsInScreen.height() > 0 && onMtn.boundsInScreen.top > stickyHeaderBottom) {
                            swipeVertical(dm.widthPixels * 0.5f, dm.heightPixels * 0.60f, dm.heightPixels * 0.48f)
                        } else {
                            swipeVertical(dm.widthPixels * 0.5f, dm.heightPixels * 0.48f, dm.heightPixels * 0.54f)
                        }
                    } else {
                        val deltaPx = ((top - targetHeadingMin) * 0.8f).toInt().coerceIn((28f * densityPx).toInt(), (180f * densityPx).toInt())
                        val startY = dm.heightPixels * 0.64f
                        swipeVertical(dm.widthPixels * 0.5f, startY, startY - deltaPx)
                    }
                }
                val headingNode = waitForText(scenario, "Rider & Routing")
                assertTrue(
                    "Rider & Routing heading must be visible below sticky header ($stickyHeaderBottom): ${headingNode.boundsInScreen}",
                    headingNode.boundsInScreen.height() > 0 && headingNode.boundsInScreen.top >= stickyHeaderBottom
                )
                waitForText(scenario, "Rider Preset")
                waitForText(scenario, "Reset")
                saveW17Png("w17_settings_routing_dark.png")
            }

            // 3-5: Real Mammoth RoutePreviewSheet Tray Default Day, Tray Customised Day, Tray Customised Night
            if (packsRoot.exists()) packsRoot.deleteRecursively()
            testCtx.assets.open("mammoth.skipack").use { PackExtractor.extractSkipack(targetCtx, it, verifyContentHash = true) }
            val spec = findRichMammothRoute(mammoth)

            // 3. w17_tray_default_light.png
            prefs.save(
                MalamuteSettings(
                    mapLightingMode = MapLightingMode.DAYLIGHT,
                    routePreviewMode = RoutePreviewMode.STEP_PREVIEW,
                    worldBasemapEnabled = true
                )
            )
            prefs.saveRiderProfile(RiderProfile(riderType = RiderType.SKIER, maxDifficulty = DifficultyTier.BLACK))
            val defaultTrayIntent = Intent().apply {
                putExtra("route_to", spec.destQuery)
                putExtra("origin_lat", spec.origin.lat)
                putExtra("origin_lon", spec.origin.lon)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = defaultTrayIntent) } }
                waitForText(scenario, "Start Navigation", prefixMatch = true, timeoutMs = 15_000L)
                inst.waitForIdleSync()
                Thread.sleep(350L)
                tapRect(waitForContentDescriptionBounds(scenario, "Routing rules", prefixMatch = true))
                waitForText(scenario, "Skier defaults", timeoutMs = 6_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                saveW17Png("w17_tray_default_light.png")
            }

            // 4. w17_tray_custom_light.png
            prefs.saveRiderProfile(
                RiderProfile().applyPreset(RiderType.SNOWBOARDER).copy(
                    maxDifficulty = DifficultyTier.BLACK,
                    avoidMoguls = true
                )
            )
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = defaultTrayIntent) } }
                waitForText(scenario, "Start Navigation", prefixMatch = true, timeoutMs = 15_000L)
                inst.waitForIdleSync()
                Thread.sleep(350L)
                tapRect(waitForContentDescriptionBounds(scenario, "Routing rules", prefixMatch = true))
                waitForText(scenario, "Customised · 3 rules", timeoutMs = 6_000L)
                waitForText(scenario, "Reset", timeoutMs = 6_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                saveW17Png("w17_tray_custom_light.png")
            }

            // 5. w17_tray_custom_dark.png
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
                    avoidGlades = true
                )
            )
            val darkTrayIntent = Intent().apply {
                putExtra("route_to", spec.destQuery)
                putExtra("origin_lat", spec.origin.lat)
                putExtra("origin_lon", spec.origin.lon)
                putExtra("lighting_mode", MapLightingMode.FLAT_LIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = darkTrayIntent) } }
                waitForText(scenario, "Start Navigation", prefixMatch = true, timeoutMs = 15_000L)
                inst.waitForIdleSync()
                Thread.sleep(350L)
                tapRect(waitForContentDescriptionBounds(scenario, "Routing rules", prefixMatch = true))
                waitForText(scenario, "Customised · 1 rule", timeoutMs = 6_000L)
                waitForText(scenario, "Reset", timeoutMs = 6_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                saveW17Png("w17_tray_custom_dark.png")
            }
        } finally {
            runCatching { com.malamute.ski.nav.MalamuteNavService.stop(targetCtx) }
            prefs.save(originalSettings)
            prefs.saveRiderProfile(originalProfile)
            packsRoot.deleteRecursively()
        }
    }

    private data class RouteSpec(val origin: GeoPoint, val destQuery: String)

    private fun findRichMammothRoute(graph: SkiGraph): RouteSpec {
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

    private data class SemNodeInfo(
        val node: SemanticsNode,
        val texts: List<String>,
        val descs: List<String>,
        val boundsInScreen: Rect
    )

    private fun snapshotComposeNodes(
        scenario: ActivityScenario<DebugMapTestActivity>,
        mergingEnabled: Boolean
    ): List<SemNodeInfo> {
        val out = ArrayList<SemNodeInfo>()
        scenario.onActivity { activity ->
            val decor = activity.window.decorView
            val winLoc = IntArray(2)
            decor.getLocationOnScreen(winLoc)
            val contentView = decor.findViewById<ViewGroup>(android.R.id.content) ?: return@onActivity
            val composeRoot = findRootForTest(contentView) ?: return@onActivity
            val nodes = composeRoot.semanticsOwner.getAllSemanticsNodes(mergingEnabled = mergingEnabled)
            for (node in nodes) {
                val texts = node.config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()
                val descs = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                val b = node.boundsInWindow
                val rect = Rect(
                    b.left.toInt() + winLoc[0],
                    b.top.toInt() + winLoc[1],
                    b.right.toInt() + winLoc[0],
                    b.bottom.toInt() + winLoc[1]
                )
                out += SemNodeInfo(node, texts, descs, rect)
            }
        }
        return out
    }

    private fun assertResetAbsentFromAllSemantics(
        scenario: ActivityScenario<DebugMapTestActivity>,
        resetSlotRect: Rect,
        phase: String
    ) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val densityPx = inst.targetContext.resources.displayMetrics.density
        val maxResetNodeW = (120f * densityPx).toInt()
        val maxResetNodeH = (80f * densityPx).toInt()

        val unmergedVisibleTexts = snapshotComposeNodes(scenario, mergingEnabled = false)
            .filterNot { isHiddenOrClearedInTree(it.node) }
            .flatMap { it.texts + it.descs }
        assertFalse(
            "[$phase] 'Reset' must be absent from exposed unmerged Compose semantics: $unmergedVisibleTexts",
            "Reset" in unmergedVisibleTexts
        )
        val unmergedHiddenResetNodes = snapshotComposeNodes(scenario, mergingEnabled = false)
            .filter { "Reset" in it.texts || "Reset" in it.descs }
        assertTrue(
            "[$phase] Any unmerged 'Reset' node must sit beneath HideFromAccessibility",
            unmergedHiddenResetNodes.all { hasHideFromAccessibilityAncestor(it.node) }
        )

        val mergedNodes = snapshotComposeNodes(scenario, mergingEnabled = true)
        val mergedTexts = mergedNodes.flatMap { it.texts + it.descs }
        assertFalse("[$phase] 'Reset' must be absent from merged Compose semantics: $mergedTexts", "Reset" in mergedTexts)
        val mergedButtons = mergedNodes.filter {
            it.node.config.getOrNull(SemanticsProperties.Role) == Role.Button &&
                (it.texts.contains("Reset") || it.descs.contains("Reset"))
        }
        assertTrue("[$phase] No merged Button semantics node may expose 'Reset'", mergedButtons.isEmpty())

        val a11yNodes = findAllAccessibilityNodes()
        val uiTexts = a11yNodes.mapNotNull { it.text?.toString() }
        val uiDescs = a11yNodes.mapNotNull { it.contentDescription?.toString() }
        assertFalse("[$phase] 'Reset' must be absent from Android Accessibility tree text: $uiTexts", "Reset" in uiTexts)
        assertFalse("[$phase] 'Reset' must be absent from Android Accessibility tree contentDescription: $uiDescs", "Reset" in uiDescs)

        val nodeBounds = Rect()
        val offendingNodes = a11yNodes.filter { node ->
            node.getBoundsInScreen(nodeBounds)
            Rect.intersects(nodeBounds, resetSlotRect) &&
                nodeBounds.width() <= maxResetNodeW &&
                nodeBounds.height() <= maxResetNodeH &&
                (node.isClickable || node.isFocusable || node.isScreenReaderFocusable)
        }
        assertTrue(
            "[$phase] No AccessibilityNodeInfo intersecting Reset slot $resetSlotRect may be clickable/focusable/screenReaderFocusable (found=${offendingNodes.size})",
            offendingNodes.isEmpty()
        )
    }

    private fun assertKeyTabSkipsResetSlot(
        scenario: ActivityScenario<DebugMapTestActivity>,
        rowAnchorText: String,
        slotRightOffsetFromAnchor: Int,
        phase: String
    ) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val uiAutomation = inst.uiAutomation
        val densityPx = inst.targetContext.resources.displayMetrics.density
        val maxResetNodeW = (120f * densityPx).toInt()
        val maxResetNodeH = (80f * densityPx).toInt()
        var sawAboveAnchor = false
        var sawBelowAnchor = false

        for (step in 0 until 32) {
            inst.sendKeyDownUpSync(KeyEvent.KEYCODE_TAB)
            inst.waitForIdleSync()

            val anchorBounds = snapshotComposeNodes(scenario, mergingEnabled = false)
                .firstOrNull { rowAnchorText in it.texts }
                ?.boundsInScreen
            val liveSlotRect = anchorBounds?.takeIf { it.height() > 0 }?.let {
                Rect(
                    (slotRightOffsetFromAnchor - (48f * densityPx)).toInt(),
                    (it.centerY() - (20f * densityPx)).toInt(),
                    slotRightOffsetFromAnchor,
                    (it.centerY() + (20f * densityPx)).toInt()
                )
            }

            val focusedA11y = uiAutomation.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focusedA11y != null) {
                val fText = focusedA11y.text?.toString()
                val fDesc = focusedA11y.contentDescription?.toString()
                assertFalse("[$phase][tab#$step] Input focus landed on 'Reset' text", fText == "Reset")
                assertFalse("[$phase][tab#$step] Input focus landed on 'Reset' desc", fDesc == "Reset")
                val fRect = Rect()
                focusedA11y.getBoundsInScreen(fRect)
                if (liveSlotRect != null &&
                    Rect.intersects(fRect, liveSlotRect) &&
                    fRect.width() <= maxResetNodeW &&
                    fRect.height() <= maxResetNodeH
                ) {
                    error("[$phase][tab#$step] Input focus landed inside invisible Reset slot $liveSlotRect: $fRect (text=$fText)")
                }
                if (anchorBounds != null && anchorBounds.height() > 0) {
                    if (fRect.bottom <= anchorBounds.top) sawAboveAnchor = true
                    if (fRect.top >= anchorBounds.bottom) sawBelowAnchor = true
                }
            }

            val focusedCompose = snapshotComposeNodes(scenario, mergingEnabled = false)
                .filter { it.node.config.getOrNull(SemanticsProperties.Focused) == true }
            for (item in focusedCompose) {
                assertFalse("[$phase][tab#$step] Compose focus landed on 'Reset'", "Reset" in item.texts || "Reset" in item.descs)
                val b = item.boundsInScreen
                if (liveSlotRect != null &&
                    Rect.intersects(b, liveSlotRect) &&
                    b.width() <= maxResetNodeW &&
                    b.height() <= maxResetNodeH
                ) {
                    error("[$phase][tab#$step] Compose focus landed inside invisible Reset slot $liveSlotRect: $b (texts=${item.texts})")
                }
                if (anchorBounds != null && anchorBounds.height() > 0) {
                    if (b.bottom <= anchorBounds.top) sawAboveAnchor = true
                    if (b.top >= anchorBounds.bottom) sawBelowAnchor = true
                }
            }

            if (sawAboveAnchor && sawBelowAnchor) {
                break
            }
        }

        assertTrue(
            "[$phase] KEYCODE_TAB traversal must cross from above to below '$rowAnchorText' (sawAbove=$sawAboveAnchor, sawBelow=$sawBelowAnchor)",
            sawAboveAnchor && sawBelowAnchor
        )
    }

    private fun isHiddenOrClearedInTree(node: SemanticsNode): Boolean {
        var cur: SemanticsNode? = node
        while (cur != null) {
            if (cur.config.isClearingSemantics || SemanticsProperties.HideFromAccessibility in cur.config) {
                return true
            }
            cur = cur.parent
        }
        return false
    }

    private fun hasHideFromAccessibilityAncestor(node: SemanticsNode): Boolean {
        var cur: SemanticsNode? = node
        while (cur != null) {
            if (SemanticsProperties.HideFromAccessibility in cur.config) {
                return true
            }
            cur = cur.parent
        }
        return false
    }

    private fun waitForClickableBoundsForText(
        scenario: ActivityScenario<DebugMapTestActivity>,
        text: String,
        timeoutMs: Long = 5_000L
    ): Rect {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            var matchRect: Rect? = null
            scenario.onActivity { activity ->
                val decor = activity.window.decorView
                val winLoc = IntArray(2)
                decor.getLocationOnScreen(winLoc)
                val contentView = decor.findViewById<ViewGroup>(android.R.id.content) ?: return@onActivity
                val composeRoot = findRootForTest(contentView) ?: return@onActivity
                val nodes = composeRoot.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
                val textNode = nodes.firstOrNull { n ->
                    !isHiddenOrClearedInTree(n) &&
                        n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true
                } ?: return@onActivity
                var cur: SemanticsNode? = textNode
                while (cur != null) {
                    val hasClick = cur.config.any { it.key.name == "OnClick" }
                    if (hasClick) {
                        val b = cur.boundsInWindow
                        matchRect = Rect(
                            b.left.toInt() + winLoc[0],
                            b.top.toInt() + winLoc[1],
                            b.right.toInt() + winLoc[0],
                            b.bottom.toInt() + winLoc[1]
                        )
                        return@onActivity
                    }
                    cur = cur.parent
                }
            }
            if (matchRect != null) return matchRect
            Thread.sleep(80L)
        }
        error("Expected clickable ancestor for text '$text'")
    }

    private fun waitForCardContainerBounds(
        scenario: ActivityScenario<DebugMapTestActivity>,
        titleText: String,
        timeoutMs: Long = 5_000L
    ): Rect {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            var matchRect: Rect? = null
            scenario.onActivity { activity ->
                val decor = activity.window.decorView
                val winLoc = IntArray(2)
                decor.getLocationOnScreen(winLoc)
                val contentView = decor.findViewById<ViewGroup>(android.R.id.content) ?: return@onActivity
                val composeRoot = findRootForTest(contentView) ?: return@onActivity
                val nodes = composeRoot.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
                val textNode = nodes.firstOrNull { n ->
                    n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == titleText } == true
                } ?: return@onActivity
                var cur: SemanticsNode? = textNode
                while (cur != null) {
                    val b = cur.boundsInWindow
                    val densityPx = activity.resources.displayMetrics.density
                    if (b.height >= (90f * densityPx) && b.width >= (90f * densityPx)) {
                        matchRect = Rect(
                            b.left.toInt() + winLoc[0],
                            b.top.toInt() + winLoc[1],
                            b.right.toInt() + winLoc[0],
                            b.bottom.toInt() + winLoc[1]
                        )
                        break
                    }
                    cur = cur.parent
                }
            }
            if (matchRect != null) return matchRect
            Thread.sleep(80L)
        }
        error("Expected RouteTradeOffCard container bounds for '$titleText'")
    }

    private fun assertRegionUniformColor(
        rect: Rect,
        expectedColor: Int,
        tolerance: Int,
        label: String
    ) {
        val inst = InstrumentationRegistry.getInstrumentation()
        inst.waitForIdleSync()
        val bmp = inst.uiAutomation.takeScreenshot()
        assertNotNull("takeScreenshot returned null for $label", bmp)
        try {
            val l = rect.left.coerceIn(0, bmp!!.width - 1)
            val t = rect.top.coerceIn(0, bmp.height - 1)
            val r = rect.right.coerceIn(l + 1, bmp.width)
            val b = rect.bottom.coerceIn(t + 1, bmp.height)
            val expR = Color.red(expectedColor)
            val expG = Color.green(expectedColor)
            val expB = Color.blue(expectedColor)
            var maxDelta = 0
            for (y in t until b step 2) {
                for (x in l until r step 2) {
                    val px = bmp.getPixel(x, y)
                    val d = maxOf(
                        abs(Color.red(px) - expR),
                        abs(Color.green(px) - expG),
                        abs(Color.blue(px) - expB)
                    )
                    if (d > maxDelta) maxDelta = d
                }
            }
            assertTrue(
                "$label expected uniform color #${Integer.toHexString(expectedColor)} (maxDelta=$maxDelta > $tolerance) in $rect",
                maxDelta <= tolerance
            )
        } finally {
            bmp?.recycle()
        }
    }

    private fun assertRegionHasNonWhiteInk(rect: Rect, label: String) {
        val inst = InstrumentationRegistry.getInstrumentation()
        inst.waitForIdleSync()
        val bmp = inst.uiAutomation.takeScreenshot()
        assertNotNull("takeScreenshot returned null for $label", bmp)
        try {
            val l = rect.left.coerceIn(0, bmp!!.width - 1)
            val t = rect.top.coerceIn(0, bmp.height - 1)
            val r = rect.right.coerceIn(l + 1, bmp.width)
            val b = rect.bottom.coerceIn(t + 1, bmp.height)
            var inkPixels = 0
            for (y in t until b) {
                for (x in l until r) {
                    val px = bmp.getPixel(x, y)
                    val red = Color.red(px)
                    val green = Color.green(px)
                    val blue = Color.blue(px)
                    if (red < 245 && green < 230 && red > green + 15) {
                        inkPixels++
                    }
                }
            }
            assertTrue(
                "$label expected visible Alpenglow ink pixels in $rect (found $inkPixels)",
                inkPixels >= 10
            )
        } finally {
            bmp?.recycle()
        }
    }

    private fun waitForText(
        scenario: ActivityScenario<DebugMapTestActivity>,
        targetText: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 8_000L
    ): SemNodeInfo {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val match = snapshotComposeNodes(scenario, mergingEnabled = false).firstOrNull { item ->
                !isHiddenOrClearedInTree(item.node) &&
                    item.texts.any { if (prefixMatch) it.startsWith(targetText) else it == targetText }
            }
            if (match != null) return match
            Thread.sleep(80L)
        }
        val visible = snapshotComposeNodes(scenario, mergingEnabled = false).flatMap { it.texts }
        error("Timed out waiting for text '$targetText' (visible=$visible)")
    }

    private fun waitForTextBounds(
        scenario: ActivityScenario<DebugMapTestActivity>,
        targetText: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 8_000L
    ): Rect = waitForText(scenario, targetText, prefixMatch = prefixMatch, timeoutMs = timeoutMs).boundsInScreen

    private fun waitForContentDescriptionBounds(
        scenario: ActivityScenario<DebugMapTestActivity>,
        targetDesc: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 8_000L
    ): Rect {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val match = snapshotComposeNodes(scenario, mergingEnabled = false).firstOrNull { item ->
                item.descs.any { if (prefixMatch) it.startsWith(targetDesc) else it == targetDesc }
            }
            if (match != null) return match.boundsInScreen
            Thread.sleep(80L)
        }
        val descs = snapshotComposeNodes(scenario, mergingEnabled = false).flatMap { it.descs }
        error("Timed out waiting for contentDescription '$targetDesc' (found=$descs)")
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

    private fun swipeVertical(x: Float, startY: Float, endY: Float) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val down = SystemClock.uptimeMillis()
        inst.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, startY, 0))
        val steps = 8
        for (i in 1..steps) {
            val frac = i.toFloat() / steps.toFloat()
            val y = startY + (endY - startY) * frac
            inst.sendPointerSync(MotionEvent.obtain(down, down + i * 25L, MotionEvent.ACTION_MOVE, x, y, 0))
        }
        // Hold stationary at endY so Android VelocityTracker sees zero fling velocity
        val settleTime = down + steps * 25L + 120L
        inst.sendPointerSync(MotionEvent.obtain(down, settleTime, MotionEvent.ACTION_MOVE, x, endY, 0))
        inst.sendPointerSync(MotionEvent.obtain(down, settleTime + 20L, MotionEvent.ACTION_UP, x, endY, 0))
        inst.waitForIdleSync()
        Thread.sleep(120L)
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
}
