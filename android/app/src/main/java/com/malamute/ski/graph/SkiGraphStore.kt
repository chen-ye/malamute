package com.malamute.ski.graph

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.pack.PackManifest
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

            conn.query(
                """SELECT edge_id, from_node, to_node, logical_entity_id, edge_kind, name,
                          piste_ref, difficulty, base_duration_s, length_m, ele_delta_m,
                          avg_grade, is_catwalk, is_surface_lift, allow_download, geom_wkb
                   FROM edges"""
            ) { row ->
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
                        coords = coords
                    )
                )
            }

            conn.query("SELECT bowl_id, logical_entity_id, name, difficulty, poly_wkb FROM bowls") { row ->
                val polyBytes = row.getBlob(4)
                val polygons = if (polyBytes.isNotEmpty()) {
                    WkbReader.readPolygonOrMultiPolygon(polyBytes)
                } else {
                    emptyList()
                }
                bowls.add(
                    BowlPolygon(
                        bowlId = row.getLong(0),
                        logicalEntityId = row.getString(1),
                        name = row.getString(2),
                        difficulty = RawDifficulty.parse(row.getString(3)),
                        polygons = polygons
                    )
                )
            }

            conn.query("SELECT poi_id, name, category, lat, lon, anchor_node_id FROM pois") { row ->
                pois.add(
                    SkiPoi(
                        poiId = row.getLong(0),
                        name = row.getString(1),
                        category = row.getString(2),
                        lat = row.getDouble(3),
                        lon = row.getDouble(4),
                        anchorNodeId = row.getLong(5)
                    )
                )
            }
        }

        val enrichedManifest = if (manifest.stats.runs == 0 && manifest.stats.lifts == 0 && edges.isNotEmpty()) {
            val runIds = HashSet<String>()
            val liftIds = HashSet<String>()
            for (e in edges) {
                if ((e.edgeKind == EdgeKind.RUN || e.edgeKind == EdgeKind.BOWL_EDGE) &&
                    !e.logicalEntityId.startsWith("snap:")
                ) {
                    runIds.add(e.logicalEntityId)
                } else if ((e.edgeKind == EdgeKind.LIFT_RIDE || e.edgeKind == EdgeKind.LIFT_BOARD) &&
                    e.logicalEntityId.startsWith("lift:")
                ) {
                    liftIds.add(e.logicalEntityId)
                }
            }
            manifest.copy(
                stats = manifest.stats.copy(
                    runs = runIds.size,
                    lifts = liftIds.size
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
            pois = pois
        )
    }

    fun readRunLiftCounts(
        graphSqliteFile: File,
        driver: SqliteDriverAdapter = defaultDriver()
    ): Pair<Int, Int>? {
        if (!graphSqliteFile.exists() || !graphSqliteFile.isFile) return null
        return runCatching {
            driver.openReadOnly(graphSqliteFile).use { conn ->
                var runs = 0
                var lifts = 0
                conn.query(
                    """SELECT
                        COUNT(DISTINCT CASE WHEN edge_kind IN ('RUN', 'BOWL_EDGE') AND logical_entity_id NOT LIKE 'snap:%' THEN logical_entity_id END),
                        COUNT(DISTINCT CASE WHEN edge_kind IN ('LIFT_RIDE', 'LIFT_BOARD') AND logical_entity_id LIKE 'lift:%' THEN logical_entity_id END)
                       FROM edges"""
                ) { row ->
                    runs = row.getLong(0).toInt()
                    lifts = row.getLong(1).toInt()
                }
                runs to lifts
            }
        }.getOrNull()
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
