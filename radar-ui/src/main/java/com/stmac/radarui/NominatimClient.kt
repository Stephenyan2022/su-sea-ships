package com.stmac.radarui

import java.net.URLEncoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

class NominatimClient {
    data class SearchResult(val hits: List<GeoHit>, val message: String?)

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()
    private var nextAt = 0L
    private val reverseCache = LinkedHashMap<String, String>()

    fun search(query: String): SearchResult {
        val text = query.trim()
        if (text.length < 2) return SearchResult(emptyList(), "请至少输入两个字")
        val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=6&accept-language=zh&q=" +
            URLEncoder.encode(text, "UTF-8")
        return try {
            awaitSlot()
            val result = HttpText.get(url, 12_000)
            when (result.code) {
                200 -> {
                    val hits = parseSearch(result.body)
                    SearchResult(hits, if (hits.isEmpty()) "没有找到这个地点" else null)
                }
                429 -> SearchResult(emptyList(), "地名服务繁忙，请稍后再搜，或直接输入经纬度")
                else -> SearchResult(emptyList(), "地名搜索没有成功，请改用经纬度")
            }
        } catch (_: Exception) {
            SearchResult(emptyList(), "地名搜索没有成功，请改用经纬度")
        }
    }

    fun reverse(lat: Double, lon: Double): String? {
        val key = String.format(java.util.Locale.US, "%.3f,%.3f", lat, lon)
        synchronized(reverseCache) {
            reverseCache[key]?.let { return it }
        }
        val url = "https://nominatim.openstreetmap.org/reverse?format=jsonv2&accept-language=zh&lat=" +
            TileMath.formatCoord(lat) + "&lon=" + TileMath.formatCoord(lon)
        return try {
            awaitSlot()
            val result = HttpText.get(url, 12_000)
            if (result.code != 200) return null
            val name = json.parseToJsonElement(result.body).jsonObject.str("display_name") ?: return null
            synchronized(reverseCache) {
                reverseCache[key] = name
                if (reverseCache.size > 40) {
                    val eldest = reverseCache.entries.firstOrNull()?.key
                    if (eldest != null) reverseCache.remove(eldest)
                }
            }
            name
        } catch (_: Exception) {
            null
        }
    }

    private fun parseSearch(body: String): List<GeoHit> {
        val array = json.parseToJsonElement(body).jsonArray
        val hits = ArrayList<GeoHit>()
        for (element in array) {
            val obj = element.jsonObject
            val lat = obj.str("lat")?.toDoubleOrNull() ?: continue
            val lon = obj.str("lon")?.toDoubleOrNull() ?: continue
            val name = obj.str("display_name") ?: continue
            if (!Geo.valid(lat, lon)) continue
            hits.add(GeoHit(shortPlaceLabel(name), lat, lon))
        }
        return hits
    }

    private fun awaitSlot() {
        synchronized(lock) {
            val wait = nextAt - System.currentTimeMillis()
            if (wait > 0) Thread.sleep(wait)
            nextAt = System.currentTimeMillis() + 1_100L
        }
    }
}
