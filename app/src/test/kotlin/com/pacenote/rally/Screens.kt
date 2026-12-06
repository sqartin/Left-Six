package com.pacenote.rally

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import java.io.File

/** Saves what a view draws, so a person can look at the screens without a device. */
object Screens {
    private val dir = File(System.getProperty("screens.dir") ?: "build/screens").apply { mkdirs() }

    fun size(view: View, width: Int, height: Int) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, width, height)
    }

    fun save(view: View, name: String): Bitmap {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }
}
