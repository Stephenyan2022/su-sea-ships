package com.stmac.radarui

import java.util.Locale
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class LatLonBox(
    val minLat: Double,
    val minLon: Double,
    val maxLat: Double,
    val maxLon: Double,
)

object Geo {
    private const val EARTH_M = 6_371_000.0

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = Math.toRadians(lat2 - lat1)
        val dl = Math.toRadians(lon2 - lon1)
        val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return asin(sqrt(h.coerceIn(0.0, 1.0))) * (EARTH_M * 2)
    }

    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dl = Math.toRadians(lon2 - lon1)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    fun angleDelta(a: Double, b: Double): Double {
        val raw = abs(a - b) % 360.0
        return if (raw > 180.0) 360.0 - raw else raw
    }

    fun bbox(lat: Double, lon: Double, radiusMeters: Double): LatLonBox {
        val dLat = radiusMeters / 111_320.0
        val dLon = radiusMeters / (111_320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.2))
        return LatLonBox(
            minLat = (lat - dLat).coerceIn(-85.0, 85.0),
            minLon = lon - dLon,
            maxLat = (lat + dLat).coerceIn(-85.0, 85.0),
            maxLon = lon + dLon,
        )
    }

    fun bboxAreaDeg(lat: Double, radiusMeters: Double): Double {
        val box = bbox(lat, 0.0, radiusMeters)
        return (box.maxLat - box.minLat) * (box.maxLon - box.minLon)
    }

    fun valid(lat: Double, lon: Double): Boolean {
        if (!lat.isFinite() || !lon.isFinite()) return false
        return lat in -90.0..90.0 && lon in -180.0..180.0
    }

    fun formatLat(lat: Double): String {
        val hemi = if (lat >= 0.0) "N" else "S"
        return String.format(Locale.US, "%.4f°%s", abs(lat), hemi)
    }

    fun formatLon(lon: Double): String {
        val hemi = if (lon >= 0.0) "E" else "W"
        return String.format(Locale.US, "%.4f°%s", abs(lon), hemi)
    }

    fun formatPair(lat: Double, lon: Double): String = formatLat(lat) + "  " + formatLon(lon)

    fun formatDistance(meters: Double): String {
        if (meters < 1000.0) return "${meters.toInt()} m"
        return String.format(Locale.US, "%.1f km", meters / 1000.0)
    }
}
