package org.fossify.gallery.metadata.ui

import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.gallery.activities.SimpleActivity
import org.fossify.gallery.metadata.core.MetadataManager
import org.fossify.gallery.metadata.database.DeviceTemplateEntity
import org.fossify.gallery.metadata.database.MetadataRepositories
import org.fossify.gallery.metadata.database.MetadataTemplateEntity
import org.json.JSONObject

/**
 * Manage built-in and custom camera/lens device templates.
 */
class DeviceTemplatesActivity : SimpleActivity() {

    private lateinit var mgr: MetadataManager
    private lateinit var listContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mgr = MetadataManager.getInstance(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getProperBackgroundColor())
        }
        MetadataUiKit.applyEdgeToEdgePadding(root)

        root.addView(
            MetadataUiKit.makeToolbar(this, "设备与镜头模板", "内置相机库 + 自定义机身/镜头", "新增") {
                showEditDialog(null)
            }
        )

        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = MetadataUiKit.dp(this@DeviceTemplatesActivity, 14)
            setPadding(p, p, p, p)
        }
        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(listContainer)
        })
        setContentView(root)
        reload()
    }

    private fun reload() {
        lifecycleScope.launch {
            mgr.repositories.ensureBuiltInDeviceTemplates()
            val list = mgr.repositories.devices.getAll()
            listContainer.removeAllViews()
            list.forEach { d ->
                val tag = if (d.isBuiltIn) " [内置]" else ""
                val card = MetadataUiKit.makeCard(this@DeviceTemplatesActivity, "${d.name}$tag")
                card.addView(MetadataUiKit.makeKeyValueRow(this@DeviceTemplatesActivity, "机身", "${d.make} ${d.model}".trim().ifBlank { "—" }))
                if (d.lensModel.isNotBlank() || d.lensMake.isNotBlank()) {
                    card.addView(MetadataUiKit.makeKeyValueRow(this@DeviceTemplatesActivity, "镜头", "${d.lensMake} ${d.lensModel}".trim()))
                }
                if (d.artist.isNotBlank()) card.addView(MetadataUiKit.makeKeyValueRow(this@DeviceTemplatesActivity, "作者", d.artist))
                if (d.copyright.isNotBlank()) card.addView(MetadataUiKit.makeKeyValueRow(this@DeviceTemplatesActivity, "版权", d.copyright))
                val row = LinearLayout(this@DeviceTemplatesActivity).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(MetadataUiKit.makeActionButton(this@DeviceTemplatesActivity, "编辑") { showEditDialog(d) })
                row.addView(MetadataUiKit.makeActionButton(this@DeviceTemplatesActivity, "删除") {
                    lifecycleScope.launch { mgr.repositories.devices.delete(d); reload() }
                })
                card.addView(row)
                listContainer.addView(card)
            }
        }
    }

    private fun showEditDialog(existing: DeviceTemplateEntity?) {
        val (nB, nE) = MetadataUiKit.makeInputRow(this, "模板名称*", existing?.name, "例如：Leica M6 胶片扫描")
        val (mkB, mkE) = MetadataUiKit.makeInputRow(this, "制造商 Make", existing?.make)
        val (mdB, mdE) = MetadataUiKit.makeInputRow(this, "型号 Model", existing?.model)
        val (lmB, lmE) = MetadataUiKit.makeInputRow(this, "镜头制造商 LensMake", existing?.lensMake)
        val (lmdB, lmdE) = MetadataUiKit.makeInputRow(this, "镜头型号 LensModel", existing?.lensModel)
        val (lsB, lsE) = MetadataUiKit.makeInputRow(this, "镜头规格", existing?.lensSpecification)
        val (artB, artE) = MetadataUiKit.makeInputRow(this, "默认作者 Artist", existing?.artist)
        val (cpB, cpE) = MetadataUiKit.makeInputRow(this, "默认版权 Copyright", existing?.copyright)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = MetadataUiKit.dp(this@DeviceTemplatesActivity, 18)
            setPadding(p, p, p, 0)
            listOf(nB, mkB, mdB, lmB, lmdB, lsB, artB, cpB).forEach { addView(it) }
        }
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "新建设备模板" else "编辑设备模板")
            .setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                val name = nE.text.toString().trim()
                if (name.isEmpty()) { Toast.makeText(this, "请输入模板名称", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                val entity = (existing ?: DeviceTemplateEntity(name = name)).copy(
                    name = name, make = mkE.text.toString().trim(), model = mdE.text.toString().trim(),
                    lensMake = lmE.text.toString().trim(), lensModel = lmdE.text.toString().trim(),
                    lensSpecification = lsE.text.toString().trim(), artist = artE.text.toString().trim(),
                    copyright = cpE.text.toString().trim()
                )
                lifecycleScope.launch {
                    if (existing == null) mgr.repositories.devices.insert(entity) else mgr.repositories.devices.update(entity)
                    reload()
                }
            }
            .show()
    }
}

/**
 * Manage composite metadata templates (device + location + timezone + author/copyright + keywords).
 */
class MetadataTemplatesActivity : SimpleActivity() {

    private lateinit var mgr: MetadataManager
    private lateinit var listContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mgr = MetadataManager.getInstance(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getProperBackgroundColor())
        }
        MetadataUiKit.applyEdgeToEdgePadding(root)

        root.addView(
            MetadataUiKit.makeToolbar(this, "综合元数据模板", "支持单张与批量一键应用", "新增") {
                showEditDialog(null)
            }
        )

        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = MetadataUiKit.dp(this@MetadataTemplatesActivity, 14)
            setPadding(p, p, p, p)
        }
        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(listContainer)
        })
        setContentView(root)
        reload()
    }

    private fun reload() {
        lifecycleScope.launch {
            val list = mgr.repositories.templates.getAll()
            listContainer.removeAllViews()
            if (list.isEmpty()) {
                listContainer.addView(TextView(this@MetadataTemplatesActivity).apply {
                    text = "暂无综合元数据模板，点击右上角“新增”创建（例如：日本旅行模板、个人版权水印模板）。"
                    textSize = 14f
                    setTextColor(MetadataUiKit.mutedTextColor(this@MetadataTemplatesActivity))
                })
                return@launch
            }
            list.forEach { tpl ->
                val card = MetadataUiKit.makeCard(this@MetadataTemplatesActivity, tpl.name)
                if (tpl.description.isNotBlank()) card.addView(MetadataUiKit.makeKeyValueRow(this@MetadataTemplatesActivity, "说明", tpl.description))
                card.addView(MetadataUiKit.makeKeyValueRow(this@MetadataTemplatesActivity, "覆盖策略", if (tpl.fillMissingOnly) "仅补全空字段" else "覆盖写入"))
                card.addView(MetadataUiKit.makeKeyValueRow(this@MetadataTemplatesActivity, "内容预览", tpl.payloadJson.take(180)))
                val row = LinearLayout(this@MetadataTemplatesActivity).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(MetadataUiKit.makeActionButton(this@MetadataTemplatesActivity, "编辑") { showEditDialog(tpl) })
                row.addView(MetadataUiKit.makeActionButton(this@MetadataTemplatesActivity, "删除") {
                    lifecycleScope.launch { mgr.repositories.templates.delete(tpl); reload() }
                })
                card.addView(row)
                listContainer.addView(card)
            }
        }
    }

    private fun showEditDialog(existing: MetadataTemplateEntity?) {
        val prev = existing?.let { runCatching { JSONObject(it.payloadJson) }.getOrNull() }
        val dec = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        val (nB, nE) = MetadataUiKit.makeInputRow(this, "模板名称*", existing?.name, "例如：京都旅行预设")
        val (descB, descE) = MetadataUiKit.makeInputRow(this, "模板备注", existing?.description)
        val (mkB, mkE) = MetadataUiKit.makeInputRow(this, "制造商 Make", prev?.optString("make"))
        val (mdB, mdE) = MetadataUiKit.makeInputRow(this, "型号 Model", prev?.optString("model"))
        val (artB, artE) = MetadataUiKit.makeInputRow(this, "作者 Artist", prev?.optString("artist"))
        val (cpB, cpE) = MetadataUiKit.makeInputRow(this, "版权 Copyright", prev?.optString("copyright"))
        val (kwB, kwE) = MetadataUiKit.makeInputRow(this, "关键词（逗号分隔）", prev?.optJSONArray("keywords")?.let { arr -> (0 until arr.length()).joinToString(", ") { arr.optString(it) } })
        val (tzB, tzE) = MetadataUiKit.makeInputRow(this, "时区偏移（如 +09:00）", prev?.optString("timezoneOffset"))
        val (latB, latE) = MetadataUiKit.makeInputRow(this, "纬度（可选）", if (prev?.has("latitude") == true) prev.optDouble("latitude").toString() else "", "", dec)
        val (lonB, lonE) = MetadataUiKit.makeInputRow(this, "经度（可选）", if (prev?.has("longitude") == true) prev.optDouble("longitude").toString() else "", "", dec)
        val fillCb = CheckBox(this).apply { text = "仅补全目标文件空白字段"; isChecked = existing?.fillMissingOnly ?: false }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = MetadataUiKit.dp(this@MetadataTemplatesActivity, 18)
            setPadding(p, p, p, 0)
            listOf(nB, descB, mkB, mdB, artB, cpB, kwB, tzB, latB, lonB, fillCb).forEach { addView(it) }
        }
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "新建元数据模板" else "编辑元数据模板")
            .setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                val name = nE.text.toString().trim()
                if (name.isEmpty()) { Toast.makeText(this, "请输入模板名称", Toast.LENGTH_SHORT).show(); return@setPositiveButton }
                val payload = MetadataRepositories.encodeTemplatePayload(
                    make = mkE.text.toString().trim(),
                    model = mdE.text.toString().trim(),
                    artist = artE.text.toString().trim(),
                    copyright = cpE.text.toString().trim(),
                    keywords = kwE.text.toString().split(",", "，").map { it.trim() }.filter { it.isNotEmpty() },
                    latitude = latE.text.toString().trim().toDoubleOrNull(),
                    longitude = lonE.text.toString().trim().toDoubleOrNull(),
                    timezoneOffset = tzE.text.toString().trim()
                )
                val entity = (existing ?: MetadataTemplateEntity(name = name, payloadJson = payload)).copy(
                    name = name, description = descE.text.toString().trim(),
                    fillMissingOnly = fillCb.isChecked, payloadJson = payload
                )
                lifecycleScope.launch {
                    if (existing == null) mgr.repositories.templates.insert(entity) else mgr.repositories.templates.update(entity)
                    reload()
                }
            }
            .show()
    }
}
