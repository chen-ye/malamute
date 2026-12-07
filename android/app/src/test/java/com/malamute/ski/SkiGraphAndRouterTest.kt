package com.malamute.ski

import com.malamute.ski.graph.BowlPolygon
import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.EdgeKind
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphEdge
import com.malamute.ski.graph.GraphNode
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.NodeKind
import com.malamute.ski.graph.PolygonWithHoles
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.pack.PackManifest
import com.malamute.ski.pack.PackStats
import com.malamute.ski.map.projectTapOntoEntity
import com.malamute.ski.routing.BranchSide
import com.malamute.ski.routing.DestinationSearch
import com.malamute.ski.routing.DivergingBranch
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RiderType
import com.malamute.ski.routing.RouteDestination
import com.malamute.ski.routing.RouteOrigin
import com.malamute.ski.routing.RouteStepBuilder
import com.malamute.ski.routing.RouteTradeOff
import com.malamute.ski.routing.QueueWaitPreset
import com.malamute.ski.routing.SearchDestination
import com.malamute.ski.routing.SkiManeuverType
import com.malamute.ski.routing.SkiRouter
import com.malamute.ski.routing.StepKind
import com.malamute.ski.routing.TraversedSegment
import com.malamute.ski.routing.VirtualEdgeSplitter
import com.malamute.ski.ui.components.isTier2DivergeStep
import com.malamute.ski.ui.components.routeTimelineStepCounts
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SkiGraphAndRouterTest {

    companion object {
        private lateinit var tempRoot: File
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
                ?: error("Could not find $name.skipack in ${candidates.map { it.absolutePath }}")
        }

        private fun loadRealPack(name: String): SkiGraph {
            val zipFile = locateSkipack(name)
            val dest = File(tempRoot, name)
            zipFile.inputStream().use { PackExtractor.extractZipToDirectory(it, dest) }
            return SkiGraphStore.load(dest)
        }

        @JvmStatic
        @BeforeClass
        fun setUpPacks() {
            tempRoot = Files.createTempDirectory("malamute-m3-packs").toFile()
            mammoth = loadRealPack("mammoth")
            palisades = loadRealPack("palisades")
            whistler = loadRealPack("whistler")
        }

        @JvmStatic
        @AfterClass
        fun tearDownPacks() {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun loadsAllThreeRealSkipacksWithExpectedSchemasAndManifests() {
        assertEquals("mammoth", mammoth.manifest.resort_id)
        assertEquals(GradingSystem.NA, mammoth.manifest.grading_system)
        assertEquals(256, mammoth.manifest.dem_tile_size)
        assertEquals(12, mammoth.manifest.pack_hash.length)
        assertEquals(mammoth.manifest.stats.nodes, mammoth.nodeCount)
        assertEquals(mammoth.manifest.stats.edges, mammoth.edgeCount)
        assertEquals(mammoth.manifest.stats.bowls, mammoth.bowls.size)
        assertEquals(mammoth.manifest.stats.pois, mammoth.pois.size)
        assertTrue(mammoth.nodeCount >= 2800)
        assertTrue(mammoth.edgeCount >= 4000)
        assertEquals(0, mammoth.bowls.size)
        assertTrue(mammoth.pois.size >= 40)

        assertEquals("palisades", palisades.manifest.resort_id)
        assertEquals(GradingSystem.NA, palisades.manifest.grading_system)
        assertEquals(256, palisades.manifest.dem_tile_size)
        assertEquals(12, palisades.manifest.pack_hash.length)
        assertEquals(palisades.manifest.stats.nodes, palisades.nodeCount)
        assertEquals(palisades.manifest.stats.edges, palisades.edgeCount)
        assertEquals(palisades.manifest.stats.bowls, palisades.bowls.size)
        assertEquals(palisades.manifest.stats.pois, palisades.pois.size)
        assertTrue(palisades.nodeCount >= 3800)
        assertTrue(palisades.edgeCount >= 6000)
        assertTrue(palisades.bowls.size >= 13)
        assertTrue(palisades.pois.size >= 50)

        assertEquals("whistler", whistler.manifest.resort_id)
        assertEquals(GradingSystem.NA, whistler.manifest.grading_system)
        assertEquals(256, whistler.manifest.dem_tile_size)
        assertEquals(12, whistler.manifest.pack_hash.length)
        assertEquals(whistler.manifest.stats.nodes, whistler.nodeCount)
        assertEquals(whistler.manifest.stats.edges, whistler.edgeCount)
        assertEquals(whistler.manifest.stats.bowls, whistler.bowls.size)
        assertEquals(whistler.manifest.stats.pois, whistler.pois.size)
        assertTrue(whistler.nodeCount >= 20000)
        assertTrue(whistler.edgeCount >= 30000)
        assertTrue(whistler.bowls.size >= 70)
        assertTrue(whistler.pois.size >= 220)
    }

    @Test
    fun heuristicIsStrictlyAdmissibleAcrossAllRealEdges() {
        val profile = RiderProfile()
        val overlay = GraphOverlay()
        for (graph in listOf(mammoth, palisades, whistler)) {
            for (edge in graph.edges) {
                if (edge.fromIndex < 0 || edge.toIndex < 0) continue
                val n1 = graph.nodes[edge.fromIndex]
                val n2 = graph.nodes[edge.toIndex]
                val crowDist = GeoMath.haversineMeters(n1.lat, n1.lon, n2.lat, n2.lon)
                val h = crowDist / graph.maxEdgeSpeedMps
                val (_, fastestCost) = SkiRouter.computeEdgeEtaAndCost(
                    graph,
                    edge,
                    RouteTradeOff.FASTEST,
                    profile,
                    overlay
                )
                assertTrue(
                    "${graph.manifest.resort_id} edge ${edge.edgeId} violates admissibility: h=$h > cost=$fastestCost",
                    h <= fastestCost + 1e-6
                )
            }
        }
    }

    @Test
    fun surfaceSnappingExcludesLiftsAndPoiWalkEdges() {
        // Query right at a poi_walk: edge and near a lift line in Mammoth
        val poiWalkEdge = mammoth.edges.first { it.isPoiWalk }
        val midPt = poiWalkEdge.coords.first()
        val snapsNearPoi = VirtualEdgeSplitter.snapSurfaceCandidates(
            mammoth,
            midPt.lat,
            midPt.lon,
            GraphOverlay()
        )
        assertTrue(snapsNearPoi.none { it.edge.isPoiWalk })
        assertTrue(snapsNearPoi.none { it.edge.edgeKind.isLiftFamily })

        // Query midpoint of a LIFT_RIDE edge far from surface if possible, or check all snaps across lift ride
        val liftRide = mammoth.edges.first { it.edgeKind == EdgeKind.LIFT_RIDE && it.lengthM > 200.0 }
        val liftMid = GeoMath.slicePolyline(liftRide.coords, 0.5, 0.5).first()
        val snapsNearLift = VirtualEdgeSplitter.snapSurfaceCandidates(
            mammoth,
            liftMid.lat,
            liftMid.lon,
            GraphOverlay()
        )
        assertTrue(snapsNearLift.none { it.edge.edgeKind.isLiftFamily })
        assertTrue(snapsNearLift.none { it.edge.isPoiWalk })

        // Outside resort (>200m from any edge) returns empty snaps
        val farSnaps = VirtualEdgeSplitter.snapSurfaceCandidates(mammoth, 37.50, -119.30, GraphOverlay())
        assertTrue(farSnaps.isEmpty())
    }

    @Test
    fun sameEdgeDirectRoutingVsReversedLoopOnMammothStumpAlley() {
        // Stump Alley edge 209 (443m one-way downhill RUN)
        val stumpEdge = mammoth.edges.first {
            it.edgeKind == EdgeKind.RUN && it.name == "Stump Alley" && it.lengthM > 300.0
        }
        val pt25 = GeoMath.slicePolyline(stumpEdge.coords, 0.25, 0.25).first()
        val pt75 = GeoMath.slicePolyline(stumpEdge.coords, 0.75, 0.75).first()

        // t_o (0.25) <= t_d (0.75): direct downhill slice, 0 lifts, ~221m
        val directRes = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(pt25.lat, pt25.lon),
            RouteDestination.SurfacePoint(pt75.lat, pt75.lon, "Lower Stump Alley")
        )
        assertTrue("Expected direct same-edge route: ${directRes.failureReason}", directRes.routes.isNotEmpty())
        val direct = directRes.routes.first()
        assertEquals(0, direct.liftCount)
        assertEquals(stumpEdge.lengthM * 0.5, direct.totalDistanceMeters, 15.0)
        assertEquals(StepKind.ARRIVE, direct.steps.last().kind)

        // t_o (0.75) > t_d (0.25): CANNOT ski backwards uphill; must loop via lift!
        val loopRes = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(pt75.lat, pt75.lon),
            RouteDestination.SurfacePoint(pt25.lat, pt25.lon, "Upper Stump Alley")
        )
        assertTrue("Expected loop route via lift: ${loopRes.failureReason}", loopRes.routes.isNotEmpty())
        val loop = loopRes.routes.first()
        assertTrue("Reversed t_o > t_d on one-way run must take at least 1 lift", loop.liftCount >= 1)
        assertTrue("Loop distance must far exceed direct slice", loop.totalDistanceMeters > stumpEdge.lengthM)
    }

    @Test
    fun bowlInteriorContainmentRespectsHolesAndUphillPenaltyOnWhistlerAndPalisades() {
        // Whistler Bowl has a cliff exclusion hole (2 rings)
        val whistlerBowl = whistler.bowls.first { it.name == "Whistler Bowl" && it.polygons.any { p -> p.holes.isNotEmpty() } }
        val polyWithHole = whistlerBowl.polygons.first { it.holes.isNotEmpty() }
        val hole = polyWithHole.holes.first()
        // Pick a point strictly inside the cliff exclusion hole (horizontal scanline midpoint)
        val midY = (hole.minOf { it.lat } + hole.maxOf { it.lat }) * 0.5
        val holeXs = ArrayList<Double>()
        for (i in 0 until hole.size - 1) {
            val a = hole[i]
            val b = hole[i + 1]
            if ((a.lat > midY) != (b.lat > midY)) {
                holeXs += a.lon + (midY - a.lat) * (b.lon - a.lon) / (b.lat - a.lat)
            }
        }
        holeXs.sort()
        assertTrue("Expected scanline intersections across Whistler Bowl hole", holeXs.size >= 2)
        val holeInteriorLon = (holeXs[0] + holeXs[1]) * 0.5
        assertFalse("Point outside bowl must return false", whistlerBowl.contains(50.0, -123.0))
        assertFalse("Cliff exclusion hole must NOT be treated as bowl interior", whistlerBowl.contains(midY, holeInteriorLon))

        // Pick an open interior point inside Whistler Bowl (midway along an interior BOWL_EDGE, away from cliff hole)
        val bowlEdges = whistler.edgesByLogicalEntityId[whistlerBowl.logicalEntityId]!!.map { whistler.edges[it] }
        val openBowlEdge = bowlEdges.firstOrNull { e ->
            val fn = whistler.nodes[e.fromIndex]
            val tn = whistler.nodes[e.toIndex]
            val mLat = (fn.lat + tn.lat) * 0.5
            val mLon = (fn.lon + tn.lon) * 0.5
            e.eleDeltaM <= 0.0 && whistlerBowl.contains(mLat, mLon)
        } ?: error(
            "No openBowlEdge in ${whistlerBowl.logicalEntityId}: totalEdges=${bowlEdges.size}, " +
                "downhillEdges=${bowlEdges.count { it.eleDeltaM <= 0.0 }}, " +
                "polys=${whistlerBowl.polygons.size}, " +
                "extSize=${whistlerBowl.polygons.firstOrNull()?.exterior?.size}, " +
                "sample0=${bowlEdges.firstOrNull()?.let { e -> "${whistler.nodes[e.fromIndex]}->${whistler.nodes[e.toIndex]}" }}, " +
                "ext0=${whistlerBowl.polygons.firstOrNull()?.exterior?.take(2)}"
        )
        val fromN = whistler.nodes[openBowlEdge.fromIndex]
        val toN = whistler.nodes[openBowlEdge.toIndex]
        val sampleLat = (fromN.lat + toN.lat) * 0.5
        val sampleLon = (fromN.lon + toN.lon) * 0.5
        assertTrue(whistlerBowl.contains(sampleLat, sampleLon))

        val basePoi = whistler.baseDestination!!.toRouteDestination()
        val bowlRouteRes = SkiRouter.route(
            whistler,
            RouteOrigin.SurfacePoint(sampleLat, sampleLon),
            basePoi
        )
        assertTrue("Expected route out of Whistler Bowl interior: ${bowlRouteRes.failureReason}", bowlRouteRes.routes.isNotEmpty())
        assertTrue(bowlRouteRes.routes.first().steps.any { it.kind == StepKind.BOWL || it.kind == StepKind.RUN })

        // Verify Palisades Hidden Bowl interior containment too
        val hiddenBowl = palisades.bowls.first { it.name == "Hidden Bowl" }
        val hbEdge = palisades.edgesByLogicalEntityId[hiddenBowl.logicalEntityId]!!.map { palisades.edges[it] }.first()
        val hbMid = GeoPoint(
            (palisades.nodes[hbEdge.fromIndex].lat + palisades.nodes[hbEdge.toIndex].lat) * 0.5,
            (palisades.nodes[hbEdge.fromIndex].lon + palisades.nodes[hbEdge.toIndex].lon) * 0.5
        )
        assertTrue(hiddenBowl.contains(hbMid.lat, hbMid.lon))

        // Synthetic unit check for exact 8x uphill penalty (<= 2.0m) vs > 2.0m uphill block
        val g = buildBowlPenaltyTestGraph()
        val splitWithin2m = VirtualEdgeSplitter.prepareSplitQuery(
            g,
            RouteOrigin.SurfacePoint(39.0005, -120.0005),
            RouteDestination.PoiTarget(
                com.malamute.ski.graph.SkiPoi(1L, "Low Rim", "station", 39.0020, -120.0005, 3L)
            ),
            GraphOverlay()
        )
        val benchEdge = splitWithin2m.outgoingFromOrigin.firstOrNull {
            it.isBowlInteriorShortcut && it.toNodeIndex == 2
        }
        assertNotNull("Expected bowl connection within <= 2.0m uphill", benchEdge)
        val expectedDownhillS = benchEdge!!.lengthM / 11.5
        assertEquals(expectedDownhillS * 8.0, benchEdge.durationS, 0.5)
        assertTrue(
            "Node 4 (+3.5m uphill > 2.0m) must be excluded from bowl interior connections",
            splitWithin2m.outgoingFromOrigin.none { it.toNodeIndex == 3 }
        )

        val routeRes = SkiRouter.route(
            g,
            RouteOrigin.SurfacePoint(39.0005, -120.0005),
            RouteDestination.PoiTarget(
                com.malamute.ski.graph.SkiPoi(1L, "Low Rim", "station", 39.0020, -120.0005, 3L)
            )
        )
        assertTrue(routeRes.routes.isNotEmpty())
    }

    @Test
    fun midLiftRerouteRootsAtCabinNextAndHandlesClosureAlight() {
        // Palisades Exhibition lift:10479303 leg 3459 -> Cabin(2896) mid-station -> leg 3460 -> summit Ground(2898)
        val exhibitionRides = palisades.edgesByLogicalEntityId["lift:10479303"]!!
            .map { palisades.edges[it] }
            .filter { it.edgeKind == EdgeKind.LIFT_RIDE }
            .sortedBy { palisades.nodes[it.fromIndex].eleM }
        assertTrue("Exhibition should have >= 2 lift legs", exhibitionRides.size >= 2)
        val lowerLeg = exhibitionRides.first()
        val midPt = GeoMath.slicePolyline(lowerLeg.coords, 0.5, 0.5).first()

        val split = VirtualEdgeSplitter.prepareSplitQuery(
            palisades,
            RouteOrigin.MidLift("lift:10479303", lowerLeg.edgeId, midPt.lat, midPt.lon),
            RouteDestination.LogicalEntityTarget("lift:10479303", "Exhibition", preferTop = false),
            GraphOverlay()
        )
        assertEquals(1, split.outgoingFromOrigin.size)
        assertEquals(lowerLeg.toIndex, split.outgoingFromOrigin.first().toNodeIndex)
        assertEquals(lowerLeg.toNode, split.outgoingFromOrigin.first().baseEdge.toNode)

        // Route to a summit run/node above mid-station: stays on via LIFT_STAY_ON with 0 extra queue wait
        val groundSummit = palisades.edgesByLogicalEntityId["lift:10479303"]!!
            .map { palisades.edges[it] }
            .first { it.edgeKind == EdgeKind.LIFT_ALIGHT && it.fromNode == exhibitionRides.last().toNode }
        val groundNode = palisades.nodes[groundSummit.toIndex]
        val toTopRes = SkiRouter.route(
            palisades,
            RouteOrigin.MidLift("lift:10479303", lowerLeg.edgeId, midPt.lat, midPt.lon),
            RouteDestination.SurfacePoint(groundNode.lat, groundNode.lon, "Exhibition Top")
        )
        assertTrue("Expected mid-lift continuation via LIFT_STAY_ON: ${toTopRes.failureReason}", toTopRes.routes.isNotEmpty())
        val stayOnRoute = toTopRes.routes.first()
        assertEquals("Riding through mid-station must NOT double-charge LIFT_BOARD", 0, stayOnRoute.liftCount)
        assertTrue(stayOnRoute.steps.first().liftWaitSeconds == 0.0)

        // If Exhibition is marked closed while riding, rider must unload at Cabin(i+1) mid-station and route to base!
        val closedOverlay = GraphOverlay().withAvoided("lift:10479303")
        val baseDest = palisades.baseDestination!!.toRouteDestination()
        val abortRes = SkiRouter.route(
            palisades,
            RouteOrigin.MidLift("lift:10479303", lowerLeg.edgeId, midPt.lat, midPt.lon),
            baseDest,
            overlay = closedOverlay
        )
        assertTrue("Expected mid-station alight bypass when lift closed: ${abortRes.failureReason}", abortRes.routes.isNotEmpty())
        val abortRoute = abortRes.routes.first()
        assertTrue(abortRoute.steps.first().upcomingCabinNodeIds.contains(lowerLeg.toNode))
        // Verify it did NOT ride the upper closed leg!
        assertFalse(abortRoute.edgeIdsUsed.contains(exhibitionRides.last().edgeId))

        // Mammoth Panorama Gondola mid-station check (lift_stay:96939622)
        val panoLower = mammoth.edges.first { it.logicalEntityId == "lift:1525905377" && it.edgeKind == EdgeKind.LIFT_RIDE }
        val panoMid = GeoMath.slicePolyline(panoLower.coords, 0.5, 0.5).first()
        val panoSplit = VirtualEdgeSplitter.prepareSplitQuery(
            mammoth,
            RouteOrigin.MidLift(panoLower.logicalEntityId, panoLower.edgeId, panoMid.lat, panoMid.lon),
            mammoth.baseDestination!!.toRouteDestination(),
            GraphOverlay()
        )
        assertEquals(panoLower.toNode, panoSplit.outgoingFromOrigin.first().baseEdge.toNode)
    }

    @Test
    fun activeDescentPenalizesCourseReversalAndUphillSnap() {
        val stumpEdge = mammoth.edges.first {
            it.edgeKind == EdgeKind.RUN && it.name == "Stump Alley" && it.lengthM > 300.0
        }
        val midPt = GeoMath.slicePolyline(stumpEdge.coords, 0.5, 0.5).first()
        val forwardBearing = GeoMath.bearingDegrees(
            stumpEdge.coords.first().lat,
            stumpEdge.coords.first().lon,
            stumpEdge.coords.last().lat,
            stumpEdge.coords.last().lon
        )
        val reversedBearing = (forwardBearing + 180.0) % 360.0

        val alignedSnaps = VirtualEdgeSplitter.snapSurfaceCandidates(
            mammoth,
            midPt.lat,
            midPt.lon,
            GraphOverlay(),
            bearingDeg = forwardBearing,
            eleM = 2810.0,
            isActiveDescent = true
        )
        val stumpAligned = alignedSnaps.first { it.edge.edgeId == stumpEdge.edgeId }
        assertEquals(0.0, stumpAligned.reversalPenaltyM, 0.01)

        val reversedSnaps = VirtualEdgeSplitter.snapSurfaceCandidates(
            mammoth,
            midPt.lat,
            midPt.lon,
            GraphOverlay(),
            bearingDeg = reversedBearing,
            eleM = 2810.0,
            isActiveDescent = true
        )
        // Reversed edge should either be heavily penalized (>100m) or filtered out in favor of a lower-score edge
        val stumpReversed = reversedSnaps.firstOrNull { it.edge.edgeId == stumpEdge.edgeId }
        if (stumpReversed != null) {
            assertTrue(stumpReversed.reversalAngleDeg!! > 100.0)
            assertTrue(stumpReversed.reversalPenaltyM >= 100.0)
        } else {
            assertTrue(
                "Reversed snap was rejected because a forward-aligned snap scored lower",
                reversedSnaps.isNotEmpty() && reversedSnaps.first().scoreM < 150.0
            )
        }

        // Verify exact reversal & uphill penalty on a clean isolated 1-edge surface graph
        val isoGraph = buildIsolatedEdgeGraph(stumpEdge)
        val isoRev = VirtualEdgeSplitter.snapSurfaceCandidates(
            isoGraph, midPt.lat, midPt.lon, GraphOverlay(),
            bearingDeg = reversedBearing, eleM = 2810.0, isActiveDescent = true
        ).first()
        assertTrue(isoRev.reversalAngleDeg!! > 100.0)
        assertTrue(isoRev.reversalPenaltyM >= 100.0)
        assertTrue(isoRev.snapPenaltyCostS >= 20.0)

        // Uphill elevation penalty when rider is far below edge elevation
        val isoUphill = VirtualEdgeSplitter.snapSurfaceCandidates(
            isoGraph, midPt.lat, midPt.lon, GraphOverlay(),
            bearingDeg = forwardBearing, eleM = 2700.0, isActiveDescent = true
        ).first()
        assertTrue(isoUphill.uphillPenaltyM > 100.0)
        assertTrue(isoUphill.snapPenaltyCostS >= 20.0)
    }

    @Test
    fun riderProfileMaxDifficultyQueueWaitAndOverlayDeduplication() {
        // Mid-mountain hub (Broadway Express / Stump Alley Express top) -> Adventure Center on Mammoth
        val hub = GeoPoint(37.6420321, -119.0357243)
        val advCenter = mammoth.pois.first { it.name == "Adventure Center" }

        // 1. maxDifficulty = BLUE (NA) blocks black & double_black runs
        val blueProfile = RiderProfile(
            riderType = RiderType.SKIER,
            maxDifficulty = DifficultyTier.BLUE,
            queueWaitPreset = QueueWaitPreset.NORMAL
        )
        val blueRes = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(hub.lat, hub.lon),
            RouteDestination.PoiTarget(advCenter),
            profile = blueProfile
        )
        assertTrue("Expected Blue-capped route on Mammoth: ${blueRes.failureReason}", blueRes.routes.isNotEmpty())
        for (route in blueRes.routes) {
            assertTrue(route.maxDifficulty.rank <= DifficultyTier.BLUE.rank)
            for (eid in route.edgeIdsUsed) {
                val edge = mammoth.edgeById(eid)!!
                if (edge.edgeKind == EdgeKind.RUN || edge.edgeKind == EdgeKind.BOWL_EDGE) {
                    assertTrue(edge.difficulty.toRiderTier(GradingSystem.NA).rank <= DifficultyTier.BLUE.rank)
                }
            }
        }

        // 2. Deduplication: all candidate cards have unique canonicalEntitySignature and <= 3 cards
        assertTrue(blueRes.routes.size in 1..3)
        val sigs = blueRes.routes.map { it.canonicalEntitySignature }.toSet()
        assertEquals(blueRes.routes.size, sigs.size)

        // Multi-tradeoff check across Mammoth origins -> Eagle Lodge under Black cap
        val eagleLodge = mammoth.pois.first { it.name == "Eagle Lodge" }
        val multiCandidates = listOf(
            GeoPoint(37.638658, -119.020076), // Canyon Express top
            GeoPoint(37.6420321, -119.0357243), // Broadway Express top
            GeoPoint(37.6306485, -119.033229) // Panorama Gondola Upper top
        )
        val multiHit = multiCandidates.firstNotNullOfOrNull { orig ->
            val r = SkiRouter.route(
                mammoth,
                RouteOrigin.SurfacePoint(orig.lat, orig.lon),
                RouteDestination.PoiTarget(eagleLodge),
                profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK, queueWaitPreset = QueueWaitPreset.NORMAL)
            )
            r.takeIf { it.routes.size == 3 }
        }
        assertNotNull("Expected at least one Mammoth origin->Eagle Lodge pair producing all 3 distinct trade-off routes", multiHit)
        assertEquals(3, multiHit!!.routes.map { it.canonicalEntitySignature }.toSet().size)
        val fastest = multiHit.routes.first { it.tradeOff == RouteTradeOff.FASTEST }
        val easier = multiHit.routes.first { it.tradeOff == RouteTradeOff.EASIER }
        assertTrue(
            "Easier route (${easier.maxDifficulty}) must be <= Fastest (${fastest.maxDifficulty})",
            easier.maxDifficulty.rank <= fastest.maxDifficulty.rank
        )

        // 3. QueueWaitPreset Quiet (120s) vs Normal (300s) vs Busy (720s) shifts lift-using ETA
        val baseStaging = mammoth.pois.first { it.name == "Staging Area" }
        val quietRes = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(37.6487501, -119.0290314), // lower Stump Alley -> Staging Area needs lift
            RouteDestination.PoiTarget(baseStaging),
            profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK, queueWaitPreset = QueueWaitPreset.QUIET)
        )
        val busyRes = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(37.6487501, -119.0290314),
            RouteDestination.PoiTarget(baseStaging),
            profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK, queueWaitPreset = QueueWaitPreset.BUSY)
        )
        assertTrue(quietRes.routes.isNotEmpty() && busyRes.routes.isNotEmpty())
        val quietFast = quietRes.routes.first()
        val busyFast = busyRes.routes.first()
        assertTrue("Expected lower Stump Alley -> Staging Area route to use at least 1 lift", quietFast.liftCount > 0)
        assertTrue("Expected busy route to use at least 1 lift", busyFast.liftCount > 0)
        assertTrue(
            "Busy preset (${busyFast.totalDurationSeconds}s) should exceed Quiet (${quietFast.totalDurationSeconds}s)",
            busyFast.totalDurationSeconds > quietFast.totalDurationSeconds
        )

        // 4. Snowboarder + avoidSurfaceLifts avoids Festival Poma when routing near Festival Poma
        val pomaEdge = mammoth.edges.first { it.isSurfaceLift && it.edgeKind == EdgeKind.LIFT_RIDE }
        val pomaGround = mammoth.edges.first { it.logicalEntityId == pomaEdge.logicalEntityId && it.edgeKind == EdgeKind.LIFT_BOARD }
        val pomaOrigin = mammoth.nodes[pomaGround.fromIndex]
        val pomaTop = mammoth.nodes[pomaEdge.toIndex]
        val boardRes = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(pomaOrigin.lat, pomaOrigin.lon),
            RouteDestination.SurfacePoint(pomaTop.lat, pomaTop.lon, "Poma Top"),
            profile = RiderProfile(
                riderType = RiderType.SNOWBOARDER,
                maxDifficulty = DifficultyTier.BLACK,
                avoidCatwalks = true,
                avoidSurfaceLifts = true
            )
        )
        // Even if another chairlift exists or Poma is sole lift, verify cost multiplier >= 1.0 penalized surface lift
        val (_, pomaCostBoard) = SkiRouter.computeEdgeEtaAndCost(
            mammoth,
            pomaEdge,
            RouteTradeOff.FASTEST,
            RiderProfile(RiderType.SNOWBOARDER, avoidSurfaceLifts = true),
            GraphOverlay()
        )
        val (_, pomaCostSkier) = SkiRouter.computeEdgeEtaAndCost(
            mammoth,
            pomaEdge,
            RouteTradeOff.FASTEST,
            RiderProfile(RiderType.SKIER, avoidSurfaceLifts = false),
            GraphOverlay()
        )
        assertTrue(pomaCostBoard > pomaCostSkier)
        assertTrue(boardRes.routes.isNotEmpty())

        // 5. GraphOverlay avoid forces bypass & Undo restores original route
        val firstRunStep = blueRes.routes.first().steps.first { it.kind == StepKind.RUN }
        val closedId = firstRunStep.primaryEntityId
        val closedOverlay = GraphOverlay().withAvoided(closedId)
        val rerouteRes = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(hub.lat, hub.lon),
            RouteDestination.PoiTarget(advCenter),
            profile = blueProfile,
            overlay = closedOverlay
        )
        assertTrue(
            "Expected bypass route when closing $closedId: ${rerouteRes.failureReason}",
            rerouteRes.routes.isNotEmpty()
        )
        assertFalse(
            "Closed entity $closedId must not appear in rerouted steps",
            rerouteRes.routes.first().steps.any { closedId in it.logicalEntityIds }
        )
        val restoredOverlay = closedOverlay.withoutAvoided(closedId)
        val restoredRes = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(hub.lat, hub.lon),
            RouteDestination.PoiTarget(advCenter),
            profile = blueProfile,
            overlay = restoredOverlay
        )
        assertEquals(blueRes.routes.first().canonicalEntitySignature, restoredRes.routes.first().canonicalEntitySignature)
    }

    @Test
    fun stepCoalescingForkSplittingAndPalisadesUnnamedLookahead() {
        // 1. Real Palisades unnamed run (Run 1579458378 -> Tiegel within <= 3 steps / 400m)
        val unnamedEdges = palisades.edgesByLogicalEntityId["piste:1579458378"]!!
            .map { palisades.edges[it] }
            .sortedBy { palisades.nodes[it.toIndex].eleM }
        val unnamedEdge = unnamedEdges[(unnamedEdges.size / 2).coerceAtMost(unnamedEdges.lastIndex)]
        val namedDest = palisades.edgesByLogicalEntityId["piste:452731674"]!!
            .map { palisades.edges[it] }
            .minBy { palisades.nodes[it.toIndex].eleM }
        val origPt = unnamedEdge.coords.first()
        val destPt = namedDest.coords.last()

        val palisadesRes = SkiRouter.route(
            palisades,
            RouteOrigin.SurfacePoint(origPt.lat, origPt.lon),
            RouteDestination.SurfacePoint(destPt.lat, destPt.lon, "Tiegel"),
            profile = RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK)
        )
        assertTrue("Expected Palisades unnamed->named route: ${palisadesRes.failureReason}", palisadesRes.routes.isNotEmpty())
        val pRoute = palisadesRes.routes.first()
        assertEquals(StepKind.ARRIVE, pRoute.steps.last().kind)
        // Verify unnamed step carries lookahead within <= 3 steps & <= 400m
        val unnamedStep = pRoute.steps.firstOrNull { RouteStepBuilder.isUnnamedEntity(it.name) }
        assertNotNull("Expected an unnamed step on Palisades Run 1579458378 -> Tiegel", unnamedStep)
        val la = unnamedStep!!.lookahead
        assertNotNull("Expected lookahead target on Palisades unnamed step", la)
        assertTrue(la!!.stepsAhead in 1..3)
        assertTrue(la.distanceMeters <= 400.0)
        // Verify annotationsPerVertex matches geometry.size on every step
        for (step in pRoute.steps) {
            assertEquals(step.geometry.size, step.annotationsPerVertex.size)
            assertTrue(step.annotationsPerVertex.all { it == step.stepId })
        }

        // 2. Deterministic synthetic graph verifying < 25° coalescing, +20° competing fork split,
        //    maneuver i -> i+1 attachment, terminal Arrive step, and <= 3 steps / 400m lookahead
        val synth = buildCoalescingAndForkTestGraph()
        val segments = listOf(
            seg(synth, 1L), // Straight Run A (100m, bearing 0°)
            seg(synth, 2L), // Straight Run A cont. (100m, bearing 5° -> <25°, no fork -> COALESCE!)
            seg(synth, 3L), // Straight Run A cont. (100m, bearing 8°, AT NODE 3 competing fork at 18° -> SPLIT!)
            seg(synth, 5L), // Run 9999 (unnamed, 120m, bearing 45° -> turn)
            seg(synth, 6L)  // Alpine Way (named, 150m)
        )
        val built = RouteStepBuilder.buildRoute(
            graph = synth,
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Alpine Way",
            segments = segments,
            fallbackEndPoint = synth.nodes.last().let { GeoPoint(it.lat, it.lon) },
            profile = RiderProfile(),
            overlay = GraphOverlay()
        )
        // Expected travel steps: [Run A (1+2 coalesced), Run A (3, split by fork!), Run 9999, Alpine Way] + terminal ARRIVE = 5 steps
        assertEquals(5, built.steps.size)
        assertEquals("Run A", built.steps[0].name)
        assertEquals(200.0, built.steps[0].distanceMeters, 1.0)
        assertEquals("Run A", built.steps[1].name) // NOT coalesced because of +18° fork at node 3!
        assertEquals(100.0, built.steps[1].distanceMeters, 1.0)
        assertEquals("Run 9999", built.steps[2].name)
        assertEquals("Alpine Way", built.steps[2].maneuver.nextTitle)
        assertEquals("Alpine Way", built.steps[2].lookahead?.targetName)
        assertEquals(1, built.steps[2].lookahead?.stepsAhead)
        assertEquals(StepKind.ARRIVE, built.steps[4].kind)
        assertEquals(SkiManeuverType.ARRIVE, built.steps[4].maneuver.type)
        assertEquals(built.steps[3].maneuver.type, SkiManeuverType.ARRIVE)
    }

    @Test
    fun destinationSearchHandlesLiftsRunsPoisGpsAndBackToBase() {
        val gps = DestinationSearch.parseCoordinates("37.6308, -119.0326")
        assertNotNull(gps)
        assertEquals(37.6308, gps!!.lat, 1e-6)
        assertEquals(-119.0326, gps.lon, 1e-6)

        val dms = DestinationSearch.parseCoordinates("50.1163° N, 122.9574° W")
        assertNotNull(dms)
        assertEquals(50.1163, dms!!.lat, 1e-6)
        assertEquals(-122.9574, dms.lon, 1e-6)

        val geoUri = DestinationSearch.parseCoordinates("geo:39.1968,-120.2355")
        assertNotNull(geoUri)
        assertEquals(39.1968, geoUri!!.lat, 1e-6)

        assertNull(DestinationSearch.parseCoordinates("95.0, -119.0"))
        assertNull(DestinationSearch.parseCoordinates("Broadway"))

        val searchCoords = DestinationSearch.search(mammoth, "37.6308, -119.0326")
        assertTrue(searchCoords.first() is SearchDestination.Coordinates)

        val lifts = DestinationSearch.search(mammoth, "Stump Alley")
        assertTrue(lifts.any { it is SearchDestination.Lift && it.title.contains("Stump Alley") })
        assertTrue(lifts.any { it is SearchDestination.RunOrBowl && it.title.contains("Stump Alley") })

        val pois = DestinationSearch.search(mammoth, "Adventure Center")
        assertTrue(pois.any { it is SearchDestination.Poi && it.title == "Adventure Center" })

        assertNotNull(mammoth.baseDestination)
        val baseRoute = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(37.6306485, -119.033229),
            mammoth.baseDestination!!.toRouteDestination()
        )
        assertTrue("Back to Base / Car route failed: ${baseRoute.failureReason}", baseRoute.routes.isNotEmpty())
    }

    @Test
    fun tapProjectionMixedDifficultySnapConcaveBowlNotchAndEuGrading() {
        // 1. Blocker 1: 120m off-trail gloved tap projected via projectTapOntoEntity routes cleanly
        val stumpEdge = mammoth.edges.first {
            it.edgeKind == EdgeKind.RUN && it.name == "Stump Alley" && it.lengthM > 300.0
        }
        val midPt = GeoMath.slicePolyline(stumpEdge.coords, 0.5, 0.5).first()
        val offTrailLat = midPt.lat
        val offTrailLon = midPt.lon + 0.00135 // ~120m east of Stump Alley centerline
        val isoStumpGraph = buildIsolatedEdgeGraph(stumpEdge)
        assertTrue(
            "Raw 120m tap must fail unprojected 50m piste snap on isolated run",
            VirtualEdgeSplitter.snapSurfaceCandidates(isoStumpGraph, offTrailLat, offTrailLon, GraphOverlay()).isEmpty()
        )
        val projected = projectTapOntoEntity(mammoth, stumpEdge.logicalEntityId, offTrailLat, offTrailLon)
        assertNotNull(projected)
        assertTrue(projected!!.second > 90.0)
        assertEquals(
            0.0,
            GeoMath.projectPointOntoPolyline(projected.first.lat, projected.first.lon, stumpEdge.coords).distanceM,
            0.05
        )
        val projectedRoute = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(37.6452024, -119.0313236),
            RouteDestination.SurfacePoint(projected.first.lat, projected.first.lon, stumpEdge.name)
        )
        assertTrue("Projected map tap must route cleanly: ${projectedRoute.failureReason}", projectedRoute.routes.isNotEmpty())

        // 2. Blocker 2: BLACK edge at 1m does NOT prune GREEN edge at 35m under GREEN cap / EASIER
        val mixedGraph = buildMixedDifficultySnapGraph()
        val greenOnlyRes = SkiRouter.route(
            mixedGraph,
            RouteOrigin.SurfacePoint(39.00001, -120.0000), // ~1.1m from BLACK, ~35m from GREEN
            RouteDestination.PoiTarget(mixedGraph.pois.first()),
            profile = RiderProfile(maxDifficulty = DifficultyTier.GREEN)
        )
        assertTrue("GREEN edge at 35m must remain available despite BLACK edge at 1m: ${greenOnlyRes.failureReason}", greenOnlyRes.routes.isNotEmpty())
        assertEquals(DifficultyTier.GREEN, greenOnlyRes.routes.first().maxDifficulty)

        // 3. Blocker 3: Concave exterior cliff-notch crossing rejected on synthetic & Whistler Closed Captions
        val concavePoly = PolygonWithHoles(
            exterior = listOf(
                GeoPoint(50.000, -122.000),
                GeoPoint(50.002, -122.000),
                GeoPoint(50.002, -122.002),
                GeoPoint(50.001, -122.001), // deep cliff notch cut into exterior!
                GeoPoint(50.000, -122.002),
                GeoPoint(50.000, -122.000)
            ),
            holes = emptyList()
        )
        val notchBowl = BowlPolygon(1L, "piste:notch", "Notch Bowl", RawDifficulty.BLACK, listOf(concavePoly))
        // Connecting (50.0018, -122.0018) to (50.0002, -122.0018) crosses right through the concave exterior cliff notch!
        assertFalse(
            "Segment crossing concave exterior cliff notch must be rejected",
            notchBowl.canConnectDirectly(GeoPoint(50.0018, -122.0018), GeoPoint(50.0002, -122.0018))
        )
        // Real Whistler Closed Captions (piste:1373017250) check: stays routable without false portal rejections
        val closedCaptions = whistler.bowls.first { it.logicalEntityId == "piste:1373017250" }
        val ccEdges = whistler.edgesByLogicalEntityId[closedCaptions.logicalEntityId]!!.map { whistler.edges[it] }
        assertTrue(ccEdges.any { e ->
            val fn = whistler.nodes[e.fromIndex]
            val tn = whistler.nodes[e.toIndex]
            closedCaptions.contains((fn.lat + tn.lat) * 0.5, (fn.lon + tn.lon) * 0.5)
        })

        // 4. Warning 5: GradingSystem.EU enforces BLUE < RED < BLACK
        val euGraph = buildEuGradingTestGraph()
        val euBlueRes = SkiRouter.route(
            euGraph,
            RouteOrigin.GraphNodeOrigin(1L),
            RouteDestination.PoiTarget(euGraph.pois.first()),
            profile = RiderProfile(maxDifficulty = DifficultyTier.BLUE)
        )
        assertTrue("EU maxDifficulty=BLUE must block RED route and return empty", euBlueRes.routes.isEmpty())
        val euRedRes = SkiRouter.route(
            euGraph,
            RouteOrigin.GraphNodeOrigin(1L),
            RouteDestination.PoiTarget(euGraph.pois.first()),
            profile = RiderProfile(maxDifficulty = DifficultyTier.RED)
        )
        assertTrue("EU maxDifficulty=RED must allow RED route", euRedRes.routes.isNotEmpty())
        assertEquals(DifficultyTier.RED, euRedRes.routes.first().maxDifficulty)

        // 5. Warning 3: Cross-way mid-station lift_stay coalesces into 1 LIFT step
        val panoLower = mammoth.edges.first { it.logicalEntityId == "lift:1525905377" && it.edgeKind == EdgeKind.LIFT_RIDE }
        val panoStay = mammoth.edges.first { it.logicalEntityId == "lift_stay:96939622" && it.edgeKind == EdgeKind.LIFT_STAY_ON && it.fromNode == panoLower.toNode }
        val panoUpper = mammoth.edges.first { it.edgeKind == EdgeKind.LIFT_RIDE && it.fromNode == panoStay.toNode }
        val stayBuilt = RouteStepBuilder.buildRoute(
            graph = mammoth,
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Summit",
            segments = listOf(
                seg(mammoth, panoLower.edgeId),
                seg(mammoth, panoStay.edgeId),
                seg(mammoth, panoUpper.edgeId)
            ),
            fallbackEndPoint = panoUpper.coords.last(),
            profile = RiderProfile(),
            overlay = GraphOverlay()
        )
        assertEquals(1, stayBuilt.steps.count { it.kind == StepKind.LIFT })
        assertTrue(stayBuilt.steps.first().logicalEntityIds.containsAll(listOf(panoLower.logicalEntityId, panoUpper.logicalEntityId)))
    }

    @Test
    fun sameRun45DegBendWithoutCompetingForkCoalescesWithZeroCurveSplit() {
        val manifest = PackManifest("bend", "Bend", "hash", listOf(-120.1, 39.0, -119.9, 39.1), GradingSystem.NA, 256, PackStats())
        val p1 = GeoPoint(39.0000, -120.0000)
        val p2 = stepPoint(p1, bearingDeg = 0.0, distM = 100.0)
        val p3 = stepPoint(p2, bearingDeg = 45.0, distM = 120.0)
        val nodes = listOf(
            GraphNode(1L, p1.lat, p1.lon, 3000.0, NodeKind.PISTE),
            GraphNode(2L, p2.lat, p2.lon, 2980.0, NodeKind.PISTE),
            GraphNode(3L, p3.lat, p3.lon, 2955.0, NodeKind.PISTE)
        )
        val e1 = GraphEdge(
            1L, 1L, 2L, 0, 1, "piste:1", EdgeKind.RUN, "Mainline", "", RawDifficulty.BLUE,
            10.0, 100.0, -20.0, -0.20, false, false, false, listOf(p1, p2)
        )
        val e2 = GraphEdge(
            2L, 2L, 3L, 1, 2, "piste:1", EdgeKind.RUN, "Mainline", "", RawDifficulty.BLUE,
            12.0, 120.0, -25.0, -0.21, false, false, false, listOf(p2, p3)
        )
        val g = SkiGraph(manifest, nodes, listOf(e1, e2), emptyList(), emptyList())
        val built = RouteStepBuilder.buildRoute(
            graph = g,
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Bottom",
            segments = listOf(seg(g, 1L), seg(g, 2L)),
            fallbackEndPoint = p3,
            profile = RiderProfile(),
            overlay = GraphOverlay()
        )
        assertEquals("45 deg curve without competing fork must coalesce into 1 RUN step + ARRIVE", 2, built.steps.size)
        assertEquals("Mainline", built.steps[0].name)
        assertEquals(220.0, built.steps[0].distanceMeters, 1.0)
        assertEquals(StepKind.ARRIVE, built.steps[1].kind)
    }

    @Test
    fun syntheticSnapAndWalkConnectorsAtJunctionDoNotTriggerCompetingForkSplit() {
        val manifest = PackManifest("synth-conn", "Synth Conn", "hash", listOf(-120.1, 39.0, -119.9, 39.1), GradingSystem.NA, 256, PackStats())
        val p1 = GeoPoint(39.0000, -120.0000)
        val p2 = stepPoint(p1, bearingDeg = 0.0, distM = 100.0)
        val p3 = stepPoint(p2, bearingDeg = 5.0, distM = 100.0)
        val pSnap = stepPoint(p2, bearingDeg = 12.0, distM = 50.0)
        val pWalk = stepPoint(p2, bearingDeg = 350.0, distM = 50.0)
        val nodes = listOf(
            GraphNode(1L, p1.lat, p1.lon, 3000.0, NodeKind.PISTE),
            GraphNode(2L, p2.lat, p2.lon, 2980.0, NodeKind.PISTE),
            GraphNode(3L, p3.lat, p3.lon, 2960.0, NodeKind.PISTE),
            GraphNode(4L, pSnap.lat, pSnap.lon, 2975.0, NodeKind.PISTE),
            GraphNode(5L, pWalk.lat, pWalk.lon, 2980.0, NodeKind.PISTE)
        )
        val e1 = GraphEdge(
            1L, 1L, 2L, 0, 1, "piste:1", EdgeKind.RUN, "Mainline", "", RawDifficulty.BLUE,
            10.0, 100.0, -20.0, -0.20, false, false, false, listOf(p1, p2)
        )
        val e2 = GraphEdge(
            2L, 2L, 3L, 1, 2, "piste:1", EdgeKind.RUN, "Mainline", "", RawDifficulty.BLUE,
            10.0, 100.0, -20.0, -0.20, false, false, false, listOf(p2, p3)
        )
        val eSnap = GraphEdge(
            3L, 2L, 4L, 1, 3, "snap:100", EdgeKind.RUN, "Snap Spur", "", RawDifficulty.BLUE,
            5.0, 50.0, -5.0, -0.10, false, false, false, listOf(p2, pSnap)
        )
        val eWalk = GraphEdge(
            4L, 2L, 5L, 1, 4, "walk:200", EdgeKind.WALK_CONNECTOR, "Walk Link", "", RawDifficulty.WALK,
            20.0, 50.0, 0.0, 0.0, false, false, false, listOf(p2, pWalk)
        )
        val g = SkiGraph(manifest, nodes, listOf(e1, e2, eSnap, eWalk), emptyList(), emptyList())
        val built = RouteStepBuilder.buildRoute(
            graph = g,
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Bottom",
            segments = listOf(seg(g, 1L), seg(g, 2L)),
            fallbackEndPoint = p3,
            profile = RiderProfile(),
            overlay = GraphOverlay()
        )
        assertEquals("Outgoing snap:/walk: edges must not trigger fork split", 2, built.steps.size)
        assertEquals(200.0, built.steps[0].distanceMeters, 1.0)
        assertTrue(built.steps[0].maneuver.divergingBranches.isEmpty())
    }

    @Test
    fun consecutiveNearbyForksWithin150mForSameEntityDeduplicateCleanly() {
        val manifest = PackManifest("dedup", "Dedup", "hash", listOf(-120.1, 39.0, -119.9, 39.1), GradingSystem.NA, 256, PackStats())
        val p1 = GeoPoint(39.0000, -120.0000)
        val p2 = stepPoint(p1, bearingDeg = 0.0, distM = 100.0)
        val p3 = stepPoint(p2, bearingDeg = 22.0, distM = 90.0) // <= 150 m from p2
        val p4 = stepPoint(p3, bearingDeg = 35.0, distM = 100.0)
        val pFork1 = stepPoint(p2, bearingDeg = 0.0, distM = 80.0)
        val pFork2 = stepPoint(p3, bearingDeg = 15.0, distM = 80.0)
        val nodes = listOf(
            GraphNode(1L, p1.lat, p1.lon, 3000.0, NodeKind.PISTE),
            GraphNode(2L, p2.lat, p2.lon, 2980.0, NodeKind.PISTE),
            GraphNode(3L, p3.lat, p3.lon, 2962.0, NodeKind.PISTE),
            GraphNode(4L, p4.lat, p4.lon, 2942.0, NodeKind.PISTE),
            GraphNode(5L, pFork1.lat, pFork1.lon, 2965.0, NodeKind.PISTE),
            GraphNode(6L, pFork2.lat, pFork2.lon, 2948.0, NodeKind.PISTE)
        )
        val e1 = GraphEdge(1L, 1L, 2L, 0, 1, "piste:1", EdgeKind.RUN, "Mainline", "", RawDifficulty.BLUE, 10.0, 100.0, -20.0, -0.2, false, false, false, listOf(p1, p2))
        val e2 = GraphEdge(2L, 2L, 3L, 1, 2, "piste:1", EdgeKind.RUN, "Mainline", "", RawDifficulty.BLUE, 9.0, 90.0, -18.0, -0.2, false, false, false, listOf(p2, p3))
        val e3 = GraphEdge(3L, 3L, 4L, 2, 3, "piste:1", EdgeKind.RUN, "Mainline", "", RawDifficulty.BLUE, 10.0, 100.0, -20.0, -0.2, false, false, false, listOf(p3, p4))
        val f1 = GraphEdge(4L, 2L, 5L, 1, 4, "piste:exit", EdgeKind.RUN, "Side Exit", "", RawDifficulty.BLUE, 9.0, 80.0, -15.0, -0.19, false, false, false, listOf(p2, pFork1))
        val f2 = GraphEdge(5L, 3L, 6L, 2, 5, "piste:exit", EdgeKind.RUN, "Side Exit", "", RawDifficulty.BLUE, 9.0, 80.0, -14.0, -0.18, false, false, false, listOf(p3, pFork2))
        val g = SkiGraph(manifest, nodes, listOf(e1, e2, e3, f1, f2), emptyList(), emptyList())

        val built = RouteStepBuilder.buildRoute(
            graph = g,
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Bottom",
            segments = listOf(seg(g, 1L), seg(g, 2L), seg(g, 3L)),
            fallbackEndPoint = p4,
            profile = RiderProfile(),
            overlay = GraphOverlay()
        )
        // Expected: Mainline(1), Mainline(2+3 deduplicated), ARRIVE = 3 steps
        assertEquals(3, built.steps.size)
        assertEquals(100.0, built.steps[0].distanceMeters, 1.0)
        assertEquals(190.0, built.steps[1].distanceMeters, 1.0)
        assertEquals(StepKind.ARRIVE, built.steps[2].kind)
    }

    @Test
    fun divergingBranchesCaptureSidesPreferNamedCapAtTwoAndMarkSameRunContinuation() {
        val manifest = PackManifest("diverge", "Diverge", "hash", listOf(-120.1, 39.0, -119.9, 39.1), GradingSystem.NA, 256, PackStats())
        val p1 = GeoPoint(39.0000, -120.0000)
        val p2 = stepPoint(p1, bearingDeg = 0.0, distM = 100.0)
        val p3 = stepPoint(p2, bearingDeg = 25.0, distM = 120.0)
        val p4 = stepPoint(p3, bearingDeg = 25.0, distM = 120.0)
        val pUnnamed = stepPoint(p2, bearingDeg = 2.0, distM = 80.0)
        val pAhead = stepPoint(p2, bearingDeg = 0.0, distM = 90.0)
        val pLeft = stepPoint(p2, bearingDeg = -18.0, distM = 90.0)
        val pExtra = stepPoint(p2, bearingDeg = 42.0, distM = 90.0)
        val pRight = stepPoint(p3, bearingDeg = 40.0, distM = 90.0)
        val nodes = listOf(
            GraphNode(1L, p1.lat, p1.lon, 3000.0, NodeKind.PISTE),
            GraphNode(2L, p2.lat, p2.lon, 2980.0, NodeKind.PISTE),
            GraphNode(3L, p3.lat, p3.lon, 2956.0, NodeKind.PISTE),
            GraphNode(4L, p4.lat, p4.lon, 2932.0, NodeKind.PISTE),
            GraphNode(5L, pUnnamed.lat, pUnnamed.lon, 2964.0, NodeKind.PISTE),
            GraphNode(6L, pAhead.lat, pAhead.lon, 2962.0, NodeKind.PISTE),
            GraphNode(7L, pLeft.lat, pLeft.lon, 2962.0, NodeKind.PISTE),
            GraphNode(8L, pExtra.lat, pExtra.lon, 2962.0, NodeKind.PISTE),
            GraphNode(9L, pRight.lat, pRight.lon, 2938.0, NodeKind.PISTE)
        )
        val edges = listOf(
            GraphEdge(1L, 1L, 2L, 0, 1, "piste:1", EdgeKind.RUN, "Mainline", "", RawDifficulty.BLUE, 10.0, 100.0, -20.0, -0.2, false, false, false, listOf(p1, p2)),
            GraphEdge(2L, 2L, 3L, 1, 2, "piste:1", EdgeKind.RUN, "Mainline", "", RawDifficulty.BLUE, 12.0, 120.0, -24.0, -0.2, false, false, false, listOf(p2, p3)),
            GraphEdge(3L, 3L, 4L, 2, 3, "piste:1", EdgeKind.RUN, "Mainline", "", RawDifficulty.BLUE, 12.0, 120.0, -24.0, -0.2, false, false, false, listOf(p3, p4)),
            GraphEdge(4L, 2L, 5L, 1, 4, "piste:999", EdgeKind.RUN, "Run 999", "", RawDifficulty.BLUE, 8.0, 80.0, -16.0, -0.2, false, false, false, listOf(p2, pUnnamed)),
            GraphEdge(5L, 2L, 6L, 1, 5, "piste:a", EdgeKind.RUN, "World Cup", "", RawDifficulty.BLACK, 9.0, 90.0, -18.0, -0.2, false, false, false, listOf(p2, pAhead)),
            GraphEdge(6L, 2L, 7L, 1, 6, "piste:b", EdgeKind.RUN, "Highway 86", "", RawDifficulty.BLUE, 9.0, 90.0, -18.0, -0.2, false, false, false, listOf(p2, pLeft)),
            GraphEdge(7L, 2L, 8L, 1, 7, "piste:c", EdgeKind.RUN, "Overflow Bowl", "", RawDifficulty.BLACK, 9.0, 90.0, -18.0, -0.2, false, false, false, listOf(p2, pExtra)),
            GraphEdge(8L, 3L, 9L, 2, 8, "piste:d", EdgeKind.RUN, "Bagel Bowl", "", RawDifficulty.BLUE, 9.0, 90.0, -18.0, -0.2, false, false, false, listOf(p3, pRight))
        )
        val g = SkiGraph(manifest, nodes, edges, emptyList(), emptyList())
        val built = RouteStepBuilder.buildRoute(
            graph = g,
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Bottom",
            segments = listOf(seg(g, 1L), seg(g, 2L), seg(g, 3L)),
            fallbackEndPoint = p4,
            profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK),
            overlay = GraphOverlay()
        )
        assertEquals(4, built.steps.size)

        val m0 = built.steps[0].maneuver
        assertTrue(m0.isSameRunContinuation)
        assertEquals(2, m0.divergingBranches.size)
        assertTrue(m0.divergingBranches.none { it.name == "Run 999" })
        assertTrue(m0.divergingBranches.none { it.name == "Overflow Bowl" })
        assertEquals(
            mapOf("World Cup" to BranchSide.AHEAD, "Highway 86" to BranchSide.LEFT),
            m0.divergingBranches.associate { it.name to it.side }
        )

        val m1 = built.steps[1].maneuver
        assertTrue(m1.isSameRunContinuation)
        assertEquals(1, m1.divergingBranches.size)
        assertEquals("Bagel Bowl", m1.divergingBranches.first().name)
        assertEquals(BranchSide.RIGHT, m1.divergingBranches.first().side)
    }

    @Test
    fun whistlerRoutingLegRibbonsExcludeShortWalksAndVirtualEdgeSplitterHonorsPreferTop() {
        // 1. Real Whistler Adagio - Lower -> Lot 3 route hardening assertions
        val adagioEdges = whistler.edgesByLogicalEntityId["piste:1173768153"]!!
            .map { whistler.edges[it] }
            .sortedByDescending { whistler.nodes[it.fromIndex].eleM }
        val adagioStart = adagioEdges[adagioEdges.size / 2].coords.first()
        val lot3 = whistler.pois.first { it.name == "Lot 3" }
        val whistlerProfile = RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        val adagioToLot3Res = SkiRouter.route(
            whistler,
            RouteOrigin.SurfacePoint(adagioStart.lat, adagioStart.lon),
            RouteDestination.PoiTarget(lot3),
            whistlerProfile
        )
        assertTrue("Expected real Whistler Adagio - Lower -> Lot 3 route: ${adagioToLot3Res.failureReason}", adagioToLot3Res.routes.isNotEmpty())
        val realRoute = adagioToLot3Res.routes.first()
        assertTrue(realRoute.legRibbons.isNotEmpty())
        assertTrue(realRoute.legRibbons.size <= 6)

        val (tier1Count, _) = routeTimelineStepCounts(realRoute.steps)
        assertTrue(
            "Expected <= 18 Tier-1 steps on Adagio - Lower -> Lot 3, got $tier1Count (${realRoute.steps.map { "${it.kind}:${it.name}:${it.distanceMeters.toInt()}m" }})",
            tier1Count <= 18
        )
        assertTrue(
            "Expected zero standalone < 40 m synthetic Connector/Lift Plaza WALK steps",
            realRoute.steps.none { step ->
                step.kind == StepKind.WALK &&
                    step.distanceMeters < 40.0 &&
                    step.logicalEntityIds.all { it.startsWith("snap:") || it.startsWith("walk:") }
            }
        )
        // Village walks must be coalesced (never 2 consecutive StepKind.WALK steps)
        for (i in 0 until realRoute.steps.lastIndex) {
            assertFalse(
                "Expected consecutive WALK steps to coalesce at index $i",
                realRoute.steps[i].kind == StepKind.WALK && realRoute.steps[i + 1].kind == StepKind.WALK
            )
        }
        // Zero empty-branch Tier-2 splits
        for (i in realRoute.steps.indices) {
            if (isTier2DivergeStep(realRoute.steps, i)) {
                val prev = realRoute.steps[i - 1]
                assertTrue(
                    "Tier-2 split at step $i (${prev.name}) must have non-empty named divergingBranches",
                    prev.maneuver.divergingBranches.isNotEmpty()
                )
            }
            val step = realRoute.steps[i]
            if (step.maneuver.hasCompetingBranchWithin35Deg) {
                assertTrue(
                    "hasCompetingBranchWithin35Deg at step $i must correspond to named divergingBranches",
                    step.maneuver.divergingBranches.isNotEmpty()
                )
            }
            val displayName = RouteStepBuilder.formatStepDisplayName(step, GradingSystem.NA)
            assertFalse(
                "Display name must never leak raw OSM Run/Lift ID: $displayName",
                Regex("^(Run|Lift) \\d+$").matches(displayName)
            )
        }

        // Verify Mammoth & Palisades real pack routes uphold identical step invariants
        val mammothHub = GeoPoint(37.6420321, -119.0357243)
        val advCenter = mammoth.pois.first { it.name == "Adventure Center" }
        val mammothRoute = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(mammothHub.lat, mammothHub.lon),
            RouteDestination.PoiTarget(advCenter),
            RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        ).routes.first()
        val palisadesBase = palisades.baseDestination!!.toRouteDestination()
        val palisadesRun = palisades.edges.first { it.edgeKind == EdgeKind.RUN && it.eleDeltaM < -50.0 && !RouteStepBuilder.isUnnamedEntity(it.name) }
        val palisadesRoute = SkiRouter.route(
            palisades,
            RouteOrigin.SurfacePoint(palisadesRun.coords.first().lat, palisadesRun.coords.first().lon),
            palisadesBase,
            RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK)
        ).routes.first()
        for (r in listOf(mammothRoute, palisadesRoute)) {
            assertTrue(r.legRibbons.isNotEmpty() && r.legRibbons.size <= 6)
            assertTrue(
                r.steps.none { s ->
                    s.kind == StepKind.WALK &&
                        s.distanceMeters < 40.0 &&
                        s.logicalEntityIds.all { it.startsWith("snap:") || it.startsWith("walk:") }
                }
            )
            for (i in 0 until r.steps.lastIndex) {
                assertFalse(r.steps[i].kind == StepKind.WALK && r.steps[i + 1].kind == StepKind.WALK)
            }
            for (i in r.steps.indices) {
                if (isTier2DivergeStep(r.steps, i)) {
                    assertTrue(r.steps[i - 1].maneuver.divergingBranches.isNotEmpty())
                }
                val disp = RouteStepBuilder.formatStepDisplayName(r.steps[i], GradingSystem.NA)
                assertFalse(Regex("^(Run|Lift) \\d+$").matches(disp))
            }
        }

        // 2. Deterministic buildLegRibbons check: excludes < 40m WALK_CONNECTOR, keeps >= 40m WALK_CONNECTOR
        val manifest = PackManifest("ribbon", "Ribbon", "hash", listOf(-120.1, 39.0, -119.9, 39.1), GradingSystem.NA, 256, PackStats())
        val p1 = GeoPoint(39.0000, -120.0000)
        val p2 = stepPoint(p1, 0.0, 200.0)
        val p3 = stepPoint(p2, 0.0, 25.0)
        val p4 = stepPoint(p3, 0.0, 200.0)
        val p5 = stepPoint(p4, 0.0, 80.0)
        val nodes = listOf(
            GraphNode(1L, p1.lat, p1.lon, 3000.0, NodeKind.PISTE),
            GraphNode(2L, p2.lat, p2.lon, 2950.0, NodeKind.PISTE),
            GraphNode(3L, p3.lat, p3.lon, 2950.0, NodeKind.PISTE),
            GraphNode(4L, p4.lat, p4.lon, 2900.0, NodeKind.PISTE),
            GraphNode(5L, p5.lat, p5.lon, 2900.0, NodeKind.PISTE)
        )
        val edges = listOf(
            GraphEdge(1L, 1L, 2L, 0, 1, "piste:1", EdgeKind.RUN, "Upper Run", "", RawDifficulty.BLUE, 20.0, 200.0, -50.0, -0.25, false, false, false, listOf(p1, p2)),
            GraphEdge(2L, 2L, 3L, 1, 2, "walk:short", EdgeKind.WALK_CONNECTOR, "Short Walk", "", RawDifficulty.WALK, 15.0, 25.0, 0.0, 0.0, false, false, false, listOf(p2, p3)),
            GraphEdge(3L, 3L, 4L, 2, 3, "piste:2", EdgeKind.RUN, "Lower Run", "", RawDifficulty.BLACK, 20.0, 200.0, -50.0, -0.25, false, false, false, listOf(p3, p4)),
            GraphEdge(4L, 4L, 5L, 3, 4, "walk:long", EdgeKind.WALK_CONNECTOR, "Long Walk", "", RawDifficulty.WALK, 40.0, 80.0, 0.0, 0.0, false, false, false, listOf(p4, p5))
        )
        val g = SkiGraph(manifest, nodes, edges, emptyList(), emptyList())
        val ribbonRoute = RouteStepBuilder.buildRoute(
            graph = g,
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Base",
            segments = listOf(seg(g, 1L), seg(g, 2L), seg(g, 3L), seg(g, 4L)),
            fallbackEndPoint = p5,
            profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK),
            overlay = GraphOverlay()
        )
        assertTrue(
            "Short <40m walk connector must be excluded from legRibbons",
            ribbonRoute.legRibbons.none { it.logicalEntityId == "walk:short" }
        )
        assertTrue(
            "Long >=40m walk connector should remain in legRibbons",
            ribbonRoute.legRibbons.any { it.logicalEntityId == "walk:long" && it.difficulty == RawDifficulty.WALK }
        )

        // 3. VirtualEdgeSplitter honors preferTop = true vs preferTop = false on lift: targets
        val panoLiftId = "lift:1525905377"
        val originPt = GeoPoint(37.6420321, -119.0357243)
        val topQuery = VirtualEdgeSplitter.prepareSplitQuery(
            mammoth,
            RouteOrigin.SurfacePoint(originPt.lat, originPt.lon),
            RouteDestination.LogicalEntityTarget(panoLiftId, "Panorama Gondola", preferTop = true),
            GraphOverlay()
        )
        val bottomQuery = VirtualEdgeSplitter.prepareSplitQuery(
            mammoth,
            RouteOrigin.SurfacePoint(originPt.lat, originPt.lon),
            RouteDestination.LogicalEntityTarget(panoLiftId, "Panorama Gondola", preferTop = false),
            GraphOverlay()
        )
        assertNotNull(topQuery.destNodeIndexExact)
        assertNotNull(bottomQuery.destNodeIndexExact)
        val topEle = mammoth.nodes[topQuery.destNodeIndexExact!!].eleM
        val bottomEle = mammoth.nodes[bottomQuery.destNodeIndexExact!!].eleM
        assertTrue(
            "preferTop=true ($topEle m) must resolve above preferTop=false ($bottomEle m)",
            topEle > bottomEle + 100.0
        )
    }

    @Test
    fun footwaysAndUnnamedSpursDoNotSplitRunsAndShortBridgesCoalesceAndRibbonsNormalizeNaRed() {
        val manifest = PackManifest("coalesce-hard", "Coalesce Hard", "hash", listOf(-120.1, 39.0, -119.9, 39.1), GradingSystem.NA, 256, PackStats())
        val p1 = GeoPoint(39.0000, -120.0000)
        val p2 = stepPoint(p1, 0.0, 120.0)
        val p3 = stepPoint(p2, 2.0, 15.0) // 15m snap bridge across Village Run
        val p4 = stepPoint(p3, 4.0, 140.0)
        val p5 = stepPoint(p4, 8.0, 12.0) // 12m walk before lift
        val p6 = stepPoint(p5, 180.0, 400.0) // Lift
        val p7 = stepPoint(p6, 0.0, 18.0) // 18m walk after lift
        val p8 = stepPoint(p7, 5.0, 200.0) // Lower Red Run (OSM red -> NA Blue)
        val p9 = stepPoint(p8, 10.0, 25.0) // footway 1
        val p10 = stepPoint(p9, 12.0, 35.0) // poi_walk 2 -> coalesces to 60m WALK
        val pFoot = stepPoint(p2, 10.0, 60.0)
        val pUnnamed = stepPoint(p2, 350.0, 60.0)

        val nodes = listOf(
            GraphNode(1L, p1.lat, p1.lon, 3000.0, NodeKind.PISTE),
            GraphNode(2L, p2.lat, p2.lon, 2970.0, NodeKind.PISTE),
            GraphNode(3L, p3.lat, p3.lon, 2968.0, NodeKind.PISTE),
            GraphNode(4L, p4.lat, p4.lon, 2940.0, NodeKind.PISTE),
            GraphNode(5L, p5.lat, p5.lon, 2940.0, NodeKind.GROUND_STATION),
            GraphNode(6L, p6.lat, p6.lon, 3100.0, NodeKind.GROUND_STATION),
            GraphNode(7L, p7.lat, p7.lon, 3098.0, NodeKind.PISTE),
            GraphNode(8L, p8.lat, p8.lon, 3050.0, NodeKind.PISTE),
            GraphNode(9L, p9.lat, p9.lon, 3050.0, NodeKind.PISTE),
            GraphNode(10L, p10.lat, p10.lon, 3050.0, NodeKind.POI),
            GraphNode(11L, pFoot.lat, pFoot.lon, 2970.0, NodeKind.PISTE),
            GraphNode(12L, pUnnamed.lat, pUnnamed.lon, 2960.0, NodeKind.PISTE)
        )
        val edges = listOf(
            GraphEdge(1L, 1L, 2L, 0, 1, "piste:village", EdgeKind.RUN, "Village Run", "", RawDifficulty.BLUE, 14.0, 120.0, -30.0, -0.25, false, false, false, listOf(p1, p2)),
            GraphEdge(2L, 2L, 3L, 1, 2, "snap:bridge", EdgeKind.WALK_CONNECTOR, "Connector", "", RawDifficulty.WALK, 5.0, 15.0, -2.0, -0.13, false, false, false, listOf(p2, p3)),
            GraphEdge(3L, 3L, 4L, 2, 3, "piste:village", EdgeKind.RUN, "Village Run", "", RawDifficulty.BLUE, 16.0, 140.0, -28.0, -0.20, false, false, false, listOf(p3, p4)),
            GraphEdge(4L, 4L, 5L, 3, 4, "walk:plaza1", EdgeKind.WALK_CONNECTOR, "Lift Plaza", "", RawDifficulty.WALK, 4.0, 12.0, 0.0, 0.0, false, false, false, listOf(p4, p5)),
            GraphEdge(5L, 5L, 6L, 4, 5, "lift:10", EdgeKind.LIFT_RIDE, "Summit Chair", "", RawDifficulty.LIFT, 120.0, 400.0, 160.0, 0.40, false, false, false, listOf(p5, p6)),
            GraphEdge(6L, 6L, 7L, 5, 6, "walk:plaza2", EdgeKind.WALK_CONNECTOR, "Lift Plaza", "", RawDifficulty.WALK, 6.0, 18.0, -2.0, -0.11, false, false, false, listOf(p6, p7)),
            GraphEdge(7L, 7L, 8L, 6, 7, "piste:red", EdgeKind.RUN, "Red Ridge", "", RawDifficulty.RED, 22.0, 200.0, -48.0, -0.24, false, false, false, listOf(p7, p8)),
            GraphEdge(8L, 8L, 9L, 7, 8, "footway:1", EdgeKind.WALK_CONNECTOR, "Footway", "", RawDifficulty.WALK, 15.0, 25.0, 0.0, 0.0, false, false, false, listOf(p8, p9)),
            GraphEdge(9L, 9L, 10L, 8, 9, "poi_walk:10", EdgeKind.WALK_CONNECTOR, "Lot 3", "", RawDifficulty.WALK, 25.0, 35.0, 0.0, 0.0, false, false, false, listOf(p9, p10)),
            // Competing footway & unnamed spur at node 2 must NEVER split Village Run!
            GraphEdge(10L, 2L, 11L, 1, 10, "footway:spur", EdgeKind.WALK_CONNECTOR, "Footway", "", RawDifficulty.WALK, 30.0, 60.0, 0.0, 0.0, false, false, false, listOf(p2, pFoot)),
            GraphEdge(11L, 2L, 12L, 1, 11, "piste:999999", EdgeKind.RUN, "Run 999999", "", RawDifficulty.BLUE, 8.0, 60.0, -10.0, -0.16, false, false, false, listOf(p2, pUnnamed))
        )
        val g = SkiGraph(manifest, nodes, edges, emptyList(), emptyList())
        val built = RouteStepBuilder.buildRoute(
            graph = g,
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Lot 3",
            segments = (1L..9L).map { seg(g, it) },
            fallbackEndPoint = p10,
            profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK),
            overlay = GraphOverlay()
        )
        // Steps expected: [Village Run (coalesced over 15m snap + absorbed 12m walk), Summit Chair (with 18m unload apron), Red Ridge, Lot 3 (60m WALK), ARRIVE]
        assertEquals(5, built.steps.size)
        assertEquals("Village Run", built.steps[0].name)
        assertEquals(287.0, built.steps[0].distanceMeters, 1.0)
        assertFalse(built.steps[0].maneuver.hasCompetingBranchWithin35Deg)
        assertEquals("Summit Chair", built.steps[1].name)
        assertEquals(StepKind.LIFT, built.steps[1].kind)
        assertEquals(418.0, built.steps[1].distanceMeters, 1.0)
        assertEquals("Red Ridge", built.steps[2].name)
        assertEquals(200.0, built.steps[2].distanceMeters, 1.0)
        assertEquals(StepKind.WALK, built.steps[3].kind)
        assertEquals("Lot 3", built.steps[3].name)
        assertEquals("Walk to Lot 3", RouteStepBuilder.formatStepDisplayName(built.steps[3], GradingSystem.NA))
        assertEquals(60.0, built.steps[3].distanceMeters, 1.0)
        assertEquals(StepKind.ARRIVE, built.steps[4].kind)

        // Check NA BLUE + RED normalization inside buildLegRibbons
        val blueAndRed = RouteStepBuilder.buildRoute(
            graph = g,
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Bottom",
            segments = listOf(seg(g, 1L), seg(g, 7L)),
            fallbackEndPoint = p8,
            profile = RiderProfile(maxDifficulty = DifficultyTier.BLACK),
            overlay = GraphOverlay()
        )
        assertEquals(
            "Adjacent NA BLUE and OSM RED steps must merge into 1 blue leg ribbon",
            1,
            blueAndRed.legRibbons.size
        )
    }

    private fun stepPoint(origin: GeoPoint, bearingDeg: Double, distM: Double): GeoPoint {
        val rad = Math.toRadians(bearingDeg)
        val dNorth = distM * kotlin.math.cos(rad)
        val dEast = distM * kotlin.math.sin(rad)
        val mPerDegLat = 111_195.0
        val mPerDegLon = mPerDegLat * kotlin.math.cos(Math.toRadians(origin.lat))
        return GeoPoint(
            lat = origin.lat + dNorth / mPerDegLat,
            lon = origin.lon + dEast / mPerDegLon
        )
    }

    private fun seg(graph: SkiGraph, edgeId: Long): TraversedSegment {
        val e = graph.edgeById(edgeId)!!
        return TraversedSegment(
            edgeId = e.edgeId,
            fromNode = e.fromNode,
            toNode = e.toNode,
            fromIndex = e.fromIndex,
            toIndex = e.toIndex,
            logicalEntityId = e.logicalEntityId,
            edgeKind = e.edgeKind,
            name = e.name,
            pisteRef = e.pisteRef,
            difficulty = e.difficulty,
            lengthM = e.lengthM,
            etaDurationS = e.baseDurationS,
            liftWaitS = 0.0,
            eleDeltaM = e.eleDeltaM,
            isSurfaceLift = e.isSurfaceLift,
            coords = e.coords
        )
    }

    private fun buildCoalescingAndForkTestGraph(): SkiGraph {
        val manifest = PackManifest("test", "Test", "hash", listOf(-120.0, 39.0, -119.9, 39.1), GradingSystem.NA, 256, PackStats())
        val nodes = listOf(
            GraphNode(1, 39.0000, -120.0000, 3000.0, NodeKind.PISTE),
            GraphNode(2, 39.0009, -120.0000, 2980.0, NodeKind.PISTE),
            GraphNode(3, 39.0018, -120.0001, 2960.0, NodeKind.PISTE),
            GraphNode(4, 39.0027, -120.0003, 2940.0, NodeKind.PISTE),
            GraphNode(5, 39.0025, -120.0006, 2940.0, NodeKind.PISTE),
            GraphNode(6, 39.0035, -120.0012, 2910.0, NodeKind.PISTE),
            GraphNode(7, 39.0045, -120.0020, 2880.0, NodeKind.PISTE)
        )
        val nMap = nodes.indices.associateBy { nodes[it].nodeId }
        fun edge(id: Long, u: Long, v: Long, lid: String, name: String, len: Double): GraphEdge {
            val nu = nodes[nMap[u]!!]
            val nv = nodes[nMap[v]!!]
            return GraphEdge(
                edgeId = id, fromNode = u, toNode = v, fromIndex = nMap[u]!!, toIndex = nMap[v]!!,
                logicalEntityId = lid, edgeKind = EdgeKind.RUN, name = name, pisteRef = "",
                difficulty = RawDifficulty.BLUE, baseDurationS = len / 9.0, lengthM = len,
                eleDeltaM = nv.eleM - nu.eleM, avgGrade = -0.2, isCatwalk = false,
                isSurfaceLift = false, allowDownload = false,
                coords = listOf(GeoPoint(nu.lat, nu.lon), GeoPoint(nv.lat, nv.lon))
            )
        }
        val edges = listOf(
            edge(1L, 1L, 2L, "piste:1", "Run A", 100.0),
            edge(2L, 2L, 3L, "piste:1", "Run A", 100.0),
            edge(3L, 3L, 4L, "piste:1", "Run A", 100.0),
            // Competing fork at node 3 (~18° left of Run A)
            edge(4L, 3L, 5L, "piste:2", "Fork B", 100.0),
            edge(5L, 4L, 6L, "piste:9999", "Run 9999", 120.0),
            edge(6L, 6L, 7L, "piste:3", "Alpine Way", 150.0)
        )
        return SkiGraph(manifest, nodes, edges, emptyList(), emptyList())
    }

    private fun buildBowlPenaltyTestGraph(): SkiGraph {
        val manifest = PackManifest("bowl-test", "Bowl Test", "hash", listOf(-120.01, 39.0, -119.99, 39.01), GradingSystem.NA, 256, PackStats())
        val nodes = listOf(
            GraphNode(1, 39.0000, -120.0010, 3000.0, NodeKind.BOWL_PORTAL),
            GraphNode(2, 39.0000, -120.0000, 3000.0, NodeKind.BOWL_PORTAL),
            GraphNode(3, 39.0020, -120.0005, 3001.5, NodeKind.BOWL_PORTAL), // +1.5m slight bench <= 2.0m
            GraphNode(4, 39.0010, -120.0002, 3003.5, NodeKind.BOWL_INTERIOR) // +3.5m uphill > 2.0m (blocked!)
        )
        val poly = PolygonWithHoles(
            exterior = listOf(
                GeoPoint(39.0000, -120.0010),
                GeoPoint(39.0000, -120.0000),
                GeoPoint(39.0020, -120.0005),
                GeoPoint(39.0000, -120.0010)
            ),
            holes = emptyList()
        )
        val bowl = BowlPolygon(1L, "piste:bowl1", "Test Bowl", RawDifficulty.BLACK, listOf(poly))
        val edge1 = GraphEdge(
            edgeId = 1L, fromNode = 1L, toNode = 3L, fromIndex = 0, toIndex = 2,
            logicalEntityId = "piste:bowl1", edgeKind = EdgeKind.BOWL_EDGE,
            name = "Test Bowl", pisteRef = "", difficulty = RawDifficulty.BLACK,
            baseDurationS = 180.0, lengthM = 220.0, eleDeltaM = 1.5, avgGrade = 0.007,
            isCatwalk = false, isSurfaceLift = false, allowDownload = false,
            coords = listOf(GeoPoint(39.0000, -120.0010), GeoPoint(39.0020, -120.0005))
        )
        val edge2 = GraphEdge(
            edgeId = 2L, fromNode = 4L, toNode = 2L, fromIndex = 3, toIndex = 1,
            logicalEntityId = "piste:bowl1", edgeKind = EdgeKind.BOWL_EDGE,
            name = "Test Bowl", pisteRef = "", difficulty = RawDifficulty.BLACK,
            baseDurationS = 20.0, lengthM = 110.0, eleDeltaM = -3.5, avgGrade = -0.03,
            isCatwalk = false, isSurfaceLift = false, allowDownload = false,
            coords = listOf(GeoPoint(39.0010, -120.0002), GeoPoint(39.0000, -120.0000))
        )
        return SkiGraph(manifest, nodes, listOf(edge1, edge2), listOf(bowl), emptyList())
    }

    private fun buildIsolatedEdgeGraph(template: GraphEdge): SkiGraph {
        val manifest = PackManifest("iso", "Iso", "hash", listOf(-119.1, 37.6, -119.0, 37.7), GradingSystem.NA, 256, PackStats())
        val n1 = GraphNode(1L, template.coords.first().lat, template.coords.first().lon, 2868.0, NodeKind.PISTE)
        val n2 = GraphNode(2L, template.coords.last().lat, template.coords.last().lon, 2745.0, NodeKind.PISTE)
        val e = template.copy(edgeId = 1L, fromNode = 1L, toNode = 2L, fromIndex = 0, toIndex = 1)
        return SkiGraph(manifest, listOf(n1, n2), listOf(e), emptyList(), emptyList())
    }

    private fun buildMixedDifficultySnapGraph(): SkiGraph {
        val manifest = PackManifest("mixed", "Mixed", "hash", listOf(-120.1, 39.0, -119.9, 39.1), GradingSystem.NA, 256, PackStats())
        val nodes = listOf(
            GraphNode(1L, 39.0000, -120.0005, 3000.0, NodeKind.PISTE),
            GraphNode(2L, 39.0000, 0.0 - 119.9995, 2980.0, NodeKind.PISTE),
            GraphNode(3L, 39.00032, -120.0005, 2995.0, NodeKind.PISTE), // ~35m north of (39.0000, -120.0000)
            GraphNode(4L, 39.00032, -119.9990, 2970.0, NodeKind.PISTE),
            GraphNode(5L, 39.00032, -119.9990, 2970.0, NodeKind.POI)
        )
        val eBlack = GraphEdge(
            1L, 1L, 2L, 0, 1, "piste:black", EdgeKind.RUN, "Black Chute", "", RawDifficulty.BLACK,
            10.0, 90.0, -20.0, -0.22, false, false, false,
            listOf(GeoPoint(39.0000, -120.0005), GeoPoint(39.0000, -119.9995))
        )
        val eGreen = GraphEdge(
            2L, 3L, 4L, 2, 3, "piste:green", EdgeKind.RUN, "Easy Way", "", RawDifficulty.GREEN,
            25.0, 130.0, -25.0, -0.19, false, false, false,
            listOf(GeoPoint(39.00032, -120.0005), GeoPoint(39.00032, -119.9990))
        )
        val ePoiWalk = GraphEdge(
            3L, 4L, 5L, 3, 4, "poi_walk:5", EdgeKind.WALK_CONNECTOR, "Base", "", RawDifficulty.WALK,
            2.0, 2.0, 0.0, 0.0, false, false, false,
            listOf(GeoPoint(39.00032, -119.9990), GeoPoint(39.00032, -119.9990))
        )
        val poi = com.malamute.ski.graph.SkiPoi(1L, "Base", "information", 39.00032, -119.9990, 5L)
        return SkiGraph(manifest, nodes, listOf(eBlack, eGreen, ePoiWalk), emptyList(), listOf(poi))
    }

    private fun buildEuGradingTestGraph(): SkiGraph {
        val manifest = PackManifest("eu-test", "Dolomiti", "hash", listOf(11.8, 46.5, 11.9, 46.6), GradingSystem.EU, 256, PackStats())
        val nodes = listOf(
            GraphNode(1L, 46.5500, 11.8500, 2500.0, NodeKind.PISTE),
            GraphNode(2L, 46.5520, 11.8520, 2350.0, NodeKind.PISTE),
            GraphNode(3L, 46.5520, 11.8520, 2350.0, NodeKind.POI)
        )
        val eRed = GraphEdge(
            1L, 1L, 2L, 0, 1, "piste:14", EdgeKind.RUN, "Piste 14", "14", RawDifficulty.RED,
            30.0, 270.0, -150.0, -0.35, false, false, false,
            listOf(GeoPoint(46.5500, 11.8500), GeoPoint(46.5520, 11.8520))
        )
        val ePoi = GraphEdge(
            2L, 2L, 3L, 1, 2, "poi_walk:3", EdgeKind.WALK_CONNECTOR, "Rifugio", "", RawDifficulty.WALK,
            2.0, 2.0, 0.0, 0.0, false, false, false,
            listOf(GeoPoint(46.5520, 11.8520), GeoPoint(46.5520, 11.8520))
        )
        val poi = com.malamute.ski.graph.SkiPoi(1L, "Rifugio", "restaurant", 46.5520, 11.8520, 3L)
        return SkiGraph(manifest, nodes, listOf(eRed, ePoi), emptyList(), listOf(poi))
    }

    @Test
    fun graphOverlayComposesAvoidsLiveHoldsAndLiveClosuresCorrectly() {
        val overlay = GraphOverlay(
            avoidedEntityIds = setOf("piste:fast"),
            liveHoldEntityIds = setOf("piste:hold"),
            liveClosedEntityIds = setOf("piste:alt"),
            waitOverrideSeconds = mapOf("lift:1" to 420)
        )

        assertTrue(overlay.isAvoided("piste:fast"))
        assertFalse(overlay.isAvoided("piste:hold"))
        assertFalse(overlay.isAvoided("piste:alt"))

        assertTrue(overlay.isLiveHold("piste:hold"))
        assertFalse(overlay.isLiveHold("piste:fast"))

        assertTrue(overlay.isLiveClosed("piste:alt"))
        assertFalse(overlay.isLiveClosed("piste:fast"))

        assertTrue(overlay.isBlocked("piste:fast"))
        assertTrue(overlay.isBlocked("piste:alt"))
        assertFalse(overlay.isBlocked("piste:hold"))
        assertFalse(overlay.isBlocked("piste:other"))

        val clearedAvoids = overlay.withoutAllAvoided()
        assertTrue(clearedAvoids.avoidedEntityIds.isEmpty())
        assertFalse(clearedAvoids.isAvoided("piste:fast"))
        assertFalse(clearedAvoids.isBlocked("piste:fast"))
        assertTrue(clearedAvoids.isLiveHold("piste:hold"))
        assertTrue(clearedAvoids.isLiveClosed("piste:alt"))
        assertTrue(clearedAvoids.isBlocked("piste:alt"))
        assertEquals(420, clearedAvoids.waitOverrideSeconds["lift:1"])

        // Routing verification on a 2-branch graph: piste:fast (10s) vs piste:alt (30s)
        val manifest = PackManifest("overlay", "Overlay", "hash", listOf(-120.1, 39.0, -119.9, 39.1), GradingSystem.NA, 256, PackStats())
        val p1 = GeoPoint(39.0000, -120.0000)
        val p2 = stepPoint(p1, 0.0, 200.0)
        val nodes = listOf(
            GraphNode(1L, p1.lat, p1.lon, 3000.0, NodeKind.PISTE),
            GraphNode(2L, p2.lat, p2.lon, 2940.0, NodeKind.PISTE),
            GraphNode(3L, p2.lat, p2.lon, 2940.0, NodeKind.POI)
        )
        val fastEdge = GraphEdge(
            1L, 1L, 2L, 0, 1, "piste:fast", EdgeKind.RUN, "Fast Line", "", RawDifficulty.BLUE,
            10.0, 200.0, -60.0, -0.30, false, false, false, listOf(p1, p2)
        )
        val altEdge = GraphEdge(
            2L, 1L, 2L, 0, 1, "piste:alt", EdgeKind.RUN, "Alt Line", "", RawDifficulty.BLUE,
            30.0, 240.0, -60.0, -0.25, false, false, false, listOf(p1, p2)
        )
        val poiWalk = GraphEdge(
            3L, 2L, 3L, 1, 2, "poi_walk:3", EdgeKind.WALK_CONNECTOR, "Base", "", RawDifficulty.WALK,
            2.0, 2.0, 0.0, 0.0, false, false, false, listOf(p2, p2)
        )
        val poi = com.malamute.ski.graph.SkiPoi(1L, "Base", "lodge", p2.lat, p2.lon, 3L)
        val g = SkiGraph(manifest, nodes, listOf(fastEdge, altEdge, poiWalk), emptyList(), listOf(poi))
        val origin = RouteOrigin.GraphNodeOrigin(1L)
        val dest = RouteDestination.PoiTarget(poi)

        // 1. liveHold keeps edge routable
        val holdRes = SkiRouter.route(g, origin, dest, overlay = GraphOverlay(liveHoldEntityIds = setOf("piste:fast")))
        assertTrue(holdRes.routes.isNotEmpty())
        assertTrue(holdRes.routes.first().steps.any { "piste:fast" in it.logicalEntityIds })

        // 2. Personal avoid blocks piste:fast and forces bypass via piste:alt
        val avoidRes = SkiRouter.route(g, origin, dest, overlay = GraphOverlay().withAvoided("piste:fast"))
        assertTrue(avoidRes.routes.isNotEmpty())
        assertFalse(avoidRes.routes.first().steps.any { "piste:fast" in it.logicalEntityIds })
        assertTrue(avoidRes.routes.first().steps.any { "piste:alt" in it.logicalEntityIds })

        // 3. Live closure blocks piste:fast and forces bypass via piste:alt
        val liveClosedRes = SkiRouter.route(g, origin, dest, overlay = GraphOverlay(liveClosedEntityIds = setOf("piste:fast")))
        assertTrue(liveClosedRes.routes.isNotEmpty())
        assertFalse(liveClosedRes.routes.first().steps.any { "piste:fast" in it.logicalEntityIds })
        assertTrue(liveClosedRes.routes.first().steps.any { "piste:alt" in it.logicalEntityIds })

        // 4. Both blocked -> empty; withoutAllAvoided unblocks personal avoid while keeping live closure blocked
        val bothBlocked = GraphOverlay(
            avoidedEntityIds = setOf("piste:fast"),
            liveClosedEntityIds = setOf("piste:alt")
        )
        assertTrue(SkiRouter.route(g, origin, dest, overlay = bothBlocked).routes.isEmpty())
        val afterClear = bothBlocked.withoutAllAvoided()
        val unblockedRes = SkiRouter.route(g, origin, dest, overlay = afterClear)
        assertTrue(unblockedRes.routes.isNotEmpty())
        assertTrue(unblockedRes.routes.first().steps.any { "piste:fast" in it.logicalEntityIds })
        assertFalse(unblockedRes.routes.first().steps.any { "piste:alt" in it.logicalEntityIds })
    }

    @Test
    fun wave13aTwoModeRouterCoalescedCountsVirtualSplitterAndHeavenlyEastPeakContracts() {
        // 1. SkiGraphStore.readRunLiftCounts matches manifest coalesced counts & load() fallback matches identically
        val heavenlyDir = File(tempRoot, "heavenly")
        locateSkipack("heavenly").inputStream().use { PackExtractor.extractZipToDirectory(it, heavenlyDir) }
        val heavenly = SkiGraphStore.load(heavenlyDir)
        val counted = SkiGraphStore.readRunLiftCounts(File(heavenlyDir, "graph.sqlite"))
        assertNotNull(counted)
        assertEquals(heavenly.manifest.stats.runs, counted!!.first)
        assertEquals(heavenly.manifest.stats.lifts, counted.second)

        val zeroStatsManifest = heavenly.manifest.copy(stats = heavenly.manifest.stats.copy(runs = 0, lifts = 0))
        val fallbackDir = File(tempRoot, "heavenly_fallback")
        fallbackDir.mkdirs()
        File(heavenlyDir, "graph.sqlite").copyTo(File(fallbackDir, "graph.sqlite"), overwrite = true)
        File(fallbackDir, "manifest.json").writeText(
            """{"resort_id":"${zeroStatsManifest.resort_id}","name":"${zeroStatsManifest.name}","pack_hash":"${zeroStatsManifest.pack_hash}","bbox":${zeroStatsManifest.bbox},"grading_system":"NA","dem_tile_size":256,"stats":{"nodes":${zeroStatsManifest.stats.nodes},"edges":${zeroStatsManifest.stats.edges},"bowls":0,"pois":${zeroStatsManifest.stats.pois},"runs":0,"lifts":0}}"""
        )
        val fallbackGraph = SkiGraphStore.load(fallbackDir)
        assertEquals(counted.first, fallbackGraph.manifest.stats.runs)
        assertEquals(counted.second, fallbackGraph.manifest.stats.lifts)

        // 2. 2-mode unclip(+25s) + clip-in(+20s) rejects short mid-mountain snap shortcut in favor of continuous RUN
        val manifest = PackManifest("w13a", "Wave 13A", "h", listOf(-120.1, 39.0, -119.9, 39.1), GradingSystem.NA, 256, PackStats())
        val p0 = GeoPoint(39.0000, -120.0000)
        val p1 = stepPoint(p0, 180.0, 100.0)
        val p2 = stepPoint(p1, 180.0, 200.0)
        val p3 = stepPoint(p1, 90.0, 25.0) // snap target 25m away -> shorter raw ETA (40s vs 45s), but +45s unclip/clip-in!
        val nodes = listOf(
            GraphNode(1L, p0.lat, p0.lon, 3000.0, NodeKind.PISTE),
            GraphNode(2L, p1.lat, p1.lon, 2970.0, NodeKind.PISTE),
            GraphNode(3L, p2.lat, p2.lon, 2920.0, NodeKind.PISTE),
            GraphNode(4L, p3.lat, p3.lon, 2969.0, NodeKind.PISTE),
            GraphNode(5L, p2.lat, p2.lon, 2920.0, NodeKind.HUB_PLAZA),
            GraphNode(6L, p2.lat, p2.lon, 2920.0, NodeKind.POI)
        )
        val edges = listOf(
            GraphEdge(1L, 1L, 2L, 0, 1, "piste:main", EdgeKind.RUN, "Main Run", "", RawDifficulty.BLUE, 15.0, 100.0, -30.0, -0.3, false, false, false, listOf(p0, p1)),
            GraphEdge(2L, 2L, 3L, 1, 2, "piste:main", EdgeKind.RUN, "Main Run", "", RawDifficulty.BLUE, 45.0, 200.0, -50.0, -0.25, false, false, false, listOf(p1, p2)),
            GraphEdge(3L, 2L, 4L, 1, 3, "snap:2-4", EdgeKind.WALK_CONNECTOR, "Connector", "", RawDifficulty.WALK, 25.0, 25.0, -1.0, -0.04, false, false, false, listOf(p1, p3)),
            GraphEdge(4L, 4L, 3L, 3, 2, "piste:bypass", EdgeKind.RUN, "Bypass Run", "", RawDifficulty.BLUE, 10.0, 120.0, -49.0, -0.4, false, false, false, listOf(p3, p2)),
            GraphEdge(5L, 3L, 5L, 2, 4, "plaza:1", EdgeKind.WALK_CONNECTOR, "Plaza", "", RawDifficulty.WALK, 42.0, 50.0, 0.0, 0.0, false, false, false, listOf(p2, stepPoint(p2, 90.0, 50.0))),
            GraphEdge(6L, 5L, 6L, 4, 5, "poi_walk:6", EdgeKind.WALK_CONNECTOR, "East Peak Lodge", "", RawDifficulty.WALK, 8.0, 10.0, 0.0, 0.0, false, false, false, listOf(stepPoint(p2, 90.0, 50.0), p2))
        )
        val modeGraph = SkiGraph(manifest, nodes, edges, emptyList(), listOf(com.malamute.ski.graph.SkiPoi(1L, "East Peak Lodge", "lodge", p2.lat, p2.lon, 6L)))
        val modeRoute = SkiRouter.route(
            modeGraph,
            RouteOrigin.GraphNodeOrigin(1L),
            RouteDestination.PoiTarget(modeGraph.pois.first())
        )
        assertTrue(modeRoute.routes.isNotEmpty())
        val firstRoute = modeRoute.routes.first()
        assertTrue(
            "2-mode router must stay on Main Run instead of unclipping onto snap:2-4",
            firstRoute.steps.none { "snap:2-4" in it.logicalEntityIds }
        )
        assertEquals(
            "Walk to East Peak Lodge",
            RouteStepBuilder.formatStepDisplayName(firstRoute.steps[firstRoute.steps.size - 2], GradingSystem.NA, includeLookahead = false)
        )

        // 3. VirtualEdgeSplitter caps walk:* / snap:* at 50m while plaza:* / footway:* snap up to 200m
        val pWalkFar = stepPoint(p0, 90.0, 80.0)
        val pPlazaFar = stepPoint(p0, 270.0, 80.0)
        val snapGraph = SkiGraph(
            manifest,
            listOf(
                GraphNode(1L, pWalkFar.lat, pWalkFar.lon, 3000.0, NodeKind.PISTE),
                GraphNode(2L, pWalkFar.lat, pWalkFar.lon, 3000.0, NodeKind.HUB_PLAZA),
                GraphNode(3L, pPlazaFar.lat, pPlazaFar.lon, 3000.0, NodeKind.HUB_PLAZA),
                GraphNode(4L, pPlazaFar.lat, pPlazaFar.lon, 3000.0, NodeKind.GROUND_STATION)
            ),
            listOf(
                GraphEdge(1L, 1L, 2L, 0, 1, "walk:1-2", EdgeKind.WALK_CONNECTOR, "Lift Plaza", "", RawDifficulty.WALK, 10.0, 12.0, 0.0, 0.0, false, false, false, listOf(pWalkFar, stepPoint(pWalkFar, 0.0, 12.0))),
                GraphEdge(2L, 3L, 4L, 2, 3, "plaza:1", EdgeKind.WALK_CONNECTOR, "Plaza", "", RawDifficulty.WALK, 10.0, 12.0, 0.0, 0.0, false, false, false, listOf(pPlazaFar, stepPoint(pPlazaFar, 0.0, 12.0)))
            ),
            emptyList(),
            emptyList()
        )
        val snapsAtOrigin = VirtualEdgeSplitter.snapSurfaceCandidates(snapGraph, p0.lat, p0.lon, GraphOverlay())
        assertTrue(snapsAtOrigin.none { it.edge.logicalEntityId.startsWith("walk:") })
        assertTrue(snapsAtOrigin.any { it.edge.logicalEntityId.startsWith("plaza:") })

        // 4. VirtualEdgeSplitter LogicalEntityTarget(preferTop=true) allows top-15% vertical span arrival
        val top15RunGraph = SkiGraph(
            manifest,
            listOf(
                GraphNode(1L, p0.lat, p0.lon, 3000.0, NodeKind.PISTE), // 100%
                GraphNode(2L, p1.lat, p1.lon, 2990.0, NodeKind.PISTE), // 90% (within top 15% of 100m span!)
                GraphNode(3L, p2.lat, p2.lon, 2900.0, NodeKind.PISTE)  // 0%
            ),
            listOf(
                GraphEdge(1L, 1L, 2L, 0, 1, "piste:long", EdgeKind.RUN, "Long Run", "", RawDifficulty.BLUE, 10.0, 100.0, -10.0, -0.1, false, false, false, listOf(p0, p1)),
                GraphEdge(2L, 2L, 3L, 1, 2, "piste:long", EdgeKind.RUN, "Long Run", "", RawDifficulty.BLUE, 20.0, 200.0, -90.0, -0.45, false, false, false, listOf(p1, p2))
            ),
            emptyList(),
            emptyList()
        )
        val qTop15 = VirtualEdgeSplitter.prepareSplitQuery(
            top15RunGraph,
            RouteOrigin.GraphNodeOrigin(2L),
            RouteDestination.LogicalEntityTarget("piste:long", "Long Run", preferTop = true),
            GraphOverlay()
        )
        assertTrue(qTop15.isExactDestNode(0))
        assertTrue(qTop15.isExactDestNode(1))
        assertFalse(qTop15.isExactDestNode(2))

        // 5. Real Heavenly East Peak Lodge routes all resolve cleanly with hub walk naming
        val eastPeakLodge = heavenly.pois.first { it.name == "East Peak Lodge" }
        val calLodge = heavenly.pois.first { it.name == "Heavenly California Lodge" }
        val dipperLiftId = "lift:313466538"
        val skyLiftId = "lift:313466703"
        val gondolaId = "lift:313466568"

        fun findLiftTop(lid: String): Long = heavenly.edgesByLogicalEntityId[lid]!!
            .map { heavenly.edges[it] }
            .first { it.edgeKind == EdgeKind.LIFT_ALIGHT }
            .toNode

        val r1 = SkiRouter.route(heavenly, RouteOrigin.GraphNodeOrigin(eastPeakLodge.anchorNodeId), RouteDestination.LogicalEntityTarget(dipperLiftId, "Dipper Express", preferTop = false))
        assertTrue("Expected East Peak Lodge -> Dipper Express: ${r1.failureReason}", r1.routes.isNotEmpty())
        assertTrue(RouteStepBuilder.formatStepDisplayName(r1.routes.first().steps.first(), GradingSystem.NA, false).startsWith("Walk across plaza toward "))

        val r2 = SkiRouter.route(heavenly, RouteOrigin.GraphNodeOrigin(findLiftTop(skyLiftId)), RouteDestination.PoiTarget(eastPeakLodge))
        assertTrue("Expected Sky Express:top -> East Peak Lodge: ${r2.failureReason}", r2.routes.isNotEmpty())

        val r3 = SkiRouter.route(heavenly, RouteOrigin.GraphNodeOrigin(findLiftTop(gondolaId)), RouteDestination.PoiTarget(eastPeakLodge))
        assertTrue("Expected Heavenly Gondola:top -> East Peak Lodge: ${r3.failureReason}", r3.routes.isNotEmpty())

        val r4 = SkiRouter.route(heavenly, RouteOrigin.GraphNodeOrigin(eastPeakLodge.anchorNodeId), RouteDestination.PoiTarget(calLodge))
        assertTrue("Expected East Peak Lodge -> California Lodge: ${r4.failureReason}", r4.routes.isNotEmpty())

        val r5 = SkiRouter.route(heavenly, RouteOrigin.GraphNodeOrigin(calLodge.anchorNodeId), RouteDestination.PoiTarget(eastPeakLodge))
        assertTrue("Expected California Lodge -> East Peak Lodge: ${r5.failureReason}", r5.routes.isNotEmpty())

        val r6 = SkiRouter.route(heavenly, RouteOrigin.GraphNodeOrigin(findLiftTop(dipperLiftId)), RouteDestination.PoiTarget(eastPeakLodge))
        assertTrue("Expected Dipper Express:top -> East Peak Lodge: ${r6.failureReason}", r6.routes.isNotEmpty())
    }

    @Test
    fun semanticRouteDeduplicationCollapsesSliversAndParallelSameNamedWaysAndTracksAgreement() {
        val manifest = PackManifest("sem-na", "Semantic NA", "hash", listOf(-120.1, 39.0, -119.9, 39.1), GradingSystem.NA, 256, PackStats())
        val p0 = GeoPoint(39.0000, -120.0000)
        val p1 = stepPoint(p0, 180.0, 200.0)
        val p2 = stepPoint(p1, 180.0, 35.0) // < 60m apron/bowl sliver
        val p3 = stepPoint(p2, 180.0, 250.0)
        val p4 = stepPoint(p3, 180.0, 10.0) // poi_walk
        val pAlt = stepPoint(p1, 190.0, 180.0)

        // 1. Two routes differing only by a 35m < 60m bowl sliver + parallel OSM way IDs + NA RED vs BLUE collapse to 1 route!
        val nodes = listOf(
            GraphNode(1L, p0.lat, p0.lon, 3000.0, NodeKind.PISTE),
            GraphNode(2L, p1.lat, p1.lon, 2940.0, NodeKind.PISTE),
            GraphNode(3L, p2.lat, p2.lon, 2930.0, NodeKind.PISTE),
            GraphNode(4L, p3.lat, p3.lon, 2860.0, NodeKind.PISTE),
            GraphNode(5L, p4.lat, p4.lon, 2860.0, NodeKind.POI),
            GraphNode(6L, pAlt.lat, pAlt.lon, 2890.0, NodeKind.PISTE)
        )
        val edges = listOf(
            // Fastest path: Broadway (piste:b1, 200m) -> Apron Sliver (35m < 60m) -> Broadway (piste:b2, 250m)
            GraphEdge(1L, 1L, 2L, 0, 1, "piste:b1", EdgeKind.RUN, "Broadway", "", RawDifficulty.BLUE, 18.0, 200.0, -60.0, -0.3, false, false, false, listOf(p0, p1)),
            GraphEdge(2L, 2L, 3L, 1, 2, "piste:sliver", EdgeKind.BOWL_EDGE, "Apron Sliver", "", RawDifficulty.BLACK, 4.0, 35.0, -10.0, -0.28, false, false, false, listOf(p1, p2)),
            GraphEdge(3L, 3L, 4L, 2, 3, "piste:b2", EdgeKind.RUN, "Broadway", "", RawDifficulty.RED, 22.0, 250.0, -70.0, -0.28, false, false, false, listOf(p2, p3)),
            // Easier direct bypass with same trail name "Broadway" (BLUE): 285m, slightly slower (45s vs 40s) so Fastest picks sliver+b2, Easier picks b3!
            GraphEdge(4L, 2L, 4L, 1, 3, "piste:b3", EdgeKind.RUN, "Broadway", "", RawDifficulty.BLUE, 27.0, 285.0, -80.0, -0.28, false, false, false, listOf(p1, p3)),
            GraphEdge(5L, 4L, 5L, 3, 4, "poi_walk:5", EdgeKind.WALK_CONNECTOR, "Lodge", "", RawDifficulty.WALK, 2.0, 10.0, 0.0, 0.0, false, false, false, listOf(p3, p4)),
            // True distinct alternate black run for multi-strategy 2-card check
            GraphEdge(6L, 2L, 6L, 1, 5, "piste:chute", EdgeKind.RUN, "Steep Chute", "", RawDifficulty.BLACK, 12.0, 180.0, -50.0, -0.28, false, false, false, listOf(p1, pAlt)),
            GraphEdge(7L, 6L, 4L, 5, 3, "piste:chute", EdgeKind.RUN, "Steep Chute", "", RawDifficulty.BLACK, 12.0, 180.0, -30.0, -0.17, false, false, false, listOf(pAlt, p3))
        )
        // Part A: when Steep Chute is avoided, all 3 strategies traverse Broadway and collapse to 1 card with all 3 matchedTradeOffs!
        val g1 = SkiGraph(manifest, nodes, edges, emptyList(), listOf(com.malamute.ski.graph.SkiPoi(1L, "Lodge", "lodge", p4.lat, p4.lon, 5L)))
        val collapsedRes = SkiRouter.route(
            g1,
            RouteOrigin.GraphNodeOrigin(1L),
            RouteDestination.PoiTarget(g1.pois.first()),
            RiderProfile(maxDifficulty = DifficultyTier.BLACK),
            GraphOverlay().withAvoided("piste:chute")
        )
        assertEquals(1, collapsedRes.routes.size)
        val soleRoute = collapsedRes.routes.first()
        assertEquals(listOf("run:broadway:BLUE"), soleRoute.semanticRouteSignature)
        assertEquals(
            listOf(RouteTradeOff.FASTEST, RouteTradeOff.EASIER, RouteTradeOff.FEWEST_LIFTS),
            soleRoute.matchedTradeOffs
        )

        // Part B: when Steep Chute is open (faster total ETA: 18+12+12 = 42s vs 45s on Broadway) and marked catwalk,
        // Fastest picks Steep Chute while Easier & Fewest Lifts both collapse onto Broadway -> 2 unique cards!
        val g2 = SkiGraph(
            manifest,
            nodes,
            edges.map { e ->
                when (e.edgeId) {
                    2L, 3L -> e.copy(baseDurationS = 16.0)
                    6L -> e.copy(baseDurationS = 8.0, isCatwalk = true)
                    7L -> e.copy(baseDurationS = 8.0)
                    else -> e
                }
            },
            emptyList(),
            listOf(com.malamute.ski.graph.SkiPoi(1L, "Lodge", "lodge", p4.lat, p4.lon, 5L))
        )
        val twoCardRes = SkiRouter.route(
            g2,
            RouteOrigin.GraphNodeOrigin(1L),
            RouteDestination.PoiTarget(g2.pois.first()),
            RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        )
        // Wait: Fastest = b1->sliver->b2 (18+16+16=50s) vs b1->Steep Chute (18+12+12=42s)!
        // Easier = Broadway (BLUE <= BLACK), Fewest Lifts = Broadway or Steep Chute; set Steep Chute catwalk/lift bias or check:
        assertTrue("Expected 2 unique routes (Steep Chute vs Broadway), got ${twoCardRes.routes.map { it.tradeOff to it.semanticRouteSignature }}", twoCardRes.routes.size == 2)
        assertEquals(RouteTradeOff.FASTEST, twoCardRes.routes[0].tradeOff)
        assertEquals(RouteTradeOff.EASIER, twoCardRes.routes[1].tradeOff)
        assertEquals(
            listOf(RouteTradeOff.EASIER, RouteTradeOff.FEWEST_LIFTS),
            twoCardRes.routes[1].matchedTradeOffs
        )

        // Part C: EU grading keeps RED and BLUE distinct even when sharing a trail name
        val euGraph = SkiGraph(manifest.copy(grading_system = GradingSystem.EU), nodes, edges, emptyList(), g1.pois)
        val segBlue = TraversedSegment(1L, 1L, 2L, 0, 1, "piste:1", EdgeKind.RUN, " Piste 14 ", "14", RawDifficulty.BLUE, 120.0, 15.0, 0.0, -20.0, false, listOf(p0, p1))
        val segRed = segBlue.copy(edgeId = 2L, difficulty = RawDifficulty.RED)
        assertEquals(listOf("run:piste 14:BLUE"), RouteStepBuilder.buildSemanticSignature(g1, listOf(segBlue)))
        assertEquals(listOf("run:piste 14:BLUE"), RouteStepBuilder.buildSemanticSignature(g1, listOf(segRed))) // NA normalizes RED->BLUE
        assertEquals(listOf("run:piste 14:RED"), RouteStepBuilder.buildSemanticSignature(euGraph, listOf(segRed))) // EU keeps RED
    }

    @Test
    fun wave14HubPlazaLodgeAnchoringAndClusterRadiusRoutes() {
        val greenProfile = RiderProfile(maxDifficulty = DifficultyTier.GREEN)

        // 1. Palisades: Tiegel:top -> The Chalet & The Chalet -> Yellow both succeed under GREEN
        val tiegelTopNode = palisades.edges.asSequence()
            .filter { it.edgeKind == EdgeKind.RUN && it.name == "Tiegel" }
            .maxBy { palisades.nodes[it.fromIndex].eleM }
            .fromNode
        val theChalet = palisades.pois.first { it.name == "The Chalet" }
        val tiegelToChalet = SkiRouter.route(
            palisades,
            RouteOrigin.GraphNodeOrigin(tiegelTopNode),
            RouteDestination.PoiTarget(theChalet),
            profile = greenProfile
        )
        assertTrue("Expected Palisades Tiegel:top -> The Chalet under GREEN: ${tiegelToChalet.failureReason}", tiegelToChalet.routes.isNotEmpty())
        assertTrue(tiegelToChalet.routes.first().maxDifficulty.rank <= DifficultyTier.GREEN.rank)

        val yellowLiftId = palisades.edges.first { it.edgeKind == EdgeKind.LIFT_RIDE && it.name == "Yellow" }.logicalEntityId
        val chaletToYellow = SkiRouter.route(
            palisades,
            RouteOrigin.GraphNodeOrigin(theChalet.anchorNodeId),
            RouteDestination.LogicalEntityTarget(yellowLiftId, "Yellow", preferTop = false),
            profile = greenProfile
        )
        assertTrue("Expected Palisades The Chalet -> Yellow under GREEN: ${chaletToYellow.failureReason}", chaletToYellow.routes.isNotEmpty())
        assertTrue(chaletToYellow.routes.first().maxDifficulty.rank <= DifficultyTier.GREEN.rank)

        // 2. Whistler: Glacier Creek Lodge -> Jersey Cream Express succeeds under GREEN
        val glacierCreek = whistler.pois.first { it.name == "Glacier Creek Lodge" }
        val jerseyCreamLiftId = whistler.edges.first {
            it.edgeKind == EdgeKind.LIFT_RIDE && it.name == "Jersey Cream Express"
        }.logicalEntityId
        val glacierToJersey = SkiRouter.route(
            whistler,
            RouteOrigin.GraphNodeOrigin(glacierCreek.anchorNodeId),
            RouteDestination.LogicalEntityTarget(jerseyCreamLiftId, "Jersey Cream Express", preferTop = false),
            profile = greenProfile
        )
        assertTrue("Expected Whistler Glacier Creek Lodge -> Jersey Cream Express under GREEN: ${glacierToJersey.failureReason}", glacierToJersey.routes.isNotEmpty())
        assertTrue(glacierToJersey.routes.first().maxDifficulty.rank <= DifficultyTier.GREEN.rank)

        // 3. Heavenly: East Peak Lodge -> Dipper Express routes directly across plaza with 0 RUN slivers
        val heavenlyDir = File(tempRoot, "heavenly_w14")
        locateSkipack("heavenly").inputStream().use { PackExtractor.extractZipToDirectory(it, heavenlyDir) }
        val heavenly = SkiGraphStore.load(heavenlyDir)
        val eastPeakLodge = heavenly.pois.first { it.name == "East Peak Lodge" }
        val dipperLiftId = heavenly.edges.first {
            it.edgeKind == EdgeKind.LIFT_RIDE && it.name == "Dipper Express"
        }.logicalEntityId
        val eastPeakToDipper = SkiRouter.route(
            heavenly,
            RouteOrigin.GraphNodeOrigin(eastPeakLodge.anchorNodeId),
            RouteDestination.LogicalEntityTarget(dipperLiftId, "Dipper Express", preferTop = false)
        )
        assertTrue("Expected Heavenly East Peak Lodge -> Dipper Express: ${eastPeakToDipper.failureReason}", eastPeakToDipper.routes.isNotEmpty())
        val directRoute = eastPeakToDipper.routes.first()
        assertTrue(
            "Expected 0 RUN/BOWL slivers on East Peak Lodge -> Dipper Express plaza walk, got ${directRoute.steps.map { it.kind to it.name }}",
            directRoute.steps.none { it.kind == StepKind.RUN || it.kind == StepKind.BOWL }
        )
    }

    @Test
    fun wave16aMogulGladedFlagsSoftCostMultipliersFailureDiagnosisAndDistinctLiftRibbons() {
        // 1. Real packs expose isMogul / isGladed on edges & bowls + Heavenly Mott/Killebrew routes succeed
        val heavenlyDir = File(tempRoot, "heavenly_w16a")
        locateSkipack("heavenly").inputStream().use { PackExtractor.extractZipToDirectory(it, heavenlyDir) }
        val heavenly = SkiGraphStore.load(heavenlyDir)
        assertTrue("Heavenly must contain mogul edges", heavenly.edges.any { it.isMogul })
        assertTrue("Heavenly must contain gladed edges", heavenly.edges.any { it.isGladed })
        assertTrue("Whistler must contain gladed bowls", whistler.bowls.any { it.isGladed })
        assertTrue(
            "Palisades piste:249144528 must resolve piste:name 'Poulsen's Gully'",
            palisades.edgesByLogicalEntityId["piste:249144528"]?.firstOrNull()?.let { palisades.edges[it].name } == "Poulsen's Gully"
        )

        val dipperLiftId = "lift:313466538"
        val dipperTop = heavenly.edgesByLogicalEntityId[dipperLiftId]!!
            .map { heavenly.edges[it] }
            .first { it.edgeKind == EdgeKind.LIFT_ALIGHT }
            .toNode
        for (targetName in listOf("Bobs Boulevard", "Outer Limits", "Stateline", "Bill's")) {
            val targetEdge = heavenly.edges.first { it.edgeKind == EdgeKind.RUN && it.name == targetName }
            val res = SkiRouter.route(
                heavenly,
                RouteOrigin.GraphNodeOrigin(dipperTop),
                RouteDestination.LogicalEntityTarget(targetEdge.logicalEntityId, targetName, preferTop = true),
                profile = RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK)
            )
            assertTrue("Expected Dipper Express:top -> $targetName route: ${res.failureReason}", res.routes.isNotEmpty())
        }

        // 2. Legacy pack without is_mogul / is_gladed columns loads cleanly via PRAGMA table_info fallback
        val legacyDir = File(tempRoot, "legacy_pack").apply { mkdirs() }
        File(legacyDir, "manifest.json").writeText(
            """{"resort_id":"legacy","name":"Legacy","pack_hash":"000000000000","bbox":[-120.1,39.0,-119.9,39.1],"grading_system":"NA","dem_tile_size":256,"stats":{"nodes":2,"edges":1,"bowls":1,"pois":0}}"""
        )
        val legacyDb = File(legacyDir, "graph.sqlite")
        java.sql.DriverManager.getConnection("jdbc:sqlite:${legacyDb.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                st.execute("CREATE TABLE nodes (node_id INTEGER PRIMARY KEY, lat REAL, lon REAL, ele_m REAL, node_kind TEXT)")
                st.execute("CREATE TABLE edges (edge_id INTEGER PRIMARY KEY, from_node INTEGER, to_node INTEGER, logical_entity_id TEXT, edge_kind TEXT, name TEXT, piste_ref TEXT, difficulty TEXT, base_duration_s REAL, length_m REAL, ele_delta_m REAL, avg_grade REAL, is_catwalk INTEGER, is_surface_lift INTEGER, allow_download INTEGER, geom_wkb BLOB)")
                st.execute("CREATE TABLE bowls (bowl_id INTEGER PRIMARY KEY, logical_entity_id TEXT, name TEXT, difficulty TEXT, poly_wkb BLOB)")
                st.execute("CREATE TABLE pois (poi_id INTEGER PRIMARY KEY, name TEXT, category TEXT, lat REAL, lon REAL, anchor_node_id INTEGER)")
                st.execute("INSERT INTO nodes VALUES (1, 39.000, -120.000, 3000.0, 'PISTE'), (2, 39.002, -120.000, 2900.0, 'PISTE')")
                st.execute("INSERT INTO edges VALUES (1, 1, 2, 'piste:1', 'RUN', 'Old Run', '', 'blue', 20.0, 220.0, -100.0, -0.45, 0, 0, 0, X'')")
                st.execute("INSERT INTO bowls VALUES (1, 'piste:2', 'Old Bowl', 'black', X'')")
            }
        }
        val legacyGraph = SkiGraphStore.load(legacyDir)
        assertEquals(1, legacyGraph.edgeCount)
        assertFalse(legacyGraph.edges.first().isMogul)
        assertFalse(legacyGraph.edges.first().isGladed)
        assertEquals(1, legacyGraph.bowls.size)
        assertFalse(legacyGraph.bowls.first().isMogul)
        assertFalse(legacyGraph.bowls.first().isGladed)

        // 3. Soft 4.0x cost multiplier on avoidMoguls / avoidGlades + syntheticBowlEdge propagation + failure diagnosis
        val manifest = PackManifest("w16a", "Wave 16A", "h", listOf(-120.1, 39.0, -119.9, 39.1), GradingSystem.NA, 256, PackStats())
        val p1 = GeoPoint(39.0000, -120.0000)
        val p2 = stepPoint(p1, 0.0, 200.0)
        val p3 = stepPoint(p2, 90.0, 200.0)
        val pIso = stepPoint(p1, 270.0, 500.0)
        val nodes = listOf(
            GraphNode(1L, p1.lat, p1.lon, 3000.0, NodeKind.PISTE),
            GraphNode(2L, p2.lat, p2.lon, 2920.0, NodeKind.PISTE),
            GraphNode(3L, p2.lat, p2.lon, 2920.0, NodeKind.POI),
            GraphNode(4L, pIso.lat, pIso.lon, 2800.0, NodeKind.POI),
            GraphNode(5L, p3.lat, p3.lon, 2860.0, NodeKind.BOWL_PORTAL)
        )
        val mogulEdge = GraphEdge(
            1L, 1L, 2L, 0, 1, "piste:mogul", EdgeKind.RUN, "Bump Run", "", RawDifficulty.BLACK,
            20.0, 200.0, -80.0, -0.40, false, false, false, listOf(p1, p2),
            isMogul = true, isGladed = false
        )
        val gladeEdge = GraphEdge(
            2L, 1L, 2L, 0, 1, "piste:glade", EdgeKind.RUN, "Tree Line", "", RawDifficulty.BLACK,
            20.0, 200.0, -80.0, -0.40, false, false, false, listOf(p1, p2),
            isMogul = false, isGladed = true
        )
        val groomedBypass = GraphEdge(
            3L, 1L, 2L, 0, 1, "piste:groomed", EdgeKind.RUN, "Groomer", "", RawDifficulty.BLACK,
            35.0, 260.0, -80.0, -0.31, false, false, false, listOf(p1, p2),
            isMogul = false, isGladed = false
        )
        val poiWalk = GraphEdge(
            4L, 2L, 3L, 1, 2, "poi_walk:3", EdgeKind.WALK_CONNECTOR, "Base", "", RawDifficulty.WALK,
            2.0, 2.0, 0.0, 0.0, false, false, false, listOf(p2, p2)
        )
        val gladedBowl = BowlPolygon(
            1L,
            "piste:gbowl",
            "Gladed Bowl",
            RawDifficulty.BLACK,
            listOf(
                PolygonWithHoles(
                    listOf(
                        GeoPoint(38.999, -120.001),
                        GeoPoint(39.003, -120.001),
                        GeoPoint(39.003, -119.996),
                        GeoPoint(38.999, -119.996),
                        GeoPoint(38.999, -120.001)
                    ),
                    emptyList()
                )
            ),
            isMogul = true,
            isGladed = true
        )
        val gBowlEdge = GraphEdge(
            5L, 1L, 5L, 0, 4, "piste:gbowl", EdgeKind.BOWL_EDGE, "Gladed Bowl", "", RawDifficulty.BLACK,
            25.0, 200.0, -60.0, -0.30, false, false, false, listOf(p1, p3),
            isMogul = true, isGladed = true
        )
        val basePoi = com.malamute.ski.graph.SkiPoi(1L, "Base Lodge", "lodge", p2.lat, p2.lon, 3L)
        val isoPoi = com.malamute.ski.graph.SkiPoi(2L, "Island Lodge", "lodge", pIso.lat, pIso.lon, 4L)
        val g = SkiGraph(manifest, nodes, listOf(mogulEdge, gladeEdge, groomedBypass, poiWalk, gBowlEdge), listOf(gladedBowl), listOf(basePoi, isoPoi))

        val (_, baseMogulCost) = SkiRouter.computeEdgeEtaAndCost(g, mogulEdge, RouteTradeOff.FASTEST, RiderProfile(), GraphOverlay())
        val (_, avoidMogulCost) = SkiRouter.computeEdgeEtaAndCost(g, mogulEdge, RouteTradeOff.FASTEST, RiderProfile(avoidMoguls = true), GraphOverlay())
        assertEquals(baseMogulCost * 4.0, avoidMogulCost, 1e-6)

        val (_, baseGladeCost) = SkiRouter.computeEdgeEtaAndCost(g, gladeEdge, RouteTradeOff.FASTEST, RiderProfile(), GraphOverlay())
        val (_, avoidGladeCost) = SkiRouter.computeEdgeEtaAndCost(g, gladeEdge, RouteTradeOff.FASTEST, RiderProfile(avoidGlades = true), GraphOverlay())
        assertEquals(baseGladeCost * 4.0, avoidGladeCost, 1e-6)

        // With both avoidMoguls + avoidGlades, soft 4x penalty picks Groomer (35s vs 80s)
        val preferGroomer = SkiRouter.route(
            g,
            RouteOrigin.GraphNodeOrigin(1L),
            RouteDestination.PoiTarget(basePoi),
            RiderProfile(maxDifficulty = DifficultyTier.BLACK, avoidMoguls = true, avoidGlades = true)
        )
        assertEquals("piste:groomed", preferGroomer.routes.first().steps.first().primaryEntityId)

        // Soft penalty never hard-filters when Groomer is blocked (still routes over mogul/glade!)
        val soleMogulAllowed = SkiRouter.route(
            g,
            RouteOrigin.GraphNodeOrigin(1L),
            RouteDestination.PoiTarget(basePoi),
            RiderProfile(maxDifficulty = DifficultyTier.BLACK, avoidMoguls = true, avoidGlades = true),
            GraphOverlay().withAvoided("piste:groomed").withAvoided("piste:glade")
        )
        assertTrue(soleMogulAllowed.routes.isNotEmpty())
        assertEquals("piste:mogul", soleMogulAllowed.routes.first().steps.first().primaryEntityId)

        // syntheticBowlEdge propagates BowlPolygon isMogul & isGladed flags
        val bowlSplit = VirtualEdgeSplitter.prepareSplitQuery(
            g,
            RouteOrigin.SurfacePoint(39.0000, -120.0005),
            RouteDestination.PoiTarget(basePoi),
            GraphOverlay()
        )
        val synthBowl = bowlSplit.outgoingFromOrigin.firstOrNull { it.isBowlInteriorShortcut }?.baseEdge
        assertNotNull(synthBowl)
        assertTrue(synthBowl!!.isMogul)
        assertTrue(synthBowl.isGladed)

        // SkiRouter error reason distinguishes disconnect vs avoided vs difficulty cap
        val disconnectedRes = SkiRouter.route(
            g,
            RouteOrigin.GraphNodeOrigin(1L),
            RouteDestination.PoiTarget(isoPoi),
            RiderProfile(maxDifficulty = DifficultyTier.BLUE)
        )
        assertEquals("No connected route available to Island Lodge", disconnectedRes.failureReason)

        val avoidedRes = SkiRouter.route(
            g,
            RouteOrigin.GraphNodeOrigin(1L),
            RouteDestination.PoiTarget(basePoi),
            RiderProfile(maxDifficulty = DifficultyTier.BLACK),
            GraphOverlay().withAvoided("piste:mogul").withAvoided("piste:glade").withAvoided("piste:groomed")
        )
        assertEquals("No open route with current avoided runs", avoidedRes.failureReason)

        val closedRes = SkiRouter.route(
            g,
            RouteOrigin.GraphNodeOrigin(1L),
            RouteDestination.PoiTarget(basePoi),
            RiderProfile(maxDifficulty = DifficultyTier.BLACK),
            GraphOverlay(liveClosedEntityIds = setOf("piste:mogul", "piste:glade", "piste:groomed"))
        )
        assertEquals("No open route due to resort closures", closedRes.failureReason)

        val capRes = SkiRouter.route(
            g,
            RouteOrigin.GraphNodeOrigin(1L),
            RouteDestination.PoiTarget(basePoi),
            RiderProfile(maxDifficulty = DifficultyTier.BLUE)
        )
        assertEquals("No open route within Blue difficulty cap", capRes.failureReason)

        // 4. buildLegRibbons keeps distinct consecutive lifts separate
        val l1 = GraphNode(1L, p1.lat, p1.lon, 2500.0, NodeKind.GROUND_STATION)
        val l2 = GraphNode(2L, p2.lat, p2.lon, 2700.0, NodeKind.GROUND_STATION)
        val l3 = GraphNode(3L, p3.lat, p3.lon, 2950.0, NodeKind.GROUND_STATION)
        val liftGraph = SkiGraph(
            manifest,
            listOf(l1, l2, l3),
            listOf(
                GraphEdge(1L, 1L, 2L, 0, 1, "lift:10", EdgeKind.LIFT_RIDE, "Lower Lift", "", RawDifficulty.LIFT, 120.0, 500.0, 200.0, 0.4, false, false, false, listOf(p1, p2)),
                GraphEdge(2L, 2L, 3L, 1, 2, "lift:20", EdgeKind.LIFT_RIDE, "Upper Lift", "", RawDifficulty.LIFT, 150.0, 600.0, 250.0, 0.4, false, false, false, listOf(p2, p3))
            ),
            emptyList(),
            emptyList()
        )
        val twoLiftRoute = RouteStepBuilder.buildRoute(
            graph = liftGraph,
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Summit",
            segments = listOf(seg(liftGraph, 1L), seg(liftGraph, 2L)),
            fallbackEndPoint = p3,
            profile = RiderProfile(),
            overlay = GraphOverlay()
        )
        assertEquals(2, twoLiftRoute.legRibbons.size)
        assertEquals(listOf("lift:10", "lift:20"), twoLiftRoute.legRibbons.map { it.logicalEntityId })

        // 5. SkiRouter preset vs explicit switch honesty:
        // Selecting Snowboarder preset then explicitly turning OFF avoidCatwalks / avoidSurfaceLifts
        // must NOT secretly penalize catwalks or surface lifts on FASTEST or EASIER.
        val catwalkEdge = GraphEdge(
            10L, 1L, 2L, 0, 1, "piste:catwalk", EdgeKind.RUN, "Long Flat", "", RawDifficulty.GREEN,
            30.0, 200.0, -5.0, -0.025, true, false, false, listOf(p1, p2)
        )
        val surfaceLiftEdge = GraphEdge(
            11L, 1L, 2L, 0, 1, "lift:tbar", EdgeKind.LIFT_RIDE, "Alpine T-Bar", "", RawDifficulty.LIFT,
            100.0, 400.0, 120.0, 0.30, false, true, false, listOf(p1, p2)
        )
        val skierBaseProfile = RiderProfile(
            riderType = RiderType.SKIER,
            avoidCatwalks = false,
            avoidSurfaceLifts = false
        )
        val boardExplicitOffProfile = RiderProfile(
            riderType = RiderType.SNOWBOARDER,
            avoidCatwalks = false,
            avoidSurfaceLifts = false
        )
        val boardPresetProfile = RiderProfile().applyPreset(RiderType.SNOWBOARDER)

        for (tradeOff in listOf(RouteTradeOff.FASTEST, RouteTradeOff.EASIER)) {
            val (_, skierCatCost) = SkiRouter.computeEdgeEtaAndCost(g, catwalkEdge, tradeOff, skierBaseProfile, GraphOverlay())
            val (_, boardOffCatCost) = SkiRouter.computeEdgeEtaAndCost(g, catwalkEdge, tradeOff, boardExplicitOffProfile, GraphOverlay())
            assertEquals(
                "Snowboarder with avoidCatwalks=false must not secretly penalize catwalks on $tradeOff",
                skierCatCost,
                boardOffCatCost,
                1e-6
            )
            val (_, boardOnCatCost) = SkiRouter.computeEdgeEtaAndCost(g, catwalkEdge, tradeOff, boardPresetProfile, GraphOverlay())
            assertTrue(boardOnCatCost > boardOffCatCost)

            val (_, skierSurfCost) = SkiRouter.computeEdgeEtaAndCost(g, surfaceLiftEdge, tradeOff, skierBaseProfile, GraphOverlay())
            val (_, boardOffSurfCost) = SkiRouter.computeEdgeEtaAndCost(g, surfaceLiftEdge, tradeOff, boardExplicitOffProfile, GraphOverlay())
            assertEquals(
                "Snowboarder with avoidSurfaceLifts=false must not secretly penalize surface lifts on $tradeOff",
                skierSurfCost,
                boardOffSurfCost,
                1e-6
            )
            val (_, boardOnSurfCost) = SkiRouter.computeEdgeEtaAndCost(g, surfaceLiftEdge, tradeOff, boardPresetProfile, GraphOverlay())
            assertTrue(boardOnSurfCost > boardOffSurfCost)
        }
    }

    @Test
    fun syntheticUnanchoredPoiFallsBackToSurfaceSnappingWithoutAnchorError() {
        val stumpEdge = mammoth.edges.first {
            it.edgeKind == EdgeKind.RUN && it.name == "Stump Alley" && it.lengthM > 300.0
        }
        val origPt = GeoMath.slicePolyline(stumpEdge.coords, 0.2, 0.2).first()
        val destPt = GeoMath.slicePolyline(stumpEdge.coords, 0.8, 0.8).first()

        val syntheticPoi = com.malamute.ski.graph.SkiPoi(
            poiId = -1L,
            name = "Information",
            category = "information",
            lat = destPt.lat,
            lon = destPt.lon,
            anchorNodeId = -1L
        )

        val split = VirtualEdgeSplitter.prepareSplitQuery(
            mammoth,
            RouteOrigin.SurfacePoint(origPt.lat, origPt.lon),
            RouteDestination.PoiTarget(syntheticPoi),
            GraphOverlay()
        )
        assertNull("Unanchored synthetic POI must not fail with anchor node -1 error", split.failureReason)
        assertTrue(split.incomingToDest.isNotEmpty() || split.directEdges.isNotEmpty())

        val routeRes = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(origPt.lat, origPt.lon),
            RouteDestination.PoiTarget(syntheticPoi)
        )
        assertNull(routeRes.failureReason)
        assertTrue("Expected route to synthetic unanchored POI", routeRes.routes.isNotEmpty())
        assertEquals("Information", routeRes.routes.first().destinationLabel)
    }

    @Test
    fun wave16gSearchExcludesSyntheticConnectorsAndPromotesCoalescedDifficultyAndBridgedRuns() {
        // 1. [HIGH-1] Zero "Connector" or snap:* entries in Heavenly & Whistler search catalogs
        val heavenlyDir = File(tempRoot, "heavenly_w16g")
        locateSkipack("heavenly").inputStream().use { PackExtractor.extractZipToDirectory(it, heavenlyDir) }
        val heavenly = SkiGraphStore.load(heavenlyDir)

        for (graph in listOf(heavenly, whistler)) {
            assertTrue(
                "${graph.manifest.resort_id} searchableDestinations must contain 0 'Connector' titles",
                graph.searchableDestinations.none { it.title.equals("Connector", ignoreCase = true) }
            )
            assertTrue(
                "${graph.manifest.resort_id} searchableDestinations must contain 0 snap:* entities",
                graph.searchableDestinations.none {
                    (it as? SearchDestination.RunOrBowl)?.logicalEntityId?.startsWith("snap:") == true ||
                        (it as? SearchDestination.Lift)?.logicalEntityId?.startsWith("snap:") == true
                }
            )
        }
        assertTrue(
            DestinationSearch.search(heavenly, "Connector").none {
                it.title.equals("Connector", ignoreCase = true) ||
                    ((it as? SearchDestination.RunOrBowl)?.logicalEntityId?.startsWith("snap:") == true)
            }
        )

        // Verify valid trails starting with "Lift " or "Run " (e.g. "Lift Line", "Run Out") remain searchable
        // while synthetic snap:* RUN edges and "Connector" RUN edges are excluded.
        val m = PackManifest("w16g", "Wave 16G", "h", listOf(-120.1, 39.0, -119.9, 39.1), GradingSystem.NA, 256, PackStats())
        val p0 = GeoPoint(39.0000, -120.0000)
        val p1 = stepPoint(p0, 0.0, 100.0)
        val p2 = stepPoint(p1, 0.0, 18.0) // < 40 m bridge
        val p3 = stepPoint(p2, 0.0, 100.0)
        val p4 = stepPoint(p3, 18.0, 100.0)
        val p5 = stepPoint(p4, 0.0, 25.0) // < 40 m tail double_black connector
        val pFork = stepPoint(p3, 5.0, 90.0) // competing fork within +20 deg at p3
        val pLiftTop = stepPoint(p5, 180.0, 300.0)
        val pEnd = stepPoint(pLiftTop, 0.0, 20.0)

        val searchNodes = listOf(
            GraphNode(1L, p0.lat, p0.lon, 3000.0, NodeKind.PISTE),
            GraphNode(2L, p1.lat, p1.lon, 2970.0, NodeKind.PISTE),
            GraphNode(3L, p2.lat, p2.lon, 2965.0, NodeKind.PISTE),
            GraphNode(4L, p3.lat, p3.lon, 2935.0, NodeKind.PISTE),
            GraphNode(5L, p4.lat, p4.lon, 2905.0, NodeKind.PISTE),
            GraphNode(6L, p5.lat, p5.lon, 2895.0, NodeKind.GROUND_STATION),
            GraphNode(7L, pFork.lat, pFork.lon, 2910.0, NodeKind.PISTE),
            GraphNode(8L, pLiftTop.lat, pLiftTop.lon, 3020.0, NodeKind.GROUND_STATION),
            GraphNode(9L, pEnd.lat, pEnd.lon, 3015.0, NodeKind.POI)
        )
        val eMain1 = GraphEdge(1L, 1L, 2L, 0, 1, "piste:main", EdgeKind.RUN, "Lift Line", "", RawDifficulty.BLUE, 10.0, 100.0, -30.0, -0.30, false, false, false, listOf(p0, p1))
        val eBridge = GraphEdge(2L, 2L, 3L, 1, 2, "snap:bridge", EdgeKind.RUN, "Connector", "", RawDifficulty.BLUE, 2.0, 18.0, -5.0, -0.28, false, false, false, listOf(p1, p2))
        val eMain2 = GraphEdge(3L, 3L, 4L, 2, 3, "piste:main", EdgeKind.RUN, "Lift Line", "", RawDifficulty.BLUE, 10.0, 100.0, -30.0, -0.30, false, false, false, listOf(p2, p3))
        val eMain3 = GraphEdge(4L, 4L, 5L, 3, 4, "piste:main", EdgeKind.RUN, "Lift Line", "", RawDifficulty.BLUE, 10.0, 100.0, -30.0, -0.30, false, false, false, listOf(p3, p4))
        val eFork = GraphEdge(5L, 4L, 7L, 3, 6, "piste:side", EdgeKind.RUN, "Run Out", "", RawDifficulty.BLACK, 10.0, 90.0, -25.0, -0.28, false, false, false, listOf(p3, pFork))
        val eCustomSnap = GraphEdge(6L, 5L, 6L, 4, 5, "snap:gate-short", EdgeKind.RUN, "Gate Spur", "", RawDifficulty.DOUBLE_BLACK, 3.0, 25.0, -10.0, -0.40, false, false, false, listOf(p4, p5))
        val eLift = GraphEdge(7L, 6L, 8L, 5, 7, "lift:1", EdgeKind.LIFT_RIDE, "Ridge Chair", "", RawDifficulty.LIFT, 80.0, 300.0, 125.0, 0.42, false, false, false, listOf(p5, pLiftTop))
        val eTailDoubleBlack = GraphEdge(8L, 8L, 9L, 7, 8, "snap:exit-gate", EdgeKind.RUN, "Connector", "", RawDifficulty.DOUBLE_BLACK, 3.0, 20.0, -5.0, -0.25, false, false, false, listOf(pLiftTop, pEnd))
        val eNonSnapConnector = GraphEdge(9L, 4L, 5L, 3, 4, "piste:conn-non-snap", EdgeKind.RUN, "Connector", "", RawDifficulty.BLUE, 8.0, 60.0, -10.0, -0.17, false, false, false, listOf(p3, p4))

        val g = SkiGraph(
            m,
            searchNodes,
            listOf(eMain1, eBridge, eMain2, eMain3, eFork, eCustomSnap, eLift, eTailDoubleBlack, eNonSnapConnector),
            emptyList(),
            emptyList()
        )
        val searchIds = g.searchableDestinations.filterIsInstance<SearchDestination.RunOrBowl>().map { it.logicalEntityId }.toSet()
        assertEquals(setOf("piste:main", "piste:side"), searchIds)

        // Verify Pack runs/lifts summary counts (SkiGraphStore & built manifest.json) match Search exclusion identically:
        // "Connector" (even with non-snap ID) and snap:* edges are elided, while "Lift Line" & "Run Out" count!
        val countDir = File(tempRoot, "w16g_counts").apply { mkdirs() }
        File(countDir, "manifest.json").writeText(
            """{"resort_id":"w16g-cnt","name":"Counts","pack_hash":"000000000000","bbox":[-120.1,39.0,-119.9,39.1],"grading_system":"NA","dem_tile_size":256,"stats":{"nodes":9,"edges":9,"bowls":0,"pois":0,"runs":0,"lifts":0}}"""
        )
        val countDb = File(countDir, "graph.sqlite")
        java.sql.DriverManager.getConnection("jdbc:sqlite:${countDb.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                st.execute("CREATE TABLE nodes (node_id INTEGER PRIMARY KEY, lat REAL, lon REAL, ele_m REAL, node_kind TEXT)")
                st.execute("CREATE TABLE edges (edge_id INTEGER PRIMARY KEY, from_node INTEGER, to_node INTEGER, logical_entity_id TEXT, edge_kind TEXT, name TEXT, piste_ref TEXT, difficulty TEXT, base_duration_s REAL, length_m REAL, ele_delta_m REAL, avg_grade REAL, is_catwalk INTEGER, is_surface_lift INTEGER, allow_download INTEGER, geom_wkb BLOB)")
                st.execute("CREATE TABLE bowls (bowl_id INTEGER PRIMARY KEY, logical_entity_id TEXT, name TEXT, difficulty TEXT, poly_wkb BLOB)")
                st.execute("CREATE TABLE pois (poi_id INTEGER PRIMARY KEY, name TEXT, category TEXT, lat REAL, lon REAL, anchor_node_id INTEGER)")
                for (n in searchNodes) {
                    st.execute("INSERT INTO nodes VALUES (${n.nodeId}, ${n.lat}, ${n.lon}, ${n.eleM}, '${n.kind.name}')")
                }
                for (e in listOf(eMain1, eBridge, eMain2, eMain3, eFork, eCustomSnap, eLift, eTailDoubleBlack, eNonSnapConnector)) {
                    st.execute(
                        "INSERT INTO edges VALUES (${e.edgeId}, ${e.fromNode}, ${e.toNode}, '${e.logicalEntityId}', '${e.edgeKind.name}', '${e.name}', '', '${e.difficulty.wireName}', ${e.baseDurationS}, ${e.lengthM}, ${e.eleDeltaM}, ${e.avgGrade}, 0, 0, 0, X'')"
                    )
                }
            }
        }
        val loadedCountsGraph = SkiGraphStore.load(countDir)
        assertEquals(2, loadedCountsGraph.manifest.stats.runs)
        assertEquals(1, loadedCountsGraph.manifest.stats.lifts)
        assertEquals(2 to 1, SkiGraphStore.readRunLiftCounts(countDb))
        assertTrue(heavenly.manifest.stats.runs > 0 && heavenly.manifest.stats.lifts > 0)

        // 2. [MEDIUM-2] Two same-run RUN steps bridged by < 40 m snap:* EdgeKind.RUN coalesce cleanly (bridged == true)
        val bridgedCoalesce = RouteStepBuilder.buildRoute(
            graph = g,
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Mid",
            segments = listOf(seg(g, 1L), seg(g, 2L), seg(g, 3L)),
            fallbackEndPoint = p3,
            profile = RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK),
            overlay = GraphOverlay()
        )
        assertEquals(
            "Same-run segments bridged by <40m snap:* EdgeKind.RUN must coalesce into 1 step + ARRIVE",
            2,
            bridgedCoalesce.steps.size
        )
        assertEquals("Lift Line", bridgedCoalesce.steps[0].name)
        assertEquals(218.0, bridgedCoalesce.steps[0].distanceMeters, 1.0)

        // When a competing fork ("Run Out") exists at the exit of the <40m snap:* bridge, steps split AND preserve isSameRunContinuation + fork lookup
        val bridgedWithPrefixAndFork = RouteStepBuilder.buildRoute(
            graph = g,
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Bottom",
            segments = listOf(seg(g, 1L), seg(g, 2L), seg(g, 3L), seg(g, 4L)),
            fallbackEndPoint = p4,
            profile = RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK),
            overlay = GraphOverlay()
        )
        assertEquals(3, bridgedWithPrefixAndFork.steps.size)
        assertEquals("Lift Line", bridgedWithPrefixAndFork.steps[0].name)
        assertEquals(218.0, bridgedWithPrefixAndFork.steps[0].distanceMeters, 1.0)
        assertTrue(bridgedWithPrefixAndFork.steps[0].maneuver.isSameRunContinuation)
        assertEquals(listOf("Run Out"), bridgedWithPrefixAndFork.steps[0].maneuver.divergingBranches.map { it.name })

        // Verify line 872 collectDivergingBranches when <40m snap:* EdgeKind.RUN is prepended onto nxt after a >=40m walk
        val pWalkStart = stepPoint(p1, 180.0, 50.0)
        val nWalkStart = GraphNode(10L, pWalkStart.lat, pWalkStart.lon, 2970.0, NodeKind.PISTE)
        val eLongWalk = GraphEdge(11L, 10L, 2L, 9, 1, "footway:1", EdgeKind.WALK_CONNECTOR, "Village Walk", "", RawDifficulty.WALK, 40.0, 50.0, 0.0, 0.0, false, false, false, listOf(pWalkStart, p1))
        val eBridgeToMain3 = GraphEdge(12L, 2L, 4L, 1, 3, "snap:mid-gap", EdgeKind.RUN, "Connector", "", RawDifficulty.BLUE, 2.0, 18.0, -5.0, -0.28, false, false, false, listOf(p1, p3))
        val gPrefixedNxt = SkiGraph(
            m,
            searchNodes + nWalkStart,
            listOf(eLongWalk, eBridgeToMain3, eMain3, eFork),
            emptyList(),
            emptyList()
        )
        val prefixedForkRoute = RouteStepBuilder.buildRoute(
            graph = gPrefixedNxt,
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Bottom",
            segments = listOf(
                seg(gPrefixedNxt, 11L),
                seg(gPrefixedNxt, 12L),
                seg(gPrefixedNxt, 4L)
            ),
            fallbackEndPoint = p4,
            profile = RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK),
            overlay = GraphOverlay()
        )
        assertEquals(3, prefixedForkRoute.steps.size)
        assertEquals(StepKind.WALK, prefixedForkRoute.steps[0].kind)
        assertEquals(listOf("Run Out"), prefixedForkRoute.steps[0].maneuver.divergingBranches.map { it.name })

        // 3. [MEDIUM-1] Multi-leg black + double_black coalescing (snap:killebrew-gate) AND <40m DOUBLE_BLACK connector promotion
        val kg1 = GraphEdge(20L, 1L, 2L, 0, 1, "snap:killebrew-gate", EdgeKind.RUN, "Connector", "", RawDifficulty.BLACK, 20.0, 210.0, -15.0, -0.07, false, false, false, listOf(p0, p1))
        val kg2 = GraphEdge(21L, 2L, 3L, 1, 2, "snap:killebrew-gate", EdgeKind.RUN, "Connector", "", RawDifficulty.DOUBLE_BLACK, 20.0, 210.0, -10.0, -0.05, false, false, false, listOf(p1, p2))
        val gKillebrew = SkiGraph(m, searchNodes, listOf(kg1, kg2), emptyList(), emptyList())
        val kgBuilt = RouteStepBuilder.buildRoute(
            graph = gKillebrew,
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Killebrew",
            segments = listOf(seg(gKillebrew, 20L), seg(gKillebrew, 21L)),
            fallbackEndPoint = p2,
            profile = RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK),
            overlay = GraphOverlay()
        )
        assertEquals(2, kgBuilt.steps.size)
        assertEquals(RawDifficulty.DOUBLE_BLACK, kgBuilt.steps[0].difficulty)
        assertEquals(RawDifficulty.DOUBLE_BLACK, kgBuilt.rawMaxDifficulty)
        assertEquals(DifficultyTier.DOUBLE_BLACK, kgBuilt.maxDifficulty)

        // Trailing <40m DOUBLE_BLACK connector absorbed into BLUE RUN AND trailing <40m DOUBLE_BLACK absorbed after LIFT
        val promotedRunRoute = RouteStepBuilder.buildRoute(
            graph = g,
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Summit",
            segments = listOf(seg(g, 4L), seg(g, 6L), seg(g, 7L), seg(g, 8L)),
            fallbackEndPoint = pEnd,
            profile = RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK),
            overlay = GraphOverlay()
        )
        assertEquals(
            "Absorbed <40m DOUBLE_BLACK connector must promote RUN step difficulty",
            RawDifficulty.DOUBLE_BLACK,
            promotedRunRoute.steps.first { it.kind == StepKind.RUN }.difficulty
        )
        assertEquals(RawDifficulty.DOUBLE_BLACK, promotedRunRoute.rawMaxDifficulty)
        assertEquals(DifficultyTier.DOUBLE_BLACK, promotedRunRoute.maxDifficulty)

        // Leading <40m DOUBLE_BLACK connector prepended into BLUE RUN promotes step difficulty
        val leadingPromoRoute = RouteStepBuilder.buildRoute(
            graph = g,
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Bottom",
            segments = listOf(seg(g, 8L).copy(fromNode = 1L, toNode = 2L, fromIndex = 0, toIndex = 1), seg(g, 3L).copy(fromNode = 2L, toNode = 4L, fromIndex = 1, toIndex = 3)),
            fallbackEndPoint = p3,
            profile = RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK),
            overlay = GraphOverlay()
        )
        assertEquals(RawDifficulty.DOUBLE_BLACK, leadingPromoRoute.steps.first().difficulty)
        assertEquals(RawDifficulty.DOUBLE_BLACK, leadingPromoRoute.rawMaxDifficulty)
        assertEquals(DifficultyTier.DOUBLE_BLACK, leadingPromoRoute.maxDifficulty)

        // Even if the only DOUBLE_BLACK segment is a <40m RUN absorbed into a LIFT step, route maxDifficulty sees it
        val liftWithTailDbRoute = RouteStepBuilder.buildRoute(
            graph = g,
            tradeOff = RouteTradeOff.FASTEST,
            destinationLabel = "Top",
            segments = listOf(seg(g, 7L), seg(g, 8L)),
            fallbackEndPoint = pEnd,
            profile = RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK),
            overlay = GraphOverlay()
        )
        assertEquals(StepKind.LIFT, liftWithTailDbRoute.steps.first().kind)
        assertEquals(RawDifficulty.DOUBLE_BLACK, liftWithTailDbRoute.rawMaxDifficulty)
        assertEquals(DifficultyTier.DOUBLE_BLACK, liftWithTailDbRoute.maxDifficulty)

        // 4. [LOW] SkiRouter normalizes persisted RED tier on NA pack to Blue in failure copy
        val naBlackOnlyGraph = SkiGraph(
            m,
            listOf(
                GraphNode(1L, p0.lat, p0.lon, 3000.0, NodeKind.PISTE),
                GraphNode(2L, p1.lat, p1.lon, 2940.0, NodeKind.PISTE),
                GraphNode(3L, p1.lat, p1.lon, 2940.0, NodeKind.POI)
            ),
            listOf(
                GraphEdge(1L, 1L, 2L, 0, 1, "piste:blk", EdgeKind.RUN, "Black Chute", "", RawDifficulty.BLACK, 12.0, 100.0, -60.0, -0.60, false, false, false, listOf(p0, p1)),
                GraphEdge(2L, 2L, 3L, 1, 2, "poi_walk:3", EdgeKind.WALK_CONNECTOR, "Base", "", RawDifficulty.WALK, 2.0, 2.0, 0.0, 0.0, false, false, false, listOf(p1, p1))
            ),
            emptyList(),
            listOf(com.malamute.ski.graph.SkiPoi(1L, "Base", "lodge", p1.lat, p1.lon, 3L))
        )
        val naRedCapRes = SkiRouter.route(
            naBlackOnlyGraph,
            RouteOrigin.GraphNodeOrigin(1L),
            RouteDestination.PoiTarget(naBlackOnlyGraph.pois.first()),
            profile = RiderProfile(maxDifficulty = DifficultyTier.RED)
        )
        assertTrue(naRedCapRes.routes.isEmpty())
        assertEquals("No open route within Blue difficulty cap", naRedCapRes.failureReason)
    }
}
