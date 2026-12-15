package com.focusdu.app.hybrid

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Guided-capture Mandarin TTS. Uses the media stream so prompts remain audible
 * when the participant looks away or leaves the camera frame.
 */
class TrainingVoiceGuide(context: Context) {
    private val appContext = context.applicationContext
    private val utteranceSeq = AtomicLong()
    private var tts: TextToSpeech? = null

    @Volatile
    private var ready = false

    init {
        tts = TextToSpeech(appContext) { status ->
            val engine = tts
            if (status == TextToSpeech.SUCCESS && engine != null) {
                val language = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
                engine.setSpeechRate(0.95f)
                engine.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                ready = language != TextToSpeech.LANG_MISSING_DATA &&
                    language != TextToSpeech.LANG_NOT_SUPPORTED
            }
        }
    }

    fun speak(text: String): Boolean {
        val engine = tts ?: return false
        if (!ready || text.isBlank()) return false
        val audioManager = appContext.getSystemService(AudioManager::class.java)
        if (audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) <= 0) return false
        engine.stop()
        val id = "training-voice-${utteranceSeq.incrementAndGet()}"
        return engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS
    }

    fun stop() {
        tts?.stop()
    }

    fun release() {
        ready = false
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
