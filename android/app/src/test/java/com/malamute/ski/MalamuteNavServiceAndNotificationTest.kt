package com.malamute.ski

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.malamute.ski.graph.RawDifficulty
import com.malamute.ski.nav.CueEvent
import com.malamute.ski.nav.CueType
import com.malamute.ski.nav.GarminAlertFormatter
import com.malamute.ski.nav.GarminNotificationManager
import com.malamute.ski.nav.MalamuteNavService
import com.malamute.ski.nav.NavServiceCommand
import com.malamute.ski.nav.NavServiceCommandBus
import com.malamute.ski.pack.GradingSystem
import com.malamute.ski.settings.MalamuteSettings
import com.malamute.ski.settings.WatchNotificationFormat
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MalamuteNavServiceAndNotificationTest {

    private lateinit var app: Application
    private lateinit var notificationManager: NotificationManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        MalamuteNavService.stop(app)
        notificationManager = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowApp = shadowOf(app)
        shadowApp.denyPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS
        )
        notificationManager.cancelAll()
    }

    @Test
    fun fgsLocationGateRequiresBothForegroundStateAndRuntimeLocationPermission() {
        // 1. Neither permission nor foreground -> blocked
        assertFalse(MalamuteNavService.canStartLocationFgs(app, isForeground = false))
        assertFalse(MalamuteNavService.canStartLocationFgs(app, isForeground = true))
        assertFalse(MalamuteNavService.startIfPermitted(app, isForeground = true))
        assertNull(shadowOf(app).nextStartedService)

        // 2. Grant COARSE or FINE location, but app in background -> still blocked
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        assertFalse(MalamuteNavService.canStartLocationFgs(app, isForeground = false))
        assertFalse(MalamuteNavService.startIfPermitted(app, isForeground = false))
        assertNull(shadowOf(app).nextStartedService)

        // 3. Foreground + location grant -> permitted & launches MalamuteNavService
        assertTrue(MalamuteNavService.canStartLocationFgs(app, isForeground = true))
        assertTrue(MalamuteNavService.startIfPermitted(app, isForeground = true))
        val started = shadowOf(app).nextStartedService
        assertNotNull(started)
        assertEquals(MalamuteNavService::class.java.name, started.component?.className)
        assertEquals(MalamuteNavService.ACTION_START, started.action)
    }

    @Test
    fun navServiceStopsSelfWithoutSecurityExceptionWhenLocationPermissionRevoked() {
        val controller = Robolectric.buildService(MalamuteNavService::class.java)
        val service = controller.create().get()
        service.onStartCommand(Intent(app, MalamuteNavService::class.java).apply {
            action = MalamuteNavService.ACTION_START
        }, 0, 1)

        val shadowService = shadowOf(service)
        assertTrue("Service must self-stop when location permission is absent", shadowService.isStoppedBySelf)
        assertNull("Must not call startForeground without permission", shadowService.lastForegroundNotification)
        controller.destroy()
    }

    @Test
    fun navServicePostsStaticChannel1OnceWithLocationTypeAndNeverMutatesAcrossTicks() {
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS
        )

        val controller = Robolectric.buildService(MalamuteNavService::class.java)
        val service = controller.create().get()
        service.onStartCommand(Intent(app, MalamuteNavService::class.java).apply {
            action = MalamuteNavService.ACTION_START
        }, 0, 1)

        val shadowService = shadowOf(service)
        assertFalse(shadowService.isStoppedBySelf)
        assertEquals(GarminNotificationManager.STATUS_NOTIFICATION_ID, shadowService.lastForegroundNotificationId)
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            service.foregroundServiceType
        )

        val statusNotif = shadowService.lastForegroundNotification
        assertNotNull(statusNotif)
        assertEquals(GarminNotificationManager.CHANNEL_STATUS_ID, statusNotif.channelId)
        assertEquals(GarminNotificationManager.NOTIFICATION_ACCENT_COLOR, statusNotif.color)
        assertEquals(
            "Malamute · Navigation active",
            statusNotif.extras.getString(Notification.EXTRA_TITLE)
        )
        assertTrue((statusNotif.flags and Notification.FLAG_ONGOING_EVENT) != 0)
        assertTrue((statusNotif.flags and Notification.FLAG_LOCAL_ONLY) != 0)
        assertTrue((statusNotif.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0)
        assertNotNull("Expected tap-to-open MainActivity contentIntent", statusNotif.contentIntent)
        assertEquals(2, statusNotif.actions.size)
        assertEquals("Repeat", statusNotif.actions[0].title.toString())
        assertEquals("Mute", statusNotif.actions[1].title.toString())

        val statusChannel = notificationManager.getNotificationChannel(GarminNotificationManager.CHANNEL_STATUS_ID)
        assertNotNull(statusChannel)
        assertEquals(NotificationManager.IMPORTANCE_LOW, statusChannel.importance)

        // Now drive Channel 2 alerts and step changes; Channel 1 status must NEVER be mutated or reposted
        val shadowNm = shadowOf(notificationManager)
        val initialTitle = statusNotif.extras.getString(Notification.EXTRA_TITLE)
        val initialText = statusNotif.extras.getString(Notification.EXTRA_TEXT)

        val gnm = GarminNotificationManager(app) { MalamuteSettings(watchTurnAlertsEnabled = true) }
        gnm.onCueEvent(sampleActionCue(stepId = "step-1"), "step-1")
        gnm.onCueEvent(sampleUnloadCue(stepId = "step-2"), "step-2")
        gnm.onStepChanged("step-3")

        val channel1Matches = shadowNm.allNotifications.filter {
            it.channelId == GarminNotificationManager.CHANNEL_STATUS_ID
        }
        assertTrue("Channel 1 notification must remain single and unmutated", channel1Matches.size <= 1)
        assertEquals(initialTitle, statusNotif.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(initialText, statusNotif.extras.getString(Notification.EXTRA_TEXT))

        service.onStartCommand(Intent(app, MalamuteNavService::class.java).apply {
            action = MalamuteNavService.ACTION_STOP
        }, 0, 2)
        assertTrue(shadowService.isStoppedBySelf)
        controller.destroy()
    }

    @Test
    fun rapidStopThenStartClearsIsServiceRunningEagerlyAndNeverDropsActionStart() {
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS
        )

        val controller = Robolectric.buildService(MalamuteNavService::class.java)
        val service = controller.create().get()
        service.onStartCommand(Intent(app, MalamuteNavService::class.java).apply {
            action = MalamuteNavService.ACTION_START
        }, 0, 1)
        assertTrue(MalamuteNavService.isServiceRunning)

        // 1. Calling stop(app) clears isServiceRunning eagerly BEFORE ACTION_STOP executes
        MalamuteNavService.stop(app)
        assertFalse(
            "isServiceRunning must clear eagerly inside stop(context)",
            MalamuteNavService.isServiceRunning
        )
        val stopIntent = shadowOf(app).nextStartedService
        assertNotNull(stopIntent)
        assertEquals(MalamuteNavService.ACTION_STOP, stopIntent.action)

        // 2. Immediately calling startIfPermitted() must NOT drop ACTION_START
        assertTrue(MalamuteNavService.startIfPermitted(app, isForeground = true))
        val restartIntent = shadowOf(app).nextStartedService
        assertNotNull("Rapid stop+start must not drop ACTION_START", restartIntent)
        assertEquals(MalamuteNavService.ACTION_START, restartIntent.action)

        // 3. Delivering ACTION_STOP (startId=2) followed by ACTION_START (startId=3) restarts foreground cleanly
        service.onStartCommand(stopIntent, 0, 2)
        assertFalse(MalamuteNavService.isServiceRunning)
        service.onStartCommand(restartIntent, 0, 3)
        assertTrue(MalamuteNavService.isServiceRunning)
        assertNotNull(shadowOf(service).lastForegroundNotification)

        MalamuteNavService.stop(app)
        controller.destroy()
    }

    @Test
    fun navServiceActionsEmitRepeatAndMuteCommandsToBus(): Unit = runBlocking {
        withTimeout(5_000L) {
            val controller = Robolectric.buildService(MalamuteNavService::class.java)
            val service = controller.create().get()

            val repeatDeferred = async(start = CoroutineStart.UNDISPATCHED) { NavServiceCommandBus.commands.first() }
            service.onStartCommand(Intent(app, MalamuteNavService::class.java).apply {
                action = MalamuteNavService.ACTION_REPEAT
            }, 0, 1)
            assertEquals(NavServiceCommand.REPEAT_CUE, repeatDeferred.await())

            val muteDeferred = async(start = CoroutineStart.UNDISPATCHED) { NavServiceCommandBus.commands.first() }
            service.onStartCommand(Intent(app, MalamuteNavService::class.java).apply {
                action = MalamuteNavService.ACTION_MUTE
            }, 0, 2)
            assertEquals(NavServiceCommand.TOGGLE_MUTE, muteDeferred.await())

            controller.destroy()
        }
    }

    @Test
    fun channel2FiresFreshIncrementingIdsOnEligibleEventsAndCancelsOnAdvanceOrStop() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        var settings = MalamuteSettings(
            watchTurnAlertsEnabled = true,
            watchFormat = WatchNotificationFormat.CLEAN_TEXT
        )
        val manager = GarminNotificationManager(app) { settings }
        val shadowNm = shadowOf(notificationManager)

        // 1. ADVANCE, LIFT_BOARDING, ARRIVE, and isRepeat must NEVER post Channel 2
        assertNull(manager.onCueEvent(sampleAdvanceCue("s1"), "s1"))
        assertNull(manager.onCueEvent(sampleBoardingCue("s1"), "s1"))
        assertNull(manager.onCueEvent(sampleArriveCue("s9"), "s9"))
        assertNull(manager.onCueEvent(sampleActionCue("s1").copy(isRepeat = true), "s1"))
        assertEquals(0, shadowNm.allNotifications.size)

        // 2. ACTION -> fresh ID, PUBLIC visibility, NAVIGATION category, BigTextStyle + contentText
        val id1 = manager.onCueEvent(sampleActionCue("s1"), "s1")
        assertNotNull(id1)
        val turnChannel = notificationManager.getNotificationChannel(GarminNotificationManager.CHANNEL_TURN_ALERTS_ID)
        assertNotNull(turnChannel)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, turnChannel.importance)
        assertEquals("Watch Turn Alerts", turnChannel.name.toString())
        assertEquals(
            "Discrete turn, lift unload, and reroute alerts for paired smartwatches",
            turnChannel.description
        )

        val notif1 = shadowNm.getNotification(id1!!)
        assertNotNull(notif1)
        assertEquals(GarminNotificationManager.NOTIFICATION_ACCENT_COLOR, notif1.color)
        assertEquals(Notification.CATEGORY_NAVIGATION, notif1.category)
        assertEquals(Notification.VISIBILITY_PUBLIC, notif1.visibility)
        assertFalse((notif1.flags and Notification.FLAG_LOCAL_ONLY) != 0)
        assertFalse((notif1.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0)
        assertEquals("RIGHT · 120m", notif1.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Meadowlark (Blue) · Next: Panorama Exp", notif1.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(
            "Meadowlark (Blue) · Next: Panorama Exp",
            notif1.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT)?.toString()
        )

        // 3. LIFT_UNLOAD -> cancels id1 and posts fresh incrementing id2 > id1
        val id2 = manager.onCueEvent(sampleUnloadCue("s2"), "s2")
        assertNotNull(id2)
        assertTrue("Expected fresh incrementing ID ($id2 > $id1)", id2!! > id1)
        assertNull("Expected previous turn ID canceled", shadowNm.getNotification(id1))
        assertNotNull(shadowNm.getNotification(id2))

        // 4. Step advance past s2 -> cancels id2
        manager.onStepChanged("s3")
        assertNull(shadowNm.getNotification(id2))
        assertNull(manager.activeTurnNotificationId)

        // 5. REROUTED -> fresh incrementing id3 > id2, stays alive on reroute's first step, cancels on next advance
        val id3 = manager.onCueEvent(sampleRerouteCue(), "s4")
        assertNotNull(id3)
        assertTrue(id3!! > id2)
        manager.onStepChanged("s4")
        assertNotNull("Must stay visible while on reroute target step s4", shadowNm.getNotification(id3))
        manager.onStepChanged("s5")
        assertNull("Must cancel once advancing past s4", shadowNm.getNotification(id3))

        // 6. Toggle Watch Turn Alerts OFF -> suppresses all future alerts
        settings = settings.copy(watchTurnAlertsEnabled = false)
        assertNull(manager.onCueEvent(sampleActionCue("s6"), "s6"))
        assertEquals(0, shadowNm.allNotifications.size)

        // 7. Re-enable and verify fresh manager instance cancels active Channel 2 notifications via activeNotifications
        settings = settings.copy(watchTurnAlertsEnabled = true)
        val id4 = manager.onCueEvent(sampleActionCue("s7"), "s7")
        assertNotNull(id4)
        assertNotNull(shadowNm.getNotification(id4!!))
        GarminNotificationManager(app) { settings }.cancelActiveTurnNotification()
        assertNull(shadowNm.getNotification(id4))
    }

    @Test
    fun watchFormatsRespectFenix7GlyphSafetyAndCharacterBounds() {
        val longEvents = listOf(
            sampleActionCue("s1").copy(
                garminTitle = "SHARP RIGHT · 1250ft →→",
                garminBody = "Super Long Winding Alpine Ridge Bowl Trail (Double Black) · Next: Panorama Six Pack Express",
                targetName = "Super Long Winding Alpine Ridge Bowl Trail",
                nextAfterName = "Panorama Six Pack Express",
                targetDifficulty = RawDifficulty.DOUBLE_BLACK
            ),
            sampleUnloadCue("s2").copy(
                garminTitle = "UNLOAD LEFT · 120m",
                garminBody = "Meadowlark (Blue) · Summit ahead",
                targetName = "Meadowlark",
                targetDifficulty = RawDifficulty.BLUE
            ),
            sampleRerouteCue().copy(
                garminTitle = "AVOID: Very Long Upper Bowl Traverse",
                garminBody = "Via Timberline Express Bypass Trail (+12m)",
                closedTrailName = "Very Long Upper Bowl Traverse",
                isLiveClosure = false
            ),
            sampleRerouteCue().copy(
                garminTitle = "CLOSED: Very Long Upper Bowl Traverse",
                garminBody = "Rerouted -> Timberline Express Bypass Trail (+12m)",
                closedTrailName = "Very Long Upper Bowl Traverse",
                isLiveClosure = true
            )
        )

        for (evt in longEvents) {
            val clean = GarminAlertFormatter.format(evt, WatchNotificationFormat.CLEAN_TEXT, GradingSystem.NA)!!
            assertTrue("Clean title too long (${clean.title.length}): ${clean.title}", clean.title.length <= 26)
            assertTrue("Clean body too long (${clean.body.length}): ${clean.body}", clean.body.length <= 55)
            assertTrue("Non-ASCII/Latin-1 glyph in Clean title: ${clean.title}", GarminAlertFormatter.isPureCleanText(clean.title))
            assertTrue("Non-ASCII/Latin-1 glyph in Clean body: ${clean.body}", GarminAlertFormatter.isPureCleanText(clean.body))
            assertFalse(GarminAlertFormatter.containsForbiddenSymbols(clean.title))
            assertFalse(GarminAlertFormatter.containsForbiddenSymbols(clean.body))

            val emoji = GarminAlertFormatter.format(evt, WatchNotificationFormat.EMOJI_DIFFICULTY, GradingSystem.EU)!!
            assertTrue("Emoji title too long (${emoji.title.length}): ${emoji.title}", emoji.title.length <= 26)
            assertTrue("Emoji body too long (${emoji.body.length}): ${emoji.body}", emoji.body.length <= 55)
            assertFalse(GarminAlertFormatter.containsForbiddenSymbols(emoji.title))
            assertFalse(GarminAlertFormatter.containsForbiddenSymbols(emoji.body))
        }

        // Verify exact Twemoji badges per difficulty & EU vs NA RED
        val greenBody = GarminAlertFormatter.format(
            sampleActionCue("g").copy(targetDifficulty = RawDifficulty.GREEN),
            WatchNotificationFormat.EMOJI_DIFFICULTY,
            GradingSystem.NA
        )!!.body
        assertTrue(greenBody.contains("🟢"))

        val euRedBody = GarminAlertFormatter.format(
            sampleActionCue("r").copy(targetDifficulty = RawDifficulty.RED),
            WatchNotificationFormat.EMOJI_DIFFICULTY,
            GradingSystem.EU
        )!!.body
        assertTrue(euRedBody.contains("🔴"))

        val naRedBody = GarminAlertFormatter.format(
            sampleActionCue("r2").copy(targetDifficulty = RawDifficulty.RED),
            WatchNotificationFormat.EMOJI_DIFFICULTY,
            GradingSystem.NA
        )!!.body
        assertTrue(naRedBody.contains("🟦"))

        val personalAvoidClean = GarminAlertFormatter.format(
            sampleRerouteCue().copy(isLiveClosure = false),
            WatchNotificationFormat.CLEAN_TEXT,
            GradingSystem.NA
        )!!
        assertEquals("AVOID: Meadowlark", personalAvoidClean.title)
        assertFalse(personalAvoidClean.title.contains("⛔"))

        val personalAvoidEmoji = GarminAlertFormatter.format(
            sampleRerouteCue().copy(isLiveClosure = false),
            WatchNotificationFormat.EMOJI_DIFFICULTY,
            GradingSystem.NA
        )!!
        assertEquals("AVOID: Meadowlark", personalAvoidEmoji.title)
        assertFalse(personalAvoidEmoji.title.contains("⛔"))

        val liveClosureEmoji = GarminAlertFormatter.format(
            sampleRerouteCue().copy(garminTitle = "CLOSED: Meadowlark", isLiveClosure = true),
            WatchNotificationFormat.EMOJI_DIFFICULTY,
            GradingSystem.NA
        )!!
        assertTrue(liveClosureEmoji.title.startsWith("⛔"))
        assertFalse(liveClosureEmoji.title.contains("↗"))
    }

    private fun sampleAdvanceCue(stepId: String) = CueEvent(
        routeUuid = "r1",
        stepUuid = stepId,
        type = CueType.ADVANCE,
        spokenText = "In 150 meters, turn right onto Meadowlark",
        garminTitle = null,
        garminBody = null,
        distanceMeters = 150.0,
        targetName = "Meadowlark",
        timestampMs = 1000L
    )

    private fun sampleBoardingCue(stepId: String) = CueEvent(
        routeUuid = "r1",
        stepUuid = stepId,
        type = CueType.LIFT_BOARDING,
        spokenText = "Riding on Panorama Express.",
        garminTitle = null,
        garminBody = null,
        distanceMeters = 900.0,
        targetName = "Panorama Express",
        timestampMs = 1500L
    )

    private fun sampleActionCue(stepId: String) = CueEvent(
        routeUuid = "r1",
        stepUuid = stepId,
        type = CueType.ACTION,
        spokenText = "Turn right onto Meadowlark",
        garminTitle = "RIGHT · 120m",
        garminBody = "Meadowlark (Blue) · Next: Panorama Exp",
        distanceMeters = 120.0,
        targetName = "Meadowlark",
        timestampMs = 2000L,
        targetDifficulty = RawDifficulty.BLUE,
        nextAfterName = "Panorama Exp"
    )

    private fun sampleUnloadCue(stepId: String) = CueEvent(
        routeUuid = "r1",
        stepUuid = stepId,
        type = CueType.LIFT_UNLOAD,
        spokenText = "Approaching summit. Unload left onto Meadowlark.",
        garminTitle = "UNLOAD LEFT · 120m",
        garminBody = "Meadowlark (Blue) · Summit ahead",
        distanceMeters = 120.0,
        targetName = "Meadowlark",
        timestampMs = 3000L,
        targetDifficulty = RawDifficulty.BLUE
    )

    private fun sampleRerouteCue() = CueEvent(
        routeUuid = "r1",
        stepUuid = "reroute-1",
        type = CueType.REROUTED,
        spokenText = "Avoiding Meadowlark. Rerouted via Timberline.",
        garminTitle = "AVOID: Meadowlark",
        garminBody = "Via Timberline (+2m)",
        distanceMeters = 0.0,
        targetName = "Timberline",
        timestampMs = 4000L,
        closedTrailName = "Meadowlark",
        bypassTrailName = "Timberline",
        rerouteDeltaMinutes = 2,
        isLiveClosure = false
    )

    private fun sampleArriveCue(stepId: String) = CueEvent(
        routeUuid = "r1",
        stepUuid = stepId,
        type = CueType.ARRIVE,
        spokenText = "You've arrived at Main Lodge.",
        garminTitle = null,
        garminBody = null,
        distanceMeters = 0.0,
        targetName = "Main Lodge",
        timestampMs = 5000L
    )
}
