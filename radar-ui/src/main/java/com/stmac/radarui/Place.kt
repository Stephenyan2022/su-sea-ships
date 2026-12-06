package com.stmac.radarui

data class Place(
    val latitude: Double,
    val longitude: Double,
    val label: String,
    val source: String,
) {
    fun valid(): Boolean = Geo.valid(latitude, longitude)
}

data class GeoHit(
    val label: String,
    val latitude: Double,
    val longitude: Double,
)

fun shortPlaceLabel(display: String): String {
    val parts = display.split(",").map { it.trim() }.filter { it.isNotEmpty() }.take(2)
    val joined = parts.joinToString(" · ")
    return if (joined.length > 42) joined.take(42) + "…" else joined
}
