package org.fossify.gallery.metadata.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.gallery.activities.SimpleActivity
import org.fossify.gallery.metadata.core.MetadataManager
import org.fossify.gallery.metadata.database.FavoriteLocationEntity
import org.fossify.gallery.metadata.gps.CoordinateConverter
import org.fossify.gallery.metadata.gps.LocationExportImport
import java.util.Locale

/**
 * Manage favorite GPS locations: search, pin, group, add via map/clipboard/manual entry,
 * detect nearby duplicates, and export/import JSON, CSV, or GPX.
 */
class FavoriteLocationsActivity : SimpleActivity() {

    private lateinit var mgr: MetadataManager
    private lateinit var searchEt: EditText
    private lateinit var listContainer: LinearLayout
    private var pendingMapCallback: ((Double, Double) -> Unit)? = null

    private val mapLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            val lat = res.data!!.getDoubleExtra(MapPickerActivity.EXTRA_LAT, Double.NaN)
            val lon = res.data!!.getDoubleExtra(MapPickerActivity.EXTRA_LON, Double.NaN)
            if (!lat.isNaN() && !lon.isNaN()) pendingMapCallback?.invoke(lat, lon)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mgr = MetadataManager.getInstance(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getProperBackgroundColor())
        }
        MetadataUiKit.applyEdgeToEdgePadding(root)

        root.addView(
            MetadataUiKit.makeToolbar(this, "常用地点与 GPS 管理", "本地存储 · 支持 JSON / CSV / GPX", "新增") {
                showEditDialog(null)
            }
        )

        val topBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = MetadataUiKit.dp(this@FavoriteLocationsActivity, 12)
            setPadding(p, MetadataUiKit.dp(this@FavoriteLocationsActivity, 8), p, MetadataUiKit.dp(this@FavoriteLocationsActivity, 4))
        }
        val searchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        searchEt = EditText(this).apply {
            hint = "搜索地点名称 / 分组 / 地址"
            textSize = 14f
            setTextColor(getProperTextColor())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        searchRow.addView(searchEt)
        searchRow.addView(MetadataUiKit.makeActionButton(this, "搜索", filled = true) { reloadList(searchEt.text.toString().trim()) })
        topBox.addView(searchRow)

        val toolRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        toolRow.addView(MetadataUiKit.makeActionButton(this, "从地图添加") {
            pendingMapCallback = { lat, lon -> showEditDialog(null, lat, lon) }
            mapLauncher.launch(Intent(this, MapPickerActivity::class.java))
        })
        toolRow.addView(MetadataUiKit.makeActionButton(this, "粘贴链接添加") {
            val pt = MetadataUiKit.readClipboardText(this)?.let { CoordinateConverter.parseClipboardOrUrlToWgs84(it) }
            if (pt != null) showEditDialog(null, pt.latitude, pt.longitude)
            else Toast.makeText(this, "剪贴板未检测到有效坐标或地图链接", Toast.LENGTH_SHORT).show()
        })
        toolRow.addView(MetadataUiKit.makeActionButton(this, "导出") { showExportMenu() })
        toolRow.addView(MetadataUiKit.makeActionButton(this, "导入") { showImportDialog() })
        topBox.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(toolRow) })
        root.addView(topBox)

        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = MetadataUiKit.dp(this@FavoriteLocationsActivity, 12)
            setPadding(p, MetadataUiKit.dp(this@FavoriteLocationsActivity, 4), p, p)
        }
        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(listContainer)
        })
        setContentView(root)
        reloadList("")
    }

    private fun reloadList(query: String) {
        lifecycleScope.launch {
            val items = if (query.isBlank()) mgr.repositories.locations.getAll() else mgr.repositories.locations.search(query)
            listContainer.removeAllViews()
            if (items.isEmpty()) {
                listContainer.addView(TextView(this@FavoriteLocationsActivity).apply {
                    text = "暂无收藏地点，可点击右上角“新增”或通过地图/链接添加。"
                    textSize = 14f
                    setTextColor(MetadataUiKit.mutedTextColor(this@FavoriteLocationsActivity))
                    setPadding(MetadataUiKit.dp(this@FavoriteLocationsActivity, 8), MetadataUiKit.dp(this@FavoriteLocationsActivity, 16), 0, 0)
                })
                return@launch
            }
            items.forEach { loc ->
                val pinMark = if (loc.isPinned) "★ " else ""
                val card = MetadataUiKit.makeCard(this@FavoriteLocationsActivity, "$pinMark${loc.name}  [${loc.groupName}]")
                card.addView(MetadataUiKit.makeKeyValueRow(this@FavoriteLocationsActivity, "WGS-84", CoordinateConverter.formatDecimal(loc.latitude, loc.longitude)))
                if (loc.altitude != null) card.addView(MetadataUiKit.makeKeyValueRow(this@FavoriteLocationsActivity, "海拔", String.format(Locale.US, "%.1f m", loc.altitude)))
                if (loc.address.isNotBlank()) card.addView(MetadataUiKit.makeKeyValueRow(this@FavoriteLocationsActivity, "地址", loc.address))
                if (loc.note.isNotBlank()) card.addView(MetadataUiKit.makeKeyValueRow(this@FavoriteLocationsActivity, "备注", loc.note))
                val row = LinearLayout(this@FavoriteLocationsActivity).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(MetadataUiKit.makeActionButton(this@FavoriteLocationsActivity, "编辑") { showEditDialog(loc) })
                row.addView(MetadataUiKit.makeActionButton(this@FavoriteLocationsActivity, if (loc.isPinned) "取消置顶" else "置顶") {
                    lifecycleScope.launch {
                        mgr.repositories.locations.update(loc.copy(isPinned = !loc.isPinned))
                        reloadList(searchEt.text.toString().trim())
                    }
                })
                row.addView(MetadataUiKit.makeActionButton(this@FavoriteLocationsActivity, "删除") {
                    AlertDialog.Builder(this@FavoriteLocationsActivity)
                        .setTitle("删除地点")
                        .setMessage("确认删除“${loc.name}”？")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("删除") { _, _ ->
                            lifecycleScope.launch {
                                mgr.repositories.locations.delete(loc)
                                reloadList(searchEt.text.toString().trim())
                            }
                        }
                        .show()
                })
                card.addView(row)
                listContainer.addView(card)
            }
        }
    }

    private fun showEditDialog(existing: FavoriteLocationEntity?, initLat: Double? = null, initLon: Double? = null) {
        val dec = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        val (nB, nE) = MetadataUiKit.makeInputRow(this, "地点名称*", existing?.name, "例如：东京塔")
        val (gB, gE) = MetadataUiKit.makeInputRow(this, "分组", existing?.groupName ?: "常用", "例如：旅行 / 家 / 公司")
        val (latB, latE) = MetadataUiKit.makeInputRow(this, "纬度 (WGS-84)*", (existing?.latitude ?: initLat)?.let { String.format(Locale.US, "%.6f", it) }, "", dec)
        val (lonB, lonE) = MetadataUiKit.makeInputRow(this, "经度 (WGS-84)*", (existing?.longitude ?: initLon)?.let { String.format(Locale.US, "%.6f", it) }, "", dec)
        val (altB, altE) = MetadataUiKit.makeInputRow(this, "海拔（米，可选）", existing?.altitude?.toString(), "", dec)
        val (addrB, addrE) = MetadataUiKit.makeInputRow(this, "地址说明", existing?.address)
        val (noteB, noteE) = MetadataUiKit.makeInputRow(this, "备注", existing?.note)
        val pinCb = CheckBox(this).apply { text = "置顶显示"; isChecked = existing?.isPinned ?: false }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = MetadataUiKit.dp(this@FavoriteLocationsActivity, 18)
            setPadding(p, p, p, 0)
            listOf(nB, gB, latB, lonB, altB, addrB, noteB, pinCb).forEach { addView(it) }
        }
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "新增收藏地点" else "编辑收藏地点")
            .setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                val name = nE.text.toString().trim()
                val lat = latE.text.toString().trim().toDoubleOrNull()
                val lon = lonE.text.toString().trim().toDoubleOrNull()
                if (name.isEmpty() || lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
                    Toast.makeText(this, "请填写有效名称及合法经纬度", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val entity = (existing ?: FavoriteLocationEntity(name = name, latitude = lat, longitude = lon)).copy(
                    name = name,
                    groupName = gE.text.toString().trim().ifBlank { "常用" },
                    latitude = lat,
                    longitude = lon,
                    altitude = altE.text.toString().trim().toDoubleOrNull(),
                    address = addrE.text.toString().trim(),
                    note = noteE.text.toString().trim(),
                    isPinned = pinCb.isChecked
                )
                lifecycleScope.launch {
                    val all = mgr.repositories.locations.getAll()
                    val near = all.firstOrNull { it.id != entity.id && CoordinateConverter.distanceMeters(it.latitude, it.longitude, lat, lon) < 30.0 }
                    if (existing == null) mgr.repositories.locations.insert(entity) else mgr.repositories.locations.update(entity)
                    if (near != null) Toast.makeText(this@FavoriteLocationsActivity, "已保存（提示：30米内已有地点“${near.name}”）", Toast.LENGTH_LONG).show()
                    else Toast.makeText(this@FavoriteLocationsActivity, "地点已保存", Toast.LENGTH_SHORT).show()
                    reloadList(searchEt.text.toString().trim())
                }
            }
            .show()
    }

    private fun showExportMenu() {
        val formats = arrayOf("复制 JSON 到剪贴板", "复制 CSV 到剪贴板", "复制 GPX 航点到剪贴板")
        AlertDialog.Builder(this)
            .setTitle("导出收藏地点")
            .setItems(formats) { _, w ->
                lifecycleScope.launch {
                    val all = mgr.repositories.locations.getAll()
                    val payload = when (w) {
                        0 -> LocationExportImport.exportToJson(all)
                        1 -> LocationExportImport.exportToCsv(all)
                        else -> LocationExportImport.exportToGpx(all)
                    }
                    MetadataUiKit.copyText(this@FavoriteLocationsActivity, "地点导出 (${all.size}条)", payload)
                }
            }
            .show()
    }

    private fun showImportDialog() {
        val (box, et) = MetadataUiKit.makeInputRow(this, "粘贴 JSON / CSV / GPX 内容", MetadataUiKit.readClipboardText(this), "自动识别格式")
        box.setPadding(MetadataUiKit.dp(this, 18), MetadataUiKit.dp(this, 12), MetadataUiKit.dp(this, 18), 0)
        AlertDialog.Builder(this)
            .setTitle("导入收藏地点")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("导入") { _, _ ->
                val raw = et.text.toString().trim()
                val parsed = runCatching {
                    when {
                        raw.startsWith("[") -> LocationExportImport.importFromJson(raw)
                        raw.contains("<gpx", true) || raw.contains("<wpt", true) -> LocationExportImport.importFromGpx(raw)
                        else -> LocationExportImport.importFromCsv(raw)
                    }
                }.getOrDefault(emptyList())
                if (parsed.isEmpty()) {
                    Toast.makeText(this, "未能解析出有效地点记录", Toast.LENGTH_SHORT).show()
                } else {
                    lifecycleScope.launch {
                        mgr.repositories.locations.insertAll(parsed)
                        Toast.makeText(this@FavoriteLocationsActivity, "成功导入 ${parsed.size} 个地点", Toast.LENGTH_SHORT).show()
                        reloadList(searchEt.text.toString().trim())
                    }
                }
            }
            .show()
    }
}
