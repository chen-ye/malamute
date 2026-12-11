package com.malamute.ski

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.malamute.ski.diag.NavDiagEventType
import com.malamute.ski.diag.NavDiagnosticsLogger
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.nav.BreadcrumbTracker
import com.malamute.ski.nav.CueEvent
import com.malamute.ski.nav.CueType
import com.malamute.ski.nav.GarminNotificationManager
import com.malamute.ski.nav.HardwareLocationDataSource
import com.malamute.ski.nav.JumpRejectionReason
import com.malamute.ski.nav.LocationGuardDecision
import com.malamute.ski.nav.LocationJumpEvent
import com.malamute.ski.nav.LocationJumpGuard
import com.malamute.ski.nav.MalamuteNavService
import com.malamute.ski.nav.ResortBoundedLocationSource
import com.malamute.ski.nav.ServiceMode
import com.malamute.ski.nav.SkiLocationProvider
import com.malamute.ski.routing.RouteSearchResult
import com.malamute.ski.settings.MalamutePreferencesStore
import com.malamute.ski.settings.MalamuteSettings
import com.stadiamaps.ferrostar.core.location.NavigationLocationProviding
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Wave20BBackendCoreUnitTest {

    private lateinit var app: Application
    private lateinit var notificationManager: NotificationManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        MalamuteNavService.stop(app)
        notificationManager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        shadowOf(app).denyPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS
        )
        notificationManager.cancelAll()
        app.getSharedPreferences("malamute_settings_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun makeFix(
        provider: String = LocationManager.GPS_PROVIDER,
        lat: Double,
        lon: Double,
        accuracyM: Float? = 6.0f,
        elapsedNanos: Long = 100_000_000_000L,
        timeMs: Long = 1_765_000_000_000L,
        speedMps: Float? = null,
        bearingDeg: Float? = null,
        altitudeM: Double? = null
    ): Location = Location(provider).apply {
        latitude = lat
        longitude = lon
        time = timeMs
        elapsedRealtimeNanos = elapsedNanos
        if (accuracyM != null) accuracy = accuracyM
        if (speedMps != null) speed = speedMps
        if (bearingDeg != null) bearing = bearingDeg
        if (altitudeM != null) altitude = altitudeM
    }

    @Test
    fun locationJumpGuardRejectsBadFixesSuppressesGlitchAndReanchorsAfterTwoConsistentFixes() {
        var nowNanos = 100_000_000_000L
        val jumpEvents = mutableListOf<LocationJumpEvent>()
        val guard = LocationJumpGuard(
            nowElapsedNanosProvider = { nowNanos },
            onJumpRejected = { jumpEvents += it }
        )

        // 1. Missing accuracy, poor accuracy (>35m), NETWORK_PROVIDER, stale (>15s), missing elapsedRealtimeNanos
        val missingAcc = makeFix(lat = 37.6400, lon = -119.0350, accuracyM = null, elapsedNanos = nowNanos)
        assertEquals(
            JumpRejectionReason.MISSING_ACCURACY,
            (guard.evaluate(missingAcc) as LocationGuardDecision.Rejected).event.reason
        )

        val poorAcc = makeFix(lat = 37.6400, lon = -119.0350, accuracyM = 36.0f, elapsedNanos = nowNanos)
        assertEquals(
            JumpRejectionReason.POOR_ACCURACY,
            (guard.evaluate(poorAcc) as LocationGuardDecision.Rejected).event.reason
        )

        val netLoc = makeFix(
            provider = LocationManager.NETWORK_PROVIDER,
            lat = 37.6400,
            lon = -119.0350,
            accuracyM = 10.0f,
            elapsedNanos = nowNanos
        )
        assertEquals(
            JumpRejectionReason.NETWORK_PROVIDER_DISALLOWED,
            (guard.evaluate(netLoc) as LocationGuardDecision.Rejected).event.reason
        )

        val staleLoc = makeFix(
            lat = 37.6400,
            lon = -119.0350,
            accuracyM = 8.0f,
            elapsedNanos = nowNanos - 16_000_000_000L
        )
        assertEquals(
            JumpRejectionReason.STALE_FIX,
            (guard.evaluate(staleLoc) as LocationGuardDecision.Rejected).event.reason
        )

        val zeroElapsed = makeFix(lat = 37.6400, lon = -119.0350, accuracyM = 8.0f, elapsedNanos = 0L)
        assertEquals(
            JumpRejectionReason.MISSING_ELAPSED_TIME,
            (guard.evaluate(zeroElapsed) as LocationGuardDecision.Rejected).event.reason
        )

        // 2. Establish anchor at Mammoth (37.6400, -119.0350), accuracy=35.0f edge passes
        val anchor = makeFix(lat = 37.6400, lon = -119.0350, accuracyM = 35.0f, elapsedNanos = nowNanos)
        assertTrue(guard.evaluate(anchor) is LocationGuardDecision.Accepted)

        // Non-monotonic chronological check
        val outOfOrder = makeFix(lat = 37.6401, lon = -119.0350, accuracyM = 5.0f, elapsedNanos = nowNanos - 500_000_000L)
        assertEquals(
            JumpRejectionReason.NON_MONOTONIC_ELAPSED_TIME,
            (guard.evaluate(outOfOrder) as LocationGuardDecision.Rejected).event.reason
        )

        // Normal downhill ski move (~20 m/s for 5s = ~100 m) accepted
        nowNanos += 5_000_000_000L
        val normalMove = makeFix(lat = 37.6409, lon = -119.0350, accuracyM = 6.0f, elapsedNanos = nowNanos)
        assertTrue(guard.evaluate(normalMove) is LocationGuardDecision.Accepted)
        assertTrue(jumpEvents.isEmpty())

        // 3. Single off-mountain teleport (> 250m & > 42 m/s within <= 30s) -> rejected + callback invoked
        nowNanos += 2_000_000_000L
        val glitchMtView = makeFix(lat = 37.3861, lon = -122.0839, accuracyM = 12.0f, elapsedNanos = nowNanos)
        val glitchRes = guard.evaluate(glitchMtView) as LocationGuardDecision.Rejected
        assertEquals(JumpRejectionReason.UNCORROBORATED_JUMP, glitchRes.event.reason)
        assertEquals(1, jumpEvents.size)
        assertTrue(jumpEvents.first().distanceFromAnchorM!! > 250_000.0)
        assertTrue(jumpEvents.first().impliedSpeedMps!! > 42.0)

        // Recovery back at Mammoth -> accepted without re-anchor
        nowNanos += 1_000_000_000L
        val backOnMountain = makeFix(lat = 37.6410, lon = -119.0350, accuracyM = 6.0f, elapsedNanos = nowNanos)
        assertTrue(guard.evaluate(backOnMountain) is LocationGuardDecision.Accepted)

        // 4. Two inconsistent jumps (> 120m apart) -> both rejected
        nowNanos += 2_000_000_000L
        val jumpA = makeFix(lat = 37.7000, lon = -119.0350, accuracyM = 8.0f, elapsedNanos = nowNanos)
        assertTrue(guard.evaluate(jumpA) is LocationGuardDecision.Rejected)
        nowNanos += 2_000_000_000L
        val jumpB = makeFix(lat = 37.7050, lon = -119.0350, accuracyM = 8.0f, elapsedNanos = nowNanos) // ~555m from jumpA
        assertTrue(guard.evaluate(jumpB) is LocationGuardDecision.Rejected)
        assertEquals(3, jumpEvents.size)

        // 5. Two consecutive consistent fixes (<= 120m apart) corroborate and re-anchor!
        nowNanos += 2_000_000_000L
        val corrob1 = makeFix(lat = 37.6500, lon = -119.0400, accuracyM = 8.0f, elapsedNanos = nowNanos) // > 250m from anchor & jumpB
        assertTrue(guard.evaluate(corrob1) is LocationGuardDecision.Rejected)
        nowNanos += 2_000_000_000L
        val corrob2 = makeFix(lat = 37.6504, lon = -119.0400, accuracyM = 8.0f, elapsedNanos = nowNanos) // ~44m from corrob1
        val reanchorDecision = guard.evaluate(corrob2) as LocationGuardDecision.Accepted
        assertTrue("Expected reanchored=true on 2nd consistent fix", reanchorDecision.reanchored)
        assertEquals(37.6504, reanchorDecision.location.latitude, 1e-6)
    }

    @Test
    fun hardwareLastLocationLiveFusedGateAndResortBoundedPaddingWork() = runBlocking {
        withTimeout(6_000L) {
            shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
            val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val shadowLm = shadowOf(lm)
            shadowLm.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
            shadowLm.setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                shadowLm.setProviderEnabled(LocationManager.FUSED_PROVIDER, true)
            }

            var nowNanos = 500_000_000_000L
            val ds = HardwareLocationDataSource(
                context = app,
                fusedFallbackDelayMs = 80L,
                nowElapsedNanosProvider = { nowNanos }
            )

            // 1. lastLocation rejects NETWORK_PROVIDER, accuracy > 35f, and >120s stale GPS
            shadowLm.setLastKnownLocation(
                LocationManager.NETWORK_PROVIDER,
                makeFix(LocationManager.NETWORK_PROVIDER, 37.38, -122.08, 10f, nowNanos)
            )
            shadowLm.setLastKnownLocation(
                LocationManager.GPS_PROVIDER,
                makeFix(LocationManager.GPS_PROVIDER, 37.64, -119.03, 50f, nowNanos) // accuracy > 35f
            )
            assertNull("Must reject poor accuracy and NETWORK_PROVIDER in lastLocation", ds.lastLocation())

            shadowLm.setLastKnownLocation(
                LocationManager.GPS_PROVIDER,
                makeFix(LocationManager.GPS_PROVIDER, 37.64, -119.03, 10f, nowNanos - 125_000_000_000L) // >120s old
            )
            assertNull("Must reject >120s stale GPS in lastLocation", ds.lastLocation())

            shadowLm.setLastKnownLocation(
                LocationManager.GPS_PROVIDER,
                makeFix(LocationManager.GPS_PROVIDER, 37.642, -119.035, 8f, nowNanos - 60_000_000_000L) // 60s old
            )
            val validLast = ds.lastLocation()
            assertNotNull(validLast)
            assertEquals(37.642, validLast!!.latitude, 1e-6)

            // 2. ResortBoundedLocationSource enforces tightened 0.15 deg padding (~16 km)
            val bbox = listOf(-119.06, 37.61, -119.00, 37.66)
            val dummyUpstream = object : NavigationLocationProviding {
                private val flow = MutableSharedFlow<Location>(extraBufferCapacity = 8)
                override suspend fun lastLocation(): Location? = null
                override fun locationUpdates(intervalMillis: Long): Flow<Location> = flow
            }
            val bounded = ResortBoundedLocationSource(
                upstream = object : NavigationLocationProviding {
                    override suspend fun lastLocation(): Location? =
                        makeFix(lat = 37.66 + 0.20, lon = -119.03, accuracyM = 6f, elapsedNanos = nowNanos)

                    override fun locationUpdates(intervalMillis: Long): Flow<Location> =
                        dummyUpstream.locationUpdates(intervalMillis)
                },
                bboxProvider = { bbox }
            )
            assertNull("0.20 deg outside bbox must be rejected by 0.15 deg padding", bounded.lastLocation())

            val boundedIn = ResortBoundedLocationSource(
                upstream = object : NavigationLocationProviding {
                    override suspend fun lastLocation(): Location? =
                        makeFix(lat = 37.66 + 0.10, lon = -119.03, accuracyM = 6f, elapsedNanos = nowNanos)

                    override fun locationUpdates(intervalMillis: Long): Flow<Location> =
                        dummyUpstream.locationUpdates(intervalMillis)
                },
                bboxProvider = { bbox }
            )
            assertNotNull("0.10 deg outside bbox must be accepted by 0.15 deg padding", boundedIn.lastLocation())

            // 3. Live collection: NETWORK_PROVIDER never receives updates, FUSED_PROVIDER only after timeout,
            //    and clean GNSS fix unregisters FUSED_PROVIDER
            val providerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val provider = SkiLocationProvider(
                upstream = ds,
                scope = providerScope,
                jumpGuard = LocationJumpGuard(nowElapsedNanosProvider = { nowNanos })
            )
            val collected = mutableListOf<Location>()
            val job = providerScope.launch {
                provider.rawLocationUpdates.collect { loc ->
                    synchronized(collected) { collected += loc }
                }
            }

            while (shadowLm.locationUpdateListeners.isEmpty()) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(10L)
            }
            // Wait past 80ms fallback timeout so FUSED_PROVIDER registers
            delay(150L)
            shadowOf(Looper.getMainLooper()).idle()
            val fusedFix = makeFix(
                provider = LocationManager.FUSED_PROVIDER,
                lat = 37.6410,
                lon = -119.0350,
                accuracyM = 12f,
                elapsedNanos = nowNanos
            )
            shadowLm.simulateLocation(fusedFix)
            shadowOf(Looper.getMainLooper()).idle()

            val deadline1 = System.currentTimeMillis() + 2_000L
            while (synchronized(collected) { collected.isEmpty() } && System.currentTimeMillis() < deadline1) {
                delay(10L)
            }
            assertEquals(1, synchronized(collected) { collected.size })

            // Deliver clean GNSS fix -> accepted and suppresses/unregisters FUSED_PROVIDER
            nowNanos += 2_000_000_000L
            val cleanGps = makeFix(
                provider = LocationManager.GPS_PROVIDER,
                lat = 37.6412,
                lon = -119.0351,
                accuracyM = 5f,
                elapsedNanos = nowNanos
            )
            shadowLm.simulateLocation(cleanGps)
            shadowOf(Looper.getMainLooper()).idle()

            val deadline2 = System.currentTimeMillis() + 2_000L
            while (synchronized(collected) { collected.size < 2 } && System.currentTimeMillis() < deadline2) {
                delay(10L)
            }
            assertEquals(2, synchronized(collected) { collected.size })

            // Inject off-mountain jump via GPS_PROVIDER -> LocationJumpGuard drops it upstream of SkiLocationProvider
            nowNanos += 1_000_000_000L
            val jumpFix = makeFix(
                provider = LocationManager.GPS_PROVIDER,
                lat = 37.3861,
                lon = -122.0839,
                accuracyM = 8f,
                elapsedNanos = nowNanos
            )
            shadowLm.simulateLocation(jumpFix)
            shadowOf(Looper.getMainLooper()).idle()
            delay(60L)
            assertEquals(2, synchronized(collected) { collected.size })
            assertEquals(37.6412, provider.latestRawLocation.value!!.latitude, 1e-6)

            job.cancel()
            provider.close()
            providerScope.cancel()
        }
    }

    @Test
    fun navDiagnosticsLoggerRotatesBoundedRingExportsAndResolvesFileProviderUri() {
        val tempRoot = Files.createTempDirectory("malamute-diag-test").toFile()
        try {
            var nowMs = 1_765_000_000_000L
            val diagDir = File(tempRoot, "diagnostics")
            val logger = NavDiagnosticsLogger(
                diagnosticsDir = diagDir,
                maxSegmentBytes = 4096L, // bounded 2 x 4 KB ring so all 10 baseline events stay before concurrent burst rotation
                previewDebounceMs = 1_500L,
                clockMillisProvider = { nowMs }
            )

            // 1. Background probe excluded; PREVIEW_ROUTE debounced inside 1500ms window
            val sampleRes = RouteSearchResult(routes = emptyList(), failureReason = "No open route within Green difficulty cap")
            logger.logPreviewResult("mammoth", "Base", sampleRes, isBackgroundProbe = true)
            assertEquals(0, logger.summary().totalEvents)

            val fakeRoute = com.malamute.ski.routing.SkiRoute(
                tradeOff = com.malamute.ski.routing.RouteTradeOff.FASTEST,
                destinationLabel = "Main Lodge",
                steps = emptyList(),
                geometry = emptyList(),
                canonicalEntitySignature = listOf("piste:1"),
                totalDurationSeconds = 120.0,
                totalDistanceMeters = 900.0,
                verticalDropMeters = 200.0,
                liftCount = 0,
                maxDifficulty = com.malamute.ski.graph.DifficultyTier.BLUE,
                rawMaxDifficulty = RawDifficulty.BLUE,
                legRibbons = emptyList(),
                edgeIdsUsed = emptyList()
            )
            logger.logPreviewResult("mammoth", "Main Lodge", RouteSearchResult(listOf(fakeRoute)))
            nowMs += 500L
            logger.logPreviewResult("mammoth", "Main Lodge", RouteSearchResult(listOf(fakeRoute))) // debounced
            assertEquals(1, logger.summary().countsByType[NavDiagEventType.PREVIEW_ROUTE])

            nowMs += 2_000L
            logger.logPreviewResult("mammoth", "Main Lodge", RouteSearchResult(listOf(fakeRoute))) // after debounce
            assertEquals(2, logger.summary().countsByType[NavDiagEventType.PREVIEW_ROUTE])

            // 2. Log failures, jump rejections, nav start/end, manual detours
            logger.logPreviewResult("mammoth", "Locked Bowl", sampleRes)
            logger.logNavStart("mammoth", "r-1", fakeRoute)
            logger.logAutoRerouteOk("mammoth", "r-2", fakeRoute, quietSwitch = true)
            logger.logAutoRerouteFailed("mammoth", "r-2", "Main Lodge", "Off-resort jump")
            logger.logManualDetourOk("mammoth", "r-3", fakeRoute, "Stump Alley")
            logger.logManualDetourFailed("mammoth", "r-3", "Main Lodge", "All alternates closed")
            logger.logGpsJumpRejected(
                "mammoth",
                LocationJumpEvent(JumpRejectionReason.UNCORROBORATED_JUMP, 37.38, -122.08, "gps", 10f, 100L, 280_000.0, 140_000.0)
            )
            logger.logNavEnd("mammoth", "r-3", "Main Lodge", elapsedSeconds = 420.0, rerouteCount = 1)

            val failures = logger.recentFailures(10)
            assertEquals(3, failures.size)
            assertEquals(NavDiagEventType.MANUAL_DETOUR_FAILED, failures[0].eventType)
            assertEquals(NavDiagEventType.AUTO_REROUTE_FAILED, failures[1].eventType)
            assertEquals(NavDiagEventType.PREVIEW_NO_ROUTE, failures[2].eventType)
            assertEquals(1, logger.summary().gpsJumpRejectedCount)

            // 3. Thread-safe concurrent burst rotates bounded 2 x maxSegmentBytes ring cleanly
            val pool = Executors.newFixedThreadPool(4)
            val latch = CountDownLatch(40)
            repeat(40) { i ->
                pool.execute {
                    try {
                        logger.logAutoRerouteFailed("mammoth", "r-$i", "Destination $i", "Burst failure $i padding-text-0123456789")
                    } finally {
                        latch.countDown()
                    }
                }
            }
            assertTrue(latch.await(5, TimeUnit.SECONDS))
            pool.shutdown()

            val summary = logger.summary()
            assertTrue("Expected totalBytes <= 2 * 4096 + slack, got ${summary.totalBytes}", summary.totalBytes <= 8192L + 512L)
            assertTrue(File(diagDir, NavDiagnosticsLogger.CURRENT_FILE_NAME).isFile)
            assertTrue(File(diagDir, NavDiagnosticsLogger.PREVIOUS_FILE_NAME).isFile)

            // 4. Export to app.cacheDir and resolve FileProvider URI
            val exported = logger.exportLogToCache(app.cacheDir)
            assertTrue(exported.isFile && exported.length() > 0L)
            assertEquals("diagnostics", exported.parentFile?.name)
            assertEquals("malamute-nav-log.jsonl", exported.name)
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", exported)
            assertEquals("content", uri.scheme)
            assertTrue(uri.toString().contains("malamute-nav-log.jsonl"))

            // Tight file_paths.xml must refuse sharing sibling files outside diagnostics/
            val outsideFile = File(app.cacheDir, "outside-secret.txt").apply { writeText("nope") }
            var outsideBlocked = false
            try {
                FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", outsideFile)
            } catch (_: IllegalArgumentException) {
                outsideBlocked = true
            } finally {
                outsideFile.delete()
            }
            assertTrue("FileProvider must reject cache paths outside diagnostics/", outsideBlocked)

            logger.clear()
            assertEquals(0, logger.summary().totalEvents)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun breadcrumbTrackerHandlesRolloverGapsDownsamplingCollinearCompactionAndFifoCap() {
        val tempRoot = Files.createTempDirectory("malamute-bc-test").toFile()
        try {
            val zone = ZoneId.of("America/Los_Angeles")
            var wallMs = LocalDateTime.of(2026, 12, 11, 3, 55).atZone(zone).toInstant().toEpochMilli()
            var monoNanos = 1_000_000_000_000L
            val guard = LocationJumpGuard(nowElapsedNanosProvider = { monoNanos })
            val tracker = BreadcrumbTracker(
                breadcrumbsDir = File(tempRoot, "breadcrumbs"),
                jumpGuard = guard,
                zoneIdProvider = { zone },
                clockMillisProvider = { wallMs }
            )

            // At 03:55 AM Dec 11 -> ski day is 2026-12-10
            assertEquals("2026-12-10", tracker.computeSkiDay(wallMs))
            assertTrue(
                tracker.recordLocation(
                    "mammoth",
                    makeFix(lat = 37.6400, lon = -119.0350, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs)
                )
            )
            assertTrue(File(tempRoot, "breadcrumbs/mammoth__2026-12-10.json").isFile)

            // Cross 04:00 AM rollover -> ski day becomes 2026-12-11 and expired prior day file is deleted!
            wallMs = LocalDateTime.of(2026, 12, 11, 4, 5).atZone(zone).toInstant().toEpochMilli()
            monoNanos += 10_000_000_000L // +10s on mono clock (<= 15s age)
            assertEquals("2026-12-11", tracker.computeSkiDay(wallMs))
            assertTrue(
                tracker.recordLocation(
                    "mammoth",
                    makeFix(lat = 37.6402, lon = -119.0350, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs)
                )
            )
            assertFalse("Prior ski day file must be auto-deleted after 04:00 rollover", File(tempRoot, "breadcrumbs/mammoth__2026-12-10.json").exists())
            assertTrue(File(tempRoot, "breadcrumbs/mammoth__2026-12-11.json").isFile)

            // < 6m step dropped; >= 6m straight collinear points compacted
            val p0Lat = 37.6402
            monoNanos += 2_000_000_000L
            wallMs += 2_000L
            assertFalse(
                "Step < 6m must be skipped",
                tracker.recordLocation("mammoth", makeFix(lat = p0Lat + 0.00002, lon = -119.0350, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs))
            )

            // Move 20m north, then another 20m north on exact same line -> middle point compacts (< 1.8m deviation)
            monoNanos += 3_000_000_000L
            wallMs += 3_000L
            assertTrue(tracker.recordLocation("mammoth", makeFix(lat = p0Lat + 0.00018, lon = -119.0350, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs)))
            assertEquals(2, tracker.snapshot.value.totalPointCount)

            monoNanos += 3_000_000_000L
            wallMs += 3_000L
            assertTrue(tracker.recordLocation("mammoth", makeFix(lat = p0Lat + 0.00036, lon = -119.0350, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs)))
            assertEquals("Collinear middle point must compact cleanly", 2, tracker.snapshot.value.totalPointCount)

            // Sharp 90 deg turn eastward -> retained (not compacted)
            monoNanos += 3_000_000_000L
            wallMs += 3_000L
            assertTrue(tracker.recordLocation("mammoth", makeFix(lat = p0Lat + 0.00036, lon = -119.0345, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs)))
            assertEquals(3, tracker.snapshot.value.totalPointCount)

            // > 45s time gap splits into new segment
            monoNanos += 46_000_000_000L
            wallMs += 46_000L
            assertTrue(tracker.recordLocation("mammoth", makeFix(lat = p0Lat + 0.00050, lon = -119.0345, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs)))
            assertEquals(2, tracker.snapshot.value.segments.size)

            // > 200m spatial gap (after >30s so jump guard accepts) splits into 3rd segment
            monoNanos += 35_000_000_000L
            wallMs += 35_000L
            assertTrue(tracker.recordLocation("mammoth", makeFix(lat = p0Lat + 0.00300, lon = -119.0345, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs)))
            assertEquals(3, tracker.snapshot.value.segments.size)

            // clearToday clears disk file & snapshot
            val cleared = tracker.clearToday("mammoth")
            assertEquals(0, cleared.totalPointCount)
            assertFalse(File(tempRoot, "breadcrumbs/mammoth__2026-12-11.json").exists())

            // FIFO 3,000 pts/day cap
            val fifoTracker = BreadcrumbTracker(
                breadcrumbsDir = File(tempRoot, "bc-fifo"),
                jumpGuard = LocationJumpGuard(nowElapsedNanosProvider = { monoNanos }),
                zoneIdProvider = { zone },
                clockMillisProvider = { wallMs }
            )
            var curLat = 37.6000
            var curLon = -119.0350
            repeat(3_050) { idx ->
                monoNanos += 2_000_000_000L
                wallMs += 2_000L
                // Zigzag east/west every step so points are never collinearly compacted
                curLat += 0.0001
                curLon += if (idx % 2 == 0) 0.0001 else -0.0001
                fifoTracker.recordLocation(
                    "mammoth",
                    makeFix(lat = curLat, lon = curLon, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs)
                )
            }
            assertEquals(3_000, fifoTracker.snapshot.value.totalPointCount)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun settingsStorePersistsPocketTrackingAndBreadcrumbsAndPassiveNavServiceSuppressesChannel2() {
        val store = MalamutePreferencesStore(app)
        val defaults = store.load()
        assertFalse(defaults.pocketTrackingEnabled)
        assertTrue(defaults.showBreadcrumbs)

        store.save(defaults.copy(pocketTrackingEnabled = true, showBreadcrumbs = false))
        val reloaded = store.load()
        assertTrue(reloaded.pocketTrackingEnabled)
        assertFalse(reloaded.showBreadcrumbs)

        store.save(defaults.copy(pocketTrackingEnabled = true, showBreadcrumbs = true))
        val reloadedOn = store.load()
        assertTrue(reloadedOn.pocketTrackingEnabled)
        assertTrue(reloadedOn.showBreadcrumbs)

        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS
        )

        // Start MalamuteNavService in PASSIVE_POCKET mode
        assertTrue(MalamuteNavService.startIfPermitted(app, isForeground = true, mode = ServiceMode.PASSIVE_POCKET))
        val startIntent = shadowOf(app).nextStartedService
        assertNotNull(startIntent)
        assertEquals(ServiceMode.PASSIVE_POCKET.name, startIntent.getStringExtra(MalamuteNavService.EXTRA_SERVICE_MODE))

        val controller = Robolectric.buildService(MalamuteNavService::class.java)
        val service = controller.create().get()
        service.onStartCommand(startIntent, 0, 1)

        val shadowService = shadowOf(service)
        assertFalse(shadowService.isStoppedBySelf)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION, service.foregroundServiceType)
        assertEquals(ServiceMode.PASSIVE_POCKET, MalamuteNavService.currentMode)

        val statusNotif = shadowService.lastForegroundNotification
        assertNotNull(statusNotif)
        assertEquals(GarminNotificationManager.CHANNEL_STATUS_ID, statusNotif.channelId)
        assertEquals(
            "Malamute · Pocket breadcrumbs active",
            statusNotif.extras.getString(Notification.EXTRA_TITLE)
        )
        assertEquals(
            "Tap to open · Silent GPS tracking",
            statusNotif.extras.getString(Notification.EXTRA_TEXT)
        )
        assertTrue((statusNotif.flags and Notification.FLAG_ONGOING_EVENT) != 0)
        assertTrue((statusNotif.flags and Notification.FLAG_LOCAL_ONLY) != 0)
        assertEquals(1, statusNotif.actions.size)
        assertEquals("Stop", statusNotif.actions[0].title.toString())

        // Channel 2 alerts MUST NEVER fire while running in passive Pocket Mode
        val gnm = GarminNotificationManager(app) { store.load().copy(watchTurnAlertsEnabled = true) }
        val suppressedId = gnm.onCueEvent(
            CueEvent(
                routeUuid = "r1",
                stepUuid = "s1",
                type = CueType.ACTION,
                spokenText = "Turn right",
                garminTitle = "RIGHT · 50m",
                garminBody = "Meadowlark",
                distanceMeters = 50.0,
                targetName = "Meadowlark",
                timestampMs = 1000L,
                targetDifficulty = RawDifficulty.BLUE
            ),
            currentActiveStepId = "s1"
        )
        assertNull("Passive Pocket Mode must never post Channel 2 watch alerts", suppressedId)
        assertTrue(
            "Passive Pocket Mode must never post any Channel 2 turn alert notification",
            shadowOf(notificationManager).allNotifications.none {
                it.channelId == GarminNotificationManager.CHANNEL_TURN_ALERTS_ID
            }
        )

        // Tapping Stop action on passive notification clears pocketTrackingEnabled and stops service
        val stopPending = statusNotif.actions[0].actionIntent
        val stopIntent = shadowOf(stopPending).savedIntent
        service.onStartCommand(stopIntent, 0, 2)
        assertTrue(shadowService.isStoppedBySelf)
        assertFalse(MalamuteNavService.isServiceRunning)
        assertNull(MalamuteNavService.currentMode)
        assertFalse("Notification Stop action must disable pocketTrackingEnabled", store.load().pocketTrackingEnabled)

        // Transition PASSIVE_POCKET -> ACTIVE_NAVIGATION (Lap mode) updates Channel 1 in-place
        assertTrue(MalamuteNavService.startIfPermitted(app, isForeground = true, mode = ServiceMode.PASSIVE_POCKET))
        service.onStartCommand(shadowOf(app).nextStartedService, 0, 3)
        assertEquals(ServiceMode.PASSIVE_POCKET, MalamuteNavService.currentMode)
        assertFalse(MalamuteNavService.currentIsLapMode)

        assertTrue(
            MalamuteNavService.startIfPermitted(
                app,
                isForeground = true,
                mode = ServiceMode.ACTIVE_NAVIGATION,
                isLapMode = true
            )
        )
        val lapStartIntent = shadowOf(app).nextStartedService
        assertNotNull(lapStartIntent)
        service.onStartCommand(lapStartIntent, 0, 4)
        assertEquals(ServiceMode.ACTIVE_NAVIGATION, MalamuteNavService.currentMode)
        assertTrue(MalamuteNavService.currentIsLapMode)
        val lapStatusNotif = shadowService.lastForegroundNotification
        assertEquals("Malamute · Lap guidance active", lapStatusNotif.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Tap to open · Audio & watch guidance", lapStatusNotif.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(2, lapStatusNotif.actions.size)

        controller.destroy()
    }

    @Test
    fun breadcrumbTrackerExportsLineStringsSplitByGapsAndFourAgeBuckets() {
        val tempRoot = Files.createTempDirectory("malamute-bc-geojson").toFile()
        try {
            val zone = ZoneId.of("America/Los_Angeles")
            val nowWallMs = LocalDateTime.of(2026, 12, 11, 15, 0).atZone(zone).toInstant().toEpochMilli()
            var wallMs = nowWallMs - 210 * 60_000L // >180 min ago (Bucket 3)
            var monoNanos = 1_000_000_000_000L
            var currentClockMs = wallMs
            val guard = LocationJumpGuard(nowElapsedNanosProvider = { monoNanos })
            val tracker = BreadcrumbTracker(
                breadcrumbsDir = File(tempRoot, "breadcrumbs"),
                jumpGuard = guard,
                zoneIdProvider = { zone },
                clockMillisProvider = { currentClockMs }
            )

            // Bucket 3 (> 180 min ago): 2 points ~50m apart
            tracker.recordLocation("mammoth", makeFix(lat = 37.6400, lon = -119.0350, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs))
            monoNanos += 4_000_000_000L
            wallMs += 4_000L
            currentClockMs = wallMs
            tracker.recordLocation("mammoth", makeFix(lat = 37.64045, lon = -119.0350, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs))

            // Bucket 2 (90..180 min ago, e.g. 120 min ago, >5min time gap -> clean break)
            wallMs = nowWallMs - 120 * 60_000L
            currentClockMs = wallMs
            monoNanos += 10_000_000_000L
            tracker.recordLocation("mammoth", makeFix(lat = 37.6410, lon = -119.0345, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs))
            monoNanos += 4_000_000_000L
            wallMs += 4_000L
            currentClockMs = wallMs
            tracker.recordLocation("mammoth", makeFix(lat = 37.64145, lon = -119.0345, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs))

            // Bucket 1 (30..90 min ago, e.g. 45 min ago)
            wallMs = nowWallMs - 45 * 60_000L
            currentClockMs = wallMs
            monoNanos += 10_000_000_000L
            tracker.recordLocation("mammoth", makeFix(lat = 37.6420, lon = -119.0340, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs))
            monoNanos += 4_000_000_000L
            wallMs += 4_000L
            currentClockMs = wallMs
            tracker.recordLocation("mammoth", makeFix(lat = 37.64245, lon = -119.0340, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs))

            // Bucket 0 (0..30 min ago, e.g. 5 min ago) + >200m spatial gap (unified maxGapMeters -> splits within Bucket 0!)
            wallMs = nowWallMs - 5 * 60_000L
            currentClockMs = wallMs
            monoNanos += 10_000_000_000L
            tracker.recordLocation("mammoth", makeFix(lat = 37.6430, lon = -119.0335, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs))
            monoNanos += 4_000_000_000L
            wallMs += 4_000L
            currentClockMs = wallMs
            tracker.recordLocation("mammoth", makeFix(lat = 37.64345, lon = -119.0331, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs))

            // >200m spatial jump (~240m north) after 35s (> 30s jump guard window, non-collinear)
            monoNanos += 35_000_000_000L
            wallMs += 35_000L
            currentClockMs = wallMs
            tracker.recordLocation("mammoth", makeFix(lat = 37.6456, lon = -119.0335, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs))
            monoNanos += 4_000_000_000L
            wallMs += 4_000L
            currentClockMs = wallMs
            tracker.recordLocation("mammoth", makeFix(lat = 37.64605, lon = -119.0331, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs))

            val fc = tracker.toFeatureCollection(nowMs = nowWallMs)
            val feats = fc.features().orEmpty()
            assertEquals("Expected 5 LineStrings (Buckets 3, 2, 1 + 2 gap-split segments in Bucket 0)", 5, feats.size)
            assertEquals(1.00f, feats[4].getNumberProperty("recency_opacity").toFloat(), 0.001f)
            assertEquals(0.55f, feats[4].getNumberProperty("thread_opacity").toFloat(), 0.001f)
            assertEquals(0.84f, feats[2].getNumberProperty("recency_opacity").toFloat(), 0.001f)
            assertEquals(0.45f, feats[2].getNumberProperty("thread_opacity").toFloat(), 0.001f)
            assertEquals(0.68f, feats[1].getNumberProperty("recency_opacity").toFloat(), 0.001f)
            assertEquals(0.36f, feats[1].getNumberProperty("thread_opacity").toFloat(), 0.001f)
            assertEquals(0.52f, feats[0].getNumberProperty("recency_opacity").toFloat(), 0.001f)
            assertEquals(0.28f, feats[0].getNumberProperty("thread_opacity").toFloat(), 0.001f)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun breadcrumbTrackerKeeps46sPause80mMoveDisconnectedAndAppliesAlreadyGuardedAndResortClamp() {
        val tempRoot = Files.createTempDirectory("malamute-bc-w20e").toFile()
        try {
            val zone = ZoneId.of("America/Los_Angeles")
            var wallMs = LocalDateTime.of(2026, 12, 11, 13, 0).atZone(zone).toInstant().toEpochMilli()
            var monoNanos = 1_000_000_000_000L
            val guard = LocationJumpGuard(nowElapsedNanosProvider = { monoNanos })
            val tracker = BreadcrumbTracker(
                breadcrumbsDir = File(tempRoot, "breadcrumbs"),
                jumpGuard = guard,
                zoneIdProvider = { zone },
                clockMillisProvider = { wallMs }
            )
            val mammothBbox = listOf(-119.070, 37.610, -118.990, 37.665)
            tracker.setActiveResort("mammoth", mammothBbox)

            // 1. Out-of-resort fix 0.05 deg (~5.5km) outside bbox -> rejected by +/- 0.02 deg clamp
            assertFalse(
                "Out-of-resort highway fix must be rejected by tight +/- 0.02 deg breadcrumb clamp",
                tracker.recordLocation(
                    "mammoth",
                    makeFix(lat = 37.665 + 0.05, lon = -119.030, accuracyM = 6f, elapsedNanos = monoNanos, timeMs = wallMs),
                    alreadyGuarded = true,
                    resortBbox = mammothBbox
                )
            )
            assertEquals(0, tracker.snapshot.value.totalPointCount)

            // 2. Leg 1: 2 points 30m apart
            assertTrue(
                tracker.recordLocation(
                    "mammoth",
                    makeFix(lat = 37.6400, lon = -119.0350, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs),
                    alreadyGuarded = true,
                    resortBbox = mammothBbox
                )
            )
            monoNanos += 4_000_000_000L
            wallMs += 4_000L
            assertTrue(
                tracker.recordLocation(
                    "mammoth",
                    makeFix(lat = 37.64027, lon = -119.0350, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs),
                    alreadyGuarded = true,
                    resortBbox = mammothBbox
                )
            )

            // 3. 46 s pause moving ~80 m -> MUST split into 2 segments AND 2 disconnected GeoJSON LineStrings!
            monoNanos += 46_000_000_000L
            wallMs += 46_000L
            assertTrue(
                tracker.recordLocation(
                    "mammoth",
                    makeFix(lat = 37.64099, lon = -119.0350, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs),
                    alreadyGuarded = true,
                    resortBbox = mammothBbox
                )
            )
            monoNanos += 4_000_000_000L
            wallMs += 4_000L
            assertTrue(
                tracker.recordLocation(
                    "mammoth",
                    makeFix(lat = 37.64126, lon = -119.0345, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs),
                    alreadyGuarded = true,
                    resortBbox = mammothBbox
                )
            )
            assertEquals(2, tracker.snapshot.value.segments.size)
            val fc = tracker.toFeatureCollection(nowMs = wallMs)
            assertEquals(
                "46s pause moving 80m must remain 2 disconnected GeoJSON LineStrings",
                2,
                fc.features().orEmpty().size
            )

            // 4. alreadyGuarded=true still rejects NETWORK_PROVIDER, poor accuracy >35m, and non-monotonic fixes,
            //    while accepting upstream-corroborated jumps without duplicate jumpGuard rejection
            assertFalse(
                tracker.recordLocation(
                    "mammoth",
                    makeFix(LocationManager.NETWORK_PROVIDER, 37.6414, -119.0345, 10f, monoNanos + 2_000_000_000L, wallMs + 2_000L),
                    alreadyGuarded = true,
                    resortBbox = mammothBbox
                )
            )
            assertFalse(
                tracker.recordLocation(
                    "mammoth",
                    makeFix(LocationManager.GPS_PROVIDER, 37.6414, -119.0345, 45f, monoNanos + 2_000_000_000L, wallMs + 2_000L),
                    alreadyGuarded = true,
                    resortBbox = mammothBbox
                )
            )
            assertFalse(
                tracker.recordLocation(
                    "mammoth",
                    makeFix(LocationManager.GPS_PROVIDER, 37.6414, -119.0345, 6f, monoNanos - 1_000_000_000L, wallMs + 2_000L),
                    alreadyGuarded = true,
                    resortBbox = mammothBbox
                )
            )

            // Upstream re-anchored jump (300m in 1s) accepted immediately when alreadyGuarded=true
            monoNanos += 1_000_000_000L
            wallMs += 1_000L
            assertTrue(
                tracker.recordLocation(
                    "mammoth",
                    makeFix(LocationManager.GPS_PROVIDER, 37.6440, -119.0345, 6f, monoNanos, wallMs),
                    alreadyGuarded = true,
                    resortBbox = mammothBbox
                )
            )

            // 5. Switching resort calls jumpGuard.reset(), so Palisades fix immediately succeeds with alreadyGuarded=false
            monoNanos += 1_000_000_000L
            wallMs += 1_000L
            assertTrue(
                "Switching resort must reset jumpGuard so Palisades fix isn't rejected against Mammoth anchor",
                tracker.recordLocation(
                    "palisades",
                    makeFix(LocationManager.GPS_PROVIDER, 39.1960, -120.2360, 6f, monoNanos, wallMs),
                    alreadyGuarded = false
                )
            )

            // 6. Long 500m straight run (30m steps every 2s) stays a single continuous LineString (never dropped by over-compaction)
            val straightTracker = BreadcrumbTracker(
                breadcrumbsDir = File(tempRoot, "bc-straight"),
                jumpGuard = LocationJumpGuard(nowElapsedNanosProvider = { monoNanos }),
                zoneIdProvider = { zone },
                clockMillisProvider = { wallMs }
            )
            for (step in 0..16) {
                monoNanos += 2_000_000_000L
                wallMs += 2_000L
                val lat = 37.6400 + step * 0.00027 // ~30m north per step -> 480m straight
                assertTrue(
                    straightTracker.recordLocation(
                        "mammoth",
                        makeFix(lat = lat, lon = -119.0350, accuracyM = 5f, elapsedNanos = monoNanos, timeMs = wallMs),
                        alreadyGuarded = true
                    )
                )
            }
            assertEquals(1, straightTracker.snapshot.value.segments.size)
            val straightFeats = straightTracker.toFeatureCollection(nowMs = wallMs).features().orEmpty()
            assertEquals("Long straight run must produce 1 continuous LineString", 1, straightFeats.size)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun gpxReplayUpstreamExemptFromJumpGuardPocketLiveNavCollectsAndFgsReconcilesOnResume(): Unit = runBlocking {
        withTimeout(6_000L) {
            // 1. SkiLocationProvider exempts "gpx-replay" upstream fixes from wall-clock jumpGuard
            val replayFlow = MutableSharedFlow<Location>(extraBufferCapacity = 8)
            val replaySource = object : NavigationLocationProviding {
                override suspend fun lastLocation(): Location? = null
                override fun locationUpdates(intervalMillis: Long): Flow<Location> = replayFlow
            }
            val providerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val guard = LocationJumpGuard(nowElapsedNanosProvider = { 900_000_000_000L })
            val locProvider = SkiLocationProvider(
                upstream = replaySource,
                scope = providerScope,
                jumpGuard = guard
            )
            val received = mutableListOf<Location>()
            val job = providerScope.launch {
                locProvider.rawLocationUpdates.collect { loc ->
                    synchronized(received) { received += loc }
                }
            }
            delay(40L)

            // Accelerated historical gpx-replay fixes with elapsedRealtimeNanos=0 and >250m fast jump
            replayFlow.emit(makeFix(provider = "gpx-replay", lat = 37.6400, lon = -119.0350, accuracyM = null, elapsedNanos = 0L, timeMs = 1_600_000_000_000L))
            replayFlow.emit(makeFix(provider = "gpx-replay", lat = 37.6440, lon = -119.0350, accuracyM = null, elapsedNanos = 0L, timeMs = 1_600_000_001_000L))
            val deadline = System.currentTimeMillis() + 2_000L
            while (synchronized(received) { received.size < 2 } && System.currentTimeMillis() < deadline) {
                delay(10L)
            }
            assertEquals("gpx-replay upstream fixes must not be eaten by LocationJumpGuard", 2, synchronized(received) { received.size })
            job.cancel()
            locProvider.close()
            providerScope.cancel()

            // 2. Pocketed active LIVE / Lap navigation keeps collecting breadcrumbs even while phone is locked (isLifecycleStarted=false)
            assertTrue(
                "Locked screen during active LIVE nav with showBreadcrumbs=true must continue collecting",
                shouldCollectLocationUpdates(
                    isLifecycleStarted = false,
                    showBreadcrumbs = true,
                    isActiveLiveOrSim = true,
                    pocketTrackingEnabled = false
                )
            )
            assertTrue(
                "Locked screen during passive Pocket Mode must continue collecting",
                shouldCollectLocationUpdates(
                    isLifecycleStarted = false,
                    showBreadcrumbs = true,
                    isActiveLiveOrSim = false,
                    pocketTrackingEnabled = true
                )
            )
            assertFalse(
                "Locked screen in idle Explore without Pocket Mode must NOT collect",
                shouldCollectLocationUpdates(
                    isLifecycleStarted = false,
                    showBreadcrumbs = true,
                    isActiveLiveOrSim = false,
                    pocketTrackingEnabled = false
                )
            )
            assertFalse(
                "Locked screen during active nav with showBreadcrumbs=false needs no duplicate collector",
                shouldCollectLocationUpdates(
                    isLifecycleStarted = false,
                    showBreadcrumbs = false,
                    isActiveLiveOrSim = true,
                    pocketTrackingEnabled = false
                )
            )

            // 3. MalamuteNavService.startIfPermitted delivers mode transitions while isServiceRunning=true even when backgrounded
            shadowOf(app).grantPermissions(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.POST_NOTIFICATIONS
            )
            assertTrue(MalamuteNavService.startIfPermitted(app, isForeground = true, mode = ServiceMode.PASSIVE_POCKET))
            val controller = Robolectric.buildService(MalamuteNavService::class.java)
            val service = controller.create().get()
            service.onStartCommand(shadowOf(app).nextStartedService, 0, 1)
            assertTrue(MalamuteNavService.isServiceRunning)
            assertEquals(ServiceMode.PASSIVE_POCKET, MalamuteNavService.currentMode)

            // Now transition PASSIVE_POCKET -> ACTIVE_NAVIGATION (Lap Mode) while isForeground=false
            assertTrue(
                "Mode transition while FGS is already running must be delivered even if isForeground=false",
                MalamuteNavService.startIfPermitted(
                    app,
                    isForeground = false,
                    mode = ServiceMode.ACTIVE_NAVIGATION,
                    isLapMode = true
                )
            )
            val transitionIntent = shadowOf(app).nextStartedService
            assertNotNull(transitionIntent)
            service.onStartCommand(transitionIntent, 0, 2)
            assertEquals(ServiceMode.ACTIVE_NAVIGATION, MalamuteNavService.currentMode)
            assertTrue(MalamuteNavService.currentIsLapMode)

            // 4. ON_RESUME reconciliation helper starts missing service when active nav or pocket tracking is on
            assertEquals(
                ServiceMode.ACTIVE_NAVIGATION,
                resolveResumeServiceReconciliationMode(
                    isActiveLiveOrSim = true,
                    showBreadcrumbs = true,
                    pocketTrackingEnabled = false,
                    isServiceRunning = false
                )
            )
            assertEquals(
                ServiceMode.PASSIVE_POCKET,
                resolveResumeServiceReconciliationMode(
                    isActiveLiveOrSim = false,
                    showBreadcrumbs = true,
                    pocketTrackingEnabled = true,
                    isServiceRunning = false
                )
            )
            assertNull(
                resolveResumeServiceReconciliationMode(
                    isActiveLiveOrSim = true,
                    showBreadcrumbs = true,
                    pocketTrackingEnabled = true,
                    isServiceRunning = true
                )
            )
            assertNull(
                resolveResumeServiceReconciliationMode(
                    isActiveLiveOrSim = false,
                    showBreadcrumbs = true,
                    pocketTrackingEnabled = false,
                    isServiceRunning = false
                )
            )

            MalamuteNavService.stop(app)
            controller.destroy()
        }
    }
}
