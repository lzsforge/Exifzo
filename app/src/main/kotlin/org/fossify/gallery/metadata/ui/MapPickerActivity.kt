package org.fossify.gallery.metadata.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Bundle
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.gallery.activities.SimpleActivity
import org.fossify.gallery.extensions.config
import org.fossify.gallery.metadata.gps.CoordinateConverter
import org.fossify.gallery.metadata.gps.OfflineTileMapView
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Pure-native offline-first map picker (no WebView, no GMS).
 * Supports offline graticule dragging, opt-in OpenStreetMap tiles & Nominatim search,
 * clipboard map link parsing, and current device GPS positioning.
 */
class MapPickerActivity : SimpleActivity() {

    private lateinit var mapView: OfflineTileMapView
    private lateinit var coordSummaryTv: TextView
    private lateinit var searchEt: EditText
    private lateinit var onlineCb: CheckBox

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val granted = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) jumpToCurrentLocation()
        else Toast.makeText(this, "未授予定位权限，您仍可手动拖动地图或粘贴坐标", Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initLat = intent.getDoubleExtra(EXTRA_LAT, 39.9042)
        val initLon = intent.getDoubleExtra(EXTRA_LON, 116.4074)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getProperBackgroundColor())
        }
        MetadataUiKit.applyEdgeToEdgePadding(root)

        root.addView(
            MetadataUiKit.makeToolbar(this, "地图选点 (WGS-84)", "拖动地图将红点对准目标位置", "确定") {
                setResult(
                    Activity.RESULT_OK,
                    Intent().apply {
                        putExtra(EXTRA_LAT, mapView.centerLat)
                        putExtra(EXTRA_LON, mapView.centerLon)
                    }
                )
                finish()
            }
        )

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(MetadataUiKit.dp(this@MapPickerActivity, 10), MetadataUiKit.dp(this@MapPickerActivity, 6), MetadataUiKit.dp(this@MapPickerActivity, 10), MetadataUiKit.dp(this@MapPickerActivity, 6))
        }
        searchEt = EditText(this).apply {
            hint = "粘贴坐标/地图链接，或开启在线后搜地名"
            textSize = 13f
            setTextColor(getProperTextColor())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        topBar.addView(searchEt)
        topBar.addView(MetadataUiKit.makeActionButton(this, "定位/搜索", filled = true) {
            handleSearchOrParse(searchEt.text.toString())
        })
        root.addView(topBar)

        val controlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(MetadataUiKit.dp(this@MapPickerActivity, 10), 0, MetadataUiKit.dp(this@MapPickerActivity, 10), MetadataUiKit.dp(this@MapPickerActivity, 4))
        }
        onlineCb = CheckBox(this).apply {
            text = "加载 OSM 在线地图"
            textSize = 12f
            setTextColor(getProperTextColor())
            isChecked = config.enableOnlineMap
            setOnCheckedChangeListener { _, checked ->
                config.enableOnlineMap = checked
                mapView.onlineTilesEnabled = checked
            }
        }
        controlsRow.addView(onlineCb)
        controlsRow.addView(MetadataUiKit.makeActionButton(this, "+") { mapView.zoomIn() })
        controlsRow.addView(MetadataUiKit.makeActionButton(this, "-") { mapView.zoomOut() })
        controlsRow.addView(MetadataUiKit.makeActionButton(this, "我的位置") { requestAndJumpGps() })
        root.addView(controlsRow)

        mapView = OfflineTileMapView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            onlineTilesEnabled = config.enableOnlineMap
        }
        root.addView(mapView)

        coordSummaryTv = TextView(this).apply {
            textSize = 12f
            setTextColor(getProperTextColor())
            setPadding(MetadataUiKit.dp(this@MapPickerActivity, 12), MetadataUiKit.dp(this@MapPickerActivity, 8), MetadataUiKit.dp(this@MapPickerActivity, 12), MetadataUiKit.dp(this@MapPickerActivity, 10))
        }
        root.addView(coordSummaryTv)

        mapView.onCenterChanged = { lat, lon -> updateCoordSummary(lat, lon) }
        mapView.setCenter(initLat, initLon, 12)
        setContentView(root)
    }

    private fun updateCoordSummary(lat: Double, lon: Double) {
        val (gLat, gLon) = CoordinateConverter.wgs84ToGcj02(lat, lon)
        val (bLat, bLon) = CoordinateConverter.wgs84ToBd09(lat, lon)
        coordSummaryTv.text = "WGS-84: ${CoordinateConverter.formatDecimal(lat, lon)}  (${CoordinateConverter.formatDms(lat, lon)})\n" +
            "GCJ-02: ${CoordinateConverter.formatDecimal(gLat, gLon)}  |  BD-09: ${CoordinateConverter.formatDecimal(bLat, bLon)}"
    }

    private fun handleSearchOrParse(raw: String) {
        val q = raw.trim()
        if (q.isEmpty()) {
            val clip = MetadataUiKit.readClipboardText(this)
            if (!clip.isNullOrBlank()) {
                searchEt.setText(clip)
                handleSearchOrParse(clip)
            } else {
                Toast.makeText(this, "请输入坐标、地图链接或地名", Toast.LENGTH_SHORT).show()
            }
            return
        }
        val parsed = CoordinateConverter.parseClipboardOrUrlToWgs84(q)
        if (parsed != null) {
            mapView.setCenter(parsed.latitude, parsed.longitude, 15)
            Toast.makeText(this, "已解析：${parsed.sourceNote}", Toast.LENGTH_SHORT).show()
            return
        }
        if (!onlineCb.isChecked) {
            Toast.makeText(this, "离线模式仅支持坐标或地图链接；如需搜索地名请先勾选“加载 OSM 在线地图”", Toast.LENGTH_LONG).show()
            return
        }
        lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) { geocodeNominatim(q) }
            if (found != null) {
                mapView.setCenter(found.first, found.second, 15)
                Toast.makeText(this@MapPickerActivity, "已定位：${found.third}", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this@MapPickerActivity, "未搜索到匹配地名，请检查网络或直接输入坐标", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun geocodeNominatim(query: String): Triple<Double, Double, String>? = try {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = URL("https://nominatim.openstreetmap.org/search?format=json&limit=1&q=$encoded")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000
            readTimeout = 6000
            setRequestProperty("User-Agent", "MetaGallery/1.0 (Android local gallery)")
        }
        val body = if (conn.responseCode == 200) conn.inputStream.bufferedReader().use { it.readText() } else null
        conn.disconnect()
        val arr = if (!body.isNullOrBlank()) JSONArray(body) else null
        val first = if (arr != null && arr.length() > 0) arr.getJSONObject(0) else null
        if (first != null) {
            Triple(first.getString("lat").toDouble(), first.getString("lon").toDouble(), first.optString("display_name", query))
        } else null
    } catch (_: Exception) {
        null
    }

    private fun requestAndJumpGps() {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (fine || coarse) jumpToCurrentLocation()
        else locationPermissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    @SuppressLint("MissingPermission")
    private fun jumpToCurrentLocation() {
        val lm = getSystemService(LOCATION_SERVICE) as? LocationManager ?: return
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        val best = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (best != null) {
            mapView.setCenter(best.latitude, best.longitude, 15)
            Toast.makeText(this, "已定位到当前位置", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "暂未获取到最近 GPS 定位", Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        const val EXTRA_LAT = "extra_lat"
        const val EXTRA_LON = "extra_lon"
    }
}
