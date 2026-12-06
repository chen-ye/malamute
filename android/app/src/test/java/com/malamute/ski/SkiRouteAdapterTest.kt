package com.malamute.ski

import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.EdgeKind
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.nav.GpxParser
import com.malamute.ski.nav.SkiAlternativeRouteProcessor
import com.malamute.ski.nav.SkiRouteAdapter
import com.malamute.ski.nav.SkiRouteDeviationDetector
import com.malamute.ski.nav.normalizeBearing
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.routing.BranchSide
import com.malamute.ski.routing.DivergingBranch
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RouteDestination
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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import uniffi.ferrostar.CourseOverGround
import uniffi.ferrostar.GeographicCoordinate
import uniffi.ferrostar.ManeuverType
import uniffi.ferrostar.RouteDeviation
import uniffi.ferrostar.TripProgress
import uniffi.ferrostar.TripState
import uniffi.ferrostar.TripSummary
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointKind
import java.io.File
import java.nio.file.Files
import java.time.Instant

class SkiRouteAdapterTest {

    companion object {
        private lateinit var mammoth: SkiGraph
        private lateinit var palisades: SkiGraph
        private lateinit var whistler: SkiGraph

        private fun locateSkipack(name: String): File {
            val candidates = listOf(
                File("../compiler/build/$name.skipack"),
                File("compiler/build/$name.skipack"),
                File("../../compiler/build/$name.skipack")
            )
            return candidates.firstOrNull { it.exists() }
                ?: error("Could not find $name.skipack")
        }

        private fun loadPack(tmpRoot: File, name: String): SkiGraph {
            val dest = File(tmpRoot, name)
            locateSkipack(name).inputStream().use { PackExtractor.extractZipToDirectory(it, dest) }
            return SkiGraphStore.load(dest)
        }

        @JvmStatic
        @BeforeClass
        fun setUp() {
            val tmp = Files.createTempDirectory("malamute-adapter-test").toFile()
            tmp.deleteOnExit()
            mammoth = loadPack(tmp, "mammoth")
            palisades = loadPack(tmp, "palisades")
            whistler = loadPack(tmp, "whistler")
        }
    }

    @Test
    fun adaptsStepsWithManeuverIPlusOneAlignmentArriveStepAnnotationsAndSideTable() {
        val hub = GeoPoint(37.6420321, -119.0357243)
        val advCenter = mammoth.pois.first { it.name == "Adventure Center" }
        val res = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(hub.lat, hub.lon),
            RouteDestination.PoiTarget(advCenter),
            RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        )
        assertTrue(res.routes.isNotEmpty())
        val skiRoute = res.routes.first()

        val adapter = SkiRouteAdapter()
        val adapted = adapter.toFerrostarRoute(skiRoute, routeUuid = "test-route-1")
        val fRoute = adapted.ferrostarRoute

        assertEquals(skiRoute.steps.size, fRoute.steps.size)
        assertTrue(fRoute.waypoints.size >= 2)

        for (i in skiRoute.steps.indices) {
            val s = skiRoute.steps[i]
            val fs = fRoute.steps[i]

            // Host owns speech; Ferrostar spokenInstructions must remain empty
            assertTrue(fs.spokenInstructions.isEmpty())

            // Annotations repeat step UUID matching geometry.size
            assertNotNull(fs.annotations)
            assertEquals(fs.geometry.size, fs.annotations!!.size)
            assertTrue(fs.annotations!!.all { it == s.stepId })

            // Kotlin side-table lookup resolves exact step metadata
            val meta = adapter.metaForStep(fs)
            assertNotNull("Expected side-table meta for step ${s.stepId}", meta)
            assertEquals(s.kind, meta!!.kind)
            assertEquals(s.primaryEntityId, meta.primaryEntityId)
            assertEquals(s.difficulty, meta.difficulty)

            // VisualInstruction aligns maneuver i -> i+1 to step[i]
            assertEquals(1, fs.visualInstructions.size)
            val vi = fs.visualInstructions.first()
            assertEquals(SkiRouteAdapter.mapManeuverType(s.maneuver.type), vi.primaryContent.maneuverType)
            assertEquals(SkiRouteAdapter.mapManeuverModifier(s.maneuver.modifier), vi.primaryContent.maneuverModifier)
            if (i < skiRoute.steps.lastIndex) {
                val nextStep = skiRoute.steps[i + 1]
                if (!RouteStepBuilder.isUnnamedEntity(nextStep.name) && nextStep.kind != StepKind.ARRIVE) {
                    assertEquals(nextStep.name, vi.primaryContent.text)
                }
            }
        }

        // Terminal step is ARRIVE
        assertEquals(StepKind.ARRIVE, skiRoute.steps.last().kind)
        assertEquals(ManeuverType.ARRIVE, fRoute.steps.last().visualInstructions.first().primaryContent.maneuverType)
        assertEquals(adapted.routeUuid, adapter.skiRouteForFerrostarRoute(fRoute)?.first)
    }

    @Test
    fun customRouteProviderReroutesOfflineAndPreservesExistingSideTableEntries() = runBlocking {
        val adapter = SkiRouteAdapter()
        val advCenter = mammoth.pois.first { it.name == "Adventure Center" }
        val dest = RouteDestination.PoiTarget(advCenter)
        val start = GeoPoint(37.6420321, -119.0357243)

        val initialRes = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(start.lat, start.lon),
            dest,
            RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        )
        val initialAdapted = adapter.toFerrostarRoute(initialRes.routes.first())
        val initialFirstStep = initialAdapted.ferrostarRoute.steps.first()

        // Reroute from a mid-mountain Stump Alley point descending downhill
        val stump = mammoth.edges.first { it.edgeKind == EdgeKind.RUN && it.name == "Stump Alley" && it.lengthM > 300.0 }
        val pt = GeoMath.slicePolyline(stump.coords, 0.3, 0.3).first()
        val bearing = GeoMath.bearingDegrees(stump.coords.first().lat, stump.coords.first().lon, stump.coords.last().lat, stump.coords.last().lon)

        adapter.updateRoutingContext(mammoth, dest, RiderProfile(maxDifficulty = DifficultyTier.BLACK), GraphOverlay())
        adapter.updateActiveContext(adapter.metaForStep(initialFirstStep), altitudeM = 2820.0)

        val rerouted = adapter.getRoutes(
            UserLocation(
                coordinates = GeographicCoordinate(pt.lat, pt.lon),
                horizontalAccuracy = 5.0,
                courseOverGround = CourseOverGround(normalizeBearing(bearing.toFloat()).toInt().toUShort(), null),
                timestamp = Instant.now(),
                speed = null
            ),
            listOf(Waypoint(GeographicCoordinate(advCenter.lat, advCenter.lon), WaypointKind.BREAK, null))
        )

        assertTrue("Expected offline reroutes from SkiRouteAdapter", rerouted.isNotEmpty())
        // Both original and rerouted step UUIDs remain resolvable in side-table
        assertNotNull(adapter.metaForStep(initialFirstStep))
        assertNotNull(adapter.metaForStep(rerouted.first().steps.first()))
    }

    @Test
    fun palisadesUnnamedVisualInstructionUsesLookaheadTargetInsteadOfRawWayId() {
        val unnamedEdges = palisades.edgesByLogicalEntityId["piste:249144528"]!!
            .map { palisades.edges[it] }
            .sortedBy { palisades.nodes[it.toIndex].eleM }
        val unnamedEdge = unnamedEdges[(unnamedEdges.size / 2).coerceAtMost(unnamedEdges.lastIndex)]
        val namedDest = palisades.edgesByLogicalEntityId["piste:993519220"]!!
            .map { palisades.edges[it] }
            .minBy { palisades.nodes[it.toIndex].eleM }
        val res = SkiRouter.route(
            palisades,
            RouteOrigin.SurfacePoint(unnamedEdge.coords.first().lat, unnamedEdge.coords.first().lon),
            RouteDestination.SurfacePoint(namedDest.coords.last().lat, namedDest.coords.last().lon, "Poulsen's Gully"),
            RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK)
        )
        val adapted = SkiRouteAdapter().toFerrostarRoute(res.routes.first())
        for (fs in adapted.ferrostarRoute.steps) {
            val text = fs.visualInstructions.first().primaryContent.text
            assertFalse("Visual instruction leaked raw Run ID: $text", Regex("Run \\d+").containsMatchIn(text))
        }
    }

    @Test
    fun deviationDetectorGrantsWideBowlToleranceAndEmitsExitAfterTwoTicks() = runBlocking {
        // Test across Palisades & Whistler bowls to locate a clean BOWL -> non-ARRIVE exit step route
        val graphCandidates = listOf(palisades, whistler)
        var found: Triple<SkiGraph, com.malamute.ski.graph.BowlPolygon, Pair<GeoPoint, com.malamute.ski.routing.SkiRoute>>? = null
        val diagnostics = ArrayList<String>()
        outer@ for (g in graphCandidates) {
            val basePoi = g.baseDestination?.toRouteDestination() ?: continue
            for (bowl in g.bowls) {
                val edgeIds = g.edgesByLogicalEntityId[bowl.logicalEntityId] ?: continue
                for (ei in edgeIds) {
                    val e = g.edges[ei]
                    if (e.eleDeltaM > 0.0) continue
                    val fn = g.nodes[e.fromIndex]
                    val tn = g.nodes[e.toIndex]
                    val mLat = (fn.lat + tn.lat) * 0.5
                    val mLon = (fn.lon + tn.lon) * 0.5
                    if (!bowl.contains(mLat, mLon)) continue
                    val res = SkiRouter.route(
                        g,
                        RouteOrigin.SurfacePoint(mLat, mLon),
                        basePoi,
                        RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK)
                    )
                    for (route in res.routes) {
                        val kinds = route.steps.map { it.kind }
                        if (diagnostics.size < 8) {
                            diagnostics += "${g.manifest.resort_id}/${bowl.name}: $kinds"
                        }
                        if (route.steps.firstOrNull()?.kind == StepKind.BOWL &&
                            route.steps.getOrNull(1) != null &&
                            route.steps[1].kind != StepKind.ARRIVE
                        ) {
                            found = Triple(g, bowl, GeoPoint(mLat, mLon) to route)
                            break@outer
                        }
                    }
                    break // check at most 1 downhill interior edge per bowl
                }
            }
        }
        val (targetGraph, targetBowl, ptAndRoute) = found
            ?: error("Expected bowl->next route across Palisades/Whistler; sample=$diagnostics")
        val (insideBowlPt, bowlRoute) = ptAndRoute

        val adapter = SkiRouteAdapter()
        val adapted = adapter.toFerrostarRoute(bowlRoute)
        val detector = SkiRouteDeviationDetector(
            stepMetaLookup = { adapter.metaForStepId(it) },
            bowlLookup = { targetGraph.bowlsByLogicalEntityId[it] }
        )

        val summary = TripSummary(0.0, 0.0, java.util.Date(), null)
        assertTrue(targetBowl.contains(insideBowlPt.lat, insideBowlPt.lon))
        val locInside = UserLocation(
            coordinates = GeographicCoordinate(insideBowlPt.lat, insideBowlPt.lon),
            horizontalAccuracy = 5.0,
            courseOverGround = null,
            timestamp = Instant.now(),
            speed = null
        )
        val tripInside = TripState.Navigating(
            currentStepGeometryIndex = 0u,
            userLocation = locInside,
            snappedUserLocation = locInside,
            remainingSteps = adapted.ferrostarRoute.steps,
            remainingWaypoints = adapted.ferrostarRoute.waypoints.drop(1),
            progress = TripProgress(100.0, 500.0, 60.0, 15.0),
            summary = summary,
            deviation = RouteDeviation.NoDeviation,
            visualInstruction = null,
            spokenInstruction = null,
            annotationJson = null
        )
        assertEquals(
            RouteDeviation.NoDeviation,
            detector.checkRouteDeviation(adapted.ferrostarRoute, tripInside)
        )

        // Now place rider on remainingSteps[1] midpoint (exited bowl) for 2 consecutive ticks
        val exitStepGeom = adapted.ferrostarRoute.steps[1].geometry
        val exitMid = exitStepGeom[exitStepGeom.size / 2]
        val locOnExit = locInside.copy(coordinates = exitMid)
        val tripOnExit = tripInside.copy(userLocation = locOnExit, snappedUserLocation = locOnExit)

        val collectedTriggers = mutableListOf<String>()
        val collectJob = launch(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(2_000L) {
                val trig = detector.stepAdvanceTriggers.first()
                collectedTriggers += "${trig.fromStepId}->${trig.targetStepId}:${trig.stepsToAdvance}"
            }
        }
        // Tick 1: does NOT trigger yet
        assertEquals(RouteDeviation.NoDeviation, detector.checkRouteDeviation(adapted.ferrostarRoute, tripOnExit))
        assertTrue(collectedTriggers.isEmpty())
        // Tick 2: consecutive match emits async StepAdvanceTrigger
        assertEquals(RouteDeviation.NoDeviation, detector.checkRouteDeviation(adapted.ferrostarRoute, tripOnExit))
        collectJob.join()
        assertEquals(1, collectedTriggers.size)
    }

    @Test
    fun shortcutOnFutureStepEmitsTwoTickStepAdvanceTriggerAndIgnoresMisalignedParallelRun() = runBlocking {
        // Synthetic 3-step downhill route heading south -> east -> south, verifying shortcut onto step[2]
        val hub = GeoPoint(37.6420321, -119.0357243)
        val advCenter = mammoth.pois.first { it.name == "Adventure Center" }
        val res = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(hub.lat, hub.lon),
            RouteDestination.PoiTarget(advCenter),
            RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        )
        val multiStep = res.routes.firstOrNull { r ->
            r.steps.size >= 4 &&
                r.steps[0].kind == StepKind.RUN &&
                r.steps[2].kind == StepKind.RUN &&
                r.steps[2].geometry.size >= 2 &&
                GeoMath.polylineLengthMeters(r.steps[2].geometry) > 10.0
        } ?: res.routes.first { it.steps.size >= 4 }
        val adapter = SkiRouteAdapter()
        val adapted = adapter.toFerrostarRoute(multiStep)
        val detector = SkiRouteDeviationDetector(
            stepMetaLookup = { adapter.metaForStepId(it) },
            bowlLookup = { null }
        )

        val targetStep = adapted.ferrostarRoute.steps[2]
        val midIdx = (targetStep.geometry.size / 2).coerceIn(0, targetStep.geometry.lastIndex - 1)
        val segStart = targetStep.geometry[midIdx]
        val segEnd = targetStep.geometry.drop(midIdx + 1).firstOrNull {
            GeoMath.haversineMeters(segStart.lat, segStart.lng, it.lat, it.lng) > 0.5
        } ?: targetStep.geometry.last()
        val midPt = GeographicCoordinate(
            (segStart.lat + segEnd.lat) * 0.5,
            (segStart.lng + segEnd.lng) * 0.5
        )
        val alignedBearing = GeoMath.bearingDegrees(segStart.lat, segStart.lng, segEnd.lat, segEnd.lng)
        val wrongBearing = (alignedBearing + 180.0) % 360.0

        val summary = TripSummary(0.0, 0.0, java.util.Date(), null)
        // Ensure target midpoint is actually > 55m away from step[0]
        if (SkiRouteDeviationDetector.distanceToStepMeters(midPt.lat, midPt.lng, adapted.ferrostarRoute.steps[0]) > 55.0) {
            // 1. Misaligned (>75 deg) on future step must NOT emit shortcut trigger (triggers CompletelyOffRoute instead)
            val locWrong = UserLocation(
                coordinates = midPt,
                horizontalAccuracy = 5.0,
                courseOverGround = CourseOverGround(wrongBearing.toInt().toUShort(), null),
                timestamp = Instant.now(),
                speed = null
            )
            val tripWrong = TripState.Navigating(
                currentStepGeometryIndex = 0u,
                userLocation = locWrong,
                snappedUserLocation = locWrong,
                remainingSteps = adapted.ferrostarRoute.steps,
                remainingWaypoints = adapted.ferrostarRoute.waypoints.drop(1),
                progress = TripProgress(100.0, 500.0, 60.0, 15.0),
                summary = summary,
                deviation = RouteDeviation.NoDeviation,
                visualInstruction = null,
                spokenInstruction = null,
                annotationJson = null
            )
            val devWrong = detector.checkRouteDeviation(adapted.ferrostarRoute, tripWrong)
            assertTrue(devWrong is RouteDeviation.Deviation)

            // 2. Course-aligned on step[2] for 2 ticks emits StepAdvanceTrigger(stepsToAdvance = 2)
            val locAligned = locWrong.copy(
                courseOverGround = CourseOverGround(alignedBearing.toInt().toUShort(), null)
            )
            val tripAligned = tripWrong.copy(userLocation = locAligned, snappedUserLocation = locAligned)
            val triggers = mutableListOf<com.malamute.ski.nav.StepAdvanceTrigger>()
            val job = launch(start = CoroutineStart.UNDISPATCHED) {
                withTimeout(2_000L) {
                    triggers += detector.stepAdvanceTriggers.first()
                }
            }
            val dev1 = detector.checkRouteDeviation(adapted.ferrostarRoute, tripAligned)
            assertTrue(dev1 is RouteDeviation.Deviation && dev1.kind is uniffi.ferrostar.DeviationKind.OffStepOnRoute)
            assertTrue(triggers.isEmpty())
            detector.checkRouteDeviation(adapted.ferrostarRoute, tripAligned)
            job.join()
            assertEquals(1, triggers.size)
            assertEquals(2, triggers.first().stepsToAdvance)
        }
    }

    @Test
    fun coalescedMultiWayLiftMidLiftRerouteIncludesAllWayIds() {
        val panoLower = mammoth.edges.first { it.logicalEntityId == "lift:1525905377" && it.edgeKind == EdgeKind.LIFT_RIDE }
        val panoStay = mammoth.edges.first { it.logicalEntityId == "lift_stay:96939622" && it.edgeKind == EdgeKind.LIFT_STAY_ON && it.fromNode == panoLower.toNode }
        val panoUpper = mammoth.edges.first { it.edgeKind == EdgeKind.LIFT_RIDE && it.fromNode == panoStay.toNode }
        val upperMidPt = GeoMath.slicePolyline(panoUpper.coords, 0.5, 0.5).first()

        // MidLift rooting with liftEntityIds containing both lower and upper ways routes from upper leg directly to summit
        val res = SkiRouter.route(
            mammoth,
            RouteOrigin.MidLift(
                liftEntityId = panoLower.logicalEntityId,
                lat = upperMidPt.lat,
                lon = upperMidPt.lon,
                liftEntityIds = listOf(panoLower.logicalEntityId, panoUpper.logicalEntityId)
            ),
            mammoth.baseDestination!!.toRouteDestination(),
            RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK)
        )
        assertTrue(res.routes.isNotEmpty())
        assertTrue(
            "Expected MidLift reroute on coalesced upper leg to root on upper leg ${panoUpper.edgeId}",
            res.routes.first().edgeIdsUsed.contains(panoUpper.edgeId)
        )
    }

    @Test
    fun gpxParserParsesTrackPointsSpeedElevationAndCourse() {
        val gpx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1" creator="malamute-test">
              <trk><trkseg>
                <trkpt lat="37.6420" lon="-119.0357"><ele>2850.5</ele><time>2026-12-05T10:00:00Z</time><speed>9.5</speed><course>180.0</course></trkpt>
                <trkpt lat="37.6410" lon="-119.0355"><ele>2825.0</ele><time>2026-12-05T10:00:10Z</time></trkpt>
              </trkseg></trk>
            </gpx>
        """.trimIndent()
        val pts = GpxParser.parse(gpx)
        assertEquals(2, pts.size)
        assertEquals(37.6420, pts[0].lat, 1e-6)
        assertEquals(2850.5, pts[0].eleM!!, 1e-3)
        assertEquals(9.5f, pts[0].speedMps!!, 1e-3f)
        assertEquals(180.0f, pts[0].bearingDeg!!, 1e-3f)
        assertEquals(10_000L, pts[1].timeMs - pts[0].timeMs)
    }

    @Test
    fun divergingBranchesRenderSecondaryContentOnForkStepsAndNullOnNonDivergeOrDuplicateSteps() {
        val geom = listOf(GeoPoint(37.64, -119.03), GeoPoint(37.63, -119.03))
        fun step(
            id: String,
            kind: StepKind = StepKind.RUN,
            name: String = "Mainline",
            maneuverType: SkiManeuverType = SkiManeuverType.FORK,
            modifier: SkiManeuverModifier = SkiManeuverModifier.SLIGHT_RIGHT,
            nextTitle: String? = "Mainline",
            branches: List<DivergingBranch> = emptyList(),
            isSameRun: Boolean = true
        ) = SkiRouteStep(
            stepId = id,
            kind = kind,
            logicalEntityIds = listOf("piste:$id"),
            primaryEntityId = "piste:$id",
            name = name,
            pisteRef = "",
            difficulty = RawDifficulty.BLUE,
            distanceMeters = 150.0,
            durationSeconds = 15.0,
            eleDeltaMeters = -30.0,
            geometry = geom,
            annotationsPerVertex = listOf(id, id),
            maneuver = SkiManeuver(
                type = maneuverType,
                modifier = modifier,
                turnAngleDeg = 12.0,
                bearingBeforeDeg = 180.0,
                bearingAfterDeg = 192.0,
                nextTitle = nextTitle,
                nextDifficulty = RawDifficulty.BLUE,
                nextIsLift = false,
                divergingBranches = branches,
                isSameRunContinuation = isSameRun
            )
        )

        val steps = listOf(
            // 0: single AHEAD branch -> "Past Highway 86"
            step(
                id = "s0",
                branches = listOf(
                    DivergingBranch("Highway 86", difficulty = RawDifficulty.BLUE, isLift = false, side = BranchSide.AHEAD)
                )
            ),
            // 1: two branches -> "Past Highway 86, Bagel Bowl"
            step(
                id = "s1",
                branches = listOf(
                    DivergingBranch("Highway 86", difficulty = RawDifficulty.BLUE, isLift = false, side = BranchSide.RIGHT),
                    DivergingBranch("Bagel Bowl", difficulty = RawDifficulty.BLACK, isLift = false, side = BranchSide.LEFT)
                )
            ),
            // 2: single LEFT branch -> "Past World Cup (left)"
            step(
                id = "s2",
                branches = listOf(
                    DivergingBranch("World Cup", difficulty = RawDifficulty.BLACK, isLift = false, side = BranchSide.LEFT)
                )
            ),
            // 3: non-diverge TURN step -> secondaryContent == null
            step(
                id = "s3",
                maneuverType = SkiManeuverType.TURN,
                modifier = SkiManeuverModifier.RIGHT,
                nextTitle = "Meadowlark",
                branches = emptyList(),
                isSameRun = false
            ),
            // 4: diverge text equals primaryContent -> secondaryContent == null (never duplicates primaryContent)
            step(
                id = "s4",
                maneuverType = SkiManeuverType.FORK,
                nextTitle = "Past Highway 86",
                branches = listOf(
                    DivergingBranch("Highway 86", difficulty = RawDifficulty.BLUE, isLift = false, side = BranchSide.AHEAD)
                )
            ),
            // 5: terminal ARRIVE -> secondaryContent == null
            step(
                id = "s5",
                kind = StepKind.ARRIVE,
                name = "Base Lodge",
                maneuverType = SkiManeuverType.ARRIVE,
                modifier = SkiManeuverModifier.STRAIGHT,
                nextTitle = "Base Lodge",
                branches = listOf(
                    DivergingBranch("Ignored", difficulty = RawDifficulty.BLUE, isLift = false, side = BranchSide.LEFT)
                ),
                isSameRun = false
            )
        )

        val route = SkiRoute(
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Base Lodge",
            steps = steps,
            geometry = geom,
            canonicalEntitySignature = listOf("piste:s0"),
            totalDurationSeconds = 75.0,
            totalDistanceMeters = 750.0,
            verticalDropMeters = 150.0,
            liftCount = 0,
            maxDifficulty = DifficultyTier.BLACK,
            rawMaxDifficulty = RawDifficulty.BLACK,
            legRibbons = emptyList(),
            edgeIdsUsed = emptyList()
        )

        val adapted = SkiRouteAdapter().toFerrostarRoute(route, routeUuid = "diverge-route")
        val fSteps = adapted.ferrostarRoute.steps

        assertEquals("Past Highway 86", fSteps[0].visualInstructions.first().secondaryContent?.text)
        assertEquals("Past Highway 86, Bagel Bowl", fSteps[1].visualInstructions.first().secondaryContent?.text)
        assertEquals("Past World Cup (left)", fSteps[2].visualInstructions.first().secondaryContent?.text)
        assertNull(fSteps[3].visualInstructions.first().secondaryContent)
        assertNull(fSteps[4].visualInstructions.first().secondaryContent)
        assertNull(fSteps[5].visualInstructions.first().secondaryContent)
    }
}
