package com.pacenote.render

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The open country: a regular grid of [CELL]-metre squares draped over [Terrain.gridHeight], cut
 * into [TILE]-metre tiles so only the ones near the car are drawn. Vertices are shared and carry
 * no normal; the shader flat-shades them. Tiles further than [reach] metres from any road are
 * never built, because the driver can never see that far.
 */
class TerrainMesher(private val terrain: Terrain, private val reach: Float) {
    private val track = terrain.track

    fun build(): List<MeshData> {
        val x0 = Math.floorDiv((terrain.minX - reach).toInt(), TILE) * TILE
        val y0 = Math.floorDiv((terrain.minY - reach).toInt(), TILE) * TILE
        val nx = ((terrain.maxX + reach - x0) / TILE).toInt() + 1
        val ny = ((terrain.maxY + reach - y0) / TILE).toInt() + 1
        // Which tiles have road close enough to matter.
        val wanted = BooleanArray(nx * ny)
        var i = 0
        while (i < terrain.samples) {
            val px = terrain.sx[i]; val py = terrain.sy[i]
            val tx0 = max(0, ((px - reach - x0) / TILE).toInt()); val tx1 = min(nx - 1, ((px + reach - x0) / TILE).toInt())
            val ty0 = max(0, ((py - reach - y0) / TILE).toInt()); val ty1 = min(ny - 1, ((py + reach - y0) / TILE).toInt())
            for (ty in ty0..ty1) for (tx in tx0..tx1) {
                if (wanted[ty * nx + tx]) continue
                val bx = x0 + tx * TILE; val by = y0 + ty * TILE
                val dx = max(max(bx - px, px - (bx + TILE)), 0f)
                val dy = max(max(by - py, py - (by + TILE)), 0f)
                if (dx * dx + dy * dy < reach * reach) wanted[ty * nx + tx] = true
            }
            i += 4
        }
        val tiles = ArrayList<MeshData>()
        for (ty in 0 until ny) for (tx in 0 until nx) {
            if (wanted[ty * nx + tx]) buildTile(x0 + tx * TILE, y0 + ty * TILE)?.let { tiles += it }
        }
        return tiles
    }

    private val n = TILE / CELL + 1
    private val under = BooleanArray(n * n)

    private fun buildTile(x0: Int, y0: Int): MeshData? {
        val verts = ByteBuffer.allocateDirect(n * n * MeshData.STRIDE).order(ByteOrder.nativeOrder())
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (gy in 0 until n) for (gx in 0 until n) {
            val x = (x0 + gx * CELL).toFloat(); val y = (y0 + gy * CELL).toFloat()
            val z = terrain.gridHeight(x, y)
            under[gy * n + gx] = terrain.lastUnderRibbon
            val c = terrain.groundColor(x, y, z, terrain.lastRoadZ, track.sceneryAt(terrain.lastS))
            minZ = min(minZ, z); maxZ = max(maxZ, z)
            verts.putFloat(x).putFloat(y).putFloat(z)
            // The sea, on the coast: flat open ground at sea level is drawn as water.
            verts.put(0).put(0).put(0).put((if (terrain.isSea(z)) Material.WATER else Material.PLAIN).toByte())
            verts.put((c shr 16).toByte()).put((c shr 8).toByte()).put(c.toByte()).put(255.toByte())
        }
        verts.position(0)
        val idx = ByteBuffer.allocateDirect((n - 1) * (n - 1) * 6 * 2).order(ByteOrder.nativeOrder())
        var count = 0
        for (gy in 0 until n - 1) for (gx in 0 until n - 1) {
            val a = gy * n + gx; val b = a + 1; val c = a + n; val d = c + 1
            // Nothing to draw where the road ribbon covers the whole square.
            if (under[a] && under[b] && under[c] && under[d]) continue
            // Alternate the diagonal so the facets do not all lean the same way.
            if ((gx + gy) % 2 == 0) {
                idx.putShort(a.toShort()).putShort(b.toShort()).putShort(d.toShort())
                idx.putShort(a.toShort()).putShort(d.toShort()).putShort(c.toShort())
            } else {
                idx.putShort(a.toShort()).putShort(b.toShort()).putShort(c.toShort())
                idx.putShort(b.toShort()).putShort(d.toShort()).putShort(c.toShort())
            }
            count += 6
        }
        if (count == 0) return null
        idx.position(0)
        val half = TILE / 2f
        val hz = (maxZ - minZ) / 2f
        return MeshData(verts, n * n, idx, count, x0 + half, y0 + half, (minZ + maxZ) / 2f, sqrt(2f * half * half + hz * hz))
    }

    companion object {
        const val TILE = 128
        const val CELL = 4
    }
}
