package com.stmac.radarui

import android.content.Context

class PlaceStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("observation_place", Context.MODE_PRIVATE)

    fun load(): Place? {
        if (!prefs.getBoolean("set", false)) return null
        val place = Place(
            latitude = Double.fromBits(prefs.getLong("lat", 0L)),
            longitude = Double.fromBits(prefs.getLong("lon", 0L)),
            label = prefs.getString("label", "").orEmpty(),
            source = prefs.getString("source", "").orEmpty(),
        )
        return place.takeIf { it.valid() }
    }

    fun save(place: Place) {
        if (!place.valid()) return
        prefs.edit()
            .putBoolean("set", true)
            .putLong("lat", place.latitude.toRawBits())
            .putLong("lon", place.longitude.toRawBits())
            .putString("label", place.label)
            .putString("source", place.source)
            .apply()
    }
}
