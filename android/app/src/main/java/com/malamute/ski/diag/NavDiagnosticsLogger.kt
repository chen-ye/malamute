package com.malamute.ski.diag

import android.content.Context
import com.malamute.ski.nav.LocationJumpEvent
import com.malamute.ski.routing.RouteSearchResult
import com.malamute.ski.routing.SkiRoute
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
enum class NavDiagEventType {
    PREVIEW_ROUTE,
    PREVIEW_NO_ROUTE,
    NAV_START,
    AUTO_REROUTE_OK,
    AUTO_REROUTE_FAILED,
    MANUAL_DETOUR_OK,
    MANUAL_DETOUR_FAILED,
    GPS_JUMP_REJECTED,
    NAV_END
}

@Serializable
data class NavDiagEntry(
    val timestampMs: Long,
    val eventType: NavDiagEventType,
    val resortId: String? = null,
    val routeUuid: String? = null,
    val destinationLabel: String? = null,
    val tradeOff: String? = null,
    val durationSeconds: Double? = null,
    val distanceMeters: Double? = null,
    val liftCount: Int? = null,
    val stepCount: Int? = null,
    val failureReason: String? = null,
    val detail: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val jumpDistanceM: Double? = null,
    val jumpSpeedMps: Double? = null,
    val accuracyM: Float? = null,
    val isFailure: Boolean = false
)

data class NavDiagSummary(
    val totalEvents: Int,
    val failureCount: Int,
    val gpsJumpRejectedCount: Int,
    val totalBytes: Long,
    val countsByType: Map<NavDiagEventType, Int>,
    val lastEventTimestampMs: Long?,
    val lastFailureTimestampMs: Long?
)

/**
 * Thread-safe bounded `2 x 256 KB` JSONL ring buffer for navigation & routing diagnostics
 * under `context.noBackupFilesDir/diagnostics/`.
 */
class NavDiagnosticsLogger(
    private val diagnosticsDir: File,
    private val maxSegmentBytes: Long = MAX_SEGMENT_BYTES,
    private val previewDebounceMs: Long = DEFAULT_PREVIEW_DEBOUNCE_MS,
    private val clockMillisProvider: () -> Long = System::currentTimeMillis
) {
    constructor(context: Context) : this(
        diagnosticsDir = File(context.applicationContext.noBackupFilesDir, DIR_NAME)
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    private val lock = Any()
    private val currentFile = File(diagnosticsDir, CURRENT_FILE_NAME)
    private val prevFile = File(diagnosticsDir, PREVIOUS_FILE_NAME)

    private var lastPreviewKey: String? = null
    private var lastPreviewTimestampMs: Long = Long.MIN_VALUE

    fun logPreviewResult(
        resortId: String?,
        destinationLabel: String?,
        result: RouteSearchResult,
        isBackgroundProbe: Boolean = false,
        lat: Double? = null,
        lon: Double? = null
    ) {
        if (isBackgroundProbe) return
        val now = clockMillisProvider()
        val firstRoute = result.routes.firstOrNull()
        if (firstRoute == null) {
            appendEntry(
                NavDiagEntry(
                    timestampMs = now,
                    eventType = NavDiagEventType.PREVIEW_NO_ROUTE,
                    resortId = resortId,
                    destinationLabel = destinationLabel,
                    failureReason = result.failureReason ?: "No open route",
                    lat = lat,
                    lon = lon,
                    isFailure = true
                )
            )
            return
        }

        val sigKey = "${resortId.orEmpty()}|${destinationLabel.orEmpty()}|${firstRoute.canonicalEntitySignature.joinToString(",")}"
        synchronized(lock) {
            if (sigKey == lastPreviewKey &&
                lastPreviewTimestampMs != Long.MIN_VALUE &&
                (now - lastPreviewTimestampMs) < previewDebounceMs
            ) {
                return
            }
            lastPreviewKey = sigKey
            lastPreviewTimestampMs = now
        }

        appendEntry(
            NavDiagEntry(
                timestampMs = now,
                eventType = NavDiagEventType.PREVIEW_ROUTE,
                resortId = resortId,
                destinationLabel = destinationLabel,
                tradeOff = firstRoute.tradeOff.name,
                durationSeconds = firstRoute.totalDurationSeconds,
                distanceMeters = firstRoute.totalDistanceMeters,
                liftCount = firstRoute.liftCount,
                stepCount = firstRoute.steps.size,
                detail = "cards=${result.routes.size}",
                lat = lat,
                lon = lon,
                isFailure = false
            )
        )
    }

    fun logNavStart(
        resortId: String?,
        routeUuid: String,
        route: SkiRoute,
        detail: String? = null
    ) {
        appendEntry(
            NavDiagEntry(
                timestampMs = clockMillisProvider(),
                eventType = NavDiagEventType.NAV_START,
                resortId = resortId,
                routeUuid = routeUuid,
                destinationLabel = route.destinationLabel,
                tradeOff = route.tradeOff.name,
                durationSeconds = route.totalDurationSeconds,
                distanceMeters = route.totalDistanceMeters,
                liftCount = route.liftCount,
                stepCount = route.steps.size,
                detail = detail,
                isFailure = false
            )
        )
    }

    fun logAutoRerouteOk(
        resortId: String?,
        routeUuid: String,
        route: SkiRoute,
        quietSwitch: Boolean = false
    ) {
        appendEntry(
            NavDiagEntry(
                timestampMs = clockMillisProvider(),
                eventType = NavDiagEventType.AUTO_REROUTE_OK,
                resortId = resortId,
                routeUuid = routeUuid,
                destinationLabel = route.destinationLabel,
                tradeOff = route.tradeOff.name,
                durationSeconds = route.totalDurationSeconds,
                distanceMeters = route.totalDistanceMeters,
                liftCount = route.liftCount,
                stepCount = route.steps.size,
                detail = if (quietSwitch) "quiet_line_switch" else null,
                isFailure = false
            )
        )
    }

    fun logAutoRerouteFailed(
        resortId: String?,
        routeUuid: String?,
        destinationLabel: String?,
        reason: String,
        lat: Double? = null,
        lon: Double? = null
    ) {
        appendEntry(
            NavDiagEntry(
                timestampMs = clockMillisProvider(),
                eventType = NavDiagEventType.AUTO_REROUTE_FAILED,
                resortId = resortId,
                routeUuid = routeUuid,
                destinationLabel = destinationLabel,
                failureReason = reason,
                lat = lat,
                lon = lon,
                isFailure = true
            )
        )
    }

    fun logManualDetourOk(
        resortId: String?,
        routeUuid: String,
        route: SkiRoute,
        avoidedName: String?
    ) {
        appendEntry(
            NavDiagEntry(
                timestampMs = clockMillisProvider(),
                eventType = NavDiagEventType.MANUAL_DETOUR_OK,
                resortId = resortId,
                routeUuid = routeUuid,
                destinationLabel = route.destinationLabel,
                tradeOff = route.tradeOff.name,
                durationSeconds = route.totalDurationSeconds,
                distanceMeters = route.totalDistanceMeters,
                liftCount = route.liftCount,
                stepCount = route.steps.size,
                detail = avoidedName?.let { "avoided=$it" },
                isFailure = false
            )
        )
    }

    fun logManualDetourFailed(
        resortId: String?,
        routeUuid: String?,
        destinationLabel: String?,
        reason: String
    ) {
        appendEntry(
            NavDiagEntry(
                timestampMs = clockMillisProvider(),
                eventType = NavDiagEventType.MANUAL_DETOUR_FAILED,
                resortId = resortId,
                routeUuid = routeUuid,
                destinationLabel = destinationLabel,
                failureReason = reason,
                isFailure = true
            )
        )
    }

    fun logGpsJumpRejected(
        resortId: String?,
        jumpEvent: LocationJumpEvent
    ) {
        appendEntry(
            NavDiagEntry(
                timestampMs = clockMillisProvider(),
                eventType = NavDiagEventType.GPS_JUMP_REJECTED,
                resortId = resortId,
                detail = "${jumpEvent.reason.name}:${jumpEvent.provider.orEmpty()}",
                lat = jumpEvent.lat,
                lon = jumpEvent.lon,
                jumpDistanceM = jumpEvent.distanceFromAnchorM,
                jumpSpeedMps = jumpEvent.impliedSpeedMps,
                accuracyM = jumpEvent.accuracyM,
                isFailure = false
            )
        )
    }

    fun logNavEnd(
        resortId: String?,
        routeUuid: String?,
        destinationLabel: String?,
        elapsedSeconds: Double? = null,
        rerouteCount: Int? = null,
        detail: String? = null
    ) {
        val summaryDetail = buildString {
            if (rerouteCount != null) append("reroutes=$rerouteCount")
            if (!detail.isNullOrBlank()) {
                if (isNotEmpty()) append(" ")
                append(detail)
            }
        }.ifBlank { null }

        appendEntry(
            NavDiagEntry(
                timestampMs = clockMillisProvider(),
                eventType = NavDiagEventType.NAV_END,
                resortId = resortId,
                routeUuid = routeUuid,
                destinationLabel = destinationLabel,
                durationSeconds = elapsedSeconds,
                detail = summaryDetail,
                isFailure = false
            )
        )
    }

    fun recentFailures(limit: Int = 20): List<NavDiagEntry> {
        if (limit <= 0) return emptyList()
        val entries = synchronized(lock) { readAllEntriesLocked() }
        return entries
            .asReversed()
            .filter { it.isFailure || it.eventType in FAILURE_TYPES }
            .take(limit)
    }

    fun allEntries(): List<NavDiagEntry> = synchronized(lock) {
        readAllEntriesLocked()
    }

    fun summary(): NavDiagSummary = synchronized(lock) {
        val entries = readAllEntriesLocked()
        val counts = HashMap<NavDiagEventType, Int>()
        var failureCount = 0
        var gpsJumpCount = 0
        var lastTs: Long? = null
        var lastFailureTs: Long? = null
        for (e in entries) {
            counts[e.eventType] = (counts[e.eventType] ?: 0) + 1
            lastTs = e.timestampMs
            if (e.isFailure || e.eventType in FAILURE_TYPES) {
                failureCount++
                lastFailureTs = e.timestampMs
            }
            if (e.eventType == NavDiagEventType.GPS_JUMP_REJECTED) {
                gpsJumpCount++
            }
        }
        val bytes = (if (prevFile.isFile) prevFile.length() else 0L) +
            (if (currentFile.isFile) currentFile.length() else 0L)
        NavDiagSummary(
            totalEvents = entries.size,
            failureCount = failureCount,
            gpsJumpRejectedCount = gpsJumpCount,
            totalBytes = bytes,
            countsByType = counts,
            lastEventTimestampMs = lastTs,
            lastFailureTimestampMs = lastFailureTs
        )
    }

    fun exportLogToCache(cacheDir: File): File = synchronized(lock) {
        val exportDir = File(cacheDir, DIR_NAME)
        if (!exportDir.exists()) exportDir.mkdirs()
        val outFile = File(exportDir, EXPORT_FILE_NAME)
        outFile.outputStream().use { out ->
            if (prevFile.isFile) {
                prevFile.inputStream().use { it.copyTo(out) }
            }
            if (currentFile.isFile) {
                currentFile.inputStream().use { it.copyTo(out) }
            }
        }
        outFile
    }

    fun clear() {
        synchronized(lock) {
            if (currentFile.exists()) currentFile.delete()
            if (prevFile.exists()) prevFile.delete()
            lastPreviewKey = null
            lastPreviewTimestampMs = Long.MIN_VALUE
        }
    }

    internal fun appendEntry(entry: NavDiagEntry) {
        val boundedEntry = boundEntrySize(entry)
        val lineBytes = (json.encodeToString(boundedEntry) + "\n").toByteArray(Charsets.UTF_8)
        synchronized(lock) {
            if (!diagnosticsDir.exists()) {
                diagnosticsDir.mkdirs()
            }
            val curLen = if (currentFile.isFile) currentFile.length() else 0L
            if (curLen > 0L && curLen + lineBytes.size > maxSegmentBytes) {
                rotateLocked()
            }
            currentFile.appendBytes(lineBytes)
        }
    }

    private fun boundEntrySize(entry: NavDiagEntry): NavDiagEntry {
        val maxFieldChars = 1024
        val cappedReason = entry.failureReason?.take(maxFieldChars)
        val cappedDetail = entry.detail?.take(maxFieldChars)
        val cappedLabel = entry.destinationLabel?.take(256)
        return if (cappedReason !== entry.failureReason ||
            cappedDetail !== entry.detail ||
            cappedLabel !== entry.destinationLabel
        ) {
            entry.copy(
                failureReason = cappedReason,
                detail = cappedDetail,
                destinationLabel = cappedLabel
            )
        } else {
            entry
        }
    }

    private fun rotateLocked() {
        if (prevFile.exists()) {
            prevFile.delete()
        }
        if (currentFile.exists()) {
            if (!currentFile.renameTo(prevFile)) {
                currentFile.copyTo(prevFile, overwrite = true)
                currentFile.delete()
            }
        }
    }

    private fun readAllEntriesLocked(): List<NavDiagEntry> {
        val out = ArrayList<NavDiagEntry>()
        for (file in listOf(prevFile, currentFile)) {
            if (!file.isFile) continue
            file.forEachLine(Charsets.UTF_8) { rawLine ->
                val line = rawLine.trim()
                if (line.isNotEmpty()) {
                    runCatching { json.decodeFromString<NavDiagEntry>(line) }
                        .getOrNull()
                        ?.let(out::add)
                }
            }
        }
        return out
    }

    companion object {
        const val DIR_NAME = "diagnostics"
        const val CURRENT_FILE_NAME = "nav_diag_current.jsonl"
        const val PREVIOUS_FILE_NAME = "nav_diag_prev.jsonl"
        const val EXPORT_FILE_NAME = "malamute-nav-log.jsonl"
        const val MAX_SEGMENT_BYTES = 256L * 1024L
        const val DEFAULT_PREVIEW_DEBOUNCE_MS = 1_500L

        private val FAILURE_TYPES = setOf(
            NavDiagEventType.PREVIEW_NO_ROUTE,
            NavDiagEventType.AUTO_REROUTE_FAILED,
            NavDiagEventType.MANUAL_DETOUR_FAILED
        )
    }
}
