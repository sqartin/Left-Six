package com.pacenote.rally.voice

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import android.util.Log
import com.pacenote.online.voice.VoiceChannel
import com.pacenote.online.voice.VoiceFormat
import com.pacenote.online.voice.VoiceReceiver
import com.pacenote.online.voice.VoiceSender

/**
 * Voice chat between the two phones of an online room, over the room's own link (see
 * [com.pacenote.online.RelayLink.sendVoice]). The codec, the noise gate and the jitter buffer are
 * in `:online` (`com.pacenote.online.voice`); this is the Android end: the microphone, the
 * speaker and the threads that feed them.
 *
 * - [start] with the link when a room is joined, [stop] when it is left. Playback runs from
 *   [start] to [stop]; the microphone only while [micEnabled] and the permission is granted.
 * - [pauseForBackground] / [resumeFromBackground] from the activity's onPause / onResume: the
 *   microphone and the speaker are released while the app is not in front.
 * - Open mic with a noise gate by default; [pushToTalk] sends only while [pushHeld].
 *
 * Nothing here throws: a missing, busy or refused microphone shows in [micState] and the game
 * goes on with buttons.
 */
class VoiceChat(private val context: Context) {

    enum class MicState {
        /** Muted by the player (or never turned on). */
        OFF,
        /** On, and the microphone is open. */
        LIVE,
        /** The player turned it on but Android has not been asked yet, or is asking. */
        ASKING,
        /** The player refused the microphone permission. */
        DENIED,
        /** No microphone, or another app holds it. */
        UNAVAILABLE,
    }

    private val prefs = context.getSharedPreferences("voice", Context.MODE_PRIVATE)

    /** The player wants the microphone on. Remembered between sessions; false is the mute. */
    var micEnabled: Boolean = prefs.getBoolean(KEY_MIC, false)
        set(value) {
            field = value
            prefs.edit().putBoolean(KEY_MIC, value).apply()
            if (value && micState == MicState.DENIED) micState = MicState.OFF
            refresh()
        }

    /** Push-to-talk instead of open mic. Remembered between sessions. */
    var pushToTalk: Boolean = prefs.getBoolean(KEY_PTT, false)
        set(value) {
            field = value
            prefs.edit().putBoolean(KEY_PTT, value).apply()
        }

    /** Held down, in push-to-talk. Set from a button's touch. */
    @Volatile
    var pushHeld = false

    @Volatile
    var micState = MicState.OFF
        private set

    /** This phone is sending voice right now. */
    val talking: Boolean get() = capture?.sender?.talking == true

    /** The other phone's voice is playing. */
    val peerTalking: Boolean get() = playback?.receiver?.peerTalking == true

    /** Microphone level, 0 to 1, while it is open. */
    val level: Float get() = capture?.sender?.level ?: 0f

    /** Whether there is a link to talk over. */
    val active: Boolean get() = link != null

    @Volatile
    private var link: VoiceChannel? = null
    private var backgrounded = false
    private var capture: Capture? = null
    private var playback: Playback? = null

    fun hasPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Talks over [link] until [stop]. Calling it again with another link switches to it. */
    fun start(link: VoiceChannel) {
        if (this.link === link) return
        stop()
        this.link = link
        refresh()
    }

    /** Stops talking and listening and lets go of the microphone and the speaker. */
    fun stop() {
        link = null
        pushHeld = false
        refresh()
    }

    fun pauseForBackground() {
        backgrounded = true
        pushHeld = false
        refresh()
    }

    fun resumeFromBackground() {
        backgrounded = false
        refresh()
    }

    /**
     * The mic switch, from a button: turning it on asks Android for the permission the first
     * time; the answer comes back through [onPermissionResult].
     */
    fun requestMic(activity: Activity, on: Boolean) {
        if (!on) {
            micEnabled = false
            return
        }
        if (hasPermission()) {
            micEnabled = true
            return
        }
        micState = MicState.ASKING
        try {
            activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_CODE)
        } catch (e: RuntimeException) {
            Log.w(TAG, "cannot ask for the microphone", e)
            micState = MicState.DENIED
        }
    }

    /** From the activity's onRequestPermissionsResult; returns true if it was this request. */
    fun onPermissionResult(requestCode: Int, results: IntArray): Boolean {
        if (requestCode != REQUEST_CODE) return false
        val granted = results.isNotEmpty() && results[0] == PackageManager.PERMISSION_GRANTED
        if (granted) {
            micState = MicState.OFF
            micEnabled = true
        } else {
            micEnabled = false
            micState = MicState.DENIED
        }
        return true
    }

    /** Starts or stops the threads to match what is wanted now. */
    private fun refresh() {
        val channel = link
        val listen = channel != null && !backgrounded
        val speak = listen && micEnabled && hasPermission()

        if (!listen || playback?.channel !== channel) {
            playback?.halt()
            playback = null
        }
        if (listen && playback == null) playback = Playback(channel!!).also { it.start() }

        if (!speak || capture?.channel !== channel) {
            capture?.halt()
            capture = null
        }
        if (speak && capture == null) {
            micState = MicState.LIVE
            capture = Capture(channel!!).also { it.start() }
        } else if (!speak && micState != MicState.DENIED && micState != MicState.ASKING) {
            micState = MicState.OFF
        }
    }

    // --- the microphone -------------------------------------------------------------------------

    private inner class Capture(val channel: VoiceChannel) : Thread("voice-capture") {
        @Volatile
        private var running = true

        @Volatile
        var sender: VoiceSender? = null

        fun halt() {
            running = false
            sender = null
            interrupt()
            try {
                join(JOIN_MS)
            } catch (_: InterruptedException) {
                currentThread().interrupt()
            }
        }

        override fun run() {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            } catch (_: RuntimeException) {
            }
            val n = VoiceFormat.FRAME_SAMPLES
            val minBytes = AudioRecord.getMinBufferSize(VoiceFormat.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val record = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION, VoiceFormat.SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBytes, n * 2 * 4),
                )
            } catch (e: SecurityException) {
                fail(e)
                return
            } catch (e: RuntimeException) {
                fail(e)
                return
            }
            val effects = ArrayList<AudioEffect>(3)
            try {
                if (record.state != AudioRecord.STATE_INITIALIZED) {
                    fail(null)
                    return
                }
                addEffects(record.audioSessionId, effects)
                record.startRecording()
                if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    fail(null)
                    return
                }
                val local = VoiceSender()
                sender = local
                val frame = ShortArray(n)
                while (running) {
                    var got = 0
                    while (got < n && running) {
                        val r = record.read(frame, got, n - got)
                        if (r < 0) {
                            fail(null)
                            return
                        }
                        if (r == 0) sleep(5)
                        got += r
                    }
                    if (!running) break
                    val ptt = pushToTalk
                    val allowed = micEnabled && (!ptt || pushHeld)
                    val guard = if (playback?.receiver?.peerTalking == true) ECHO_GUARD_DB else 0f
                    for (line in local.process(frame, allowed, ptt, guard)) channel.sendVoice(line)
                }
            } catch (_: InterruptedException) {
                // Halted.
            } catch (e: RuntimeException) {
                fail(e)
            } finally {
                effects.forEach { runCatching { it.release() } }
                runCatching { record.stop() }
                runCatching { record.release() }
            }
        }

        private fun fail(e: Throwable?) {
            Log.w(TAG, "microphone not available", e)
            if (running) micState = MicState.UNAVAILABLE
            running = false
        }
    }

    private fun addEffects(session: Int, into: MutableList<AudioEffect>) {
        // Each is optional and differs by phone; any that fails is simply left out.
        runCatching { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(session)?.let { it.enabled = true; into += it } }
        runCatching { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(session)?.let { it.enabled = true; into += it } }
        runCatching { if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(session)?.let { it.enabled = true; into += it } }
    }

    // --- the speaker ----------------------------------------------------------------------------

    private inner class Playback(val channel: VoiceChannel) : Thread("voice-playback") {
        @Volatile
        private var running = true
        val receiver = VoiceReceiver()

        fun halt() {
            running = false
            interrupt()
            try {
                join(JOIN_MS)
            } catch (_: InterruptedException) {
                currentThread().interrupt()
            }
        }

        override fun run() {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            } catch (_: RuntimeException) {
            }
            val n = VoiceFormat.FRAME_SAMPLES
            val track = try {
                val minBytes = AudioTrack.getMinBufferSize(VoiceFormat.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(VoiceFormat.SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build(),
                    )
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(maxOf(minBytes, n * 2 * 2))
                    .build()
            } catch (e: RuntimeException) {
                Log.w(TAG, "no voice playback", e)
                return
            }
            try {
                if (track.state != AudioTrack.STATE_INITIALIZED) return
                track.setVolume(PEER_VOLUME)
                track.play()
                val silence = ShortArray(n)
                val start = System.nanoTime()
                var frames = 0L
                var clock = start
                while (running) {
                    receiver.drain(channel)
                    val frame = receiver.next() ?: silence
                    if (track.write(frame, 0, frame.size) < 0) break
                    frames++
                    // A blocking write keeps time by itself; this only stops a track that takes
                    // data faster than real time (some emulators) from running away.
                    val ahead = (frames * VoiceFormat.FRAME_MS - (System.nanoTime() - clock) / 1_000_000) - MAX_AHEAD_MS
                    if (ahead > 0) sleep(ahead)
                    if (ahead < -1_000) {
                        clock = System.nanoTime()
                        frames = 0
                    }
                }
            } catch (_: InterruptedException) {
                // Halted.
            } catch (e: RuntimeException) {
                Log.w(TAG, "voice playback stopped", e)
            } finally {
                runCatching { track.stop() }
                runCatching { track.release() }
            }
        }
    }

    companion object {
        const val REQUEST_CODE = 0x7c3
        private const val TAG = "VoiceChat"
        private const val KEY_MIC = "mic"
        private const val KEY_PTT = "ptt"
        private const val JOIN_MS = 300L
        /** How far the playback thread may run ahead of the clock. */
        private const val MAX_AHEAD_MS = 80L
        /** While the other player is heard, this much more is needed to open the gate. */
        private const val ECHO_GUARD_DB = 15f
        /** The voice plays at full track volume; the engine and effects sit below it. */
        private const val PEER_VOLUME = 1f
    }
}
