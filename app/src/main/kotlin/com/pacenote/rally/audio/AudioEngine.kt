package com.pacenote.rally.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import com.pacenote.audio.Mixer
import com.pacenote.audio.Shot
import com.pacenote.audio.SoundState
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Plays the synthesised game audio: a [Mixer] rendered in ~10 ms blocks on a daemon thread into a
 * streaming [AudioTrack].
 *
 * The game thread fills [state] every frame and calls [play] for one-shots; both are safe while the
 * audio thread is running. [start] and [stop] may be called repeatedly (e.g. from
 * onResume / onPause) from any thread.
 */
class AudioEngine(requestedSampleRate: Int = nativeSampleRate()) {

    /** Output rate in Hz; fixed for the life of the engine. */
    val sampleRate: Int = if (requestedSampleRate in 8000..96000) requestedSampleRate else DEFAULT_RATE

    /** Continuous inputs (rpm, speed, surface...). Written by the game thread. */
    val state = SoundState()

    private val mixer = Mixer(sampleRate)
    private val lock = Any()

    /** Mixer.render is single-threaded; this keeps a straggling old thread from overlapping a new one. */
    private val renderLock = Any()

    /** The running session, or null when stopped. Guarded by [lock]. */
    private var session: Session? = null

    private class Session(val alive: AtomicBoolean, val thread: Thread)

    var masterVolume: Float
        get() = mixer.masterVolume
        set(v) { mixer.masterVolume = v }

    var engineVolume: Float
        get() = mixer.engineVolume
        set(v) { mixer.engineVolume = v }

    var effectsVolume: Float
        get() = mixer.effectsVolume
        set(v) { mixer.effectsVolume = v }

    /** True between a successful [start] and the next [stop] (or an audio failure). */
    val isRunning: Boolean
        get() = synchronized(lock) { session?.alive?.get() == true }

    /** Triggers a one-shot effect. Safe from any thread; a no-op cost when stopped. */
    fun play(shot: Shot, intensity: Float = 1f) {
        mixer.play(shot, intensity)
    }

    /**
     * Opens the audio output and starts rendering. Does nothing if already running.
     * @return false if the device refused to give us an audio track (the game carries on silent).
     */
    fun start(): Boolean {
        synchronized(lock) {
            if (session?.alive?.get() == true) return true
            session = null
            val blockFrames = sampleRate / 100
            var track: AudioTrack? = null
            try {
                track = createTrack(blockFrames)
            } catch (t: Throwable) {
                Log.w(TAG, "could not open audio output", t)
            }
            if (track == null) return false

            val alive = AtomicBoolean(true)
            val opened: AudioTrack = track
            val thread = Thread({ runAudio(opened, alive, blockFrames) }, "pacenote-audio")
            thread.isDaemon = true
            session = Session(alive, thread)
            try {
                thread.start()
            } catch (t: Throwable) {
                alive.set(false)
                session = null
                releaseQuietly(opened)
                Log.w(TAG, "could not start audio thread", t)
                return false
            }
            return true
        }
    }

    /** Stops rendering and releases the audio track. Safe to call when not running. */
    fun stop() {
        val old: Session?
        synchronized(lock) {
            old = session
            session = null
        }
        if (old == null) return
        old.alive.set(false)
        if (Thread.currentThread() !== old.thread) {
            try {
                // The thread notices within one block; it releases the track itself on the way out.
                old.thread.join(JOIN_TIMEOUT_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private fun createTrack(blockFrames: Int): AudioTrack? {
        val minBytes = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBytes <= 0) {
            Log.w(TAG, "getMinBufferSize failed: $minBytes")
            return null
        }
        // Mono 16-bit: 2 bytes per frame. Never below the platform minimum, never below 4 blocks.
        val bufferBytes = maxOf(minBytes, blockFrames * BYTES_PER_FRAME * 4)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            releaseQuietly(track)
            return null
        }
        return track
    }

    /** Body of the audio thread. Owns [track]; nothing escapes from here. */
    private fun runAudio(track: AudioTrack, alive: AtomicBoolean, blockFrames: Int) {
        try {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            } catch (t: Throwable) {
                // Not fatal: we just run at normal priority.
            }
            val block = ShortArray(blockFrames)
            track.play()
            while (alive.get()) {
                synchronized(renderLock) { mixer.render(block, blockFrames, state) }
                var offset = 0
                while (offset < blockFrames && alive.get()) {
                    // Blocking write; it paces this loop to the hardware clock.
                    val written = track.write(block, offset, blockFrames - offset)
                    if (written < 0) {
                        Log.w(TAG, "AudioTrack.write failed: $written")
                        alive.set(false)
                    } else if (written == 0) {
                        // Should not happen in blocking mode; do not spin if it does.
                        Thread.sleep(2)
                    }
                    offset += maxOf(written, 0)
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "audio thread stopped", t)
        } finally {
            alive.set(false)
            releaseQuietly(track)
        }
    }

    private fun releaseQuietly(track: AudioTrack) {
        try {
            if (track.state == AudioTrack.STATE_INITIALIZED) {
                track.pause()
                track.flush()
            }
        } catch (t: Throwable) {
            // Already dead; releasing is all that is left to do.
        }
        try {
            track.release()
        } catch (t: Throwable) {
            Log.w(TAG, "AudioTrack.release failed", t)
        }
    }

    companion object {
        private const val TAG = "AudioEngine"
        private const val DEFAULT_RATE = 44100
        private const val BYTES_PER_FRAME = 2
        private const val JOIN_TIMEOUT_MS = 1000L

        /**
         * The device's native output rate (which is what gets the low-latency mixer path),
         * limited to 44.1/48 kHz; 44100 if the platform will not say.
         */
        fun nativeSampleRate(): Int {
            val native = try {
                AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC)
            } catch (t: Throwable) {
                0
            }
            return if (native == 44100 || native == 48000) native else DEFAULT_RATE
        }
    }
}
