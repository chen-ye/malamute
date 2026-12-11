package com.malamute.ski

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.map.MapLightingMode
import com.malamute.ski.pack.ActivePackTransfer
import com.malamute.ski.pack.ExtractedPack
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.pack.PackDownloadQueueState
import com.malamute.ski.pack.PackExtractor
import com.malamute.ski.pack.PackManifest
import com.malamute.ski.pack.PackStats
import com.malamute.ski.pack.PackTransferPhase
import com.malamute.ski.pack.RemotePackEntry
import com.malamute.ski.routing.GeoMath
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.settings.MalamutePreferencesStore
import com.malamute.ski.settings.MalamuteSettings
import com.malamute.ski.ui.components.PackManagerSheet
import com.malamute.ski.ui.components.SettingsAndWatchScreen
import com.malamute.ski.ui.theme.MalamuteTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import java.io.File
import java.io.FileOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class Wave15PackAndCameraTest {

    @Test
    fun packManagerDirectRemoveDialogAndZeroPackCleanup() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val testCtx = inst.context
        val targetCtx = inst.targetContext
        listOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS
        ).forEach { perm ->
            runCatching { inst.uiAutomation.grantRuntimePermission(targetCtx.packageName, perm) }
        }
        val packsRoot = File(targetCtx.filesDir, "packs")
        val prefs = MalamutePreferencesStore(targetCtx)
        val originalSettings = prefs.load()
        if (packsRoot.exists()) packsRoot.deleteRecursively()

        val mammothPack = testCtx.assets.open("mammoth.skipack").use {
            PackExtractor.extractSkipack(targetCtx, it, verifyContentHash = true)
        }
        val whistlerPack = testCtx.assets.open("whistler.skipack").use {
            PackExtractor.extractSkipack(targetCtx, it, verifyContentHash = true)
        }

        // 1. Standalone PackManagerSheet direct Delete icon + 3-case confirmation AlertDialog (NO overflow menu)
        var sheetInstalled by mutableStateOf(listOf(mammothPack, whistlerPack))
        var sheetActive by mutableStateOf<ExtractedPack?>(mammothPack)
        val removedIds = mutableListOf<String>()
        val sampleRemote = listOf(
            RemotePackEntry(
                resort_id = "mammoth",
                name = "Mammoth Mountain",
                pack_hash = mammothPack.packHash,
                grading_system = GradingSystem.NA,
                stats = mammothPack.manifest?.stats ?: PackStats(runs = 150, lifts = 25),
                file = "mammoth.skipack",
                size_bytes = 2_400_000L
            ),
            RemotePackEntry(
                resort_id = "whistler",
                name = "Whistler Blackcomb",
                pack_hash = "newwhistler99",
                grading_system = GradingSystem.NA,
                stats = whistlerPack.manifest?.stats ?: PackStats(runs = 200, lifts = 30),
                file = "whistler.skipack",
                size_bytes = 3_800_000L
            ),
            RemotePackEntry(
                resort_id = "palisades",
                name = "Palisades Tahoe",
                pack_hash = "palisades01",
                grading_system = GradingSystem.NA,
                stats = PackStats(runs = 170, lifts = 29),
                file = "palisades.skipack",
                size_bytes = 2_900_000L
            ),
            RemotePackEntry(
                resort_id = "alpental",
                name = "Alpental",
                pack_hash = "alpental01",
                grading_system = GradingSystem.NA,
                stats = PackStats(runs = 28, lifts = 5),
                file = "alpental.skipack",
                size_bytes = 1_100_000L
            )
        )
        var sheetQueueState by mutableStateOf(
            PackDownloadQueueState(
                active = ActivePackTransfer(
                    resortId = "palisades",
                    displayName = "Palisades Tahoe",
                    phase = PackTransferPhase.DOWNLOADING,
                    bytesRead = 1_200_000L,
                    totalBytes = 2_900_000L
                ),
                queuedResortIds = listOf("alpental")
            )
        )

        try {
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MalamuteTheme(followSystemTheme = false) {
                            PackManagerSheet(
                                installedPacks = sheetInstalled,
                                activePack = sheetActive,
                                remoteCatalog = sampleRemote,
                                downloadQueueState = sheetQueueState,
                                onSelectPack = {},
                                onRemovePack = { pack ->
                                    removedIds += pack.resortId
                                    val next = sheetInstalled.filterNot { it.resortId == pack.resortId }
                                    sheetInstalled = next
                                    if (sheetActive?.resortId == pack.resortId) {
                                        sheetActive = next.firstOrNull()
                                    }
                                },
                                onDownloadRemotePack = {},
                                onCancelDownload = {},
                                onSyncCatalogClick = {},
                                onManifestUrlChange = {},
                                onImportClick = {},
                                onDismiss = {}
                            )
                        }
                    }
                }

                inst.waitForIdleSync()
                waitForAccessibilityBounds("Offline Resort Packs")
                waitForAccessibilityContentDescription("Remove Mammoth Mountain")
                waitForAccessibilityContentDescription("Remove Whistler Blackcomb")
                waitForAccessibilityBounds("41%")
                waitForAccessibilityBounds("Queued", prefixMatch = true)

                // Verify NO legacy overflow menu exists
                assertFalse(
                    "PackManagerSheet must NOT have overflow menus",
                    findAllAccessibilityNodes().any {
                        val desc = it.contentDescription?.toString().orEmpty()
                        desc.contains("More options", ignoreCase = true) || desc.contains("Overflow", ignoreCase = true)
                    }
                )

                // Capture screenshot of PackManagerSheet with direct Remove icons + downloading + queued rows
                captureW15Screenshot("w15_pack_manager_remove.png")

                // Tap Delete on inactive Whistler Blackcomb -> verify inactive dialog + Cancel
                val removeWhistler = waitForAccessibilityContentDescription("Remove Whistler Blackcomb")
                tapRect(Rect().also { removeWhistler.getBoundsInScreen(it) })
                waitForAccessibilityBounds("Remove Whistler Blackcomb?")
                val cancelRect = waitForAccessibilityBounds("Cancel")
                tapRect(cancelRect)
                waitUntilAccessibilityGone { it == "Remove Whistler Blackcomb?" }
                assertTrue(removedIds.isEmpty())

                // Tap Delete on active Mammoth Mountain -> verify fallback copy mentions "switches to Whistler Blackcomb"
                val removeMammoth = waitForAccessibilityContentDescription("Remove Mammoth Mountain")
                tapRect(Rect().also { removeMammoth.getBoundsInScreen(it) })
                waitForAccessibilityBounds("Remove Mammoth Mountain?")
                waitForAccessibilityNodeMatching { it.contains("switches to Whistler Blackcomb") }

                // Capture confirmation dialog screenshot
                captureW15Screenshot("w15_pack_remove_dialog.png")

                tapRect(waitForAccessibilityBounds("Remove"))
                waitUntilAccessibilityGone { it == "Remove Mammoth Mountain?" }
                assertEquals(listOf("mammoth"), removedIds)
                assertEquals("whistler", sheetActive?.resortId)

                // Tap Delete on final pack (Whistler) -> verify last-pack warning & removal from installed list
                sheetQueueState = PackDownloadQueueState()
                val removeFinal = waitForAccessibilityContentDescription("Remove Whistler Blackcomb")
                tapRect(Rect().also { removeFinal.getBoundsInScreen(it) })
                waitForAccessibilityNodeMatching { it.contains("only installed resort pack") }
                tapRect(waitForAccessibilityBounds("Remove"))
                waitUntilAccessibilityGone { it == "Remove Whistler Blackcomb?" }
                assertTrue(
                    "Deleted installed packs must no longer show Remove icons",
                    findAllAccessibilityNodes().none {
                        it.contentDescription?.toString()?.startsWith("Remove ") == true
                    }
                )
                assertEquals(listOf("mammoth", "whistler"), removedIds)
            }

            // 2. Capture Settings -> Maps & Resort Packs screenshot with direct Remove icon & Update pill
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        SettingsAndWatchScreen(
                            settings = MalamuteSettings(),
                            riderProfile = RiderProfile(),
                            gradingSystem = GradingSystem.NA,
                            installedPacks = listOf(mammothPack, whistlerPack),
                            activePack = mammothPack,
                            remoteCatalog = sampleRemote,
                            isSyncingCatalog = false,
                            downloadQueueState = PackDownloadQueueState(),
                            importError = null,
                            onSettingsChange = {},
                            onRiderProfileChange = {},
                            onSelectPack = {},
                            onRemovePack = {},
                            onDownloadRemotePack = {},
                            onSyncCatalogClick = {},
                            onImportClick = {},
                            onDismiss = {},
                            onReplayGpxClick = {},
                            backHandlerEnabled = false
                        )
                    }
                }
                inst.waitForIdleSync()
                val dm = targetCtx.resources.displayMetrics
                repeat(20) {
                    val texts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
                    if ("Maps & Resort Packs" in texts &&
                        "Mammoth Mountain" in texts &&
                        "Sync catalog" in texts
                    ) {
                        return@repeat
                    }
                    swipeVertical(dm.widthPixels * 0.5f, dm.heightPixels * 0.68f, dm.heightPixels * 0.50f)
                }
                waitForAccessibilityBounds("Maps & Resort Packs")
                waitForAccessibilityContentDescription("Remove Mammoth Mountain")
                waitForAccessibilityBounds("Update")
                Thread.sleep(250L)
                captureW15Screenshot("w15_settings_packs.png")
            }

            // 3. Real MalamuteApp test: deleting the active & sole pack clears skiGraph & active route safely (activePack == null)
            if (packsRoot.exists()) packsRoot.deleteRecursively()
            testCtx.assets.open("mammoth.skipack").use {
                PackExtractor.extractSkipack(targetCtx, it, verifyContentHash = true)
            }
            prefs.save(originalSettings.copy(mapLightingMode = MapLightingMode.DAYLIGHT))
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent { MalamuteApp() }
                }
                inst.waitForIdleSync()
                val packChip = waitForAccessibilityBounds("Mammoth Mountain", timeoutMs = 15_000L)
                tapRect(packChip)
                waitForAccessibilityBounds("Offline Resort Packs", timeoutMs = 8_000L)
                Thread.sleep(450L)
                val removeBtn = waitForAccessibilityContentDescription("Remove Mammoth Mountain", timeoutMs = 8_000L)
                tapRect(Rect().also { removeBtn.getBoundsInScreen(it) })
                waitForAccessibilityBounds("Remove Mammoth Mountain?")
                tapRect(waitForAccessibilityBounds("Remove"))
                waitForAccessibilityBounds("No resort packs installed", timeoutMs = 8_000L)

                tapRect(waitForAccessibilityBounds("Done"))
                waitForAccessibilityBounds("No Pack Loaded", timeoutMs = 8_000L)
                waitForAccessibilityBounds("Base / Car", timeoutMs = 8_000L)
                assertTrue(
                    "Active pack directory must be removed from packs/",
                    PackExtractor.listInstalledPacks(targetCtx.filesDir).isEmpty()
                )
            }
        } finally {
            prefs.save(originalSettings)
            packsRoot.deleteRecursively()
            File(targetCtx.filesDir, "packs-trash").deleteRecursively()
        }
    }

    @Test
    fun packManagerStayOpenFifoQueueAndColdStartOpenFlow() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val testCtx = inst.context
        val targetCtx = inst.targetContext
        listOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS
        ).forEach { perm ->
            runCatching { inst.uiAutomation.grantRuntimePermission(targetCtx.packageName, perm) }
        }
        val packsRoot = File(targetCtx.filesDir, "packs")
        val prefs = MalamutePreferencesStore(targetCtx)
        val originalSettings = prefs.load()
        if (packsRoot.exists()) packsRoot.deleteRecursively()

        val mammothBytes = testCtx.assets.open("mammoth.skipack").use { it.readBytes() }
        val whistlerBytes = testCtx.assets.open("whistler.skipack").use { it.readBytes() }
        val mammothMeta = PackExtractor.peekManifest(mammothBytes.inputStream())!!
        val whistlerMeta = PackExtractor.peekManifest(whistlerBytes.inputStream())!!
        val mammothSha = MessageDigest.getInstance("SHA-256").digest(mammothBytes).joinToString("") { "%02x".format(it) }
        val whistlerSha = MessageDigest.getInstance("SHA-256").digest(whistlerBytes).joinToString("") { "%02x".format(it) }

        val catalogJson = """
            {
              "packs": [
                {
                  "resort_id": "${mammothMeta.resort_id}",
                  "name": "${mammothMeta.name}",
                  "pack_hash": "${mammothMeta.pack_hash}",
                  "grading_system": "${mammothMeta.grading_system.name}",
                  "stats": {"nodes": ${mammothMeta.stats.nodes}, "edges": ${mammothMeta.stats.edges}, "bowls": ${mammothMeta.stats.bowls}, "pois": ${mammothMeta.stats.pois}, "runs": ${mammothMeta.stats.runs}, "lifts": ${mammothMeta.stats.lifts}},
                  "file": "mammoth.skipack",
                  "size_bytes": ${mammothBytes.size},
                  "sha256": "$mammothSha"
                },
                {
                  "resort_id": "${whistlerMeta.resort_id}",
                  "name": "${whistlerMeta.name}",
                  "pack_hash": "${whistlerMeta.pack_hash}",
                  "grading_system": "${whistlerMeta.grading_system.name}",
                  "stats": {"nodes": ${whistlerMeta.stats.nodes}, "edges": ${whistlerMeta.stats.edges}, "bowls": ${whistlerMeta.stats.bowls}, "pois": ${whistlerMeta.stats.pois}, "runs": ${whistlerMeta.stats.runs}, "lifts": ${whistlerMeta.stats.lifts}},
                  "file": "whistler.skipack",
                  "size_bytes": ${whistlerBytes.size},
                  "sha256": "$whistlerSha"
                }
              ]
            }
        """.trimIndent().toByteArray()

        val serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val executor = Executors.newCachedThreadPool()
        val releaseFirstTransfer = CountDownLatch(1)
        val releaseSecondTransfer = CountDownLatch(1)
        val firstDownloadStarted = CountDownLatch(1)
        val running = AtomicBoolean(true)

        executor.submit {
            while (running.get()) {
                val sock = runCatching { serverSocket.accept() }.getOrNull() ?: break
                executor.submit {
                    sock.use { client ->
                        val reader = client.getInputStream().bufferedReader(Charsets.US_ASCII)
                        val reqLine = reader.readLine() ?: return@submit
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val path = reqLine.split(" ").getOrNull(1).orEmpty()
                        val (ctype, body, throttleGate) = when (path) {
                            "/manifest.json" -> Triple("application/json", catalogJson, null)
                            "/mammoth.skipack" -> Triple("application/zip", mammothBytes, releaseFirstTransfer)
                            "/whistler.skipack" -> Triple("application/zip", whistlerBytes, releaseSecondTransfer)
                            else -> Triple("text/plain", ByteArray(0), null)
                        }
                        val out = client.getOutputStream()
                        val status = if (body.isNotEmpty()) "200 OK" else "404 Not Found"
                        val headers = "HTTP/1.1 $status\r\nContent-Type: $ctype\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                        out.write(headers.toByteArray(Charsets.US_ASCII))
                        if (throttleGate != null && body.size > 4096) {
                            val half = body.size / 2
                            out.write(body, 0, half)
                            out.flush()
                            if (throttleGate === releaseFirstTransfer) {
                                firstDownloadStarted.countDown()
                            }
                            throttleGate.await(8, TimeUnit.SECONDS)
                            out.write(body, half, body.size - half)
                        } else if (body.isNotEmpty()) {
                            out.write(body)
                        }
                        out.flush()
                    }
                }
            }
        }

        try {
            val port = serverSocket.localPort
            prefs.save(
                originalSettings.copy(
                    mapLightingMode = MapLightingMode.DAYLIGHT,
                    manifestUrl = "http://127.0.0.1:$port/manifest.json"
                )
            )

            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent { MalamuteApp() }
                }
                inst.waitForIdleSync()

                // 0-pack cold start -> open PackManagerSheet and sync catalog
                val noPackChip = waitForAccessibilityBounds("No Pack Loaded", timeoutMs = 15_000L)
                tapRect(noPackChip)
                waitForAccessibilityBounds("No resort packs installed")
                tapRect(waitForAccessibilityBounds("Sync catalog"))

                waitForAccessibilityBounds(mammothMeta.name, timeoutMs = 10_000L)
                waitForAccessibilityBounds(whistlerMeta.name, timeoutMs = 10_000L)

                // Enqueue Mammoth then Whistler -> Mammoth downloads while Whistler shows Queued
                val downloadNodes = findAllAccessibilityNodes().filter { it.text?.toString() == "Download" }
                assertTrue("Expected 2 Download buttons, found ${downloadNodes.size}", downloadNodes.size >= 2)
                tapRect(Rect().also { downloadNodes[0].getBoundsInScreen(it) })
                assertTrue("Timed out waiting for Mammoth download to start", firstDownloadStarted.await(8, TimeUnit.SECONDS))

                val whistlerRowNode = waitForAccessibilityNode(whistlerMeta.name)
                // Tap remaining Download button for Whistler
                val remainingDownload = findAllAccessibilityNodes().first { it.text?.toString() == "Download" }
                tapRect(Rect().also { remainingDownload.getBoundsInScreen(it) })

                waitForAccessibilityBounds("Queued", prefixMatch = true, timeoutMs = 5_000L)
                waitForAccessibilityContentDescription("Cancel queued ${whistlerMeta.name} download", timeoutMs = 5_000L)

                // Release Mammoth transfer -> sheet MUST stay open, installed row shows "Open" pill (activePack == null),
                // docked bar shows "<Name> ready" + "Open", and Whistler runs next!
                releaseFirstTransfer.countDown()
                waitForAccessibilityBounds("${mammothMeta.name} ready", timeoutMs = 15_000L)
                releaseSecondTransfer.countDown()
                waitForAccessibilityBounds("${whistlerMeta.name} ready", timeoutMs = 15_000L)
                waitForAccessibilityBounds("Offline Resort Packs") // Sheet never dismissed!
                waitForAccessibilityBounds("Open")

                // Tapping Done while activePack == null auto-activates the most recently downloaded pack (Whistler)
                tapRect(waitForAccessibilityBounds("Done"))
                waitForAccessibilityBounds(whistlerMeta.name, timeoutMs = 15_000L)
                assertFalse(
                    "Exiting PackManagerSheet with installed packs must auto-activate latest pack",
                    findAllAccessibilityNodes().any { it.text?.toString() == "No Pack Loaded" }
                )
            }
        } finally {
            running.set(false)
            releaseFirstTransfer.countDown()
            releaseSecondTransfer.countDown()
            runCatching { serverSocket.close() }
            executor.shutdownNow()
            prefs.save(originalSettings)
            packsRoot.deleteRecursively()
        }
    }

    @Test
    fun routePreviewAndLiveNavBackToExplorePreserveCameraAndResetPaddingZeroJump() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val testCtx = inst.context
        val targetCtx = inst.targetContext
        val packsRoot = File(targetCtx.filesDir, "packs")
        val prefs = MalamutePreferencesStore(targetCtx)
        val originalSettings = prefs.load()
        if (packsRoot.exists()) packsRoot.deleteRecursively()

        val uiAutomation = inst.uiAutomation
        listOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS
        ).forEach { perm ->
            runCatching { uiAutomation.grantRuntimePermission(targetCtx.packageName, perm) }
        }

        val extracted = testCtx.assets.open("mammoth.skipack").use {
            PackExtractor.extractSkipack(targetCtx, it, verifyContentHash = true)
        }
        val mammoth = com.malamute.ski.graph.SkiGraphStore.load(extracted.rootDir)
        val originRun = mammoth.edges.first {
            it.edgeKind == com.malamute.ski.graph.EdgeKind.RUN && it.lengthM >= 150.0
        }.coords.first()
        prefs.save(originalSettings.copy(mapLightingMode = MapLightingMode.DAYLIGHT))

        try {
            // 1. RoutePreview -> Explore preserves preview zoom/viewport & resets padding with 0 px visual jump
            val previewIntent = Intent().apply {
                putExtra("route_to", "Main Lodge")
                putExtra("origin_lat", originRun.lat)
                putExtra("origin_lon", originRun.lon)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent { MalamuteApp(launchIntent = previewIntent) }
                }
                inst.waitForIdleSync()
                waitForAccessibilityBounds("Start Navigation", prefixMatch = true, timeoutMs = 15_000L)
                val mapPair = locateMapViewAndMap(scenario)
                val mapView = mapPair.first
                val map = mapPair.second
                waitForStyleLoaded(map)
                Thread.sleep(650L) // allow camera easeCamera to settle on previewBounds

                var previewZoom = 0.0
                var previewPaddingBottom = 0.0
                var viewW = 0
                var viewH = 0
                lateinit var preExitGeoAtCenter: LatLng
                inst.runOnMainSync {
                    val pos = map.cameraPosition
                    previewZoom = pos.zoom
                    previewPaddingBottom = pos.padding?.getOrNull(3) ?: 0.0
                    viewW = mapView.width
                    viewH = mapView.height
                    preExitGeoAtCenter = map.projection.fromScreenLocation(PointF(viewW * 0.5f, viewH * 0.5f))
                }
                assertTrue("Expected RoutePreview padding bottom > 100px, was $previewPaddingBottom", previewPaddingBottom > 100.0)

                val backBtn = waitForAccessibilityContentDescription("Back to explore")
                tapRect(Rect().also { backBtn.getBoundsInScreen(it) })
                waitForAccessibilityBounds("Search lifts, runs, lodges, restrooms, GPS...", timeoutMs = 8_000L)
                waitForAccessibilityBounds("CENTER", timeoutMs = 8_000L)
                Thread.sleep(300L)

                var exploreZoom = 0.0
                var explorePaddingBottom = 0.0
                lateinit var postExitGeoAtCenter: LatLng
                inst.runOnMainSync {
                    val pos = map.cameraPosition
                    exploreZoom = pos.zoom
                    explorePaddingBottom = pos.padding?.getOrNull(3) ?: 0.0
                    postExitGeoAtCenter = map.projection.fromScreenLocation(PointF(viewW * 0.5f, viewH * 0.5f))
                }

                assertEquals("Backing out of RoutePreview must preserve zoom", previewZoom, exploreZoom, 0.15)
                assertTrue(
                    "Explore padding bottom ($explorePaddingBottom) must reset below RoutePreview ($previewPaddingBottom)",
                    explorePaddingBottom < previewPaddingBottom - 50.0
                )
                val jumpM = GeoMath.haversineMeters(
                    preExitGeoAtCenter.latitude,
                    preExitGeoAtCenter.longitude,
                    postExitGeoAtCenter.latitude,
                    postExitGeoAtCenter.longitude
                )
                assertTrue("Expected zero-jump camera transition (< 10 m), moved $jumpM m", jumpM < 10.0)

                // Open a second RoutePreview from Explore while in FREE_PAN -> must reset cameraMode to exploreOrientationMode
                // so previewBounds fits with RoutePreviewSheet bottom padding and orientation tracking is active
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    assertTrue(
                        "Expected Free pan state in Explore after backing out of RoutePreview",
                        findAllAccessibilityNodes().any {
                            it.stateDescription?.toString() == "Free pan"
                        }
                    )
                }
                val basePill = waitForAccessibilityContentDescription("Back to base", timeoutMs = 8_000L)
                tapRect(Rect().also { basePill.getBoundsInScreen(it) })
                waitForAccessibilityBounds("Start Navigation", prefixMatch = true, timeoutMs = 15_000L)
                Thread.sleep(650L)

                var secondPreviewPaddingBottom = 0.0
                inst.runOnMainSync {
                    secondPreviewPaddingBottom = map.cameraPosition.padding?.getOrNull(3) ?: 0.0
                }
                assertTrue(
                    "Expected second RoutePreview padding bottom > 100px, was $secondPreviewPaddingBottom",
                    secondPreviewPaddingBottom > 100.0
                )
                assertTrue(
                    "Expected second RoutePreview padding ($secondPreviewPaddingBottom) > Explore ($explorePaddingBottom)",
                    secondPreviewPaddingBottom > explorePaddingBottom + 50.0
                )
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    val trackingDeadline = System.currentTimeMillis() + 5_000L
                    var trackingActive = false
                    while (System.currentTimeMillis() < trackingDeadline) {
                        trackingActive = findAllAccessibilityNodes().any {
                            it.stateDescription?.toString() == "Orientation tracking active"
                        }
                        if (trackingActive) break
                        Thread.sleep(100L)
                    }
                    assertTrue("Expected orientation tracking active when opening RoutePreview from FREE_PAN", trackingActive)
                }

                // Backing out via RoutePreviewSheet.onBack still keeps FREE_PAN in Explore
                val secondBackBtn = waitForAccessibilityContentDescription("Back to explore")
                tapRect(Rect().also { secondBackBtn.getBoundsInScreen(it) })
                waitForAccessibilityBounds("Search lifts, runs, lodges, restrooms, GPS...", timeoutMs = 8_000L)
                waitForAccessibilityBounds("CENTER", timeoutMs = 8_000L)
            }

            // 2. LIVE Nav -> HOLD TO END -> Explore preserves zoom (~15.0) & resets padding with 0 px jump
            val liveIntent = Intent().apply {
                putExtra("route_to", "Main Lodge")
                putExtra("origin_lat", originRun.lat)
                putExtra("origin_lon", originRun.lon)
                putExtra("lighting_mode", MapLightingMode.DAYLIGHT.name)
                putExtra("auto_start_nav", true)
                putExtra("simulate_nav", false)
            }
            ActivityScenario.launch(DebugMapTestActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent { MalamuteApp(launchIntent = liveIntent) }
                }
                inst.waitForIdleSync()
                val holdRect = waitForAccessibilityBounds("HOLD TO END", timeoutMs = 15_000L)
                val mapPair = locateMapViewAndMap(scenario)
                val mapView = mapPair.first
                val map = mapPair.second
                waitForStyleLoaded(map)
                Thread.sleep(650L)

                var navZoom = 0.0
                var navPadTop = 0.0
                var viewW = 0
                var viewH = 0
                lateinit var preEndGeoAtCenter: LatLng
                inst.runOnMainSync {
                    val pos = map.cameraPosition
                    navZoom = pos.zoom
                    navPadTop = pos.padding?.getOrNull(1) ?: 0.0
                    viewW = mapView.width
                    viewH = mapView.height
                    preEndGeoAtCenter = map.projection.fromScreenLocation(PointF(viewW * 0.5f, viewH * 0.5f))
                }
                assertTrue("Expected LIVE nav zoom >= 14.5, was $navZoom", navZoom >= 14.5)

                // Hold HOLD TO END for 900ms
                val down = SystemClock.uptimeMillis()
                val hx = holdRect.centerX().toFloat()
                val hy = holdRect.centerY().toFloat()
                inst.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, hx, hy, 0))
                Thread.sleep(900L)
                inst.sendPointerSync(MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, hx, hy, 0))
                inst.waitForIdleSync()

                waitForAccessibilityBounds("Search lifts, runs, lodges, restrooms, GPS...", timeoutMs = 8_000L)
                waitForAccessibilityBounds("CENTER", timeoutMs = 8_000L)
                Thread.sleep(300L)

                var postEndZoom = 0.0
                var postEndPadTop = 0.0
                lateinit var postEndGeoAtCenter: LatLng
                inst.runOnMainSync {
                    val pos = map.cameraPosition
                    postEndZoom = pos.zoom
                    postEndPadTop = pos.padding?.getOrNull(1) ?: 0.0
                    postEndGeoAtCenter = map.projection.fromScreenLocation(PointF(viewW * 0.5f, viewH * 0.5f))
                }

                assertEquals("Ending LIVE nav to Explore must preserve nav zoom", navZoom, postEndZoom, 0.25)
                assertTrue(
                    "Explore top padding ($postEndPadTop) must reset below nav top padding ($navPadTop)",
                    postEndPadTop < navPadTop - 50.0
                )
                val jumpM = GeoMath.haversineMeters(
                    preEndGeoAtCenter.latitude,
                    preEndGeoAtCenter.longitude,
                    postEndGeoAtCenter.latitude,
                    postEndGeoAtCenter.longitude
                )
                assertTrue("Expected zero-jump LIVE->Explore transition (< 10 m), moved $jumpM m", jumpM < 10.0)
            }
        } finally {
            prefs.save(originalSettings)
            packsRoot.deleteRecursively()
        }
    }

    private fun captureW15Screenshot(fileName: String) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val targetCtx = inst.targetContext
        val dir = File(targetCtx.getExternalFilesDir(null), "w15_screenshots").apply { mkdirs() }
        val additionalOutputDir = InstrumentationRegistry.getArguments()
            .getString("additionalTestOutputDir")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw ->
                File(raw).apply { mkdirs() }.takeIf { it.isDirectory && it.canWrite() }
            }
        inst.waitForIdleSync()
        Thread.sleep(350L)
        val bmp = inst.uiAutomation.takeScreenshot()
        assertNotNull("takeScreenshot returned null for $fileName", bmp)
        val outFile = File(dir, fileName)
        FileOutputStream(outFile).use { fos ->
            assertTrue(bmp!!.compress(Bitmap.CompressFormat.PNG, 100, fos))
        }
        additionalOutputDir?.let { utpDir ->
            runCatching {
                outFile.copyTo(File(utpDir, fileName), overwrite = true)
            }
        }
        bmp?.recycle()
        assertTrue("Screenshot missing or empty: ${outFile.absolutePath}", outFile.length() > 10_000L)
    }

    private fun locateMapViewAndMap(scenario: ActivityScenario<DebugMapTestActivity>): Pair<MapView, MapLibreMap> {
        val inst = InstrumentationRegistry.getInstrumentation()
        var mv: MapView? = null
        val deadline = System.currentTimeMillis() + 8_000L
        while (mv == null && System.currentTimeMillis() < deadline) {
            scenario.onActivity { act -> mv = findMapView(act.window.decorView) }
            if (mv == null) Thread.sleep(100L)
        }
        val mapView = mv ?: error("Could not locate MapView")
        val latch = CountDownLatch(1)
        var mapRef: MapLibreMap? = null
        inst.runOnMainSync {
            mapView.getMapAsync { m ->
                mapRef = m
                latch.countDown()
            }
        }
        assertTrue("Timed out waiting for MapLibreMap", latch.await(10, TimeUnit.SECONDS))
        return mapView to mapRef!!
    }

    private fun waitForStyleLoaded(map: MapLibreMap) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val deadline = System.currentTimeMillis() + 10_000L
        while (System.currentTimeMillis() < deadline) {
            var loaded = false
            inst.runOnMainSync {
                val s = map.style
                loaded = s != null && s.isFullyLoaded
            }
            if (loaded) return
            Thread.sleep(100L)
        }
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

    private fun tapRect(rect: Rect) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val down = SystemClock.uptimeMillis()
        val cx = rect.centerX().toFloat()
        val cy = rect.centerY().toFloat()
        inst.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, cx, cy, 0))
        inst.sendPointerSync(MotionEvent.obtain(down, down + 40L, MotionEvent.ACTION_UP, cx, cy, 0))
        inst.waitForIdleSync()
    }

    private fun swipeVertical(x: Float, startY: Float, endY: Float) {
        val inst = InstrumentationRegistry.getInstrumentation()
        val down = SystemClock.uptimeMillis()
        inst.sendPointerSync(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, startY, 0))
        val steps = 8
        for (i in 1..steps) {
            val frac = i.toFloat() / steps.toFloat()
            val y = startY + (endY - startY) * frac
            inst.sendPointerSync(MotionEvent.obtain(down, down + i * 30L, MotionEvent.ACTION_MOVE, x, y, 0))
        }
        inst.sendPointerSync(MotionEvent.obtain(down, down + (steps + 1) * 30L, MotionEvent.ACTION_UP, x, endY, 0))
        inst.waitForIdleSync()
        Thread.sleep(200L)
    }

    private fun waitUntilAccessibilityGone(
        timeoutMs: Long = 5_000L,
        predicate: (String) -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val texts = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
            if (texts.none(predicate)) return
            Thread.sleep(80L)
        }
        val remaining = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
        error("Timed out waiting for node to disappear; remaining=$remaining")
    }

    private fun waitForAccessibilityNodeMatching(
        timeoutMs: Long = 5_000L,
        predicate: (String) -> Boolean
    ): AccessibilityNodeInfo {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val match = findAllAccessibilityNodes().firstOrNull { node ->
                val t = node.text?.toString() ?: return@firstOrNull false
                predicate(t)
            }
            if (match != null) return match
            Thread.sleep(100L)
        }
        val visible = findAllAccessibilityNodes().mapNotNull { it.text?.toString() }
        error("Expected accessibility node matching predicate (visible=$visible)")
    }

    private fun waitForAccessibilityNode(
        targetText: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 5_000L
    ): AccessibilityNodeInfo = waitForAccessibilityNodeMatching(timeoutMs = timeoutMs) { t ->
        if (prefixMatch) t.startsWith(targetText) else t == targetText
    }

    private fun waitForAccessibilityBounds(
        targetText: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 5_000L
    ): Rect = Rect().also {
        waitForAccessibilityNode(targetText, prefixMatch = prefixMatch, timeoutMs = timeoutMs)
            .getBoundsInScreen(it)
    }

    private fun waitForAccessibilityContentDescription(
        targetDesc: String,
        prefixMatch: Boolean = false,
        timeoutMs: Long = 5_000L
    ): AccessibilityNodeInfo {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val match = findAllAccessibilityNodes().firstOrNull { node ->
                val d = node.contentDescription?.toString() ?: return@firstOrNull false
                if (prefixMatch) d.startsWith(targetDesc) else d == targetDesc
            }
            if (match != null) return match
            Thread.sleep(100L)
        }
        val descs = findAllAccessibilityNodes().mapNotNull { it.contentDescription?.toString() }
        error("Expected accessibility node with contentDescription '$targetDesc' (found=$descs)")
    }

    private fun findAllAccessibilityNodes(): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            uiAutomation.clearCache()
        }
        val rootNode = uiAutomation.rootInActiveWindow ?: return out
        fun dfs(node: AccessibilityNodeInfo) {
            out.add(node)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                dfs(child)
            }
        }
        dfs(rootNode)
        return out
    }
}
