package com.stmac.radarui

import java.util.Locale
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log
import kotlin.math.roundToInt
import kotlin.math.tan

data class TileId(val z: Int, val x: Int, val y: Int) {
    fun key(): String = "$z/$x/$y"
    fun url(): String = "https://tile.openstreetmap.org/$z/$x/$y.png"
}

object TileMath {
    private const val MAX_TILES = 20

    fun chooseZoom(lat: Double, rangeMeters: Double, radiusPx: Float): Int {
        if (radiusPx < 48f || rangeMeters <= 1.0) return 4
        val metersPerPixel = rangeMeters / radiusPx
        val world = 156543.03392 * cos(Math.toRadians(lat)).coerceAtLeast(0.15)
        val zoom = (log(world / metersPerPixel, 2.0)).roundToInt()
        return zoom.coerceIn(3, 10)
    }

    fun cover(lat: Double, lon: Double, rangeMeters: Double, radiusPx: Float): List<TileId> {
        var zoom = chooseZoom(lat, rangeMeters, radiusPx)
        while (zoom >= 3) {
            val tiles = tilesCovering(lat, lon, rangeMeters, zoom)
            if (tiles.size <= MAX_TILES) return tiles
            zoom--
        }
        return tilesCovering(lat, lon, rangeMeters, 3).take(MAX_TILES)
    }

    fun globalX(lon: Double, z: Int): Double = ((180.0 + lon) / 360.0) * (1 shl z) * 256.0

    fun globalY(lat: Double, z: Int): Double {
        val clamped = Math.toRadians(lat.coerceIn(-85.05112878, 85.05112878))
        val merc = ln(tan(clamped) + 1.0 / cos(clamped)) / Math.PI
        return ((1.0 - merc) / 2.0) * (1 shl z) * 256.0
    }

    fun metersPerPixel(lat: Double, z: Int): Double =
        (156543.03392 * cos(Math.toRadians(lat)).coerceAtLeast(0.01)) / (1 shl z)

    fun tilesCovering(lat: Double, lon: Double, rangeMeters: Double, z: Int): List<TileId> {
        val padded = rangeMeters * 1.08
        val dLat = padded / 111_320.0
        val dLon = padded / (111_320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.2))
        val north = (lat + dLat).coerceIn(-85.0, 85.0)
        val south = (lat - dLat).coerceIn(-85.0, 85.0)
        val n = 1 shl z
        val y0 = yIndex(north, z)
        val y1 = yIndex(south, z)
        val xs = xSpan(lon - dLon, lon + dLon, z)
        val out = ArrayList<TileId>(xs.size * ((y1 - y0) + 1))
        for (x in xs) {
            if (y0 <= y1) {
                for (y in y0..y1) {
                    out.add(TileId(z, floorMod(x, n), y.coerceIn(0, n - 1)))
                    if (out.size > 40) return out.distinct()
                }
            }
        }
        return out.distinct()
    }

    fun formatCoord(value: Double): String = String.format(Locale.US, "%.5f", value)

    private fun floorMod(value: Int, n: Int): Int {
        val m = value % n
        return if (m < 0) m + n else m
    }

    private fun yIndex(lat: Double, z: Int): Int {
        val max = (1 shl z) - 1
        return floor(globalY(lat, z) / 256.0).toInt().coerceIn(0, max)
    }

    private fun xSpan(west: Double, east: Double, z: Int): List<Int> {
        val n = 1 shl z
        val start = floor(globalX(west, z) / 256.0).toInt()
        val end = floor(globalX(east, z) / 256.0).toInt()
        if (end - start > n) return (0 until n).toList()
        return if (end >= start) (start..end).toList() else (start until (end + n - start) + start + 1).toList()
    }
}
