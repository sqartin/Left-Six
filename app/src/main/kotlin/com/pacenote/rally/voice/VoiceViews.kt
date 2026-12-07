package com.pacenote.rally.voice

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.ui.Ui
import com.pacenote.rally.ui.Ui.add

/** Makes [view] set [VoiceChat.pushHeld] while it is held down. */
@SuppressLint("ClickableViewAccessibility")
internal fun holdToTalk(view: View, voice: VoiceChat) {
    view.isClickable = true
    view.setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                voice.pushHeld = true
                v.isPressed = true
            }
            MotionEvent.ACTION_UP -> {
                voice.pushHeld = false
                v.isPressed = false
                v.performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                voice.pushHeld = false
                v.isPressed = false
            }
        }
        true
    }
}

/**
 * The voice chat block of the room screen: the mic switch, open mic or push-to-talk, a
 * talking light for each player, and why the mic is off when it is not the player's choice.
 */
class VoiceRow(private val activity: MainActivity) {
    private val voice = activity.voice
    val view: LinearLayout = Ui.column(activity)
    private val mic: TextView
    private val mode: TextView
    private val hold: TextView
    private val you: TextView
    private val them: TextView
    private val note: TextView

    init {
        val c = activity
        view.add(Ui.text(c, R.style.Text_Body, c.getString(R.string.voice_title)))
        val buttons = Ui.row(c)
        mic = Ui.button(c, false, R.string.voice_mic_off) { voice.requestMic(activity, !micOn()) }
        mode = Ui.button(c, false, R.string.voice_mode_open) { voice.pushToTalk = !voice.pushToTalk }
        buttons.add(mic)
        buttons.add(mode, start = 8f)
        view.add(buttons, top = 4f, wide = false)
        hold = Ui.button(c, true, R.string.voice_hold) {}
        holdToTalk(hold, voice)
        view.add(hold, top = 6f, wide = false)
        val lights = Ui.row(c)
        you = Ui.text(c, R.style.Text_Body)
        them = Ui.text(c, R.style.Text_Body)
        lights.add(you)
        lights.add(them, start = 14f)
        view.add(lights, top = 4f, wide = false)
        note = Ui.text(c, R.style.Text_Body)
        view.add(note, top = 2f)
    }

    private fun micOn() = voice.micEnabled && voice.hasPermission() && voice.micState != VoiceChat.MicState.DENIED

    /** Every frame. */
    fun update(myName: String, peerName: String?) {
        val on = micOn()
        mic.setTextIfNew(activity.getString(if (on) R.string.voice_mic_on else R.string.voice_mic_off))
        mode.setTextIfNew(activity.getString(if (voice.pushToTalk) R.string.voice_mode_ptt else R.string.voice_mode_open))
        hold.visibility = if (on && voice.pushToTalk) View.VISIBLE else View.GONE
        you.setTextIfNew(light(myName, on, voice.talking))
        you.setTextColor(activity.getColor(if (voice.talking) R.color.verge_green else R.color.dust))
        if (peerName == null) {
            them.setTextIfNew("")
        } else {
            them.setTextIfNew(light(peerName, true, voice.peerTalking))
            them.setTextColor(activity.getColor(if (voice.peerTalking) R.color.amber else R.color.dust))
        }
        note.setTextIfNew(
            when (voice.micState) {
                VoiceChat.MicState.DENIED -> activity.getString(R.string.voice_denied)
                VoiceChat.MicState.UNAVAILABLE -> activity.getString(R.string.voice_unavailable)
                VoiceChat.MicState.ASKING -> activity.getString(R.string.voice_asking)
                else -> ""
            },
        )
    }

    private fun light(name: String, on: Boolean, talking: Boolean) = activity.getString(
        R.string.voice_light, name,
        activity.getString(if (!on) R.string.voice_muted else if (talking) R.string.voice_talking else R.string.voice_quiet),
    )
}

/**
 * The small voice light over the game: who is talking, and in push-to-talk a "hold to talk"
 * pill. Updates itself while it is on screen. Only touchable in push-to-talk, so it never takes
 * a steering touch in open mic.
 */
class VoiceOverlay private constructor(private val activity: MainActivity) {
    private val voice = activity.voice
    private val pill = GradientDrawable().apply { cornerRadius = Ui.dp(activity, 14f).toFloat() }

    /** The light itself. */
    val view = TextView(activity)
    private var touchable = false
    private val tick = object : Runnable {
        override fun run() {
            update()
            view.postDelayed(this, TICK_MS)
        }
    }

    init {
        view.background = pill
        view.textSize = 13f
        view.gravity = Gravity.CENTER
        val h = Ui.dp(activity, 10f)
        view.setPadding(h, Ui.dp(activity, 3f), h, Ui.dp(activity, 3f))
        view.contentDescription = activity.getString(R.string.voice_title)
        view.visibility = View.GONE
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.post(tick)
            }

            override fun onViewDetachedFromWindow(v: View) {
                v.removeCallbacks(tick)
                voice.pushHeld = false
            }
        })
    }

    @SuppressLint("ClickableViewAccessibility") // Removing the listener; holdToTalk calls performClick.
    private fun update() {
        val session = activity.session
        if (!voice.active || session?.online != true) {
            view.visibility = View.GONE
            return
        }
        val micOn = voice.micEnabled && voice.micState == VoiceChat.MicState.LIVE
        val ptt = micOn && voice.pushToTalk
        if (ptt != touchable) {
            touchable = ptt
            if (ptt) {
                holdToTalk(view, voice)
            } else {
                view.setOnTouchListener(null)
                view.isClickable = false
                voice.pushHeld = false
            }
        }
        val peer = session.peerName ?: activity.getString(R.string.voice_peer)
        val words = when {
            voice.talking && voice.peerTalking -> activity.getString(R.string.voice_both_talking, peer)
            voice.talking -> activity.getString(R.string.voice_you_talking)
            voice.peerTalking -> activity.getString(R.string.voice_light, peer, activity.getString(R.string.voice_talking))
            ptt -> activity.getString(R.string.voice_hold)
            else -> ""
        }
        if (words.isEmpty()) {
            view.visibility = View.GONE
            return
        }
        view.visibility = View.VISIBLE
        view.setTextIfNew(words)
        val colour = when {
            voice.talking -> activity.getColor(R.color.verge_green)
            voice.peerTalking -> activity.getColor(R.color.amber)
            else -> activity.getColor(R.color.slate)
        }
        pill.setColor(colour)
        view.setTextColor(if (voice.talking || voice.peerTalking) activity.getColor(R.color.asphalt) else Color.WHITE)
    }

    companion object {
        private const val TICK_MS = 100L

        /** Puts the light at the top middle of [parent] (a game screen's root). */
        fun attach(activity: MainActivity, parent: FrameLayout): VoiceOverlay = VoiceOverlay(activity).also {
            val lp = FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            lp.topMargin = Ui.dp(activity, 4f)
            parent.addView(it.view, lp)
        }
    }
}

private fun TextView.setTextIfNew(value: CharSequence) {
    if (text.toString() != value.toString()) text = value
}
