package com.malamute.ski

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.view.ViewGroup
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.graph.EdgeKind
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.map.LAYER_WORLD_BOUNDARY
import com.malamute.ski.map.LAYER_WORLD_HILLSHADE
import com.malamute.ski.map.LAYER_WORLD_LANDCOVER
import com.malamute.ski.map.LAYER_WORLD_LANDUSE
import com.malamute.ski.map.LAYER_WORLD_PARK
import com.malamute.ski.map.LAYER_WORLD_PEAK_LABELS
import com.malamute.ski.map.LAYER_WORLD_PLACE_LABELS
import com.malamute.ski.map.LAYER_WORLD_RESORT_MASK
import com.malamute.ski.map.LAYER_WORLD_ROADS
import com.malamute.ski.map.LAYER_WORLD_ROADS_CASING
import com.malamute.ski.map.LAYER_WORLD_ROAD_LABELS
import com.malamute.ski.map.LAYER_WORLD_WATER
import com.malamute.ski.map.LAYER_WORLD_WATERWAY
import com.malamute.ski.map.LAYER_WORLD_WATER_LABELS
import com.malamute.ski.map.MapCameraMode
import com.malamute.ski.map.MapLightingMode
import com.malamute.ski.map.SRC_WORLD_DEM
import com.malamute.ski.map.SRC_WORLD_RESORT_MASK
import com.malamute.ski.map.SRC_WORLD_VECTOR
import com.malamute.ski.map.SkiMapView
import com.malamute.ski.map.WORLD_ALL_LAYER_IDS
import com.malamute.ski.map.WORLD_ALL_SOURCE_IDS
import com.malamute.ski.map.drawDifficultyCircleSprite
import com.malamute.ski.map.drawLodgeMarkerBitmap
import com.malamute.ski.map.drawNaBlackDiamondSprite
import com.malamute.ski.map.drawNaBlueSquareSprite
import com.malamute.ski.map.drawNaDoubleBlackSprite
import com.malamute.ski.map.drawParkOvalSprite
import com.malamute.ski.map.drawPeakTriangleBitmap
import com.malamute.ski.map.emptyPackStyleJson
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.routing.DestinationSearch
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RouteDestination
import com.malamute.ski.routing.RouteOrigin
import com.malamute.ski.routing.RouteStepBuilder
import com.malamute.ski.routing.SkiRoute
import com.malamute.ski.routing.SkiRouter
import com.malamute.ski.routing.StepKind
import com.malamute.ski.settings.MalamutePreferencesStore
import com.malamute.ski.settings.MalamuteSettings
import com.malamute.ski.settings.RoutePreviewMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.tile.TileOperation
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class SkiMapRenderTest {

    @Test
    fun offlineMbtilesAndTerrariumHillshadeRenderWithPixelDiffs() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val packDir = PackExtractor.packDirectory(context.filesDir, "fixture-resort", "m1-test")
        if (packDir.exists()) packDir.deleteRecursively()
        packDir.mkdirs()

        FixtureMbtilesBuilder.buildVectorMbtiles(File(packDir, "vector.mbtiles"))
        FixtureMbtilesBuilder.buildDemMbtiles(File(packDir, "terrain_dem.mbtiles"))
        val extracted = PackExtractor.finalizeStyles(context, "fixture-resort", "m1-test", packDir)
        val aerialTemplate = context.assets.open("styles/style_aerial.json").bufferedReader().use { it.readText() }
        val aerialStyleFile = File(packDir, "style_aerial.json").apply {
            writeText(PackExtractor.renderStyleTemplate(aerialTemplate, packDir))
        }

        var styleUri by mutableStateOf(android.net.Uri.fromFile(extracted.daylightStyleFile).toString())
        var lightingMode by mutableStateOf(MapLightingMode.DAYLIGHT)
        var isNight by mutableStateOf(false)
        var cameraMode by mutableStateOf(MapCameraMode.FOLLOW_NORTH_UP)
        var zoom by mutableDoubleStateOf(13.0)
        var courseBearing by mutableDoubleStateOf(0.0)
        var hillshadeVisible by mutableStateOf(true)
        var mapViewRef: MapView? = null
        var mapRef: MapLibreMap? = null
        val mapReadyLatch = CountDownLatch(1)
        val failRef = AtomicReference<String?>(null)

        try {
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        SkiMapView(
                            styleUri = styleUri,
                            cameraMode = cameraMode,
                            center = LatLng(FixtureMbtilesBuilder.CENTER_LAT, FixtureMbtilesBuilder.CENTER_LON),
                            zoom = zoom,
                            courseBearing = courseBearing,
                            hillshadeVisible = hillshadeVisible,
                            isNight = isNight,
                            lightingMode = lightingMode,
                            onMapReady = { mv, map ->
                                mv.addOnDidFailLoadingMapListener { err -> failRef.compareAndSet(null, err) }
                                mapViewRef = mv
                                mapRef = map
                                mapReadyLatch.countDown()
                            }
                        )
                    }
                }

            assertTrue("Timed out waiting for MapLibreMap", mapReadyLatch.await(15, TimeUnit.SECONDS))
            val mv = mapViewRef!!
            val map = mapRef!!
            waitForStyleLoaded(map)
            waitForMapRender(mv, map)
            assertNull("MapLibre failed loading map: ${failRef.get()}", failRef.get())

            // 1. Daylight + Hillshade ON + North-Up at z13
            val bmpDayHillshade = captureSnapshot(map)
            val variance = computeLuminanceVariance(bmpDayHillshade)
            assertTrue("Expected non-blank pixel variance on daylight map (variance=$variance)", variance > 1.0)
            assertEquals(0.0, getCameraTilt(map), 0.01)

            // 1b. Verify all 42 cartography layers, 42 sprite/pattern bitmaps, and Wave 2/5/18 overlay z-ordering load cleanly
            val expectedBaseLayers = listOf(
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
            assertEquals(42, expectedBaseLayers.size)
            val expectedSprites = listOf(
                "diff-na-green",
                "diff-na-blue",
                "diff-na-black",
                "diff-na-double-black",
                "diff-na-park",
                "diff-eu-green",
                "diff-eu-blue",
                "diff-eu-red",
                "diff-eu-black",
                "diff-eu-park",
                "lift-uphill-chevron",
                "peak-triangle",
                "lodge-marker",
                "lifts-arrows-aerial",
                "peak-triangle-aerial",
                "lodge-marker-aerial",
                "poi-lodge",
                "poi-patrol",
                "poi-first-aid",
                "poi-shelter",
                "poi-restaurant",
                "poi-cafe",
                "poi-bar",
                "poi-ticket",
                "poi-rental",
                "poi-ski-school",
                "poi-shuttle",
                "poi-viewpoint",
                "poi-parking",
                "poi-information",
                "poi-toilets",
                "run-attr-glade",
                "run-attr-mogul",
                "run-attr-lit",
                "pattern-glade",
                "pattern-mogul",
                "closed-pill-badge",
                "avoided-pill-badge",
                "route-chevron",
                "dest-pin",
                "origin-puck",
                "origin-puck-dir"
            )
            assertEquals(42, expectedSprites.size)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val style = map.style!!
                val layerIds = style.layers.map { it.id }
                val baseIndices = expectedBaseLayers.map { id ->
                    val idx = layerIds.indexOf(id)
                    assertTrue("Missing base cartography layer '$id' in $layerIds", idx >= 0)
                    idx
                }
                assertEquals("Base cartography layer order mismatch", baseIndices.sorted(), baseIndices)
                for (spriteId in expectedSprites) {
                    assertTrue("Missing sprite image '$spriteId'", style.getImage(spriteId) != null)
                }
                val altCasingIdx = layerIds.indexOf("alt-routes-casing")
                val altLineIdx = layerIds.indexOf("alt-routes-line")
                val activeWashIdx = layerIds.indexOf("active-route-wash")
                val activeCollarIdx = layerIds.indexOf("active-route-collar")
                val activeCasingIdx = layerIds.indexOf("active-route-casing")
                val activeCoreIdx = layerIds.indexOf("active-route-core")
                val activeDoubleBlackIdx = layerIds.indexOf("active-route-double-black-dash")
                val activeLiftCasingIdx = layerIds.indexOf("active-route-lift-casing")
                val activeLiftCoreIdx = layerIds.indexOf("active-route-lift-core")
                val activeChevronsIdx = layerIds.indexOf("active-route-chevrons")
                val activeLabelsIdx = layerIds.indexOf("active-route-labels")
                val bowlsLabelsIdx = layerIds.indexOf("bowls-labels")
                val poisLabelsIdx = layerIds.indexOf("pois-labels")
                val peaksLabelsIdx = layerIds.indexOf("peaks-labels")

                assertTrue("alt-routes-casing must sit above lifts", altCasingIdx > layerIds.indexOf("lifts"))
                assertTrue("alt-routes-casing must sit below alt-routes-line", altCasingIdx < altLineIdx)
                assertTrue("alt-routes-line must sit below active-route-wash", altLineIdx < activeWashIdx)
                assertTrue("active-route-wash must sit below active-route-collar", activeWashIdx < activeCollarIdx)
                assertTrue("active-route-collar must sit below active-route-casing", activeCollarIdx < activeCasingIdx)
                assertTrue("active-route-casing must sit below active-route-core", activeCasingIdx < activeCoreIdx)
                assertTrue("active-route-core must sit below active-route-double-black-dash", activeCoreIdx < activeDoubleBlackIdx)
                assertTrue("active-route-double-black-dash must sit below active-route-lift-casing", activeDoubleBlackIdx < activeLiftCasingIdx)
                assertTrue("active-route-lift-casing must sit below active-route-lift-core", activeLiftCasingIdx < activeLiftCoreIdx)
                assertTrue("active-route-lift-core must sit below active-route-chevrons", activeLiftCoreIdx < activeChevronsIdx)
                assertTrue("active-route-chevrons must sit below bowls-labels", activeChevronsIdx < bowlsLabelsIdx)
                assertTrue(
                    "active-route-core must sit below bowls-labels",
                    activeCoreIdx < bowlsLabelsIdx
                )
                assertTrue(
                    "active-route-core must sit below runs-badges",
                    activeCoreIdx < layerIds.indexOf("runs-badges")
                )
                assertTrue(
                    "active-route-core must sit below runs-labels",
                    activeCoreIdx < layerIds.indexOf("runs-labels")
                )
                assertTrue(
                    "active-route-core must sit below lifts-labels",
                    activeCoreIdx < layerIds.indexOf("lifts-labels")
                )
                assertTrue(
                    "active-route-lift-core must sit below lifts-labels",
                    activeLiftCoreIdx < layerIds.indexOf("lifts-labels")
                )
                assertTrue(
                    "active-route-labels must sit strictly above pois-labels ($poisLabelsIdx) and below peaks-labels ($peaksLabelsIdx)",
                    activeLabelsIdx > poisLabelsIdx && activeLabelsIdx < peaksLabelsIdx
                )
                assertTrue(
                    "closed-edges-badge must sit above peaks-labels",
                    layerIds.indexOf("closed-edges-badge") > peaksLabelsIdx
                )
                assertTrue(
                    "avoided-edges-badge must sit above peaks-labels",
                    layerIds.indexOf("avoided-edges-badge") > peaksLabelsIdx
                )
                assertTrue(
                    "route-pins-layer must sit above peaks-labels",
                    layerIds.indexOf("route-pins-layer") > peaksLabelsIdx
                )
                assertTrue(
                    "route-origin-dir-layer must sit above peaks-labels",
                    layerIds.indexOf("route-origin-dir-layer") > peaksLabelsIdx
                )
            }
            val bmpWithLabels = captureSnapshot(map)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val style = map.style!!
                for (lid in listOf("contours-labels", "runs-labels", "lifts-labels", "pois-labels")) {
                    style.getLayer(lid)?.setProperties(PropertyFactory.visibility(Property.NONE))
                }
            }
            waitForMapRender(mv, map)
            val bmpNoLabels = captureSnapshot(map)
            val labelsDiff = meanAbsPixelDiff(bmpWithLabels, bmpNoLabels)
            assertTrue("Expected measurable diff from offline SDF map labels (diff=$labelsDiff)", labelsDiff > 0.1)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val style = map.style!!
                for (lid in listOf("contours-labels", "runs-labels", "lifts-labels", "pois-labels")) {
                    style.getLayer(lid)?.setProperties(PropertyFactory.visibility(Property.VISIBLE))
                }
            }
            waitForMapRender(mv, map)

            // 2. Toggle Hillshade OFF -> measurable pixel diff
            hillshadeVisible = false
            waitForMapRender(mv, map)
            val bmpDayNoHillshade = captureSnapshot(map)
            val hillshadeDiff = meanAbsPixelDiff(bmpDayHillshade, bmpDayNoHillshade)
            assertTrue("Expected measurable diff when toggling hillshade (diff=$hillshadeDiff)", hillshadeDiff > 0.3)

            // 3. Toggle Contours OFF -> measurable pixel diff
            hillshadeVisible = true
            waitForMapRender(mv, map)
            val bmpWithContours = captureSnapshot(map)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                map.style?.getLayer("contours")?.setProperties(PropertyFactory.visibility(Property.NONE))
            }
            waitForMapRender(mv, map)
            val bmpNoContours = captureSnapshot(map)
            val contoursDiff = meanAbsPixelDiff(bmpWithContours, bmpNoContours)
            assertTrue("Expected measurable diff when toggling contours (diff=$contoursDiff)", contoursDiff > 0.1)

            // 4. Overview zoom z11.0 (Terrarium z10..z13) -> hillshade toggle still produces diff
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                map.style?.getLayer("contours")?.setProperties(PropertyFactory.visibility(Property.VISIBLE))
            }
            zoom = 11.0
            waitForMapRender(mv, map)
            val bmpZ11Hillshade = captureSnapshot(map)
            hillshadeVisible = false
            waitForMapRender(mv, map)
            val bmpZ11NoHillshade = captureSnapshot(map)
            val z11HillshadeDiff = meanAbsPixelDiff(bmpZ11Hillshade, bmpZ11NoHillshade)
            assertTrue("Expected measurable hillshade diff at z11.0 (diff=$z11HillshadeDiff)", z11HillshadeDiff > 0.3)

            // 5. Flat-Light/Night style -> measurable pixel diff
            hillshadeVisible = true
            zoom = 13.0
            val prevDayStyle = getStyleInstance(map)
            isNight = true
            lightingMode = MapLightingMode.FLAT_LIGHT
            styleUri = android.net.Uri.fromFile(extracted.flatlightStyleFile).toString()
            waitForStyleLoaded(map, previousStyle = prevDayStyle)
            waitForMapRender(mv, map)
            val bmpNight = captureSnapshot(map)
            val lightingDiff = meanAbsPixelDiff(bmpDayHillshade, bmpNight)
            assertTrue("Expected measurable diff between daylight and flatlight (diff=$lightingDiff)", lightingDiff > 10.0)

            // 5b. Verify Night runs-badges & Material Symbols POI sprites render exact Night colors + #0B1017 halo
            val d = context.resources.displayMetrics.density
            val expectedNightHalo = Color.parseColor("#0B1017")
            val nightGreen = drawDifficultyCircleSprite(d, "#31C274", isNight = true)
            assertEquals(Color.parseColor("#31C274"), nightGreen.getPixel(nightGreen.width / 2, nightGreen.height / 2))
            assertEquals(expectedNightHalo, nightGreen.getPixel(nightGreen.width / 2, (nightGreen.height * 0.10f).toInt()))
            val nightBlue = drawNaBlueSquareSprite(d, isNight = true)
            assertEquals(Color.parseColor("#4E9AFF"), nightBlue.getPixel(nightBlue.width / 2, nightBlue.height / 2))
            assertEquals(expectedNightHalo, nightBlue.getPixel(nightBlue.width / 2, (2.0f * d).toInt()))
            val nightRed = drawDifficultyCircleSprite(d, "#F25A5A", isNight = true)
            assertEquals(Color.parseColor("#F25A5A"), nightRed.getPixel(nightRed.width / 2, nightRed.height / 2))
            assertEquals(expectedNightHalo, nightRed.getPixel(nightRed.width / 2, (nightRed.height * 0.10f).toInt()))
            val nightBlack = drawNaBlackDiamondSprite(d, isNight = true)
            assertEquals(Color.parseColor("#C4CEDB"), nightBlack.getPixel(nightBlack.width / 2, nightBlack.height / 2))
            assertEquals(expectedNightHalo, nightBlack.getPixel(nightBlack.width / 2, (nightBlack.height / 2f - nightBlack.height * 0.34f).toInt()))
            val nightDblBlack = drawNaDoubleBlackSprite(d, isNight = true)
            assertEquals(Color.parseColor("#C4CEDB"), nightDblBlack.getPixel((nightDblBlack.width * 0.31f).toInt(), nightDblBlack.height / 2))
            assertEquals(expectedNightHalo, nightDblBlack.getPixel((nightDblBlack.width * 0.31f).toInt(), (nightDblBlack.height / 2f - nightDblBlack.height * 0.33f).toInt()))
            val nightPark = drawParkOvalSprite(d, isNight = true)
            assertEquals(Color.parseColor("#E86A17"), nightPark.getPixel(nightPark.width / 2, nightPark.height / 2))
            assertEquals(expectedNightHalo, nightPark.getPixel(nightPark.width / 2, (2.0f * d).toInt()))
            val nightLodge = drawLodgeMarkerBitmap(d, isNight = true)
            assertEquals(Color.parseColor("#E2E8F0"), nightLodge.getPixel(nightLodge.width / 2, (nightLodge.height * 0.38f).toInt()))
            val nightPeak = drawPeakTriangleBitmap(d, isNight = true)
            assertEquals(Color.parseColor("#CBD5E1"), nightPeak.getPixel(nightPeak.width / 2, (nightPeak.height * 0.55f).toInt()))

            // 6. Toggle FOLLOW_COURSE_UP (bearing 45.0) vs FOLLOW_NORTH_UP (bearing 0.0) with pitch == 0.0
            courseBearing = 45.0
            cameraMode = MapCameraMode.FOLLOW_COURSE_UP
            waitForMapRender(mv, map)
            assertEquals(0.0, getCameraTilt(map), 0.01)
            val bmpCourseUp = captureSnapshot(map)
            val bearingDiff = meanAbsPixelDiff(bmpNight, bmpCourseUp)
            assertTrue("Expected measurable diff between North-Up and Course-Up (diff=$bearingDiff)", bearingDiff > 0.5)

            // 7. Aerial style -> aerial-source & aerial-imagery above background, hillshade NONE, 42 layers + aerial sprites, pixel diff
            val prevNightStyle = getStyleInstance(map)
            cameraMode = MapCameraMode.FOLLOW_NORTH_UP
            courseBearing = 0.0
            isNight = false
            lightingMode = MapLightingMode.AERIAL
            styleUri = android.net.Uri.fromFile(aerialStyleFile).toString()
            waitForStyleLoaded(map, previousStyle = prevNightStyle)
            waitForStyleCondition(map) { style ->
                style.getSource("aerial-source") != null && style.getLayer("aerial-imagery") != null
            }
            waitForMapRender(mv, map)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val style = map.style!!
                val layerIds = style.layers.map { it.id }
                assertTrue("Missing aerial-source", style.getSource("aerial-source") != null)
                assertTrue("Missing aerial-imagery", style.getLayer("aerial-imagery") != null)
                assertTrue(
                    "aerial-imagery must sit above background",
                    layerIds.indexOf("aerial-imagery") > layerIds.indexOf("background")
                )
                assertEquals(
                    "terrain-hillshade must have visibility == NONE in Aerial mode",
                    Property.NONE,
                    style.getLayer("terrain-hillshade")?.visibility?.value
                )
                val aerialBaseIndices = expectedBaseLayers.map { id ->
                    val idx = layerIds.indexOf(id)
                    assertTrue("Missing base cartography layer '$id' in Aerial style", idx >= 0)
                    idx
                }
                assertEquals("Aerial base cartography layer order mismatch", aerialBaseIndices.sorted(), aerialBaseIndices)
                for (spriteId in expectedSprites) {
                    assertTrue("Missing sprite image '$spriteId' in Aerial style", style.getImage(spriteId) != null)
                }
            }
            val bmpAerial = captureSnapshot(map)
            val aerialVsDayDiff = meanAbsPixelDiff(bmpDayHillshade, bmpAerial)
            val aerialVsNightDiff = meanAbsPixelDiff(bmpNight, bmpAerial)
            assertTrue("Expected measurable diff between Aerial and Daylight (diff=$aerialVsDayDiff)", aerialVsDayDiff > 10.0)
            assertTrue("Expected measurable diff between Aerial and Night (diff=$aerialVsNightDiff)", aerialVsNightDiff > 1.0)
            }
        } finally {
            packDir.deleteRecursively()
        }
    }

    @Test
    fun cameraPaddingResetsAcrossExplorePreviewAndCourseUpTransitions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val packDir = PackExtractor.packDirectory(context.filesDir, "fixture-resort", "m2-pad-test")
        if (packDir.exists()) packDir.deleteRecursively()
        packDir.mkdirs()

        FixtureMbtilesBuilder.buildVectorMbtiles(File(packDir, "vector.mbtiles"))
        FixtureMbtilesBuilder.buildDemMbtiles(File(packDir, "terrain_dem.mbtiles"))
        val extracted = PackExtractor.finalizeStyles(context, "fixture-resort", "m2-pad-test", packDir)

        val styleUri = android.net.Uri.fromFile(extracted.daylightStyleFile).toString()
        var cameraMode by mutableStateOf(MapCameraMode.FOLLOW_NORTH_UP)
        var isNavigating by mutableStateOf(false)
        var previewBounds by mutableStateOf<LatLngBounds?>(null)
        var inPlaceBearingTarget by mutableStateOf<Pair<Int, Double>?>(null)
        var mapViewRef: MapView? = null
        var mapRef: MapLibreMap? = null
        val mapReadyLatch = CountDownLatch(1)

        val routePreviewBounds = LatLngBounds.Builder()
            .include(LatLng(FixtureMbtilesBuilder.CENTER_LAT - 0.01, FixtureMbtilesBuilder.CENTER_LON - 0.01))
            .include(LatLng(FixtureMbtilesBuilder.CENTER_LAT + 0.01, FixtureMbtilesBuilder.CENTER_LON + 0.01))
            .build()

        try {
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        SkiMapView(
                            styleUri = styleUri,
                            cameraMode = cameraMode,
                            center = LatLng(FixtureMbtilesBuilder.CENTER_LAT, FixtureMbtilesBuilder.CENTER_LON),
                            zoom = 13.0,
                            courseBearing = 0.0,
                            isNavigating = isNavigating,
                            previewBounds = previewBounds,
                            topOverlayPaddingPx = 240,
                            bottomOverlayPaddingPx = 180,
                            previewTopPaddingPx = 180,
                            previewBottomPaddingPx = 760,
                            inPlaceBearingTarget = inPlaceBearingTarget,
                            onMapReady = { mv, map ->
                                mapViewRef = mv
                                mapRef = map
                                mapReadyLatch.countDown()
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                assertTrue("Timed out waiting for MapLibreMap", mapReadyLatch.await(15, TimeUnit.SECONDS))
                val mv = mapViewRef!!
                val map = mapRef!!
                waitForStyleLoaded(map)
                waitForMapRender(mv, map)

                var viewH = 0
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    viewH = mv.height
                }
                assertTrue("Expected positive MapView height (got $viewH)", viewH > 600)

                // 1. Explore FOLLOW_NORTH_UP -> [0.0, 240.0, 0.0, 180.0]
                waitForCameraCondition(map) { cam ->
                    val pad = cam.padding
                    pad != null &&
                        abs(pad[0] - 0.0) < 0.5 &&
                        abs(pad[1] - 240.0) < 0.5 &&
                        abs(pad[2] - 0.0) < 0.5 &&
                        abs(pad[3] - 180.0) < 0.5
                }

                // 2. Switch to RoutePreview (previewBounds != null) -> applies RoutePreview bounds padding cleanly
                val density = context.resources.displayMetrics.density
                val expectedPreviewLeft = (36f * density).roundToInt().toDouble()
                val expectedPreviewRight = (68f * density).roundToInt().toDouble()
                val expectedPreviewTop = maxOf(180 + (28f * density).roundToInt(), (64f * density).roundToInt()).toDouble()
                val expectedPreviewBottom = maxOf(760 + (24f * density).roundToInt(), (64f * density).roundToInt()).toDouble()
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    previewBounds = routePreviewBounds
                }
                waitForCameraCondition(map) { cam ->
                    val pad = cam.padding
                    pad != null &&
                        abs(pad[0] - expectedPreviewLeft) < 1.5 &&
                        abs(pad[1] - expectedPreviewTop) < 1.5 &&
                        abs(pad[2] - expectedPreviewRight) < 1.5 &&
                        abs(pad[3] - expectedPreviewBottom) < 1.5
                }

                // 3. Clear previewBounds, enter Active Nav FOLLOW_COURSE_UP -> top padding = 240 + round(0.36 * (viewH - 240 - 180))
                val expectedCourseUpTop = 240.0 + (0.36 * (viewH - 240 - 180)).roundToInt().toDouble()
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    previewBounds = null
                    isNavigating = true
                    cameraMode = MapCameraMode.FOLLOW_COURSE_UP
                }
                waitForCameraCondition(map) { cam ->
                    val pad = cam.padding
                    pad != null &&
                        abs(pad[0] - 0.0) < 0.5 &&
                        abs(pad[1] - expectedCourseUpTop) < 1.5 &&
                        abs(pad[2] - 0.0) < 0.5 &&
                        abs(pad[3] - 180.0) < 0.5
                }

                // 4. Trigger inPlaceBearingTarget (1 to 90.0) -> bearing changes to 90.0 while preserving padding
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    inPlaceBearingTarget = 1 to 90.0
                }
                waitForCameraCondition(map) { cam ->
                    val pad = cam.padding
                    abs(cam.bearing - 90.0) < 0.5 &&
                        pad != null &&
                        abs(pad[0] - 0.0) < 0.5 &&
                        abs(pad[1] - expectedCourseUpTop) < 1.5 &&
                        abs(pad[2] - 0.0) < 0.5 &&
                        abs(pad[3] - 180.0) < 0.5
                }

                // 5. Exit Nav (isNavigating = false, cameraMode = FOLLOW_NORTH_UP) -> resets back to [0.0, 240.0, 0.0, 180.0]
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    inPlaceBearingTarget = null
                    isNavigating = false
                    cameraMode = MapCameraMode.FOLLOW_NORTH_UP
                }
                waitForCameraCondition(map) { cam ->
                    val pad = cam.padding
                    pad != null &&
                        abs(pad[0] - 0.0) < 0.5 &&
                        abs(pad[1] - 240.0) < 0.5 &&
                        abs(pad[2] - 0.0) < 0.5 &&
                        abs(pad[3] - 180.0) < 0.5
                }
            }
        } finally {
            packDir.deleteRecursively()
        }
    }

    @Test
    fun realWhistlerFullMountainPreviewBoundsRendersWithExpandedPadding() {
        val testCtx = InstrumentationRegistry.getInstrumentation().context
        val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
        val packsRoot = File(targetCtx.filesDir, "packs")
        val extracted = testCtx.assets.open("whistler.skipack").use { input ->
            PackExtractor.extractSkipack(targetCtx, input, verifyContentHash = true)
        }
        val whistler = SkiGraphStore.load(extracted.rootDir)
        val adagioStart = whistler.edges.first { it.edgeKind == EdgeKind.RUN && it.name == "Adagio - Lower" }.coords.first()
        val lot3 = whistler.pois.first { it.name == "Lot 3" }
        val route = SkiRouter.route(
            whistler,
            RouteOrigin.SurfacePoint(adagioStart.lat, adagioStart.lon),
            RouteDestination.PoiTarget(lot3),
            RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK)
        ).routes.first()
        val bounds = LatLngBounds.Builder().apply {
            route.geometry.forEach { include(LatLng(it.lat, it.lon)) }
        }.build()

        val styleUri = android.net.Uri.fromFile(extracted.daylightStyleFile).toString()
        val displayH = targetCtx.resources.displayMetrics.heightPixels
        val expandedSheetPadPx = (displayH * 0.54f).roundToInt()
        var mapViewRef: MapView? = null
        var mapRef: MapLibreMap? = null
        val mapReadyLatch = CountDownLatch(1)
        val failRef = AtomicReference<String?>(null)

        try {
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        SkiMapView(
                            styleUri = styleUri,
                            cameraMode = MapCameraMode.FOLLOW_BASE_DOWN,
                            center = LatLng(whistler.manifest.centerLat, whistler.manifest.centerLon),
                            zoom = 13.0,
                            graph = whistler,
                            candidateRoutes = listOf(route),
                            selectedRouteIndex = 0,
                            pinnedLocation = lot3.let { com.malamute.ski.graph.GeoPoint(it.lat, it.lon) },
                            userLocation = adagioStart,
                            previewBounds = bounds,
                            previewTopPaddingPx = 220,
                            previewBottomPaddingPx = expandedSheetPadPx,
                            baseDownBearing = whistler.baseDownBearingDeg,
                            previewBearing = whistler.baseDownBearingDeg,
                            onMapReady = { mv, map ->
                                mv.addOnDidFailLoadingMapListener { err -> failRef.compareAndSet(null, err) }
                                mapViewRef = mv
                                mapRef = map
                                mapReadyLatch.countDown()
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                assertTrue("Timed out waiting for MapLibreMap", mapReadyLatch.await(15, TimeUnit.SECONDS))
                val mv = mapViewRef!!
                val map = mapRef!!
                waitForStyleLoaded(map)
                waitForCameraCondition(map) { cam ->
                    cam.zoom >= 8.5 && cam.padding != null && cam.padding!![3] > 200.0
                }
                waitForMapRender(mv, map)
                assertNull("MapLibre failed loading real Whistler map: ${failRef.get()}", failRef.get())

                val bmp = captureSnapshot(map)
                val variance = computeLuminanceVariance(bmp)
                assertTrue(
                    "Expected full-mountain Whistler RoutePreview map to render terrain/trails (variance=$variance)",
                    variance > 1.0
                )
            }
        } finally {
            packsRoot.deleteRecursively()
        }
    }

    @Test
    fun graphOverlayAvoidedAndLiveClosedRenderWithSourceUpdatesAndPixelDiffs() {
        val testCtx = InstrumentationRegistry.getInstrumentation().context
        val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
        val packsRoot = File(targetCtx.filesDir, "packs")
        if (packsRoot.exists()) packsRoot.deleteRecursively()

        val extracted = testCtx.assets.open("mammoth.skipack").use { input ->
            PackExtractor.extractSkipack(targetCtx, input, verifyContentHash = true)
        }
        val mammoth = SkiGraphStore.load(extracted.rootDir)
        val runCandidates = mammoth.edges
            .filter {
                it.edgeKind == EdgeKind.RUN &&
                    it.lengthM >= 250.0 &&
                    !RouteStepBuilder.isUnnamedEntity(it.name) &&
                    it.coords.size >= 2
            }
            .distinctBy { it.logicalEntityId }
        val targetRun = runCandidates.first()
        val secondRun = runCandidates.first { it.logicalEntityId != targetRun.logicalEntityId }
        val midPt = targetRun.coords[targetRun.coords.size / 2]

        val styleUri = android.net.Uri.fromFile(extracted.daylightStyleFile).toString()
        var overlay by mutableStateOf(GraphOverlay())
        var mapViewRef: MapView? = null
        var mapRef: MapLibreMap? = null
        val mapReadyLatch = CountDownLatch(1)
        val failRef = AtomicReference<String?>(null)

        try {
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        SkiMapView(
                            styleUri = styleUri,
                            cameraMode = MapCameraMode.FOLLOW_NORTH_UP,
                            center = LatLng(midPt.lat, midPt.lon),
                            zoom = 14.5,
                            graph = mammoth,
                            graphOverlay = overlay,
                            onMapReady = { mv, map ->
                                mv.addOnDidFailLoadingMapListener { err -> failRef.compareAndSet(null, err) }
                                mapViewRef = mv
                                mapRef = map
                                mapReadyLatch.countDown()
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                assertTrue("Timed out waiting for MapLibreMap", mapReadyLatch.await(15, TimeUnit.SECONDS))
                val mv = mapViewRef!!
                val map = mapRef!!
                waitForStyleLoaded(map)
                waitForStyleCondition(map) { style ->
                    style.getSourceAs<GeoJsonSource>("avoided-edges-source") != null &&
                        style.getSourceAs<GeoJsonSource>("closed-edges-source") != null
                }
                waitForMapRender(mv, map)
                assertNull("MapLibre failed loading Mammoth map: ${failRef.get()}", failRef.get())

                val bmpBaseline = captureSnapshot(map)

                // 1. Apply session avoided entity -> avoided-edges-source updates and renders pixel diff
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    overlay = GraphOverlay(avoidedEntityIds = setOf(targetRun.logicalEntityId))
                }
                waitForStyleCondition(map) { style ->
                    val avoided = style.getSourceAs<GeoJsonSource>("avoided-edges-source")
                        ?.querySourceFeatures(null).orEmpty()
                    val closed = style.getSourceAs<GeoJsonSource>("closed-edges-source")
                        ?.querySourceFeatures(null).orEmpty()
                    avoided.isNotEmpty() && closed.isEmpty()
                }
                waitForMapRender(mv, map)
                val bmpAvoided = captureSnapshot(map)
                val avoidedDiff = meanAbsPixelDiff(bmpBaseline, bmpAvoided)
                assertTrue(
                    "Expected measurable pixel diff for avoided-edges-source (diff=$avoidedDiff)",
                    avoidedDiff > 0.02
                )

                // 2. Switch same entity to liveClosedEntityIds -> closed-edges-source updates and renders crimson diff
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    overlay = GraphOverlay(liveClosedEntityIds = setOf(targetRun.logicalEntityId))
                }
                waitForStyleCondition(map) { style ->
                    val avoided = style.getSourceAs<GeoJsonSource>("avoided-edges-source")
                        ?.querySourceFeatures(null).orEmpty()
                    val closed = style.getSourceAs<GeoJsonSource>("closed-edges-source")
                        ?.querySourceFeatures(null).orEmpty()
                    avoided.isEmpty() && closed.isNotEmpty()
                }
                waitForMapRender(mv, map)
                val bmpClosed = captureSnapshot(map)
                val closedVsBaseline = meanAbsPixelDiff(bmpBaseline, bmpClosed)
                val closedVsAvoided = meanAbsPixelDiff(bmpAvoided, bmpClosed)
                assertTrue(
                    "Expected measurable pixel diff for closed-edges-source vs baseline (diff=$closedVsBaseline)",
                    closedVsBaseline > 0.02
                )
                assertTrue(
                    "Expected measurable pixel diff between avoided and live-closed overlays (diff=$closedVsAvoided)",
                    closedVsAvoided > 0.02
                )

                // 3. Both avoidedEntityIds and liveClosedEntityIds active simultaneously
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    overlay = GraphOverlay(
                        avoidedEntityIds = setOf(secondRun.logicalEntityId),
                        liveClosedEntityIds = setOf(targetRun.logicalEntityId)
                    )
                }
                waitForStyleCondition(map) { style ->
                    val avoided = style.getSourceAs<GeoJsonSource>("avoided-edges-source")
                        ?.querySourceFeatures(null).orEmpty()
                    val closed = style.getSourceAs<GeoJsonSource>("closed-edges-source")
                        ?.querySourceFeatures(null).orEmpty()
                    avoided.isNotEmpty() && closed.isNotEmpty()
                }
            }
        } finally {
            packsRoot.deleteRecursively()
        }
    }

    @Test
    fun emptyPackColdStartDayAndAerialLoadWithoutMbtilesErrors() {
        var lightingMode by mutableStateOf(MapLightingMode.DAYLIGHT)
        var worldBasemapEnabled by mutableStateOf(true)
        var styleUri by mutableStateOf(emptyPackStyleJson(MapLightingMode.DAYLIGHT))
        var mapViewRef: MapView? = null
        var mapRef: MapLibreMap? = null
        val mapReadyLatch = CountDownLatch(1)
        val failRef = AtomicReference<String?>(null)

        ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    SkiMapView(
                        styleUri = styleUri,
                        cameraMode = MapCameraMode.FOLLOW_NORTH_UP,
                        center = LatLng(37.6308, -119.0326),
                        zoom = 13.0,
                        isNight = lightingMode == MapLightingMode.FLAT_LIGHT,
                        lightingMode = lightingMode,
                        worldBasemapEnabled = worldBasemapEnabled,
                        onMapReady = { mv, map ->
                            mv.addOnDidFailLoadingMapListener { err -> failRef.compareAndSet(null, err) }
                            mapViewRef = mv
                            mapRef = map
                            mapReadyLatch.countDown()
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            assertTrue("Timed out waiting for MapLibreMap", mapReadyLatch.await(15, TimeUnit.SECONDS))
            val mv = mapViewRef!!
            val map = mapRef!!
            waitForStyleLoaded(map)
            waitForStyleCondition(map) { style ->
                WORLD_ALL_SOURCE_IDS.all { style.getSource(it) != null } &&
                    WORLD_ALL_LAYER_IDS.all { style.getLayer(it) != null }
            }
            waitForMapRender(mv, map)
            assertNull("Clean empty-pack Daylight must not fail map load: ${failRef.get()}", failRef.get())

            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val style = map.style!!
                val layerIds = style.layers.map { it.id }
                assertTrue(layerIds.indexOf(LAYER_WORLD_HILLSHADE) > layerIds.indexOf("background"))
                assertTrue(layerIds.indexOf(LAYER_WORLD_ROADS) < layerIds.indexOf(LAYER_WORLD_WATER_LABELS))
                val maskFeatures = style.getSourceAs<GeoJsonSource>(SRC_WORLD_RESORT_MASK)
                    ?.querySourceFeatures(null).orEmpty()
                assertTrue("Empty pack must NOT mask world-hillshade", maskFeatures.isEmpty())
                assertEquals(5.0, map.minZoomLevel, 0.05)
            }

            val prevStyle = getStyleInstance(map)
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                lightingMode = MapLightingMode.AERIAL
                styleUri = emptyPackStyleJson(MapLightingMode.AERIAL)
            }
            waitForStyleLoaded(map, previousStyle = prevStyle)
            waitForStyleCondition(map) { style ->
                style.getSource("aerial-source") != null &&
                    style.getLayer("aerial-imagery") != null &&
                    WORLD_ALL_LAYER_IDS.none { style.getLayer(it) != null } &&
                    WORLD_ALL_SOURCE_IDS.none { style.getSource(it) != null }
            }
            waitForMapRender(mv, map)
            assertNull("Clean empty-pack Aerial must not fail map load: ${failRef.get()}", failRef.get())
        }
    }

    @Test
    fun worldBasemapInjectionOrderMaskingAndRemovalOnRealMammothPack() {
        val testCtx = InstrumentationRegistry.getInstrumentation().context
        val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
        val packsRoot = File(targetCtx.filesDir, "packs")
        if (packsRoot.exists()) packsRoot.deleteRecursively()

        val extracted = testCtx.assets.open("mammoth.skipack").use { input ->
            PackExtractor.extractSkipack(targetCtx, input, verifyContentHash = true)
        }
        val mammoth = SkiGraphStore.load(extracted.rootDir)

        var lightingMode by mutableStateOf(MapLightingMode.DAYLIGHT)
        var worldBasemapEnabled by mutableStateOf(true)
        var styleUri by mutableStateOf(android.net.Uri.fromFile(extracted.daylightStyleFile).toString())
        var mapViewRef: MapView? = null
        var mapRef: MapLibreMap? = null
        val mapReadyLatch = CountDownLatch(1)
        val failRef = AtomicReference<String?>(null)

        try {
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        SkiMapView(
                            styleUri = styleUri,
                            cameraMode = MapCameraMode.FOLLOW_NORTH_UP,
                            center = LatLng(37.635, -118.95),
                            zoom = 10.5,
                            graph = mammoth,
                            isNight = lightingMode == MapLightingMode.FLAT_LIGHT,
                            lightingMode = lightingMode,
                            worldBasemapEnabled = worldBasemapEnabled,
                            onMapReady = { mv, map ->
                                mv.addOnDidFailLoadingMapListener { err -> failRef.compareAndSet(null, err) }
                                mapViewRef = mv
                                mapRef = map
                                mapReadyLatch.countDown()
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                assertTrue("Timed out waiting for MapLibreMap", mapReadyLatch.await(15, TimeUnit.SECONDS))
                val mv = mapViewRef!!
                val map = mapRef!!
                waitForStyleLoaded(map)
                waitForStyleCondition(map) { style ->
                    WORLD_ALL_SOURCE_IDS.all { style.getSource(it) != null } &&
                        WORLD_ALL_LAYER_IDS.all { style.getLayer(it) != null }
                }
                waitForMapRender(mv, map)
                assertNull("Mammoth world basemap must load cleanly: ${failRef.get()}", failRef.get())

                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    val style = map.style!!
                    val ids = style.layers.map { it.id }
                    val expectedUnderlayOrder = listOf(
                        "background",
                        LAYER_WORLD_HILLSHADE,
                        LAYER_WORLD_RESORT_MASK,
                        LAYER_WORLD_LANDCOVER,
                        LAYER_WORLD_PARK,
                        LAYER_WORLD_LANDUSE,
                        LAYER_WORLD_WATER,
                        LAYER_WORLD_WATERWAY,
                        LAYER_WORLD_BOUNDARY,
                        LAYER_WORLD_ROADS_CASING,
                        LAYER_WORLD_ROADS,
                        "glacier-fill",
                        "trees",
                        "terrain-hillshade",
                        "runs-stroke",
                        "lifts"
                    )
                    val underlayIndices = expectedUnderlayOrder.map { lid ->
                        val idx = ids.indexOf(lid)
                        assertTrue("Missing layer '$lid' in $ids", idx >= 0)
                        idx
                    }
                    assertEquals("World underlay layer order mismatch: $ids", underlayIndices.sorted(), underlayIndices)

                    val expectedSymbolOrder = listOf(
                        "active-route-core",
                        LAYER_WORLD_WATER_LABELS,
                        LAYER_WORLD_ROAD_LABELS,
                        LAYER_WORLD_PEAK_LABELS,
                        LAYER_WORLD_PLACE_LABELS,
                        "runs-gladed-icons",
                        "runs-moguls-icons",
                        "runs-lit-icons",
                        "pois-utility-icons",
                        "bowls-labels",
                        "runs-badges",
                        "runs-labels",
                        "lifts-labels",
                        "pois-labels",
                        "peaks-labels"
                    )
                    val symbolIndices = expectedSymbolOrder.map { lid ->
                        val idx = ids.indexOf(lid)
                        assertTrue("Missing symbol layer '$lid' in $ids", idx >= 0)
                        idx
                    }
                    assertEquals("World symbol layer order mismatch: $ids", symbolIndices.sorted(), symbolIndices)

                    val maskFeatures = style.getSourceAs<GeoJsonSource>(SRC_WORLD_RESORT_MASK)
                        ?.querySourceFeatures(null).orEmpty()
                    assertTrue("Active pack with terrain-dem must populate resort mask polygon", maskFeatures.isNotEmpty())
                    val resortMaskLayer = style.getLayerAs<FillLayer>(LAYER_WORLD_RESORT_MASK)!!
                    assertTrue(
                        "Resort DEM mask minZoom (${resortMaskLayer.minZoom}) must be >= 8f",
                        resortMaskLayer.minZoom >= 8f
                    )
                    val boundaryFilter = style.getLayerAs<LineLayer>(LAYER_WORLD_BOUNDARY)?.filter?.toString().orEmpty()
                    assertTrue(
                        "world-boundary must guard admin_level with has('admin_level'): $boundaryFilter",
                        boundaryFilter.contains("has") && boundaryFilter.contains("admin_level")
                    )

                    val roadsFilter = style.getLayerAs<LineLayer>(LAYER_WORLD_ROADS)?.filter?.toString().orEmpty()
                    assertTrue("world-roads must filter vehicular classes", roadsFilter.contains("motorway"))
                    assertTrue("world-roads must filter trunk", roadsFilter.contains("trunk"))
                    assertTrue("world-roads must not include aerialway", !roadsFilter.contains("aerialway"))
                    assertTrue("world-roads must not include piste", !roadsFilter.contains("piste"))

                    val roadLabelFilter = style.getLayerAs<SymbolLayer>(LAYER_WORLD_ROAD_LABELS)?.filter?.toString().orEmpty()
                    assertTrue("world-road-labels must not include rail/aerialway/piste", !roadLabelFilter.contains("rail") && !roadLabelFilter.contains("aerialway") && !roadLabelFilter.contains("piste"))
                    assertEquals(5.0, map.minZoomLevel, 0.05)
                }

                // Switch to Night mode -> world layers stay injected
                val prevDay = getStyleInstance(map)
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    lightingMode = MapLightingMode.FLAT_LIGHT
                    styleUri = android.net.Uri.fromFile(extracted.flatlightStyleFile).toString()
                }
                waitForStyleLoaded(map, previousStyle = prevDay)
                waitForStyleCondition(map) { style ->
                    WORLD_ALL_SOURCE_IDS.all { style.getSource(it) != null } &&
                        WORLD_ALL_LAYER_IDS.all { style.getLayer(it) != null }
                }

                // Toggle worldBasemapEnabled OFF -> removes all world-* layers & sources cleanly and restores minZoom=8.5
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    worldBasemapEnabled = false
                }
                waitForStyleCondition(map) { style ->
                    WORLD_ALL_LAYER_IDS.none { style.getLayer(it) != null } &&
                        WORLD_ALL_SOURCE_IDS.none { style.getSource(it) != null }
                }
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    assertEquals(8.5, map.minZoomLevel, 0.05)
                }
            }
        } finally {
            packsRoot.deleteRecursively()
        }
    }

    @Test
    fun wave13bCartographyR3R0Q3Q1AndL1RenderContract() {
        val testCtx = InstrumentationRegistry.getInstrumentation().context
        val targetCtx = InstrumentationRegistry.getInstrumentation().targetContext
        val packsRoot = File(targetCtx.filesDir, "packs")
        if (packsRoot.exists()) packsRoot.deleteRecursively()

        val extracted = testCtx.assets.open("mammoth.skipack").use { input ->
            PackExtractor.extractSkipack(targetCtx, input, verifyContentHash = true)
        }
        val mammoth = SkiGraphStore.load(extracted.rootDir)
        val route = findRunAndLiftRoute(mammoth)
        val midPt = route.steps.first { it.kind == StepKind.RUN }.geometry.first()

        var lightingMode by mutableStateOf(MapLightingMode.DAYLIGHT)
        var styleUri by mutableStateOf(android.net.Uri.fromFile(extracted.daylightStyleFile).toString())
        var candidateRoutes by mutableStateOf(listOf(route))
        var showDifficultyOnRoute by mutableStateOf(true)
        var dimOffRouteTrails by mutableStateOf(true)
        var activeStepIndex by mutableStateOf<Int?>(0)
        var mapViewRef: MapView? = null
        var mapRef: MapLibreMap? = null
        val mapReadyLatch = CountDownLatch(1)
        val failRef = AtomicReference<String?>(null)

        try {
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        SkiMapView(
                            styleUri = styleUri,
                            cameraMode = MapCameraMode.FOLLOW_NORTH_UP,
                            center = LatLng(midPt.lat, midPt.lon),
                            zoom = 14.2,
                            graph = mammoth,
                            candidateRoutes = candidateRoutes,
                            selectedRouteIndex = 0,
                            userLocation = midPt,
                            isNight = lightingMode == MapLightingMode.FLAT_LIGHT,
                            lightingMode = lightingMode,
                            showDifficultyOnRoute = showDifficultyOnRoute,
                            dimOffRouteTrails = dimOffRouteTrails,
                            activeStepIndex = activeStepIndex,
                            onMapReady = { mv, map ->
                                mv.addOnDidFailLoadingMapListener { err -> failRef.compareAndSet(null, err) }
                                mapViewRef = mv
                                mapRef = map
                                mapReadyLatch.countDown()
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                assertTrue("Timed out waiting for MapLibreMap", mapReadyLatch.await(15, TimeUnit.SECONDS))
                val mv = mapViewRef!!
                val map = mapRef!!
                waitForStyleLoaded(map)
                waitForStyleCondition(map) { style ->
                    val features = style.getSourceAs<GeoJsonSource>("active-route-source")
                        ?.querySourceFeatures(null).orEmpty()
                    features.any { it.getStringProperty("feature_role") == "spine" } &&
                        features.any { it.getStringProperty("feature_role") == "segment" } &&
                        features.any { it.getStringProperty("feature_role") == "route_label_line" }
                }
                waitForMapRender(mv, map)
                assertNull("MapLibre error loading Wave 13B style: ${failRef.get()}", failRef.get())

                // 1. Verify R3 + Q3 + L1 active properties
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    val style = map.style!!
                    assertEquals(Property.VISIBLE, style.getLayer("active-route-wash")?.visibility?.value)
                    assertEquals(Property.VISIBLE, style.getLayer("active-route-collar")?.visibility?.value)
                    assertEquals(Property.NONE, style.getLayer("active-route-casing")?.visibility?.value)
                    assertEquals(Property.NONE, style.getLayer("active-route-lift-casing")?.visibility?.value)
                    assertEquals(Property.VISIBLE, style.getLayer("active-route-double-black-dash")?.visibility?.value)

                    val runsFilter = style.getLayerAs<SymbolLayer>("runs-labels")?.filter?.toString().orEmpty()
                    val liftsFilter = style.getLayerAs<SymbolLayer>("lifts-labels")?.filter?.toString().orEmpty()
                    assertTrue("runs-labels filter must exclude active entity IDs: $runsFilter", runsFilter.contains("in"))
                    assertTrue("lifts-labels filter must exclude active entity IDs: $liftsFilter", liftsFilter.contains("in"))

                    val runsStrokeOp = style.getLayerAs<LineLayer>("runs-stroke")?.lineOpacity?.expression?.toString().orEmpty()
                    assertTrue("Q3 must apply match expression on runs-stroke: $runsStrokeOp", runsStrokeOp.contains("match"))

                    // Never dimmed layers (remain at exact baseline opacity / unset default)
                    assertEquals(0.88f, style.getLayerAs<LineLayer>("cliffs-line")?.lineOpacity?.value ?: -1f, 0.01f)
                    val pinOp = style.getLayerAs<SymbolLayer>("route-pins-layer")?.iconOpacity?.value
                    assertTrue("route-pins-layer must never be dimmed (was $pinOp)", pinOp == null || pinOp == 1.0f)
                }
                val bmpR3Q3 = captureSnapshot(map)

                // 2. Toggle R0 (showDifficultyOnRoute = false) -> measurable diff + R0 layers visible
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    showDifficultyOnRoute = false
                }
                waitForStyleCondition(map) { style ->
                    style.getLayer("active-route-wash")?.visibility?.value == Property.NONE &&
                        style.getLayer("active-route-casing")?.visibility?.value == Property.VISIBLE &&
                        style.getLayer("active-route-lift-casing")?.visibility?.value == Property.VISIBLE
                }
                waitForMapRender(mv, map)
                val bmpR0Q3 = captureSnapshot(map)
                val r3VsR0Diff = meanAbsPixelDiff(bmpR3Q3, bmpR0Q3)
                assertTrue("R3 vs R0 toggle must produce visible map pixel diff (diff=$r3VsR0Diff)", r3VsR0Diff > 0.05)

                // 3. Toggle Q1 (dimOffRouteTrails = false) -> restores 1.0f opacities + measurable pixel diff
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    showDifficultyOnRoute = true
                    dimOffRouteTrails = false
                }
                waitForStyleCondition(map) { style ->
                    style.getLayer("active-route-wash")?.visibility?.value == Property.VISIBLE &&
                        (style.getLayerAs<LineLayer>("runs-stroke")?.lineOpacity?.value ?: -1f) == 1.0f
                }
                waitForMapRender(mv, map)
                val bmpR3Q1 = captureSnapshot(map)
                val q3VsQ1Diff = meanAbsPixelDiff(bmpR3Q3, bmpR3Q1)
                assertTrue("Q3 vs Q1 toggle must produce visible map pixel diff (diff=$q3VsQ1Diff)", q3VsQ1Diff > 0.05)

                // 4. Exit to Explore (candidateRoutes = emptyList()) -> restores base runs-labels/lifts-labels filters & clears sortKey
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    dimOffRouteTrails = true
                    candidateRoutes = emptyList()
                    activeStepIndex = null
                }
                waitForStyleCondition(map) { style ->
                    val runsFilter = style.getLayerAs<SymbolLayer>("runs-labels")?.filter?.toString().orEmpty()
                    !runsFilter.contains("piste:") &&
                        (style.getLayerAs<LineLayer>("runs-stroke")?.lineOpacity?.value ?: -1f) == 1.0f
                }

                // 5. Switch to AERIAL style -> verifies Aerial Alpenglow #E5457B wash & #C4B0BE alt route & #0B1017 casing
                val aerialFile = PackExtractor.resolveAerialStyleFile(targetCtx, extracted)!!
                val prevStyle = getStyleInstance(map)
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    candidateRoutes = listOf(route)
                    activeStepIndex = 0
                    lightingMode = MapLightingMode.AERIAL
                    styleUri = android.net.Uri.fromFile(aerialFile).toString()
                }
                waitForStyleLoaded(map, previousStyle = prevStyle)
                waitForStyleCondition(map) { style ->
                    style.getLayer("aerial-imagery") != null &&
                        style.getLayer("active-route-labels") != null
                }
                waitForMapRender(mv, map)
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    val style = map.style!!
                    assertEquals(Color.parseColor("#E5457B"), style.getLayerAs<LineLayer>("active-route-wash")?.lineColorAsInt)
                    assertEquals(Color.parseColor("#C4B0BE"), style.getLayerAs<LineLayer>("alt-routes-line")?.lineColorAsInt)
                    assertEquals(Color.parseColor("#0B1017"), style.getLayerAs<LineLayer>("alt-routes-casing")?.lineColorAsInt)
                }
            }
        } finally {
            packsRoot.deleteRecursively()
        }
    }

    @Test
    fun captureWave13bNavVerificationScreenshots() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val testCtx = inst.context
        val targetCtx = inst.targetContext
        val packsRoot = File(targetCtx.filesDir, "packs")
        val prefs = MalamutePreferencesStore(targetCtx)
        val originalSettings = prefs.load()
        val originalProfile = prefs.loadRiderProfile()
        val outDir = File(targetCtx.getExternalFilesDir(null), "w13_screenshots").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val additionalOutputDir = InstrumentationRegistry.getArguments()
            .getString("additionalTestOutputDir")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw -> File(raw).apply { mkdirs() }.takeIf { it.isDirectory && it.canWrite() } }

        listOf(
            android.Manifest.permission.ACCESS_FINE_LOCATION,
            android.Manifest.permission.ACCESS_COARSE_LOCATION,
            android.Manifest.permission.POST_NOTIFICATIONS
        ).forEach { perm ->
            runCatching { inst.uiAutomation.grantRuntimePermission(targetCtx.packageName, perm) }
        }

        fun loadPack(assetName: String): SkiGraph {
            val tmp = File(targetCtx.cacheDir, "w13-cap-${assetName.removeSuffix(".skipack")}")
            if (tmp.exists()) tmp.deleteRecursively()
            testCtx.assets.open(assetName).use { PackExtractor.extractZipToDirectory(it, tmp) }
            return SkiGraphStore.load(tmp)
        }

        fun captureFullUiPng(fileName: String) {
            inst.waitForIdleSync()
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
            assertTrue("PNG $fileName missing or too small", file.isFile && file.length() > 20_000L)
        }

        fun waitText(scenario: ActivityScenario<DebugMapTestActivity>, text: String, prefix: Boolean = false) {
            val deadline = System.currentTimeMillis() + 15_000L
            while (System.currentTimeMillis() < deadline) {
                var hit = false
                scenario.onActivity { activity ->
                    val content = activity.window.decorView.findViewById<ViewGroup>(android.R.id.content)
                    val root = findRootForTestHelper(content) ?: return@onActivity
                    val nodes = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
                    hit = nodes.any { n ->
                        n.config.getOrNull(SemanticsProperties.Text)?.any {
                            if (prefix) it.text.startsWith(text) else it.text == text
                        } == true
                    }
                }
                if (hit) return
                Thread.sleep(100L)
            }
            error("Timed out waiting for text '$text'")
        }

        fun settleMap(scenario: ActivityScenario<DebugMapTestActivity>, waitNetwork: Boolean) {
            inst.waitForIdleSync()
            var mv: MapView? = null
            val dl = System.currentTimeMillis() + 8_000L
            while (mv == null && System.currentTimeMillis() < dl) {
                scenario.onActivity { act -> mv = findMapViewHelper(act.window.decorView) }
                if (mv == null) Thread.sleep(100L)
            }
            val mapView = mv!!
            val mapLatch = CountDownLatch(1)
            var mapRef: MapLibreMap? = null
            inst.runOnMainSync {
                mapView.getMapAsync { m ->
                    mapRef = m
                    mapLatch.countDown()
                }
            }
            assertTrue(mapLatch.await(10, TimeUnit.SECONDS))
            val map = mapRef!!
            waitForStyleLoaded(map)
            if (waitNetwork) {
                val startMs = System.currentTimeMillis()
                val lastLoad = AtomicLong(startMs)
                val listener = MapView.OnTileActionListener { op, _, _, _, _, _, _ ->
                    if (op == TileOperation.LoadFromNetwork || op == TileOperation.LoadFromCache) {
                        lastLoad.set(System.currentTimeMillis())
                    }
                }
                inst.runOnMainSync {
                    mapView.addOnTileActionListener(listener)
                    map.triggerRepaint()
                }
                try {
                    while (true) {
                        val now = System.currentTimeMillis()
                        if (now - startMs >= 6_000L) break
                        if (now - startMs >= 2_000L && now - lastLoad.get() >= 1_000L) break
                        Thread.sleep(150L)
                    }
                } finally {
                    inst.runOnMainSync { mapView.removeOnTileActionListener(listener) }
                }
            }
            waitForMapRender(mapView, map)
            inst.waitForIdleSync()
            Thread.sleep(400L)
        }

        try {
            val mammoth = loadPack("mammoth.skipack")
            val mSpec = findRunAndLiftRoute(mammoth)
            val mOrigin = mSpec.steps.first().geometry.first()
            val mDestQuery = mSpec.destinationLabel

            val whistler = loadPack("whistler.skipack")
            val wAdagio = whistler.edges.first { it.edgeKind == EdgeKind.RUN && it.name == "Adagio - Lower" }.coords.first()

            // 1. w13_r3_day_nav.png
            if (packsRoot.exists()) packsRoot.deleteRecursively()
            testCtx.assets.open("mammoth.skipack").use { PackExtractor.extractSkipack(targetCtx, it, verifyContentHash = true) }
            prefs.save(
                MalamuteSettings(
                    mapLightingMode = MapLightingMode.DAYLIGHT,
                    showDifficultyOnRoute = true,
                    dimOffRouteTrails = true,
                    watchTurnAlertsEnabled = false
                )
            )
            prefs.saveRiderProfile(RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK))
            val dayIntent = Intent().apply {
                putExtra("route_to", mDestQuery)
                putExtra("origin_lat", mOrigin.lat)
                putExtra("origin_lon", mOrigin.lon)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
                putExtra("auto_start_nav", true)
                putExtra("simulate_nav", false)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = dayIntent) } }
                waitText(scenario, "DAY")
                waitText(scenario, "DETOUR")
                settleMap(scenario, waitNetwork = true)
                captureFullUiPng("w13_r3_day_nav.png")
            }

            // 2. w13_r0_solid_toggle.png
            prefs.save(
                MalamuteSettings(
                    mapLightingMode = MapLightingMode.DAYLIGHT,
                    showDifficultyOnRoute = false,
                    dimOffRouteTrails = false,
                    watchTurnAlertsEnabled = false
                )
            )
            val r0Intent = Intent().apply {
                putExtra("route_to", mDestQuery)
                putExtra("origin_lat", mOrigin.lat)
                putExtra("origin_lon", mOrigin.lon)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
                putExtra("auto_start_nav", true)
                putExtra("simulate_nav", false)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = r0Intent) } }
                waitText(scenario, "DAY")
                waitText(scenario, "DETOUR")
                settleMap(scenario, waitNetwork = true)
                captureFullUiPng("w13_r0_solid_toggle.png")
            }

            // 3. w13_r3_aerial_nav.png
            if (packsRoot.exists()) packsRoot.deleteRecursively()
            testCtx.assets.open("whistler.skipack").use { PackExtractor.extractSkipack(targetCtx, it, verifyContentHash = true) }
            prefs.save(
                MalamuteSettings(
                    mapLightingMode = MapLightingMode.AERIAL,
                    showDifficultyOnRoute = true,
                    dimOffRouteTrails = true,
                    watchTurnAlertsEnabled = false
                )
            )
            prefs.saveRiderProfile(RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK))
            val aerialIntent = Intent().apply {
                putExtra("route_to", "Lot 3")
                putExtra("origin_lat", wAdagio.lat)
                putExtra("origin_lon", wAdagio.lon)
                putExtra("lighting_mode", MapLightingMode.AERIAL.name)
                putExtra("auto_start_nav", true)
                putExtra("simulate_nav", false)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MalamuteApp(launchIntent = aerialIntent) } }
                waitText(scenario, "AERIAL")
                waitText(scenario, "DETOUR")
                settleMap(scenario, waitNetwork = true)
                captureFullUiPng("w13_r3_aerial_nav.png")
            }
        } finally {
            runCatching { com.malamute.ski.nav.MalamuteNavService.stop(targetCtx) }
            prefs.save(originalSettings)
            prefs.saveRiderProfile(originalProfile)
            packsRoot.deleteRecursively()
            File(targetCtx.cacheDir, "w13-cap-mammoth").deleteRecursively()
            File(targetCtx.cacheDir, "w13-cap-whistler").deleteRecursively()
        }
    }

    private fun findRunAndLiftRoute(graph: SkiGraph): SkiRoute {
        val baseDest = graph.baseDestination?.toRouteDestination()
        val dests = listOfNotNull(baseDest) + graph.pois.take(8).map { RouteDestination.PoiTarget(it) }
        val runs = graph.edges.filter {
            it.edgeKind == EdgeKind.RUN && it.lengthM >= 140.0 && !RouteStepBuilder.isUnnamedEntity(it.name)
        }.distinctBy { it.logicalEntityId }.take(40)
        for (e in runs) {
            val pt = GeoMath.slicePolyline(e.coords, 0.2, 0.2).firstOrNull() ?: continue
            for (d in dests) {
                val res = SkiRouter.route(
                    graph,
                    RouteOrigin.SurfacePoint(pt.lat, pt.lon),
                    d,
                    RiderProfile(maxDifficulty = DifficultyTier.DOUBLE_BLACK)
                )
                val match = res.routes.firstOrNull { r ->
                    r.steps.size >= 3 &&
                        r.steps.any { it.kind == StepKind.RUN } &&
                        r.steps.any { it.kind == StepKind.LIFT }
                }
                if (match != null) return match
            }
        }
        error("Expected route with RUN and LIFT steps")
    }

    private fun findMapViewHelper(view: android.view.View): MapView? {
        if (view is MapView) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                findMapViewHelper(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun findRootForTestHelper(view: android.view.View): RootForTest? {
        if (view is RootForTest) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                findRootForTestHelper(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun waitForStyleCondition(
        map: MapLibreMap,
        timeoutMs: Long = 5_000L,
        predicate: (org.maplibre.android.maps.Style) -> Boolean
    ) {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            var matched = false
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val style = map.style
                matched = style != null && style.isFullyLoaded && predicate(style)
            }
            if (matched) return
            Thread.sleep(50)
        }
        org.junit.Assert.fail("Timed out waiting for MapLibre style condition")
    }

    private fun waitForCameraCondition(
        map: MapLibreMap,
        timeoutMs: Long = 5_000L,
        predicate: (org.maplibre.android.camera.CameraPosition) -> Boolean
    ) {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        val deadline = System.currentTimeMillis() + timeoutMs
        var lastCam: org.maplibre.android.camera.CameraPosition? = null
        while (System.currentTimeMillis() < deadline) {
            var matched = false
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val cam = map.cameraPosition
                lastCam = cam
                matched = predicate(cam)
            }
            if (matched) return
            Thread.sleep(50)
        }
        org.junit.Assert.fail(
            "Timed out waiting for camera condition; last bearing=${lastCam?.bearing}, padding=${lastCam?.padding?.contentToString()}"
        )
    }

    private fun getStyleInstance(map: MapLibreMap): org.maplibre.android.maps.Style? {
        var style: org.maplibre.android.maps.Style? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            style = map.style
        }
        return style
    }

    private fun waitForStyleLoaded(
        map: MapLibreMap,
        previousStyle: org.maplibre.android.maps.Style? = null
    ) {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline) {
            var loaded = false
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val cur = map.style
                loaded = cur != null && cur !== previousStyle && cur.isFullyLoaded
            }
            if (loaded) return
            Thread.sleep(100)
        }
        org.junit.Assert.fail("Timed out waiting for MapLibre style to load")
    }

    private fun waitForMapRender(mapView: MapView, map: MapLibreMap) {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        val latch = CountDownLatch(1)
        val listener = MapView.OnDidFinishRenderingFrameListener { fully, _, _ ->
            if (fully) latch.countDown()
        }
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            mapView.addOnDidFinishRenderingFrameListener(listener)
            map.triggerRepaint()
        }
        assertTrue("Timed out waiting for MapView frame render", latch.await(5, TimeUnit.SECONDS))
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            mapView.removeOnDidFinishRenderingFrameListener(listener)
        }
    }

    private fun getCameraTilt(map: MapLibreMap): Double {
        var tilt = -1.0
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            tilt = map.cameraPosition.tilt
        }
        return tilt
    }

    private fun captureSnapshot(map: MapLibreMap): Bitmap {
        val latch = CountDownLatch(1)
        var bitmap: Bitmap? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            map.snapshot { bmp ->
                bitmap = bmp
                latch.countDown()
            }
        }
        assertTrue("Timed out waiting for MapLibreMap.snapshot()", latch.await(10, TimeUnit.SECONDS))
        return bitmap!!
    }

    private fun computeLuminanceVariance(bmp: Bitmap): Double {
        val w = bmp.width
        val h = bmp.height
        val step = 4
        var sum = 0.0
        var sumSq = 0.0
        var count = 0
        for (y in 0 until h step step) {
            for (x in 0 until w step step) {
                val p = bmp.getPixel(x, y)
                val lum = 0.299 * Color.red(p) + 0.587 * Color.green(p) + 0.114 * Color.blue(p)
                sum += lum
                sumSq += lum * lum
                count++
            }
        }
        val mean = sum / count
        return (sumSq / count) - (mean * mean)
    }

    private fun meanAbsPixelDiff(a: Bitmap, b: Bitmap): Double {
        val w = minOf(a.width, b.width)
        val h = minOf(a.height, b.height)
        val step = 4
        var diffSum = 0.0
        var count = 0
        for (y in 0 until h step step) {
            for (x in 0 until w step step) {
                val pa = a.getPixel(x, y)
                val pb = b.getPixel(x, y)
                diffSum += abs(Color.red(pa) - Color.red(pb)) +
                    abs(Color.green(pa) - Color.green(pb)) +
                    abs(Color.blue(pa) - Color.blue(pb))
                count += 3
            }
        }
        return diffSum / count
    }
}
