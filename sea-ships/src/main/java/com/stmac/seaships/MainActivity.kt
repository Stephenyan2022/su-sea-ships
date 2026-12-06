package com.stmac.seaships

import android.graphics.Color
import android.text.format.DateFormat
import androidx.lifecycle.lifecycleScope
import com.stmac.radarui.Blip
import com.stmac.radarui.BlipKind
import com.stmac.radarui.Fetch
import com.stmac.radarui.Geo
import com.stmac.radarui.Place
import com.stmac.radarui.RadarActivity
import com.stmac.radarui.RadarScene
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : RadarActivity() {
    override val screenTitle = "海上船舶"
    override val legend = "方型货船 · 宽体客船 · 尖头高速 · 圆点其他    绿进 蓝出 白泊 琥珀锚 橙在航"

    private val ships = ShipClient()
    private var ports: PortRepository? = null
    private var job: Job? = null
    private var lastShips: List<Ship> = emptyList()
    private var lastCredit: String = ShipJson.DEFAULT_CREDIT

    override fun onPlaceSelected(place: Place) {
        if (sameFix(place) && job?.isActive == true) return
        if (ports == null) ports = PortRepository(this)
        showEmpty("正在按这个位置查找附近港口和船舶")
        showStatus("正在查找附近港口…", false)
        job?.cancel()
        job = lifecycleScope.launch {
            val repository = ports ?: return@launch
            val selection = withContext(Dispatchers.IO) { repository.resolve(place.latitude, place.longitude) }
            showPortsOnly(place, selection)
            while (isActive) {
                val fetched = withContext(Dispatchers.IO) {
                    ships.fetch(place.latitude, place.longitude, selection.radiusMeters)
                }
                when (fetched) {
                    is Fetch.Ok -> {
                        lastShips = fetched.value.ships
                        lastCredit = fetched.value.attribution
                        bind(place, selection, lastShips, stale = false, note = null, truncated = fetched.value.truncated, at = fetched.atMillis)
                        delay(POLL_MS)
                    }
                    is Fetch.Cooling -> {
                        bind(place, selection, lastShips, stale = true, note = "船舶数据源要求稍等", truncated = false, at = System.currentTimeMillis())
                        delay(fetched.waitMs)
                    }
                    is Fetch.Failed -> {
                        bind(place, selection, lastShips, stale = true, note = "暂时连不上船舶数据，仍显示上次收到的船", truncated = false, at = System.currentTimeMillis())
                        delay(POLL_MS)
                    }
                }
            }
        }
    }

    private fun bind(
        place: Place,
        selection: PortSelection,
        fleet: List<Ship>,
        stale: Boolean,
        note: String?,
        truncated: Boolean,
        at: Long,
    ) {
        val rows = fleet.map { ship ->
            ship to Movement.classify(
                ship.latitude,
                ship.longitude,
                ship.sog,
                ship.cog,
                ship.heading,
                ship.navStatus,
                ship.destination,
                selection.ports,
            )
        }.sortedBy { (ship, _) ->
            Geo.distanceMeters(place.latitude, place.longitude, ship.latitude, ship.longitude)
        }
        val blips = ArrayList<Blip>(selection.ports.size + rows.size)
        selection.ports.forEach { blips.add(portBlip(it)) }
        rows.forEach { (ship, classified) ->
            val heading = (ship.heading ?: ship.cog)?.toFloat()
            blips.add(
                Blip(
                    latitude = ship.latitude,
                    longitude = ship.longitude,
                    heading = heading,
                    kind = Hulls.of(ship.typeCode, ship.typeName),
                    color = moveColor(classified.move),
                    caption = ship.name,
                ),
            )
        }
        showScene(RadarScene(place.latitude, place.longitude, selection.radiusMeters, blips))
        showEmpty(
            when {
                selection.ports.isEmpty() && rows.isEmpty() -> "这个位置附近没有识别到港口，也没有收到船舶"
                rows.isEmpty() -> "港口已经标出。这个范围里现在没有收到船舶"
                else -> null
            },
        )
        val status = "Open Waters · ${rows.size} 艘 · ${selection.ports.size} 座港口 · ${(selection.radiusMeters / 1000.0).toInt()} km · ${DateFormat.format("HH:mm", at)}"
        val notes = listOfNotNull(
            note,
            if (truncated) "返回数量到了上限，图上是其中较近的船" else null,
            if (selection.osmOnline) null else "OpenStreetMap 港口暂时没取到，主要港口来自 Natural Earth",
        ).joinToString(" · ")
        showStatus(if (notes.isBlank()) status else "$status · $notes", stale || notes.isNotBlank())
        showList(portBlock(place, selection) + "\n" + shipBlock(place, rows))
        setCredits(
            lastCredit +
                "\n港口要素 © OpenStreetMap contributors · 主要港口名录 Natural Earth（公有领域）\n地名 Nominatim · © OpenStreetMap contributors",
        )
    }

    private fun showPortsOnly(place: Place, selection: PortSelection) {
        showScene(
            RadarScene(
                place.latitude,
                place.longitude,
                selection.radiusMeters,
                selection.ports.map { portBlip(it) },
            ),
        )
        showList(portBlock(place, selection) + "\n正在接收船舶…")
    }

    private fun portBlip(port: Port) = Blip(
        latitude = port.latitude,
        longitude = port.longitude,
        heading = null,
        kind = BlipKind.Port,
        color = Color.parseColor("#C5E2C0"),
        caption = port.name,
    )

    private fun portBlock(place: Place, selection: PortSelection): String {
        if (selection.ports.isEmpty()) return "附近没有识别到港口。\n"
        val lines = selection.ports.take(12).joinToString("\n") { port ->
            val meters = Geo.distanceMeters(place.latitude, place.longitude, port.latitude, port.longitude)
            "港口  ${port.name}  ${Geo.formatDistance(meters)}"
        }
        return "附近港口\n$lines\n"
    }

    private fun shipBlock(place: Place, rows: List<Pair<Ship, Classified>>): String {
        if (rows.isEmpty()) return "船舶\n附近暂时没有船舶。"
        val shown = rows.take(80)
        val lines = shown.joinToString("\n") { (ship, classified) ->
            val meters = Geo.distanceMeters(place.latitude, place.longitude, ship.latitude, ship.longitude)
            val where = classified.portName?.let { " ${it}" }.orEmpty()
            val speed = ship.sog?.let { String.format(Locale.US, "%.1f kn", it) } ?: "航速未知"
            val dest = ship.destination?.takeIf { it.isNotBlank() }?.let { "  目的地 $it" }.orEmpty()
            "${ship.name}  ${moveLabel(classified.move)}$where  ${Geo.formatDistance(meters)}  $speed$dest"
        }
        val extra = rows.size - shown.size
        val more = if (extra > 0) "\n还有 $extra 艘较远的没有列在这里。" else ""
        return "船舶\n$lines$more"
    }

    private fun moveLabel(move: Move) = when (move) {
        Move.Inbound -> "进港"
        Move.Outbound -> "出港"
        Move.Berthed -> "停泊"
        Move.Anchored -> "锚泊"
        Move.Underway -> "在航"
    }

    private fun moveColor(move: Move) = Color.parseColor(
        when (move) {
            Move.Inbound -> "#7CFF6B"
            Move.Outbound -> "#3EC6FF"
            Move.Berthed -> "#F4F1E4"
            Move.Anchored -> "#FFC14D"
            Move.Underway -> "#FF7A59"
        },
    )

    companion object {
        private const val POLL_MS = 60_000L
    }
}
