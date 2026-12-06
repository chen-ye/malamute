package com.malamute.ski

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.EdgeKind
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.nav.CueEvent
import com.malamute.ski.nav.CueSink
import com.malamute.ski.nav.CueType
import com.malamute.ski.nav.GpxParser
import com.malamute.ski.nav.GpxReplayLocationProvider
import com.malamute.ski.nav.GpxTrackPoint
import com.malamute.ski.nav.SkiCueScheduler
import com.malamute.ski.nav.SkiLocationProvider
import com.malamute.ski.nav.SkiNavigationConfig
import com.malamute.ski.nav.SkiNavigationSession
import com.malamute.ski.nav.SkiRouteSimulationController
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RouteDestination
import com.malamute.ski.routing.RouteOrigin
import com.malamute.ski.routing.RouteStepBuilder
import com.malamute.ski.routing.SkiManeuverModifier
import com.malamute.ski.routing.SkiRouter
import com.malamute.ski.routing.StepKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Collections
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds

/**
 * On-device GPX Replay instrumented suite running REAL `FerrostarCore` (`libferrostar.so`)
 * on `Pixel_10` across all 4 M4 behavioral gates:
 * (a) Noisy 30 m lift ride (`DoNothing` deviation + 100-140 m unload cue + bullwheel advance)
 * (b) 120 m off-centerline `area=yes` bowl traversal + async coroutine `advanceToNextStep()` on bowl exit
 * (c) Missed-fork downhill-only auto-reroute (accounting for Ferrostar 2-tick lag, zero U-turns)
 * (d) Mid-nav `Mark Closed` `GraphOverlay` reroute
 */
@RunWith(AndroidJUnit4::class)
class SkiNavigationReplayTest {

    companion object {
        private lateinit var mammoth: SkiGraph
        private lateinit var whistler: SkiGraph

        private fun loadAssetSkipack(assetName: String): SkiGraph {
            val testCtx = InstrumentationRegistry.getInstrumentation().context
            val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
            val outDir = File(targetCtx.cacheDir, "m4-replay-packs/${assetName.removeSuffix(".skipack")}")
            if (outDir.exists()) outDir.deleteRecursively()
            testCtx.assets.open(assetName).use { input ->
                PackExtractor.extractZipToDirectory(input, outDir)
            }
            return SkiGraphStore.load(outDir)
        }

        @JvmStatic
        @BeforeClass
        fun setUpGraphs() {
            mammoth = loadAssetSkipack("mammoth.skipack")
            whistler = loadAssetSkipack("whistler.skipack")
        }

        @JvmStatic
        @AfterClass
        fun tearDownGraphs() {
            val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
            File(targetCtx.cacheDir, "m4-replay-packs").deleteRecursively()
        }
    }

    @Test
    fun scenarioA_noisy30mLiftRideTriggersDoNothingDeviationUnloadCueAndBullwheelAdvance() = runBlocking {
        // Pick a Mammoth lift whose ride length >= 400m and route from its lower GROUND_STATION to base
        val baseDest = mammoth.baseDestination!!.toRouteDestination()
        val liftRoute = mammoth.edges.asSequence()
            .filter { it.edgeKind == EdgeKind.LIFT_RIDE && it.lengthM >= 400.0 && it.eleDeltaM > 50.0 }
            .sortedByDescending { it.lengthM }
            .mapNotNull { rideEdge ->
                val boardEdge = mammoth.edges.firstOrNull {
                    it.edgeKind == EdgeKind.LIFT_BOARD && it.logicalEntityId == rideEdge.logicalEntityId
                } ?: return@mapNotNull null
                val res = SkiRouter.route(
                    mammoth,
                    RouteOrigin.GraphNodeOrigin(boardEdge.fromNode),
                    baseDest,
                    RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK)
                )
                res.routes.firstOrNull { r ->
                    r.steps.size >= 3 &&
                        r.steps[0].kind == StepKind.LIFT &&
                        r.steps[1].kind != StepKind.ARRIVE &&
                        GeoMath.polylineLengthMeters(r.steps[1].geometry) >= 50.0
                }
            }.firstOrNull() ?: error("Expected Mammoth lift->next route >= 400m")

        val liftStep = liftRoute.steps[0]
        val nextStepAfterLift = liftRoute.steps[1]

        // Build GPX trackpoints along the lift with 30m lateral GPS sway, 120m pre-unload point, and bullwheel exit
        val pts = ArrayList<GpxTrackPoint>()
        var simTimeMs = 1_735_000_000_000L
        val liftTotalM = GeoMath.polylineLengthMeters(liftStep.geometry)
        val numLiftSamples = (liftTotalM / 20.0).toInt().coerceIn(15, 45)
        for (i in 0..numLiftSamples) {
            val frac = i.toDouble() / numLiftSamples.toDouble()
            val pt = GeoMath.slicePolyline(liftStep.geometry, frac, frac).first()
            val remM = liftTotalM * (1.0 - frac)
            // Apply 30m perpendicular GPS jitter during mid-lift (not inside final 140m unload/bullwheel zone)
            val finalPt = if (remM in 160.0..(liftTotalM - 40.0)) {
                val seg = GeoMath.projectPointOntoPolyline(pt.lat, pt.lon, liftStep.geometry)
                val perpBearing = (seg.segmentBearingDeg + if (i % 2 == 0) 90.0 else 270.0) % 360.0
                offsetPoint(pt, perpBearing, 30.0)
            } else {
                pt
            }
            pts += GpxTrackPoint(
                lat = finalPt.lat,
                lon = finalPt.lon,
                eleM = 2800.0 + frac * liftStep.eleDeltaMeters,
                timeMs = simTimeMs,
                speedMps = 4.0f,
                accuracyM = 5.0f
            )
            simTimeMs += 5000L
        }
        // Step past top bullwheel onto nextStepAfterLift (> 8m snapped exit after 35m entry at bullwheel)
        val nextLen = GeoMath.polylineLengthMeters(nextStepAfterLift.geometry)
        for (d in listOf(15.0, 35.0, 55.0)) {
            val frac = (d / nextLen.coerceAtLeast(60.0)).coerceIn(0.05, 0.95)
            val rp = GeoMath.slicePolyline(nextStepAfterLift.geometry, frac, frac).first()
            pts += GpxTrackPoint(lat = rp.lat, lon = rp.lon, eleM = 2900.0, timeMs = simTimeMs, speedMps = 9.0f, accuracyM = 5.0f)
            simTimeMs += 3000L
        }

        val gpxXml = buildGpxXml(pts)
        val parsedPts = GpxParser.parse(gpxXml)
        val replay = GpxReplayLocationProvider(parsedPts, speedMultiplier = 200.0, minTickDelayMs = 20L, maxTickDelayMs = 40L)

        val events = Collections.synchronizedList(mutableListOf<CueEvent>())
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val locProvider = SkiLocationProvider(upstream = replay, initialLocation = replay.buildLocation(0, parsedPts.first()), scope = sessionScope)
        val session = SkiNavigationSession(
            locationProvider = locProvider,
            cueScheduler = SkiCueScheduler(cueSink = CueSink { events += it }),
            config = SkiNavigationConfig(minimumTimeBeforeRecalculation = 0.milliseconds),
            graphProvider = { mammoth },
            scope = sessionScope
        )

        try {
            session.startNavigation(
                graph = mammoth,
                route = liftRoute,
                destination = baseDest,
                profile = RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK),
                overlay = GraphOverlay()
            )

            waitUntil(timeoutMs = 15_000L) {
                replay.completed.value && session.uiState.value.currentStepMeta?.stepId != liftStep.stepId
            }

            assertTrue("Expected DoNothing deviation handler triggered on 30m lift sway", session.liftDeviationIgnoredCount > 0)
            assertTrue("Must NOT trigger downhill reroute during lift", session.downhillRerouteTriggerCount == 0)
            assertTrue("Must NOT auto-reroute during lift", session.acceptedAutoRerouteCount == 0)
            assertTrue("Expected LIFT_BOARDING cue", events.any { it.type == CueType.LIFT_BOARDING })
            val unloadCue = events.firstOrNull { it.type == CueType.LIFT_UNLOAD }
            assertNotNull("Expected LIFT_UNLOAD cue before top bullwheel", unloadCue)
            assertTrue(
                "Expected LIFT_UNLOAD in 100..140 m, was ${unloadCue!!.distanceMeters}",
                unloadCue.distanceMeters in 100.0..140.0
            )
            assertTrue(
                "Expected bullwheel step advance past LIFT step",
                session.uiState.value.currentStepMeta?.kind != StepKind.LIFT
            )
        } finally {
            session.stopNavigation()
            locProvider.close()
            sessionScope.cancel()
        }
    }

    @Test
    fun scenarioB_120mOffCenterlineBowlTraversalAdvancesOnExitViaAsyncCoroutine() = runBlocking {
        val basePoi = whistler.baseDestination!!.toRouteDestination()
        // Locate a wide Whistler bowl->exit route accommodating a >= 105-135m off-centerline interior arc
        val bowlSetup = whistler.bowls
            .sortedByDescending { whistler.edgesByLogicalEntityId[it.logicalEntityId]?.size ?: 0 }
            .asSequence()
            .mapNotNull { bowl ->
                val edgeIds = whistler.edgesByLogicalEntityId[bowl.logicalEntityId] ?: return@mapNotNull null
                var checkedForBowl = 0
                for (ei in edgeIds) {
                    val e = whistler.edges[ei]
                    val fn = whistler.nodes[e.fromIndex]
                    val tn = whistler.nodes[e.toIndex]
                    val mLat = (fn.lat + tn.lat) * 0.5
                    val mLon = (fn.lon + tn.lon) * 0.5
                    if (e.eleDeltaM > 0.0 || !bowl.contains(mLat, mLon) || !isFarFromRunEdges(whistler, mLat, mLon, 55.0)) continue
                    if (++checkedForBowl > 12) break
                    val res = SkiRouter.route(
                        whistler,
                        RouteOrigin.SurfacePoint(mLat, mLon),
                        basePoi,
                        RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK)
                    )
                    val route = res.routes.firstOrNull { r ->
                        r.steps.firstOrNull()?.kind == StepKind.BOWL &&
                            r.steps.getOrNull(1) != null &&
                            r.steps[1].kind != StepKind.BOWL &&
                            r.steps[1].kind != StepKind.ARRIVE &&
                            GeoMath.polylineLengthMeters(r.steps[1].geometry) >= 70.0
                    } ?: continue
                    val bowlGeom = route.steps[0].geometry
                    var widePoint: GeoPoint? = null
                    for (t in listOf(0.5, 0.25, 0.75)) {
                        val anchor = GeoMath.slicePolyline(bowlGeom, t, t).first()
                        for (deg in 0 until 360 step 30) {
                            val cand = offsetPoint(anchor, deg.toDouble(), 120.0)
                            if (bowl.contains(cand.lat, cand.lon) &&
                                GeoMath.projectPointOntoPolyline(cand.lat, cand.lon, bowlGeom).distanceM >= 100.0
                            ) {
                                widePoint = cand
                                break
                            }
                        }
                        if (widePoint != null) break
                    }
                    if (widePoint != null) {
                        return@mapNotNull Triple(route, widePoint, bowl)
                    }
                }
                null
            }.firstOrNull() ?: error("Expected wide Whistler bowl->exit route accommodating 120m off-centerline point")

        val (bowlRoute, wide120mPt, _) = bowlSetup
        val bowlStep = bowlRoute.steps[0]
        val exitRunStep = bowlRoute.steps[1]
        val exitStepGeom = exitRunStep.geometry
        val exitLen = GeoMath.polylineLengthMeters(exitStepGeom)

        val pts = ArrayList<GpxTrackPoint>()
        var simTimeMs = 1_735_000_000_000L
        val startPt = bowlStep.geometry.first()
        pts += GpxTrackPoint(startPt.lat, startPt.lon, timeMs = simTimeMs, speedMps = 10.0f)
        simTimeMs += 4000L

        // Traverse 120m off-centerline strictly inside area=yes bowl (wide tolerance!)
        for (k in 0..2) {
            pts += GpxTrackPoint(wide120mPt.lat, wide120mPt.lon, timeMs = simTimeMs, speedMps = 11.0f)
            simTimeMs += 3000L
        }

        // Jump onto exitRunStep >= 50m past the portal (bypassing portal 35m entry radius so ONLY
        // the 2-tick remainingSteps[1] async coroutine advanceToNextStep() transitions the step!)
        val exitFrac1 = (55.0 / exitLen).coerceIn(0.25, 0.6)
        val exitFrac2 = (75.0 / exitLen).coerceIn(0.35, 0.75)
        val ep1 = GeoMath.slicePolyline(exitStepGeom, exitFrac1, exitFrac1).first()
        val ep2 = GeoMath.slicePolyline(exitStepGeom, exitFrac2, exitFrac2).first()
        pts += GpxTrackPoint(ep1.lat, ep1.lon, timeMs = simTimeMs, speedMps = 11.0f)
        simTimeMs += 2000L
        pts += GpxTrackPoint(ep2.lat, ep2.lon, timeMs = simTimeMs, speedMps = 11.0f)
        simTimeMs += 2000L
        pts += GpxTrackPoint(ep2.lat, ep2.lon, timeMs = simTimeMs, speedMps = 11.0f)

        val replay = GpxReplayLocationProvider(pts, speedMultiplier = 200.0, minTickDelayMs = 25L, maxTickDelayMs = 50L)
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val locProvider = SkiLocationProvider(upstream = replay, initialLocation = replay.buildLocation(0, pts.first()), scope = sessionScope)
        val session = SkiNavigationSession(
            locationProvider = locProvider,
            config = SkiNavigationConfig(minimumTimeBeforeRecalculation = 0.milliseconds),
            graphProvider = { whistler },
            scope = sessionScope
        )

        try {
            session.startNavigation(
                graph = whistler,
                route = bowlRoute,
                destination = basePoi,
                profile = RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK),
                overlay = GraphOverlay()
            )

            waitUntil(timeoutMs = 15_000L) {
                replay.completed.value &&
                    session.bowlExitAdvanceCount >= 1 &&
                    session.uiState.value.currentStepMeta?.stepId != bowlStep.stepId
            }

            assertTrue("Expected zero reroutes while traversing 120m inside bowl", session.downhillRerouteTriggerCount == 0)
            assertTrue("Expected async coroutine advanceToNextStep() on bowl exit", session.bowlExitAdvanceCount >= 1)
            assertTrue("Expected active step advanced past bowl to exit run", session.uiState.value.currentStepMeta?.stepId != bowlStep.stepId)
        } finally {
            session.stopNavigation()
            locProvider.close()
            sessionScope.cancel()
        }
    }

    @Test
    fun scenarioC_missedForkTriggersDownhillOnlyAutoRerouteWithZeroUTurns() = runBlocking {
        val hub = GeoPoint(37.6420321, -119.0357243)
        val advCenter = mammoth.pois.first { it.name == "Adventure Center" }
        val dest = RouteDestination.PoiTarget(advCenter)
        val res = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(hub.lat, hub.lon),
            dest,
            RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        )
        assertTrue(res.routes.isNotEmpty())
        val initialRoute = res.routes.first()
        val firstRunStep = initialRoute.steps.first { it.kind == StepKind.RUN }

        // Find an open downhill RUN edge 65-140m laterally off initialRoute that still routes downhill to Adventure Center
        val offForkEdge = mammoth.edges.firstOrNull { e ->
            e.edgeKind == EdgeKind.RUN &&
                e.logicalEntityId !in initialRoute.steps.flatMap { it.logicalEntityIds } &&
                e.lengthM >= 140.0 &&
                e.eleDeltaM < -10.0 &&
                GeoMath.projectPointOntoPolyline(e.coords.first().lat, e.coords.first().lon, initialRoute.geometry).distanceM in 65.0..150.0 &&
                SkiRouter.route(
                    mammoth,
                    RouteOrigin.SurfacePoint(e.coords.first().lat, e.coords.first().lon, isActiveDescent = true),
                    dest,
                    RiderProfile(maxDifficulty = DifficultyTier.BLACK)
                ).routes.isNotEmpty()
        } ?: error("Expected downhill alternate fork near hub->Adventure Center")

        val forkBear = GeoMath.bearingDegrees(
            offForkEdge.coords.first().lat,
            offForkEdge.coords.first().lon,
            offForkEdge.coords.last().lat,
            offForkEdge.coords.last().lon
        ).toFloat()

        val pts = ArrayList<GpxTrackPoint>()
        var simTimeMs = 1_735_000_000_000L
        val s0 = firstRunStep.geometry.first()
        val s1 = GeoMath.slicePolyline(firstRunStep.geometry, 0.25, 0.25).first()
        pts += GpxTrackPoint(s0.lat, s0.lon, eleM = 2900.0, timeMs = simTimeMs, speedMps = 10.0f)
        simTimeMs += 2000L
        pts += GpxTrackPoint(s1.lat, s1.lon, eleM = 2890.0, timeMs = simTimeMs, speedMps = 10.0f)
        simTimeMs += 2000L

        // Diverge onto offForkEdge (> 65m off planned route) with >= 3 ticks to satisfy 2-tick lag + movement
        for (frac in listOf(0.15, 0.45, 0.75, 0.90)) {
            val fp = GeoMath.slicePolyline(offForkEdge.coords, frac, frac).first()
            pts += GpxTrackPoint(
                lat = fp.lat,
                lon = fp.lon,
                eleM = 2860.0 - frac * 40.0,
                timeMs = simTimeMs,
                speedMps = 11.0f,
                bearingDeg = forkBear,
                accuracyM = 5.0f
            )
            simTimeMs += 3000L
        }

        val replay = GpxReplayLocationProvider(pts, speedMultiplier = 200.0, minTickDelayMs = 40L, maxTickDelayMs = 80L)
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val locProvider = SkiLocationProvider(upstream = replay, initialLocation = replay.buildLocation(0, pts.first()), scope = sessionScope)
        val session = SkiNavigationSession(
            locationProvider = locProvider,
            config = SkiNavigationConfig(
                minimumTimeBeforeRecalculation = 0.milliseconds,
                minimumMovementBeforeRecalculationM = 10.0
            ),
            graphProvider = { mammoth },
            scope = sessionScope
        )

        try {
            session.startNavigation(
                graph = mammoth,
                route = initialRoute,
                destination = dest,
                profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK),
                overlay = GraphOverlay()
            )

            waitUntil(timeoutMs = 15_000L) {
                session.acceptedAutoRerouteCount >= 1
            }

            assertTrue("Expected downhill reroute request", session.downhillRerouteTriggerCount >= 1)
            assertTrue("Expected AlternativeRouteProcessor to accept reroute", session.acceptedAutoRerouteCount >= 1)
            val rerouted = session.uiState.value.activeSkiRoute
            assertNotNull(rerouted)
            assertFalse(
                "Downhill reroute must never generate uphill U-turn",
                rerouted!!.steps.any { it.maneuver.modifier == SkiManeuverModifier.U_TURN }
            )
        } finally {
            session.stopNavigation()
            locProvider.close()
            sessionScope.cancel()
        }
    }

    @Test
    fun scenarioD_midNavMarkClosedGraphOverlayReroutesAndEmitsGarminAlert() = runBlocking {
        val hub = GeoPoint(37.6420321, -119.0357243)
        val advCenter = mammoth.pois.first { it.name == "Adventure Center" }
        val dest = RouteDestination.PoiTarget(advCenter)
        val profile = RiderProfile(maxDifficulty = DifficultyTier.BLUE)
        val initialRoute = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(hub.lat, hub.lon),
            dest,
            profile
        ).routes.first()
        val firstClosable = initialRoute.steps.first { it.kind == StepKind.RUN }
        val closedId = firstClosable.primaryEntityId

        val events = Collections.synchronizedList(mutableListOf<CueEvent>())
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val startLoc = GpxReplayLocationProvider(
            listOf(GpxTrackPoint(hub.lat, hub.lon, timeMs = 1_735_000_000_000L, speedMps = 8.0f))
        ).let { it.buildLocation(0, GpxTrackPoint(hub.lat, hub.lon, timeMs = 1_735_000_000_000L, speedMps = 8.0f)) }
        val locProvider = SkiLocationProvider(initialLocation = startLoc, scope = sessionScope)
        val session = SkiNavigationSession(
            locationProvider = locProvider,
            cueScheduler = SkiCueScheduler(cueSink = CueSink { events += it }),
            graphProvider = { mammoth },
            scope = sessionScope
        )

        try {
            session.startNavigation(mammoth, initialRoute, dest, profile, GraphOverlay())
            waitUntil(timeoutMs = 5_000L) { session.uiState.value.isNavigating }

            val avoidedOverlay = GraphOverlay().withAvoided(closedId)
            val bypassed = session.rerouteForOverlayChange(
                graph = mammoth,
                destination = dest,
                profile = profile,
                overlay = avoidedOverlay,
                closedTrailName = firstClosable.name
            )

            assertNotNull("Expected valid bypass route after Avoid", bypassed)
            assertFalse(
                "Avoided entity $closedId must not appear in rerouted steps",
                bypassed!!.steps.any { closedId in it.logicalEntityIds }
            )
            val reroutedCue = events.firstOrNull { it.type == CueType.REROUTED }
            assertNotNull("Expected CueType.REROUTED emitted on Avoid", reroutedCue)
            assertTrue(reroutedCue!!.garminTitle!!.startsWith("AVOID:"))
            assertTrue(reroutedCue.garminTitle.length <= 26)
            assertTrue(reroutedCue.garminBody!!.startsWith("Via "))
            assertTrue(reroutedCue.garminBody.length <= 55)
            assertFalse(reroutedCue.spokenText.contains("Fastest"))
            assertTrue(session.uiState.value.activeSkiRoute?.canonicalEntitySignature == bypassed.canonicalEntitySignature)
        } finally {
            session.stopNavigation()
            locProvider.close()
            sessionScope.cancel()
        }
    }

    @Test
    fun scenarioE_routeSimulatorDrivesFerrostarAndSlicesCleanlyOnMidSimMarkClosed() = runBlocking {
        val hub = GeoPoint(37.6420321, -119.0357243)
        val advCenter = mammoth.pois.first { it.name == "Adventure Center" }
        val dest = RouteDestination.PoiTarget(advCenter)
        val profile = RiderProfile(maxDifficulty = DifficultyTier.BLUE)
        val initialRoute = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(hub.lat, hub.lon),
            dest,
            profile
        ).routes.first()

        val events = Collections.synchronizedList(mutableListOf<CueEvent>())
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val locProvider = SkiLocationProvider(scope = sessionScope)
        val simController = SkiRouteSimulationController(locProvider, sessionScope)
        val session = SkiNavigationSession(
            locationProvider = locProvider,
            cueScheduler = SkiCueScheduler(cueSink = CueSink { events += it }),
            graphProvider = { mammoth },
            scope = sessionScope
        )

        try {
            simController.setSpeedMultiplier(200.0)
            val uuid = session.startNavigation(mammoth, initialRoute, dest, profile, GraphOverlay())
            simController.startRouteSimulation(initialRoute, uuid)

            waitUntil(timeoutMs = 8_000L) {
                session.uiState.value.isNavigating && locProvider.isUpstreamSuppressed.value
            }
            kotlinx.coroutines.delay(350L)

            val firstClosable = session.uiState.value.currentStepMeta
                ?.takeIf { it.kind == StepKind.RUN }
                ?: initialRoute.steps.first { it.kind == StepKind.RUN }.let { s ->
                    com.malamute.ski.nav.SkiStepMeta(
                        stepId = s.stepId,
                        routeUuid = uuid,
                        kind = s.kind,
                        primaryEntityId = s.primaryEntityId,
                        logicalEntityIds = s.logicalEntityIds,
                        name = s.name,
                        pisteRef = s.pisteRef,
                        difficulty = s.difficulty,
                        distanceMeters = s.distanceMeters,
                        durationSeconds = s.durationSeconds,
                        eleDeltaMeters = s.eleDeltaMeters,
                        maneuver = s.maneuver
                    )
                }
            val avoidedOverlay = GraphOverlay().withAvoided(firstClosable.primaryEntityId)
            val bypassed = session.rerouteForOverlayChange(
                graph = mammoth,
                destination = dest,
                profile = profile,
                overlay = avoidedOverlay,
                closedTrailName = firstClosable.name
            )
            assertNotNull(bypassed)
            simController.onActiveRouteUpdated(bypassed, session.uiState.value.routeUuid)

            waitUntil(timeoutMs = 30_000L) {
                session.uiState.value.isComplete || session.uiState.value.distanceRemainingM < 40.0
            }
            assertTrue(
                "SkiCueScheduler EMA speed (${session.cueScheduler.smoothedSpeedMps}) must stay physically realistic (<14 m/s) even at 25x",
                session.cueScheduler.smoothedSpeedMps <= 14.0
            )
            val reroutedCue = events.firstOrNull { it.type == CueType.REROUTED }
            assertNotNull("Expected REROUTED cue during mid-sim Avoid", reroutedCue)
            assertTrue(reroutedCue!!.garminTitle!!.startsWith("AVOID:"))
            assertTrue(reroutedCue.garminBody!!.startsWith("Via "))
            assertFalse(reroutedCue.spokenText.contains("Fastest"))

            simController.stop()
            assertFalse("Hardware GPS upstream must be restored when simulation stops", locProvider.isUpstreamSuppressed.value)
        } finally {
            simController.stop()
            session.stopNavigation()
            locProvider.close()
            sessionScope.cancel()
        }
    }

    @Test
    fun scenarioF_skipToNextStepAdvancesActiveStepCleanlyDuringSimulation() = runBlocking {
        val hub = GeoPoint(37.6420321, -119.0357243)
        val advCenter = mammoth.pois.first { it.name == "Adventure Center" }
        val dest = RouteDestination.PoiTarget(advCenter)
        val profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        val route = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(hub.lat, hub.lon),
            dest,
            profile
        ).routes.first { it.steps.size >= 4 }

        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val locProvider = SkiLocationProvider(scope = sessionScope)
        val simController = SkiRouteSimulationController(locProvider, sessionScope)
        val session = SkiNavigationSession(
            locationProvider = locProvider,
            graphProvider = { mammoth },
            scope = sessionScope
        )

        try {
            simController.setSpeedMultiplier(1.0)
            val uuid = session.startNavigation(mammoth, route, dest, profile, GraphOverlay())
            simController.startRouteSimulation(route, uuid)

            waitUntil(timeoutMs = 8_000L) {
                session.uiState.value.isNavigating &&
                    locProvider.isUpstreamSuppressed.value &&
                    session.uiState.value.currentStepMeta != null
            }
            val initialStepId = session.uiState.value.currentStepMeta!!.stepId
            val initialIdx = route.steps.indexOfFirst { it.stepId == initialStepId }

            val skipped = session.skipToNextStep(simController)
            assertTrue("Expected skipToNextStep(simController) to succeed", skipped)

            waitUntil(timeoutMs = 5_000L) {
                session.uiState.value.currentStepMeta?.stepId != initialStepId
            }
            val advancedStepId = session.uiState.value.currentStepMeta!!.stepId
            val advancedIdx = route.steps.indexOfFirst { it.stepId == advancedStepId }
            assertTrue(
                "Expected active step index to advance past $initialIdx (got $advancedIdx)",
                advancedIdx > initialIdx
            )
            assertEquals(
                "skipToNextStep must not trigger false downhill reroutes",
                0,
                session.downhillRerouteTriggerCount
            )
            assertEquals(
                "skipToNextStep must not trigger false auto-reroutes",
                0,
                session.acceptedAutoRerouteCount
            )

            simController.stop()
            assertFalse("Hardware GPS upstream must be restored when simulation stops", locProvider.isUpstreamSuppressed.value)
        } finally {
            simController.stop()
            session.stopNavigation()
            locProvider.close()
            sessionScope.cancel()
        }
    }

    @Test
    fun scenarioG_repeatCueReturnsLiveCueEventAndReflectsUpdatedDistance() = runBlocking {
        val advCenter = mammoth.pois.first { it.name == "Adventure Center" }
        val dest = RouteDestination.PoiTarget(advCenter)
        val profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        val route = mammoth.edges
            .asSequence()
            .filter {
                it.edgeKind == EdgeKind.RUN &&
                    it.lengthM >= 150.0 &&
                    !com.malamute.ski.routing.RouteStepBuilder.isUnnamedEntity(it.name) &&
                    it.coords.size >= 2
            }
            .mapNotNull { edge ->
                val p = GeoMath.slicePolyline(edge.coords, 0.15, 0.15).firstOrNull() ?: return@mapNotNull null
                SkiRouter.route(mammoth, RouteOrigin.SurfacePoint(p.lat, p.lon), dest, profile)
                    .routes
                    .firstOrNull { r ->
                        r.steps.size >= 3 &&
                            r.steps[0].kind == StepKind.RUN &&
                            r.steps[0].geometry.size >= 2 &&
                            r.steps[0].distanceMeters >= 120.0
                    }
            }
            .firstOrNull()
            ?: error("Expected Mammoth route starting on >= 120m RUN step")

        val firstStep = route.steps[0]
        val startPt = firstStep.geometry.first()
        val midPt = GeoMath.slicePolyline(firstStep.geometry, 0.55, 0.55).first()
        val bearing = GeoMath.bearingDegrees(startPt.lat, startPt.lon, firstStep.geometry.last().lat, firstStep.geometry.last().lon).toFloat()

        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val startLoc = GpxReplayLocationProvider(emptyList()).buildLocation(
            0,
            GpxTrackPoint(startPt.lat, startPt.lon, timeMs = 1_735_000_000_000L, speedMps = 14.0f, bearingDeg = bearing)
        )
        val locProvider = SkiLocationProvider(initialLocation = startLoc, scope = sessionScope)
        val session = SkiNavigationSession(
            locationProvider = locProvider,
            graphProvider = { mammoth },
            scope = sessionScope
        )

        try {
            session.startNavigation(mammoth, route, dest, profile, GraphOverlay())
            waitUntil(timeoutMs = 5_000L) {
                session.uiState.value.isNavigating && session.uiState.value.currentStepMeta?.stepId == firstStep.stepId
            }
            val initialDist = session.uiState.value.distanceToNextManeuverM

            val closerLoc = GpxReplayLocationProvider(emptyList()).buildLocation(
                0,
                GpxTrackPoint(midPt.lat, midPt.lon, timeMs = 1_735_000_005_000L, speedMps = 14.0f, bearingDeg = bearing)
            )
            locProvider.emitLocation(closerLoc)
            waitUntil(timeoutMs = 5_000L) {
                session.uiState.value.currentStepMeta?.stepId == firstStep.stepId &&
                    session.uiState.value.distanceToNextManeuverM < initialDist - 10.0
            }

            val repeated = session.repeatCue()
            assertNotNull("Expected SkiNavigationSession.repeatCue() to return live CueEvent", repeated)
            assertTrue("Expected repeat CueEvent flag", repeated!!.isRepeat)
            assertEquals(firstStep.stepId, repeated.stepUuid)
            assertTrue("Expected non-blank spoken text", repeated.spokenText.isNotBlank())
            assertTrue(
                "Expected repeated distance (${repeated.distanceMeters}) < initial ($initialDist) and near live distance (${session.uiState.value.distanceToNextManeuverM})",
                repeated.distanceMeters < initialDist - 10.0 &&
                    kotlin.math.abs(repeated.distanceMeters - session.uiState.value.distanceToNextManeuverM) <= 10.0
            )
        } finally {
            session.stopNavigation()
            locProvider.close()
            sessionScope.cancel()
        }
    }

    @Test
    fun scenarioH_visualPuckUsesUnsnappedRawGpsWhileProgressUsesSnappedLocation() = runBlocking {
        val advCenter = mammoth.pois.first { it.name == "Adventure Center" }
        val dest = RouteDestination.PoiTarget(advCenter)
        val profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        val route = mammoth.edges
            .asSequence()
            .filter {
                it.edgeKind == EdgeKind.RUN &&
                    it.lengthM >= 180.0 &&
                    !com.malamute.ski.routing.RouteStepBuilder.isUnnamedEntity(it.name) &&
                    it.coords.size >= 2
            }
            .mapNotNull { edge ->
                val p = GeoMath.slicePolyline(edge.coords, 0.1, 0.1).firstOrNull() ?: return@mapNotNull null
                SkiRouter.route(mammoth, RouteOrigin.SurfacePoint(p.lat, p.lon), dest, profile)
                    .routes
                    .firstOrNull { r ->
                        r.steps.size >= 3 &&
                            r.steps[0].kind == StepKind.RUN &&
                            r.steps[0].geometry.size >= 2 &&
                            r.steps[0].distanceMeters >= 150.0
                    }
            }
            .firstOrNull()
            ?: error("Expected Mammoth route starting on >= 150m RUN step")

        val firstStep = route.steps[0]
        val startPt = firstStep.geometry.first()
        val midProj = GeoMath.projectPointOntoPolyline(
            GeoMath.slicePolyline(firstStep.geometry, 0.45, 0.45).first().lat,
            GeoMath.slicePolyline(firstStep.geometry, 0.45, 0.45).first().lon,
            firstStep.geometry
        )
        val midOnTrail = GeoMath.slicePolyline(firstStep.geometry, 0.45, 0.45).first()
        val trailBearing = midProj.segmentBearingDeg
        // 25m lateral offset stays well inside 55m offRouteThresholdRunM (NoDeviation) so Ferrostar snaps progress
        val offCenterRawPt = offsetPoint(midOnTrail, (trailBearing + 90.0) % 360.0, 25.0)
        val rawCourseDeg = ((trailBearing + 35.0) % 360.0).toFloat()

        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val gpxFactory = GpxReplayLocationProvider(emptyList())
        val startLoc = gpxFactory.buildLocation(
            0,
            GpxTrackPoint(startPt.lat, startPt.lon, timeMs = 1_735_000_000_000L, speedMps = 12.0f, bearingDeg = trailBearing.toFloat())
        )
        val locProvider = SkiLocationProvider(initialLocation = startLoc, scope = sessionScope)
        val session = SkiNavigationSession(
            locationProvider = locProvider,
            config = SkiNavigationConfig(minimumTimeBeforeRecalculation = 0.milliseconds),
            graphProvider = { mammoth },
            scope = sessionScope
        )

        try {
            session.startNavigation(mammoth, route, dest, profile, GraphOverlay())
            waitUntil(timeoutMs = 5_000L) {
                session.uiState.value.isNavigating && session.uiState.value.currentStepMeta?.stepId == firstStep.stepId
            }
            val initialDist = session.uiState.value.distanceToNextManeuverM

            val offCenterLoc = gpxFactory.buildLocation(
                1,
                GpxTrackPoint(offCenterRawPt.lat, offCenterRawPt.lon, timeMs = 1_735_000_005_000L, speedMps = 12.0f, bearingDeg = rawCourseDeg)
            )
            locProvider.emitLocation(offCenterLoc)
            waitUntil(timeoutMs = 5_000L) {
                val pt = session.uiState.value.userGeoPoint ?: return@waitUntil false
                GeoMath.haversineMeters(pt.lat, pt.lon, offCenterRawPt.lat, offCenterRawPt.lon) < 2.0 &&
                    session.uiState.value.distanceToNextManeuverM < initialDist - 15.0
            }

            val snap = session.uiState.value
            val puck = snap.userGeoPoint!!
            val distFromRaw = GeoMath.haversineMeters(puck.lat, puck.lon, offCenterRawPt.lat, offCenterRawPt.lon)
            val distFromTrail = GeoMath.projectPointOntoPolyline(puck.lat, puck.lon, firstStep.geometry).distanceM
            assertTrue("Visual puck must track unsnapped raw GPS (<2m away), was ${distFromRaw}m", distFromRaw < 2.0)
            assertTrue("Visual puck must remain unsnapped (~25m off trail centerline), was ${distFromTrail}m", distFromTrail >= 18.0)
            assertEquals("Expected zero reroutes within 25m corridor", 0, session.downhillRerouteTriggerCount)
            assertFalse("Expected NoDeviation inside 25m corridor", snap.isOffRoute)
            assertTrue(
                "Ferrostar distanceToNextManeuverM (${snap.distanceToNextManeuverM}m) must reflect snapped progress below initial (${initialDist}m)",
                snap.distanceToNextManeuverM < initialDist - 15.0
            )
        } finally {
            session.stopNavigation()
            locProvider.close()
            sessionScope.cancel()
        }
    }

    @Test
    fun scenarioI_detourMidRunOver50mFromHubsFallsBackDownstreamWithoutCorruptingOverlay() = runBlocking {
        val baseDest = mammoth.baseDestination!!.toRouteDestination()
        val profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK)

        var chosenSetup: Triple<com.malamute.ski.routing.SkiRoute, String, DetourCandidate>? = null
        val runEdges = mammoth.edges.filter {
            it.edgeKind == EdgeKind.RUN &&
                it.lengthM >= 180.0 &&
                !RouteStepBuilder.isUnnamedEntity(it.name) &&
                it.coords.size >= 2
        }
        for (edge in runEdges) {
            val pt = GeoMath.slicePolyline(edge.coords, 0.15, 0.15).firstOrNull() ?: continue
            if (!isFarFromOtherSurfaceEdges(mammoth, pt.lat, pt.lon, edge.logicalEntityId, 58.0)) continue
            val res = SkiRouter.route(mammoth, RouteOrigin.SurfacePoint(pt.lat, pt.lon), baseDest, profile)
            val route = res.routes.firstOrNull() ?: continue
            val s0 = route.steps.firstOrNull() ?: continue
            if (s0.kind != StepKind.RUN || s0.primaryEntityId != edge.logicalEntityId) continue
            val downstream = route.steps.drop(1).mapNotNull { step ->
                if (step.kind == StepKind.ARRIVE || step.kind == StepKind.WALK || step.primaryEntityId.isBlank()) {
                    null
                } else {
                    DetourCandidate(step.logicalEntityIds, step.primaryEntityId, step.name, step.difficulty, step.kind == StepKind.LIFT)
                }
            }.distinctBy { it.primaryEntityId }
            val bypassWinner = downstream.firstOrNull { cand ->
                val ov = GraphOverlay().withAvoided(cand.primaryEntityId)
                SkiRouter.route(mammoth, RouteOrigin.SurfacePoint(pt.lat, pt.lon, isActiveDescent = true), baseDest, profile, ov).routes.isNotEmpty()
            }
            if (bypassWinner != null) {
                chosenSetup = Triple(route, edge.logicalEntityId, bypassWinner)
                break
            }
        }
        val (initialRoute, soloEntityId, expectedWinner) = chosenSetup
            ?: error("Expected Mammoth >58m isolated run with bypassable downstream step")

        val events = Collections.synchronizedList(mutableListOf<CueEvent>())
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val locProvider = SkiLocationProvider(scope = sessionScope)
        val simController = SkiRouteSimulationController(locProvider, sessionScope)
        val session = SkiNavigationSession(
            locationProvider = locProvider,
            cueScheduler = SkiCueScheduler(cueSink = CueSink { events += it }),
            graphProvider = { mammoth },
            scope = sessionScope
        )

        try {
            simController.setSpeedMultiplier(1.0)
            val initialUuid = session.startNavigation(mammoth, initialRoute, baseDest, profile, GraphOverlay())
            simController.startRouteSimulation(initialRoute, initialUuid)
            waitUntil(timeoutMs = 8_000L) {
                session.uiState.value.isNavigating &&
                    session.uiState.value.currentStepMeta != null &&
                    locProvider.latestRawLocation.value != null
            }

            val s0 = initialRoute.steps.first()
            val curCand = DetourCandidate(s0.logicalEntityIds, s0.primaryEntityId, s0.name, s0.difficulty, false)
            val downstream = initialRoute.steps.drop(1).mapNotNull { step ->
                if (step.kind == StepKind.ARRIVE || step.kind == StepKind.WALK || step.primaryEntityId.isBlank()) {
                    null
                } else {
                    DetourCandidate(step.logicalEntityIds, step.primaryEntityId, step.name, step.difficulty, step.kind == StepKind.LIFT)
                }
            }
            val plan = selectDetourCandidates(StepKind.RUN, curCand, downstream) as DetourCandidatePlan.Candidates
            assertEquals(soloEntityId, plan.items.first().primaryEntityId)

            // 1. Self-block on isolated >50m run returns null without mutating session/overlay
            val selfBlockedOverlay = GraphOverlay().withAvoided(soloEntityId)
            val selfBlockedRoute = session.computeRouteForOverlayChange(mammoth, baseDest, profile, selfBlockedOverlay)
            assertTrue("Expected self-block >50m from hubs to yield null", selfBlockedRoute == null)
            assertEquals(initialUuid, session.uiState.value.routeUuid)

            // 2. Fallback scans downstream candidates cleanly and avoids only the winning downstream step
            var winnerCand: DetourCandidate? = null
            var winnerOverlay: GraphOverlay? = null
            var winnerRoute: com.malamute.ski.routing.SkiRoute? = null
            for (cand in plan.items) {
                var ov = GraphOverlay()
                for (eid in filterAvoidableEntityIds(cand.idsToAvoid, cand.primaryEntityId)) {
                    ov = ov.withAvoided(eid)
                }
                val r = session.computeRouteForOverlayChange(mammoth, baseDest, profile, ov)
                if (r != null) {
                    winnerCand = cand
                    winnerOverlay = ov
                    winnerRoute = r
                    break
                }
            }
            assertNotNull("Expected downstream fallback candidate to succeed", winnerRoute)
            assertFalse("Winning overlay must NOT retain unroutable self-block", soloEntityId in winnerOverlay!!.avoidedEntityIds)
            assertEquals(expectedWinner.primaryEntityId, winnerCand!!.primaryEntityId)

            val newUuid = session.applyOverlayReroute(
                graph = mammoth,
                destination = baseDest,
                profile = profile,
                overlay = winnerOverlay,
                newRoute = winnerRoute!!,
                closedTrailName = winnerCand.name
            )
            simController.onActiveRouteUpdated(session.uiState.value.activeSkiRoute, newUuid)

            assertTrue("Expected routeUuid to change on DETOUR", newUuid != initialUuid)
            assertTrue("Expected activeSkiRoute to update", session.uiState.value.activeSkiRoute?.canonicalEntitySignature == winnerRoute.canonicalEntitySignature)
            assertFalse(
                "Avoided downstream step must be excluded from new route",
                session.uiState.value.activeSkiRoute!!.steps.any { winnerCand.primaryEntityId in it.logicalEntityIds }
            )
            assertTrue(events.any { it.type == CueType.REROUTED && it.closedTrailName == winnerCand.name })
        } finally {
            simController.stop()
            session.stopNavigation()
            locProvider.close()
            sessionScope.cancel()
        }
    }

    @Test
    fun scenarioJ_detourOnLiftSkipsLiftAndWalkToDownstreamRunAndPausedSimUpdatesImmediately() = runBlocking {
        val baseDest = mammoth.baseDestination!!.toRouteDestination()
        val profile = RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK)

        var chosenLiftSetup: Triple<com.malamute.ski.routing.SkiRoute, DetourCandidate, GraphOverlay>? = null
        val rideEdges = mammoth.edges.filter { it.edgeKind == EdgeKind.LIFT_RIDE && it.eleDeltaM > 80.0 }
        for (ride in rideEdges) {
            val board = mammoth.edges.firstOrNull {
                it.edgeKind == EdgeKind.LIFT_BOARD && it.logicalEntityId == ride.logicalEntityId
            } ?: continue
            val res = SkiRouter.route(mammoth, RouteOrigin.GraphNodeOrigin(board.fromNode), baseDest, profile)
            val route = res.routes.firstOrNull { r ->
                r.steps.size >= 3 && r.steps[0].kind == StepKind.LIFT &&
                    r.steps.drop(1).any { it.kind == StepKind.RUN }
            } ?: continue
            val liftStep = route.steps[0]
            val downstream = route.steps.drop(1).mapNotNull { step ->
                if (step.kind == StepKind.ARRIVE || step.kind == StepKind.WALK || step.primaryEntityId.isBlank()) {
                    null
                } else {
                    DetourCandidate(step.logicalEntityIds, step.primaryEntityId, step.name, step.difficulty, step.kind == StepKind.LIFT)
                }
            }.distinctBy { it.primaryEntityId }
            val liftPt = GeoMath.slicePolyline(liftStep.geometry, 0.25, 0.25).firstOrNull() ?: continue
            val winner = downstream.firstOrNull { cand ->
                val ov = GraphOverlay().withAvoided(cand.primaryEntityId)
                SkiRouter.route(
                    mammoth,
                    RouteOrigin.MidLift(liftStep.primaryEntityId, lat = liftPt.lat, lon = liftPt.lon, liftEntityIds = liftStep.logicalEntityIds),
                    baseDest,
                    profile,
                    ov
                ).routes.isNotEmpty()
            }
            if (winner != null) {
                chosenLiftSetup = Triple(route, winner, GraphOverlay().withAvoided(winner.primaryEntityId))
                break
            }
        }
        val (liftRoute, expectedDownstream, _) = chosenLiftSetup
            ?: error("Expected Mammoth LIFT -> ... -> RUN route with bypassable downstream run")

        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val locProvider = SkiLocationProvider(scope = sessionScope)
        val simController = SkiRouteSimulationController(locProvider, sessionScope)
        val session = SkiNavigationSession(
            locationProvider = locProvider,
            graphProvider = { mammoth },
            scope = sessionScope
        )

        try {
            simController.setSpeedMultiplier(1.0)
            val initialUuid = session.startNavigation(mammoth, liftRoute, baseDest, profile, GraphOverlay())
            simController.startRouteSimulation(liftRoute, initialUuid)

            waitUntil(timeoutMs = 8_000L) {
                session.uiState.value.isNavigating &&
                    session.uiState.value.currentStepMeta?.kind == StepKind.LIFT &&
                    locProvider.latestRawLocation.value != null
            }

            // Pause simulation before triggering DETOUR
            assertTrue(simController.togglePause())
            assertTrue(simController.isPaused.value)
            kotlinx.coroutines.delay(100L)
            val locBeforeDetour = locProvider.latestRawLocation.value

            val liftStep = liftRoute.steps.first()
            val curLiftCand = DetourCandidate(liftStep.logicalEntityIds, liftStep.primaryEntityId, liftStep.name, liftStep.difficulty, true)
            val downstream = liftRoute.steps.drop(1).mapNotNull { step ->
                if (step.kind == StepKind.ARRIVE || step.kind == StepKind.WALK || step.primaryEntityId.isBlank()) {
                    null
                } else {
                    DetourCandidate(step.logicalEntityIds, step.primaryEntityId, step.name, step.difficulty, step.kind == StepKind.LIFT)
                }
            }
            val plan = selectDetourCandidates(StepKind.LIFT, curLiftCand, downstream) as DetourCandidatePlan.Candidates
            assertFalse("DETOUR on LIFT must NOT include the lift being ridden", plan.items.any { it.primaryEntityId == liftStep.primaryEntityId })

            var winnerCand: DetourCandidate? = null
            var winnerOverlay: GraphOverlay? = null
            var winnerRoute: com.malamute.ski.routing.SkiRoute? = null
            for (cand in plan.items) {
                var ov = GraphOverlay()
                for (eid in filterAvoidableEntityIds(cand.idsToAvoid, cand.primaryEntityId)) {
                    ov = ov.withAvoided(eid)
                }
                val r = session.computeRouteForOverlayChange(mammoth, baseDest, profile, ov)
                if (r != null) {
                    winnerCand = cand
                    winnerOverlay = ov
                    winnerRoute = r
                    break
                }
            }
            assertNotNull("Expected MidLift downstream DETOUR route", winnerRoute)
            assertEquals(expectedDownstream.primaryEntityId, winnerCand!!.primaryEntityId)

            val newUuid = session.applyOverlayReroute(
                graph = mammoth,
                destination = baseDest,
                profile = profile,
                overlay = winnerOverlay!!,
                newRoute = winnerRoute!!,
                closedTrailName = winnerCand.name
            )
            simController.onActiveRouteUpdated(session.uiState.value.activeSkiRoute, newUuid)

            // Wait for immediate paused location emission & Ferrostar snapshot refresh
            waitUntil(timeoutMs = 5_000L) {
                val loc = locProvider.latestRawLocation.value
                loc != null && loc.time > (locBeforeDetour?.time ?: 0L)
            }
            assertTrue("Paused state must be preserved across paused DETOUR", simController.isPaused.value)
            assertTrue("routeUuid must change on paused DETOUR", session.uiState.value.routeUuid != initialUuid)
            assertEquals(winnerRoute.canonicalEntitySignature, session.uiState.value.activeSkiRoute?.canonicalEntitySignature)

            // Unpause and verify simulation continues running cleanly
            assertFalse(simController.togglePause())
            kotlinx.coroutines.delay(250L)
            assertTrue(simController.isSimulating.value)
        } finally {
            simController.stop()
            session.stopNavigation()
            locProvider.close()
            sessionScope.cancel()
        }
    }

    @Test
    fun scenarioK_gpxReplayDetourUpdatesActiveRouteAndOnRouteRawDriftUsesSnappedLocation() = runBlocking {
        val hub = GeoPoint(37.6420321, -119.0357243)
        val advCenter = mammoth.pois.first { it.name == "Adventure Center" }
        val dest = RouteDestination.PoiTarget(advCenter)
        val profile = RiderProfile(maxDifficulty = DifficultyTier.BLUE)
        val initialRoute = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(hub.lat, hub.lon),
            dest,
            profile
        ).routes.first { it.steps.any { s -> s.kind == StepKind.RUN } }
        val runStep = initialRoute.steps.first { it.kind == StepKind.RUN }

        // Build GPX track along runStep with a 42m lateral GPS drift point (still <= 55m offRouteThresholdRunM -> on-route!)
        val pts = ArrayList<GpxTrackPoint>()
        var simTimeMs = 1_735_000_000_000L
        val s0 = runStep.geometry.first()
        val sMid = GeoMath.slicePolyline(runStep.geometry, 0.35, 0.35).first()
        val segProj = GeoMath.projectPointOntoPolyline(sMid.lat, sMid.lon, runStep.geometry)
        val drifted42m = offsetPoint(sMid, (segProj.segmentBearingDeg + 90.0) % 360.0, 42.0)
        pts += GpxTrackPoint(s0.lat, s0.lon, timeMs = simTimeMs, speedMps = 10.0f, bearingDeg = segProj.segmentBearingDeg.toFloat())
        simTimeMs += 3000L
        for (k in 0..8) {
            pts += GpxTrackPoint(drifted42m.lat, drifted42m.lon, timeMs = simTimeMs, speedMps = 10.0f, bearingDeg = segProj.segmentBearingDeg.toFloat())
            simTimeMs += 2000L
        }

        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val locProvider = SkiLocationProvider(scope = sessionScope)
        val simController = SkiRouteSimulationController(locProvider, sessionScope)
        val session = SkiNavigationSession(
            locationProvider = locProvider,
            graphProvider = { mammoth },
            scope = sessionScope
        )

        try {
            simController.setSpeedMultiplier(1.0)
            val initialUuid = session.startNavigation(mammoth, initialRoute, dest, profile, GraphOverlay())
            simController.startGpxReplay(pts)

            waitUntil(timeoutMs = 8_000L) {
                val snap = session.uiState.value
                val pt = snap.userGeoPoint ?: return@waitUntil false
                snap.isNavigating &&
                    !snap.isOffRoute &&
                    GeoMath.haversineMeters(pt.lat, pt.lon, drifted42m.lat, drifted42m.lon) < 5.0
            }

            // Pick a bypassable step on initialRoute (curStep or downstream)
            val candidates = initialRoute.steps.mapNotNull { step ->
                if (step.kind == StepKind.ARRIVE || step.kind == StepKind.WALK || step.primaryEntityId.isBlank()) {
                    null
                } else {
                    DetourCandidate(step.logicalEntityIds, step.primaryEntityId, step.name, step.difficulty, step.kind == StepKind.LIFT)
                }
            }.distinctBy { it.primaryEntityId }

            var rerouted: com.malamute.ski.routing.SkiRoute? = null
            var avoidedName = ""
            for (cand in candidates) {
                val ov = GraphOverlay().withAvoided(cand.primaryEntityId)
                val r = session.rerouteForOverlayChange(mammoth, dest, profile, ov, closedTrailName = cand.name)
                if (r != null) {
                    rerouted = r
                    avoidedName = cand.name
                    break
                }
            }
            assertNotNull("Expected DETOUR during GPX replay (even at 42m on-route GPS drift) to find bypass", rerouted)
            simController.onActiveRouteUpdated(session.uiState.value.activeSkiRoute, session.uiState.value.routeUuid)

            assertTrue("Expected routeUuid to update during GPX replay DETOUR ($avoidedName)", session.uiState.value.routeUuid != initialUuid)
            assertEquals(rerouted!!.canonicalEntitySignature, session.uiState.value.activeSkiRoute?.canonicalEntitySignature)
        } finally {
            simController.stop()
            session.stopNavigation()
            locProvider.close()
            sessionScope.cancel()
        }
    }

    private fun isFarFromOtherSurfaceEdges(
        graph: SkiGraph,
        lat: Double,
        lon: Double,
        excludedEntityId: String,
        minDistM: Double
    ): Boolean {
        val pad = 0.0012
        for (ei in graph.surfaceEdgeIndices) {
            if (lat < graph.edgeMinLat[ei] - pad || lat > graph.edgeMaxLat[ei] + pad ||
                lon < graph.edgeMinLon[ei] - pad || lon > graph.edgeMaxLon[ei] + pad
            ) {
                continue
            }
            val e = graph.edges[ei]
            if (e.logicalEntityId == excludedEntityId) continue
            if (e.edgeKind == EdgeKind.RUN || e.edgeKind == EdgeKind.WALK_CONNECTOR) {
                if (GeoMath.projectPointOntoPolyline(lat, lon, e.coords).distanceM <= minDistM) {
                    return false
                }
            }
        }
        return true
    }

    private fun isFarFromRunEdges(graph: SkiGraph, lat: Double, lon: Double, minDistM: Double): Boolean {
        val pad = 0.0012
        for (ei in graph.surfaceEdgeIndices) {
            if (lat < graph.edgeMinLat[ei] - pad || lat > graph.edgeMaxLat[ei] + pad ||
                lon < graph.edgeMinLon[ei] - pad || lon > graph.edgeMaxLon[ei] + pad
            ) {
                continue
            }
            val e = graph.edges[ei]
            if (e.edgeKind == EdgeKind.RUN || e.edgeKind == EdgeKind.WALK_CONNECTOR) {
                if (GeoMath.projectPointOntoPolyline(lat, lon, e.coords).distanceM <= minDistM) {
                    return false
                }
            }
        }
        return true
    }

    private suspend fun waitUntil(timeoutMs: Long, condition: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!condition()) {
                kotlinx.coroutines.delay(50L)
            }
        }
    }

    private fun offsetPoint(origin: GeoPoint, bearingDeg: Double, distanceMeters: Double): GeoPoint {
        val R = 6_371_000.0
        val lat1 = Math.toRadians(origin.lat)
        val lon1 = Math.toRadians(origin.lon)
        val brng = Math.toRadians(bearingDeg)
        val dr = distanceMeters / R
        val lat2 = kotlin.math.asin(sin(lat1) * cos(dr) + cos(lat1) * sin(dr) * cos(brng))
        val lon2 = lon1 + kotlin.math.atan2(
            sin(brng) * sin(dr) * cos(lat1),
            cos(dr) - sin(lat1) * sin(lat2)
        )
        return GeoPoint(Math.toDegrees(lat2), Math.toDegrees(lon2))
    }

    private fun buildGpxXml(pts: List<GpxTrackPoint>): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<gpx version=\"1.1\" creator=\"malamute-replay-test\">\n<trk><trkseg>\n")
        for (p in pts) {
            val iso = java.time.Instant.ofEpochMilli(p.timeMs).toString()
            append(String.format(Locale.US, "  <trkpt lat=\"%.7f\" lon=\"%.7f\">", p.lat, p.lon))
            p.eleM?.let { append(String.format(Locale.US, "<ele>%.1f</ele>", it)) }
            append("<time>$iso</time>")
            p.speedMps?.let { append(String.format(Locale.US, "<speed>%.2f</speed>", it)) }
            p.bearingDeg?.let { append(String.format(Locale.US, "<course>%.1f</course>", it)) }
            append("</trkpt>\n")
        }
        append("</trkseg></trk>\n</gpx>\n")
    }
}
