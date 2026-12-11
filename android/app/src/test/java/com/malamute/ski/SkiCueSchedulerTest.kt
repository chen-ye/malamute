package com.malamute.ski

import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.nav.CueEvent
import com.malamute.ski.nav.CueSink
import com.malamute.ski.nav.CueSpeaker
import com.malamute.ski.nav.CueStage
import com.malamute.ski.nav.CueType
import com.malamute.ski.nav.SkiCueScheduler
import com.malamute.ski.nav.SkiLocationSample
import com.malamute.ski.nav.SkiStepMeta
import com.malamute.ski.nav.normalizeBearing
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.routing.BranchSide
import com.malamute.ski.routing.DivergingBranch
import com.malamute.ski.routing.LookaheadTarget
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RouteDestination
import com.malamute.ski.routing.RouteOrigin
import com.malamute.ski.routing.SkiManeuver
import com.malamute.ski.routing.SkiManeuverModifier
import com.malamute.ski.routing.SkiManeuverType
import com.malamute.ski.routing.SkiRouter
import com.malamute.ski.routing.StepKind
import com.malamute.ski.routing.UnitSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SkiCueSchedulerTest {

    companion object {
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

        @JvmStatic
        @BeforeClass
        fun setUp() {
            val tmp = Files.createTempDirectory("malamute-cue-test").toFile()
            tmp.deleteOnExit()
            locateSkipack("palisades").inputStream().use {
                PackExtractor.extractZipToDirectory(it, tmp)
            }
            palisades = SkiGraphStore.load(tmp)
        }
    }

    private fun makeStepMeta(
        routeUuid: String = "route-1",
        stepId: String = "step-1",
        kind: StepKind = StepKind.RUN,
        name: String = "Upper Trail",
        difficulty: RawDifficulty = RawDifficulty.BLUE,
        distanceM: Double = 350.0,
        maneuverType: SkiManeuverType = SkiManeuverType.TURN,
        modifier: SkiManeuverModifier = SkiManeuverModifier.RIGHT,
        nextTitle: String? = "Meadowlark",
        nextDiff: RawDifficulty? = RawDifficulty.BLUE,
        nextIsLift: Boolean = false,
        lookahead: LookaheadTarget? = null,
        destLabel: String = "Base Lodge",
        turnAngleDeg: Double = 90.0,
        divergingBranches: List<DivergingBranch> = emptyList(),
        isSameRunContinuation: Boolean = false,
        hasCompetingBranchWithin35Deg: Boolean = false
    ): SkiStepMeta = SkiStepMeta(
        stepId = stepId,
        routeUuid = routeUuid,
        kind = kind,
        primaryEntityId = "piste:$stepId",
        logicalEntityIds = listOf("piste:$stepId"),
        name = name,
        pisteRef = "",
        difficulty = difficulty,
        distanceMeters = distanceM,
        durationSeconds = distanceM / 9.0,
        eleDeltaMeters = -60.0,
        maneuver = SkiManeuver(
            type = maneuverType,
            modifier = modifier,
            turnAngleDeg = turnAngleDeg,
            bearingBeforeDeg = 0.0,
            bearingAfterDeg = turnAngleDeg,
            nextTitle = nextTitle,
            nextDifficulty = nextDiff,
            nextIsLift = nextIsLift,
            divergingBranches = divergingBranches,
            isSameRunContinuation = isSameRunContinuation,
            hasCompetingBranchWithin35Deg = hasCompetingBranchWithin35Deg
        ),
        lookahead = lookahead,
        destinationLabel = destLabel
    )

    @Test
    fun asymmetricEmaSpeedSpikeAndHockeyStopHysteresis() {
        val scheduler = SkiCueScheduler()

        // 1. Seed at 4.0 m/s
        scheduler.onLocationSample(SkiLocationSample(37.6300, -119.0300, speedMps = 4.0f, timeMs = 1000L))
        assertEquals(4.0, scheduler.smoothedSpeedMps, 1e-6)

        // 2. Speed spike to 16.0 m/s uses alpha_up = 0.45 -> 0.45*16 + 0.55*4 = 9.4 m/s
        scheduler.onLocationSample(SkiLocationSample(37.6301, -119.0300, speedMps = 16.0f, timeMs = 2000L))
        assertEquals(9.4, scheduler.smoothedSpeedMps, 1e-6)

        // 3. Hockey-stop drop to 0.0 m/s uses alpha_down = 0.20 -> 0.20*0 + 0.80*9.4 = 7.52 m/s (damped!)
        scheduler.onLocationSample(SkiLocationSample(37.6301, -119.0300, speedMps = 0.0f, timeMs = 3000L))
        assertEquals(7.52, scheduler.smoothedSpeedMps, 1e-6)

        // Threshold stays elevated during brief hockey-stop instead of collapsing to D_min
        assertTrue(scheduler.currentAdvanceThresholdMeters() > SkiCueScheduler.D_ADVANCE_MIN_M)

        // 4. Sustained stop over ~15s decays smoothly below 0.8 m/s
        for (i in 4..20) {
            scheduler.onLocationSample(SkiLocationSample(37.6301, -119.0300, speedMps = 0.0f, timeMs = i * 1000L))
        }
        assertTrue(scheduler.smoothedSpeedMps < SkiCueScheduler.STOPPED_SPEED_THRESHOLD_MPS)
    }

    @Test
    fun finiteDifferenceFallbackWhenSpeedMissingAnd360BearingNormalization() {
        val scheduler = SkiCueScheduler()
        val norm360 = normalizeBearing(360.0f)
        val normNeg = normalizeBearing(-45.0f)
        val normTinyNeg = normalizeBearing(-1e-8f)
        assertEquals(0.0f, norm360, 1e-6f)
        assertEquals(315.0f, normNeg, 1e-6f)
        assertEquals(0.0f, normTinyNeg, 1e-6f)

        // Move ~33.36m north over 3.0 seconds (0.0003 deg lat ~= 33.36m -> ~11.12 m/s) with speedMps = null
        val t0 = 10_000L
        scheduler.onLocationSample(SkiLocationSample(37.6300, -119.0300, speedMps = null, bearingDeg = norm360, timeMs = t0))
        assertEquals(0.0, scheduler.smoothedSpeedMps, 1e-6)

        scheduler.onLocationSample(SkiLocationSample(37.6301, -119.0300, speedMps = null, bearingDeg = norm360, timeMs = t0 + 1000L))
        scheduler.onLocationSample(SkiLocationSample(37.6302, -119.0300, speedMps = null, bearingDeg = norm360, timeMs = t0 + 2000L))
        scheduler.onLocationSample(SkiLocationSample(37.6303, -119.0300, speedMps = null, bearingDeg = norm360, timeMs = t0 + 3000L))

        assertTrue(
            "Expected ~11.1 m/s from 3s finite-difference fallback, got ${scheduler.smoothedSpeedMps}",
            scheduler.smoothedSpeedMps in 10.0..12.2
        )
    }

    @Test
    fun monotonicStageLatchWithTtsWakeLookaheadAndZeroDuplicates() {
        val events = mutableListOf<CueEvent>()
        val spoken = mutableListOf<String>()
        val scheduler = SkiCueScheduler(
            cueSink = CueSink { events += it },
            cueSpeaker = object : CueSpeaker {
                override fun speak(text: String, utteranceId: String) { spoken += text }
                override fun stop() {}
            }
        )

        // 12 m/s raw speed (simulating speed present even when speedAccuracy was absent)
        // D_ADVANCE = clamp(12 * (12 + 1.2), 90, 320) = 158.4 m
        // D_ACTION  = clamp(12 * (3 + 1.2), 40, 110) = 50.4 m
        scheduler.onLocationSample(SkiLocationSample(37.63, -119.03, speedMps = 12.0f, timeMs = 1000L))
        assertEquals(158.4, scheduler.currentAdvanceThresholdMeters(), 0.1)
        assertEquals(50.4, scheduler.currentActionThresholdMeters(), 0.1)

        val step0 = makeStepMeta(stepId = "s0", name = "Broadway", nextTitle = "Meadowlark", distanceM = 300.0)
        val step1 = makeStepMeta(stepId = "s1", name = "Meadowlark", nextTitle = "Panorama Express", nextIsLift = true, distanceM = 400.0)
        val step2 = makeStepMeta(stepId = "s2", kind = StepKind.LIFT, name = "Panorama Express", distanceM = 900.0)
        val remaining = listOf(step0, step1, step2)

        // Far away (200 m): no cue
        assertNull(scheduler.onNavigationTick("r1", remaining, 200.0, isOffRoute = false, timestampMs = 2000L))
        // Enter ADVANCE zone (150 m <= 158.4 m) -> ADVANCE fires once
        val adv = scheduler.onNavigationTick("r1", remaining, 150.0, isOffRoute = false, timestampMs = 3000L)
        assertNotNull(adv)
        assertEquals(CueType.ADVANCE, adv!!.type)
        assertNull(adv.garminTitle)
        assertEquals(CueStage.ADVANCE, scheduler.highestStageFor("r1", "s0"))

        // GPS bounce backward to 165 m then back to 140 m -> zero duplicate ADVANCE
        assertNull(scheduler.onNavigationTick("r1", remaining, 165.0, isOffRoute = false, timestampMs = 4000L))
        assertNull(scheduler.onNavigationTick("r1", remaining, 140.0, isOffRoute = false, timestampMs = 5000L))

        // Enter ACTION zone (48 m <= 50.4 m) -> ACTION fires once with Garmin copy
        val act = scheduler.onNavigationTick("r1", remaining, 48.0, isOffRoute = false, timestampMs = 6000L)
        assertNotNull(act)
        assertEquals(CueType.ACTION, act!!.type)
        assertNotNull(act.garminTitle)
        assertNotNull(act.garminBody)
        assertTrue(act.garminTitle.orEmpty().length <= 26)
        assertTrue(act.garminBody.orEmpty().length <= 55)
        assertTrue(act.garminBody.orEmpty().contains("Meadowlark (Blue)"))
        assertTrue(act.garminBody.orEmpty().contains("Next: Panorama Express"))
        assertEquals(CueStage.ACTION, scheduler.highestStageFor("r1", "s0"))

        // Further ticks or backward bounce inside step -> zero duplicates
        assertNull(scheduler.onNavigationTick("r1", remaining, 55.0, isOffRoute = false, timestampMs = 7000L))
        assertNull(scheduler.onNavigationTick("r1", remaining, 25.0, isOffRoute = false, timestampMs = 8000L))

        assertEquals(listOf(CueType.ADVANCE, CueType.ACTION), events.map { it.type })
        assertEquals(2, spoken.size)
    }

    @Test
    fun shortStepSuppressesAdvanceAndFiresActionDirectly() {
        val events = mutableListOf<CueEvent>()
        val scheduler = SkiCueScheduler(cueSink = CueSink { events += it })
        scheduler.onLocationSample(SkiLocationSample(37.63, -119.03, speedMps = 12.0f, timeMs = 1000L))
        // D_ACTION = 50.4 m; short step is 42 m total and current d = 42 m <= D_ACTION
        val shortStep = makeStepMeta(stepId = "short-1", distanceM = 42.0, nextTitle = "Stump Alley")
        val nextStep = makeStepMeta(stepId = "s2", name = "Stump Alley")

        val evt = scheduler.onNavigationTick("r1", listOf(shortStep, nextStep), 42.0, isOffRoute = false, timestampMs = 2000L)
        assertNotNull(evt)
        assertEquals(CueType.ACTION, evt!!.type)
        assertEquals(CueStage.ACTION, scheduler.highestStageFor("r1", "short-1"))
        // Subsequent tick never fires late ADVANCE
        assertNull(scheduler.onNavigationTick("r1", listOf(shortStep, nextStep), 60.0, isOffRoute = false, timestampMs = 3000L))
        assertEquals(1, events.size)
    }

    @Test
    fun stoppedMidRunSuppressesActionUntilResumingOrClosingWithin35m() {
        val events = mutableListOf<CueEvent>()
        val scheduler = SkiCueScheduler(cueSink = CueSink { events += it })
        // Stationary (0.3 m/s < 0.8 m/s), D_ACTION_MIN = 40.0 m
        scheduler.onLocationSample(SkiLocationSample(37.63, -119.03, speedMps = 0.3f, timeMs = 1000L))
        val step0 = makeStepMeta(stepId = "s0", distanceM = 200.0, nextTitle = "Broadway")
        val step1 = makeStepMeta(stepId = "s1", name = "Broadway")

        // At d = 38.0 m (> 35 m and <= D_ACTION=40 m) while v_ema = 0.3 m/s -> ACTION suppressed!
        val suppressed = scheduler.onNavigationTick("r1", listOf(step0, step1), 38.0, isOffRoute = false, timestampMs = 2000L)
        assertNull("Expected ACTION suppressed while stopped (v_ema < 0.8 && d > 35m)", suppressed)
        assertEquals(CueStage.NONE, scheduler.highestStageFor("r1", "s0"))

        // Rider starts moving again (v_ema rises >= 0.8 m/s) at 38 m -> ACTION fires immediately!
        scheduler.onLocationSample(SkiLocationSample(37.63, -119.03, speedMps = 6.0f, timeMs = 3000L))
        assertTrue(scheduler.smoothedSpeedMps >= 0.8)
        val fired = scheduler.onNavigationTick("r1", listOf(step0, step1), 38.0, isOffRoute = false, timestampMs = 4000L)
        assertNotNull(fired)
        assertEquals(CueType.ACTION, fired!!.type)
    }

    @Test
    fun liftQuietModeFiresBoardingOnceAndPreBullwheelUnloadBetween100And140m() {
        val events = mutableListOf<CueEvent>()
        val scheduler = SkiCueScheduler(cueSink = CueSink { events += it })
        // Lift speed ~4.0 m/s -> D_LIFT_UNLOAD = clamp(4.0 * 30, 100, 140) = 120.0 m
        scheduler.onLocationSample(SkiLocationSample(37.63, -119.03, speedMps = 4.0f, timeMs = 1000L))
        assertEquals(120.0, scheduler.currentLiftUnloadThresholdMeters(), 0.1)

        val liftStep = makeStepMeta(
            stepId = "lift-1",
            kind = StepKind.LIFT,
            name = "Panorama Express",
            distanceM = 900.0,
            maneuverType = SkiManeuverType.UNLOAD_LIFT,
            modifier = SkiManeuverModifier.LEFT,
            nextTitle = "Meadowlark"
        )
        val runStep = makeStepMeta(stepId = "run-1", name = "Meadowlark")
        val remaining = listOf(liftStep, runStep)

        // 1. Entry onto lift -> single LIFT_BOARDING cue (Channel 2 null)
        val board = scheduler.onNavigationTick("r1", remaining, 880.0, isOffRoute = false, timestampMs = 2000L)
        assertNotNull(board)
        assertEquals(CueType.LIFT_BOARDING, board!!.type)
        assertEquals("Riding on Panorama Express.", board.spokenText)
        assertFalse(board.spokenText.contains("Quiet mode", ignoreCase = true))
        assertNull(board.garminTitle)

        // 2. Mid-lift riding (500 m, 200 m, 150 m) -> completely quiet!
        assertNull(scheduler.onNavigationTick("r1", remaining, 500.0, isOffRoute = false, timestampMs = 3000L))
        assertNull(scheduler.onNavigationTick("r1", remaining, 200.0, isOffRoute = false, timestampMs = 4000L))
        assertNull(scheduler.onNavigationTick("r1", remaining, 150.0, isOffRoute = false, timestampMs = 5000L))

        // 3. Inside 100-140 m pre-bullwheel zone (118 m <= 120 m) -> LIFT_UNLOAD fires once
        val unload = scheduler.onNavigationTick("r1", remaining, 118.0, isOffRoute = false, timestampMs = 6000L)
        assertNotNull(unload)
        assertEquals(CueType.LIFT_UNLOAD, unload!!.type)
        assertEquals("Approaching summit. Unload left onto Meadowlark.", unload.spokenText)
        assertTrue(unload.distanceMeters in 100.0..140.0)
        assertTrue(unload.garminTitle.orEmpty().startsWith("UNLOAD LEFT"))
        assertEquals("Meadowlark (Blue) · Summit ahead", unload.garminBody)
        assertTrue(unload.garminTitle.orEmpty().length <= 26)
        assertTrue(unload.garminBody.orEmpty().length <= 55)

        // 4. Closer to bullwheel -> zero duplicates
        assertNull(scheduler.onNavigationTick("r1", remaining, 60.0, isOffRoute = false, timestampMs = 7000L))
        assertEquals(listOf(CueType.LIFT_BOARDING, CueType.LIFT_UNLOAD), events.map { it.type })

        // 5. Straight unload modifier speaks "Unload at top onto <target>."
        val straightLift = liftStep.copy(
            stepId = "lift-straight",
            maneuver = liftStep.maneuver.copy(modifier = SkiManeuverModifier.STRAIGHT)
        )
        val straightUnload = scheduler.onNavigationTick("r2", listOf(straightLift, runStep), 115.0, isOffRoute = false, timestampMs = 8000L)
        assertNotNull(straightUnload)
        assertEquals(CueType.LIFT_UNLOAD, straightUnload!!.type)
        assertEquals("Approaching summit. Unload at top onto Meadowlark.", straightUnload.spokenText)
    }

    @Test
    fun palisadesUnnamedTrailSynthesisAvoidsRawIdsAndUsesLookahead() {
        val unnamedEdges = palisades.edgesByLogicalEntityId["piste:1579458378"]!!
            .map { palisades.edges[it] }
            .sortedBy { palisades.nodes[it.toIndex].eleM }
        val unnamedEdge = unnamedEdges[(unnamedEdges.size / 2).coerceAtMost(unnamedEdges.lastIndex)]
        val namedDest = palisades.edgesByLogicalEntityId["piste:452731674"]!!
            .map { palisades.edges[it] }
            .minBy { palisades.nodes[it.toIndex].eleM }
        val routeRes = SkiRouter.route(
            palisades,
            RouteOrigin.SurfacePoint(unnamedEdge.coords.first().lat, unnamedEdge.coords.first().lon),
            RouteDestination.SurfacePoint(namedDest.coords.last().lat, namedDest.coords.last().lon, "Tiegel"),
            profile = RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK)
        )
        assertTrue(routeRes.routes.isNotEmpty())
        val skiRoute = routeRes.routes.first()
        val metas = skiRoute.steps.map { s ->
            SkiStepMeta(
                stepId = s.stepId,
                routeUuid = "pal-route",
                kind = s.kind,
                primaryEntityId = s.primaryEntityId,
                logicalEntityIds = s.logicalEntityIds,
                name = s.name,
                pisteRef = s.pisteRef,
                difficulty = s.difficulty,
                distanceMeters = s.distanceMeters,
                durationSeconds = s.durationSeconds,
                eleDeltaMeters = s.eleDeltaMeters,
                maneuver = s.maneuver,
                lookahead = s.lookahead,
                destinationLabel = skiRoute.destinationLabel
            )
        }

        val idxWithUnnamedNext = metas.indexOfFirst { it.lookahead != null }
        assertTrue("Expected a step with <=3 steps / <=400m lookahead on Palisades", idxWithUnnamedNext >= 0)
        val remaining = metas.subList(idxWithUnnamedNext, metas.size)

        val events = mutableListOf<CueEvent>()
        val scheduler = SkiCueScheduler(
            cueSink = CueSink { events += it },
            gradingSystem = GradingSystem.NA,
            unitSystem = UnitSystem.METRIC
        )
        scheduler.onLocationSample(SkiLocationSample(39.19, -120.23, speedMps = 10.0f, timeMs = 1000L))
        val cue = scheduler.onNavigationTick("pal-route", remaining, 35.0, isOffRoute = false, timestampMs = 2000L)
        assertNotNull(cue)
        assertFalse(
            "Spoken text must never leak raw OSM 'Run <digits>' ID: ${cue!!.spokenText}",
            Regex("Run \\d+").containsMatchIn(cue.spokenText)
        )
        assertTrue(
            "Expected lookahead target name in spoken cue: ${cue.spokenText}",
            cue.spokenText.contains(remaining.first().lookahead!!.targetName)
        )
    }

    @Test
    fun muteSuppressesAutomaticSpeechWhileRepeatSpeaksExplicitly() {
        val spoken = mutableListOf<String>()
        val events = mutableListOf<CueEvent>()
        val scheduler = SkiCueScheduler(
            cueSink = CueSink { events += it },
            cueSpeaker = object : CueSpeaker {
                override fun speak(text: String, utteranceId: String) { spoken += text }
                override fun stop() {}
            }
        )
        scheduler.onLocationSample(SkiLocationSample(37.63, -119.03, speedMps = 10.0f, timeMs = 1000L))
        scheduler.setMuted(true)
        val step0 = makeStepMeta(stepId = "s0", nextTitle = "Broadway", distanceM = 200.0)
        val step1 = makeStepMeta(stepId = "s1", name = "Broadway")

        val evt = scheduler.onNavigationTick("r1", listOf(step0, step1), 30.0, isOffRoute = false, timestampMs = 2000L)
        assertNotNull(evt)
        assertEquals(1, events.size)
        assertEquals(0, spoken.size)

        val rep = scheduler.repeatCurrentOrLastCue(timestampMs = 3000L)
        assertNotNull(rep)
        assertTrue(rep!!.isRepeat)
        assertNull(rep.garminTitle)
        assertNull(rep.garminBody)
        assertEquals(1, spoken.size)
    }

    @Test
    fun shortLiftUnder140mEmitsUnloadWithoutPostUnloadBoardingCue() {
        val events = mutableListOf<CueEvent>()
        val scheduler = SkiCueScheduler(cueSink = CueSink { events += it })
        scheduler.onLocationSample(SkiLocationSample(37.63, -119.03, speedMps = 4.0f, timeMs = 1000L))
        val shortLift = makeStepMeta(
            stepId = "carpet-1",
            kind = StepKind.LIFT,
            name = "Beginner Carpet",
            distanceM = 110.0,
            maneuverType = SkiManeuverType.UNLOAD_LIFT,
            modifier = SkiManeuverModifier.LEFT,
            nextTitle = "Schoolyard"
        )
        val runStep = makeStepMeta(stepId = "run-1", name = "Schoolyard")

        // Tick 1 at 110m (already <= 120m dUnload) fires LIFT_UNLOAD
        val first = scheduler.onNavigationTick("r1", listOf(shortLift, runStep), 110.0, isOffRoute = false, timestampMs = 2000L)
        assertNotNull(first)
        assertEquals(CueType.LIFT_UNLOAD, first!!.type)

        // Tick 2 at 80m must NOT emit LIFT_BOARDING after LIFT_UNLOAD already fired!
        val second = scheduler.onNavigationTick("r1", listOf(shortLift, runStep), 80.0, isOffRoute = false, timestampMs = 3000L)
        assertNull(second)
        assertEquals(listOf(CueType.LIFT_UNLOAD), events.map { it.type })
    }

    @Test
    fun repeatCurrentOrLastCueSynthesizesActiveStepAndClearsGarminBuzz() {
        val events = mutableListOf<CueEvent>()
        val spoken = mutableListOf<String>()
        val scheduler = SkiCueScheduler(
            cueSink = CueSink { events += it },
            cueSpeaker = object : CueSpeaker {
                override fun speak(text: String, utteranceId: String) { spoken += text }
                override fun stop() {}
            }
        )
        scheduler.onLocationSample(SkiLocationSample(37.63, -119.03, speedMps = 10.0f, timeMs = 1000L))
        val step0 = makeStepMeta(stepId = "s0", name = "Broadway", nextTitle = "Meadowlark", distanceM = 400.0)
        val step1 = makeStepMeta(stepId = "s1", name = "Meadowlark", nextTitle = "Stump Alley", distanceM = 500.0)
        val step2 = makeStepMeta(stepId = "s2", name = "Stump Alley", distanceM = 400.0)

        // Advance past step0's ACTION (lastCue = s0), then enter step1 at 450m (> D_ADVANCE)
        scheduler.onNavigationTick("r1", listOf(step0, step1, step2), 30.0, isOffRoute = false, timestampMs = 2000L)
        scheduler.onNavigationTick("r1", listOf(step1, step2), 450.0, isOffRoute = false, timestampMs = 3000L)

        // Repeat must speak the CURRENT active step (step1 -> Stump Alley), NOT stale step0!
        val rep = scheduler.repeatCurrentOrLastCue(timestampMs = 4000L)
        assertNotNull(rep)
        assertEquals("s1", rep!!.stepUuid)
        assertTrue(rep.spokenText.contains("Stump Alley"))
        assertNull(rep.garminTitle)
        assertNull(rep.garminBody)
    }

    @Test
    fun garminActionBodyAvoidsDuplicateTargetOnUnnamedConnectorLookahead() {
        val scheduler = SkiCueScheduler()
        scheduler.onLocationSample(SkiLocationSample(37.63, -119.03, speedMps = 10.0f, timeMs = 1000L))
        val step0 = makeStepMeta(
            stepId = "s0",
            name = "Upper Run",
            nextTitle = "Run 12345",
            lookahead = LookaheadTarget("Meadowlark", RawDifficulty.BLUE, targetIsLift = false, stepsAhead = 2, distanceMeters = 30.0),
            distanceM = 120.0
        )
        val unnamedConn = makeStepMeta(stepId = "s1", kind = StepKind.WALK, name = "Connector", difficulty = RawDifficulty.WALK, distanceM = 30.0)
        val meadowlark = makeStepMeta(stepId = "s2", name = "Meadowlark", difficulty = RawDifficulty.BLUE, distanceM = 300.0)
        val broadway = makeStepMeta(stepId = "s3", name = "Broadway", difficulty = RawDifficulty.BLUE, distanceM = 300.0)

        val act = scheduler.onNavigationTick("r1", listOf(step0, unnamedConn, meadowlark, broadway), 35.0, isOffRoute = false, timestampMs = 2000L)
        assertNotNull(act)
        assertEquals("Meadowlark (Blue) · Next: Broadway", act!!.garminBody)
    }

    @Test
    fun straightNamedSameRunDivergeStaysVisualOnlyWithZeroTtsAndZeroGarminBuzz() {
        val events = mutableListOf<CueEvent>()
        val spoken = mutableListOf<String>()
        val scheduler = SkiCueScheduler(
            cueSink = CueSink { events += it },
            cueSpeaker = object : CueSpeaker {
                override fun speak(text: String, utteranceId: String) { spoken += text }
                override fun stop() {}
            }
        )
        // 12 m/s -> dAdvance = 158.4 m, dAction = 50.4 m
        scheduler.onLocationSample(SkiLocationSample(37.63, -119.03, speedMps = 12.0f, timeMs = 1000L))

        val step0 = makeStepMeta(
            stepId = "s0",
            name = "Stump Alley",
            distanceM = 300.0,
            maneuverType = SkiManeuverType.FORK,
            modifier = SkiManeuverModifier.STRAIGHT,
            nextTitle = "Stump Alley",
            turnAngleDeg = 8.0,
            divergingBranches = listOf(
                DivergingBranch("Highway 86", difficulty = RawDifficulty.BLUE, isLift = false, side = BranchSide.LEFT)
            ),
            isSameRunContinuation = true,
            hasCompetingBranchWithin35Deg = false
        )
        val step1 = makeStepMeta(stepId = "s1", name = "Stump Alley", distanceM = 300.0)
        val remaining = listOf(step0, step1)

        // ADVANCE zone (130 m <= 158.4 m) -> null
        assertNull(scheduler.onNavigationTick("r1", remaining, 130.0, isOffRoute = false, timestampMs = 2000L))
        // ACTION zone (40 m <= 50.4 m and 15 m <= 50.4 m) -> null (visual-only!)
        assertNull(scheduler.onNavigationTick("r1", remaining, 40.0, isOffRoute = false, timestampMs = 3000L))
        assertNull(scheduler.onNavigationTick("r1", remaining, 15.0, isOffRoute = false, timestampMs = 4000L))

        assertTrue("Expected zero CueEvents for straight named same-run diverge", events.isEmpty())
        assertTrue("Expected zero TTS speech for straight named same-run diverge", spoken.isEmpty())
        assertEquals(CueStage.NONE, scheduler.highestStageFor("r1", "s0"))
    }

    @Test
    fun ambiguousSameRunYForkSuppressesAdvanceAndFiresConciseActionCue() {
        val events = mutableListOf<CueEvent>()
        val spoken = mutableListOf<String>()
        val scheduler = SkiCueScheduler(
            cueSink = CueSink { events += it },
            cueSpeaker = object : CueSpeaker {
                override fun speak(text: String, utteranceId: String) { spoken += text }
                override fun stop() {}
            }
        )
        // 12 m/s -> dAdvance = 158.4 m, dAction = 50.4 m
        scheduler.onLocationSample(SkiLocationSample(37.63, -119.03, speedMps = 12.0f, timeMs = 1000L))

        // Case 1: turnAngleDeg >= 18.0 triggers ACTION without ADVANCE
        val yForkTurn = makeStepMeta(
            stepId = "s0",
            name = "Stump Alley",
            distanceM = 300.0,
            maneuverType = SkiManeuverType.FORK,
            modifier = SkiManeuverModifier.SLIGHT_RIGHT,
            nextTitle = "Stump Alley",
            turnAngleDeg = 22.0,
            divergingBranches = listOf(
                DivergingBranch("Highway 86", difficulty = RawDifficulty.BLUE, isLift = false, side = BranchSide.LEFT)
            ),
            isSameRunContinuation = true,
            hasCompetingBranchWithin35Deg = false
        )
        val step1 = makeStepMeta(stepId = "s1", name = "Stump Alley", distanceM = 300.0)
        assertNull(
            "Expected ADVANCE suppressed on same-run Y-fork",
            scheduler.onNavigationTick("r1", listOf(yForkTurn, step1), 130.0, isOffRoute = false, timestampMs = 2000L)
        )
        val actRight = scheduler.onNavigationTick("r1", listOf(yForkTurn, step1), 40.0, isOffRoute = false, timestampMs = 3000L)
        assertNotNull(actRight)
        assertEquals(CueType.ACTION, actRight!!.type)
        assertEquals("Keep right on Stump Alley.", actRight.spokenText)
        assertFalse("ACTION must not list diverging branch names", actRight.spokenText.contains("Highway 86"))
        assertTrue("Expected Garmin title starting with 'KEEP RIGHT · ', was '${actRight.garminTitle}'", actRight.garminTitle.orEmpty().startsWith("KEEP RIGHT · "))
        assertEquals(listOf(CueType.ACTION), events.map { it.type })
        assertEquals(1, spoken.size)

        // Case 2: hasCompetingBranchWithin35Deg == true triggers ACTION even when turnAngleDeg < 18.0
        val yForkCompeting = makeStepMeta(
            stepId = "s2",
            name = "Broadway",
            distanceM = 300.0,
            maneuverType = SkiManeuverType.FORK,
            modifier = SkiManeuverModifier.SLIGHT_LEFT,
            nextTitle = "Broadway",
            turnAngleDeg = 6.0,
            divergingBranches = listOf(
                DivergingBranch("World Cup", difficulty = RawDifficulty.BLACK, isLift = false, side = BranchSide.RIGHT)
            ),
            isSameRunContinuation = true,
            hasCompetingBranchWithin35Deg = true
        )
        val step3 = makeStepMeta(stepId = "s3", name = "Broadway", distanceM = 300.0)
        assertNull(
            "Expected ADVANCE suppressed on competing-branch Y-fork",
            scheduler.onNavigationTick("r1", listOf(yForkCompeting, step3), 130.0, isOffRoute = false, timestampMs = 4000L)
        )
        val actLeft = scheduler.onNavigationTick("r1", listOf(yForkCompeting, step3), 40.0, isOffRoute = false, timestampMs = 5000L)
        assertNotNull(actLeft)
        assertEquals(CueType.ACTION, actLeft!!.type)
        assertEquals("Keep left on Broadway.", actLeft.spokenText)
        assertFalse("ACTION must not list diverging branch names", actLeft.spokenText.contains("World Cup"))
        assertTrue("Expected Garmin title starting with 'KEEP LEFT · ', was '${actLeft.garminTitle}'", actLeft.garminTitle.orEmpty().startsWith("KEEP LEFT · "))

        // Case 3: Non-same-run ADVANCE caps at <= 1 landmark even when 2 diverging branches are present
        val forkWithTwoLandmarks = makeStepMeta(
            stepId = "s4",
            name = "Upper Trail",
            distanceM = 300.0,
            maneuverType = SkiManeuverType.FORK,
            modifier = SkiManeuverModifier.SLIGHT_RIGHT,
            nextTitle = "Meadowlark",
            turnAngleDeg = 25.0,
            divergingBranches = listOf(
                DivergingBranch("Highway 86", difficulty = RawDifficulty.BLUE, isLift = false, side = BranchSide.LEFT),
                DivergingBranch("World Cup", difficulty = RawDifficulty.BLACK, isLift = false, side = BranchSide.RIGHT)
            ),
            isSameRunContinuation = false
        )
        val advLandmarks = scheduler.onNavigationTick(
            "r1",
            listOf(forkWithTwoLandmarks, makeStepMeta(stepId = "s5", name = "Meadowlark")),
            145.0,
            isOffRoute = false,
            timestampMs = 6000L
        )
        assertNotNull(advLandmarks)
        assertEquals(CueType.ADVANCE, advLandmarks!!.type)
        assertTrue(
            "Expected ', past Highway 86.' in ADVANCE: ${advLandmarks.spokenText}",
            advLandmarks.spokenText.contains(", past Highway 86.")
        )
        assertFalse(
            "ADVANCE must cap at <= 1 landmark (must omit second branch 'World Cup'): ${advLandmarks.spokenText}",
            advLandmarks.spokenText.contains("World Cup")
        )
    }

    @Test
    fun v3AdvanceBucketingAndNaturalActionPhrasing() {
        val scheduler = SkiCueScheduler()
        // 15.0 m/s -> dAdvance = 198.0 m, dAction = 63.0 m
        scheduler.onLocationSample(SkiLocationSample(37.63, -119.03, speedMps = 15.0f, timeMs = 1000L))

        val bearRightStep = makeStepMeta(
            stepId = "s-bear",
            name = "Upper Trail",
            distanceM = 300.0,
            maneuverType = SkiManeuverType.TURN,
            modifier = SkiManeuverModifier.SLIGHT_RIGHT,
            nextTitle = "Meadowlark",
            divergingBranches = listOf(
                DivergingBranch("Burnt Stew", difficulty = RawDifficulty.BLUE, isLift = false, side = BranchSide.LEFT)
            )
        )
        val meadowlark = makeStepMeta(stepId = "s-m", name = "Meadowlark")

        val adv130 = scheduler.onNavigationTick("r1", listOf(bearRightStep, meadowlark), 130.0, isOffRoute = false, timestampMs = 2000L)
        assertNotNull(adv130)
        assertEquals(CueType.ADVANCE, adv130!!.type)
        assertFalse("Must bucket 130m instead of speaking '130 meters'", adv130.spokenText.contains("130 meters"))
        assertEquals("In 150 meters, bear right onto Meadowlark, past Burnt Stew.", adv130.spokenText)

        val actBearRight = scheduler.onNavigationTick("r1", listOf(bearRightStep, meadowlark), 40.0, isOffRoute = false, timestampMs = 3000L)
        assertNotNull(actBearRight)
        assertEquals("Bear right onto Meadowlark.", actBearRight!!.spokenText)

        // 180.0 m -> "In 200 meters, ..."
        val adv180Step = makeStepMeta(
            stepId = "s-180",
            name = "Meadowlark",
            distanceM = 350.0,
            maneuverType = SkiManeuverType.TURN,
            modifier = SkiManeuverModifier.SHARP_RIGHT,
            nextTitle = "Timberline"
        )
        val timberline = makeStepMeta(stepId = "s-t", name = "Timberline")
        val adv180 = scheduler.onNavigationTick("r1", listOf(adv180Step, timberline), 180.0, isOffRoute = false, timestampMs = 4000L)
        assertNotNull(adv180)
        assertTrue("Expected 'In 200 meters, ...', got '${adv180!!.spokenText}'", adv180.spokenText.startsWith("In 200 meters, "))

        val actSharpRight = scheduler.onNavigationTick("r1", listOf(adv180Step, timberline), 40.0, isOffRoute = false, timestampMs = 5000L)
        assertNotNull(actSharpRight)
        assertEquals("Sharp right onto Timberline.", actSharpRight!!.spokenText)

        val boardLiftStep = makeStepMeta(
            stepId = "s-board",
            name = "Timberline",
            distanceM = 200.0,
            maneuverType = SkiManeuverType.BOARD_LIFT,
            modifier = SkiManeuverModifier.STRAIGHT,
            nextTitle = "Symphony Express",
            nextIsLift = true
        )
        val symphony = makeStepMeta(stepId = "s-sym", kind = StepKind.LIFT, name = "Symphony Express")
        val actBoard = scheduler.onNavigationTick("r1", listOf(boardLiftStep, symphony), 35.0, isOffRoute = false, timestampMs = 6000L)
        assertNotNull(actBoard)
        assertEquals("Board Symphony Express.", actBoard!!.spokenText)
    }

    @Test
    fun v3ReroutedAndArriveCopyHandlesPersonalAvoidOffRouteAndFallback() {
        val scheduler = SkiCueScheduler()

        val avoidEvt = scheduler.onRerouted(
            routeUuid = "r1",
            closedTrailName = "Meadowlark",
            bypassTrailName = "Timberline",
            deltaMinutes = 2,
            timestampMs = 1000L,
            isLiveClosure = false
        )
        assertEquals("Avoiding Meadowlark. Rerouted via Timberline.", avoidEvt.spokenText)
        assertEquals("AVOID: Meadowlark", avoidEvt.garminTitle)
        assertEquals("Via Timberline (+2m)", avoidEvt.garminBody)
        assertFalse(avoidEvt.isLiveClosure)

        val offRouteEvt = scheduler.onRerouted(
            routeUuid = "r1",
            closedTrailName = null,
            bypassTrailName = "Timberline",
            deltaMinutes = 2,
            timestampMs = 2000L
        )
        assertEquals("Off route. Rerouted via Timberline.", offRouteEvt.spokenText)
        assertEquals("REROUTED", offRouteEvt.garminTitle)
        assertEquals("Via Timberline (+2m)", offRouteEvt.garminBody)

        val nullBypassEvt = scheduler.onRerouted(
            routeUuid = "r1",
            closedTrailName = null,
            bypassTrailName = null,
            deltaMinutes = null,
            timestampMs = 3000L
        )
        assertEquals("Off route. Rerouted via alternate path.", nullBypassEvt.spokenText)
        assertEquals("Via alternate path", nullBypassEvt.garminBody)
        assertFalse(nullBypassEvt.spokenText.contains("Fastest"))
        assertFalse(nullBypassEvt.garminBody.orEmpty().contains("Fastest"))

        val blankBypassEvt = scheduler.onRerouted(
            routeUuid = "r1",
            closedTrailName = "Meadowlark",
            bypassTrailName = "   ",
            deltaMinutes = 0,
            timestampMs = 4000L
        )
        assertEquals("Avoiding Meadowlark. Rerouted via alternate path.", blankBypassEvt.spokenText)
        assertEquals("Via alternate path", blankBypassEvt.garminBody)

        val arriveStep = makeStepMeta(
            stepId = "arr-1",
            kind = StepKind.ARRIVE,
            name = "Base Lodge",
            destLabel = "Base Lodge"
        )
        val arriveEvt = scheduler.onNavigationTick("r1", listOf(arriveStep), 0.0, isOffRoute = false, timestampMs = 5000L)
        assertNotNull(arriveEvt)
        assertEquals(CueType.ARRIVE, arriveEvt!!.type)
        assertEquals("You've arrived at Base Lodge.", arriveEvt.spokenText)
    }

    @Test
    fun liveRepeatUsesCurrentDownhillDistanceAndLiftUnloadMinutes() {
        val scheduler = SkiCueScheduler()

        // 1. Downhill: 16.0 m/s -> dAdvance = 211.2 m, dAction = 67.2 m
        scheduler.onLocationSample(SkiLocationSample(37.63, -119.03, speedMps = 16.0f, timeMs = 1000L))
        val runStep = makeStepMeta(
            stepId = "run-live",
            name = "Broadway",
            distanceM = 400.0,
            maneuverType = SkiManeuverType.TURN,
            modifier = SkiManeuverModifier.RIGHT,
            nextTitle = "Meadowlark"
        )
        val nextStep = makeStepMeta(stepId = "run-next", name = "Meadowlark")

        val adv = scheduler.onNavigationTick("r1", listOf(runStep, nextStep), 210.0, isOffRoute = false, timestampMs = 2000L)
        assertNotNull(adv)
        assertEquals(CueType.ADVANCE, adv!!.type)
        assertTrue("Expected 'In 200 meters, ...', got '${adv.spokenText}'", adv.spokenText.startsWith("In 200 meters, "))

        // Advance to 100.0 m without firing a new cue
        assertNull(scheduler.onNavigationTick("r1", listOf(runStep, nextStep), 100.0, isOffRoute = false, timestampMs = 3000L))

        val repDownhill = scheduler.repeatCurrentOrLastCue(timestampMs = 4000L)
        assertNotNull(repDownhill)
        assertTrue(repDownhill!!.isRepeat)
        assertTrue("Expected live 'In 100 meters, ...', got '${repDownhill.spokenText}'", repDownhill.spokenText.startsWith("In 100 meters, "))
        assertFalse("Repeat must not use stale 200 meters", repDownhill.spokenText.contains("200 meters"))

        // 2. Lift: boarding fires "Riding on Panorama Express.", mid-ride repeat speaks unload + remaining minutes
        scheduler.onLocationSample(SkiLocationSample(37.63, -119.03, speedMps = 4.0f, timeMs = 5000L))
        val liftStep = makeStepMeta(
            stepId = "lift-live",
            kind = StepKind.LIFT,
            name = "Panorama Express",
            distanceM = 900.0,
            maneuverType = SkiManeuverType.UNLOAD_LIFT,
            modifier = SkiManeuverModifier.LEFT,
            nextTitle = "Meadowlark"
        )
        val board = scheduler.onNavigationTick("r2", listOf(liftStep, nextStep), 880.0, isOffRoute = false, timestampMs = 6000L)
        assertNotNull(board)
        assertEquals("Riding on Panorama Express.", board!!.spokenText)

        assertNull(
            scheduler.onNavigationTick(
                routeUuid = "r2",
                remainingSteps = listOf(liftStep, nextStep),
                distanceToNextManeuverM = 500.0,
                isOffRoute = false,
                timestampMs = 7000L,
                durationToNextManeuverS = 180.0
            )
        )
        val repLiftWithMins = scheduler.repeatCurrentOrLastCue(timestampMs = 8000L)
        assertNotNull(repLiftWithMins)
        assertEquals(CueType.LIFT_UNLOAD, repLiftWithMins!!.type)
        assertEquals("Unload left onto Meadowlark, 3 minutes.", repLiftWithMins.spokenText)
        assertFalse(repLiftWithMins.spokenText.contains("Riding on Panorama Express"))

        assertNull(
            scheduler.onNavigationTick(
                routeUuid = "r2",
                remainingSteps = listOf(liftStep, nextStep),
                distanceToNextManeuverM = 450.0,
                isOffRoute = false,
                timestampMs = 9000L,
                durationToNextManeuverS = null
            )
        )
        val repLiftNoMins = scheduler.repeatCurrentOrLastCue(timestampMs = 10000L)
        assertNotNull(repLiftNoMins)
        assertEquals("Unload left onto Meadowlark.", repLiftNoMins!!.spokenText)
    }

    @Test
    fun liftUnloadMatchesActionDifficultyFallbackWhenNextStepIsUnnamedWalk() {
        val scheduler = SkiCueScheduler(gradingSystem = GradingSystem.NA, unitSystem = UnitSystem.METRIC)
        scheduler.onLocationSample(SkiLocationSample(37.63, -119.03, speedMps = 4.0f, timeMs = 1000L))

        val liftStep = makeStepMeta(
            stepId = "lift-walk-next",
            kind = StepKind.LIFT,
            name = "Stump Alley Express",
            distanceM = 900.0,
            maneuverType = SkiManeuverType.UNLOAD_LIFT,
            modifier = SkiManeuverModifier.RIGHT,
            nextTitle = "Connector",
            nextDiff = RawDifficulty.WALK,
            lookahead = LookaheadTarget("Roger's Ridge", RawDifficulty.BLACK, targetIsLift = false, stepsAhead = 2, distanceMeters = 55.0)
        )
        val walkStep = makeStepMeta(
            stepId = "walk-55m",
            kind = StepKind.WALK,
            name = "Connector",
            difficulty = RawDifficulty.WALK,
            distanceM = 55.0
        )
        val ridgeStep = makeStepMeta(
            stepId = "ridge",
            kind = StepKind.RUN,
            name = "Roger's Ridge",
            difficulty = RawDifficulty.BLACK,
            distanceM = 400.0
        )

        val unload = scheduler.onNavigationTick(
            routeUuid = "r-walk",
            remainingSteps = listOf(liftStep, walkStep, ridgeStep),
            distanceToNextManeuverM = 115.0,
            isOffRoute = false,
            timestampMs = 2000L
        )
        assertNotNull(unload)
        assertEquals(CueType.LIFT_UNLOAD, unload!!.type)
        assertEquals(RawDifficulty.BLACK, unload.targetDifficulty)
        assertEquals("Roger's Ridge", unload.targetName)
        assertEquals("Roger's Ridge (Black) · Summit ahead", unload.garminBody)
    }
}
