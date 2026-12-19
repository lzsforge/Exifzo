package org.fossify.gallery.metadata.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.gallery.activities.SimpleActivity
import org.fossify.gallery.extensions.config
import org.fossify.gallery.metadata.batch.BatchEditManager
import org.fossify.gallery.metadata.batch.BatchOperationMode
import org.fossify.gallery.metadata.batch.BatchRequest
import org.fossify.gallery.metadata.core.MetadataManager
import org.fossify.gallery.metadata.database.DeviceTemplateEntity
import org.fossify.gallery.metadata.database.FavoriteLocationEntity
import org.fossify.gallery.metadata.database.MetadataTemplateEntity
import org.fossify.gallery.metadata.gps.CoordinateConverter
import org.fossify.gallery.metadata.privacy.PrivacyCleanOptions
import org.fossify.gallery.metadata.time.TimeSyncEngine
import org.fossify.gallery.metadata.time.VideoSyncPreset
import java.util.Locale

/**
 * Full batch metadata processing activity supporting all 11 BatchOperationModes,
 * pre-execution preview, live progress bar with pause/resume/cancel, and detailed summary report.
 */
class BatchMetadataActivity : SimpleActivity() {

    private lateinit var mgr: MetadataManager
    private lateinit var batchManager: BatchEditManager
    private var paths: ArrayList<String> = arrayListOf()
    private var selectedMode: BatchOperationMode = BatchOperationMode.UNIFIED_TIME
    private var targetEpochMs: Long = System.currentTimeMillis()
    private var selectedVideoPreset: VideoSyncPreset = VideoSyncPreset.PRESET_A_START_END_LINKED
    private var selectedFav: FavoriteLocationEntity? = null
    private var selectedDevice: DeviceTemplateEntity? = null
    private var selectedTemplate: MetadataTemplateEntity? = null
    private var pickedLat: Double? = null
    private var pickedLon: Double? = null
    private var runningJob: Job? = null

    private lateinit var modeHeaderTv: TextView
    private lateinit var paramsContainer: LinearLayout
    private lateinit var progressCard: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var progressTv: TextView
    private lateinit var reportTv: TextView

    // Dynamic form references
    private var etDays: EditText? = null
    private var etHours: EditText? = null
    private var etMins: EditText? = null
    private var etSecs: EditText? = null
    private var etStepSec: EditText? = null
    private var cbSyncMtime: CheckBox? = null
    private var cbFillMissing: CheckBox? = null
    private var cbCleanGps: CheckBox? = null
    private var cbCleanSerial: CheckBox? = null
    private var cbCleanDevice: CheckBox? = null
    private var cbCleanComment: CheckBox? = null
    private var tvPickedSummary: TextView? = null

    private val mapLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            pickedLat = res.data!!.getDoubleExtra(MapPickerActivity.EXTRA_LAT, Double.NaN).takeIf { !it.isNaN() }
            pickedLon = res.data!!.getDoubleExtra(MapPickerActivity.EXTRA_LON, Double.NaN).takeIf { !it.isNaN() }
            selectedFav = null
            if (pickedLat != null && pickedLon != null) {
                tvPickedSummary?.text = "地图坐标：${CoordinateConverter.formatDecimal(pickedLat!!, pickedLon!!)}"
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mgr = MetadataManager.getInstance(this)
        batchManager = BatchEditManager(mgr)
        paths = intent.getStringArrayListExtra(EXTRA_PATHS) ?: arrayListOf()
        val modeName = intent.getStringExtra(EXTRA_INITIAL_MODE)
        selectedMode = BatchOperationMode.entries.firstOrNull { it.name == modeName } ?: BatchOperationMode.UNIFIED_TIME

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getProperBackgroundColor())
        }
        MetadataUiKit.applyEdgeToEdgePadding(root)

        root.addView(MetadataUiKit.makeToolbar(this, "批量元数据编辑", "已选中 ${paths.size} 个文件"))

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = MetadataUiKit.dp(this@BatchMetadataActivity, 14)
            setPadding(p, p, p, p)
        }

        // Mode picker card
        val modeCard = MetadataUiKit.makeCard(this, "批量处理模式")
        modeHeaderTv = TextView(this).apply {
            textSize = 14f
            setTextColor(getProperTextColor())
            setPadding(0, 0, 0, MetadataUiKit.dp(this@BatchMetadataActivity, 8))
        }
        modeCard.addView(modeHeaderTv)
        modeCard.addView(MetadataUiKit.makeActionButton(this, "切换批量模式 (共 11 种)", filled = true) {
            val modes = BatchOperationMode.entries
            AlertDialog.Builder(this)
                .setTitle("选择批量处理模式")
                .setSingleChoiceItems(modes.map { "${it.titleZh}\n${it.descZh}" }.toTypedArray(), modes.indexOf(selectedMode)) { d, w ->
                    selectedMode = modes[w]
                    rebuildModeParams()
                    d.dismiss()
                }
                .show()
        })
        body.addView(modeCard)

        paramsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(paramsContainer)

        val execRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        execRow.addView(MetadataUiKit.makeActionButton(this, "预览前 50 项变更") { previewBatch() })
        execRow.addView(MetadataUiKit.makeActionButton(this, "开始批量执行", filled = true) { startBatch() })
        body.addView(execRow)

        progressCard = MetadataUiKit.makeCard(this, "执行进度与结果报告").apply { visibility = View.GONE }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        progressTv = TextView(this).apply { textSize = 13f; setTextColor(getProperTextColor()) }
        val ctrlRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        ctrlRow.addView(MetadataUiKit.makeActionButton(this, "暂停 / 继续") { batchManager.togglePause() })
        ctrlRow.addView(MetadataUiKit.makeActionButton(this, "中止任务") { batchManager.cancel() })
        reportTv = TextView(this).apply { textSize = 12f; setTextColor(MetadataUiKit.mutedTextColor(this@BatchMetadataActivity)) }
        progressCard.addView(progressBar)
        progressCard.addView(progressTv)
        progressCard.addView(ctrlRow)
        progressCard.addView(reportTv)
        body.addView(progressCard)

        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(body)
        })
        setContentView(root)
        rebuildModeParams()
        observeProgress()
    }

    private fun observeProgress() {
        lifecycleScope.launch {
            batchManager.progress.collect { p ->
                if (p.total <= 0) return@collect
                progressCard.visibility = View.VISIBLE
                progressBar.progress = ((p.processed * 100) / p.total).coerceIn(0, 100)
                val stateLabel = when {
                    p.isCancelled -> "已中止"
                    p.isFinished -> "已完成"
                    p.isPaused -> "已暂停"
                    else -> "处理中：${p.currentFileName}"
                }
                progressTv.text = "$stateLabel (${p.processed}/${p.total})\n成功 ${p.succeeded} · 跳过 ${p.skipped} · 失败 ${p.failed}" +
                    if (!p.isFinished && p.etaSeconds > 0) " · 预计剩余 ${p.etaSeconds}s" else ""
                if (p.isFinished) {
                    val failLines = p.results.filter { !it.success }.take(10).joinToString("\n") { "✗ ${it.fileName}: ${it.message}" }
                    reportTv.text = "批次号：${p.batchTaskId}（可在“修改历史”中整批撤销）\n" +
                        if (failLines.isNotBlank()) "失败明细：\n$failLines" else "全部有效文件已无损处理完成。"
                    setResult(Activity.RESULT_OK)
                }
            }
        }
    }

    private fun rebuildModeParams() {
        modeHeaderTv.text = "${selectedMode.titleZh}\n${selectedMode.descZh}"
        paramsContainer.removeAllViews()
        val card = MetadataUiKit.makeCard(this, "参数设置")

        cbSyncMtime = CheckBox(this).apply { text = "同时同步文件修改时间 (mtime)"; isChecked = true; setTextColor(getProperTextColor()) }
        cbFillMissing = CheckBox(this).apply { text = "仅补全空白字段（保留已有值）"; isChecked = false; setTextColor(getProperTextColor()) }

        when (selectedMode) {
            BatchOperationMode.UNIFIED_TIME, BatchOperationMode.SEQUENTIAL_TIME -> {
                val tv = TextView(this).apply {
                    text = "目标时间：${TimeSyncEngine.formatDisplayDateTime(targetEpochMs)}"
                    textSize = 13f; setTextColor(getProperTextColor())
                }
                card.addView(tv)
                card.addView(MetadataUiKit.makeActionButton(this, "选择目标日期时间", filled = true) {
                    MetadataUiKit.showDateTimePicker(this, targetEpochMs) { picked ->
                        targetEpochMs = picked
                        tv.text = "目标时间：${TimeSyncEngine.formatDisplayDateTime(targetEpochMs)}"
                    }
                })
                if (selectedMode == BatchOperationMode.SEQUENTIAL_TIME) {
                    val (stepB, stepE) = MetadataUiKit.makeInputRow(this, "每项递增间隔（秒）", "5", "例如 5 或 60", InputType.TYPE_CLASS_NUMBER)
                    etStepSec = stepE
                    card.addView(stepB)
                }
                card.addView(cbSyncMtime)
            }
            BatchOperationMode.TIME_OFFSET -> {
                val signedNum = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
                val (dB, dE) = MetadataUiKit.makeInputRow(this, "偏移天数（可填负数）", "0", "例如 -1 或 2", signedNum)
                val (hB, hE) = MetadataUiKit.makeInputRow(this, "偏移小时（如时区差 +8 或 -8）", "0", "例如 8 或 -8", signedNum)
                val (mB, mE) = MetadataUiKit.makeInputRow(this, "偏移分钟", "0", "0", signedNum)
                val (sB, sE) = MetadataUiKit.makeInputRow(this, "偏移秒数", "0", "0", signedNum)
                etDays = dE; etHours = hE; etMins = mE; etSecs = sE
                listOf(dB, hB, mB, sB).forEach { card.addView(it) }
                card.addView(cbSyncMtime)
            }
            BatchOperationMode.VIDEO_DURATION_REPAIR,
            BatchOperationMode.SYNC_FILE_TIME_FROM_META,
            BatchOperationMode.SYNC_META_FROM_FILE_TIME,
            BatchOperationMode.SMART_FIX_FROM_FILENAME -> {
                val tvPreset = TextView(this).apply { text = "视频联动方案：${selectedVideoPreset.titleZh}"; textSize = 13f; setTextColor(getProperTextColor()) }
                card.addView(tvPreset)
                card.addView(MetadataUiKit.makeActionButton(this, "切换视频联动方案") {
                    val all = VideoSyncPreset.entries
                    AlertDialog.Builder(this).setTitle("视频同步方案").setItems(all.map { it.titleZh }.toTypedArray()) { _, w ->
                        selectedVideoPreset = all[w]
                        tvPreset.text = "视频联动方案：${selectedVideoPreset.titleZh}"
                    }.show()
                })
                card.addView(cbSyncMtime)
            }
            BatchOperationMode.SET_LOCATION -> {
                tvPickedSummary = TextView(this).apply { text = "尚未选择目标地点"; textSize = 13f; setTextColor(getProperTextColor()) }
                card.addView(tvPickedSummary)
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(MetadataUiKit.makeActionButton(this, "地图选点", filled = true) {
                    mapLauncher.launch(Intent(this, MapPickerActivity::class.java))
                })
                row.addView(MetadataUiKit.makeActionButton(this, "收藏地点") {
                    lifecycleScope.launch {
                        val favs = mgr.repositories.locations.getAll()
                        if (favs.isEmpty()) { Toast.makeText(this@BatchMetadataActivity, "暂无收藏地点", Toast.LENGTH_SHORT).show(); return@launch }
                        AlertDialog.Builder(this@BatchMetadataActivity).setTitle("选择收藏地点")
                            .setItems(favs.map { "${it.name} (${CoordinateConverter.formatDecimal(it.latitude, it.longitude)})" }.toTypedArray()) { _, w ->
                                selectedFav = favs[w]
                                tvPickedSummary?.text = "收藏地点：${favs[w].name} (${CoordinateConverter.formatDecimal(favs[w].latitude, favs[w].longitude)})"
                            }.show()
                    }
                })
                card.addView(row)
                card.addView(cbFillMissing)
            }
            BatchOperationMode.SET_DEVICE -> {
                tvPickedSummary = TextView(this).apply { text = "尚未选择设备模板"; textSize = 13f; setTextColor(getProperTextColor()) }
                card.addView(tvPickedSummary)
                card.addView(MetadataUiKit.makeActionButton(this, "选择设备模板", filled = true) {
                    lifecycleScope.launch {
                        mgr.repositories.ensureBuiltInDeviceTemplates()
                        val list = mgr.repositories.devices.getAll()
                        AlertDialog.Builder(this@BatchMetadataActivity).setTitle("选择设备模板")
                            .setItems(list.map { it.name }.toTypedArray()) { _, w ->
                                selectedDevice = list[w]
                                tvPickedSummary?.text = "设备模板：${list[w].name}"
                            }.show()
                    }
                })
                card.addView(cbFillMissing)
            }
            BatchOperationMode.APPLY_METADATA_TEMPLATE -> {
                tvPickedSummary = TextView(this).apply { text = "尚未选择元数据模板"; textSize = 13f; setTextColor(getProperTextColor()) }
                card.addView(tvPickedSummary)
                card.addView(MetadataUiKit.makeActionButton(this, "选择元数据模板", filled = true) {
                    lifecycleScope.launch {
                        val list = mgr.repositories.templates.getAll()
                        if (list.isEmpty()) { Toast.makeText(this@BatchMetadataActivity, "暂无元数据模板", Toast.LENGTH_SHORT).show(); return@launch }
                        AlertDialog.Builder(this@BatchMetadataActivity).setTitle("选择元数据模板")
                            .setItems(list.map { it.name }.toTypedArray()) { _, w ->
                                selectedTemplate = list[w]
                                tvPickedSummary?.text = "综合模板：${list[w].name}"
                            }.show()
                    }
                })
                card.addView(cbFillMissing)
            }
            BatchOperationMode.PRIVACY_CLEAN -> {
                cbCleanGps = CheckBox(this).apply { text = "清除 GPS 坐标与海拔"; isChecked = true; setTextColor(getProperTextColor()) }
                cbCleanSerial = CheckBox(this).apply { text = "清除机身/镜头序列号"; isChecked = true; setTextColor(getProperTextColor()) }
                cbCleanComment = CheckBox(this).apply { text = "清除描述与备注"; isChecked = true; setTextColor(getProperTextColor()) }
                cbCleanDevice = CheckBox(this).apply { text = "清除拍摄设备与镜头型号"; isChecked = false; setTextColor(getProperTextColor()) }
                listOf(cbCleanGps, cbCleanSerial, cbCleanComment, cbCleanDevice).forEach { card.addView(it) }
            }
        }
        paramsContainer.addView(card)
    }

    private fun buildRequest(): BatchRequest = BatchRequest(
        paths = paths,
        mode = selectedMode,
        targetEpochMs = targetEpochMs,
        shiftDays = etDays?.text?.toString()?.toIntOrNull() ?: 0,
        shiftHours = etHours?.text?.toString()?.toIntOrNull() ?: 0,
        shiftMinutes = etMins?.text?.toString()?.toIntOrNull() ?: 0,
        shiftSeconds = etSecs?.text?.toString()?.toIntOrNull() ?: 0,
        sequentialStepSec = etStepSec?.text?.toString()?.toLongOrNull()?.coerceAtLeast(1L) ?: 5L,
        videoPreset = selectedVideoPreset,
        syncFileMtime = cbSyncMtime?.isChecked ?: true,
        fillMissingOnly = cbFillMissing?.isChecked ?: false,
        latitude = pickedLat,
        longitude = pickedLon,
        favoriteLocation = selectedFav,
        deviceTemplate = selectedDevice,
        metadataTemplate = selectedTemplate,
        privacyOptions = PrivacyCleanOptions(
            clearGps = cbCleanGps?.isChecked ?: true,
            clearSerialNumbers = cbCleanSerial?.isChecked ?: true,
            clearCommentsAndDescriptions = cbCleanComment?.isChecked ?: true,
            clearDeviceAndLens = cbCleanDevice?.isChecked ?: false
        ),
        customFilenameRegex = config.customFilenameRegex.takeIf { it.isNotBlank() }
    )

    private fun previewBatch() {
        lifecycleScope.launch {
            val items = batchManager.buildPreview(buildRequest(), maxPreviewCount = 50)
            val text = items.joinToString("\n") {
                if (it.patch != null) "• ${it.fileName}\n   → ${it.summary}"
                else "• ${it.fileName}\n   [跳过] ${it.skipReason}"
            }.ifBlank { "没有待处理文件" }
            AlertDialog.Builder(this@BatchMetadataActivity)
                .setTitle("批量变更预览 (${items.count { it.patch != null }}/${items.size} 项将写入)")
                .setMessage(text)
                .setPositiveButton("关闭", null)
                .show()
        }
    }

    private fun startBatch() {
        if (paths.isEmpty()) {
            Toast.makeText(this, "待处理文件列表为空", Toast.LENGTH_SHORT).show()
            return
        }
        if (runningJob?.isActive == true) {
            Toast.makeText(this, "已有批量任务正在运行", Toast.LENGTH_SHORT).show()
            return
        }
        runningJob = lifecycleScope.launch {
            batchManager.execute(buildRequest())
        }
    }

    companion object {
        const val EXTRA_PATHS = "extra_paths"
        const val EXTRA_INITIAL_MODE = "extra_initial_mode"
    }
}
