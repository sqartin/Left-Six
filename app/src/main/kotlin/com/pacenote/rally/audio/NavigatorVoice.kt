package com.pacenote.rally.audio

import android.content.Context
import android.media.AudioAttributes
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.pacenote.audio.SpeechQueue
import java.util.Locale

/**
 * The co-driver's voice: spoken pace notes through the platform text-to-speech engine.
 *
 * Notes are fed to the engine one at a time from a [SpeechQueue], so a note that has waited more
 * than ~2.5 s is dropped instead of arriving late, and an urgent note interrupts whatever is being
 * said. If the device has no usable speech engine every call is a harmless no-op and [available]
 * stays false. All methods may be called from any thread.
 *
 * Manifest note: apps targeting API 30+ can only see the speech engine if the manifest declares
 * `<queries><intent><action android:name="android.intent.action.TTS_SERVICE"/></intent></queries>`.
 * Without it initialisation fails on most devices and this class stays unavailable.
 */
class NavigatorVoice(context: Context, language: Locale = Locale.US) {

    /** True once the speech engine has initialised; false if there is none (or after [shutdown]). */
    @Volatile
    var available: Boolean = false
        private set

    /** The language actually in use, or null if the engine accepted none of our choices. */
    @Volatile
    var language: Locale? = null
        private set

    /** Turning this off silences the voice at once and discards anything waiting. */
    @Volatile
    var enabled: Boolean = true
        set(value) {
            field = value
            if (!value) silence()
        }

    private val queue = SpeechQueue(maxAgeMs = MAX_AGE_MS)

    /** Guards [tts], [initStatus], [configured], [wantedLanguage]. Never held across engine calls that speak or stop. */
    private val lock = Any()

    /** Makes "set pitch, set rate, speak" one step when several threads talk at once. */
    private val speakLock = Any()

    private var tts: TextToSpeech? = null
    private var initStatus: Int = STATUS_PENDING
    private var configured = false
    private var wantedLanguage: Locale = language

    /** True while a note is being spoken: the car's sound ducks under it so the call is heard. */
    @Volatile
    var speaking: Boolean = false
        private set

    private val progress = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            speaking = true
        }

        override fun onDone(utteranceId: String?) = ended(utteranceId)

        @Deprecated("Deprecated in the platform; still abstract, so it must be implemented")
        override fun onError(utteranceId: String?) = ended(utteranceId)

        override fun onError(utteranceId: String?, errorCode: Int) = ended(utteranceId)

        override fun onStop(utteranceId: String?, interrupted: Boolean) = ended(utteranceId)
    }

    init {
        // The init callback normally arrives later on the main thread, but it is delivered
        // synchronously from inside the constructor when no engine is installed, and may race this
        // thread otherwise. So both sides just record what they know and call configureIfReady().
        var created: TextToSpeech? = null
        try {
            created = TextToSpeech(context.applicationContext, TextToSpeech.OnInitListener { status ->
                synchronized(lock) { initStatus = status }
                configureIfReady()
            })
        } catch (t: Throwable) {
            Log.w(TAG, "no text-to-speech engine", t)
        }
        synchronized(lock) { tts = created }
        configureIfReady()
    }

    /**
     * Speaks [text]. [pitch] and [rate] are multipliers (1 = normal). An [urgent] note cuts off
     * the current one and discards the queue; otherwise the note waits its turn, and is dropped if
     * that turn comes more than ~2.5 s later.
     */
    fun speak(text: String, pitch: Float = 1f, rate: Float = 1f, urgent: Boolean = false) {
        if (!enabled || !available || text.isBlank()) return
        val item = queue.offer(text, pitch, rate, urgent, SystemClock.elapsedRealtime()) ?: return
        utter(item)
    }

    /** Stops speaking and forgets queued notes. The voice stays usable. */
    fun silence() {
        queue.clear()
        val engine = synchronized(lock) { tts } ?: return
        try {
            engine.stop()
        } catch (t: Throwable) {
            Log.w(TAG, "stop failed", t)
        }
    }

    /**
     * Switches language. Falls back to the device default if [locale] is not supported.
     * @return true if exactly [locale] is now in use. Before the engine has initialised the choice
     * is remembered, applied on initialisation, and false is returned.
     */
    fun setLanguage(locale: Locale): Boolean {
        val engine: TextToSpeech
        synchronized(lock) {
            wantedLanguage = locale
            if (!available) return false
            engine = tts ?: return false
        }
        return applyLanguage(engine, locale) && language == locale
    }

    /** Releases the speech engine. Every later call is a no-op. */
    fun shutdown() {
        available = false
        queue.clear()
        val engine: TextToSpeech?
        synchronized(lock) {
            engine = tts
            tts = null
        }
        if (engine == null) return
        try {
            engine.stop()
        } catch (t: Throwable) {
            // Going away regardless.
        }
        try {
            engine.shutdown()
        } catch (t: Throwable) {
            Log.w(TAG, "shutdown failed", t)
        }
    }

    private fun configureIfReady() {
        val engine: TextToSpeech
        val wanted: Locale
        synchronized(lock) {
            engine = tts ?: return
            if (initStatus == STATUS_PENDING || configured) return
            configured = true
            if (initStatus != TextToSpeech.SUCCESS) {
                Log.w(TAG, "text-to-speech init failed: $initStatus")
                return
            }
            wanted = wantedLanguage
        }
        try {
            engine.setOnUtteranceProgressListener(progress)
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            // If no language can be set the engine keeps its own default voice; still usable.
            applyLanguage(engine, wanted)
            available = synchronized(lock) { tts != null }
        } catch (t: Throwable) {
            Log.w(TAG, "text-to-speech setup failed", t)
        }
    }

    /** Tries [wanted], then the device default. @return true if one of them was accepted. */
    private fun applyLanguage(engine: TextToSpeech, wanted: Locale): Boolean {
        val candidates = arrayOf(wanted, Locale.getDefault())
        for (candidate in candidates) {
            try {
                val result = engine.setLanguage(candidate)
                if (result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED) {
                    language = candidate
                    return true
                }
            } catch (t: Throwable) {
                Log.w(TAG, "setLanguage($candidate) failed", t)
            }
        }
        return false
    }

    private fun ended(utteranceId: String?) {
        speaking = false
        if (utteranceId == null) return
        val next = queue.finished(utteranceId, SystemClock.elapsedRealtime()) ?: return
        utter(next)
    }

    /** Hands [first] to the engine; if the engine refuses it, moves on to the next fresh note. */
    private fun utter(first: SpeechQueue.Item) {
        var item: SpeechQueue.Item? = first
        while (item != null) {
            val current: SpeechQueue.Item = item
            if (speakNow(current)) return
            item = queue.finished(current.id, SystemClock.elapsedRealtime())
        }
    }

    private fun speakNow(item: SpeechQueue.Item): Boolean {
        val engine = synchronized(lock) { tts }
        if (engine == null || !enabled || !available) {
            queue.clear()
            return true // nothing more to do; do not walk the queue
        }
        try {
            synchronized(speakLock) {
                // An urgent note or silence() may have replaced this one while we were on our way.
                if (!queue.isCurrent(item.id)) return true
                engine.setPitch(item.pitch.coerceIn(MIN_FACTOR, MAX_FACTOR))
                engine.setSpeechRate(item.rate.coerceIn(MIN_FACTOR, MAX_FACTOR))
                val mode = if (item.urgent) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                return engine.speak(item.text, mode, null, item.id) == TextToSpeech.SUCCESS
            }
        } catch (t: Throwable) {
            Log.w(TAG, "speak failed", t)
            return false
        }
    }

    companion object {
        private const val TAG = "NavigatorVoice"
        private const val MAX_AGE_MS = 2500L
        private const val MIN_FACTOR = 0.25f
        private const val MAX_FACTOR = 4f
        /** Not a TextToSpeech status (those are 0 and -1). */
        private const val STATUS_PENDING = Int.MIN_VALUE
    }
}
