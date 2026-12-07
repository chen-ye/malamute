package com.malamute.ski

import android.content.Context
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cabin
import androidx.compose.material.icons.outlined.ChangeHistory
import androidx.compose.material.icons.outlined.ConfirmationNumber
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocalBar
import androidx.compose.material.icons.outlined.LocalCafe
import androidx.compose.material.icons.outlined.LocalParking
import androidx.compose.material.icons.outlined.MedicalServices
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material.icons.outlined.Wc
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.malamute.ski.graph.BowlPolygon
import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.EdgeKind
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphEdge
import com.malamute.ski.graph.GraphNode
import com.malamute.ski.graph.NodeKind
import com.malamute.ski.graph.PolygonWithHoles
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.graph.SkiPoi
import com.malamute.ski.map.MALAMUTE_TILE_USER_AGENT
import com.malamute.ski.map.MapCameraMode
import com.malamute.ski.map.MapCameraPaddingPx
import com.malamute.ski.map.MapLightingMode
import com.malamute.ski.map.buildActiveRouteFeatures
import com.malamute.ski.map.buildMapLibreOkHttpClient
import com.malamute.ski.map.computeEffectiveCameraPadding
import com.malamute.ski.map.computeExploreVisualFocalPointPx
import com.malamute.ski.map.computeRouteFocusKey
import com.malamute.ski.map.drawDifficultyCircleSprite
import com.malamute.ski.map.drawLodgeMarkerBitmap
import com.malamute.ski.map.drawNaBlackDiamondSprite
import com.malamute.ski.map.drawNaBlueSquareSprite
import com.malamute.ski.map.drawNaDoubleBlackSprite
import com.malamute.ski.map.drawParkOvalSprite
import com.malamute.ski.map.drawPatternGladeBitmap
import com.malamute.ski.map.drawPatternMogulBitmap
import com.malamute.ski.map.drawPeakTriangleBitmap
import com.malamute.ski.map.drawPlatedPoiBitmap
import com.malamute.ski.map.drawRunAttrGladeBitmap
import com.malamute.ski.map.drawRunAttrLitBitmap
import com.malamute.ski.map.drawRunAttrMogulBitmap
import com.malamute.ski.map.emptyPackStyleJson
import com.malamute.ski.map.resolveEffectiveMinZoom
import com.malamute.ski.nav.ActiveNavUiSnapshot
import com.malamute.ski.nav.SkiStepMeta
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.pack.PackManifest
import com.malamute.ski.pack.PackStats
import com.malamute.ski.routing.BranchSide
import com.malamute.ski.routing.DivergingBranch
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.RouteStepBuilder
import com.malamute.ski.routing.RouteTradeOff
import com.malamute.ski.routing.SkiManeuver
import com.malamute.ski.routing.SkiManeuverModifier
import com.malamute.ski.routing.SkiManeuverType
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.routing.SkiRouteStep
import com.malamute.ski.routing.StepKind
import com.malamute.ski.settings.MalamutePreferencesStore
import com.malamute.ski.settings.MalamuteSettings
import com.malamute.ski.settings.RoutePreviewMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.malamute.ski.ui.components.UnitFormatter
import com.malamute.ski.ui.components.canDetourFromSnapshot
import com.malamute.ski.ui.components.formatPackStatsSummary
import com.malamute.ski.ui.components.formatRouteCardTitle
import com.malamute.ski.ui.components.isTier2DivergeStep
import com.malamute.ski.ui.components.poiIconFor
import com.malamute.ski.ui.components.resolveDownstreamBadgeStep
import com.malamute.ski.ui.components.routeTimelineStepCounts
import com.malamute.ski.ui.components.tier2DivergeVerb
import com.malamute.ski.ui.theme.MalamuteColors
import com.malamute.ski.ui.theme.MalamuteShapes
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BaseDownAndPolishUnitTest {

    @Test
    fun baseDownBearingUsesElevationWeightedUphillLiftsAndHonorsManifestOverride() {
        val base = GraphNode(1L, 37.6500, -119.0300, 2400.0, NodeKind.CABIN_STATION)
        val summitSw = GraphNode(2L, 37.6300, -119.0500, 3000.0, NodeKind.CABIN_STATION)
        val tinyHillE = GraphNode(3L, 37.6500, -119.0200, 2410.0, NodeKind.CABIN_STATION) // dEle = 10m <= 15m -> ignored

        val uphillLift = GraphEdge(
            edgeId = 10L,
            fromNode = 1L,
            toNode = 2L,
            fromIndex = 0,
            toIndex = 1,
            logicalEntityId = "lift:1",
            edgeKind = EdgeKind.LIFT_RIDE,
            name = "Summit Express",
            pisteRef = "",
            difficulty = RawDifficulty.LIFT,
            baseDurationS = 300.0,
            lengthM = 2800.0,
            eleDeltaM = 600.0,
            avgGrade = 0.21,
            isCatwalk = false,
            isSurfaceLift = false,
            allowDownload = true,
            coords = listOf(GeoPoint(base.lat, base.lon), GeoPoint(summitSw.lat, summitSw.lon))
        )
        val downhillDownloadLift = uphillLift.copy(
            edgeId = 11L,
            fromNode = 2L,
            toNode = 1L,
            fromIndex = 1,
            toIndex = 0,
            eleDeltaM = -600.0,
            avgGrade = -0.21,
            coords = listOf(GeoPoint(summitSw.lat, summitSw.lon), GeoPoint(base.lat, base.lon))
        )
        val shortLift = uphillLift.copy(
            edgeId = 12L,
            fromNode = 1L,
            toNode = 3L,
            fromIndex = 0,
            toIndex = 2,
            logicalEntityId = "lift:2",
            eleDeltaM = 10.0,
            coords = listOf(GeoPoint(base.lat, base.lon), GeoPoint(tinyHillE.lat, tinyHillE.lon))
        )

        val expectedBearing = GeoMath.bearingDegrees(base.lat, base.lon, summitSw.lat, summitSw.lon)
        val manifest = PackManifest(
            resort_id = "test-sw",
            name = "Test SW",
            pack_hash = "h1",
            grading_system = GradingSystem.NA
        )
        val graph = SkiGraph(
            manifest = manifest,
            nodes = listOf(base, summitSw, tinyHillE),
            edges = listOf(uphillLift, downhillDownloadLift, shortLift),
            bowls = emptyList(),
            pois = emptyList()
        )
        assertTrue(graph.hasVerticalRelief)
        assertEquals(expectedBearing, graph.baseDownBearingDeg, 0.5)

        // Explicit manifest override normalizes into [0, 360)
        val overriddenGraph = SkiGraph(
            manifest = manifest.copy(base_down_bearing_deg = -45.0),
            nodes = listOf(base, summitSw),
            edges = listOf(uphillLift),
            bowls = emptyList(),
            pois = emptyList()
        )
        assertEquals(315.0, overriddenGraph.baseDownBearingDeg, 1e-6)
    }

    @Test
    fun baseDownBearingFallsBackToNodeCentroidsAndZeroWhenVerticalSpanUnder20m() {
        val low = GraphNode(1L, 45.0000, 6.0000, 1800.0, NodeKind.PISTE)
        val highNorth = GraphNode(2L, 45.0100, 6.0000, 2100.0, NodeKind.PISTE)
        val manifest = PackManifest("no-lift", "No Lift", "h2")
        val noLiftGraph = SkiGraph(
            manifest = manifest,
            nodes = listOf(low, highNorth),
            edges = emptyList(),
            bowls = emptyList(),
            pois = emptyList()
        )
        assertTrue(noLiftGraph.hasVerticalRelief)
        assertEquals(0.0, GeoMath.absAngleDiffDegrees(0.0, noLiftGraph.baseDownBearingDeg), 0.5)

        val flatLow = GraphNode(1L, 45.0000, 6.0000, 1800.0, NodeKind.PISTE)
        val flatHigh = GraphNode(2L, 45.0000, 6.0100, 1815.0, NodeKind.PISTE) // 15m < 20m
        val flatGraph = SkiGraph(
            manifest = manifest,
            nodes = listOf(flatLow, flatHigh),
            edges = emptyList(),
            bowls = emptyList(),
            pois = emptyList()
        )
        assertFalse(flatGraph.hasVerticalRelief)
        assertEquals(0.0, flatGraph.baseDownBearingDeg, 1e-6)
    }

    @Test
    fun baseDestinationPrefersPrimaryLodgeOverParkingAndRestaurantAndPenalizesOffMountainPois() {
        val lowNode = GraphNode(1L, 37.6500, -119.0300, 2400.0, NodeKind.GROUND_STATION)
        val lodgeNode = GraphNode(2L, 37.6490, -119.0310, 2520.0, NodeKind.GROUND_STATION)
        val offMtnNode = GraphNode(3L, 37.6495, -119.0305, 2450.0, NodeKind.GROUND_STATION)

        val genericInfo = SkiPoi(
            poiId = 1L,
            name = "Information",
            category = "information",
            lat = lowNode.lat,
            lon = lowNode.lon,
            anchorNodeId = lowNode.nodeId
        )
        val namedParking = SkiPoi(
            poiId = 2L,
            name = "Staging Area",
            category = "parking",
            lat = lowNode.lat,
            lon = lowNode.lon,
            anchorNodeId = lowNode.nodeId
        )
        val namedCafe = SkiPoi(
            poiId = 3L,
            name = "Slope Espresso",
            category = "cafe",
            lat = lowNode.lat,
            lon = lowNode.lon,
            anchorNodeId = lowNode.nodeId
        )
        val offMountainLodge = SkiPoi(
            poiId = 4L,
            name = "Far Off Lodge",
            category = "building",
            lat = 37.6590, // ~1 km north of offMtnNode without poi_walk edge
            lon = offMtnNode.lon,
            anchorNodeId = offMtnNode.nodeId
        )
        val namedLodge = SkiPoi(
            poiId = 5L,
            name = "Main Lodge",
            category = "building",
            lat = lodgeNode.lat,
            lon = lodgeNode.lon,
            anchorNodeId = lodgeNode.nodeId
        )

        val graph = SkiGraph(
            manifest = PackManifest("mammoth", "Mammoth Mountain", "h3"),
            nodes = listOf(lowNode, lodgeNode, offMtnNode),
            edges = emptyList(),
            bowls = emptyList(),
            pois = listOf(genericInfo, namedParking, namedCafe, offMountainLodge, namedLodge)
        )
        assertNotNull(graph.baseDestination)
        assertEquals("Main Lodge", graph.baseDestination!!.title)
    }

    @Test
    fun resolveDownstreamBadgeStepSkipsWalkToTargetTrailOrLiftAndNullBeforeArrive() {
        fun step(id: String, kind: StepKind, diff: RawDifficulty, pisteRef: String = ""): SkiRouteStep =
            SkiRouteStep(
                stepId = id,
                kind = kind,
                logicalEntityIds = listOf(id),
                primaryEntityId = id,
                name = id,
                pisteRef = pisteRef,
                difficulty = diff,
                distanceMeters = 50.0,
                durationSeconds = 20.0,
                eleDeltaMeters = 0.0,
                geometry = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.001)),
                annotationsPerVertex = listOf("flat", "flat"),
                maneuver = SkiManeuver(
                    type = SkiManeuverType.CONTINUE,
                    modifier = SkiManeuverModifier.STRAIGHT,
                    turnAngleDeg = 0.0,
                    bearingBeforeDeg = 0.0,
                    bearingAfterDeg = 0.0,
                    nextTitle = null,
                    nextDifficulty = null,
                    nextIsLift = false
                )
            )

        val toLift = listOf(
            step("s0", StepKind.RUN, RawDifficulty.BLUE),
            step("s1", StepKind.WALK, RawDifficulty.WALK),
            step("s2", StepKind.LIFT, RawDifficulty.LIFT),
            step("s3", StepKind.ARRIVE, RawDifficulty.WALK)
        )
        assertEquals(RawDifficulty.LIFT to "", resolveDownstreamBadgeStep(toLift, 1))

        val toRun = listOf(
            step("s0", StepKind.LIFT, RawDifficulty.LIFT),
            step("s1", StepKind.WALK, RawDifficulty.WALK),
            step("s2", StepKind.RUN, RawDifficulty.RED, pisteRef = "14"),
            step("s3", StepKind.ARRIVE, RawDifficulty.WALK)
        )
        assertEquals(RawDifficulty.RED to "14", resolveDownstreamBadgeStep(toRun, 1))

        val toArrive = listOf(
            step("s0", StepKind.RUN, RawDifficulty.GREEN),
            step("s1", StepKind.WALK, RawDifficulty.WALK),
            step("s2", StepKind.ARRIVE, RawDifficulty.WALK)
        )
        val (arriveDiff, arriveRef) = resolveDownstreamBadgeStep(toArrive, 1)
        assertNull(arriveDiff)
        assertEquals("", arriveRef)
    }

    @Test
    fun computeEffectiveCameraPaddingClampsAndTargetsModeFocalY() {
        fun focalY(viewH: Int, top: Int, bottom: Int): Double =
            (viewH + top - bottom) / (2.0 * viewH)

        val viewH = 1000
        val density = 2.0f
        val minClearPx = (64f * density).roundToInt() // 128 px

        // 1. Clamping: huge overlay paddings clamp so top + bottom <= viewH - 64.dp (explore / north-up)
        val clamped = computeEffectiveCameraPadding(
            viewH = viewH,
            density = density,
            topOverlayPaddingPx = 700,
            bottomOverlayPaddingPx = 600,
            leftOverlayPaddingPx = -10,
            rightOverlayPaddingPx = 24,
            isNavigating = false,
            cameraMode = MapCameraMode.FOLLOW_NORTH_UP,
            isUphillLift = false
        )
        assertTrue(
            "Clamped top (${clamped.top}) + bottom (${clamped.bottom}) must stay <= ${viewH - minClearPx}",
            clamped.top + clamped.bottom <= viewH - minClearPx
        )
        assertEquals(0, clamped.left)
        assertEquals(24, clamped.right)

        // 2. Explore / North-Up balanced fy = 0.50
        val explorePad = computeEffectiveCameraPadding(
            viewH = viewH,
            density = 1.0f,
            topOverlayPaddingPx = 0,
            bottomOverlayPaddingPx = 0,
            leftOverlayPaddingPx = 0,
            rightOverlayPaddingPx = 0,
            isNavigating = false,
            cameraMode = MapCameraMode.FOLLOW_NORTH_UP,
            isUphillLift = false
        )
        assertEquals(0.50, focalY(viewH, explorePad.top, explorePad.bottom), 1e-6)

        // 3. Active Nav FOLLOW_COURSE_UP lower-third fy = 0.68
        val courseUpPad = computeEffectiveCameraPadding(
            viewH = viewH,
            density = 1.0f,
            topOverlayPaddingPx = 0,
            bottomOverlayPaddingPx = 0,
            leftOverlayPaddingPx = 0,
            rightOverlayPaddingPx = 0,
            isNavigating = true,
            cameraMode = MapCameraMode.FOLLOW_COURSE_UP,
            isUphillLift = false
        )
        assertEquals(0.68, focalY(viewH, courseUpPad.top, courseUpPad.bottom), 1e-6)

        // 4. Active Nav FOLLOW_BASE_DOWN descending fy = 0.42 vs uphill lift fy = 0.56
        val baseDownDescending = computeEffectiveCameraPadding(
            viewH = viewH,
            density = 1.0f,
            topOverlayPaddingPx = 0,
            bottomOverlayPaddingPx = 0,
            leftOverlayPaddingPx = 0,
            rightOverlayPaddingPx = 0,
            isNavigating = true,
            cameraMode = MapCameraMode.FOLLOW_BASE_DOWN,
            isUphillLift = false
        )
        assertEquals(0.42, focalY(viewH, baseDownDescending.top, baseDownDescending.bottom), 1e-6)

        val baseDownUphill = computeEffectiveCameraPadding(
            viewH = viewH,
            density = 1.0f,
            topOverlayPaddingPx = 0,
            bottomOverlayPaddingPx = 0,
            leftOverlayPaddingPx = 0,
            rightOverlayPaddingPx = 0,
            isNavigating = true,
            cameraMode = MapCameraMode.FOLLOW_BASE_DOWN,
            isUphillLift = true
        )
        assertEquals(0.56, focalY(viewH, baseDownUphill.top, baseDownUphill.bottom), 1e-6)
    }

    @Test
    fun packStatsRunsLiftsAndTimelineHelpersBehaveCorrectly() {
        // 1. PackStats / SkiGraphStore runs & lifts populated from real mammoth.skipack
        val defaults = PackStats()
        assertEquals(0, defaults.runs)
        assertEquals(0, defaults.lifts)

        val packFile = listOf(
            File("../compiler/build/mammoth.skipack"),
            File("compiler/build/mammoth.skipack"),
            File("../../compiler/build/mammoth.skipack")
        ).firstOrNull { it.exists() } ?: error("Could not locate mammoth.skipack in compiler/build")

        val tmpDir = Files.createTempDirectory("malamute-packstats-test").toFile()
        try {
            val mammothDir = File(tmpDir, "mammoth")
            packFile.inputStream().use { PackExtractor.extractZipToDirectory(it, mammothDir) }
            val mammoth = SkiGraphStore.load(mammothDir)
            assertTrue("Expected positive runs count in Mammoth PackStats", mammoth.manifest.stats.runs > 0)
            assertTrue("Expected positive lifts count in Mammoth PackStats", mammoth.manifest.stats.lifts > 0)

            val dbCounts = SkiGraphStore.readRunLiftCounts(File(mammothDir, "graph.sqlite"))
            assertNotNull(dbCounts)
            assertEquals(mammoth.manifest.stats.runs to mammoth.manifest.stats.lifts, dbCounts)
        } finally {
            tmpDir.deleteRecursively()
        }

        // 1b. Pack stats summary formatting & singularization
        assertEquals("fallback", formatPackStatsSummary(null, "fallback"))
        assertEquals("197 runs · 27 lifts", formatPackStatsSummary(PackStats(runs = 197, lifts = 27, bowls = 2, pois = 80), "fallback"))
        assertEquals("1 bowl · 1 POI", formatPackStatsSummary(PackStats(bowls = 1, pois = 1), "fallback"))
        assertEquals("3 bowls · 12 POIs", formatPackStatsSummary(PackStats(bowls = 3, pois = 12), "fallback"))
        assertEquals("1 bowl", formatPackStatsSummary(PackStats(bowls = 1), "fallback"))
        assertEquals("2 bowls", formatPackStatsSummary(PackStats(bowls = 2), "fallback"))
        assertEquals("1 landmark", formatPackStatsSummary(PackStats(pois = 1), "fallback"))
        assertEquals("5 landmarks", formatPackStatsSummary(PackStats(pois = 5), "fallback"))
        assertEquals("fallback", formatPackStatsSummary(PackStats(), "fallback"))

        // 2. routeTimelineStepCounts / isTier2DivergeStep / tier2DivergeVerb
        fun step(
            id: String,
            kind: StepKind,
            isSameRun: Boolean = false,
            modifier: SkiManeuverModifier = SkiManeuverModifier.STRAIGHT
        ): SkiRouteStep = SkiRouteStep(
            stepId = id,
            kind = kind,
            logicalEntityIds = listOf(id),
            primaryEntityId = id,
            name = id,
            pisteRef = "",
            difficulty = RawDifficulty.BLUE,
            distanceMeters = 100.0,
            durationSeconds = 15.0,
            eleDeltaMeters = -20.0,
            geometry = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.001)),
            annotationsPerVertex = listOf(id, id),
            maneuver = SkiManeuver(
                type = if (isSameRun) SkiManeuverType.FORK else SkiManeuverType.TURN,
                modifier = modifier,
                turnAngleDeg = 15.0,
                bearingBeforeDeg = 0.0,
                bearingAfterDeg = 15.0,
                nextTitle = null,
                nextDifficulty = null,
                nextIsLift = false,
                isSameRunContinuation = isSameRun
            )
        )

        val steps = listOf(
            step("s0", StepKind.RUN, isSameRun = true, modifier = SkiManeuverModifier.SLIGHT_RIGHT),
            step("s1", StepKind.RUN, isSameRun = false), // Tier 2 diverge after s0
            step("s2", StepKind.WALK, isSameRun = true), // WALK after s1=false, also WALK never Tier 2
            step("s3", StepKind.LIFT, isSameRun = true), // LIFT never Tier 2 even if prev isSameRun=true
            step("s4", StepKind.RUN, isSameRun = true),
            step("s5", StepKind.ARRIVE) // ARRIVE never Tier 2 and excluded from tier1 count
        )

        assertFalse(isTier2DivergeStep(steps, 0))
        assertTrue(isTier2DivergeStep(steps, 1))
        assertFalse(isTier2DivergeStep(steps, 2))
        assertFalse(isTier2DivergeStep(steps, 3))
        assertFalse(isTier2DivergeStep(steps, 4))
        assertFalse(isTier2DivergeStep(steps, 5))

        val (tier1Count, tier2Count) = routeTimelineStepCounts(steps)
        assertEquals(4, tier1Count) // s0, s2, s3, s4
        assertEquals(1, tier2Count) // s1

        assertEquals("Keep right", tier2DivergeVerb(SkiManeuverModifier.RIGHT))
        assertEquals("Keep right", tier2DivergeVerb(SkiManeuverModifier.SLIGHT_RIGHT))
        assertEquals("Keep right", tier2DivergeVerb(SkiManeuverModifier.SHARP_RIGHT))
        assertEquals("Keep left", tier2DivergeVerb(SkiManeuverModifier.LEFT))
        assertEquals("Keep left", tier2DivergeVerb(SkiManeuverModifier.SLIGHT_LEFT))
        assertEquals("Keep left", tier2DivergeVerb(SkiManeuverModifier.SHARP_LEFT))
        assertEquals("Stay straight", tier2DivergeVerb(SkiManeuverModifier.STRAIGHT))
        assertEquals("Stay straight", tier2DivergeVerb(SkiManeuverModifier.U_TURN))
    }

    @Test
    fun formatEtaMinutesShortAndDisplayNameHelperAndTightPaddingClamping() {
        assertEquals("0m", UnitFormatter.formatEtaMinutesShort(0.0))
        assertEquals("<1m", UnitFormatter.formatEtaMinutesShort(1.0))
        assertEquals("<1m", UnitFormatter.formatEtaMinutesShort(44.9))
        assertEquals("1m", UnitFormatter.formatEtaMinutesShort(45.0))
        assertEquals("2m", UnitFormatter.formatEtaMinutesShort(90.0))
        assertEquals("1h", UnitFormatter.formatEtaMinutesShort(3600.0))
        assertEquals("1h 5m", UnitFormatter.formatEtaMinutesShort(3900.0))

        assertEquals(
            "Blue Run",
            RouteStepBuilder.formatEntityDisplayName("Run 379504304", RawDifficulty.RED, false, GradingSystem.NA)
        )
        assertEquals(
            "Red Run",
            RouteStepBuilder.formatEntityDisplayName("Run 379504304", RawDifficulty.RED, false, GradingSystem.EU)
        )
        assertEquals(
            "Ski Lift",
            RouteStepBuilder.formatEntityDisplayName("Lift 8888", RawDifficulty.LIFT, true, GradingSystem.NA)
        )
        assertEquals(
            "Toward Sidewinder",
            RouteStepBuilder.formatEntityDisplayName(
                name = "Run 379504304",
                difficulty = RawDifficulty.BLUE,
                isLift = false,
                gradingSystem = GradingSystem.NA,
                lookaheadTargetName = "Sidewinder"
            )
        )

        val tightPad = computeEffectiveCameraPadding(
            viewH = 500,
            density = 2.0f,
            topOverlayPaddingPx = 360,
            bottomOverlayPaddingPx = 50,
            leftOverlayPaddingPx = 0,
            rightOverlayPaddingPx = 0,
            isNavigating = true,
            cameraMode = MapCameraMode.FOLLOW_COURSE_UP,
            isUphillLift = false
        )
        val minClearPx = (64f * 2.0f).roundToInt()
        assertTrue(tightPad.top + tightPad.bottom <= 500 - minClearPx)
    }

    @Test
    fun computeSystemBarDarkFlagsHonorsOverlaysAndMapLighting() {
        // Map-only modes follow map surface brightness
        assertEquals(
            SystemBarDarkFlags(darkStatusBar = false, darkNavigationBar = false),
            computeSystemBarDarkFlags(MapLightingMode.DAYLIGHT, systemDark = false, showSearch = false, showSettingsScreen = false, showPackManager = false)
        )
        assertEquals(
            SystemBarDarkFlags(darkStatusBar = true, darkNavigationBar = true),
            computeSystemBarDarkFlags(MapLightingMode.AERIAL, systemDark = false, showSearch = false, showSettingsScreen = false, showPackManager = false)
        )
        assertEquals(
            SystemBarDarkFlags(darkStatusBar = true, darkNavigationBar = true),
            computeSystemBarDarkFlags(MapLightingMode.FLAT_LIGHT, systemDark = false, showSearch = false, showSettingsScreen = false, showPackManager = false)
        )

        // Full-screen utility overlays (Settings / Search) follow system theme even over Aerial or Night
        for (mode in MapLightingMode.entries) {
            assertEquals(
                SystemBarDarkFlags(darkStatusBar = false, darkNavigationBar = false),
                computeSystemBarDarkFlags(mode, systemDark = false, showSearch = false, showSettingsScreen = true, showPackManager = false)
            )
            assertEquals(
                SystemBarDarkFlags(darkStatusBar = false, darkNavigationBar = false),
                computeSystemBarDarkFlags(mode, systemDark = false, showSearch = true, showSettingsScreen = false, showPackManager = false)
            )
            assertEquals(
                SystemBarDarkFlags(darkStatusBar = true, darkNavigationBar = true),
                computeSystemBarDarkFlags(mode, systemDark = true, showSearch = false, showSettingsScreen = true, showPackManager = false)
            )
        }

        // Porcelain bottom sheets use dark icons over Daylight, light icons over dark Aerial/Night status bar areas
        assertEquals(
            SystemBarDarkFlags(darkStatusBar = true, darkNavigationBar = false),
            computeSystemBarDarkFlags(MapLightingMode.AERIAL, systemDark = false, showSearch = false, showSettingsScreen = false, showPackManager = true)
        )
        // Over FLAT_LIGHT map top, sheet keeps status bar light-on-dark while nav bar behind sheet follows system theme
        assertEquals(
            SystemBarDarkFlags(darkStatusBar = true, darkNavigationBar = false),
            computeSystemBarDarkFlags(MapLightingMode.FLAT_LIGHT, systemDark = false, showSearch = false, showSettingsScreen = false, showPackManager = true)
        )

        // Avoided Trails sheet behaves as a porcelain bottom sheet overlay
        assertEquals(
            SystemBarDarkFlags(darkStatusBar = true, darkNavigationBar = false),
            computeSystemBarDarkFlags(MapLightingMode.AERIAL, systemDark = false, showSearch = false, showSettingsScreen = false, showPackManager = false, showAvoidedSheet = true)
        )
        assertEquals(
            SystemBarDarkFlags(darkStatusBar = false, darkNavigationBar = false),
            computeSystemBarDarkFlags(MapLightingMode.DAYLIGHT, systemDark = false, showSearch = false, showSettingsScreen = false, showPackManager = false, showAvoidedSheet = true)
        )
        assertEquals(
            SystemBarDarkFlags(darkStatusBar = true, darkNavigationBar = false),
            computeSystemBarDarkFlags(MapLightingMode.FLAT_LIGHT, systemDark = false, showSearch = false, showSettingsScreen = false, showPackManager = false, showAvoidedSheet = true)
        )
        assertEquals(
            SystemBarDarkFlags(darkStatusBar = true, darkNavigationBar = true),
            computeSystemBarDarkFlags(MapLightingMode.FLAT_LIGHT, systemDark = true, showSearch = false, showSettingsScreen = false, showPackManager = false, showAvoidedSheet = true)
        )
    }

    @Test
    fun preferencesStorePersistsRoutePreviewModeAndNormalizesDefaultSimSpeed() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rawPrefs = context.getSharedPreferences("malamute_settings_prefs", Context.MODE_PRIVATE)
        rawPrefs.edit().clear().commit()
        val store = MalamutePreferencesStore(context)

        // Default values when prefs are empty
        val defaults = store.load()
        assertEquals(RoutePreviewMode.STEP_PREVIEW, defaults.routePreviewMode)
        assertEquals(1.0, defaults.defaultSimSpeed, 1e-6)
        assertTrue(defaults.worldBasemapEnabled)
        assertTrue(defaults.showDifficultyOnRoute)
        assertTrue(defaults.dimOffRouteTrails)
        assertEquals(
            "https://github.com/chen-ye/malamute/releases/download/packs/manifest.json",
            defaults.manifestUrl
        )

        // Persist HIGH_FIDELITY_SIM + 3.0x speed + worldBasemapEnabled = false + Wave 13B toggles = false
        store.save(
            defaults.copy(
                routePreviewMode = RoutePreviewMode.HIGH_FIDELITY_SIM,
                defaultSimSpeed = 3.0,
                worldBasemapEnabled = false,
                showDifficultyOnRoute = false,
                dimOffRouteTrails = false
            )
        )
        val reloaded3x = store.load()
        assertEquals(RoutePreviewMode.HIGH_FIDELITY_SIM, reloaded3x.routePreviewMode)
        assertEquals(3.0, reloaded3x.defaultSimSpeed, 1e-6)
        assertFalse(reloaded3x.worldBasemapEnabled)
        assertFalse(reloaded3x.showDifficultyOnRoute)
        assertFalse(reloaded3x.dimOffRouteTrails)

        // Persist 5.0x speed + worldBasemapEnabled/showDifficultyOnRoute/dimOffRouteTrails = true
        assertEquals(1.0, MalamuteSettings.normalizeSimSpeed(0.2), 1e-6)
        assertEquals(1.0, MalamuteSettings.normalizeSimSpeed(1.9), 1e-6)
        assertEquals(3.0, MalamuteSettings.normalizeSimSpeed(2.6), 1e-6)
        assertEquals(3.0, MalamuteSettings.normalizeSimSpeed(3.9), 1e-6)
        assertEquals(5.0, MalamuteSettings.normalizeSimSpeed(4.1), 1e-6)
        assertEquals(5.0, MalamuteSettings.normalizeSimSpeed(10.0), 1e-6)

        store.save(
            reloaded3x.copy(
                defaultSimSpeed = 4.6,
                worldBasemapEnabled = true,
                showDifficultyOnRoute = true,
                dimOffRouteTrails = true
            )
        )
        val reloaded5x = store.load()
        assertEquals(5.0, reloaded5x.defaultSimSpeed, 1e-6)
        assertTrue(reloaded5x.worldBasemapEnabled)
        assertTrue(reloaded5x.showDifficultyOnRoute)
        assertTrue(reloaded5x.dimOffRouteTrails)

        // Corrupted/legacy unnormalized stored values normalize safely on load()
        rawPrefs.edit()
            .putString("route_preview_mode", "UNKNOWN_MODE")
            .putFloat("default_sim_speed", 2.7f)
            .remove("show_difficulty_on_route")
            .remove("dim_off_route_trails")
            .commit()
        val recovered = store.load()
        assertEquals(RoutePreviewMode.STEP_PREVIEW, recovered.routePreviewMode)
        assertEquals(3.0, recovered.defaultSimSpeed, 1e-6)
        assertTrue(recovered.worldBasemapEnabled)
        assertTrue(recovered.showDifficultyOnRoute)
        assertTrue(recovered.dimOffRouteTrails)
    }

    @Test
    fun routeFocusKeyAndActiveRouteFeaturesEnforceL1R3AndQ3Contracts() {
        fun makeStep(
            id: String,
            kind: StepKind,
            entityIds: List<String>,
            name: String,
            diff: RawDifficulty,
            pisteRef: String = "",
            branches: List<DivergingBranch> = emptyList(),
            latOffset: Double = 0.0
        ): SkiRouteStep = SkiRouteStep(
            stepId = id,
            kind = kind,
            logicalEntityIds = entityIds,
            primaryEntityId = entityIds.firstOrNull().orEmpty(),
            name = name,
            pisteRef = pisteRef,
            difficulty = diff,
            distanceMeters = 200.0,
            durationSeconds = 30.0,
            eleDeltaMeters = if (kind == StepKind.LIFT) 120.0 else -50.0,
            geometry = listOf(GeoPoint(37.64 + latOffset, -119.03), GeoPoint(37.64 + latOffset + 0.002, -119.03)),
            annotationsPerVertex = listOf(id, id),
            maneuver = SkiManeuver(
                type = SkiManeuverType.TURN,
                modifier = SkiManeuverModifier.SLIGHT_RIGHT,
                turnAngleDeg = 15.0,
                bearingBeforeDeg = 0.0,
                bearingAfterDeg = 15.0,
                nextTitle = null,
                nextDifficulty = null,
                nextIsLift = false,
                divergingBranches = branches
            )
        )

        val steps = listOf(
            makeStep(
                "s0", StepKind.RUN, listOf("piste:1", "snap:1"), "Broadway", RawDifficulty.BLUE,
                branches = listOf(
                    DivergingBranch("Fork 0", difficulty = RawDifficulty.BLUE, isLift = false, side = BranchSide.LEFT, logicalEntityId = "piste:fork0"),
                    DivergingBranch("Walk Spur", difficulty = RawDifficulty.WALK, isLift = false, side = BranchSide.RIGHT, logicalEntityId = "walk:ignored"),
                    DivergingBranch("Dup Active", difficulty = RawDifficulty.BLUE, isLift = false, side = BranchSide.AHEAD, logicalEntityId = "piste:2")
                ),
                latOffset = 0.000
            ),
            makeStep(
                "s1", StepKind.RUN, listOf("piste:1"), "Broadway", RawDifficulty.BLUE,
                branches = listOf(
                    DivergingBranch("Fork 1", difficulty = RawDifficulty.BLACK, isLift = false, side = BranchSide.RIGHT, logicalEntityId = "piste:fork1")
                ),
                latOffset = 0.002
            ),
            makeStep(
                "s2", StepKind.LIFT, listOf("lift:10"), "Panorama Express", RawDifficulty.LIFT,
                latOffset = 0.004
            ),
            makeStep(
                "s3", StepKind.RUN, listOf("piste:2"), "Cornice Bowl", RawDifficulty.DOUBLE_BLACK,
                branches = listOf(
                    DivergingBranch("Distant Fork 3", difficulty = RawDifficulty.BLACK, isLift = false, side = BranchSide.LEFT, logicalEntityId = "piste:fork3")
                ),
                latOffset = 0.006
            ),
            makeStep(
                "s4", StepKind.ARRIVE, emptyList(), "Base", RawDifficulty.WALK,
                latOffset = 0.008
            )
        )
        val primaryRoute = SkiRoute(
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Base",
            steps = steps,
            geometry = steps.flatMap { it.geometry },
            canonicalEntitySignature = listOf("piste:1", "lift:10", "piste:2"),
            totalDurationSeconds = 90.0,
            totalDistanceMeters = 800.0,
            verticalDropMeters = 100.0,
            liftCount = 1,
            maxDifficulty = DifficultyTier.DOUBLE_BLACK,
            rawMaxDifficulty = RawDifficulty.DOUBLE_BLACK,
            legRibbons = emptyList(),
            edgeIdsUsed = listOf(1L, 2L, 3L)
        )
        val altRoute = primaryRoute.copy(
            tradeOff = RouteTradeOff.EASIER,
            steps = listOf(
                makeStep("a0", StepKind.RUN, listOf("piste:alt", "piste:1", "plaza:x"), "Easy Way", RawDifficulty.GREEN),
                makeStep("a1", StepKind.ARRIVE, emptyList(), "Base", RawDifficulty.WALK)
            )
        )

        // 1. RouteFocusKey in Nav scopes forkEntityIds to current..current+2, strips synthetic IDs, deduplicates
        val navKey = computeRouteFocusKey(
            styleGeneration = 3,
            lightingMode = MapLightingMode.AERIAL,
            gradingSystem = GradingSystem.NA,
            showDifficultyOnRoute = true,
            dimOffRouteTrails = true,
            isRoutePreview = false,
            candidateRoutes = listOf(primaryRoute),
            selectedRouteIndex = 0,
            activeStepIndex = 0
        )
        assertEquals(setOf("piste:1", "lift:10", "piste:2"), navKey.activeEntityIds)
        assertEquals(setOf("piste:fork0", "piste:fork1"), navKey.forkEntityIds)
        assertFalse("Step 3 fork beyond current+2 must be excluded", "piste:fork3" in navKey.forkEntityIds)
        assertFalse("Synthetic walk:* must be stripped", "walk:ignored" in navKey.forkEntityIds)
        assertFalse("Active entity must not duplicate into forkEntityIds", "piste:2" in navKey.forkEntityIds)
        assertTrue(navKey.altEntityIds.isEmpty())

        // 2. RouteFocusKey in RoutePreview clears forkEntityIds and isolates altEntityIds
        val previewKey = computeRouteFocusKey(
            styleGeneration = 3,
            lightingMode = MapLightingMode.DAYLIGHT,
            gradingSystem = GradingSystem.NA,
            showDifficultyOnRoute = true,
            dimOffRouteTrails = true,
            isRoutePreview = true,
            candidateRoutes = listOf(primaryRoute, altRoute),
            selectedRouteIndex = 0,
            activeStepIndex = 0
        )
        assertTrue(previewKey.forkEntityIds.isEmpty())
        assertEquals(setOf("piste:alt"), previewKey.altEntityIds)

        // 3. Rich active-route features emit spine, segment, and coalesced route_label_line with step_priority
        val feats = buildActiveRouteFeatures(primaryRoute, GradingSystem.NA, activeStepIndex = 2)
        val spines = feats.filter { it.getStringProperty("feature_role") == "spine" }
        val segments = feats.filter { it.getStringProperty("feature_role") == "segment" }
        val labels = feats.filter { it.getStringProperty("feature_role") == "route_label_line" }

        assertEquals(listOf("ski", "lift", "ski"), spines.map { it.getStringProperty("leg_kind") })
        assertEquals(listOf("blue", "lift", "double_black"), segments.map { it.getStringProperty("difficulty") })
        assertEquals(3, labels.size) // Two Broadway steps coalesced into 1 label line
        assertEquals("Broadway", labels[0].getStringProperty("label"))
        assertEquals("PANORAMA EXPRESS", labels[1].getStringProperty("label"))
        assertEquals("Cornice Bowl", labels[2].getStringProperty("label"))
        // Step 2 (current) priority 0.0 < Step 3 (upcoming) priority 1.0 < passed Step 0/1 priority >= 100.0
        assertEquals(0.0, labels[1].getNumberProperty("step_priority").toDouble(), 1e-6)
        assertEquals(1.0, labels[2].getNumberProperty("step_priority").toDouble(), 1e-6)
        assertTrue(labels[0].getNumberProperty("step_priority").toDouble() >= 100.0)
    }

    @Test
    fun mapLibreOkHttpClientAttachesTilePolicyUserAgentHeader() {
        val client = buildMapLibreOkHttpClient()
        assertTrue(client.interceptors.isNotEmpty())
        val server = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        val receivedHeaders = mutableListOf<String>()
        val serverThread = Thread {
            server.use { ss ->
                ss.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        receivedHeaders += line
                    }
                    sock.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    sock.getOutputStream().flush()
                }
            }
        }
        serverThread.start()
        val req = okhttp3.Request.Builder()
            .url("http://127.0.0.1:${server.localPort}/tiles/10/173/396.pbf")
            .build()
        client.newCall(req).execute().use { resp ->
            assertEquals(200, resp.code)
        }
        serverThread.join(3000L)
        val uaLine = receivedHeaders.firstOrNull { it.startsWith("User-Agent:", ignoreCase = true) }
        assertNotNull("Expected User-Agent header in HTTP request: $receivedHeaders", uaLine)
        assertEquals(MALAMUTE_TILE_USER_AGENT, uaLine!!.substringAfter(":").trim())
    }

    @Test
    fun resolveEffectiveMinZoomUnlocksZoom5OnlyWhenWorldBasemapActiveOutsideRoutePreview() {
        assertEquals(5.0, resolveEffectiveMinZoom(8.5, worldBasemapEnabled = true, MapLightingMode.DAYLIGHT, isRoutePreview = false), 1e-6)
        assertEquals(5.0, resolveEffectiveMinZoom(8.5, worldBasemapEnabled = true, MapLightingMode.FLAT_LIGHT, isRoutePreview = false), 1e-6)
        assertEquals(8.5, resolveEffectiveMinZoom(8.5, worldBasemapEnabled = true, MapLightingMode.AERIAL, isRoutePreview = false), 1e-6)
        assertEquals(8.5, resolveEffectiveMinZoom(8.5, worldBasemapEnabled = false, MapLightingMode.DAYLIGHT, isRoutePreview = false), 1e-6)
        assertEquals(10.05, resolveEffectiveMinZoom(10.05, worldBasemapEnabled = false, MapLightingMode.DAYLIGHT, isRoutePreview = false), 1e-6)

        // RoutePreview strictly preserves >= 8.5 / >= 10.05 clamping even when world basemap is enabled
        assertEquals(8.5, resolveEffectiveMinZoom(8.5, worldBasemapEnabled = true, MapLightingMode.DAYLIGHT, isRoutePreview = true), 1e-6)
        assertEquals(10.05, resolveEffectiveMinZoom(10.05, worldBasemapEnabled = true, MapLightingMode.DAYLIGHT, isRoutePreview = true), 1e-6)
    }

    @Test
    fun emptyPackStyleJsonIsPlaceholderFreeAndMatchesThemeBackgrounds() {
        val expectedColors = mapOf(
            MapLightingMode.DAYLIGHT to "#F2F5F7",
            MapLightingMode.AERIAL to "#121922",
            MapLightingMode.FLAT_LIGHT to "#10151C"
        )
        for ((mode, expectedBg) in expectedColors) {
            val raw = emptyPackStyleJson(mode)
            assertFalse(raw.contains("__DEM_MBTILES__"))
            assertFalse(raw.contains("__VECTOR_MBTILES__"))
            assertFalse(raw.contains("__PACK_DIR__"))
            val doc = Json.parseToJsonElement(raw).jsonObject
            assertEquals(8, doc["version"]!!.jsonPrimitive.content.toInt())
            assertEquals("asset://glyphs/{fontstack}/{range}.pbf", doc["glyphs"]!!.jsonPrimitive.content)
            assertEquals(0, doc["sources"]!!.jsonObject.size)
            val layers = doc["layers"]!!.jsonArray
            assertEquals(1, layers.size)
            val bgLayer = layers[0].jsonObject
            assertEquals("background", bgLayer["id"]!!.jsonPrimitive.content)
            assertEquals("background", bgLayer["type"]!!.jsonPrimitive.content)
            assertEquals(expectedBg, bgLayer["paint"]!!.jsonObject["background-color"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun visualPuckUsesUnsnappedRawGpsAndIsFlatOrCatwalkTrustsSqliteFlag() {
        val rawTrip = uniffi.ferrostar.UserLocation(
            coordinates = uniffi.ferrostar.GeographicCoordinate(37.6410, -119.0310),
            horizontalAccuracy = 6.0,
            courseOverGround = uniffi.ferrostar.CourseOverGround(123u, 5u),
            timestamp = java.time.Instant.now(),
            speed = null
        )
        val snappedTrip = uniffi.ferrostar.UserLocation(
            coordinates = uniffi.ferrostar.GeographicCoordinate(37.6400, -119.0300),
            horizontalAccuracy = 5.0,
            courseOverGround = uniffi.ferrostar.CourseOverGround(245u, 5u),
            timestamp = java.time.Instant.now(),
            speed = null
        )
        val androidRaw = android.location.Location("gps").apply {
            latitude = 37.6420
            longitude = -119.0320
            bearing = 88.0f
        }

        // 1. Raw trip location & bearing win over snapped trip location
        val (pt1, brg1) = com.malamute.ski.nav.resolveVisualUserLocationAndBearing(rawTrip, snappedTrip, androidRaw)
        assertEquals(37.6410, pt1.lat, 1e-6)
        assertEquals(-119.0310, pt1.lon, 1e-6)
        assertEquals(123.0, brg1!!, 1e-6)

        // 2. When raw trip has no bearing, falls back to latestRawAndroidLocation before snapped bearing
        val rawNoBearing = rawTrip.copy(courseOverGround = null)
        val (pt2, brg2) = com.malamute.ski.nav.resolveVisualUserLocationAndBearing(rawNoBearing, snappedTrip, androidRaw)
        assertEquals(37.6410, pt2.lat, 1e-6)
        assertEquals(88.0, brg2!!, 1e-6)

        // 3. When neither raw source has bearing, falls back to snapped bearing while keeping raw GeoPoint
        val (pt3, brg3) = com.malamute.ski.nav.resolveVisualUserLocationAndBearing(rawNoBearing, snappedTrip, null)
        assertEquals(37.6410, pt3.lat, 1e-6)
        assertEquals(245.0, brg3!!, 1e-6)

        // 4. Null raw trip falls back to latestRawAndroidLocation
        val (pt4, brg4) = com.malamute.ski.nav.resolveVisualUserLocationAndBearing(null, snappedTrip, androidRaw)
        assertEquals(37.6420, pt4.lat, 1e-6)
        assertEquals(-119.0320, pt4.lon, 1e-6)
        assertEquals(88.0, brg4!!, 1e-6)

        // 5. GraphEdge.isFlatOrCatwalk trusts SQLite isCatwalk without re-flagging 20-50m flat lips
        val flatLipEdge = GraphEdge(
            edgeId = 1L, fromNode = 1L, toNode = 2L, fromIndex = 0, toIndex = 1,
            logicalEntityId = "piste:lip", edgeKind = EdgeKind.RUN, name = "Steep Run",
            pisteRef = "", difficulty = RawDifficulty.BLACK, baseDurationS = 4.0,
            lengthM = 35.0, eleDeltaM = -0.35, avgGrade = -0.01,
            isCatwalk = false, isSurfaceLift = false, allowDownload = false,
            coords = listOf(GeoPoint(37.64, -119.03), GeoPoint(37.6403, -119.03))
        )
        assertFalse(flatLipEdge.isFlatOrCatwalk)
        assertTrue(flatLipEdge.copy(isCatwalk = true).isFlatOrCatwalk)
    }

    @Test
    fun detourCandidateSelectionExploreFocalPointAndCanDetourGuardsBehaveCorrectly() {
        val candLift = DetourCandidate(listOf("lift:1"), "lift:1", "Chair 1", RawDifficulty.LIFT, isLift = true)
        val candRunA = DetourCandidate(listOf("piste:a"), "piste:a", "Run A", RawDifficulty.BLUE, isLift = false)
        val candRunB = DetourCandidate(listOf("piste:b"), "piste:b", "Run B", RawDifficulty.BLUE, isLift = false)

        // 1. LIFT ignores itself & avoids first downstream closable trail
        val liftPlan = selectDetourCandidates(StepKind.LIFT, candLift, listOf(candRunA, candRunB))
        assertEquals(DetourCandidatePlan.Candidates(listOf(candRunA, candRunB)), liftPlan)

        // 2. LIFT with no downstream closable trail returns clear hint without mutating
        val liftEmptyPlan = selectDetourCandidates(StepKind.LIFT, candLift, emptyList())
        assertEquals(DetourCandidatePlan.NoCandidate("No avoidable trail ahead after lift"), liftEmptyPlan)

        // 3. RUN puts current step first and deduplicates downstream repeats of same run
        val runPlan = selectDetourCandidates(StepKind.RUN, candRunA, listOf(candRunA, candRunB))
        assertEquals(DetourCandidatePlan.Candidates(listOf(candRunA, candRunB)), runPlan)

        // 4. WALK forward-scans downstream steps; ARRIVE disables
        val walkPlan = selectDetourCandidates(StepKind.WALK, null, listOf(candRunB))
        assertEquals(DetourCandidatePlan.Candidates(listOf(candRunB)), walkPlan)
        assertEquals(DetourCandidatePlan.Disabled, selectDetourCandidates(StepKind.ARRIVE, null, listOf(candRunA)))

        // 5. canDetourFromSnapshot guards ARRIVE and WALK-only remaining route
        fun makeStep(id: String, kind: StepKind, entityId: String) = SkiRouteStep(
            stepId = id,
            kind = kind,
            logicalEntityIds = listOf(entityId),
            primaryEntityId = entityId,
            name = id,
            pisteRef = "",
            difficulty = RawDifficulty.BLUE,
            distanceMeters = 50.0,
            durationSeconds = 10.0,
            eleDeltaMeters = -10.0,
            geometry = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.001)),
            annotationsPerVertex = listOf(id, id),
            maneuver = SkiManeuver(SkiManeuverType.CONTINUE, SkiManeuverModifier.STRAIGHT, 0.0, 0.0, 0.0, null, null, false)
        )
        fun makeMeta(step: SkiRouteStep) = SkiStepMeta(
            stepId = step.stepId,
            routeUuid = "r1",
            kind = step.kind,
            primaryEntityId = step.primaryEntityId,
            logicalEntityIds = step.logicalEntityIds,
            name = step.name,
            pisteRef = "",
            difficulty = step.difficulty,
            distanceMeters = step.distanceMeters,
            durationSeconds = step.durationSeconds,
            eleDeltaMeters = step.eleDeltaMeters,
            maneuver = step.maneuver
        )
        val walkOnlyStep = makeStep("w1", StepKind.WALK, "walk:1")
        val arriveStep = makeStep("arr", StepKind.ARRIVE, "")
        val runStep = makeStep("run1", StepKind.RUN, "piste:1")
        val liftStep = makeStep("lift1", StepKind.LIFT, "lift:1")
        val walkArriveRoute = SkiRoute(
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Base",
            steps = listOf(walkOnlyStep, arriveStep),
            geometry = walkOnlyStep.geometry,
            canonicalEntitySignature = emptyList(),
            totalDurationSeconds = 10.0,
            totalDistanceMeters = 50.0,
            verticalDropMeters = 0.0,
            liftCount = 0,
            maxDifficulty = DifficultyTier.GREEN,
            rawMaxDifficulty = RawDifficulty.WALK,
            legRibbons = emptyList(),
            edgeIdsUsed = emptyList()
        )
        assertFalse(
            canDetourFromSnapshot(
                ActiveNavUiSnapshot(
                    isNavigating = true,
                    activeSkiRoute = walkArriveRoute,
                    currentStepMeta = makeMeta(walkOnlyStep),
                    nextStepMeta = makeMeta(arriveStep)
                )
            )
        )
        assertFalse(
            canDetourFromSnapshot(
                ActiveNavUiSnapshot(
                    isComplete = true,
                    activeSkiRoute = walkArriveRoute,
                    currentStepMeta = makeMeta(arriveStep)
                )
            )
        )
        assertTrue(
            canDetourFromSnapshot(
                ActiveNavUiSnapshot(
                    isNavigating = true,
                    activeSkiRoute = walkArriveRoute.copy(steps = listOf(walkOnlyStep, runStep, arriveStep)),
                    currentStepMeta = makeMeta(walkOnlyStep),
                    nextStepMeta = makeMeta(runStep)
                )
            )
        )
        // Terminal LIFT -> ARRIVE and LIFT -> WALK -> ARRIVE disable DETOUR; LIFT -> RUN -> ARRIVE enables it
        assertFalse(
            canDetourFromSnapshot(
                ActiveNavUiSnapshot(
                    isNavigating = true,
                    activeSkiRoute = walkArriveRoute.copy(steps = listOf(liftStep, arriveStep)),
                    currentStepMeta = makeMeta(liftStep),
                    nextStepMeta = makeMeta(arriveStep)
                )
            )
        )
        assertFalse(
            canDetourFromSnapshot(
                ActiveNavUiSnapshot(
                    isNavigating = true,
                    activeSkiRoute = walkArriveRoute.copy(steps = listOf(liftStep, walkOnlyStep, arriveStep)),
                    currentStepMeta = makeMeta(liftStep),
                    nextStepMeta = makeMeta(walkOnlyStep)
                )
            )
        )
        assertTrue(
            canDetourFromSnapshot(
                ActiveNavUiSnapshot(
                    isNavigating = true,
                    activeSkiRoute = walkArriveRoute.copy(steps = listOf(liftStep, runStep, arriveStep)),
                    currentStepMeta = makeMeta(liftStep),
                    nextStepMeta = makeMeta(runStep)
                )
            )
        )
        assertFalse(
            canDetourFromSnapshot(
                ActiveNavUiSnapshot(
                    isNavigating = true,
                    activeSkiRoute = null,
                    currentStepMeta = makeMeta(liftStep),
                    nextStepMeta = makeMeta(arriveStep)
                )
            )
        )
        assertTrue(
            canDetourFromSnapshot(
                ActiveNavUiSnapshot(
                    isNavigating = true,
                    activeSkiRoute = null,
                    currentStepMeta = makeMeta(liftStep),
                    nextStepMeta = makeMeta(runStep)
                )
            )
        )

        // 6. Explore visual focal point matches padded viewport center
        val pad = MapCameraPaddingPx(left = 20, top = 300, right = 60, bottom = 180)
        val (cx, cy) = computeExploreVisualFocalPointPx(viewW = 1080, viewH = 2424, pad = pad)
        assertEquals((1080 + 20 - 60) / 2f, cx, 0.01f)
        assertEquals((2424 + 300 - 180) / 2f, cy, 0.01f)
    }

    @Test
    fun riderProfilePersistsAvoidMogulsGladesAndSupportsPresets() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rawPrefs = context.getSharedPreferences("malamute_settings_prefs", Context.MODE_PRIVATE)
        rawPrefs.edit().clear().commit()
        val store = MalamutePreferencesStore(context)

        val defaultProfile = store.loadRiderProfile()
        assertFalse(defaultProfile.avoidMoguls)
        assertFalse(defaultProfile.avoidGlades)
        assertTrue(defaultProfile.matchesPreset(com.malamute.ski.routing.RiderType.SKIER))
        assertFalse(defaultProfile.matchesPreset(com.malamute.ski.routing.RiderType.SNOWBOARDER))

        val boardPreset = defaultProfile.applyPreset(com.malamute.ski.routing.RiderType.SNOWBOARDER)
        assertEquals(com.malamute.ski.routing.RiderType.SNOWBOARDER, boardPreset.riderType)
        assertTrue(boardPreset.avoidCatwalks)
        assertTrue(boardPreset.avoidSurfaceLifts)
        assertTrue(boardPreset.matchesPreset(com.malamute.ski.routing.RiderType.SNOWBOARDER))

        val customized = boardPreset.copy(avoidMoguls = true, avoidGlades = true, avoidCatwalks = false)
        assertFalse(customized.matchesPreset(com.malamute.ski.routing.RiderType.SNOWBOARDER))
        store.saveRiderProfile(customized)

        val reloaded = store.loadRiderProfile()
        assertEquals(com.malamute.ski.routing.RiderType.SNOWBOARDER, reloaded.riderType)
        assertFalse(reloaded.avoidCatwalks)
        assertTrue(reloaded.avoidSurfaceLifts)
        assertTrue(reloaded.avoidMoguls)
        assertTrue(reloaded.avoidGlades)

        val backToSki = reloaded.applyPreset(com.malamute.ski.routing.RiderType.SKIER)
        assertEquals(com.malamute.ski.routing.RiderType.SKIER, backToSki.riderType)
        assertFalse(backToSki.avoidCatwalks)
        assertFalse(backToSki.avoidSurfaceLifts)
        assertTrue(backToSki.avoidMoguls) // applyPreset preserves avoidMoguls/avoidGlades
        assertTrue(backToSki.avoidGlades)
        assertTrue(backToSki.isCustomisedFromPreset)

        val reset = backToSki.resetToPreset()
        assertFalse(reset.avoidMoguls)
        assertFalse(reset.avoidGlades)
        assertFalse(reset.isCustomisedFromPreset)
        assertFalse(reset.hasActiveRoutingRules)

        // Elevation formatter + POI resolution
        assertEquals("2,628 m", UnitFormatter.formatElevation(2628.2, com.malamute.ski.routing.UnitSystem.METRIC))
        assertEquals("8,622 ft", UnitFormatter.formatElevation(2628.0, com.malamute.ski.routing.UnitSystem.IMPERIAL))

        val nPoi = GraphNode(10L, 37.64, -119.03, 2628.0, NodeKind.POI)
        val nPeakTrail = GraphNode(11L, 37.63, -119.04, 2900.0, NodeKind.PISTE)
        val lodgePoi = SkiPoi(1L, "McCoy Station", "lodge", 37.64, -119.03, 10L)
        val peakPoi = SkiPoi(2L, "Lincoln Peak", "peak", 37.62, -119.05, 11L)
        val poiGraph = SkiGraph(
            PackManifest("poi-test", "POI Test", "h"),
            listOf(nPoi, nPeakTrail),
            emptyList(),
            emptyList(),
            listOf(lodgePoi, peakPoi)
        )
        val tapLodge = com.malamute.ski.map.resolvePoiFromTileOrGraph(
            graph = poiGraph,
            tapLat = 37.64005,
            tapLon = -119.03005,
            featName = "McCoy Station",
            featCategory = "lodge",
            featKind = "lodge",
            featLat = 37.64,
            featLon = -119.03,
            featEleM = 2620.0
        )
        assertNotNull(tapLodge)
        assertEquals("McCoy Station", tapLodge!!.poi.name)
        assertEquals(2628.0, tapLodge.eleM!!, 0.01)

        val tapPeak = com.malamute.ski.map.resolvePoiFromTileOrGraph(
            graph = poiGraph,
            tapLat = 37.62,
            tapLon = -119.05,
            featName = "Lincoln Peak",
            featCategory = "peak",
            featKind = "peak",
            featLat = 37.62,
            featLon = -119.05,
            featEleM = 3067.0
        )
        assertNotNull(tapPeak)
        assertEquals(3067.0, tapPeak!!.eleM!!, 0.01)

        // HIGH-2 regression: named tile peak ("Mount Disney") with unrelated POI 3m away ("Mt. Disney Sundeck")
        // must NOT hijack into the nearby POI and must fall through to synthetic SkiPoi(anchorNodeId = -1L).
        val sundeckPoi = SkiPoi(3L, "Mt. Disney Sundeck", "restaurant", 39.300025, -120.33000, 10L)
        val toiletsPoi = SkiPoi(4L, "Toilets", "toilets", 39.301015, -120.33100, 10L)
        val distantExactLodge = SkiPoi(5L, "Far Lodge", "lodge", 39.302100, -120.33100, 10L) // ~120m north of toiletsPoi
        val sugarGraph = SkiGraph(
            PackManifest("sugar-test", "Sugar Bowl Test", "h"),
            listOf(nPoi, nPeakTrail),
            emptyList(),
            emptyList(),
            listOf(sundeckPoi, toiletsPoi, distantExactLodge)
        )
        val tapMountDisney = com.malamute.ski.map.resolvePoiFromTileOrGraph(
            graph = sugarGraph,
            tapLat = 39.30000,
            tapLon = -120.33000,
            featName = "Mount Disney",
            featCategory = "peak",
            featKind = "peak",
            featLat = 39.30000,
            featLon = -120.33000,
            featEleM = 2424.0
        )
        assertNotNull(tapMountDisney)
        assertEquals("Mount Disney", tapMountDisney!!.poi.name)
        assertEquals(-1L, tapMountDisney.poi.anchorNodeId)
        assertEquals(2424.0, tapMountDisney.eleM!!, 0.01)

        // Exact-name match at ~120m (<= 250m) remains reachable even when unrelated POI sits 2m away
        val tapFarLodge = com.malamute.ski.map.resolvePoiFromTileOrGraph(
            graph = sugarGraph,
            tapLat = 39.30100,
            tapLon = -120.33100,
            featName = "Far Lodge",
            featCategory = "lodge",
            featKind = "lodge",
            featLat = 39.30100,
            featLon = -120.33100,
            featEleM = null
        )
        assertNotNull(tapFarLodge)
        assertEquals("Far Lodge", tapFarLodge!!.poi.name)
        assertEquals(10L, tapFarLodge.poi.anchorNodeId)

        // Nameless tile feature still resolves to closest POI within 45m
        val tapNamelessToilets = com.malamute.ski.map.resolvePoiFromTileOrGraph(
            graph = sugarGraph,
            tapLat = 39.30100,
            tapLon = -120.33100,
            featName = null,
            featCategory = "toilets",
            featKind = "toilets",
            featLat = 39.30100,
            featLon = -120.33100,
            featEleM = null
        )
        assertNotNull(tapNamelessToilets)
        assertEquals("Toilets", tapNamelessToilets!!.poi.name)
    }

    @Test
    fun riderProfileNormalizedSaveLoadApplyPresetAndExplicitOverridesPersist() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rawPrefs = context.getSharedPreferences("malamute_settings_prefs", Context.MODE_PRIVATE)
        val store = MalamutePreferencesStore(context)

        // 1. Clean empty prefs load default normalized RiderProfile without persisting stale keys
        rawPrefs.edit().clear().commit()
        val initial = store.loadRiderProfile()
        assertEquals(com.malamute.ski.routing.RiderType.SKIER, initial.riderType)
        assertEquals(DifficultyTier.BLACK, initial.maxDifficulty)
        assertFalse(initial.avoidCatwalks)
        assertFalse(initial.avoidSurfaceLifts)
        assertFalse(initial.avoidMoguls)
        assertFalse(initial.avoidGlades)
        assertEquals(com.malamute.ski.routing.QueueWaitPreset.NORMAL, initial.queueWaitPreset)
        assertEquals(com.malamute.ski.routing.UnitSystem.METRIC, initial.unitSystem)
        assertTrue(rawPrefs.all.isEmpty())

        // 2. applyPreset(SNOWBOARDER) turns on flats + surface lifts while preserving moguls/glades
        val boardPreset = initial.copy(avoidMoguls = true).applyPreset(com.malamute.ski.routing.RiderType.SNOWBOARDER)
        assertEquals(com.malamute.ski.routing.RiderType.SNOWBOARDER, boardPreset.riderType)
        assertTrue(boardPreset.avoidCatwalks)
        assertTrue(boardPreset.avoidSurfaceLifts)
        assertTrue(boardPreset.avoidMoguls)
        store.saveRiderProfile(boardPreset)
        assertEquals(
            setOf(
                "rider_type",
                "max_difficulty",
                "avoid_catwalks",
                "avoid_surface_lifts",
                "queue_wait",
                "unit_system",
                "avoid_moguls",
                "avoid_glades"
            ),
            rawPrefs.all.keys
        )

        val reloadedBoard = store.loadRiderProfile()
        assertEquals(boardPreset, reloadedBoard)

        // 3. Explicit false overrides on SNOWBOARDER persist verbatim without legacy re-enablement
        val boardCustom = reloadedBoard.copy(
            maxDifficulty = DifficultyTier.DOUBLE_BLACK,
            avoidCatwalks = false,
            avoidSurfaceLifts = false,
            avoidGlades = true,
            queueWaitPreset = com.malamute.ski.routing.QueueWaitPreset.BUSY,
            unitSystem = com.malamute.ski.routing.UnitSystem.IMPERIAL
        )
        store.saveRiderProfile(boardCustom)
        val reloadedCustom = store.loadRiderProfile()
        assertEquals(boardCustom, reloadedCustom)
        assertTrue(reloadedCustom.isCustomisedFromPreset)

        // 4. applyPreset(SKIER) resets flats/surface lifts while keeping explicit mogul/glade toggles
        val backToSkier = reloadedCustom.applyPreset(com.malamute.ski.routing.RiderType.SKIER)
        assertFalse(backToSkier.avoidCatwalks)
        assertFalse(backToSkier.avoidSurfaceLifts)
        assertTrue(backToSkier.avoidMoguls)
        assertTrue(backToSkier.avoidGlades)
        store.saveRiderProfile(backToSkier)
        assertEquals(backToSkier, store.loadRiderProfile())
    }

    @Test
    fun formatRouteCardTitleJoinsCanonicalTradeOffsWithNbspBullets() {
        val baseRoute = SkiRoute(
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Base",
            steps = emptyList(),
            geometry = emptyList(),
            canonicalEntitySignature = listOf("piste:1"),
            totalDurationSeconds = 180.0,
            totalDistanceMeters = 500.0,
            verticalDropMeters = 100.0,
            liftCount = 0,
            maxDifficulty = DifficultyTier.BLUE,
            rawMaxDifficulty = RawDifficulty.BLUE,
            legRibbons = emptyList(),
            edgeIdsUsed = emptyList()
        )

        // Single / empty matchedTradeOffs falls back cleanly to primary tradeOff label
        assertEquals("Fastest", formatRouteCardTitle(baseRoute, com.malamute.ski.routing.RiderType.SKIER))
        assertEquals(
            "Fewest Lifts",
            formatRouteCardTitle(
                baseRoute.copy(tradeOff = RouteTradeOff.FEWEST_LIFTS, matchedTradeOffs = listOf(RouteTradeOff.FEWEST_LIFTS)),
                com.malamute.ski.routing.RiderType.SKIER
            )
        )
        assertEquals(
            "No Flats",
            formatRouteCardTitle(
                baseRoute.copy(tradeOff = RouteTradeOff.FEWEST_LIFTS, matchedTradeOffs = listOf(RouteTradeOff.FEWEST_LIFTS)),
                com.malamute.ski.routing.RiderType.SNOWBOARDER
            )
        )

        // Two matched trade-offs join in canonical RouteTradeOff order with NBSP before bullet & inside multi-word names
        assertEquals(
            "Fastest\u00A0• No\u00A0Flats",
            formatRouteCardTitle(
                baseRoute.copy(matchedTradeOffs = listOf(RouteTradeOff.FEWEST_LIFTS, RouteTradeOff.FASTEST)),
                com.malamute.ski.routing.RiderType.SNOWBOARDER
            )
        )
        assertEquals(
            "Fastest\u00A0• Fewest\u00A0Lifts",
            formatRouteCardTitle(
                baseRoute.copy(matchedTradeOffs = listOf(RouteTradeOff.FASTEST, RouteTradeOff.FEWEST_LIFTS)),
                com.malamute.ski.routing.RiderType.SKIER
            )
        )
        assertEquals(
            "Fastest\u00A0• Easier",
            formatRouteCardTitle(
                baseRoute.copy(matchedTradeOffs = listOf(RouteTradeOff.FASTEST, RouteTradeOff.EASIER)),
                com.malamute.ski.routing.RiderType.SKIER
            )
        )
        assertEquals(
            "Easier\u00A0• No\u00A0Flats",
            formatRouteCardTitle(
                baseRoute.copy(tradeOff = RouteTradeOff.EASIER, matchedTradeOffs = listOf(RouteTradeOff.EASIER, RouteTradeOff.FEWEST_LIFTS)),
                com.malamute.ski.routing.RiderType.SNOWBOARDER
            )
        )

        // Three matched trade-offs collapse to "Best overall"
        assertEquals(
            "Best overall",
            formatRouteCardTitle(
                baseRoute.copy(matchedTradeOffs = listOf(RouteTradeOff.FASTEST, RouteTradeOff.EASIER, RouteTradeOff.FEWEST_LIFTS)),
                com.malamute.ski.routing.RiderType.SNOWBOARDER
            )
        )
    }

    @Test
    fun poiFallbackRespectsStyleZoomVisibilityAndNeverHijacksRenderedTrailsOrPins() {
        val peak = SkiPoi(1L, "Lincoln Peak", "peak", 37.62, -119.05, 1L)
        val lodge = SkiPoi(2L, "Main Lodge", "lodge", 37.65, -119.03, 2L)
        val dining = SkiPoi(3L, "Outpost Cafe", "cafe", 37.64, -119.03, 3L)
        val infoNamed = SkiPoi(4L, "Mid Mountain Info", "information", 37.64, -119.03, 4L)
        val toilets = SkiPoi(5L, "Toilets", "toilets", 37.64, -119.03, 5L)
        val shelter = SkiPoi(6L, "Patrol Shelter", "shelter", 37.64, -119.03, 6L)
        val genericStation = SkiPoi(7L, "Station", "station", 37.64, -119.03, 7L)
        val genericRestaurant = SkiPoi(8L, "Restaurant", "restaurant", 37.64, -119.03, 8L)

        // At z9 (zoomed out): NO POI fallback matches
        for (p in listOf(peak, lodge, dining, infoNamed, toilets, shelter, genericStation, genericRestaurant)) {
            assertFalse("Expected ${p.name} hidden at z9", com.malamute.ski.map.isFallbackPoiVisibleAtZoom(p, 9.0))
        }

        // At z11.0: peaks only
        assertTrue(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(peak, 11.0))
        assertFalse(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(lodge, 11.0))

        // At z11.4..13.7: Tier-1 lodges/chalets match, Tier-2/Tier-3/generic do NOT
        assertTrue(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(lodge, 11.4))
        assertFalse(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(dining, 13.0))
        assertFalse(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(infoNamed, 13.0))
        assertFalse(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(toilets, 13.0))
        assertFalse(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(shelter, 13.0))
        assertFalse(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(genericStation, 13.0))

        // At z13.8..14.7: named Tier-2 dining/info/shelter match; Tier-3 & generic station do NOT
        assertTrue(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(dining, 13.8))
        assertTrue(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(infoNamed, 14.5))
        assertTrue(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(shelter, 14.5))
        assertFalse(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(toilets, 14.5))
        assertFalse(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(genericStation, 14.5))

        // At z14.8+: Tier-3 utility icons (toilets, generic unnamed tier-3 utilities) match; generic station NEVER matches
        assertTrue(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(toilets, 14.8))
        assertTrue(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(toilets, 16.0))
        assertTrue(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(genericRestaurant, 16.0))
        assertFalse(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(genericStation, 16.0))

        // Unrendered fallback POI (hasRenderedPoiHit = false) NEVER beats rendered trail edge even if closer in px
        val poiTarget = com.malamute.ski.map.MapTapTarget.Poi(lodge, 2700.0, lodge.lat, lodge.lon)
        val edgeTarget = com.malamute.ski.map.MapTapTarget.Edge("piste:1", "Broadway", RawDifficulty.BLUE, "", false, lodge.lat, lodge.lon)

        val fallbackPicked = com.malamute.ski.map.pickPreferredMapTapTarget(
            poiCandidate = poiTarget,
            hasRenderedPoiHit = false,
            poiScreenDistPx = 2f,
            edgeCandidate = edgeTarget,
            edgeScreenDistPx = 12f,
            graph = null,
            tapLat = lodge.lat,
            tapLon = lodge.lon
        )
        assertEquals(edgeTarget, fallbackPicked)

        // Rendered POI (hasRenderedPoiHit = true) beats edge when closer in px
        val renderedPicked = com.malamute.ski.map.pickPreferredMapTapTarget(
            poiCandidate = poiTarget,
            hasRenderedPoiHit = true,
            poiScreenDistPx = 2f,
            edgeCandidate = edgeTarget,
            edgeScreenDistPx = 12f,
            graph = null,
            tapLat = lodge.lat,
            tapLon = lodge.lon
        )
        assertEquals(poiTarget, renderedPicked)

        // Unrendered fallback POI loses to Bowl when edgeCandidate == null, while rendered POI beats Bowl
        // and unrendered fallback POI still matches open plazas outside any Bowl
        val bowlAroundLodge = BowlPolygon(
            bowlId = 1L,
            logicalEntityId = "piste:bowl1",
            name = "Summit Bowl",
            difficulty = RawDifficulty.BLACK,
            polygons = listOf(
                PolygonWithHoles(
                    exterior = listOf(
                        GeoPoint(lodge.lat - 0.005, lodge.lon - 0.005),
                        GeoPoint(lodge.lat + 0.005, lodge.lon - 0.005),
                        GeoPoint(lodge.lat + 0.005, lodge.lon + 0.005),
                        GeoPoint(lodge.lat - 0.005, lodge.lon + 0.005),
                        GeoPoint(lodge.lat - 0.005, lodge.lon - 0.005)
                    ),
                    holes = emptyList()
                )
            )
        )
        val bowlGraph = SkiGraph(
            manifest = PackManifest("bowl-tap", "Bowl Tap", "h", listOf(-119.1, 37.6, -119.0, 37.7), GradingSystem.NA, 256, PackStats()),
            nodes = emptyList(),
            edges = emptyList(),
            bowls = listOf(bowlAroundLodge),
            pois = listOf(lodge)
        )
        val unrenderedVsBowl = com.malamute.ski.map.pickPreferredMapTapTarget(
            poiCandidate = poiTarget,
            hasRenderedPoiHit = false,
            poiScreenDistPx = 2f,
            edgeCandidate = null,
            edgeScreenDistPx = Float.MAX_VALUE,
            graph = bowlGraph,
            tapLat = lodge.lat,
            tapLon = lodge.lon
        )
        assertTrue("Unrendered fallback POI must lose to Bowl", unrenderedVsBowl is com.malamute.ski.map.MapTapTarget.Bowl)

        val renderedVsBowl = com.malamute.ski.map.pickPreferredMapTapTarget(
            poiCandidate = poiTarget,
            hasRenderedPoiHit = true,
            poiScreenDistPx = 2f,
            edgeCandidate = null,
            edgeScreenDistPx = Float.MAX_VALUE,
            graph = bowlGraph,
            tapLat = lodge.lat,
            tapLon = lodge.lon
        )
        assertEquals(poiTarget, renderedVsBowl)

        val openPlazaFallback = com.malamute.ski.map.pickPreferredMapTapTarget(
            poiCandidate = poiTarget,
            hasRenderedPoiHit = false,
            poiScreenDistPx = 2f,
            edgeCandidate = null,
            edgeScreenDistPx = Float.MAX_VALUE,
            graph = bowlGraph,
            tapLat = lodge.lat + 0.02,
            tapLon = lodge.lon + 0.02
        )
        assertEquals(poiTarget, openPlazaFallback)

        val nonGenericTier3 = SkiPoi(9L, "Summit Restrooms", "toilets", 37.64, -119.03, 9L, poiTier = 3)
        assertFalse(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(nonGenericTier3, 14.5))
        assertTrue(com.malamute.ski.map.isFallbackPoiVisibleAtZoom(nonGenericTier3, 14.8))

        // Base POI search destination maps to DestinationBadgeMeta.BaseCar
        val baseSearchDest = com.malamute.ski.routing.SearchDestination.Poi(
            id = "base_poi:2",
            poi = lodge,
            title = lodge.name,
            subtitle = "Lodge"
        )
        assertEquals(
            com.malamute.ski.ui.components.DestinationBadgeMeta.BaseCar,
            baseSearchDest.toDestinationBadgeMeta()
        )
        val regularPoiSearchDest = baseSearchDest.copy(id = "poi:2")
        assertEquals(
            com.malamute.ski.ui.components.DestinationBadgeMeta.Poi("lodge"),
            regularPoiSearchDest.toDestinationBadgeMeta()
        )
    }

    @Test
    fun materialSymbolsSymbologyNightBadgesAndMapSpritesMatchSpec() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val density = 2.0f

        // 1. POI 16-category Outlined Material Symbols + ms_home / ms_moguls mapping
        assertEquals(Icons.Outlined.Home, poiIconFor("lodge"))
        assertEquals(Icons.Outlined.Home, poiIconFor("alpine_hut"))
        assertEquals(Icons.Outlined.Home, poiIconFor("chalet"))
        assertEquals(Icons.Outlined.Home, poiIconFor("station"))
        assertEquals(Icons.Outlined.Home, poiIconFor("building"))
        assertEquals(Icons.Outlined.ChangeHistory, poiIconFor("peak"))
        assertEquals(Icons.Outlined.HealthAndSafety, poiIconFor("patrol"))
        assertEquals(Icons.Outlined.MedicalServices, poiIconFor("first_aid"))
        assertEquals(Icons.Outlined.Cabin, poiIconFor("shelter"))
        assertEquals(Icons.Outlined.Restaurant, poiIconFor("restaurant"))
        assertEquals(Icons.Outlined.Restaurant, poiIconFor("fast_food"))
        assertEquals(Icons.Outlined.Restaurant, poiIconFor("food_court"))
        assertEquals(Icons.Outlined.LocalCafe, poiIconFor("cafe"))
        assertEquals(Icons.Outlined.LocalBar, poiIconFor("bar"))
        assertEquals(Icons.Outlined.LocalBar, poiIconFor("pub"))
        assertEquals(Icons.Outlined.ConfirmationNumber, poiIconFor("ticket"))
        assertEquals(Icons.Outlined.Storefront, poiIconFor("rental"))
        assertEquals(Icons.Outlined.School, poiIconFor("ski_school"))
        assertEquals(Icons.Outlined.DirectionsBus, poiIconFor("shuttle"))
        assertEquals(Icons.Outlined.PhotoCamera, poiIconFor("viewpoint"))
        assertEquals(Icons.Outlined.LocalParking, poiIconFor("parking"))
        assertEquals(Icons.Outlined.Info, poiIconFor("information"))
        assertEquals(Icons.Outlined.Wc, poiIconFor("toilets"))
        assertEquals(Icons.Outlined.Place, poiIconFor("unknown_category"))

        // 2. Official Material Symbols gondola_lift, ms_home, and ms_moguls XMLs load cleanly
        val gondolaDrawable = ContextCompat.getDrawable(context, R.drawable.ms_gondola_lift)
        assertNotNull("Expected ms_gondola_lift drawable to resolve", gondolaDrawable)
        val homeDrawable = ContextCompat.getDrawable(context, R.drawable.ms_home)
        assertNotNull("Expected ms_home drawable to resolve", homeDrawable)
        val mogulsDrawable = ContextCompat.getDrawable(context, R.drawable.ms_moguls)
        assertNotNull("Expected ms_moguls drawable to resolve", mogulsDrawable)

        // 2b. All 15 plated POI squircle bitmaps, 3 run-attr glyphs, and 2 bowl patterns render across all 3 lighting modes
        val allCats = listOf(
            "lodge" to 44, "patrol" to 44, "first_aid" to 44,
            "shelter" to 40, "restaurant" to 40, "cafe" to 40, "bar" to 40,
            "ticket" to 40, "rental" to 40, "ski_school" to 40,
            "shuttle" to 40, "viewpoint" to 40, "parking" to 40, "information" to 40,
            "toilets" to 34
        )
        for (mode in MapLightingMode.entries) {
            for ((cat, expectedPx) in allCats) {
                val bmp = drawPlatedPoiBitmap(context, density, cat, mode)
                assertEquals("Unexpected plate size for $cat ($mode)", expectedPx, bmp.width)
                assertEquals(expectedPx, bmp.height)
            }
            val isNight = mode == MapLightingMode.FLAT_LIGHT
            val isAerial = mode == MapLightingMode.AERIAL
            assertEquals(34, drawRunAttrGladeBitmap(density, isNight, isAerial).width)
            assertEquals(34, drawRunAttrMogulBitmap(density, isNight, isAerial).width)
            assertEquals(34, drawRunAttrLitBitmap(density, isNight, isAerial).width)
            assertEquals(72, drawPatternGladeBitmap(density, isNight, isAerial).width)
            assertEquals(64, drawPatternMogulBitmap(density, isNight, isAerial).width)
        }

        // 3. Difficulty & Material Symbols map sprites instantiate with expected dimensions
        val nightGreen = drawDifficultyCircleSprite(density, "#31C274", isNight = true)
        val dayGreen = drawDifficultyCircleSprite(density, "#15844A", isNight = false)
        val nightBlue = drawNaBlueSquareSprite(density, isNight = true)
        val nightRed = drawDifficultyCircleSprite(density, "#F25A5A", isNight = true)
        val nightBlack = drawNaBlackDiamondSprite(density, isNight = true)
        val nightDoubleBlack = drawNaDoubleBlackSprite(density, isNight = true)
        val nightPark = drawParkOvalSprite(density, isNight = true)

        assertEquals(36, nightGreen.width)
        assertEquals(36, nightGreen.height)
        assertEquals(36, dayGreen.width)
        assertEquals(36, nightBlue.width)
        assertEquals(36, nightRed.width)
        assertEquals(36, nightBlack.width)
        assertEquals(48, nightDoubleBlack.width)
        assertEquals(36, nightDoubleBlack.height)
        assertEquals(40, nightPark.width)
        assertEquals(32, nightPark.height)

        for ((night, aerial) in listOf(false to false, true to false, false to true)) {
            val lodgeBmp = drawLodgeMarkerBitmap(density, isNight = night, isAerial = aerial)
            assertEquals(32, lodgeBmp.width)
            assertEquals(32, lodgeBmp.height)

            val peakBmp = drawPeakTriangleBitmap(density, isNight = night, isAerial = aerial)
            assertEquals(30, peakBmp.width)
            assertEquals(30, peakBmp.height)
        }
    }

    @Test
    fun m3ExpressiveShapesAndSegmentedThumbBorderTokensMatchSpec() {
        assertEquals(RoundedCornerShape(4.dp), MalamuteShapes.extraSmall)
        assertEquals(RoundedCornerShape(8.dp), MalamuteShapes.small)
        assertEquals(RoundedCornerShape(16.dp), MalamuteShapes.medium)
        assertEquals(RoundedCornerShape(20.dp), MalamuteShapes.large)
        assertEquals(RoundedCornerShape(28.dp), MalamuteShapes.extraLarge)

        assertEquals(MalamuteColors.LiftSlate, MalamuteColors.SegmentedThumbBorderDay)
        assertEquals(Color(0xFF4A5968), MalamuteColors.SegmentedThumbBorderDay)
        assertEquals(MalamuteColors.RibbonWalkNight, MalamuteColors.SegmentedThumbBorderNight)
        assertEquals(Color(0xFF8FA3B8), MalamuteColors.SegmentedThumbBorderNight)
    }

    @Test
    fun riderRoutingHelperCaptionProducesCompactSingleLineStatuses() {
        val skierDefault = com.malamute.ski.routing.RiderProfile()
        assertEquals("Skier defaults", com.malamute.ski.ui.components.riderRoutingHelperCaption(skierDefault))

        val boardDefault = skierDefault.applyPreset(com.malamute.ski.routing.RiderType.SNOWBOARDER)
        assertEquals("Snowboarder defaults", com.malamute.ski.ui.components.riderRoutingHelperCaption(boardDefault))

        val boardZeroRules = boardDefault.copy(avoidCatwalks = false, avoidSurfaceLifts = false)
        assertEquals("Customised", com.malamute.ski.ui.components.riderRoutingHelperCaption(boardZeroRules))

        val skierOneRule = skierDefault.copy(avoidMoguls = true)
        assertEquals("Customised · 1 rule", com.malamute.ski.ui.components.riderRoutingHelperCaption(skierOneRule))

        val boardThreeRules = boardDefault.copy(avoidMoguls = true)
        assertEquals("Customised · 3 rules", com.malamute.ski.ui.components.riderRoutingHelperCaption(boardThreeRules))
    }
}
