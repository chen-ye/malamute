package com.malamute.ski.routing

import com.malamute.ski.graph.GeoPoint
import com.malamute.ski.graph.GraphOverlay
import com.malamute.ski.graph.PoiServiceFlags
import com.malamute.ski.graph.SkiGraph
import com.malamute.ski.graph.SkiPoi
import com.malamute.ski.graph.canonicalPoiCategory
import com.malamute.ski.ui.components.UnitFormatter
import com.malamute.ski.ui.components.formatPoiCategoryLabel
import java.util.Locale

data class BrowseSectionTotals(
    val lifts: Int,
    val pois: Int,
    val runs: Int
)

data class SearchSectionTotals(
    val totalLifts: Int = 0,
    val totalPois: Int = 0,
    val totalRunsAndBowls: Int = 0
)

data class DestinationSearchResult(
    val items: List<SearchDestination>,
    val totals: SearchSectionTotals
)

enum class PoiSearchFilter(val label: String) {
    RESTROOMS("Restrooms"),
    FOOD_LODGES("Food & Lodges"),
    PATROL_AID("Patrol & Aid"),
    PARKING("Parking"),
    SHUTTLE("Shuttle"),
    TICKETS_SHOP("Tickets & Shop")
}

object DestinationSearch {
    private val GEO_URI_REGEX = Regex("""^geo:\s*([-+]?\d+(?:\.\d+)?)\s*,\s*([-+]?\d+(?:\.\d+)?).*$""", RegexOption.IGNORE_CASE)
    private val DECIMAL_PAIR_REGEX = Regex("""^\s*([-+]?\d+(?:\.\d+)?)\s*[,\s]\s*([-+]?\d+(?:\.\d+)?)\s*$""")
    private val CARDINAL_PAIR_REGEX = Regex(
        """^\s*(\d+(?:\.\d+)?)\s*°?\s*([NS])\s*[,;\s]+\s*(\d+(?:\.\d+)?)\s*°?\s*([EW])\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val WORD_SPLIT_REGEX = Regex("""[\s/_·,\-]+""")
    private const val MAX_UNNAMED_SYNONYM_ROWS = 12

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

    fun poiMatchesFilter(poi: SkiPoi, filter: PoiSearchFilter): Boolean {
        if (poi.parentPoiId != null) return false
        val cat = canonicalPoiCategory(poi.category)
        val flags = poi.serviceFlags
        return when (filter) {
            PoiSearchFilter.RESTROOMS ->
                cat == "toilets" || poi.hasToilets || (flags and PoiServiceFlags.TOILETS) != 0
            PoiSearchFilter.FOOD_LODGES ->
                cat in setOf("lodge", "restaurant", "cafe", "bar", "shelter") ||
                    (flags and (PoiServiceFlags.RESTAURANT or PoiServiceFlags.CAFE or PoiServiceFlags.BAR or PoiServiceFlags.SHELTER)) != 0
            PoiSearchFilter.PATROL_AID ->
                cat in setOf("patrol", "first_aid") || (flags and PoiServiceFlags.PATROL) != 0
            PoiSearchFilter.PARKING ->
                cat == "parking" || (flags and PoiServiceFlags.PARKING) != 0
            PoiSearchFilter.SHUTTLE ->
                cat == "shuttle" || (flags and PoiServiceFlags.SHUTTLE) != 0
            PoiSearchFilter.TICKETS_SHOP ->
                cat in setOf("ticket", "rental", "ski_school", "information") ||
                    (flags and (PoiServiceFlags.TICKET or PoiServiceFlags.RENTAL or PoiServiceFlags.SKI_SCHOOL or PoiServiceFlags.INFORMATION)) != 0
        }
    }

    fun availablePoiFilters(graph: SkiGraph): List<PoiSearchFilter> =
        PoiSearchFilter.entries.filter { filter ->
            graph.pois.any { poiMatchesFilter(it, filter) }
        }

    private sealed interface SynonymMatchSpec {
        fun matches(poi: SkiPoi): Boolean
    }

    private class FilterSynonym(val filter: PoiSearchFilter) : SynonymMatchSpec {
        override fun matches(poi: SkiPoi): Boolean = poiMatchesFilter(poi, filter)
    }

    private class CategoryAndFlagSynonym(
        val categories: Set<String>,
        val flagMask: Int
    ) : SynonymMatchSpec {
        override fun matches(poi: SkiPoi): Boolean {
            if (poi.parentPoiId != null) return false
            val cat = canonicalPoiCategory(poi.category)
            return cat in categories || (poi.serviceFlags and flagMask) != 0
        }
    }

    fun browseSectionTotals(graph: SkiGraph): BrowseSectionTotals {
        var lifts = 0
        var pois = 0
        var runs = 0
        for (dest in graph.searchableDestinations) {
            when (dest) {
                is SearchDestination.Lift -> lifts++
                is SearchDestination.Poi -> {
                    if (dest.poi.isNamed && dest.poi.poiTier != 3 && dest.poi.parentPoiId == null) {
                        pois++
                    }
                }
                is SearchDestination.RunOrBowl -> runs++
                is SearchDestination.Coordinates -> Unit
            }
        }
        return BrowseSectionTotals(lifts = lifts, pois = pois, runs = runs)
    }

    private fun resolveSynonymSpec(lowerQuery: String): SynonymMatchSpec? {
        val tokens = lowerQuery.split(WORD_SPLIT_REGEX).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        val joined = tokens.joinToString(" ")
        return when {
            tokens.all {
                it in setOf("wc", "toilet", "toilets", "bathroom", "bathrooms", "restroom", "restrooms", "lavatory") ||
                    it.startsWith("restroom") ||
                    it.startsWith("bathroom") ||
                    it.startsWith("toilet")
            } -> FilterSynonym(PoiSearchFilter.RESTROOMS)

            joined in setOf("first aid", "ski patrol", "mountain rescue") || tokens.all {
                it in setOf("patrol", "rescue", "medical", "clinic", "aid", "medic") ||
                    it.startsWith("patrol")
            } -> FilterSynonym(PoiSearchFilter.PATROL_AID)

            tokens.all { it in setOf("coffee", "cafe", "espresso") } ->
                CategoryAndFlagSynonym(setOf("cafe"), PoiServiceFlags.CAFE)

            tokens.all { it in setOf("bar", "pub", "drink", "drinks", "apres", "après", "beer") } ->
                CategoryAndFlagSynonym(setOf("bar", "restaurant"), PoiServiceFlags.BAR or PoiServiceFlags.RESTAURANT)

            tokens.all { it in setOf("food", "lunch", "eat", "dining", "dinner", "breakfast", "snack") } ->
                FilterSynonym(PoiSearchFilter.FOOD_LODGES)

            joined in setOf("bus stop", "shuttle bus", "shuttle stop") || tokens.all {
                it in setOf("bus", "shuttle", "transit") || it.startsWith("shuttle")
            } -> FilterSynonym(PoiSearchFilter.SHUTTLE)

            joined in setOf("parking lot", "day lot", "car park") || tokens.all {
                it in setOf("parking", "lot", "car", "garage") || it.startsWith("parking")
            } -> FilterSynonym(PoiSearchFilter.PARKING)

            joined in setOf(
                "lift ticket",
                "lift tickets",
                "ticket office",
                "ski rental",
                "ski rentals",
                "ski shop",
                "ski school",
                "guest services"
            ) || tokens.all {
                it in setOf("gear", "rental", "rentals", "shop", "ticket", "tickets", "pass", "lesson", "lessons", "school", "info", "information") ||
                    it.startsWith("rental") ||
                    it.startsWith("ticket") ||
                    it.startsWith("lesson")
            } -> FilterSynonym(PoiSearchFilter.TICKETS_SHOP)

            joined in setOf("warming hut", "warming shelter") || tokens.all {
                it in setOf("warming", "hut", "shelter")
            } -> CategoryAndFlagSynonym(setOf("shelter", "lodge"), PoiServiceFlags.SHELTER)

            tokens.all { it in setOf("view", "viewpoint", "overlook", "scenic") || it.startsWith("overlook") } ->
                CategoryAndFlagSynonym(setOf("viewpoint"), 0)

            else -> null
        }
    }

    fun search(
        graph: SkiGraph,
        query: String,
        overlay: GraphOverlay = GraphOverlay(),
        limit: Int = 60
    ): List<SearchDestination> = search(
        graph = graph,
        query = query,
        overlay = overlay,
        poiFilter = null,
        originPoint = null,
        unitSystem = UnitSystem.METRIC,
        limit = limit
    )

    fun search(
        graph: SkiGraph,
        query: String,
        overlay: GraphOverlay = GraphOverlay(),
        poiFilter: PoiSearchFilter? = null,
        originPoint: GeoPoint? = null,
        unitSystem: UnitSystem = UnitSystem.METRIC,
        limit: Int = 60
    ): List<SearchDestination> = searchWithTotals(
        graph = graph,
        query = query,
        overlay = overlay,
        poiFilter = poiFilter,
        originPoint = originPoint,
        unitSystem = unitSystem,
        limit = limit
    ).items

    fun searchWithTotals(
        graph: SkiGraph,
        query: String,
        overlay: GraphOverlay = GraphOverlay(),
        poiFilter: PoiSearchFilter? = null,
        originPoint: GeoPoint? = null,
        unitSystem: UnitSystem = UnitSystem.METRIC,
        limit: Int = 60
    ): DestinationSearchResult {
        val trimmed = query.trim()
        val lower = trimmed.lowercase()
        val refOrigin = originPoint ?: GeoPoint(graph.manifest.centerLat, graph.manifest.centerLon)
        val results = ArrayList<SearchDestination>()

        if (limit <= 0) return DestinationSearchResult(emptyList(), SearchSectionTotals())
        if (poiFilter == null) {
            parseCoordinates(trimmed)?.let { pt ->
                val distM = GeoMath.haversineMeters(
                    pt.lat,
                    pt.lon,
                    graph.manifest.centerLat,
                    graph.manifest.centerLon
                )
                val distFromResortKm = distM / 1000.0
                val distStr = UnitFormatter.formatDistance(distM, unitSystem)
                val subtitle = if (distFromResortKm <= 40.0) {
                    "GPS Coordinates · $distStr from resort center"
                } else {
                    "GPS Coordinates ($distStr away — outside resort bounds)"
                }
                results.add(
                    SearchDestination.Coordinates(
                        title = String.format(Locale.US, "%.5f, %.5f", pt.lat, pt.lon),
                        subtitle = subtitle,
                        lat = pt.lat,
                        lon = pt.lon
                    )
                )
            }
        }
        if (results.size >= limit) return DestinationSearchResult(results.take(limit), SearchSectionTotals())

        fun formatPoiItem(dest: SearchDestination.Poi): SearchDestination.Poi {
            val distM = GeoMath.haversineMeters(refOrigin.lat, refOrigin.lon, dest.lat, dest.lon)
            val distStr = UnitFormatter.formatDistance(distM, unitSystem)
            val eleStr = dest.eleM?.takeIf { it.isFinite() && it > 0.0 }?.let {
                UnitFormatter.formatElevation(it, unitSystem)
            }
            val catLabel = formatPoiCategoryLabel(dest.poi.category)
            val basePrefix = when {
                dest.parentPoiName != null -> "$catLabel · inside ${dest.parentPoiName}"
                !dest.poi.isNamed -> "Standalone"
                else -> catLabel
            }
            val formattedSub = buildString {
                append(basePrefix)
                append(" · ")
                append(distStr)
                if (eleStr != null) {
                    append(" · ")
                    append(eleStr)
                }
            }
            return dest.copy(subtitle = formattedSub)
        }

        fun formatRunItem(dest: SearchDestination.RunOrBowl): SearchDestination.RunOrBowl {
            if (dest.isBowl || dest.lengthM <= 0.0) return dest
            val tier = dest.difficulty.toRiderTier(graph.manifest.grading_system)
            val lenStr = UnitFormatter.formatDistance(dest.lengthM, unitSystem)
            val formattedSub = buildString {
                append(tier.displayLabel)
                if (dest.pisteRef.isNotBlank()) append(" · #${dest.pisteRef}")
                append(" · ")
                append(lenStr)
            }
            return dest.copy(subtitle = formattedSub)
        }

        val queryTokens = lower.split(WORD_SPLIT_REGEX).filter { it.isNotEmpty() }

        fun matchesQueryText(text: String): Boolean {
            if (lower.isEmpty()) return true
            val low = text.lowercase()
            if (low.contains(lower)) return true
            return queryTokens.size > 1 && queryTokens.all { tok -> low.contains(tok) }
        }

        fun poiSearchableOwnText(dest: SearchDestination.Poi): String {
            val catLabel = formatPoiCategoryLabel(dest.poi.category)
            return if (dest.poi.parentPoiId != null) {
                "${dest.title} $catLabel ${dest.poi.category}"
            } else {
                buildString {
                    append(dest.title)
                    append(' ')
                    append(catLabel)
                    append(' ')
                    append(dest.poi.category)
                    if (dest.capabilities.isNotEmpty()) {
                        append(' ')
                        append(dest.capabilities.joinToString(" "))
                    }
                    if (dest.hostedVenueNames.isNotEmpty()) {
                        append(' ')
                        append(dest.hostedVenueNames.joinToString(" "))
                    }
                }
            }
        }

        // Case 1: Blank browse (query.isBlank() && poiFilter == null)
        // Exclude Tier 3 / unnamed POIs and colocated child POIs; present Lifts -> Lodges & Landmarks -> Runs & Bowls
        if (lower.isEmpty() && poiFilter == null) {
            val lifts = ArrayList<SearchDestination.Lift>()
            val pois = ArrayList<SearchDestination.Poi>()
            val runs = ArrayList<SearchDestination.RunOrBowl>()
            for (dest in graph.searchableDestinations) {
                when (dest) {
                    is SearchDestination.Lift -> lifts += dest
                    is SearchDestination.Poi -> {
                        if (dest.poi.isNamed && dest.poi.poiTier != 3 && dest.poi.parentPoiId == null) {
                            pois += formatPoiItem(dest)
                        }
                    }
                    is SearchDestination.RunOrBowl -> runs += formatRunItem(dest)
                    is SearchDestination.Coordinates -> Unit
                }
            }

            fun sortBlockedLast(a: SearchDestination): Int {
                val blocked = when (a) {
                    is SearchDestination.Lift -> overlay.isBlocked(a.logicalEntityId)
                    is SearchDestination.RunOrBowl -> overlay.isBlocked(a.logicalEntityId)
                    else -> false
                }
                return if (blocked) 1 else 0
            }

            val sortedLifts = lifts.sortedWith(compareBy<SearchDestination.Lift> { sortBlockedLast(it) }.thenBy { it.title.lowercase() })
            val sortedPois = pois.sortedWith(compareBy<SearchDestination.Poi> { it.poi.poiTier }.thenBy { it.title.lowercase() })
            val sortedRuns = runs.sortedWith(compareBy<SearchDestination.RunOrBowl> { sortBlockedLast(it) }.thenBy { it.title.lowercase() })

            val remainingBudget = (limit - results.size).coerceAtLeast(0)
            val totalAvailable = sortedLifts.size + sortedPois.size + sortedRuns.size
            if (totalAvailable <= remainingBudget) {
                results.addAll(sortedLifts)
                results.addAll(sortedPois)
                results.addAll(sortedRuns)
            } else {
                val perBucketFloor = remainingBudget / 3
                var liftTake = minOf(sortedLifts.size, perBucketFloor)
                var poiTake = minOf(sortedPois.size, perBucketFloor)
                var runTake = minOf(sortedRuns.size, perBucketFloor)
                var spare = remainingBudget - (liftTake + poiTake + runTake)
                if (spare > 0 && sortedLifts.size > liftTake) {
                    val add = minOf(spare, sortedLifts.size - liftTake)
                    liftTake += add
                    spare -= add
                }
                if (spare > 0 && sortedPois.size > poiTake) {
                    val add = minOf(spare, sortedPois.size - poiTake)
                    poiTake += add
                    spare -= add
                }
                if (spare > 0 && sortedRuns.size > runTake) {
                    val add = minOf(spare, sortedRuns.size - runTake)
                    runTake += add
                }
                results.addAll(sortedLifts.take(liftTake))
                results.addAll(sortedPois.take(poiTake))
                results.addAll(sortedRuns.take(runTake))
            }
            return DestinationSearchResult(
                items = results,
                totals = SearchSectionTotals(
                    totalLifts = sortedLifts.size,
                    totalPois = sortedPois.size,
                    totalRunsAndBowls = sortedRuns.size
                )
            )
        }

        // Case 2: Active POI filter chip OR Synonym query -> Hybrid Consolidated Lodges + Standalone Utilities nearest-first
        val synonymSpec = if (poiFilter != null) FilterSynonym(poiFilter) else resolveSynonymSpec(lower)
        if (poiFilter != null || synonymSpec != null) {
            val activeSpec = synonymSpec!!
            val matchingPois = graph.searchableDestinations
                .asSequence()
                .filterIsInstance<SearchDestination.Poi>()
                .filter { dest ->
                    activeSpec.matches(dest.poi) && (
                        poiFilter == null ||
                            lower.isEmpty() ||
                            matchesQueryText(poiSearchableOwnText(dest))
                        )
                }
                .map { dest ->
                    val formatted = formatPoiItem(dest)
                    val distM = GeoMath.haversineMeters(refOrigin.lat, refOrigin.lon, formatted.lat, formatted.lon)
                    formatted to distM
                }
                .sortedWith(compareBy<Pair<SearchDestination.Poi, Double>> { it.second }.thenBy { it.first.title.lowercase() })
                .toList()

            val cappedPois = ArrayList<SearchDestination.Poi>()
            var unnamedCount = 0
            for ((dest, _) in matchingPois) {
                if (!dest.poi.isNamed) {
                    if (unnamedCount >= MAX_UNNAMED_SYNONYM_ROWS) continue
                    unnamedCount++
                }
                cappedPois += dest
            }

            // On typed synonym queries without chip, include named POI title matches (even across categories)
            // and direct Lift/Run matches ahead of category-only synonym hits so exact matches are never starved.
            if (poiFilter == null && lower.isNotEmpty()) {
                val directPoiTitleMatches = graph.searchableDestinations
                    .asSequence()
                    .filterIsInstance<SearchDestination.Poi>()
                    .filter { it.poi.isNamed && matchesQueryText(it.title) }
                    .map { dest ->
                        val formatted = formatPoiItem(dest)
                        val distM = GeoMath.haversineMeters(refOrigin.lat, refOrigin.lon, formatted.lat, formatted.lon)
                        formatted to distM
                    }
                    .sortedWith(
                        compareBy<Pair<SearchDestination.Poi, Double>> {
                            if (it.first.title.lowercase().startsWith(lower)) 0 else 1
                        }.thenBy {
                            if (it.first.poi.parentPoiId != null) 1 else 0
                        }.thenBy {
                            it.second
                        }.thenBy {
                            it.first.title.lowercase()
                        }
                    )
                    .map { it.first }
                    .toList()
                val directPoiIds = directPoiTitleMatches.mapTo(HashSet()) { it.id }
                val categoryOnlyPois = cappedPois.filter { it.id !in directPoiIds }

                val directNonPoiMatches = graph.searchableDestinations
                    .mapNotNull { dest ->
                        when (dest) {
                            is SearchDestination.Lift -> if (matchesQueryText(dest.title)) dest else null
                            is SearchDestination.RunOrBowl -> {
                                val text = "${dest.title} ${dest.pisteRef}"
                                if (matchesQueryText(text)) formatRunItem(dest) else null
                            }
                            else -> null
                        }
                    }
                    .sortedWith(
                        compareBy<SearchDestination> {
                            val blocked = when (it) {
                                is SearchDestination.Lift -> overlay.isBlocked(it.logicalEntityId)
                                is SearchDestination.RunOrBowl -> overlay.isBlocked(it.logicalEntityId)
                                else -> false
                            }
                            if (blocked) 1 else 0
                        }.thenBy {
                            if (it.title.lowercase().startsWith(lower)) 0 else 1
                        }.thenBy { it.title.lowercase() }
                    )
                val totals = SearchSectionTotals(
                    totalLifts = directNonPoiMatches.count { it is SearchDestination.Lift },
                    totalPois = directPoiTitleMatches.size + categoryOnlyPois.size,
                    totalRunsAndBowls = directNonPoiMatches.count { it is SearchDestination.RunOrBowl }
                )
                for (dest in directPoiTitleMatches) {
                    if (results.size >= limit) break
                    results.add(dest)
                }
                for (dest in directNonPoiMatches) {
                    if (results.size >= limit) break
                    results.add(dest)
                }
                for (dest in categoryOnlyPois) {
                    if (results.size >= limit) break
                    results.add(dest)
                }
                return DestinationSearchResult(items = results, totals = totals)
            }

            val totals = SearchSectionTotals(
                totalLifts = 0,
                totalPois = cappedPois.size,
                totalRunsAndBowls = 0
            )
            for (dest in cappedPois) {
                if (results.size >= limit) break
                results.add(dest)
            }
            return DestinationSearchResult(items = results, totals = totals)
        }

        // Case 3: Explicit typed search (matches Lifts, Runs/Bowls, Consolidated Lodges, Standalone POIs, AND named colocated sub-venues)
        val matched = ArrayList<SearchDestination>()
        for (dest in graph.searchableDestinations) {
            when (dest) {
                is SearchDestination.Poi -> {
                    if (!dest.poi.isNamed && dest.poi.parentPoiId != null) continue
                    if (matchesQueryText(poiSearchableOwnText(dest))) {
                        matched += formatPoiItem(dest)
                    }
                }
                is SearchDestination.RunOrBowl -> {
                    val formatted = formatRunItem(dest)
                    if (matchesQueryText("${formatted.title} ${formatted.subtitle} ${formatted.pisteRef}")) {
                        matched += formatted
                    }
                }
                is SearchDestination.Lift -> {
                    if (matchesQueryText("${dest.title} ${dest.subtitle}")) {
                        matched += dest
                    }
                }
                is SearchDestination.Coordinates -> Unit
            }
        }

        val ranked = matched.sortedWith(
            compareBy<SearchDestination> {
                val blocked = when (it) {
                    is SearchDestination.Lift -> overlay.isBlocked(it.logicalEntityId)
                    is SearchDestination.RunOrBowl -> overlay.isBlocked(it.logicalEntityId)
                    else -> false
                }
                if (blocked) 1 else 0
            }.thenBy {
                if (it.title.lowercase().startsWith(lower)) 0 else 1
            }.thenBy {
                if (it is SearchDestination.Poi && it.poi.parentPoiId != null) 1 else 0
            }.thenBy {
                it.title.lowercase()
            }
        )

        val totals = SearchSectionTotals(
            totalLifts = ranked.count { it is SearchDestination.Lift },
            totalPois = ranked.count { it is SearchDestination.Poi },
            totalRunsAndBowls = ranked.count { it is SearchDestination.RunOrBowl }
        )
        for (item in ranked) {
            if (results.size >= limit) break
            results.add(item)
        }
        return DestinationSearchResult(items = results, totals = totals)
    }

    private fun validateLatLon(lat: Double?, lon: Double?): GeoPoint? {
        if (lat == null || lon == null) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return GeoPoint(lat, lon)
    }
}
