package com.malamute.ski.graph

/**
 * Immutable runtime overlay state layered over the immutable SQLite resort graph.
 * Keyed strictly by `logical_entity_id` (e.g., `piste:87096652`, `lift:10479303`).
 *
 * Separates personal session avoids ([avoidedEntityIds]) from future read-only resort
 * status feeds ([liveHoldEntityIds], [liveClosedEntityIds]).
 */
data class GraphOverlay(
    val avoidedEntityIds: Set<String> = emptySet(),
    val liveHoldEntityIds: Set<String> = emptySet(),
    val liveClosedEntityIds: Set<String> = emptySet(),
    val waitOverrideSeconds: Map<String, Int> = emptyMap()
) {
    fun isAvoided(logicalEntityId: String): Boolean = logicalEntityId in avoidedEntityIds

    fun isLiveHold(logicalEntityId: String): Boolean = logicalEntityId in liveHoldEntityIds

    fun isLiveClosed(logicalEntityId: String): Boolean = logicalEntityId in liveClosedEntityIds

    fun isBlocked(logicalEntityId: String): Boolean =
        logicalEntityId in avoidedEntityIds || logicalEntityId in liveClosedEntityIds

    fun withAvoided(logicalEntityId: String): GraphOverlay =
        if (logicalEntityId in avoidedEntityIds) this
        else copy(avoidedEntityIds = avoidedEntityIds + logicalEntityId)

    fun withoutAvoided(logicalEntityId: String): GraphOverlay =
        if (logicalEntityId !in avoidedEntityIds) this
        else copy(avoidedEntityIds = avoidedEntityIds - logicalEntityId)

    fun toggleAvoided(logicalEntityId: String): GraphOverlay =
        if (isAvoided(logicalEntityId)) withoutAvoided(logicalEntityId)
        else withAvoided(logicalEntityId)

    fun withoutAllAvoided(): GraphOverlay =
        if (avoidedEntityIds.isEmpty()) this else copy(avoidedEntityIds = emptySet())

    fun withWaitOverride(logicalEntityId: String, waitSeconds: Int): GraphOverlay =
        copy(waitOverrideSeconds = waitOverrideSeconds + (logicalEntityId to waitSeconds.coerceAtLeast(0)))

    fun withoutWaitOverride(logicalEntityId: String): GraphOverlay =
        copy(waitOverrideSeconds = waitOverrideSeconds - logicalEntityId)

    fun effectiveQueueWaitSeconds(logicalEntityId: String, defaultPresetWaitSeconds: Int): Int =
        waitOverrideSeconds[logicalEntityId] ?: defaultPresetWaitSeconds
}
