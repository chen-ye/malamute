package com.malamute.ski

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.session.MediaSessionManager
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import com.malamute.ski.nav.AndroidCueSpeaker
import com.malamute.ski.nav.BtMediaButtonController
import com.malamute.ski.nav.GpxReplayLocationProvider
import com.malamute.ski.nav.GpxTrackPoint
import com.malamute.ski.nav.HardwareLocationDataSource
import com.malamute.ski.nav.SkiCueScheduler
import com.malamute.ski.nav.SkiLocationProvider
import com.malamute.ski.nav.toSkiLocationSample
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import kotlin.math.roundToInt

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidCueSpeakerAndBtTest {

    private lateinit var app: Application
    private lateinit var audioManager: AudioManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        audioManager = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    @Test
    fun ttsAcquiresNavDuckingAudioFocusUsesQueueFlushAndAbandonsOnCallbacks() {
        val testScope = TestScope(StandardTestDispatcher())
        val speaker = AndroidCueSpeaker(app, testScope, watchdogTimeoutMs = 10_000L)
        val tts = speaker.activeEngine!!
        val shadowTts = shadowOf(tts)

        // Complete TTS initialization
        shadowTts.onInitListener.onInit(TextToSpeech.SUCCESS)

        // Speak urgent ACTION cue -> requests AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK + 180ms BT wake buffer + QUEUE_ADD
        speaker.speak("Turn right onto Meadowlark", "utt-action-1", urgent = true)
        testScope.runCurrent()

        assertTrue("Expected AudioFocus held during utterance", speaker.isAudioFocusHeld)
        val shadowAudio = shadowOf(audioManager)
        val req = shadowAudio.lastAudioFocusRequest
        assertNotNull(req)
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK, req.audioFocusRequest.focusGain)
        assertEquals(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, req.audioFocusRequest.audioAttributes.usage)
        assertEquals(AudioAttributes.CONTENT_TYPE_SPEECH, req.audioFocusRequest.audioAttributes.contentType)
        assertEquals(180L, speaker.lastBtWakeSilenceMs)
        assertEquals(TextToSpeech.QUEUE_ADD, shadowTts.queueMode)
        assertEquals("Turn right onto Meadowlark", shadowTts.lastSpokenText)

        // Replacing with another urgent cue while focus is already held uses QUEUE_FLUSH directly;
        // receiving stale onStop("utt-action-1") keeps focus for utt-action-2
        speaker.speak("Rerouted via Timberline", "utt-action-2", urgent = true)
        testScope.runCurrent()
        assertEquals(TextToSpeech.QUEUE_FLUSH, shadowTts.queueMode)
        assertEquals("Rerouted via Timberline", shadowTts.lastSpokenText)
        val listener = shadowTts.utteranceProgressListener!!
        listener.onStop("utt-action-1", true)
        assertTrue("Stale onStop must not abandon focus for newer utterance", speaker.isAudioFocusHeld)

        // Completing active utterance abandons audio focus
        listener.onDone("utt-action-2")
        assertFalse("onDone must abandon audio focus", speaker.isAudioFocusHeld)
        assertNotNull(shadowAudio.lastAbandonedAudioFocusRequest)

        // Also test onError and onStop abandon audio focus cleanly
        speaker.speak("Unload left", "utt-err", urgent = true)
        testScope.runCurrent()
        assertTrue(speaker.isAudioFocusHeld)
        listener.onError("utt-err", TextToSpeech.ERROR_SYNTHESIS)
        assertFalse("onError must abandon audio focus", speaker.isAudioFocusHeld)

        speaker.speak("Arrived", "utt-stop", urgent = true)
        testScope.runCurrent()
        assertTrue(speaker.isAudioFocusHeld)
        listener.onStop("utt-stop", true)
        assertFalse("onStop must abandon audio focus", speaker.isAudioFocusHeld)

        speaker.shutdown()
    }

    @Test
    fun hungTtsWatchdogReleasesAudioFocusAfterTenSeconds() {
        val testScope = TestScope(StandardTestDispatcher())
        val speaker = AndroidCueSpeaker(app, testScope, watchdogTimeoutMs = 10_000L)
        val shadowTts = shadowOf(speaker.activeEngine!!)
        shadowTts.onInitListener.onInit(TextToSpeech.SUCCESS)

        speaker.speak("Turn left onto Broadway", "utt-hung", urgent = true)
        testScope.runCurrent()
        assertTrue(speaker.isAudioFocusHeld)

        // Just before 10s deadline: focus still held
        testScope.advanceTimeBy(9_999L)
        testScope.runCurrent()
        assertTrue("AudioFocus must remain held before 10s watchdog expires", speaker.isAudioFocusHeld)

        // Cross 10s threshold: watchdog fires, stops TTS, and abandons AudioFocus
        testScope.advanceTimeBy(2L)
        testScope.runCurrent()
        assertFalse("10s watchdog must release hung TTS AudioFocus", speaker.isAudioFocusHeld)
        assertTrue("10s watchdog must stop hung TTS engine", shadowTts.isStopped)

        speaker.shutdown()
    }

    @Test
    fun zeroMediaSessionWhenBtCaptureDisabledAndActiveWhenEnabled() {
        var repeatCount = 0
        var muteCount = 0
        val controller = BtMediaButtonController(
            context = app,
            onRepeatCue = { repeatCount++ },
            onToggleMute = { muteCount++ }
        )
        val msm = app.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager

        // Default off: ZERO MediaSession registered
        controller.setEnabled(false)
        assertFalse(controller.hasRegisteredSession)
        assertFalse(controller.isSessionActive)
        assertEquals(0, msm.getActiveSessions(null).size)

        // Enable btCapture: MediaSession created & active, routes media buttons
        controller.setEnabled(true)
        assertTrue(controller.hasRegisteredSession)
        assertTrue(controller.isSessionActive)
        val callback = controller.activeCallback!!

        val playPauseIntent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
            putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        }
        assertTrue(callback.onMediaButtonEvent(playPauseIntent))
        assertEquals(1, repeatCount)

        val stopIntent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
            putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP))
        }
        assertTrue(callback.onMediaButtonEvent(stopIntent))
        assertEquals(1, muteCount)

        // Disable btCapture: session released cleanly
        controller.setEnabled(false)
        assertFalse(controller.hasRegisteredSession)
        assertFalse(controller.isSessionActive)
        assertNull(controller.activeCallback)
    }

    @Test
    fun hardwareLocationDataSourceRespectsPermissionGateAndNormalizesBearing() = runBlocking {
        withTimeout(5_000L) {
            val ds = HardwareLocationDataSource(app)
            shadowOf(app).denyPermissions(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
            assertNull("Must return null without location permission", ds.lastLocation())

            shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
            val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val shadowLm = shadowOf(lm)
            val rawLoc = Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 37.6308
                longitude = -119.0326
                bearing = -45.0f
                speed = 11.5f
                accuracy = 6.0f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            }
            shadowLm.setLastKnownLocation(LocationManager.GPS_PROVIDER, rawLoc)

            val fetched = ds.lastLocation()
            assertNotNull(fetched)
            assertEquals(315.0f, fetched!!.bearing, 1e-4f)
            assertEquals(11.5f, fetched.speed, 1e-4f)

            val providerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val provider = SkiLocationProvider(upstream = ds, scope = providerScope)
            val received = CompletableDeferred<Location>()
            val collectorJob = providerScope.launch {
                val firstLoc = provider.rawLocationUpdates.first()
                received.complete(firstLoc)
            }

            // Wait for callbackFlow to register its LocationListener, then idle Robolectric main looper
            while (shadowLm.locationUpdateListeners.isEmpty()) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(10L)
            }

            val liveLoc = Location(rawLoc).apply {
                latitude = 37.6350
                longitude = -119.0350
                bearing = 360.0f
                accuracy = 6.0f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            }
            shadowLm.simulateLocation(liveLoc)
            shadowOf(Looper.getMainLooper()).idle()

            val delivered = received.await()
            assertEquals(37.6350, delivered.latitude, 1e-6)
            assertEquals(0.0f, delivered.bearing, 1e-4f)

            // Verify WhileSubscribed(stopTimeoutMillis = 100L, replayExpirationMillis = 0L) detaches listener
            collectorJob.cancel()
            delay(200L)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(
                "Expected upstream LocationListener removed after unsubscribe",
                shadowLm.locationUpdateListeners.isEmpty()
            )
            provider.close()
            providerScope.cancel()
        }
    }

    @Test
    fun midSessionPermissionGrantResumesHardwareLocationUpdates(): Unit = runBlocking {
        withTimeout(5_000L) {
            shadowOf(app).denyPermissions(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
            val ds = HardwareLocationDataSource(app)
            val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val shadowLm = shadowOf(lm)
            val providerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val provider = SkiLocationProvider(upstream = ds, scope = providerScope)

            val received = mutableListOf<Location>()
            val collectorJob = providerScope.launch {
                provider.rawLocationUpdates.collect { loc ->
                    synchronized(received) { received += loc }
                }
            }

            // Seed initial anchor (similar to startActiveNavigation before user grants permission)
            val anchorLoc = Location("malamute-anchor").apply {
                latitude = 37.6300
                longitude = -119.0300
                speed = 0.0f
                accuracy = 6.0f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            }
            provider.emitLocation(anchorLoc)
            delay(50L)
            assertTrue(shadowLm.locationUpdateListeners.isEmpty())

            // Simulate user granting permission mid-session -> refreshPermissions re-subscribes upstream!
            shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
            provider.refreshPermissions()

            while (shadowLm.locationUpdateListeners.isEmpty()) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(10L)
            }

            val gpsFix = Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 37.6410
                longitude = -119.0310
                bearing = 120.0f
                speed = 9.2f
                accuracy = 6.0f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            }
            shadowLm.simulateLocation(gpsFix)
            shadowOf(Looper.getMainLooper()).idle()

            while (synchronized(received) { received.none { kotlin.math.abs(it.latitude - 37.6410) < 1e-6 } }) {
                delay(10L)
            }
            assertEquals(37.6410, provider.latestRawLocation.value!!.latitude, 1e-6)

            collectorJob.cancel()
            provider.close()
            providerScope.cancel()
        }
    }

    @Test
    fun simulationUpstreamSuppressionGatesHardwareGpsAndRestoresCleanly(): Unit = runBlocking {
        withTimeout(5_000L) {
            shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
            val ds = HardwareLocationDataSource(app)
            val lm = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val shadowLm = shadowOf(lm)
            val providerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val provider = SkiLocationProvider(upstream = ds, scope = providerScope)

            val received = mutableListOf<Location>()
            val collectorJob = providerScope.launch {
                provider.rawLocationUpdates.collect { loc ->
                    synchronized(received) { received += loc }
                }
            }

            // Wait for hardware GPS listener to attach
            while (shadowLm.locationUpdateListeners.isEmpty()) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(10L)
            }

            // Suppress upstream during active simulation -> hardware listener must detach
            provider.setUpstreamSuppressed(true)
            val detachDeadline = System.currentTimeMillis() + 2_000L
            while (shadowLm.locationUpdateListeners.isNotEmpty() && System.currentTimeMillis() < detachDeadline) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(10L)
            }
            assertTrue(
                "Hardware GPS listener must detach while simulation suppresses upstream",
                shadowLm.locationUpdateListeners.isEmpty()
            )

            // Emit simulated fix; hardware fix must not override or interleave
            val simLoc = Location("gpx-replay").apply {
                latitude = 37.6450
                longitude = -119.0350
                speed = 9.5f
                bearing = 180.0f
                accuracy = 6.0f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            }
            provider.emitLocation(simLoc)
            val hwInterleave = Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 37.3861
                longitude = -122.0839
                accuracy = 6.0f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            }
            shadowLm.setLastKnownLocation(LocationManager.GPS_PROVIDER, hwInterleave)
            shadowLm.simulateLocation(hwInterleave)
            shadowOf(Looper.getMainLooper()).idle()
            delay(50L)

            assertEquals(37.6450, provider.latestRawLocation.value!!.latitude, 1e-6)
            assertEquals(37.6450, provider.lastLocation()!!.latitude, 1e-6)
            assertFalse(
                "Hardware GPS fix must never interleave while suppressed",
                synchronized(received) { received.any { kotlin.math.abs(it.latitude - 37.3861) < 1e-4 } }
            )

            // Restore upstream when simulation ends -> stale simulated cache cleared & hardware listener re-attaches
            provider.setUpstreamSuppressed(false)
            assertNull("Stale simulated location must be cleared from latestRawLocation", provider.latestRawLocation.value)
            while (shadowLm.locationUpdateListeners.isEmpty()) {
                shadowOf(Looper.getMainLooper()).idle()
                delay(10L)
            }
            val resumedHw = Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 37.6499
                longitude = -119.0399
                accuracy = 6.0f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            }
            shadowLm.simulateLocation(resumedHw)
            shadowOf(Looper.getMainLooper()).idle()
            while (synchronized(received) { received.none { kotlin.math.abs(it.latitude - 37.6499) < 1e-6 } }) {
                delay(10L)
            }

            collectorJob.cancel()
            provider.close()
            providerScope.cancel()
        }
    }

    @Test
    fun gpxReplayKeepsPhysicalSpeedAndTimeRealisticUnderSpeedMultiplier() = runBlocking {
        val pts = listOf(
            GpxTrackPoint(lat = 37.6420, lon = -119.0350, timeMs = 1_735_000_000_000L, speedMps = 10.0f),
            GpxTrackPoint(lat = 37.64212, lon = -119.0350, timeMs = 1_735_000_001_350L, speedMps = 10.0f),
            GpxTrackPoint(lat = 37.64224, lon = -119.0350, timeMs = 1_735_000_002_700L, speedMps = 4.5f),
            GpxTrackPoint(lat = 37.64236, lon = -119.0350, timeMs = 1_735_000_005_700L, speedMps = 4.5f)
        )
        val replay = GpxReplayLocationProvider(
            points = pts,
            speedMultiplier = 5.0,
            minTickDelayMs = 20L,
            maxTickDelayMs = 5_000L
        )
        val scheduler = SkiCueScheduler()
        for (i in pts.indices) {
            val loc = replay.buildLocation(i, pts[i])
            assertTrue("Location speed must stay physical (${loc.speed})", loc.speed <= 10.5f)
            assertTrue("Location must synthesize speedAccuracy", loc.hasSpeedAccuracy())
            assertEquals(pts[i].timeMs, loc.time)
            scheduler.onLocationSample(loc.toSkiLocationSample())
        }
        assertTrue(
            "SkiCueScheduler EMA speed (${scheduler.smoothedSpeedMps}) must stay in 4..10.5 m/s, not 5x",
            scheduler.smoothedSpeedMps in 4.0..10.5
        )
        // Test clock-reset recovery in posHistory (e.g. historical 2024 GPX replay after 2026 anchor)
        scheduler.onLocationSample(
            com.malamute.ski.nav.SkiLocationSample(
                lat = 37.6430,
                lon = -119.0350,
                speedMps = null,
                timeMs = 1_700_000_000_000L
            )
        )
        scheduler.onLocationSample(
            com.malamute.ski.nav.SkiLocationSample(
                lat = 37.64318,
                lon = -119.0350,
                speedMps = null,
                timeMs = 1_700_000_002_000L
            )
        )
        assertTrue(
            "Finite-difference speed fallback must recover cleanly after backward timestamp jump",
            scheduler.smoothedSpeedMps in 5.0..12.0
        )
    }

    @Test
    fun muteEarconPlaysRealAudioTrackDescendingAscendingWithBtLeadSilenceAndCancelsCleanly() {
        val testDispatcher = StandardTestDispatcher()
        val testScope = TestScope(testDispatcher)
        val writtenCaptures = mutableListOf<Triple<AudioTrack, ByteArray, AudioFormat>>()
        val listener = ShadowAudioTrack.OnAudioDataWrittenListener { track, audioData, format ->
            writtenCaptures += Triple(track, audioData.copyOf(), format)
        }
        ShadowAudioTrack.addAudioDataListener(listener)

        val speaker = AndroidCueSpeaker(
            context = app,
            scope = testScope,
            ioDispatcher = testDispatcher
        )

        try {
            // 1. !isAudioFocusHeld -> prepends ~160ms zero PCM, descending 880Hz -> 587Hz for muted=true
            speaker.playMuteEarcon(true)
            testScope.runCurrent()
            assertEquals(1, speaker.earconPlayCount)
            assertEquals(true, speaker.lastEarconMuted)
            assertEquals(1, writtenCaptures.size)

            val (track1, bytes1, fmt1) = writtenCaptures[0]
            assertEquals(24_000, fmt1.sampleRate)
            assertEquals(AudioFormat.ENCODING_PCM_16BIT, fmt1.encoding)
            val leadSamples = 24_000 * 160 / 1000
            val note1Samples = 24_000 * 65 / 1000
            val gapSamples = 24_000 * 20 / 1000
            val note2Samples = 24_000 * 75 / 1000
            assertEquals((leadSamples + note1Samples + gapSamples + note2Samples) * 2, bytes1.size)

            val samples1 = decodePcm16Le(bytes1)
            assertTrue("Expected leading 160ms zero PCM when !isAudioFocusHeld", samples1.take(leadSamples).all { it.toInt() == 0 })
            val muteNote1Hz = estimateZeroCrossingHz(samples1, leadSamples, note1Samples, 24_000)
            val muteNote2Hz = estimateZeroCrossingHz(samples1, leadSamples + note1Samples + gapSamples, note2Samples, 24_000)
            assertTrue("Muted earcon must descend (note1=$muteNote1Hz Hz > note2=$muteNote2Hz Hz)", muteNote1Hz > muteNote2Hz + 150.0)

            // Playback waits pcmDurationMs (320ms) + 120ms = 440ms before track.stop()/release()
            assertEquals(AudioTrack.PLAYSTATE_PLAYING, track1.playState)
            testScope.advanceTimeBy(439L)
            testScope.runCurrent()
            assertEquals(AudioTrack.PLAYSTATE_PLAYING, track1.playState)
            testScope.advanceTimeBy(2L)
            testScope.runCurrent()
            assertEquals(AudioTrack.PLAYSTATE_STOPPED, track1.playState)

            // 2. Screen tap toggleMute(playEarcon = false) must NOT play AudioTrack
            val scheduler = SkiCueScheduler(cueSpeaker = speaker)
            assertTrue(scheduler.toggleMute(playEarcon = false))
            testScope.advanceUntilIdle()
            assertEquals(1, writtenCaptures.size)
            assertFalse(scheduler.toggleMute(playEarcon = false))
            testScope.advanceUntilIdle()
            assertEquals(1, writtenCaptures.size)

            // 3. Blind BT media toggleMute(playEarcon = true) for unmute -> ascending 587Hz -> 880Hz
            assertTrue(scheduler.toggleMute(playEarcon = true))
            testScope.advanceUntilIdle()
            assertEquals(2, writtenCaptures.size)
            assertFalse(scheduler.toggleMute(playEarcon = true))
            testScope.advanceUntilIdle()
            assertEquals(3, writtenCaptures.size)

            val unmuteSamples = decodePcm16Le(writtenCaptures[2].second)
            val unmuteNote1Hz = estimateZeroCrossingHz(unmuteSamples, leadSamples, note1Samples, 24_000)
            val unmuteNote2Hz = estimateZeroCrossingHz(unmuteSamples, leadSamples + note1Samples + gapSamples, note2Samples, 24_000)
            assertTrue("Unmuted earcon must ascend (note1=$unmuteNote1Hz Hz < note2=$unmuteNote2Hz Hz)", unmuteNote2Hz > unmuteNote1Hz + 150.0)

            // 4. Rapid consecutive playMuteEarcon calls cancel prior queued job before execution
            speaker.playMuteEarcon(true)
            speaker.playMuteEarcon(false)
            testScope.runCurrent()
            assertEquals(4, writtenCaptures.size)
            assertEquals(false, speaker.lastEarconMuted)
            val rapidSamples = decodePcm16Le(writtenCaptures[3].second)
            val rapidHz1 = estimateZeroCrossingHz(rapidSamples, leadSamples, note1Samples, 24_000)
            val rapidHz2 = estimateZeroCrossingHz(rapidSamples, leadSamples + note1Samples + gapSamples, note2Samples, 24_000)
            assertTrue("Latest rapid earcon (unmuted) must win", rapidHz2 > rapidHz1 + 150.0)
            testScope.advanceUntilIdle()

            // 5. While TTS AudioFocus IS held, no 160ms silence prefix is prepended, and shutdown() cancels active earcon
            val shadowTts = shadowOf(speaker.activeEngine!!)
            shadowTts.onInitListener.onInit(TextToSpeech.SUCCESS)
            speaker.speak("Turn right", "utt-focus", urgent = true)
            testScope.runCurrent()
            assertTrue(speaker.isAudioFocusHeld)

            speaker.playMuteEarcon(true)
            testScope.runCurrent()
            assertEquals(5, writtenCaptures.size)
            val (focusTrack, focusBytes, _) = writtenCaptures[4]
            assertEquals((note1Samples + gapSamples + note2Samples) * 2, focusBytes.size)
            assertEquals(AudioTrack.PLAYSTATE_PLAYING, focusTrack.playState)

            speaker.shutdown()
            testScope.runCurrent()
            assertEquals(AudioTrack.PLAYSTATE_STOPPED, focusTrack.playState)
        } finally {
            ShadowAudioTrack.removeAudioDataListener(listener)
            ShadowAudioTrack.resetTest()
            speaker.shutdown()
        }
    }

    private fun decodePcm16Le(bytes: ByteArray): ShortArray {
        val out = ShortArray(bytes.size / 2)
        for (i in out.indices) {
            val lo = bytes[i * 2].toInt() and 0xFF
            val hi = bytes[i * 2 + 1].toInt()
            out[i] = ((hi shl 8) or lo).toShort()
        }
        return out
    }

    private fun estimateZeroCrossingHz(samples: ShortArray, offset: Int, count: Int, sampleRate: Int): Double {
        var crossings = 0
        for (i in offset + 1 until offset + count) {
            val prev = samples[i - 1].toInt()
            val cur = samples[i].toInt()
            if ((prev < 0 && cur >= 0) || (prev >= 0 && cur < 0)) {
                crossings++
            }
        }
        val durationSec = count.toDouble() / sampleRate.toDouble()
        return (crossings / 2.0) / durationSec
    }
}
