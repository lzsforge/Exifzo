package org.fossify.gallery.metadata.ui

import android.app.Activity
import android.content.Intent
import android.media.MediaScannerConnection
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.gallery.activities.SimpleActivity
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.updateDBMediaPath
import org.fossify.gallery.metadata.core.MetadataManager
import org.fossify.gallery.metadata.rename.DateRenameEngine
import org.fossify.gallery.metadata.rename.DateRenameOptions
import org.fossify.gallery.metadata.rename.DateRenamePreset
import org.fossify.gallery.metadata.rename.DateSourceStrategy
import org.fossify.gallery.metadata.rename.RenamedFileRecord

/**
 * Date-based photo and video renaming activity with common presets,
 * customizable photo/video templates, live preview, batch execution, and one-tap undo.
 */
class DateRenameActivity : SimpleActivity() {

    private lateinit var mgr: MetadataManager
    private var paths: ArrayList<String> = arrayListOf()
    private var selectedPreset: DateRenamePreset = DateRenamePreset.STANDARD_DEFAULT
    private var selectedDateSource: DateSourceStrategy = DateSourceStrategy.METADATA_THEN_MTIME
    private var runningJob: Job? = null
    private var lastRenamedRecords: List<RenamedFileRecord> = emptyList()

    private lateinit var presetGroup: RadioGroup
    private lateinit var exampleTv: TextView
    private lateinit var customCard: LinearLayout
    private lateinit var etPhotoPattern: EditText
    private lateinit var etVideoPattern: EditText
    private lateinit var dateSourceTv: TextView
    private lateinit var cbLowercaseExt: CheckBox
    private lateinit var cbRenameSidecar: CheckBox

    private lateinit var progressCard: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var progressTv: TextView
    private lateinit var reportTv: TextView
    private lateinit var undoBtn: View

    private var activePatternInput: EditText? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mgr = MetadataManager.getInstance(this)
        paths = intent.getStringArrayListExtra(EXTRA_PATHS) ?: arrayListOf()
        selectedPreset = DateRenamePreset.fromId(config.dateRenamePresetId)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getProperBackgroundColor())
        }
        MetadataUiKit.applyEdgeToEdgePadding(root)

        val subtitle = if (paths.size == 1) "单个文件按日期重命名" else "已选中 ${paths.size} 个文件"
        root.addView(MetadataUiKit.makeToolbar(this, "按日期自动重命名", subtitle))

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = MetadataUiKit.dp(this@DateRenameActivity, 14)
            setPadding(p, p, p, p)
        }

        // 1. Live example banner card
        val previewCard = MetadataUiKit.makeCard(this, "当前命名效果示例")
        exampleTv = TextView(this).apply {
            textSize = 14f
            setTextColor(getProperPrimaryColor())
            setLineSpacing(0f, 1.25f)
        }
        previewCard.addView(exampleTv)
        body.addView(previewCard)

        // 2. Preset selector card
        val presetCard = MetadataUiKit.makeCard(this, "选择常用重命名格式")
        presetGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        DateRenamePreset.entries.forEachIndexed { idx, preset ->
            val sampleOpts = DateRenameOptions(
                preset = preset,
                customPhotoPattern = config.dateRenameCustomPhotoPattern,
                customVideoPattern = config.dateRenameCustomVideoPattern
            )
            val (pEx, vEx) = DateRenameEngine.buildExamplePair(sampleOpts)
            val rb = RadioButton(this).apply {
                id = 1000 + idx
                tag = preset
                text = if (preset == DateRenamePreset.CUSTOM) {
                    "${preset.titleZh}\n自由编辑照片与视频的命名模板"
                } else {
                    "${preset.titleZh}\n照片：$pEx  |  视频：$vEx"
                }
                textSize = 13f
                setTextColor(getProperTextColor())
                setPadding(
                    MetadataUiKit.dp(this@DateRenameActivity, 4),
                    MetadataUiKit.dp(this@DateRenameActivity, 8),
                    0,
                    MetadataUiKit.dp(this@DateRenameActivity, 8)
                )
            }
            presetGroup.addView(rb)
            if (preset == selectedPreset) {
                presetGroup.check(rb.id)
            }
        }
        presetGroup.setOnCheckedChangeListener { group, checkedId ->
            val rb = group.findViewById<RadioButton>(checkedId) ?: return@setOnCheckedChangeListener
            selectedPreset = (rb.tag as? DateRenamePreset) ?: DateRenamePreset.STANDARD_DEFAULT
            config.dateRenamePresetId = selectedPreset.id
            updateCustomCardVisibility()
            refreshLiveExample()
        }
        presetCard.addView(presetGroup)
        body.addView(presetCard)

        // 3. Custom pattern editor card
        customCard = MetadataUiKit.makeCard(this, "自定义格式模板（照片 / 视频可分别设置）")
        val (photoBox, photoInput) = MetadataUiKit.makeInputRow(
            this,
            "照片文件名格式（不含扩展名）",
            config.dateRenameCustomPhotoPattern,
            "例如 IMG_{yyyy}{MM}{dd}_{HH}{mm}{ss}"
        )
        val (videoBox, videoInput) = MetadataUiKit.makeInputRow(
            this,
            "视频文件名格式（不含扩展名）",
            config.dateRenameCustomVideoPattern,
            "例如 video_{yyyy}{MM}{dd}_{HH}{mm}{ss}"
        )
        etPhotoPattern = photoInput
        etVideoPattern = videoInput
        activePatternInput = etPhotoPattern

        etPhotoPattern.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) activePatternInput = etPhotoPattern }
        etVideoPattern.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) activePatternInput = etVideoPattern }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                config.dateRenameCustomPhotoPattern = etPhotoPattern.text.toString()
                config.dateRenameCustomVideoPattern = etVideoPattern.text.toString()
                refreshLiveExample()
            }
        }
        etPhotoPattern.addTextChangedListener(watcher)
        etVideoPattern.addTextChangedListener(watcher)

        customCard.addView(photoBox)
        customCard.addView(videoBox)

        customCard.addView(TextView(this).apply {
            text = "点击下方占位符快速插入（也支持直接输入 yyyyMMdd_HHmmss）："
            textSize = 12f
            setTextColor(MetadataUiKit.mutedTextColor(this@DateRenameActivity))
            setPadding(0, MetadataUiKit.dp(this@DateRenameActivity, 6), 0, MetadataUiKit.dp(this@DateRenameActivity, 4))
        })

        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        DateRenameEngine.SUPPORTED_PLACEHOLDERS.forEach { (token, desc) ->
            chipRow.addView(MetadataUiKit.makeActionButton(this, "$token $desc") {
                val target = activePatternInput ?: etPhotoPattern
                val start = target.selectionStart.coerceAtLeast(0)
                val end = target.selectionEnd.coerceAtLeast(0)
                val minPos = minOf(start, end)
                val maxPos = maxOf(start, end)
                target.text.replace(minPos, maxPos, token)
            })
        }
        customCard.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        })
        customCard.addView(MetadataUiKit.makeActionButton(this, "恢复默认自定义模板") {
            etPhotoPattern.setText(DateRenamePreset.STANDARD_DEFAULT.photoPattern)
            etVideoPattern.setText(DateRenamePreset.STANDARD_DEFAULT.videoPattern)
        })
        body.addView(customCard)

        // 4. Date source & options card
        val optionsCard = MetadataUiKit.makeCard(this, "日期来源与重命名选项")
        dateSourceTv = TextView(this).apply {
            textSize = 13f
            setTextColor(getProperTextColor())
            setPadding(0, 0, 0, MetadataUiKit.dp(this@DateRenameActivity, 6))
        }
        updateDateSourceLabel()
        optionsCard.addView(dateSourceTv)
        optionsCard.addView(MetadataUiKit.makeActionButton(this, "切换日期来源") {
            val all = DateSourceStrategy.entries
            AlertDialog.Builder(this)
                .setTitle("选择日期来源")
                .setSingleChoiceItems(all.map { "${it.titleZh}\n${it.descZh}" }.toTypedArray(), all.indexOf(selectedDateSource)) { d, w ->
                    selectedDateSource = all[w]
                    updateDateSourceLabel()
                    d.dismiss()
                }
                .show()
        })

        cbLowercaseExt = CheckBox(this).apply {
            text = "扩展名统一转为小写（如 .JPG → .jpg，.MP4 → .mp4）"
            isChecked = config.dateRenameLowercaseExt
            setTextColor(getProperTextColor())
            setOnCheckedChangeListener { _, checked ->
                config.dateRenameLowercaseExt = checked
                refreshLiveExample()
            }
        }
        cbRenameSidecar = CheckBox(this).apply {
            text = "同步重命名同名伴随 .xmp 元数据文件"
            isChecked = true
            setTextColor(getProperTextColor())
        }
        optionsCard.addView(cbLowercaseExt)
        optionsCard.addView(cbRenameSidecar)
        body.addView(optionsCard)

        // 5. Action buttons
        val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actionRow.addView(MetadataUiKit.makeActionButton(this, "预览重命名结果") { showPreviewDialog() })
        actionRow.addView(MetadataUiKit.makeActionButton(this, "开始按日期重命名", filled = true) { confirmAndExecute() })
        body.addView(actionRow)

        // 6. Progress & report card
        progressCard = MetadataUiKit.makeCard(this, "执行进度与结果").apply { visibility = View.GONE }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        progressTv = TextView(this).apply {
            textSize = 13f
            setTextColor(getProperTextColor())
            setPadding(0, MetadataUiKit.dp(this@DateRenameActivity, 6), 0, MetadataUiKit.dp(this@DateRenameActivity, 6))
        }
        reportTv = TextView(this).apply {
            textSize = 12f
            setTextColor(MetadataUiKit.mutedTextColor(this@DateRenameActivity))
        }
        undoBtn = MetadataUiKit.makeActionButton(this, "撤销本次重命名") { undoLastRename() }.apply {
            visibility = View.GONE
        }
        progressCard.addView(progressBar)
        progressCard.addView(progressTv)
        progressCard.addView(reportTv)
        progressCard.addView(undoBtn)
        body.addView(progressCard)

        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(body)
        })
        setContentView(root)
        updateCustomCardVisibility()
        refreshLiveExample()
    }

    private fun updateCustomCardVisibility() {
        customCard.visibility = if (selectedPreset == DateRenamePreset.CUSTOM) View.VISIBLE else View.GONE
    }

    private fun updateDateSourceLabel() {
        dateSourceTv.text = "当前策略：${selectedDateSource.titleZh}\n${selectedDateSource.descZh}"
    }

    private fun buildOptions(): DateRenameOptions = DateRenameOptions(
        preset = selectedPreset,
        customPhotoPattern = etPhotoPattern.text.toString(),
        customVideoPattern = etVideoPattern.text.toString(),
        dateSource = selectedDateSource,
        lowercaseExtension = cbLowercaseExt.isChecked,
        renameSidecarXmp = cbRenameSidecar.isChecked
    )

    private fun refreshLiveExample() {
        val (photoEx, videoEx) = DateRenameEngine.buildExamplePair(buildOptions())
        exampleTv.text = "照片示例：$photoEx\n视频示例：$videoEx"
    }

    private fun showPreviewDialog() {
        if (paths.isEmpty()) {
            Toast.makeText(this, "待处理文件列表为空", Toast.LENGTH_SHORT).show()
            return
        }
        val opts = buildOptions()
        lifecycleScope.launch {
            Toast.makeText(this@DateRenameActivity, "正在读取媒体日期并生成预览…", Toast.LENGTH_SHORT).show()
            val previewItems = withContext(Dispatchers.IO) {
                val metas = paths.take(50).map { mgr.readMetadata(it) }
                DateRenameEngine.buildRenamePlan(metas, opts)
            }
            val willRenameCount = previewItems.count { it.willRename }
            val text = previewItems.joinToString("\n\n") { item ->
                if (item.willRename) {
                    val conflictTag = if (item.conflictAdjusted) " [自动编号]" else ""
                    "• ${item.sourceName}\n  → ${item.targetName}\n  (${item.dateSourceLabel}$conflictTag)"
                } else {
                    "• ${item.sourceName}\n  [跳过] ${item.skipReason ?: "无需修改"}"
                }
            }.ifBlank { "没有待处理文件" }
            AlertDialog.Builder(this@DateRenameActivity)
                .setTitle("重命名预览（前 ${previewItems.size} 项中将重命名 $willRenameCount 项）")
                .setMessage(text)
                .setPositiveButton("立即重命名") { _, _ -> executeRename() }
                .setNegativeButton("关闭", null)
                .show()
        }
    }

    private fun confirmAndExecute() {
        if (paths.isEmpty()) {
            Toast.makeText(this, "待处理文件列表为空", Toast.LENGTH_SHORT).show()
            return
        }
        if (runningJob?.isActive == true) {
            Toast.makeText(this, "正在执行重命名，请稍候", Toast.LENGTH_SHORT).show()
            return
        }
        val (photoEx, videoEx) = DateRenameEngine.buildExamplePair(buildOptions())
        AlertDialog.Builder(this)
            .setTitle("确认按日期重命名 ${paths.size} 个文件？")
            .setMessage("照片示例：$photoEx\n视频示例：$videoEx\n\n同秒重名将自动追加 _1、_2 编号，绝不覆盖已有文件，完成后支持一键撤销。")
            .setPositiveButton("开始执行") { _, _ -> executeRename() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun executeRename() {
        if (runningJob?.isActive == true) return
        val opts = buildOptions()
        progressCard.visibility = View.VISIBLE
        undoBtn.visibility = View.GONE
        progressBar.progress = 0
        progressTv.text = "正在读取媒体日期并规划文件名…"
        reportTv.text = ""

        runningJob = lifecycleScope.launch {
            val report = withContext(Dispatchers.IO) {
                val metas = paths.map { mgr.readMetadata(it) }
                val plan = DateRenameEngine.buildRenamePlan(metas, opts)
                DateRenameEngine.executePlan(
                    plan = plan,
                    renameSidecarXmp = opts.renameSidecarXmp,
                    onProgress = { processed, total, currentName ->
                        runOnUiThread {
                            val pct = if (total > 0) ((processed * 100) / total).coerceIn(0, 100) else 100
                            progressBar.progress = pct
                            progressTv.text = if (processed < total) {
                                "正在重命名 ($processed/$total)：$currentName"
                            } else {
                                "重命名完成 ($total/$total)"
                            }
                        }
                    },
                    onFileRenamed = { oldPath, newPath ->
                        syncRenamedPath(oldPath, newPath)
                    }
                )
            }

            lastRenamedRecords = report.renamedRecords
            // Update local paths list so subsequent operations see current filenames
            val renamedMap = report.renamedRecords.associate { it.oldPath to it.newPath }
            paths = ArrayList(paths.map { renamedMap[it] ?: it })

            progressBar.progress = 100
            progressTv.text = "已完成 (${report.total}/${report.total})\n成功 ${report.succeeded} · 跳过 ${report.skipped} · 失败 ${report.failed}"

            val detailLines = buildList {
                report.results.filter { !it.success }.take(10).forEach {
                    add("✗ ${it.oldName}: ${it.message}")
                }
                report.results.filter { it.success && !it.skipped }.take(12).forEach {
                    add("✓ ${it.oldName} → ${it.newName}")
                }
                if (report.succeeded > 12) add("… 等共 ${report.succeeded} 项已成功重命名")
            }
            reportTv.text = detailLines.joinToString("\n").ifBlank { "所选文件均无需修改。" }
            undoBtn.visibility = if (lastRenamedRecords.isNotEmpty()) View.VISIBLE else View.GONE

            if (report.succeeded > 0) {
                val first = report.renamedRecords.first()
                setResult(
                    Activity.RESULT_OK,
                    Intent().apply {
                        putExtra(EXTRA_RENAMED_FIRST_OLD_PATH, first.oldPath)
                        putExtra(EXTRA_RENAMED_FIRST_NEW_PATH, first.newPath)
                    }
                )
            }
        }
    }

    private fun undoLastRename() {
        val records = lastRenamedRecords
        if (records.isEmpty()) return
        lifecycleScope.launch {
            undoBtn.isEnabled = false
            progressTv.text = "正在撤销重命名并恢复原文件名…"
            val (restored, failed) = withContext(Dispatchers.IO) {
                DateRenameEngine.undoRenamedRecords(records) { oldPath, newPath ->
                    syncRenamedPath(oldPath, newPath)
                }
            }
            val reverseMap = records.associate { it.newPath to it.oldPath }
            paths = ArrayList(paths.map { reverseMap[it] ?: it })
            lastRenamedRecords = emptyList()
            undoBtn.isEnabled = true
            undoBtn.visibility = View.GONE
            progressTv.text = "已撤销重命名：恢复 $restored 项" + if (failed > 0) "，失败 $failed 项" else ""
            if (restored > 0) {
                val first = records.first()
                setResult(
                    Activity.RESULT_OK,
                    Intent().apply {
                        putExtra(EXTRA_RENAMED_FIRST_OLD_PATH, first.newPath)
                        putExtra(EXTRA_RENAMED_FIRST_NEW_PATH, first.oldPath)
                    }
                )
            }
            Toast.makeText(this@DateRenameActivity, "已恢复 $restored 个原文件名", Toast.LENGTH_SHORT).show()
        }
    }

    private fun syncRenamedPath(oldPath: String, newPath: String) {
        mgr.invalidateCache(oldPath)
        mgr.invalidateCache(newPath)
        updateDBMediaPath(oldPath, newPath)
        runCatching {
            MediaScannerConnection.scanFile(applicationContext, arrayOf(oldPath, newPath), null, null)
        }
    }

    companion object {
        const val EXTRA_PATHS = "extra_paths"
        const val EXTRA_RENAMED_FIRST_OLD_PATH = "extra_renamed_first_old_path"
        const val EXTRA_RENAMED_FIRST_NEW_PATH = "extra_renamed_first_new_path"
    }
}
