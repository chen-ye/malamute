package com.malamute.ski.pack

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PackTransferPhase {
    DOWNLOADING,
    INSTALLING
}

data class ActivePackTransfer(
    val resortId: String,
    val displayName: String,
    val phase: PackTransferPhase = PackTransferPhase.DOWNLOADING,
    val bytesRead: Long = 0L,
    val totalBytes: Long = 0L
)

enum class PackCompletionKind {
    INSTALLED,
    UPDATED
}

data class PackCompletionBanner(
    val pack: ExtractedPack,
    val kind: PackCompletionKind
)

data class PackDownloadQueueState(
    val active: ActivePackTransfer? = null,
    val queuedResortIds: List<String> = emptyList(),
    val recentlyCompleted: Map<String, PackCompletionKind> = emptyMap(),
    val latestCompletionBanner: PackCompletionBanner? = null
) {
    fun isTransferring(resortId: String): Boolean =
        active?.resortId == resortId || resortId in queuedResortIds
}

/**
 * FIFO pack download & installation queue controller.
 * Ensures sequential network/disk execution, duplicate-tap protection, cooperative cancellation
 * of queued or downloading transfers, and non-blocking completion tracking.
 */
class PackDownloadQueueController(
    private val scope: CoroutineScope,
    private val installer: suspend (
        entry: RemotePackEntry,
        onInstalling: () -> Unit,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ) -> ExtractedPack,
    private val isResortInstalled: (resortId: String) -> Boolean,
    private val onCompleted: suspend (pack: ExtractedPack, kind: PackCompletionKind) -> Unit,
    private val onError: (entry: RemotePackEntry, error: Throwable) -> Unit
) {
    private val lock = Any()
    private val queuedEntries = ArrayDeque<RemotePackEntry>()
    private var activeEntryResortId: String? = null
    private var workerJob: Job? = null
    private var activeTransferJob: Job? = null

    private val _state = MutableStateFlow(PackDownloadQueueState())
    val state: StateFlow<PackDownloadQueueState> = _state.asStateFlow()

    fun enqueue(entry: RemotePackEntry) {
        synchronized(lock) {
            if (activeEntryResortId == entry.resort_id || queuedEntries.any { it.resort_id == entry.resort_id }) {
                return
            }
            queuedEntries.addLast(entry)
            _state.update { cur ->
                cur.copy(queuedResortIds = queuedEntries.map { it.resort_id })
            }
            if (workerJob?.isActive != true) {
                workerJob = scope.launch {
                    processQueue()
                }
            }
        }
    }

    fun cancel(resortId: String) {
        val jobToCancel: Job? = synchronized(lock) {
            val removedQueued = queuedEntries.removeAll { it.resort_id == resortId }
            if (removedQueued) {
                _state.update { cur ->
                    cur.copy(queuedResortIds = queuedEntries.map { it.resort_id })
                }
                null
            } else if (activeEntryResortId == resortId && _state.value.active?.phase == PackTransferPhase.DOWNLOADING) {
                activeTransferJob
            } else {
                null
            }
        }
        jobToCancel?.cancel()
    }

    fun clearCompletionBanner() {
        _state.update { it.copy(latestCompletionBanner = null) }
    }

    fun onPackRemoved(resortId: String) {
        _state.update { cur ->
            cur.copy(
                recentlyCompleted = cur.recentlyCompleted - resortId,
                latestCompletionBanner = cur.latestCompletionBanner?.takeUnless { it.pack.resortId == resortId }
            )
        }
    }

    fun resetCompleted() {
        _state.update { it.copy(recentlyCompleted = emptyMap(), latestCompletionBanner = null) }
    }

    private suspend fun processQueue() {
        while (true) {
            var result: Result<ExtractedPack>? = null
            var wasInstalled = false
            val (entry, transferJob) = synchronized(lock) {
                if (queuedEntries.isEmpty()) {
                    activeEntryResortId = null
                    activeTransferJob = null
                    workerJob = null
                    _state.update { it.copy(active = null, queuedResortIds = emptyList()) }
                    return
                }
                val next = queuedEntries.removeFirst()
                activeEntryResortId = next.resort_id
                _state.update { cur ->
                    cur.copy(
                        active = ActivePackTransfer(
                            resortId = next.resort_id,
                            displayName = next.name,
                            phase = PackTransferPhase.DOWNLOADING,
                            bytesRead = 0L,
                            totalBytes = next.size_bytes
                        ),
                        queuedResortIds = queuedEntries.map { it.resort_id },
                        recentlyCompleted = cur.recentlyCompleted - next.resort_id
                    )
                }
                val job = scope.launch(start = CoroutineStart.LAZY) {
                    wasInstalled = isResortInstalled(next.resort_id)
                    result = try {
                        val pack = installer(
                            next,
                            {
                                _state.update { cur ->
                                    if (cur.active?.resortId == next.resort_id) {
                                        cur.copy(active = cur.active.copy(phase = PackTransferPhase.INSTALLING))
                                    } else {
                                        cur
                                    }
                                }
                            },
                            { read, total ->
                                _state.update { cur ->
                                    val curActive = cur.active
                                    if (curActive != null &&
                                        curActive.resortId == next.resort_id &&
                                        curActive.phase == PackTransferPhase.DOWNLOADING
                                    ) {
                                        cur.copy(active = curActive.copy(bytesRead = read, totalBytes = total))
                                    } else {
                                        cur
                                    }
                                }
                            }
                        )
                        Result.success(pack)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        Result.failure(t)
                    }
                }
                activeTransferJob = job
                next to job
            }

            try {
                transferJob.join()
            } catch (ce: CancellationException) {
                transferJob.cancel(ce)
                synchronized(lock) {
                    activeEntryResortId = null
                    activeTransferJob = null
                    workerJob = null
                    _state.update { it.copy(active = null) }
                }
                throw ce
            }

            synchronized(lock) {
                activeTransferJob = null
                activeEntryResortId = null
            }

            val finalResult = result
            if (finalResult != null && finalResult.isSuccess) {
                val pack = finalResult.getOrThrow()
                val kind = if (wasInstalled) PackCompletionKind.UPDATED else PackCompletionKind.INSTALLED
                onCompleted(pack, kind)
                _state.update { cur ->
                    cur.copy(
                        active = null,
                        recentlyCompleted = cur.recentlyCompleted + (pack.resortId to kind),
                        latestCompletionBanner = PackCompletionBanner(pack = pack, kind = kind)
                    )
                }
            } else {
                _state.update { cur -> cur.copy(active = null) }
                if (finalResult != null && finalResult.isFailure && !transferJob.isCancelled) {
                    finalResult.exceptionOrNull()?.let { err ->
                        onError(entry, err)
                    }
                }
            }
        }
    }
}
