package com.malamute.ski.nav

import android.content.Context
import android.location.Location
import android.location.LocationManager
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.routing.GeoMath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import java.io.File
import java.time.Instant
import java.time.ZoneId

@Serializable
data class BreadcrumbPoint(
    val lat: Double,
    val lon: Double,
    val timestampMs: Long
)

@Serializable
data class BreadcrumbSegment(
    val points: List<BreadcrumbPoint>
)

@Serializable
internal data class PersistedBreadcrumbTrack(
    val resortId: String,
    val localSkiDay: String,
    val segments: List<BreadcrumbSegment>
)

data class BreadcrumbSnapshot(
    val resortId: String? = null,
    val localSkiDay: String = "",
    val segments: List<BreadcrumbSegment> = emptyList(),
    val totalPointCount: Int = 0
)

/**
 * Persists daily GPS breadcrumbs per `(resortId, localSkiDay)` under
 * `context.noBackupFilesDir/breadcrumbs/` with:
 * - `04:00` local ski-day rollover and automatic pruning of expired prior days
 * - Upstream [LocationJumpGuard] validation
 * - Segment splitting across `> 45 s` or `> 200 m` gaps or resort switches
 * - `>= 6 m` minimum step + `< 1.8 m` collinear compaction
 * - `3,000` points/day FIFO cap
 */
class BreadcrumbTracker(
    private val breadcrumbsDir: File,
    private val jumpGuard: LocationJumpGuard = LocationJumpGuard(),
    private val zoneIdProvider: () -> ZoneId = ZoneId::systemDefault,
    private val clockMillisProvider: () -> Long = System::currentTimeMillis,
    private val minStepMeters: Double = DEFAULT_MIN_STEP_M,
    private val collinearToleranceMeters: Double = DEFAULT_COLLINEAR_TOLERANCE_M,
    private val maxGapMs: Long = DEFAULT_MAX_GAP_MS,
    private val maxGapMeters: Double = DEFAULT_MAX_GAP_M,
    private val maxDailyPoints: Int = DEFAULT_MAX_DAILY_POINTS
) {
    constructor(
        context: Context,
        jumpGuard: LocationJumpGuard = LocationJumpGuard()
    ) : this(
        breadcrumbsDir = File(context.applicationContext.noBackupFilesDir, DIR_NAME),
        jumpGuard = jumpGuard
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val lock = Any()
    private var activeResortId: String? = null
    private var activeResortBbox: List<Double>? = null
    private var activeSkiDay: String = computeSkiDay(clockMillisProvider())
    private val activeSegments = ArrayList<MutableList<BreadcrumbPoint>>()

    private var lastRawFixMonoMs: Long? = null
    private var lastRawFixWallMs: Long? = null
    private var lastRawLat: Double? = null
    private var lastRawLon: Double? = null

    private val _snapshot = MutableStateFlow(
        BreadcrumbSnapshot(
            resortId = null,
            localSkiDay = activeSkiDay,
            segments = emptyList(),
            totalPointCount = 0
        )
    )
    val snapshot: StateFlow<BreadcrumbSnapshot> = _snapshot.asStateFlow()

    init {
        synchronized(lock) {
            pruneExpiredFilesLocked(activeSkiDay)
        }
    }

    fun setActiveResort(resortId: String, resortBbox: List<Double>? = null): BreadcrumbSnapshot = synchronized(lock) {
        val today = computeSkiDay(clockMillisProvider())
        pruneExpiredFilesLocked(today)
        if (activeResortId != resortId || activeSkiDay != today) {
            switchResortLocked(resortId, today)
        }
        if (resortBbox != null) {
            activeResortBbox = resortBbox
        }
        emitSnapshotLocked()
    }

    fun recordLocation(
        resortId: String,
        location: Location,
        alreadyGuarded: Boolean = false,
        resortBbox: List<Double>? = null
    ): Boolean {
        if (resortId.isBlank()) return false
        val effectiveBbox = resortBbox ?: synchronized(lock) {
            if (activeResortId == resortId) activeResortBbox else null
        }
        if (!isWithinBreadcrumbBounds(location.latitude, location.longitude, effectiveBbox)) {
            return false
        }
        val accepted = if (alreadyGuarded) {
            if (!isStatelessValidFix(location)) {
                return false
            }
            location
        } else {
            val decision = jumpGuard.evaluate(location)
            if (decision !is LocationGuardDecision.Accepted) {
                return false
            }
            decision.location
        }
        val nowMs = if (accepted.time > 0L) accepted.time else clockMillisProvider()
        val skiDay = computeSkiDay(clockMillisProvider())
        val monoMs = if (accepted.elapsedRealtimeNanos > 0L) {
            accepted.elapsedRealtimeNanos / 1_000_000L
        } else {
            nowMs
        }

        synchronized(lock) {
            pruneExpiredFilesLocked(skiDay)
            if (activeResortId != resortId || activeSkiDay != skiDay) {
                switchResortLocked(resortId, skiDay)
            }
            if (resortBbox != null) {
                activeResortBbox = resortBbox
            }

            val prevRawLat = lastRawLat
            val prevRawLon = lastRawLon
            val prevRawMono = lastRawFixMonoMs
            val prevRawWall = lastRawFixWallMs

            if (alreadyGuarded && accepted.elapsedRealtimeNanos > 0L && prevRawMono != null && monoMs <= prevRawMono) {
                return false
            }

            val isTimeGap = (prevRawMono != null && (monoMs - prevRawMono) > maxGapMs) ||
                (prevRawWall != null && (nowMs - prevRawWall) > maxGapMs)
            val isSpatialGap = prevRawLat != null &&
                prevRawLon != null &&
                GeoMath.haversineMeters(prevRawLat, prevRawLon, accepted.latitude, accepted.longitude) > maxGapMeters

            lastRawFixMonoMs = monoMs
            lastRawFixWallMs = nowMs
            lastRawLat = accepted.latitude
            lastRawLon = accepted.longitude

            val newPt = BreadcrumbPoint(
                lat = accepted.latitude,
                lon = accepted.longitude,
                timestampMs = nowMs
            )

            var currentSeg = activeSegments.lastOrNull()
            if (currentSeg == null || isTimeGap || isSpatialGap) {
                currentSeg = mutableListOf(newPt)
                activeSegments.add(currentSeg)
            } else {
                val lastStored = currentSeg.last()
                val distFromLast = GeoMath.haversineMeters(
                    lastStored.lat,
                    lastStored.lon,
                    newPt.lat,
                    newPt.lon
                )
                if (distFromLast < minStepMeters) {
                    return false
                }
                if (currentSeg.size >= 2) {
                    val prevPrev = currentSeg[currentSeg.size - 2]
                    val proj = GeoMath.projectPointOntoPolyline(
                        lastStored.lat,
                        lastStored.lon,
                        listOf(
                            GeoPoint(prevPrev.lat, prevPrev.lon),
                            GeoPoint(newPt.lat, newPt.lon)
                        )
                    )
                    val compactedDistM = GeoMath.haversineMeters(prevPrev.lat, prevPrev.lon, newPt.lat, newPt.lon)
                    val compactedDtMs = newPt.timestampMs - prevPrev.timestampMs
                    if (proj.distanceM < collinearToleranceMeters &&
                        proj.fractionT in 0.01..0.99 &&
                        compactedDistM <= maxGapMeters * 0.75 &&
                        compactedDtMs <= maxGapMs * 0.75
                    ) {
                        currentSeg[currentSeg.lastIndex] = newPt
                    } else {
                        currentSeg.add(newPt)
                    }
                } else {
                    currentSeg.add(newPt)
                }
            }

            enforceFifoCapLocked()
            persistLocked(resortId, skiDay)
            emitSnapshotLocked()
            return true
        }
    }

    fun clearToday(resortId: String): BreadcrumbSnapshot = synchronized(lock) {
        val today = computeSkiDay(clockMillisProvider())
        pruneExpiredFilesLocked(today)
        val file = trackFile(resortId, today)
        if (file.exists()) {
            file.delete()
        }
        if (activeResortId == resortId) {
            activeSegments.clear()
            lastRawFixMonoMs = null
            lastRawFixWallMs = null
            lastRawLat = null
            lastRawLon = null
        }
        emitSnapshotLocked()
    }

    fun computeSkiDay(epochMillis: Long = clockMillisProvider()): String {
        val zdt = Instant.ofEpochMilli(epochMillis).atZone(zoneIdProvider())
        val skiDate = if (zdt.hour < ROLLOVER_HOUR_LOCAL) {
            zdt.toLocalDate().minusDays(1)
        } else {
            zdt.toLocalDate()
        }
        return skiDate.toString()
    }

    fun toFeatureCollection(
        snap: BreadcrumbSnapshot = _snapshot.value,
        nowMs: Long = clockMillisProvider()
    ): FeatureCollection = buildFeatureCollection(snap, nowMs)

    private data class AgeBucketStyle(
        val index: Int,
        val recencyOpacity: Float,
        val threadOpacity: Float
    )

    private fun ageBucketFor(timestampMs: Long, nowMs: Long): AgeBucketStyle {
        val ageMs = (nowMs - timestampMs).coerceAtLeast(0L)
        return when {
            ageMs <= BUCKET_0_MAX_AGE_MS -> AgeBucketStyle(0, 1.00f, 0.55f)
            ageMs <= BUCKET_1_MAX_AGE_MS -> AgeBucketStyle(1, 0.84f, 0.45f)
            ageMs <= BUCKET_2_MAX_AGE_MS -> AgeBucketStyle(2, 0.68f, 0.36f)
            else -> AgeBucketStyle(3, 0.52f, 0.28f)
        }
    }

    private fun buildFeatureCollection(snap: BreadcrumbSnapshot, nowMs: Long): FeatureCollection {
        if (snap.segments.isEmpty()) return FeatureCollection.fromFeatures(emptyArray())

        val features = ArrayList<Feature>()
        var currentPoints = ArrayList<BreadcrumbPoint>()
        var currentBucket = ageBucketFor(nowMs, nowMs)

        fun flushLine() {
            if (currentPoints.size >= 2) {
                val pts = currentPoints.map { Point.fromLngLat(it.lon, it.lat) }
                val f = Feature.fromGeometry(LineString.fromLngLats(pts))
                f.addNumberProperty("recency_opacity", currentBucket.recencyOpacity)
                f.addNumberProperty("thread_opacity", currentBucket.threadOpacity)
                f.addNumberProperty("age_bucket", currentBucket.index)
                features += f
            }
            currentPoints = ArrayList()
        }

        for (seg in snap.segments) {
            if (seg.points.size < 2) continue
            val first = seg.points.first()
            currentPoints = arrayListOf(first)
            currentBucket = ageBucketFor(first.timestampMs, nowMs)

            for (i in 1 until seg.points.size) {
                val prev = seg.points[i - 1]
                val cur = seg.points[i]
                val dtMs = cur.timestampMs - prev.timestampMs
                val distM = GeoMath.haversineMeters(prev.lat, prev.lon, cur.lat, cur.lon)
                val curBucket = ageBucketFor(cur.timestampMs, nowMs)

                if (dtMs < 0L || dtMs > maxGapMs || distM > maxGapMeters) {
                    flushLine()
                    currentPoints = arrayListOf(cur)
                    currentBucket = curBucket
                } else if (curBucket.index != currentBucket.index) {
                    if (currentPoints.size >= 2) {
                        flushLine()
                        currentPoints = arrayListOf(prev, cur)
                    } else {
                        currentPoints.add(cur)
                    }
                    currentBucket = curBucket
                } else {
                    currentPoints.add(cur)
                }
            }
            flushLine()
        }
        return FeatureCollection.fromFeatures(features)
    }

    private fun switchResortLocked(resortId: String, skiDay: String) {
        if (activeResortId != resortId) {
            activeResortBbox = null
        }
        activeResortId = resortId
        activeSkiDay = skiDay
        activeSegments.clear()
        lastRawFixMonoMs = null
        lastRawFixWallMs = null
        lastRawLat = null
        lastRawLon = null
        jumpGuard.reset()

        val file = trackFile(resortId, skiDay)
        if (file.isFile) {
            val loaded = runCatching {
                json.decodeFromString<PersistedBreadcrumbTrack>(file.readText(Charsets.UTF_8))
            }.getOrNull()
            if (loaded != null && loaded.resortId == resortId && loaded.localSkiDay == skiDay) {
                for (seg in loaded.segments) {
                    if (seg.points.isNotEmpty()) {
                        activeSegments.add(seg.points.toMutableList())
                    }
                }
                val lastPt = activeSegments.lastOrNull()?.lastOrNull()
                if (lastPt != null) {
                    lastRawLat = lastPt.lat
                    lastRawLon = lastPt.lon
                    lastRawFixWallMs = lastPt.timestampMs
                }
            }
        }
    }

    private fun enforceFifoCapLocked() {
        var total = activeSegments.sumOf { it.size }
        while (total > maxDailyPoints && activeSegments.isNotEmpty()) {
            val firstSeg = activeSegments.first()
            if (firstSeg.isNotEmpty()) {
                firstSeg.removeAt(0)
                total--
            }
            if (firstSeg.isEmpty()) {
                activeSegments.removeAt(0)
            }
        }
    }

    private fun persistLocked(resortId: String, skiDay: String) {
        if (!breadcrumbsDir.exists()) {
            breadcrumbsDir.mkdirs()
        }
        val target = trackFile(resortId, skiDay)
        val tmp = File(breadcrumbsDir, "${target.name}.tmp")
        val payload = PersistedBreadcrumbTrack(
            resortId = resortId,
            localSkiDay = skiDay,
            segments = activeSegments.filter { it.isNotEmpty() }.map { BreadcrumbSegment(it.toList()) }
        )
        tmp.writeText(json.encodeToString(payload), Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private fun pruneExpiredFilesLocked(currentSkiDay: String) {
        if (!breadcrumbsDir.isDirectory) return
        val files = breadcrumbsDir.listFiles() ?: return
        for (file in files) {
            if (!file.isFile) continue
            if (file.name.endsWith(".tmp")) {
                file.delete()
                continue
            }
            val parsedDay = extractSkiDayFromFileName(file.name)
                ?: runCatching {
                    json.decodeFromString<PersistedBreadcrumbTrack>(file.readText(Charsets.UTF_8)).localSkiDay
                }.getOrNull()
            if (parsedDay != currentSkiDay) {
                file.delete()
            }
        }
    }

    private fun emitSnapshotLocked(): BreadcrumbSnapshot {
        val segs = activeSegments.filter { it.isNotEmpty() }.map { BreadcrumbSegment(it.toList()) }
        val total = segs.sumOf { it.points.size }
        val snap = BreadcrumbSnapshot(
            resortId = activeResortId,
            localSkiDay = activeSkiDay,
            segments = segs,
            totalPointCount = total
        )
        _snapshot.value = snap
        return snap
    }

    private fun trackFile(resortId: String, skiDay: String): File {
        val safeResort = resortId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(breadcrumbsDir, "${safeResort}__${skiDay}.json")
    }

    private fun extractSkiDayFromFileName(name: String): String? {
        if (!name.endsWith(".json")) return null
        val sepIdx = name.lastIndexOf("__")
        if (sepIdx < 0) return null
        val day = name.substring(sepIdx + 2, name.length - 5)
        return day.takeIf { SKI_DAY_REGEX.matches(it) }
    }

    private fun isStatelessValidFix(location: Location): Boolean {
        val lat = location.latitude
        val lon = location.longitude
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
            return false
        }
        if (location.provider == LocationManager.NETWORK_PROVIDER) {
            return false
        }
        return location.hasAccuracy() &&
            location.accuracy.isFinite() &&
            location.accuracy >= 0f &&
            location.accuracy <= LocationJumpGuard.DEFAULT_MAX_ACCURACY_M
    }

    companion object {
        const val DIR_NAME = "breadcrumbs"
        const val ROLLOVER_HOUR_LOCAL = 4
        const val DEFAULT_MIN_STEP_M = 6.0
        const val DEFAULT_COLLINEAR_TOLERANCE_M = 1.8
        const val DEFAULT_MAX_GAP_MS = 45_000L
        const val DEFAULT_MAX_GAP_M = 200.0
        const val DEFAULT_RESORT_BBOX_PAD_DEG = 0.02
        const val BUCKET_0_MAX_AGE_MS = 30 * 60_000L
        const val BUCKET_1_MAX_AGE_MS = 90 * 60_000L
        const val BUCKET_2_MAX_AGE_MS = 180 * 60_000L
        const val DEFAULT_MAX_DAILY_POINTS = 3_000
        private val SKI_DAY_REGEX = Regex("""^\d{4}-\d{2}-\d{2}$""")

        internal fun isWithinBreadcrumbBounds(
            lat: Double,
            lon: Double,
            bbox: List<Double>?,
            paddingDegrees: Double = DEFAULT_RESORT_BBOX_PAD_DEG
        ): Boolean {
            if (!lat.isFinite() || !lon.isFinite()) return false
            if (bbox == null || bbox.size < 4) return true
            val minLon = bbox[0] - paddingDegrees
            val minLat = bbox[1] - paddingDegrees
            val maxLon = bbox[2] + paddingDegrees
            val maxLat = bbox[3] + paddingDegrees
            return lat in minLat..maxLat && lon in minLon..maxLon
        }
    }
}
