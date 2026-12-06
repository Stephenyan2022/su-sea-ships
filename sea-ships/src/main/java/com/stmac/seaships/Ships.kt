package com.stmac.seaships

import com.stmac.radarui.BlipKind
import com.stmac.radarui.Fetch
import com.stmac.radarui.Geo
import com.stmac.radarui.HttpText
import com.stmac.radarui.LatLonBox
import com.stmac.radarui.RetryAfter
import com.stmac.radarui.arr
import com.stmac.radarui.bool
import com.stmac.radarui.dbl
import com.stmac.radarui.obj
import com.stmac.radarui.str
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

data class Ship(
    val name: String,
    val mmsi: Long?,
    val latitude: Double,
    val longitude: Double,
    val sog: Double?,
    val cog: Double?,
    val heading: Double?,
    val navStatus: Int?,
    val typeCode: Int?,
    val typeName: String?,
    val destination: String?,
)

data class ShipSnapshot(
    val ships: List<Ship>,
    val attribution: String,
    val truncated: Boolean,
)

object Hulls {
    fun of(typeCode: Int?, typeName: String?): BlipKind {
        val byCode = when (typeCode) {
            in 40..49 -> BlipKind.Fast
            in 60..69 -> BlipKind.Passenger
            in 70..89 -> BlipKind.Cargo
            else -> null
        }
        if (byCode != null) return byCode
        val name = typeName?.lowercase(Locale.US).orEmpty()
        return when {
            name.contains("passenger") -> BlipKind.Passenger
            name.contains("high speed") || name == "hsc" -> BlipKind.Fast
            name.contains("cargo") || name.contains("tanker") -> BlipKind.Cargo
            else -> BlipKind.Generic
        }
    }
}

object ShipJson {
    const val DEFAULT_CREDIT = "Open Waters AIS (https://openwaters.io/ais/)"
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(body: String): ShipSnapshot {
        val root = json.parseToJsonElement(body).jsonObject
        val data = unwrap(root) ?: return ShipSnapshot(emptyList(), DEFAULT_CREDIT, false)
        val credit = creditOf(data.obj("attribution"))
        val truncated = data.bool("truncated") == true
        val vessels = data.arr("vessels")?.mapNotNull { vessel(it.jsonObject) }
        if (vessels != null && (vessels.isNotEmpty() || data["vessels"] != null)) {
            return ShipSnapshot(vessels, credit, truncated || vessels.size >= 200)
        }
        val features = data.arr("features")?.mapNotNull { feature(it.jsonObject) }.orEmpty()
        return ShipSnapshot(features, credit, truncated || features.size >= 500)
    }

    private fun unwrap(root: JsonObject): JsonObject? {
        val result = root.obj("result") ?: return root
        result.obj("structuredContent")?.let { return it }
        val content = result.arr("content") ?: return null
        val text = content.firstOrNull()?.jsonObject?.str("text") ?: return null
        return json.parseToJsonElement(text).jsonObject
    }

    private fun vessel(obj: JsonObject): Ship? {
        if (!keep(obj.str("kind"))) return null
        val lat = obj.dbl("lat") ?: return null
        val lon = obj.dbl("lon") ?: return null
        return ship(obj, lat, lon)
    }

    private fun feature(obj: JsonObject): Ship? {
        val props = obj.obj("properties") ?: return null
        if (!keep(props.str("kind"))) return null
        val coords = obj.obj("geometry")?.arr("coordinates") ?: return null
        val lon = (coords.getOrNull(0) as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: return null
        val lat = (coords.getOrNull(1) as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: return null
        return ship(props, lat, lon)
    }

    private fun ship(obj: JsonObject, lat: Double, lon: Double): Ship? {
        if (!Geo.valid(lat, lon)) return null
        val name = obj.str("name") ?: obj.str("mmsi")?.let { "MMSI $it" } ?: "未命名"
        val heading = obj.dbl("heading")?.takeIf { it in 0.0..359.9 }
        return Ship(
            name = name,
            mmsi = obj.dbl("mmsi")?.toLong(),
            latitude = lat,
            longitude = lon,
            sog = obj.dbl("sog"),
            cog = obj.dbl("cog"),
            heading = heading,
            navStatus = obj.dbl("nav_status")?.toInt(),
            typeCode = obj.dbl("type")?.toInt(),
            typeName = obj.str("type_name"),
            destination = obj.str("destination"),
        )
    }

    private fun keep(kind: String?): Boolean = kind.isNullOrBlank() || kind == "vessel"

    private fun creditOf(attr: JsonObject?): String {
        if (attr == null) return DEFAULT_CREDIT
        val lines = attr.values.mapNotNull { element ->
            val text = (element as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            if (text.contains("ed25519") || text.startsWith("station:")) null else text
        }.distinct()
        return lines.joinToString(" · ").ifBlank { DEFAULT_CREDIT }
    }
}

class ShipClient {
    fun fetch(lat: Double, lon: Double, radiusMeters: Double): Fetch<ShipSnapshot> {
        return if (radiusMeters <= 93_600.0) {
            nearest(lat, lon, (radiusMeters / 1852.0).coerceIn(1.0, 50.0))
        } else {
            bbox(lat, lon, radiusMeters)
        }
    }

    private fun nearest(lat: Double, lon: Double, radiusNm: Double): Fetch<ShipSnapshot> {
        val la = String.format(Locale.US, "%.5f", lat)
        val lo = String.format(Locale.US, "%.5f", lon)
        val radius = String.format(Locale.US, "%.1f", radiusNm)
        val body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"find_vessels_near\",\"arguments\":{\"lat\":$la,\"lon\":$lo,\"radius_nm\":$radius,\"limit\":200}}}"
        return call("https://ais.openwaters.io/mcp", body, "application/json")
    }

    private fun bbox(lat: Double, lon: Double, radiusMeters: Double): Fetch<ShipSnapshot> {
        var radius = radiusMeters
        while (Geo.bboxAreaDeg(lat, radius) > 80.0 && radius > 60_000.0) radius *= 0.85
        val box: LatLonBox = Geo.bbox(lat, lon, radius)
        val query = listOf(box.minLat, box.minLon, box.maxLat, box.maxLon).joinToString(",") {
            String.format(Locale.US, "%.4f", it)
        }
        return try {
            val result = HttpText.get("https://ais.openwaters.io/v1/vessels?bbox=$query", 30_000)
            classify(result.code, result.body, result.retryAfter)
        } catch (error: Exception) {
            Fetch.Failed(error.message ?: "ais")
        }
    }

    private fun call(url: String, body: String, contentType: String): Fetch<ShipSnapshot> {
        return try {
            val result = HttpText.post(url, body, contentType, 30_000)
            classify(result.code, result.body, result.retryAfter)
        } catch (error: Exception) {
            Fetch.Failed(error.message ?: "ais")
        }
    }

    private fun classify(code: Int, body: String, retryAfter: String?): Fetch<ShipSnapshot> {
        return when (code) {
            200 -> Fetch.Ok(ShipJson.parse(body), "Open Waters", System.currentTimeMillis())
            429 -> Fetch.Cooling(RetryAfter.millis(retryAfter))
            else -> Fetch.Failed("ais $code")
        }
    }
}
