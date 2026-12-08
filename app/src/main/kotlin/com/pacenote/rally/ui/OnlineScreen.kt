package com.pacenote.rally.ui

import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.pacenote.online.RoomCode
import com.pacenote.rally.MainActivity
import com.pacenote.rally.R
import com.pacenote.rally.ui.Ui.add

/**
 * Make a room or join one. Two phones, anywhere: nothing to set up. Making a room gives a code;
 * the other phone types it (or pastes the message it came in) and joins. The two ways in sit
 * side by side along the bottom; the name both of them use sits above.
 */
class OnlineScreen(activity: MainActivity, message: String? = null) : Screen(activity, FrameLayout(activity)) {
    private val frame = Ui.Scaffold(activity, activity.getString(R.string.online_title), { activity.showMenu() })
    override val banner = com.pacenote.rally.ads.BannerSlot(activity, activity.ads)
    private val name: EditText
    private val code: EditText
    private val status: TextView

    init {
        val c = activity
        val p = activity.prefs
        (view as FrameLayout).addView(frame.root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.reserveBanner(banner)

        val top = Ui.column(c)
        top.add(Ui.shadowed(Ui.text(c, R.style.Text_Body, c.getString(R.string.online_blurb))).apply {
            setTextColor(c.getColor(R.color.headlamp))
            alpha = 0.88f
            maxWidth = Ui.dp(c, 400f)
        }, wide = false)
        // Why the last try did not work, and what to do about it.
        status = Ui.text(c, R.style.Text_Status, message ?: "").apply {
            setTextColor(c.getColor(R.color.headlamp))
            maxWidth = Ui.dp(c, 420f)
            setPadding(Ui.dp(c, 12f), Ui.dp(c, 8f), Ui.dp(c, 12f), Ui.dp(c, 8f))
            background = GradientDrawable().apply {
                setColor(0xD9241C12.toInt())
                setStroke(Ui.dp(c, 1f), 0x66F5A800)
            }
            visibility = if (message.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
        top.add(status, top = 10f, wide = false)
        name = Ui.field(c, R.string.field_name, p.name, 16)
        val you = Ui.column(c)
        you.add(Ui.label(c, c.getString(R.string.label_name)))
        you.add(name, top = 4f)
        // The name sits apart, top right: both ways in use it.
        val head = Ui.row(c).apply { gravity = Gravity.TOP }
        head.add(top, weight = 1f)
        head.addView(you, LinearLayout.LayoutParams(Ui.dp(c, 220f), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = Ui.dp(c, 20f) })
        frame.body.addView(head, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
            marginStart = Ui.dp(c, 62f)
        })

        // A code alone is typed in capitals; a whole pasted message fits too.
        code = Ui.field(c, R.string.field_code, "", 200).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }

        val make = way(R.string.online_make_title, R.string.online_make_about)
        make.add(Ui.button(c, true, R.string.online_create) { go(null) }, top = 10f, wide = false)
        val join = way(R.string.online_join_title, R.string.online_join_about)
        val row = Ui.row(c)
        row.add(code, weight = 1f)
        row.addView(Ui.button(c, false, R.string.online_join) { go(code.text.toString()) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(c, 48f)).apply {
            marginStart = Ui.dp(c, 8f)
        })
        join.add(row, top = 10f)

        val ways = Ui.row(c).apply { gravity = Gravity.BOTTOM }
        ways.add(make, weight = 1f)
        ways.addView(View(c).apply { setBackgroundColor(c.getColor(R.color.hairline)) }, LinearLayout.LayoutParams(Ui.dp(c, 1f), Ui.dp(c, 96f)).apply {
            marginStart = Ui.dp(c, 24f)
            marginEnd = Ui.dp(c, 24f)
        })
        ways.add(join, weight = 1.2f)
        frame.body.addView(ways, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    }

    /** One way in: what it is called and what happens. */
    private fun way(title: Int, about: Int): LinearLayout = Ui.column(activity).apply {
        add(Ui.shadowed(Ui.text(activity, R.style.Text_Heading, activity.getString(title))).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        }, wide = false)
        add(Ui.shadowed(Ui.text(activity, R.style.Text_Body, activity.getString(about))).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(0xFFB4BCC6.toInt())
        }, top = 2f)
    }

    override fun setInsets(left: Int, top: Int, right: Int, bottom: Int) = frame.inset(left, top, right, bottom)

    private fun go(roomText: String?) {
        activity.prefs.name = name.text.toString()
        if (roomText == null) {
            activity.goOnline(null)
            return
        }
        val roomCode = RoomCode.parse(roomText)
        if (roomCode == null) {
            status.setText(R.string.online_need_code)
            status.visibility = View.VISIBLE
        } else {
            activity.goOnline(roomCode)
        }
    }
}
