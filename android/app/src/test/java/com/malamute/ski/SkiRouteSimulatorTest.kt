package com.malamute.ski

import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.nav.SkiLocationProvider
import com.malamute.ski.nav.SkiRouteSimulationController
import com.malamute.ski.nav.SkiRouteSimulator
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RouteDestination
import com.malamute.ski.routing.RouteOrigin
import com.malamute.ski.routing.RouteTradeOff
import com.malamute.ski.routing.SkiManeuver
import com.malamute.ski.routing.SkiManeuverModifier
import com.malamute.ski.routing.SkiManeuverType
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.routing.SkiRouteStep
import com.malamute.ski.routing.SkiRouter
import com.malamute.ski.routing.StepKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SkiRouteSimulatorTest {

    companion object {
        private lateinit var tempDir: File
        private lateinit var mammoth: SkiGraph

        @JvmStatic
        @BeforeClass
        fun setUp() {
            tempDir = Files.createTempDirectory("malamute-sim-test").toFile()
            val packFile = findCompilerBuildFile("mammoth.skipack")
            val dir = File(tempDir, "mammoth")
            packFile.inputStream().use { PackExtractor.extractZipToDirectory(it, dir) }
            mammoth = SkiGraphStore.load(dir)
        }

        @JvmStatic
        @AfterClass
        fun tearDown() {
            tempDir.deleteRecursively()
        }

        private fun findCompilerBuildFile(name: String): File {
            val candidates = listOf(
                File("../compiler/build/$name"),
                File("compiler/build/$name"),
                File("../../compiler/build/$name")
            )
            return candidates.firstOrNull { it.exists() }
                ?: error("Could not locate $name in compiler/build")
        }

        private fun findMainAssetsDir(): File {
            val candidates = listOf(
                File("src/main/assets"),
                File("app/src/main/assets"),
                File("android/app/src/main/assets")
            )
            return candidates.firstOrNull { it.exists() }
                ?: error("Could not locate android/app/src/main/assets")
        }
    }

    @Test
    fun buildTrackPointsUsesRealisticSpeedsAndPointSpacing() {
        val base = mammoth.baseDestination!!.toRouteDestination()
        val hub = GeoPoint(37.6420321, -119.0357243)
        val route = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(hub.lat, hub.lon),
            base,
            RiderProfile(maxDifficulty = DifficultyTier.BLACK)
        ).routes.firstOrNull { r ->
            r.steps.any { it.kind == StepKind.LIFT } && r.steps.any { it.kind == StepKind.RUN }
        } ?: SkiRouter.route(
            mammoth,
            RouteOrigin.GraphNodeOrigin(mammoth.edges.first { it.edgeKind == com.malamute.ski.graph.EdgeKind.LIFT_BOARD }.fromNode),
            base,
            RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK)
        ).routes.first()

        val pts = SkiRouteSimulator.buildTrackPoints(route, startTimeMs = 1_735_000_000_000L, spacingM = 13.5)
        assertTrue("Expected >= 10 interpolated GPX points, got ${pts.size}", pts.size >= 10)

        val speeds = pts.mapNotNull { it.speedMps }
        assertTrue("Expected realistic RUN speed 10.0 m/s present", speeds.any { kotlin.math.abs(it - 10.0f) < 0.01f })
        if (route.steps.any { it.kind == StepKind.LIFT }) {
            assertTrue("Expected realistic LIFT speed 4.5 m/s present", speeds.any { kotlin.math.abs(it - 4.5f) < 0.01f })
        }
        assertEquals(0.0f, pts.last().speedMps!!, 0.01f)

        for (i in 1 until pts.size) {
            assertTrue("Timestamps must be strictly monotonic", pts[i].timeMs > pts[i - 1].timeMs)
            val d = GeoMath.haversineMeters(pts[i - 1].lat, pts[i - 1].lon, pts[i].lat, pts[i].lon)
            assertTrue("Spacing between trackpoints must stay <= 15.5m (was $d)", d <= 15.5)
            val b = pts[i].bearingDeg
            assertNotNull(b)
            assertTrue("Bearing must be in [0, 360), was $b", b!! in 0.0f..<360.0f)
        }
    }

    @Test
    fun sliceTrackFromPositionContinuesMidRouteAfterRerouteOrUndo() {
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
        val fullPts = SkiRouteSimulator.buildTrackPoints(initialRoute, startTimeMs = 1_735_000_000_000L)
        val midIdx = fullPts.size / 2
        val midPos = GeoPoint(fullPts[midIdx].lat, fullPts[midIdx].lon)

        // 1. Test avoiding a trail and slicing bypass route from near start of first run
        val closedId = initialRoute.steps.first { it.kind == StepKind.RUN }.primaryEntityId
        val closedOverlay = GraphOverlay().withAvoided(closedId)
        val earlyPos = GeoPoint(fullPts[1].lat, fullPts[1].lon)
        val bypassRoute = SkiRouter.route(
            mammoth,
            RouteOrigin.SurfacePoint(earlyPos.lat, earlyPos.lon, isActiveDescent = true),
            dest,
            profile,
            closedOverlay
        ).routes.firstOrNull()
        assertNotNull("Expected valid bypass route after closing $closedId", bypassRoute)
        val bypassSliced = SkiRouteSimulator.sliceTrackFromPosition(
            newRoute = bypassRoute!!,
            currentPosition = earlyPos,
            startTimeMs = 1_735_000_050_000L
        )
        assertTrue(bypassSliced.isNotEmpty())
        assertFalse(bypassRoute.steps.any { closedId in it.logicalEntityIds })

        // 2. Test lateral offset (> 25m) mid-route bridge (e.g. Undo after skiing onto bypass)
        val lateralOffsetPos = GeoPoint(midPos.lat + 0.001, midPos.lon + 0.001) // ~140m off line
        val bridged = SkiRouteSimulator.sliceTrackFromPosition(
            newRoute = initialRoute,
            currentPosition = lateralOffsetPos,
            startTimeMs = 1_735_000_075_000L
        )
        assertTrue(bridged.size >= 3)
        val startGap = GeoMath.haversineMeters(
            lateralOffsetPos.lat,
            lateralOffsetPos.lon,
            bridged.first().lat,
            bridged.first().lon
        )
        assertTrue("Bridged track must start right at lateralOffsetPos ($startGap m)", startGap <= 1.0)
        for (i in 1 until bridged.size) {
            val stepGap = GeoMath.haversineMeters(
                bridged[i - 1].lat,
                bridged[i - 1].lon,
                bridged[i].lat,
                bridged[i].lon
            )
            assertTrue("Bridged track must avoid single-tick lateral teleports ($stepGap m)", stepGap <= 16.0)
        }

        // 3. Simulate Undo restoring full initialRoute while rider is halfway down: must slice near midPos!
        val sliced = SkiRouteSimulator.sliceTrackFromPosition(
            newRoute = initialRoute,
            currentPosition = midPos,
            startTimeMs = 1_735_000_100_000L
        )
        assertTrue("Sliced track should have remaining points", sliced.isNotEmpty())
        assertTrue("Sliced track should be shorter than full track", sliced.size < fullPts.size)
        val firstDistToMid = GeoMath.haversineMeters(midPos.lat, midPos.lon, sliced.first().lat, sliced.first().lon)
        assertTrue(
            "Sliced track must start near midPos ($firstDistToMid m), not jump back to summit",
            firstDistToMid <= 20.0
        )
        val endPt = initialRoute.geometry.last()
        val lastDistToEnd = GeoMath.haversineMeters(endPt.lat, endPt.lon, sliced.last().lat, sliced.last().lon)
        assertTrue("Sliced track must still reach route destination", lastDistToEnd <= 5.0)
        for (i in 1 until sliced.size) {
            assertTrue("Sliced timestamps must stay monotonic", sliced[i].timeMs > sliced[i - 1].timeMs)
        }
    }

    @Test
    fun assetStylesDeclareOfflineGlyphsLabelLayersAndBundledPbfs() {
        val assetsDir = findMainAssetsDir()
        val expectedLayers = listOf(
            "background",
            "glacier-fill",
            "glacier-edge",
            "scree-fill",
            "scree-edge",
            "bare-rock-fill",
            "bare-rock-edge",
            "trees",
            "trees-edge",
            "runs-corridor",
            "runs-gladed-wash",
            "terrain-hillshade",
            "bowls-fill",
            "bowls-gladed-pattern",
            "bowls-mogul-pattern",
            "bowls-outline",
            "contours-minor",
            "contours",
            "contours-labels",
            "cliffs-casing",
            "cliffs-line",
            "cliffs-teeth",
            "runs-lit-glow",
            "runs-halo",
            "runs-stroke",
            "runs-double-black-dash",
            "lifts-casing",
            "lifts-gondola",
            "lifts",
            "lifts-surface",
            "lifts-arrows",
            "runs-gladed-icons",
            "runs-moguls-icons",
            "runs-lit-icons",
            "pois-utility-icons",
            "bowls-labels",
            "runs-badges",
            "runs-labels",
            "lifts-labels",
            "pois-secondary-labels",
            "pois-labels",
            "peaks-labels"
        )
        assertEquals(42, expectedLayers.size)
        for (fileName in listOf("style_daylight.json", "style_flatlight.json", "style_aerial.json", "style_aerial_eu.json")) {
            val styleFile = File(assetsDir, "styles/$fileName")
            assertTrue("Missing $styleFile", styleFile.exists())
            val obj = Json.parseToJsonElement(styleFile.readText()).jsonObject
            assertEquals(
                "asset://glyphs/{fontstack}/{range}.pbf",
                obj["glyphs"]?.jsonPrimitive?.content
            )
            val layers = obj["layers"]!!.jsonArray.map { it.jsonObject }
            assertEquals("Layer parity mismatch in $fileName", expectedLayers, layers.map { it["id"]!!.jsonPrimitive.content })

            val contoursMinorLayer = layers.first { it["id"]!!.jsonPrimitive.content == "contours-minor" }
            assertEquals(
                0.6,
                contoursMinorLayer["paint"]!!.jsonObject["line-width"]!!.jsonPrimitive.double,
                1e-6
            )

            val contoursLayer = layers.first { it["id"]!!.jsonPrimitive.content == "contours" }
            val contoursLineWidth = contoursLayer["paint"]!!.jsonObject["line-width"]!!.toString()
            assertTrue("contours must differentiate index contours via nth_line", contoursLineWidth.contains("nth_line"))

            val runsBadges = layers.first { it["id"]!!.jsonPrimitive.content == "runs-badges" }
            val badgeImageExpr = runsBadges["layout"]!!.jsonObject["icon-image"].toString()
            val expectedBadges = if (fileName == "style_aerial_eu.json") {
                listOf("diff-eu-green", "diff-eu-blue", "diff-eu-red", "diff-eu-black", "diff-eu-park")
            } else {
                listOf("diff-na-green", "diff-na-blue", "diff-na-black", "diff-na-double-black", "diff-na-park")
            }
            for (badgeId in expectedBadges) {
                assertTrue("runs-badges missing sprite $badgeId in $fileName", badgeImageExpr.contains(badgeId))
            }

            val runsLabels = layers.first { it["id"]!!.jsonPrimitive.content == "runs-labels" }
            assertTrue(
                "runs-labels text-field must filter synthetic 'Run ' prefix even when piste_ref is present",
                runsLabels["layout"]!!.jsonObject["text-field"].toString().contains("\"Run \"")
            )

            for (labelId in listOf(
                "contours-labels",
                "bowls-labels",
                "runs-labels",
                "lifts-labels",
                "pois-secondary-labels",
                "pois-labels",
                "peaks-labels"
            )) {
                val lyr = layers.first { it["id"]!!.jsonPrimitive.content == labelId }
                assertEquals("symbol", lyr["type"]!!.jsonPrimitive.content)
                val fontArr = lyr["layout"]!!.jsonObject["text-font"]!!.jsonArray
                assertEquals("Single-element text-font required for $labelId", 1, fontArr.size)
                val fontName = fontArr[0].jsonPrimitive.content
                for (range in listOf("0-255.pbf", "256-511.pbf", "8192-8447.pbf")) {
                    val pbf = File(assetsDir, "glyphs/$fontName/$range")
                    assertTrue("Missing glyph range $pbf", pbf.exists() && pbf.length() > 100)
                }
            }
            val isAerial = fileName.startsWith("style_aerial")
            val liftsArrows = layers.first { it["id"]!!.jsonPrimitive.content == "lifts-arrows" }
            assertEquals(
                if (isAerial) "lifts-arrows-aerial" else "lift-uphill-chevron",
                liftsArrows["layout"]!!.jsonObject["icon-image"]!!.jsonPrimitive.content
            )
            val peaksLabels = layers.first { it["id"]!!.jsonPrimitive.content == "peaks-labels" }
            assertEquals(
                if (isAerial) "peak-triangle-aerial" else "peak-triangle",
                peaksLabels["layout"]!!.jsonObject["icon-image"]!!.jsonPrimitive.content
            )
            val poisLabels = layers.first { it["id"]!!.jsonPrimitive.content == "pois-labels" }
            val poisIconExpr = poisLabels["layout"]!!.jsonObject["icon-image"].toString()
            for (poiSprite in listOf("poi-lodge", "poi-patrol", "poi-first-aid", "poi-restaurant", "poi-toilets")) {
                assertTrue("pois-labels missing $poiSprite in $fileName", poisIconExpr.contains(poiSprite))
            }
            val gladeIcons = layers.first { it["id"]!!.jsonPrimitive.content == "runs-gladed-icons" }
            assertEquals("run-attr-glade", gladeIcons["layout"]!!.jsonObject["icon-image"]!!.jsonPrimitive.content)
            val mogulIcons = layers.first { it["id"]!!.jsonPrimitive.content == "runs-moguls-icons" }
            assertEquals("run-attr-mogul", mogulIcons["layout"]!!.jsonObject["icon-image"]!!.jsonPrimitive.content)
            val litIcons = layers.first { it["id"]!!.jsonPrimitive.content == "runs-lit-icons" }
            assertEquals("run-attr-lit", litIcons["layout"]!!.jsonObject["icon-image"]!!.jsonPrimitive.content)
            val bowlGlade = layers.first { it["id"]!!.jsonPrimitive.content == "bowls-gladed-pattern" }
            assertEquals("pattern-glade", bowlGlade["paint"]!!.jsonObject["fill-pattern"]!!.jsonPrimitive.content)
            val bowlMogul = layers.first { it["id"]!!.jsonPrimitive.content == "bowls-mogul-pattern" }
            assertEquals("pattern-mogul", bowlMogul["paint"]!!.jsonObject["fill-pattern"]!!.jsonPrimitive.content)
        }
        val regularDir = File(assetsDir, "glyphs/Roboto Regular")
        assertTrue(File(regularDir, "0-255.pbf").length() > 100)
        assertTrue(File(regularDir, "256-511.pbf").length() > 100)
        assertTrue(File(regularDir, "8192-8447.pbf").length() > 100)
    }

    @Test
    fun buildTrackPointsWithStepIndicesAndSimulationControllerStepNavigation(): Unit = runBlocking {
        withTimeout(10_000L) {
            fun makeStep(
                stepId: String,
                kind: StepKind,
                coords: List<GeoPoint>,
                distM: Double
            ): SkiRouteStep = SkiRouteStep(
                stepId = stepId,
                kind = kind,
                logicalEntityIds = listOf("piste:$stepId"),
                primaryEntityId = "piste:$stepId",
                name = stepId,
                pisteRef = "",
                difficulty = if (kind == StepKind.ARRIVE) RawDifficulty.WALK else RawDifficulty.BLUE,
                distanceMeters = distM,
                durationSeconds = distM / 10.0,
                eleDeltaMeters = -10.0,
                geometry = coords,
                annotationsPerVertex = List(coords.size) { stepId },
                maneuver = SkiManeuver(
                    type = if (kind == StepKind.ARRIVE) SkiManeuverType.ARRIVE else SkiManeuverType.TURN,
                    modifier = SkiManeuverModifier.RIGHT,
                    turnAngleDeg = 45.0,
                    bearingBeforeDeg = 0.0,
                    bearingAfterDeg = 45.0,
                    nextTitle = null,
                    nextDifficulty = null,
                    nextIsLift = false
                )
            )

            // 3 travel steps (~30m each -> ~3 interpolated points per step) + ARRIVE
            val p0 = GeoPoint(37.6400, -119.0350)
            val p1 = GeoPoint(37.6403, -119.0350) // ~33m N
            val p2 = GeoPoint(37.6406, -119.0350) // ~33m N
            val p3 = GeoPoint(37.6409, -119.0350) // ~33m N
            val route = SkiRoute(
                tradeOff = RouteTradeOff.FASTEST,
                destinationLabel = "Base Lodge",
                steps = listOf(
                    makeStep("s0", StepKind.RUN, listOf(p0, p1), 33.0),
                    makeStep("s1", StepKind.RUN, listOf(p1, p2), 33.0),
                    makeStep("s2", StepKind.RUN, listOf(p2, p3), 33.0),
                    makeStep("s-arrive", StepKind.ARRIVE, listOf(p3), 0.0)
                ),
                geometry = listOf(p0, p1, p2, p3),
                canonicalEntitySignature = listOf("piste:s0", "piste:s1", "piste:s2"),
                totalDurationSeconds = 10.0,
                totalDistanceMeters = 99.0,
                verticalDropMeters = 30.0,
                liftCount = 0,
                maxDifficulty = DifficultyTier.BLUE,
                rawMaxDifficulty = RawDifficulty.BLUE,
                legRibbons = emptyList(),
                edgeIdsUsed = emptyList()
            )

            val track = SkiRouteSimulator.buildTrackPointsWithStepIndices(route, startTimeMs = 1_735_000_000_000L)
            assertEquals(0, track.stepStartPointIndices["s0"])
            val idx1 = track.stepStartPointIndices["s1"]!!
            val idx2 = track.stepStartPointIndices["s2"]!!
            val idxArr = track.stepStartPointIndices["s-arrive"]!!
            assertTrue("Expected monotonic step start indices: 0 < $idx1 < $idx2 < $idxArr", 0 < idx1 && idx1 < idx2 && idx2 < idxArr)
            assertEquals(track.points.lastIndex, idxArr)
            assertTrue(
                GeoMath.haversineMeters(p1.lat, p1.lon, track.points[idx1].lat, track.points[idx1].lon) <= 15.5
            )
            assertTrue(
                GeoMath.haversineMeters(p2.lat, p2.lon, track.points[idx2].lat, track.points[idx2].lon) <= 15.5
            )

            val sliced = SkiRouteSimulator.sliceTrackFromPositionWithStepIndices(route, p1, startTimeMs = 1_735_000_010_000L)
            assertTrue(sliced.points.isNotEmpty())
            assertTrue(sliced.stepStartPointIndices.values.all { it in sliced.points.indices })

            // Verify SkiRouteSimulationController startStepIndex, skipToStep, and skipToNextStep (including paused)
            val simScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val locationProvider = SkiLocationProvider(upstream = null, scope = simScope)
            val controller = SkiRouteSimulationController(locationProvider, simScope)
            val emittedLocations = mutableListOf<android.location.Location>()
            val collectorJob = simScope.launch {
                locationProvider.rawLocationUpdates.collect { loc ->
                    synchronized(emittedLocations) { emittedLocations += loc }
                }
            }
            delay(30L) // Let SharingStarted.WhileSubscribed subscribe

            // 1. startRouteSimulation(..., startStepIndex = 1) starts at step 1 (emits points[idx1..lastIndex])
            controller.setSpeedMultiplier(25.0)
            controller.startRouteSimulation(route, "r-start-step-1", startStepIndex = 1)
            assertTrue(controller.isSimulating.value)
            assertTrue(locationProvider.isUpstreamSuppressed.value)

            while (controller.isSimulating.value) {
                delay(20L)
            }
            val expectedFromStep1 = track.points.size - idx1
            val emittedFromStep1 = synchronized(emittedLocations) { emittedLocations.size }
            assertEquals(
                "startRouteSimulation(startStepIndex = 1) should emit $expectedFromStep1 points from step 1",
                expectedFromStep1,
                emittedFromStep1
            )

            // 2. Start from step 0, pause, and verify skipToStep & skipToNextStep emit cleanly while paused
            synchronized(emittedLocations) { emittedLocations.clear() }
            controller.setSpeedMultiplier(1.0)
            controller.startRouteSimulation(route, "r-skip-paused", startStepIndex = 0)
            while (synchronized(emittedLocations) { emittedLocations.isEmpty() }) {
                delay(10L)
            }
            assertTrue(controller.togglePause())
            assertTrue(controller.isPaused.value)
            delay(80L)
            val countBeforeSkip = synchronized(emittedLocations) { emittedLocations.size }

            assertTrue(controller.skipToStep("s2"))
            assertTrue("Skipping while paused must preserve paused state", controller.isPaused.value)
            while (synchronized(emittedLocations) { emittedLocations.size } < countBeforeSkip + 1) {
                delay(10L)
            }
            val countAfterSkipToS2 = synchronized(emittedLocations) { emittedLocations.size }
            assertEquals(countBeforeSkip + 1, countAfterSkipToS2)

            // skipToNextStep advances from s2 -> s-arrive while paused
            assertTrue(controller.skipToNextStep())
            while (synchronized(emittedLocations) { emittedLocations.size } < countAfterSkipToS2 + 1) {
                delay(10L)
            }
            assertEquals(countAfterSkipToS2 + 1, synchronized(emittedLocations) { emittedLocations.size })

            // Further skipToNextStep past ARRIVE returns false; unknown step returns false
            assertFalse(controller.skipToNextStep())
            assertFalse(controller.skipToStep("nonexistent-step"))

            controller.stop()
            assertFalse(controller.isSimulating.value)
            assertFalse(controller.isPaused.value)
            assertFalse(locationProvider.isUpstreamSuppressed.value)

            // 3. Paused onActiveRouteUpdated immediately emits point 0 of sliced bypass track while staying paused
            synchronized(emittedLocations) { emittedLocations.clear() }
            val bypassOffset = 0.002 // ~220m east
            val b0 = GeoPoint(p1.lat, p1.lon + bypassOffset)
            val b1 = GeoPoint(p2.lat, p2.lon + bypassOffset)
            val b2 = GeoPoint(p3.lat, p3.lon + bypassOffset)
            val bypassRoute = route.copy(
                steps = listOf(
                    makeStep("b0", StepKind.RUN, listOf(b0, b1), 33.0),
                    makeStep("b1", StepKind.RUN, listOf(b1, b2), 33.0),
                    makeStep("b-arrive", StepKind.ARRIVE, listOf(b2), 0.0)
                ),
                geometry = listOf(b0, b1, b2),
                canonicalEntitySignature = listOf("piste:b0", "piste:b1")
            )
            controller.startRouteSimulation(route, "r-paused-detour-initial", startStepIndex = 0)
            while (synchronized(emittedLocations) { emittedLocations.isEmpty() }) {
                delay(10L)
            }
            assertTrue(controller.togglePause())
            assertTrue(controller.isPaused.value)
            delay(80L)
            val countBeforeDetour = synchronized(emittedLocations) { emittedLocations.size }

            controller.onActiveRouteUpdated(bypassRoute, "r-paused-detour-bypass")
            while (synchronized(emittedLocations) { emittedLocations.size } < countBeforeDetour + 1) {
                delay(10L)
            }
            assertTrue("onActiveRouteUpdated while paused must stay paused", controller.isPaused.value)
            val emittedOnDetour = synchronized(emittedLocations) { emittedLocations.last() }
            val distToOld = GeoMath.haversineMeters(p0.lat, p0.lon, emittedOnDetour.latitude, emittedOnDetour.longitude)
            assertTrue("Expected immediate location emission near bypass track while paused", distToOld >= 5.0 || emittedOnDetour.longitude >= p0.lon)

            controller.stop()
            collectorJob.cancel()
            locationProvider.close()
            simScope.cancel()
        }
    }

    @Test
    fun lapRolloverRestartsSimulationAtStepZeroInsteadOfStallingAtLapEnd(): Unit = runBlocking {
        withTimeout(10_000L) {
            fun makeLoopStep(
                stepId: String,
                kind: StepKind,
                coords: List<GeoPoint>,
                distM: Double
            ): SkiRouteStep = SkiRouteStep(
                stepId = stepId,
                kind = kind,
                logicalEntityIds = listOf(if (kind == StepKind.LIFT) "lift:loop" else "piste:$stepId"),
                primaryEntityId = if (kind == StepKind.LIFT) "lift:loop" else "piste:$stepId",
                name = if (kind == StepKind.LIFT) "Summit Six" else "Blue Express",
                pisteRef = "",
                difficulty = if (kind == StepKind.LIFT) RawDifficulty.LIFT else RawDifficulty.BLUE,
                distanceMeters = distM,
                durationSeconds = distM / 5.0,
                eleDeltaMeters = if (kind == StepKind.LIFT) 200.0 else -200.0,
                geometry = coords,
                annotationsPerVertex = List(coords.size) { stepId },
                maneuver = SkiManeuver(
                    type = if (kind == StepKind.LIFT) SkiManeuverType.UNLOAD_LIFT else SkiManeuverType.ARRIVE,
                    modifier = SkiManeuverModifier.RIGHT,
                    turnAngleDeg = 90.0,
                    bearingBeforeDeg = 0.0,
                    bearingAfterDeg = 180.0,
                    nextTitle = "Blue Express",
                    nextDifficulty = RawDifficulty.BLUE,
                    nextIsLift = false
                )
            )

            val pBase = GeoPoint(37.6400, -119.0350)
            val pSummit = GeoPoint(37.6410, -119.0350) // ~111m north
            val pMidRun = GeoPoint(37.6405, -119.0342) // ~85m east of midpoint

            fun buildLapRoute(tag: String): SkiRoute = SkiRoute(
                tradeOff = RouteTradeOff.FASTEST,
                destinationLabel = "Summit Six",
                steps = listOf(
                    makeLoopStep("$tag-lift", StepKind.LIFT, listOf(pBase, pSummit), 111.0),
                    makeLoopStep("$tag-run", StepKind.RUN, listOf(pSummit, pMidRun, pBase), 180.0),
                    makeLoopStep("$tag-arr", StepKind.ARRIVE, listOf(pBase), 0.0)
                ),
                geometry = listOf(pBase, pSummit, pMidRun, pBase),
                canonicalEntitySignature = listOf("lift:loop", "piste:$tag-run"),
                totalDurationSeconds = 58.0,
                totalDistanceMeters = 291.0,
                verticalDropMeters = 200.0,
                liftCount = 1,
                maxDifficulty = DifficultyTier.BLUE,
                rawMaxDifficulty = RawDifficulty.BLUE,
                legRibbons = emptyList(),
                edgeIdsUsed = listOf(1L, 2L)
            )

            val lap1 = buildLapRoute("lap1")
            val lap2 = buildLapRoute("lap2")
            val fullLap2 = SkiRouteSimulator.buildTrackPointsWithStepIndices(lap2, startTimeMs = 1_735_000_000_000L)
            assertTrue(fullLap2.points.size >= 15)

            // 1. Even with currentPosition near pBase (end of Lap 1 / start & end of Lap 2),
            //    sliceTrackFromPositionWithStepIndices must start at index 0 (not full.lastIndex - 2)!
            val nearEndPos = GeoPoint(fullLap2.points[fullLap2.points.lastIndex - 2].lat, fullLap2.points[fullLap2.points.lastIndex - 2].lon)
            val slicedLap2 = SkiRouteSimulator.sliceTrackFromPositionWithStepIndices(
                newRoute = lap2,
                currentPosition = nearEndPos,
                startTimeMs = 1_735_000_060_000L
            )
            assertTrue(
                "Sliced Lap 2 must retain full lap points (>= ${fullLap2.points.size}), got ${slicedLap2.points.size}",
                slicedLap2.points.size >= fullLap2.points.size
            )

            // 2. SkiRouteSimulationController onActiveRouteUpdated on lap rollover restarts at Lap 2 Step 0 (full track)
            val simScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val locProvider = SkiLocationProvider(upstream = null, scope = simScope)
            val controller = SkiRouteSimulationController(locProvider, simScope)
            val emitted = mutableListOf<android.location.Location>()
            val collectorJob = simScope.launch {
                locProvider.rawLocationUpdates.collect { loc ->
                    synchronized(emitted) { emitted += loc }
                }
            }
            delay(30L)

            controller.setSpeedMultiplier(40.0)
            controller.startRouteSimulation(lap1, "uuid-lap-1", lapRolloverCount = 0)
            while (controller.isSimulating.value) {
                delay(15L)
            }
            val lap1Count = synchronized(emitted) { emitted.size }
            assertTrue(lap1Count >= 15)

            // Simulate lap rollover during active sim: pause lap1 cleanly, roll over to lap2, and verify full Lap 2 track & emissions
            synchronized(emitted) { emitted.clear() }
            controller.setSpeedMultiplier(25.0)
            controller.startRouteSimulation(lap1, "uuid-lap-1b", startStepIndex = 1, lapRolloverCount = 0)
            while (synchronized(emitted) { emitted.isEmpty() }) {
                delay(10L)
            }
            assertTrue(controller.togglePause())
            delay(50L)
            synchronized(emitted) { emitted.clear() }

            controller.onActiveRouteUpdated(lap2, "uuid-lap-2", lapRolloverCount = 1)
            val rolledTrack = controller.currentSimulatedTrack
            assertNotNull(rolledTrack)
            assertEquals(
                "Lap 2 rollover track must keep all ${fullLap2.points.size} points from Step 0",
                fullLap2.points.size,
                rolledTrack!!.points.size
            )
            assertTrue(
                "Lap 2 rollover track must start at lift base $pBase",
                GeoMath.haversineMeters(pBase.lat, pBase.lon, rolledTrack.points.first().lat, rolledTrack.points.first().lon) <= 1.0
            )
            assertEquals(0, rolledTrack.stepStartPointIndices["lap2-lift"])

            while (synchronized(emitted) { emitted.isEmpty() }) {
                delay(10L)
            }
            delay(30L)
            synchronized(emitted) { emitted.clear() }
            assertFalse(controller.togglePause())
            while (controller.isSimulating.value) {
                delay(15L)
            }
            delay(50L)
            val lap2Count = synchronized(emitted) { emitted.size }
            assertEquals(
                "Lap 2 rollover simulation must emit all ${fullLap2.points.size} points from Step 0 (not stall at ARRIVE)",
                fullLap2.points.size,
                lap2Count
            )

            controller.stop()
            collectorJob.cancel()
            locProvider.close()
            simScope.cancel()
        }
    }
}
