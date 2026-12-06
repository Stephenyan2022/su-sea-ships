package com.stmac.seaships

import android.content.Context
import com.stmac.radarui.Geo
import com.stmac.radarui.HttpText
import com.stmac.radarui.arr
import com.stmac.radarui.dbl
import com.stmac.radarui.obj
import com.stmac.radarui.str
import java.net.URLEncoder
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

data class Port(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val rank: Int,
    val source: String,
)

data class PortSelection(
    val radiusMeters: Double,
    val ports: List<Port>,
    val majorCount: Int,
    val osmOnline: Boolean,
)

object PortLogic {
    const val NEAR_M = 92_600.0
    const val MID_M = 170_000.0
    const val FAR_M = 250_000.0
    val stepsMeters = listOf(NEAR_M, MID_M, FAR_M)

    fun select(lat: Double, lon: Double, world: List<Port>, osm: List<Port>): PortSelection {
        for (radius in stepsMeters) {
            val picked = within(lat, lon, radius, world, osm, osm.isNotEmpty())
            if (picked.majorCount >= 2 || radius == FAR_M) return picked
        }
        return within(lat, lon, FAR_M, world, osm, osm.isNotEmpty())
    }

    fun within(
        lat: Double,
        lon: Double,
        radiusMeters: Double,
        world: List<Port>,
        osm: List<Port>,
        osmOnline: Boolean,
    ): PortSelection {
        val pool = (world + osm).filter {
            Geo.distanceMeters(lat, lon, it.latitude, it.longitude) <= radiusMeters
        }
        val clustered = cluster(pool).sortedBy {
            Geo.distanceMeters(lat, lon, it.latitude, it.longitude)
        }
        val majors = clustered.count { it.rank >= 2 }
        return PortSelection(radiusMeters, clustered.take(24), majors, osmOnline)
    }

    fun cluster(ports: List<Port>): List<Port> {
        val sorted = ports.sortedWith(
            compareByDescending<Port> { it.rank }
                .thenBy { if (it.source == "osm") 0 else 1 }
                .thenBy { it.name.length },
        )
        val kept = ArrayList<Port>()
        for (port in sorted) {
            val near = kept.any {
                Geo.distanceMeters(it.latitude, it.longitude, port.latitude, port.longitude) < 6_000.0
            }
            if (!near) kept.add(port)
        }
        return kept
    }
}

object WorldPorts {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(body: String): List<Port> {
        val array = json.parseToJsonElement(body).jsonArray
        val ports = ArrayList<Port>()
        for (element in array) {
            val obj = element.jsonObject
            val name = obj.str("n") ?: continue
            val lat = obj.dbl("la") ?: continue
            val lon = obj.dbl("lo") ?: continue
            if (!Geo.valid(lat, lon)) continue
            ports.add(Port(name, lat, lon, rank = 2, source = "world"))
        }
        return ports
    }
}

object OsmPorts {
    private val json = Json { ignoreUnknownKeys = true }
    private val mirrors = listOf(
        "https://overpass.openstreetmap.fr/api/interpreter",
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
    )

    fun query(lat: Double, lon: Double, radiusMeters: Double): String {
        val radius = radiusMeters.toInt()
        val la = String.format(Locale.US, "%.5f", lat)
        val lo = String.format(Locale.US, "%.5f", lon)
        return """
            [out:json][timeout:25];
            (
              node["industrial"="port"](around:$radius,$la,$lo);
              way["industrial"="port"](around:$radius,$la,$lo);
              node["harbour"](around:$radius,$la,$lo);
              way["harbour"](around:$radius,$la,$lo);
              way["landuse"="harbour"](around:$radius,$la,$lo);
            );
            out center tags 80;
        """.trimIndent()
    }

    fun fetch(lat: Double, lon: Double, radiusMeters: Double): List<Port>? {
        val body = "data=" + URLEncoder.encode(query(lat, lon, radiusMeters), "UTF-8")
        for (mirror in mirrors) {
            try {
                val result = HttpText.post(mirror, body, "application/x-www-form-urlencoded; charset=UTF-8", 35_000)
                if (result.code == 200 && result.body.trimStart().startsWith("{")) {
                    try {
                        return parse(result.body)
                    } catch (_: Exception) {
                    }
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    fun parse(body: String): List<Port> {
        val elements = json.parseToJsonElement(body).jsonObject["elements"]?.jsonArray ?: return emptyList()
        val ports = ArrayList<Port>()
        for (element in elements) {
            val obj = element.jsonObject
            val tags = obj.obj("tags") ?: continue
            val name = tags.str("name:zh") ?: tags.str("name") ?: tags.str("name:en") ?: continue
            val lat = obj.dbl("lat") ?: obj.obj("center")?.dbl("lat") ?: continue
            val lon = obj.dbl("lon") ?: obj.obj("center")?.dbl("lon") ?: continue
            if (!Geo.valid(lat, lon)) continue
            val rank = if (tags.str("industrial") == "port" || tags.str("landuse") == "harbour") 2 else 1
            ports.add(Port(name, lat, lon, rank, "osm"))
        }
        return ports
    }
}

class PortRepository(context: Context) {
    private val world: List<Port> by lazy {
        context.assets.open("world-ports.json").bufferedReader().use { reader ->
            WorldPorts.parse(reader.readText())
        }
    }
    private val cacheFile = java.io.File(context.filesDir, "nearby-ports.json")
    private val json = Json { ignoreUnknownKeys = true }

    fun resolve(lat: Double, lon: Double): PortSelection {
        val cachedNear = readCache(lat, lon, PortLogic.NEAR_M)
        val near = cachedNear ?: OsmPorts.fetch(lat, lon, PortLogic.NEAR_M)
        val first = PortLogic.select(lat, lon, world, near.orEmpty())
        if (near != null) writeCache(lat, lon, PortLogic.NEAR_M, near)
        if (first.radiusMeters <= 92_601.0 && (near != null || first.majorCount >= 2)) {
            return first.copy(osmOnline = near != null)
        }
        val radius = first.radiusMeters
        val cachedWide = readCache(lat, lon, radius)
        val wide = cachedWide ?: OsmPorts.fetch(lat, lon, radius) ?: near
        if (wide != null && cachedWide == null) writeCache(lat, lon, radius, wide)
        return PortLogic.within(lat, lon, radius, world, wide.orEmpty(), wide != null)
    }

    private fun readCache(lat: Double, lon: Double, radius: Double): List<Port>? {
        val file = cacheFile.takeIf { it.exists() } ?: return null
        return try {
            val obj = json.parseToJsonElement(file.readText()).jsonObject
            val cachedLat = obj.dbl("lat") ?: return null
            val cachedLon = obj.dbl("lon") ?: return null
            val cachedRadius = obj.dbl("radius") ?: return null
            val at = obj.dbl("at") ?: return null
            val fresh = System.currentTimeMillis() - at < 86_400_000.0
            val close = Geo.distanceMeters(cachedLat, cachedLon, lat, lon) < 8_000.0
            if (!fresh || !close || cachedRadius + 500 < radius) return null
            val array = obj["ports"]?.jsonArray ?: return null
            array.mapNotNull { element ->
                val port = element.jsonObject
                val name = port.str("n") ?: return@mapNotNull null
                val la = port.dbl("la") ?: return@mapNotNull null
                val lo = port.dbl("lo") ?: return@mapNotNull null
                val rank = port.dbl("rank")?.toInt() ?: 1
                Port(name, la, lo, rank, "osm")
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun writeCache(lat: Double, lon: Double, radius: Double, ports: List<Port>) {
        val body = buildJsonObject {
            put("lat", lat)
            put("lon", lon)
            put("radius", radius)
            put("at", System.currentTimeMillis().toDouble())
            put(
                "ports",
                buildJsonArray {
                    for (port in ports) {
                        add(
                            buildJsonObject {
                                put("n", port.name)
                                put("la", port.latitude)
                                put("lo", port.longitude)
                                put("rank", port.rank)
                            },
                        )
                    }
                },
            )
        }
        cacheFile.writeText(body.toString())
    }
}
