package com.pacenote.core.support

import com.pacenote.core.track.HazardType
import com.pacenote.core.track.NoteKind
import com.pacenote.core.track.Track
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/** Plots a stage from above so a layout can be eyeballed without a device. */
object StagePreview {
    fun write(track: Track, file: File, size: Int = 1400) {
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var s = 0f
        while (s <= track.length) {
            minX = minOf(minX, track.centerX(s)); maxX = maxOf(maxX, track.centerX(s))
            minY = minOf(minY, track.centerY(s)); maxY = maxOf(maxY, track.centerY(s))
            s += 2f
        }
        val pad = 60f
        val scale = (size - 2 * pad) / maxOf(maxX - minX, maxY - minY)
        fun px(x: Float) = (pad + (x - minX) * scale).toInt()
        fun py(y: Float) = (size - pad - (y - minY) * scale).toInt()

        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color(0x12161B); g.fillRect(0, 0, size, size)

        g.stroke = BasicStroke(2f * track.baseHalfWidth * scale, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.color = Color(0x3A424C)
        s = 0f
        while (s < track.length) {
            g.drawLine(px(track.centerX(s)), py(track.centerY(s)), px(track.centerX(s + 2f)), py(track.centerY(s + 2f)))
            s += 2f
        }
        g.stroke = BasicStroke(1f)
        g.font = Font(Font.SANS_SERIF, Font.PLAIN, 13)
        for (h in track.hazards) {
            g.color = when (h.type) {
                HazardType.WATER -> Color(0x4D7EA8)
                HazardType.ROADBLOCK -> Color(0xD8432F)
                else -> Color(0xF2A900)
            }
            val x = px(track.worldX(h.s, h.lat)); val y = py(track.worldY(h.s, h.lat))
            g.fillOval(x - 4, y - 4, 8, 8)
        }
        g.color = Color(0xF2E9D8)
        for (n in track.notes) {
            if (n.kind == NoteKind.ROCK || n.kind == NoteKind.WATER) continue
            g.drawString("${n.s.toInt()} ${n.text}", px(track.worldX(n.s, 14f)), py(track.worldY(n.s, 14f)))
        }
        g.dispose()
        file.parentFile.mkdirs()
        ImageIO.write(img, "png", file)
    }
}
