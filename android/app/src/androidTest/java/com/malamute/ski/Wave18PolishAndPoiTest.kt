package com.malamute.ski

import android.Manifest
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.graph.SkiPoi
import com.malamute.ski.map.DemSample
import com.malamute.ski.map.MapLightingMode
import com.malamute.ski.map.MapTapTarget
import com.malamute.ski.map.TerrainDemSampler
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.routing.DestinationSearch
import com.malamute.ski.routing.PoiSearchFilter
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.SearchDestination
import com.malamute.ski.routing.UnitSystem
import com.malamute.ski.settings.MalamutePreferencesStore
import com.malamute.ski.settings.MalamuteSettings
import com.malamute.ski.ui.components.SearchOverlay
import com.malamute.ski.ui.components.UnitFormatter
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
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.tile.TileOperation
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class Wave18PolishAndPoiTest {

    companion object {
        private lateinit var whistler: SkiGraph
        private lateinit var stevensPass: SkiGraph
        private lateinit var mammoth: SkiGraph
        private lateinit var mammothDemFile: File
        private lateinit var w18Dir: File
        private var additionalOutputDir: File? = null

        @JvmStatic
        @BeforeClass
        fun setUpClass() {
            val inst = InstrumentationRegistry.getInstrumentation()
            val testCtx = inst.context
            val targetCtx = inst.targetContext

            w18Dir = File(targetCtx.getExternalFilesDir(null), "w18_screenshots").apply {
                if (exists()) deleteRecursively()
                mkdirs()
            }
            additionalOutputDir = InstrumentationRegistry.getArguments()
                .getString("additionalTestOutputDir")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { raw ->
                    File(raw).apply { mkdirs() }.takeIf { it.isDirectory && it.canWrite() }
                }

            listOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.POST_NOTIFICATIONS
            ).forEach { perm ->
                runCatching { inst.uiAutomation.grantRuntimePermission(targetCtx.packageName, perm) }
            }

            fun extractGraph(assetName: String, tag: String): Pair<SkiGraph, File> {
                val out = File(targetCtx.cacheDir, "w18-$tag")
                if (out.exists()) out.deleteRecursively()
                testCtx.assets.open(assetName).use { PackExtractor.extractZipToDirectory(it, out) }
                return SkiGraphStore.load(out) to out
            }

            whistler = extractGraph("whistler.skipack", "whistler").first
            stevensPass = extractGraph("stevens_pass.skipack", "stevens").first
            val (mam, mamDir) = extractGraph("mammoth.skipack", "mammoth")
            mammoth = mam
            mammothDemFile = File(mamDir, "terrain_dem.mbtiles")
        }

        @JvmStatic
        @AfterClass
        fun tearDownClass() {
            val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
            for (tag in listOf("whistler", "stevens", "mammoth")) {
                File(targetCtx.cacheDir, "w18-$tag").deleteRecursively()
            }
        }
    }

    @Test
    fun verifyMapPolishDayAndNightLitSpritesAndLiveUnits() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val testCtx = inst.context
        val targetCtx = inst.targetContext
        val packsRoot = File(targetCtx.filesDir, "packs")
        val prefs = MalamutePreferencesStore(targetCtx)
        val origSettings = prefs.load()
        val origProfile = prefs.loadRiderProfile()

        try {
            // 1. Whistler Daylight around Roundhouse / Rendezvous / Peak 2 Peak (plated POIs + gladed bowls + contours/peaks)
            if (packsRoot.exists()) packsRoot.deleteRecursively()
            testCtx.assets.open("whistler.skipack").use {
                PackExtractor.extractSkipack(targetCtx, it, verifyContentHash = true)
            }
            prefs.save(MalamuteSettings(mapLightingMode = MapLightingMode.DAYLIGHT, worldBasemapEnabled = true))
            prefs.saveRiderProfile(RiderProfile(unitSystem = UnitSystem.METRIC))

            val whistlerIntent = Intent().apply {
                putExtra("origin_lat", 50.1070)
                putExtra("origin_lon", -122.9050)
                putExtra("center_lat", "50.1072")
                putExtra("center_lon", "-122.9050")
                putExtra("map_zoom", "14.4")
                putExtra("north_up", true)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = whistlerIntent) } }
                waitForText(scenario, "Whistler Blackcomb", timeoutMs = 15_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)

                val (mv, map) = locateMapViewAndMap(scenario)
                inst.runOnMainSync {
                    val style = map.style!!
                    for (id in listOf(
                        "poi-lodge", "poi-patrol", "poi-first-aid", "poi-restaurant", "poi-toilets",
                        "run-attr-glade", "run-attr-mogul", "run-attr-lit",
                        "pattern-glade", "pattern-mogul"
                    )) {
                        assertNotNull("Missing sprite '$id' on Daylight map", style.getImage(id))
                    }
                    assertNotNull(style.getLayer("pois-utility-icons"))
                    assertNotNull(style.getLayer("runs-lit-glow"))
                    assertNotNull(style.getLayer("bowls-gladed-pattern"))
                }
                captureW18Png("w18_map_polish_day.png")
            }

            // 1b. Whistler Daylight Roundhouse/Chipmunk Bumps/Chic Pea/Patrol/SkiSchool at z14.3 (confirmed moguls + mountain POI plates)
            val mogulVillageIntent = Intent().apply {
                putExtra("origin_lat", 50.0728)
                putExtra("origin_lon", -122.9465)
                putExtra("center_lat", "50.0728")
                putExtra("center_lon", "-122.9465")
                putExtra("map_zoom", "14.3")
                putExtra("north_up", true)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = mogulVillageIntent) } }
                waitForText(scenario, "Whistler Blackcomb", timeoutMs = 15_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                val (_, map) = locateMapViewAndMap(scenario)
                inst.runOnMainSync {
                    val style = map.style!!
                    for (id in listOf("run-attr-mogul", "poi-lodge", "poi-patrol", "poi-restaurant", "poi-ski-school", "poi-toilets")) {
                        assertNotNull("Missing sprite '$id' on moguls/village view", style.getImage(id))
                    }
                    assertNotNull(style.getLayer("runs-moguls-icons"))
                    assertNotNull(style.getLayer("pois-utility-icons"))
                }
                captureW18Png("w18_map_moguls_village_day.png")
            }

            // 1c. Whistler Village Base at z14.9 (hospitality, safety first_aid, services, and Tier-3 utility squircle plates)
            val villagePlatesIntent = Intent().apply {
                putExtra("origin_lat", 50.1165)
                putExtra("origin_lon", -122.9535)
                putExtra("center_lat", "50.1165")
                putExtra("center_lon", "-122.9535")
                putExtra("map_zoom", "14.9")
                putExtra("north_up", true)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = villagePlatesIntent) } }
                waitForText(scenario, "Whistler Blackcomb", timeoutMs = 15_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)
                captureW18Png("w18_map_village_plates_day.png")
            }

            // 2. Stevens Pass Night/Flatlight showing amber night-skiing lit runs + moguls + night plated POIs
            if (packsRoot.exists()) packsRoot.deleteRecursively()
            testCtx.assets.open("stevens_pass.skipack").use {
                PackExtractor.extractSkipack(targetCtx, it, verifyContentHash = true)
            }
            prefs.save(MalamuteSettings(mapLightingMode = MapLightingMode.FLAT_LIGHT, worldBasemapEnabled = true))
            prefs.saveRiderProfile(RiderProfile(unitSystem = UnitSystem.IMPERIAL))

            val litEdge = stevensPass.edges.first { it.isLit && it.coords.isNotEmpty() }
            val litMid = litEdge.coords[litEdge.coords.size / 2]
            val stevensIntent = Intent().apply {
                putExtra("origin_lat", litMid.lat)
                putExtra("origin_lon", litMid.lon)
                putExtra("center_lat", litMid.lat.toString())
                putExtra("center_lon", litMid.lon.toString())
                putExtra("map_zoom", "14.2")
                putExtra("north_up", true)
                putExtra("lighting_mode", MapLightingMode.FLAT_LIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = stevensIntent) } }
                waitForText(scenario, "Stevens Pass", timeoutMs = 15_000L)
                waitForMapSettled(scenario, waitForNetworkTiles = true)

                val (_, map) = locateMapViewAndMap(scenario)
                inst.runOnMainSync {
                    val style = map.style!!
                    val contourLayer = style.getLayerAs<SymbolLayer>("contours-labels")
                    assertNotNull("contours-labels SymbolLayer missing", contourLayer)
                    val contourExpr = contourLayer!!.textField.expression?.toString().orEmpty()
                    assertTrue(
                        "Expected Imperial 'ft' & 3.28084 in contours-labels expression, got: $contourExpr",
                        contourExpr.contains("ft") && contourExpr.contains("3.28084")
                    )

                    val peakLayer = style.getLayerAs<SymbolLayer>("peaks-labels")
                    assertNotNull("peaks-labels SymbolLayer missing", peakLayer)
                    val peakExpr = peakLayer!!.textField.expression?.toString().orEmpty()
                    assertTrue(
                        "Expected Imperial 'ft' & 3.28084 in peaks-labels expression, got: $peakExpr",
                        peakExpr.contains("ft") && peakExpr.contains("3.28084")
                    )
                    assertNotNull("Missing run-attr-lit in Night", style.getImage("run-attr-lit"))
                    assertNotNull("Missing poi-lodge in Night", style.getImage("poi-lodge"))
                }
                captureW18Png("w18_map_polish_night_lit.png")

                val osIsLight = (targetCtx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_YES
                if (osIsLight) {
                    var nightLightStatus = true
                    scenario.onActivity { act ->
                        nightLightStatus = WindowCompat.getInsetsController(act.window, act.window.decorView).isAppearanceLightStatusBars
                    }
                    assertFalse("Night map must keep status bar icons light-on-dark", nightLightStatus)

                    val searchPill = waitForTextMatching(scenario, timeoutMs = 4_000L) {
                        it.startsWith("Search lifts")
                    }
                    clickNodeCenter(scenario, searchPill.boundsInScreen)
                    waitForText(scenario, "Back to Base / Car", timeoutMs = 6_000L)
                    inst.waitForIdleSync()
                    Thread.sleep(150L)
                    var searchLightStatus = false
                    scenario.onActivity { act ->
                        searchLightStatus = WindowCompat.getInsetsController(act.window, act.window.decorView).isAppearanceLightStatusBars
                    }
                    assertTrue("Opening Light SearchOverlay from Night map must switch status bar icons to dark", searchLightStatus)
                }
            }
        } finally {
            prefs.save(origSettings)
            prefs.saveRiderProfile(origProfile)
            packsRoot.deleteRecursively()
        }
    }

    @Test
    fun verifyHybridSearchLightConsolidatedAndDarkRestroomsFilter() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val whistlerOrigin = GeoPoint(50.087158, -122.928511)
        val filters = DestinationSearch.availablePoiFilters(whistler)

        // 1. Light theme blank browse + consolidated search + chip ToggleableState + query clear on chip tap + truthful section totals
        var queryLight by mutableStateOf("")
        var filterLight by mutableStateOf<PoiSearchFilter?>(null)
        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { act ->
                act.setContent {
                    val lightConfig = Configuration(LocalConfiguration.current).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
                    }
                    val searchRes = DestinationSearch.searchWithTotals(
                        graph = whistler,
                        query = queryLight,
                        overlay = GraphOverlay(),
                        poiFilter = filterLight,
                        originPoint = whistlerOrigin,
                        unitSystem = UnitSystem.METRIC,
                        limit = if (queryLight.isBlank() && filterLight == null) 120 else 60
                    )
                    CompositionLocalProvider(LocalConfiguration provides lightConfig) {
                        SearchOverlay(
                            query = queryLight,
                            onQueryChange = { queryLight = it },
                            items = searchRes.items,
                            parsedGpsMatch = null,
                            baseDestination = whistler.baseDestination,
                            gradingSystem = whistler.manifest.grading_system,
                            overlay = GraphOverlay(),
                            onSelectDestination = {},
                            onPickPinOnMap = {},
                            onDismiss = {},
                            backHandlerEnabled = false,
                            availablePoiFilters = filters,
                            selectedPoiFilter = filterLight,
                            onSelectPoiFilter = { filterLight = it },
                            sectionTotals = searchRes.totals
                        )
                    }
                }
            }

            waitForText(scenario, "Lifts", timeoutMs = 8_000L)
            waitForText(scenario, "Restrooms", timeoutMs = 8_000L)
            waitForText(scenario, "Food & Lodges", timeoutMs = 8_000L)

            // Verify ToggleableState + Role.Checkbox semantics on PoiQuickFilterChip
            val chipNodes = readRawSemanticsNodes(scenario).filter {
                it.texts.contains("Restrooms") && it.role == Role.Checkbox
            }
            assertTrue("Restrooms filter chip must expose Role.Checkbox", chipNodes.isNotEmpty())
            assertEquals(ToggleableState.Off, chipNodes.first().toggleableState)

            // Verify status bar icons are dark on Light SearchOverlay
            scenario.onActivity { act ->
                val controller = WindowCompat.getInsetsController(act.window, act.window.decorView)
                assertTrue("Light SearchOverlay must set isAppearanceLightStatusBars=true", controller.isAppearanceLightStatusBars)
            }

            // Food & Lodges chip on Whistler shows truthful pre-truncation header "60 of 88"
            inst.runOnMainSync { filterLight = PoiSearchFilter.FOOD_LODGES }
            waitForText(scenario, "60 of 88", timeoutMs = 6_000L)

            // Typing "bathroom" then tapping [Restrooms] chip clears stale query and shows restrooms (not 0 results)
            inst.runOnMainSync {
                filterLight = null
                queryLight = "bathroom"
            }
            waitForText(scenario, "Lodges & Places", timeoutMs = 6_000L)
            waitForText(scenario, "Chic Pea", timeoutMs = 6_000L)
            val restroomsChip = readRawSemanticsNodes(scenario).first {
                it.texts.contains("Restrooms") && it.role == Role.Checkbox
            }
            clickNodeCenter(scenario, restroomsChip.boundsInScreen)
            waitForText(scenario, "Chic Pea", timeoutMs = 6_000L)
            val deadlineChip = System.currentTimeMillis() + 6_000L
            while (filterLight != PoiSearchFilter.RESTROOMS && System.currentTimeMillis() < deadlineChip) {
                Thread.sleep(50L)
            }
            assertEquals("", queryLight)
            assertEquals(PoiSearchFilter.RESTROOMS, filterLight)
            val toggledChip = readRawSemanticsNodes(scenario).first {
                it.texts.contains("Restrooms") && it.role == Role.Checkbox
            }
            assertEquals(ToggleableState.On, toggledChip.toggleableState)

            // Reset chip and search "daylodge": shows consolidated Daylodge with semantic chips and NO colocated Merlins/Wizard Grill
            inst.runOnMainSync {
                filterLight = null
                queryLight = "daylodge"
            }
            waitForText(scenario, "Daylodge", timeoutMs = 6_000L)
            waitForText(scenario, "Restrooms", timeoutMs = 6_000L)
            waitForText(scenario, "Dining", timeoutMs = 6_000L)
            waitForText(scenario, "Info", timeoutMs = 6_000L)
            inst.waitForIdleSync()
            Thread.sleep(350L)
            val daylodgeTexts = readLiveSemantics(scenario).flatMap { it.texts }
            assertFalse("Searching 'daylodge' must NOT return 'Merlins' via subtitle", "Merlins" in daylodgeTexts)
            assertFalse("Searching 'daylodge' must NOT return 'The Wizard Grill' via subtitle", "The Wizard Grill" in daylodgeTexts)
            captureW18Png("w18_search_consolidated_light.png")

            // Typed colocated sub-venue search "wizard" surfaces "The Wizard Grill" inside Daylodge
            inst.runOnMainSync { queryLight = "wizard" }
            waitForText(scenario, "The Wizard Grill", timeoutMs = 6_000L)
            waitForTextMatching(scenario, timeoutMs = 6_000L) { it.contains("inside Daylodge") }
        }

        // 2. Dark theme Restrooms quick-filter chip on Whistler (Chic Pea with Restrooms chip, zero duplicate 'Restrooms · near Chic Pea', Standalone subtitle, truthful section totals)
        var queryDark by mutableStateOf("")
        var filterDark by mutableStateOf<PoiSearchFilter?>(PoiSearchFilter.RESTROOMS)
        var expectedRestroomTotal = 0
        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { act ->
                act.setContent {
                    val darkConfig = Configuration(LocalConfiguration.current).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
                    }
                    val searchRes = DestinationSearch.searchWithTotals(
                        graph = whistler,
                        query = queryDark,
                        overlay = GraphOverlay(),
                        poiFilter = filterDark,
                        originPoint = whistlerOrigin,
                        unitSystem = UnitSystem.METRIC
                    )
                    expectedRestroomTotal = searchRes.totals.totalPois
                    CompositionLocalProvider(LocalConfiguration provides darkConfig) {
                        SearchOverlay(
                            query = queryDark,
                            onQueryChange = { queryDark = it },
                            items = searchRes.items,
                            parsedGpsMatch = null,
                            baseDestination = whistler.baseDestination,
                            gradingSystem = whistler.manifest.grading_system,
                            overlay = GraphOverlay(),
                            onSelectDestination = {},
                            onPickPinOnMap = {},
                            onDismiss = {},
                            backHandlerEnabled = false,
                            availablePoiFilters = filters,
                            selectedPoiFilter = filterDark,
                            onSelectPoiFilter = { filterDark = it },
                            sectionTotals = searchRes.totals
                        )
                    }
                }
            }

            waitForText(scenario, "Restrooms", timeoutMs = 8_000L)
            waitForText(scenario, "$expectedRestroomTotal", timeoutMs = 6_000L)
            waitForText(scenario, "Chic Pea", timeoutMs = 6_000L)
            waitForTextMatching(scenario, timeoutMs = 6_000L) { it.startsWith("Standalone · ") }
            val visibleTexts = readLiveSemantics(scenario).flatMap { it.texts }
            assertFalse("Restrooms filter must exclude colocated child 'The Wizard Grill'", "The Wizard Grill" in visibleTexts)
            assertFalse("Restrooms filter must NOT duplicate 'Restrooms · near Chic Pea'", "Restrooms · near Chic Pea" in visibleTexts)
            inst.waitForIdleSync()
            Thread.sleep(350L)
            captureW18Png("w18_search_restrooms_dark.png")
        }
    }

    @Test
    fun verifySearchOverlayBackDismissRestoresStatusBarAppearance() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val whistlerOrigin = GeoPoint(50.087158, -122.928511)
        val filters = DestinationSearch.availablePoiFilters(whistler)
        var showSearch by mutableStateOf(true)

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { act ->
                // Simulate Night / dark map appearance prior to opening SearchOverlay
                WindowCompat.getInsetsController(act.window, act.window.decorView).apply {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
                act.setContent {
                    val lightConfig = Configuration(LocalConfiguration.current).apply {
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_NO
                    }
                    if (showSearch) {
                        val searchRes = DestinationSearch.searchWithTotals(
                            graph = whistler,
                            query = "",
                            overlay = GraphOverlay(),
                            poiFilter = null,
                            originPoint = whistlerOrigin,
                            unitSystem = UnitSystem.METRIC,
                            limit = 40
                        )
                        CompositionLocalProvider(LocalConfiguration provides lightConfig) {
                            SearchOverlay(
                                query = "",
                                onQueryChange = {},
                                items = searchRes.items,
                                parsedGpsMatch = null,
                                baseDestination = whistler.baseDestination,
                                gradingSystem = whistler.manifest.grading_system,
                                overlay = GraphOverlay(),
                                onSelectDestination = {},
                                onPickPinOnMap = {},
                                onDismiss = { showSearch = false },
                                backHandlerEnabled = true,
                                availablePoiFilters = filters,
                                selectedPoiFilter = null,
                                onSelectPoiFilter = {},
                                sectionTotals = searchRes.totals,
                                isVisible = showSearch
                            )
                        }
                    }
                }
            }

            waitForText(scenario, "Back to Base / Car", timeoutMs = 8_000L)
            inst.waitForIdleSync()
            Thread.sleep(150L)

            var lightStatusWhileOpen = false
            var lightNavWhileOpen = false
            scenario.onActivity { act ->
                val controller = WindowCompat.getInsetsController(act.window, act.window.decorView)
                lightStatusWhileOpen = controller.isAppearanceLightStatusBars
                lightNavWhileOpen = controller.isAppearanceLightNavigationBars
            }
            assertTrue("Light SearchOverlay must set isAppearanceLightStatusBars=true while visible", lightStatusWhileOpen)
            assertTrue("Light SearchOverlay must set isAppearanceLightNavigationBars=true while visible", lightNavWhileOpen)

            // Trigger Android Back dismissal through SearchOverlay's BackHandler
            scenario.onActivity { act ->
                act.onBackPressedDispatcher.onBackPressed()
            }
            val deadline = System.currentTimeMillis() + 6_000L
            while (showSearch && System.currentTimeMillis() < deadline) {
                Thread.sleep(50L)
            }
            assertFalse("Back press must dismiss SearchOverlay", showSearch)
            inst.waitForIdleSync()
            Thread.sleep(150L)

            var lightStatusAfterClose = true
            var lightNavAfterClose = true
            scenario.onActivity { act ->
                val controller = WindowCompat.getInsetsController(act.window, act.window.decorView)
                lightStatusAfterClose = controller.isAppearanceLightStatusBars
                lightNavAfterClose = controller.isAppearanceLightNavigationBars
            }
            assertFalse("Dismissing SearchOverlay must restore prior isAppearanceLightStatusBars=false", lightStatusAfterClose)
            assertFalse("Dismissing SearchOverlay must restore prior isAppearanceLightNavigationBars=false", lightNavAfterClose)
        }
    }

    @Test
    fun verifySelectedFeatureCardLodgeRunChipsAndPinDemAt360dp13x() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val targetCtx = inst.targetContext
        val dm = targetCtx.resources.displayMetrics

        // 1. SelectedFeatureCard on Whistler Daylodge + Gladed/Moguls/Lit Run + Standalone Patrol
        val daylodge = whistler.pois.first { it.name == "Daylodge" }
        val arthursChoice = MapTapTarget.Edge(
            logicalEntityId = "piste:89846012",
            name = "Arthur's Choice",
            difficulty = RawDifficulty.BLACK,
            isLift = false,
            lat = 50.10,
            lon = -122.90,
            isMogul = true,
            isGladed = true,
            isLit = true
        )
        val patrolPoi = SkiPoi(
            poiId = 999L,
            name = "Summit Ski Patrol",
            category = "patrol",
            lat = 50.09,
            lon = -122.91,
            anchorNodeId = 1L,
            hasToilets = true
        )

        var activeCardTarget by mutableStateOf<MapTapTarget>(arthursChoice)
        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { act ->
                WindowCompat.getInsetsController(act.window, act.window.decorView)
                    .isAppearanceLightStatusBars = true
                act.setContent {
                    MalamuteTheme(forceNightMode = false) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp, vertical = 24.dp),
                            contentAlignment = Alignment.BottomCenter
                        ) {
                            SelectedFeatureCard(
                                tapTarget = activeCardTarget,
                                gradingSystem = GradingSystem.NA,
                                overlay = GraphOverlay(),
                                isNight = false,
                                unitSystem = UnitSystem.METRIC,
                                onAvoid = { _, _, _, _ -> },
                                onAllow = {},
                                onRoute = {},
                                onDismiss = {},
                                graph = whistler
                            )
                        }
                    }
                }
            }

            // Run attribute chips: Gladed, Moguls, Lit
            waitForText(scenario, "Arthur's Choice", timeoutMs = 6_000L)
            waitForText(scenario, "Gladed", timeoutMs = 4_000L)
            waitForText(scenario, "Moguls", timeoutMs = 4_000L)
            waitForText(scenario, "Lit", timeoutMs = 4_000L)

            // Switch to standalone Patrol POI with hasToilets -> "Restrooms" semantic capability chip
            inst.runOnMainSync {
                activeCardTarget = MapTapTarget.Poi(patrolPoi, 2150.0, patrolPoi.lat, patrolPoi.lon)
            }
            waitForText(scenario, "Summit Ski Patrol", timeoutMs = 6_000L)
            waitForText(scenario, "Restrooms", timeoutMs = 4_000L)

            // Unnamed colocated POI omits leading category label ("inside Daylodge", never "Restrooms · inside Daylodge")
            val colocatedToilets = SkiPoi(
                poiId = 998L,
                name = "Toilets",
                category = "toilets",
                lat = daylodge.lat,
                lon = daylodge.lon,
                anchorNodeId = daylodge.anchorNodeId,
                isNamed = false,
                hasToilets = true,
                parentPoiId = daylodge.poiId
            )
            inst.runOnMainSync {
                activeCardTarget = MapTapTarget.Poi(colocatedToilets, daylodge.eleM, colocatedToilets.lat, colocatedToilets.lon)
            }
            val colocatedSub = waitForTextMatching(scenario, timeoutMs = 4_000L) { it.contains("inside Daylodge") }
            assertFalse(
                "Unnamed colocated POI subtitle must omit leading category label: ${colocatedSub.texts}",
                colocatedSub.texts.any { it.startsWith("Restrooms · inside") }
            )

            // Switch to Whistler Daylodge -> semantic capability chips + "Inside: ..." hosted venues
            inst.runOnMainSync {
                activeCardTarget = MapTapTarget.Poi(daylodge, daylodge.eleM, daylodge.lat, daylodge.lon)
            }
            waitForText(scenario, "Daylodge", timeoutMs = 6_000L)
            waitForText(scenario, "Restrooms", timeoutMs = 4_000L)
            waitForText(scenario, "Dining", timeoutMs = 4_000L)
            waitForText(scenario, "Info", timeoutMs = 4_000L)
            waitForTextMatching(scenario, timeoutMs = 4_000L) { it.startsWith("Inside:") && it.contains("The Wizard Grill") }
            inst.waitForIdleSync()
            Thread.sleep(300L)
            captureW18Png("w18_card_lodge_light.png")
        }

        // 2. Pin DEM Readout at 360dp width & 1.3x fontScale (real Mammoth terrain_dem.mbtiles sample!)
        val mainLodge = mammoth.pois.first { it.name == "Main Lodge" }
        val realDemSample: DemSample = TerrainDemSampler(mammothDemFile).sampleBlocking(mainLodge.lat, mainLodge.lon)
            ?: error("Expected real DEM sample at Mammoth Main Lodge")
        val expectedElevText = UnitFormatter.formatElevation(realDemSample.elevationM, UnitSystem.IMPERIAL)
        val expectedSlopeText = "${realDemSample.slopeDeg.roundToInt()}° · ${realDemSample.slopePct.roundToInt()}%"
        val expectedAspectText = if (realDemSample.aspectLabel == "Flat") {
            "Flat"
        } else {
            val roundedDeg = ((realDemSample.aspectDeg.roundToInt() % 360) + 360) % 360
            "${realDemSample.aspectLabel} · ${roundedDeg}°"
        }
        assertFalse("Aspect must never format as (360°)", expectedAspectText.contains("360°"))

        for (fontScale in listOf(1.0f, 1.3f)) {
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { act ->
                    WindowCompat.getInsetsController(act.window, act.window.decorView)
                        .isAppearanceLightStatusBars = true
                    act.setContent {
                        val baseDensity = LocalDensity.current
                        CompositionLocalProvider(
                            LocalDensity provides Density(baseDensity.density, fontScale = fontScale)
                        ) {
                            MalamuteTheme(forceNightMode = false) {
                                Box(
                                    modifier = Modifier
                                        .width(360.dp)
                                        .fillMaxSize()
                                        .padding(horizontal = 12.dp, vertical = 24.dp),
                                    contentAlignment = Alignment.BottomCenter
                                ) {
                                    SelectedFeatureCard(
                                        tapTarget = MapTapTarget.Pin(mainLodge.lat, mainLodge.lon),
                                        gradingSystem = GradingSystem.NA,
                                        overlay = GraphOverlay(),
                                        isNight = false,
                                        unitSystem = UnitSystem.IMPERIAL,
                                        onAvoid = { _, _, _, _ -> },
                                        onAllow = {},
                                        onRoute = {},
                                        onDismiss = {},
                                        graph = mammoth,
                                        pinDemSample = realDemSample
                                    )
                                }
                            }
                        }
                    }
                }

                waitForText(scenario, "Pinned Location", timeoutMs = 6_000L)
                waitForText(scenario, "ELEV", timeoutMs = 4_000L)
                waitForText(scenario, "SLOPE", timeoutMs = 4_000L)
                waitForText(scenario, "ASPECT", timeoutMs = 4_000L)
                waitForText(scenario, expectedElevText, timeoutMs = 4_000L)
                waitForText(scenario, expectedSlopeText, timeoutMs = 4_000L)
                waitForText(scenario, expectedAspectText, timeoutMs = 4_000L)

                var containerLeftPx = 0
                scenario.onActivity { act ->
                    val content = act.window.decorView.findViewById<ViewGroup>(android.R.id.content)
                    val loc = IntArray(2)
                    content.getLocationOnScreen(loc)
                    containerLeftPx = loc[0]
                }
                val maxRightPx = containerLeftPx + (360f * dm.density).toInt() + 2
                for (txt in listOf("ELEV", "SLOPE", "ASPECT", expectedElevText, expectedSlopeText, expectedAspectText)) {
                    val b = waitForTextBounds(scenario, txt)
                    assertTrue("[$fontScale] '$txt' bounds $b clipped left past $containerLeftPx", b.left >= containerLeftPx - 2)
                    assertTrue("[$fontScale] '$txt' bounds $b clipped right past 360dp ($maxRightPx)", b.right <= maxRightPx)
                    assertTrue("[$fontScale] '$txt' collapsed height: $b", b.height() > 0)
                }
                if (fontScale == 1.3f) {
                    val elevBounds = waitForTextBounds(scenario, "ELEV")
                    val aspectBounds = waitForTextBounds(scenario, "ASPECT")
                    val slopeBounds = waitForTextBounds(scenario, "SLOPE")
                    assertTrue(
                        "At 1.3x font scale on 360dp, ASPECT ($aspectBounds) must sit side-by-side on Row 1 to the right of ELEV ($elevBounds)",
                        aspectBounds.left >= elevBounds.right
                    )
                    assertTrue(
                        "At 1.3x font scale on 360dp, SLOPE ($slopeBounds) must sit on Row 2 below ELEV ($elevBounds)",
                        slopeBounds.top > elevBounds.bottom
                    )
                    inst.waitForIdleSync()
                    Thread.sleep(300L)
                    captureW18Png("w18_card_pin_dem_13x.png")
                }
            }
        }

        // 3. Render a 359.7° DemSample through SelectedFeatureCard verifying "N · 0°" (never "360°")
        val wrapSample = DemSample(
            elevationM = 2713.0,
            slopeDeg = 22.4,
            slopePct = 41.2,
            aspectDeg = 359.7,
            aspectLabel = "N"
        )
        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { act ->
                WindowCompat.getInsetsController(act.window, act.window.decorView)
                    .isAppearanceLightStatusBars = true
                act.setContent {
                    MalamuteTheme(forceNightMode = false) {
                        Box(
                            modifier = Modifier
                                .width(360.dp)
                                .fillMaxSize()
                                .padding(horizontal = 12.dp, vertical = 24.dp),
                            contentAlignment = Alignment.BottomCenter
                        ) {
                            SelectedFeatureCard(
                                tapTarget = MapTapTarget.Pin(mainLodge.lat, mainLodge.lon),
                                gradingSystem = GradingSystem.NA,
                                overlay = GraphOverlay(),
                                isNight = false,
                                unitSystem = UnitSystem.METRIC,
                                onAvoid = { _, _, _, _ -> },
                                onAllow = {},
                                onRoute = {},
                                onDismiss = {},
                                graph = mammoth,
                                pinDemSample = wrapSample
                            )
                        }
                    }
                }
            }

            waitForText(scenario, "N · 0°", timeoutMs = 6_000L)
            val texts = readLiveSemantics(scenario).flatMap { it.texts }
            assertFalse("359.7° aspect must wrap to 'N · 0°' and never show '360°': $texts", texts.any { it.contains("360°") })
        }
    }

    private fun captureW18Png(fileName: String) {
        val inst = InstrumentationRegistry.getInstrumentation()
        inst.waitForIdleSync()
        val bitmap = inst.uiAutomation.takeScreenshot()
        assertNotNull("takeScreenshot returned null for $fileName", bitmap)
        val outFile = File(w18Dir, fileName)
        FileOutputStream(outFile).use { fos ->
            assertTrue(bitmap!!.compress(Bitmap.CompressFormat.PNG, 100, fos))
        }
        additionalOutputDir?.let { utpDir ->
            runCatching { outFile.copyTo(File(utpDir, fileName), overwrite = true) }
        }
        bitmap?.recycle()
        assertTrue("Screenshot $fileName missing or too small", outFile.isFile && outFile.length() > 20_000L)
    }

    private fun locateMapViewAndMap(scenario: ActivityScenario<DebugMapTestActivity>): Pair<MapView, MapLibreMap> {
        val inst = InstrumentationRegistry.getInstrumentation()
        var mv: MapView? = null
        val deadline = System.currentTimeMillis() + 8_000L
        while (mv == null && System.currentTimeMillis() < deadline) {
            scenario.onActivity { mv = findMapView(it.window.decorView) }
            if (mv == null) Thread.sleep(100L)
        }
        val mapView = mv!!
        val latch = CountDownLatch(1)
        var mapRef: MapLibreMap? = null
        inst.runOnMainSync {
            mapView.getMapAsync { m ->
                mapRef = m
                latch.countDown()
            }
        }
        assertTrue(latch.await(10, TimeUnit.SECONDS))
        return mapView to mapRef!!
    }

    private fun waitForMapSettled(
        scenario: ActivityScenario<DebugMapTestActivity>,
        waitForNetworkTiles: Boolean,
        minTileWaitMs: Long = 1_500L,
        maxTileWaitMs: Long = 6_000L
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
            val tileListener = MapView.OnTileActionListener { op, _, _, _, _, _, _ ->
                if (op == TileOperation.LoadFromNetwork || op == TileOperation.LoadFromCache) {
                    lastTileLoadMs.set(System.currentTimeMillis())
                }
            }
            inst.runOnMainSync {
                mv.addOnTileActionListener(tileListener)
                map.triggerRepaint()
            }
            try {
                while (true) {
                    val now = System.currentTimeMillis()
                    if (now - startMs >= maxTileWaitMs) break
                    if (now - startMs >= minTileWaitMs && now - lastTileLoadMs.get() >= 1_000L) break
                    Thread.sleep(150L)
                }
            } finally {
                inst.runOnMainSync { mv.removeOnTileActionListener(tileListener) }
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
        val boundsInScreen: Rect,
        val role: Role? = null,
        val toggleableState: ToggleableState? = null
    )

    private fun readRawSemanticsNodes(scenario: ActivityScenario<DebugMapTestActivity>): List<LiveSemanticsItem> {
        val out = ArrayList<LiveSemanticsItem>()
        scenario.onActivity { activity ->
            val decor = activity.window.decorView
            val winLoc = IntArray(2)
            decor.getLocationOnScreen(winLoc)
            val contentView = decor.findViewById<ViewGroup>(android.R.id.content) ?: return@onActivity
            val composeRoot = findRootForTest(contentView) ?: return@onActivity
            val nodes = composeRoot.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
            for (node in nodes) {
                val texts = node.config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()
                val descs = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                val role = node.config.getOrNull(SemanticsProperties.Role)
                val tog = node.config.getOrNull(SemanticsProperties.ToggleableState)
                if (texts.isEmpty() && descs.isEmpty() && role == null && tog == null) continue
                val b = node.boundsInWindow
                out += LiveSemanticsItem(
                    texts = texts,
                    contentDescriptions = descs,
                    boundsInScreen = Rect(b.left.toInt() + winLoc[0], b.top.toInt() + winLoc[1], b.right.toInt() + winLoc[0], b.bottom.toInt() + winLoc[1]),
                    role = role,
                    toggleableState = tog
                )
            }
        }
        return out
    }

    private fun clickNodeCenter(scenario: ActivityScenario<DebugMapTestActivity>, bounds: Rect) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val downTime = SystemClock.uptimeMillis()
        val x = bounds.exactCenterX()
        val y = bounds.exactCenterY()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(downTime, downTime + 40L, MotionEvent.ACTION_UP, x, y, 0)
        inst.sendPointerSync(down)
        inst.sendPointerSync(up)
        down.recycle()
        up.recycle()
        inst.waitForIdleSync()
    }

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
                out += LiveSemanticsItem(
                    texts,
                    descs,
                    Rect(b.left.toInt() + winLoc[0], b.top.toInt() + winLoc[1], b.right.toInt() + winLoc[0], b.bottom.toInt() + winLoc[1])
                )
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
            val match = readLiveSemantics(scenario).firstOrNull { it.texts.any(predicate) }
            if (match != null) return match
            Thread.sleep(100L)
        }
        val visible = readLiveSemantics(scenario).flatMap { it.texts }
        error("Timed out waiting for text matching predicate (visible=$visible)")
    }

    private fun waitForText(
        scenario: ActivityScenario<DebugMapTestActivity>,
        targetText: String,
        timeoutMs: Long = 10_000L
    ): LiveSemanticsItem = waitForTextMatching(scenario, timeoutMs) { it == targetText }

    private fun waitForTextBounds(
        scenario: ActivityScenario<DebugMapTestActivity>,
        targetText: String,
        timeoutMs: Long = 10_000L
    ): Rect = waitForText(scenario, targetText, timeoutMs).boundsInScreen
}
