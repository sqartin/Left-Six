package com.pacenote.rally

import android.Manifest
import android.content.pm.PackageManager
import android.os.Looper
import com.pacenote.online.voice.ImaAdpcm
import com.pacenote.online.voice.VoiceChannel
import com.pacenote.online.voice.VoiceFormat
import com.pacenote.online.voice.VoicePacket
import com.pacenote.rally.voice.VoiceChat
import com.pacenote.rally.voice.VoiceChat.MicState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * The Android end of voice chat, as far as a JVM can take it: the permission flow, the threads
 * starting and stopping without a sound device, and nothing crashing. Real capture, echo and
 * latency need a phone.
 */
@RunWith(RobolectricTestRunner::class)
class VoiceChatTest {
    private lateinit var activity: MainActivity
    private lateinit var voice: VoiceChat

    private class FakeChannel : VoiceChannel {
        val sent = ConcurrentLinkedQueue<String>()
        val incoming = ConcurrentLinkedQueue<String>()
        override fun sendVoice(line: String): Boolean = sent.add(line)
        override fun pollVoice(): String? = incoming.poll()
    }

    @Before
    fun open() {
        ShadowChoreographer.setPaused(true)
        MainActivity.worldFactory = null
        MainActivity.soundFactory = null
        // No ad SDK in the tests: a fake that only counts.
        MainActivity.adsFactory = { FakeAds() }
        activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        voice = activity.voice
    }

    @After
    fun close() {
        voice.stop()
    }

    @Test
    fun `turning the mic on asks for the permission, and a refusal leaves the game playable`() {
        assertFalse(voice.hasPermission())
        voice.requestMic(activity, true)
        assertEquals(MicState.ASKING, voice.micState)
        val asked = shadowOf(activity).lastRequestedPermission
        assertEquals(VoiceChat.REQUEST_CODE, asked.requestCode)
        assertTrue(asked.requestedPermissions.contains(Manifest.permission.RECORD_AUDIO))
        activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED))
        assertEquals(MicState.DENIED, voice.micState)
        assertFalse(voice.micEnabled)
        // Voice still starts (to hear the other player) and nothing is sent.
        val channel = FakeChannel()
        voice.start(channel)
        Thread.sleep(200)
        assertTrue(channel.sent.isEmpty())
        assertFalse(voice.talking)
        voice.stop()
    }

    @Test
    fun `with the permission the mic opens, survives the background and lets go on stop`() {
        shadowOf(activity.application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val channel = FakeChannel()
        voice.requestMic(activity, true)
        assertTrue(voice.micEnabled)
        voice.start(channel)
        // A packet from the other phone is taken in by the playback side.
        channel.incoming.add(VoicePacket.encode(0, true, true, ShortArray(VoiceFormat.FRAME_SAMPLES) { (it % 50 * 200).toShort() }, ImaAdpcm.State()))
        Thread.sleep(300)
        assertTrue(channel.incoming.isEmpty())
        // There is no real microphone here: it is either open on silence or reported unavailable.
        assertTrue(voice.micState == MicState.LIVE || voice.micState == MicState.UNAVAILABLE)
        voice.pauseForBackground()
        assertFalse(voice.talking)
        voice.resumeFromBackground()
        voice.requestMic(activity, false)
        assertEquals(MicState.OFF, voice.micState)
        voice.stop()
        assertFalse(voice.active)
        shadowOf(Looper.getMainLooper()).idle()
    }
}
