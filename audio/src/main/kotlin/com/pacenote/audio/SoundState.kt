package com.pacenote.audio

/** Surface under the driven wheels, as far as the tyres can hear it. */
enum class Ground { TARMAC, GRAVEL, MUD, WET, SNOW, GRASS, WATER }

/**
 * Continuous inputs for the [Mixer]. The game thread overwrites these every frame; the audio
 * thread reads them once per small block. Every field is a single volatile word, so no locking is
 * needed and a torn update can at worst mix one frame's rpm with the next frame's speed.
 * Values outside the documented ranges are clamped by the mixer.
 */
class SoundState {
    /** Engine speed, 0 (idle) .. 1 (redline). */
    @Volatile @JvmField var rpm: Float = 0f
    /** Throttle opening, 0..1. A boolean pedal is simply 0f or 1f. */
    @Volatile @JvmField var throttle: Float = 0f
    /** Road speed in m/s (sign ignored). */
    @Volatile @JvmField var speed: Float = 0f
    /** Lateral/braking tyre slide, 0..1. */
    @Volatile @JvmField var slip: Float = 0f
    /** Driven-wheel spin, 0..1. */
    @Volatile @JvmField var wheelspin: Float = 0f
    @Volatile @JvmField var surface: Ground = Ground.TARMAC
    @Volatile @JvmField var handbrake: Boolean = false
    /** Door open: wind roar is much stronger. */
    @Volatile @JvmField var doorOpen: Boolean = false
    /** Rain intensity, 0..1. */
    @Volatile @JvmField var rain: Float = 0f
    /** Ambient wind, 0..1 (independent of speed). */
    @Volatile @JvmField var wind: Float = 0f
    @Volatile @JvmField var wipers: Boolean = false
    @Volatile @JvmField var engineOn: Boolean = true
    /** While true the mixer outputs exact silence and time stands still. */
    @Volatile @JvmField var paused: Boolean = false
}
