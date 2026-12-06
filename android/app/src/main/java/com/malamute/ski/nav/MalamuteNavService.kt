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

object NavServiceCommandBus {
    private val _commands = MutableSharedFlow<NavServiceCommand>(extraBufferCapacity = 16)
    val commands: SharedFlow<NavServiceCommand> = _commands.asSharedFlow()

    fun emit(command: NavServiceCommand) {
        _commands.tryEmit(command)
    }
}

/**
 * Location-typed foreground service keeping Pocket-first GPS + TTS + Garmin alerts alive.
 *
 * Strictly posts Channel 1 ([GarminNotificationManager.STATUS_NOTIFICATION_ID]) once at
 * `startForeground()` with static copy (`"Malamute · Navigation active"`) and never mutates
 * it during the session. Enforces API 34+ foreground + runtime location permission gates
 * before starting or entering `startForeground()`.
 */
class MalamuteNavService : Service() {

    private var hasStartedForeground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_REPEAT -> {
                NavServiceCommandBus.emit(NavServiceCommand.REPEAT_CUE)
                if (!hasStartedForeground) {
                    stopSelf()
                }
                return START_NOT_STICKY
            }

            ACTION_MUTE -> {
                NavServiceCommandBus.emit(NavServiceCommand.TOGGLE_MUTE)
                if (!hasStartedForeground) {
                    stopSelf()
                }
                return START_NOT_STICKY
            }

            ACTION_STOP -> {
                stopForegroundAndSelf(startId)
                return START_NOT_STICKY
            }

            ACTION_START, null -> {
                hasPendingStart = false
                if (!HardwareLocationDataSource.hasLocationPermission(this)) {
                    stopSelfResult(startId)
                    return START_NOT_STICKY
                }
                if (!hasStartedForeground) {
                    val prefs = MalamutePreferencesStore(this)
                    val manager = GarminNotificationManager(this) { prefs.load() }
                    val staticNotification = manager.buildForegroundStatusNotification()
                    try {
                        ServiceCompat.startForeground(
                            this,
                            GarminNotificationManager.STATUS_NOTIFICATION_ID,
                            staticNotification,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                        )
                        hasStartedForeground = true
                        isServiceRunning = true
                    } catch (_: SecurityException) {
                        stopSelfResult(startId)
                    } catch (_: RuntimeException) {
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
        hasPendingStart = false
        isServiceRunning = false
        super.onDestroy()
    }

    private fun stopForegroundAndSelf(startId: Int? = null) {
        val prefs = MalamutePreferencesStore(this)
        GarminNotificationManager(this) { prefs.load() }.cancelActiveTurnNotification()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        hasStartedForeground = false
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

        @Volatile
        var isServiceRunning: Boolean = false
            private set

        @Volatile
        private var hasPendingStart: Boolean = false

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
            isForeground: Boolean = isAppInForeground(context)
        ): Boolean {
            if (!canStartLocationFgs(context, isForeground)) {
                return false
            }
            if (isServiceRunning) {
                return true
            }
            hasPendingStart = true
            val intent = Intent(context, MalamuteNavService::class.java).apply {
                action = ACTION_START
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
            hasPendingStart = false
            val prefs = MalamutePreferencesStore(context)
            GarminNotificationManager(context) { prefs.load() }.cancelActiveTurnNotification()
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
