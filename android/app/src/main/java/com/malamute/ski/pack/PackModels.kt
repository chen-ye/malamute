package com.malamute.ski.pack

import kotlinx.serialization.Serializable

@Serializable
enum class GradingSystem {
    NA,
    EU
}

@Serializable
data class PackStats(
    val nodes: Int = 0,
    val edges: Int = 0,
    val bowls: Int = 0,
    val pois: Int = 0,
    val runs: Int = 0,
    val lifts: Int = 0
)

@Serializable
data class PackManifest(
    val resort_id: String,
    val name: String,
    val pack_hash: String,
    val bbox: List<Double> = emptyList(),
    val grading_system: GradingSystem = GradingSystem.NA,
    val dem_tile_size: Int = 256,
    val stats: PackStats = PackStats(),
    val base_down_bearing_deg: Double? = null
) {
    val centerLat: Double
        get() = if (bbox.size >= 4) (bbox[1] + bbox[3]) / 2.0 else 37.6308

    val centerLon: Double
        get() = if (bbox.size >= 4) (bbox[0] + bbox[2]) / 2.0 else -119.0326
}
