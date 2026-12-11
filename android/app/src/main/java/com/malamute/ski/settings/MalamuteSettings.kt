package com.malamute.ski.settings

import android.content.Context
import android.content.SharedPreferences
import com.malamute.ski.graph.DifficultyTier
import com.malamute.ski.map.MapLightingMode
import com.malamute.ski.routing.QueueWaitPreset
import com.malamute.ski.routing.RiderProfile
import com.malamute.ski.routing.RiderType
import com.malamute.ski.routing.UnitSystem

enum class WatchNotificationFormat(val label: String) {
    CLEAN_TEXT("Clean Text"),
    EMOJI_DIFFICULTY("Emoji Difficulty")
}

enum class RoutePreviewMode(val label: String) {
    STEP_PREVIEW("Step Preview"),
    HIGH_FIDELITY_SIM("High-Fidelity Sim")
}

data class MalamuteSettings(
    val watchTurnAlertsEnabled: Boolean = true,
    val watchFormat: WatchNotificationFormat = WatchNotificationFormat.CLEAN_TEXT,
    val allowLockScreenNav: Boolean = false,
    val captureBtMediaButton: Boolean = false,
    val manifestUrl: String = DEFAULT_MANIFEST_URL,
    val mapLightingMode: MapLightingMode = MapLightingMode.DAYLIGHT,
    val routePreviewMode: RoutePreviewMode = RoutePreviewMode.STEP_PREVIEW,
    val defaultSimSpeed: Double = 1.0,
    val worldBasemapEnabled: Boolean = true,
    val showDifficultyOnRoute: Boolean = true,
    val dimOffRouteTrails: Boolean = true,
    val pocketTrackingEnabled: Boolean = false,
    val showBreadcrumbs: Boolean = true
) {
    companion object {
        const val DEFAULT_MANIFEST_URL =
            "https://github.com/chen-ye/malamute/releases/download/packs/manifest.json"
        val SIM_SPEED_PRESETS = listOf(1.0, 3.0, 5.0)

        fun normalizeSimSpeed(raw: Double): Double =
            SIM_SPEED_PRESETS.minBy { kotlin.math.abs(it - raw) }
    }
}

class MalamutePreferencesStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): MalamuteSettings {
        val watchFormatName = prefs.getString(KEY_WATCH_FORMAT, WatchNotificationFormat.CLEAN_TEXT.name)
        val watchFormat = WatchNotificationFormat.entries.firstOrNull { it.name == watchFormatName }
            ?: WatchNotificationFormat.CLEAN_TEXT
        val manifestUrl = prefs.getString(KEY_MANIFEST_URL, MalamuteSettings.DEFAULT_MANIFEST_URL)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: MalamuteSettings.DEFAULT_MANIFEST_URL
        val lightingModeName = prefs.getString(KEY_MAP_LIGHTING_MODE, MapLightingMode.DAYLIGHT.name)
        val mapLightingMode = MapLightingMode.entries.firstOrNull { it.name == lightingModeName }
            ?: MapLightingMode.DAYLIGHT
        val previewModeName = prefs.getString(KEY_ROUTE_PREVIEW_MODE, RoutePreviewMode.STEP_PREVIEW.name)
        val routePreviewMode = RoutePreviewMode.entries.firstOrNull { it.name == previewModeName }
            ?: RoutePreviewMode.STEP_PREVIEW
        val defaultSimSpeed = MalamuteSettings.normalizeSimSpeed(
            prefs.getFloat(KEY_DEFAULT_SIM_SPEED, 1.0f).toDouble()
        )
        return MalamuteSettings(
            watchTurnAlertsEnabled = prefs.getBoolean(KEY_WATCH_TURN_ALERTS, true),
            watchFormat = watchFormat,
            allowLockScreenNav = prefs.getBoolean(KEY_ALLOW_LOCK_SCREEN_NAV, false),
            captureBtMediaButton = prefs.getBoolean(KEY_CAPTURE_BT_MEDIA, false),
            manifestUrl = manifestUrl,
            mapLightingMode = mapLightingMode,
            routePreviewMode = routePreviewMode,
            defaultSimSpeed = defaultSimSpeed,
            worldBasemapEnabled = prefs.getBoolean(KEY_WORLD_BASEMAP_ENABLED, true),
            showDifficultyOnRoute = prefs.getBoolean(KEY_SHOW_DIFFICULTY_ON_ROUTE, true),
            dimOffRouteTrails = prefs.getBoolean(KEY_DIM_OFF_ROUTE_TRAILS, true),
            pocketTrackingEnabled = prefs.getBoolean(KEY_POCKET_TRACKING_ENABLED, false),
            showBreadcrumbs = prefs.getBoolean(KEY_SHOW_BREADCRUMBS, true)
        )
    }

    fun hasPromptedLocationOnStart(): Boolean =
        prefs.getBoolean(KEY_PROMPTED_LOCATION_ON_START, false)

    fun markLocationPromptedOnStart() {
        prefs.edit().putBoolean(KEY_PROMPTED_LOCATION_ON_START, true).apply()
    }

    fun save(settings: MalamuteSettings) {
        val cleanUrl = settings.manifestUrl.trim().ifEmpty { MalamuteSettings.DEFAULT_MANIFEST_URL }
        val normalizedSpeed = MalamuteSettings.normalizeSimSpeed(settings.defaultSimSpeed)
        prefs.edit()
            .putBoolean(KEY_WATCH_TURN_ALERTS, settings.watchTurnAlertsEnabled)
            .putString(KEY_WATCH_FORMAT, settings.watchFormat.name)
            .putBoolean(KEY_ALLOW_LOCK_SCREEN_NAV, settings.allowLockScreenNav)
            .putBoolean(KEY_CAPTURE_BT_MEDIA, settings.captureBtMediaButton)
            .putString(KEY_MANIFEST_URL, cleanUrl)
            .putString(KEY_MAP_LIGHTING_MODE, settings.mapLightingMode.name)
            .putString(KEY_ROUTE_PREVIEW_MODE, settings.routePreviewMode.name)
            .putFloat(KEY_DEFAULT_SIM_SPEED, normalizedSpeed.toFloat())
            .putBoolean(KEY_WORLD_BASEMAP_ENABLED, settings.worldBasemapEnabled)
            .putBoolean(KEY_SHOW_DIFFICULTY_ON_ROUTE, settings.showDifficultyOnRoute)
            .putBoolean(KEY_DIM_OFF_ROUTE_TRAILS, settings.dimOffRouteTrails)
            .putBoolean(KEY_POCKET_TRACKING_ENABLED, settings.pocketTrackingEnabled)
            .putBoolean(KEY_SHOW_BREADCRUMBS, settings.showBreadcrumbs)
            .apply()
    }

    fun loadRiderProfile(): RiderProfile {
        val riderType = prefs.getString(KEY_RIDER_TYPE, RiderType.SKIER.name)
            ?.let { name -> RiderType.entries.firstOrNull { it.name == name } }
            ?: RiderType.SKIER
        val maxDiff = prefs.getString(KEY_MAX_DIFFICULTY, DifficultyTier.BLACK.name)
            ?.let { name -> DifficultyTier.entries.firstOrNull { it.name == name } }
            ?: DifficultyTier.BLACK
        val queuePreset = prefs.getString(KEY_QUEUE_WAIT, QueueWaitPreset.NORMAL.name)
            ?.let { name -> QueueWaitPreset.entries.firstOrNull { it.name == name } }
            ?: QueueWaitPreset.NORMAL
        val unitSystem = prefs.getString(KEY_UNIT_SYSTEM, UnitSystem.METRIC.name)
            ?.let { name -> UnitSystem.entries.firstOrNull { it.name == name } }
            ?: UnitSystem.METRIC

        val avoidCatwalks = prefs.getBoolean(KEY_AVOID_CATWALKS, false)
        val avoidSurfaceLifts = prefs.getBoolean(KEY_AVOID_SURFACE_LIFTS, false)

        return RiderProfile(
            riderType = riderType,
            maxDifficulty = maxDiff,
            avoidCatwalks = avoidCatwalks,
            avoidSurfaceLifts = avoidSurfaceLifts,
            queueWaitPreset = queuePreset,
            unitSystem = unitSystem,
            avoidMoguls = prefs.getBoolean(KEY_AVOID_MOGULS, false),
            avoidGlades = prefs.getBoolean(KEY_AVOID_GLADES, false)
        )
    }

    fun saveRiderProfile(profile: RiderProfile) {
        prefs.edit()
            .putString(KEY_RIDER_TYPE, profile.riderType.name)
            .putString(KEY_MAX_DIFFICULTY, profile.maxDifficulty.name)
            .putBoolean(KEY_AVOID_CATWALKS, profile.avoidCatwalks)
            .putBoolean(KEY_AVOID_SURFACE_LIFTS, profile.avoidSurfaceLifts)
            .putString(KEY_QUEUE_WAIT, profile.queueWaitPreset.name)
            .putString(KEY_UNIT_SYSTEM, profile.unitSystem.name)
            .putBoolean(KEY_AVOID_MOGULS, profile.avoidMoguls)
            .putBoolean(KEY_AVOID_GLADES, profile.avoidGlades)
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "malamute_settings_prefs"
        private const val KEY_WATCH_TURN_ALERTS = "watch_turn_alerts"
        private const val KEY_WATCH_FORMAT = "watch_format"
        private const val KEY_ALLOW_LOCK_SCREEN_NAV = "allow_lock_screen_nav"
        private const val KEY_CAPTURE_BT_MEDIA = "capture_bt_media"
        private const val KEY_MANIFEST_URL = "manifest_url"
        private const val KEY_MAP_LIGHTING_MODE = "map_lighting_mode"
        private const val KEY_ROUTE_PREVIEW_MODE = "route_preview_mode"
        private const val KEY_DEFAULT_SIM_SPEED = "default_sim_speed"
        private const val KEY_WORLD_BASEMAP_ENABLED = "world_basemap_enabled"
        private const val KEY_SHOW_DIFFICULTY_ON_ROUTE = "show_difficulty_on_route"
        private const val KEY_DIM_OFF_ROUTE_TRAILS = "dim_off_route_trails"
        private const val KEY_POCKET_TRACKING_ENABLED = "pocket_tracking_enabled"
        private const val KEY_SHOW_BREADCRUMBS = "show_breadcrumbs"
        private const val KEY_PROMPTED_LOCATION_ON_START = "prompted_location_on_start"

        private const val KEY_RIDER_TYPE = "rider_type"
        private const val KEY_MAX_DIFFICULTY = "max_difficulty"
        private const val KEY_AVOID_CATWALKS = "avoid_catwalks"
        private const val KEY_AVOID_SURFACE_LIFTS = "avoid_surface_lifts"
        private const val KEY_QUEUE_WAIT = "queue_wait"
        private const val KEY_UNIT_SYSTEM = "unit_system"
        private const val KEY_AVOID_MOGULS = "avoid_moguls"
        private const val KEY_AVOID_GLADES = "avoid_glades"
    }
}
