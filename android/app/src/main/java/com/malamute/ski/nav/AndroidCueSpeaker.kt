package com.malamute.ski.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Host-owned [CueSpeaker] managing a single [TextToSpeech] engine and a single reusable
 * [AudioFocusRequest] (`USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`, `CONTENT_TYPE_SPEECH`,
 * `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`).
 *
 * Ferrostar's `spokenInstructionObserver` stays `null` so there is never AudioFocus self-cancellation.
 * Uses `QUEUE_FLUSH` on urgent cues (`ACTION`, `LIFT_UNLOAD`, `REROUTED`, `ARRIVE`, manual `Repeat`),
 * abandons audio focus in `UtteranceProgressListener` (`onDone` / `onError` / `onStop`), and
 * guards hung TTS engines with a `10s` coroutine watchdog.
 */
class AndroidCueSpeaker(
    context: Context,
    private val scope: CoroutineScope,
    private val watchdogTimeoutMs: Long = DEFAULT_WATCHDOG_TIMEOUT_MS,
    private val btWakeSilenceMs: Long = DEFAULT_BT_WAKE_SILENCE_MS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : CueSpeaker {

    private data class PendingUtterance(
        val text: String,
        val utteranceId: String,
        val urgent: Boolean
    )

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    val navAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val earconAudioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(navAudioAttributes.usage)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
            stop()
        }
    }

    val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(
        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
    )
        .setAudioAttributes(navAudioAttributes)
        .setAcceptsDelayedFocusGain(false)
        .setOnAudioFocusChangeListener(focusChangeListener)
        .build()

    private val lock = Any()
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var initFailed = false
    private var pendingUtterance: PendingUtterance? = null
    private var activeUtteranceId: String? = null
    private var hasAudioFocus = false
    private var watchdogJob: Job? = null
    private var earconJob: Job? = null
    private var deferredInitStatus: Int? = null
    private var isConstructing = true

    @Volatile
    var lastBtWakeSilenceMs: Long? = null
        private set

    @Volatile
    var lastEarconMuted: Boolean? = null
        private set

    @Volatile
    var earconPlayCount: Int = 0
        private set

    val isAudioFocusHeld: Boolean
        get() = synchronized(lock) { hasAudioFocus }

    val activeEngine: TextToSpeech?
        get() = synchronized(lock) { tts }

    init {
        val created = TextToSpeech(appContext) { status ->
            onTtsInitialized(status)
        }
        synchronized(lock) {
            tts = created
            isConstructing = false
            val earlyStatus = deferredInitStatus
            deferredInitStatus = null
            if (earlyStatus != null) {
                applyInitLocked(created, earlyStatus)
            }
        }
    }

    private fun onTtsInitialized(status: Int) {
        var toFlush: PendingUtterance? = null
        synchronized(lock) {
            val engine = tts
            if (isConstructing || engine == null) {
                deferredInitStatus = status
                return
            }
            toFlush = applyInitLocked(engine, status)
        }
        toFlush?.let { pending ->
            speak(pending.text, pending.utteranceId, pending.urgent)
        }
    }

    private fun applyInitLocked(engine: TextToSpeech, status: Int): PendingUtterance? {
        if (status != TextToSpeech.SUCCESS) {
            ttsReady = false
            initFailed = true
            pendingUtterance = null
            abandonAudioFocusLocked()
            return null
        }

        engine.setAudioAttributes(navAudioAttributes)
        val langResult = engine.setLanguage(Locale.getDefault())
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale.US)
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                completeUtterance(utteranceId)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                completeUtterance(utteranceId)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                completeUtterance(utteranceId)
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                completeUtterance(utteranceId)
            }
        })

        ttsReady = true
        initFailed = false
        val queued = pendingUtterance
        pendingUtterance = null
        return queued
    }

    override fun speak(text: String, utteranceId: String) {
        speak(text, utteranceId, urgent = true)
    }

    override fun speak(text: String, utteranceId: String, urgent: Boolean) {
        if (text.isBlank()) return

        val engineRef: TextToSpeech?
        var acquiredFreshFocus = false
        synchronized(lock) {
            if (initFailed) return
            if (!ttsReady || tts == null) {
                pendingUtterance = PendingUtterance(text, utteranceId, urgent)
                return
            }
            if (!hasAudioFocus) {
                val res = audioManager.requestAudioFocus(focusRequest)
                if (res != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    return
                }
                hasAudioFocus = true
                acquiredFreshFocus = true
            }
            activeUtteranceId = utteranceId
            watchdogJob?.cancel()
            watchdogJob = scope.launch {
                delay(watchdogTimeoutMs)
                handleWatchdogTimeout(utteranceId)
            }
            engineRef = tts
        }

        val queueMode = if (urgent) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val speakResult = runCatching {
            if (acquiredFreshFocus && btWakeSilenceMs > 0L) {
                lastBtWakeSilenceMs = btWakeSilenceMs
                engineRef?.playSilentUtterance(btWakeSilenceMs, queueMode, "$utteranceId:bt-wake")
                engineRef?.speak(text, TextToSpeech.QUEUE_ADD, null, utteranceId) ?: TextToSpeech.ERROR
            } else {
                engineRef?.speak(text, queueMode, null, utteranceId) ?: TextToSpeech.ERROR
            }
        }.getOrDefault(TextToSpeech.ERROR)

        if (speakResult == TextToSpeech.ERROR) {
            completeUtterance(utteranceId)
        }
    }

    override fun playMuteEarcon(muted: Boolean) {
        synchronized(lock) {
            lastEarconMuted = muted
            earconPlayCount++
            val leadSilenceMs = if (hasAudioFocus) 0L else DEFAULT_EARCON_WAKE_SILENCE_MS
            earconJob?.cancel()
            earconJob = scope.launch(ioDispatcher) {
                runCatching { playPcmEarcon(muted, leadSilenceMs) }
            }
        }
    }

    private suspend fun playPcmEarcon(muted: Boolean, leadSilenceMs: Long) {
        coroutineContext.ensureActive()
        val sampleRate = 24_000
        val leadSamples = if (leadSilenceMs > 0L) (sampleRate * leadSilenceMs / 1000L).toInt() else 0
        val note1Samples = sampleRate * 65 / 1000
        val gapSamples = sampleRate * 20 / 1000
        val note2Samples = sampleRate * 75 / 1000
        val fadeSamples = sampleRate * 6 / 1000
        val totalSamples = leadSamples + note1Samples + gapSamples + note2Samples
        val pcm = ShortArray(totalSamples)
        val pcmDurationMs = (totalSamples * 1000L) / sampleRate

        val freq1 = if (muted) 880f else 587.33f
        val freq2 = if (muted) 587.33f else 880f

        writeSineNote(
            pcm,
            offset = leadSamples,
            count = note1Samples,
            freqHz = freq1,
            sampleRate = sampleRate,
            fadeSamples = fadeSamples
        )
        writeSineNote(
            pcm,
            offset = leadSamples + note1Samples + gapSamples,
            count = note2Samples,
            freqHz = freq2,
            sampleRate = sampleRate,
            fadeSamples = fadeSamples
        )

        val pcmBytes = ByteArray(pcm.size * 2)
        for (i in pcm.indices) {
            val s = pcm[i].toInt()
            pcmBytes[i * 2] = (s and 0xFF).toByte()
            pcmBytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }

        coroutineContext.ensureActive()
        val track = AudioTrack.Builder()
            .setAudioAttributes(earconAudioAttributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcmBytes.size)
            .build()

        try {
            track.write(pcmBytes, 0, pcmBytes.size)
            track.play()
            delay(pcmDurationMs + 120L)
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    private fun writeSineNote(
        out: ShortArray,
        offset: Int,
        count: Int,
        freqHz: Float,
        sampleRate: Int,
        fadeSamples: Int
    ) {
        val amplitude = 0.35 * Short.MAX_VALUE
        for (i in 0 until count) {
            val env = when {
                i < fadeSamples -> 0.5 * (1.0 - cos(PI * i / fadeSamples))
                i >= count - fadeSamples -> 0.5 * (1.0 - cos(PI * (count - 1 - i) / fadeSamples))
                else -> 1.0
            }
            val sample = sin(2.0 * PI * freqHz * i / sampleRate) * env * amplitude
            out[offset + i] = sample.roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
        }
    }

    override fun stop() {
        val engineRef: TextToSpeech?
        synchronized(lock) {
            pendingUtterance = null
            activeUtteranceId = null
            watchdogJob?.cancel()
            watchdogJob = null
            abandonAudioFocusLocked()
            engineRef = tts
        }
        runCatching { engineRef?.stop() }
    }

    fun shutdown() {
        val engineRef: TextToSpeech?
        synchronized(lock) {
            pendingUtterance = null
            activeUtteranceId = null
            watchdogJob?.cancel()
            watchdogJob = null
            earconJob?.cancel()
            earconJob = null
            abandonAudioFocusLocked()
            ttsReady = false
            engineRef = tts
            tts = null
        }
        runCatching {
            engineRef?.stop()
            engineRef?.shutdown()
        }
    }

    private fun completeUtterance(utteranceId: String?) {
        synchronized(lock) {
            if (utteranceId != null && activeUtteranceId != null && utteranceId != activeUtteranceId) {
                // Previous utterance stopped because QUEUE_FLUSH replaced it; keep focus for active one
                return
            }
            activeUtteranceId = null
            watchdogJob?.cancel()
            watchdogJob = null
            abandonAudioFocusLocked()
        }
    }

    private fun handleWatchdogTimeout(timedOutUtteranceId: String) {
        val engineRef: TextToSpeech?
        synchronized(lock) {
            if (activeUtteranceId != timedOutUtteranceId) return
            activeUtteranceId = null
            watchdogJob = null
            abandonAudioFocusLocked()
            engineRef = tts
        }
        runCatching { engineRef?.stop() }
    }

    private fun abandonAudioFocusLocked() {
        if (hasAudioFocus) {
            runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
            hasAudioFocus = false
        }
    }

    companion object {
        const val DEFAULT_WATCHDOG_TIMEOUT_MS = 10_000L
        const val DEFAULT_BT_WAKE_SILENCE_MS = 180L
        const val DEFAULT_EARCON_WAKE_SILENCE_MS = 160L
    }
}
