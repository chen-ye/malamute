package com.malamute.ski.nav

import android.app.ActivityManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.malamute.ski.settings.MalamutePreferencesStore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

enum class NavServiceCommand {
    REPEAT_CUE,
    TOGGLE_MUTE
}

enum class ServiceMode {
    ACTIVE_NAVIGATION,
    PASSIVE_POCKET
}

object NavServiceCommandBus {
    private val _commands = MutableSharedFlow<NavServiceCommand>(extraBufferCapacity = 16)
    val commands: SharedFlow<NavServiceCommand> = _commands.asSharedFlow()

    fun emit(command: NavServiceCommand) {
        _commands.tryEmit(command)
    }
}

/**
 * Location-typed foreground service keeping Pocket-first GPS + TTS + Garmin alerts (in
 * [ServiceMode.ACTIVE_NAVIGATION]) or passive Pocket Mode breadcrumb tracking (in
 * [ServiceMode.PASSIVE_POCKET]) alive.
 *
 * Strictly posts Channel 1 ([GarminNotificationManager.STATUS_NOTIFICATION_ID]) once per
 * active mode at `startForeground()` with static copy (`"Malamute · Navigation active"` or
 * `"Malamute · Location tracking active"`) and never mutates it across GPS/distance ticks.
 * Channel 2 watch alerts are strictly suppressed while running in [ServiceMode.PASSIVE_POCKET].
 */
class MalamuteNavService : Service() {

    private var hasStartedForeground = false
    private var activeForegroundMode: ServiceMode? = null
    private var activeIsLapMode: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_REPEAT -> {
                if (activeForegroundMode != ServiceMode.PASSIVE_POCKET) {
                    NavServiceCommandBus.emit(NavServiceCommand.REPEAT_CUE)
                }
                if (!hasStartedForeground) {
                    stopSelf()
                }
                return START_NOT_STICKY
            }

            ACTION_MUTE -> {
                if (activeForegroundMode != ServiceMode.PASSIVE_POCKET) {
                    NavServiceCommandBus.emit(NavServiceCommand.TOGGLE_MUTE)
                }
                if (!hasStartedForeground) {
                    stopSelf()
                }
                return START_NOT_STICKY
            }

            ACTION_STOP -> {
                val fromNotification = intent.getBooleanExtra(EXTRA_STOP_FROM_NOTIFICATION, false)
                if (fromNotification) {
                    val prefs = MalamutePreferencesStore(this)
                    val curSettings = prefs.load()
                    if (curSettings.pocketTrackingEnabled) {
                        prefs.save(curSettings.copy(pocketTrackingEnabled = false))
                    }
                    _passiveStopEvents.tryEmit(Unit)
                }
                stopForegroundAndSelf(startId)
                return START_NOT_STICKY
            }

            ACTION_START, null -> {
                hasPendingStart = false
                if (!HardwareLocationDataSource.hasLocationPermission(this)) {
                    stopSelfResult(startId)
                    return START_NOT_STICKY
                }
                val requestedMode = parseServiceMode(intent?.getStringExtra(EXTRA_SERVICE_MODE))
                val requestedLapMode = requestedMode == ServiceMode.ACTIVE_NAVIGATION &&
                    (intent?.getBooleanExtra(EXTRA_IS_LAP_MODE, false) == true)
                if (!hasStartedForeground || activeForegroundMode != requestedMode || activeIsLapMode != requestedLapMode) {
                    val prefs = MalamutePreferencesStore(this)
                    val manager = GarminNotificationManager(
                        context = this,
                        settingsProvider = { prefs.load() },
                        isPassivePocketMode = { requestedMode == ServiceMode.PASSIVE_POCKET }
                    )
                    if (requestedMode == ServiceMode.PASSIVE_POCKET) {
                        manager.cancelActiveTurnNotification()
                    }
                    val staticNotification = manager.buildForegroundStatusNotification(
                        mode = requestedMode,
                        isLapMode = requestedLapMode
                    )
                    try {
                        ServiceCompat.startForeground(
                            this,
                            GarminNotificationManager.STATUS_NOTIFICATION_ID,
                            staticNotification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                        )
                        hasStartedForeground = true
                        activeForegroundMode = requestedMode
                        activeIsLapMode = requestedLapMode
                        currentMode = requestedMode
                        currentIsLapMode = requestedLapMode
                        isServiceRunning = true
                    } catch (_: SecurityException) {
                        isServiceRunning = false
                        currentMode = null
                        currentIsLapMode = false
                        stopSelfResult(startId)
                    } catch (_: RuntimeException) {
                        isServiceRunning = false
                        currentMode = null
                        currentIsLapMode = false
                        stopSelfResult(startId)
                    }
                }
                return START_NOT_STICKY
            }

            else -> return START_NOT_STICKY
        }
    }

    override fun onDestroy() {
        hasStartedForeground = false
        activeForegroundMode = null
        activeIsLapMode = false
        hasPendingStart = false
        currentMode = null
        currentIsLapMode = false
        isServiceRunning = false
        super.onDestroy()
    }

    private fun stopForegroundAndSelf(startId: Int? = null) {
        val prefs = MalamutePreferencesStore(this)
        GarminNotificationManager(this, { prefs.load() }).cancelActiveTurnNotification()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        hasStartedForeground = false
        activeForegroundMode = null
        activeIsLapMode = false
        currentMode = null
        currentIsLapMode = false
        isServiceRunning = false
        if (startId != null) {
            stopSelfResult(startId)
        } else {
            stopSelf()
        }
    }

    companion object {
        const val ACTION_START = "com.malamute.ski.action.START_NAV_SERVICE"
        const val ACTION_STOP = "com.malamute.ski.action.STOP_NAV_SERVICE"
        const val ACTION_REPEAT = "com.malamute.ski.action.REPEAT_CUE"
        const val ACTION_MUTE = "com.malamute.ski.action.TOGGLE_MUTE"
        const val EXTRA_SERVICE_MODE = "com.malamute.ski.extra.SERVICE_MODE"
        const val EXTRA_IS_LAP_MODE = "com.malamute.ski.extra.IS_LAP_MODE"
        const val EXTRA_STOP_FROM_NOTIFICATION = "com.malamute.ski.extra.STOP_FROM_NOTIFICATION"

        private val _passiveStopEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        val passiveStopEvents: SharedFlow<Unit> = _passiveStopEvents.asSharedFlow()

        @Volatile
        var isServiceRunning: Boolean = false
            private set

        @Volatile
        var currentMode: ServiceMode? = null
            private set

        @Volatile
        var currentIsLapMode: Boolean = false
            private set

        @Volatile
        private var hasPendingStart: Boolean = false

        private fun parseServiceMode(raw: String?): ServiceMode =
            ServiceMode.entries.firstOrNull { it.name == raw } ?: ServiceMode.ACTIVE_NAVIGATION

        fun isAppInForeground(context: Context): Boolean {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
            val pid = android.os.Process.myPid()
            val processes = am.runningAppProcesses ?: return false
            return processes.any { proc ->
                proc.pid == pid &&
                    proc.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
            }
        }

        /**
         * API 34+ FGS location guard: requires BOTH foreground process state AND runtime
         * location permission (`ACCESS_FINE_LOCATION` or `ACCESS_COARSE_LOCATION`).
         */
        fun canStartLocationFgs(
            context: Context,
            isForeground: Boolean = isAppInForeground(context)
        ): Boolean = isForeground && HardwareLocationDataSource.hasLocationPermission(context)

        fun startIfPermitted(
            context: Context,
            isForeground: Boolean = isAppInForeground(context),
            mode: ServiceMode = ServiceMode.ACTIVE_NAVIGATION,
            isLapMode: Boolean = false
        ): Boolean {
            val canDeliverTransition = isServiceRunning && HardwareLocationDataSource.hasLocationPermission(context)
            if (!canStartLocationFgs(context, isForeground) && !canDeliverTransition) {
                return false
            }
            val effectiveLap = mode == ServiceMode.ACTIVE_NAVIGATION && isLapMode
            if (isServiceRunning && currentMode == mode && currentIsLapMode == effectiveLap) {
                return true
            }
            hasPendingStart = true
            val intent = Intent(context, MalamuteNavService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_SERVICE_MODE, mode.name)
                putExtra(EXTRA_IS_LAP_MODE, effectiveLap)
            }
            return runCatching {
                ContextCompat.startForegroundService(context, intent)
                true
            }.getOrElse {
                hasPendingStart = false
                false
            }
        }

        fun stop(context: Context) {
            val shouldStopService = isServiceRunning || hasPendingStart
            isServiceRunning = false
            currentMode = null
            currentIsLapMode = false
            hasPendingStart = false
            val prefs = MalamutePreferencesStore(context)
            GarminNotificationManager(context, { prefs.load() }).cancelActiveTurnNotification()
            if (!shouldStopService) {
                return
            }
            val intent = Intent(context, MalamuteNavService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching {
                context.startService(intent)
            }.onFailure {
                context.stopService(Intent(context, MalamuteNavService::class.java))
            }
        }
    }
}
