package com.malamute.ski

import com.malamute.ski.pack.ExtractedPack
import com.malamute.ski.pack.PackCompletionKind
import com.malamute.ski.pack.PackDownloadQueueController
import com.malamute.ski.pack.PackManifest
import com.malamute.ski.pack.PackTransferPhase
import com.malamute.ski.pack.RemotePackEntry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Collections

class PackDownloadQueueTest {

    private fun fakeRemoteEntry(id: String, name: String, hash: String = "hash-$id"): RemotePackEntry =
        RemotePackEntry(
            resort_id = id,
            name = name,
            pack_hash = hash,
            file = "$id.skipack",
            size_bytes = 1_000L
        )

    private fun fakeExtractedPack(id: String, name: String, hash: String = "hash-$id"): ExtractedPack {
        val dir = File("/tmp/fake-packs/$id/$hash")
        return ExtractedPack(
            resortId = id,
            packHash = hash,
            rootDir = dir,
            vectorMbtiles = File(dir, "vector.mbtiles"),
            demMbtiles = File(dir, "terrain_dem.mbtiles"),
            daylightStyleFile = File(dir, "style_daylight.json"),
            flatlightStyleFile = File(dir, "style_flatlight.json"),
            manifest = PackManifest(resort_id = id, name = name, pack_hash = hash)
        )
    }

    @Test
    fun fifoQueueProcessesSequentiallyDeduplicatesCancelsAndTracksCompletions(): Unit = runBlocking {
        withTimeout(10_000L) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val installed = Collections.synchronizedSet(mutableSetOf("resort-b"))
                val startOrder = Collections.synchronizedList(mutableListOf<String>())
                val completedOrder = Collections.synchronizedList(mutableListOf<Pair<String, PackCompletionKind>>())
                val errors = Collections.synchronizedList(mutableListOf<String>())

                val gateA = CompletableDeferred<Unit>()
                val gateB = CompletableDeferred<Unit>()
                val gateB2 = CompletableDeferred<Unit>()
                val gateC = CompletableDeferred<Unit>()
                val gateD = CompletableDeferred<Unit>()
                val gates = mapOf("resort-a" to gateA, "resort-b" to gateB, "resort-c" to gateC, "resort-d" to gateD)
                val startedGates = mapOf(
                    "resort-a" to CompletableDeferred<Unit>(),
                    "resort-b" to CompletableDeferred<Unit>(),
                    "resort-c" to CompletableDeferred<Unit>(),
                    "resort-d" to CompletableDeferred<Unit>()
                )
                val startedB2 = CompletableDeferred<Unit>()
                val attemptCounts = Collections.synchronizedMap(mutableMapOf<String, Int>())

                val controller = PackDownloadQueueController(
                    scope = scope,
                    installer = { entry, onInstalling, onProgress ->
                        val attempt = synchronized(attemptCounts) {
                            val next = (attemptCounts[entry.resort_id] ?: 0) + 1
                            attemptCounts[entry.resort_id] = next
                            next
                        }
                        startOrder += entry.resort_id
                        onProgress(250L, 1_000L)
                        val isSecondB = entry.resort_id == "resort-b" && attempt == 2
                        if (isSecondB) {
                            startedB2.complete(Unit)
                        } else {
                            startedGates[entry.resort_id]?.complete(Unit)
                        }
                        if (isSecondB) {
                            gateB2.await()
                        } else {
                            gates[entry.resort_id]!!.await()
                        }
                        if (entry.resort_id == "resort-d") {
                            error("Network timeout")
                        }
                        onInstalling()
                        delay(20L)
                        val pack = fakeExtractedPack(entry.resort_id, entry.name, entry.pack_hash)
                        installed += entry.resort_id
                        pack
                    },
                    isResortInstalled = { it in installed },
                    onCompleted = { pack, kind ->
                        completedOrder += pack.resortId to kind
                    },
                    onError = { entry, err ->
                        errors += "${entry.resort_id}:${err.message}"
                    }
                )

                val entryA = fakeRemoteEntry("resort-a", "Resort A")
                val entryB = fakeRemoteEntry("resort-b", "Resort B")
                val entryC = fakeRemoteEntry("resort-c", "Resort C")
                val entryD = fakeRemoteEntry("resort-d", "Resort D")

                // Enqueue A, B, C + duplicate B (should be ignored)
                controller.enqueue(entryA)
                startedGates["resort-a"]!!.await()
                controller.enqueue(entryB)
                controller.enqueue(entryC)
                controller.enqueue(entryB)

                val s1 = controller.state.value
                assertEquals("resort-a", s1.active?.resortId)
                assertEquals(PackTransferPhase.DOWNLOADING, s1.active?.phase)
                assertEquals(250L, s1.active?.bytesRead)
                assertEquals(listOf("resort-b", "resort-c"), s1.queuedResortIds)
                assertTrue(s1.isTransferring("resort-a"))
                assertTrue(s1.isTransferring("resort-b"))

                // Cancel queued entry C before it starts
                controller.cancel("resort-c")
                assertEquals(listOf("resort-b"), controller.state.value.queuedResortIds)
                assertFalse(controller.state.value.isTransferring("resort-c"))

                // Complete A (new install), let B start (update of installed resort)
                gateA.complete(Unit)
                startedGates["resort-b"]!!.await()
                assertEquals(PackCompletionKind.INSTALLED, controller.state.value.recentlyCompleted["resort-a"])
                assertEquals("resort-a", controller.state.value.latestCompletionBanner?.pack?.resortId)

                // Enqueue D, then cancel active B mid-download -> D must start with zero error for B
                controller.enqueue(entryD)
                controller.cancel("resort-b")
                startedGates["resort-d"]!!.await()
                assertEquals(listOf("resort-a", "resort-b", "resort-d"), startOrder)
                assertEquals(listOf("resort-a" to PackCompletionKind.INSTALLED), completedOrder)
                assertTrue(errors.isEmpty())

                // D fails -> error recorded and queue becomes idle
                gateD.complete(Unit)
                while (controller.state.value.active != null) {
                    delay(10L)
                }
                assertEquals(listOf("resort-d:Network timeout"), errors)
                assertTrue(controller.state.value.queuedResortIds.isEmpty())

                // Re-enqueue B directly onto the same drained controller and verify UPDATED completion kind
                controller.enqueue(entryB)
                startedB2.await()
                assertEquals("resort-b", controller.state.value.active?.resortId)
                gateB2.complete(Unit)
                while (controller.state.value.active != null || controller.state.value.latestCompletionBanner == null) {
                    delay(10L)
                }
                assertEquals(listOf("resort-a", "resort-b", "resort-d", "resort-b"), startOrder)
                assertEquals(
                    listOf("resort-a" to PackCompletionKind.INSTALLED, "resort-b" to PackCompletionKind.UPDATED),
                    completedOrder
                )
                assertEquals(PackCompletionKind.UPDATED, controller.state.value.recentlyCompleted["resort-b"])
                assertEquals("resort-b", controller.state.value.latestCompletionBanner?.pack?.resortId)
                assertEquals(PackCompletionKind.UPDATED, controller.state.value.latestCompletionBanner?.kind)

                controller.clearCompletionBanner()
                assertNull(controller.state.value.latestCompletionBanner)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun drainingAndReEnqueueingRepeatedlyNeverStrandsWork(): Unit = runBlocking {
        withTimeout(10_000L) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val completed = Collections.synchronizedList(mutableListOf<String>())
                val controller = PackDownloadQueueController(
                    scope = scope,
                    installer = { entry, onInstalling, _ ->
                        onInstalling()
                        fakeExtractedPack(entry.resort_id, entry.name, entry.pack_hash)
                    },
                    isResortInstalled = { false },
                    onCompleted = { pack, _ -> completed += pack.resortId },
                    onError = { _, err -> throw err }
                )

                repeat(30) { idx ->
                    val id = "resort-$idx"
                    controller.enqueue(fakeRemoteEntry(id, "Resort $idx"))
                    while (controller.state.value.active != null ||
                        controller.state.value.latestCompletionBanner?.pack?.resortId != id
                    ) {
                        delay(1L)
                    }
                }
                assertEquals(30, completed.size)
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun cancellingActiveDownloadImmediatelyNeverDropsCancellation(): Unit = runBlocking {
        withTimeout(10_000L) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                repeat(40) { idx ->
                    val startedGate = CompletableDeferred<Unit>()
                    val blockGate = CompletableDeferred<Unit>()
                    val completed = Collections.synchronizedList(mutableListOf<String>())
                    val controller = PackDownloadQueueController(
                        scope = scope,
                        installer = { entry, onInstalling, _ ->
                            if (entry.resort_id == "cancel-target") {
                                startedGate.complete(Unit)
                                blockGate.await()
                            }
                            onInstalling()
                            fakeExtractedPack(entry.resort_id, entry.name, entry.pack_hash)
                        },
                        isResortInstalled = { false },
                        onCompleted = { pack, _ -> completed += pack.resortId },
                        onError = { _, err -> throw err }
                    )

                    controller.enqueue(fakeRemoteEntry("cancel-target", "Cancel Target"))
                    if (idx % 2 == 0) {
                        startedGate.await()
                    }
                    controller.cancel("cancel-target")
                    controller.enqueue(fakeRemoteEntry("follow-up-$idx", "Follow Up $idx"))

                    while (controller.state.value.active != null ||
                        controller.state.value.latestCompletionBanner?.pack?.resortId != "follow-up-$idx"
                    ) {
                        delay(1L)
                    }
                    assertEquals(listOf("follow-up-$idx"), completed)
                }
            } finally {
                scope.cancel()
            }
        }
    }
}
