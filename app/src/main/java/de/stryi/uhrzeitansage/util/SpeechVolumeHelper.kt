package de.stryi.uhrzeitansage.util

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.KeyEvent
import kotlin.math.roundToInt

object SpeechVolumeHelper {

    fun applyAlarmAudioAttributes(tts: TextToSpeech) {
        try {
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            tts.setAudioAttributes(attributes)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun speakWithBoost(
        context: Context,
        tts: TextToSpeech,
        text: String,
        appVolume: Float,
        utteranceId: String,
        onUtteranceDone: (() -> Unit)? = null
    ) {
        val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val streamType = AudioManager.STREAM_ALARM
        var previousVolume: Int? = null

        var focusRequest: AudioFocusRequest? = null
        val focusChangeListener = AudioManager.OnAudioFocusChangeListener { }
        var wasMusicActive = false

        if (audioManager != null) {
            try {
                // Prüfen, ob aktuell Musik/Medien (z. B. Spotify, VLC) wiedergegeben werden
                wasMusicActive = audioManager.isMusicActive

                // 1. Explizit Media Key PAUSE senden, falls Musik aktiv ist
                if (wasMusicActive) {
                    val eventTime = SystemClock.uptimeMillis()
                    val pauseDown = KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE, 0)
                    val pauseUp = KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE, 0)
                    audioManager.dispatchMediaKeyEvent(pauseDown)
                    audioManager.dispatchMediaKeyEvent(pauseUp)
                }

                // 2. Transienten Medien-Audiofokus anfordern (USAGE_MEDIA / STREAM_MUSIC), damit Spotify & Co. pausieren
                val mediaAudioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                        .setAudioAttributes(mediaAudioAttributes)
                        .setAcceptsDelayedFocusGain(false)
                        .setWillPauseWhenDucked(true)
                        .setOnAudioFocusChangeListener(focusChangeListener)
                        .build()
                    focusRequest = request
                    audioManager.requestAudioFocus(request)
                } else {
                    @Suppress("DEPRECATION")
                    audioManager.requestAudioFocus(
                        focusChangeListener,
                        AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
                    )
                }

                // Lautstärkeeinstellung für den Alarm-Stream vornehmen
                val maxVolume = audioManager.getStreamMaxVolume(streamType)
                val currentVolume = audioManager.getStreamVolume(streamType)
                previousVolume = currentVolume

                val clampedAppVol = appVolume.coerceIn(0.0f, 1.0f)
                val targetVolume = (maxVolume * clampedAppVol).roundToInt().coerceIn(0, maxVolume)

                if (targetVolume != currentVolume) {
                    audioManager.setStreamVolume(streamType, targetVolume, 0)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        var isRestored = false
        val restoreAction = {
            if (!isRestored) {
                isRestored = true

                // Audio-Fokus freigeben, damit externe Medien-Apps (VLC, Spotify etc.) die Wiedergabe fortsetzen können
                if (audioManager != null) {
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
                        } else {
                            @Suppress("DEPRECATION")
                            audioManager.abandonAudioFocus(focusChangeListener)
                        }

                        // Wenn vor der Ansage Musik lief, wieder Media Key PLAY senden zur Absicherung
                        if (wasMusicActive) {
                            val eventTime = SystemClock.uptimeMillis()
                            val playDown = KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY, 0)
                            val playUp = KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY, 0)
                            audioManager.dispatchMediaKeyEvent(playDown)
                            audioManager.dispatchMediaKeyEvent(playUp)
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }

                previousVolume?.let { oldVol ->
                    try {
                        audioManager?.setStreamVolume(streamType, oldVol, 0)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
                onUtteranceDone?.invoke()
            }
        }

        applyAlarmAudioAttributes(tts)

        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(uttId: String?) {}

            override fun onDone(uttId: String?) {
                restoreAction()
            }

            @Deprecated("Deprecated in Java")
            override fun onError(uttId: String?) {
                restoreAction()
            }
        })

        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
        }
        val speakResult = tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
        if (speakResult == TextToSpeech.ERROR) {
            restoreAction()
        }
    }
}
