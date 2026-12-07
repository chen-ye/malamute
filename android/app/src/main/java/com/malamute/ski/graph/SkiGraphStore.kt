package com.malamute.ski.graph

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.pack.PackManifest
import com.malamute.ski.routing.GeoMath
import java.io.File
import java.sql.DriverManager
import java.sql.ResultSet

interface SqliteRow {
    fun getLong(index: Int): Long
    fun getDouble(index: Int): Double
    fun getString(index: Int): String
    fun getBlob(index: Int): ByteArray
    fun isNull(index: Int): Boolean
}

interface SqliteQueryConnection : AutoCloseable {
    fun query(sql: String, onRow: (SqliteRow) -> Unit)
}

interface SqliteDriverAdapter {
    fun openReadOnly(dbFile: File): SqliteQueryConnection
}

/**
 * Loads `graph.sqlite` + `manifest.json` cleanly on both Android (`androidx.sqlite:sqlite-bundled`)
 * and pure-JVM `testDebugUnitTest` (`org.xerial:sqlite-jdbc`), returning an immutable [SkiGraph].
 */
object SkiGraphStore {
    private const val SQLITE_OPEN_READONLY = 0x00000001

    fun load(packDir: File, driver: SqliteDriverAdapter = defaultDriver()): SkiGraph {
        val manifestFile = File(packDir, "manifest.json")
        val sqliteFile = File(packDir, "graph.sqlite")
        return load(sqliteFile, manifestFile, driver)
    }

    fun load(
        graphSqliteFile: File,
        manifestFile: File,
        driver: SqliteDriverAdapter = defaultDriver()
    ): SkiGraph {
        require(manifestFile.exists()) { "Missing manifest.json: ${manifestFile.absolutePath}" }
        require(graphSqliteFile.exists()) { "Missing graph.sqlite: ${graphSqliteFile.absolutePath}" }

        val manifest: PackManifest = PackExtractor.readManifestText(manifestFile.readText())
        val nodes = ArrayList<GraphNode>(manifest.stats.nodes.coerceAtLeast(64))
        val nodeIndexById = HashMap<Long, Int>(manifest.stats.nodes.coerceAtLeast(64) * 2)
        val edges = ArrayList<GraphEdge>(manifest.stats.edges.coerceAtLeast(64))
        val bowls = ArrayList<BowlPolygon>(manifest.stats.bowls.coerceAtLeast(8))
        val pois = ArrayList<SkiPoi>(manifest.stats.pois.coerceAtLeast(8))
        var hasPrecomputedColocation = false

        driver.openReadOnly(graphSqliteFile).use { conn ->
            conn.query("SELECT node_id, lat, lon, ele_m, node_kind FROM nodes") { row ->
                val node = GraphNode(
                    nodeId = row.getLong(0),
                    lat = row.getDouble(1),
                    lon = row.getDouble(2),
                    eleM = row.getDouble(3),
                    kind = NodeKind.parse(row.getString(4))
                )
                nodeIndexById[node.nodeId] = nodes.size
                nodes.add(node)
            }

            val edgeColumns = HashSet<String>()
            conn.query("PRAGMA table_info(edges)") { row ->
                edgeColumns.add(row.getString(1).lowercase())
            }
            val hasEdgeMogul = "is_mogul" in edgeColumns
            val hasEdgeGladed = "is_gladed" in edgeColumns
            val hasEdgeLit = "is_lit" in edgeColumns
            val hasEdgeMaxGrade = "max_grade" in edgeColumns
            val edgeSql = buildString {
                append(
                    """SELECT edge_id, from_node, to_node, logical_entity_id, edge_kind, name,
                              piste_ref, difficulty, base_duration_s, length_m, ele_delta_m,
                              avg_grade, is_catwalk, is_surface_lift, allow_download, geom_wkb"""
                )
                if (hasEdgeMogul) append(", is_mogul")
                if (hasEdgeGladed) append(", is_gladed")
                if (hasEdgeLit) append(", is_lit")
                if (hasEdgeMaxGrade) append(", max_grade")
                append(" FROM edges")
            }

            conn.query(edgeSql) { row ->
                val fromNode = row.getLong(1)
                val toNode = row.getLong(2)
                val fromIdx = nodeIndexById[fromNode] ?: -1
                val toIdx = nodeIndexById[toNode] ?: -1
                val wkbBytes = row.getBlob(15)
                val coords = if (wkbBytes.isNotEmpty()) {
                    WkbReader.readLineString(wkbBytes)
                } else {
                    val fn = nodes.getOrNull(fromIdx)
                    val tn = nodes.getOrNull(toIdx)
                    if (fn != null && tn != null) {
                        listOf(GeoPoint(fn.lat, fn.lon), GeoPoint(tn.lat, tn.lon))
                    } else {
                        emptyList()
                    }
                }
                var colIdx = 16
                val isMogul = if (hasEdgeMogul) row.getLong(colIdx++) != 0L else false
                val isGladed = if (hasEdgeGladed) row.getLong(colIdx++) != 0L else false
                val isLit = if (hasEdgeLit) row.getLong(colIdx++) != 0L else false
                val maxGrade = if (hasEdgeMaxGrade) row.getDouble(colIdx) else 0.0
                edges.add(
                    GraphEdge(
                        edgeId = row.getLong(0),
                        fromNode = fromNode,
                        toNode = toNode,
                        fromIndex = fromIdx,
                        toIndex = toIdx,
                        logicalEntityId = row.getString(3),
                        edgeKind = EdgeKind.parse(row.getString(4)),
                        name = row.getString(5),
                        pisteRef = row.getString(6),
                        difficulty = RawDifficulty.parse(row.getString(7)),
                        baseDurationS = row.getDouble(8),
                        lengthM = row.getDouble(9),
                        eleDeltaM = row.getDouble(10),
                        avgGrade = row.getDouble(11),
                        isCatwalk = row.getLong(12) != 0L,
                        isSurfaceLift = row.getLong(13) != 0L,
                        allowDownload = row.getLong(14) != 0L,
                        coords = coords,
                        isMogul = isMogul,
                        isGladed = isGladed,
                        isLit = isLit,
                        maxGrade = maxGrade
                    )
                )
            }

            val bowlColumns = HashSet<String>()
            conn.query("PRAGMA table_info(bowls)") { row ->
                bowlColumns.add(row.getString(1).lowercase())
            }
            val hasBowlMogul = "is_mogul" in bowlColumns
            val hasBowlGladed = "is_gladed" in bowlColumns
            val hasBowlLit = "is_lit" in bowlColumns
            val bowlSql = buildString {
                append("SELECT bowl_id, logical_entity_id, name, difficulty, poly_wkb")
                if (hasBowlMogul) append(", is_mogul")
                if (hasBowlGladed) append(", is_gladed")
                if (hasBowlLit) append(", is_lit")
                append(" FROM bowls")
            }

            conn.query(bowlSql) { row ->
                val polyBytes = row.getBlob(4)
                val polygons = if (polyBytes.isNotEmpty()) {
                    WkbReader.readPolygonOrMultiPolygon(polyBytes)
                } else {
                    emptyList()
                }
                var colIdx = 5
                val isMogul = if (hasBowlMogul) row.getLong(colIdx++) != 0L else false
                val isGladed = if (hasBowlGladed) row.getLong(colIdx++) != 0L else false
                val isLit = if (hasBowlLit) row.getLong(colIdx) != 0L else false
                bowls.add(
                    BowlPolygon(
                        bowlId = row.getLong(0),
                        logicalEntityId = row.getString(1),
                        name = row.getString(2),
                        difficulty = RawDifficulty.parse(row.getString(3)),
                        polygons = polygons,
                        isMogul = isMogul,
                        isGladed = isGladed,
                        isLit = isLit
                    )
                )
            }

            val poiColumns = HashSet<String>()
            conn.query("PRAGMA table_info(pois)") { row ->
                poiColumns.add(row.getString(1).lowercase())
            }
            val hasPoiTier = "poi_tier" in poiColumns
            val hasPoiToilets = "has_toilets" in poiColumns
            val hasPoiNamed = "is_named" in poiColumns
            val hasPoiEle = "ele_m" in poiColumns
            val hasPoiParent = "parent_poi_id" in poiColumns
            val hasPoiServiceFlags = "service_flags" in poiColumns
            val poiSql = buildString {
                append("SELECT poi_id, name, category, lat, lon, anchor_node_id")
                if (hasPoiTier) append(", poi_tier")
                if (hasPoiToilets) append(", has_toilets")
                if (hasPoiNamed) append(", is_named")
                if (hasPoiEle) append(", ele_m")
                if (hasPoiParent) append(", parent_poi_id")
                if (hasPoiServiceFlags) append(", service_flags")
                append(" FROM pois")
            }

            conn.query(poiSql) { row ->
                val name = row.getString(1)
                val category = row.getString(2)
                val anchorNodeId = row.getLong(5)
                var colIdx = 6
                val poiTier = if (hasPoiTier) {
                    row.getLong(colIdx++).toInt().takeIf { it in 1..3 }
                        ?: inferDefaultPoiTier(category, name)
                } else {
                    inferDefaultPoiTier(category, name)
                }
                val hasToilets = if (hasPoiToilets) {
                    row.getLong(colIdx++) != 0L
                } else {
                    category.trim().lowercase() in setOf("toilets", "restroom", "restrooms", "wc")
                }
                val isNamed = if (hasPoiNamed) {
                    row.getLong(colIdx++) != 0L
                } else {
                    inferIsNamedPoi(name)
                }
                val eleM = if (hasPoiEle) {
                    if (row.isNull(colIdx)) {
                        colIdx++
                        null
                    } else {
                        row.getDouble(colIdx++).takeIf { it.isFinite() }
                    }
                } else {
                    nodeIndexById[anchorNodeId]?.let { nodes.getOrNull(it)?.eleM }
                }
                val parentPoiId = if (hasPoiParent) {
                    if (row.isNull(colIdx)) {
                        colIdx++
                        null
                    } else {
                        row.getLong(colIdx++).takeIf { it > 0L }
                    }
                } else {
                    null
                }
                val serviceFlags = if (hasPoiServiceFlags) {
                    row.getLong(colIdx).toInt()
                } else {
                    0
                }
                pois.add(
                    SkiPoi(
                        poiId = row.getLong(0),
                        name = name,
                        category = category,
                        lat = row.getDouble(3),
                        lon = row.getDouble(4),
                        anchorNodeId = anchorNodeId,
                        poiTier = poiTier,
                        hasToilets = hasToilets,
                        isNamed = isNamed,
                        eleM = eleM,
                        parentPoiId = parentPoiId,
                        serviceFlags = serviceFlags
                    )
                )
            }
            hasPrecomputedColocation = hasPoiParent && hasPoiServiceFlags
        }

        val enrichedManifest = if (manifest.stats.runs == 0 && manifest.stats.lifts == 0 && edges.isNotEmpty()) {
            val (runs, lifts) = computeCoalescedRunLiftCounts(
                nodeCoords = nodes.associate { it.nodeId to (it.lat to it.lon) },
                edges = edges.map { e ->
                    CountEdge(
                        fromNode = e.fromNode,
                        toNode = e.toNode,
                        logicalEntityId = e.logicalEntityId,
                        edgeKind = e.edgeKind.name,
                        name = e.name,
                        difficulty = e.difficulty.wireName
                    )
                }
            )
            manifest.copy(
                stats = manifest.stats.copy(
                    runs = runs,
                    lifts = lifts
                )
            )
        } else {
            manifest
        }

        return SkiGraph(
            manifest = enrichedManifest,
            nodes = nodes,
            edges = edges,
            bowls = bowls,
            pois = pois,
            hasPrecomputedPoiConsolidation = hasPrecomputedColocation
        )
    }

    fun readRunLiftCounts(
        graphSqliteFile: File,
        driver: SqliteDriverAdapter = defaultDriver()
    ): Pair<Int, Int>? {
        if (!graphSqliteFile.exists() || !graphSqliteFile.isFile) return null
        return runCatching {
            driver.openReadOnly(graphSqliteFile).use { conn ->
                val nodeCoords = HashMap<Long, Pair<Double, Double>>()
                conn.query("SELECT node_id, lat, lon FROM nodes") { row ->
                    nodeCoords[row.getLong(0)] = row.getDouble(1) to row.getDouble(2)
                }
                val edgeList = ArrayList<CountEdge>()
                conn.query(
                    """SELECT from_node, to_node, logical_entity_id, edge_kind, name, difficulty
                       FROM edges
                       WHERE edge_kind IN ('RUN', 'LIFT_RIDE', 'LIFT_BOARD')"""
                ) { row ->
                    edgeList.add(
                        CountEdge(
                            fromNode = row.getLong(0),
                            toNode = row.getLong(1),
                            logicalEntityId = row.getString(2),
                            edgeKind = row.getString(3),
                            name = row.getString(4),
                            difficulty = row.getString(5)
                        )
                    )
                }
                computeCoalescedRunLiftCounts(nodeCoords, edgeList)
            }
        }.getOrNull()
    }

    private data class CountEdge(
        val fromNode: Long,
        val toNode: Long,
        val logicalEntityId: String,
        val edgeKind: String,
        val name: String,
        val difficulty: String
    )

    private fun computeCoalescedRunLiftCounts(
        nodeCoords: Map<Long, Pair<Double, Double>>,
        edges: List<CountEdge>
    ): Pair<Int, Int> {
        val runGroups = HashMap<Pair<String, String>, MutableList<CountEdge>>()
        val liftGroups = HashMap<String, MutableList<CountEdge>>()
        for (e in edges) {
            val edgeKind = EdgeKind.entries.firstOrNull { it.name == e.edgeKind } ?: continue
            val trimmedName = e.name.trim()
            when {
                isNamedSkierRun(e.logicalEntityId, edgeKind, trimmedName) -> {
                    val key = trimmedName.lowercase() to e.difficulty.trim().lowercase()
                    runGroups.getOrPut(key) { ArrayList() }.add(e)
                }
                isNamedLift(e.logicalEntityId, edgeKind, trimmedName) -> {
                    liftGroups.getOrPut(trimmedName.lowercase()) { ArrayList() }.add(e)
                }
            }
        }

        fun countComponents(groups: Collection<List<CountEdge>>): Int {
            var total = 0
            for (edgeList in groups) {
                val parent = HashMap<Long, Long>()

                fun find(x: Long): Long {
                    var cur = x
                    while (parent[cur] != cur) {
                        val p = parent[cur]!!
                        val gp = parent[p]!!
                        parent[cur] = gp
                        cur = gp
                    }
                    return cur
                }

                fun union(a: Long, b: Long) {
                    val ra = find(a)
                    val rb = find(b)
                    if (ra != rb) parent[rb] = ra
                }

                val grpNodes = ArrayList<Long>()
                val seenNodes = HashSet<Long>()
                val firstByLid = HashMap<String, Long>()
                for (e in edgeList) {
                    if (seenNodes.add(e.fromNode)) {
                        parent[e.fromNode] = e.fromNode
                        grpNodes.add(e.fromNode)
                    }
                    if (seenNodes.add(e.toNode)) {
                        parent[e.toNode] = e.toNode
                        grpNodes.add(e.toNode)
                    }
                    union(e.fromNode, e.toNode)
                    val first = firstByLid[e.logicalEntityId]
                    if (first != null) {
                        union(first, e.fromNode)
                    } else {
                        firstByLid[e.logicalEntityId] = e.fromNode
                    }
                }

                for (i in grpNodes.indices) {
                    val ui = grpNodes[i]
                    val cu = nodeCoords[ui] ?: continue
                    for (j in (i + 1) until grpNodes.size) {
                        val vj = grpNodes[j]
                        if (find(ui) == find(vj)) continue
                        val cv = nodeCoords[vj] ?: continue
                        if (GeoMath.haversineMeters(cu.first, cu.second, cv.first, cv.second) <= 50.0) {
                            union(ui, vj)
                        }
                    }
                }

                val roots = HashSet<Long>(grpNodes.size)
                for (nid in grpNodes) {
                    roots.add(find(nid))
                }
                total += roots.size
            }
            return total
        }

        return countComponents(runGroups.values) to countComponents(liftGroups.values)
    }

    fun defaultDriver(): SqliteDriverAdapter =
        if (isJvmJdbcAvailable()) JdbcSqliteDriverAdapter else BundledAndroidSqliteDriverAdapter

    private fun isJvmJdbcAvailable(): Boolean {
        val vmName = System.getProperty("java.vm.name").orEmpty()
        val vendor = System.getProperty("java.vendor").orEmpty()
        if (vmName.contains("Dalvik", ignoreCase = true) || vendor.contains("Android", ignoreCase = true)) {
            return false
        }
        return try {
            Class.forName("org.sqlite.JDBC")
            true
        } catch (_: ClassNotFoundException) {
            false
        }
    }

    private object BundledAndroidSqliteDriverAdapter : SqliteDriverAdapter {
        private val driver by lazy { BundledSQLiteDriver() }

        override fun openReadOnly(dbFile: File): SqliteQueryConnection {
            val conn: SQLiteConnection = driver.open(dbFile.absolutePath, SQLITE_OPEN_READONLY)
            return object : SqliteQueryConnection {
                override fun query(sql: String, onRow: (SqliteRow) -> Unit) {
                    conn.prepare(sql).use { stmt: SQLiteStatement ->
                        val row = object : SqliteRow {
                            override fun getLong(index: Int): Long =
                                if (stmt.isNull(index)) 0L else stmt.getLong(index)

                            override fun getDouble(index: Int): Double =
                                if (stmt.isNull(index)) 0.0 else stmt.getDouble(index)

                            override fun getString(index: Int): String =
                                if (stmt.isNull(index)) "" else stmt.getText(index)

                            override fun getBlob(index: Int): ByteArray =
                                if (stmt.isNull(index)) ByteArray(0) else stmt.getBlob(index)

                            override fun isNull(index: Int): Boolean = stmt.isNull(index)
                        }
                        while (stmt.step()) {
                            onRow(row)
                        }
                    }
                }

                override fun close() {
                    conn.close()
                }
            }
        }
    }

    private object JdbcSqliteDriverAdapter : SqliteDriverAdapter {
        override fun openReadOnly(dbFile: File): SqliteQueryConnection {
            val props = java.util.Properties().apply {
                setProperty("open_mode", "1") // SQLITE_OPEN_READONLY without URI parsing issues on spaces/#
            }
            val jdbcConn = DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}", props)
            return object : SqliteQueryConnection {
                override fun query(sql: String, onRow: (SqliteRow) -> Unit) {
                    jdbcConn.createStatement().use { stmt ->
                        stmt.executeQuery(sql).use { rs: ResultSet ->
                            val row = object : SqliteRow {
                                override fun getLong(index: Int): Long = rs.getLong(index + 1)
                                override fun getDouble(index: Int): Double = rs.getDouble(index + 1)
                                override fun getString(index: Int): String = rs.getString(index + 1) ?: ""
                                override fun getBlob(index: Int): ByteArray = rs.getBytes(index + 1) ?: ByteArray(0)
                                override fun isNull(index: Int): Boolean = rs.getObject(index + 1) == null
                            }
                            while (rs.next()) {
                                onRow(row)
                            }
                        }
                    }
                }

                override fun close() {
                    jdbcConn.close()
                }
            }
        }
    }
}
