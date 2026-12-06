package com.malamute.ski.nav

import android.content.Context
import android.content.Intent
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.view.KeyEvent
import androidx.core.content.IntentCompat

/**
 * Optional Bluetooth / wired headset media-button receiver.
 *
 * Registers **zero [MediaSession]** when [enabled] is `false` (the default, keeping Spotify
 * and system music controls completely intact). When [enabled] is `true`, creates an active
 * [MediaSession] routing headset buttons to repeat or mute voice cues.
 */
class BtMediaButtonController(
    context: Context,
    private val onRepeatCue: () -> Unit,
    private val onToggleMute: () -> Unit
) {
    private val appContext = context.applicationContext
    private var mediaSession: MediaSession? = null

    internal var activeCallback: MediaSession.Callback? = null
        private set

    val hasRegisteredSession: Boolean
        get() = mediaSession != null

    val isSessionActive: Boolean
        get() = mediaSession?.isActive == true

    val activeSession: MediaSession?
        get() = mediaSession

    fun setEnabled(enabled: Boolean) {
        if (enabled) {
            if (mediaSession == null) {
                createAndActivateSession()
            } else {
                mediaSession?.isActive = true
            }
        } else {
            release()
        }
    }

    fun release() {
        val session = mediaSession ?: return
        mediaSession = null
        activeCallback = null
        runCatching {
            session.isActive = false
            session.setCallback(null)
            session.release()
        }
    }

    private fun createAndActivateSession() {
        val callback = object : MediaSession.Callback() {
            override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                val keyEvent = IntentCompat.getParcelableExtra(
                    mediaButtonIntent,
                    Intent.EXTRA_KEY_EVENT,
                    KeyEvent::class.java
                ) ?: return super.onMediaButtonEvent(mediaButtonIntent)

                return when (keyEvent.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                    KeyEvent.KEYCODE_HEADSETHOOK,
                    KeyEvent.KEYCODE_MEDIA_PLAY,
                    KeyEvent.KEYCODE_MEDIA_NEXT -> {
                        if (keyEvent.action == KeyEvent.ACTION_DOWN && keyEvent.repeatCount == 0) {
                            onRepeatCue()
                        }
                        true
                    }

                    KeyEvent.KEYCODE_MEDIA_STOP,
                    KeyEvent.KEYCODE_MEDIA_PAUSE,
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                    KeyEvent.KEYCODE_VOLUME_MUTE -> {
                        if (keyEvent.action == KeyEvent.ACTION_DOWN && keyEvent.repeatCount == 0) {
                            onToggleMute()
                        }
                        true
                    }

                    else -> super.onMediaButtonEvent(mediaButtonIntent)
                }
            }

            override fun onPlay() {
                onRepeatCue()
            }

            override fun onSkipToNext() {
                onRepeatCue()
            }

            override fun onPause() {
                onToggleMute()
            }

            override fun onStop() {
                onToggleMute()
            }

            override fun onSkipToPrevious() {
                onToggleMute()
            }
        }

        val session = MediaSession(appContext, SESSION_TAG).apply {
            @Suppress("DEPRECATION")
            setFlags(
                MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
            )
            setPlaybackState(
                PlaybackState.Builder()
                    .setActions(
                        PlaybackState.ACTION_PLAY_PAUSE or
                            PlaybackState.ACTION_PLAY or
                            PlaybackState.ACTION_PAUSE or
                            PlaybackState.ACTION_STOP or
                            PlaybackState.ACTION_SKIP_TO_NEXT or
                            PlaybackState.ACTION_SKIP_TO_PREVIOUS
                    )
                    .setState(PlaybackState.STATE_PLAYING, 0L, 1.0f)
                    .build()
            )
            setCallback(callback)
            isActive = true
        }
        activeCallback = callback
        mediaSession = session
    }

    companion object {
        private const val SESSION_TAG = "MalamuteNavMediaSession"
    }
}
