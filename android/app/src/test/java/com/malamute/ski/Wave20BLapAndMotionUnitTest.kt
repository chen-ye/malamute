package com.malamute.ski

import com.malamute.ski.diag.NavDiagEventType
import com.malamute.ski.diag.NavDiagnosticsLogger
import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.EdgeKind
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphEdge
import com.malamute.ski.graph.GraphNode
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.NodeKind
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.nav.CueEvent
import com.malamute.ski.nav.CueSink
import com.malamute.ski.nav.CueType
import com.malamute.ski.nav.GuidedLapCoordinator
import com.malamute.ski.nav.MotionDirectionState
import com.malamute.ski.nav.RiderMotionTracker
import com.malamute.ski.nav.SkiCueScheduler
import com.malamute.ski.nav.SkiLocationSample
import com.malamute.ski.nav.SkiNavigationConfig
import com.malamute.ski.nav.SkiRouteAdapter
import com.malamute.ski.nav.SkiRouteDeviationDetector
import com.malamute.ski.nav.SkiRouteDeviationHandler
import com.malamute.ski.nav.StepAdvanceTrigger
import com.malamute.ski.nav.isLiftLockAllowedForMotion
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.pack.PackManifest
import com.malamute.ski.pack.PackStats
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RouteDestination
import com.malamute.ski.routing.RouteOrigin
import com.malamute.ski.routing.RouteTradeOff
import com.malamute.ski.routing.SkiManeuverType
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.routing.SkiRouter
import com.malamute.ski.routing.StepKind
import com.malamute.ski.routing.VirtualEdgeSplitter
import com.stadiamaps.ferrostar.core.CorrectiveAction
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import uniffi.ferrostar.CourseOverGround
import uniffi.ferrostar.DeviationKind
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.RouteDeviation
import uniffi.ferrostar.Speed
import uniffi.ferrostar.TripProgress
import uniffi.ferrostar.TripState
import uniffi.ferrostar.TripSummary
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointKind
import java.io.File
import java.nio.file.Files
import java.time.Instant
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class Wave20BLapAndMotionUnitTest {

    companion object {
        private lateinit var tempRoot: File
        private lateinit var mammoth: SkiGraph
        private lateinit var palisades: SkiGraph

        private fun locateSkipack(name: String): File {
            val candidates = listOf(
                File("../compiler/build/$name.skipack"),
                File("compiler/build/$name.skipack"),
                File("../../compiler/build/$name.skipack")
            )
            return candidates.firstOrNull { it.exists() }
                ?: error("Could not find $name.skipack")
        }

        private fun loadRealPack(name: String): SkiGraph {
            val dest = File(tempRoot, name)
            locateSkipack(name).inputStream().use { PackExtractor.extractZipToDirectory(it, dest) }
            return SkiGraphStore.load(dest)
        }

        @JvmStatic
        @BeforeClass
        fun setUpClass() {
            tempRoot = Files.createTempDirectory("malamute-w20b-packs").toFile()
            mammoth = loadRealPack("mammoth")
            palisades = loadRealPack("palisades")
        }

        @JvmStatic
        @AfterClass
        fun tearDownClass() {
            tempRoot.deleteRecursively()
        }

        private fun movePoint(origin: GeoPoint, bearingDeg: Double, distM: Double): GeoPoint {
            val r = 6_371_000.0
            val d = distM / r
            val brg = Math.toRadians(bearingDeg)
            val lat1 = Math.toRadians(origin.lat)
            val lon1 = Math.toRadians(origin.lon)
            val lat2 = asin(sin(lat1) * cos(d) + cos(lat1) * sin(d) * cos(brg))
            val lon2 = lon1 + atan2(sin(brg) * sin(d) * cos(lat1), cos(d) - sin(lat1) * sin(lat2))
            return GeoPoint(Math.toDegrees(lat2), Math.toDegrees(lon2))
        }
    }

    @Test
    fun skiGraphIndexesLiftRideEdgesAndMotionTrackerHandlesQueueCurvedDualCrossingDownloadAndMidStation() {
        assertTrue(mammoth.liftRideEdgeIndices.isNotEmpty())
        assertTrue(mammoth.liftRideEdgeIndices.all { mammoth.edges[it].edgeKind == EdgeKind.LIFT_RIDE })
        assertTrue(palisades.liftRideEdgeIndices.isNotEmpty())

        // Build synthetic mountain graph with:
        // 1) Parallel dual lifts (Slow Double @ 2.2 m/s vs Express Quad @ 5.0 m/s, 18m apart)
        // 2) Curved Dogleg Lift (curves 45 deg at mid vertex)
        // 3) Mid-station lift (Lower -> Cabin -> STAY_ON -> Upper)
        // 4) Download-capable lift (reverse LIFT_RIDE allowDownload = true)
        val pBaseSlow = GeoPoint(39.0000, -120.0000)
        val pTopSlow = movePoint(pBaseSlow, bearingDeg = 0.0, distM = 400.0)
        val pBaseFast = movePoint(pBaseSlow, bearingDeg = 90.0, distM = 18.0)
        val pTopFast = movePoint(pBaseFast, bearingDeg = 0.0, distM = 400.0)

        val pCurve0 = GeoPoint(39.0100, -120.0100)
        val pCurve1 = movePoint(pCurve0, bearingDeg = 0.0, distM = 200.0)
        val pCurve2 = movePoint(pCurve1, bearingDeg = 45.0, distM = 200.0)

        val pMidBase = GeoPoint(39.0200, -120.0200)
        val pMidCab = movePoint(pMidBase, bearingDeg = 20.0, distM = 200.0)
        val pMidTop = movePoint(pMidCab, bearingDeg = 20.0, distM = 200.0)

        val nodes = listOf(
            GraphNode(1L, pBaseSlow.lat, pBaseSlow.lon, 2000.0, NodeKind.GROUND_STATION),
            GraphNode(2L, pBaseSlow.lat, pBaseSlow.lon, 2000.0, NodeKind.CABIN_STATION),
            GraphNode(3L, pTopSlow.lat, pTopSlow.lon, 2120.0, NodeKind.CABIN_STATION),
            GraphNode(4L, pTopSlow.lat, pTopSlow.lon, 2120.0, NodeKind.GROUND_STATION),
            GraphNode(5L, pBaseFast.lat, pBaseFast.lon, 2000.0, NodeKind.GROUND_STATION),
            GraphNode(6L, pBaseFast.lat, pBaseFast.lon, 2000.0, NodeKind.CABIN_STATION),
            GraphNode(7L, pTopFast.lat, pTopFast.lon, 2120.0, NodeKind.CABIN_STATION),
            GraphNode(8L, pTopFast.lat, pTopFast.lon, 2120.0, NodeKind.GROUND_STATION),
            GraphNode(9L, pCurve0.lat, pCurve0.lon, 2000.0, NodeKind.CABIN_STATION),
            GraphNode(10L, pCurve2.lat, pCurve2.lon, 2120.0, NodeKind.CABIN_STATION),
            GraphNode(11L, pMidBase.lat, pMidBase.lon, 2000.0, NodeKind.CABIN_STATION),
            GraphNode(12L, pMidCab.lat, pMidCab.lon, 2060.0, NodeKind.CABIN_STATION),
            GraphNode(13L, pMidCab.lat, pMidCab.lon, 2060.0, NodeKind.CABIN_STATION),
            GraphNode(14L, pMidTop.lat, pMidTop.lon, 2120.0, NodeKind.CABIN_STATION)
        )
        val edges = listOf(
            GraphEdge(101L, 1L, 2L, 0, 1, "lift:slow", EdgeKind.LIFT_BOARD, "Slow Double", "", RawDifficulty.LIFT, 30.0, 1.0, 0.0, 0.0, false, false, false, listOf(pBaseSlow, pBaseSlow)),
            GraphEdge(102L, 2L, 3L, 1, 2, "lift:slow", EdgeKind.LIFT_RIDE, "Slow Double", "", RawDifficulty.LIFT, 181.8, 400.0, 120.0, 0.30, false, false, false, listOf(pBaseSlow, pTopSlow)),
            GraphEdge(103L, 5L, 6L, 4, 5, "lift:fast", EdgeKind.LIFT_BOARD, "Fast Express", "", RawDifficulty.LIFT, 30.0, 1.0, 0.0, 0.0, false, false, false, listOf(pBaseFast, pBaseFast)),
            GraphEdge(104L, 6L, 7L, 5, 6, "lift:fast", EdgeKind.LIFT_RIDE, "Fast Express", "", RawDifficulty.LIFT, 80.0, 400.0, 120.0, 0.30, false, false, true, listOf(pBaseFast, pTopFast)),
            GraphEdge(105L, 7L, 6L, 6, 5, "lift:fast", EdgeKind.LIFT_RIDE, "Fast Express", "", RawDifficulty.LIFT, 80.0, 400.0, -120.0, -0.30, false, false, true, listOf(pTopFast, pBaseFast)),
            GraphEdge(106L, 9L, 10L, 8, 9, "lift:curved", EdgeKind.LIFT_RIDE, "Curved Lift", "", RawDifficulty.LIFT, 100.0, 400.0, 120.0, 0.30, false, false, false, listOf(pCurve0, pCurve1, pCurve2)),
            GraphEdge(107L, 11L, 12L, 10, 11, "lift:mid", EdgeKind.LIFT_RIDE, "Mid Gondola", "", RawDifficulty.LIFT, 40.0, 200.0, 60.0, 0.30, false, false, false, listOf(pMidBase, pMidCab)),
            GraphEdge(108L, 12L, 13L, 11, 12, "lift_stay:mid", EdgeKind.LIFT_STAY_ON, "Mid-Station", "", RawDifficulty.LIFT, 5.0, 1.0, 0.0, 0.0, false, false, false, listOf(pMidCab, pMidCab)),
            GraphEdge(109L, 13L, 14L, 12, 13, "lift:mid_upper", EdgeKind.LIFT_RIDE, "Mid Gondola", "", RawDifficulty.LIFT, 40.0, 200.0, 60.0, 0.30, false, false, false, listOf(pMidCab, pMidTop))
        )
        val graph = SkiGraph(
            PackManifest("motion", "Motion", "h", listOf(-120.1, 38.9, -119.9, 39.1), GradingSystem.NA, 256, PackStats()),
            nodes, edges, emptyList(), emptyList()
        )

        var simEle = 2000.0
        val tracker = RiderMotionTracker(elevationProvider = { _, _ -> simEle })

        // 1. Stationary queue jitter (<12m and <1.0 m/s) -> INDETERMINATE & bearingDeg=null
        for (sec in 0..8) {
            val jitterPt = movePoint(pBaseFast, bearingDeg = (sec * 90.0) % 360.0, distM = 2.0)
            simEle = 2000.0
            val snap = tracker.onLocationSample(
                SkiLocationSample(jitterPt.lat, jitterPt.lon, speedMps = 0.4f, bearingDeg = 45f, horizontalAccuracyM = 6f, timeMs = sec * 1000L),
                graph = graph
            )
            assertEquals(MotionDirectionState.INDETERMINATE, snap.directionState)
            assertNull("Stationary queue jitter must suppress bearingDeg", snap.bearingDeg)
            assertNull(snap.matchedLift)
        }
        val queueOrigin = tracker.resolveRouteOrigin(graph) as RouteOrigin.SurfacePoint
        assertNull(queueOrigin.bearingDeg)
        assertFalse(queueOrigin.isActiveDescent)

        // 2. Parallel dual lifts: 8m east of Slow Double / 10m west of Fast Express at 5.0 m/s uphill -> matches Fast Express!
        tracker.reset()
        val dualCorridorStart = movePoint(pBaseSlow, bearingDeg = 90.0, distM = 11.0) // 11m from Slow, 7m from Fast
        for (sec in 0..8) {
            val pt = movePoint(dualCorridorStart, bearingDeg = 0.0, distM = sec * 5.0)
            simEle = 2000.0 + sec * 1.5 // uphill +12m
            tracker.onLocationSample(
                SkiLocationSample(pt.lat, pt.lon, speedMps = 5.0f, horizontalAccuracyM = 6f, timeMs = 20_000L + sec * 1000L),
                graph = graph
            )
        }
        val dualOrigin = tracker.resolveRouteOrigin(graph)
        assertTrue("Expected MidLift on parallel dual lift", dualOrigin is RouteOrigin.MidLift)
        assertEquals("lift:fast", (dualOrigin as RouteOrigin.MidLift).liftEntityId)
        assertEquals(104L, dualOrigin.rideEdgeId)

        // 3. Crossing run (45-60 deg across Fast Express, downhill deltaZ) -> rejected from lift match, SurfacePoint(isActiveDescent=true)
        tracker.reset()
        val crossStart = movePoint(pBaseFast, bearingDeg = 0.0, distM = 200.0)
        for (sec in 0..8) {
            val pt = movePoint(crossStart, bearingDeg = 120.0, distM = sec * 6.0)
            simEle = 2060.0 - sec * 2.0 // downhill
            tracker.onLocationSample(
                SkiLocationSample(pt.lat, pt.lon, speedMps = 6.0f, horizontalAccuracyM = 5f, timeMs = 40_000L + sec * 1000L),
                graph = graph
            )
        }
        val crossSnap = tracker.snapshot(graph)
        assertNull("Crossing downhill run must NOT match chairlift", crossSnap.matchedLift)
        assertTrue(crossSnap.isActiveDescent)
        assertTrue(tracker.resolveRouteOrigin(graph) is RouteOrigin.SurfacePoint)

        // 4. Curved dogleg lift: rider moves up upper 45 deg segment -> local tangent aligns cleanly!
        tracker.reset()
        for (sec in 0..8) {
            val pt = movePoint(pCurve1, bearingDeg = 45.0, distM = 30.0 + sec * 4.0)
            simEle = 2065.0 + sec * 1.2
            tracker.onLocationSample(
                SkiLocationSample(pt.lat, pt.lon, speedMps = 4.0f, horizontalAccuracyM = 5f, timeMs = 60_000L + sec * 1000L),
                graph = graph
            )
        }
        val curveOrigin = tracker.resolveRouteOrigin(graph)
        assertTrue("Curved upper segment must match lift:curved", curveOrigin is RouteOrigin.MidLift)
        assertEquals("lift:curved", (curveOrigin as RouteOrigin.MidLift).liftEntityId)

        // 5. Download-capable reverse lift (allowDownload=true, heading south 180 deg, deltaZ < 0) matches edge 105!
        tracker.reset()
        for (sec in 0..8) {
            val pt = movePoint(pTopFast, bearingDeg = 180.0, distM = 40.0 + sec * 5.0)
            simEle = 2110.0 - sec * 1.5
            tracker.onLocationSample(
                SkiLocationSample(pt.lat, pt.lon, speedMps = 5.0f, horizontalAccuracyM = 5f, timeMs = 80_000L + sec * 1000L),
                graph = graph
            )
        }
        val downloadOrigin = tracker.resolveRouteOrigin(graph)
        assertTrue("allowDownload reverse edge must match download ride", downloadOrigin is RouteOrigin.MidLift)
        assertEquals(105L, (downloadOrigin as RouteOrigin.MidLift).rideEdgeId)

        // 6. Mid-station sticky rideEdgeId up to 35s + prompt summit exit when skiing away downhill!
        tracker.reset()
        for (sec in 0..8) {
            val pt = movePoint(pMidBase, bearingDeg = 20.0, distM = 140.0 + sec * 5.0)
            simEle = 2042.0 + sec * 1.5
            tracker.onLocationSample(
                SkiLocationSample(pt.lat, pt.lon, speedMps = 5.0f, horizontalAccuracyM = 5f, timeMs = 100_000L + sec * 1000L),
                graph = graph
            )
        }
        val beforeMidPause = tracker.snapshot(graph).matchedLift
        assertNotNull(beforeMidPause)
        assertEquals(107L, beforeMidPause!!.rideEdgeId)
        assertTrue(beforeMidPause.linkedLiftEntityIds.containsAll(listOf("lift:mid", "lift:mid_upper")))

        // Pause for 20s inside mid-station (< 35s sticky limit) -> still matched via sticky!
        for (sec in 1..20) {
            val pt = movePoint(pMidCab, bearingDeg = 20.0, distM = (sec % 2) * 0.5)
            simEle = 2060.0
            tracker.onLocationSample(
                SkiLocationSample(pt.lat, pt.lon, speedMps = 0.1f, horizontalAccuracyM = 5f, timeMs = 108_000L + sec * 1000L),
                graph = graph
            )
        }
        val stickyMid = tracker.snapshot(graph).matchedLift
        assertNotNull("rideEdgeId must remain sticky up to 35s at mid-station", stickyMid)
        assertTrue(stickyMid!!.isStickyFallback)

        // Wait past 35s timeout after window settles (> 10s settle + 35s timeout = 50s total) -> sticky expires cleanly
        for (sec in 21..50) {
            val pt = movePoint(pMidCab, bearingDeg = 20.0, distM = (sec % 2) * 0.5)
            simEle = 2060.0
            tracker.onLocationSample(
                SkiLocationSample(pt.lat, pt.lon, speedMps = 0.1f, horizontalAccuracyM = 5f, timeMs = 108_000L + sec * 1000L),
                graph = graph
            )
        }
        assertNull("Sticky rideEdgeId must expire after >35s", tracker.snapshot(graph).matchedLift)

        // Now ride upper leg to summit and immediately turn downhill & ski out -> prompt summit exit!
        tracker.reset()
        for (sec in 0..8) {
            val pt = movePoint(pMidCab, bearingDeg = 20.0, distM = 140.0 + sec * 5.0)
            simEle = 2100.0 + sec * 1.5
            tracker.onLocationSample(
                SkiLocationSample(pt.lat, pt.lon, speedMps = 5.0f, horizontalAccuracyM = 5f, timeMs = 200_000L + sec * 1000L),
                graph = graph
            )
        }
        assertNotNull(tracker.snapshot(graph).matchedLift)
        // Ski away downhill 200 deg at 6 m/s for 3 ticks (18m) -> immediate exit!
        for (sec in 1..10) {
            val pt = movePoint(pMidTop, bearingDeg = 200.0, distM = sec * 6.0)
            simEle = 2120.0 - sec * 2.0
            tracker.onLocationSample(
                SkiLocationSample(pt.lat, pt.lon, speedMps = 6.0f, horizontalAccuracyM = 5f, timeMs = 208_000L + sec * 1000L),
                graph = graph
            )
        }
        val exited = tracker.snapshot(graph)
        assertNull("Summit downhill exit must release lift match promptly", exited.matchedLift)
        assertTrue(exited.isActiveDescent)
    }

    @Test
    fun deviationDetectorAndHandlerRejectFalseLiftLockWhenSkiingDownhillUnderLiftAndAdvanceAtSummit(): Unit = runBlocking {
        val graph = buildLapMountainGraph()
        val res = SkiRouter.route(
            graph,
            RouteOrigin.GraphNodeOrigin(1L),
            RouteDestination.LiftLapTarget("lift:loop", "Summit Six"),
            RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        )
        assertTrue(res.routes.isNotEmpty())
        val route = res.routes.first()
        val adapter = SkiRouteAdapter()
        val adapted = adapter.toFerrostarRoute(route)

        var simEle = 2300.0
        val tracker = RiderMotionTracker(elevationProvider = { _, _ -> simEle })
        val detector = SkiRouteDeviationDetector(
            stepMetaLookup = { adapter.metaForStepId(it) },
            bowlLookup = { null },
            config = SkiNavigationConfig(),
            motionSnapshotProvider = { tracker.snapshot(graph) }
        )
        val handler = SkiRouteDeviationHandler(
            stepMetaLookup = { adapter.metaForStepId(it) },
            isLiftLockAllowed = { meta ->
                val snap = tracker.snapshot(graph)
                val liftGeom = route.steps.firstOrNull { it.stepId == meta.stepId }?.geometry
                isLiftLockAllowedForMotion(meta, snap, liftGeom)
            }
        )

        val liftStep = adapted.ferrostarRoute.steps.first {
            adapter.metaForStep(it)?.kind == StepKind.LIFT
        }
        val liftStepIdx = adapted.ferrostarRoute.steps.indexOf(liftStep)
        val remainingFromLift = adapted.ferrostarRoute.steps.drop(liftStepIdx)
        val liftStart = GeoPoint(liftStep.geometry.first().lat, liftStep.geometry.first().lng)
        val liftEnd = GeoPoint(liftStep.geometry.last().lat, liftStep.geometry.last().lng)
        val liftBearing = GeoMath.bearingDegrees(liftStart.lat, liftStart.lon, liftEnd.lat, liftEnd.lon)

        // 1. Skiing downhill directly UNDERNEATH the chairlift line (0m cross-track!) -> NO false StepKind.LIFT lock!
        val underMid = GeoMath.slicePolyline(listOf(liftStart, liftEnd), 0.5, 0.5).first()
        for (sec in 0..8) {
            val pt = movePoint(underMid, bearingDeg = (liftBearing + 180.0) % 360.0, distM = sec * 8.0)
            simEle = 2250.0 - sec * 2.5
            tracker.onLocationSample(
                SkiLocationSample(pt.lat, pt.lon, speedMps = 8.0f, horizontalAccuracyM = 5f, timeMs = 1000L + sec * 1000L),
                graph = graph
            )
        }
        val latestUnder = tracker.snapshot(graph)
        val locUnderLift = UserLocation(
            coordinates = GeographicCoordinate(underMid.lat, underMid.lon),
            horizontalAccuracy = 5.0,
            courseOverGround = CourseOverGround(((liftBearing + 180.0) % 360.0).toInt().toUShort(), null),
            timestamp = Instant.now(),
            speed = Speed(8.0, 0.5)
        )
        val tripUnder = TripState.Navigating(
            currentStepGeometryIndex = 0u,
            userLocation = locUnderLift,
            snappedUserLocation = locUnderLift,
            remainingSteps = remainingFromLift,
            remainingWaypoints = adapted.ferrostarRoute.waypoints.drop(1),
            progress = TripProgress(200.0, 800.0, 80.0, 10.0),
            summary = TripSummary(0.0, 0.0, java.util.Date(), null),
            deviation = RouteDeviation.NoDeviation,
            visualInstruction = null,
            spokenInstruction = null,
            annotationJson = null
        )
        val dev = detector.checkRouteDeviation(adapted.ferrostarRoute, tripUnder)
        assertTrue(
            "Skiing downhill under chairlift must emit CompletelyOffRoute instead of false LIFT lock, was $dev (motion=$latestUnder)",
            dev is RouteDeviation.Deviation && dev.kind is DeviationKind.CompletelyOffRoute
        )
        val action = handler.evaluateDeviationAction(
            (dev as RouteDeviation.Deviation).kind,
            liftStep,
            adapted.ferrostarRoute.waypoints.drop(1)
        )
        assertTrue("Handler must allow GetNewRoutes when skiing downhill off lift", action is CorrectiveAction.GetNewRoutes)

        // 2. Normal chairlift sway (riding lift, slight 20m lateral offset) -> NoDeviation / DoNothing
        tracker.reset()
        for (sec in 0..8) {
            val pt = movePoint(liftStart, bearingDeg = liftBearing, distM = 100.0 + sec * 5.0)
            simEle = 2050.0 + sec * 1.5
            tracker.onLocationSample(
                SkiLocationSample(pt.lat, pt.lon, speedMps = 5.0f, horizontalAccuracyM = 5f, timeMs = 30_000L + sec * 1000L),
                graph = graph
            )
        }
        val swayPt = movePoint(movePoint(liftStart, liftBearing, 140.0), (liftBearing + 90.0) % 360.0, 20.0)
        val locSway = locUnderLift.copy(
            coordinates = GeographicCoordinate(swayPt.lat, swayPt.lon),
            courseOverGround = CourseOverGround(liftBearing.toInt().toUShort(), null),
            speed = Speed(5.0, 0.5)
        )
        assertEquals(
            RouteDeviation.NoDeviation,
            detector.checkRouteDeviation(adapted.ferrostarRoute, tripUnder.copy(userLocation = locSway, snappedUserLocation = locSway))
        )
        assertEquals(
            CorrectiveAction.DoNothing,
            handler.evaluateDeviationAction(DeviationKind.CompletelyOffRoute(30.0), liftStep, adapted.ferrostarRoute.waypoints.drop(1))
        )

        // 3. Summit exit onto remainingFromLift[1] emits StepAdvanceTrigger after 2 ticks
        detector.reset()
        val nextDownhill = remainingFromLift[1]
        val exitPt = nextDownhill.geometry[1.coerceAtMost(nextDownhill.geometry.lastIndex)]
        val exitBrg = GeoMath.bearingDegrees(
            nextDownhill.geometry.first().lat,
            nextDownhill.geometry.first().lng,
            exitPt.lat,
            exitPt.lng
        )
        for (sec in 0..8) {
            val pt = movePoint(GeoPoint(nextDownhill.geometry.first().lat, nextDownhill.geometry.first().lng), exitBrg, sec * 7.0)
            simEle = 2400.0 - sec * 2.0
            tracker.onLocationSample(
                SkiLocationSample(pt.lat, pt.lon, speedMps = 7.0f, horizontalAccuracyM = 5f, timeMs = 60_000L + sec * 1000L),
                graph = graph
            )
        }
        val locSummitExit = locUnderLift.copy(
            coordinates = GeographicCoordinate(exitPt.lat, exitPt.lng),
            courseOverGround = CourseOverGround(exitBrg.toInt().toUShort(), null),
            speed = Speed(7.0, 0.5)
        )
        val trigList = mutableListOf<StepAdvanceTrigger>()
        val collectJob = launch(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(2_000L) {
                trigList += detector.stepAdvanceTriggers.first()
            }
        }
        detector.checkRouteDeviation(adapted.ferrostarRoute, tripUnder.copy(userLocation = locSummitExit, snappedUserLocation = locSummitExit))
        detector.checkRouteDeviation(adapted.ferrostarRoute, tripUnder.copy(userLocation = locSummitExit, snappedUserLocation = locSummitExit))
        collectJob.join()
        assertEquals(1, trigList.size)
        assertEquals(1, trigList.first().stepsToAdvance)

        // 4. Flat-plaza departure (> 45m outside lift corridor, !isActiveDescent, speed ~1.5 m/s) -> reroute allowed!
        tracker.reset()
        detector.reset()
        val plazaStart = movePoint(liftStart, bearingDeg = (liftBearing + 90.0) % 360.0, distM = 50.0)
        for (sec in 0..8) {
            val pt = movePoint(plazaStart, bearingDeg = (liftBearing + 90.0) % 360.0, distM = sec * 2.0)
            simEle = 2400.0 // flat plaza, deltaZ = 0 -> isActiveDescent = false!
            tracker.onLocationSample(
                SkiLocationSample(pt.lat, pt.lon, speedMps = 2.0f, horizontalAccuracyM = 5f, timeMs = 90_000L + sec * 1000L),
                graph = graph
            )
        }
        val plazaEnd = movePoint(plazaStart, bearingDeg = (liftBearing + 90.0) % 360.0, distM = 16.0)
        val locPlaza = locUnderLift.copy(
            coordinates = GeographicCoordinate(plazaEnd.lat, plazaEnd.lon),
            courseOverGround = CourseOverGround(((liftBearing + 90.0) % 360.0).toInt().toUShort(), null),
            speed = Speed(2.0, 0.5)
        )
        val plazaSnap = tracker.snapshot(graph)
        assertFalse(plazaSnap.isActiveDescent)
        assertNull(plazaSnap.matchedLift)
        val plazaDev = detector.checkRouteDeviation(adapted.ferrostarRoute, tripUnder.copy(userLocation = locPlaza, snappedUserLocation = locPlaza))
        assertTrue(plazaDev is RouteDeviation.Deviation && plazaDev.kind is DeviationKind.CompletelyOffRoute)
        assertFalse(
            "Flat-plaza departure >45m away must NOT keep lift lock",
            isLiftLockAllowedForMotion(adapter.metaForStep(liftStep)!!, plazaSnap, route.steps.first { it.kind == StepKind.LIFT }.geometry)
        )
        val plazaAction = handler.evaluateDeviationAction(
            (plazaDev as RouteDeviation.Deviation).kind,
            liftStep,
            adapted.ferrostarRoute.waypoints.drop(1)
        )
        assertTrue("Flat-plaza departure must trigger GetNewRoutes", plazaAction is CorrectiveAction.GetNewRoutes)
    }

    @Test
    fun wrongLiftBoardingTriggersImmediateRerouteEvenWithinParallelLiftThreshold(): Unit = runBlocking {
        val pBaseSlow = GeoPoint(39.0000, -120.0000)
        val pTopSlow = movePoint(pBaseSlow, bearingDeg = 0.0, distM = 500.0)
        val pBaseFast = movePoint(pBaseSlow, bearingDeg = 90.0, distM = 18.0) // 18m parallel -> within 25m offRouteThresholdLiftM!
        val pTopFast = movePoint(pBaseFast, bearingDeg = 0.0, distM = 500.0)
        val nodes = listOf(
            GraphNode(1L, pBaseSlow.lat, pBaseSlow.lon, 2000.0, NodeKind.GROUND_STATION),
            GraphNode(2L, pBaseSlow.lat, pBaseSlow.lon, 2000.0, NodeKind.CABIN_STATION),
            GraphNode(3L, pTopSlow.lat, pTopSlow.lon, 2150.0, NodeKind.CABIN_STATION),
            GraphNode(4L, pTopSlow.lat, pTopSlow.lon, 2150.0, NodeKind.GROUND_STATION),
            GraphNode(5L, pBaseFast.lat, pBaseFast.lon, 2000.0, NodeKind.GROUND_STATION),
            GraphNode(6L, pBaseFast.lat, pBaseFast.lon, 2000.0, NodeKind.CABIN_STATION),
            GraphNode(7L, pTopFast.lat, pTopFast.lon, 2150.0, NodeKind.CABIN_STATION),
            GraphNode(8L, pTopFast.lat, pTopFast.lon, 2150.0, NodeKind.GROUND_STATION)
        )
        val edges = listOf(
            GraphEdge(1L, 1L, 2L, 0, 1, "lift:slow", EdgeKind.LIFT_BOARD, "Slow Double", "", RawDifficulty.LIFT, 30.0, 1.0, 0.0, 0.0, false, false, false, listOf(pBaseSlow, pBaseSlow)),
            GraphEdge(2L, 2L, 3L, 1, 2, "lift:slow", EdgeKind.LIFT_RIDE, "Slow Double", "", RawDifficulty.LIFT, 200.0, 500.0, 150.0, 0.30, false, false, false, listOf(pBaseSlow, pTopSlow)),
            GraphEdge(3L, 3L, 4L, 2, 3, "lift:slow", EdgeKind.LIFT_ALIGHT, "Slow Double", "", RawDifficulty.LIFT, 10.0, 1.0, 0.0, 0.0, false, false, false, listOf(pTopSlow, pTopSlow)),
            GraphEdge(4L, 5L, 6L, 4, 5, "lift:fast", EdgeKind.LIFT_BOARD, "Fast Express", "", RawDifficulty.LIFT, 30.0, 1.0, 0.0, 0.0, false, false, false, listOf(pBaseFast, pBaseFast)),
            GraphEdge(5L, 6L, 7L, 5, 6, "lift:fast", EdgeKind.LIFT_RIDE, "Fast Express", "", RawDifficulty.LIFT, 100.0, 500.0, 150.0, 0.30, false, false, false, listOf(pBaseFast, pTopFast)),
            GraphEdge(6L, 7L, 8L, 6, 7, "lift:fast", EdgeKind.LIFT_ALIGHT, "Fast Express", "", RawDifficulty.LIFT, 10.0, 1.0, 0.0, 0.0, false, false, false, listOf(pTopFast, pTopFast)),
            GraphEdge(7L, 8L, 4L, 7, 3, "walk:summit", EdgeKind.WALK_CONNECTOR, "Connector", "", RawDifficulty.WALK, 10.0, 18.0, 0.0, 0.0, false, false, false, listOf(pTopFast, pTopSlow))
        )
        val dualGraph = SkiGraph(
            PackManifest("dual", "Dual", "h", listOf(-120.1, 38.9, -119.9, 39.1), GradingSystem.NA, 256, PackStats()),
            nodes, edges, emptyList(), emptyList()
        )
        val slowRes = SkiRouter.route(
            dualGraph,
            RouteOrigin.GraphNodeOrigin(1L),
            RouteDestination.LogicalEntityTarget("lift:slow", "Slow Double", preferTop = true),
            RiderProfile()
        )
        val slowRoute = slowRes.routes.first()
        val adapter = SkiRouteAdapter()
        val adapted = adapter.toFerrostarRoute(slowRoute)
        val slowLiftStep = adapted.ferrostarRoute.steps.first { adapter.metaForStep(it)?.kind == StepKind.LIFT }
        val slowLiftMeta = adapter.metaForStep(slowLiftStep)!!

        var simEle = 2000.0
        val tracker = RiderMotionTracker(elevationProvider = { _, _ -> simEle })
        val detector = SkiRouteDeviationDetector(
            stepMetaLookup = { adapter.metaForStepId(it) },
            bowlLookup = { null },
            config = SkiNavigationConfig(),
            motionSnapshotProvider = { tracker.snapshot(dualGraph) }
        )
        val handler = SkiRouteDeviationHandler(
            stepMetaLookup = { adapter.metaForStepId(it) },
            isLiftLockAllowed = { meta ->
                isLiftLockAllowedForMotion(meta, tracker.snapshot(dualGraph), slowRoute.steps.first { it.kind == StepKind.LIFT }.geometry)
            }
        )

        // Rider boards WRONG lift (Fast Express, 18m east, 5.0 m/s uphill)
        for (sec in 0..8) {
            val pt = movePoint(pBaseFast, bearingDeg = 0.0, distM = 40.0 + sec * 5.0)
            simEle = 2000.0 + sec * 1.5
            tracker.onLocationSample(
                SkiLocationSample(pt.lat, pt.lon, speedMps = 5.0f, horizontalAccuracyM = 5f, timeMs = 10_000L + sec * 1000L),
                graph = dualGraph
            )
        }
        val wrongSnap = tracker.snapshot(dualGraph)
        assertEquals("lift:fast", wrongSnap.matchedLift?.liftEntityId)
        assertFalse(wrongSnap.isActiveDescent)

        val onWrongLiftLoc = UserLocation(
            coordinates = GeographicCoordinate(wrongSnap.latestLat!!, wrongSnap.latestLon!!),
            horizontalAccuracy = 5.0,
            courseOverGround = CourseOverGround(0u, null),
            timestamp = Instant.now(),
            speed = Speed(5.0, 0.5)
        )
        val tripWrong = TripState.Navigating(
            currentStepGeometryIndex = 0u,
            userLocation = onWrongLiftLoc,
            snappedUserLocation = onWrongLiftLoc,
            remainingSteps = adapted.ferrostarRoute.steps,
            remainingWaypoints = adapted.ferrostarRoute.waypoints.drop(1),
            progress = TripProgress(400.0, 400.0, 80.0, 10.0),
            summary = TripSummary(0.0, 0.0, java.util.Date(), null),
            deviation = RouteDeviation.NoDeviation,
            visualInstruction = null,
            spokenInstruction = null,
            annotationJson = null
        )

        val dev = detector.checkRouteDeviation(adapted.ferrostarRoute, tripWrong)
        assertTrue("Boarding parallel wrong lift must emit CompletelyOffRoute", dev is RouteDeviation.Deviation && dev.kind is DeviationKind.CompletelyOffRoute)
        assertFalse(
            "isLiftLockAllowed must immediately return false when riding wrong lift",
            isLiftLockAllowedForMotion(slowLiftMeta, wrongSnap, slowRoute.steps.first { it.kind == StepKind.LIFT }.geometry)
        )
        val action = handler.evaluateDeviationAction((dev as RouteDeviation.Deviation).kind, slowLiftStep, adapted.ferrostarRoute.waypoints.drop(1))
        assertTrue("Handler must allow GetNewRoutes when riding wrong lift", action is CorrectiveAction.GetNewRoutes)
    }

    @Test
    fun chairliftQuietUnloadTargetNeverLeaksLapLiftNameAndResolvesDownstreamHierarchy() {
        val stumpLift = mammoth.edges.first { it.edgeKind == EdgeKind.LIFT_RIDE && it.name.contains("Stump Alley") }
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
        val liftMeta = adapter.metaForStep(adapted.ferrostarRoute.steps[liftStepIdx])!!
        val nextMeta = adapter.metaForStep(adapted.ferrostarRoute.steps[liftStepIdx + 1])

        val resolved = com.malamute.ski.ui.components.resolveChairliftQuietUnloadTarget(
            liftMeta = liftMeta,
            nextMeta = nextMeta,
            activeSkiRoute = lapRoute,
            destinationLabel = stumpLift.name,
            gradingSystem = GradingSystem.NA,
            isLapMode = true,
            lapLiftName = stumpLift.name
        )
        assertNotEquals(
            "Quiet mode unload target must NEVER leak the lapped lift name",
            stumpLift.name,
            resolved.targetName
        )
        assertFalse(resolved.targetName.contains("Stump Alley Express", ignoreCase = true))
        assertNotNull("Expected downhill difficulty badge for Stump Alley lap unload", resolved.difficulty)

        // Check ARRIVE branch keeps difficulty null and uses destinationLabel
        val arriveStep = lapRoute.steps.last()
        val arriveOnlyRoute = lapRoute.copy(steps = listOf(lapRoute.steps[liftStepIdx], arriveStep))
        val arriveRes = com.malamute.ski.ui.components.resolveChairliftQuietUnloadTarget(
            liftMeta = liftMeta,
            nextMeta = adapter.metaForStep(adapted.ferrostarRoute.steps.last()),
            activeSkiRoute = arriveOnlyRoute,
            destinationLabel = stumpLift.name,
            gradingSystem = GradingSystem.NA,
            isLapMode = false
        )
        assertEquals(stumpLift.name, arriveRes.targetName)
        assertNull(arriveRes.difficulty)

        // Check Lap Mode lookahead collision guard (when lookahead equals liftMeta.name) falls back to "<Tier> Run"
        val unnamedRun = lapRoute.steps.first { it.kind == StepKind.RUN }.copy(
            stepId = "unnamed-run",
            name = "Run 99999",
            difficulty = RawDifficulty.BLUE,
            lookahead = null
        )
        val collisionRoute = lapRoute.copy(steps = listOf(lapRoute.steps[liftStepIdx], unnamedRun, arriveStep))
        val collisionLiftMeta = liftMeta.copy(
            lookahead = com.malamute.ski.routing.LookaheadTarget(
                targetName = stumpLift.name,
                targetDifficulty = null,
                targetIsLift = true,
                stepsAhead = 2,
                distanceMeters = 90.0
            )
        )
        val collisionRes = com.malamute.ski.ui.components.resolveChairliftQuietUnloadTarget(
            liftMeta = collisionLiftMeta,
            nextMeta = null,
            activeSkiRoute = collisionRoute,
            destinationLabel = stumpLift.name,
            gradingSystem = GradingSystem.NA,
            isLapMode = true,
            lapLiftName = stumpLift.name
        )
        assertEquals("Blue Run", collisionRes.targetName)
        assertEquals(RawDifficulty.BLUE, collisionRes.difficulty)
    }

    @Test
    fun liftLapTargetPlansCompositeTradeOffsWithTrueUnloadAngleQuietLineSwitchAndRollover(): Unit = runBlocking {
        val graph = buildLapMountainGraph()
        val lapDest = RouteDestination.LiftLapTarget("lift:loop", "Summit Six")

        // 1. Composite planning from base respects all 3 RouteTradeOffs & stitches LIFT_UNLOAD turn angle cleanly
        val resAll = SkiRouter.route(
            graph,
            RouteOrigin.GraphNodeOrigin(1L),
            lapDest,
            RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        )
        assertEquals("Expected 3 distinct trade-off lap routes (Blue Fastest, Green Easier, Blue No-Catwalk)", 3, resAll.routes.size)

        val fastest = resAll.routes.first { RouteTradeOff.FASTEST in it.matchedTradeOffs }
        val easier = resAll.routes.first { RouteTradeOff.EASIER in it.matchedTradeOffs }
        assertEquals(DifficultyTier.GREEN, easier.maxDifficulty)
        assertEquals(1, fastest.liftCount)
        assertFalse("Leg 2 must NEVER download back down lapped lift", fastest.edgeIdsUsed.contains(99L))

        val liftStep = fastest.steps.first { it.kind == StepKind.LIFT }
        val firstDownhill = fastest.steps[fastest.steps.indexOf(liftStep) + 1]
        assertEquals(firstDownhill.name, liftStep.maneuver.nextTitle)
        assertEquals(SkiManeuverType.UNLOAD_LIFT, liftStep.maneuver.type)
        assertEquals(StepKind.ARRIVE, fastest.steps.last().kind)
        // Summit turns ~90 deg right from North (0 deg) onto East (90 deg)
        assertTrue(
            "Expected true unload turn angle ~90 deg onto first downhill trail, was ${liftStep.maneuver.turnAngleDeg}",
            liftStep.maneuver.turnAngleDeg in 60.0..120.0
        )

        // Also test real Mammoth Stump Alley Express lap planning!
        val stumpLift = mammoth.edges.first { it.edgeKind == EdgeKind.LIFT_RIDE && it.name.contains("Stump Alley") }
        val mammothLapRes = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(stumpLift.coords.first().lat, stumpLift.coords.first().lon),
            RouteDestination.LiftLapTarget(stumpLift.logicalEntityId, stumpLift.name),
            RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        )
        assertTrue("Expected real Mammoth lift lap route: ${mammothLapRes.failureReason}", mammothLapRes.routes.isNotEmpty())
        val mLap = mammothLapRes.routes.first()
        assertTrue(mLap.steps.any { it.kind == StepKind.LIFT })
        assertTrue(mLap.steps.any { it.kind == StepKind.RUN })
        assertTrue(mLap.verticalDropMeters > 100.0)

        // 2. CueScheduler arrival suppression + GuidedLapCoordinator Quiet Line Switch & Rollover
        val events = mutableListOf<CueEvent>()
        val scheduler = SkiCueScheduler(cueSink = CueSink { events += it })
        val adapter = SkiRouteAdapter()
        val diagDir = Files.createTempDirectory("malamute-lap-diag").toFile()
        val diagLogger = NavDiagnosticsLogger(diagDir)
        var replacedCount = 0
        val coordinator = GuidedLapCoordinator(
            routeAdapter = adapter,
            cueScheduler = scheduler,
            graphProvider = { graph },
            diagnosticsLogger = diagLogger,
            onRouteReplaced = { _, _, _ -> replacedCount++ }
        )

        val profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        val initialAdapted = adapter.toFerrostarRoute(fastest, gradingSystem = GradingSystem.NA)
        adapter.updateRoutingContext(graph, lapDest, profile, GraphOverlay(), RouteTradeOff.FASTEST)
        coordinator.configureSession(graph, initialAdapted.skiRoute, lapDest, initialAdapted.routeUuid)

        // Arrival cue MUST be suppressed in Lap Mode
        val arriveMeta = adapter.metaForStepId(fastest.steps.last().stepId)!!
        assertNull(scheduler.onNavigationTick(initialAdapted.routeUuid, listOf(arriveMeta), 0.0, false, 10_000L))
        assertTrue(events.none { it.type == CueType.ARRIVE })

        // Transition onto downhill leg -> Quiet Line Switch onto alternate trail (Easy Way) with 0 lifts!
        val runMeta = adapter.metaForStepId(firstDownhill.stepId)!!
        val arriveList = listOf(runMeta, arriveMeta)
        assertFalse(coordinator.updateDownhillLegProgress(runMeta, arriveList, GeoPoint(39.0050, -119.9920)))
        assertTrue(adapter.isOnLapDownhillLeg)

        // Simulate off-route recalculation while on Easy Way trail (reaches Summit Six base with 0 lifts!)
        val easyMid = graph.edges.first { it.logicalEntityId == "piste:easy" && it.edgeKind == EdgeKind.RUN }
            .coords[1]
        val quietFerrostarRoutes = adapter.getRoutes(
            UserLocation(GeographicCoordinate(easyMid.lat, easyMid.lon), 5.0, null, Instant.now(), null),
            listOf(Waypoint(GeographicCoordinate(39.0, -120.0), WaypointKind.BREAK, null))
        )
        assertTrue(quietFerrostarRoutes.isNotEmpty())
        val (quietUuid, quietSkiRoute) = adapter.skiRouteForFerrostarRoute(quietFerrostarRoutes.first())!!
        assertEquals(0, quietSkiRoute.liftCount)
        assertTrue("Downhill alternate trail back to same lift base must mark quietLineSwitch=true", adapter.isQuietLineSwitch(quietUuid))

        coordinator.onAcceptedAutoReroute(quietUuid, quietSkiRoute)
        assertEquals(1, coordinator.quietLineSwitchCount)
        assertTrue("Quiet Line Switch window must be active right after quiet switch", coordinator.isQuietLineSwitchActive())
        assertTrue("Quiet Line Switch must emit ZERO CueType.REROUTED", events.none { it.type == CueType.REROUTED })

        // Step on lapped chain check
        val liftStepMeta = adapter.metaForStepId(liftStep.stepId)
        assertTrue("Lapped lift step must be recognized on lapped chain", coordinator.isStepOnLappedChain(liftStepMeta))

        // Simulate leaving the lift pod onto out-of-pod trail that needs Connector Lift -> MUST fire REROUTED!
        val outOfPodEdge = graph.edges.first { it.logicalEntityId == "piste:out_pod" }
        val outPt = outOfPodEdge.coords.first()
        val podLeaveRoutes = adapter.getRoutes(
            UserLocation(GeographicCoordinate(outPt.lat, outPt.lon), 5.0, null, Instant.now(), null),
            listOf(Waypoint(GeographicCoordinate(39.0, -120.0), WaypointKind.BREAK, null))
        )
        assertTrue(podLeaveRoutes.isNotEmpty())
        val (leaveUuid, leaveSkiRoute) = adapter.skiRouteForFerrostarRoute(podLeaveRoutes.first())!!
        assertTrue("Out-of-pod recovery must use connector lift", leaveSkiRoute.liftCount >= 1)
        assertFalse("Needing connector lift must NOT suppress REROUTED", adapter.isQuietLineSwitch(leaveUuid))

        coordinator.onAcceptedAutoReroute(leaveUuid, leaveSkiRoute)
        assertEquals(1, coordinator.quietLineSwitchCount)
        assertEquals(1, events.count { it.type == CueType.REROUTED })

        // 3. Arriving within ~30m of lapped lift base triggers Lap Rollover honoring active DETOUR avoids!
        val baseNode = graph.nodes.first { it.nodeId == 1L }
        assertTrue(
            "Expected base arrival within 30m to request rollover",
            coordinator.updateDownhillLegProgress(runMeta, arriveList, GeoPoint(baseNode.lat, baseNode.lon))
        )
        // Avoid Catwalk Traverse ("piste:cat") -> Lap 2 MUST honor active avoid and switch to Blue Express ("piste:blue")!
        val avoidedOverlay = GraphOverlay().withAvoided("piste:cat")
        adapter.updateOverlay(avoidedOverlay)
        assertTrue(coordinator.performLapRollover())
        assertEquals(1, coordinator.lapRolloverCount)
        assertEquals(2, coordinator.currentLapNumber)
        assertEquals(1, replacedCount)
        assertFalse(adapter.isOnLapDownhillLeg)
        assertFalse(
            "Lap 2 rollover must honor active DETOUR avoid",
            coordinator.currentSkiRoute!!.steps.any { "piste:cat" in it.logicalEntityIds }
        )
        assertTrue(
            "Lap 2 must pick open alternate trail back to lift base",
            coordinator.currentSkiRoute!!.steps.any { "piste:blue" in it.logicalEntityIds }
        )
        assertEquals(
            1,
            diagLogger.allEntries().count {
                it.eventType == NavDiagEventType.AUTO_REROUTE_OK && it.detail == "quiet_line_switch"
            }
        )
        diagDir.deleteRecursively()
    }

    /**
     * Mountain topology for Guided Lift Loop Lap tests:
     * - Base (1, 2400m) -> Lift Board -> Cabin Bot (2) -> Summit Six LIFT_RIDE (3) -> Summit (4, 2800m), also allowDownload reverse edge 99
     * - Downhill from Summit (4):
     *   1) Blue Express (piste:blue, Blue, direct fast route to Base 1 via mid node 5)
     *   2) Easy Way (piste:easy, Green, scenic wider bend to Base 1 via nodes 6 -> 7)
     *   3) Catwalk Traverse (piste:cat, Green/catwalk, longer flat route to Base 1 via node 8)
     *   4) Out-of-pod Run (piste:out_pod -> node 9 -> Connector Lift (lift:conn) -> node 10 -> Base 1)
     */
    private fun buildLapMountainGraph(): SkiGraph {
        val pBase = GeoPoint(39.0000, -120.0000)
        val pSummit = movePoint(pBase, bearingDeg = 0.0, distM = 800.0)
        val pBlueMid = movePoint(pSummit, bearingDeg = 90.0, distM = 250.0)
        val pEasy1 = movePoint(pSummit, bearingDeg = 120.0, distM = 350.0)
        val pEasy2 = movePoint(pBase, bearingDeg = 60.0, distM = 350.0)
        val pCatMid = movePoint(pSummit, bearingDeg = 110.0, distM = 500.0)
        val pOutPod = GeoPoint(38.9940, -120.0060)
        val pOutPodTop = movePoint(pOutPod, bearingDeg = 0.0, distM = 200.0)
        val pConnTop = GeoPoint(39.0010, -120.0050)

        val nodes = listOf(
            GraphNode(1L, pBase.lat, pBase.lon, 2400.0, NodeKind.GROUND_STATION),
            GraphNode(2L, pBase.lat, pBase.lon, 2400.0, NodeKind.CABIN_STATION),
            GraphNode(3L, pSummit.lat, pSummit.lon, 2800.0, NodeKind.CABIN_STATION),
            GraphNode(4L, pSummit.lat, pSummit.lon, 2800.0, NodeKind.GROUND_STATION),
            GraphNode(5L, pBlueMid.lat, pBlueMid.lon, 2600.0, NodeKind.PISTE),
            GraphNode(6L, pEasy1.lat, pEasy1.lon, 2650.0, NodeKind.PISTE),
            GraphNode(7L, pEasy2.lat, pEasy2.lon, 2500.0, NodeKind.PISTE),
            GraphNode(8L, pCatMid.lat, pCatMid.lon, 2580.0, NodeKind.PISTE),
            GraphNode(9L, pOutPod.lat, pOutPod.lon, 2320.0, NodeKind.GROUND_STATION),
            GraphNode(10L, pOutPod.lat, pOutPod.lon, 2320.0, NodeKind.CABIN_STATION),
            GraphNode(11L, pConnTop.lat, pConnTop.lon, 2450.0, NodeKind.CABIN_STATION),
            GraphNode(12L, pConnTop.lat, pConnTop.lon, 2450.0, NodeKind.GROUND_STATION),
            GraphNode(13L, pOutPodTop.lat, pOutPodTop.lon, 2400.0, NodeKind.PISTE)
        )
        val edges = listOf(
            GraphEdge(1L, 1L, 2L, 0, 1, "lift:loop", EdgeKind.LIFT_BOARD, "Summit Six", "", RawDifficulty.LIFT, 30.0, 1.0, 0.0, 0.0, false, false, false, listOf(pBase, pBase)),
            GraphEdge(2L, 2L, 3L, 1, 2, "lift:loop", EdgeKind.LIFT_RIDE, "Summit Six", "", RawDifficulty.LIFT, 160.0, 800.0, 400.0, 0.50, false, false, true, listOf(pBase, pSummit)),
            GraphEdge(3L, 3L, 4L, 2, 3, "lift:loop", EdgeKind.LIFT_ALIGHT, "Summit Six", "", RawDifficulty.LIFT, 10.0, 1.0, 0.0, 0.0, false, false, false, listOf(pSummit, pSummit)),
            // Download reverse edge on Summit Six (must NEVER be chosen as Leg 2 downhill!)
            GraphEdge(99L, 3L, 2L, 2, 1, "lift:loop", EdgeKind.LIFT_RIDE, "Summit Six", "", RawDifficulty.LIFT, 160.0, 800.0, -400.0, -0.50, false, false, true, listOf(pSummit, pBase)),
            // Blue Express (non-catwalk Blue -> chosen by FEWEST_LIFTS / No Flats when catwalk is faster!)
            GraphEdge(10L, 4L, 5L, 3, 4, "piste:blue", EdgeKind.RUN, "Blue Express", "", RawDifficulty.BLUE, 45.0, 250.0, -200.0, -0.80, false, false, false, listOf(pSummit, pBlueMid)),
            GraphEdge(11L, 5L, 1L, 4, 0, "piste:blue", EdgeKind.RUN, "Blue Express", "", RawDifficulty.BLUE, 75.0, 850.0, -200.0, -0.24, false, false, false, listOf(pBlueMid, pBase)),
            // Easy Way (Green, Easier)
            GraphEdge(20L, 4L, 6L, 3, 5, "piste:easy", EdgeKind.RUN, "Easy Way", "", RawDifficulty.GREEN, 60.0, 350.0, -150.0, -0.43, false, false, false, listOf(pSummit, pEasy1)),
            GraphEdge(21L, 6L, 7L, 5, 6, "piste:easy", EdgeKind.RUN, "Easy Way", "", RawDifficulty.GREEN, 95.0, 600.0, -150.0, -0.25, false, false, false, listOf(pEasy1, pEasy2)),
            GraphEdge(22L, 7L, 1L, 6, 0, "piste:easy", EdgeKind.RUN, "Easy Way", "", RawDifficulty.GREEN, 65.0, 350.0, -100.0, -0.29, false, false, false, listOf(pEasy2, pBase)),
            // Fast Catwalk Shortcut (fastest at 60s, penalized 3.0x by FEWEST_LIFTS -> No Flats avoids it!)
            GraphEdge(30L, 4L, 8L, 3, 7, "piste:cat", EdgeKind.RUN, "Catwalk Traverse", "", RawDifficulty.BLUE, 25.0, 500.0, -220.0, -0.44, true, false, false, listOf(pSummit, pCatMid)),
            GraphEdge(31L, 8L, 1L, 7, 0, "piste:cat", EdgeKind.RUN, "Catwalk Traverse", "", RawDifficulty.BLUE, 35.0, 900.0, -180.0, -0.20, true, false, false, listOf(pCatMid, pBase)),
            // Out-of-pod run -> Connector Lift -> back to Base
            GraphEdge(40L, 13L, 9L, 12, 8, "piste:out_pod", EdgeKind.RUN, "Backside Drop", "", RawDifficulty.BLACK, 20.0, 200.0, -80.0, -0.40, false, false, false, listOf(pOutPodTop, pOutPod)),
            GraphEdge(41L, 9L, 10L, 8, 9, "lift:conn", EdgeKind.LIFT_BOARD, "Connector Quad", "", RawDifficulty.LIFT, 30.0, 1.0, 0.0, 0.0, false, false, false, listOf(pOutPod, pOutPod)),
            GraphEdge(42L, 10L, 11L, 9, 10, "lift:conn", EdgeKind.LIFT_RIDE, "Connector Quad", "", RawDifficulty.LIFT, 140.0, 780.0, 130.0, 0.17, false, false, false, listOf(pOutPod, pConnTop)),
            GraphEdge(43L, 11L, 12L, 10, 11, "lift:conn", EdgeKind.LIFT_ALIGHT, "Connector Quad", "", RawDifficulty.LIFT, 10.0, 1.0, 0.0, 0.0, false, false, false, listOf(pConnTop, pConnTop)),
            GraphEdge(44L, 12L, 1L, 11, 0, "piste:return", EdgeKind.RUN, "Return Trail", "", RawDifficulty.BLUE, 50.0, 480.0, -50.0, -0.10, false, false, false, listOf(pConnTop, pBase))
        )
        return SkiGraph(
            PackManifest("lap", "Lap Mountain", "h", listOf(-120.1, 38.9, -119.9, 39.1), GradingSystem.NA, 256, PackStats()),
            nodes, edges, emptyList(), emptyList()
        )
    }
}
