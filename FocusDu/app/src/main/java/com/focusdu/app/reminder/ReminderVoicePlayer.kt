package com.focusdu.app.reminder

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * 本地普通话语音提醒。使用通知事件音频用途，不绕过系统静音、勿扰和通知音量。
 * TTS 初始化失败或当前环境不适合发声时返回 false，由调用方保留默认通知音兜底。
 */
class ReminderVoicePlayer(
    context: Context,
    private val preferences: ReminderPreferences,
) {
    private val appContext = context.applicationContext
    private val utteranceSeq = AtomicLong()
    private var tts: TextToSpeech? = null

    @Volatile
    private var ready = false

    @Volatile
    private var languageAvailable = false

    init {
        tts = TextToSpeech(appContext) { status ->
            val engine = tts
            if (status == TextToSpeech.SUCCESS && engine != null) {
                val language = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
                languageAvailable =
                    language != TextToSpeech.LANG_MISSING_DATA &&
                        language != TextToSpeech.LANG_NOT_SUPPORTED
                engine.setSpeechRate(0.95f)
                engine.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                ready = languageAvailable
            }
        }
    }

    fun speak(text: String): Boolean {
        if (!preferences.voiceEnabled.value) return false
        return speakInternal(text)
    }

    fun preview(text: String): Boolean = speakInternal(text)

    private fun speakInternal(text: String): Boolean {
        val engine = tts ?: return false
        if (!ready || !languageAvailable) return false
        if (!audibleEnvironment()) return false
        engine.stop()
        val id = "focusdu-voice-${utteranceSeq.incrementAndGet()}"
        return engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS
    }

    fun stop() {
        tts?.stop()
    }

    fun release() {
        ready = false
        languageAvailable = false
        tts?.stop()
        tts?.shutdown()
        tts = null
    }

    private fun audibleEnvironment(): Boolean {
        val audio = appContext.getSystemService(AudioManager::class.java)
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) return false
        if (audio.getStreamVolume(AudioManager.STREAM_NOTIFICATION) <= 0) return false
        val notificationManager = appContext.getSystemService(NotificationManager::class.java)
        val filter = notificationManager.currentInterruptionFilter
        return filter == NotificationManager.INTERRUPTION_FILTER_ALL ||
            filter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }
}
