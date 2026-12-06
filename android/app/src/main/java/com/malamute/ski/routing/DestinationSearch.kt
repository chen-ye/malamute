package com.malamute.ski.routing

import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.SkiGraph

object DestinationSearch {
    private val GEO_URI_REGEX = Regex("""^geo:\s*([-+]?\d+(?:\.\d+)?)\s*,\s*([-+]?\d+(?:\.\d+)?).*$""", RegexOption.IGNORE_CASE)
    private val DECIMAL_PAIR_REGEX = Regex("""^\s*([-+]?\d+(?:\.\d+)?)\s*[,\s]\s*([-+]?\d+(?:\.\d+)?)\s*$""")
    private val CARDINAL_PAIR_REGEX = Regex(
        """^\s*(\d+(?:\.\d+)?)\s*°?\s*([NS])\s*[,;\s]+\s*(\d+(?:\.\d+)?)\s*°?\s*([EW])\s*$""",
        RegexOption.IGNORE_CASE
    )

    fun parseCoordinates(input: String): GeoPoint? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null

        GEO_URI_REGEX.matchEntire(trimmed)?.let { m ->
            return validateLatLon(m.groupValues[1].toDoubleOrNull(), m.groupValues[2].toDoubleOrNull())
        }

        DECIMAL_PAIR_REGEX.matchEntire(trimmed)?.let { m ->
            return validateLatLon(m.groupValues[1].toDoubleOrNull(), m.groupValues[2].toDoubleOrNull())
        }

        CARDINAL_PAIR_REGEX.matchEntire(trimmed)?.let { m ->
            val latAbs = m.groupValues[1].toDoubleOrNull() ?: return null
            val latHem = m.groupValues[2].uppercase()
            val lonAbs = m.groupValues[3].toDoubleOrNull() ?: return null
            val lonHem = m.groupValues[4].uppercase()
            val lat = if (latHem == "S") -latAbs else latAbs
            val lon = if (lonHem == "W") -lonAbs else lonAbs
            return validateLatLon(lat, lon)
        }

        return null
    }

    fun search(
        graph: SkiGraph,
        query: String,
        overlay: GraphOverlay = GraphOverlay(),
        limit: Int = 60
    ): List<SearchDestination> {
        val trimmed = query.trim()
        val results = ArrayList<SearchDestination>()

        parseCoordinates(trimmed)?.let { pt ->
            val distFromResortKm = GeoMath.haversineMeters(
                pt.lat,
                pt.lon,
                graph.manifest.centerLat,
                graph.manifest.centerLon
            ) / 1000.0
            val subtitle = if (distFromResortKm <= 40.0) {
                "GPS Coordinates · ${"%.1f".format(distFromResortKm)} km from resort center"
            } else {
                "GPS Coordinates (${"%.0f".format(distFromResortKm)} km away — outside resort bounds)"
            }
            results.add(
                SearchDestination.Coordinates(
                    title = "${"%.5f".format(pt.lat)}, ${"%.5f".format(pt.lon)}",
                    subtitle = subtitle,
                    lat = pt.lat,
                    lon = pt.lon
                )
            )
        }

        val lower = trimmed.lowercase()
        val pool = if (lower.isEmpty()) {
            graph.searchableDestinations
        } else {
            graph.searchableDestinations.filter { dest ->
                dest.title.lowercase().contains(lower) ||
                    dest.subtitle.lowercase().contains(lower) ||
                    (dest is SearchDestination.RunOrBowl && dest.pisteRef.lowercase().contains(lower))
            }
        }

        // Prioritize prefix matches, then open entities over closed ones
        val ranked = pool.sortedWith(
            compareBy<SearchDestination> {
                val blocked = when (it) {
                    is SearchDestination.Lift -> overlay.isBlocked(it.logicalEntityId)
                    is SearchDestination.RunOrBowl -> overlay.isBlocked(it.logicalEntityId)
                    else -> false
                }
                if (blocked) 1 else 0
            }.thenBy {
                if (lower.isNotEmpty() && it.title.lowercase().startsWith(lower)) 0 else 1
            }.thenBy {
                it.title.lowercase()
            }
        )

        for (item in ranked) {
            if (results.size >= limit) break
            results.add(item)
        }
        return results
    }

    private fun validateLatLon(lat: Double?, lon: Double?): GeoPoint? {
        if (lat == null || lon == null) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return GeoPoint(lat, lon)
    }
}
