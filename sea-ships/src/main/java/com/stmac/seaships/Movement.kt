package com.stmac.seaships

import com.stmac.radarui.Geo
import java.util.Locale

enum class Move {
    Inbound,
    Outbound,
    Berthed,
    Anchored,
    Underway,
}

data class Classified(val move: Move, val portName: String?)

object Movement {
    private const val BERTH_M = 7_000.0
    private const val APPROACH_M = 30_000.0
    private const val SLOW_KN = 0.6

    fun classify(
        lat: Double,
        lon: Double,
        sog: Double?,
        cog: Double?,
        heading: Double?,
        navStatus: Int?,
        destination: String?,
        ports: List<Port>,
    ): Classified {
        val course = heading ?: cog
        val nearest = ports.minByOrNull { Geo.distanceMeters(lat, lon, it.latitude, it.longitude) }
        val nearD = nearest?.let { Geo.distanceMeters(lat, lon, it.latitude, it.longitude) }
        val slow = sog == null || sog < SLOW_KN
        val moored = navStatus == 5
        val anchored = navStatus == 1
        if (moored || (slow && nearD != null && nearD <= BERTH_M)) {
            val named = if (nearest != null && nearD != null && nearD <= 15_000.0) nearest else null
            return Classified(Move.Berthed, named?.name)
        }
        if (anchored || slow) return Classified(Move.Anchored, null)
        val aimed = ports.mapNotNull { port ->
            val distance = Geo.distanceMeters(lat, lon, port.latitude, port.longitude)
            if (distance > APPROACH_M) return@mapNotNull null
            val bearing = Geo.bearingDegrees(lat, lon, port.latitude, port.longitude)
            val delta = if (course == null) 180.0 else Geo.angleDelta(course, bearing)
            if (delta > 50.0) null else port to distance
        }.minByOrNull { it.second }
        if (aimed != null) return Classified(Move.Inbound, aimed.first.name)
        if (!destination.isNullOrBlank()) {
            val match = ports.firstOrNull { nameHit(destination, it.name) }
            if (match != null) {
                val distance = Geo.distanceMeters(lat, lon, match.latitude, match.longitude)
                val bearing = Geo.bearingDegrees(lat, lon, match.latitude, match.longitude)
                val delta = if (course == null) 0.0 else Geo.angleDelta(course, bearing)
                if (distance < 80_000.0 && delta <= 70.0) return Classified(Move.Inbound, match.name)
            }
        }
        if (nearest != null && nearD != null && nearD <= APPROACH_M && course != null) {
            val bearing = Geo.bearingDegrees(lat, lon, nearest.latitude, nearest.longitude)
            if (Geo.angleDelta(course, bearing) >= 120.0) return Classified(Move.Outbound, nearest.name)
        }
        return Classified(Move.Underway, null)
    }

    fun nameHit(destination: String, port: String): Boolean {
        val dest = normalize(destination)
        val name = normalize(port)
        if (name.length < 4 || dest.length < 3) return false
        return dest.contains(name) || name.contains(dest)
    }

    private fun normalize(value: String): String =
        Regex("[^A-Z0-9\\u4E00-\\u9FFF]+").replace(value.uppercase(Locale.US), "")
}
