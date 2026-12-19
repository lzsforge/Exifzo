package org.fossify.gallery.metadata.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.View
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
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.gallery.activities.SimpleActivity
import org.fossify.gallery.extensions.config
import org.fossify.gallery.metadata.core.FieldUpdate
import org.fossify.gallery.metadata.core.MediaMetadata
import org.fossify.gallery.metadata.core.MetadataEditPatch
import org.fossify.gallery.metadata.core.MetadataManager
import org.fossify.gallery.metadata.gps.CoordinateConverter
import org.fossify.gallery.metadata.gps.CoordinateSystem
import org.fossify.gallery.metadata.photo.ExifRationalFormatter
import org.fossify.gallery.metadata.time.TimeSyncEngine
import org.fossify.gallery.metadata.time.TimezoneEditMode
import org.fossify.gallery.metadata.time.VideoSyncPreset
import java.io.File
import java.util.Locale

/**
 * Full 6-tab professional photo & video metadata editor:
 * Tabs: 常用 | 时间 | 地点 | 设备 | 拍摄参数 | 高级
 * Features: Prev/Next & Save+Next, photo unified time & timezone conversion,
 * video bi-directional Tstart <-> Tend linkage + Presets A..G, map/favorite/clipboard GPS,
 * device template apply, rational shooting params, and pre-save diff preview.
 */
class MetadataEditorActivity : SimpleActivity() {

    private lateinit var mgr: MetadataManager
    private var allPaths: ArrayList<String> = arrayListOf()
    private var currentIndex: Int = 0
    private var currentMeta: MediaMetadata? = null
    private var selectedTab: Int = 0

    // Root views
    private lateinit var tabBarContainer: LinearLayout
    private lateinit var tabContentContainer: LinearLayout
    private lateinit var headerFileTv: TextView
    private lateinit var navRow: LinearLayout

    // Editable state held across tabs
    private var pendingPatch: MetadataEditPatch = MetadataEditPatch()
    private var workingStartEpochMs: Long = System.currentTimeMillis()
    private var workingEndEpochMs: Long = System.currentTimeMillis()
    private var workingOffsetStr: String = TimeSyncEngine.formatOffsetSeconds(TimeSyncEngine.defaultLocalOffsetSeconds())
    private var workingVideoPreset: VideoSyncPreset = VideoSyncPreset.PRESET_A_START_END_LINKED
    private var syncFileMtimeChecked: Boolean = true

    // Input references (rebuilt per file load)
    private var etDto: EditText? = null
    private var etDtd: EditText? = null
    private var etDtm: EditText? = null
    private var etOffset: EditText? = null
    private var etSubSec: EditText? = null
    private var etLat: EditText? = null
    private var etLon: EditText? = null
    private var etAlt: EditText? = null
    private var etLocNote: EditText? = null
    private var etMake: EditText? = null
    private var etModel: EditText? = null
    private var etLensMake: EditText? = null
    private var etLensModel: EditText? = null
    private var etLensSpec: EditText? = null
    private var etBodySerial: EditText? = null
    private var etLensSerial: EditText? = null
    private var etSoftware: EditText? = null
    private var etArtist: EditText? = null
    private var etCopyright: EditText? = null
    private var etDesc: EditText? = null
    private var etComment: EditText? = null
    private var etIso: EditText? = null
    private var etAperture: EditText? = null
    private var etShutter: EditText? = null
    private var etFocal: EditText? = null
    private var etFocal35: EditText? = null
    private var etEv: EditText? = null
    private var etXmpTitle: EditText? = null
    private var etXmpKeywords: EditText? = null
    private var etXmpRating: EditText? = null
    private var etXmpLabel: EditText? = null
    private var tvVideoLinkedSummary: TextView? = null

    private val mapPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            val lat = res.data!!.getDoubleExtra(MapPickerActivity.EXTRA_LAT, Double.NaN)
            val lon = res.data!!.getDoubleExtra(MapPickerActivity.EXTRA_LON, Double.NaN)
            if (!lat.isNaN() && !lon.isNaN()) {
                etLat?.setText(String.format(Locale.US, "%.6f", lat))
                etLon?.setText(String.format(Locale.US, "%.6f", lon))
                pendingPatch = pendingPatch.copy(clearAllGps = false)
                Toast.makeText(this, "已从地图选点填入 WGS-84 坐标", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val tabTitles = listOf("常用", "时间", "地点", "设备", "拍摄参数", "高级")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mgr = MetadataManager.getInstance(this)
        selectedTab = config.lastMetadataEditTab.coerceIn(0, tabTitles.lastIndex)
        workingVideoPreset = VideoSyncPreset.entries.getOrElse(config.lastVideoSyncPreset) {
            VideoSyncPreset.PRESET_A_START_END_LINKED
        }

        val singlePath = intent.getStringExtra(EXTRA_MEDIA_PATH).orEmpty()
        allPaths = intent.getStringArrayListExtra(EXTRA_ALL_PATHS) ?: arrayListOf(singlePath)
        if (allPaths.isEmpty() && singlePath.isNotBlank()) allPaths.add(singlePath)
        currentIndex = intent.getIntExtra(EXTRA_START_INDEX, 0).coerceIn(0, (allPaths.size - 1).coerceAtLeast(0))

        buildShellUi()
        loadCurrentMedia()
    }

    private fun buildShellUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getProperBackgroundColor())
        }
        MetadataUiKit.applyEdgeToEdgePadding(root)

        root.addView(
            MetadataUiKit.makeToolbar(this, "元数据编辑器", null, "保存") {
                triggerSave(advanceNext = false)
            }
        )

        headerFileTv = TextView(this).apply {
            textSize = 13f
            setTextColor(getProperTextColor())
            val p = MetadataUiKit.dp(this@MetadataEditorActivity, 12)
            setPadding(p, MetadataUiKit.dp(this@MetadataEditorActivity, 8), p, MetadataUiKit.dp(this@MetadataEditorActivity, 4))
        }
        root.addView(headerFileTv)

        // Horizontal 6-tab bar
        tabBarContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(MetadataUiKit.dp(this@MetadataEditorActivity, 8), 0, MetadataUiKit.dp(this@MetadataEditorActivity, 8), MetadataUiKit.dp(this@MetadataEditorActivity, 4))
        }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(tabBarContainer)
        })

        // Scrollable form body
        tabContentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = MetadataUiKit.dp(this@MetadataEditorActivity, 12)
            setPadding(p, MetadataUiKit.dp(this@MetadataEditorActivity, 6), p, p)
        }
        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(tabContentContainer)
        })

        // Bottom bar: Prev / Save / Save & Next / Next
        navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val p = MetadataUiKit.dp(this@MetadataEditorActivity, 10)
            setPadding(p, MetadataUiKit.dp(this@MetadataEditorActivity, 6), p, MetadataUiKit.dp(this@MetadataEditorActivity, 8))
            setBackgroundColor(MetadataUiKit.cardBgColor(this@MetadataEditorActivity))
        }
        navRow.addView(MetadataUiKit.makeActionButton(this, "上一张") {
            if (currentIndex > 0) {
                currentIndex--; loadCurrentMedia()
            } else Toast.makeText(this, "已是第一项", Toast.LENGTH_SHORT).show()
        })
        navRow.addView(MetadataUiKit.makeActionButton(this, "保存", filled = true) {
            triggerSave(advanceNext = false)
        })
        if (allPaths.size > 1) {
            navRow.addView(MetadataUiKit.makeActionButton(this, "保存并下一张", filled = true) {
                triggerSave(advanceNext = true)
            })
            navRow.addView(MetadataUiKit.makeActionButton(this, "下一张") {
                if (currentIndex + 1 < allPaths.size) {
                    currentIndex++; loadCurrentMedia()
                } else Toast.makeText(this, "已是最后一项", Toast.LENGTH_SHORT).show()
            })
        }
        root.addView(navRow)
        setContentView(root)
    }

    private fun loadCurrentMedia() {
        val path = allPaths.getOrNull(currentIndex) ?: return
        lifecycleScope.launch {
            val meta = mgr.readMetadata(path, forceRefresh = true)
            currentMeta = meta
            pendingPatch = MetadataEditPatch()
            val primary = meta.primaryCaptureEpochMs() ?: meta.fileTimes.mtimeMs ?: System.currentTimeMillis()
            workingStartEpochMs = primary
            workingEndEpochMs = primary + (meta.videoDurationMs ?: 0L)
            workingOffsetStr = meta.offsetTimeOriginal ?: TimeSyncEngine.formatOffsetSeconds(TimeSyncEngine.defaultLocalOffsetSeconds(primary))

            headerFileTv.text = "[${currentIndex + 1}/${allPaths.size}] ${meta.fileName}  ·  ${meta.format.displayName}" +
                if (meta.specialMedia.badges.isNotEmpty()) "  (${meta.specialMedia.badges.joinToString()})" else ""

            rebuildTabsAndForms(meta)
        }
    }

    private fun rebuildTabsAndForms(meta: MediaMetadata) {
        tabBarContainer.removeAllViews()
        tabTitles.forEachIndexed { idx, label ->
            val btn = MetadataUiKit.makeActionButton(this, label, filled = idx == selectedTab) {
                selectedTab = idx
                config.lastMetadataEditTab = idx
                refreshTabVisibility()
            }
            tabBarContainer.addView(btn)
        }

        tabContentContainer.removeAllViews()

        // Build all 6 tab panels upfront so inputs keep user edits while switching tabs
        val panels = listOf(
            buildCommonPanel(meta),
            buildTimePanel(meta),
            buildLocationPanel(meta),
            buildDevicePanel(meta),
            buildShootingPanel(meta),
            buildAdvancedPanel(meta)
        )
        panels.forEachIndexed { idx, view ->
            view.tag = "tab_panel_$idx"
            tabContentContainer.addView(view)
        }
        refreshTabVisibility()
    }

    private fun refreshTabVisibility() {
        for (i in 0 until tabBarContainer.childCount) {
            val v = tabBarContainer.getChildAt(i)
            val isSel = i == selectedTab
            v.alpha = if (isSel) 1f else 0.7f
        }
        for (i in 0 until tabContentContainer.childCount) {
            tabContentContainer.getChildAt(i).visibility = if (i == selectedTab) View.VISIBLE else View.GONE
        }
    }

    private fun buildCommonPanel(meta: MediaMetadata): LinearLayout {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val quickCard = MetadataUiKit.makeCard(this, "常用快捷操作")
        val quickRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        quickRow.addView(MetadataUiKit.makeActionButton(this, "智能修复时间") {
            MetadataUiKit.showSmartTimeFixDialog(this, lifecycleScope, meta.path) { loadCurrentMedia() }
        })
        quickRow.addView(MetadataUiKit.makeActionButton(this, "隐私脱敏") {
            MetadataUiKit.showPrivacyCleanDialog(this, lifecycleScope, meta.path, false) { loadCurrentMedia() }
        })
        quickRow.addView(MetadataUiKit.makeActionButton(this, "套用元数据模板") {
            pickAndApplyMetadataTemplate()
        })
        quickCard.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(quickRow)
        })
        panel.addView(quickCard)

        val infoCard = MetadataUiKit.makeCard(this, "核心摘要")
        val off = TimeSyncEngine.defaultLocalOffsetSeconds()
        infoCard.addView(MetadataUiKit.makeKeyValueRow(this, "主拍摄时间", meta.primaryCaptureEpochMs()?.let { TimeSyncEngine.formatDisplayDateTime(it, off) } ?: "（空）"))
        infoCard.addView(MetadataUiKit.makeKeyValueRow(this, "位置", if (meta.latitude != null && meta.longitude != null) CoordinateConverter.formatDecimal(meta.latitude, meta.longitude) else "（无 GPS）"))
        infoCard.addView(MetadataUiKit.makeKeyValueRow(this, "设备", listOfNotNull(meta.make, meta.model).joinToString(" ").ifBlank { "（空）" }))
        infoCard.addView(MetadataUiKit.makeKeyValueRow(this, "写入策略", meta.capability.notesZh))
        if (meta.specialMedia.warnings.isNotEmpty()) {
            infoCard.addView(TextView(this).apply {
                text = meta.specialMedia.warnings.joinToString("\n") { "⚠ $it" }
                textSize = 12f
                setTextColor(Color.parseColor("#E65100"))
            })
        }
        panel.addView(infoCard)
        return panel
    }

    private fun buildTimePanel(meta: MediaMetadata): LinearLayout {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val syncCb = CheckBox(this).apply {
            text = "同步更新文件修改时间 (mtime)"
            isChecked = syncFileMtimeChecked
            setTextColor(getProperTextColor())
            setOnCheckedChangeListener { _, checked -> syncFileMtimeChecked = checked }
        }

        if (!meta.isVideo) {
            val photoCard = MetadataUiKit.makeCard(this, "照片多字段时间同步（EXIF + 时区 + GPS UTC + XMP）")
            val (dtoBox, dtoEt) = MetadataUiKit.makeInputRow(this, "拍摄时间 DateTimeOriginal", meta.dateTimeOriginal, "yyyy:MM:dd HH:mm:ss")
            val (dtdBox, dtdEt) = MetadataUiKit.makeInputRow(this, "数字化时间 DateTimeDigitized", meta.dateTimeDigitized, "yyyy:MM:dd HH:mm:ss")
            val (dtmBox, dtmEt) = MetadataUiKit.makeInputRow(this, "EXIF 修改时间 DateTime", meta.dateTimeModifiedExif, "yyyy:MM:dd HH:mm:ss")
            val (offBox, offEt) = MetadataUiKit.makeInputRow(this, "时区偏移 OffsetTimeOriginal", meta.offsetTimeOriginal ?: workingOffsetStr, "+08:00")
            val (subBox, subEt) = MetadataUiKit.makeInputRow(this, "原始亚秒 SubSecTimeOriginal", meta.subSecTimeOriginal, "例如 123")
            etDto = dtoEt; etDtd = dtdEt; etDtm = dtmEt; etOffset = offEt; etSubSec = subEt

            val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            btnRow.addView(MetadataUiKit.makeActionButton(this, "选择日期时间并统一同步", filled = true) {
                val offSec = TimeSyncEngine.parseOffsetStringToSeconds(offEt.text.toString()) ?: TimeSyncEngine.defaultLocalOffsetSeconds()
                MetadataUiKit.showDateTimePicker(this, workingStartEpochMs, offSec) { picked ->
                    workingStartEpochMs = picked
                    val u = TimeSyncEngine.buildUnifiedPhotoTimes(picked, offSec)
                    dtoEt.setText(u.dateTimeOriginal)
                    dtdEt.setText(u.dateTimeDigitized)
                    dtmEt.setText(u.dateTimeModified)
                    offEt.setText(u.offsetString)
                    pendingPatch = pendingPatch.copy(
                        gpsDateStamp = FieldUpdate.Set(u.gpsDateStamp),
                        gpsTimeStamp = FieldUpdate.Set(u.gpsTimeStamp),
                        xmpCreateDate = FieldUpdate.Set(u.xmpCreateDate),
                        mediaStoreDateTakenMs = FieldUpdate.Set(u.mediaStoreDateTakenMs)
                    )
                }
            })
            btnRow.addView(MetadataUiKit.makeActionButton(this, "时区转换") {
                showTimezoneConvertDialog(dtoEt, dtdEt, dtmEt, offEt)
            })
            photoCard.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(btnRow) })
            photoCard.addView(dtoBox); photoCard.addView(dtdBox); photoCard.addView(dtmBox)
            photoCard.addView(offBox); photoCard.addView(subBox)
            photoCard.addView(syncCb)
            panel.addView(photoCard)
        } else {
            val vidCard = MetadataUiKit.makeCard(this, "视频智能开始 / 结束双向联动引擎")
            val durMs = meta.videoDurationMs ?: 0L
            vidCard.addView(MetadataUiKit.makeKeyValueRow(this, "真实视频时长", TimeSyncEngine.formatDurationReadable(durMs) + " (${durMs}ms)"))

            tvVideoLinkedSummary = TextView(this).apply {
                textSize = 13f
                setTextColor(getProperTextColor())
                setPadding(0, MetadataUiKit.dp(this@MetadataEditorActivity, 6), 0, MetadataUiKit.dp(this@MetadataEditorActivity, 8))
            }
            vidCard.addView(tvVideoLinkedSummary)

            val (offBox, offEt) = MetadataUiKit.makeInputRow(this, "QuickTime 时区偏移", workingOffsetStr, "+08:00")
            etOffset = offEt

            val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            btnRow.addView(MetadataUiKit.makeActionButton(this, "修改开始时间 Tstart", filled = true) {
                val offSec = TimeSyncEngine.parseOffsetStringToSeconds(offEt.text.toString()) ?: TimeSyncEngine.defaultLocalOffsetSeconds()
                MetadataUiKit.showDateTimePicker(this, workingStartEpochMs, offSec) { pickedStart ->
                    applyVideoLinkedTime(fromStart = true, anchorMs = pickedStart, durationMs = durMs, offSec = offSec)
                }
            })
            btnRow.addView(MetadataUiKit.makeActionButton(this, "修改结束时间 Tend") {
                val offSec = TimeSyncEngine.parseOffsetStringToSeconds(offEt.text.toString()) ?: TimeSyncEngine.defaultLocalOffsetSeconds()
                MetadataUiKit.showDateTimePicker(this, workingEndEpochMs, offSec) { pickedEnd ->
                    applyVideoLinkedTime(fromStart = false, anchorMs = pickedEnd, durationMs = durMs, offSec = offSec)
                }
            })
            btnRow.addView(MetadataUiKit.makeActionButton(this, "切换联动方案 (A~G)") {
                val presets = VideoSyncPreset.entries
                AlertDialog.Builder(this)
                    .setTitle("选择视频时间同步预设方案")
                    .setSingleChoiceItems(presets.map { "${it.titleZh}\n${it.descZh}" }.toTypedArray(), presets.indexOf(workingVideoPreset)) { dlg, which ->
                        workingVideoPreset = presets[which]
                        config.lastVideoSyncPreset = which
                        val offSec = TimeSyncEngine.parseOffsetStringToSeconds(offEt.text.toString()) ?: TimeSyncEngine.defaultLocalOffsetSeconds()
                        applyVideoLinkedTime(fromStart = true, anchorMs = workingStartEpochMs, durationMs = durMs, offSec = offSec)
                        dlg.dismiss()
                    }
                    .show()
            })
            vidCard.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(btnRow) })
            vidCard.addView(offBox)
            vidCard.addView(syncCb)
            updateVideoSummaryText(durMs)
            panel.addView(vidCard)
        }

        val honestCard = MetadataUiKit.makeCard(this, "文件系统时间说明")
        honestCard.addView(TextView(this).apply {
            text = meta.fileTimes.birthTimeHonestNote
            textSize = 12f
            setTextColor(MetadataUiKit.mutedTextColor(this@MetadataEditorActivity))
        })
        panel.addView(honestCard)
        return panel
    }

    private fun applyVideoLinkedTime(fromStart: Boolean, anchorMs: Long, durationMs: Long, offSec: Int) {
        val bundle = if (fromStart) TimeSyncEngine.computeVideoTimesFromStart(anchorMs, durationMs, offSec, workingVideoPreset)
        else TimeSyncEngine.computeVideoTimesFromEnd(anchorMs, durationMs, offSec, workingVideoPreset)
        workingStartEpochMs = bundle.startEpochMs
        workingEndEpochMs = bundle.endEpochMs
        pendingPatch = pendingPatch.copy(
            videoCreateEpochMs = FieldUpdate.Set(bundle.mediaCreateEpochMs),
            videoModifyEpochMs = FieldUpdate.Set(bundle.mediaModifyEpochMs),
            videoTrackCreateEpochMs = FieldUpdate.Set(bundle.trackCreateEpochMs),
            videoTrackModifyEpochMs = FieldUpdate.Set(bundle.trackModifyEpochMs),
            quickTimeCreationDateIso = FieldUpdate.Set(bundle.quickTimeCreationIso),
            xmpCreateDate = FieldUpdate.Set(bundle.quickTimeCreationIso),
            videoSyncPresetUsed = workingVideoPreset,
            fileMtimeMs = if (syncFileMtimeChecked && bundle.fileMtimeMs != null) FieldUpdate.Set(bundle.fileMtimeMs) else FieldUpdate.Unchanged,
            mediaStoreDateTakenMs = FieldUpdate.Set(bundle.mediaStoreDateTakenMs)
        )
        updateVideoSummaryText(durationMs)
    }

    private fun updateVideoSummaryText(durationMs: Long) {
        val offSec = TimeSyncEngine.parseOffsetStringToSeconds(etOffset?.text?.toString()) ?: TimeSyncEngine.defaultLocalOffsetSeconds()
        tvVideoLinkedSummary?.text = "当前方案：${workingVideoPreset.titleZh}\n" +
            "开始时间 Tstart：${TimeSyncEngine.formatDisplayDateTime(workingStartEpochMs, offSec)}\n" +
            "结束时间 Tend：  ${TimeSyncEngine.formatDisplayDateTime(workingEndEpochMs, offSec)}  (相差 ${TimeSyncEngine.formatDurationReadable(durationMs)})"
    }

    private fun showTimezoneConvertDialog(dtoEt: EditText, dtdEt: EditText, dtmEt: EditText, offEt: EditText) {
        val modes = TimezoneEditMode.entries
        val (tzBox, tzInput) = MetadataUiKit.makeInputRow(this, "目标时区偏移（如 +09:00 / -05:00）", "+08:00")
        tzBox.setPadding(MetadataUiKit.dp(this, 18), MetadataUiKit.dp(this, 10), MetadataUiKit.dp(this, 18), 0)
        var chosenMode = 0
        AlertDialog.Builder(this)
            .setTitle("时区转换")
            .setSingleChoiceItems(modes.map { it.labelZh }.toTypedArray(), 0) { _, w -> chosenMode = w }
            .setView(tzBox)
            .setNegativeButton("取消", null)
            .setPositiveButton("应用转换") { _, _ ->
                val targetSec = TimeSyncEngine.parseOffsetStringToSeconds(tzInput.text.toString())
                if (targetSec == null) {
                    Toast.makeText(this, "目标时区格式无效", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val converted = TimeSyncEngine.convertTimezone(
                    dtoEt.text.toString(),
                    offEt.text.toString().takeIf { it.isNotBlank() },
                    targetSec,
                    modes[chosenMode]
                )
                if (converted == null) {
                    Toast.makeText(this, "转换失败：请确保拍摄时间及原时区格式有效", Toast.LENGTH_LONG).show()
                } else {
                    dtoEt.setText(converted.first)
                    dtdEt.setText(converted.first)
                    dtmEt.setText(converted.first)
                    offEt.setText(converted.second)
                    Toast.makeText(this, "已转换为 ${converted.first} (${converted.second})", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun buildLocationPanel(meta: MediaMetadata): LinearLayout {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val card = MetadataUiKit.makeCard(this, "GPS 坐标与地点管理（EXIF 标准 WGS-84）")

        val (latBox, latEt) = MetadataUiKit.makeInputRow(this, "纬度 Latitude (WGS-84)", meta.latitude?.let { String.format(Locale.US, "%.6f", it) }, "例如 39.904200", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED)
        val (lonBox, lonEt) = MetadataUiKit.makeInputRow(this, "经度 Longitude (WGS-84)", meta.longitude?.let { String.format(Locale.US, "%.6f", it) }, "例如 116.407400", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED)
        val (altBox, altEt) = MetadataUiKit.makeInputRow(this, "海拔 Altitude (米)", meta.altitudeMeters?.let { String.format(Locale.US, "%.1f", it) }, "可选，例如 45.0", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED)
        val (noteBox, noteEt) = MetadataUiKit.makeInputRow(this, "地点名称 / 备注 (XMP)", meta.locationNote, "例如：杭州西湖")
        etLat = latEt; etLon = lonEt; etAlt = altEt; etLocNote = noteEt

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(MetadataUiKit.makeActionButton(this, "地图选点", filled = true) {
            val intent = Intent(this, MapPickerActivity::class.java).apply {
                putExtra(MapPickerActivity.EXTRA_LAT, latEt.text.toString().toDoubleOrNull() ?: 39.9042)
                putExtra(MapPickerActivity.EXTRA_LON, lonEt.text.toString().toDoubleOrNull() ?: 116.4074)
            }
            mapPickerLauncher.launch(intent)
        })
        btnRow.addView(MetadataUiKit.makeActionButton(this, "从收藏地点选择") {
            pickFavoriteLocation(latEt, lonEt, altEt, noteEt)
        })
        btnRow.addView(MetadataUiKit.makeActionButton(this, "解析剪贴板链接/坐标") {
            val raw = MetadataUiKit.readClipboardText(this)
            val pt = raw?.let { CoordinateConverter.parseClipboardOrUrlToWgs84(it) }
            if (pt != null) {
                latEt.setText(String.format(Locale.US, "%.6f", pt.latitude))
                lonEt.setText(String.format(Locale.US, "%.6f", pt.longitude))
                pt.altitude?.let { altEt.setText(String.format(Locale.US, "%.1f", it)) }
                pendingPatch = pendingPatch.copy(clearAllGps = false)
                Toast.makeText(this, "已识别：${pt.sourceNote}", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "剪贴板未包含可识别的高德/百度/腾讯/Google/OSM 链接或经纬度", Toast.LENGTH_LONG).show()
            }
        })
        btnRow.addView(MetadataUiKit.makeActionButton(this, "坐标系转换 (GCJ02/BD09→WGS84)") {
            val la = latEt.text.toString().toDoubleOrNull()
            val lo = lonEt.text.toString().toDoubleOrNull()
            if (la == null || lo == null) {
                Toast.makeText(this, "请先输入经纬度数值", Toast.LENGTH_SHORT).show()
                return@makeActionButton
            }
            val systems = listOf(CoordinateSystem.GCJ02, CoordinateSystem.BD09)
            AlertDialog.Builder(this)
                .setTitle("当前输入坐标属于哪种坐标系？")
                .setItems(systems.map { it.labelZh }.toTypedArray()) { _, w ->
                    val (wLat, wLon) = CoordinateConverter.toWgs84(la, lo, systems[w])
                    latEt.setText(String.format(Locale.US, "%.6f", wLat))
                    lonEt.setText(String.format(Locale.US, "%.6f", wLon))
                    Toast.makeText(this, "已转换为 WGS-84 标准坐标", Toast.LENGTH_SHORT).show()
                }
                .show()
        })
        btnRow.addView(MetadataUiKit.makeActionButton(this, "清除 GPS") {
            latEt.setText(""); lonEt.setText(""); altEt.setText("")
            pendingPatch = pendingPatch.copy(clearAllGps = true)
            Toast.makeText(this, "已标记保存时清除全部 GPS 信息", Toast.LENGTH_SHORT).show()
        })

        card.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(btnRow) })
        card.addView(latBox); card.addView(lonBox); card.addView(altBox); card.addView(noteBox)
        panel.addView(card)
        return panel
    }

    private fun pickFavoriteLocation(latEt: EditText, lonEt: EditText, altEt: EditText, noteEt: EditText) {
        lifecycleScope.launch {
            val favs = mgr.repositories.locations.getAll()
            if (favs.isEmpty()) {
                Toast.makeText(this@MetadataEditorActivity, "暂无收藏地点，可在“元数据工具 → 地点管理”中添加", Toast.LENGTH_LONG).show()
                return@launch
            }
            AlertDialog.Builder(this@MetadataEditorActivity)
                .setTitle("选择收藏地点")
                .setItems(favs.map { "${it.name} [${it.groupName}]\n${CoordinateConverter.formatDecimal(it.latitude, it.longitude)}" }.toTypedArray()) { _, w ->
                    val f = favs[w]
                    latEt.setText(String.format(Locale.US, "%.6f", f.latitude))
                    lonEt.setText(String.format(Locale.US, "%.6f", f.longitude))
                    f.altitude?.let { altEt.setText(String.format(Locale.US, "%.1f", it)) }
                    noteEt.setText(f.name)
                    pendingPatch = pendingPatch.copy(clearAllGps = false)
                    lifecycleScope.launch { mgr.repositories.locations.markUsed(f.id) }
                }
                .show()
        }
    }

    private fun buildDevicePanel(meta: MediaMetadata): LinearLayout {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val card = MetadataUiKit.makeCard(this, "拍摄设备、镜头与版权信息")
        card.addView(MetadataUiKit.makeActionButton(this, "套用设备模板（含内置相机库）", filled = true) {
            pickDeviceTemplate()
        })

        val (makeB, makeE) = MetadataUiKit.makeInputRow(this, "设备制造商 Make", meta.make)
        val (modelB, modelE) = MetadataUiKit.makeInputRow(this, "设备型号 Model", meta.model)
        val (lmB, lmE) = MetadataUiKit.makeInputRow(this, "镜头制造商 LensMake", meta.lensMake)
        val (lmodB, lmodE) = MetadataUiKit.makeInputRow(this, "镜头型号 LensModel", meta.lensModel)
        val (lspecB, lspecE) = MetadataUiKit.makeInputRow(this, "镜头规格 LensSpecification", meta.lensSpecification)
        val (bserB, bserE) = MetadataUiKit.makeInputRow(this, "相机序列号 BodySerialNumber", meta.bodySerialNumber)
        val (lserB, lserE) = MetadataUiKit.makeInputRow(this, "镜头序列号 LensSerialNumber", meta.lensSerialNumber)
        val (softB, softE) = MetadataUiKit.makeInputRow(this, "软件版本 Software", meta.software)
        val (artB, artE) = MetadataUiKit.makeInputRow(this, "作者 Artist", meta.artist)
        val (copyB, copyE) = MetadataUiKit.makeInputRow(this, "版权 Copyright", meta.copyright)
        val (descB, descE) = MetadataUiKit.makeInputRow(this, "图片描述 ImageDescription", meta.imageDescription)
        val (commB, commE) = MetadataUiKit.makeInputRow(this, "用户备注 UserComment", meta.userComment)

        etMake = makeE; etModel = modelE; etLensMake = lmE; etLensModel = lmodE; etLensSpec = lspecE
        etBodySerial = bserE; etLensSerial = lserE; etSoftware = softE; etArtist = artE
        etCopyright = copyE; etDesc = descE; etComment = commE

        listOf(makeB, modelB, lmB, lmodB, lspecB, bserB, lserB, softB, artB, copyB, descB, commB).forEach { card.addView(it) }
        panel.addView(card)
        return panel
    }

    private fun pickDeviceTemplate() {
        lifecycleScope.launch {
            mgr.repositories.ensureBuiltInDeviceTemplates()
            val list = mgr.repositories.devices.getAll()
            AlertDialog.Builder(this@MetadataEditorActivity)
                .setTitle("选择设备模板")
                .setItems(list.map { "${it.name}\n${it.make} ${it.model}" }.toTypedArray()) { _, w ->
                    val d = list[w]
                    etMake?.setText(d.make); etModel?.setText(d.model)
                    etLensMake?.setText(d.lensMake); etLensModel?.setText(d.lensModel)
                    etLensSpec?.setText(d.lensSpecification)
                    if (d.software.isNotBlank()) etSoftware?.setText(d.software)
                    if (d.artist.isNotBlank()) etArtist?.setText(d.artist)
                    if (d.copyright.isNotBlank()) etCopyright?.setText(d.copyright)
                    lifecycleScope.launch { mgr.repositories.devices.markUsed(d.id) }
                    Toast.makeText(this@MetadataEditorActivity, "已填充模板：${d.name}", Toast.LENGTH_SHORT).show()
                }
                .show()
        }
    }

    private fun buildShootingPanel(meta: MediaMetadata): LinearLayout {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val card = MetadataUiKit.makeCard(this, "专业拍摄参数（自动转换为标准 EXIF 有理数）")
        if (meta.isVideo) {
            card.addView(TextView(this).apply {
                text = "当前为视频文件，主要编码参数（编码/帧率/码率）为只读容器信息；下方 EXIF 曝光参数仅适用于照片格式。"
                textSize = 13f
                setTextColor(MetadataUiKit.mutedTextColor(this@MetadataEditorActivity))
            })
            panel.addView(card)
            return panel
        }

        val (isoB, isoE) = MetadataUiKit.makeInputRow(this, "ISO 感光度", meta.iso?.toString(), "例如 100", InputType.TYPE_CLASS_NUMBER)
        val (fB, fE) = MetadataUiKit.makeInputRow(this, "光圈 FNumber", meta.fNumber?.let { ExifRationalFormatter.formatAperture(it) }, "支持 f/1.8 或 1.8")
        val (shB, shE) = MetadataUiKit.makeInputRow(this, "快门速度 / 曝光时间", meta.exposureTimeSeconds?.let { ExifRationalFormatter.formatShutterSpeed(it) }, "支持 1/250 s 或 0.004")
        val (flB, flE) = MetadataUiKit.makeInputRow(this, "焦距 FocalLength", meta.focalLengthMm?.let { ExifRationalFormatter.formatFocalLength(it) }, "支持 35 mm 或 6.7")
        val (fl35B, fl35E) = MetadataUiKit.makeInputRow(this, "等效 35mm 焦距", meta.focalLength35mm?.toString(), "例如 50", InputType.TYPE_CLASS_NUMBER)
        val (evB, evE) = MetadataUiKit.makeInputRow(this, "曝光补偿 ExposureBias", meta.exposureBiasEv?.let { ExifRationalFormatter.formatEvBias(it) }, "支持 -0.3 EV 或 +1.0")

        etIso = isoE; etAperture = fE; etShutter = shE; etFocal = flE; etFocal35 = fl35E; etEv = evE
        listOf(isoB, fB, shB, flB, fl35B, evB).forEach { card.addView(it) }
        panel.addView(card)
        return panel
    }

    private fun buildAdvancedPanel(meta: MediaMetadata): LinearLayout {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val card = MetadataUiKit.makeCard(this, "XMP 标签、评分与高级字段")
        val (titleB, titleE) = MetadataUiKit.makeInputRow(this, "XMP 标题 (dc:title)", meta.xmpTitle)
        val (kwB, kwE) = MetadataUiKit.makeInputRow(this, "XMP 关键词 (逗号分隔)", meta.xmpKeywords.joinToString(", "), "例如 胶片, 旅行, 东京")
        val (ratB, ratE) = MetadataUiKit.makeInputRow(this, "XMP 评分 (0~5)", meta.xmpRating?.toString(), "0 到 5", InputType.TYPE_CLASS_NUMBER)
        val (lblB, lblE) = MetadataUiKit.makeInputRow(this, "XMP 颜色标签", meta.xmpLabel, "例如 Red / Yellow / Green")

        etXmpTitle = titleE; etXmpKeywords = kwE; etXmpRating = ratE; etXmpLabel = lblE
        listOf(titleB, kwB, ratB, lblB).forEach { card.addView(it) }
        panel.addView(card)
        return panel
    }

    private fun pickAndApplyMetadataTemplate() {
        lifecycleScope.launch {
            val list = mgr.repositories.templates.getAll()
            if (list.isEmpty()) {
                Toast.makeText(this@MetadataEditorActivity, "暂无元数据模板，请先在“元数据工具 → 元数据模板”中创建", Toast.LENGTH_LONG).show()
                return@launch
            }
            AlertDialog.Builder(this@MetadataEditorActivity)
                .setTitle("应用元数据模板")
                .setItems(list.map { "${it.name}\n${it.description}" }.toTypedArray()) { _, w ->
                    val tpl = list[w]
                    val p = org.fossify.gallery.metadata.database.MetadataRepositories.decodeTemplateToPatch(tpl)
                    (p.make as? FieldUpdate.Set)?.let { etMake?.setText(it.value) }
                    (p.model as? FieldUpdate.Set)?.let { etModel?.setText(it.value) }
                    (p.lensMake as? FieldUpdate.Set)?.let { etLensMake?.setText(it.value) }
                    (p.lensModel as? FieldUpdate.Set)?.let { etLensModel?.setText(it.value) }
                    (p.artist as? FieldUpdate.Set)?.let { etArtist?.setText(it.value) }
                    (p.copyright as? FieldUpdate.Set)?.let { etCopyright?.setText(it.value) }
                    (p.imageDescription as? FieldUpdate.Set)?.let { etDesc?.setText(it.value) }
                    (p.xmpKeywords as? FieldUpdate.Set)?.let { etXmpKeywords?.setText(it.value.joinToString(", ")) }
                    (p.latitude as? FieldUpdate.Set)?.let { etLat?.setText(String.format(Locale.US, "%.6f", it.value)) }
                    (p.longitude as? FieldUpdate.Set)?.let { etLon?.setText(String.format(Locale.US, "%.6f", it.value)) }
                    (p.offsetTimeOriginal as? FieldUpdate.Set)?.let { etOffset?.setText(it.value) }
                    lifecycleScope.launch { mgr.repositories.templates.markUsed(tpl.id) }
                    Toast.makeText(this@MetadataEditorActivity, "已加载模板：${tpl.name}（点击保存后写入）", Toast.LENGTH_SHORT).show()
                }
                .show()
        }
    }

    private fun collectPatch(meta: MediaMetadata): MetadataEditPatch {
        fun strDiff(orig: String?, et: EditText?): FieldUpdate<String> {
            val cur = et?.text?.toString()?.trim() ?: return FieldUpdate.Unchanged
            val o = orig?.trim().orEmpty()
            return when {
                cur == o -> FieldUpdate.Unchanged
                cur.isEmpty() -> FieldUpdate.Clear
                else -> FieldUpdate.Set(cur)
            }
        }

        var p = pendingPatch.copy(
            make = strDiff(meta.make, etMake),
            model = strDiff(meta.model, etModel),
            lensMake = strDiff(meta.lensMake, etLensMake),
            lensModel = strDiff(meta.lensModel, etLensModel),
            lensSpecification = strDiff(meta.lensSpecification, etLensSpec),
            bodySerialNumber = strDiff(meta.bodySerialNumber, etBodySerial),
            lensSerialNumber = strDiff(meta.lensSerialNumber, etLensSerial),
            software = strDiff(meta.software, etSoftware),
            artist = strDiff(meta.artist, etArtist),
            copyright = strDiff(meta.copyright, etCopyright),
            imageDescription = strDiff(meta.imageDescription, etDesc),
            userComment = strDiff(meta.userComment, etComment),
            locationNote = strDiff(meta.locationNote, etLocNote),
            xmpTitle = strDiff(meta.xmpTitle, etXmpTitle),
            xmpLabel = strDiff(meta.xmpLabel, etXmpLabel)
        )

        if (!meta.isVideo) {
            val dtoUpd = strDiff(meta.dateTimeOriginal, etDto)
            val dtdUpd = strDiff(meta.dateTimeDigitized, etDtd)
            val dtmUpd = strDiff(meta.dateTimeModifiedExif, etDtm)
            val offUpd = strDiff(meta.offsetTimeOriginal, etOffset)
            val subUpd = strDiff(meta.subSecTimeOriginal, etSubSec)
            p = p.copy(
                dateTimeOriginal = dtoUpd,
                dateTimeDigitized = dtdUpd,
                dateTimeModifiedExif = dtmUpd,
                offsetTimeOriginal = offUpd,
                offsetTimeDigitized = offUpd,
                offsetTime = offUpd,
                subSecTimeOriginal = subUpd
            )
            if (syncFileMtimeChecked && dtoUpd is FieldUpdate.Set) {
                val epoch = TimeSyncEngine.parseExifDateTimeToEpochMs(dtoUpd.value, (offUpd as? FieldUpdate.Set)?.value ?: meta.offsetTimeOriginal)
                if (epoch != null) p = p.copy(fileMtimeMs = FieldUpdate.Set(epoch), mediaStoreDateTakenMs = FieldUpdate.Set(epoch))
            }

            // Shooting params
            val isoRaw = etIso?.text?.toString()?.trim().orEmpty()
            val isoVal = isoRaw.toIntOrNull()
            if (isoVal != meta.iso) p = p.copy(iso = isoVal?.let { FieldUpdate.Set(it) } ?: if (isoRaw.isEmpty() && meta.iso != null) FieldUpdate.Clear else FieldUpdate.Unchanged)

            val fVal = etAperture?.text?.toString()?.let { ExifRationalFormatter.parseAperture(it) }
            if (fVal != null && fVal != meta.fNumber) p = p.copy(fNumber = FieldUpdate.Set(fVal))

            val shVal = etShutter?.text?.toString()?.let { ExifRationalFormatter.parseShutterSpeed(it) }
            if (shVal != null && shVal != meta.exposureTimeSeconds) p = p.copy(exposureTimeSeconds = FieldUpdate.Set(shVal))

            val flVal = etFocal?.text?.toString()?.let { ExifRationalFormatter.parseFocalLength(it) }
            if (flVal != null && flVal != meta.focalLengthMm) p = p.copy(focalLengthMm = FieldUpdate.Set(flVal))

            val fl35Val = etFocal35?.text?.toString()?.trim()?.toIntOrNull()
            if (fl35Val != null && fl35Val != meta.focalLength35mm) p = p.copy(focalLength35mm = FieldUpdate.Set(fl35Val))

            val evVal = etEv?.text?.toString()?.let { ExifRationalFormatter.parseEvBias(it) }
            if (evVal != null && evVal != meta.exposureBiasEv) p = p.copy(exposureBiasEv = FieldUpdate.Set(evVal))
        }

        // GPS
        if (!p.clearAllGps) {
            val lat = etLat?.text?.toString()?.trim()?.toDoubleOrNull()
            val lon = etLon?.text?.toString()?.trim()?.toDoubleOrNull()
            val alt = etAlt?.text?.toString()?.trim()?.toDoubleOrNull()
            if (lat != null && lon != null && (lat != meta.latitude || lon != meta.longitude)) {
                p = p.copy(latitude = FieldUpdate.Set(lat), longitude = FieldUpdate.Set(lon))
            }
            if (alt != meta.altitudeMeters && alt != null) {
                p = p.copy(altitudeMeters = FieldUpdate.Set(alt))
            }
        }

        // XMP Keywords & Rating
        val kwList = etXmpKeywords?.text?.toString().orEmpty()
            .split(",", "，", ";", "；").map { it.trim() }.filter { it.isNotEmpty() }
        if (kwList != meta.xmpKeywords) {
            p = p.copy(xmpKeywords = if (kwList.isEmpty()) FieldUpdate.Clear else FieldUpdate.Set(kwList))
        }
        val rat = etXmpRating?.text?.toString()?.trim()?.toIntOrNull()?.coerceIn(0, 5)
        if (rat != null && rat != meta.xmpRating) {
            p = p.copy(xmpRating = FieldUpdate.Set(rat))
        }
        return p
    }

    private fun triggerSave(advanceNext: Boolean) {
        val meta = currentMeta ?: return
        val patch = collectPatch(meta)
        if (!patch.hasAnyMetadataChange()) {
            Toast.makeText(this, "尚未修改任何字段", Toast.LENGTH_SHORT).show()
            if (advanceNext && currentIndex + 1 < allPaths.size) {
                currentIndex++; loadCurrentMedia()
            }
            return
        }
        MetadataUiKit.validateAndPreviewSave(this, File(meta.path), meta, patch) { confirmedPatch ->
            lifecycleScope.launch {
                val res = mgr.writeMetadata(meta.path, confirmedPatch)
                if (res.success) {
                    val sidecarHint = if (res.wroteToSidecar) "（已写入伴随 .xmp）" else "（无损校验通过）"
                    Toast.makeText(this@MetadataEditorActivity, "保存成功 $sidecarHint", Toast.LENGTH_SHORT).show()
                    setResult(Activity.RESULT_OK)
                    if (advanceNext && currentIndex + 1 < allPaths.size) {
                        currentIndex++; loadCurrentMedia()
                    } else {
                        loadCurrentMedia()
                    }
                } else {
                    AlertDialog.Builder(this@MetadataEditorActivity)
                        .setTitle("写入失败")
                        .setMessage(res.errorMessage ?: "未知错误")
                        .setPositiveButton("确定", null)
                        .show()
                }
            }
        }
    }

    companion object {
        const val EXTRA_MEDIA_PATH = "extra_media_path"
        const val EXTRA_ALL_PATHS = "extra_all_paths"
        const val EXTRA_START_INDEX = "extra_start_index"
    }
}
