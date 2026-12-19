package org.fossify.gallery.metadata.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.LifecycleCoroutineScope
import kotlinx.coroutines.launch
import org.fossify.gallery.metadata.core.MediaMetadata
import org.fossify.gallery.metadata.core.MetadataManager
import org.fossify.gallery.metadata.database.DeviceTemplateEntity
import org.fossify.gallery.metadata.database.FavoriteLocationEntity
import org.fossify.gallery.metadata.gps.CoordinateConverter
import org.fossify.gallery.metadata.photo.ExifRationalFormatter
import org.fossify.gallery.metadata.time.TimeInferenceEngine
import org.fossify.gallery.metadata.time.TimeSyncEngine

/**
 * Full multi-source metadata inspector dialog with direct quick actions (edit, smart fix,
 * copy/paste, save favorite location, save device template, privacy clean, share clean copy).
 */
object MetadataViewerDialog {

    fun show(
        activity: Activity,
        scope: LifecycleCoroutineScope,
        path: String,
        allPaths: ArrayList<String>? = null,
        currentIndex: Int = 0,
        onMetadataUpdated: () -> Unit = {}
    ) {
        scope.launch {
            val mgr = MetadataManager.getInstance(activity)
            val meta = mgr.readMetadata(path, forceRefresh = true)
            val report = TimeInferenceEngine.analyze(meta)
            val favs = try { mgr.repositories.locations.getAll() } catch (_: Exception) { emptyList() }
            val matchedFav = if (meta.latitude != null && meta.longitude != null) {
                favs.firstOrNull {
                    CoordinateConverter.distanceMeters(meta.latitude, meta.longitude, it.latitude, it.longitude) <= it.matchRadiusMeters
                }
            } else null

            val root = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                val p = MetadataUiKit.dp(activity, 14)
                setPadding(p, p, p, p)
            }

            // Quick action strip
            var dialogRef: AlertDialog? = null
            val actionsRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            actionsRow.addView(MetadataUiKit.makeActionButton(activity, "编辑元数据", filled = true) {
                dialogRef?.dismiss()
                val intent = Intent(activity, MetadataEditorActivity::class.java).apply {
                    putExtra(MetadataEditorActivity.EXTRA_MEDIA_PATH, path)
                    if (!allPaths.isNullOrEmpty()) {
                        putStringArrayListExtra(MetadataEditorActivity.EXTRA_ALL_PATHS, allPaths)
                        putExtra(MetadataEditorActivity.EXTRA_START_INDEX, currentIndex)
                    }
                }
                activity.startActivity(intent)
            })
            actionsRow.addView(MetadataUiKit.makeActionButton(activity, "智能修复") {
                dialogRef?.dismiss()
                MetadataUiKit.showSmartTimeFixDialog(activity, scope, path, onMetadataUpdated)
            })
            actionsRow.addView(MetadataUiKit.makeActionButton(activity, "复制") {
                MetadataUiKit.showCopyMetadataDialog(activity, meta)
            })
            actionsRow.addView(MetadataUiKit.makeActionButton(activity, "粘贴") {
                MetadataUiKit.showPasteMetadataDialog(activity, scope, path, onMetadataUpdated)
            })
            actionsRow.addView(MetadataUiKit.makeActionButton(activity, "脱敏清理") {
                dialogRef?.dismiss()
                MetadataUiKit.showPrivacyCleanDialog(activity, scope, path, false, onMetadataUpdated)
            })
            actionsRow.addView(MetadataUiKit.makeActionButton(activity, "分享干净副本") {
                dialogRef?.dismiss()
                MetadataUiKit.showPrivacyCleanDialog(activity, scope, path, true, onMetadataUpdated)
            })
            root.addView(HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                addView(actionsRow)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = MetadataUiKit.dp(activity, 10) }
            })

            // Overview & format capability card
            val basicCard = MetadataUiKit.makeCard(activity, "文件与格式能力（长按任意行可复制）")
            basicCard.addView(MetadataUiKit.makeKeyValueRow(activity, "文件名", meta.fileName))
            basicCard.addView(MetadataUiKit.makeKeyValueRow(activity, "路径", meta.path))
            basicCard.addView(MetadataUiKit.makeKeyValueRow(activity, "大小", MetadataUiKit.formatFileSize(meta.fileSizeBytes)))
            basicCard.addView(MetadataUiKit.makeKeyValueRow(activity, "格式", "${meta.format.displayName} · ${meta.capability.notesZh}"))
            if (meta.width != null && meta.height != null) {
                basicCard.addView(MetadataUiKit.makeKeyValueRow(activity, "分辨率", "${meta.width} × ${meta.height}"))
            }
            if (meta.specialMedia.badges.isNotEmpty()) {
                basicCard.addView(MetadataUiKit.makeKeyValueRow(activity, "特殊媒体识别", meta.specialMedia.badges.joinToString(" · ")))
            }
            if (meta.hasSidecarXmp) {
                basicCard.addView(MetadataUiKit.makeKeyValueRow(activity, "伴随 XMP", "已存在同目录 .xmp 文件"))
            }
            root.addView(basicCard)

            // Anomalies banner if any
            if (report.anomalies.isNotEmpty()) {
                val warnCard = MetadataUiKit.makeCard(activity, "⚠ 检测到 ${report.anomalies.size} 项元数据异常")
                report.anomalies.forEach { a ->
                    warnCard.addView(TextView(activity).apply {
                        text = "• ${a.type.labelZh}\n  ${a.detail}\n  建议：${a.suggestedFix}"
                        textSize = 12f
                        setTextColor(Color.parseColor("#E65100"))
                        setPadding(0, MetadataUiKit.dp(activity, 3), 0, MetadataUiKit.dp(activity, 5))
                    })
                }
                root.addView(warnCard)
            }

            // Multi-source time card
            val off = TimeSyncEngine.defaultLocalOffsetSeconds()
            val timeCard = MetadataUiKit.makeCard(activity, "多来源时间信息")
            if (!meta.isVideo) {
                timeCard.addView(MetadataUiKit.makeKeyValueRow(activity, "拍摄时间 (DTO)", meta.dateTimeOriginal ?: "（无）"))
                timeCard.addView(MetadataUiKit.makeKeyValueRow(activity, "数字化时间", meta.dateTimeDigitized ?: "（无）"))
                timeCard.addView(MetadataUiKit.makeKeyValueRow(activity, "EXIF 修改时间", meta.dateTimeModifiedExif ?: "（无）"))
                timeCard.addView(MetadataUiKit.makeKeyValueRow(activity, "拍摄时区偏移", meta.offsetTimeOriginal ?: "（未设置）"))
                if (!meta.subSecTimeOriginal.isNullOrBlank()) {
                    timeCard.addView(MetadataUiKit.makeKeyValueRow(activity, "原始亚秒", ".${meta.subSecTimeOriginal}"))
                }
                if (!meta.gpsDateStamp.isNullOrBlank() || !meta.gpsTimeStamp.isNullOrBlank()) {
                    timeCard.addView(MetadataUiKit.makeKeyValueRow(activity, "GPS UTC 时间", "${meta.gpsDateStamp ?: ""} ${meta.gpsTimeStamp ?: ""}".trim()))
                }
            } else {
                timeCard.addView(MetadataUiKit.makeKeyValueRow(activity, "视频时长", meta.videoDurationMs?.let { TimeSyncEngine.formatDurationReadable(it) } ?: "（未知）"))
                timeCard.addView(MetadataUiKit.makeKeyValueRow(activity, "QuickTime CreationDate", meta.quickTimeCreationDateRaw ?: "（无）"))
                timeCard.addView(MetadataUiKit.makeKeyValueRow(activity, "容器创建 (mvhd)", meta.videoCreateEpochMs?.let { TimeSyncEngine.formatDisplayDateTime(it, off) } ?: "（无）"))
                timeCard.addView(MetadataUiKit.makeKeyValueRow(activity, "容器修改 (mvhd)", meta.videoModifyEpochMs?.let { TimeSyncEngine.formatDisplayDateTime(it, off) } ?: "（无）"))
                if (meta.tracks.isNotEmpty()) {
                    timeCard.addView(MetadataUiKit.makeKeyValueRow(activity, "轨道数", "${meta.tracks.size} 条 (${meta.tracks.joinToString("/") { it.trackType }})"))
                }
            }
            if (!meta.xmpCreateDate.isNullOrBlank()) {
                timeCard.addView(MetadataUiKit.makeKeyValueRow(activity, "XMP CreateDate", meta.xmpCreateDate))
            }
            timeCard.addView(MetadataUiKit.makeKeyValueRow(activity, "MediaStore DATE_TAKEN", meta.mediaStoreTimes.dateTakenMs?.let { TimeSyncEngine.formatDisplayDateTime(it, off) } ?: "（无）"))
            timeCard.addView(MetadataUiKit.makeKeyValueRow(activity, "文件修改时间 (mtime)", meta.fileTimes.mtimeMs?.let { TimeSyncEngine.formatDisplayDateTime(it, off) } ?: "（无）"))
            timeCard.addView(MetadataUiKit.makeKeyValueRow(activity, "文件创建时间 (Birth)", meta.fileTimes.birthTimeMs?.let { TimeSyncEngine.formatDisplayDateTime(it, off) } ?: "系统不可读写"))
            root.addView(timeCard)

            // GPS card
            val gpsCard = MetadataUiKit.makeCard(activity, "GPS 位置信息")
            if (meta.latitude != null && meta.longitude != null) {
                gpsCard.addView(MetadataUiKit.makeKeyValueRow(activity, "WGS-84 坐标", CoordinateConverter.formatDecimal(meta.latitude, meta.longitude)))
                gpsCard.addView(MetadataUiKit.makeKeyValueRow(activity, "度分秒 (DMS)", CoordinateConverter.formatDms(meta.latitude, meta.longitude)))
                val (gLat, gLon) = CoordinateConverter.wgs84ToGcj02(meta.latitude, meta.longitude)
                gpsCard.addView(MetadataUiKit.makeKeyValueRow(activity, "GCJ-02 (高德/腾讯)", CoordinateConverter.formatDecimal(gLat, gLon)))
                if (meta.altitudeMeters != null) {
                    gpsCard.addView(MetadataUiKit.makeKeyValueRow(activity, "海拔", String.format("%.1f m", meta.altitudeMeters)))
                }
                if (matchedFav != null) {
                    gpsCard.addView(MetadataUiKit.makeKeyValueRow(activity, "匹配收藏地点", "${matchedFav.name} (${matchedFav.groupName})"))
                }
                gpsCard.addView(MetadataUiKit.makeActionButton(activity, "收藏当前地点") {
                    saveLocationQuickly(activity, scope, mgr, meta)
                })
            } else {
                gpsCard.addView(TextView(activity).apply {
                    text = "该文件暂无 GPS 坐标信息"
                    textSize = 13f
                    setTextColor(MetadataUiKit.mutedTextColor(activity))
                })
            }
            root.addView(gpsCard)

            // Device & shooting params card
            val devCard = MetadataUiKit.makeCard(activity, "设备与拍摄参数")
            devCard.addView(MetadataUiKit.makeKeyValueRow(activity, "制造商 / 型号", listOfNotNull(meta.make, meta.model).joinToString(" ").ifBlank { "（无）" }))
            if (!meta.lensModel.isNullOrBlank() || !meta.lensMake.isNullOrBlank()) {
                devCard.addView(MetadataUiKit.makeKeyValueRow(activity, "镜头", listOfNotNull(meta.lensMake, meta.lensModel).joinToString(" ")))
            }
            if (!meta.software.isNullOrBlank()) devCard.addView(MetadataUiKit.makeKeyValueRow(activity, "软件", meta.software))
            if (!meta.artist.isNullOrBlank()) devCard.addView(MetadataUiKit.makeKeyValueRow(activity, "作者", meta.artist))
            if (!meta.copyright.isNullOrBlank()) devCard.addView(MetadataUiKit.makeKeyValueRow(activity, "版权", meta.copyright))
            if (!meta.imageDescription.isNullOrBlank()) devCard.addView(MetadataUiKit.makeKeyValueRow(activity, "描述", meta.imageDescription))
            if (!meta.userComment.isNullOrBlank()) devCard.addView(MetadataUiKit.makeKeyValueRow(activity, "备注", meta.userComment))
            if (!meta.isVideo) {
                val params = listOfNotNull(
                    meta.focalLengthMm?.let { ExifRationalFormatter.formatFocalLength(it) },
                    meta.fNumber?.let { ExifRationalFormatter.formatAperture(it) },
                    meta.exposureTimeSeconds?.let { ExifRationalFormatter.formatShutterSpeed(it) },
                    meta.iso?.let { "ISO $it" },
                    meta.exposureBiasEv?.let { ExifRationalFormatter.formatEvBias(it) }
                )
                if (params.isNotEmpty()) {
                    devCard.addView(MetadataUiKit.makeKeyValueRow(activity, "曝光组合", params.joinToString(" · ")))
                }
            } else {
                val vidInfo = listOfNotNull(
                    meta.videoCodec?.let { "视频: $it" },
                    meta.audioCodec?.let { "音频: $it" },
                    meta.videoFrameRate?.let { String.format("%.1f fps", it) },
                    meta.videoBitrateBps?.let { "${it / 1000} kbps" }
                )
                if (vidInfo.isNotEmpty()) {
                    devCard.addView(MetadataUiKit.makeKeyValueRow(activity, "编码规格", vidInfo.joinToString(" · ")))
                }
            }
            if (meta.xmpKeywords.isNotEmpty()) {
                devCard.addView(MetadataUiKit.makeKeyValueRow(activity, "关键词", meta.xmpKeywords.joinToString(", ")))
            }
            if (!meta.make.isNullOrBlank() || !meta.model.isNullOrBlank()) {
                devCard.addView(MetadataUiKit.makeActionButton(activity, "存为设备模板") {
                    scope.launch {
                        val name = listOfNotNull(meta.make, meta.model).joinToString(" ").ifBlank { "自定义设备" }
                        mgr.repositories.devices.insert(
                            DeviceTemplateEntity(
                                name = name,
                                make = meta.make.orEmpty(),
                                model = meta.model.orEmpty(),
                                lensMake = meta.lensMake.orEmpty(),
                                lensModel = meta.lensModel.orEmpty(),
                                lensSpecification = meta.lensSpecification.orEmpty(),
                                software = meta.software.orEmpty(),
                                artist = meta.artist.orEmpty(),
                                copyright = meta.copyright.orEmpty()
                            )
                        )
                        Toast.makeText(activity, "已保存设备模板：$name", Toast.LENGTH_SHORT).show()
                    }
                })
            }
            root.addView(devCard)

            dialogRef = AlertDialog.Builder(activity)
                .setTitle("完整元数据详情")
                .setView(ScrollView(activity).apply { addView(root) })
                .setPositiveButton("关闭", null)
                .show()
        }
    }

    private fun saveLocationQuickly(
        activity: Activity,
        scope: LifecycleCoroutineScope,
        mgr: MetadataManager,
        meta: MediaMetadata
    ) {
        val lat = meta.latitude ?: return
        val lon = meta.longitude ?: return
        val (box, etName) = MetadataUiKit.makeInputRow(activity, "地点名称", meta.locationNote ?: "常用拍摄点", "例如：西湖断桥")
        box.setPadding(MetadataUiKit.dp(activity, 18), MetadataUiKit.dp(activity, 10), MetadataUiKit.dp(activity, 18), 0)
        AlertDialog.Builder(activity)
            .setTitle("收藏当前 GPS 地点")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存") { _, _ ->
                val name = etName.text.toString().trim().ifBlank { "未命名地点" }
                scope.launch {
                    mgr.repositories.locations.insert(
                        FavoriteLocationEntity(
                            name = name,
                            latitude = lat,
                            longitude = lon,
                            altitude = meta.altitudeMeters
                        )
                    )
                    Toast.makeText(activity, "已收藏地点：$name", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }
}
