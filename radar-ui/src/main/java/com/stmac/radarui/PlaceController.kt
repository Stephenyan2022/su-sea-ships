package com.stmac.radarui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PlaceController(
    private val activity: AppCompatActivity,
    private val onPlace: (Place) -> Unit,
) {
    private val store = PlaceStore(activity)
    private val nominatim = NominatimClient()
    private var dialog: AlertDialog? = null
    private var gpsListener: LocationListener? = null
    private var pendingGps = false

    private val permission = activity.registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted && pendingGps) {
            pendingGps = false
            fetchGps()
        } else if (!granted) {
            pendingGps = false
            toast("没有定位权限也可以用。搜索城市，或输入经纬度。")
            showDialogStatus("定位权限未授予。搜索或输入坐标仍然可用。")
        }
    }

    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                stopGps()
                dialog?.dismiss()
            }
        })
    }

    fun saved(): Place? = store.load()

    fun openPicker() {
        if (activity.isFinishing) return
        val view = activity.layoutInflater.inflate(R.layout.dialog_place, null)
        val status = view.findViewById<TextView>(R.id.placeStatus)
        val query = view.findViewById<EditText>(R.id.queryInput)
        val latInput = view.findViewById<EditText>(R.id.latInput)
        val lonInput = view.findViewById<EditText>(R.id.lonInput)
        val list = view.findViewById<ListView>(R.id.resultList)
        val hits = ArrayList<GeoHit>()
        val adapter = object : ArrayAdapter<GeoHit>(activity, android.R.layout.simple_list_item_1, hits) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = super.getView(position, convertView, parent) as TextView
                row.text = getItem(position)?.label.orEmpty()
                row.setTextColor(0xFFE7F6E4.toInt())
                row.textSize = 14f
                return row
            }
        }
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ ->
            val hit = hits.getOrNull(position) ?: return@setOnItemClickListener
            saveAndClose(Place(hit.latitude, hit.longitude, hit.label, "search"))
        }
        val saved = saved()
        if (saved != null) {
            val label = if (saved.label.isBlank()) "" else "  " + saved.label
            status.text = "当前：" + Geo.formatPair(saved.latitude, saved.longitude) + label
            latInput.setText(String.format(Locale.US, "%.5f", saved.latitude))
            lonInput.setText(String.format(Locale.US, "%.5f", saved.longitude))
        } else {
            status.text = if (locationGranted()) {
                "还没有保存位置。可以用定位、搜索，或输入坐标。"
            } else {
                "还没有保存位置。定位权限可以拒绝，搜索和坐标照样能用。"
            }
        }
        view.findViewById<Button>(R.id.gpsButton).setOnClickListener {
            if (locationGranted()) fetchGps() else {
                pendingGps = true
                permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        }
        view.findViewById<Button>(R.id.settingsButton).setOnClickListener {
            activity.startActivity(
                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)),
            )
        }
        view.findViewById<Button>(R.id.searchButton).setOnClickListener {
            val text = query.text?.toString().orEmpty()
            status.text = "正在搜索…"
            activity.lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) { nominatim.search(text) }
                if (activity.isDestroyed) return@launch
                hits.clear()
                hits.addAll(result.hits)
                adapter.notifyDataSetChanged()
                status.text = result.message ?: ("找到 " + result.hits.size + " 个地点，点一条即可使用")
            }
        }
        view.findViewById<Button>(R.id.coordButton).setOnClickListener {
            val lat = parseCoord(latInput.text?.toString())
            val lon = parseCoord(lonInput.text?.toString())
            if (lat != null && lon != null && Geo.valid(lat, lon)) {
                saveAndClose(Place(lat, lon, "", "coords"))
            } else {
                status.text = "经纬度格式不对。例如 31.2304 和 121.4737"
            }
        }
        dialog?.dismiss()
        dialog = AlertDialog.Builder(activity).setTitle("设定位置").setView(view).setNegativeButton("关闭", null).create()
        dialog?.show()
    }

    private fun fetchGps() {
        val manager = activity.getSystemService(LocationManager::class.java)
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { name ->
            try {
                manager.isProviderEnabled(name)
            } catch (_: Exception) {
                false
            }
        }
        if (providers.isEmpty()) {
            toast("系统定位没有打开。可以搜索地点，或输入经纬度。")
            showDialogStatus("定位开关是关的。搜索或坐标仍然可用。")
            return
        }
        if (!locationGranted()) return
        showDialogStatus("正在定位…")
        stopGps()
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                stopGps()
                saveAndClose(Place(location.latitude, location.longitude, "", "gps"))
            }

            override fun onProviderDisabled(provider: String) {}
            override fun onProviderEnabled(provider: String) {}

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        gpsListener = listener
        try {
            for (provider in providers) {
                manager.requestLocationUpdates(provider, 1000L, 0f, listener, Looper.getMainLooper())
            }
            activity.window.decorView.postDelayed({
                if (gpsListener === listener) {
                    stopGps()
                    showDialogStatus("暂时没有定位结果。可以搜索城市，或输入经纬度。")
                }
            }, 20_000L)
        } catch (_: SecurityException) {
            showDialogStatus("没有定位权限。搜索或输入坐标仍然可用。")
        }
    }

    private fun saveAndClose(place: Place) {
        if (!place.valid()) {
            toast("这个坐标不能用")
            return
        }
        store.save(place)
        dialog?.dismiss()
        onPlace(place)
        if (place.label.isBlank()) {
            activity.lifecycleScope.launch {
                val name = withContext(Dispatchers.IO) { nominatim.reverse(place.latitude, place.longitude) }
                if (name.isNullOrBlank() || activity.isDestroyed) return@launch
                val named = place.copy(label = shortPlaceLabel(name))
                store.save(named)
                onPlace(named)
            }
        }
    }

    private fun locationGranted(): Boolean {
        val fine = ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(activity, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }

    private fun stopGps() {
        val listener = gpsListener ?: return
        gpsListener = null
        try {
            activity.getSystemService(LocationManager::class.java).removeUpdates(listener)
        } catch (_: Exception) {
        }
    }

    private fun showDialogStatus(text: String) {
        dialog?.findViewById<TextView>(R.id.placeStatus)?.text = text
    }

    private fun toast(text: String) {
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
    }

    private fun parseCoord(raw: String?): Double? {
        val text = raw?.trim()?.replace('，', '.')?.replace(',', '.') ?: return null
        return text.toDoubleOrNull()
    }
}
