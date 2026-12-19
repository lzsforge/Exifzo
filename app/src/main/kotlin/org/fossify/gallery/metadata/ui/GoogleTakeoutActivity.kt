package org.fossify.gallery.metadata.ui

import android.graphics.Color
import android.os.Bundle
import android.os.Environment
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fossify.commons.dialogs.FilePickerDialog
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.gallery.activities.SimpleActivity
import org.fossify.gallery.extensions.config
import org.fossify.gallery.metadata.core.MetadataManager
import org.fossify.gallery.metadata.takeout.GoogleTakeoutMatcher
import org.fossify.gallery.metadata.takeout.TakeoutMatchResult
import org.fossify.gallery.metadata.time.TimeSyncEngine
import java.io.File
import java.util.UUID

/**
 * Pure-local Google Photos Takeout JSON matcher & lossless repair tool.
 * Supports .json, .supplemental-metadata.json, (1)/(2) duplicates, -edited copies,
 * 46-character truncated filenames, and JSON title fallback.
 */
class GoogleTakeoutActivity : SimpleActivity() {

    private lateinit var mgr: MetadataManager
    private lateinit var dirEt: EditText
    private lateinit var overwriteCb: CheckBox
    private lateinit var syncMtimeCb: CheckBox
    private lateinit var summaryTv: TextView
    private lateinit var listContainer: LinearLayout
    private var matchedResults: List<TakeoutMatchResult> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mgr = MetadataManager.getInstance(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getProperBackgroundColor())
        }
        MetadataUiKit.applyEdgeToEdgePadding(root)

        root.addView(MetadataUiKit.makeToolbar(this, "Google Takeout 本地修复", "解析 Takeout JSON 并无损写回时间/GPS/描述"))

        val topBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = MetadataUiKit.dp(this@GoogleTakeoutActivity, 12)
            setPadding(p, p, p, MetadataUiKit.dp(this@GoogleTakeoutActivity, 6))
        }
        val defaultPath = config.lastFilepickerPath.ifBlank { Environment.getExternalStorageDirectory().absolutePath }
        val (dirB, dE) = MetadataUiKit.makeInputRow(this, "Takeout 解压目录", defaultPath, "选择包含媒体与 .json 的目录")
        dirEt = dE
        topBox.addView(dirB)

        overwriteCb = CheckBox(this).apply { text = "覆盖已有时间/GPS 字段（默认仅补全缺失）"; isChecked = false; setTextColor(getProperTextColor()) }
        syncMtimeCb = CheckBox(this).apply { text = "同时同步文件修改时间 (mtime)"; isChecked = true; setTextColor(getProperTextColor()) }
        topBox.addView(overwriteCb)
        topBox.addView(syncMtimeCb)

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(MetadataUiKit.makeActionButton(this, "浏览目录") {
            FilePickerDialog(this, dirEt.text.toString().ifBlank { defaultPath }, pickFile = false, showHidden = config.shouldShowHidden, showFAB = false, canAddShowHiddenButton = false) { picked ->
                dirEt.setText(picked)
                config.lastFilepickerPath = picked
                scanDirectory(File(picked))
            }
        })
        btnRow.addView(MetadataUiKit.makeActionButton(this, "扫描匹配", filled = true) {
            scanDirectory(File(dirEt.text.toString().trim()))
        })
        btnRow.addView(MetadataUiKit.makeActionButton(this, "一键无损写回", filled = true) {
            executeRepair()
        })
        topBox.addView(btnRow)

        summaryTv = TextView(this).apply {
            text = "请选择解压后的 Google Photos Takeout 目录并点击“扫描匹配”。"
            textSize = 13f
            setTextColor(getProperTextColor())
            setPadding(0, MetadataUiKit.dp(this@GoogleTakeoutActivity, 8), 0, 0)
        }
        topBox.addView(summaryTv)
        root.addView(topBox)

        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = MetadataUiKit.dp(this@GoogleTakeoutActivity, 12)
            setPadding(p, MetadataUiKit.dp(this@GoogleTakeoutActivity, 4), p, p)
        }
        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(listContainer)
        })
        setContentView(root)
    }

    private fun scanDirectory(dir: File) {
        if (!dir.exists() || !dir.isDirectory) {
            Toast.makeText(this, "目录不存在：${dir.absolutePath}", Toast.LENGTH_SHORT).show()
            return
        }
        summaryTv.text = "正在扫描匹配 JSON..."
        listContainer.removeAllViews()

        lifecycleScope.launch {
            val results = withContext(Dispatchers.IO) { GoogleTakeoutMatcher.matchDirectory(dir) }
            matchedResults = results
            val hitCount = results.count { it.record != null }
            summaryTv.text = "扫描完成：共 ${results.size} 个媒体文件 · 成功匹配 JSON $hitCount 个 · 未匹配 ${results.size - hitCount} 个"

            val off = TimeSyncEngine.defaultLocalOffsetSeconds()
            results.take(150).forEach { r ->
                val card = MetadataUiKit.makeCard(this@GoogleTakeoutActivity, r.mediaFile.name)
                val rec = r.record
                if (rec != null) {
                    val tStr = (rec.photoTakenEpochMs ?: rec.creationEpochMs)?.let { TimeSyncEngine.formatDisplayDateTime(it, off) } ?: "无时间"
                    val gStr = if (rec.latitude != null && rec.longitude != null) "%.5f, %.5f".format(rec.latitude, rec.longitude) else "无有效 GPS"
                    card.addView(MetadataUiKit.makeKeyValueRow(this@GoogleTakeoutActivity, "匹配策略", r.matchStrategy))
                    card.addView(MetadataUiKit.makeKeyValueRow(this@GoogleTakeoutActivity, "JSON 时间", tStr))
                    card.addView(MetadataUiKit.makeKeyValueRow(this@GoogleTakeoutActivity, "JSON 位置", gStr))
                } else {
                    card.addView(TextView(this@GoogleTakeoutActivity).apply {
                        text = r.matchStrategy
                        textSize = 12f
                        setTextColor(Color.parseColor("#E65100"))
                    })
                }
                listContainer.addView(card)
            }
        }
    }

    private fun executeRepair() {
        val hits = matchedResults.filter { it.record != null }
        if (hits.isEmpty()) {
            Toast.makeText(this, "当前没有可写回的匹配项", Toast.LENGTH_SHORT).show()
            return
        }
        val overwrite = overwriteCb.isChecked
        val syncMtime = syncMtimeCb.isChecked
        val batchId = "takeout_${UUID.randomUUID().toString().take(8)}"
        summaryTv.text = "正在无损写回 ${hits.size} 个文件..."

        lifecycleScope.launch {
            var ok = 0; var skipped = 0; var failed = 0
            withContext(Dispatchers.IO) {
                for (item in hits) {
                    val rec = item.record ?: continue
                    val meta = mgr.readMetadata(item.mediaFile.absolutePath, forceRefresh = true)
                    val patch = GoogleTakeoutMatcher.buildRepairPatch(meta, rec, overwrite, syncMtime)
                    if (patch == null) {
                        skipped++
                    } else {
                        val res = mgr.writeMetadata(item.mediaFile.absolutePath, patch.copy(batchTaskId = batchId))
                        if (res.success) ok++ else failed++
                    }
                }
            }
            summaryTv.text = "写回完成：成功 $ok · 跳过 $skipped · 失败 $failed（批次 $batchId 可在修改历史中整批撤销）"
            Toast.makeText(this@GoogleTakeoutActivity, "Takeout 修复完成：成功 $ok，跳过 $skipped，失败 $failed", Toast.LENGTH_LONG).show()
        }
    }
}
