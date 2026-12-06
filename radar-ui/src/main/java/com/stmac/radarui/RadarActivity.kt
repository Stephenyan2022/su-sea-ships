package com.stmac.radarui

import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

abstract class RadarActivity : AppCompatActivity() {
    protected lateinit var board: RadarBoardView
        private set
    private lateinit var coordText: TextView
    private lateinit var statusText: TextView
    private lateinit var emptyText: TextView
    private lateinit var listText: TextView
    private lateinit var creditText: TextView
    private lateinit var places: PlaceController
    private var activePlace: Place? = null

    protected abstract val screenTitle: String
    protected abstract val legend: String
    protected abstract fun onPlaceSelected(place: Place)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_radar)
        Immersive.install(this)
        KeepAwake.install(this)
        findViewById<TextView>(R.id.titleText).text = screenTitle
        findViewById<TextView>(R.id.legendText).text = legend
        board = findViewById(R.id.radarBoard)
        coordText = findViewById(R.id.coordText)
        statusText = findViewById(R.id.statusText)
        emptyText = findViewById(R.id.emptyText)
        listText = findViewById(R.id.listText)
        creditText = findViewById(R.id.creditText)
        places = PlaceController(this) { onPlaceSelected(it) }
        findViewById<View>(R.id.placeButton).setOnClickListener { places.openPicker() }
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.rootLayout)) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setCredits("地名 Nominatim · © OpenStreetMap contributors")
        val saved = places.saved()
        if (saved != null) {
            onPlaceSelected(saved)
            return
        }
        coordText.text = "还没有观测位置"
        showEmpty(getString(R.string.need_place))
        showStatus("点右上角「设定位置」之后才会开始取数", true)
        showList("")
        window.decorView.post {
            if (!isDestroyed) places.openPicker()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) Immersive.install(this)
    }

    protected fun sameFix(place: Place): Boolean {
        val previous = activePlace
        activePlace = place
        val label = if (place.label.isBlank()) "已设定坐标" else place.label
        coordText.text = Geo.formatPair(place.latitude, place.longitude) + "   " + label
        return previous != null &&
            kotlin.math.abs(previous.latitude - place.latitude) < 1.0E-5 &&
            kotlin.math.abs(previous.longitude - place.longitude) < 1.0E-5
    }

    protected fun setCredits(extra: String) {
        creditText.text = "地图 © OpenStreetMap contributors\n$extra"
    }

    protected fun showEmpty(text: String?) {
        if (text.isNullOrBlank()) {
            emptyText.visibility = View.GONE
        } else {
            emptyText.visibility = View.VISIBLE
            emptyText.text = text
        }
    }

    protected fun showList(text: String) {
        listText.text = text
    }

    protected fun showScene(scene: RadarScene) {
        board.setScene(scene)
    }

    protected fun showStatus(text: String, warn: Boolean) {
        statusText.text = text
        statusText.setTextColor(Color.parseColor(if (warn) "#FFD15C" else "#CDE8C4"))
    }
}

data class RadarScene(
    val latitude: Double,
    val longitude: Double,
    val rangeMeters: Double,
    val blips: List<Blip>,
)

enum class BlipKind {
    Cargo,
    Passenger,
    Fast,
    Generic,
    Port,
}

data class Blip(
    val latitude: Double,
    val longitude: Double,
    val heading: Float?,
    val kind: BlipKind,
    val color: Int,
    val caption: String,
)
