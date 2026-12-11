package com.malamute.ski.nav

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.malamute.ski.MainActivity
import com.malamute.ski.R
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.settings.MalamuteSettings
import java.util.concurrent.atomic.AtomicInteger

/**
 * Two-channel Garmin fēnix 7 verified notification manager:
 *
 * - **Channel 1 ([CHANNEL_STATUS_ID], `IMPORTANCE_LOW`)**: Strictly static ongoing FGS status
 *   notification (`"Malamute · Navigation active"`), `setSilent(true)`, `setOngoing(true)`,
 *   `setLocalOnly(true)`, posted **once** at `startForeground()` and **never** mutated across
 *   GPS or distance ticks. Carries lock-screen/shade `Repeat` and `Mute` actions plus tap-to-open.
 *
 * - **Channel 2 ([CHANNEL_TURN_ALERTS_ID], `IMPORTANCE_HIGH`, `CATEGORY_NAVIGATION`, `VISIBILITY_PUBLIC`)**:
 *   Gated by `Watch Turn Alerts` setting (default On). Fires **only** on `ACTION`, `LIFT_UNLOAD`,
 *   and `REROUTED` (never `ADVANCE`, `LIFT_BOARDING`, `ARRIVE`, or manual `Repeat`).
 *   Cancels the prior turn ID and posts a **fresh incrementing ID** so Garmin Connect Mobile /
 *   GFDI issues a clean `ADD` popup + single wrist buzz, then cancels on step advance & stop.
 */
class GarminNotificationManager(
    context: Context,
    private val settingsProvider: () -> MalamuteSettings
) {
    private var isPassivePocketMode: () -> Boolean = {
        MalamuteNavService.currentMode == ServiceMode.PASSIVE_POCKET
    }

    constructor(
        context: Context,
        settingsProvider: () -> MalamuteSettings,
        isPassivePocketMode: () -> Boolean
    ) : this(context, settingsProvider) {
        this.isPassivePocketMode = isPassivePocketMode
    }
    private val appContext = context.applicationContext
    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private val nextTurnNotificationId = AtomicInteger(TURN_NOTIFICATION_BASE_ID)

    @Volatile
    var activeTurnNotificationId: Int? = null
        private set

    @Volatile
    private var activeTurnStepId: String? = null

    fun ensureChannels() {
        val statusChannel = NotificationChannel(
            CHANNEL_STATUS_ID,
            "Navigation Status",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Static ongoing notification while turn-by-turn ski navigation is active"
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val turnChannel = NotificationChannel(
            CHANNEL_TURN_ALERTS_ID,
            "Watch Turn Alerts",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Discrete turn, lift unload, and reroute alerts for paired smartwatches"
            setShowBadge(false)
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        notificationManager.createNotificationChannel(statusChannel)
        notificationManager.createNotificationChannel(turnChannel)
    }

    /**
     * Builds the strictly static Channel 1 FGS notification posted once at `startForeground()`.
     */
    fun buildForegroundStatusNotification(
        mode: ServiceMode = ServiceMode.ACTIVE_NAVIGATION,
        isLapMode: Boolean = false
    ): Notification {
        ensureChannels()
        val builder = NotificationCompat.Builder(appContext, CHANNEL_STATUS_ID)
            .setSmallIcon(R.drawable.ic_malamute_nav)
            .setColor(NOTIFICATION_ACCENT_COLOR)
            .setSilent(true)
            .setOngoing(true)
            .setLocalOnly(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openMainActivityPendingIntent())

        return when (mode) {
            ServiceMode.ACTIVE_NAVIGATION -> builder
                .setContentTitle(if (isLapMode) LAP_STATUS_COPY else STATIC_STATUS_COPY)
                .setContentText(STATIC_STATUS_SUBTEXT)
                .addAction(
                    R.drawable.ic_action_repeat,
                    "Repeat",
                    serviceActionPendingIntent(MalamuteNavService.ACTION_REPEAT, REQ_CODE_REPEAT)
                )
                .addAction(
                    R.drawable.ic_action_mute,
                    "Mute",
                    serviceActionPendingIntent(MalamuteNavService.ACTION_MUTE, REQ_CODE_MUTE)
                )
                .build()

            ServiceMode.PASSIVE_POCKET -> {
                val stopIntent = Intent(appContext, MalamuteNavService::class.java).apply {
                    action = MalamuteNavService.ACTION_STOP
                    putExtra(MalamuteNavService.EXTRA_STOP_FROM_NOTIFICATION, true)
                }
                val stopPendingIntent = PendingIntent.getService(
                    appContext,
                    REQ_CODE_STOP_POCKET,
                    stopIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder
                    .setContentTitle(PASSIVE_STATUS_COPY)
                    .setContentText(PASSIVE_STATUS_SUBTEXT)
                    .addAction(
                        android.R.drawable.ic_menu_close_clear_cancel,
                        "Stop",
                        stopPendingIntent
                    )
                    .build()
            }
        }
    }

    /**
     * Evaluates a scheduler [CueEvent] and posts a Channel 2 watch alert when eligible.
     *
     * @return the newly posted notification ID, or `null` if suppressed or filtered out.
     */
    @Synchronized
    @SuppressLint("MissingPermission")
    fun onCueEvent(
        event: CueEvent,
        currentActiveStepId: String?,
        gradingSystem: GradingSystem = GradingSystem.NA
    ): Int? {
        if (isPassivePocketMode()) {
            cancelActiveTurnNotification()
            return null
        }
        if (event.isRepeat || !GarminAlertFormatter.isWatchAlertType(event.type)) {
            return null
        }

        val settings = settingsProvider()
        if (!settings.watchTurnAlertsEnabled) {
            cancelActiveTurnNotification()
            return null
        }

        val formatted = GarminAlertFormatter.format(
            event = event,
            format = settings.watchFormat,
            gradingSystem = gradingSystem
        ) ?: return null

        if (!hasPostNotificationsPermission(appContext)) {
            return null
        }

        ensureChannels()

        // Cancel prior turn notification and allocate a fresh incrementing ID (clean GFDI ADD)
        activeTurnNotificationId?.let { prevId ->
            notificationManager.cancel(prevId)
        }

        val newId = nextTurnNotificationId.incrementAndGet()
        val notification = NotificationCompat.Builder(appContext, CHANNEL_TURN_ALERTS_ID)
            .setSmallIcon(R.drawable.ic_malamute_nav)
            .setColor(NOTIFICATION_ACCENT_COLOR)
            .setContentTitle(formatted.title)
            .setContentText(formatted.body)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(formatted.title)
                    .bigText(formatted.body)
            )
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openMainActivityPendingIntent())
            .build()

        NotificationManagerCompat.from(appContext).notify(newId, notification)
        activeTurnNotificationId = newId
        activeTurnStepId = if (event.type == CueType.REROUTED) {
            currentActiveStepId
        } else {
            event.stepUuid
        }
        return newId
    }

    /**
     * Cancels the currently active Channel 2 turn alert when advancing past the step
     * that triggered it (emitting a silent GFDI REMOVE on Fenix 7).
     */
    @Synchronized
    fun onStepChanged(newStepId: String?) {
        val boundStep = activeTurnStepId ?: return
        if (newStepId != boundStep) {
            cancelActiveTurnNotification()
        }
    }

    @Synchronized
    fun cancelActiveTurnNotification() {
        activeTurnNotificationId?.let { notificationManager.cancel(it) }
        runCatching {
            for (sbn in notificationManager.activeNotifications) {
                if (sbn.notification.channelId == CHANNEL_TURN_ALERTS_ID) {
                    notificationManager.cancel(sbn.tag, sbn.id)
                }
            }
        }
        activeTurnNotificationId = null
        activeTurnStepId = null
    }

    fun onNavigationStopped() {
        cancelActiveTurnNotification()
    }

    private fun openMainActivityPendingIntent(): PendingIntent {
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            appContext,
            REQ_CODE_OPEN_APP,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun serviceActionPendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(appContext, MalamuteNavService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            appContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        const val CHANNEL_STATUS_ID = "malamute_nav_status"
        const val CHANNEL_TURN_ALERTS_ID = "malamute_watch_turns"
        const val NOTIFICATION_ACCENT_COLOR = 0xFFB81D52.toInt()

        const val STATUS_NOTIFICATION_ID = 1001
        private const val TURN_NOTIFICATION_BASE_ID = 2000

        const val STATIC_STATUS_COPY = "Malamute · Navigation active"
        const val LAP_STATUS_COPY = "Malamute · Lap guidance active"
        const val STATIC_STATUS_SUBTEXT = "Tap to open · Audio & watch guidance"
        const val PASSIVE_STATUS_COPY = "Malamute · Pocket breadcrumbs active"
        const val PASSIVE_STATUS_SUBTEXT = "Tap to open · Silent GPS tracking"

        private const val REQ_CODE_OPEN_APP = 100
        private const val REQ_CODE_REPEAT = 101
        private const val REQ_CODE_MUTE = 102
        private const val REQ_CODE_STOP_POCKET = 103

        fun hasPostNotificationsPermission(context: Context): Boolean {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        }
    }
}
