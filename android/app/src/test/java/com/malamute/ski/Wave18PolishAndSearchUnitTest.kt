package com.malamute.ski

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
import com.malamute.ski.graph.EdgeKind
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphEdge
import com.malamute.ski.graph.GraphNode
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.NodeKind
import com.malamute.ski.graph.PoiServiceFlags
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiGraphStore
import com.malamute.ski.graph.SkiPoi
import com.malamute.ski.map.MapTapTarget
import com.malamute.ski.map.buildContourLabelTextExpression
import com.malamute.ski.map.buildPeakLabelTextExpression
import com.malamute.ski.map.detectPackMinZoomFloor
import com.malamute.ski.map.pickPreferredMapTapTarget
import com.malamute.ski.map.projectTapOntoEntity
import com.malamute.ski.map.resolvePoiFromTileOrGraph
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.pack.PackManifest
import com.malamute.ski.pack.PackStats
import com.malamute.ski.pack.ViewportHint
import com.malamute.ski.routing.DestinationSearch
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.PoiSearchFilter
import com.malamute.ski.routing.SearchDestination
import com.malamute.ski.routing.UnitSystem
import com.malamute.ski.ui.components.formatPoiCategoryLabel
import com.malamute.ski.ui.components.isLodgePoiCategory
import com.malamute.ski.ui.components.poiIconFor
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.sql.DriverManager
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Wave18PolishAndSearchUnitTest {

    companion object {
        private lateinit var tempRoot: File
        private lateinit var mammoth: SkiGraph
        private lateinit var whistler: SkiGraph
        private lateinit var stevensPass: SkiGraph
        private lateinit var northstar: SkiGraph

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
            locateSkipack(name).inputStream().use {
                PackExtractor.extractZipToDirectory(it, dest)
            }
            return SkiGraphStore.load(dest)
        }

        @JvmStatic
        @BeforeClass
        fun setUpClass() {
            tempRoot = Files.createTempDirectory("malamute-w18-unit").toFile()
            mammoth = loadRealPack("mammoth")
            whistler = loadRealPack("whistler")
            stevensPass = loadRealPack("stevens_pass")
            northstar = loadRealPack("northstar")
        }

        @JvmStatic
        @AfterClass
        fun tearDownClass() {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun wave18ModelsDecodeIsLitMaxGradePoiConsolidationAndViewportHint() {
        // Real Wave 18A packs expose viewport_hint
        assertNotNull(mammoth.manifest.viewport_hint)
        assertTrue(mammoth.manifest.viewport_hint!!.width_m > 1000.0)
        assertTrue(mammoth.manifest.viewport_hint!!.corners.size == 4)

        assertNotNull(whistler.manifest.viewport_hint)
        // Whistler Daylodge consolidates hosted venues & service_flags
        val daylodge = whistler.pois.first { it.name == "Daylodge" }
        assertTrue(daylodge.hasToilets)
        assertTrue(daylodge.serviceFlags != 0)
        val caps = whistler.poiCapabilities(daylodge)
        assertTrue("Expected Restrooms & Dining capabilities on Daylodge: $caps", "Restrooms" in caps && "Dining" in caps)
        val children = whistler.childPoisFor(daylodge.poiId)
        assertTrue(children.any { it.name == "The Wizard Grill" })

        // Stevens Pass exposes night-skiing isLit edges
        assertTrue("Expected lit edges in Stevens Pass", stevensPass.edges.any { it.isLit })
        assertTrue("Expected positive maxGrade on ski edges", stevensPass.edges.any { it.maxGrade > 0.05 })

        // Roundhouse Lodge in Whistler exposes Toilets capability via SERVICE_TOILETS on unmerged POI
        val roundhouse = whistler.pois.first { it.name == "Roundhouse Lodge" }
        assertTrue(roundhouse.hasToilets)
        assertTrue((roundhouse.serviceFlags and PoiServiceFlags.TOILETS) != 0)
        assertTrue("Restrooms" in whistler.poiCapabilities(roundhouse))

        // ViewportHint.isValid rejects non-finite / out-of-range / zero extents
        assertTrue(mammoth.manifest.viewport_hint!!.isValid)
        assertFalse(ViewportHint().isValid)
        assertFalse(ViewportHint(center_lat = Double.NaN, center_lon = -119.0, bearing_deg = 0.0, width_m = 100.0, height_m = 100.0).isValid)
        assertFalse(ViewportHint(center_lat = 37.6, center_lon = -119.0, bearing_deg = Double.POSITIVE_INFINITY, width_m = 100.0, height_m = 100.0).isValid)

        // Aerial style JSON written in cacheDir still detects legacy z10 minzoom floor from its mbtiles:/// vector path
        val fakePackDir = File(tempRoot, "legacy-z10-pack").apply { mkdirs() }
        File(fakePackDir, "manifest.json").writeText("""{"resort_id":"legacy","name":"Legacy","pack_hash":"abc123456789"}""")
        val fakeVec = File(fakePackDir, "vector.mbtiles")
        DriverManager.getConnection("jdbc:sqlite:${fakeVec.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                st.execute("CREATE TABLE metadata (name TEXT, value TEXT)")
                st.execute("INSERT INTO metadata VALUES ('minzoom', '10')")
            }
        }
        val aerialStyleFile = File(tempRoot, "aerial-cache/legacy_aerial.json").apply {
            parentFile!!.mkdirs()
            writeText("""{"version":8,"sources":{"ski-vector":{"type":"vector","url":"mbtiles:///${fakeVec.absolutePath.trimStart('/')}"}},"layers":[]}""")
        }
        assertEquals(10.05, detectPackMinZoomFloor(aerialStyleFile.toURI().toString()), 1e-6)
    }

    @Test
    fun legacySqliteWithoutWave18ColumnsLoadsCleanlyAndComputesKotlinColocation() {
        val legacyDir = File(tempRoot, "legacy-pack").apply { mkdirs() }
        val manifestFile = File(legacyDir, "manifest.json").apply {
            writeText(
                """
                {
                  "resort_id": "legacy",
                  "name": "Legacy Resort",
                  "pack_hash": "legacy000001",
                  "bbox": [-119.1, 37.6, -119.0, 37.7],
                  "grading_system": "NA",
                  "dem_tile_size": 256,
                  "stats": {"nodes": 2, "edges": 1, "bowls": 0, "pois": 3, "runs": 1, "lifts": 0}
                }
                """.trimIndent()
            )
        }
        val dbFile = File(legacyDir, "graph.sqlite")
        if (dbFile.exists()) dbFile.delete()
        val wkbLine = ByteBuffer.allocate(1 + 4 + 4 + 32).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(1.toByte())
            putInt(2)
            putInt(2)
            putDouble(-119.03); putDouble(37.65)
            putDouble(-119.02); putDouble(37.64)
        }.array()

        DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                st.execute("CREATE TABLE nodes (node_id INTEGER PRIMARY KEY, lat REAL, lon REAL, ele_m REAL, node_kind TEXT)")
                st.execute(
                    """CREATE TABLE edges (
                        edge_id INTEGER PRIMARY KEY, from_node INTEGER, to_node INTEGER,
                        logical_entity_id TEXT, edge_kind TEXT, name TEXT, piste_ref TEXT,
                        difficulty TEXT, base_duration_s REAL, length_m REAL, ele_delta_m REAL,
                        avg_grade REAL, is_catwalk INTEGER, is_surface_lift INTEGER,
                        allow_download INTEGER, geom_wkb BLOB
                    )"""
                )
                st.execute("CREATE TABLE bowls (bowl_id INTEGER PRIMARY KEY, logical_entity_id TEXT, name TEXT, difficulty TEXT, poly_wkb BLOB)")
                st.execute("CREATE TABLE pois (poi_id INTEGER PRIMARY KEY, name TEXT, category TEXT, lat REAL, lon REAL, anchor_node_id INTEGER)")

                st.execute("INSERT INTO nodes VALUES (1, 37.65, -119.03, 2700.0, 'PISTE')")
                st.execute("INSERT INTO nodes VALUES (2, 37.64, -119.02, 2400.0, 'PISTE')")
                st.execute("INSERT INTO bowls VALUES (1, 'piste:b', 'Bowl', 'black', X'')")
                st.execute("INSERT INTO pois VALUES (1, 'Summit Chalet', 'lodge', 37.6500, -119.0300, 1)")
                st.execute("INSERT INTO pois VALUES (2, 'Toilets', 'toilets', 37.6501, -119.0300, 1)") // ~11m from chalet
                st.execute("INSERT INTO pois VALUES (3, 'Alpine Cafe', 'cafe', 37.65015, -119.0301, 1)") // ~19m from chalet
            }
            conn.prepareStatement("INSERT INTO edges VALUES (1, 1, 2, 'piste:1', 'RUN', 'Legacy Run', '', 'blue', 30.0, 300.0, -300.0, -0.3, 0, 0, 0, ?)").use { ps ->
                ps.setBytes(1, wkbLine)
                ps.executeUpdate()
            }
        }

        val graph = SkiGraphStore.load(dbFile, manifestFile)
        assertNull(graph.manifest.viewport_hint)
        assertFalse(graph.edges.first().isLit)
        assertEquals(0.0, graph.edges.first().maxGrade, 1e-6)

        val chalet = graph.pois.first { it.poiId == 1L }
        assertTrue(chalet.hasToilets)
        assertTrue((chalet.serviceFlags and PoiServiceFlags.TOILETS) != 0)
        assertTrue((chalet.serviceFlags and PoiServiceFlags.CAFE) != 0)
        assertEquals(1L, graph.pois.first { it.poiId == 2L }.parentPoiId)
        assertEquals(1L, graph.pois.first { it.poiId == 3L }.parentPoiId)
        val caps = graph.poiCapabilities(chalet)
        assertEquals(listOf("Restrooms", "Cafe"), caps)
    }

    @Test
    fun hybridSearchBlankBrowseExcludesSpamAndShowsAllSectionsInOrder() {
        // Blank browse on massive Whistler (230 POIs, 513 runs, 36 lifts) must NOT starve runs/lifts
        val browse = DestinationSearch.search(whistler, "")
        assertTrue(browse.isNotEmpty())
        assertTrue("Blank browse must contain Lifts", browse.any { it is SearchDestination.Lift })
        assertTrue("Blank browse must contain Lodges & Landmarks", browse.any { it is SearchDestination.Poi })
        assertTrue("Blank browse must contain Runs & Bowls", browse.any { it is SearchDestination.RunOrBowl })

        val pois = browse.filterIsInstance<SearchDestination.Poi>()
        assertTrue("Blank browse must exclude Tier 3 POIs", pois.none { it.poi.poiTier == 3 })
        assertTrue("Blank browse must exclude unnamed POIs", pois.none { !it.poi.isNamed })
        assertTrue("Blank browse must exclude colocated child POIs", pois.none { it.poi.parentPoiId != null })

        // Verify strict section ordering: Lifts -> Lodges & Landmarks -> Runs & Bowls
        val firstPoiIdx = browse.indexOfFirst { it is SearchDestination.Poi }
        val lastLiftIdx = browse.indexOfLast { it is SearchDestination.Lift }
        val firstRunIdx = browse.indexOfFirst { it is SearchDestination.RunOrBowl }
        val lastPoiIdx = browse.indexOfLast { it is SearchDestination.Poi }
        assertTrue(lastLiftIdx < firstPoiIdx)
        assertTrue(lastPoiIdx < firstRunIdx)
    }

    @Test
    fun hybridSearchCategoryChipsSynonymsAndColocatedSubVenuesWork() {
        // 1. Contextual chip filtering: Mammoth has no shuttle/patrol/rental, Whistler has all 6
        val mammothChips = DestinationSearch.availablePoiFilters(mammoth)
        assertTrue(PoiSearchFilter.RESTROOMS in mammothChips)
        assertTrue(PoiSearchFilter.FOOD_LODGES in mammothChips)
        assertTrue(PoiSearchFilter.PARKING in mammothChips)
        assertFalse(PoiSearchFilter.SHUTTLE in mammothChips)
        assertFalse(PoiSearchFilter.PATROL_AID in mammothChips)

        val whistlerChips = DestinationSearch.availablePoiFilters(whistler)
        assertEquals(PoiSearchFilter.entries, whistlerChips)

        // 2. Restrooms chip & synonym queries return consolidated parent lodges + standalone toilets sorted nearest-first
        val origin = GeoPoint(50.087, -122.928)
        for (query in listOf("", "restroom", "bathroom", "wc", "toilet")) {
            val chipFilter = if (query.isEmpty()) PoiSearchFilter.RESTROOMS else null
            val res = DestinationSearch.search(
                graph = whistler,
                query = query,
                poiFilter = chipFilter,
                originPoint = origin,
                unitSystem = UnitSystem.METRIC,
                limit = 60
            ).filterIsInstance<SearchDestination.Poi>()
            assertTrue("Expected results for restroom query='$query'", res.isNotEmpty())
            assertTrue("Must exclude colocated child POIs", res.none { it.poi.parentPoiId != null })
            assertTrue("Must include Daylodge (consolidated parent with restrooms)", res.any { it.poi.name == "Daylodge" })
            val unnamedCount = res.count { !it.poi.isNamed }
            assertTrue("Unnamed rows must be capped at 12 (was $unnamedCount)", unnamedCount <= 12)
            // Verify nearest-first monotonic distance ordering
            val dists = res.map { GeoMath.haversineMeters(origin.lat, origin.lon, it.lat, it.lon) }
            for (i in 1 until dists.size) {
                assertTrue("Results not nearest-first at index $i: ${dists[i - 1]} > ${dists[i]}", dists[i] + 1e-6 >= dists[i - 1])
            }
            // Verify distance + elevation subtitle formatting
            assertTrue(res.first().subtitle.contains(" · "))
        }

        // 3. Nameless standalone POI receives " · near <landmark>" title & "Standalone · ..." subtitle when <=250m from named landmark
        val standaloneNear = whistler.searchableDestinations
            .filterIsInstance<SearchDestination.Poi>()
            .filter { !it.poi.isNamed && it.poi.parentPoiId == null && it.title.contains(" · near ") }
        assertTrue("Expected at least one standalone POI disambiguated with ' · near ' on Whistler", standaloneNear.isNotEmpty())

        val restroomsRes = DestinationSearch.search(
            graph = whistler,
            query = "",
            poiFilter = PoiSearchFilter.RESTROOMS,
            originPoint = origin,
            unitSystem = UnitSystem.METRIC
        ).filterIsInstance<SearchDestination.Poi>()
        val standaloneRestroom = restroomsRes.firstOrNull { !it.poi.isNamed && it.poi.parentPoiId == null }
        assertNotNull("Expected standalone unnamed restroom in Whistler Restrooms filter", standaloneRestroom)
        assertTrue(
            "Standalone unnamed POI subtitle must use 'Standalone · ' without duplicating category: '${standaloneRestroom!!.subtitle}'",
            standaloneRestroom.subtitle.startsWith("Standalone · ")
        )

        // Whistler Chic Pea deduplication: Chic Pea carries Restrooms capability & has no unparented 'Restrooms · near Chic Pea'
        val chicPea = restroomsRes.firstOrNull { it.poi.name == "Chic Pea" }
        assertNotNull("Expected Chic Pea in Whistler Restrooms results", chicPea)
        assertTrue("Chic Pea must expose Restrooms capability", "Restrooms" in chicPea!!.capabilities)
        assertFalse(
            "Restrooms results must NOT contain duplicate 'Restrooms · near Chic Pea'",
            restroomsRes.any { it.title == "Restrooms · near Chic Pea" }
        )

        // 4. Imperial formatting updates POI & RunOrBowl subtitles cleanly
        val impRes = DestinationSearch.search(
            graph = whistler,
            query = "",
            poiFilter = PoiSearchFilter.RESTROOMS,
            originPoint = origin,
            unitSystem = UnitSystem.IMPERIAL
        ).filterIsInstance<SearchDestination.Poi>()
        assertTrue(impRes.first().subtitle.contains("ft") || impRes.first().subtitle.contains("mi"))

        val impRun = DestinationSearch.search(
            graph = whistler,
            query = "emerald",
            originPoint = origin,
            unitSystem = UnitSystem.IMPERIAL
        ).filterIsInstance<SearchDestination.RunOrBowl>().firstOrNull { !it.isBowl }
        assertNotNull(impRun)
        assertTrue("Expected Imperial unit in RunOrBowl subtitle: '${impRun!!.subtitle}'", impRun.subtitle.contains("mi") || impRun.subtitle.contains("ft"))

        // 5. Explicit typed search matches named colocated sub-venue ("The Wizard Grill" -> inside Daylodge),
        //    while searching "daylodge" NEVER returns colocated children ("Merlins" / "The Wizard Grill") via subtitle!
        val wizardRes = DestinationSearch.search(
            graph = whistler,
            query = "wizard",
            originPoint = origin,
            unitSystem = UnitSystem.METRIC
        ).filterIsInstance<SearchDestination.Poi>()
        val wizard = wizardRes.firstOrNull { it.poi.name == "The Wizard Grill" }
        assertNotNull("Expected explicit search 'wizard' to surface colocated 'The Wizard Grill'", wizard)
        assertTrue(
            "Expected 'inside Daylodge' subtitle on colocated venue, got '${wizard!!.subtitle}'",
            wizard.subtitle.contains("inside Daylodge")
        )

        val daylodgeRes = DestinationSearch.search(
            graph = whistler,
            query = "daylodge",
            originPoint = origin,
            unitSystem = UnitSystem.METRIC
        ).filterIsInstance<SearchDestination.Poi>()
        assertTrue("Expected Daylodge in 'daylodge' search", daylodgeRes.any { it.poi.name == "Daylodge" })
        assertFalse(
            "Searching 'daylodge' must NOT surface colocated child 'Merlins' via 'inside Daylodge'",
            daylodgeRes.any { it.poi.name == "Merlins" || it.poi.name == "The Wizard Grill" }
        )

        // 6. Strict limit < 3 enforcement (perBucketFloor must never overflow limit)
        assertEquals(1, DestinationSearch.search(whistler, "", limit = 1).size)
        assertEquals(2, DestinationSearch.search(whistler, "", limit = 2).size)
        assertEquals(0, DestinationSearch.search(whistler, "", limit = 0).size)

        // 7. Coordinates formatting uses Locale.US dot decimal even under Locale.FRANCE & respects UnitSystem.IMPERIAL
        val prevLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.FRANCE)
            val coordRes = DestinationSearch.search(
                graph = whistler,
                query = "50.1072, -122.9050",
                unitSystem = UnitSystem.IMPERIAL
            ).filterIsInstance<SearchDestination.Coordinates>().firstOrNull()
            assertNotNull(coordRes)
            assertEquals("50.10720, -122.90500", coordRes!!.title)
            assertTrue("Expected mi/ft in Imperial coord subtitle: '${coordRes.subtitle}'", coordRes.subtitle.contains("mi") || coordRes.subtitle.contains("ft"))
        } finally {
            Locale.setDefault(prevLocale)
        }
    }

    @Test
    fun multiWordExplicitQueriesClinicCapabilitiesAndSummitLandmarksWork() {
        // Synthetic graph covering multi-word non-synonym queries, clinic capability (without Ski Patrol duplication),
        // legacy 'station' base lodge, standalone restaurant+toilet colocation, and lift summit landmark proximity
        val nodes = listOf(
            GraphNode(1L, 50.1000, -122.9000, 1200.0, NodeKind.GROUND_STATION),
            GraphNode(2L, 50.1100, -122.9000, 1800.0, NodeKind.GROUND_STATION),
            GraphNode(3L, 50.1050, -122.9010, 1500.0, NodeKind.PISTE)
        )
        val edges = listOf(
            GraphEdge(
                edgeId = 1L,
                fromNode = 1L,
                toNode = 2L,
                fromIndex = 0,
                toIndex = 1,
                logicalEntityId = "lift:10",
                edgeKind = EdgeKind.LIFT_RIDE,
                name = "Horstman T-Bar",
                pisteRef = "",
                difficulty = RawDifficulty.LIFT,
                baseDurationS = 180.0,
                lengthM = 1100.0,
                eleDeltaM = 600.0,
                avgGrade = 0.54,
                isCatwalk = false,
                isSurfaceLift = true,
                allowDownload = false,
                coords = listOf(GeoPoint(50.1000, -122.9000), GeoPoint(50.1100, -122.9000))
            ),
            GraphEdge(
                edgeId = 2L,
                fromNode = 2L,
                toNode = 1L,
                fromIndex = 1,
                toIndex = 0,
                logicalEntityId = "piste:20",
                edgeKind = EdgeKind.RUN,
                name = "Stevens Pass Run",
                pisteRef = "",
                difficulty = RawDifficulty.BLUE,
                baseDurationS = 120.0,
                lengthM = 1200.0,
                eleDeltaM = -600.0,
                avgGrade = -0.5,
                isCatwalk = false,
                isSurfaceLift = false,
                allowDownload = false,
                coords = listOf(GeoPoint(50.1100, -122.9000), GeoPoint(50.1000, -122.9000))
            )
        )
        val pois = listOf(
            SkiPoi(1L, "Main Station Lodge", "station", 50.1001, -122.9001, 1L, poiTier = 1, isNamed = true),
            SkiPoi(2L, "Alpine Cafe", "cafe", 50.10015, -122.90015, 1L, poiTier = 2, isNamed = true),
            SkiPoi(3L, "Merlins Bar", "bar", 50.10018, -122.90012, 1L, poiTier = 2, isNamed = true),
            SkiPoi(4L, "Horstman Hut", "shelter", 50.1095, -122.9001, 2L, poiTier = 2, isNamed = true),
            SkiPoi(5L, "Day Lot 4", "parking", 50.0998, -122.9002, 1L, poiTier = 2, isNamed = true),
            SkiPoi(6L, "Clinic", "clinic", 50.10012, -122.90014, 1L, poiTier = 3, isNamed = false),
            SkiPoi(7L, "Chic Bistro", "restaurant", 50.1050, -122.9010, 3L, poiTier = 2, isNamed = true),
            SkiPoi(8L, "Toilets", "toilets", 50.10508, -122.9010, 3L, poiTier = 3, isNamed = false, hasToilets = true),
            // Unnamed toilets 12m from Horstman T-Bar SUMMIT (50.1100, -122.9000) -> checks coords.last()!
            SkiPoi(9L, "Toilets", "toilets", 50.1101, -122.9000, 2L, poiTier = 3, isNamed = false, hasToilets = true)
        )
        val manifest = PackManifest(
            resort_id = "synth",
            name = "Synthetic",
            pack_hash = "synth0000001",
            bbox = listOf(-122.92, 50.09, -122.88, 50.12),
            grading_system = GradingSystem.NA,
            dem_tile_size = 256,
            stats = PackStats(nodes = 3, edges = 2, bowls = 0, pois = 9, runs = 1, lifts = 1)
        )
        val graph = SkiGraph(manifest, nodes, edges, emptyList(), pois)

        // Multi-word queries containing non-synonym tokens must NOT enter synonym mode
        assertTrue(DestinationSearch.search(graph, "Alpine Cafe").any { it.title == "Alpine Cafe" })
        assertTrue(DestinationSearch.search(graph, "Merlins Bar").any { it.title == "Merlins Bar" })
        assertTrue(DestinationSearch.search(graph, "Horstman Hut").any { it.title == "Horstman Hut" })
        assertTrue(DestinationSearch.search(graph, "Day Lot 4").any { it.title == "Day Lot 4" })
        assertTrue(DestinationSearch.search(graph, "Stevens Pass").any { it.title == "Stevens Pass Run" })
        // Hyphenated synonym 'first-aid' works via WORD_SPLIT_REGEX '-'
        assertTrue(DestinationSearch.search(graph, "first-aid").any { it.title == "Main Station Lodge" })

        // Clinic consolidated under Main Station Lodge emits First Aid WITHOUT duplicating Ski Patrol
        val stationLodge = graph.pois.first { it.poiId == 1L }
        val caps = graph.poiCapabilities(stationLodge)
        assertTrue("Expected First Aid in $caps", "First Aid" in caps)
        assertFalse("Clinic must NOT duplicate Ski Patrol: $caps", "Ski Patrol" in caps)
        assertEquals("Main Station Lodge", graph.baseDestination?.title)

        // Legacy fallback consolidated unnamed toilet onto Chic Bistro (restaurant)
        val bistro = graph.pois.first { it.poiId == 7L }
        assertTrue(bistro.hasToilets)
        assertTrue((bistro.serviceFlags and PoiServiceFlags.TOILETS) != 0)
        assertTrue("Restrooms" in graph.poiCapabilities(bistro))
        assertEquals(7L, graph.pois.first { it.poiId == 8L }.parentPoiId)

        // nearestLandmarkName resolves lift SUMMIT (coords.last()) when queried near 50.1101
        val nearSummit = graph.nearestLandmarkName(50.1101, -122.9000, excludePoiId = 9L, maxMeters = 250.0)
        assertEquals("Horstman T-Bar", nearSummit)

        // resolvePoiFromTileOrGraph prefers matching category when tile feature name is blank
        val resolvedToilet = resolvePoiFromTileOrGraph(
            graph = graph,
            tapLat = 50.10504,
            tapLon = -122.9010,
            featName = null,
            featCategory = "toilets",
            featKind = "toilets",
            featLat = 50.10504,
            featLon = -122.9010,
            featEleM = 1500.0
        )
        assertNotNull(resolvedToilet)
        assertEquals("toilets", resolvedToilet!!.poi.category)
    }

    @Test
    fun all16PoiCategoriesAndUnitExpressionsAreConsistent() {
        val expected = mapOf(
            "peak" to ("Peak" to Icons.Outlined.ChangeHistory),
            "lodge" to ("Lodge" to Icons.Outlined.Home),
            "patrol" to ("Ski Patrol" to Icons.Outlined.HealthAndSafety),
            "first_aid" to ("First Aid" to Icons.Outlined.MedicalServices),
            "shelter" to ("Shelter" to Icons.Outlined.Cabin),
            "restaurant" to ("Restaurant" to Icons.Outlined.Restaurant),
            "cafe" to ("Cafe" to Icons.Outlined.LocalCafe),
            "bar" to ("Bar" to Icons.Outlined.LocalBar),
            "ticket" to ("Tickets" to Icons.Outlined.ConfirmationNumber),
            "rental" to ("Ski Shop" to Icons.Outlined.Storefront),
            "ski_school" to ("Ski School" to Icons.Outlined.School),
            "shuttle" to ("Shuttle" to Icons.Outlined.DirectionsBus),
            "viewpoint" to ("Viewpoint" to Icons.Outlined.PhotoCamera),
            "parking" to ("Parking" to Icons.Outlined.LocalParking),
            "information" to ("Information" to Icons.Outlined.Info),
            "toilets" to ("Restrooms" to Icons.Outlined.Wc)
        )
        assertEquals(16, expected.size)
        for ((cat, pair) in expected) {
            assertEquals("Label mismatch for $cat", pair.first, formatPoiCategoryLabel(cat))
            assertEquals("Icon mismatch for $cat", pair.second, poiIconFor(cat))
        }
        assertEquals(Icons.Outlined.Place, poiIconFor("other"))
        assertTrue(isLodgePoiCategory("lodge"))
        assertTrue(isLodgePoiCategory("alpine_hut"))
        assertTrue(isLodgePoiCategory("chalet"))
        assertFalse(isLodgePoiCategory("restaurant"))

        // Contour & peak expressions switch cleanly between Metric and Imperial
        val cMetric = buildContourLabelTextExpression(UnitSystem.METRIC).toString()
        val cImp = buildContourLabelTextExpression(UnitSystem.IMPERIAL).toString()
        assertTrue(cMetric.contains("\"m\""))
        assertTrue(cImp.contains("\"ft\"") && cImp.contains("3.28084"))
        assertNotEquals(cMetric, cImp)

        val pMetric = buildPeakLabelTextExpression(UnitSystem.METRIC).toString()
        val pImp = buildPeakLabelTextExpression(UnitSystem.IMPERIAL).toString()
        assertTrue(pMetric.contains("\" m\""))
        assertTrue(pImp.contains("\" ft\"") && pImp.contains("3.28084"))
        assertNotEquals(pMetric, pImp)

        // Real graph target resolution: projectTapOntoEntity, resolvePoiFromTileOrGraph, and pickPreferredMapTapTarget
        val litRunEdge = stevensPass.edges.first { it.edgeKind == EdgeKind.RUN && it.isLit && it.coords.size >= 2 }
        val midPt = litRunEdge.coords[litRunEdge.coords.size / 2]
        val projected = projectTapOntoEntity(stevensPass, litRunEdge.logicalEntityId, midPt.lat, midPt.lon)
        assertNotNull("Expected projectTapOntoEntity hit on ${litRunEdge.name}", projected)
        assertTrue("Projected tap distance should be < 1m, got ${projected!!.second}", projected.second < 1.0)

        val roundhouse = whistler.pois.first { it.name == "Roundhouse Lodge" }
        val resolvedPoi = resolvePoiFromTileOrGraph(
            graph = whistler,
            tapLat = roundhouse.lat,
            tapLon = roundhouse.lon,
            featName = "Roundhouse Lodge",
            featCategory = "lodge",
            featKind = "lodge",
            featLat = roundhouse.lat,
            featLon = roundhouse.lon,
            featEleM = roundhouse.eleM
        )
        assertNotNull(resolvedPoi)
        assertEquals(roundhouse.poiId, resolvedPoi!!.poi.poiId)
        assertEquals("lodge", resolvedPoi.poi.category)

        val edgeCandidate = MapTapTarget.Edge(
            logicalEntityId = litRunEdge.logicalEntityId,
            name = litRunEdge.name,
            difficulty = litRunEdge.difficulty,
            isLift = false,
            lat = projected.first.lat,
            lon = projected.first.lon,
            isMogul = litRunEdge.isMogul,
            isGladed = litRunEdge.isGladed,
            isLit = litRunEdge.isLit
        )
        val pickedPoi = pickPreferredMapTapTarget(
            poiCandidate = resolvedPoi,
            hasRenderedPoiHit = true,
            poiScreenDistPx = 4f,
            edgeCandidate = edgeCandidate,
            edgeScreenDistPx = 14f,
            graph = whistler,
            tapLat = roundhouse.lat,
            tapLon = roundhouse.lon
        )
        assertTrue("Closer rendered POI hit must beat farther edge", pickedPoi is MapTapTarget.Poi)
    }

    @Test
    fun synonymQueriesNeverStarveDirectPoiTitleLiftsRunsAndExposeTruthfulTotals() {
        // 1. 'Overlook' in northstar triggers viewpoint synonym, yet MUST still surface 'Overlook' cafe POI first
        val overlookRes = DestinationSearch.searchWithTotals(northstar, "Overlook")
        val overlookFirst = overlookRes.items.filterIsInstance<SearchDestination.Poi>().firstOrNull()
        assertNotNull("Expected 'Overlook' cafe POI in northstar results: ${overlookRes.items.map { it.title }}", overlookFirst)
        assertEquals("Overlook", overlookFirst!!.poi.name)
        assertEquals("cafe", overlookFirst.poi.category)
        assertTrue("totalPois (${overlookRes.totals.totalPois}) must be >= returned POIs", overlookRes.totals.totalPois >= overlookRes.items.count { it is SearchDestination.Poi })

        // 2. 'hut' in whistler triggers shelter/lodge synonym, yet MUST still rank 'Crystal Hut' (restaurant) ahead of category-only hits
        val hutRes = DestinationSearch.searchWithTotals(whistler, "hut")
        val hutPois = hutRes.items.filterIsInstance<SearchDestination.Poi>()
        val crystalHutIdx = hutPois.indexOfFirst { it.poi.name == "Crystal Hut" }
        assertTrue("Expected Crystal Hut in 'hut' search: ${hutPois.map { it.title }}", crystalHutIdx >= 0)
        val firstCategoryOnlyIdx = hutPois.indexOfFirst { "hut" !in it.poi.name.lowercase() }
        if (firstCategoryOnlyIdx >= 0) {
            assertTrue("Expected Crystal Hut ($crystalHutIdx) ahead of category-only hit ($firstCategoryOnlyIdx)", crystalHutIdx < firstCategoryOnlyIdx)
        }

        // 3. 'bar' in whistler matches 80+ bar/restaurant POIs, yet MUST NOT starve T-Bar 2, T-Bar Run, Bark Sandwich, Gun Barrels
        val barRes = DestinationSearch.searchWithTotals(whistler, "bar", limit = 60)
        assertEquals(60, barRes.items.size)
        val barTitles = barRes.items.map { it.title }.toSet()
        assertTrue("Expected T-Bar 2 lift on 'bar' query, got $barTitles", "T-Bar 2" in barTitles)
        assertTrue("Expected T-Bar Run on 'bar' query, got $barTitles", "T-Bar Run" in barTitles)
        assertTrue("Expected Bark Sandwich on 'bar' query, got $barTitles", "Bark Sandwich" in barTitles)
        assertTrue("Expected Gun Barrels on 'bar' query, got $barTitles", "Gun Barrels" in barTitles)
        assertTrue("Expected bar/restaurant POIs alongside direct matches", barRes.items.any { it is SearchDestination.Poi })
        assertTrue("Expected totalPois > returned POIs on 'bar' (was ${barRes.totals.totalPois})", barRes.totals.totalPois > barRes.items.count { it is SearchDestination.Poi })

        // 4. Whistler Food & Lodges chip returns 60 items with truthful pre-truncation total = 88
        val foodRes = DestinationSearch.searchWithTotals(
            graph = whistler,
            query = "",
            poiFilter = PoiSearchFilter.FOOD_LODGES,
            originPoint = GeoPoint(50.087, -122.928),
            limit = 60
        )
        assertEquals(60, foodRes.items.size)
        assertEquals(88, foodRes.totals.totalPois)
        assertEquals(0, foodRes.totals.totalLifts)
        assertEquals(0, foodRes.totals.totalRunsAndBowls)
    }
}
