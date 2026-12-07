package com.pacenote.rally

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h360dp-land-xxhdpi")
class DebugTreeTest {
    private fun dump(v: View, depth: Int, out: StringBuilder) {
        val at = IntArray(2); v.getLocationInWindow(at)
        out.append("  ".repeat(depth)).append(v.javaClass.simpleName).append(" ").append((v as? android.widget.TextView)?.text?.take(20) ?: "")
            .append(" @").append(at[0]/3).append(",").append(at[1]/3).append(" ").append(v.width/3).append("x").append(v.height/3).append("\n")
        if (v is ViewGroup && depth < 9) for (i in 0 until v.childCount) dump(v.getChildAt(i), depth + 1, out)
    }
    @Test fun tree() {
        ShadowChoreographer.setPaused(true)
        MainActivity.worldFactory = null; MainActivity.soundFactory = null; MainActivity.transitions = false
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        a.showSolo()
        shadowOf(Looper.getMainLooper()).idle()
        Screens.size(a.root, 2400, 1080)
        val sb = StringBuilder(); dump(a.root, 0, sb)
        java.io.File("/tmp/claude-0/s/620681595775/scratchpad/tree.txt").writeText(sb.toString())
    }
}
