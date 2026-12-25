package org.fossify.gallery.metadata.ui

import android.content.Intent
import android.os.Bundle
import android.os.Environment
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.fossify.commons.dialogs.FilePickerDialog
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.gallery.activities.SimpleActivity
import org.fossify.gallery.extensions.config
import org.fossify.gallery.metadata.batch.BatchOperationMode
import org.fossify.gallery.metadata.core.MetadataCapabilityRegistry
import java.io.File

/**
 * Independent MetaGallery Tools hub activity (can be hidden in settings without affecting
 * standard gallery browsing).
 */
class MetadataToolsActivity : SimpleActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getProperBackgroundColor())
        }
        MetadataUiKit.applyEdgeToEdgePadding(root)

        root.addView(MetadataUiKit.makeToolbar(this, "元相册 · 元数据工具箱", "纯本地无损处理 · 零网络依赖"))

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = MetadataUiKit.dp(this@MetadataToolsActivity, 14)
            setPadding(p, p, p, p)
        }

        addToolCard(
            body,
            "智能时间与异常信息检测",
            "扫描指定目录中的无拍摄时间、1970/1904 异常、未来时间、视频时长失配、同秒批量重置等问题，一键修复。"
        ) {
            startActivity(Intent(this, AnomalyScannerActivity::class.java))
        }

        addToolCard(
            body,
            "Google Photos Takeout 本地修复",
            "自动匹配 Takeout 导出的 .json / .supplemental-metadata.json / -edited / 46 字符截断文件，将拍摄时间与 GPS 无损写回。"
        ) {
            startActivity(Intent(this, GoogleTakeoutActivity::class.java))
        }

        addToolCard(
            body,
            "常用地点与 GPS 管理",
            "管理常用拍摄地点、分组置顶、离线/在线地图选点、WGS84/GCJ02/BD09 换算，以及 JSON / CSV / GPX 导入导出。"
        ) {
            startActivity(Intent(this, FavoriteLocationsActivity::class.java))
        }

        addToolCard(
            body,
            "设备与镜头模板库",
            "内置 Sony/Fuji/Canon/Nikon/Ricoh/iPhone/Leica 胶片模板，支持自定义常用机身、镜头、作者与版权。"
        ) {
            startActivity(Intent(this, DeviceTemplatesActivity::class.java))
        }

        addToolCard(
            body,
            "综合元数据模板",
            "将设备、地点、时区、作者、版权与关键词打包为模板，单张或批量一键套用。"
        ) {
            startActivity(Intent(this, MetadataTemplatesActivity::class.java))
        }

        addToolCard(
            body,
            "按日期批量重命名（照片 / 视频）",
            "按拍摄时间或文件时间将目录中的照片与视频规范重命名，默认支持 IMG_20250718_083837.jpg / video_20230903_095646.mp4 等多种常用及自定义格式，支持预览与一键撤销。"
        ) {
            val startPath = config.lastFilepickerPath.ifBlank { Environment.getExternalStorageDirectory().absolutePath }
            FilePickerDialog(this, startPath, pickFile = false, showHidden = config.shouldShowHidden, showFAB = false, canAddShowHiddenButton = false) { pickedDir ->
                config.lastFilepickerPath = pickedDir
                val dir = File(pickedDir)
                val files = dir.listFiles()?.filter { it.isFile && MetadataCapabilityRegistry.detectFormat(it) != org.fossify.gallery.metadata.core.MediaFormat.UNKNOWN }
                    ?.sortedBy { it.name }
                    ?.map { it.absolutePath }
                    ?: emptyList()
                if (files.isEmpty()) {
                    Toast.makeText(this, "该目录下未发现可识别的媒体文件", Toast.LENGTH_SHORT).show()
                } else {
                    startActivity(Intent(this, DateRenameActivity::class.java).apply {
                        putStringArrayListExtra(DateRenameActivity.EXTRA_PATHS, ArrayList(files))
                    })
                }
            }
        }

        addToolCard(
            body,
            "选择目录快速批量处理",
            "直接选取任意本地相册目录，对其中的照片和视频执行统一时间、时间偏移、位置写入或隐私脱敏。"
        ) {
            val startPath = config.lastFilepickerPath.ifBlank { Environment.getExternalStorageDirectory().absolutePath }
            FilePickerDialog(this, startPath, pickFile = false, showHidden = config.shouldShowHidden, showFAB = false, canAddShowHiddenButton = false) { pickedDir ->
                config.lastFilepickerPath = pickedDir
                val dir = File(pickedDir)
                val files = dir.listFiles()?.filter { it.isFile && MetadataCapabilityRegistry.detectFormat(it) != org.fossify.gallery.metadata.core.MediaFormat.UNKNOWN }
                    ?.sortedBy { it.name }
                    ?.map { it.absolutePath }
                    ?: emptyList()
                if (files.isEmpty()) {
                    Toast.makeText(this, "该目录下未发现可识别的媒体文件", Toast.LENGTH_SHORT).show()
                } else {
                    startActivity(Intent(this, BatchMetadataActivity::class.java).apply {
                        putStringArrayListExtra(BatchMetadataActivity.EXTRA_PATHS, ArrayList(files))
                        putExtra(BatchMetadataActivity.EXTRA_INITIAL_MODE, BatchOperationMode.SMART_FIX_FROM_FILENAME.name)
                    })
                }
            }
        }

        addToolCard(
            body,
            "修改历史与备份恢复",
            "查看所有单张与批量修改记录，支持按单条或按批次一键无损撤销，管理完整文件备份占用空间。"
        ) {
            startActivity(Intent(this, EditHistoryActivity::class.java))
        }

        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(body)
        })
        setContentView(root)
    }

    private fun addToolCard(parent: LinearLayout, title: String, desc: String, onClick: () -> Unit) {
        val card = MetadataUiKit.makeCard(this, title)
        card.addView(TextView(this).apply {
            text = desc
            textSize = 13f
            setTextColor(getProperTextColor())
            setPadding(0, 0, 0, MetadataUiKit.dp(this@MetadataToolsActivity, 6))
        })
        card.setOnClickListener { onClick() }
        parent.addView(card)
    }
}
