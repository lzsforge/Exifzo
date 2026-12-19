package org.fossify.gallery.metadata.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Environment
import android.view.ViewGroup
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
import org.fossify.gallery.metadata.batch.BatchOperationMode
import org.fossify.gallery.metadata.core.MediaFormat
import org.fossify.gallery.metadata.core.MediaMetadata
import org.fossify.gallery.metadata.core.MetadataCapabilityRegistry
import org.fossify.gallery.metadata.core.MetadataManager
import org.fossify.gallery.metadata.time.TimeAnomaly
import org.fossify.gallery.metadata.time.TimeInferenceEngine
import org.fossify.gallery.metadata.time.TimeSyncEngine
import java.io.File

/**
 * Scans any local media folder for metadata anomalies:
 * missing capture time, 1970/1904 epoch timestamps, future timestamps, filename/mtime conflicts,
 * missing timezone offsets, video duration mismatches, and duplicate timestamp clusters.
 */
class AnomalyScannerActivity : SimpleActivity() {

    private lateinit var mgr: MetadataManager
    private lateinit var statusTv: TextView
    private lateinit var resultContainer: LinearLayout
    private var scannedDirPath: String = ""
    private var anomalyPaths: ArrayList<String> = arrayListOf()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mgr = MetadataManager.getInstance(this)
        scannedDirPath = config.lastFilepickerPath.ifBlank {
            File(Environment.getExternalStorageDirectory(), "DCIM/Camera").absolutePath
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getProperBackgroundColor())
        }
        MetadataUiKit.applyEdgeToEdgePadding(root)

        root.addView(MetadataUiKit.makeToolbar(this, "元数据异常体检", "检测时间/时区/视频时长/批量同秒异常"))

        val ctrlBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = MetadataUiKit.dp(this@AnomalyScannerActivity, 12)
            setPadding(p, p, p, MetadataUiKit.dp(this@AnomalyScannerActivity, 6))
        }
        statusTv = TextView(this).apply {
            text = "待扫描目录：$scannedDirPath"
            textSize = 13f
            setTextColor(getProperTextColor())
            setPadding(0, 0, 0, MetadataUiKit.dp(this@AnomalyScannerActivity, 8))
        }
        ctrlBox.addView(statusTv)

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(MetadataUiKit.makeActionButton(this, "选择相册目录", filled = true) {
            FilePickerDialog(this, scannedDirPath, pickFile = false, showHidden = config.shouldShowHidden, showFAB = false, canAddShowHiddenButton = false) { picked ->
                scannedDirPath = picked
                config.lastFilepickerPath = picked
                runScan(File(picked))
            }
        })
        btnRow.addView(MetadataUiKit.makeActionButton(this, "立即扫描") {
            runScan(File(scannedDirPath))
        })
        btnRow.addView(MetadataUiKit.makeActionButton(this, "批量修复异常项") {
            if (anomalyPaths.isEmpty()) {
                Toast.makeText(this, "请先扫描并发现异常文件", Toast.LENGTH_SHORT).show()
            } else {
                startActivity(Intent(this, BatchMetadataActivity::class.java).apply {
                    putStringArrayListExtra(BatchMetadataActivity.EXTRA_PATHS, anomalyPaths)
                    putExtra(BatchMetadataActivity.EXTRA_INITIAL_MODE, BatchOperationMode.SMART_FIX_FROM_FILENAME.name)
                })
            }
        })
        ctrlBox.addView(btnRow)
        root.addView(ctrlBox)

        resultContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = MetadataUiKit.dp(this@AnomalyScannerActivity, 12)
            setPadding(p, MetadataUiKit.dp(this@AnomalyScannerActivity, 4), p, p)
        }
        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(resultContainer)
        })
        setContentView(root)
    }

    private fun runScan(dir: File) {
        if (!dir.exists() || !dir.isDirectory) {
            Toast.makeText(this, "目录不存在：${dir.absolutePath}", Toast.LENGTH_SHORT).show()
            return
        }
        statusTv.text = "正在扫描：${dir.absolutePath} ..."
        resultContainer.removeAllViews()
        anomalyPaths.clear()

        lifecycleScope.launch {
            val scanResult = withContext(Dispatchers.IO) {
                val mediaFiles = dir.listFiles()
                    ?.filter { it.isFile && MetadataCapabilityRegistry.detectFormat(it) != MediaFormat.UNKNOWN }
                    ?.sortedBy { it.name }
                    ?.take(500)
                    ?: emptyList()

                val allMetas = mediaFiles.map { mgr.readMetadata(it.absolutePath) }
                val customRegex = config.customFilenameRegex.takeIf { it.isNotBlank() }
                val perFileIssues = mutableListOf<Pair<MediaMetadata, List<TimeAnomaly>>>()
                allMetas.forEach { m ->
                    val rep = TimeInferenceEngine.analyze(m, customFilenameRegex = customRegex)
                    if (rep.anomalies.isNotEmpty()) perFileIssues.add(m to rep.anomalies)
                }
                val dupClusters = TimeInferenceEngine.detectDuplicateTimestampClusters(allMetas, minClusterSize = 5)
                val noGpsCount = allMetas.count { it.latitude == null || it.longitude == null }
                Triple(allMetas.size, perFileIssues, dupClusters to noGpsCount)
            }

            val total = scanResult.first
            val issues = scanResult.second
            val dupClusters = scanResult.third.first
            val noGpsCount = scanResult.third.second

            anomalyPaths = ArrayList(issues.map { it.first.path })
            statusTv.text = "扫描完成：共 $total 个媒体文件 | 时间/容器异常 ${issues.size} 项 | 无 GPS $noGpsCount 项 | 同秒批量重置簇 ${dupClusters.size} 组"

            if (dupClusters.isNotEmpty()) {
                val clusterCard = MetadataUiKit.makeCard(this@AnomalyScannerActivity, "⚠ 发现 ${dupClusters.size} 组同秒批量重置时间戳")
                dupClusters.forEach { (sec, list) ->
                    clusterCard.addView(TextView(this@AnomalyScannerActivity).apply {
                        text = "• ${TimeSyncEngine.formatDisplayDateTime(sec * 1000L)} — 共 ${list.size} 个文件（疑似导出/迁移覆盖时间）"
                        textSize = 12f
                        setTextColor(Color.parseColor("#D84315"))
                    })
                }
                resultContainer.addView(clusterCard)
            }

            if (issues.isEmpty()) {
                resultContainer.addView(MetadataUiKit.makeCard(this@AnomalyScannerActivity, "✓ 未发现时间或视频容器异常"))
                return@launch
            }

            issues.forEach { (meta, anomalies) ->
                val card = MetadataUiKit.makeCard(this@AnomalyScannerActivity, "${meta.fileName} (${anomalies.size} 项异常)")
                anomalies.forEach { a ->
                    card.addView(TextView(this@AnomalyScannerActivity).apply {
                        text = "• ${a.type.labelZh}：${a.detail}"
                        textSize = 12f
                        setTextColor(Color.parseColor("#E65100"))
                    })
                }
                val row = LinearLayout(this@AnomalyScannerActivity).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(MetadataUiKit.makeActionButton(this@AnomalyScannerActivity, "智能修复", filled = true) {
                    MetadataUiKit.showSmartTimeFixDialog(this@AnomalyScannerActivity, lifecycleScope, meta.path) {
                        runScan(dir)
                    }
                })
                row.addView(MetadataUiKit.makeActionButton(this@AnomalyScannerActivity, "打开编辑器") {
                    startActivity(Intent(this@AnomalyScannerActivity, MetadataEditorActivity::class.java).apply {
                        putExtra(MetadataEditorActivity.EXTRA_MEDIA_PATH, meta.path)
                    })
                })
                card.addView(row)
                resultContainer.addView(card)
            }
        }
    }
}
