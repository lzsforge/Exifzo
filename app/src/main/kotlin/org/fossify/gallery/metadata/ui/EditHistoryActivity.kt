package org.fossify.gallery.metadata.ui

import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.gallery.activities.SimpleActivity
import org.fossify.gallery.extensions.config
import org.fossify.gallery.metadata.core.MetadataManager
import org.fossify.gallery.metadata.time.TimeSyncEngine

/**
 * Displays recent single & batch metadata edits, supports one-tap undo per entry or per batch,
 * and manages full-file backup disk space.
 */
class EditHistoryActivity : SimpleActivity() {

    private lateinit var mgr: MetadataManager
    private lateinit var backupInfoTv: TextView
    private lateinit var listContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mgr = MetadataManager.getInstance(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getProperBackgroundColor())
        }
        MetadataUiKit.applyEdgeToEdgePadding(root)

        root.addView(MetadataUiKit.makeToolbar(this, "修改历史与备份恢复", "支持单条撤销与整批撤销"))

        val headerCard = MetadataUiKit.makeCard(this, "备份存储空间管理")
        backupInfoTv = TextView(this).apply { textSize = 13f; setTextColor(getProperTextColor()) }
        headerCard.addView(backupInfoTv)
        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(MetadataUiKit.makeActionButton(this, "清理过期备份") {
            mgr.backupManager.cleanupOldBackups(config.metadataBackupRetentionDays, config.metadataBackupMaxMb)
            Toast.makeText(this, "已按保留策略清理过期备份", Toast.LENGTH_SHORT).show()
            reload()
        })
        btnRow.addView(MetadataUiKit.makeActionButton(this, "清空全部备份文件") {
            AlertDialog.Builder(this)
                .setTitle("清空备份文件")
                .setMessage("确认删除所有已缓存的完整备份文件？元数据快照记录仍保留。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空") { _, _ ->
                    mgr.backupManager.clearAllBackupFiles()
                    reload()
                }
                .show()
        })
        headerCard.addView(btnRow)

        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = MetadataUiKit.dp(this@EditHistoryActivity, 12)
            setPadding(p, p, p, p)
        }
        val outerBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = MetadataUiKit.dp(this@EditHistoryActivity, 12)
            setPadding(p, p, p, 0)
            addView(headerCard)
            addView(listContainer)
        }
        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(outerBody)
        })
        setContentView(root)
        reload()
    }

    private fun reload() {
        val bytes = mgr.backupManager.getTotalBackupSizeBytes()
        backupInfoTv.text = "当前完整文件备份占用：${MetadataUiKit.formatFileSize(bytes)}（策略：保留 ${config.metadataBackupRetentionDays} 天 / 上限 ${config.metadataBackupMaxMb} MB）"

        lifecycleScope.launch {
            val entries = mgr.repositories.history.getRecent(200)
            listContainer.removeAllViews()
            if (entries.isEmpty()) {
                listContainer.addView(TextView(this@EditHistoryActivity).apply {
                    text = "暂无元数据修改历史。"
                    textSize = 14f
                    setTextColor(MetadataUiKit.mutedTextColor(this@EditHistoryActivity))
                })
                return@launch
            }
            val off = TimeSyncEngine.defaultLocalOffsetSeconds()
            entries.forEach { e ->
                val statusTag = if (e.canUndo) "可撤销" else "已撤销 / 副本"
                val card = MetadataUiKit.makeCard(this@EditHistoryActivity, "${e.fileName}  [$statusTag]")
                card.addView(MetadataUiKit.makeKeyValueRow(this@EditHistoryActivity, "修改摘要", e.summary))
                card.addView(MetadataUiKit.makeKeyValueRow(this@EditHistoryActivity, "操作时间", TimeSyncEngine.formatDisplayDateTime(e.timestamp, off)))
                if (!e.batchTaskId.isNullOrBlank()) {
                    card.addView(MetadataUiKit.makeKeyValueRow(this@EditHistoryActivity, "所属批次", e.batchTaskId))
                }
                if (e.canUndo) {
                    val row = LinearLayout(this@EditHistoryActivity).apply { orientation = LinearLayout.HORIZONTAL }
                    row.addView(MetadataUiKit.makeActionButton(this@EditHistoryActivity, "撤销此条", filled = true) {
                        lifecycleScope.launch {
                            val res = mgr.undoHistoryEntry(e.id)
                            Toast.makeText(
                                this@EditHistoryActivity,
                                if (res.success) "已无损恢复：${e.fileName}" else "撤销失败：${res.errorMessage}",
                                Toast.LENGTH_LONG
                            ).show()
                            reload()
                        }
                    })
                    if (!e.batchTaskId.isNullOrBlank()) {
                        row.addView(MetadataUiKit.makeActionButton(this@EditHistoryActivity, "整批撤销") {
                            lifecycleScope.launch {
                                val (ok, fail) = mgr.undoBatchTask(e.batchTaskId)
                                Toast.makeText(this@EditHistoryActivity, "整批撤销完成：成功 $ok，失败 $fail", Toast.LENGTH_LONG).show()
                                reload()
                            }
                        })
                    }
                    card.addView(row)
                }
                listContainer.addView(card)
            }
        }
    }
}
