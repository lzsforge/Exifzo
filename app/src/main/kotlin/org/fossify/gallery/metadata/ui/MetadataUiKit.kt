package org.fossify.gallery.metadata.ui

import android.app.Activity
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.LifecycleCoroutineScope
import kotlinx.coroutines.launch
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.gallery.BuildConfig
import org.fossify.gallery.metadata.core.CopyMetadataScope
import org.fossify.gallery.metadata.core.FieldUpdate
import org.fossify.gallery.metadata.core.MediaMetadata
import org.fossify.gallery.metadata.core.MetadataClipboard
import org.fossify.gallery.metadata.core.MetadataDiffItem
import org.fossify.gallery.metadata.core.MetadataEditPatch
import org.fossify.gallery.metadata.core.MetadataManager
import org.fossify.gallery.metadata.privacy.PrivacyCleanOptions
import org.fossify.gallery.metadata.privacy.PrivacyCleaner
import org.fossify.gallery.metadata.time.TimeInferenceEngine
import org.fossify.gallery.metadata.time.TimeSyncEngine
import org.fossify.gallery.metadata.time.VideoSyncPreset
import org.fossify.gallery.metadata.validation.MetadataValidator
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.util.Calendar
import java.util.Locale

object MetadataUiKit {

    fun dp(ctx: Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    fun applyEdgeToEdgePadding(root: View) {
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    fun isDarkBg(bg: Int): Boolean {
        val lum = 0.299 * Color.red(bg) + 0.587 * Color.green(bg) + 0.114 * Color.blue(bg)
        return lum < 128
    }

    fun cardBgColor(ctx: Context): Int {
        val bg = ctx.getProperBackgroundColor()
        return if (isDarkBg(bg)) Color.argb(255, 36, 40, 46) else Color.argb(255, 244, 246, 249)
    }

    fun mutedTextColor(ctx: Context): Int {
        val tc = ctx.getProperTextColor()
        return Color.argb(175, Color.red(tc), Color.green(tc), Color.blue(tc))
    }

    fun makeToolbar(
        activity: Activity,
        titleText: String,
        subtitleText: String? = null,
        trailingActionLabel: String? = null,
        onTrailingAction: (() -> Unit)? = null
    ): LinearLayout {
        val primary = activity.getProperPrimaryColor()
        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(primary)
            setPadding(dp(activity, 8), dp(activity, 10), dp(activity, 12), dp(activity, 10))
            elevation = dp(activity, 4).toFloat()
        }
        val backBtn = TextView(activity).apply {
            text = "←"
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            minWidth = dp(activity, 48)
            minHeight = dp(activity, 48)
            contentDescription = "返回"
            setOnClickListener { activity.finish() }
        }
        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(activity, 4)
            }
        }
        val titleTv = TextView(activity).apply {
            text = titleText
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
        }
        titleCol.addView(titleTv)
        if (!subtitleText.isNullOrBlank()) {
            titleCol.addView(TextView(activity).apply {
                text = subtitleText
                textSize = 12f
                setTextColor(Color.argb(215, 255, 255, 255))
                maxLines = 1
            })
        }
        bar.addView(backBtn)
        bar.addView(titleCol)
        if (trailingActionLabel != null && onTrailingAction != null) {
            bar.addView(TextView(activity).apply {
                text = trailingActionLabel
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                minWidth = dp(activity, 48)
                minHeight = dp(activity, 48)
                setPadding(dp(activity, 12), dp(activity, 8), dp(activity, 12), dp(activity, 8))
                setOnClickListener { onTrailingAction() }
            })
        }
        return bar
    }

    fun makeCard(ctx: Context, title: String? = null): LinearLayout {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val d = dp(ctx, 14)
            setPadding(d, d, d, d)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(ctx, 12)
            }
            background = GradientDrawable().apply {
                setColor(cardBgColor(ctx))
                cornerRadius = dp(ctx, 12).toFloat()
            }
        }
        if (!title.isNullOrBlank()) {
            card.addView(TextView(ctx).apply {
                text = title
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ctx.getProperPrimaryColor())
                setPadding(0, 0, 0, dp(ctx, 8))
            })
        }
        return card
    }

    fun makeSectionHeader(ctx: Context, title: String): TextView = TextView(ctx).apply {
        text = title
        textSize = 13f
        setTypeface(null, Typeface.BOLD)
        setTextColor(ctx.getProperPrimaryColor())
        setPadding(dp(ctx, 4), dp(ctx, 8), dp(ctx, 4), dp(ctx, 6))
    }

    fun makeActionButton(
        ctx: Context,
        label: String,
        filled: Boolean = false,
        onClick: () -> Unit
    ): Button = Button(ctx).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        minHeight = dp(ctx, 48)
        setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8))
        val primary = ctx.getProperPrimaryColor()
        if (filled) {
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(primary)
                cornerRadius = dp(ctx, 10).toFloat()
            }
        } else {
            setTextColor(ctx.getProperTextColor())
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(dp(ctx, 1), primary)
                cornerRadius = dp(ctx, 10).toFloat()
            }
        }
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = dp(ctx, 8)
            bottomMargin = dp(ctx, 6)
        }
        setOnClickListener { onClick() }
    }

    fun makeInputRow(
        ctx: Context,
        label: String,
        initialValue: String?,
        hintText: String = "",
        inputType: Int = InputType.TYPE_CLASS_TEXT
    ): Pair<LinearLayout, EditText> {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(ctx, 10) }
        }
        box.addView(TextView(ctx).apply {
            text = label
            textSize = 12f
            setTextColor(mutedTextColor(ctx))
            setPadding(0, 0, 0, dp(ctx, 3))
        })
        val et = EditText(ctx).apply {
            setText(initialValue.orEmpty())
            hint = hintText
            this.inputType = inputType
            textSize = 14f
            minHeight = dp(ctx, 48)
            setTextColor(ctx.getProperTextColor())
            setHintTextColor(mutedTextColor(ctx))
            setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
            background = GradientDrawable().apply {
                setColor(ctx.getProperBackgroundColor())
                setStroke(dp(ctx, 1), Color.argb(90, 128, 128, 128))
                cornerRadius = dp(ctx, 8).toFloat()
            }
        }
        box.addView(et)
        return box to et
    }

    fun makeKeyValueRow(
        ctx: Context,
        label: String,
        value: String,
        onClick: (() -> Unit)? = null,
        onLongClickCopy: Boolean = true
    ): LinearLayout {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ctx, 40)
            setPadding(dp(ctx, 4), dp(ctx, 6), dp(ctx, 4), dp(ctx, 6))
        }
        row.addView(TextView(ctx).apply {
            text = label
            textSize = 13f
            setTextColor(mutedTextColor(ctx))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.42f)
        })
        row.addView(TextView(ctx).apply {
            text = value
            textSize = 13f
            setTextColor(ctx.getProperTextColor())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.58f)
        })
        if (onClick != null) row.setOnClickListener { onClick() }
        if (onLongClickCopy) {
            row.setOnLongClickListener {
                copyText(ctx, label, value)
                true
            }
        }
        return row
    }

    fun copyText(ctx: Context, label: String, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(ctx, "已复制：$label", Toast.LENGTH_SHORT).show()
    }

    fun readClipboardText(ctx: Context): String? {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        return clip.getItemAt(0)?.coerceToText(ctx)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun showDateTimePicker(
        ctx: Context,
        initialEpochMs: Long,
        offsetSeconds: Int = TimeSyncEngine.defaultLocalOffsetSeconds(initialEpochMs),
        onPicked: (Long) -> Unit
    ) {
        val odt = Instant.ofEpochMilli(initialEpochMs).atOffset(ZoneOffset.ofTotalSeconds(offsetSeconds))
        DatePickerDialog(ctx, { _, y, m, d ->
            TimePickerDialog(ctx, { _, h, min ->
                val picked = java.time.LocalDateTime.of(y, m + 1, d, h, min, odt.second)
                    .toInstant(ZoneOffset.ofTotalSeconds(offsetSeconds)).toEpochMilli()
                onPicked(picked)
            }, odt.hour, odt.minute, true).show()
        }, odt.year, odt.monthValue - 1, odt.dayOfMonth).show()
    }

    fun showDiffPreviewDialog(
        ctx: Context,
        diffs: List<MetadataDiffItem>,
        warnings: List<String>,
        onConfirm: (saveAsCopy: Boolean) -> Unit
    ) {
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 18), dp(ctx, 12), dp(ctx, 18), dp(ctx, 8))
        }
        if (warnings.isNotEmpty()) {
            container.addView(TextView(ctx).apply {
                text = warnings.joinToString("\n") { "⚠ $it" }
                textSize = 12f
                setTextColor(Color.parseColor("#E65100"))
                setPadding(0, 0, 0, dp(ctx, 10))
            })
        }
        if (diffs.isEmpty()) {
            container.addView(TextView(ctx).apply {
                text = "未检测到字段变化，无需保存。"
                textSize = 14f
            })
        } else {
            diffs.forEach { d ->
                container.addView(TextView(ctx).apply {
                    text = "• ${d.fieldLabel}\n   原值：${d.originalDisplay}\n   新值：${d.newDisplay}"
                    textSize = 13f
                    setPadding(0, dp(ctx, 4), 0, dp(ctx, 4))
                })
            }
        }
        val saveCopyCb = CheckBox(ctx).apply {
            text = "另存为副本（不改动原文件）"
            setPadding(0, dp(ctx, 8), 0, 0)
        }
        container.addView(saveCopyCb)

        val scroll = ScrollView(ctx).apply { addView(container) }
        AlertDialog.Builder(ctx)
            .setTitle("保存前差异预览 (${diffs.size} 项修改)")
            .setView(scroll)
            .setNegativeButton("取消", null)
            .setPositiveButton("确认无损写入") { _, _ -> onConfirm(saveCopyCb.isChecked) }
            .show()
    }

    fun showCopyMetadataDialog(ctx: Context, meta: MediaMetadata) {
        val scopes = CopyMetadataScope.entries
        val labels = scopes.map { it.labelZh }.toTypedArray()
        AlertDialog.Builder(ctx)
            .setTitle("复制元数据到剪贴板")
            .setItems(labels) { _, which ->
                val entry = MetadataClipboard.copyFrom(meta, scopes[which])
                Toast.makeText(ctx, "已复制：${entry.summary}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    fun showPasteMetadataDialog(
        ctx: Context,
        scope: LifecycleCoroutineScope,
        targetPath: String,
        onSaved: () -> Unit = {}
    ) {
        val entry = MetadataClipboard.getLatest()
        if (entry == null) {
            Toast.makeText(ctx, "元数据剪贴板为空，请先在任意照片或视频中执行“复制元数据”", Toast.LENGTH_LONG).show()
            return
        }
        val fillMissingCb = CheckBox(ctx).apply {
            text = "仅补全空白字段（不覆盖已有值）"
            isChecked = true
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 20), dp(ctx, 12), dp(ctx, 20), dp(ctx, 8))
            addView(TextView(ctx).apply {
                text = "来源文件：${entry.sourceFileName}\n包含范围：${entry.summary}"
                textSize = 14f
                setPadding(0, 0, 0, dp(ctx, 10))
            })
            addView(fillMissingCb)
        }
        AlertDialog.Builder(ctx)
            .setTitle("粘贴元数据")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("粘贴写入") { _, _ ->
                scope.launch {
                    val mgr = MetadataManager.getInstance(ctx)
                    val target = mgr.readMetadata(targetPath)
                    val adapted = MetadataClipboard.adaptPatchForTarget(entry.patch, target, fillMissingCb.isChecked)
                    if (!adapted.hasAnyMetadataChange()) {
                        Toast.makeText(ctx, "目标文件对应字段均已有值，未执行修改", Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    val res = mgr.writeMetadata(targetPath, adapted)
                    Toast.makeText(ctx, if (res.success) "元数据粘贴成功（无损）" else "粘贴失败：${res.errorMessage}", Toast.LENGTH_LONG).show()
                    if (res.success) onSaved()
                }
            }
            .show()
    }

    fun showSmartTimeFixDialog(
        ctx: Context,
        scope: LifecycleCoroutineScope,
        path: String,
        onSaved: () -> Unit = {}
    ) {
        scope.launch {
            val mgr = MetadataManager.getInstance(ctx)
            val meta = mgr.readMetadata(path, forceRefresh = true)
            val report = TimeInferenceEngine.analyze(meta)
            val container = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(ctx, 18), dp(ctx, 12), dp(ctx, 18), dp(ctx, 8))
            }
            if (report.anomalies.isNotEmpty()) {
                container.addView(TextView(ctx).apply {
                    text = "检测到 ${report.anomalies.size} 项时间异常：\n" +
                        report.anomalies.joinToString("\n") { "• ${it.type.labelZh}：${it.detail}" }
                    textSize = 12f
                    setTextColor(Color.parseColor("#D84315"))
                    setPadding(0, 0, 0, dp(ctx, 10))
                })
            } else {
                container.addView(TextView(ctx).apply {
                    text = "未发现明显时间异常，仍可从下方候选来源中选择基准时间进行同步。"
                    textSize = 13f
                    setPadding(0, 0, 0, dp(ctx, 10))
                })
            }

            val validCandidates = report.candidates.filter { it.epochMs != null }
            if (validCandidates.isEmpty()) {
                container.addView(TextView(ctx).apply { text = "未能识别到可用的候选时间来源。" })
                AlertDialog.Builder(ctx)
                    .setTitle("智能时间修复")
                    .setView(ScrollView(ctx).apply { addView(container) })
                    .setPositiveButton("关闭", null)
                    .show()
                return@launch
            }

            val syncMtimeCb = CheckBox(ctx).apply {
                text = "同时同步文件修改时间 (mtime)"
                isChecked = true
            }
            var selectedIdx = validCandidates.indexOfFirst { it == report.recommendedCandidate }.coerceAtLeast(0)
            val labels = validCandidates.map {
                "[${it.confidence.labelZh}] ${it.sourceName}\n${it.rawValue}"
            }.toTypedArray()

            AlertDialog.Builder(ctx)
                .setTitle("智能时间修复 (${meta.fileName})")
                .setSingleChoiceItems(labels, selectedIdx) { _, which -> selectedIdx = which }
                .setView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(ctx, 18), dp(ctx, 8), dp(ctx, 18), 0)
                    addView(container)
                    addView(syncMtimeCb)
                })
                .setNegativeButton("取消", null)
                .setPositiveButton("一键修复") { _, _ ->
                    val chosen = validCandidates[selectedIdx]
                    val targetEpoch = chosen.epochMs ?: return@setPositiveButton
                    val off = chosen.offsetSeconds ?: TimeSyncEngine.defaultLocalOffsetSeconds(targetEpoch)
                    scope.launch {
                        val patch = if (meta.isVideo) {
                            val l = TimeSyncEngine.computeVideoTimesFromStart(
                                targetEpoch, meta.videoDurationMs ?: 0L, off, VideoSyncPreset.PRESET_A_START_END_LINKED
                            )
                            MetadataEditPatch(
                                videoCreateEpochMs = FieldUpdate.Set(l.mediaCreateEpochMs),
                                videoModifyEpochMs = FieldUpdate.Set(l.mediaModifyEpochMs),
                                videoTrackCreateEpochMs = FieldUpdate.Set(l.trackCreateEpochMs),
                                videoTrackModifyEpochMs = FieldUpdate.Set(l.trackModifyEpochMs),
                                quickTimeCreationDateIso = FieldUpdate.Set(l.quickTimeCreationIso),
                                xmpCreateDate = FieldUpdate.Set(l.quickTimeCreationIso),
                                fileMtimeMs = if (syncMtimeCb.isChecked && l.fileMtimeMs != null) FieldUpdate.Set(l.fileMtimeMs) else FieldUpdate.Unchanged,
                                mediaStoreDateTakenMs = FieldUpdate.Set(l.mediaStoreDateTakenMs)
                            )
                        } else {
                            val u = TimeSyncEngine.buildUnifiedPhotoTimes(targetEpoch, off)
                            MetadataEditPatch(
                                dateTimeOriginal = FieldUpdate.Set(u.dateTimeOriginal),
                                dateTimeDigitized = FieldUpdate.Set(u.dateTimeDigitized),
                                dateTimeModifiedExif = FieldUpdate.Set(u.dateTimeModified),
                                offsetTimeOriginal = FieldUpdate.Set(u.offsetString),
                                offsetTimeDigitized = FieldUpdate.Set(u.offsetString),
                                offsetTime = FieldUpdate.Set(u.offsetString),
                                gpsDateStamp = FieldUpdate.Set(u.gpsDateStamp),
                                gpsTimeStamp = FieldUpdate.Set(u.gpsTimeStamp),
                                xmpCreateDate = FieldUpdate.Set(u.xmpCreateDate),
                                fileMtimeMs = if (syncMtimeCb.isChecked) FieldUpdate.Set(u.fileMtimeMs) else FieldUpdate.Unchanged,
                                mediaStoreDateTakenMs = FieldUpdate.Set(u.mediaStoreDateTakenMs)
                            )
                        }
                        val res = mgr.writeMetadata(path, patch)
                        Toast.makeText(
                            ctx,
                            if (res.success) "智能修复成功（已无损写入）" else "修复失败：${res.errorMessage}",
                            Toast.LENGTH_LONG
                        ).show()
                        if (res.success) onSaved()
                    }
                }
                .show()
        }
    }

    fun showPrivacyCleanDialog(
        ctx: Context,
        scope: LifecycleCoroutineScope,
        path: String,
        shareCleanCopyDefault: Boolean = false,
        onSaved: () -> Unit = {}
    ) {
        val cbGps = CheckBox(ctx).apply { text = "清除 GPS 经纬度与海拔位置"; isChecked = true }
        val cbSerial = CheckBox(ctx).apply { text = "清除机身/镜头序列号"; isChecked = true }
        val cbComment = CheckBox(ctx).apply { text = "清除备注/描述/标题"; isChecked = true }
        val cbDevice = CheckBox(ctx).apply { text = "清除拍摄设备与镜头型号"; isChecked = false }
        val cbAuthor = CheckBox(ctx).apply { text = "清除作者与版权信息"; isChecked = false }
        val cbKeywords = CheckBox(ctx).apply { text = "清除关键词/评分/颜色标签"; isChecked = false }
        val cbShooting = CheckBox(ctx).apply { text = "清除拍摄参数 (ISO/光圈/快门/焦距)"; isChecked = false }
        val cbTime = CheckBox(ctx).apply { text = "清除拍摄时间（慎选）"; isChecked = false }
        val cbCopy = CheckBox(ctx).apply {
            text = if (shareCleanCopyDefault) "生成脱敏临时副本并直接分享（不改动原图）" else "另存为脱敏副本（保留原文件）"
            isChecked = shareCleanCopyDefault
        }

        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 18), dp(ctx, 10), dp(ctx, 18), dp(ctx, 6))
            listOf(cbGps, cbSerial, cbComment, cbDevice, cbAuthor, cbKeywords, cbShooting, cbTime, cbCopy).forEach { addView(it) }
        }
        AlertDialog.Builder(ctx)
            .setTitle(if (shareCleanCopyDefault) "分享干净副本（脱敏）" else "清除隐私元数据")
            .setView(ScrollView(ctx).apply { addView(box) })
            .setNegativeButton("取消", null)
            .setPositiveButton(if (shareCleanCopyDefault) "生成并分享" else "执行清除") { _, _ ->
                val opts = PrivacyCleanOptions(
                    clearGps = cbGps.isChecked,
                    clearSerialNumbers = cbSerial.isChecked,
                    clearDeviceAndLens = cbDevice.isChecked,
                    clearAuthorAndCopyright = cbAuthor.isChecked,
                    clearCommentsAndDescriptions = cbComment.isChecked,
                    clearKeywordsAndRating = cbKeywords.isChecked,
                    clearShootingParams = cbShooting.isChecked,
                    clearTime = cbTime.isChecked,
                    saveAsCleanCopy = cbCopy.isChecked
                )
                scope.launch {
                    val mgr = MetadataManager.getInstance(ctx)
                    if (shareCleanCopyDefault && cbCopy.isChecked) {
                        val res = mgr.createCleanCopyForShare(path, opts)
                        if (res.success) {
                            shareLocalFile(ctx, File(res.outputPath))
                        } else {
                            Toast.makeText(ctx, res.errorMessage ?: "生成分享副本失败", Toast.LENGTH_LONG).show()
                        }
                    } else {
                        val patch = PrivacyCleaner.buildCleanPatch(opts)
                        val res = mgr.writeMetadata(path, patch)
                        if (res.success) {
                            val after = mgr.readMetadata(res.outputPath, forceRefresh = true)
                            val rem = PrivacyCleaner.verifyCleaned(after, opts)
                            val msg = if (rem.isEmpty()) "清除完成，已校验敏感字段清零" else "已处理，以下字段受格式限制可能残留：${rem.joinToString()}"
                            Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                            onSaved()
                        } else {
                            Toast.makeText(ctx, "清除失败：${res.errorMessage}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .show()
    }

    fun shareLocalFile(ctx: Context, file: File) {
        try {
            val uri = FileProvider.getUriForFile(ctx, "${BuildConfig.APPLICATION_ID}.provider", file)
            val mime = when (file.extension.lowercase(Locale.ROOT)) {
                "mp4", "mov", "m4v", "mkv", "webm", "3gp" -> "video/*"
                else -> "image/*"
            }
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(intent, "分享脱敏副本"))
        } catch (e: Exception) {
            Toast.makeText(ctx, "调用分享失败：${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    fun formatFileSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }

    fun validateAndPreviewSave(
        ctx: Context,
        file: File,
        beforeMeta: MediaMetadata,
        patch: MetadataEditPatch,
        onConfirmed: (MetadataEditPatch) -> Unit
    ) {
        val valRes = MetadataValidator.validateBeforeWrite(file, beforeMeta, patch)
        if (!valRes.isValid) {
            AlertDialog.Builder(ctx)
                .setTitle("写入校验未通过")
                .setMessage(valRes.errors.joinToString("\n") { "• ${it.message}" })
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        val diffs = MetadataValidator.buildDiffItems(beforeMeta, patch)
        showDiffPreviewDialog(ctx, diffs, valRes.warnings.map { it.message }) { saveAsCopy ->
            onConfirmed(patch.copy(saveAsCopy = saveAsCopy))
        }
    }
}
